//! The log: what the host and the game's C code write to the error output,
//! with the time in front, in pe2.log in the data folder and in Android's.
//! The interface of upstream's logfile.rs.

use std::io::Write;
use std::os::fd::{FromRawFd, IntoRawFd};
use std::sync::atomic::{AtomicI32, AtomicU32, Ordering};
use std::time::{Duration, Instant};

static WRITE_END: AtomicI32 = AtomicI32::new(-1);
static MARK_SENT: AtomicU32 = AtomicU32::new(0);
static MARK_SEEN: AtomicU32 = AtomicU32::new(0);
const MARK: &[u8] = b"\x01pe2 log drain ";

unsafe extern "C" {
    fn __android_log_write(prio: i32, tag: *const std::ffi::c_char, text: *const std::ffi::c_char) -> i32;
}

/// Sends the standard outputs to a thread that writes them to the log. The
/// log of the run before is kept as pe2.old.log.
pub fn start() {
    let path = crate::paths::user_file("pe2.log");
    let _ = std::fs::rename(&path, path.with_extension("old.log"));
    let Ok(file) = std::fs::File::create(&path) else { return };
    let mut ends = [0i32; 2];
    // SAFETY: a pipe of this process's own over its standard outputs.
    unsafe {
        if libc::pipe2(ends.as_mut_ptr(), libc::O_CLOEXEC) != 0 {
            return;
        }
        libc::dup2(ends[1], 1);
        libc::dup2(ends[1], 2);
    }
    WRITE_END.store(ends[1], Ordering::SeqCst);
    let read = ends[0];
    let _ = std::thread::Builder::new().name("log".into()).spawn(move || copy(read, file));
}

fn copy(read: i32, mut file: std::fs::File) {
    let mut chunk = [0u8; 1 << 13];
    let mut line = Vec::new();
    loop {
        // SAFETY: the pipe's read end, into a buffer of the given size.
        let n = unsafe { libc::read(read, chunk.as_mut_ptr().cast(), chunk.len()) };
        if n <= 0 {
            return;
        }
        let mut text = Vec::new();
        let mut seen = None;
        for &b in &chunk[..n as usize] {
            if b != b'\n' {
                line.push(b);
                continue;
            }
            if let Some(number) = line.strip_prefix(MARK) {
                seen = std::str::from_utf8(number).ok().and_then(|n| n.trim().parse().ok());
            } else {
                text.extend_from_slice(stamp().as_bytes());
                text.extend_from_slice(&line);
                text.push(b'\n');
                line.retain(|&b| b != 0);
                line.push(0);
                // SAFETY: NUL-terminated strings.
                unsafe { __android_log_write(4, c"pe2".as_ptr(), line.as_ptr().cast()) };
            }
            line.clear();
        }
        let _ = file.write_all(&text);
        if let Some(mark) = seen {
            MARK_SEEN.store(mark, Ordering::SeqCst);
        }
    }
}

fn stamp() -> String {
    // SAFETY: fills a plain struct.
    let t = unsafe {
        let mut t = std::mem::zeroed();
        windows_sys::Win32::System::SystemInformation::GetLocalTime(&mut t);
        t
    };
    format!("[{:02}:{:02}:{:02}.{:03}] ", t.wHour, t.wMinute, t.wSecond, t.wMilliseconds)
}

/// Waits (a second at most) until what was written so far is in the log.
pub fn drain() {
    let write = WRITE_END.load(Ordering::SeqCst);
    if write < 0 {
        return;
    }
    let mark = MARK_SENT.fetch_add(1, Ordering::SeqCst) + 1;
    let line = [MARK, format!("{mark}\n").as_bytes()].concat();
    // SAFETY: the pipe's write end, borrowed (given back below).
    let mut pipe = unsafe { std::fs::File::from_raw_fd(write) };
    let _ = pipe.write_all(&line);
    let _ = pipe.into_raw_fd();
    let until = Instant::now() + Duration::from_secs(1);
    while MARK_SEEN.load(Ordering::SeqCst) < mark && Instant::now() < until {
        std::thread::sleep(Duration::from_millis(2));
    }
}

/// Ends the game: the log first, then the app is told and ends the process.
pub fn exit(code: u32) -> ! {
    drain();
    crate::app::end(if code == 0 { "quit" } else { "error" }, "")
}

/// `drain` for the C side (the crash report).
#[unsafe(no_mangle)]
pub extern "C" fn pc_log_drain() {
    drain();
}
