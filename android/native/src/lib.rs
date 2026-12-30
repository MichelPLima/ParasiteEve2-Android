//! PE2PC on Android: the upstream host's modules (crates/pe2-host/src),
//! with the window, the log and the start done for an app instead of a
//! Windows program. Upstream's main.rs is what `run` follows.
#![allow(dead_code)]

#[path = "../../../crates/pe2-host/src/codefix.rs"]
mod codefix;
#[path = "../../../crates/pe2-host/src/config.rs"]
mod config;
#[path = "../../../crates/pe2-host/src/controls.rs"]
mod controls;
#[path = "../../../crates/pe2-host/src/disc/mod.rs"]
mod disc;
#[path = "../../../crates/pe2-host/src/gamepad.rs"]
mod gamepad;
#[path = "../../../crates/pe2-host/src/gfx.rs"]
mod gfx;
#[path = "../../../crates/pe2-host/src/mods/mod.rs"]
mod mods;
#[path = "../../../crates/pe2-host/src/paths.rs"]
mod paths;
#[path = "../../../crates/pe2-host/src/pause_menu.rs"]
mod pause_menu;
#[path = "../../../crates/pe2-host/src/present.rs"]
mod present;
#[path = "../../../crates/pe2-host/src/runtime/mod.rs"]
mod runtime;
#[path = "../../../crates/pe2-host/src/settings.rs"]
mod settings;
#[path = "../../../crates/pe2-host/src/splash.rs"]
mod splash;

mod app;
mod logfile;
mod video;

/// The desktop launcher's art, for the first screen (splash.rs).
mod launcher {
    pub const BACKGROUND: &[u8] = include_bytes!("../../../crates/pe2-host/res/launcher_bg.webp");
    pub const LOGO: &[u8] = include_bytes!("../../../crates/pe2-host/res/launcher_logo.webp");
}

/// No Discord on Android.
mod discord {
    pub fn sample() {}
}

/// Controllers Windows needs other ways to read: none here.
mod xinput {
    use gilrs::{Axis, Button};

    #[derive(Clone, Copy)]
    pub enum Pad {}
    impl Pad {
        pub fn triggers(&self) -> (f32, f32) {
            match *self {}
        }
        pub fn is_pressed(&self, _: Button) -> bool {
            match *self {}
        }
        pub fn value(&self, _: Axis) -> f32 {
            match *self {}
        }
        pub fn pressed_since(&self, _: Option<Pad>) -> std::iter::Empty<Button> {
            match *self {}
        }
    }

    pub enum XInput {}
    impl XInput {
        pub fn open() -> Option<XInput> {
            None
        }
        pub fn read_all(&self) -> [Option<Pad>; 4] {
            match *self {}
        }
        pub fn rumble(&self, _: usize, _: u16, _: u16) {
            match *self {}
        }
    }
    pub fn name(_: usize) -> String {
        String::new()
    }
}

mod sony_hid {
    pub use crate::xinput::Pad;
    pub fn start() {}
    pub fn latest() -> Option<Pad> {
        None
    }
}

use std::path::PathBuf;

mod ffi {
    unsafe extern "C" {
        pub fn pc_crash_handler_install();
        pub fn pc_boot_load(exe: *const u8, size: usize) -> i32;
        pub fn pc_boot_run() -> i32;
        pub fn pc_libtest(spec: *const std::ffi::c_char) -> i32;
    }
}

/// Which of the game's discs the image at `path` is, 1 or 2.
fn which_disc(path: &std::path::Path) -> Result<usize, String> {
    let mut d = disc::open(path).map_err(|e| e.to_string())?;
    let (name, _) = disc::iso9660::boot_executable(d.as_mut()).map_err(|e| e.to_string())?;
    disc::iso9660::pe2_disc(&name).map(|n| n + 1).ok_or(name)
}

/// The game, on its own thread; returns when it cannot start or has ended.
fn run() -> Result<(), String> {
    eprintln!("pe2: PE2PC {} ({}) for Android", env!("CARGO_PKG_VERSION"), env!("PE2_COMMIT"));
    let config = &config::get().discs;
    let images: Vec<PathBuf> = config.disc1.iter().chain(config.disc2.iter()).cloned().collect();
    if images.is_empty() {
        return Err("no disc images".into());
    }
    let mut discs = Vec::new();
    for (n, image) in images.iter().enumerate() {
        let what = |e: String| format!("{}: {e}", image.display());
        match which_disc(image).map_err(what)? {
            k if k == n + 1 => {}
            k => return Err(what(format!("this is disc {k}, not disc {}", n + 1))),
        }
        discs.push(disc::open(image).map_err(|e| what(e.to_string()))?);
        eprintln!("pe2: disc {}: {}", n + 1, image.display());
    }
    let (exe_name, exe) = disc::iso9660::boot_executable(discs[0].as_mut()).map_err(|e| e.to_string())?;
    // SAFETY: `exe` outlives the call, which copies it into PSX memory.
    match unsafe { ffi::pc_boot_load(exe.as_ptr(), exe.len()) } {
        0 => {}
        -1 => return Err("could not map the PlayStation's memory".into()),
        -2 => return Err("not a valid PS-X EXE".into()),
        n => return Err(format!("the game's code does not match this disc ({n})")),
    }
    // SAFETY: a handler for faults, for this process.
    unsafe { ffi::pc_crash_handler_install() };
    codefix::apply(&exe);
    if let Ok(spec) = std::env::var("PE2_LIBTEST") {
        let spec = std::ffi::CString::new(spec).unwrap_or_default();
        // SAFETY: the executable is loaded; `spec` is NUL-terminated.
        let failures = unsafe { ffi::pc_libtest(spec.as_ptr()) };
        return Err(format!("library tests: {failures} failures"));
    }
    if std::env::var_os("PE2_SELFTEST").is_some() {
        return Err(format!("self tests: {} failures", runtime::selftest::run(runtime::library_address)));
    }
    eprintln!("pe2: game data: {exe_name} from disc 1 ({} KB)", exe.len() / 1024);
    mods::start(&images);
    runtime::replay::start();
    runtime::start(discs);
    // Uninterrupted: starting a thread takes locks of the system's.
    let starting = runtime::irq::guard();
    video::start();
    gamepad::start();
    drop(starting);
    splash::wait();
    // SAFETY: memory and thunks are set up by pc_boot_load.
    let ret = unsafe { ffi::pc_boot_run() };
    eprintln!("pe2: main() returned {ret}");
    Ok(())
}
