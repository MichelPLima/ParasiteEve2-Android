//! What the app calls (io.github.michelplima.parasiteeve2.Ponte), and what
//! it is told back.

use std::ffi::c_void;
use std::path::{Path, PathBuf};
use std::ptr::NonNull;
use std::sync::OnceLock;
use std::sync::atomic::{AtomicBool, Ordering};

use jni::objects::{GlobalRef, JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jfloat, jint, jstring};
use jni::{JNIEnv, JavaVM};

static APP: OnceLock<(JavaVM, GlobalRef)> = OnceLock::new();

/// Ends the game: the app closes its screen and ends the process, for
/// `why` ("quit", "restart" or "error", with what went wrong).
pub fn end(why: &str, text: &str) -> ! {
    static ENDING: AtomicBool = AtomicBool::new(false);
    if !ENDING.swap(true, Ordering::SeqCst)
        && let Some((vm, class)) = APP.get()
        && let Ok(mut env) = vm.attach_current_thread_permanently()
    {
        let mut tell = || -> jni::errors::Result<()> {
            let (why, text) = (env.new_string(why)?, env.new_string(text)?);
            let class: &JClass = class.as_obj().into();
            env.call_static_method(
                class,
                "fim",
                "(Ljava/lang/String;Ljava/lang/String;)V",
                &[JValue::Object(&why), JValue::Object(&text)],
            )?;
            Ok(())
        };
        if tell().is_err() {
            // SAFETY: ends this process.
            unsafe { libc::_exit(1) };
        }
    }
    // The app ends the process; not returning to the game until then.
    std::thread::sleep(std::time::Duration::from_secs(5));
    // SAFETY: ends this process.
    unsafe { libc::_exit(1) }
}

/// Restart now, in the game's Options (settings.rs).
pub fn restart() -> std::io::Result<()> {
    crate::logfile::drain();
    end("restart", "")
}

fn text(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s).map(Into::into).unwrap_or_default()
}

fn answer(env: &JNIEnv, s: Result<String, String>) -> jstring {
    let s = s.unwrap_or_else(|e| format!("!{e}"));
    env.new_string(s).map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// What the Brazilian Portuguese translation's executable has at this
/// address, and the original has not (codefix.rs).
fn is_portuguese(exe: &[u8]) -> bool {
    let word = |at: usize| exe.get(at..at + 4).map(|b| u32::from_le_bytes(b.try_into().unwrap()));
    word(0x18)
        .and_then(|load| word(0x800 + 0x8003_6EACu32.checked_sub(load)? as usize))
        .is_some_and(|code| code == 0x24E7_0A66)
}

/// Installs the mod in a .zip into the data folder's mods/: its folder's
/// name, or "!<error>".
#[unsafe(no_mangle)]
extern "system" fn Java_io_github_michelplima_parasiteeve2_Ponte_instalarMod(
    mut env: JNIEnv, _: JClass, home: JString, zip: JString,
) -> jstring {
    let (home, zip) = (text(&mut env, &home), text(&mut env, &zip));
    // SAFETY: the launcher's process, where nothing else reads variables.
    unsafe { std::env::set_var("PE2_HOME", home) };
    let installed = crate::mods::install::install_zip(Path::new(&zip))
        .map(|dir| dir.file_name().unwrap_or_default().to_string_lossy().into_owned());
    answer(&env, installed)
}

/// Which disc of the game an image is: "1" or "2", with "pt" after it for
/// the Brazilian Portuguese translation's; "?<executable>" for another
/// game's; "!<error>" when it cannot be read.
#[unsafe(no_mangle)]
extern "system" fn Java_io_github_michelplima_parasiteeve2_Ponte_qualDisco(
    mut env: JNIEnv, _: JClass, path: JString,
) -> jstring {
    let path = PathBuf::from(text(&mut env, &path));
    let found = (|| {
        let mut d = crate::disc::open(&path).map_err(|e| e.to_string())?;
        let (name, exe) = crate::disc::iso9660::boot_executable(d.as_mut()).map_err(|e| e.to_string())?;
        let translated = if is_portuguese(&exe) { "pt" } else { "" };
        Ok(crate::disc::iso9660::pe2_disc(&name).map_or(format!("?{name}"), |n| format!("{}{translated}", n + 1)))
    })();
    answer(&env, found)
}

/// Writes the discs and the language to pe2.toml, keeping the rest (the
/// game's own Options are saved there). A file that cannot be read is put
/// aside and begun again. "" or "!<error>".
#[unsafe(no_mangle)]
extern "system" fn Java_io_github_michelplima_parasiteeve2_Ponte_configurar(
    mut env: JNIEnv, _: JClass, home: JString, disc1: JString, disc2: JString, language: JString,
) -> jstring {
    let home = PathBuf::from(text(&mut env, &home));
    let [disc1, disc2, language] = [disc1, disc2, language].map(|s| text(&mut env, &s));
    let written = configure(&home, &disc1, &disc2, &language).map(|()| String::new());
    answer(&env, written)
}

/// What the app starts with, over the desktop's defaults: only in a
/// pe2.toml that is new.
const NEW_SETTINGS: &str = "\
[video]
scale = 4
";

fn configure(home: &Path, disc1: &str, disc2: &str, language: &str) -> Result<(), String> {
    let path = home.join("pe2.toml");
    let old = std::fs::read_to_string(&path).unwrap_or_else(|_| NEW_SETTINGS.into());
    let mut doc: toml_edit::DocumentMut = old.parse().or_else(|_| {
        let _ = std::fs::rename(&path, path.with_extension("bad.toml"));
        NEW_SETTINGS.parse().map_err(|e: toml_edit::TomlError| e.to_string())
    })?;
    for (section, key, value) in
        [("general", "language", language), ("discs", "disc1", disc1), ("discs", "disc2", disc2)]
    {
        if !doc.contains_table(section) {
            doc[section] = toml_edit::table();
        }
        if value.is_empty() {
            doc[section].as_table_mut().map(|t| t.remove(key));
        } else {
            doc[section][key] = toml_edit::value(value);
        }
    }
    let new = path.with_extension("new");
    std::fs::write(&new, doc.to_string()).and_then(|()| std::fs::rename(&new, &path)).map_err(|e| e.to_string())
}

/// Starts the game with the data folder `home`. Once in a process.
#[unsafe(no_mangle)]
extern "system" fn Java_io_github_michelplima_parasiteeve2_Ponte_iniciar(mut env: JNIEnv, class: JClass, home: JString) {
    let home = text(&mut env, &home);
    let (Ok(vm), Ok(class)) = (env.get_java_vm(), env.new_global_ref(class)) else { return };
    if APP.set((vm, class)).is_err() {
        return;
    }
    // SAFETY: before the game's threads start. pe2.env, a line for each
    // PE2_* variable (docs/BUILDING.md), is for debugging.
    unsafe {
        std::env::set_var("PE2_HOME", &home);
        for line in std::fs::read_to_string(Path::new(&home).join("pe2.env")).unwrap_or_default().lines() {
            if let Some((name, value)) = line.split_once('=').filter(|(n, _)| n.starts_with("PE2_")) {
                std::env::set_var(name, value.trim());
            }
        }
    }
    crate::logfile::start();
    std::panic::set_hook(Box::new(|info| {
        eprintln!("[panic] {info}");
        crate::logfile::drain();
    }));
    let game = std::thread::Builder::new().name("game".into()).stack_size(16 << 20).spawn(|| {
        let ended = std::panic::catch_unwind(crate::run).unwrap_or_else(|_| Err("internal error; see the log".into()));
        match ended {
            Ok(()) => crate::logfile::exit(0),
            Err(e) => {
                eprintln!("pe2: {e}");
                crate::logfile::drain();
                end("error", &e)
            }
        }
    });
    if let Err(e) = game {
        end("error", &e.to_string());
    }
}

#[link(name = "android")]
unsafe extern "C" {
    fn ANativeWindow_fromSurface(env: *mut jni::sys::JNIEnv, surface: jni::sys::jobject) -> *mut c_void;
}

/// The surface to draw on, or null: returns once the one before is unused.
#[unsafe(no_mangle)]
extern "system" fn Java_io_github_michelplima_parasiteeve2_Ponte_superficie(env: JNIEnv, _: JClass, surface: JObject) {
    // SAFETY: a live Surface; the window's reference passes to set_surface.
    unsafe {
        let window = if surface.is_null() {
            None
        } else {
            NonNull::new(ANativeWindow_fromSurface(env.get_raw(), surface.as_raw()))
        };
        crate::video::set_surface(window);
    }
}

#[unsafe(no_mangle)]
extern "system" fn Java_io_github_michelplima_parasiteeve2_Ponte_tamanho(_: JNIEnv, _: JClass, w: jint, h: jint) {
    crate::video::resize(w.max(1) as u32, h.max(1) as u32);
}

/// A button (gilrs::Button's order) of the controller (0) or the screen (1).
#[unsafe(no_mangle)]
extern "system" fn Java_io_github_michelplima_parasiteeve2_Ponte_botao(
    _: JNIEnv, _: JClass, source: jint, button: jint, down: jboolean,
) {
    gilrs::android::set_button(source as usize, button as u32, down != 0);
}

/// An axis: 0-3 the left and right sticks' x and y (up positive), 4 and 5
/// L2 and R2.
#[unsafe(no_mangle)]
extern "system" fn Java_io_github_michelplima_parasiteeve2_Ponte_eixo(
    _: JNIEnv, _: JClass, source: jint, axis: jint, value: jfloat,
) {
    gilrs::android::set_axis(source as usize, axis as usize, value);
}

/// Everything held on the controller (0) or the screen (1) let go.
#[unsafe(no_mangle)]
extern "system" fn Java_io_github_michelplima_parasiteeve2_Ponte_soltar(_: JNIEnv, _: JClass, source: jint) {
    gilrs::android::release(source as usize);
}

/// The vibration now: the large motor's strength in bits 8-15, the small
/// one's in 0-7.
#[unsafe(no_mangle)]
extern "system" fn Java_io_github_michelplima_parasiteeve2_Ponte_vibracao(_: JNIEnv, _: JClass) -> jint {
    if crate::runtime::irq::PAUSED.load(Ordering::SeqCst) { 0 } else { gilrs::android::rumble() as jint }
}

#[unsafe(no_mangle)]
extern "system" fn Java_io_github_michelplima_parasiteeve2_Ponte_pausar(_: JNIEnv, _: JClass, on: jboolean) {
    crate::runtime::irq::set_paused(on != 0);
}

/// Asks for the game's pause menu; true when it cannot open now.
#[unsafe(no_mangle)]
extern "system" fn Java_io_github_michelplima_parasiteeve2_Ponte_menu(_: JNIEnv, _: JClass) -> jboolean {
    jboolean::from(crate::pause_menu::ask())
}
