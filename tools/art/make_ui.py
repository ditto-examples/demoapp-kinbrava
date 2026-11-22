#!/usr/bin/env python3
"""Generate PixelLab UI panels (create_ui_asset) listed in art/ui/ui.json, download them, and
measure their 9-slice borders (where the frame meets the plain center).

  tools/art/make_ui.py            # panels whose PNG is missing
  tools/art/make_ui.py button     # (re)make these ids

Costs 10-25 generations per panel (PixelLab prices by size); ask before batches.
"""
import base64, json, os, re, sys, time, urllib.request
sys.path.insert(0, os.path.dirname(__file__))
from pixellab import PixelLab, _auth

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
DIR = os.path.join(ROOT, 'art', 'ui')
MANIFEST = os.path.join(DIR, 'ui.json')
exec(open(os.path.join(os.path.dirname(__file__), 'contact.py')).read().split("art_set = sys.argv[1]")[0])  # read_png


def trim(path):
    """Crop transparent margins (PixelLab panels come with empty space around them)."""
    import struct, zlib
    w, h, bpp, rows = read_png(path)
    if bpp != 4:
        return
    opaque = lambda x, y: rows[y][x * 4 + 3] > 8
    ys = [y for y in range(h) if any(opaque(x, y) for x in range(w))]
    xs = [x for x in range(w) if any(opaque(x, y) for y in ys)]
    x0, x1, y0, y1 = xs[0], xs[-1] + 1, ys[0], ys[-1] + 1
    raw = b''.join(b'\x00' + rows[y][x0 * 4:x1 * 4] for y in range(y0, y1))
    def chunk(tag, data): return struct.pack('>I', len(data)) + tag + data + struct.pack('>I', zlib.crc32(tag + data) & 0xffffffff)
    with open(path, 'wb') as f:
        f.write(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', x1 - x0, y1 - y0, 8, 6, 0, 0, 0))
                + chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b''))
    return x1 - x0, y1 - y0


def measure(path):
    """Border widths: on probe lines through the middle, the innermost pixel from each edge that is not
    the center color (so a dark outer rim or texture in the frame can't end the border early)."""
    w, h, bpp, rows = read_png(path)
    px = lambda x, y: rows[y][x * bpp:x * bpp + bpp]
    c = px(w // 2, h // 2)
    same = lambda p: all(abs(p[i] - c[i]) <= 16 for i in range(3)) and (bpp == 3 or p[3] > 200)
    ys, xs = [h // 2 + d * h // 16 for d in range(-3, 4)], [w // 2 + d * w // 16 for d in range(-3, 4)]
    left = max(max([x for x in range(w // 2) if not same(px(x, y))], default=-1) for y in ys) + 1
    right = w - min(min([x for x in range(w // 2, w) if not same(px(x, y))], default=w) for y in ys)
    top = max(max([y for y in range(h // 2) if not same(px(x, y))], default=-1) for x in xs) + 1
    bottom = h - min(min([y for y in range(h // 2, h) if not same(px(x, y))], default=h) for x in xs)
    return {'left': left, 'right': right, 'top': top, 'bottom': bottom}


spec = json.load(open(MANIFEST))
wanted = set(sys.argv[1:])
todo = [i for i in spec['items'] if 'subject' in i and
        (i['id'] in wanted or (not wanted and not os.path.exists(os.path.join(DIR, f"{i['id']}.png"))))]
print(f'{len(todo)} panel(s) to make', flush=True)
lab = PixelLab()
for item in todo:
    args = {'description': item['subject'], 'width': item['width'], 'height': item['height'],
            'no_background': True, 'seed': item.get('seed', 7), 'name': item['id']}
    if item.get('color_palette'):
        args['color_palette'] = item['color_palette']
    if item.get('pieces'):
        args['pieces'] = item['pieces']
    if item.get('style_image'):
        args['style_image_base64'] = base64.b64encode(open(os.path.join(ROOT, item['style_image']), 'rb').read()).decode()
    t = lab.text(lab.call('create_ui_asset', args))
    m = re.search(r'^id: (\S+)', t, re.M)
    if not m:
        print(item['id'], 'refused:', t[:200]); continue
    uid = m.group(1)
    for _ in range(60):
        st = lab.text(lab.call('get_ui_asset', {'ui_asset_id': uid, 'include_preview': False}))
        if 'status: completed' in st: break
        if 'fail' in st.lower(): print(item['id'], 'failed:', st[:200]); break
        time.sleep(10)
    req = urllib.request.Request(f'https://api.pixellab.ai/mcp/ui-assets/{uid}/download',
                                 headers={'Authorization': _auth(), 'User-Agent': 'runeraid-art'})
    out = os.path.join(DIR, f"{item['id']}.png")
    with urllib.request.urlopen(req, timeout=120) as r, open(out, 'wb') as f:
        f.write(r.read())
    item['ui_asset_id'] = uid
    size = trim(out)
    if size:
        item['width'], item['height'] = size
    item['nineSlice'] = measure(out)
    print(item['id'], 'ok', item['nineSlice'], flush=True)
    json.dump(spec, open(MANIFEST, 'w'), indent=2, ensure_ascii=False)
print(lab.balance().split('\n')[1])


if __name__ == '__main__' and False:
    pass
