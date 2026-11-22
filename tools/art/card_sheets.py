#!/usr/bin/env python3
"""Review sheets for the card art (PNG, via headless Chrome; no PIL needed):

  tools/art/card_sheets.py   ->  build/art/cards_contact.png  (all card pictures, labelled)
                                 build/art/card_frames_sheet.png (the 8 frames, raw and wrapped around
                                 sample cards at real size, drawn 2x like a phone screen)

Frames are drawn with their measured nineSlice from art/ui/ui.json (CSS border-image), the way the
apps stretch them. Card pictures come from art/cards/cards.json.
"""
import base64, html, json, os, subprocess

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
OUT = os.path.join(ROOT, 'build', 'art')
CHROME = '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'
cards = json.load(open(os.path.join(ROOT, 'art', 'cards', 'cards.json')))['items']
ui = {i['id']: i for i in json.load(open(os.path.join(ROOT, 'art', 'ui', 'ui.json')))['items']}
FONT = os.path.join(ROOT, 'art', 'fonts', 'PixelifySans-Bold.ttf')


def url(path, mime='image/png'):
    return f'data:{mime};base64,' + base64.b64encode(open(path, 'rb').read()).decode()


def pic(card_id):
    p = os.path.join(ROOT, 'art', 'cards', f'{card_id}.png')
    return url(p) if os.path.exists(p) else ''


def framed(frame_id, inner, w, h, border, cls=''):
    f, it = os.path.join(ROOT, 'art', 'ui', f'{frame_id}.png'), ui.get(frame_id, {})
    n = it.get('nineSlice')
    if not (os.path.exists(f) and n):
        return f'<div class="framed {cls}" style="width:{w}px;height:{h}px;border:{border}px solid #666">{inner}</div>'
    return (f'<div class="framed {cls}" style="width:{w}px;height:{h}px;border:{border}px solid transparent;'
            f'border-image:url({url(f)}) {n["top"]} {n["right"]} {n["bottom"]} {n["left"]} fill / {border}px stretch">{inner}</div>')


def card(c, w=78, h=132, border=11):
    inner = (f'<div class="pic" style="background-image:url({pic(c["id"])})"></div>'
             f'<div class="nm">{html.escape(c["name"])}</div><div class="rules">Deal 12 damage</div>')
    return framed(c['frame'], inner, w, h, border, 'card')


CSS = f'''@font-face{{font-family:Pix;src:url({url(FONT, 'font/ttf')})}}
body{{margin:0;padding:20px;background:#14101C;color:#F2EAD8;font-family:Pix,sans-serif}}h1{{color:#FFD75E;margin:0 0 12px;font-size:22px}}
.framed{{box-sizing:border-box;image-rendering:pixelated;display:flex;flex-direction:column}}
.card .pic{{height:52px;background-size:cover;background-position:center;image-rendering:pixelated;box-shadow:0 0 0 1px #000}}
.card .nm{{margin-top:3px;text-align:center;font-size:9px;color:#1a1020;background:#e8dcc0;box-shadow:0 0 0 1px #000}}
.card .rules{{flex:1;margin-top:4px;font-size:8px;color:#cbbfdc;text-align:center}}
img{{image-rendering:pixelated}}.lbl{{font-size:13px;margin-top:4px}}.sub{{font-size:11px;color:#B9AED0}}
.checker{{background:repeating-conic-gradient(#777 0 25%,#999 0 50%) 0 0/10px 10px;padding:6px;display:inline-block}}'''


def shoot(name, body, width, height, scale):
    page = os.path.join(OUT, f'{name}.html')
    open(page, 'w').write(f'<!doctype html><meta charset="utf-8"><style>{CSS}</style>{body}')
    png = os.path.join(OUT, f'{name}.png')
    subprocess.run([CHROME, '--headless=new', '--disable-gpu', '--hide-scrollbars', f'--force-device-scale-factor={scale}',
                    f'--window-size={width},{height}', f'--screenshot={png}', 'file://' + page],
                   check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    print(png)


os.makedirs(OUT, exist_ok=True)

# 1. Contact sheet: every picture at 1.5x its 192x160 pixels, name + frame kind under it.
cols = 6
tiles = ''.join(f'''<div><img src="{pic(c['id'])}" style="width:288px;height:240px;display:block;background:#333">
<div class="lbl">{i + 1}. {html.escape(c['name'])}</div><div class="sub">{c['id']} · {c['frame'].replace('card_frame_', '')} frame</div></div>'''
                for i, c in enumerate(cards))
rows = (len(cards) + cols - 1) // cols
shoot('cards_contact', f'<h1>Rune Raid · card pictures ({len(cards)})</h1><div style="display:grid;grid-template-columns:repeat({cols},288px);gap:16px 14px">{tiles}</div>',
      20 * 2 + cols * 288 + (cols - 1) * 14, 60 + rows * 290, 1)

# 2. Frames: raw panel on a checkerboard, then wrapped around real-size sample cards (rendered at 2x like a phone).
frames = [k for k in ui if k.startswith('card_frame_')]
blocks = []
for fid in frames:
    raw = os.path.join(ROOT, 'art', 'ui', f'{fid}.png')
    sample = [c for c in cards if c['frame'] == fid][:3]
    rawimg = f'<div class="checker"><img src="{url(raw)}" style="height:200px"></div>' if os.path.exists(raw) else '<div>not generated</div>'
    blocks.append(f'''<div style="display:flex;gap:16px;align-items:flex-end;margin-bottom:18px">{rawimg}
<div style="display:flex;gap:6px">{"".join(card(c) for c in sample)}</div>
<div><div class="lbl">{fid}</div><div class="sub">{json.dumps(ui.get(fid, {}).get('nineSlice'))}<br>{", ".join(c['name'] for c in cards if c['frame'] == fid)}</div></div></div>''')
wide = []
for fid, text in (('message_frame', '<div style="color:#ffd27a;font-size:12px;text-align:center;margin:auto">Adam is charging a big hit — guard now!</div>'),
                  ('you_card_frame', '<div style="display:flex;gap:8px;align-items:center;height:100%"><div style="width:26px;height:26px;border-radius:50%;background:#7a5;box-shadow:0 0 0 2px #c8803a"></div><div style="flex:1"><div style="height:6px;background:#c33"></div><div style="height:5px;margin-top:3px;background:#f39a2a;width:60%"></div></div></div>')):
    raw = os.path.join(ROOT, 'art', 'ui', f'{fid}.png')
    rawimg = f'<div class="checker"><img src="{url(raw)}" style="height:110px"></div>' if os.path.exists(raw) else '<div>not generated</div>'
    wide.append(f'''<div style="display:flex;gap:16px;align-items:center;margin-bottom:18px">{rawimg}
<div>{framed(fid, text, 330, 52, 12)}</div><div><div class="lbl">{fid}</div><div class="sub">{json.dumps(ui.get(fid, {}).get('nineSlice'))}</div></div></div>''')
shoot('card_frames_sheet', '<h1>Rune Raid · card frames (raw + real size, 2x)</h1>' + ''.join(blocks) + ''.join(wide),
      900, 80 + len(frames) * 240 + 2 * 170, 2)
