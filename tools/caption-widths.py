#!/usr/bin/env python3
"""Writes core/.../text/CaptionWidthTables.kt: the advance widths of the built-in caption fonts.

Run after a font in fonts/ changes: python3 tools/caption-widths.py (needs fontTools). CaptionWidthTablesTest reads
the same fonts with the Kotlin reader (FontWidths) and fails when this file is out of date.
"""
import base64, io, os
from fontTools.ttLib import TTFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "core/src/commonMain/kotlin/io/github/alalkipgen/autoflow/core/text/CaptionWidthTables.kt")
FONTS = [("PYIDAUNGSU", "Pyidaungsu-Regular.ttf.b64"), ("NOTO_SANS_MYANMAR", "NotoSansMyanmar-Regular.ttf.b64")]
RANGES = [(0x20, 0x7E), (0xA0, 0xFF), (0x1000, 0x109F), (0x2000, 0x206F), (0x2190, 0x21FF), (0x2600, 0x266F), (0xA9E0, 0xA9FF), (0xAA60, 0xAA7F)]


def table(name, file):
    font = TTFont(io.BytesIO(base64.b64decode(open(os.path.join(ROOT, "fonts", file), "rb").read())))
    cmap = font.getBestCmap()
    hmtx = font["hmtx"].metrics
    os2 = font["OS/2"]
    ranges = []
    for lo, hi in RANGES:
        adv = [str(hmtx[cmap[c]][0]) if c in cmap else "-1" for c in range(lo, hi + 1)]
        ranges.append(f'            CaptionWidths.Range(0x{lo:04X}, "{" ".join(adv)}"),')
    return (f"    val {name} = CaptionWidths(\n        unitsPerEm = {font['head'].unitsPerEm}, lineUnits = {os2.usWinAscent + os2.usWinDescent},\n"
            f"        ranges = listOf(\n" + "\n".join(ranges) + "\n        ),\n    )\n")


with open(OUT, "w") as f:
    f.write("package io.github.alalkipgen.autoflow.core.text\n\n")
    f.write("/** Written by tools/caption-widths.py from the built-in fonts in fonts/; do not edit by hand. */\n")
    f.write("internal object CaptionWidthTables {\n")
    f.write("\n".join(table(n, p) for n, p in FONTS))
    f.write("}\n")
print(OUT)
