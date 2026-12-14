#!/usr/bin/env python3
# /// script
# dependencies = ["pillow"]
# ///
"""Make the selected choice button (art/ui/button_frame_on.png) from the pixel button (button_frame.png) by
recolouring, so a choice is the same button as MY CODES or MESH GRAPH and both states share one shape and 9-slice: the purple face turns warm gold (light, for a dark label) and
the bronze rim keeps its tones, polished a little brighter. Run: uv run tools/art/make_button_on.py
"""
import colorsys, json, os
from PIL import Image

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
UI = os.path.join(ROOT, 'art', 'ui')
src = Image.open(os.path.join(UI, 'button_frame.png')).convert('RGBA')
out = Image.new('RGBA', src.size)
GOLD_HUE = 43 / 360
for y in range(src.height):
    for x in range(src.width):
        r, g, b, a = src.getpixel((x, y))
        if a == 0:
            out.putpixel((x, y), (0, 0, 0, 0)); continue
        h, l, s = colorsys.rgb_to_hls(r / 255, g / 255, b / 255)
        face = b > g and s > 0.15          # the purple stone face
        if face:
            # Light warm gold with the face's own texture, a touch brighter toward the top.
            l2 = min(0.68, 0.5 + l * 0.8 + 0.08 * (1 - y / src.height)); s2 = 0.88
        else:
            # The rim: same light and dark, pushed brighter and more golden.
            nr, ng, nb = colorsys.hls_to_rgb(h, min(0.85, l * 1.3), min(1, s * 1.25))
            out.putpixel((x, y), (round(nr * 255), round(ng * 255), round(nb * 255), a)); continue
        nr, ng, nb = colorsys.hls_to_rgb(GOLD_HUE, l2, s2)
        out.putpixel((x, y), (round(nr * 255), round(ng * 255), round(nb * 255), a))
out.save(os.path.join(UI, 'button_frame_on.png'))

manifest = os.path.join(UI, 'ui.json')
spec = json.load(open(manifest))
plain = next(i for i in spec['items'] if i['id'] == 'button_frame')
spec['items'] = [i for i in spec['items'] if i['id'] not in ('pick_frame', 'pick_frame_on', 'button_frame_on')] + [{
    'id': 'button_frame_on', 'name': 'Pixel button (selected choice)', 'width': plain['width'], 'height': plain['height'],
    'nineSlice': plain['nineSlice'], 'derived': 'tools/art/make_button_on.py from button_frame.png'}]
json.dump(spec, open(manifest, 'w'), indent=2, ensure_ascii=False)
print('button_frame_on', src.size)
