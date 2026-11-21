#!/usr/bin/env python3
"""Copy generated art into the apps. Run after tools/art/make_art.py.

  portraits -> RRNet resources Portraits/ (Apple) and assets/portraits/ (Android), plus portraits.json (id, name)
  monsters  -> RRNet resources Monsters/ and assets/monsters/ as monster_<wireId>.png (wire ids from balance/balance.json)
  backgrounds -> RRNet resources Backgrounds/ as background_<wing>.png (host only)

Monsters and backgrounds come from several sets (MONSTER_SETS, BACKGROUND_SETS below). A set whose items
carry an `approved` field installs only its approved items; the original sets (art/monsters,
art/backgrounds) predate the field and install every item. A set is listed here only once it is approved
for the game (art/jungle_* is Normal's Greenmaw jungle, approved 2026-11-19/20).

Missing PNGs are skipped; the apps fall back to placeholders.
"""
import json, os, re, shutil

# Monster sets (art/<set>/<set>.json) installed as monster_<wireId>.png; each item id is a balance monster id.
MONSTER_SETS = ['monsters', 'castle_monsters', 'dungeon_extra_monsters', 'jungle_monsters']
# Room background sets installed as background_<id>.png; each item id is a balance wing id.
BACKGROUND_SETS = ['backgrounds', 'castle_rooms', 'dungeon_extra_rooms', 'jungle_rooms']

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
APPLE = os.path.join(ROOT, 'apple', 'Packages', 'RRNet', 'Sources', 'RRNet', 'Resources')
ANDROID = os.path.join(ROOT, 'android', 'app', 'src', 'main', 'assets')


def approved_items(set_name):
    """(item, png path) for each installable item of art/<set_name> whose PNG exists."""
    src = os.path.join(ROOT, 'art', set_name)
    items = json.load(open(os.path.join(src, f'{set_name}.json')))['items']
    gated = any('approved' in i for i in items)
    out = []
    for i in items:
        png = os.path.join(src, f"{i['id']}.png")
        if gated and not i.get('approved'):
            print(f"  skip {set_name}/{i['id']} (not approved)")
        elif os.path.exists(png):
            out.append((i, png))
    return out


def install(folder_name, files, manifest=None, android=True):
    """files: {dest_name: src_path}."""
    bases = [os.path.join(APPLE, folder_name.upper() if folder_name == 'ui' else folder_name.capitalize())] + ([os.path.join(ANDROID, folder_name)] if android else [])
    for base in bases:
        os.makedirs(base, exist_ok=True)
        for f in os.listdir(base):
            if f.endswith('.png'):
                os.remove(os.path.join(base, f))
        for dest, src in files.items():
            shutil.copyfile(src, os.path.join(base, dest))
        if manifest is not None:
            with open(os.path.join(base, f'{folder_name}.json'), 'w') as f:
                json.dump(manifest, f, indent=1)
        print(f'{len(files)} {folder_name} -> {os.path.relpath(base, ROOT)}')


# Portraits
src = os.path.join(ROOT, 'art', 'portraits')
spec = json.load(open(os.path.join(src, 'portraits.json')))
entries = [{'id': i['id'], 'name': i['name']} for i in spec['items']
           if os.path.exists(os.path.join(src, f"portrait_{i['id']:02d}.png"))]
install('portraits', {f"portrait_{e['id']:02d}.png": os.path.join(src, f"portrait_{e['id']:02d}.png") for e in entries},
        {'portraits': entries})

# Monsters, keyed by wire id so the host can find art from a State/RoomView monster.
balance = json.load(open(os.path.join(ROOT, 'balance', 'balance.json')))
wire = {m['id']: m['wireId'] for m in balance['monsters']}
files = {}
for set_name in MONSTER_SETS:
    for i, png in approved_items(set_name):
        if i['id'] not in wire:
            print(f"  skip {set_name}/{i['id']} (no balance monster with that id)")
            continue
        dest = f"monster_{wire[i['id']]}.png"
        assert dest not in files, f'{dest} comes from two sets'
        files[dest] = png
install('monsters', files)

# Room backgrounds, one per wing (host only: Apple).
wings = {w['id'] for w in balance['wings']}
files = {}
for set_name in BACKGROUND_SETS:
    for i, png in approved_items(set_name):
        if i['id'] not in wings:
            print(f"  note {set_name}/{i['id']}: no balance wing with that id yet")
        files[f"background_{i['id']}.png"] = png
install('backgrounds', files, android=False)

# Menu icons (mode switch etc.), for both apps.
src = os.path.join(ROOT, 'art', 'icons')
spec = json.load(open(os.path.join(src, 'icons.json')))
install('icons', {f"{i['id']}.png": os.path.join(src, f"{i['id']}.png") for i in spec['items']
                  if os.path.exists(os.path.join(src, f"{i['id']}.png"))})

# Fonts (art/fonts, Pixelify Sans, SIL OFL 1.1): Apple package resources; Android res/font (lowercase
# names, required by Android resources) plus the license in assets.
src = os.path.join(ROOT, 'art', 'fonts')
ttfs = sorted(f for f in os.listdir(src) if f.endswith('.ttf'))
apple_fonts = os.path.join(APPLE, 'Fonts')
android_fonts = os.path.join(ROOT, 'android', 'app', 'src', 'main', 'res', 'font')
for d in (apple_fonts, android_fonts, os.path.join(ANDROID, 'fonts')):
    os.makedirs(d, exist_ok=True)
for f in ttfs:
    shutil.copyfile(os.path.join(src, f), os.path.join(apple_fonts, f))
    android_name = re.sub(r'(?<!^)(?=[A-Z])', '_', f[:-4].replace('-', '')).lower() + '.ttf'  # PixelifySans-SemiBold -> pixelify_sans_semi_bold
    shutil.copyfile(os.path.join(src, f), os.path.join(android_fonts, android_name))
shutil.copyfile(os.path.join(src, 'OFL.txt'), os.path.join(apple_fonts, 'OFL.txt'))
shutil.copyfile(os.path.join(src, 'OFL.txt'), os.path.join(ANDROID, 'fonts', 'OFL.txt'))
print(f'{len(ttfs)} fonts -> Apple Resources/Fonts, Android res/font')

# UI panels (frames) with their 9-slice borders, for both apps.
src = os.path.join(ROOT, 'art', 'ui')
spec = json.load(open(os.path.join(src, 'ui.json')))
items = [i for i in spec['items'] if os.path.exists(os.path.join(src, f"{i['id']}.png"))]
install('ui', {f"{i['id']}.png": os.path.join(src, f"{i['id']}.png") for i in items},
        {'ui': [{'id': i['id'], 'width': i['width'], 'height': i['height'], 'nineSlice': i['nineSlice']} for i in items]})
