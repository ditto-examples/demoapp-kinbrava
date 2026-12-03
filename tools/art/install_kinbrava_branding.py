#!/usr/bin/env python3
"""Install approved Kinbrava branding and native icons. No AI generation.

Canonical inputs: art/branding/kinbrava and art/ditto-logo. Re-run after exports
or Icon Composer edits. Only files owned by this installer are overwritten.
"""
from pathlib import Path
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[2]

def main():
    art = ROOT / 'art/branding/kinbrava'
    apple = ROOT / 'apple/Packages/RRNet/Sources/RRNet/Resources/Branding'
    android = ROOT / 'android/player-resources/assets/branding'
    for dest in [apple, android]:
        dest.mkdir(parents=True, exist_ok=True)
        for name in ['emblem.png', 'wordmark-stacked.png', 'logo-stacked.png']:
            shutil.copy2(art/name, dest/name)
    # Native image loaders use PNG; preserve the supplied vector logo's proportions.
    subprocess.run(['magick', '-background', 'none', str(ROOT/'art/ditto-logo/ditto_full-logotype_white.svg'),
                    '-resize', '600x', '-strip', 'PNG32:'+str(apple/'ditto-white.png')], check=True)
    shutil.copy2(apple/'ditto-white.png', android/'ditto-white.png')
    shutil.copytree(art/'apple/KinbravaMesh.icon', ROOT/'apple/Branding/KinbravaMesh.icon', dirs_exist_ok=True)
    for src in (art/'android/res').rglob('*'):
        if src.is_file():
            for app in ('android/app', 'android-cocos/app'):
                dest = ROOT/app/'src/main/res'/src.relative_to(art/'android/res')
                dest.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(src, dest)
    print('Installed Kinbrava menu artwork, Apple layered icon, and Android adaptive/themed icons.')

if __name__ == '__main__':
    main()
