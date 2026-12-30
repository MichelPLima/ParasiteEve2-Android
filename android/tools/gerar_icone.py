#!/usr/bin/env python3
"""Gera o icone do app: um "II" incandescente cortado por uma helice de metal, sobre preto (nenhuma arte do jogo). Usa Pillow."""
import math
import pathlib
from PIL import Image, ImageDraw, ImageFilter

RES = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/res"
N = 768


def degrade(cores):
    im = Image.new("RGB", (1, N))
    for y in range(N):
        t = y / (N - 1) * (len(cores) - 1)
        i = min(int(t), len(cores) - 2)
        im.putpixel((0, y), tuple(int(a + (b - a) * (t - i)) for a, b in zip(cores[i], cores[i + 1])))
    return im.resize((N, N))


def main():
    dois = Image.new("L", (N, N))
    d = ImageDraw.Draw(dois)
    for x in (270, 498):
        d.rectangle((x - 48, 130, x + 48, 638), fill=255)
        for y in (130, 638):
            d.rectangle((x - 92, y - 20, x + 92, y + 20), fill=255)
    im = degrade([(34, 12, 10), (12, 10, 12), (6, 7, 9)])
    im.paste((240, 84, 26), mask=dois.filter(ImageFilter.GaussianBlur(46)).point(lambda v: int(v * .8)))
    im.paste(degrade([(120, 22, 8), (244, 110, 40), (244, 110, 40), (96, 16, 8)]), mask=dois)

    # A helice: duas fitas que se cruzam e os degraus entre elas
    pontos = [(x, math.sin((x - 60) / 648 * math.tau * 1.25)) for x in range(60, 709, 3)]
    fita = lambda s: [(x, 384 + s * 84 * y) for x, y in pontos]
    sombra, metal = Image.new("L", (N, N)), Image.new("L", (N, N))
    for camada, mais in ((sombra, 20), (metal, 0)):
        c = ImageDraw.Draw(camada)
        for x, y in pontos[6::13]:
            c.line((x, 384 - 84 * y, x, 384 + 84 * y), fill=255, width=11 + mais)
        for s in (1, -1):
            for x, y in fita(s):
                r = (24 + mais) / 2 + 3
                c.ellipse((x - r, y - r, x + r, y + r), fill=255)
    im.paste((8, 7, 8), mask=sombra)
    im.paste(degrade([(255, 255, 255), (236, 242, 246), (150, 166, 176), (222, 230, 234), (110, 124, 134)]), mask=metal)

    forma = Image.new("L", (N, N))
    ImageDraw.Draw(forma).rounded_rectangle((0, 0, N - 1, N - 1), 150, fill=255)
    im.putalpha(forma)
    for pasta, lado in (("mipmap-xhdpi", 96), ("mipmap-xxxhdpi", 192)):
        im.resize((lado, lado), Image.LANCZOS).save(RES / pasta / "ic_launcher.png", optimize=True)
    return im


if __name__ == "__main__":
    main()
