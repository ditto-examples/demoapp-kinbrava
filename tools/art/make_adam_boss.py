#!/usr/bin/env python3
"""Generate/resume three authorized Adam boss variants. Never blindly retry submissions."""
import base64
import json
from pathlib import Path
import re
import sys
import time
from pixellab import PixelLab

ROOT = Path(__file__).resolve().parents[2]
ART_SET = sys.argv[1] if len(sys.argv) > 1 else 'adam_boss'
FOLDER = ROOT / 'art' / ART_SET
MANIFEST = FOLDER / (ART_SET + '.json')
RECEIPTS = ROOT / 'build/art' / ('adam_receipts' if ART_SET == 'adam_boss' else ART_SET + '_receipts')
RECEIPTS.mkdir(parents=True, exist_ok=True)


def encoded(path):
    return base64.b64encode(path.read_bytes()).decode()


def resolve(path):
    return Path(path).expanduser() if path.startswith('~') else ROOT / path


def main():
    spec = json.loads(MANIFEST.read_text())
    lab = PixelLab()
    start = RECEIPTS / 'balance_start.txt'
    if not start.exists():
        start.write_text(lab.balance())
    references = [{'base64': encoded(resolve(r['path'])), 'usage': r['usage']} for r in spec['references']]
    style = encoded(ROOT / spec['style_reference'])
    # Submit once per variant; all jobs can progress while results are polled.
    for item in spec['items']:
        if item.get('generation', {}).get('job_id'):
            continue
        receipt = RECEIPTS / (item['id'] + '.json')
        marker = RECEIPTS / (item['id'] + '.submitted')
        if receipt.exists():
            result = json.loads(receipt.read_text())
        else:
            if marker.exists():
                raise RuntimeError('Uncertain submission: inspect account before retrying ' + item['id'])
            prompt = spec['style'] + item['subject']
            assert len(prompt) <= 2000
            marker.write_text('Submission started; do not automatically retry.\n')
            item_references = [{'base64': encoded(resolve(r['path'])), 'usage': r['usage']} for r in item['references']] if 'references' in item else references
            result = lab.call(spec['model'], dict(description=prompt, width=256, height=256,
                no_background=True, seed=item['seed'], reference_images=item_references,
                style_image_base64=style, style_copy=spec['style_copy']))
            receipt.write_text(json.dumps(result, indent=2))
        text = lab.text(result)
        job = re.search(r'job_id: (\S+)', text)
        cost = re.search(r'cost: (\d+) generations', text)
        if result.get('isError') or not job or not cost:
            print(text, flush=True)
            raise RuntimeError('Submission refused or uncertain; no automatic retry')
        item['generation'] = {'job_id': job[1], 'cost_generations': int(cost[1]), 'status': 'submitted'}
        MANIFEST.write_text(json.dumps(spec, indent=2) + '\n')
        print(item['id'], 'job:', job[1], 'cost:', cost[1], flush=True)
        if int(cost[1]) > 10:
            raise RuntimeError('Unexpected price; stop before submitting additional jobs')
    for item in spec['items']:
        output = FOLDER / (item['id'] + '.png')
        if output.exists():
            continue
        previous = ''
        for _ in range(160):
            result = lab.call('get_image', {'job_id': item['generation']['job_id']})
            pictures = [c for c in result.get('content', []) if c['type'] == 'image']
            text = lab.text(result)
            if pictures:
                if len(pictures) != 1:
                    raise RuntimeError('Unexpected candidate count; inspect before selecting')
                output.write_bytes(base64.b64decode(pictures[0]['data']))
                (RECEIPTS / (item['id'] + '.result.txt')).write_text(text)
                item['generation']['status'] = 'downloaded'
                MANIFEST.write_text(json.dumps(spec, indent=2) + '\n')
                print('Saved', output, flush=True)
                break
            if result.get('isError') or re.search(r'\b(failed|failure)\b', text, re.I):
                raise RuntimeError(text[:300])
            progress = text.splitlines()[0] if text else 'Processing'
            if progress != previous:
                print(item['id'], progress, flush=True)
                previous = progress
            time.sleep(10)
        else:
            raise RuntimeError('Timed out; rerun to resume existing jobs')
    end = lab.balance()
    (RECEIPTS / 'balance_end.txt').write_text(end)
    print(end, flush=True)


if __name__ == '__main__':
    main()
