#!/usr/bin/env python3
"""Copy generated art into the apps. Run after tools/art/make_art.py.

  portraits -> RRNet resources Portraits/ (Apple) and assets/portraits/ (Android), plus portraits.json (id, name)
  monsters  -> RRNet resources Monsters/ and assets/monsters/ as monster_<wireId>.png (wire ids from balance/balance.json)
  backgrounds -> RRNet resources Backgrounds/ and assets/backgrounds/ as background_<wing>.png (the host's rooms and
      the phones' monster panel), plus the PvP arenas (ARENA_SETS: art/arenas) as background_arena_<id>.png
  cards     -> RRNet resources Cards/ and assets/cards/ as card_<card id>.png (art/cards, approved items only)
  ui        -> RRNet resources UI/ and assets/ui/ with ui.json (9-slice borders); items with an `approved` field only once approved
  animated monsters (art/hidden_boss_adam: Adam Fish) -> RRNet resources Animations/ and assets/animations/:
      monster_<wireId>.json (the clip description) + monster_<wireId>_<clip>.png sheets; plus the idle frame as the
      monster's static monster_<wireId>.png and its approved room as background_<wing>.png

Monsters and backgrounds come from several sets (MONSTER_SETS, BACKGROUND_SETS below). A set whose items
carry an `approved` field installs only its approved items; the original sets (art/monsters,
art/backgrounds) predate the field and install every item. A set is listed here only once it is approved
for the game (art/jungle_* is Normal's Greenmaw jungle, approved 2026-11-19/20).

Missing PNGs are skipped; the apps fall back to placeholders.
"""
import json, os, re, shutil, subprocess, tempfile

# Animated monsters: art/<set>/<set>.json with a `native_playback` block, exported by tools/art/export_<set>.py.
ANIMATED_SETS = ['hidden_boss_adam']
# Monster sets (art/<set>/<set>.json) installed as monster_<wireId>.png; each item id is a balance monster id.
MONSTER_SETS = ['monsters', 'castle_monsters', 'dungeon_extra_monsters', 'jungle_monsters']
# Room background sets installed as background_<id>.png; each item id is a balance wing id.
BACKGROUND_SETS = ['backgrounds', 'castle_rooms', 'dungeon_extra_rooms', 'jungle_rooms']
# PvP arena backdrops (ArenaStage in RRFormat / android/net), installed as background_arena_<id>.png; approved items
# only, and no balance wing check (arenas are not Raid wings).
ARENA_SETS = ['arenas']
# iPad tournament booth backdrops (art/booth), installed as booth_<id>.png into the Apple Backgrounds/ only: the host
# shows them, no phone does, so they are never copied to Android.
BOOTH_SETS = ['booth']

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
APPLE = os.path.join(ROOT, 'apple', 'Packages', 'RRNet', 'Sources', 'RRNet', 'Resources')
ANDROID = os.path.join(ROOT, 'android', 'player-resources', 'assets')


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


def install(folder_name, files, manifest=None, android=True, apple_only=()):
    """files: {dest_name: src_path}; the dest names in `apple_only` go to the Apple folder only."""
    bases = [os.path.join(APPLE, folder_name.upper() if folder_name == 'ui' else folder_name.capitalize())] + ([os.path.join(ANDROID, folder_name)] if android else [])
    for base in bases:
        os.makedirs(base, exist_ok=True)
        for f in os.listdir(base):
            if f.endswith('.png'):
                os.remove(os.path.join(base, f))
        for dest, src in files.items():
            if dest in apple_only and base.startswith(ANDROID):
                continue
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
if len({e['name'].casefold() for e in entries}) != len(entries):
    raise ValueError("Portrait names must be unique for the hero picker")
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
ANIMATED = []  # (wire id, export folder, playback) for each animated monster, installed below
for set_name in ANIMATED_SETS:
    config = json.load(open(os.path.join(ROOT, 'art', set_name, f'{set_name}.json')))
    playback = config['native_playback']
    export = os.path.join(ROOT, 'build', 'art', set_name)
    # The approved prepared frames, validated and copied with their manifest (no PixelLab, no generation).
    subprocess.run(['python3', os.path.join(ROOT, 'tools', 'art', f'export_{set_name}.py'), '--output', export], check=True)
    wid = wire[playback['monster']]
    manifest = json.load(open(os.path.join(export, 'manifest.json')))
    idle = manifest['variants'][playback['variant']]['idle']['frames']
    dest = f'monster_{wid}.png'
    assert dest not in files, f'{dest} comes from two sets'
    files[dest] = os.path.join(export, idle[0]['file'])  # the static sprite: eyes open, arms folded
    ANIMATED.append((wid, export, manifest, playback, config))
install('monsters', files)

# Room backgrounds, one per wing: the host's rooms (Apple) and every phone's monster panel (Apple and Android).
wings = {w['id'] for w in balance['wings']}
files = {}
for set_name in BACKGROUND_SETS:
    for i, png in approved_items(set_name):
        if i['id'] not in wings:
            print(f"  note {set_name}/{i['id']}: no balance wing with that id yet")
        files[f"background_{i['id']}.png"] = png
for set_name in ARENA_SETS:
    for i, png in approved_items(set_name):
        dest = f"background_arena_{i['id']}.png"
        assert dest not in files, f'{dest} comes from two sets'
        files[dest] = png
booth = set()
for set_name in BOOTH_SETS:
    for i, png in approved_items(set_name):
        dest = f"booth_{i['id']}.png"
        assert dest not in files, f'{dest} comes from two sets'
        files[dest] = png
        booth.add(dest)
# The player apps' Main screen backdrop (art/menu), as background_menu.png.
for i, png in approved_items('menu'):
    dest = f"background_{i['id']}.png"
    assert dest not in files, f'{dest} comes from two sets'
    files[dest] = png
for wid, export, manifest, playback, config in ANIMATED:
    room = config['scene']['room_id']  # the animated boss's approved room (Ditto Office Cubes)
    assert room in wings, f'{room}: no balance wing with that id'
    files[f'background_{room}.png'] = os.path.join(export, manifest['rooms'][room])
install('backgrounds', files, apple_only=booth)


def magick(*args):
    return subprocess.check_output(['magick', *args], text=True)


def union_crop(paths):
    """The smallest x, y, w, h holding every opaque pixel of all `paths` (one shared crop keeps the frames aligned)."""
    geo = magick(*paths, '-evaluate-sequence', 'max', '-format', '%@', 'info:').strip()  # e.g. 104x247+78+5
    w, rest = geo.split('x', 1)
    h, x, y = rest.split('+')
    return [int(x), int(y), int(w), int(h)]


def sheet(paths, crop, columns, out):
    """Crops every frame to `crop` and lays them out `columns` wide, row-major, top-left first."""
    x, y, w, h = crop
    with tempfile.TemporaryDirectory() as tmp:
        cropped = []
        for n, p in enumerate(paths):
            c = os.path.join(tmp, f'{n:03d}.png')
            subprocess.run(['magick', p, '-crop', f'{w}x{h}+{x}+{y}', '+repage', 'PNG32:' + c], check=True)
            cropped.append(c)
        subprocess.run(['magick', 'montage', *cropped, '-tile', f'{columns}x', '-geometry', '+0+0', '-background', 'none',
                        'PNG32:' + out], check=True)


def install_animations():
    """Animations/ (Apple) and assets/animations/ (Android): one description + cropped sheets per animated monster.
    Each frame keeps its place on the 256×256 canvas through the clip's crop rectangle. Only this folder is cleared."""
    abilities = {a['id']: a['wireId'] for a in balance['abilities']}
    bases = [os.path.join(APPLE, 'Animations'), os.path.join(ANDROID, 'animations')]
    with tempfile.TemporaryDirectory() as out:
        names = []
        for wid, export, manifest, playback, config in ANIMATED:
            variant = manifest['variants'][playback['variant']]
            canvas = manifest['frame_width']
            idle_files = []
            for f in variant['idle']['frames']:
                if f['file'] not in idle_files:
                    idle_files.append(f['file'])
            idle_paths = [os.path.join(export, f) for f in idle_files]
            idle_crop = union_crop(idle_paths)
            idle_sheet = f'monster_{wid}_idle.png'
            sheet(idle_paths, idle_crop, len(idle_paths), os.path.join(out, idle_sheet))
            desc = {
                'monster': wid, 'canvas': canvas, 'displayUnits': playback['display_units'],
                'idle': {'sheet': idle_sheet, 'columns': len(idle_paths), 'crop': idle_crop,
                         'frames': [[idle_files.index(f['file']), f['duration_ms']] for f in variant['idle']['frames']]},
                'clips': [],
            }
            names.append(idle_sheet)
            for clip_id, spec in playback['clips'].items():
                anim = variant['animations'][clip_id]
                paths = [os.path.join(export, f) for f in anim['frames']]
                assert len(paths) == anim['frame_count']
                crop = union_crop(paths)
                name = f'monster_{wid}_{clip_id}.png'
                sheet(paths, crop, 5, os.path.join(out, name))
                names.append(name)
                loop = spec.get('loop')
                desc['clips'].append({
                    'id': clip_id, 'ability': abilities[spec['ability']], 'sheet': name, 'columns': 5,
                    'frameCount': anim['frame_count'], 'fps': anim['fps'], 'crop': crop,
                    'mode': spec['mode'], 'start': spec.get('start', 0),
                    'hit': loop[1] if loop else spec['hit'], 'loopFrom': loop[0] if loop else -1,
                    'beats': spec.get('beats', []),
                })
            with open(os.path.join(out, f'monster_{wid}.json'), 'w') as f:
                json.dump(desc, f, indent=1)
            names.append(f'monster_{wid}.json')
        for base in bases:
            os.makedirs(base, exist_ok=True)
            for f in os.listdir(base):
                if f.startswith('monster_'):
                    os.remove(os.path.join(base, f))
            for n in names:
                shutil.copyfile(os.path.join(out, n), os.path.join(base, n))
            print(f'{len(names)} animation files -> {os.path.relpath(base, ROOT)}')


install_animations()

# Menu icons (mode switch etc.), for both apps.
src = os.path.join(ROOT, 'art', 'icons')
spec = json.load(open(os.path.join(src, 'icons.json')))
install('icons', {f"{i['id']}.png": os.path.join(src, f"{i['id']}.png") for i in spec['items']
                  if os.path.exists(os.path.join(src, f"{i['id']}.png"))})

# Fonts (art/fonts, Pixelify Sans and Kinbrava Pixel, SIL OFL 1.1): Apple package resources; Android res/font (lowercase
# names, required by Android resources) plus the license in assets.
src = os.path.join(ROOT, 'art', 'fonts')
ttfs = sorted(f for f in os.listdir(src) if f.endswith('.ttf'))
apple_fonts = os.path.join(APPLE, 'Fonts')
android_fonts = os.path.join(ROOT, 'android', 'player-resources', 'res', 'font')
for d in (apple_fonts, android_fonts, os.path.join(ANDROID, 'fonts')):
    os.makedirs(d, exist_ok=True)
for f in ttfs:
    shutil.copyfile(os.path.join(src, f), os.path.join(apple_fonts, f))
    android_name = re.sub(r'(?<!^)(?=[A-Z])', '_', f[:-4].replace('-', '')).lower() + '.ttf'  # PixelifySans-SemiBold -> pixelify_sans_semi_bold
    shutil.copyfile(os.path.join(src, f), os.path.join(android_fonts, android_name))
shutil.copyfile(os.path.join(src, 'OFL.txt'), os.path.join(apple_fonts, 'OFL.txt'))
shutil.copyfile(os.path.join(src, 'OFL.txt'), os.path.join(ANDROID, 'fonts', 'OFL.txt'))
for dst in (apple_fonts, os.path.join(ANDROID, 'fonts')):
    shutil.copyfile(os.path.join(src, 'Jersey-OFL.txt'), os.path.join(dst, 'Jersey-OFL.txt'))
print(f'{len(ttfs)} fonts -> Apple Resources/Fonts, Android res/font')

# UI panels (frames) with their 9-slice borders, for both apps. Panels added after the first three (the card frames,
# message_frame, you_card_frame) carry an `approved` field and install only once approved; the first three predate it.
src = os.path.join(ROOT, 'art', 'ui')
spec = json.load(open(os.path.join(src, 'ui.json')))
items = []
for i in spec['items']:
    if 'approved' in i and not i['approved']:
        print(f"  skip ui/{i['id']} (not approved)")
    elif os.path.exists(os.path.join(src, f"{i['id']}.png")):
        items.append(i)
install('ui', {f"{i['id']}.png": os.path.join(src, f"{i['id']}.png") for i in items},
        {'ui': [{'id': i['id'], 'width': i['width'], 'height': i['height'], 'nineSlice': i['nineSlice']} for i in items]})

# Card pictures (art/cards: one per balance card id, approved items only) as card_<id>.png, for both apps' fight hands.
card_ids = {c['id'] for c in balance['cards']}
files = {}
for i, png in approved_items('cards'):
    if i['id'] not in card_ids:
        print(f"  skip cards/{i['id']} (no balance card with that id)")
        continue
    files[f"card_{i['id']}.png"] = png
install('cards', files)

# Approved game branding and platform launcher icons.
from install_kinbrava_branding import main as install_branding
install_branding()
