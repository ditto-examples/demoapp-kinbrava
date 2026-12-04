# AGENTS.md — instructions for AI agents in this repo

Read by Codex, Gemini CLI, Cursor and other agents directly, and by Claude Code through `CLAUDE.md` (which imports this file).

Rune Raid is a Ditto Data Streams demo game (Swift + Kotlin). **Current status and next steps: `docs/STATUS.md`.** **How the code works today: `docs/guide/`** (start with `00-architecture.md`). Start with `docs/README.md`; the current phase and its checklist are in `docs/07-prototype-plan.md`.

## Commands

Prepare the Android renderer with `python3 android-cocos/tools/bootstrap.py --kotlin-only --android-x86-64` before running individual Android build commands. `tools/build-all.sh` does this automatically.

| Task | Command |
| --- | --- |
| **Build everything (Mac)** | `tools/build-all.sh` — 12 steps: shared tests, proto fixtures check + Swift/Kotlin message tests, Android debug/release, both Apple apps × iOS simulator/device/macOS; summary in `build/logs/summary.txt` |
| Shared rules tests | `./gradlew :shared:jvmTest` |
| Message fixtures: regenerate / check | `swift run --package-path tools/fixturegen fixturegen` / `… fixturegen --check` |
| Message tests (Swift / Kotlin) | `swift test --package-path apple/Packages/RRProto` / `./gradlew :android:proto:test` |
| Android debug build / install | `./gradlew :android-cocos:app:assembleKotlinDittoDebug` / `:android-cocos:app:installKotlinDittoDebug` |
| Android Cocos release build | `./gradlew :android-cocos:app:assembleKotlinDittoRelease` |
| Art (PixelLab) | `tools/art/make_art.py portraits|monsters|icons [ids]` (UI panels: `tools/art/make_ui.py`, 10–25 generations each) → `tools/art/gallery.py <set> --open` → `tools/art/install_art.py` (installs every set and the fonts into both apps; prompts in `art/<set>/<set>.json`; needs the `pixellab` MCP server or `PIXELLAB_API_TOKEN`; each portrait costs 1 generation, so ask before batches) |
| Balance simulator | `./gradlew :shared:simulate` → `docs/balance-sim.md` (headless bot raids) |
| PvP Arena balance simulator | `./gradlew :shared:simulateArena` → `docs/arena-sim.md` (bot-vs-bot 1v1 matches, win rate per class pair; keeps its hand-written tuning notes) |
| Summarize RTT CSVs | `tools/latency/summarize.py <csv files> [--markdown]` (header explains how to pull files off devices) |
| Test-run switches (Apple env / Android intent extras) | `RR_JOIN_CODE=ABCD`, `RR_AUTOAIM=1`, `RR_TRANSPORTS=ble\|lan\|p2p\|all`, `RR_USE_SERVER=1` (Ditto Server instead of small peers), `RR_TOUR=1`, `RR_AUTOSTART=1`, `RR_HOST_CODE=ABCD`, `RR_TCP_LISTEN=4040` (host; lets an Android emulator connect via `--es tcpConnect 10.0.2.2:4040`), `RR_AUTOPLAY=1` (Raid: bot mode for this launch), `RR_HOST_BOTS=warrior:good,cleric:expert` (host bots), `RR_DIFFICULTY=easy\|normal\|hard\|vote` (host: System Configuration's difficulty for this launch), `RR_DITTO_OFFICE=1` (host: every run from this launch is Ditto Office, the hidden one-room Adam Fish level), `RR_EVENT=Name`, `RR_TABLE_LABEL=Table 4` (event labels for this launch), `RR_CONFIG=1` (open System Configuration at launch), `RR_STATS=leaderboard|claim` (host) / `RR_STATS=codes|leaderboard` (player) (open the prize screens at launch), `RR_CLAIM_MODE=SCAN|ENTER CODE|SEARCH`, `RR_CLAIM_CODE=RR-…`, `RR_CLAIM_QUERY=name`, `RR_CLAIM_WINDOW=1 HOUR|TODAY|7 DAYS|ALL`, `RR_CLAIM_MARK=1` (host CLAIM screen: tab, prefilled code, search, mark the first unclaimed hit), `RR_AUTOSTART=3` (wait for 3 seats), `RR_CLASS=mage`, `RR_HERO=Name` (create/select a hero), `RR_RENAME_AFTER=20:Beta`, `RR_ARENA=create\|join`, `RR_ARENA_STAGE=<id>` (force the PvP arena, e.g. `lava_bridge`, ids in `ArenaStage`; an unknown id is ignored and the match seed picks), `RR_ARENA_MOCK=2v2` (look-only 2v2 Arena duel, no networking; twin of `--es arenaMock 2v2`), `RR_ARENA_SUDDEN=20` (Arena test: my hero is knocked out 20 s into the match; `--es arenaSudden 20`), `RR_ARENA_DELAY=1000` (Arena test: Arena rr_ctrl messages reach this phone 1 s late, so two knockouts cross in flight; `--es arenaDelay 1000`), `--es arenaReplay rogue_mage_v1` (Android-only deterministic Stage 0 Arena parity replay; no Arena streams, records or claims), `RR_SNAPSHOT=1` (iOS screenshots to Documents/snapshots), `RR_SPLASH=0` (skip the launch splash; twin of `--ez splash false`), `RR_ORIENTATION=landscape\|portrait` (iOS: turn the window once at launch; simulators can't be turned while the Mac is locked; iPhone only, iPads ignore it), `RR_MESH=1` (open the mesh graph at launch), `RR_DROP_LIVE=20:close\|abandon\|dup\|orphan` (drop only the phone's `rr_live` once; reconnect tests) / `--es effects auto\|full\|reduced` (Android: effects for this launch; Auto = full only in Game Mode performance, set with `adb shell cmd game mode performance\|standard com.ditto.runeraid.player`) / `--es dropLive 20:abandon --es joinCode ABCD --es hero Name --es classId mage --es arena create\|join --es arenaStage <id> --es arenaMock 2v2 (look-only 2v2 Arena duel, no networking) --ez autoPlay true --ez autoAim true --es transports ble\|lan\|p2p --es event Name --ez config true --ez splash false --es stats codes|leaderboard`. Switches win for one launch and are never saved; System Configuration (the cog) saves the same choices for demos |
| Build host (iPad sim) | `xcodebuild -project apple/RuneRaid.xcodeproj -scheme RuneRaidHost -destination 'generic/platform=iOS Simulator' -skipPackagePluginValidation ARCHS=arm64 CODE_SIGN_IDENTITY=- build` |
| Build host (Mac) | `xcodebuild -project apple/RuneRaid.xcodeproj -scheme RuneRaidHost -destination 'platform=macOS' -skipPackagePluginValidation ARCHS=arm64 CODE_SIGN_IDENTITY=- build` |
| Build player (iPhone/iPad sim) | `xcodebuild -project apple/RuneRaid.xcodeproj -scheme RuneRaidPlayer -destination 'generic/platform=iOS Simulator' -skipPackagePluginValidation ARCHS=arm64 CODE_SIGN_IDENTITY=- build` |
| Build player (Mac) | `xcodebuild -project apple/RuneRaid.xcodeproj -scheme RuneRaidPlayer -destination 'platform=macOS' -skipPackagePluginValidation ARCHS=arm64 CODE_SIGN_IDENTITY=- build` |

## How we test (simulators for UI, physical devices for the final word)

- **Android: test on the physical lab devices, not the emulator.** Pick the device that fits the check:
  - large screens: Pixel Tablet;
  - foldable and the perf gate: Galaxy Z Fold5;
  - phones: Pixel 10, Pixel 10a;
  - low-end: Pixel 6, Pixel 6a;
  - Android 13: Galaxy S20+.

  Find them with `adb devices -l`. Use the emulator only when no physical device can do the check, and say why. **Apple:** simulators are fine for UI work while building (layouts, screens, screenshots).
- **Every finished change ends on physical hardware.** Before calling work done, install the final build on the physical lab devices (the iPad host, iPhone 14, and the Android lab: Galaxy Z Fold5, Pixel 10a and whichever of the others the change touches) and play a run on them: real players use real devices. Simulators can't test Bluetooth, P2P Wi-Fi/AWDL, real radio range, background/foreground on a real OS, or real touch latency, so a simulator-only pass is never the last word.
- **The full check, in order:** `tools/build-all.sh` (12 × PASS) → `./gradlew :shared:simulate` (balance gates) → install on every physical device → a run on the physical devices (at least one human or bot phone per platform against the physical iPad host). Say in the report what ran where; anything only seen on a simulator is listed as "not verified on hardware".
- **Leave devices ready to use.** The physical iPad host ends launched with only `RR_HOST_CODE=LABX`; don't leave test switches, bot mode or test heroes behind on any device (restore what was there).
- Details and recipes: the `rune-raid-build-and-test` skill and `docs/guide/02-tools-testing-and-art.md`.

## Where things live (one source of truth each)

- Stream messages: only in `proto/runeraid/v1/messages.proto`. Never hand-write byte formats. Swift code is generated at build time in `apple/Packages/RRProto` (swift-protobuf plugin; the `.proto` there is a symlink), Kotlin in `shared/proto` (`:shared:proto`, Wire, every Kotlin target; `:shared` uses it as `implementation` so the messages stay out of the RRShared header, and `android/proto` re-exports it with the fixture tests). After changing the schema, regenerate `proto/fixtures` (see `proto/fixtures/README.md`). Repeated enum fields need `[packed = true]`.
- Event records and prize codes: collections `runs` (host), `arenaResults` (each phone) and `claims` (any host) sync over the mesh; only a hash of a claim code is ever written. Code format, hash, document shapes and rankings are rules in `shared/.../stats/` (Swift twins in `RRFormat`); see `docs/guide/10-records-leaderboard-claims.md`. When restoring a phone's prefs backup in tests, drop `claimCodeNext` (and `claimCodeNextRun`) or a spent code is reused.
- Game numbers: only in `balance/balance.json`. The `:shared` build embeds it as a generated constant (`shared/build/generated/balance`), so apps never load the file; rebuild after editing it.
- Player-facing text names players by hero name (fallback class), never "P<n>"; developer logs may use slots. Helpers: `PlayerLabel.name` (RRFormat / android/net) and `TableClient.playerName(slot)` on both phones.
- New Android animations and effects: follow guide 06, "Adding an effect on Android" (`Fx.kt`: property-only, own small layer, respects the effects level), and measure them with `tools/perf` in both Game Modes before they are done.
- Game rules: only in `shared/` (Kotlin Multiplatform, no Ditto, no UI), including the host's `RaidRoom` and each phone's `ArenaHero`. RRNet (SwiftPM) can't link RRShared, so it defines the `RaidRules` protocol and plain Swift snapshots; the host app adapts `RaidRoom` to it and each Apple app builds a `RaidCatalog` from the shared Balance.
- Ditto setup and streams: `apple/Packages/RRNet` (Swift: `DittoBootstrap`, `StreamHub`, `TableHost`, `TableClient`, and the Phase 3 screens) and `android/net` (Kotlin: `DittoService`, `StreamHub`, `TableClient`, `ArenaClient`, `TransportMode`, `RttLog`, `Characters`, `MeshPresence`). The two `StreamHub`s behave the same; change both together. Transport demo modes: `TransportMode` (Swift `Transports.swift`, Kotlin `TransportMode.kt`), switched table-wide by the `SetTransports` message.
- Ditto runs in small-peers mode with the offline license, because Data Streams fail in server mode (SF-011). Note: if no offline license is configured, both apps fall back to server mode (`DittoSettings.fromInfoPlist`, `RuneRaidApp.kt`), so always set the license. Opt back in with `RR_USE_SERVER=1` (Apple, environment) or `dittoUseServer=true` (Android, `ditto.properties`). Every device at a table must use the same mode.
- Versions: `gradle/libs.versions.toml` and `apple/project.yml`. Keep the Ditto version the same on both.
- Never edit generated code (protobuf output, `proto/fixtures`, the `RRShared` framework under `shared/build`).
- `apple/RuneRaid.xcodeproj` is checked in and is the Apple source of truth: add files and targets to it (in Xcode, or with the Xcode agent skills). `apple/project.yml` only records how it was first generated; don't regenerate over it.
- Never commit secrets: `ditto.properties`, `apple/Config/Secrets.xcconfig`, `local.properties`.

## Skills (shared by every agent)

- **Project skills (this repo):** `rune-raid-overview` (start here), `rune-raid-networking`, `rune-raid-game-rules`, `rune-raid-build-and-test`, `rune-raid-mesh-graph`. They summarize `docs/guide/`; keep them in step when behaviour changes.
- Skills live in **`.agents/skills/`** (read directly by Codex, Gemini CLI, Cursor and others). Claude Code reads `.claude/skills/`, which holds one symlink per skill created by `tools/link-skills.sh`. Never put real skill folders in `.claude/skills/`.
- **Ditto skills:** `tools/install-ditto-skills.sh [ref]` installs the 8 skills we use at a pinned ref (recorded in `.agents/skills/DITTO_SKILLS_VERSION`). Don't edit them in place; they're the thing under test.
- **Xcode skills:** on the Mac, `xcrun agent skills export --output-dir .agents/skills`, then `tools/link-skills.sh`. Re-export after Xcode updates. Use them for Xcode project, SwiftUI and SpriteKit work. Only the Ditto skills are under test; note Xcode-skill problems in commit messages, not in `docs/skill-findings/`.

## Ditto agent skills are under test

Building this app is also a test of Ditto's agent skills. Process: `docs/08-agent-skills-testing.md`.

1. **Use the skills first.** Before writing Ditto code, load the relevant skill (swift-sdk, kotlin-sdk, data-streams, native-app-config, ditto-mesh-networking, sync-subscriptions, write-dql, data-modeling) and follow it. Say so when you fill a gap from elsewhere.
2. **Use the latest stable Ditto SDK** (currently 5.2.0). Only investigate a skill problem if it affects building on that version.
3. **Never silently work around a skill.** When code written from a skill fails, or the skill contradicts the official docs or the shipped SDK:
   - add `docs/skill-findings/SF-###.md` from `_TEMPLATE.md` with the exact quote, file and line, SDK version and the real error text, and a row in `FINDINGS.md`;
   - mark the workaround in code: `// SKILL-FINDING SF-###: <one line>` (`# SKILL-FINDING …` in ProGuard/Gradle files);
   - mention the finding in the commit message.
4. **Gaps count too.** If a skill had nothing on something we needed, log a finding of type *Missing*.
5. At the end of each phase, add a phase summary to `FINDINGS.md`, or write "none found".

## Data Streams setup (Ditto 5.2.0)

- Enable with the system parameter `ngn_data_streams_enabled = true` at open. Leave `ngn_sync_enabled` at its default. No environment variables, no TCP listener (except the `RR_TCP_LISTEN` test switch).
- Swift files: `@_spi(PreviewDataStreams) import DittoSwift`. Kotlin files: `@file:OptIn(com.ditto.kotlin.PreviewDataStreams::class)`.
- Start sync before relying on presence. On Swift, start sync on a large-stack thread (see `DittoBootstrap.startSyncOnLargeStack`).
