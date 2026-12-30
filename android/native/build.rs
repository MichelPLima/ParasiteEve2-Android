//! Links the game's library, built by android/tools/build_game_arm.py.
use std::path::PathBuf;

fn main() {
    let root = PathBuf::from(std::env::var("CARGO_MANIFEST_DIR").unwrap()).join("../..");
    let dir = root.join("build/android/game");
    let lib = dir.join("libpe2game.a");
    assert!(lib.exists(), "{} not found: run android/tools/build_game_arm.py first", lib.display());
    println!("cargo:rerun-if-changed={}", lib.display());
    println!("cargo:rustc-link-search=native={}", dir.display());
    println!("cargo:rustc-link-lib=static:+whole-archive=pe2game");
    println!("cargo:rustc-link-lib=android");
    println!("cargo:rustc-link-lib=log");
    println!("cargo:rustc-link-arg=-Wl,-z,defs,-z,text,-z,max-page-size=16384,-Bsymbolic");
    let git = std::process::Command::new("git").args(["rev-parse", "--short=9", "HEAD"]).current_dir(&root).output();
    let commit = git.ok().filter(|o| o.status.success()).map(|o| String::from_utf8_lossy(&o.stdout).trim().to_string());
    println!("cargo:rustc-env=PE2_COMMIT={}", commit.unwrap_or_else(|| "unknown".into()));
}
