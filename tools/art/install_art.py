#!/usr/bin/env python3
"""Copy generated art into the apps. Run after tools/art/make_art.py.

  portraits -> RRNet resources Portraits/ (Apple) and assets/portraits/ (Android), plus portraits.json (id, name)
  monsters  -> RRNet resources Monsters/ and assets/monsters/ as monster_<wireId>.png (wire ids from balance/balance.json)

Missing PNGs are skipped; the apps fall back to placeholders.
"""
import json, os, re, shutil

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
APPLE = os.path.join(ROOT, 'apple', 'Packages', 'RRNet', 'Sources', 'RRNet', 'Resources')
ANDROID = os.path.join(ROOT, 'android', 'app', 'src', 'main', 'assets')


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
src = os.path.join(ROOT, 'art', 'monsters')
balance = json.load(open(os.path.join(ROOT, 'balance', 'balance.json')))
wire = {m['id']: m['wireId'] for m in balance['monsters']}
spec = json.load(open(os.path.join(src, 'monsters.json')))
files = {f"monster_{wire[i['id']]}.png": os.path.join(src, f"{i['id']}.png") for i in spec['items']
         if i['id'] in wire and os.path.exists(os.path.join(src, f"{i['id']}.png"))}
install('monsters', files)

# Room backgrounds, one per wing (host only: Apple).
src = os.path.join(ROOT, 'art', 'backgrounds')
spec = json.load(open(os.path.join(src, 'backgrounds.json')))
install('backgrounds', {f"background_{i['id']}.png": os.path.join(src, f"{i['id']}.png") for i in spec['items']
                        if os.path.exists(os.path.join(src, f"{i['id']}.png"))}, android=False)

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
