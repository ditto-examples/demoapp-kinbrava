---
name: rune-raid-build-and-test
description: Use when building, running, installing, testing, screenshotting or debugging Rune Raid (this repo's Ditto Data Streams game) on the Mac, iOS simulators or devices, or Android devices and the emulator — including tools/build-all.sh, xcodebuild/Gradle commands, RR_* environment switches and Android intent extras, multi-device local test runs (Mac host + simulators + emulator over TCP 10.0.2.2), simctl/axe screenshots and taps, logs and latency CSVs, and generating or installing PixelLab art (portraits, monsters, backgrounds, icons, UI panels, fonts).
---

# Rune Raid: build, run, test

Full detail: [repo and build](../../../docs/guide/01-repo-and-build.md) · [tools, testing and art](../../../docs/guide/02-tools-testing-and-art.md). Current state: `docs/STATUS.md`. Rules: `AGENTS.md`.

## Done means

`tools/build-all.sh` ends with `ALL BUILDS PASSED` (12 steps: shared tests, fixtures check, Swift + Kotlin proto tests, Android debug + release, host and player × iOS simulator / iOS device / macOS). Logs: `build/logs/<step>.log`; summary: `build/logs/summary.txt`. It takes minutes; for a quick loop run the single command for what you changed.

Then, for finished work: `./gradlew :shared:simulate` (balance gates), install the final build on the **physical** lab devices (iPad host, iPhone 14, Galaxy Z Fold5, Pixel 10a) and play a run on them. Simulators and the emulator are fine (and fastest) for UI work while building, but they can't test Bluetooth, P2P Wi-Fi/AWDL, radio range or real touch, so the last pass is always on hardware. Report what ran where and list anything seen only on a simulator as "not verified on hardware". Leave the iPad host on plain `RR_HOST_CODE=LABX` and no test state (bot mode, test heroes, switches) on any device. Policy: `AGENTS.md` §How we test.

## Command cheat sheet (repo root)

| Task | Command |
| --- | --- |
| Shared rules tests | `./gradlew :shared:jvmTest` |
| Fixtures regenerate / check | `swift run --package-path tools/fixturegen fixturegen` / `… fixturegen --check` |
| Message tests | `swift test --package-path apple/Packages/RRProto` · `./gradlew :android:proto:test` |
| Ditto-free Swift tests (number text, gates, settings) | `swift test --package-path apple/Packages/RRNet --filter RRFormatTests` |
| Android net unit tests (gates, settings) | `./gradlew :android:net:testDebugUnitTest` |
| Android | `./gradlew :android:app:assembleDebug` · `:android:app:installDebug` · `:android:app:assembleRelease` |
| Apple (any) | `xcodebuild -project apple/RuneRaid.xcodeproj -scheme RuneRaidHost\|RuneRaidPlayer -destination '<dest>' -skipPackagePluginValidation -derivedDataPath build/DerivedData ARCHS=arm64 CODE_SIGN_IDENTITY=- build` |

Destinations: `generic/platform=iOS Simulator`, `generic/platform=iOS`, `platform=macOS`, or `id=<UDID>`. Products: `build/DerivedData/Build/Products/{Debug,Debug-iphonesimulator,Debug-iphoneos}/RuneRaid{Host,Player}.app`.

Ids: host `com.ditto.runeraid.host`, player `com.ditto.runeraid.player`, Android `com.ditto.runeraid` / `com.ditto.runeraid.android.MainActivity`.

Test runs and the results screen: after every cleared room all phones show CONTINUE (bots tap it after a reading time, `RR_AUTOPLAY=1` / `RR_HOST_BOTS`); a human who never taps just waits out the 10 s timeout, or the host taps its own CONTINUE. Protocol is 6: every device at a table needs the same build generation.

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
| `RR_AUTOPLAY=1`, `RR_AUTOAIM=1` | Raid: bot mode (Good) / Arena: auto-play; circle the aim dot |
| `RR_HOST_BOTS=warrior:good,cleric:expert` | host: seat host bots at launch |
| `RR_DIFFICULTY=easy\|normal\|hard\|vote` | host: System Configuration's difficulty for this launch, not saved (`RaidRoom.setHostDifficulty`): phone votes, leavers and back-to-lobby resets don't change a fixed pick. Unset = the saved setting (default: the players' vote). `RR_AUTOSTART` only fires on a phone's Hello, so a bots-only table needs START ROOM tapped (`axe tap --label "START ROOM"`); `RR_AUTOSTART=3` waits for 3 seats |
| `RR_EVENT=Name`, `RR_TABLE_LABEL=Table 4` | event labels for this launch (host; players `RR_EVENT` / `--es event`), not saved |
| `RR_CONFIG=1` | open System Configuration at launch (`--ez config true`); handy on the Duo simulator, which axe can't tap |
| `RR_STATS=leaderboard\|claim` | host: open the LEADERBOARD or CLAIM screen at launch; player: `RR_STATS=codes\|leaderboard` opens MY CODES or the LEADERBOARD (Android `--es stats codes\|leaderboard`) |
| `RR_CLAIM_MODE=SCAN\|ENTER CODE\|SEARCH` | host CLAIM: pick the tab |
| `RR_CLAIM_CODE=RR-…` | host CLAIM: prefill ENTER CODE |
| `RR_CLAIM_QUERY=name`, `RR_CLAIM_WINDOW=1 HOUR\|TODAY\|7 DAYS\|ALL` | host CLAIM: fill SEARCH |
| `RR_CLAIM_MARK=1` | host CLAIM: mark the first unclaimed hit once (waits up to 20 s for the record to sync); test launches only |
| `RR_ARENA=create\|join` | Arena match |
| `RR_RENAME_AFTER=20:Beta` | rename hero after 20 s |
| `RR_TRANSPORTS=ble\|lan\|p2p\|all` | start with only these transports |
| `RR_TCP_LISTEN=4040` | TCP listener (for the Android emulator) |
| `RR_MESH=1` | open the mesh graph at launch |
| `RR_DROP_LIVE=20:close\|abandon\|dup\|orphan` | player: drop only `rr_live` once, 20 s after it connects (`--es dropLive …`); reconnect tests |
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

## Restoring phone prefs

When you back up a phone's prefs (Android `runeraid.xml`, an iOS plist) and put it back after a test, drop `claimCodeNext` and `claimCodeNextRun` from the restored file. A restored backup brings back a claim code that a run already used; the phone then spends it again, two runs share one hash, and a lookup finds both. The app makes a fresh code when the keys are missing. On iOS, restore with the app's own code or reinstall, not a plist copy.

Test runs also leave `runs`, `arenaResults` and `claims` records in the mesh (events such as `LabTest`); they sync to any device that joins. Use an event name for a run you want to read on its own. The physical iPad can't be tapped from the Mac, so use `RR_STATS` and the `RR_CLAIM_*` switches to open and drive the CLAIM and LEADERBOARD screens, and read the log lines `stats: wrote …` and `stats: <coll> N document(s)`.

## Demo bots

- **System Configuration (the cog) replaces most demo switches:** host difficulty (PLAYERS VOTE / EASY / NORMAL / HARD, from the next run if one is on), event name + table label, host bots; phones HUMAN / BOT (skill, class, nearest or code), event name, CLEAR PLAYERS FROM DEVICE. CLEAR PLAYERS also gives the phone a fresh player id and forgets its join code. Saved per device (UserDefaults / SharedPreferences); `RR_DIFFICULTY`, `RR_AUTOPLAY`, `RR_EVENT`, `RR_TABLE_LABEL` (and the Android extras) still work and win for one launch without being saved. Before a lab test that clears players or changes settings, back up the app's prefs (Android: `adb shell run-as com.ditto.runeraid cat shared_prefs/runeraid.xml`; iOS device: `devicectl device copy from --domain-type appDataContainer --domain-identifier com.ditto.runeraid.player --source Library/Preferences/com.ditto.runeraid.player.plist`) and restore them after.
- Phone bot mode: System Configuration → PLAYER → BOT (5 taps on the RUNE RAID title also open it); or `RR_AUTOPLAY=1` / `--ez autoPlay true` for one launch (Good, `RR_CLASS`/`classId`, `RR_JOIN_CODE`/`joinCode` or the nearest table). Remembered until HUMAN.
- Host bots: "+ ADD BOT" in the host's main view or System Configuration → GAME, or `RR_HOST_BOTS`. The physical iPad can't be tapped from the Mac: use `RR_AUTOSTART=1` + `RR_HOST_BOTS` and let one phone's Hello start the raid (stop other players first).
- Simulator: `./gradlew :shared:simulate` (≈ 20 s) → `docs/balance-sim.md` (generated; don't hand-edit): 200 whole runs per party size × difficulty × skill, and a gate table (parties 2–4: Easy ≤ 180 s, Good ≥ 90 %, Masher ≤ 50 %; Normal 240–360 s, Good ≥ 85 %, Masher ≤ 25 %; Hard 420–480 s, Expert ≥ 80 %, Good ≥ 60 %, Masher ≤ 5 %). `--balance <json>` simulates another balance file, `--runs <n>` changes the runs per setup and `--seed-offset <n>` plays other seeds (tuning; pass them with `--args="<report path> --balance … --runs …"`). `BalanceGatesTest` (in `:shared:jvmTest`, ≈ 6 s) checks the same gates on an independent 60-run sample, so a balance change that breaks a gate fails the build.
- Seeing a telegraph / VICTORY quickly: host `RR_DIFFICULTY=easy` + 4 Good host bots wins Easy in ≈ 2.5 min (elite room 2 and the boss room telegraph; room 1 has none). To see ENRAGED, join one idle player (no autoplay) and wait out the 60 s Easy clock.
- iPhone Duo simulator: `axe tap` fails on it; record the drag with `simctl io <udid> recordVideo --display=3 out.mp4` and `ffmpeg -i out.mp4 -vf fps=10 f%03d.png`.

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

## Foldables and landscape

Layouts follow `PlayerLayout` (wide / tight, by size): [06 §Screen sizes](../../../docs/guide/06-game-flow-and-screens.md). Recipes: [02 §Foldables](../../../docs/guide/02-tools-testing-and-art.md).

- **iPhone Duo:** Xcode 27's DeviceHub (not Simulator.app) folds it: `osascript -l JavaScript tools/foldables/duo_fold.js Open|Closed`. Screenshot `--display=1` (cover) or `--display=3` (inner).
- **Android:** AVD `-d pixel_9_pro_fold`; `adb emu fold|unfold`; `screencap -d <id>` (ids from `dumpsys SurfaceFlinger --display-id`); `settings put system fold_lock_behavior_setting stay_awake_on_fold_key` so folding doesn't pause the app.

## Logs and latency

- Apple stdout lines start with `[RuneRaid]` (peer key, transports, `hub(<role>): …` stats every 5 s). Android: `adb logcat -s RuneRaid`.
- RTT CSVs: `Documents/latency/` (Apple), `files/latency/` (Android: `adb shell run-as com.ditto.runeraid cat files/latency/<f> > <f>`), Mac `~/Library/Containers/com.ditto.runeraid.<host|player>/Data/Documents/latency`. Summarize: `tools/latency/summarize.py rtt-*.csv --markdown`; results go in `docs/latency.md`.

## Art recipe (PixelLab)

1. Edit `art/<set>/<set>.json` (sets: portraits, monsters, backgrounds, icons, ui, plus castle_monsters, castle_rooms, dungeon_extra_monsters, dungeon_extra_rooms, jungle_monsters, jungle_rooms).
2. **Ask the user before generating.** `make_art.py` = 1 generation per image; `make_ui.py` = 10–25 per panel. Needs `PIXELLAB_API_TOKEN` or the `pixellab` MCP server in `~/.claude.json`.
3. `tools/art/make_art.py <set> [ids]` (missing ones if no ids) or `tools/art/make_ui.py [ids]` (also measures 9-slice into `ui.json`).
4. `tools/art/gallery.py <set> --open` → `build/art/<set>.html`; review.
5. `tools/art/install_art.py` → RRNet `Resources/{Portraits,Monsters,Backgrounds,UI,Icons,Fonts}` and Android `assets/…` + `res/font`. The installer only installs sets listed in its `MONSTER_SETS` / `BACKGROUND_SETS`, and in a set with an `approved` field only approved items. Monsters are renamed `monster_<wireId>.png`; backgrounds are `background_<wing id>.png`, Apple only. Rebuild.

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
