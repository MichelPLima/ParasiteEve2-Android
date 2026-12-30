//! The picture on the app's surface: a thread that draws at each vertical
//! blank, on whichever surface Android gives the app at the time. The
//! interface of upstream's video.rs.

use std::ffi::c_void;
use std::ptr::NonNull;
use std::sync::atomic::{AtomicU16, Ordering};
use std::sync::{Arc, Condvar, Mutex};
use std::time::{Duration, Instant};

use winit::window::Window;

/// Buttons held on controller 1, PSX bit layout (1 = pressed): the
/// keyboard's, here only PE2_INPUT's.
pub static PAD1_BUTTONS: AtomicU16 = AtomicU16::new(0);

pub mod button {
    pub const SELECT: u16 = 1 << 0;
    pub const L3: u16 = 1 << 1;
    pub const R3: u16 = 1 << 2;
    pub const START: u16 = 1 << 3;
    pub const UP: u16 = 1 << 4;
    pub const RIGHT: u16 = 1 << 5;
    pub const DOWN: u16 = 1 << 6;
    pub const LEFT: u16 = 1 << 7;
    pub const L2: u16 = 1 << 8;
    pub const R2: u16 = 1 << 9;
    pub const L1: u16 = 1 << 10;
    pub const R1: u16 = 1 << 11;
    pub const TRIANGLE: u16 = 1 << 12;
    pub const CIRCLE: u16 = 1 << 13;
    pub const CROSS: u16 = 1 << 14;
    pub const SQUARE: u16 = 1 << 15;
}

/// Draws without a vertical blank asking for it (paused, or before the game
/// starts).
const FRAME: Duration = Duration::from_millis(100);

#[derive(Default)]
struct Wanted {
    /// The surface to draw on.
    window: Option<Arc<Window>>,
    /// Counts the surfaces given and taken: the thread has let go of the
    /// ones before `done`.
    turn: u32,
    done: u32,
    size: Option<(u32, u32)>,
    blank: bool,
    running: bool,
}

static WANTED: Mutex<Option<Wanted>> = Mutex::new(None);
static WAKE: Condvar = Condvar::new();
static LET_GO: Condvar = Condvar::new();

fn change(f: impl FnOnce(&mut Wanted)) {
    let mut wanted = WANTED.lock().unwrap();
    f(wanted.get_or_insert_default());
    drop(wanted);
    WAKE.notify_one();
}

/// Each vertical blank, after the picture is latched.
pub fn vblank() {
    change(|w| w.blank = true);
}

/// The app's surface, or none: returns once the one before is let go, as
/// Android asks (it then destroys it).
///
/// # Safety
/// `window` is an ANativeWindow whose reference passes to this.
pub unsafe fn set_surface(window: Option<NonNull<c_void>>) {
    // SAFETY: as this function's.
    let window = window.map(|w| Arc::new(unsafe { Window::from_android(w) }));
    let mut turn = 0;
    change(|w| {
        w.window = window;
        w.size = None;
        w.turn += 1;
        turn = w.turn;
    });
    let until = Instant::now() + Duration::from_secs(3);
    let mut wanted = WANTED.lock().unwrap();
    while let Some(w) = wanted.as_ref().filter(|w| w.running && w.done < turn) {
        let _ = w;
        let left = until.saturating_duration_since(Instant::now());
        if left.is_zero() {
            eprintln!("pe2: video: the surface was not let go in time");
            return;
        }
        wanted = LET_GO.wait_timeout(wanted, left).unwrap().0;
    }
}

pub fn resize(width: u32, height: u32) {
    change(|w| w.size = Some((width, height)));
}

pub fn start() {
    start_input_script();
    change(|w| w.running = true);
    std::thread::Builder::new().name("window".into()).spawn(draw).expect("spawn window thread");
}

fn draw() {
    let mut presenter: Option<crate::present::Presenter> = None;
    let mut turn = 0;
    loop {
        let mut guard = WANTED.lock().unwrap();
        let until = Instant::now() + FRAME;
        loop {
            let w = guard.as_ref().unwrap();
            let left = until.saturating_duration_since(Instant::now());
            if w.blank || w.turn != turn || w.size.is_some() || left.is_zero() {
                break;
            }
            guard = WAKE.wait_timeout(guard, left).unwrap().0;
        }
        let w = guard.as_mut().unwrap();
        w.blank = false;
        let changed = (w.turn != turn).then(|| (w.turn, w.window.take()));
        let size = w.size.take();
        drop(guard);
        if let Some((now, window)) = changed {
            // The old surface before the new one: a device may allow one.
            drop(presenter.take());
            turn = now;
            change(|w| w.done = now);
            LET_GO.notify_all();
            if let Some(window) = window {
                presenter = crate::gfx::get().and_then(|gfx| crate::present::Presenter::new(gfx, window));
                if presenter.is_none() {
                    eprintln!("pe2: video: cannot draw on the surface");
                }
            }
        }
        if let Some(p) = presenter.as_mut() {
            if let Some((w, h)) = size {
                p.resize(w, h);
            }
            p.present();
        }
        if crate::runtime::replay::take_finished() {
            eprintln!("pe2: replay: paused");
            crate::runtime::irq::set_paused(true);
        }
        frame_rate();
    }
}

/// PE2_TRACE=fps: every 5 seconds, the pictures the game drew a second.
fn frame_rate() {
    if !crate::runtime::trace("fps") {
        return;
    }
    static LAST: Mutex<Option<(Instant, u64)>> = Mutex::new(None);
    let now = (Instant::now(), u64::from(crate::runtime::gpu::FRAMES.load(Ordering::Relaxed)));
    let mut last = LAST.lock().unwrap();
    let before = *last.get_or_insert(now);
    let seconds = (now.0 - before.0).as_secs_f64();
    if seconds >= 5.0 {
        eprintln!("[fps] {:.1}", (now.1 - before.1) as f64 / seconds);
        *last = Some(now);
    }
}

/// A new screenshot's file: the screenshots folder, named by the time.
pub(crate) fn screenshot_path() -> std::path::PathBuf {
    let dir = crate::paths::user_file("screenshots");
    let _ = std::fs::create_dir_all(&dir);
    let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap_or_default();
    dir.join(format!("pe2_{}.png", now.as_millis()))
}

/// PE2_INPUT=<button>@<seconds>[+<held seconds>],... presses buttons at
/// those times after the start (unattended runs); `screenshot@<seconds>`
/// saves the picture as shown.
fn start_input_script() {
    let Ok(script) = std::env::var("PE2_INPUT") else { return };
    let mut events: Vec<(f64, Option<(u16, bool)>)> = Vec::new();
    for item in script.split(',') {
        let Some((name, at)) = item.trim().split_once('@') else { continue };
        let (at, hold) = at.split_once('+').unwrap_or((at, "0.2"));
        let (Ok(at), Ok(hold)) = (at.parse::<f64>(), hold.parse::<f64>()) else { continue };
        if name == "screenshot" {
            events.push((at, None));
        } else if let Some(b) = crate::controls::BUTTONS.iter().find(|b| b.name == name) {
            events.push((at, Some((b.bit, true))));
            events.push((at + hold, Some((b.bit, false))));
        } else {
            eprintln!("pe2: PE2_INPUT: unknown button {name}");
        }
    }
    events.sort_by(|a, b| a.0.total_cmp(&b.0));
    let start = Instant::now();
    std::thread::spawn(move || {
        for (at, what) in events {
            std::thread::sleep((start + Duration::from_secs_f64(at)).saturating_duration_since(Instant::now()));
            match what {
                Some((bit, true)) => _ = PAD1_BUTTONS.fetch_or(bit, Ordering::SeqCst),
                Some((bit, false)) => _ = PAD1_BUTTONS.fetch_and(!bit, Ordering::SeqCst),
                None => crate::present::SHOT_REQUEST.store(true, Ordering::SeqCst),
            }
        }
    });
}
