#!/usr/bin/env python3
"""Build a review page for an art set: build/art/<set>.html (opens in Chrome with --open).

  tools/art/gallery.py portraits --open
  tools/art/gallery.py monsters --open
  tools/art/gallery.py backgrounds --open

Shows each image at its in-game size (portraits also as a phone chip; monsters on a dark scene
and on a checkerboard to check transparency) with its id, name and prompt, so you can name the
ones to redo: tools/art/make_art.py <set> <ids>.
"""
import base64, html, json, os, subprocess, sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
args = [a for a in sys.argv[1:] if not a.startswith('--')]
art_set = args[0] if args else 'portraits'
folder = os.path.join(ROOT, 'art', art_set)
spec = json.load(open(os.path.join(folder, f'{art_set}.json')))
# Staging sets (castle_monsters, jungle_rooms, …) use the layout of their kind.
kind = 'monsters' if art_set.endswith('monsters') else ('portraits' if art_set == 'portraits' else 'backgrounds')


def file_name(item):
    return f"portrait_{item['id']:02d}.png" if isinstance(item['id'], int) else f"{item['id']}.png"


cards = []
for item in spec['items']:
    f = os.path.join(folder, file_name(item))
    label = f"#{item['id']} " if isinstance(item['id'], int) else ''
    extra = f" · {item['wing'].replace('_', ' ')}" if 'wing' in item else ''
    if os.path.exists(f):
        src = 'data:image/png;base64,' + base64.b64encode(open(f, 'rb').read()).decode()
        if kind == 'portraits':
            img = f'<img class="portrait" src="{src}"><img class="chip" src="{src}">'
        elif kind == 'monsters':
            img = f'<div class="pair"><div class="dark"><img class="mon" src="{src}"></div><div class="checker"><img class="mon small" src="{src}"></div></div>'
        else:
            img = f'<img class="bg" src="{src}">'
    else:
        img = '<div class="missing">not generated</div>'
    cards.append(f'''<div class="card {kind}">{img}<div class="name">{label}{html.escape(item['name'])}{html.escape(extra)}</div>
<div class="prompt">{html.escape(item['subject'])}</div></div>''')

size = f"{spec.get('width', spec.get('size'))}×{spec.get('height', spec.get('size'))}"
out_dir = os.path.join(ROOT, 'build', 'art')
os.makedirs(out_dir, exist_ok=True)
out = os.path.join(out_dir, f'{art_set}.html')
open(out, 'w').write(f'''<!doctype html><meta charset="utf-8"><title>Rune Raid {art_set}</title>
<style>body{{background:#14101C;color:#F2EAD8;font:14px -apple-system,sans-serif;padding:24px}}h1{{color:#FFD75E;margin:0 0 4px}}
.grid{{display:grid;grid-template-columns:repeat(auto-fill,minmax(220px,1fr));gap:18px;margin-top:18px}}
.grid:has(.monsters){{grid-template-columns:repeat(auto-fill,minmax(420px,1fr))}}
.grid:has(.backgrounds){{grid-template-columns:repeat(auto-fill,minmax(600px,1fr))}}
.card{{background:#21192E;border-radius:12px;padding:12px;position:relative}}
img{{image-rendering:pixelated}}
.portrait{{width:160px;height:160px;border-radius:8px;display:block;image-rendering:auto}}
.chip{{width:40px;height:40px;border-radius:50%;position:absolute;top:130px;left:140px;border:2px solid #FFD75E;image-rendering:auto}}
.pair{{display:flex;gap:10px;align-items:flex-end}}.dark{{background:linear-gradient(#123033,#0b1d1f 72%,#1a2e2b 72%);border-radius:8px;padding:6px}}
.checker{{background:repeating-conic-gradient(#888 0 25%,#bbb 0 50%) 0 0/12px 12px;border-radius:8px;padding:6px}}
.mon{{width:256px;height:256px;display:block}}.mon.small{{width:128px;height:128px}}
.bg{{width:576px;max-width:100%;display:block;border-radius:8px}}
.name{{color:#FFD75E;font-weight:700;margin-top:8px}}.prompt{{color:#B9AED0;font-size:12px;margin-top:4px}}
.missing{{width:160px;height:160px;display:grid;place-items:center;color:#FF7A45;border:1px dashed #FF7A45;border-radius:8px}}</style>
<h1>Rune Raid · {art_set}</h1><div style="color:#B9AED0">PixelLab {spec['model']} · {size} · seed {spec['seed']}</div>
<div class="grid">{''.join(cards)}</div>''')
print(out)
if '--open' in sys.argv:
    subprocess.run(['open', '-a', 'Google Chrome', out])
