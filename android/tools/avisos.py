#!/usr/bin/env python3
"""Escreve android/licencas/bibliotecas.txt: as licencas das bibliotecas Rust que vao na libpe2.so. Usa a ferramenta do
projeto de origem (tools/third_party.py) com as dependencias de android/native. Rode quando elas mudarem."""
import sys
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(RAIZ / "tools"))
import third_party  # noqa: E402

third_party.ROOT = RAIZ / "android/native"
third_party.TARGET = "armv7-linux-androideabi"
third_party.SHIPPED = ("pe2-android", "cpal", "gilrs", "winit", "windows-sys")  # os quatro ultimos sao os de shims/
saida = RAIZ / "android/licencas/bibliotecas.txt"
sys.argv = [sys.argv[0], str(saida)]
if third_party.main():
    sys.exit(1)
texto = saida.read_text(encoding="utf-8")
texto = texto.replace("Third-party notices for pe2.exe and pe2-lang-import.exe\n" + "=" * 56, "Third-party notices for libpe2.so\n" + "=" * 33)
texto = texto.replace("pe2.exe and pe2-lang-import.exe are built", "libpe2.so is built")
saida.write_text(texto, encoding="utf-8", newline="\n")
