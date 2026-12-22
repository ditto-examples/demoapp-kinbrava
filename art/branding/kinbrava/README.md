# Kinbrava Mesh — brand direction 01

Pixel-art sword and shield with four teal peers joined as a mesh. Navy, warm gold, silver, and teal. The approved artwork is installed into both Apple targets and Android. Existing menus display the game mark and Ditto credit; launcher icons use the native layered/adaptive assets.

Open `review.html` for a responsive starting-screen mockup, real Apple rendering, illustrative Android masks, small-size previews, and source layers. The mockup uses the existing Great Hall reference and Pixelify Sans. It works directly from disk. The starting screen offers Demo, Raid, PVP, Tournament PVP, Presence Viewer, and Settings. Beneath the menu, “Build with” uses Pixelify Sans beside the unchanged white Ditto logotype from `art/ditto-logo/`. Desktop/tablet layouts place the brand beside the menu; phone layouts stack them. Buttons provide preview feedback only.

## Deliverables

| File / directory | Purpose |
| --- | --- |
| `emblem.png` | Transparent 1024 × 1024 mark, no lettering or outer icon tile |
| `wordmark-stacked.png` | Transparent Kinbrava Mesh lettering using the game's OFL Pixelify Sans |
| `logo-stacked.png` | Combined transparent starting-screen logo |
| `layers/` | Registered 1024px sword/shield, mesh, and monochrome exports |
| `source/` | Untouched generated concept/base plus editable mesh and monochrome SVGs |
| `apple/KinbravaMesh.icon` | Actual Icon Composer document: system background + two foreground groups, shared iOS/iPadOS/macOS configuration |
| `apple/preview-apple-default.png` | Icon Composer's rendered default appearance; presentation only, with system mask/effects |
| `apple/app-store-1024.png` | Opaque, full-square RGB PNG supporting flat workflows; modern archives use the .icon source |
| `apple/Legacy.xcassets` | Explicit legacy iPhone, iPad, Mac, and marketing size slots; alternative to the modern .icon workflow |
| `apple/KinbravaMesh.iconset` and `.icns` | Standalone Mac fallback, with the native rendered silhouette |
| `android/res/` | Adaptive icons (API 26+), monochrome layer (API 33+), legacy launcher PNGs at five densities |
| `android/google-play-512.png` | Separate full-square 512px, 32-bit sRGB Play listing icon, all pixels opaque, under 1 MB |

Apple's default, dark, and mono renderings were visually inspected in Icon Composer. Mono is the system's basis for clear and tinted treatments; colors and lighting are supplied by the OS. The browser does not emulate Liquid Glass. See [Apple's Icon Composer workflow](https://developer.apple.com/documentation/xcode/creating-your-app-icon-using-icon-composer) and [app icon guidance](https://developer.apple.com/design/human-interface-guidelines/app-icons).

Android uses a 108dp logical canvas with the mark kept inside the central 66dp safe circle. No mask or outer shadow is baked into adaptive layers. A dedicated white-alpha drawing preserves the open shield and network for launcher tinting. See [adaptive icon guidance](https://developer.android.com/develop/ui/compose/system/icon_design_adaptive). The Play listing asset follows the separate [Google Play icon specification](https://developer.android.com/distribute/google-play/resources/icon-design-specifications).

## Native integration

Apple: `apple/Branding/KinbravaMesh.icon` is included in both RuneRaidHost and RuneRaidPlayer resource build phases. All target configurations set `ASSETCATALOG_COMPILER_APPICON_NAME = KinbravaMesh`. Xcode produces current and older-OS icon resources. Do not add the legacy catalog alongside it as a second competing primary icon. Keep the modern file authoritative. The game minimum OS versions do not need to change for this asset.

Android: the installer copies `android/res/` into the app resource tree. The application manifest declares:

```xml
android:icon="@mipmap/ic_launcher"
android:roundIcon="@mipmap/ic_launcher_round"
```

The v26 XML uses foreground/background; v33 additionally references the dedicated monochrome layer. The `drawable-nodpi` art is scaled by the adaptive drawable bounds, not device density. Upload `google-play-512.png` separately to the Play listing. The legacy round alias shares the square artwork; supported adaptive launchers apply their own circle or other mask.

Menu branding: Apple uses the SwiftUI `GameBrand` and `PoweredByDitto` views. Android draws the credit in Cocos. Apple registers `Resources/Branding` in RRNet; Android uses `assets/branding`. Both use the installed emblem and wordmark, and the supplied Ditto SVG is rasterized proportionally for native image loaders. Keep the letters outside the launcher icon. Native launch screens and Android system splash screens have separate layout constraints; the review shows the interactive in-game starting screen, not an OS launch storyboard.

Launcher display names are Kinbrava Mesh (player/Android) and Kinbrava Mesh Host. Bundle IDs, target names and saved data stay stable. The proposed six-button starting screen remains a review mockup: Demo and Tournament PVP routes are not implemented by this branding change. Signed distribution archives and App Store submission validation remain release tasks. Native validation is recorded in `docs/kinbrava-branding.md`.

## Rebuild

From the repository root:

```sh
python3 tools/art/export_kinbrava_branding.py
python3 tools/art/install_kinbrava_branding.py
```

`tools/art/install_art.py` also invokes the branding installer, so a normal art reinstall preserves branding and icons.

Requires ImageMagick (`magick`) and macOS `iconutil`. The script preserves generated source images, exports the grid-aligned vector overlay, rebuilds flat/platform assets, and refreshes the .icon package's image layers. It preserves the authored Icon Composer settings. If the design changes, re-export `preview-apple-default.png` using Icon Composer's File → Export (Default, 1024pt, 1×), then rerun the script so the legacy Mac assets reflect the updated rendering.

The source .icon group order is front-to-back: mesh first, sword/shield second. The OS supplies the background and effects. Each group uses zero translucency and a restrained 15% native shadow to preserve pixel-art readability.

## Provenance

The concept and blank shield/sword base were made with the built-in image-generation tool, not PixelLab. The generated raster source is retained unchanged. Two attempted AI mesh extractions were discarded because their alpha edges were noisy; the final mesh is an editable vector layer made of square nodes and stepped connections. The monochrome outline is also vector source. Platform resampling, compositing, and text exports are deterministic. Prompts are recorded in `prompts.json`. Pixelify Sans and its license remain under `art/fonts/`.

See `validation.json` for the delivered artifact checks. Passing resource compilation is not App Store approval or a signed-archive validation.
