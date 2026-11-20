#!/usr/bin/env python3
"""Crop the authorized photographic references; original files are never modified."""
import json
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[2]


def main():
    spec = json.loads((ROOT / 'art/adam_boss_hires/adam_boss_hires.json').read_text())
    prep = spec['reference_preparation']
    output = ROOT / 'build/art/adam_hires_refs'
    output.mkdir(parents=True, exist_ok=True)
    for name in ['headshot', 'adam1', 'adam2']:
        item = prep[name]
        x, y, width, height = item['crop_xywh']
        size = prep['resize_longest_side']
        subprocess.run(['magick', str(Path(item['source']).expanduser()), '-auto-orient',
                        '-crop', f'{width}x{height}+{x}+{y}', '+repage', '-resize',
                        f'{size}x{size}', str(output / (name + '.png'))], check=True)
    subprocess.run(['magick', str(ROOT / spec['comparison_sprite']), '-alpha', 'set',
                    '-region', '256x68+0+0', '-channel', 'A', '-evaluate', 'set', '0',
                    '+channel', '+region', str(output / 'body_style.png')], check=True)
    print(output)


if __name__ == '__main__':
    main()
