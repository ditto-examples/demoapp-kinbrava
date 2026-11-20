#!/usr/bin/env python3
"""Compare new high-resolution likeness studies with selected C3 at 220 px."""
import base64
import html
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def uri(path):
    return 'data:image/png;base64,' + base64.b64encode(path.read_bytes()).decode()


def main():
    folder = ROOT / 'art/adam_boss_hires'
    spec = json.loads((folder / 'adam_boss_hires.json').read_text())
    studies = [{'label': 'C3', 'name': 'Previous selection', 'path': ROOT / spec['comparison_sprite']}]
    studies += [{'label': item['label'], 'name': item['name'].split(' · ')[1], 'path': folder / (item['id'] + '.png')} for item in spec['items']]
    room = uri(ROOT / spec['room_reference'])
    faces, scenes = [], []
    for item in studies:
        label, name, sprite = item['label'], html.escape(item['name']), uri(item['path'])
        if item['path'].stem == spec.get('selected_item'):
            name += ' · SELECTED'
        faces.append(f'<article><div class="label">{label}</div><h3>{name}</h3><button class="face checker" aria-label="Enlarge {label} face"><img src="{sprite}" alt="{label} enlarged face pixels"></button><p>Actual sprite pixels, enlarged 4×</p><a href="{sprite}" download="{item["path"].name}">Download {label} PNG ↗</a></article>')
        scenes.append(f'<article><div class="label">{label}</div><h3>{name}</h3><button class="scene" aria-label="Enlarge {label} in the office"><img class="room" src="{room}" alt="Ditto Office Cubes"><span class="shade"></span><img class="boss" src="{sprite}" alt="{label} crossed-arms boss"></button></article>')
    photos = ''.join(f'<figure><img src="{uri(ROOT / "build/art/adam_hires_refs" / (name + ".png"))}" alt="{caption}"><figcaption>{caption}</figcaption></figure>' for name, caption in [('headshot', 'New headshot · frontal structure'), ('adam1', 'adam1 · smile and hair'), ('adam2', 'adam2 · angled bone structure')])
    template = Path(__file__).with_suffix('.html').read_text()
    for marker, value in [('__FACES__', ''.join(faces)), ('__SCENES__', ''.join(scenes)), ('__PHOTOS__', photos)]:
        template = template.replace(marker, value)
    output = ROOT / 'build/art/adam_boss_hires.html'
    output.write_text(template)
    print(output)


if __name__ == '__main__':
    main()
