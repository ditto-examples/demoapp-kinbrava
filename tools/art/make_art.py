#!/usr/bin/env python3
"""Generate an art set with PixelLab (create_image_pixen, 1 generation per image).

  tools/art/make_art.py portraits            # only images whose PNG is missing
  tools/art/make_art.py monsters spore_toad  # (re)make these ids

Each set lives in art/<set>/<set>.json: shared style/size/seed plus one subject per item (an item's
`style_override` replaces the shared style, e.g. for a swarm or a lone ghost).
Output: art/<set>/<file>.png (portraits: portrait_NN.png, others: <id>.png).
"""
import json, os, sys
sys.path.insert(0, os.path.dirname(__file__))
from pixellab import PixelLab

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))


def file_name(item) -> str:
    return f"portrait_{item['id']:02d}.png" if isinstance(item['id'], int) else f"{item['id']}.png"


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    art_set, wanted = sys.argv[1], set(sys.argv[2:])
    folder = os.path.join(ROOT, 'art', art_set)
    spec = json.load(open(os.path.join(folder, f'{art_set}.json')))
    todo = [i for i in spec['items']
            if str(i['id']) in wanted or (not wanted and not os.path.exists(os.path.join(folder, file_name(i))))]
    print(f'{len(todo)} image(s) to make', flush=True)
    lab = PixelLab()
    for item in todo:
        out = os.path.join(folder, file_name(item))
        ok = lab.pixen(item.get('style_override', spec['style']) + item['subject'], out, width=spec.get('width', spec.get('size')), height=spec.get('height', spec.get('size')),
                       outline=spec['outline'], detail=spec['detail'], seed=item.get('seed', spec['seed']),
                       no_background=spec.get('no_background', False))
        print(f"{item['id']} {item['name']}: {'ok' if ok else 'FAILED'}", flush=True)
        if ok and spec.get('record_jobs'):
            item['seed'], item['job_id'] = item.get('seed', spec['seed']), lab.last_job
            json.dump(spec, open(os.path.join(folder, f'{art_set}.json'), 'w'), indent=2, ensure_ascii=False)
    print(lab.balance().split('\n')[1])


if __name__ == '__main__':
    main()
