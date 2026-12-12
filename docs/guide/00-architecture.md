# 00 — Architecture at a glance

Rune Raid is a pixel-art co-op card battler that exists to show off **Ditto Data Streams** (Ditto 5.2.0). This page is the map; the other guide pages go deep. The design intent lives in [../01-game-design.md](../01-game-design.md) and [../02-technical-architecture.md](../02-technical-architecture.md); this guide describes what the code does **today**.

## The apps

| App | Platforms | Role | Entry point |
| --- | --- | --- | --- |
| **RuneRaidHost** | iPad, Mac | Shows the join code, runs the Raid rules (`RaidRoom`) for its table, draws the dungeon (SpriteKit), switches transports for the whole table | `apple/RuneRaidHost/RuneRaidHostApp.swift` → `HostLobbyView` |
| **RuneRaidPlayer** | iPhone, Mac | A player: make heroes, join a Raid table by code, cast cards; or play Arena 1v1 with no host | `apple/RuneRaidPlayer/RuneRaidPlayerApp.swift` → `PlayerView` |
| **Android player** | Android phones | Same player features as RuneRaidPlayer (no Android host) | `android-cocos/app` (Cocos2d-x scenes and Kotlin bridge) |
| **MonoGame desktop** | Windows and Linux | Raid host and player, peer Arena, tournament booth and fighter | `monogame/Game/Program.cs` → `DesktopGame` |

## Layers

```
┌──────────────── UI (native) ────────────────┐
│ SwiftUI + SpriteKit (RRNet views, host/      │   Cocos2d-x (android-cocos/app)
│ player apps)                                 │
├──────────── Networking (native) ────────────┤
│ RRNet: DittoBootstrap, StreamHub,            │   android/net: DittoService, StreamHub,
│ TableHost, TableClient, ArenaClient          │   TableClient, ArenaClient, MeshPresence
├──────────── Messages (generated) ───────────┤
│ RRProto (swift-protobuf)  ← proto/runeraid/v1/messages.proto →  shared/proto (Wire, KMP)
├──────────── Rules (shared C++)    ──────────┤
│ cpp/rules: Raid, Arena, bots, registration, brackets and event records
│   → KMP mobile bindings (Apple / Android) and in-process .NET interop (MonoGame)
└──────────────────────────────────────────────┘
```

- **One source of truth each:** stream messages only in `messages.proto`; game numbers only in `balance/balance.json`; gameplay rules in `cpp/rules` with mobile adapters in `shared/`; Ditto calls and UI only in native code. See [AGENTS.md](../../AGENTS.md) "Where things live".
- **RRNet can't link RRShared** (SwiftPM package vs the KMP framework), so RRNet defines protocols (`RaidRules`, `ArenaRulesProvider`) and plain snapshots; the apps adapt the Kotlin types (`SharedRaidRules`, `SharedArenaRules`, `RaidCatalog.shared`). Details: [05-game-rules.md](05-game-rules.md).

## How data moves

| Data | Mechanism | Why |
| --- | --- | --- |
| Aim, casts, state, hits, pings (fast, short-lived) | **Data Streams** between peers, protobuf `Envelope` per send ([04-messages.md](04-messages.md)) | Low latency, no persistence |
| `tables` (host's join code → peer key) | Ditto **documents**, synced | A player must find the host before any stream exists |
| `arenaMatches` (open Arena matches) | Ditto documents, a map keyed by player id | Two phones agree on a match without a host |
| Who is who (hero name, portrait, device code, where they are) | Ditto **presence peer metadata** | Visible to every peer in the mesh, updates live |

Ditto runs in **small-peers mode with the offline license** by default, because Data Streams fail in server mode (SF-011). Networking details: [03-networking.md](03-networking.md).

## A Raid in one paragraph

The host opens Ditto, publishes a `tables` document with a 4-letter join code and starts its `StreamHub`. A player types the code; `TableClient` finds the document, learns the host's peer key and opens streams to it; it sends `Hello` and gets `Welcome` with a seat. The lobby shows every seated hero and the ping to the host. The host presses Start: its `RaidRoom` (shared Kotlin) ticks, players send casts, the host sends state and events back, and every phone draws what the host says. The host is authoritative for the Raid; in Arena each phone runs its own `ArenaHero` and the two phones trade hits directly. Flow and screens: [06-game-flow-and-screens.md](06-game-flow-and-screens.md).

## Guide pages

| Page | Covers |
| --- | --- |
| [01-repo-and-build.md](01-repo-and-build.md) | Repo map, toolchain, secrets, build and run commands |
| [02-tools-testing-and-art.md](02-tools-testing-and-art.md) | Test switches, multi-device testing, screenshots, art pipeline, fonts, palette, skills-testing process |
| [03-networking.md](03-networking.md) | Ditto setup, presence metadata, StreamHub, tables, Arena matches, transports, RTT logs |
| [04-messages.md](04-messages.md) | The protobuf schema, codegen, fixtures |
| [05-game-rules.md](05-game-rules.md) | The shared Kotlin rules engine and balance data |
| [06-game-flow-and-screens.md](06-game-flow-and-screens.md) | Every screen and phase on host and player |
| [07-platform-map.md](07-platform-map.md) | Which Swift file matches which Kotlin file |
| [08-mesh-graph.md](08-mesh-graph.md) | The presence/mesh graph screen |
| [09-known-gaps.md](09-known-gaps.md) | Code vs design differences, bugs and leftovers |

Current status and next steps: [../STATUS.md](../STATUS.md). Agent skills for this repo: `.agents/skills/rune-raid-*` (start with `rune-raid-overview`).
