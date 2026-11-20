#!/usr/bin/env python3
"""Keep approved H3 head pixels during motion and prepare curated playback frames.

PixelLab supplies all motion. This deterministic export follows the head's
translation, restores the approved artwork, and offers a nearest-neighbor
12%-larger head. It never repaints or interpolates facial colors.
"""
import json
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[2]
FOLDER = ROOT / 'art/adam_boss_h3_animations'
MANIFEST = FOLDER / 'adam_boss_h3_animations.json'
WIDTH = 256
HEAD = (108, 8, 44, 60)


def rgba(path):
    return bytearray(subprocess.check_output(['magick', str(path), '-depth', '8', 'rgba:-']))


def save(data, path):
    path.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run(['magick', '-size', '256x256', '-depth', '8', 'rgba:-', 'PNG32:' + str(path)], input=data, check=True)


def head_component(data):
    # The highest connected opaque component in this central upper region is
    # the head; raised hands remain separate on the left. Stop above shoulders.
    allowed, warm = set(), set()
    for y in range(60):
        for x in range(104, 168):
            r, g, b, a = data[(y * WIDTH + x) * 4:(y * WIDTH + x) * 4 + 4]
            if a > 128 and not (g > r * 1.05 and g > b * .98):
                allowed.add((x, y))
                if r >= g + 4 and g >= b + 4 and r >= 25:
                    warm.add((x, y))
    seed = min(warm, key=lambda p: (p[1], abs(p[0] - 128)))
    pending, component = [seed], {seed}
    while pending:
        x, y = pending.pop()
        for point in [(x - 1, y), (x + 1, y), (x, y - 1), (x, y + 1)]:
            if point in allowed and point not in component:
                component.add(point)
                pending.append(point)
    assert len(component) > 300, 'Head detection failed; inspect frame'
    xs, ys = zip(*component)
    return component, ((min(xs) + max(xs)) / 2, min(ys), min(xs), max(xs))


def healing_layer(data, approved):
    # Keep the generated emerald aura behind the approved crossed-arms sprite.
    # The raw effect pass has a gray matte and holes in its shirt; neither is
    # usable character artwork. Green-only extraction preserves its animation.
    for p in range(0, len(data), 4):
        r, g, b, a = data[p:p + 4]
        if not (g > r * 1.05 and g > b * .98 and a):
            data[p:p + 4] = b'\0\0\0\0'
        if approved[p + 3]:
            data[p:p + 4] = approved[p:p + 4]
    return data


def restore_head(data, approved, source_bounds, scale):
    component, bounds = head_component(data)
    dx = round(bounds[0] - source_bounds[0])
    dy = bounds[1] - source_bounds[1]
    assert abs(dx) <= 20 and abs(dy) <= 20, ('Head moved beyond tracking region', dx, dy)
    x0, y0, w, h = HEAD
    # Remove the generated head component and its neck down to the source crop.
    # Preserve disconnected hands and effects outside the head silhouette.
    for x, y in component:
        p = (y * WIDTH + x) * 4
        data[p:p + 4] = b'\0\0\0\0'
    for y in range(60, min(256, y0 + h + dy)):
        for x in range(bounds[2], bounds[3] + 1):
            p = (y * WIDTH + x) * 4
            data[p:p + 4] = b'\0\0\0\0'
    tw, th = round(w * scale), round(h * scale)
    left = x0 + dx - (tw - w) // 2
    top = y0 + dy - (th - h)  # Anchor the neck, grow upward.
    copied = 0
    for ty in range(th):
        sy = min(h - 1, int((ty + .5) * h / th)) + y0
        for tx in range(tw):
            sx = min(w - 1, int((tx + .5) * w / tw)) + x0
            src = (sy * WIDTH + sx) * 4
            if not approved[src + 3]:
                continue
            x, y = left + tx, top + ty
            if 0 <= x < 256 and 0 <= y < 256:
                dst = (y * WIDTH + x) * 4
                data[dst:dst + 4] = approved[src:src + 4]
                copied += 1
    return data, {'x': dx, 'y': dy, 'source_pixels_copied': copied}


def main():
    spec = json.loads(MANIFEST.read_text())
    approved = rgba(ROOT / spec['source'])
    faces = {'open': approved, 'half': rgba(FOLDER / 'refinements/h3_eyes_half.png'), 'closed': rgba(FOLDER / 'refinements/h3_eyes_closed.png')}
    hand = rgba(FOLDER / 'refinements/vulcan_five_fingers.png')
    _, source_bounds = head_component(approved)
    for item in spec['items']:
        if item.get('generation', {}).get('status') != 'downloaded':
            continue
        files = item['generation']['frame_files']
        sequence = item.get('playback_indices', list(range(len(files))))
        results = {}
        for mode, scale in [('original', 1.0), ('detail', 1.12)]:
            paths, tracking = [], []
            for index, raw_index in enumerate(sequence):
                raw = ROOT / item['frame_overrides'][str(raw_index)] if str(raw_index) in item.get('frame_overrides', {}) else FOLDER / files[raw_index]
                data = rgba(raw)
                if item['id'] == 'executive_recovery':
                    data = healing_layer(data, approved)
                if item['id'] == 'vulcan_salute' and raw_index >= 4:
                    _, bounds = head_component(data)
                    hx = round(bounds[0] - source_bounds[0])
                    hy = bounds[1] - source_bounds[1]
                    for y in range(43):
                        for x in range(36):
                            dst = ((32 + hy + y) * 256 + 76 + hx + x) * 4
                            src = (y * 36 + x) * 4
                            data[dst:dst + 4] = hand[src:src + 4]
                blink_start = item['blink_start_frame']
                eyes = 'closed' if index == blink_start + 1 else 'half' if index in [blink_start, blink_start + 2] else 'open'
                data, offset = restore_head(data, faces[eyes], source_bounds, scale)
                offset['eyes'] = eyes
                relative = f'prepared/{mode}/{item["id"]}/{index:03d}.png'
                save(data, FOLDER / relative)
                paths.append(relative)
                tracking.append(offset)
            results[mode] = {'frame_files': paths, 'head_scale': scale, 'tracking': tracking}
        item['playback'] = results
        print(item['id'], len(sequence), 'prepared frames in each head-size option', flush=True)
    for mode, scale in [('original', 1.0), ('detail', 1.12)]:
        for eyes, face in faces.items():
            data, _ = restore_head(bytearray(approved), face, source_bounds, scale)
            save(data, FOLDER / f'prepared/{mode}/idle{"" if eyes == "open" else "_" + eyes}.png')
    spec['face_preservation'] = {'source': spec['source'], 'crop_xywh': list(HEAD),
                                 'method': 'Original H3 head pixels copied at tracked translation; point sampling only',
                                 'head_scale_options': [1.0, 1.12], 'default': 'detail'}
    spec['face_preservation']['blink'] = {'states': ['open', 'half', 'closed', 'half', 'open'], 'duration_ms_at_12_fps': 250, 'idle_period_ms': 3500, 'scope': 'Eye openings only; remaining H3 face pixels unchanged'}
    MANIFEST.write_text(json.dumps(spec, indent=2) + '\n')


if __name__ == '__main__':
    main()
