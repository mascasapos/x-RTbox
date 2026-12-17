#!/usr/bin/env python3
"""Genera los graficos del programa de la placa (se ejecuta en el ordenador, no en la placa).

  kanji.h   el kanji 暴 con su brillo, como mapa de intensidad de 8 bits (0 negro, 255 color pleno)
  cifras.h  las cifras y el % de la bateria, con suavizado (8 bits por pixel)

Uso: python3 generar_graficos.py <carpeta del programa>
Fuentes: Noto Sans CJK JP Black (kanji) y DejaVu Sans Bold (cifras).
"""
import sys
from PIL import Image, ImageDraw, ImageFont, ImageFilter, ImageChops

CJK = "/usr/share/fonts/opentype/noto/NotoSansCJK-Black.ttc"
LATIN = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
KANJI = "暴"
LADO = 212          # mapa del kanji con su brillo (pixeles)
ALTO_GLIFO = 156    # alto del trazo del kanji
CIFRAS = "0123456789%-"
ALTO_CIFRA = 18


def fuente_jp(tam):
    for i in range(12):
        try:
            f = ImageFont.truetype(CJK, tam, index=i)
        except OSError:
            break
        fam = f.getname()[0]
        if "JP" in fam:
            return f
    return ImageFont.truetype(CJK, tam, index=0)


def kanji():
    # tamano de letra para que el trazo mida ALTO_GLIFO
    tam = ALTO_GLIFO
    for _ in range(6):
        f = fuente_jp(tam)
        x0, y0, x1, y1 = f.getbbox(KANJI)
        tam = int(round(tam * ALTO_GLIFO / (y1 - y0)))
    f = fuente_jp(tam)
    x0, y0, x1, y1 = f.getbbox(KANJI)
    nucleo = Image.new("L", (LADO, LADO), 0)
    d = ImageDraw.Draw(nucleo)
    d.text(((LADO - (x1 - x0)) / 2 - x0, (LADO - (y1 - y0)) / 2 - y0), KANJI, font=f, fill=255)
    # brillo de fosforo: dos desenfoques (cerca y lejos), mas flojos que el trazo
    cerca = nucleo.filter(ImageFilter.GaussianBlur(3)).point(lambda v: int(v * 0.65))
    lejos = nucleo.filter(ImageFilter.GaussianBlur(9)).point(lambda v: int(v * 0.45))
    brillo = ImageChops.lighter(cerca, lejos)
    img = ImageChops.lighter(nucleo, brillo)
    return img, tam


def cifras():
    f = ImageFont.truetype(LATIN, 22)
    glifos = []
    for c in CIFRAS:
        x0, y0, x1, y1 = f.getbbox(c)
        an = f.getlength(c)
        glifos.append((c, f, x0, x1, an))
    # alto comun: de lo mas alto a lo mas bajo de las cifras
    top = min(g[1].getbbox("0123456789%")[1] for g in glifos)
    bot = max(g[1].getbbox("0123456789%")[3] for g in glifos)
    escala = ALTO_CIFRA / (bot - top)
    f = ImageFont.truetype(LATIN, int(round(22 * escala)))
    top = f.getbbox("0123456789%")[1]
    bot = f.getbbox("0123456789%")[3]
    alto = bot - top
    salida = []
    for c in CIFRAS:
        an = int(round(f.getlength(c)))
        im = Image.new("L", (an + 2, alto), 0)
        ImageDraw.Draw(im).text((1, -top), c, font=f, fill=255)
        salida.append((c, im))
    return salida, alto


def bytes_c(datos, por_linea=24):
    filas = []
    for i in range(0, len(datos), por_linea):
        filas.append("  " + ",".join(str(b) for b in datos[i:i + por_linea]) + ",")
    return "\n".join(filas)


def main():
    out = sys.argv[1] if len(sys.argv) > 1 else "."
    img, tam = kanji()
    datos = list(img.get_flattened_data())
    with open(f"{out}/kanji.h", "w", encoding="utf-8") as h:
        h.write("// Generado por herramientas/generar_graficos.py: kanji 暴 (Noto Sans CJK JP Black, %d px) con brillo.\n" % tam)
        h.write("// Intensidad de 8 bits por pixel: 0 = negro, 255 = naranja pleno.\n#pragma once\n#include <stdint.h>\n")
        h.write("#define KANJI_W %d\n#define KANJI_H %d\n" % (LADO, LADO))
        h.write("static const uint8_t kKanji[KANJI_W * KANJI_H] = {\n%s\n};\n" % bytes_c(datos))
    img.save(f"{out}/../../herramientas/kanji_vista.png")
    glifos, alto = cifras()
    with open(f"{out}/cifras.h", "w", encoding="utf-8") as h:
        h.write("// Generado por herramientas/generar_graficos.py: cifras de la bateria (DejaVu Sans Bold).\n#pragma once\n#include <stdint.h>\n")
        h.write("#define CIFRA_H %d\n" % alto)
        h.write("struct Cifra { char c; uint8_t w; uint16_t off; };\n")
        off = 0
        tabla, pix = [], []
        for c, im in glifos:
            tabla.append("  {'%s', %d, %d}," % (c, im.width, off))
            pix += list(im.get_flattened_data())
            off += im.width * im.height
        h.write("static const Cifra kCifras[] = {\n%s\n};\n" % "\n".join(tabla))
        h.write("static const uint8_t kCifraPix[%d] = {\n%s\n};\n" % (len(pix), bytes_c(pix)))
    print("kanji %dx%d (letra %d px), cifras de %d px de alto" % (LADO, LADO, tam, alto))


if __name__ == "__main__":
    main()
