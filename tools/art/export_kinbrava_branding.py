#!/usr/bin/env python3
"""Rebuild the Kinbrava art delivery. Requires ImageMagick and macOS iconutil.

Generated shield source stays untouched. Mesh SVG is the editable, grid-aligned
native layer; all platform PNGs are deterministic format/size exports.
"""
from pathlib import Path
import json
import subprocess
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
ART = ROOT / 'art/branding/kinbrava'
NAVY = '#101c36'

def run(*args):
    subprocess.run([str(x) for x in args], check=True)

def png(src, dst, size=None, opaque=False):
    dst.parent.mkdir(parents=True, exist_ok=True)
    args = ['magick', src]
    if size:
        args += ['-filter', 'point', '-resize', f'{size}x{size}!']
    if opaque:
        args += ['-background', NAVY, '-alpha', 'remove', '-alpha', 'off']
    args += ['-colorspace', 'sRGB', '-strip', f'PNG{24 if opaque else 32}:{dst}']
    run(*args)

def write(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text)

def export_layer(src, dst, height, canvas):
    # Shared crop and placement preserve registration between independently editable layers.
    run('magick', '-background', 'none', src, '-crop', '672x1216+288+0', '+repage',
        '-filter', 'point', '-resize', f'x{height}', '-gravity', 'center',
        '-background', 'none', '-extent', f'{canvas}x{canvas}', '-strip', f'PNG32:{dst}')

def export_desktop_icons(iconset):
    desktop = ART / 'desktop'
    desktop.mkdir(exist_ok=True)
    source = iconset / 'icon_256x256.png'
    run('magick', source, '-strip', '-type', 'TrueColorAlpha', desktop / 'Icon.bmp')
    run('magick', source, '-define', 'icon:auto-resize=256,128,64,48,32,24,16',
        desktop / 'KinbravaMesh.ico')

def main():
    layers = ART / 'layers'
    layers.mkdir(parents=True, exist_ok=True)
    # Same node centers as the generated concept. Axis-aligned pixel steps keep
    # mesh topology clean at small sizes and editable in a vector authoring tool.
    parts = []
    for x1,y1,x2,y2 in [(628,582,450,754),(628,582,806,754),(450,754,628,926),(806,754,628,926)]:
        for i in range(13):
            x = round((x1+(x2-x1)*i/12)/16)*16
            y = round((y1+(y2-y1)*i/12)/16)*16
            parts.append(f'<rect x="{x-12}" y="{y-12}" width="24" height="24" fill="#22e5cb"/>')
    parts += ['<path d="M628 582V926M450 754H806" stroke="#22e5cb" stroke-width="24"/>']
    for x,y in [(628,582),(450,754),(806,754),(628,926)]:
        parts += [f'<rect x="{x-46}" y="{y-46}" width="92" height="92" fill="#087e7d"/>',
                  f'<path d="M{x-40} {y+38}V{y-40}H{x+40}" fill="none" stroke="#10b9aa" stroke-width="12"/>',
                  f'<rect x="{x-22}" y="{y-22}" width="44" height="44" fill="#31e8cc"/>',
                  f'<rect x="{x-10}" y="{y-10}" width="20" height="20" fill="#e0fff4"/>']
    mesh = '<svg xmlns="http://www.w3.org/2000/svg" width="1280" height="1280" viewBox="0 0 1280 1280" shape-rendering="crispEdges">'+''.join(parts)+'</svg>'
    write(ART/'source/mesh.svg', mesh)
    for name,src in [('01-shield-sword', ART/'source/shield-sword.png'), ('02-mesh', ART/'source/mesh.svg')]:
        export_layer(src, layers/f'{name}.png', 832, 1024)
    run('magick', layers/'01-shield-sword.png', layers/'02-mesh.png', '-composite', '-strip', f'PNG32:{ART}/emblem.png')
    png(ART/'emblem.png', ART/'apple/app-store-1024.png', opaque=True)
    # High contrast monochrome: open shield interior retains the mesh motif.
    mono = '''<svg xmlns="http://www.w3.org/2000/svg" width="1280" height="1280" viewBox="0 0 1280 1280" shape-rendering="crispEdges"><g fill="white"><path d="M620 32H636V56H652V80H668V112H684V320H572V112H588V80H604V56H620ZM416 352H448V368H808V352H840V416H808V400H448V416H416Z"/><path d="M628 456H660V480H692V504H820V536H884V568H924V784H892V880H860V944H812V992H764V1040H716V1088H668V1136H628V1152H612V1136H580V1104H548V1072H516V1040H484V1008H452V976H420V928H388V864H356V784H332V568H372V536H436V504H564V480H596V456Z" fill="none" stroke="white" stroke-width="32"/>
    <g transform="translate(628 754) scale(.78) translate(-628 -754)">'''
    # Single-color native vector; preserve separate squares and the open rim.
    mono += ''.join(parts).replace('#22e5cb','white').replace('#087e7d','white').replace('#10b9aa','white').replace('#31e8cc','white').replace('#e0fff4','white')
    mono += '</g></g></svg>'
    write(ART/'source/monochrome.svg', mono)
    export_layer(ART/'source/monochrome.svg', layers/'monochrome.png', 832,1024)
    # Store listing: full square, sRGB, no mask or baked outer shadow.
    png(ART/'apple/app-store-1024.png', ART/'android/google-play-512.png',512)
    # Enforce Play's requested 32-bit PNG while keeping every pixel opaque.
    png(ART/'android/google-play-512.png', ART/'android/google-play-512.png')
    res = ART/'android/res'
    fg = res/'drawable-nodpi/kinbrava_foreground.png'
    fg.parent.mkdir(parents=True, exist_ok=True)
    # 108dp canvas; 62dp artwork height: entirely inside 66dp safe circle.
    run('magick', ART/'emblem.png', '-filter','point','-resize','760x760',
        '-gravity','center','-background','none','-extent','1080x1080','-strip',f'PNG32:{fg}')
    run('magick', layers/'monochrome.png','-filter','point','-resize','760x760',
        '-gravity','center','-background','none','-extent','1080x1080','-strip',f'PNG32:{res}/drawable-nodpi/kinbrava_monochrome.png')
    write(res/'values/kinbrava_icon.xml','<resources><color name="kinbrava_icon_background">#101c36</color></resources>\n')
    adaptive = '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android"><background android:drawable="@color/kinbrava_icon_background"/><foreground android:drawable="@drawable/kinbrava_foreground"/>{}</adaptive-icon>\n'
    for name in ['ic_launcher','ic_launcher_round']:
        write(res/f'mipmap-anydpi-v26/{name}.xml',adaptive.format(''))
        write(res/f'mipmap-anydpi-v33/{name}.xml',adaptive.format('<monochrome android:drawable="@drawable/kinbrava_monochrome"/>'))
    for density,size in [('mdpi',48),('hdpi',72),('xhdpi',96),('xxhdpi',144),('xxxhdpi',192)]:
        for name in ['ic_launcher','ic_launcher_round']:
            png(ART/'apple/app-store-1024.png',res/f'mipmap-{density}/{name}.png',size)
    # Legacy fallback catalogs: separate from the modern .icon target input.
    catalog = ART/'apple/Legacy.xcassets/AppIcon.appiconset'
    images = []
    for idiom, sizes in [('iphone',[(20,[2,3]),(29,[2,3]),(40,[2,3]),(60,[2,3])]),
                         ('ipad',[(20,[1,2]),(29,[1,2]),(40,[1,2]),(76,[1,2]),(83.5,[2])]),
                         ('mac',[(16,[1,2]),(32,[1,2]),(128,[1,2]),(256,[1,2]),(512,[1,2])])]:
        for size, scales in sizes:
            for scale in scales:
                name=f'{idiom}-{size}@{scale}x.png'
                source = ART/'apple/preview-apple-default.png' if idiom=='mac' else ART/'apple/app-store-1024.png'
                png(source if source.exists() else ART/'apple/app-store-1024.png', catalog/name,round(size*scale))
                images.append({'idiom':idiom,'size':f'{size}x{size}','scale':f'{scale}x','filename':name})
    png(ART/'apple/app-store-1024.png', catalog/'marketing.png')
    images.append({'idiom':'ios-marketing','size':'1024x1024','scale':'1x','filename':'marketing.png'})
    write(catalog/'Contents.json',json.dumps({'images':images,'info':{'version':1,'author':'xcode'}},indent=2)+'\n')
    write(catalog.parent/'Contents.json',json.dumps({'info':{'version':1,'author':'xcode'}})+'\n')
    iconset=ART/'apple/KinbravaMesh.iconset'
    for size in [16,32,128,256,512]:
        for scale in [1,2]:
            name=f'icon_{size}x{size}{"@2x" if scale==2 else ""}.png'
            source=ART/'apple/preview-apple-default.png'
            png(source if source.exists() else ART/'apple/app-store-1024.png',iconset/name,size*scale)
    run('iconutil','-c','icns',iconset,'-o',ART/'apple/KinbravaMesh.icns')
    export_desktop_icons(iconset)
    # The game's existing OFL font gives exact, editable brand lettering.
    for label,size,color,name in [('KINBRAVA',112,'#f6cd71','wordmark'),('M E S H',48,'#4ee5cb','subtitle')]:
        run('magick','-background','none','-fill',color,'-font',ROOT/'art/fonts/PixelifySans-Bold.ttf',
            '-pointsize',str(size),f'label:{label}','-strip',f'PNG32:{ART}/{name}.png')
    run('magick',ART/'wordmark.png',ART/'subtitle.png','-background','none','-gravity','center','-append','-strip',f'PNG32:{ART}/wordmark-stacked.png')
    run('magick',ART/'emblem.png','-resize','512x512',ART/'wordmark-stacked.png',
        '-background','none','-gravity','center','-append','-strip',f'PNG32:{ART}/logo-stacked.png')
    for file in res.rglob('*.xml'): ET.parse(file)
    # Keep Icon Composer source layers in sync without changing its authored styles.
    package=ART/'apple/KinbravaMesh.icon/Assets'
    if package.exists():
        import shutil
        for name in ['01-shield-sword.png','02-mesh.png']:
            shutil.copy2(layers/name,package/name)
    print('Exported Kinbrava Mesh art package:',ART)

if __name__=='__main__': main()
