# 05 — Art Direction

**Modern pixel art:** crisp, limited-palette sprites drawn at small native sizes and scaled up by whole numbers, with modern effects layered on top (glow shaders, bloom, pixel-square particles, screen shake, smooth camera). The pixels stay crisp; the lighting makes it feel current.

## Palette

- One **48-color master palette**; each wing uses a **16-color subset**. Feed the palette to every generation.
- UI palette: see 04-ui-design-concepts.md.

| Wing | Palette direction |
| --- | --- |
| Crypt | Purple-black stone, bone white, warm candle orange |
| Fungal Cavern | Deep teal, violet, bioluminescent cyan and pink |
| Frozen Library | Pale blue, white, ink black, frosted glass |
| Lava Forge | Molten orange and yellow on near-black, iron grey |

## Monsters: the art bar

Monsters carry the host screen at the booth, so they get the most art time.

- **Bigger native sizes:** grunts 64×64, elites 96×96, bosses 160×160 (scaled ×2–3 on the host).
- **Readable silhouette** at 1× — check every monster as a solid black shape.
- **Idle animation** (4 frames) for every monster; bosses also get an **attack wind-up** (6 frames) that matches the telegraph timing.
- **Element accents:** eyes, runes or aura in the monster's weakness colors, so the weakness glow feels part of the creature.
- **Personality over detail:** one memorable feature per monster (the Lich Queen's floating crown, the Iron Tyrant's furnace chest).
- **In code, not frames:** hit flash, knockback shake, freeze tint, poison drip particles, death dissolve.
- **Quality gate:** every monster reviewed against a reference sheet before it ships. If AI output can't hit the bar for the four bosses, budget a pixel artist for just those four.

## Portrait gallery

- **24 portraits** at launch, **320×320** native (decided 2026-11-17 after a size test: 48×48 looked noisy when enlarged on the host; 320 reads as a detailed pixel illustration). Fantasy adventurers of varied looks; no real people, no recognizable characters.
- Drawn with hard pixels at large sizes (host, Arena card, results) and smoothed when shrunk to chips (phone party strip, picker, door dots), where hard pixels would shimmer.
- Independent of class: any portrait with any class.
- Shown on the host lineup, door-vote dots (small), results, Arena opponent cards and the Arena leaderboard.
- Consistent framing: head and shoulders, three-quarter view facing right, same light direction, plain background (frame drawn in code).
- Stretch: unlockable portraits as badges.

## Asset list (~120 images plus animation frames)

| Asset | Count | Native size (px) | Animation |
| --- | --- | --- | --- |
| Portraits (gallery) | 24 | 320×320 | None |
| Hero battle sprites | 4 | 48×48 | Idle 4, cast 4 |
| Card art | 27 | 64×64 | None (frame and text in code) |
| Grunt monsters | 12 | 64×64 | Idle 4 |
| Elite monsters | 4 | 96×96 | Idle 4 |
| Bosses | 4 | 160×160 | Idle 4, wind-up 6 |
| Room backgrounds | 4 | 480×360 | Optional 2-frame torch/glow loop |
| Door scenes | 3 | 96×128 | None |
| Arena items | 7 | 16×16 | None |
| Stun icons | 4 | 16×16 | None |
| Element icons | 5 | 16×16 | None |
| Badges | 8 | 32×32 | None |
| Logo | 1 | 128×64 | None |

## Generation pipeline

**In use (portraits, 2026-11-17):** PixelLab through its hosted MCP server (`claude mcp add pixellab https://api.pixellab.ai/mcp -t http -s user -H "Authorization: Bearer …"`; token never in the repo).
- `art/portraits/portraits.json`: shared style prompt, seed, size and one subject line per portrait. Model `pixen`, 1 generation each, ~30 s, one job at a time on the trial plan.
- `tools/art/make_art.py portraits|monsters [ids]`: makes missing portraits (or the given ids) into `art/portraits/portrait_NN.png`.
- `tools/art/gallery.py <set> --open`: review page (`build/art/portraits.html`) at host and phone sizes.
- `tools/art/install_art.py`: copies the PNGs and an id/name list into the RRNet package resources (Apple) and Android assets.
- License: PixelLab's terms give ownership and commercial use, but also require Open RAIL-M compliance; review before store submission.

Original plan (still applies to the rest):

1. **Generate** with a pixel-art model (Retro Diffusion for monsters, items, backgrounds; PixelLab for animated heroes and monster idles). Pass the wing palette.
2. **Prompt pattern:** subject + pose + native size + "front facing, transparent background" + wing palette + one signature feature. For portraits: "head and shoulders, three-quarter view facing right".
3. **Generate 4–8 options**, pick one, add it to the reference sheet, and use approved sprites as input images for the next ones.
4. **Clean up in Aseprite:** stray pixels, palette lock, frame alignment. Expect generations to be ~90% there.
5. **Export** PNG at native size; the apps scale with nearest-neighbor only.
6. **License check:** confirm commercial terms for the generator; OFL fonts only.

## Typeface

**Pixelify Sans** everywhere (chosen 2026-11-17 from 8 OFL pixel fonts; comparison page: `build/art/fonts.html`). SIL OFL 1.1, files and license in `art/fonts` (Regular, Medium, SemiBold, Bold from github.com/eifetx/Pixelify-Sans), installed by `tools/art/install_art.py`.
- Apple: registered from RRNet's resources at first use; SwiftUI uses `.font(.px(.caption, .bold))` / `.px(size:)` (Dynamic Type still scales it); SpriteKit labels use `PixelFont.name(.bold)`.
- Android: `res/font/pixelify_sans_*.ttf`, the `Pixelify` family and a Material typography with every style in it, letter spacing 0.

## Rendering rules

- Host scene designed at 480×360; scale by the largest whole number that fits; fill the edge with the wing color.
- Nearest-neighbor everywhere: SpriteKit `filteringMode = .nearest`, SwiftUI `.interpolation(.none)`, Compose `FilterQuality.None`.
- Snap sprites to whole native pixels; let particles, glow and camera move smoothly.
