#!/usr/bin/env python3
"""Build a self-contained office animation review and a portable frame bundle."""
import base64
import io
import json
from pathlib import Path
import zipfile
import sys

ROOT = Path(__file__).resolve().parents[2]


def uri(path, mime='image/png'):
    return 'data:' + mime + ';base64,' + base64.b64encode(path.read_bytes()).decode()


def main():
    art_set = sys.argv[1] if len(sys.argv) > 1 else 'adam_boss_animations'
    folder = ROOT / 'art' / art_set
    manifest = folder / (art_set + '.json')
    spec = json.loads(manifest.read_text())
    data = {'spec': spec, 'idle': uri(ROOT / spec['source']), 'room': uri(ROOT / spec['room_reference'])}
    data['clips'] = {}
    data['clipModes'] = {'original': {}, 'detail': {}}
    data['idleModes'] = {}
    data['idleBlinkModes'] = {}
    bundle = io.BytesIO()
    with zipfile.ZipFile(bundle, 'w', zipfile.ZIP_DEFLATED) as archive:
        archive.write(manifest, 'manifest.json')
        archive.write(ROOT / spec['source'], 'idle.png')
        if spec.get('face_preservation'):
            for mode in data['clipModes']:
                path = f'prepared/{mode}/idle.png'
                data['idleModes'][mode] = uri(folder / path)
                archive.write(folder / path, path)
                data['idleBlinkModes'][mode] = {'open': data['idleModes'][mode]}
                for state in ['half', 'closed']:
                    path = f'prepared/{mode}/idle_{state}.png'
                    data['idleBlinkModes'][mode][state] = uri(folder / path)
                    archive.write(folder / path, path)
        if (folder / 'README.md').exists():
            archive.write(folder / 'README.md', 'README.md')
        for item in spec['items']:
            files = item['generation']['frame_files']
            assert len(files) == item.get('frame_count', spec['frame_count']) + 1
            if item.get('playback'):
                for mode, playback in item['playback'].items():
                    data['clipModes'][mode][item['id']] = [uri(folder / p) for p in playback['frame_files']]
                    for p in playback['frame_files']:
                        archive.write(folder / p, p)
                    if playback.get('sprite_sheet'):
                        p = playback['sprite_sheet']['file']
                        archive.write(folder / p, p)
            else:
                data['clips'][item['id']] = [uri(folder / p) for p in files]
                for p in files:
                    archive.write(folder / p, p)
        if spec.get('face_preservation'):
            data['clips'] = data['clipModes']['detail']
    target = ROOT / 'build/art'
    target.mkdir(parents=True, exist_ok=True)
    (target / (art_set + '.zip')).write_bytes(bundle.getvalue())
    data['download'] = 'data:application/zip;base64,' + base64.b64encode(bundle.getvalue()).decode()
    template = Path(__file__).with_suffix('.html').read_text()
    if art_set == 'adam_boss_h3_animations':
        template = template.replace('Ditto Office Main', 'Ditto Office Cubes').replace('C3', 'H3')
        template = template.replace('adam_boss_selected.html', 'adam_boss_hires.html')
    template = template.replace('download="adam_boss_animations.zip"', 'download="' + art_set + '.zip"')
    page = template.replace('__DATA__', json.dumps(data).replace('</', '<\\/'))
    page = page.replace('__FONT__', uri(ROOT / 'art/fonts/PixelifySans-Regular.ttf', 'font/ttf'))
    output = target / (art_set + '.html')
    output.write_text(page)
    print(output)


if __name__ == '__main__':
    main()
