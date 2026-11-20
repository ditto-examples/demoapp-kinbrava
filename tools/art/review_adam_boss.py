#!/usr/bin/env python3
"""Standalone Adam boss selection page with adjustable office scene previews."""
import base64
import html
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ART_SET = sys.argv[1] if len(sys.argv) > 1 else 'adam_boss'
FOLDER = ROOT / 'art' / ART_SET


def uri(path):
    mime = 'image/jpeg' if path.suffix.lower() in ('.jpg', '.jpeg') else 'image/png'
    return f'data:{mime};base64,' + base64.b64encode(path.read_bytes()).decode()


def main():
    spec = json.loads((FOLDER / (ART_SET + '.json')).read_text())
    background = uri(ROOT / spec['room_reference'])
    cards = []
    for item in spec['items']:
        sprite = uri(FOLDER / (item['id'] + '.png'))
        name = html.escape(item['name'])
        label = html.escape(item.get('label', item['id'][-1].upper()))
        cards.append(f'''<article><div class="card-heading"><span class="badge">{label}</span><h2>{name.split(' · ')[1]}</h2></div>
<button class="scene" aria-label="Enlarge {name} in Ditto Office Main"><img class="room" src="{background}" alt="Ditto Office Main"><span class="dim"></span><img class="boss" src="{sprite}" alt="{name} boss sprite"></button>
<div class="caption">Ditto Office Main · foreground composition</div>
<button class="checker sprite-zoom" aria-label="Inspect {name} transparent sprite"><img src="{sprite}" alt="{name}, full body pixel art"></button>
<div class="caption">256 × 256 transparent PNG · click for detail</div>
<p class="pose">{html.escape(item['subject'])}</p><a class="download" href="{sprite}" download="{item['id']}.png">Download variant {label} ↗</a></article>''')
    photos = []
    for filename, label in [('adam-fish.jpg', 'Portrait reference'), ('adam-business.png', 'Face detail reference')]:
        photos.append(f'<figure><img src="{uri(Path.home()/"Downloads/adam"/filename)}" alt="{label}"><figcaption>{label}</figcaption></figure>')
    page = '''<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Adam Fish · Secret Boss Review</title><style>
:root{color-scheme:dark;--bg:#101419;--panel:#192029;--line:#303945;--ink:#f2ecdf;--muted:#a7b3bf;--accent:#e5be70;--boss-size:43.75%;--dim:.28}*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--ink);font:15px/1.6 system-ui,sans-serif}.wrap{max-width:1700px;padding:0 32px;margin:auto}header{padding:44px 0 30px}a{color:var(--accent)}.eyebrow{color:var(--accent);font-size:12px;letter-spacing:2px;font-weight:700}h1{font-size:clamp(32px,4vw,56px);line-height:1.15;letter-spacing:-1.5px;margin:10px 0 16px}header p{max-width:860px;color:var(--muted)}.back{float:right;font-size:13px}.tags{display:flex;gap:8px;flex-wrap:wrap}.tags span{border:1px solid var(--line);border-radius:5px;padding:4px 10px;font-size:12px}.toolbar{position:sticky;top:0;z-index:3;background:#101419f5;backdrop-filter:blur(12px);border-block:1px solid var(--line);padding:14px 0}.tools{display:flex;gap:25px;align-items:center;flex-wrap:wrap}.scale{display:flex;align-items:center;gap:12px}input{accent-color:var(--accent)}input[type=range]{width:180px}output{font-variant-numeric:tabular-nums;min-width:48px}.reset,.close{border:1px solid var(--line);background:var(--panel);color:var(--ink);padding:7px 12px;border-radius:5px;cursor:pointer}.grid{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:22px;margin:30px 0 40px}article{padding:16px;background:var(--panel);border:1px solid var(--line);border-radius:9px}.card-heading{display:flex;gap:10px;align-items:center;margin:0 0 16px}h2{font-size:21px;margin:0}.badge{width:29px;height:29px;display:grid;place-items:center;border:1px solid var(--accent);color:var(--accent);border-radius:5px;font-size:12px;font-weight:700}button.scene{padding:0;cursor:zoom-in}.scene{width:100%;aspect-ratio:4/3;position:relative;display:block;overflow:hidden;border:1px solid var(--line);background:#111;border-radius:5px}.room{width:100%;height:100%;object-fit:contain;display:block;image-rendering:auto}.dim{position:absolute;inset:0;background:black;opacity:var(--dim)}.boss{position:absolute;width:var(--boss-size);height:auto;left:50%;bottom:12%;transform:translateX(-50%);image-rendering:pixelated}.caption{font-size:11px;color:var(--muted);margin-top:6px}.checker{background:repeating-conic-gradient(#262e37 0% 25%,#303a46 0% 50%) 50%/20px 20px}.sprite-zoom{width:100%;height:280px;display:grid;place-items:center;padding:12px;border:1px solid var(--line);border-radius:5px;cursor:zoom-in;margin-top:20px}.sprite-zoom img{height:256px;width:256px;max-width:100%;object-fit:contain;image-rendering:pixelated}.pose{color:var(--muted);font-size:13px;min-height:100px}.download{display:block;text-align:center;text-decoration:none;border:1px solid var(--line);border-radius:5px;padding:10px}.download:hover{border-color:var(--accent)}.sources{border-top:1px solid var(--line);padding:35px 0;display:grid;grid-template-columns:1fr 1fr;gap:32px}.photos{display:flex;gap:16px}figure{margin:0;max-width:200px}figure img{width:100%;height:200px;object-fit:contain;background:#111}figcaption{font-size:11px;color:var(--muted)}.sources p{color:var(--muted);max-width:620px}footer{color:var(--muted);font-size:12px;padding:0 0 40px}dialog{background:var(--bg);border:1px solid var(--line);border-radius:9px;width:min(1080px,95vw);max-height:95vh;padding:18px}dialog::backdrop{background:#000d}dialog .close{float:right;margin-bottom:12px}#detail{clear:both}#detail>.scene{width:min(100%,900px);margin:auto}#detail>.sprite-detail{height:70vh;display:grid;place-items:center}#detail>.sprite-detail img{height:min(512px,65vh);width:auto;image-rendering:pixelated}.hint{font-size:12px;color:var(--muted)}button:focus-visible,a:focus-visible,input:focus-visible{outline:2px solid var(--accent);outline-offset:4px}@media(max-width:1050px){.grid{grid-template-columns:1fr}.wrap{max-width:760px;padding:0 20px}.pose{min-height:0}.sources{grid-template-columns:1fr}.back{float:none;display:block;margin-bottom:14px}}@media(min-width:1051px) and (max-width:1300px){.wrap{padding:0 20px}.grid{gap:14px}article{padding:12px}h2{font-size:18px}}
</style></head><body><div class="wrap"><header><a class="back" href="office_rooms.html">← Office room review</a><span class="eyebrow">RUNE RAID / SECRET BOSS / CHARACTER STUDIES</span><h1>Adam Fish. The final encounter.</h1><p>Three takes on the hidden office boss. Same black shirt, blue jeans and clean-shaven face; different attitudes. Each sprite is shown against Ditto Office Main at the same scale.</p><div class="tags"><span>3 pose variations</span><span>Transparent 256 × 256 PNGs</span><span>PixelLab Pro · 30 credits total</span><span>Drafts for selection</span></div></header></div>
<div class="toolbar"><div class="wrap tools"><label class="scale">Boss scale <input id="scale" type="range" min="130" max="240" value="210" step="5"><output id="size">210 px</output></label><label><input id="dim" type="checkbox" checked> Game background dimming</label><button class="reset" id="reset">Reset preview</button><span class="hint">Click a scene or sprite to enlarge</span></div></div>
<main class="wrap"><div class="grid">CARDS</div><section class="sources"><div><span class="eyebrow">LIKENESS & SCALE</span><h2>Built from your photo references</h2><p>The portraits guide the face and hair, with the standing photo guiding body build. Facial hair is explicitly excluded. The existing Bone Knight sprite supplies outline, pixel detail and shading references; the office supplies lighting context.</p><p>The default preview uses a 210-pixel sprite box in a 480 × 360 scene, matching the current main checkout’s boss sizing. Placement is adjusted to the foreground floor for this composition preview. The slider changes only the preview, never the PNG.</p></div><div class="photos">PHOTOS</div></section><footer>Concept review only: these characters have not been installed in the game. Office previews are browser compositions, not running-game screenshots. Choose A, B or C and describe any changes you want to the face, pose or proportions.</footer></main>
<dialog id="viewer"><button class="close">Close ✕</button><div id="detail"></div></dialog><script>
const scale=document.getElementById('scale'), dim=document.getElementById('dim');function sync(){document.documentElement.style.setProperty('--boss-size',(Number(scale.value)/480*100)+'%');document.documentElement.style.setProperty('--dim',dim.checked?'.28':'0');document.getElementById('size').value=scale.value+' px'}scale.addEventListener('input',sync);dim.addEventListener('change',sync);document.getElementById('reset').addEventListener('click',()=>{scale.value=210;dim.checked=true;sync()});const viewer=document.getElementById('viewer'),detail=document.getElementById('detail');document.querySelectorAll('button.scene').forEach(button=>button.addEventListener('click',()=>{detail.replaceChildren();const scene=document.createElement('div');scene.className='scene';for(const child of button.children)scene.append(child.cloneNode(true));detail.append(scene);viewer.showModal()}));document.querySelectorAll('.sprite-zoom').forEach(button=>button.addEventListener('click',()=>{detail.replaceChildren();const box=document.createElement('div');box.className='checker sprite-detail';box.append(button.querySelector('img').cloneNode(true));detail.append(box);viewer.showModal()}));viewer.querySelector('.close').addEventListener('click',()=>viewer.close());viewer.addEventListener('click',event=>{if(event.target===viewer)viewer.close()});
</script></body></html>'''
    page = page.replace('CARDS', '\n'.join(cards)).replace('PHOTOS', '\n'.join(photos))
    if ART_SET == 'adam_boss_likeness':
        faces = []
        for label, path in [('Original C', ROOT / 'art/adam_boss/adam_c.png')] + [(i['label'], FOLDER / (i['id'] + '.png')) for i in spec['items']]:
            faces.append(f'<figure><div class="face-crop checker"><img src="{uri(path)}" alt="{label} enlarged face"></div><figcaption>{label} · enlarged face pixels</figcaption></figure>')
        portraits = ''.join(f'<figure><img style="height:224px;width:auto;max-width:100%;object-fit:contain" src="{uri(ROOT / "build/art/adam_likeness_refs" / filename)}" alt="{label}"><figcaption>{label}</figcaption></figure>' for filename, label in [('fish_face.png', 'Casual portrait reference'), ('business_face.png', 'Business portrait reference')])
        studies = '<section class="face-studies"><span class="eyebrow">FACE COMPARISON / ORIGINAL C + NEW PASSES</span><h2>Compare likeness first</h2><p class="hint">These are enlarged pixels from the actual sprites, not separate portrait generations.</p><div class="face-grid">' + ''.join(faces) + '</div><div class="photos" style="margin-top:20px">' + portraits + '</div></section>'
        page = page.replace('</style>', '.face-studies{margin-top:30px}.face-grid{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:16px;margin-top:20px}.face-grid figure{max-width:none}.face-crop{position:relative;width:100%;max-width:256px;height:224px;overflow:hidden}.face-crop img{position:absolute;max-width:none;width:1024px;height:1024px;left:calc(50% - 512px);top:-32px;image-rendering:pixelated}.face-studies p{color:var(--muted)}@media(max-width:760px){.face-grid{grid-template-columns:repeat(2,minmax(0,1fr))}} </style>')
        page = page.replace('<main class="wrap"><div class="grid">', '<main class="wrap">' + studies + '<div class="grid">')
        page = page.replace('Adam Fish · Secret Boss Review', 'Adam Fish · Likeness Round 2')
        page = page.replace('Adam Fish. The final encounter.', 'Adam Fish. A closer likeness.')
        page = page.replace('Three takes on the hidden office boss. Same black shirt, blue jeans and clean-shaven face; different attitudes. Each sprite is shown against Ditto Office Main at the same scale.', 'Three new likeness studies based on variant C. The face is guided by tight portrait references; the open-hand pose, black shirt, jeans and clean-shaven requirement remain. Compare the enlarged faces with original C, then check each in the office.')
        page = page.replace('3 pose variations', '3 new likeness studies').replace('PixelLab Pro · 30 credits total', 'Round 2 · 30 credits')
        page = page.replace('The portraits guide the face and hair, with the standing photo guiding body build. Facial hair is explicitly excluded. The existing Bone Knight sprite supplies outline, pixel detail and shading references; the office supplies lighting context.', 'C supplies the pose and pixel styling. Tight crops of the casual and business portraits guide the new facial structure and smile. The standing photograph and monster style reference are omitted from this pass to focus the model on likeness. Facial hair remains explicitly excluded.')
        page = page.replace('Choose A, B or C', 'Choose C1, C2 or C3')
        page = page.replace('← Office room review', '← Previous boss variants').replace('href="office_rooms.html"', 'href="adam_boss.html"')
    output = ROOT / 'build/art' / (ART_SET + '.html')
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(page)
    print(output)


if __name__ == '__main__':
    main()
