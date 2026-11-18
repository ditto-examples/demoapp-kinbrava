#!/usr/bin/env python3
"""Erase the ink vines and runes PixelLab drew inside the spellbook page frame (they cluttered the
page). Keeps the leather border (brown) and the gold corner clasps; makes grey/dark ink pixels inside
the border transparent (everything between the leather edge and the clasps), so the app's
parchment shows through.

  tools/art/clean_page.py art/ui/spellbook_page_original.png art/ui/spellbook_page.png
"""
import os, struct, sys, zlib
exec(open(os.path.join(os.path.dirname(__file__), 'contact.py')).read().split("art_set = sys.argv[1]")[0])  # read_png

src, dst = sys.argv[1], sys.argv[2]
w, h, bpp, rows = read_png(src)
assert bpp == 4
border = 24     # leather edge thickness (px)
corner = 70     # gold clasp squares (px), left untouched
out = []
erased = 0
for y in range(h):
    row = bytearray(rows[y])
    for x in range(w):
        in_corner = (x < corner or x >= w - corner) and (y < corner or y >= h - corner)
        inside = border <= x < w - border and border <= y < h - border
        if not inside or row[x * 4 + 3] == 0:
            continue
        if in_corner:
            # Beside the clasps: keep the gold and leather (warm, saturated), erase grey ink.
            r, g, b = row[x * 4], row[x * 4 + 1], row[x * 4 + 2]
            if r > b + 25 and r > 70 and max(r, g, b) - min(r, g, b) >= 30:
                continue
        # Everything inside the leather edge, outside the clasps, is margin decoration: erase it.
        row[x * 4:x * 4 + 4] = b'\x00\x00\x00\x00'
        erased += 1
    out.append(bytes(row))
# Last pass: keep only pixels connected to the page's outer edge (leather + clasps); stray ink
# specks left beside the clasps are islands, so they go too.
from collections import deque
rows2 = [bytearray(r) for r in out]
opaque = lambda x, y: rows2[y][x * 4 + 3] > 0
seen = [[False] * w for _ in range(h)]
queue = deque((x, y) for y in range(h) for x in range(w) if (x in (0, w - 1) or y in (0, h - 1)) and opaque(x, y))
for x, y in queue: seen[y][x] = True
while queue:
    x, y = queue.popleft()
    for dx in (-1, 0, 1):
        for dy in (-1, 0, 1):
            nx, ny = x + dx, y + dy
            if 0 <= nx < w and 0 <= ny < h and not seen[ny][nx] and opaque(nx, ny):
                seen[ny][nx] = True
                queue.append((nx, ny))
for y in range(h):
    for x in range(w):
        if opaque(x, y) and not seen[y][x]:
            rows2[y][x * 4:x * 4 + 4] = b'\x00\x00\x00\x00'
            erased += 1
out = [bytes(r) for r in rows2]
raw = b''.join(b'\x00' + r for r in out)
def chunk(t, d): return struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)
open(dst, 'wb').write(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0)) + chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b''))
print(f'erased {erased} ink pixels -> {dst}')
