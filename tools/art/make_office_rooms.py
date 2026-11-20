#!/usr/bin/env python3
"""Generate the approved three-room first pass. Saves receipts before polling.

Existing receipts resume polling; an ambiguous submit is never automatically retried.
Uses the local account credential through pixellab.py; never saves credentials.
"""
import base64
import json
from pathlib import Path
import re
import time

from pixellab import PixelLab

ROOT = Path(__file__).resolve().parents[2]
FOLDER = ROOT / 'art/office_rooms'
SPEC = json.loads((FOLDER / 'office_rooms.json').read_text())
RECEIPTS = ROOT / 'build/art/office_receipts'
RECEIPTS.mkdir(parents=True, exist_ok=True)


def encoded(path):
    return base64.b64encode(path.read_bytes()).decode()


def main():
    lab = PixelLab()
    before = lab.balance()
    if not (RECEIPTS / 'balance_start.txt').exists():
        (RECEIPTS / 'balance_start.txt').write_text(before)
    print(before, flush=True)
    for item in SPEC['items']:
        output = FOLDER / (item['id'] + '.png')
        receipt = RECEIPTS / (item['id'] + '.json')
        marker = RECEIPTS / (item['id'] + '.submitted')
        if output.exists():
            print(item['id'], 'already downloaded', flush=True)
            continue
        if receipt.exists():
            result = json.loads(receipt.read_text())
        elif item.get('generation', {}).get('job_id'):
            result = {'content': [{'type': 'text', 'text': 'job_id: ' + item['generation']['job_id']}]}
        else:
            if marker.exists():
                raise RuntimeError('Uncertain submission; inspect account before retrying ' + item['id'])
            args = dict(description=SPEC['style'] + item['subject'],
                        width=SPEC['width'], height=SPEC['height'],
                        no_background=False, seed=SPEC['seed'],
                        style_image_base64=encoded((ROOT / SPEC['style_reference']).resolve()),
                        style_copy=SPEC['style_copy'],
                        reference_images=[{
                            'base64': encoded(Path(item['source_photo']).expanduser()),
                            'usage': 'Office architecture, materials, distinguishing landmarks and furniture only. OMIT ALL PEOPLE. Recompose into a wide empty battle room as described; do not copy photographic rendering.'}])
            assert len(args['description']) <= 2000
            marker.write_text('Submission initiated. Do not automatically resubmit.\n')
            result = lab.call(SPEC['model'], args)
            receipt.write_text(json.dumps(result, indent=2))
        message = lab.text(result)
        print(item['id'], message, flush=True)
        match = re.search(r'job_id[:\s]+[`\"]?([\w-]+)', message)
        if not match or result.get('isError'):
            raise RuntimeError('No successful job receipt; inspect saved response')
        job = match.group(1)
        for _ in range(160):
            result = lab.call('get_image', {'job_id': job})
            images = [c for c in result.get('content', []) if c['type'] == 'image']
            if images:
                if len(images) != 1:
                    raise RuntimeError('Unexpected candidate count; inspect before choosing')
                output.write_bytes(base64.b64decode(images[0]['data']))
                (RECEIPTS / (item['id'] + '.result.txt')).write_text(lab.text(result))
                print('Saved', output, flush=True)
                break
            message = lab.text(result)
            print(item['id'], message[:240], flush=True)
            if result.get('isError') or re.search(r'\b(failed|failure)\b', message, re.I):
                raise RuntimeError('Job failed; no automatic regeneration')
            time.sleep(8)
        else:
            raise RuntimeError('Polling timed out; rerun to resume the existing job')
    after = lab.balance()
    (RECEIPTS / 'balance_end.txt').write_text(after)
    print(after, flush=True)


if __name__ == '__main__':
    main()
