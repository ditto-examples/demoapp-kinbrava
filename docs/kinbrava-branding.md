# Kinbrava Mesh logo and native icons

The approved gold pixel-art shield and silver sword carry four connected teal mesh peers. Canonical art, editable Icon Composer source, platform exports, prompts, and a responsive review page live under `art/branding/kinbrava`.

- [Review page](../art/branding/kinbrava/review.html)
- [Asset inventory and rebuild guide](../art/branding/kinbrava/README.md)
- [Apple Icon Composer source](../art/branding/kinbrava/apple/KinbravaMesh.icon)
- [Android adaptive and themed resources](../art/branding/kinbrava/android/res)

## Native installation

`python3 tools/art/install_kinbrava_branding.py` installs menu PNGs to RRNet `Resources/Branding` and Android `assets/branding`, installs `apple/Branding/KinbravaMesh.icon`, and installs Android launcher resources. The normal `tools/art/install_art.py` invokes it too. The installer converts the supplied white Ditto SVG to a proportionally sized PNG; the original SVG remains unchanged in `art/ditto-logo`.

The checked-in Xcode project includes the layered .icon in both host/player resource phases and selects it in all configurations. Xcode generates current and legacy iOS/iPadOS/macOS icon representations. Android's manifest selects adaptive icons on API 26+, a dedicated monochrome layer on API 33+, and density-specific legacy fallbacks. Store listing PNGs and the legacy Apple catalog remain export artifacts, not competing app icon inputs.

`GameBrand` replaces the native menu title with the emblem and wordmark; the existing five-tap configuration shortcut remains on the player title. `DittoCredit` uses Pixelify Sans for “Build with” and the supplied Ditto logotype. Both platforms expose spoken names for image lettering. Launcher display names change to Kinbrava Mesh / Kinbrava Mesh Host; bundle IDs, targets, persistence and networking identifiers are unchanged.

## Starting-screen scope

The review includes Demo, Raid, PVP, Tournament PVP, Presence Viewer and Settings with the Ditto footer. Native navigation remains the existing Raid/Arena/configuration/presence flows. New Demo and Tournament routes and the full six-button landing screen are a separate feature; this PR installs artwork and branding without creating placeholder game actions.

## Validation

- `tools/build-all.sh`: 12/12 PASS after fixing the Android font reference to use the existing Pixelify Material typography.
- `./gradlew :shared:simulate`: 18/18 balance gates PASS.
- Verified menu art and icon metadata in all six Apple app variants, plus menu art and adaptive icon selection in the Android APK.
- Installed icon inputs match the approved source files byte-for-byte. Android foreground/monochrome art stays within the 66dp safe circle; store PNG size, color space and opacity checks pass.
- Physical-device verification is in progress; its result will be recorded before the PR is opened.

Store submission/signing validation is separate from debug resource compilation.
