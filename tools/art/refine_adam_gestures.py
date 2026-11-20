#!/usr/bin/env python3
"""Deterministic pixel cleanup: five distinct salute digits and H3 eyelid states."""
from pathlib import Path
import subprocess
from prepare_adam_motion import rgba, save

ROOT = Path(__file__).resolve().parents[2]
FOLDER = ROOT / 'art/adam_boss_h3_animations/refinements'


def main():
    FOLDER.mkdir(parents=True, exist_ok=True)
    original = rgba(ROOT / 'art/adam_boss_hires/adam_h3.png')
    for state in ['half', 'closed']:
        data = bytearray(original)
        for start in [118, 132]:
            # Replace only the eye opening; eyebrows, nose and cheeks stay exact.
            for y in ([39] if state == 'half' else [39, 40, 41]):
                for x in range(start, start + 7):
                    src = (42 * 256 + x) * 4
                    dst = (y * 256 + x) * 4
                    data[dst:dst + 4] = original[src:src + 4]
            line_y = 39 if state == 'half' else 40
            for x in range(start, start + 7):
                y = line_y - (1 if state == 'closed' and x in [start, start + 6] else 0)
                p = (y * 256 + x) * 4
                data[p:p + 4] = bytes((158, 102, 87, 255))
        save(data, FOLDER / f'h3_eyes_{state}.png')
    # A 36×43 patch with FOUR separately readable upright fingertips, arranged
    # as two close pairs with the middle/ring gap, plus a distinct right thumb.
    polygons = [
        '8,23 2,12 2,9 4,8 6,10 11,23',                 # little
        '10,23 7,9 7,4 9,3 11,5 15,23',               # ring
        '18,23 20,5 21,3 23,3 24,5 23,23',            # middle
        '22,24 25,8 27,7 28,9 26,26',                 # index
        '22,28 30,24 33,24 34,26 33,28 23,35',        # thumb
        '8,22 23,22 26,28 23,35 18,39 10,38 7,30',    # palm
        '10,35 19,35 18,42 10,42',                    # wrist
    ]
    cmd = ['magick', '-size', '36x43', 'xc:none', '+antialias', '-stroke', '#714e3c', '-strokewidth', '1', '-fill', '#e0936f']
    for poly in polygons:
        cmd += ['-draw', 'polygon ' + poly]
    cmd += ['-stroke', 'none', '-fill', '#f5b483',
            '-draw', 'polygon 9,23 21,23 22,29 18,35 11,34 9,29',
            '-draw', 'polygon 3,10 4,10 9,22 7,22',
            '-draw', 'polygon 8,5 9,5 13,22 11,22',
            '-draw', 'polygon 21,5 22,5 21,22 19,22',
            '-draw', 'polygon 26,9 27,9 24,25 23,23',
            '-draw', 'polygon 25,28 31,25 32,26 25,31',
            '-fill', '#cc8a73', '-draw', 'polygon 12,35 18,36 17,42 12,42',
            '-stroke', '#b87c69', '-draw', 'line 11,27 17,28', '-draw', 'line 18,29 15,33',
            'PNG32:' + str(FOLDER / 'vulcan_five_fingers.png')]
    subprocess.run(cmd, check=True)
    print(FOLDER)


if __name__ == '__main__':
    main()
