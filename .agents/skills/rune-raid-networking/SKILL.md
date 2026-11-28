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
| Event stats (`runs`, `arenaResults`, `claims`) | `StatsSync.swift` | `StatsSync.kt` |
| RTT CSV | `RttLog.swift` | `RttLog.kt` |
| Schema | `proto/runeraid/v1/messages.proto` (only source) | same |
| Codegen | `apple/Packages/RRProto` (swift-protobuf plugin, symlinked .proto) | `shared/proto` (Wire, KMP; re-exported by `android/proto`) |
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
6. **Topics:** `rr_ctrl` is reliable (events) and `rr_live` is unreliable (state at 10–15 Hz). Hub constants: backoff 250 ms → 4 s, Ping every 1 s on **every open stream** (Pong on the same topic; RTT from `rr_ctrl` only), and the 5 s seat-free applies before the room starts. Silence (`StreamLiveness`, both platforms, unit tested): a peer quiet on every topic for 3 s loses all its streams; one stream is closed alone after 5 s if the peer pings on that topic (remembered across reopens) and it went quiet, or if this side accepted it and never heard its Hello. Keep the per-stream rules: Ditto refuses a new stream on a (peer, topic) that still has one open (`Rejected(ConnectionRejected)`, SF-016), and a phone connect that timed out (`HandshakeTimedOut`) can leave the host's accepted `rr_live` open (SF-017), so a half-open `rr_live` on the host blocks every phone reconnect. 5 s comes from a Bluetooth-only raid (longest gap 1.1 s); the `stats` line's `max gap ms` re-measures it.
7. **Transports:** change them only through read-modify-write `updateTransportConfig` (`TransportDefaults.apply`, `DittoService.setTransports`). Never apply a fresh config.
8. **Documents:** use `_id` `{eventId: "dev", …}` (System Configuration's event name is a label, never a partition). `tables` has a single writer (the host); besides `hostPeerKey`, `joinCode`, `status`, `updatedAt` it carries `eventName` and `tableLabel` (`""` = none), which phones read from the join observer (`TableClient.hostEvent`) for "Table 4 · DevCon". A label change is republished only in the lobby. In `arenaMatches`, each phone upserts only its own `players.<id>` / `results.<id>` key with `INSERT … ON ID CONFLICT DO UPDATE`. The creator also writes `seed` (the arena) and `rules` (the balance version, `Balance.version`); the lobby greys out a match with a different or missing `rules` as "needs update" and `join` / auto-join refuse it (`ArenaRules.joinable`, Swift `ArenaLobbyRules.joinable` in RRFormat; the Swift version comes from `ArenaRulesProvider.rulesVersion`). Bump `balance.json` `version` whenever Arena numbers change. Raid and `PROTOCOL_VERSION` don't use it. A finished Arena match keeps its streams 5 s (`FINISH_LINGER_MS` / `finishLingerMs`: the other phone may still need my last state, hit or KO), then closes its hub; the result screen needs no connection (guide 03).
9. Keep the Ditto version the same in `gradle/libs.versions.toml` and `apple/project.yml`.
10. **Arena result:** a phone never decides alone. Each phone fixes its own hero's end once (`ArenaEnd`: knocked out at an `Hlc` stamp taken when the blow landed, or standing with an HP share) and sends it as ArenaKo (repeated every 300 ms, answered on repeats) and as `ends.<playerId>` in `arenaMatches`; `ArenaClient.resolve` → `EndTracker.verdict` / `ArenaEndRules.result` (shared; Swift twins in RRFormat `Hlc.swift`) shows a result only from both ends, "no result" after 10 s without one. Stamps ride the match clock (the smaller peer key's monotonic clock; the other phone adds `StreamHub.clockOffsetMs`, from `Pong.responder_time_ms`). Never end an Arena match with `finish` directly: call `endMine` and `resolve`. Read stamps off the wire only through `Hlc.fromWire`. Guide 05, "The result and the kill order".
11. **Arena log and replay check:** every change to an Arena hero is a numbered, timed log entry on rr_ctrl (`log_seq`, `at_ms` on ArenaCast, ArenaHit, ArenaNote; ArenaKo carries the count), written in the order the hero changed (Android: inside `synchronized(this)`, with one `now()` per entry). The other phone's `ArenaWitness` (shared; Swift via `ArenaRulesProvider.makeWitness`) replays the hero. It only watches: the clients use the other phone's reports and log a `dispute` when the rules give something else (the `finished:` line says `replay verified`). When you add anything that changes an `ArenaHero` (a new card effect, an item, a stun), make it a log entry and a witness step on both platforms, or honest phones will log disputes. Guide 05, "The replay check".

## Event stats collections

- Three collections sync next to `tables` and `arenaMatches`: `runs` (host writes one per run: `_id {hostCode, runId}`), `arenaResults` (each phone writes its own: `_id {matchId, heroId}`) and `claims` (a host's MARK CLAIMED: `_id {codeHash, hostCode}`). `StatsSync` runs on every device and registers `SELECT * FROM <collection>` for each; the event is a label filtered locally, never a subscription.
- Writes: `INSERT … ON ID CONFLICT DO UPDATE` for final records; `DO NOTHING` for the host's early-leave partial run and for `claims`. Always write the full shape with optional fields as null, so an update never keeps an old value.
- Only a hash of a claim code is written (SHA-256 of `runeraid-claim-v1:` + body, 50,000 rounds). Hash off the main thread. Stats observers parse off the main thread too (Swift `deliverOn:` serial queue + one main-actor consumer; Kotlin `withContext(Dispatchers.Default)` inside the handler). MY CODES lists only the selected hero's codes (`LocalClaims.forHero` / `ClaimCodeHistory.forHero`).
- `Hello` carries `hero_id`, `code_hash`, `bot_mode`; `PhaseChange` carries `run_id`; `ArenaHello` carries `hero_id`, `bot_mode`. Those event-stats fields were appended without a protocol bump. `PhaseChange.special_run` ("ditto_office" for the hidden run) came with protocol 7, together with Adam Fish's ids and `WING_OFFICE_CUBES`. Any run or match with a bot is saved but never ranked.
- Big Peer sync is not done (SF-011). Details: `docs/guide/10-records-leaderboard-claims.md`.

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
8. A breaking change (old phones would misread it) bumps the protocol version in **both** StreamHubs: Swift `StreamHub.protocolVersion`, Kotlin `PROTOCOL_VERSION` (8 today: 8 is the Arena's result protocol, `ArenaCast.hlc`, ArenaKo as each hero's end and `Pong.responder_time_ms`; 3 was the challenge engine's State / MonsterState / PhaseChange / Hurt fields and `Targeted`; 4 the castle monsters 341–349, ability 706 and `Wing` 5–8; 5 the room results, `RoomResults` (41, host to phones) and `ContinueRoom` (18, phone to host); 6 Normal's jungle: monsters 351–361, ability 707 and `Wing` 9–12; 7 Ditto Office: Adam Fish 362, abilities 708–711 (a new heal kind), `Wing` 13 `WING_OFFICE_CUBES` and `PhaseChange.special_run`). Appending a field old phones can ignore is not breaking (e.g. `PhaseChange.difficulty_set_by_host`, field 11: no bump). Protocol 8 means builds from before the kill order can neither share a table nor an Arena match with new ones. Every device at a table then needs the new build.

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
6. The tour (`TableHost.setTour`, `RR_TOUR=1`) iterates `TransportMode.allCases`.
7. Check `TableClient.checkHostReachable` (the 8 s safety net) still returns the phone to its saved set.

## Recipe: debug a peer that won't connect

1. **Same mode?** Every device must be small peers with the same offline license and database ID. Check `DittoStatus.mode` on each device. Server mode breaks streams (SF-011).
2. **Does presence see the peer?** Check `status.remotePeers` or the mesh graph. If not:
   - Apple: Local Network and Bluetooth permissions; `NSBonjourServices` must include `_http-alt._udp.` (SF-010).
   - Android: runtime permissions (`DittoSyncPermissions`), and keep the screen on.
   - Emulator: `RR_TCP_LISTEN=4040` on the Mac host plus `--es tcpConnect 10.0.2.2:4040`.
3. **Did the player find the host?** It needs a `tables` document with that `joinCode` and `status = 'open'`. The phase stays `lookingUp` until the document syncs. Check that the host logged `table dev:<n> published`. The phone logs its choice as `table <code>: n open document(s); … → <host> [17-char key] in presence|not in presence`. Documents outlive their host apps, so a code can name a gone host. `TableChoice` keeps the current host while its `rr_ctrl` is open, or for 10 s after it closed; after that, another host in presence wins. A phone still joining prefers a host in presence (03-networking.md, Tables).
4. **Are the streams failing?** Read the hub events (`HubState.events`) and the `[RuneRaid] hub(...)` log lines: `connect <topic> to X: attempt n` / `connected …` / `connect … failed (retry in … ms): …`, `accept <topic> from X: candidate` / `opened`, `closing <topic> with X: <why>`, `<topic> from|to X closed: closedByRemote|closedByLocal`, `silent for 3 s`, `exceeds maxSendSize`; each `stats` line lists the peer's open streams. `Rejected(ConnectionRejected)` with no `accept … candidate` on the host while the host still lists that stream = the host holds a stale end (SF-016; often after a `HandshakeTimedOut`, SF-017; a new host closes it within 5 s). Force a drop: `RR_DROP_LIVE=<s>:close|abandon|dup|orphan`. `Rejected(InvalidTarget)` = no route to that peer key (SF-019). It is normal for a second after start; if it persists (`[not in presence]` on the line), the phone is aimed at a host that's gone, usually from a stale `tables` document. Compare the 17-character key with the host's `peerKey=` line; the first 8 characters (`pkAocCgk`) are the same for every peer. Ditto's DEBUG log (`files/ditto/ditto_logs/` on Android) names the full key: "Failed to find next hop … NoRoute". `Rejected(HandshakeTimedOut)` / `InvalidTopic` → data-streams skill. (`--es dropLive …` on Android; see 03-networking.md, Reconnect.)
5. **Connected but no Welcome?**
   - Is `protocol_version` 8 (`StreamHub.protocolVersion` / `PROTOCOL_VERSION`)? An older build is ignored (`ignoring Hello with protocol N` in the host log).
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
