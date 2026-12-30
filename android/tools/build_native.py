"""Builds libpe2.so (android/native, on the game's library that
build_game_arm.py makes) and puts it in the app's jniLibs.

usage: python android/tools/build_native.py [cargo arguments]
"""
import os
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
NATIVE = ROOT / "android/native"
TARGET = "armv7-linux-androideabi"
API = 29


def ndk() -> Path:
    if home := os.environ.get("ANDROID_NDK_HOME"):
        return Path(home)
    sdk = Path(os.environ.get("ANDROID_HOME") or Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk")
    return sdk / "ndk/28.2.13676358"


def main() -> int:
    host = "windows-x86_64" if os.name == "nt" else "linux-x86_64"
    bin = ndk() / "toolchains/llvm/prebuilt" / host / "bin"
    exe = ".exe" if os.name == "nt" else ""
    clang = [str(bin / f"clang{exe}"), str(bin / f"clang++{exe}")]
    flags = f"--target=armv7a-linux-androideabi{API}"
    var = TARGET.replace("-", "_")
    out = ROOT / "build/android/target"
    # The panic messages name source files: without the builder's folders.
    cargo_home = Path(os.environ.get("CARGO_HOME") or Path.home() / ".cargo")
    remap = "".join(f" --remap-path-prefix={path}={name}" for path, name in ((cargo_home, "cargo"), (ROOT, "pe2pc"))
                    if " " not in str(path))
    env = os.environ | {
        f"CC_{var}": clang[0],
        f"CXX_{var}": clang[1],
        f"AR_{var}": str(bin / f"llvm-ar{exe}"),
        f"CFLAGS_{var}": flags,
        f"CXXFLAGS_{var}": flags,
        "CXXSTDLIB": "c++_static",
        f"CARGO_TARGET_{var.upper()}_LINKER": clang[0],
        f"CARGO_TARGET_{var.upper()}_RUSTFLAGS": f"-Clink-arg={flags} -Clink-arg=-lc++abi{remap}",
        "CARGO_TARGET_DIR": str(out),
        "ANDROID_NDK_HOME": str(ndk()),
    }
    done = subprocess.run(["cargo", "build", "--release", *sys.argv[1:]], cwd=NATIVE, env=env)
    if done.returncode:
        return done.returncode
    lib = ROOT / "android/app/src/main/jniLibs/armeabi-v7a/libpe2.so"
    lib.parent.mkdir(parents=True, exist_ok=True)
    built = out / TARGET / "release/libpe2.so"
    subprocess.run([str(bin / f"llvm-strip{exe}"), "--strip-unneeded", "-o", str(lib), str(built)], check=True)
    shutil.copyfile(built, ROOT / "build/android/libpe2.debug.so")
    print(f"{lib} ({lib.stat().st_size // 1024} KiB)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
