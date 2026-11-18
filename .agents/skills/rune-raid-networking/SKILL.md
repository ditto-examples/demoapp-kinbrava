---
name: rune-raid-networking
description: Use when changing networking in Rune Raid (this repo) - Ditto setup or open config (DittoBootstrap / DittoService), small-peers vs server mode, the StreamHub Data Streams wrapper (topics, reconnect, Ping/Pong, silence timeout), stream messages in proto/runeraid/v1/messages.proto and their fixtures, the `tables` or `arenaMatches` documents, presence peer metadata keys, or transport modes (TransportMode / TransportSet / SetTransports), on Swift or Kotlin; or when debugging a peer that won't connect. It maps the project's files, invariants and recipes. It complements, and does not replace, the Ditto agent skills under test (swift-sdk, kotlin-sdk, data-streams, ditto-mesh-networking, sync-subscriptions, write-dql, data-modeling, native-app-config) - load those first for any Ditto API work.
---

# Rune Raid networking

Full detail: [03-networking.md](../../../docs/guide/03-networking.md) and [04-messages.md](../../../docs/guide/04-messages.md). Project rules: `AGENTS.md`.

## Ditto skills come first (AGENTS.md)

This repo is also a test of the Ditto agent skills.

- Before you write Ditto code, load the matching Ditto skill and follow it.
- If code written from a skill fails, or the skill disagrees with the docs or the shipped SDK 5.2.0, do not quietly work around it. Instead:
  - add `docs/skill-findings/SF-###.md` from `_TEMPLATE.md`, plus a row in `FINDINGS.md`;
  - mark the workaround with `// SKILL-FINDING SF-###: …` (`#` in Gradle or ProGuard files);
  - mention the finding in the commit message.
- A gap (the skill says nothing on what you needed) is a *Missing* finding.
- This skill is project glue only. It is not a source for Ditto API facts.

## File map

| Job | Swift: `apple/Packages/RRNet/Sources/RRNet/` | Kotlin: `android/net/src/main/kotlin/com/ditto/runeraid/net/` |
| --- | --- | --- |
| Open Ditto, metadata, transports | `DittoBootstrap.swift`, `DittoSettings.swift` | `DittoService.kt` (+ `android/app/.../RuneRaidApp.kt` builds `DittoSettings`) |
| Streams | `StreamHub.swift` | `StreamHub.kt` |
| Raid host | `TableHost.swift` | — (no Android host) |
| Raid player | `TableClient.swift` | `TableClient.kt` |
| Arena | `ArenaClient.swift` | `ArenaClient.kt` |
| Transports | `Transports.swift` | `TransportMode.kt` |
| Metadata / heroes | `Characters.swift` | `Characters.kt` |
| RTT CSV | `RttLog.swift` | `RttLog.kt` |
| Schema | `proto/runeraid/v1/messages.proto` (only source) | same |
| Codegen | `apple/Packages/RRProto` (swift-protobuf plugin, symlinked .proto) | `android/proto` (Wire) |
| Fixtures | `tools/fixturegen` → `proto/fixtures` | same |
| Credentials | `apple/Config/Secrets.xcconfig` (git-ignored) | `ditto.properties` (git-ignored) |

## Invariants

1. **The two StreamHubs behave the same.** The same goes for `TableClient`, `ArenaClient`, `TransportMode`/`TransportSet` and `PlayerMetadata`. Change both platforms in one change.
2. **The proto is the only schema.** Never hand-write bytes or edit generated code. After any schema change, regenerate the fixtures. Repeated enums need `[packed = true]`. Never renumber a field.
3. **Small peers by default (SF-011).** Data Streams fail in server mode. Server mode is opt-in with `RR_USE_SERVER=1` or `dittoUseServer=true`, and it is also used when no offline license is set. Every device at a table must use the same mode.
4. **Data Streams opt-in:** set only the system parameter `ngn_data_streams_enabled = true` at open. Swift files use `@_spi(PreviewDataStreams) import DittoSwift`. Kotlin files use `@file:OptIn(com.ditto.kotlin.PreviewDataStreams::class)`. Swift starts sync on a 64 MB-stack thread (`startSyncOnLargeStack`).
5. **Presence metadata keys:**
   - players send `{name, class, portrait, code, at}`, with `at ∈ menu|lobby|raid|arena`;
   - a player with no hero sends `{code, at}`;
   - hosts send `{role: "host", code, table}`.
   Set the metadata before `sync.start()`. Keep it small, because it goes out in every handshake.
6. **Topics:** `rr_ctrl` is reliable (events) and `rr_live` is unreliable (state at 10–15 Hz). Hub constants: backoff 250 ms → 4 s, Ping every 1 s, streams closed after 3 s of silence, and the 5 s seat-free applies before the room starts.
7. **Transports:** change them only through read-modify-write `updateTransportConfig` (`TransportDefaults.apply`, `DittoService.setTransports`). Never apply a fresh config.
8. **Documents:** use `_id` `{eventId: "dev", …}`. `tables` has a single writer (the host). In `arenaMatches`, each phone upserts only its own `players.<id>` / `results.<id>` key with `INSERT … ON ID CONFLICT DO UPDATE`.
9. Keep the Ditto version the same in `gradle/libs.versions.toml` and `apple/project.yml`.

## Recipe: add a stream message

1. Load the data-streams skill if the change touches the hub.
2. In `messages.proto`, add the message and a new `oneof body` field number, with a comment that gives the topic and direction.
3. Add a fixture in `tools/fixturegen/Sources/fixturegen/Fixtures.swift` with every field non-default.
4. Run `swift run --package-path tools/fixturegen fixturegen`, then `swift test --package-path apple/Packages/RRProto` and `./gradlew :android:proto:test`.
5. Send and handle it on both platforms:
   - Swift: `case .<field>` in `TableHost.handle`, `TableClient.handle` or `ArenaClient.handle`.
   - Kotlin: `e.<field>?.let` in `TableClient.attach` or `ArenaClient.handle`.
6. Pick the topic by kind: actions and events go on `ctrl` (dedupe them by id), repeated state goes on `live`.
7. Update `docs/guide/04-messages.md`.

## Recipe: add a presence metadata key

1. Load swift-sdk / kotlin-sdk (presence, "peer metadata").
2. Add the key to both platforms:
   - Swift: `PlayerMetadata.dictionary`, or the host map in `DittoBootstrap.applyPlayerMetadata`.
   - Kotlin: `PlayerMetadata.toMap()`, or the no-hero map in `DittoService.applyPlayerMetadata`.
3. Use the same key name and value type on both.
4. If the key changes often, republish only when the value changes, the way `setPlace` does.
5. Update readers: `StreamHub.updatePresence` and the mesh graph (`MeshGraph/`, `MeshPresence.kt`).
6. Update the metadata table in `docs/guide/03-networking.md`.

## Recipe: add a transport mode

1. Load ditto-mesh-networking.
2. Add the enum value to proto `TransportMode` without renumbering, then regenerate the fixtures.
3. Add the case on both platforms:
   - `TransportMode`: Swift `proto` and `init?(proto:)`, Kotlin `proto` and `fromProto`.
   - `fromEnvironment` / `fromArg` if it needs a test switch.
4. Update `TransportSet(mode)` / `TransportSet.of`, plus `.mode` and `label`.
5. If it's a new radio, add it to `TransportDefaults` (Swift) and to `defaultBluetooth/Lan/WifiAware` + `setTransports` (Kotlin). Turn a radio on only if Ditto started with it.
6. The host picker (`DemoViews.swift`) and the tour (`TableHost.setTour`) iterate `TransportMode.allCases`.
7. Check `TableClient.checkHostReachable` (the 8 s safety net) still returns the phone to its saved set.

## Recipe: debug a peer that won't connect

1. **Same mode?** Every device must be small peers with the same offline license and database ID. Check `DittoStatus.mode` on each device. Server mode breaks streams (SF-011).
2. **Does presence see the peer?** Check `status.remotePeers` or the mesh graph. If not:
   - Apple: Local Network and Bluetooth permissions; `NSBonjourServices` must include `_http-alt._udp.` (SF-010).
   - Android: runtime permissions (`DittoSyncPermissions`), and keep the screen on.
   - Emulator: `RR_TCP_LISTEN=4040` on the Mac host plus `--es tcpConnect 10.0.2.2:4040`.
3. **Did the player find the host?** It needs a `tables` document with that `joinCode` and `status = 'open'`. The phase stays `lookingUp` until the document syncs. Check that the host logged `table dev:<n> published`.
4. **Are the streams failing?** Read the hub events (`HubState.events`) and the `[RuneRaid] hub(...)` log lines. Look for `connect rr_ctrl failed (retry in … ms): …`, `accept on … failed`, `silent for 3 s`, `exceeds maxSendSize`. `Rejected(HandshakeTimedOut)` / `InvalidTopic` → data-streams skill.
5. **Connected but no Welcome?**
   - Is `protocol_version` 1?
   - Is the class known?
   - Is a slot free (at most 4)?
   - A Welcome is sent only for a Hello on `rr_ctrl`.
6. **Arena stuck in `connecting`?**
   - Both phones must have `bind()` succeeded.
   - Only the phone with the smaller peer key connects.
   - A relay host must subscribe to `arenaMatches`.
7. **After a table transport switch**, a phone that can't reach the host goes back to its saved set after 8 s.
8. Measure with the RTT CSVs (`<Documents>|<filesDir>/latency/`) and `tools/latency/summarize.py`.
9. If a Ditto skill's advice didn't work, log a finding (see the top of this file).
