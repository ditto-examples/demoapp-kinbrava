# Kinbrava Mesh logo and native icons

The approved gold pixel-art shield and silver sword carry four connected teal mesh peers. Canonical art, editable Icon Composer source, platform exports, prompts, and a responsive review page live under `art/branding/kinbrava`.

- [Review page](../art/branding/kinbrava/review.html)
- [Asset inventory and rebuild guide](../art/branding/kinbrava/README.md)
- [Apple Icon Composer source](../art/branding/kinbrava/apple/KinbravaMesh.icon)
- [Android adaptive and themed resources](../art/branding/kinbrava/android/res)

## Native installation

`python3 tools/art/install_kinbrava_branding.py` installs menu PNGs to RRNet `Resources/Branding` and Android `assets/branding`, installs `apple/Branding/KinbravaMesh.icon`, and installs Android launcher resources. The normal `tools/art/install_art.py` invokes it too. The installer converts the supplied white Ditto SVG to a proportionally sized PNG; the original SVG remains unchanged in `art/ditto-logo`.

The checked-in Xcode project includes the layered .icon in both host/player resource phases and selects it in all configurations. Xcode generates current and legacy iOS/iPadOS/macOS icon representations. Android's manifest selects adaptive icons on API 26+, a dedicated monochrome layer on API 33+, and density-specific legacy fallbacks. Store listing PNGs and the legacy Apple catalog remain export artifacts, not competing app icon inputs.

`GameBrand` replaces the native menu title with the emblem and wordmark; the existing five-tap configuration shortcut remains on the player title. The menu footer uses Pixelify Sans for “Powered by” alongside the supplied Ditto logotype. The version and build appear below the credit. Both platforms expose spoken names for image lettering. Launcher display names change to Kinbrava Mesh / Kinbrava Mesh Host; bundle IDs, targets, persistence and networking identifiers are unchanged.

## Starting-screen scope

The review includes Demo, Raid, PVP, Tournament PVP, Presence Viewer and Settings with the Ditto footer. Native navigation remains the existing Raid/Arena/configuration/presence flows. New Demo and Tournament routes and the full six-button landing screen are a separate feature; this PR installs artwork and branding without creating placeholder game actions.

The landing screen has since been built as the player apps' Main screen (branch `new-main-screen`: Demo, Raid w/Host, Arena PVP, Leaderboards, Settings, Presence Viewer; guide 06, "Main screen").

## Validation

- `tools/build-all.sh`: 12/12 PASS.
- `./gradlew :shared:simulate`: 18/18 balance gates PASS.
- Verified menu art and icon metadata in all six Apple app variants, plus menu art and adaptive icon selection in the Android APK.
- Installed icon inputs match the approved source files byte-for-byte. Android foreground/monochrome art stays within the 66dp safe circle; store PNG size, color space and opacity checks pass.
- Installed final builds without clearing data on the physical iPad Pro host, iPhone 14, Pixel 10a and Galaxy Z Fold5. Menu screenshots show the mark and Ditto credit fitting on iPad, iPhone and Pixel; the Fold shows the new header and native taskbar icon.
- Physical Easy raid: iPad host with iPhone Warrior, Pixel Mage and Fold Cleric. All three rooms cleared, no knockdowns, victory score 4,876 in 2:37. Initial Android reconnects recovered; all three phones participated.
- Local evidence is in ignored `build/branding-device-check/` (menu screenshots, active raid, host result logs and device restoration records). No private device logs or preference backups are committed.
- Restored Android original preferences/heroes (excluding spent claim-code keys); iPhone heroes, selection and settings preserved. Phones relaunched without test switches, Fold left open, iPad relaunched with only `RR_HOST_CODE=LABX`.
- Apple home-screen appearance variants, Android themed icons and Fold cover layout were not visually verified on hardware. Default/dark/mono were reviewed in Icon Composer; clear/tinted rendering remains system-controlled.

Store submission/signing validation is separate from debug resource compilation.
