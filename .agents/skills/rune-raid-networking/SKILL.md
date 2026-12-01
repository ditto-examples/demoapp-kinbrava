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
| PvP Tournament registration (`tournaments`, `tournamentEntries`) | `TournamentSync.swift` (every device), `TournamentHost.swift` (host only), `TournamentClient.swift`, `TourneyModel.swift` (the `TourneyHostRules` / `TourneyPhoneRules` protocols); RRFormat `TourneyDocs.swift`, `TourneyQueries.swift`, `TourneyResume.swift`, `TourneyPick.swift`, `TourneySwitch.swift` | `TournamentSync.kt`, `TournamentClient.kt`, `TourneyQueries.kt`, `TourneyPick.kt`, `TournamentSwitch.kt` (no host) |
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
6. **Topics:** `rr_ctrl` is reliable (events) and `rr_live` is unreliable (state at 10–15 Hz). Hub constants: backoff 250 ms → 4 s, Ping every 1 s on **every open stream** (Pong on the same topic; RTT from `rr_ctrl` only; decided each 250 ms tick by `pingDue`, `PingCadence`: an Arena hub's `rr_ctrl` gets every 250 ms for the first 5 s after it opens, for the countdown's clock-offset samples; liveness unchanged), and the 5 s seat-free applies before the room starts. Silence (`StreamLiveness`, both platforms, unit tested): a peer quiet on every topic for 3 s loses all its streams; one stream is closed alone after 5 s if the peer pings on that topic (remembered across reopens) and it went quiet, or if this side accepted it and never heard its Hello. Keep the per-stream rules: Ditto refuses a new stream on a (peer, topic) that still has one open (`Rejected(ConnectionRejected)`, SF-016), and a phone connect that timed out (`HandshakeTimedOut`) can leave the host's accepted `rr_live` open (SF-017), so a half-open `rr_live` on the host blocks every phone reconnect. 5 s comes from a Bluetooth-only raid (longest gap 1.1 s); the `stats` line's `max gap ms` re-measures it.
7. **Transports:** change them only through read-modify-write `updateTransportConfig` (`TransportDefaults.apply`, `DittoService.setTransports`). Never apply a fresh config.
8. **Documents:** use `_id` `{eventId: "dev", …}` (System Configuration's event name is a label, never a partition). `tables` has a single writer (the host); besides `hostPeerKey`, `joinCode`, `status`, `updatedAt` it carries `eventName` and `tableLabel` (`""` = none), which phones read from the join observer (`TableClient.hostEvent`) for "Table 4 · DevCon". A label change is republished only in the lobby. In `arenaMatches`, each phone upserts only its own `players.<id>` / `results.<id>` key with `INSERT … ON ID CONFLICT DO UPDATE`. The creator also writes `seed` (the arena) and `rules` (the balance version, `Balance.version`); the lobby greys out a match with a different or missing `rules` as "needs update" and `join` / auto-join refuse it (`ArenaRules.joinable`, Swift `ArenaLobbyRules.joinable` in RRFormat; the Swift version comes from `ArenaRulesProvider.rulesVersion`). Bump `balance.json` `version` whenever Arena numbers change. Raid and `PROTOCOL_VERSION` don't use it. Each `players` entry also carries `protocol` (from 9): the lobby greys out a creator on another or no protocol, and a match that meets one stops in connecting with "Update Rune Raid on both phones to play" (`ArenaRules.sameProtocol` / `ArenaLobbyRules.sameProtocol`). **One start (protocol 9):** on the Hello exchange both count down; the smaller peer key (the clock owner) sends `ArenaStart` once (its match clock now + `countdownMs`) and the other phone moves its countdown there via `ArenaStartFlow` over `arenaStartDecision` (shared `rules/ArenaStartFlow.kt`, `rules/ArenaStartRule.kt`; Swift twins in RRFormat `ArenaStartFlow.swift`, `ArenaStartRule.swift`; both used only by the two `ArenaClient`s), waiting up to 2.5 s for a clock offset, starting at once when late, and at its own countdown's end (never earlier) when no offset came in time, the moment is implausible (over 10 s ahead) or no `ArenaStart` came (it is sent once); until the hero starts it re-decides with each new offset, so a better sample retargets. Hero start, `liveSince` and the time limit come from that moment; Swift decides on `StreamHub.nowMs()` and converts once (`ArenaStartClock`, Swift only, in `ArenaStartFlow.swift`), and its time limit and on-screen match clock both count on the hero clock (`nowMs - heroStartMs`). Log: `arena start: agreed …, mine …, gap …, via …` (`gap` is 0 by construction with `via at`: it proves the sequence ran, not that the starts coincided; the real error is the clock-offset error, up to about half a round trip: guide 03). `RR_ARENA_DELAY` never holds back `ArenaHello` or `ArenaStart`. A finished Arena match keeps its streams 5 s (`FINISH_LINGER_MS` / `finishLingerMs`: the other phone may still need my last state, hit or KO), then closes its hub; the result screen needs no connection (guide 03).
9. Keep the Ditto version the same in `gradle/libs.versions.toml` and `apple/project.yml`.
10. **Arena result:** a phone never decides alone. Each phone fixes its own hero's end once (`ArenaEnd`: knocked out at an `Hlc` stamp taken when the blow landed, or standing with an HP share) and sends it as ArenaKo (repeated every 300 ms, answered on repeats) and as `ends.<playerId>` in `arenaMatches`; `ArenaClient.resolve` → `EndTracker.verdict` / `ArenaEndRules.result` (shared; Swift twins in RRFormat `Hlc.swift`) shows a result only from both ends, "no result" after 10 s without one. Stamps ride the match clock (the smaller peer key's monotonic clock; the other phone adds `StreamHub.clockOffsetMs`, from `Pong.responder_time_ms`). Never end an Arena match with `finish` directly: call `endMine` and `resolve`. Read stamps off the wire only through `Hlc.fromWire`. Guide 05, "The result and the kill order".
11. **Arena log and replay check:** every change to an Arena hero is a numbered, timed log entry on rr_ctrl (`log_seq`, `at_ms` on ArenaCast, ArenaHit, ArenaNote; ArenaKo carries the count), written in the order the hero changed (Android: inside `synchronized(this)`, with one `now()` per entry). The other phone's `ArenaWitness` (shared; Swift via `ArenaRulesProvider.makeWitness`) replays the hero. It only watches: the clients use the other phone's reports and log a `dispute` when the rules give something else (the `finished:` line says `replay verified`). When you add anything that changes an `ArenaHero` (a new card effect, an item, a stun), make it a log entry and a witness step on both platforms, or honest phones will log disputes. Guide 05, "The replay check".

## Event stats collections

- Three collections sync next to `tables` and `arenaMatches`: `runs` (host writes one per run: `_id {hostCode, runId}`), `arenaResults` (each phone writes its own: `_id {matchId, heroId}`) and `claims` (a host's MARK CLAIMED: `_id {codeHash, hostCode}`). `StatsSync` runs on every device and registers `SELECT * FROM <collection>` for each; the event is a label filtered locally, never a subscription.
- Writes: `INSERT … ON ID CONFLICT DO UPDATE` for final records; `DO NOTHING` for the host's early-leave partial run and for `claims`. Always write the full shape with optional fields as null, so an update never keeps an old value.
- Only a hash of a claim code is written (SHA-256 of `runeraid-claim-v1:` + body, 50,000 rounds). Hash off the main thread. Stats observers parse off the main thread too (Swift `deliverOn:` serial queue + one main-actor consumer; Kotlin `withContext(Dispatchers.Default)` inside the handler). MY CODES lists only the selected hero's codes (`LocalClaims.forHero` / `ClaimCodeHistory.forHero`).
- `Hello` carries `hero_id`, `code_hash`, `bot_mode`; `PhaseChange` carries `run_id`; `ArenaHello` carries `hero_id`, `bot_mode`. Those event-stats fields were appended without a protocol bump. `PhaseChange.special_run` ("ditto_office" for the hidden run) came with protocol 7, together with Adam Fish's ids and `WING_OFFICE_CUBES`. Any run or match with a bot is saved but never ranked.
- Big Peer sync is not done (SF-011). Details: `docs/guide/10-records-leaderboard-claims.md`.

## PvP Tournament registration (phase 2; no stream message)

- Two synced collections, no proto change for registration and the bracket (balance version 7; the protocol is 11 since phase 5's watching fields (10 since phase 4's match messages), see "Tournament match streams" below): `tournaments` (`_id {eventId: "dev", tournamentId}`, the host is the only writer) and `tournamentEntries` (`_id {tournamentId, playerId}`, each phone writes its own). Shapes, readers and write forms: `TourneyDocs` in `shared/.../tournament/` with Swift write twins `Tourney.*` in RRFormat, same JSON vectors. Guide 03 has every field, who writes it and why it is a register or a map.
- `removed` is a MAP written **only** by the removal document `{_id, removed: {playerId: ms}, updatedAt}`. The full registration document (OPEN, and a relaunch that re-adopts) leaves `removed` out, so a rewrite can never un-remove a player. Never write `removed: {}`.
- A withdrawal is `withdrawn: true`, never a DELETE. Every write is `INSERT INTO <collection> DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE` through `TournamentSync.write` (3 tries, 1 s then 2 s back-off).
- Subscriptions and observers are the same two queries on every device, each with `since` = launch − 24 h fixed for the process, and a local `EVICT` of older documents at launch (`Tourney.Queries` ↔ `TourneyQueries`, same tests). The cutoff has to be in the subscription, or an EVICT is undone at once by a peer that still holds the document (SF-024).
- Every decision and every line of text is the shared `Registration`; Apple reaches it only through `TourneyHostRules` / `TourneyPhoneRules` adapters (`SharedTourneyHostRules` / `SharedTourneyPhoneRules` in the app targets: parse each synced version once, log skipped documents with `TourneyDocs.idForLog`, translate). No Swift twin of a rule.
- The host's `tournament.hostName` is `Host #<device code>`, never the device's own name (every phone shows it). The host never re-adopts a registration older than 24 h, and cancels (never re-adopts) one opened by another build (`rules` / `protocol` differ: `Tourney.resume` → `.cancel(.otherVersion)`); the Raid seats are paused from launch until the saved one is resolved; no second registration opens while the saved one is unresolved (`Tourney.LaunchGate`, `TournamentHost.launchState`); with no registration open, going back to RAID never needs the Raid table to be idle; while a registration is open or the saved one is unresolved, no switch is allowed (CANCEL first).
- In PVP TOURNAMENT mode `TableHost.seatsPaused` refuses new Raid seats with `JoinRefused {JOIN_REFUSAL_TOURNAMENT}` (a new enum value, not a new message; older phones read it as RAID_IN_PROGRESS) and new host bots too (`HostBots.add`; + ADD BOT greyed with a line), OPEN REGISTRATION is refused while the Raid table is in use, and a full registration write (OPEN or a relaunch's rewrite) that lands after or during a CANCEL is followed by `cancelled` again (`Tourney.cancelAgain`). The seat decision is `HelloSeat.decide` (RRFormat, tested; fixture `JoinRefused_Tournament`). The launch's seat pause (a saved registration resolving) refuses with `JOIN_REFUSAL_STARTING` instead (fixture `JoinRefused_Starting`; host screens show `TableHost.pauseLine`). Bot mode leaves a host that refused for a tournament alone for 60 s and "nearest" joins another table; "nearest" keeps its 6 s cadence and skips held hosts (a new Raid table is joined at once); a join-code bot waits only when every table it could join is held (`TableChoice.botJoinDue` / `tournamentHeld`, per host, both phones, fix6; a join code's tables count only with their host in presence, `codeBotHosts`, fix6b). A saved registration whose launch cancel fails 3 times is handed to the operator (`LaunchGate.handOver`: PVP TOURNAMENT, board, CANCEL). A phone's entry writes per tournament run in order (`Tourney.WriteChain` / android/net `WriteChain`): every write is a full upsert retried up to 3 times, so they must never overtake each other.
- A phone's entry follows its hero and keeps `registeredAt` and the team code; a DEMOTED entry rewrites itself with no code (`codesToClear`, both twins); every write passes the documents it sees so the shared rule clamps its times; CREATE sets `teamCreator`; pending writes (`PendingEntries`) are the base for the next write and block REGISTER / WITHDRAW while in flight. `TournamentClient` Swift and Kotlin are twins: change both together.
- Test the sync only on an isolated mesh (guide 02, "A registration run"). Ditto logs to check: `tourney: <collection> N document(s)` (no ` [on main]`), one `tourney: evicted …` per collection per launch, no `subscription failed` / `observer update failed`.

## PvP Tournament bracket (phase 3; no stream message)

- The frozen bracket lives in the same `tournaments` document, with `status: running`: MAPs `entrants` (`{heroId, name, heroClass, portraitId, deviceCode, bot}`, no `peerKey`), `teams` (**2v2 only**; a 1v1 team is its player and the reader derives it) and `matches` (`r1m0` …), plus `startedAt`; the final's result adds `champion` and `status: done`. They are keyed MAPs, never arrays (one LWW register; SF-026 cited). Null match fields are left out of the START write; a result writes every field of a changed match, nil as null. `how` is `played` / `forfeit` / `test` (phase 3 writes only `test`).
- Swift writes only (`Tourney.Start`, `startDocument`, `resultDocument`, `hostDocument`, same JSON vectors as Kotlin); every device reads through Kotlin `TourneyDocs`. `v` stays 1, balance 7. Phase 4 also writes `called` / `live` / `done` (`how: "played"`) through the same `resultDocument`, and a host relaunch rewrites a `live` match to `called` (`Tourney.adoptRunningWrites`).
- START document sizes (32 ASCII names): 9405 B 1v1, 11307 B 2v2. 12 KiB is a soft target; 12-letter names in 3-byte scripts put a full 2v2 near 12.6 KB.
- CANCEL works on a running tournament and wins over an in-flight START or final-result write (`Tourney.cancelAgain`, `rewriteLanded`). A host relaunch with a running tournament: older than 24 h is forgotten first, then another build's is cancelled, a Raid table in use holds it, else it shows the RESUME card (phase 6: `offerResume`; nothing is written until RESUME, which writes `adoptRunningWrites`, and the engine stays parked, so a `TourneyHello` gets `NONE`). The 20 s timeout and every 5 s background retry decide again on a fresh read (`Tourney.afterWait`, final review #2): a running document read now shows the RESUME card; one last known running (UserDefaults `tourneyOpenRunning`) but unread is held (`.held(.runningUnread)`), never cancelled; a done one is forgotten; only a registration is cancelled, as in phase 2.
- No phone writes its entry once it sees `running` (`TourneyPick.writable` / `Tourney.Pick.writable`, change both twins together); a done tournament no longer keeps a phone's selection (`selected(…, done)`, required in both twins). The lobby lists running / done tournaments and keeps only a host's newest document (any status) unless this phone has a live entry in an older registration.
- Smoke-test START and the ladder only on an iPad simulator host (never the Mac host) or the physical lab by launch switches (guide 02 "A bracket run").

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
8. A breaking change (old phones would misread it) bumps the protocol version in **both** StreamHubs: Swift `StreamHub.protocolVersion`, Kotlin `PROTOCOL_VERSION` (9 today: 9 is the Arena's agreed start, `ArenaStart`, plus `protocol` in each `arenaMatches` players entry; 8 is the Arena's result protocol, `ArenaCast.hlc`, ArenaKo as each hero's end and `Pong.responder_time_ms`; 3 was the challenge engine's State / MonsterState / PhaseChange / Hurt fields and `Targeted`; 4 the castle monsters 341–349, ability 706 and `Wing` 5–8; 5 the room results, `RoomResults` (41, host to phones) and `ContinueRoom` (18, phone to host); 6 Normal's jungle: monsters 351–361, ability 707 and `Wing` 9–12; 7 Ditto Office: Adam Fish 362, abilities 708–711 (a new heal kind), `Wing` 13 `WING_OFFICE_CUBES` and `PhaseChange.special_run`). Appending a field old phones can ignore is not breaking (e.g. `PhaseChange.difficulty_set_by_host`, field 11: no bump). Protocol 9 means builds from before the agreed start can neither share a table nor an Arena match with new ones (a protocol-9 Arena phone says "Update Rune Raid on both phones to play"). Every device at a table then needs the new build.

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
   - Is `protocol_version` 9 (`StreamHub.protocolVersion` / `PROTOCOL_VERSION`)? An older build is ignored (`ignoring Hello with protocol N` in the host log).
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

## Tournament match streams (phase 4, protocol 10; watching in 11)

- Messages **50–58** in `messages.proto`: `TourneyHello` (both topics, phone first), `TourneyWelcome` (ctrl, `FIGHTER` seat or `NONE`), `TourneyMatch` (ctrl: `CALLED` / `COUNTDOWN` / `LIVE` / `FINISHED` / `REPLAY`, relative `ms_left`), `TourneyReady` (ctrl), `TourneyCast` (ctrl), `TourneyAim` (live), `TourneyCastResult` (ctrl, `TourneyCastStatus` = shared `CastStatus` 1-5 plus `NOT_LIVE`), `TourneyHit` (ctrl), `TourneyState` (live, per phone, hand and power only in your own copy). Fixtures regenerated; `StreamHub.protocolVersion` / `PROTOCOL_VERSION` are **10** on both platforms.
- **The host owns the match.** `TournamentMatchHost` (RRNet, Apple host) uses **`TableHost`'s hub** (a second `bind()` throws); `TableHost.handle` returns early for bodies 50-58 (`TourneyBodies.isTourney`) to `tourneyInbox`, so they are never seated, refused or answered as Raid messages. Every decision is the pure `TourneyMatchCore` in **RRFormat**, which now **depends on RRProto** (no Ditto). **RRNet has no test target** (the unsigned Ditto framework can't load under `swift test`), so keep testable logic in RRFormat.
- A phone only **connects** (never binds), says `TourneyHello` on every new stream, gets the same slot back on reconnect (the player id keeps the seat), and the host is strict: casts are accepted only from the seat's own peer, once per `cast_id` (last 64), only while live. The decisions are `TourneyMatchClientCore` (RRFormat and android/net twins, same vectors) and `TourneyMatchGate` (`decide`: none / start / keep / stop; `shownAfter`); the `TourneyMatchClient` shells hold the hub, a 100 ms ticker and the duel model (`DuelModel` Swift, `DuelSource` Android, shared with the Arena's `ArenaClient`).
- A phone connects only while the tournament screen is open and my running tournament's `ladder.up` names a match; a stale 250 ms peer snapshot must not drop a ready fighter (`link(ctrlOpen:)`); 10 s of host silence in a duel falls back to the connecting line (only tournament messages for my match restart that clock, never a Raid broadcast); CALLED during a countdown or duel (a relaunched host) goes back to ready and a NONE welcome then to connecting; the host sends REPLAY and FINISHED at once and retries the write; the back gesture is blocked in a countdown or live duel (`MainMenu.canGoBack` `inTourneyDuel`). Follow `data-streams` (load it first): one stream per (host, topic), connect only on phones, hello first.
- Switches: host `RR_TOURNEY_PLAY=auto` (after `RR_TOURNEY_ADVANCE`, before `RR_TOURNEY=cancel`); player `RR_AUTOPLAY=1` / `--ez autoPlay true` with `RR_TOURNEY` / `--es tourney` auto-casts the match. Guides 03 and 04 hold the flow and the table.

### Staff actions and RESUME (phase 6, protocol stays 11)

- No new message: a forfeit is `TOURNEY_END_FORFEIT` on the wire and `how: "forfeit"` in the document; a correction is a document change only.
- FORFEIT, RESTART MATCH and CHANGE RESULT go through one staff job in `TourneyMatchCore` (one at a time; staff always win): stop the engine, bump the generation, wait with no limit for writes still out and for the echoes of the job's own match and fed match, compute the change from the document, write it until it lands (1 s, 2 s, 4 s, then every 5 s; "Still saving" after 15 s), then tell the phones (FINISHED only after the write). CANCEL is the escape (`forgetWrites()` only once the tournament is gone here); in the done view NEW TOURNAMENT frees a stuck save after 15 s. A stale FORFEIT or RESTART question is refused (`TourneyStaffTarget`).
- RESUME: `Tourney.ResumeDecision.offerResume`, `Tourney.ResumeOffer`, stage `.resumeOffered`. Phones read every result from the document too (`documentResult`, `TourneyResultMemory`, `PhoneLadder.correctionLine`); Swift and Kotlin twins share the vectors.
- Host switches: `RR_TOURNEY=resume` (implied by `RR_TOURNEY_ADVANCE`, `_PLAY=auto`, `_FORFEIT`, `_RESTART`, `_CORRECT`; cancel wins), `RR_TOURNEY_NOSHOW` (5–600), `RR_TOURNEY_FORFEIT=auto`, `RR_TOURNEY_RESTART=<s>` (1–600), `RR_TOURNEY_CORRECT=<matchId>:a|b|again`, `RR_TOURNEY_SLOW_WRITES` (0–30000). Guide 03 ("Staff actions and RESUME") and 09 ("PvP Tournament, phase 6", with the known limits) hold the details.

### Watching (phase 5, protocol 11)

- No new message: `TourneyHello.watch = 7`, `TourneyRole.SPECTATOR = 2`, `TourneyWelcome.full = 4`. A phone says hello with `watch: true` on `rr_ctrl` (the `rr_live` copy is ignored); the host answers `SPECTATOR` (with `match_id`, "" if none) or `NONE` + `full`. A spectator gets `TourneyMatch`, `TourneyHit` and `TourneyState` at 5 Hz with no hand and no power; its cast and aim are ignored (logged).
- Who may watch: `Match.canWatch` (frozen human entrant, not a fighter in the called or live match, 1v1). The cap: `TourneyMatchCore.defaultWatchCap = 4` (iPad measurement: Bluetooth only 0, LAN 4; `docs/tournament-fanout.md`; while the host is on Bluetooth only (the table switched with `TableHost.tableTransports`, or the host's own radios: System Configuration's NETWORK, `RR_TRANSPORTS=ble`) the cap in force is 0 by itself unless `RR_TOURNEY_WATCH_CAP` was given at launch (`TourneyMatchCore.effectiveWatchCap`, logged), because on Bluetooth alone even the fighters failed once the other entrants' phones were on the mesh; staff set nothing, the switch stays as an override), host `RR_TOURNEY_WATCH_CAP=<n>` (0–40; **0 answers "full", it is not off**). A full phone retries every `watchRetryMs` = 15 s; a closed `rr_ctrl` frees the place at the next step, but a peer counts as open for `snapshotGraceMs` = 3 s after each welcome (the hub's 250 ms peer snapshot lags a new stream; fighters' readiness too); a watching phone with no duel on says hello again after 15 s of host silence (`watchIdleHelloMs`); a fighter whose FINISHED hasn't come shows the `played` document's result (`Match.winnerSlot` → `documentResult`); a watcher whose own match is called becomes a fighter on the same hub and never counts against the cap.
- Phone: watch mode in `TourneyMatchClientCore` (Swift and Kotlin twins, same vectors) on the same hub (a CALLED of the next match during a result's 4 s is held until it ends; COUNTDOWN / LIVE preempt), `TourneyWatchGate` (`cancelled` ends watching at once, `done` keeps a result or live feed), `DuelModel.spectating` / `DuelUi.spectating`; Back stops watching and is never blocked while watching. Host: `TourneyMatchCore` spectators and `feed`, booth view `HostDuelView`. YOU'RE UP vibrates and plays a sound once per match id (`Tourney.CallAlert` / `TourneyCallAlert`), only while the Tournament screen is open.
- Switches: host `RR_TOURNEY_WATCH_CAP=<n>`, player `RR_TOURNEY_WATCH=1` / `--ez tourneyWatch true`. Guide 03 ("Watching the tournament match") and 04 hold the details.
