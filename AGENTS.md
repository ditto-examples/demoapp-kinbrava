# AGENTS.md — instructions for AI agents in this repo

Read by Codex, Gemini CLI, Cursor and other agents directly, and by Claude Code through `CLAUDE.md` (which imports this file).

Rune Raid is a Ditto Data Streams demo game (Swift + Kotlin). **Current status and next steps: `docs/STATUS.md`.** **How the code works today: `docs/guide/`** (start with `00-architecture.md`). Start with `docs/README.md`; the current phase and its checklist are in `docs/07-prototype-plan.md`.

## Commands

| Task | Command |
| --- | --- |
| **Build everything (Mac)** | `tools/build-all.sh` — 12 steps: shared tests, proto fixtures check + Swift/Kotlin message tests, Android debug/release, both Apple apps × iOS simulator/device/macOS; summary in `build/logs/summary.txt` |
| Shared rules tests | `./gradlew :shared:jvmTest` |
| Message fixtures: regenerate / check | `swift run --package-path tools/fixturegen fixturegen` / `… fixturegen --check` |
| Message tests (Swift / Kotlin) | `swift test --package-path apple/Packages/RRProto` / `./gradlew :android:proto:test` |
| Android debug build / install | `./gradlew :android:app:assembleDebug` / `:android:app:installDebug` |
| Android release (minified) build | `./gradlew :android:app:assembleRelease` |
| Art (PixelLab) | `tools/art/make_art.py portraits|monsters|icons [ids]` (UI panels: `tools/art/make_ui.py`, 10–25 generations each) → `tools/art/gallery.py <set> --open` → `tools/art/install_art.py` (installs every set and the fonts into both apps; prompts in `art/<set>/<set>.json`; needs the `pixellab` MCP server or `PIXELLAB_API_TOKEN`; each portrait costs 1 generation, so ask before batches) |
| Summarize RTT CSVs | `tools/latency/summarize.py <csv files> [--markdown]` (header explains how to pull files off devices) |
| Test-run switches (Apple env / Android intent extras) | `RR_JOIN_CODE=ABCD`, `RR_AUTOAIM=1`, `RR_TRANSPORTS=ble\|lan\|p2p\|all`, `RR_USE_SERVER=1` (Ditto Server instead of small peers), `RR_TOUR=1`, `RR_AUTOSTART=1`, `RR_HOST_CODE=ABCD`, `RR_TCP_LISTEN=4040` (host; lets an Android emulator connect via `--es tcpConnect 10.0.2.2:4040`), `RR_AUTOPLAY=1`, `RR_CLASS=mage`, `RR_HERO=Name` (create/select a hero), `RR_RENAME_AFTER=20:Beta`, `RR_ARENA=create\|join`, `RR_SNAPSHOT=1` (iOS screenshots to Documents/snapshots), `RR_MESH=1` (open the mesh graph at launch) / `--es joinCode ABCD --es hero Name --es classId mage --es arena create\|join --ez autoPlay true --ez autoAim true --es transports ble\|lan\|p2p` |
| Build host (iPad sim) | `xcodebuild -project apple/RuneRaid.xcodeproj -scheme RuneRaidHost -destination 'generic/platform=iOS Simulator' -skipPackagePluginValidation ARCHS=arm64 CODE_SIGN_IDENTITY=- build` |
| Build host (Mac) | `xcodebuild -project apple/RuneRaid.xcodeproj -scheme RuneRaidHost -destination 'platform=macOS' -skipPackagePluginValidation ARCHS=arm64 CODE_SIGN_IDENTITY=- build` |
| Build player (iPhone/iPad sim) | `xcodebuild -project apple/RuneRaid.xcodeproj -scheme RuneRaidPlayer -destination 'generic/platform=iOS Simulator' -skipPackagePluginValidation ARCHS=arm64 CODE_SIGN_IDENTITY=- build` |
| Build player (Mac) | `xcodebuild -project apple/RuneRaid.xcodeproj -scheme RuneRaidPlayer -destination 'platform=macOS' -skipPackagePluginValidation ARCHS=arm64 CODE_SIGN_IDENTITY=- build` |

## Where things live (one source of truth each)

- Stream messages: only in `proto/runeraid/v1/messages.proto`. Never hand-write byte formats. Swift code is generated at build time in `apple/Packages/RRProto` (swift-protobuf plugin; the `.proto` there is a symlink), Kotlin in `android/proto` (Wire). After changing the schema, regenerate `proto/fixtures` (see `proto/fixtures/README.md`). Repeated enum fields need `[packed = true]`.
- Game numbers: only in `balance/balance.json`. The `:shared` build embeds it as a generated constant (`shared/build/generated/balance`), so apps never load the file; rebuild after editing it.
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
