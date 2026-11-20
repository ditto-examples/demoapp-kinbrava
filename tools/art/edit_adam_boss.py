#!/usr/bin/env python3
"""Resume-safe localized PixelLab edit of the selected C3 sprite."""
import base64
import json
from pathlib import Path
import re
import time
import sys
from pixellab import PixelLab

ROOT = Path(__file__).resolve().parents[2]
ART_SET = sys.argv[1] if len(sys.argv) > 1 else 'adam_boss_selected'
FOLDER = ROOT / 'art' / ART_SET
MANIFEST = FOLDER / (ART_SET + '.json')
RECEIPTS = ROOT / 'build/art' / ('adam_selected_receipts' if ART_SET == 'adam_boss_selected' else ART_SET + '_receipts')


def main():
    spec = json.loads(MANIFEST.read_text())
    item = spec['items'][0]
    output = FOLDER / (item['id'] + '.png')
    if output.exists():
        print('Already downloaded:', output)
        return
    RECEIPTS.mkdir(parents=True, exist_ok=True)
    lab = PixelLab()
    receipt = RECEIPTS / 'submit.json'
    marker = RECEIPTS / 'submitted'
    if not item.get('generation', {}).get('job_id'):
        if receipt.exists():
            result = json.loads(receipt.read_text())
        else:
            if marker.exists():
                raise RuntimeError('Uncertain submission; inspect account before retrying')
            (RECEIPTS / 'balance_start.txt').write_text(lab.balance())
            args = dict(spec['edit'], image_base64=base64.b64encode((ROOT / spec['source']).read_bytes()).decode())
            marker.write_text('Submission initiated; do not retry blindly.\n')
            result = lab.call(spec['model'], args)
            receipt.write_text(json.dumps(result, indent=2))
        text = lab.text(result)
        print(text, flush=True)
        job = re.search(r'job_id: (\S+)', text)
        if result.get('isError') or not job:
            raise RuntimeError('No successful job receipt')
        cost = re.search(r'cost: (\d+) generations', text)
        item['generation'] = {'job_id': job[1], 'cost_generations': int(cost[1]) if cost else None, 'status': 'submitted'}
        MANIFEST.write_text(json.dumps(spec, indent=2) + '\n')
    for _ in range(120):
        result = lab.call('get_image', {'job_id': item['generation']['job_id']})
        images = [c for c in result.get('content', []) if c['type'] == 'image']
        if images:
            if len(images) != 1:
                raise RuntimeError('Unexpected image count')
            output.write_bytes(base64.b64decode(images[0]['data']))
            item['generation']['status'] = 'downloaded'
            MANIFEST.write_text(json.dumps(spec, indent=2) + '\n')
            (RECEIPTS / 'result.txt').write_text(lab.text(result))
            (RECEIPTS / 'balance_end.txt').write_text(lab.balance())
            print('Saved', output, flush=True)
            return
        text = lab.text(result)
        print(text[:200], flush=True)
        if result.get('isError') or re.search(r'\b(failed|failure)\b', text, re.I):
            raise RuntimeError('Edit failed; no automatic paid retry')
        time.sleep(10)
    raise RuntimeError('Timed out; rerun to resume existing job')


if __name__ == '__main__':
    main()
