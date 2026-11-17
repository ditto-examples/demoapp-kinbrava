# AGENTS.md — instructions for AI agents in this repo

Read by Codex, Gemini CLI, Cursor and other agents directly, and by Claude Code through `CLAUDE.md` (which imports this file).

Rune Raid is a Ditto Data Streams demo game (Swift + Kotlin). **Current status and next steps: `docs/STATUS.md`.** Start with `docs/README.md`; the current phase and its checklist are in `docs/07-prototype-plan.md`.

## Commands

| Task | Command |
| --- | --- |
| **Build everything (Mac)** | `tools/build-all.sh` — shared tests, Android debug/release, both Apple apps × iOS simulator/device/macOS; summary in `build/logs/summary.txt` |
| Shared rules tests | `./gradlew :shared:jvmTest` |
| Android debug build / install | `./gradlew :android:app:assembleDebug` / `:android:app:installDebug` |
| Android release (minified) build | `./gradlew :android:app:assembleRelease` |
| Build host (iPad sim) | `xcodebuild -project apple/RuneRaid.xcodeproj -scheme RuneRaidHost -destination 'generic/platform=iOS Simulator' ARCHS=arm64 CODE_SIGN_IDENTITY=- build` |
| Build host (Mac) | `xcodebuild -project apple/RuneRaid.xcodeproj -scheme RuneRaidHost -destination 'platform=macOS' ARCHS=arm64 CODE_SIGN_IDENTITY=- build` |
| Build player (iPhone/iPad sim) | `xcodebuild -project apple/RuneRaid.xcodeproj -scheme RuneRaidPlayer -destination 'generic/platform=iOS Simulator' ARCHS=arm64 CODE_SIGN_IDENTITY=- build` |
| Build player (Mac) | `xcodebuild -project apple/RuneRaid.xcodeproj -scheme RuneRaidPlayer -destination 'platform=macOS' ARCHS=arm64 CODE_SIGN_IDENTITY=- build` |

## Where things live (one source of truth each)

- Stream messages: only in `proto/runeraid/v1/messages.proto`. Never hand-write byte formats.
- Game numbers: only in `balance/balance.json` (from Phase 2).
- Game rules: only in `shared/` (Kotlin Multiplatform, no Ditto, no UI).
- Ditto setup and streams: `apple/Packages/RRNet` (Swift) and `android/app/.../DittoService.kt` (Kotlin; moves to `android/net` in Phase 3).
- Versions: `gradle/libs.versions.toml` and `apple/project.yml`. Keep the Ditto version the same on both.
- Never edit generated code (protobuf output, the `RRShared` framework under `shared/build`).
- `apple/RuneRaid.xcodeproj` is checked in and is the Apple source of truth: add files and targets to it (in Xcode, or with the Xcode agent skills). `apple/project.yml` only records how it was first generated; don't regenerate over it.
- Never commit secrets: `ditto.properties`, `apple/Config/Secrets.xcconfig`, `local.properties`.

## Skills (shared by every agent)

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

- Enable with the system parameter `ngn_data_streams_enabled = true` at open. Leave `ngn_sync_enabled` at its default. No environment variables, no TCP listener.
- Swift files: `@_spi(PreviewDataStreams) import DittoSwift`. Kotlin files: `@file:OptIn(com.ditto.kotlin.PreviewDataStreams::class)`.
- Start sync before relying on presence. On Swift, start sync on a large-stack thread (see `DittoBootstrap.startSyncOnLargeStack`).
