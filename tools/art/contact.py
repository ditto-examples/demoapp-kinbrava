#!/usr/bin/env python3
"""Contact sheet of an art set (no PIL): tools/art/contact.py <set> [tile] -> build/art/<set>_contact.png.
Transparent pixels are composited on the host's dark teal so sprites can be checked at a glance."""
import json, os, struct, sys, zlib

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))


def read_png(path):
    d = open(path, 'rb').read(); pos = 8; idat = b''
    while pos < len(d):
        ln, = struct.unpack('>I', d[pos:pos + 4]); typ = d[pos + 4:pos + 8]; data = d[pos + 8:pos + 8 + ln]; pos += 12 + ln
        if typ == b'IHDR': w, h, bd, ct = struct.unpack('>IIBB', data[:10])
        elif typ == b'IDAT': idat += data
    raw = zlib.decompress(idat); bpp = {6: 4, 2: 3}[ct]; stride = w * bpp; rows = []; prev = bytearray(stride); i = 0
    for _ in range(h):
        f = raw[i]; i += 1; line = bytearray(raw[i:i + stride]); i += stride
        for x in range(stride):
            a = line[x - bpp] if x >= bpp else 0; b = prev[x]; c = prev[x - bpp] if x >= bpp else 0
            if f == 1: line[x] = (line[x] + a) & 255
            elif f == 2: line[x] = (line[x] + b) & 255
            elif f == 3: line[x] = (line[x] + (a + b) // 2) & 255
            elif f == 4:
                p = a + b - c; pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                line[x] = (line[x] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
        rows.append(bytes(line)); prev = line
    return w, h, bpp, rows


art_set = sys.argv[1]
tile = int(sys.argv[2]) if len(sys.argv) > 2 else 160
folder = os.path.join(ROOT, 'art', art_set)
spec = json.load(open(os.path.join(folder, f'{art_set}.json')))
files = [os.path.join(folder, f"portrait_{i['id']:02d}.png" if isinstance(i['id'], int) else f"{i['id']}.png") for i in spec['items']]
files = [f for f in files if os.path.exists(f)]
cols = min(len(files), 4 if art_set == 'monsters' else 6)
rows_n = (len(files) + cols - 1) // cols
W, H = cols * tile, rows_n * tile
bg = (18, 46, 50)
out = [bytearray(bytes(bg) * W) for _ in range(H)]
for k, f in enumerate(files):
    w, h, bpp, rows = read_png(f)
    ox, oy = (k % cols) * tile, (k // cols) * tile
    for y in range(tile):
        r = rows[y * h // tile]
        for x in range(tile):
            sx = (x * w // tile) * bpp
            px = r[sx:sx + bpp]
            al = px[3] / 255 if bpp == 4 else 1
            out[oy + y][(ox + x) * 3:(ox + x) * 3 + 3] = bytes(int(px[c] * al + bg[c] * (1 - al)) for c in range(3))
raw = b''.join(b'\x00' + bytes(r) for r in out)
def chunk(t, d): return struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)
dest = os.path.join(ROOT, 'build', 'art', f'{art_set}_contact.png')
os.makedirs(os.path.dirname(dest), exist_ok=True)
open(dest, 'wb').write(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', W, H, 8, 2, 0, 0, 0)) + chunk(b'IDAT', zlib.compress(raw, 6)) + chunk(b'IEND', b''))
print(dest)
