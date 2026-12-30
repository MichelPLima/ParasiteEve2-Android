#!/usr/bin/env python3
"""Build the game's native code for Android (32-bit ARM): build/android/game/libpe2game.a.

The Windows build (tools/build_game.py) compiles each unit for i686 and then
rebinds its symbols in the COFF object (tools/pclink.py), so that the game's
globals live at their PlayStation addresses. An Android library must be
position independent, which leaves no room for that: an absolute address in
an object is a text relocation, and those are refused.

Here the same rebinding is done one step earlier, on LLVM's IR, before any
optimization:

* every use of a global with a PlayStation address becomes that address, a
  plain constant (`inttoptr (i32 N to ptr)`);
* a function's address, taken, becomes its PlayStation address (its thunk);
* calls go to the native bodies, the runtime (pcrt_*) or a trampoline.

What each name resolves to is decided by the upstream Linker class, so both
builds agree; the snapshot's digest of each image's thunks checks it.

The scratchpad (0x1F800000) is inside the range Android's Java heap reserves
in a 32-bit process, so its addresses are moved to SPAD_BASE, whose low 29
bits are the same.
"""

import argparse
import collections
import concurrent.futures
import json
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
sys.path.insert(0, str(ROOT / "tools"))
os.environ.setdefault("PE2_SNAPSHOT", "1")
import build_game as bg  # noqa: E402
import pclink  # noqa: E402

OUT = ROOT / "build" / "android"
IR_DIR, OBJ_DIR, LINK_DIR, GAME_DIR = OUT / "ir", OUT / "obj", OUT / "link", OUT / "game"
API = 29
TARGET = f"armv7a-linux-androideabi{API}"
JOBS = max(1, (os.cpu_count() or 4) - 2)

SPAD_OLD, SPAD_SIZE = 0x1F800000, 0x400
SPAD_BASE = 0x7F800000  # port/include/pc/memory.h has the same

ARM_FLAGS = ["-marm", "-mfpu=vfpv3-d16", "-mfloat-abi=softfp", "-fPIC", "-fvisibility=hidden",
             "-fno-unwind-tables", "-fno-asynchronous-unwind-tables", "-fno-stack-protector"]


def ndk_bin() -> Path:
    base = os.environ.get("ANDROID_NDK_HOME")
    if not base:
        sdk = Path(os.environ.get("ANDROID_HOME") or Path(os.environ["LOCALAPPDATA"]) / "Android" / "Sdk")
        base = sdk / "ndk" / "28.2.13676358"
    host = {"win32": "windows-x86_64", "darwin": "darwin-x86_64"}.get(sys.platform, "linux-x86_64")
    return Path(base) / "toolchains" / "llvm" / "prebuilt" / host / "bin"


EXE = ".exe" if sys.platform == "win32" else ""
CLANG = str(ndk_bin() / f"clang{EXE}")
AR = str(ndk_bin() / f"llvm-ar{EXE}")


def game_cflags() -> list[str]:
    """The upstream flags, without the ones that are the i686 target's."""
    out = []
    for f in bg.GAME_CFLAGS:
        if f.startswith("--target=") or f in ("-mno-sse", "-mno-mmx", "-fdata-sections"):
            continue
        out.append(f)
    return [f"--target={TARGET}", *ARM_FLAGS, *out, "-mfpu=none", "-mfloat-abi=soft"]  # integers only: crash.c
    # carries out the loads and stores it knows, which leaves the vector ones out


def run(cmd: list, **kw) -> None:
    proc = subprocess.run([str(c) for c in cmd], capture_output=True, text=True, errors="replace", **kw)
    if proc.returncode:
        sys.stderr.write((proc.stdout + proc.stderr)[-6000:])
        raise SystemExit(f"command failed: {' '.join(map(str, cmd[:4]))} ... {cmd[-1]}")


def pmap(fn, items):
    with concurrent.futures.ThreadPoolExecutor(JOBS) as pool:
        return list(pool.map(fn, items))


# --------------------------------------------------------------------------
# C to IR

# MSVC accepts a static function first used undeclared; elsewhere clang needs
# the extension named.
MS_UNITS = {"gameplay/item_sort", "rooms/shelter_b3_dumping_hole/shelter_b3_dumping_hole_2"}


# Changes to the game's code made on a copy: the submodule stays as it came.
# A movie's frame starts at its first column. The count was only cleared by the
# last column of the frame before: cut short (a movie skipped, or a device too
# busy), every frame after it came out shifted, to the end of the movie.
FIXES = {
    "stream.c": [(
        # After DecDCTin, which waits for the columns still to come.
        "MDEC_IMAGE_MODE_RGB16 : _gStreamMovieDisplayMode);\n",
        "MDEC_IMAGE_MODE_RGB16 : _gStreamMovieDisplayMode);\n    _gMdecMovieUploadedStripCount = 0;\n",
    )],
}


def fixed_source(original: Path) -> Path:
    """`original`, or its changed copy if FIXES names it."""
    fixes = FIXES.get(original.name) if original.parent.name == "main" else None
    if not fixes:
        return original
    text = original.read_text(encoding="utf-8")
    for old, new in fixes:
        if text.count(old) != 1:
            raise SystemExit(f"{original}: the code to fix is not there once; see FIXES")
        text = text.replace(old, new)
    copy = OUT / "src" / original.name
    copy.parent.mkdir(parents=True, exist_ok=True)
    if not copy.exists() or copy.read_text(encoding="utf-8") != text:
        copy.write_text(text, encoding="utf-8", newline="\n")
    return copy


def emit_ir(unit: dict, keep: list[str], cflags: list[str], stamp: Path) -> bool:
    out = IR_DIR / f"{unit['object']}.ll"
    dep = out.with_suffix(".d")
    upstream = (bg.DECOMP / unit["source"]).resolve()
    original = fixed_source(upstream)
    if original != upstream:
        unit = {**unit, "source": str(original)}
        cflags = [*cflags, "-iquote", str(upstream.parent)]
    if dep.exists() and not bg.outdated(out, [original, stamp, *bg.depfile_deps(dep)]):
        return False
    out.parent.mkdir(parents=True, exist_ok=True)
    cmd = [CLANG, *cflags, *(f"-I{p}" for p in bg.INCLUDES)]
    cmd += [f"-D{n}" if v is None else f"-D{n}={v}" for n, v in unit["defines"].items()]
    if unit["object"] in MS_UNITS:
        cmd.append("-fms-extensions")
    pre = subprocess.run([*cmd, "-E", "-P", str(original)], cwd=bg.DECOMP, capture_output=True, text=True,
                         errors="replace").stdout
    words = set(re.findall(r"[A-Za-z_]\w*", pre))
    src = bg.wrapper_source(unit, [n for n in keep if n in words])
    run([*cmd, "-S", "-emit-llvm", "-Xclang", "-disable-llvm-passes", "-MD", "-MF", dep, "-o", out, src],
        cwd=bg.DECOMP)
    return True


# --------------------------------------------------------------------------
# IR rewriting

TOKEN_RE = re.compile(r'c"(?:[^"\\]|\\.)*"|!"(?:[^"\\]|\\.)*"|@"(?:[^"\\]|\\.)*"|@[-\w$.]+')
GLOBAL_RE = re.compile(r'^(@"(?:[^"\\]|\\.)*"|@[-\w$.]+) = (.*)$')
LOCAL_LINKAGE = re.compile(r"\b(internal|private)\b")
INT_RE = re.compile(r"\bi32 (\d+)\b")


def ir_name(token: str) -> str:
    name = token[1:]
    if name.startswith('"'):
        name = name[1:-1]
        if name.startswith("\\01"):
            name = name[3:]
    return name


def ir_ref(name: str) -> str:
    return f"@{name}" if re.fullmatch(r"[-\w$.]+", name) else f'@"{name}"'


class IrUnit:
    """What a unit's IR defines and references."""

    def __init__(self, path: Path):
        self.lines = path.read_text(encoding="utf-8").splitlines()
        self.defs: dict[str, tuple[bool, bool]] = {}  # name -> (is code, is external)
        self.private: set[str] = set()
        self.called: set[str] = set()
        self.taken: set[str] = set()
        for line in self.lines:
            if line.startswith("define "):
                m = next(m for m in TOKEN_RE.finditer(line) if line[m.end():m.end() + 1] == "(")
                self.defs[ir_name(m.group())] = (True, not LOCAL_LINKAGE.search(line[:m.start()]))
            elif m := GLOBAL_RE.match(line):
                name, rest = ir_name(m.group(1)), m.group(2)
                head = rest.split("{")[0].split("[")[0]
                if re.search(r"\bprivate\b", head):
                    self.private.add(name)
                elif not re.search(r"\bexternal\b", head):
                    self.defs[name] = (False, not LOCAL_LINKAGE.search(head))
        for line in self.lines:
            if line.startswith("declare "):
                continue
            g = GLOBAL_RE.match(line)
            for m in TOKEN_RE.finditer(line, g.end(1) if g else 0):
                if m.group()[0] != "@":
                    continue
                name = ir_name(m.group())
                if line[m.end():m.end() + 1] == "(":
                    if not line.startswith("define "):
                        self.called.add(name)
                else:
                    self.taken.add(name)


def skipped(name: str) -> bool:
    return name.startswith("llvm.") or name in ("pc_keep_statics",)


class IrLinker(pclink.Linker):
    """The upstream symbol resolution, over IR units instead of objects."""

    def __init__(self, units: list[dict]):
        self.units = units
        self.route_calls = False
        images = sorted({img for u in units for img in u["overlays"]})
        self.elf = {i: pclink.ImageSymbols(pclink.elf_symbols(i)) for i in images}
        self.ir = {u["object"]: IrUnit(IR_DIR / f"{u['object']}.ll") for u in units}
        self.native = collections.defaultdict(set)
        for u in units:
            for name, (_code, external) in self.ir[u["object"]].defs.items():
                if external and not skipped(name):
                    self.native[name].update(u["overlays"])

    def rewrite(self, unit: dict, image: str) -> tuple[pclink.Result, Path]:
        ir = self.ir[unit["object"]]
        res = pclink.Result(image, unit["object"])
        stem = Path(unit["object"]).name
        elf = self.elf[image]
        call: dict[str, str] = {}     # callee name -> native symbol
        address: dict[str, int] = {}  # name -> the address its uses become
        promoted: set[str] = set()    # functions made external
        dropped: set[str] = {"pc_keep_statics", "llvm.used", "llvm.compiler.used"}

        for name, (is_code, external) in ir.defs.items():
            if skipped(name):
                continue
            info = elf.lookup(name, stem)
            if info is not None and not info.is_abs:
                addr = info.addr
            elif external and (addr := self.fallback_address(name, image)) is not None:
                pass
            else:
                if external:
                    res.unmapped_defs.append(name)
                continue
            address[name] = addr
            if is_code:
                fn = pclink.native_fn(image, addr, name)
                call[name] = fn[1:]
                promoted.add(name)
                res.thunks.append((addr, fn))
            else:
                dropped.add(name)

        for name in (ir.called | ir.taken) - ir.defs.keys() - ir.private:
            if skipped(name):
                continue
            addr = self.address_anywhere(name, image)
            owners = self.native.get(name, set())
            if name in ir.called:
                if image in owners and addr is not None:
                    call[name] = pclink.native_fn(image, self.elf[image].address(name), name)[1:]
                elif pclink.MAIN in owners and self.elf[pclink.MAIN].address(name) is not None:
                    call[name] = pclink.native_fn(pclink.MAIN, self.elf[pclink.MAIN].address(name), name)[1:]
                elif addr is not None and (owners or self.is_import_only(name, image)):
                    call[name] = pclink.pcjmp_sym(addr)[1:]
                    res.jumps.add(addr)
                elif self.elf[pclink.MAIN].lookup(name) is not None:
                    call[name] = pclink.runtime_fn(name)[1:]
                    res.runtime.add(name)
                if name in ir.taken and name in call:
                    if addr is None:
                        res.unresolved.add(name)
                    else:
                        address[name] = addr
            elif addr is not None:
                address[name] = addr
                dropped.add(name)
            elif self.elf[pclink.MAIN].lookup(name) is not None or owners:
                res.unresolved.add(name)

        defined = {call[n] for n in promoted}
        declared: set[str] = set()

        def token(m: re.Match) -> str:
            tok = m.group()
            if tok[0] != "@":
                return tok
            name = ir_name(tok)
            if m.string[m.end():m.end() + 1] == "(":
                return ir_ref(call[name]) if name in call else tok
            if name in address:
                return f"inttoptr (i32 {address[name] - (1 << 32)} to ptr)"
            return tok

        def spad(m: re.Match) -> str:
            v = int(m.group(1))
            return f"i32 {v - SPAD_OLD + SPAD_BASE}" if SPAD_OLD <= v < SPAD_OLD + SPAD_SIZE else m.group()

        out = []
        for line in ir.lines:
            g = GLOBAL_RE.match(line)
            if g and ir_name(g.group(1)) in dropped:
                continue
            if g:
                line = line[:g.end(1)] + TOKEN_RE.sub(token, line[g.end(1):])
            elif line.startswith("declare "):
                line = TOKEN_RE.sub(token, line)
                name = next(ir_name(m.group()) for m in TOKEN_RE.finditer(line) if line[m.end():m.end() + 1] == "(")
                if name in defined or name in declared:
                    continue
                declared.add(name)
            else:
                line = TOKEN_RE.sub(token, line)
                if line.startswith("define "):
                    at = next(m for m in TOKEN_RE.finditer(line) if line[m.end():m.end() + 1] == "(")
                    if ir_name(at.group()) in defined:
                        line = re.sub(r"^define (internal )?", "define ", line)
                        line = re.sub(r"^define (?!hidden)(dso_local )?", "define hidden ", line)
                        at = next(m for m in TOKEN_RE.finditer(line) if line[m.end():m.end() + 1] == "(")
                    # Callers with another prototype may leave the upper bits
                    # of a narrow argument as they are: the callee extends it.
                    line = line[:at.end()] + re.sub(r"\b(signext|zeroext) ", "", line[at.end():])
                elif " call " in line or line.lstrip().startswith("call "):
                    head, sep, tail = line.partition("call ")
                    line = head + sep + re.sub(r"^((?:\w+ )*?)(?:signext|zeroext) ", r"\1", tail, count=1)
            if "528482" in line or "528483" in line:
                line = INT_RE.sub(spad, line)
            out.append(line)

        path = LINK_DIR / "ir" / image / f"{unit['object']}.ll"
        path.parent.mkdir(parents=True, exist_ok=True)
        text = "\n".join(out) + "\n"
        if not path.exists() or path.read_text(encoding="utf-8") != text:
            path.write_text(text, encoding="utf-8", newline="\n")
        return res, path


def compile_ir(ll: Path) -> Path:
    obj = OBJ_DIR / ll.relative_to(LINK_DIR / "ir").with_suffix(".o")
    if bg.outdated(obj, [ll]):
        obj.parent.mkdir(parents=True, exist_ok=True)
        run([CLANG, f"--target={TARGET}", *ARM_FLAGS, "-O2", "-fwrapv", "-w", "-x", "ir", "-c", ll, "-o", obj])
    return obj


# --------------------------------------------------------------------------
# Generated runtime sources


def generated_sources(results: list, linker: IrLinker) -> None:
    pclink.LINK_DIR = LINK_DIR
    pclink.write_outputs(results, linker)
    (LINK_DIR / "psx_abs.s").unlink()
    with open(LINK_DIR / "jumps.S", "w", newline="\n") as f:
        f.write("@ GENERATED by build_game_arm.py: calls into other PlayStation images,\n"
                "@ through dispatch.S. ip is free at a call.\n    .syntax unified\n    .arm\n    .text\n")
        for a in sorted({a for r in results for a in r.jumps}):
            f.write(f"    .globl pcjmp_{a:08X}\n    .hidden pcjmp_{a:08X}\n    .type pcjmp_{a:08X}, %function\n"
                    f"pcjmp_{a:08X}:\n    movw ip, #0x{a & 0xFFFF:X}\n    movt ip, #0x{a >> 16:X}\n"
                    f"    b pc_psx_dispatch\n")
        f.write('    .section .note.GNU-stack,"",%progbits\n')
    stubs = LINK_DIR / "pcrt_stubs.c"
    text = stubs.read_text(encoding="utf-8")
    text = re.sub(r'#pragma comment\(linker, "/alternatename:_(\w+)=_(\w+)"\)',
                  r'__asm__(".weak \1\\n.hidden \1\\n.type \1, %function\\n.set \1, \2");', text)
    stubs.write_text(text, encoding="utf-8", newline="\n")


# Written for Windows; android/native/c has their Android versions.
REPLACED = {"memory.c", "crash.c", "ubsan.c"}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--clean", action="store_true")
    args = parser.parse_args()
    if args.clean:
        shutil.rmtree(OUT, ignore_errors=True)
    for d in (IR_DIR, OBJ_DIR, LINK_DIR, GAME_DIR):
        d.mkdir(parents=True, exist_ok=True)

    print("[1/5] units and headers")
    run([sys.executable, ROOT / "tools" / "gen_units.py"])
    run([sys.executable, ROOT / "tools" / "gen_port_headers.py"])
    units = json.loads((bg.BUILD / "units.json").read_text())
    keep = bg.static_functions(units)
    units, keep = bg.add_port_units(units, keep)

    print("[2/5] C to IR")
    cflags = game_cflags()
    stamp = IR_DIR / "cflags.txt"
    signature = " ".join([*cflags, *map(str, bg.INCLUDES)])
    if not stamp.exists() or stamp.read_text() != signature:
        stamp.write_text(signature)
    done = pmap(lambda u: emit_ir(u, keep[u["object"]], cflags, stamp), units)
    print(f"      {sum(done)} of {len(units)} units")
    bg.OBJ_DIR = IR_DIR
    bg.check_no_sdk_headers()

    print("[3/5] symbols")
    linker = IrLinker(units)
    pairs = [linker.rewrite(u, img) for u in units for img in u["overlays"]]
    results = [p[0] for p in pairs]
    generated_sources(results, linker)
    print("      " + (LINK_DIR / "report.txt").read_text().split("\n\n")[0].replace("\n", "\n      "))

    print("[4/5] ARM code")
    objects = pmap(compile_ir, [p[1] for p in pairs])

    print("[5/5] runtime and archive")
    own = ROOT / "android" / "native" / "c"
    flags = [f"--target={TARGET}", *ARM_FLAGS, "-O2", "-Wall", "-Wextra", "-Wno-unused-parameter",
             "-Wno-deprecated-non-prototype", f"-I{own}", f"-I{ROOT / 'port' / 'include'}"]
    sources = [LINK_DIR / "jumps.S", LINK_DIR / "thunks.c", LINK_DIR / "pcrt_stubs.c",
               *(s for s in sorted((ROOT / "port" / "src").glob("*.c")) if s.name not in REPLACED),
               *sorted(own.glob("*.c")), *sorted(own.glob("*.S"))]

    def compile_runtime(src: Path) -> Path:
        obj = GAME_DIR / f"{src.stem}.o"
        run([CLANG, *flags, "-c", src, "-o", obj])
        return obj

    objects += pmap(compile_runtime, sources)
    lib = GAME_DIR / "libpe2game.a"
    lib.unlink(missing_ok=True)
    rsp = GAME_DIR / "pe2game.rsp"
    rsp.write_text("\n".join(f'"{o.as_posix()}"' for o in objects), encoding="utf-8")
    run([AR, "rcs", lib, f"@{rsp}"])
    print(f"      {lib} ({len(objects)} objects, {lib.stat().st_size // 1024} KiB)")


if __name__ == "__main__":
    main()
