#!/usr/bin/env python3
"""Gera o icone do app: "PE II" em branco sobre dois tracos verde-agua cruzados e uma elipse dupla (nenhuma arte do jogo). Usa Pillow."""
import math
import pathlib
from PIL import Image, ImageDraw, ImageFilter, ImageFont

RES = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/res"
FONTE = pathlib.Path(__file__).resolve().parents[2] / "crates/pe2-host/res/fonts/DejaVuSans-Bold.ttf"
N = 768
M = N // 2


def mistura(a, b, f):
    return tuple(int(x + (y - x) * f) for x, y in zip(a, b))


def main():
    im = Image.new("RGB", (N, N))
    for y in range(N):
        ImageDraw.Draw(im).line((0, y, N, y), fill=mistura((9, 40, 35), (0, 5, 4), y / (N - 1)))

    # Os dois tracos se cruzam como uma helice, mais grossos no meio
    tracos = Image.new("RGBA", (N, N))
    d = ImageDraw.Draw(tracos)
    for lado, escura, clara in ((-1, (12, 84, 74), (47, 181, 158)), (1, (47, 181, 158), (106, 240, 214))):
        for i in range(1401):
            f = i / 1400
            x = 50 + 668 * f
            y = M + lado * 215 * math.cos(f * math.tau * .75 + .25)
            r = 9 + 31 * math.sin(f * math.pi) * (.75 + .25 * math.sin(f * 15 + lado))
            d.ellipse((x - r, y - r, x + r, y + r), fill=mistura(escura, clara, (.5 + .5 * math.sin(f * 10 + lado)) * .8) + (255,))
    brilho = tracos.getchannel("A").filter(ImageFilter.GaussianBlur(40)).point(lambda v: int(v * .45))
    im.paste((47, 181, 158), mask=brilho)
    im.paste(tracos, mask=tracos.getchannel("A"))

    elipse = Image.new("L", (N, N))
    d = ImageDraw.Draw(elipse)
    d.ellipse((M - 215, M - 335, M + 215, M + 335), outline=255, width=13)
    d.ellipse((M - 186, M - 322, M + 204, M + 306), outline=190, width=8)
    im.paste((255, 255, 255), mask=elipse.rotate(24, Image.BICUBIC))

    nome, contorno = Image.new("L", (N, N)), Image.new("L", (N, N))
    letra = ImageFont.truetype(str(FONTE), 250)
    for camada, mais in ((contorno, 15), (nome, 0)):
        d = ImageDraw.Draw(camada)
        x = M - (d.textlength("PE", letra) + 30 + 126) / 2
        d.text((x, M), "PE", 255, letra, "lm", stroke_width=mais)
        x += d.textlength("PE", letra) + 30
        for traco in (x, x + 76):
            d.rectangle((traco - mais, M - 91 - mais, traco + 50 + mais, M + 91 + mais), fill=255)
    im.paste((0, 8, 7), mask=contorno)
    im.paste((255, 255, 255), mask=nome)

    forma = Image.new("L", (N, N))
    ImageDraw.Draw(forma).rounded_rectangle((0, 0, N - 1, N - 1), 150, fill=255)
    im.putalpha(forma)
    for pasta, lado in (("mipmap-xhdpi", 96), ("mipmap-xxxhdpi", 192)):
        im.resize((lado, lado), Image.LANCZOS).save(RES / pasta / "ic_launcher.png", optimize=True)
    return im


if __name__ == "__main__":
    main()
