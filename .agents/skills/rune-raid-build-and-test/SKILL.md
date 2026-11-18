---
name: rune-raid-build-and-test
description: Use when building, running, installing, testing, screenshotting or debugging Rune Raid (this repo's Ditto Data Streams game) on the Mac, iOS simulators or devices, or Android devices and the emulator — including tools/build-all.sh, xcodebuild/Gradle commands, RR_* environment switches and Android intent extras, multi-device local test runs (Mac host + simulators + emulator over TCP 10.0.2.2), simctl/axe screenshots and taps, logs and latency CSVs, and generating or installing PixelLab art (portraits, monsters, backgrounds, icons, UI panels, fonts).
---

# Rune Raid: build, run, test

Full detail: [repo and build](../../../docs/guide/01-repo-and-build.md) · [tools, testing and art](../../../docs/guide/02-tools-testing-and-art.md). Current state: `docs/STATUS.md`. Rules: `AGENTS.md`.

## Done means

`tools/build-all.sh` ends with `ALL BUILDS PASSED` (12 steps: shared tests, fixtures check, Swift + Kotlin proto tests, Android debug + release, host and player × iOS simulator / iOS device / macOS). Logs: `build/logs/<step>.log`; summary: `build/logs/summary.txt`. It takes minutes; for a quick loop run the single command for what you changed.

## Command cheat sheet (repo root)

| Task | Command |
| --- | --- |
| Shared rules tests | `./gradlew :shared:jvmTest` |
| Fixtures regenerate / check | `swift run --package-path tools/fixturegen fixturegen` / `… fixturegen --check` |
| Message tests | `swift test --package-path apple/Packages/RRProto` · `./gradlew :android:proto:test` |
| Android | `./gradlew :android:app:assembleDebug` · `:android:app:installDebug` · `:android:app:assembleRelease` |
| Apple (any) | `xcodebuild -project apple/RuneRaid.xcodeproj -scheme RuneRaidHost\|RuneRaidPlayer -destination '<dest>' -skipPackagePluginValidation -derivedDataPath build/DerivedData ARCHS=arm64 CODE_SIGN_IDENTITY=- build` |

Destinations: `generic/platform=iOS Simulator`, `generic/platform=iOS`, `platform=macOS`, or `id=<UDID>`. Products: `build/DerivedData/Build/Products/{Debug,Debug-iphonesimulator,Debug-iphoneos}/RuneRaid{Host,Player}.app`.

Ids: host `com.ditto.runeraid.host`, player `com.ditto.runeraid.player`, Android `com.ditto.runeraid` / `com.ditto.runeraid.android.MainActivity`.

After editing `messages.proto`: add the fixture in `tools/fixturegen/Sources/fixturegen/Fixtures.swift`, regenerate, rerun both message tests. After editing `balance/balance.json`: rebuild (it's embedded by `:shared:generateBalance`).

## Test switches

Apple env vars (Mac: set on the binary in `Contents/MacOS/`; simulator: `SIMCTL_CHILD_<NAME>`; device: `devicectl device process launch -e '{…}'` or `DEVICECTL_CHILD_<NAME>`):

| Var | Does |
| --- | --- |
| `RR_HOST_CODE=ABCD` | host: fixed join code |
| `RR_AUTOSTART=1` | host: start when the first player joins |
| `RR_TOUR=1` | host: cycle all transport modes, 20 s each |
| `RR_JOIN_CODE=ABCD` | player: join code |
| `RR_HERO=Name`, `RR_CLASS=warrior\|mage\|cleric\|rogue` | create/select a hero; class |
| `RR_AUTOPLAY=1`, `RR_AUTOAIM=1` | play by itself; circle the aim dot |
| `RR_ARENA=create\|join` | Arena match |
| `RR_RENAME_AFTER=20:Beta` | rename hero after 20 s |
| `RR_TRANSPORTS=ble\|lan\|p2p\|all` | start with only these transports |
| `RR_TCP_LISTEN=4040` | TCP listener (for the Android emulator) |
| `RR_MESH=1` | open the mesh graph at launch |
| `RR_SNAPSHOT=1` | iOS: window PNG every 10 s → `Documents/snapshots/` |
| `RR_USE_SERVER=1` | force server mode (breaks Data Streams, SF-011) |

Android: `adb shell am start -n com.ditto.runeraid/com.ditto.runeraid.android.MainActivity` + `--es joinCode ABCD --es classId mage --es hero Name --ez autoPlay true --ez autoAim true --es arena create|join --es transports ble|lan|p2p|all --es tcpConnect 10.0.2.2:4040`.

## Multi-device recipe (one Mac)

Needs an offline license in `apple/Config/Secrets.xcconfig` and `ditto.properties`; without one the apps use the server and streams fail.

```bash
P=build/DerivedData/Build/Products
RR_HOST_CODE=ABCD RR_AUTOSTART=1 RR_TCP_LISTEN=4040 "$P/Debug/RuneRaidHost.app/Contents/MacOS/RuneRaidHost" &
xcrun simctl install <UDID> "$P/Debug-iphonesimulator/RuneRaidPlayer.app"
SIMCTL_CHILD_RR_JOIN_CODE=ABCD SIMCTL_CHILD_RR_HERO=Alpha SIMCTL_CHILD_RR_AUTOPLAY=1 \
  xcrun simctl launch --console <UDID> com.ditto.runeraid.player
./gradlew :android:app:installDebug
adb shell am start -n com.ditto.runeraid/com.ditto.runeraid.android.MainActivity \
  --es tcpConnect 10.0.2.2:4040 --es hero Beta --es joinCode ABCD --ez autoPlay true
```

The emulator can't find peers over mDNS; `tcpConnect` + `RR_TCP_LISTEN` is the only way in. Simulators and emulators have no Bluetooth: Bluetooth tests need real devices.

## Screenshots and taps

```bash
xcrun simctl io <UDID> screenshot shot.png
adb exec-out screencap -p > shot.png
axe describe-ui --udid <UDID>            # /opt/homebrew/bin/axe; find labels/frames
axe tap --label "Join" --udid <UDID>     # or -x/-y in points
axe type 'ABCD' --udid <UDID>
axe --output shot.png screenshot --udid <UDID>
```

`RR_SNAPSHOT=1` files: `xcrun simctl get_app_container <UDID> com.ditto.runeraid.player data` → `Documents/snapshots`; on a device use `devicectl device copy from … --source Documents/snapshots`. Look at the screenshot before saying a screen works.

## Logs and latency

- Apple stdout lines start with `[RuneRaid]` (peer key, transports, `hub(<role>): …` stats every 5 s). Android: `adb logcat -s RuneRaid`.
- RTT CSVs: `Documents/latency/` (Apple), `files/latency/` (Android: `adb shell run-as com.ditto.runeraid cat files/latency/<f> > <f>`), Mac `~/Library/Containers/com.ditto.runeraid.<host|player>/Data/Documents/latency`. Summarize: `tools/latency/summarize.py rtt-*.csv --markdown`; results go in `docs/latency.md`.

## Art recipe (PixelLab)

1. Edit `art/<set>/<set>.json` (sets: portraits, monsters, backgrounds, icons, ui).
2. **Ask the user before generating.** `make_art.py` = 1 generation per image; `make_ui.py` = 10–25 per panel. Needs `PIXELLAB_API_TOKEN` or the `pixellab` MCP server in `~/.claude.json`.
3. `tools/art/make_art.py <set> [ids]` (missing ones if no ids) or `tools/art/make_ui.py [ids]` (also measures 9-slice into `ui.json`).
4. `tools/art/gallery.py <set> --open` → `build/art/<set>.html`; review.
5. `tools/art/install_art.py` → RRNet `Resources/{Portraits,Monsters,Backgrounds,UI,Icons,Fonts}` and Android `assets/…` + `res/font`. Monsters are renamed `monster_<wireId>.png`; backgrounds are Apple only. Rebuild.

Apps load art via `Portraits`, `MonsterArt`, `BackgroundArt`, `UIArt.icon` / `FramePanel` (Apple `RaidModel.swift`) and `Portraits.image/monster/icon/panel` + `FramePanel` (Android). Font: `.font(.px(...))` on Apple, `PixelTypography` on Android.

## Common failures

| Symptom | Fix |
| --- | --- |
| `unsupported Swift architecture` / x86_64 errors on generic Simulator or macOS | Pass `ARCHS=arm64` on the `xcodebuild` line; the project setting doesn't reach SwiftPM packages (SF-009) |
| xcodebuild stops on plugin trust | Add `-skipPackagePluginValidation` (swift-protobuf plugin) |
| Gradle pre-build phase fails in Xcode | Xcode can't see a JDK: set `JAVA_HOME` (JDK 17) |
| R8 `Missing class` in `assembleRelease` | Keep the `-dontwarn` rules in `android/app/proguard-rules.pro` (SF-006) |
| AndroidX needs a newer compileSdk | compileSdk stays 37 (SF-007) |
| Streams never connect: `MissingIdentity`, `Rejected(PeerNotFound\|HandshakeFailed)` | Server mode. Set an offline license on every device; don't use `RR_USE_SERVER` / `dittoUseServer` (SF-011) |
| Mac apps don't sync | Check the target's `ENABLE_*` sandbox settings (network in/out, Bluetooth) match the entitlements |
| `empty host` / URL is just `https:` | In xcconfig write `https:/$()/host` |
| Pixel: `dns error … failed to lookup address` | Screen asleep/locked; keep it on |
| Apple app crashes at launch in `getOrCreateClass` | A Kotlin name that clashes with NSObject (`self`, `description`, `hash`, `class`) is exported to Swift; rename it |
| Fixtures check fails | Regenerate with fixturegen after a schema change; never edit `proto/fixtures` |

## Rules to keep

- Never commit `ditto.properties`, `apple/Config/Secrets.xcconfig`, `local.properties`.
- Edit `apple/RuneRaid.xcodeproj` directly; don't regenerate from `apple/project.yml`.
- Change both `StreamHub`s together. Keep Ditto 5.2.0 on both platforms.
- Ditto code: load the Ditto skill first; log problems in `docs/skill-findings/` and mark workarounds `// SKILL-FINDING SF-###: …`.
