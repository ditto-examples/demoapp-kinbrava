#!/usr/bin/env python3
"""Export approved Adam/office assets with portable metadata and SHA-256 checksums.

No PixelLab access, photos, app changes, or generation cost. The checked-in
prepared PNGs are the source. The output is a ready-to-integrate folder.
"""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import struct

ROOT = Path(__file__).resolve().parents[2]


def png_size(path):
    data = path.read_bytes()
    assert data[:8] == b'\x89PNG\r\n\x1a\n', path
    return struct.unpack('>II', data[16:24])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, default=ROOT / 'build/art/hidden_boss_adam')
    args = parser.parse_args()
    output = args.output.resolve()
    assert not output.is_relative_to(ROOT / 'art'), 'Export must not overwrite source art'
    config = json.loads((ROOT / 'art/hidden_boss_adam/hidden_boss_adam.json').read_text())
    source_path = ROOT / config['source_manifest']
    source = json.loads(source_path.read_text())
    source_folder = source_path.parent
    output.mkdir(parents=True, exist_ok=True)
    hashes = {}

    def copy(src, relative, expected_size=None):
        if expected_size:
            assert png_size(src) == expected_size, (src, png_size(src), expected_size)
        target = output / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(src, target)
        hashes[relative] = hashlib.sha256(target.read_bytes()).hexdigest()
        return relative

    exported = {
        'schema_version': 1, 'id': config['id'], 'name': config['name'],
        'status': config['status'], 'approved_likeness': config['approved_likeness'],
        'default_variant': config['default_variant'], 'scene': dict(config['scene']),
        'frame_width': 256, 'frame_height': 256, 'rooms': {}, 'variants': {},
        'gameplay_implemented': False,
        'path_base': 'All asset paths are relative to this manifest.json file.'
    }
    for room_id, path in config['room_sources'].items():
        exported['rooms'][room_id] = copy(ROOT / path, f'rooms/{room_id}.png', (576, 432))
    exported['scene'].pop('background_source')
    exported['scene']['background'] = exported['rooms'][config['scene']['room_id']]
    copy(ROOT / config['approved_portrait_sprite'], 'reference/h3_approved.png', (256, 256))
    for mode, variant_config in config['variants'].items():
        states = {}
        for state in ['open', 'half', 'closed']:
            filename = 'idle' + ('' if state == 'open' else '_' + state) + '.png'
            states[state] = copy(source_folder / 'prepared' / mode / filename, f'{mode}/idle/{state}.png', (256, 256))
        variant = dict(variant_config, idle={'loop': True, 'frames': [dict(file=states[item['state']], duration_ms=item['duration_ms'], eyes=item['state']) for item in config['idle_sequence']]}, animations={})
        for item in source['items']:
            assert item['id'] in config['animation_ids']
            playback = item['playback'][mode]
            frames = [copy(source_folder / p, f'{mode}/{item["id"]}/{i:03d}.png', (256, 256)) for i, p in enumerate(playback['frame_files'])]
            sheet = dict(playback['sprite_sheet'])
            assert sheet['frame_count'] == len(frames)
            sheet['file'] = copy(source_folder / sheet['file'], f'{mode}/{item["id"]}_sheet.png', (sheet['columns'] * 256, sheet['rows'] * 256))
            variant['animations'][item['id']] = {
                'name': item['name'], 'fps': source['fps'], 'loop': False,
                'frame_count': len(frames), 'frames': frames, 'sprite_sheet': sheet,
                'blink_frames': [i for i, frame in enumerate(playback['tracking']) if frame['eyes'] != 'open'],
                'on_complete': 'idle',
                'timing_note': 'Animation playback timing, not authoritative damage/healing timing.'
            }
        exported['variants'][mode] = variant
    copy(ROOT / 'docs/hidden-boss-adam.md', 'README.md')
    manifest = output / 'manifest.json'
    manifest.write_text(json.dumps(exported, indent=2) + '\n')
    hashes['manifest.json'] = hashlib.sha256(manifest.read_bytes()).hexdigest()
    (output / 'SHA256SUMS.json').write_text(json.dumps(hashes, indent=2, sort_keys=True) + '\n')
    assert all(hashlib.sha256((output / name).read_bytes()).hexdigest() == sha for name, sha in hashes.items())
    print(f'Exported and verified {len(hashes)} files: {output}')


if __name__ == '__main__':
    main()
