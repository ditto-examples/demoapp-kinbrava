#!/usr/bin/env python3
"""Make the card frames (art/ui/card_frame_*.png) the shape of a card by repeating plain strips (an image edit, no
PixelLab generation).

PixelLab drew the card frames about 4:5 (164x203) while the phone's cards are about 78x132 pt. Drawn 9-sliced at that
size, the side edges stretch about 2x and their middle ornaments (steel's X braces, ice's snowflakes, support's gems)
smear. This tool inserts copies of the plainest rows (and columns) of each frame, spread over several places away from
the corners and the middle ornament, until the frame has the card's shape at its draw scale. The corners are unchanged,
so the 9-slice borders in ui.json stay valid; only width/height change.

  tools/art/stretch_frames.py [ids]     # default: the six card frames

The approved original is kept once as art/ui/<id>_original.png and is always the input (re-running is safe).
Needs ImageMagick (`magick`). Updates width/height and a note in art/ui/ui.json.
"""
import json, os, shutil, subprocess, sys, tempfile

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
UI = os.path.join(ROOT, 'art', 'ui')
FRAMES = ['card_frame_steel', 'card_frame_fire', 'card_frame_ice', 'card_frame_gold', 'card_frame_poison', 'card_frame_support']
# The card the frame is drawn on (pt; cards run 92-140 pt tall, so aim between) and the frame's draw scale
# (pt per image pixel, KindFrame.pixelScale).
CARD_W, CARD_H, PIXEL_SCALE = 78, 120, 0.4
# Spread each extension over this many places (a long run of one repeated row would show as a flat band).
PLACES = 6


def read(path):
    """(width, height, rows) with rows[y][x] = (r, g, b, a), via a PAM dump."""
    with tempfile.TemporaryDirectory() as tmp:
        pam = os.path.join(tmp, 'f.pam')
        subprocess.run(['magick', path, '-alpha', 'on', '-depth', '8', pam], check=True)
        data = open(pam, 'rb').read()
    head, body = data.split(b'ENDHDR\n', 1)
    fields = dict(line.split(b' ', 1) for line in head.split(b'\n')[1:] if b' ' in line)
    w, h, d = int(fields[b'WIDTH']), int(fields[b'HEIGHT']), int(fields[b'DEPTH'])
    assert d == 4, f'{path}: expected RGBA, got depth {d}'
    rows = [[tuple(body[(y * w + x) * 4:(y * w + x) * 4 + 4]) for x in range(w)] for y in range(h)]
    return w, h, rows


def write(rows, path):
    h, w = len(rows), len(rows[0])
    body = bytes(v for row in rows for px in row for v in px)
    with tempfile.TemporaryDirectory() as tmp:
        pam = os.path.join(tmp, 'f.pam')
        with open(pam, 'wb') as f:
            f.write(f'P7\nWIDTH {w}\nHEIGHT {h}\nDEPTH 4\nMAXVAL 255\nTUPLTYPE RGB_ALPHA\nENDHDR\n'.encode() + body)
        subprocess.run(['magick', pam, 'PNG32:' + path], check=True)


def diff(a, b, keep):
    """How much line a differs from line b on the pixels `keep` (the frame's border band, not its plain center)."""
    return sum(abs(a[i][c] - b[i][c]) for i in keep for c in range(4))


def plain_lines(lines, lo, hi, border, mid_guard, n):
    """The n lines in [lo, hi) most like their next line on the border band, away from the middle ornament."""
    size = len(lines[0])
    keep = [i for i in range(size) if i < border or i >= size - border]
    mid = len(lines) // 2
    cands = [i for i in range(lo, hi - 1) if abs(i - mid) > mid_guard]
    cands.sort(key=lambda i: diff(lines[i], lines[i + 1], keep))
    picked = []
    for i in cands:  # at least 3 lines apart, so the copies spread
        if all(abs(i - p) >= 3 for p in picked):
            picked.append(i)
        if len(picked) == n:
            break
    return sorted(picked)


def extend(lines, extra, lo, hi, border):
    """Inserts `extra` copies of plain lines (half above the middle, half below)."""
    if extra <= 0:
        return lines
    mid = len(lines) // 2
    guard = max(8, (hi - lo) // 8)
    upper = plain_lines(lines, lo, mid, border, guard, PLACES // 2)
    lower = plain_lines(lines, mid, hi, border, guard, PLACES - len(upper))
    places = upper + lower
    counts = [extra // len(places) + (1 if k < extra % len(places) else 0) for k in range(len(places))]
    out = []
    for i, line in enumerate(lines):
        out.append(line)
        if i in places:
            out.extend([line] * counts[places.index(i)])
    return out


def transpose(rows):
    return [list(col) for col in zip(*rows)]


def main(ids):
    spec_path = os.path.join(UI, 'ui.json')
    spec = json.load(open(spec_path))
    by_id = {i['id']: i for i in spec['items']}
    target_w, target_h = round(CARD_W / PIXEL_SCALE), round(CARD_H / PIXEL_SCALE)
    for fid in ids:
        item = by_id[fid]
        png, original = os.path.join(UI, f'{fid}.png'), os.path.join(UI, f'{fid}_original.png')
        if not os.path.exists(original):
            shutil.copyfile(png, original)
        w, h, rows = read(original)
        s = item['nineSlice']
        # Rows: the side band is the left/right border; columns: the top/bottom border.
        rows = extend(rows, target_h - h, s['top'], h - s['bottom'], max(s['left'], s['right']))
        cols = extend(transpose(rows), target_w - w, s['left'], w - s['right'], max(s['top'], s['bottom']))
        rows = transpose(cols)
        write(rows, png)
        item['width'], item['height'] = len(rows[0]), len(rows)
        item['stretch'] = (f'Lengthened from the approved {w}x{h} ({fid}_original.png) to {item["width"]}x{item["height"]} '
                           f'by tools/art/stretch_frames.py: plain border rows/columns repeated in {PLACES} places each, '
                           f'corners and middle ornaments untouched, so the 9-slice barely stretches at '
                           f'{CARD_W}x{CARD_H} pt and pixelScale {PIXEL_SCALE}. No generation.')
        print(f'{fid}: {w}x{h} -> {item["width"]}x{item["height"]}')
    with open(spec_path, 'w') as f:
        json.dump(spec, f, indent=2, ensure_ascii=False)


if __name__ == '__main__':
    main(sys.argv[1:] or FRAMES)
