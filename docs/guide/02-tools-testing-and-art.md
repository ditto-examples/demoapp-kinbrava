# 02 — Test switches, local testing, art and the skills process

How to drive the apps in test runs, read their logs, measure latency, make and install art, and follow the Ditto agent-skills test. As built on 2026-11-17. Repo build and install basics are in [01-repo-and-build.md](01-repo-and-build.md).

## Test-run switches

Apple switches are environment variables (Xcode scheme environment, `SIMCTL_CHILD_<NAME>` for `xcrun simctl launch`, `devicectl device process launch -e '{"RR_…":"…"}'` or `DEVICECTL_CHILD_<NAME>` for devices, or plain env when you run a Mac app's binary). The shared schemes set none. Android switches are intent extras on `adb shell am start -n com.ditto.runeraid/com.ditto.runeraid.android.MainActivity …`, read in `MainActivity.onCreate`.

### Apple (environment)

All paths are under `apple/Packages/RRNet/Sources/RRNet/` unless shown.

| Variable | Effect | Read in |
| --- | --- | --- |
| `RR_JOIN_CODE=ABCD` | Player: use this join code instead of the remembered one | `TableClient.swift` |
| `RR_HOST_CODE=ABCD` | Host: fix the 4-letter join code (first 4 chars, uppercased) so players can use `RR_JOIN_CODE` | `TableHost.swift` |
| `RR_AUTOSTART=1` | Host: start the room when the first player joins | `TableHost.swift` |
| `RR_AUTOPLAY=1` | Player: play cards by itself, in Raid and in Arena | `TableClient.swift`, `ArenaClient.swift` |
| `RR_AUTOAIM=1` | Player: move the aim dot in a circle (latency runs, no finger needed) | `TableClient.swift` |
| `RR_CLASS=warrior\|mage\|cleric\|rogue` | Player class (default `warrior`); also the class for `RR_HERO` | `TableClient.swift`, `Characters.swift` |
| `RR_HERO=Name` | Create (if missing) and select a hero with this name | `Characters.swift` |
| `RR_RENAME_AFTER=20:Beta` | Rename the selected hero after 20 s (tests live presence-metadata updates) | `Characters.swift` |
| `RR_ARENA=create\|join` | Player: switch to Arena and create a match, or join the first open one | `ArenaClient.swift`, `PlayerView.swift` |
| `RR_TRANSPORTS=ble\|lan\|p2p\|all` | Start with only Bluetooth, Wi-Fi LAN, or P2P Wi-Fi (or all) | `Transports.swift` (`TransportMode.fromEnvironment`), applied in `DittoBootstrap.swift` |
| `RR_TOUR=1` | Host: start the transport tour at launch (all four modes, 20 s each) | `apple/RuneRaidHost/RuneRaidHostApp.swift` |
| `RR_TCP_LISTEN=4040` | Host or player: open a Ditto TCP listener on `0.0.0.0:<port>` (Android emulator access) | `DittoBootstrap.swift` |
| `RR_MESH=1` | Open the mesh graph at launch (host lobby and player) | `HostLobbyView.swift`, `PlayerView.swift` |
| `RR_SNAPSHOT=1` | iOS only: save the key window to `Documents/snapshots/NNN.png` every 10 s (no-op on macOS) | `DebugSnapshots.swift` |
| `RR_USE_SERVER=1` | Use the Ditto server (connect URL + token) even when an offline license is set. Data Streams then fail (SF-011) | `DittoSettings.swift` |

### Android (intent extras)

| Extra | Effect | Read in |
| --- | --- | --- |
| `--es joinCode ABCD` | Set the join code and join | `MainActivity.kt` |
| `--es classId mage` | Player class; also the class for `hero` | `MainActivity.kt` |
| `--es hero Name` | Create/select a hero with a random portrait | `MainActivity.kt` |
| `--ez autoPlay true` | Auto-play in Raid and Arena | `MainActivity.kt` |
| `--ez autoAim true` | Circle the aim dot | `MainActivity.kt` |
| `--es arena create\|join` | Arena mode; create, or join the first open match | `MainActivity.kt` |
| `--es transports ble\|lan\|p2p\|all` | Start with only these transports (`TransportMode.fromArg`) | `MainActivity.kt`, `android/net/.../TransportMode.kt` |
| `--es tcpConnect 10.0.2.2:4040` | Force a TCP peer (`TRANSPORTS_DISCOVERED_PEERS`, type `force`) | `MainActivity.kt`, `DittoService.connectTcp` |

Android has no extras for `RR_MESH`, `RR_RENAME_AFTER`, `RR_SNAPSHOT` or `RR_USE_SERVER`. Server mode on Android is a build-time setting: `dittoUseServer=true` in `ditto.properties` (or `DITTO_USE_SERVER`), read by `android/app/build.gradle.kts`.

## Multi-device local test (one Mac)

Small-peers mode needs an offline license in `Secrets.xcconfig` and `ditto.properties` (see [01](01-repo-and-build.md#secrets-never-commit)). Build first (`tools/build-all.sh`, or the single `xcodebuild` lines with `-derivedDataPath build/DerivedData`).

```bash
P=build/DerivedData/Build/Products
# 1. Host on the Mac, fixed code, auto-start, TCP listener for the emulator
RR_HOST_CODE=ABCD RR_AUTOSTART=1 RR_TCP_LISTEN=4040 \
  "$P/Debug/RuneRaidHost.app/Contents/MacOS/RuneRaidHost" &

# 2. Player on an iOS simulator (find UDIDs with: xcrun simctl list devices booted)
xcrun simctl install <UDID> "$P/Debug-iphonesimulator/RuneRaidPlayer.app"
SIMCTL_CHILD_RR_JOIN_CODE=ABCD SIMCTL_CHILD_RR_HERO=Alpha SIMCTL_CHILD_RR_CLASS=mage \
SIMCTL_CHILD_RR_AUTOPLAY=1 SIMCTL_CHILD_RR_SNAPSHOT=1 \
  xcrun simctl launch --console <UDID> com.ditto.runeraid.player

# 3. Player on the Android emulator, straight to the Mac host
./gradlew :android:app:installDebug
adb shell am start -n com.ditto.runeraid/com.ditto.runeraid.android.MainActivity \
  --es tcpConnect 10.0.2.2:4040 --es hero Beta --es classId rogue --es joinCode ABCD --ez autoPlay true
```

A Mac player works the same way as the Mac host (`RuneRaidPlayer.app/Contents/MacOS/RuneRaidPlayer` with `RR_JOIN_CODE`). `docs/STATUS.md` records this kind of setup verified with a Mac host, a Mac player, iPhone 18 Pro / iPhone 17e simulators and the Android emulator. Simulators and emulators have no Bluetooth; Bluetooth runs need real devices.

## Screenshots and UI automation

| Method | Command | Notes |
| --- | --- | --- |
| In-app snapshots (iOS) | `RR_SNAPSHOT=1` | PNG every 10 s to the app's `Documents/snapshots/`. Simulator: `xcrun simctl get_app_container <UDID> com.ditto.runeraid.player data` then `Documents/snapshots`. Device: `xcrun devicectl device copy from --device <UDID> --domain-type appDataContainer --domain-identifier com.ditto.runeraid.player --source Documents/snapshots --destination ./snaps` |
| Simulator screenshot | `xcrun simctl io <UDID> screenshot shot.png` | Any time |
| Android | `adb exec-out screencap -p > shot.png` | Used in Phase 4 (`docs/STATUS.md`) |
| Tap / type in a simulator | AXe CLI, `/opt/homebrew/bin/axe` (2.0.4 on this Mac) | Every command needs `--udid` |

AXe recipe:

```bash
axe list-simulators
axe describe-ui --udid <UDID>                 # accessibility tree as JSON: find labels and frames
axe tap --label "Join" --udid <UDID>          # or: axe tap -x 200 -y 400 --udid <UDID>
axe type 'ABCD' --udid <UDID>                 # into the focused field (US layout)
axe swipe … / axe drag …                      # e.g. drag a card up to cast
axe --output shot.png screenshot --udid <UDID>
```

## Logs

| Platform | Where | Filter |
| --- | --- | --- |
| Apple | stdout (`print`), lines start with `[RuneRaid]`: Ditto start + peer key, login errors, transports, presence metadata, TCP listener, Arena results, StreamHub stats every 5 s | `xcrun simctl launch --console …`, or the Mac binary's stdout |
| Android | logcat tag `RuneRaid` (`DittoService.TAG`, `StreamHub.TAG`); hub lines look like `hub(player): …` | `adb logcat -s RuneRaid` |

Apple also has `DiagnosticsView.swift` (Ditto version, mode, sync, Data Streams flag, peer key, remote peers), but no screen uses it now.

## Latency measurement

Every `StreamHub` pings its peer once a second on the reliable `rr_ctrl` topic and appends one CSV row per round trip (`RttLog.swift`, `RttLog.kt`). Columns: `wall_time_ms,role,local_device,peer_key,peer_device,rtt_ms,transports`.

| Device | File location | Pull it |
| --- | --- | --- |
| Android | `files/latency/rtt-<role>-<device>-<start>.csv` | `adb shell run-as com.ditto.runeraid ls files/latency`, then `… cat files/latency/<file> > <file>` |
| iPhone / iPad | `Documents/latency/` | `xcrun devicectl device copy from --device <UDID> --domain-type appDataContainer --domain-identifier com.ditto.runeraid.player --source Documents/latency --destination ./rtt` |
| Mac | `~/Library/Containers/com.ditto.runeraid.<host\|player>/Data/Documents/latency` | Finder |

Then: `tools/latency/summarize.py rtt-*.csv [--markdown]` prints count, median, p95 and max per (device, peer, transports). Put raw CSVs in `tools/latency/raw/` (git-ignored) and the tables in `docs/latency.md`. Use `RR_AUTOAIM=1` / `--ez autoAim true` for steady traffic and `RR_TRANSPORTS` / `--es transports` to isolate a transport.

## Art pipeline

### Sets and manifests

Each set lives in `art/<set>/<set>.json`: shared `style`, `model`, size, `seed`, `outline`, `detail`, then one `subject` per item.

| Set | Items | Size | Files | Made by |
| --- | --- | --- | --- | --- |
| `portraits` | 24 | 320×320 | `portrait_NN.png` | `make_art.py` (pixen) |
| `monsters` | 16 (4 wings × 4) | 256×256, transparent | `<id>.png` | `make_art.py` |
| `backgrounds` | 4 (one per wing) | 576×432 | `<id>.png` | `make_art.py` |
| `icons` | 11 (modes, classes, cog, net_*, presence) | 128×128, transparent | `<id>.png` | `make_art.py` |
| `ui` | 3: `hero_card_frame`, `button_frame`, `spellbook_page` | varies; `nineSlice` per item | `<id>.png` | `make_ui.py` (create_ui_asset) |
| `fonts` | Pixelify Sans Regular/Medium/SemiBold/Bold + `OFL.txt` | — | `.ttf` | Downloaded, not generated |

### Scripts (`tools/art/`)

| Script | What it does |
| --- | --- |
| `pixellab.py` | Minimal client for PixelLab's hosted MCP server. Token from `$PIXELLAB_API_TOKEN`, else the `pixellab` server in `~/.claude.json`. Never prints the token. Waits for a free job slot. |
| `make_art.py <set> [ids]` | Makes missing images (or the named ids) with `create_image_pixen`, 1 generation each; prints the remaining balance |
| `make_ui.py [ids]` | Makes UI panels with `create_ui_asset`, downloads, trims transparent margins, measures the 9-slice borders and writes them back to `ui.json`. **10–25 generations per panel.** |
| `clean_page.py <in> <out>` | Erases the ink inside the spellbook frame (`spellbook_page_original.png` → `spellbook_page.png`) |
| `gallery.py <set> [--open]` | Review page `build/art/<set>.html` (opens in Chrome) |
| `contact.py <set> [tile]` | Contact sheet `build/art/<set>_contact.png` |
| `install_art.py` | Copies every set into both apps (below) |

### Recipe

1. Edit or add the item in `art/<set>/<set>.json`.
2. **Ask the user before any batch.** Each portrait/monster/icon/background costs 1 generation; each UI panel 10–25.
3. `tools/art/make_art.py <set> <id …>` (or `tools/art/make_ui.py <id>`).
4. `tools/art/gallery.py <set> --open` and review.
5. `tools/art/install_art.py`, then rebuild both apps.

### Where `install_art.py` puts things

It deletes old PNGs in each target folder before copying.

| Set | Apple (`apple/Packages/RRNet/Sources/RRNet/Resources/`) | Android (`android/app/src/main/`) |
| --- | --- | --- |
| portraits | `Portraits/portrait_NN.png` + `portraits.json` (id, name) | `assets/portraits/` same |
| monsters | `Monsters/monster_<wireId>.png` (wire ids from `balance/balance.json`, e.g. 301) | `assets/monsters/` same |
| backgrounds | `Backgrounds/background_<wing>.png` | not installed (host is Apple only) |
| icons | `Icons/<id>.png` | `assets/icons/` |
| ui | `UI/<id>.png` + `ui.json` (id, width, height, nineSlice) | `assets/ui/` same |
| fonts | `Fonts/PixelifySans-*.ttf` + `OFL.txt` | `res/font/pixelify_sans_*.ttf`, `assets/fonts/OFL.txt` |

RRNet declares the six folders as `.copy` resources in `Package.swift`.

### How the apps load art

| Apple (`RaidModel.swift`) | Android (`Portraits.kt`, `MainActivity.kt`) |
| --- | --- |
| `Portraits.ids/name/cgImage(id)`; falls back to ids 1–4 and a colored initial (`PortraitBadge`) | `Portraits.init(context)`, `ids`, `name`, `image(id)` |
| `MonsterArt.cgImage(wireID:)`; gray box if missing | `Portraits.monster(wireId)` |
| `BackgroundArt.cgImage(wing:)` | — |
| `UIArt.icon(id)`, `UIArt.cgImage(id)`, `UIArt.nineSlice(id)` | `Portraits.icon(id)`, `Portraits.panel(id)` |
| `FramePanel(id, pixelScale: 0.5)`: `resizable(capInsets:)` from the nineSlice, `.interpolation(.none)`; falls back to a `Palette.panel` rounded rect | `FramePanel(id, modifier, pixelDp = 0.5f)`: draws 9 pieces on a `Canvas` with `FilterQuality.None`; falls back to a `Panel` rounded box |

All PNGs are decoded once and cached (`ArtCache` / a `ConcurrentHashMap`).

### Fonts

- Apple (`PixelFont.swift`): registers the four TTFs from `Bundle.module` at first use (no Info.plist entry). SwiftUI: `.font(.px(.caption, .bold))` or `.font(.px(size: 20, .bold))`; scales with Dynamic Type. SpriteKit labels: `PixelFont.name(.bold)`.
- Android (`MainActivity.kt`): `Pixelify` `FontFamily` (Black maps to Bold) and `PixelTypography`, a Material 3 typography with every style in Pixelify and letter spacing 0.

### Palette

| Role | Apple `Palette.swift` | Android `MainActivity.kt` |
| --- | --- | --- |
| background | (0.08, 0.06, 0.11) | `0xFF14101C` |
| panel | (0.13, 0.10, 0.18) | `0xFF21192E` |
| gold | (1.0, 0.84, 0.37) | `0xFFFFD75E` |
| text | (0.95, 0.92, 0.85) | `0xFFF2EAD8` |
| muted | (0.73, 0.68, 0.82) | `0xFFB9AED0` |
| warn | (1.0, 0.48, 0.27) | `0xFFFF7A45` |
| ok | (0.45, 0.85, 0.55) | `0xFF73D98C` |
| slots (4 players) | red, blue, green, yellow | `SlotColors` (same four) |

Android also has `Ice` (`0xFF73C7FF`) and `Action` (`0xFFFF8C33`). Rendering is nearest-neighbor everywhere (`docs/05-art-direction.md`).

## Agent-skills testing process

Building the app also tests Ditto's agent skills (`docs/08-agent-skills-testing.md`).

- **Skills under test** (8): `swift-sdk`, `kotlin-sdk`, `data-streams`, `native-app-config`, `ditto-mesh-networking`, `sync-subscriptions`, `write-dql`, `data-modeling`. Pinned at `getditto/agent-skills@75f83fed81ae7124f8b0fd9843b67f036440cfda` (`.agents/skills/DITTO_SKILLS_VERSION`). Don't edit them.
- **Install / update:** `tools/install-ditto-skills.sh [ref]` shallow-fetches the ref, replaces the 8 folders in `.agents/skills/`, rewrites `DITTO_SKILLS_VERSION`, then runs `tools/link-skills.sh`. Record a new ref in `docs/skill-findings/README.md`.
- **Link for Claude Code:** `tools/link-skills.sh` makes `.claude/skills/<name> -> ../../.agents/skills/<name>` for every folder with a `SKILL.md`, skips real folders, and reports stale links. Never put real skill folders in `.claude/skills/`.
- **Xcode skills:** `xcrun agent skills export --output-dir .agents/skills`, then `tools/link-skills.sh`. Re-export after Xcode updates. Their problems go in commit messages, not in `skill-findings/`.
- **Android skills** came from `android skills add --all` (`docs/STATUS.md`).

### Findings workflow

1. Load the relevant Ditto skill before writing Ditto code.
2. When skill-based code fails, or a skill contradicts the docs or SDK, or a skill has nothing on what you need (*Missing*): copy `docs/skill-findings/_TEMPLATE.md` to the next `SF-###.md`. Fill in status, severity (S1 breaks build/runtime, S2 likely-copied wrong guidance, S3 minor), type, exact quote with file and line, SDK version, real error text, evidence tier.
3. Add a row to `docs/skill-findings/FINDINGS.md`.
4. Mark the workaround in code: `// SKILL-FINDING SF-###: <one line>` (`#` in ProGuard/Gradle/shell, `<!-- -->` in plists).
5. Name the finding in the commit message.
6. At the end of each phase, add a phase summary to `FINDINGS.md`, or "none found".

Current markers: SF-003 (`DittoService.kt`), SF-006 (`proguard-rules.pro`), SF-009 (`tools/build-all.sh`, `project.yml`), SF-010 (both `Info.plist`), SF-011 (`DittoSettings.swift`, `RuneRaidApp.kt`, `android/app/build.gradle.kts`), SF-013 (`MeshGraphViewModel.swift`), SF-014 (`MeshPresence.kt`). Findings logged: SF-001 to SF-014.
