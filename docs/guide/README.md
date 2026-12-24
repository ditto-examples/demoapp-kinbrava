# Rune Raid — how it works (as built)

The Android player is now `android-cocos/app`. Historical references in the guide to Compose
classes and `android/app` describe the baseline at Git revision `2158818`. Current Android
build and installation instructions are in [01 — Repo and build](01-repo-and-build.md).

The design docs one level up (`01`–`08`) describe what we set out to build. **This guide describes what the code does today**, with file paths, so a person or an AI agent can find their way around and change things safely. When code and guide disagree, the code wins — fix the guide.

Start with [00-architecture.md](00-architecture.md).

| Page | Covers |
| --- | --- |
| [00-architecture.md](00-architecture.md) | The apps, the layers, how data moves, a Raid in one paragraph |
| [01-repo-and-build.md](01-repo-and-build.md) | Repo map, toolchain, secrets, build and run commands |
| [02-tools-testing-and-art.md](02-tools-testing-and-art.md) | Test switches, multi-device testing, screenshots, art pipeline, fonts, palette, the Ditto skills-testing process |
| [03-networking.md](03-networking.md) | Ditto setup, presence metadata, StreamHub, `tables`, Arena matches, transports, RTT logs |
| [04-messages.md](04-messages.md) | The protobuf schema, codegen, fixtures |
| [05-game-rules.md](05-game-rules.md) | The shared C++ rules engine (`cpp/rules`) and `balance.json` |
| [06-game-flow-and-screens.md](06-game-flow-and-screens.md) | Every screen and phase on host and player, Apple and Android |
| [07-platform-map.md](07-platform-map.md) | Which Swift file matches which Kotlin file; parity checklist |
| [08-mesh-graph.md](08-mesh-graph.md) | The presence/mesh graph screen |
| [09-known-gaps.md](09-known-gaps.md) | Code vs design differences, bugs and leftovers found while writing this guide |
| [10-records-leaderboard-claims.md](10-records-leaderboard-claims.md) | Run and Arena records, prize codes, the leaderboard, CLAIM, the `runs` / `arenaResults` / `claims` collections |
| [11-sound.md](11-sound.md) | Game sound: the shared Director, the Apple and Cocos players, which screen plays what, the cues, SOUND settings, switches and the log |
| [12-classes-and-cards.md](12-classes-and-cards.md) | All eight classes, card costs by mode, weighted draws, combos, healing over time and hosting |

## Agent skills for this repo

Project skills live in `.agents/skills/rune-raid-*` (linked into `.claude/skills/` by `tools/link-skills.sh`). They are short, task-oriented summaries of this guide:

| Skill | Use for |
| --- | --- |
| `rune-raid-overview` | Start here: map of the repo, where each change goes, rules that bite |
| `rune-raid-networking` | Ditto setup, streams, messages, documents, presence metadata, transports |
| `rune-raid-game-rules` | Balance numbers, cards, monsters, classes, Raid/Arena rules |
| `rune-raid-build-and-test` | Builds, devices, test switches, screenshots, art pipeline |
| `rune-raid-mesh-graph` | The presence/mesh graph |

These are separate from the **Ditto skills under test** (`swift-sdk`, `kotlin-sdk`, `data-streams`, …), which must still be loaded before writing Ditto code (see [../08-agent-skills-testing.md](../08-agent-skills-testing.md)).
