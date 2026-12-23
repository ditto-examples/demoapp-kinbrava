# Rune Raid documentation

Rune Raid is a real-time card battler built with Ditto Data Streams. Start with [current status](STATUS.md), the [architecture](guide/00-architecture.md) or the [class and card guide](guide/12-classes-and-cards.md).

- **Raid** brings up to four heroes to the KinBrava Mesh Server on iPad or Mac.
- **Arena** connects two players directly for 1v1.
- **Tournament** uses the Mesh Server for singles, doubles and spectators.
- **Tutorial** runs locally and includes practice fights, a class guide and a combo lesson.

The current clients use protocol 14 and balance 13. Install matching builds on the host and players. See [ten simulated play styles](playtest-profiles.md) for the comparison with the old four-class build. Earlier design documents below preserve the original proposals.

Desktop worktree build instructions and article draft are available in the [MonoGame guide](../monogame/README.md).

## Documents

**Current status / handoff:** [STATUS.md](STATUS.md)

**Playtest proposal** · [Eight classes, more playable hands and clearer cards](superpowers/plans/2026-12-22-new-classes-and-card-play.md) covers the proposed card lists, draw experiment, combos, typography and rollout.

**How the code works today (as built):** [guide/](guide/README.md) — architecture, networking, messages, rules, screens, build/test, mesh graph, records/leaderboard/claims. Agent skills for this repo: `.agents/skills/rune-raid-*`.

| File | What it covers |
| --- | --- |
| [01-game-design.md](01-game-design.md) | Rules for both modes: run structure, classes, cards, power bars, monsters, combos, catch moments, Arena items and stuns, scoring, leaderboard |
| [02-technical-architecture.md](02-technical-architecture.md) | Apps and stack, stream topics, connection rules, documents schema, Big Peer, shared rules engine (design; the rules are now C++ in `cpp/rules`), testing |
| [../proto/runeraid/v1/messages.proto](../proto/runeraid/v1/messages.proto) | The single message schema for every stream message (Raid and Arena) |
| [03-research.md](03-research.md) | What we learned: Data Streams semantics and limits, Android effects options, AI pixel-art tools, IP notes, with sources |
| [04-ui-design-concepts.md](04-ui-design-concepts.md) | Screen-by-screen UI concepts from the mockup canvas, and decisions the mockups raised |
| [05-art-direction.md](05-art-direction.md) | Modern pixel-art direction, portrait gallery, the monster art bar, asset list, generation pipeline |
| [06-build-plan.md](06-build-plan.md) | Milestones, prototype scope, open questions |
| [07-prototype-plan.md](07-prototype-plan.md) | Monorepo layout, tooling, StreamHub interface, and the phased Swift + Kotlin prototype plan with exit criteria |
| [08-agent-skills-testing.md](08-agent-skills-testing.md) | How the prototype tests Ditto's Swift and Kotlin agent skills, rules for agents, and the finding workflow |
| [kinbrava-branding.md](kinbrava-branding.md) | Approved Kinbrava Mesh logo, native icon integration, review and validation |
| [hidden-boss-adam.md](hidden-boss-adam.md) | Approved Adam Fish hidden-boss art, office rooms, animation contract and native-integration handoff |
| [skill-findings/](skill-findings/FINDINGS.md) | Log of errors and gaps found in the agent skills, one ready-to-file report per finding |

## Links

- UI mockup canvas: https://claude.ai/artifact/2kx43SyThVKkDQxupKL1Wo
- Original design doc (superseded by these files): https://claude.ai/artifact/KjsQmxGS3L7sHpSqSE4bom
- Ditto Data Streams docs: https://docs.ditto.live/sdk/latest/sync/data-streams

## Decisions locked so far

- SwiftUI and SpriteKit on iOS/iPadOS/macOS, Cocos2d-x on Android, MonoGame on the desktop, shared C++ rules (`cpp/rules`).
- One SwiftUI host app for iPad and Mac with two modes: **Host a table** and **Leaderboard**.
- Game rules live in the **C++ library** in `cpp/rules`, used by every app; Ditto calls and UI stay native.
- Every stream message is a **Protocol Buffers** `Envelope`, one per send.
- Fast, short-lived data goes over **streams**; anything that must persist or converge (tables, runs, matches, leaderboard) goes in **documents**.
- Art is **modern pixel art**, AI-generated with pixel-art-specific tools and locked to one palette.
- Arena supports **1v1 and 2v2** only.
- Players pick a **portrait from a pixel-art gallery** in both modes.
- All Ditto code is written by agents **using Ditto's agent skills**; skill errors are logged in `skill-findings/`.
