#!/usr/bin/env python3
"""Submit once, then retrieve PixelLab animation studies. Never retries paid calls."""
import argparse
import base64
import json
from pathlib import Path
import re
from pixellab import PixelLab

ROOT = Path(__file__).resolve().parents[2]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['submit', 'collect'])
    parser.add_argument('--set', default='adam_boss_animations')
    args = parser.parse_args()
    FOLDER = ROOT / 'art' / args.set
    MANIFEST = FOLDER / (args.set + '.json')
    RECEIPTS = ROOT / 'build/art' / ('adam_animation_receipts' if args.set == 'adam_boss_animations' else args.set + '_receipts')
    spec = json.loads(MANIFEST.read_text())
    RECEIPTS.mkdir(parents=True, exist_ok=True)
    lab = PixelLab()
    if args.action == 'submit':
        start = RECEIPTS / 'balance_start.txt'
        if not start.exists():
            start.write_text(lab.balance())
        source = base64.b64encode((ROOT / spec['source']).read_bytes()).decode()
    for item in spec['items']:
        generation = item.get('generation', {})
        if args.action == 'submit' and not generation.get('job_id'):
            receipt = RECEIPTS / (item.get('frame_folder', item['id']) + '_submit.json')
            marker = receipt.with_suffix('.started')
            if receipt.exists():
                result = json.loads(receipt.read_text())
            else:
                if marker.exists():
                    raise RuntimeError('Uncertain submission; inspect account before retrying: ' + item['id'])
                marker.write_text('Submission initiated. Do not retry blindly.\n')
                result = lab.call(spec['model'], {
                    'description': item['description'], 'frame_count': item.get('frame_count', spec['frame_count']),
                    'first_frame_base64': source, 'last_frame_base64': base64.b64encode((ROOT / item['last_frame']).read_bytes()).decode() if item.get('last_frame') else source,
                    'no_background': True, 'enhance_prompt': False, 'seed': item['seed'],
                    'direction': 'south', 'view': 'side',
                    'subject_description': 'A clean-shaven smiling man with short swept brown hair, plain black short-sleeve T-shirt, blue jeans and dark shoes, full-body front-facing pixel-art game boss',
                    'initial_pose': 'Standing upright, both feet on the ground, both arms folded across his chest, facing the viewer',
                })
                receipt.write_text(json.dumps(result, indent=2))
            summary = lab.text(result)
            print(item['id'], summary, flush=True)
            job = re.search(r'job_id: (\S+)', summary)
            if result.get('isError') or not job:
                raise RuntimeError('No successful receipt; no automatic paid retry')
            cost = re.search(r'cost: ~?(\d+) generations', summary)
            item['generation'] = {'job_id': job[1], 'status': 'submitted', 'cost_generations': int(cost[1]) if cost else None}
            MANIFEST.write_text(json.dumps(spec, indent=2) + '\n')
        elif args.action == 'collect' and generation.get('job_id') and generation.get('status') != 'downloaded':
            result = lab.call('get_image', {'job_id': generation['job_id']})
            summary = lab.text(result)
            (RECEIPTS / (item['id'] + '_result.txt')).write_text(summary)
            print(item['id'], summary[:1000], flush=True)
            images = [c for c in result.get('content', []) if c['type'] == 'image']
            if not images:
                if result.get('isError') or re.search(r'\b(failed|failure)\b', summary, re.I):
                    raise RuntimeError('Generation failed; inspect receipt')
                continue
            frame_folder = item.get('frame_folder', item['id'])
            folder = FOLDER / frame_folder
            folder.mkdir(exist_ok=True)
            for i in range(item.get('frame_count', spec['frame_count']) + 1):
                target = folder / f'{i:03d}.png'
                if target.exists():
                    continue
                # Fetch by explicit index: inline results can be truncated or sampled.
                frame = lab.call('get_image', {'job_id': generation['job_id'], 'index': i})
                blocks = [c for c in frame.get('content', []) if c['type'] == 'image']
                if len(blocks) != 1:
                    raise RuntimeError(f'Expected one frame for {item["id"]}/{i}')
                target.write_bytes(base64.b64decode(blocks[0]['data']))
            generation['status'] = 'downloaded'
            generation['frame_files'] = [f'{frame_folder}/{i:03d}.png' for i in range(item.get('frame_count', spec['frame_count']) + 1)]
            MANIFEST.write_text(json.dumps(spec, indent=2) + '\n')
            print('Saved all frames:', item['id'], flush=True)
    (RECEIPTS / 'balance_latest.txt').write_text(lab.balance())


if __name__ == '__main__':
    main()
