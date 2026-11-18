# Stream messages

Every Data Streams send carries one protobuf `Envelope`, with no extra framing. The schema lives only in `proto/runeraid/v1/messages.proto` (package `runeraid.v1`, `java_package com.ditto.runeraid.proto`, `swift_prefix "RR"`). How the streams work is in [03-networking.md](03-networking.md).

## Envelope

| Field | Meaning |
| --- | --- |
| `seq = 1` | Set by `StreamHub.send` per sender and per (peer, topic). The receiver drops stale or duplicate values on both topics. |
| `slot = 2` | Raid seat 0–3. `TableHost` sets it on `Welcome` and `State`. Arena leaves it at 0. |
| `oneof body` | one message, field numbers 10–40 below |

`protocol_version` in `Hello` and `ArenaHello` is `StreamHub.protocolVersion` = 1 (Kotlin `PROTOCOL_VERSION`). Receivers ignore a Hello with a different version. Bump it only for breaking changes.

## Messages

"Rate" is what the code does today. Topics: `ctrl` = `rr_ctrl` (reliable), `live` = `rr_live` (unreliable).

### Both modes (handled inside StreamHub)

| # | Message | Topic | Sender → receiver | Rate |
| --- | --- | --- | --- | --- |
| 13 | `Ping {client_time_ms}` | ctrl | every hub → every connected peer | 1/s |
| 24 | `Pong {client_time_ms}` | ctrl | echo of a Ping | 1/s |

### Raid, phone → host

| # | Message | Topic | Sent by | Handled by | Rate |
| --- | --- | --- | --- | --- | --- |
| 10 | `Hello {player_id, hero_class, protocol_version, portrait_id}` | both | `StreamHub.connectLoop` via `helloProvider`, and again on a class or portrait change | `TableHost.handle` (seat, Welcome) | once per stream |
| 11 | `Cast {cast_id, card_id, target: monster_index \| hero_slot}` | ctrl | `TableClient.cast` | `TableHost.handle` → `rules.cast` | per card played |
| 14 | `Aim {card_id, x, y}` | live | `TableClient.sendAimTick` | `TableHost` (reticle) | ~15 Hz while dragging. `card_id 0` (stopped) is sent 3 times. |
| 16 | `CatchResult {catch_id, success, accuracy}` | ctrl | `TableClient.answerCatch` | `rules.catchResult` | per CatchPrompt |
| 36 | `ItemClaim {item_id, tap_time_ms}` | ctrl | `TableClient.claimLoot` | `rules.claimLoot` (first to arrive wins) | per tap |
| 12 | `Vote {door_index}` | ctrl | not sent yet | — | — |
| 15 | `DoorHover {optional door_index}` | live | not sent yet | — | — |

### Raid, host → phone

| # | Message | Topic | Sent by `TableHost` | Rate |
| --- | --- | --- | --- | --- |
| 20 | `Welcome {slot, player_count}` | ctrl | on a Hello received on ctrl | once per session |
| 21 | `CastResult {cast_id, outcome, damage, weakness, combo, kill, combos[packed], kills, catch_id}` | ctrl | reply to every new Cast | per cast |
| 23 | `PhaseChange {phase, room_index, wing, doors[packed], room_kind}` | ctrl | broadcast on each new room, and to a rejoining phone. `phase` is always `ROOM`, `wing` is always `FUNGAL_CAVERN`, and `doors` is unused. | per room |
| 25 | `State {tick, monsters[], hero_hp_pct[], your_power_tenths, hand[], heroes[], loot[], score}` | live | `sendStates`, one per connected phone, with that phone's own power and hand | 10 Hz |
| 26 | `CatchPrompt {catch_id, kind, from_slot, window_ms}` | ctrl | to the heal recipient only | per heal |
| 27 | `Hurt {monster_index, damage, blocked, dodged, guard_slot (+1), knocked_down}` | ctrl | to the hero attacked and to their guard | per monster attack |
| 28 | `Healed {from_slot, to_slot, amount, quality}` | ctrl | to the healer and the recipient | per heal |
| 37 | `ItemAwarded {item_id, player_id, item_type}` | ctrl | broadcast when loot is claimed | per claim |
| 40 | `SetTransports {mode}` | ctrl | `setTableTransports` broadcast, and after Welcome when the table is switched | per switch |
| 22 | `Targeted {monster_index, ms_until_hit, damage}` | ctrl | not sent yet | — |

The `State` sub-messages are `MonsterState {id, hp_pct, glow, frozen, poisoned, marked}`, `HeroState {slot, hero_class, portrait_id, hp, max_hp, down_ms, shielded, guarded, taunting, name}` (in slot order; `name` is the hero name from presence metadata) and `LootDrop {loot_id, item_id, claimed}`.

### Arena, phone ↔ phone

| # | Message | Topic | Sent by `ArenaClient` | Rate |
| --- | --- | --- | --- | --- |
| 30 | `ArenaHello {player_id, hero_class, team, match_id, protocol_version, portrait_id, format}` | both (connector), ctrl (reply) | the connecting phone on each stream; the accepting phone answers on ctrl | once |
| 31 | `ArenaState {hp, max_hp, power_tenths, glow, shielded, knocked_out, stunned, stun_immune, stun_charges}` | live | `tickLive`. The stun fields aren't set yet. | ~10 Hz |
| 32 | `ArenaAim {card_id, progress}` | live | `tickLive` while dragging. `card_id 0` is sent 3 times when the drag stops. | ~15 Hz while dragging |
| 33 | `ArenaCast {cast_id, card_id, multiplier}` | ctrl | `cast` for attack cards (`multiplier` 1.0). Self cards aren't sent. | per card |
| 34 | `ArenaHit {cast_id, hp_change (sint32), weakness, blocked, knocked_out, reflected}` | ctrl | the target, in reply to ArenaCast | per cast |
| 35 | `ArenaKo {knocked_out_by}` | ctrl | the phone that was knocked out | once |
| 38 | `ArenaStun` | ctrl | not sent yet | — |
| 39 | `ArenaStunResult` | ctrl | not sent yet | — |

`ArenaKo.knocked_out_by` is declared `bytes`. Both apps put the UTF-8 bytes of the opponent's **hex** player id in it, not the raw 16 bytes that `ArenaHello.player_id` carries. Nothing reads it.

## Enums

`HeroClass`, `Element`, `Phase`, `Wing`, `DoorType`, `CastOutcome`, `Combo`, `RoomKind`, `CatchQuality`, `CatchKind`, `ArenaFormat`, `TransportMode`. Each one starts at `*_UNSPECIFIED = 0`. The apps map them to the shared rules types: Swift in RRNet (`TransportMode.proto`, `RaidClass`, `RaidElement(proto:)`, …), Kotlin in `TableClient.heroClassOf`, `elementOf`, `TransportMode.fromProto`, etc.

## Code generation

| | Swift | Kotlin |
| --- | --- | --- |
| Package | `apple/Packages/RRProto` (SwiftPM) | `android/proto` (Kotlin/JVM Gradle module) |
| Tool | swift-protobuf 1.41.0, `SwiftProtobufPlugin` build plugin (it compiles protoc from source, so there's nothing to install) | Wire 7.2.2 (`gradle/libs.versions.toml`), `wire { sourcePath { srcDir(rootProject.file("proto")) }; kotlin {} }` |
| Input | `Sources/RRProto/runeraid/v1/messages.proto` is a symlink to `proto/runeraid/v1/messages.proto`; `swift-protobuf-config.json` sets public visibility | `proto/` directly |
| Output | generated at build time into the build directory; types are `RREnvelope`, `RRHello`, … `RRProto.swift` re-exports `SwiftProtobuf` | `android/proto/build/generated/source/wire`; types are `com.ditto.runeraid.proto.Envelope`, `Hello`, … (`Envelope.ADAPTER.encode/decode`) |
| Build note | `xcodebuild` needs `-skipPackagePluginValidation`. Xcode GUI builds ask once to trust the plugin. | none |

Never edit generated code.

## Fixtures

`tools/fixturegen` (a Swift executable that depends on RRProto) writes one `Envelope` per message body to `proto/fixtures/`. `<Name>.bin` holds the protobuf bytes and `<Name>.expected.json` holds canonical proto3 JSON with sorted keys. Every field is set to a non-default value. There are edge cases too: `Cast_HeroTarget`, `DoorHover_Zero` vs `DoorHover_Unset`, `ItemClaim_Negative`, and `Ping` with the max `uint32` seq. There are 31 fixtures today. The list is in `tools/fixturegen/Sources/fixturegen/Fixtures.swift`.

| Task | Command |
| --- | --- |
| Regenerate | `swift run --package-path tools/fixturegen fixturegen` (also deletes stale files) |
| Check they're current | `swift run --package-path tools/fixturegen fixturegen --check` (lists missing, stale and extra files, exits 1) |
| Swift decodes them and re-encodes the same bytes | `swift test --package-path apple/Packages/RRProto` (`FixtureTests.swift`) |
| Kotlin decodes them, re-encodes the same bytes, and every body has a fixture | `./gradlew :android:proto:test` (`FixtureTest.kt`: `everyBodyHasAFixture`, `unsignedMaxSurvives`, `optionalPresenceSurvives`) |

All four run in `tools/build-all.sh`.

## Rules

- `messages.proto` is the only schema. Never hand-write byte formats.
- Never reuse or renumber a field.
- **Repeated enum fields need `[packed = true]`.** Wire 7.2.2 doesn't pack them by default, and Swift and Kotlin must produce the same bytes (see `CastResult.combos` and `PhaseChange.doors`).
- Every enum starts with `*_UNSPECIFIED = 0`.
- Keep each message under the stream's `maxSendSize`. `StreamHub.send` refuses larger ones and logs it.
- Put event-like messages on `rr_ctrl` and repeated state on `rr_live`. A reliable stream can still deliver a message twice, so dedupe actions by id (`cast_id`).

## Adding a message (checklist)

1. Add the message and a new `oneof body` field number in `messages.proto`, with a comment that gives the topic and direction. Use `[packed = true]` on repeated enums.
2. Add a fixture in `tools/fixturegen/Sources/fixturegen/Fixtures.swift` with every field set to a non-default value.
3. Run `swift run --package-path tools/fixturegen fixturegen`, then `swift test --package-path apple/Packages/RRProto` and `./gradlew :android:proto:test`. The Kotlin test fails if a body has no fixture.
4. Send and handle it on both platforms. Swift: `RREnvelope().<field>` and a `case .<field>` in `TableHost.handle` / `TableClient.handle` / `ArenaClient.handle`. Kotlin: `Envelope(<field> = …)` and `e.<field>?.let` in `TableClient.attach` / `ArenaClient.handle`.
5. Don't touch `StreamHub` unless the message is hub-level, like Ping and Pong.
6. Update this page.
