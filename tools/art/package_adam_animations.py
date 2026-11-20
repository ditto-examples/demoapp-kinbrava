#!/usr/bin/env python3
"""Validate downloaded animation frames and export transparent 5-column sheets."""
import argparse
import json
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[2]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('art_set')
    args = parser.parse_args()
    folder = ROOT / 'art' / args.art_set
    path = folder / (args.art_set + '.json')
    spec = json.loads(path.read_text())
    for item in spec['items']:
        files = [folder / name for name in item['generation']['frame_files']]
        assert len(files) == item.get('frame_count', spec['frame_count']) + 1
        for frame in files:
            dims = subprocess.check_output(['magick', 'identify', '-format', '%w %h %[channels]', str(frame)], text=True).split()
            assert dims[:2] == ['256', '256'], (frame, dims)
            assert 'a' in dims[2].lower(), (frame, 'missing alpha')
        comparison = subprocess.run(['magick', 'compare', '-metric', 'AE', str(ROOT / spec['source']), str(files[0]), 'null:'], capture_output=True, text=True)
        assert comparison.returncode == 0, ('First frame differs from approved sprite', item['id'], comparison.stderr)
        for mode, playback in item['playback'].items():
            frames = [folder / name for name in playback['frame_files']]
            sheet = folder / 'prepared' / mode / (item['id'] + '_sheet.png')
            subprocess.run(['magick', 'montage', *map(str, frames), '-tile', '5x', '-geometry', '+0+0', '-background', 'none', str(sheet)], check=True)
            playback['sprite_sheet'] = {'file': str(sheet.relative_to(folder)), 'columns': 5, 'rows': (len(frames) + 4) // 5, 'frame_width': 256, 'frame_height': 256, 'order': 'row-major', 'frame_count': len(frames)}
        item['validation'] = {'all_frames_256_rgba': True, 'frame_zero_pixel_identical_to_H3': True}
        print(item['id'], len(files), 'valid raw frames; both prepared sheets exported')
    path.write_text(json.dumps(spec, indent=2) + '\n')


if __name__ == '__main__':
    main()
