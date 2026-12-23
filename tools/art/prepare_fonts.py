"""Build Kinbrava Pixel from the vendored Jersey 10 face (SIL OFL).
Run with uv run --with fonttools tools/art/prepare_fonts.py, then install_art.py.
Sources: https://github.com/google/fonts/tree/main/ofl/jersey10.
"""
from pathlib import Path

from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.ttLib import TTFont

ROOT = Path(__file__).resolve().parents[2] / "art" / "fonts"


# Seven scanlines per glyph, high bit on the left. Use block steps large
# enough to survive downscaling on a card. B has a straight stem, 8 a
# pinched waist, 6 an open hook and 5 a square shoulder.
ARCADE = {
    "A": "1c 36 63 63 7f 63 63",
    "B": "7e 63 63 7e 63 63 7e",
    "C": "1e 33 60 60 60 33 1e",
    "D": "7c 66 63 63 63 66 7c",
    "E": "7f 60 60 7e 60 60 7f",
    "F": "7f 60 60 7e 60 60 60",
    "G": "1e 33 60 6f 63 33 1e",
    "H": "63 63 63 7f 63 63 63",
    "I": "3c 18 18 18 18 18 3c",
    "J": "0f 03 03 03 63 63 3e",
    "K": "63 66 6c 78 6c 66 63",
    "L": "60 60 60 60 60 60 7e",
    "M": "63 77 7f 6b 63 63 63",
    "N": "63 73 7b 7f 6f 67 63",
    "O": "3e 63 63 63 63 63 3e",
    "P": "7e 63 63 7e 60 60 60",
    "Q": "3e 63 63 63 6b 66 3b",
    "R": "7e 63 63 7e 6c 66 63",
    "S": "3e 63 60 3e 03 63 3e",
    "T": "7e 18 18 18 18 18 18",
    "U": "63 63 63 63 63 63 3e",
    "V": "63 63 63 63 36 36 1c",
    "W": "63 63 63 6b 7f 77 63",
    "X": "63 63 36 1c 36 63 63",
    "Y": "66 66 66 3c 18 18 18",
    "Z": "7f 03 06 0c 18 30 7f",
    "0": "1c 36 63 6b 63 36 1c",
    "1": "18 38 18 18 18 18 7e",
    "2": "3e 63 03 0e 38 60 7f",
    "3": "7e 03 03 1e 03 03 7e",
    "4": "06 0e 1e 36 66 7f 06",
    "5": "7f 60 60 7e 03 03 7e",
    "6": "0e 18 30 7e 63 63 3e",
    "7": "7f 03 06 0c 18 18 18",
    "8": "1c 36 36 3e 63 63 3e",
    "9": "3e 63 63 3f 06 0c 38",
}


def draw_arcade(font, char, rows, bold):
    # Trace the outer edges only. Adjacent rectangles rasterized separately
    # would leave fine seams at fractional sizes.
    cells = {(x, 6 - y) for y, row in enumerate(bytes.fromhex(rows))
             for x in range(7) if row & (64 >> x)}
    left = min(x for x, y in cells)
    width = max(x for x, y in cells) - left + 1
    step = 78 if bold else 75
    advance = (7 if char.isdigit() else width) * step + 90
    offset = (advance - width * step - 75) // 2
    edges = set()
    for x, y in cells:
        square = [(x, y), (x, y + 1), (x + 1, y + 1), (x + 1, y)]
        for a, b in zip(square, square[1:] + square[:1]):
            if (b, a) in edges:
                edges.remove((b, a))
            else:
                edges.add((a, b))

    def point(p):
        return (p[0] - left) * step + offset, round(p[1] * 750 / 7)

    pen = TTGlyphPen(None)
    while edges:
        a, b = min(edges)
        pen.moveTo(point(a))
        start = a
        while True:
            edges.remove((a, b))
            if b == start:
                break
            dx, dy = b[0] - a[0], b[1] - a[1]
            # Turn right at corners shared by diagonally touching pixels.
            for u, v in ((dy, -dx), (dx, dy), (-dy, dx)):
                c = b[0] + u, b[1] + v
                if (b, c) in edges:
                    if (u, v) != (dx, dy):
                        pen.lineTo(point(b))
                    a, b = b, c
                    break
        pen.closePath()
    name = font.getBestCmap()[ord(char)]
    font["glyf"][name] = pen.glyph()
    font["hmtx"][name] = advance, offset


def prepare(weight):
    font = TTFont(ROOT / "jersey/Jersey10-Regular.ttf", recalcTimestamp=False)
    font["head"].unitsPerEm = 1152
    for char, rows in ARCADE.items():
        if weight == "Bold" or char.isdigit() or char == "B":
            draw_arcade(font, char, rows, weight == "Bold")

    family = "Kinbrava Pixel"
    ps = "KinbravaPixel-" + weight
    names = {1: family, 2: weight, 3: "1.000;KNBR;" + ps, 4: family + " " + weight,
             5: "Version 1.000", 6: ps}
    for record in font["name"].names:
        if record.nameID in names:
            record.string = names[record.nameID].encode(record.getEncoding())
    font["head"].fontRevision = 1.0
    if weight == "Bold":
        font["head"].macStyle |= 1
        font["OS/2"].usWeightClass = 700
        font["OS/2"].fsSelection = (font["OS/2"].fsSelection & ~64) | 32
    font.save(ROOT / (ps + ".ttf"))


if __name__ == "__main__":
    prepare("Regular")
    prepare("Bold")
