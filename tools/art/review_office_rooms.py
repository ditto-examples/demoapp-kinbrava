#!/usr/bin/env python3
"""Create a standalone local review page; no uploads or external dependencies."""
import base64
import html
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
FOLDER = ROOT / 'art/office_rooms'
SPEC = json.loads((FOLDER / 'office_rooms.json').read_text())


def uri(path):
    mime = 'image/jpeg' if path.suffix.lower() in ('.jpg', '.jpeg') else 'image/png'
    return 'data:' + mime + ';base64,' + base64.b64encode(path.read_bytes()).decode()


def main():
    monster = uri(ROOT / 'art/monsters/bone_knight.png')
    cards = []
    for index, item in enumerate(SPEC['items'], 1):
        output = FOLDER / (item['id'] + '.png')
        if not output.exists():
            raise RuntimeError('Missing generated room: ' + str(output))
        picture = uri(output)
        name = html.escape(item['name'])
        cards.append(f'''<section class="room" id="{item['id']}">
<div class="room-title"><div><span class="eyebrow">ROOM 0{index}</span><h2>{name}</h2></div>
<a class="button" href="{picture}" download="{output.name}">Download PNG ↗</a></div>
<div class="comparison"><figure class="photo"><div class="photo-box"><img src="{uri(Path(item['source_photo']).expanduser())}" alt="Original {name} office photograph"></div><figcaption>Original photograph · full frame</figcaption></figure>
<figure><button class="art zoom" aria-label="Enlarge {name}"><img class="background" src="{picture}" alt="Generated pixel art of {name}"><span class="shade"></span><img class="monster" src="{monster}" alt=""></button><figcaption>PixelLab Pro · 576 × 432 · click to enlarge</figcaption></figure></div>
<details><summary>Art direction</summary><p>{html.escape(item['subject'])}</p></details></section>''')
    reference = []
    for name, path in [('Great Hall · generation style reference', FOLDER / 'references/great_hall.png'), ('Crypt · existing game room', ROOT / 'art/backgrounds/crypt.png'), ('Jungle Courtyard · existing game room', FOLDER / 'references/jungle_courtyard.png')]:
        reference.append(f'<figure><button class="art zoom" aria-label="Enlarge {name}"><img src="{uri(path)}" alt="{name}"></button><figcaption>{name}</figcaption></figure>')
    page = '''<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Ditto Office · Room Art Review</title>
<style>
:root{color-scheme:dark;--bg:#11151a;--panel:#1a2027;--line:#303943;--text:#f1eadd;--muted:#a6b2bb;--accent:#d8ee9d}*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--text);font:16px/1.6 system-ui,sans-serif}main,header,.toolbar-inner{max-width:1320px;margin:auto;padding:0 36px}header{padding-top:54px;padding-bottom:32px}.eyebrow{font-size:12px;letter-spacing:2px;color:var(--accent);font-weight:700}h1{font-size:clamp(32px,5vw,60px);line-height:1.1;margin:12px 0 20px;letter-spacing:-2px}h2{font-size:27px;line-height:1.2;margin:5px 0}p{max-width:820px;color:var(--muted)}.tags{display:flex;flex-wrap:wrap;gap:8px}.tags span{border:1px solid var(--line);border-radius:5px;padding:4px 10px;font-size:12px}.toolbar{position:sticky;top:0;background:#11151af5;z-index:5;border-block:1px solid var(--line);backdrop-filter:blur(12px)}.toolbar-inner{display:flex;justify-content:space-between;align-items:center;gap:20px;min-height:68px;flex-wrap:wrap;padding-block:12px}nav{display:flex;gap:22px}a{color:var(--accent);text-decoration:none}a:hover{text-decoration:underline}.controls{display:flex;gap:18px;font-size:13px}input{accent-color:var(--accent);margin-right:7px}.room{scroll-margin-top:90px;padding:40px 0;border-bottom:1px solid var(--line)}.room-title{display:flex;align-items:center;justify-content:space-between;gap:20px;margin-bottom:20px}.button{border:1px solid var(--line);padding:9px 15px;border-radius:6px;font-size:13px;white-space:nowrap}.comparison{display:grid;grid-template-columns:1fr 1fr;gap:24px}figure{margin:0;min-width:0}.photo-box{aspect-ratio:4/3;background:#090d11;display:grid;place-items:center;overflow:hidden;border:1px solid var(--line);border-radius:6px}.photo-box img{max-width:100%;max-height:100%;width:100%;height:100%;object-fit:contain}.art{display:block;border:1px solid var(--line);padding:0;width:100%;aspect-ratio:4/3;overflow:hidden;position:relative;cursor:zoom-in;background:#090d11;border-radius:6px}.art>img:not(.monster){display:block;width:100%;height:100%;object-fit:contain;image-rendering:pixelated}.shade{position:absolute;inset:0;background:#000;opacity:0;pointer-events:none}body.dim .shade{opacity:.28}.monster{position:absolute;display:none;width:28%;height:auto;left:36%;bottom:20%;image-rendering:pixelated;pointer-events:none}body.monsters .monster{display:block}figcaption{font-size:12px;color:var(--muted);margin-top:8px}details{margin-top:20px;font-size:13px}summary{cursor:pointer;color:var(--muted)}details p{margin-top:10px}.reference{padding:44px 0}.reference-grid{display:grid;grid-template-columns:repeat(3,1fr);gap:20px;margin-top:24px}footer{padding:16px 0 50px;color:var(--muted);font-size:12px}dialog{width:min(1200px,96vw);border:1px solid var(--line);background:var(--bg);padding:18px;border-radius:8px}dialog::backdrop{background:#000c}dialog img{display:block;max-width:100%;max-height:82vh;margin:auto;image-rendering:pixelated}dialog .close{float:right;background:var(--panel);border:1px solid var(--line);color:var(--text);padding:8px 16px;cursor:pointer;margin-bottom:12px}button:focus-visible,a:focus-visible{outline:3px solid var(--accent);outline-offset:4px}@media(max-width:760px){main,header,.toolbar-inner{padding-left:18px;padding-right:18px}.comparison,.reference-grid{grid-template-columns:1fr}.room-title{align-items:flex-start}.controls{flex-wrap:wrap}.toolbar-inner{gap:10px}h2{font-size:22px}h1{letter-spacing:-1px}}
</style></head><body>
<header><span class="eyebrow">RUNE RAID / ART REVIEW / FIRST PASS</span><h1>Welcome to the Ditto office.</h1><p>Three real spaces, reimagined as pixel-art battle rooms. Compare the architecture with each photo, check the empty floor, and use the game references below to judge the style.</p><div class="tags"><span>3 room concepts</span><span>576 × 432 PNG</span><span>PixelLab Pro</span><span>Drafts for review</span></div></header>
<div class="toolbar"><div class="toolbar-inner"><nav aria-label="Rooms"><a href="#office_cubes">01 Cubes</a><a href="#office_kitchen">02 Kitchen</a><a href="#office_main">03 Main</a></nav><div class="controls"><label><input id="dim" type="checkbox">Game dimming (28%)</label><label><input id="monsters" type="checkbox">Monster overlay</label></div></div></div>
<main>CARDS<section class="reference"><span class="eyebrow">STYLE COMPARISON</span><h2>Already in Rune Raid</h2><p>The Great Hall supplied the pixel detail, edges and shading reference. The office rooms retain their own brick, wood, green and blue palette.</p><div class="reference-grid">REFERENCES</div></section>
<footer>Local review only. These drafts have not been installed in the game. Monster overlay is a composition mockup using an existing sprite, not a running-game screenshot. Source photographs retain their original people; generated room backgrounds should be unoccupied. Zoom and PNG downloads show the original generated image without preview overlays.</footer></main>
<dialog id="viewer"><button class="close" type="button">Close ✕</button><img alt="Enlarged room artwork"></dialog>
<script>for(const id of ['dim','monsters'])document.getElementById(id).addEventListener('change',e=>document.body.classList.toggle(id,e.target.checked));const viewer=document.getElementById('viewer');document.querySelectorAll('.zoom').forEach(button=>button.addEventListener('click',()=>{const src=button.querySelector('img');viewer.querySelector('img').src=src.src;viewer.querySelector('img').alt=src.alt;viewer.showModal()}));viewer.querySelector('.close').addEventListener('click',()=>viewer.close());viewer.addEventListener('click',e=>{if(e.target===viewer)viewer.close()});</script></body></html>'''
    page = page.replace('CARDS', '\n'.join(cards)).replace('REFERENCES', '\n'.join(reference))
    output = ROOT / 'build/art/office_rooms.html'
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(page)
    print(output)


if __name__ == '__main__':
    main()
