# Networking: how it works today

This is how Rune Raid uses Ditto right now, read from the code. The design and plan docs (`docs/02-technical-architecture.md`, `docs/07-prototype-plan.md`) say what was planned. This page says what was built. Messages are in [04-messages.md](04-messages.md).

## Files

| Job | Apple (`apple/Packages/RRNet/Sources/RRNet/`) | Android (`android/net/src/main/kotlin/com/ditto/runeraid/net/`) |
| --- | --- | --- |
| Open Ditto, presence metadata, transports | `DittoBootstrap.swift`, `DittoSettings.swift` | `DittoService.kt` (settings built in `android/app/.../RuneRaidApp.kt`) |
| Data Streams wrapper | `StreamHub.swift` | `StreamHub.kt` |
| Raid host | `TableHost.swift` | none (Android has no host app) |
| Raid player | `TableClient.swift` | `TableClient.kt` |
| Arena (1v1, no host) | `ArenaClient.swift` | `ArenaClient.kt` |
| Transport modes | `Transports.swift` (`TransportMode`, `TransportSet`, `TransportDefaults`) | `TransportMode.kt` (`TransportMode`, `TransportSet`) |
| Event stats (`runs`, `arenaResults`, `claims`) | `StatsSync.swift` | `StatsSync.kt` |
| RTT CSV | `RttLog.swift` | `RttLog.kt` |
| Metadata, device code, heroes | `Characters.swift` (`PlayerMetadata`, `PresencePlace`, `DeviceCode`, `CharacterRoster`) | `Characters.kt` (`PlayerMetadata`, `PlayerMetadata.Place`, `CharacterRoster`); device code is in `DittoService.deviceCode` |

The host app is Apple only (`apple/RuneRaidHost/RuneRaidHostApp.swift`). Players run on Apple (`apple/RuneRaidPlayer/RuneRaidPlayerApp.swift`) and Android (`android/app/.../RuneRaidApp.kt`, `MainActivity.kt`).

## Ditto setup

One Ditto instance per app: `DittoBootstrap` (Swift) and `DittoService` (Kotlin) own it.

| Step | Swift (`DittoBootstrap.open`) | Kotlin (`DittoService.open`) |
| --- | --- | --- |
| Credentials | `DittoSettings.fromInfoPlist()` reads `DittoDatabaseID`, `DittoConnectURL`, `DittoDevelopmentToken`, `DittoOfflineLicense` from Info.plist. They come from `apple/Config/Secrets.xcconfig` (git-ignored, copy of `Secrets.xcconfig.example`), included by `apple/Config/Shared.xcconfig`. | `BuildConfig.DITTO_*` fields, filled by `android/app/build.gradle.kts` from `ditto.properties` at the repo root (git-ignored, copy of `ditto.properties.example`) or env vars of the same names. |
| Mode choice | Server if `RR_USE_SERVER=1` (environment) **or** the offline license is empty. Otherwise small peers. | Server if `dittoUseServer=true` (`BuildConfig.DITTO_USE_SERVER`) **or** the offline license is empty. Otherwise small peers. |
| Config | `DittoConfig(databaseID:, connect: .server(url:)` or `.smallPeersOnly()`, `systemParameters: ["ngn_data_streams_enabled": .bool(true)])`; open with `Ditto.open(config:)` | `DittoConfig(databaseId, Connect.Server(url)` or `Connect.SmallPeersOnly()`, `persistenceDirectory = filesDir/ditto`, `systemParameters = mapOf("ngn_data_streams_enabled" to true))`; open with `DittoFactory.create(config)` |
| Auth | Server: `auth?.expirationHandler` logs in with the development token. Small peers: `setOfflineOnlyLicenseToken`. | Same. |
| Presence metadata | `applyPlayerMetadata()` before sync starts | `applyPlayerMetadata()` before sync starts |
| Start sync | `startSyncOnLargeStack`: `sync.start()` on a `Thread` with a 64 MB stack | `ditto.sync.start()` directly |

Notes:

- **Small peers is the default because of SF-011.** Data Streams fail in server mode (no NGN X.509 identity: `MissingIdentity`, `Rejected(PeerNotFound|HandshakeFailed)`). The workaround is marked `SKILL-FINDING SF-011` in `DittoSettings.swift`, `RuneRaidApp.kt` and `android/app/build.gradle.kts`. Every device at a table must use the same mode.
- If no offline license is set, both platforms fall back to server mode. Data Streams then won't connect.
- **Data Streams opt-in:** only the system parameter `ngn_data_streams_enabled = true`. `ngn_sync_enabled` stays at its default. The Kotlin comment marks SF-003 (the skill sample uses old parameter names).
- The preview API needs `@_spi(PreviewDataStreams) import DittoSwift` (Swift) and `@file:OptIn(com.ditto.kotlin.PreviewDataStreams::class)` (Kotlin). Both bootstraps touch `ditto.dataStreams` at start, so a missing opt-in fails the build.
- Credential errors are reported in `DittoStatus.error` (both platforms). On Swift, `DittoBootstrapError.invalidConnectURL` catches `https://` written in xcconfig (where `//` starts a comment; write `https:/$()/host`).
- `NSBonjourServices` lists `_http-alt._tcp.` and `_http-alt._udp.` (SF-010, `apple/RuneRaid*/Info.plist`).

### TCP test switches (emulator)

The Android emulator can't discover peers over mDNS.

- Apple: `RR_TCP_LISTEN=4040` makes `DittoBootstrap.open` turn on `config.listen.tcp` on `0.0.0.0:<port>`.
- Android: `--es tcpConnect 10.0.2.2:4040` calls `DittoService.connectTcp`, which runs `ALTER SYSTEM SET TRANSPORTS_DISCOVERED_PEERS = [{'address': 'tcp://…', 'type': 'force'}]`. The address is checked against a regex first because it goes into a DQL literal.

Neither is used in normal runs.

## Presence and peer metadata

Each device puts a small map in Ditto presence peer metadata (`presence.setPeerMetadata`). Other devices read it from the presence graph. The keys are the same on both platforms.

| Who | Map | Set by |
| --- | --- | --- |
| Player with a hero | `{name, class, portrait, code, at}` | `DittoBootstrap.setPlayer` / `DittoService.setPlayer`, called from `CharacterRoster.onSelect` (wired in `RuneRaidPlayerApp.swift` and `RuneRaidApp.kt`) |
| Player with no hero yet | `{code, at}` | same `applyPlayerMetadata` |
| Host | `{role: "host", code, table}` (`table` = join code) | `DittoBootstrap.setHost(table:)`, called in `RuneRaidHostApp.swift` before `start()` |

- `code` is the device code: 4 random characters from `ABCDEFGHJKMNPQRSTUVWXYZ23456789`, made once per install. Swift `DeviceCode.current` (UserDefaults `deviceCode`), Kotlin `DittoService.deviceCode` (SharedPreferences `runeraid` / `deviceCode`).
- `at` is one of `menu | lobby | raid | arena` (Swift `PresencePlace`, Kotlin `PlayerMetadata.Place`). The player screen works it out and calls `setPlace`: Swift `PlayerView` (`.onChange(of: presencePlace)`), Android `MainActivity` (`LaunchedEffect(place)`). Android rules: `arena` if the Arena phase isn't lobby; `raid` if connected and a room has started; `lobby` if connected; otherwise `menu`. `setPlace` republishes only when the value changes. On a host, Swift `setPlace` doesn't republish.
- The hero is announced before sync starts (`roster.announce()` runs before `start()`), so the first handshake carries the name.
- Changes reach connected peers live (SF-012), so a rename or a lobby exit shows up at once.
- `StreamHub.updatePresence` uses `PlayerMetadata.name(...)` to show the hero name, falling back to the device name. `TableHost` copies that name into `HeroState.name`, so phones learn teammates' names from the host.

## StreamHub

`StreamHub` is the only code that calls the Data Streams API. The Swift and Kotlin classes do the same thing. **If you change one, change the other.**

### Topics

| Topic | Enum | Reliability | Carries |
| --- | --- | --- | --- |
| `rr_ctrl` | `StreamTopic.ctrl` / `CTRL` | reliable | Hello, Welcome, Cast, results, Ping/Pong, everything event-like |
| `rr_live` | `StreamTopic.live` / `LIVE` | unreliable | State, Aim, ArenaState, ArenaAim, Ping/Pong (liveness only) |

Roles are `HubRole.host | player | arena`. The role names the RTT log file and the log prefix.

### Streams

- There is one `DittoStream` per (peer, topic), stored in `streams[Key(peer, topic)]`. `register` replaces and closes an older stream for the same key, resets `lastSeq` for it (a restarted app starts at seq 1), and reads `maxSendSize` (default 1024).
- **Accept side** (`bind()`): `bindTopic` for both topics. The handler opens the candidate inside the callback, registers the stream, and watches it close. Bind throws if a topic is already bound in this process.
- **Connect side** (`connect(to:)`): one loop per topic (`connectLoop`). Each loop calls `dataStreams.connect(peerKey, topic, reliability, timeoutMs: 4000)`, registers the stream, sends `helloProvider(topic)` if one is set, waits for the close, then tries again. Backoff starts at 250 ms, doubles up to 4 s, and adds up to 25 % random jitter. It resets to 250 ms after a good connect. `connect` to a new peer cancels the old loops and closes streams to other peers. `disconnect()` cancels the loops and closes every stream.
- **Receive:** the stream callback only copies the bytes into a queue (Swift `AsyncStream` buffering the newest 1024; Kotlin `Channel(1024, DROP_OLDEST)`). A separate task decodes `Envelope`.
- **Dedupe:** per (peer, topic), a message is dropped unless `seq − lastSeq`, as an unsigned 32-bit number, is between 1 and 2³¹−1. This handles wraparound and applies to both topics.
- **Send:** `send(envelope, to:, on:)` stamps the next seq for that (peer, topic), encodes it, refuses anything larger than `maxSendSize`, and calls `sendAndForget`. It returns false when there's no open stream. `broadcast` sends to every peer with an open stream on that topic.
- **Ping/Pong:** `everySecond()` sends `Ping{client_time_ms}` on **every open stream** (`rr_ctrl` and `rr_live`) to every connected peer, in both directions. The receiver answers with `Pong` on the same topic (echoing the time). Only a `Pong` on `rr_ctrl` is turned into an RTT sample (`nowMs32() − client_time_ms`; graph and CSV); the `rr_live` pair is there for liveness. `nowMs32` is monotonic milliseconds truncated to 32 bits (`DispatchTime` / `SystemClock.elapsedRealtime`). Ping and Pong never reach the app. An older build answers a `rr_live` Ping on `rr_ctrl`, which is harmless (no protocol bump).
- **Silence** (`StreamLiveness`: Swift in `RRFormat`, Kotlin in `android/net`, unit tested by `StreamLivenessTests` / `StreamLivenessTest`):
  - **Peer rule, 3 s** (`silenceLimit` / `SILENCE_LIMIT_MS`): a peer with open streams that has sent nothing on **any** topic for more than 3 s has all its streams closed (`<peer> silent for 3 s, closing its streams`).
  - **Stream rules, 5 s** (`streamSilenceLimit` / `STREAM_SILENCE_LIMIT_MS`), on either topic, while the peer still talks on the other one; the stream is closed alone (`<topic> from <peer> silent for 5 s while the peer is still up, closing it`):
    - *pinging:* once a peer has pinged on a topic (remembered per peer and topic, across reopens), a stream on that topic that gets nothing for 5 s, counted from its last message or its opening;
    - *accepted:* a stream this side accepted that hears nothing at all (not even the Hello every build sends first on each stream it connects) for 5 s.
  - Never closed alone: a stream this side connected that hears nothing (an older host sends nothing on `rr_live` in the lobby), or an accepted stream that got its Hello from a peer that never pings (an older build).
  - On a player, the connect loops then reconnect.
  - Why per stream: Ditto refuses a new stream on a (peer, topic) that still has one open, with `Rejected(ConnectionRejected)`, before the bind callback runs (SF-016). Two ways a phone's `rr_live` goes away while the host's end stays open are shown on hardware: (a) a reconnect whose handshake timed out on the phone (`Rejected(HandshakeTimedOut)`) after the host had already opened it; the reliable topic's orphan ends `closedByRemote`, the unreliable one stays open (SF-017); (b) the phone's end disappearing without the host hearing (what does that in the field is unknown; reproduced with `RR_DROP_LIVE=…:abandon`). Either way the host's end stayed open (rr_ctrl Pings kept the peer "alive") and every reconnect was refused for the rest of the run: stale monsters and a bot that couldn't act. Now the host closes its end after 5 s and the phone's next retry (≤ 4 s backoff) gets in.
  - Why 5 s: in a Bluetooth-only Normal raid (iPad + Pixel 10a, 2026-11-20) the longest gap between two messages on any stream was 1.1 s (the 1 s Ping sets it; p95 ≈ 1.0 s) and nothing was closed; 5 s allows 4 lost Pings in a row. The 5 s `stats` line shows the measure: `max gap ms ctrl <n> live <n>`.
  - Needs the new build on the **host** for the field case: an older host never closes a stale `rr_live` end.
- **Log lines** (Apple `[RuneRaid] hub(<role>): …`, Android `adb logcat -s RuneRaid`): every accept (`accept rr_live from X: candidate` before open, `…: opened[, closed the older one]`), every connect attempt (`connect rr_live to X: attempt n`, `connected … (attempt n)`, `connect … failed (retry in … ms): <error>`), every close with its cause (`closing rr_live with X: <why>` for closes the hub starts; `rr_live from X closed: closedByRemote|closedByLocal` when a stream ends), and each 5 s `stats` line lists the peer's open streams (`streams rr_ctrl+rr_live`) and the longest gap between messages per stream in those 5 s (`max gap ms ctrl 820 live 194`).
- **Close order** (`close()`): cancel the connect tasks, then close the streams, then close the acceptors.
- Every 5 s it prints one `stats` line per peer (last RTT, median, recv/s per topic, transports).

### HubState (published 4 times a second)

| Field | Meaning |
| --- | --- |
| `peers: [HubPeer]` | peers with an open stream or seen in the last 30 s |
| `mesh: [MeshLink]` | every presence connection (`a`, `b`, `type`), by name |
| `localName` | this device's name |
| `events` | last 12 log lines (`HH:mm:ss text`) |
| `rttLogPath` | CSV path, or `(not writable)` |

| `HubPeer` field | Meaning |
| --- | --- |
| `peerKey`, `deviceName` | the key, and the hero name from metadata or else the device name |
| `openTopics` | topics with an open stream right now |
| `rttMs`, `rttMedianMs` | last RTT, and the median of the last 20 |
| `rttHistory` | last 60 RTTs (one a second), oldest first |
| `transports` | direct presence connection types to this peer; empty means routed through another peer |
| `receivedPerSec` | messages per second, per topic |
| `secondsSinceSeen` | Swift only; Kotlin `HubPeer` has no such field |

Swift `HubState` is an `@Observable @MainActor` class. Kotlin `HubState` is a data class in a `StateFlow`.

## The `tables` document

The host writes it at launch, after NEW CODE and when its event label changes (in the lobby) in `TableHost.publishTable` with `INSERT INTO tables DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE`:

| Field | Value |
| --- | --- |
| `_id` | `{eventId: "dev", tableNo}`. `tableNo` is random 1–9999, saved per install (UserDefaults `tableNo`). |
| `hostPeerKey` | the host's presence peer key |
| `joinCode` | 4 letters from `ACDEFHJKMNPRTUVWXY` (`TableHost.makeJoinCode`), new every launch unless `RR_HOST_CODE` is set |
| `status` | `"open"` (nothing sets another value) |
| `eventName` | System Configuration's event name, `""` when event mode is off or blank (a label only) |
| `tableLabel` | System Configuration's table label ("Table 4"), `""` when off or blank |
| `updatedAt` | ISO-8601 string, set at each write |

- The host is the only writer, so every field is a plain register. The event id is fixed: `TableHost.eventID` / `TableClient.EVENT_ID` = `"dev"`.
- **Players** subscribe to the whole event: `SELECT * FROM tables WHERE _id.eventId = :eventId` (`TableClient.attach`).
- `join()` registers a local store observer: `… AND joinCode = :code AND status = 'open'`. `TableChoice.pick` (RRFormat / `android/net`, unit tested) chooses among the documents with a non-empty `hostPeerKey`:
  The phone's `rr_ctrl` to its current host decides, not presence and not the phase. Presence drops a quit host many seconds late, and `connected` only clears on `found`/`leave`:
  - **`rr_ctrl` open:** keep the current host and never switch, even with no document for this code (the host pressed NEW CODE). A blip that doesn't close the stream moves nobody.
  - **`rr_ctrl` closed:** keep the current host for 10 s from the close (`TableChoice.HOLD_MS`; a flap, a quick restart). After that, presence alone doesn't keep it: another host in presence with the code wins (newest document). With no other host in presence it is kept, and the hub keeps reconnecting (a host restart). The hub closes a silent host's streams after 3 s, so a seated phone moves about 13 s after its host quits.
  - **Never connected (joining):** a current host in presence is kept; else a host in presence, newest `updatedAt` first; else the current host if it still has a document; else the newest.

  The clients time the window from the moment their `rr_ctrl` is seen closed (`ctrlTrack`, reset on a host change). Swift uses `CLOCK_MONOTONIC`, which keeps counting in sleep like Android's `elapsedRealtime`.

  `applyChoice` sets the chosen document's event name and label, then `found(host:)` runs `hub.connect(to: host)` and starts the aim loop. The watchdog makes the same choice again every second (`repickTable`), so a phone aimed at a gone host moves once the live one appears in presence. Kotlin runs both callers under one lock (`choiceLock`); Swift runs them on the main actor.

  Why it matters: a host's document stays `open` after the host app stops, and each host device keeps its own document. A code can therefore name a host that is gone: another device that once used the code, or the table a saved bot code points at. A connect to such a host fails with `Rejected(InvalidTarget)` for good (Ditto: "Failed to find next hop … NoRoute", SF-019).

  Each choice is logged once: `table LABX: 2 open document(s); pkAocCgkMD0MQadx0 not in presence, updated …; → iPad [pkAocCgkMCTbI49Lg] in presence, updated …`.

  The observer stays registered while the phone is at the table, so the chosen document's `eventName` / `tableLabel` follow into `TableClient.hostEvent` (lobby: "Table 4 · DevCon"); `leave()` clears it.
- **Event labels, not partitions** (System Configuration; data-modeling skill: two plain registers on a single-writer document, no schema change for old phones, which ignore the fields). Discovery stays `_id.eventId = "dev"`, so a typo in an event name can't split the mesh. The host shares a label change only in the lobby (`TableHost.sharedEvent`); a run keeps the label it started with (`runEvent`, for project 2's records).
- The host also subscribes to `arenaMatches` for the event (see Arena) so it can relay those documents.

## Raid connection lifecycle

```mermaid
sequenceDiagram
    participant P as Player (TableClient + StreamHub)
    participant D as Ditto sync
    participant H as Host (TableHost + StreamHub)
    H->>H: bind() rr_ctrl + rr_live
    H->>D: INSERT tables {_id, hostPeerKey, joinCode, status:"open"}
    P->>D: registerSubscription tables WHERE _id.eventId = "dev"
    P->>P: join(): observer WHERE joinCode = code AND status = 'open'
    D-->>P: tables document arrives
    P->>P: found(host) → hub.connect(host)
    par one loop per topic
        P->>H: dataStreams.connect rr_ctrl, then Hello
        P->>H: dataStreams.connect rr_live, then Hello
    end
    H->>H: Hello: slotFor(player), rules.addPlayer
    H->>P: Welcome {slot, player_count} (rr_ctrl only)
    H-->>P: SetTransports (if the table was switched)
    H-->>P: PhaseChange (if a room already started)
    loop every second, both ways
        P->>H: Ping (rr_ctrl and rr_live)
        H->>P: Pong (same topic)
    end
    P->>H: Aim (rr_live, ~15 Hz while dragging), Cast (rr_ctrl)
    H->>P: State (rr_live, 10 Hz, tailored), CastResult / Hurt / Healed / ... (rr_ctrl)
```

- **Hello** (`TableHost.handle`): `protocolVersion` must be `StreamHub.protocolVersion` (6). `playerID` is the hex of `Hello.player_id`, 16 random bytes saved per install (Swift UserDefaults `playerID`, Kotlin SharedPreferences `playerId`). An unknown class is ignored. A Hello on either topic seats or updates the player. Only a Hello on `rr_ctrl` sends `Welcome`, clears that player's cast-id dedupe list, and sends `SetTransports` / `PhaseChange` if needed. With `RR_AUTOSTART=1` it also starts the room.
- **Slots** (`slotFor`): the same player id keeps its slot. Otherwise the player gets the lowest free slot from 0 to 3. A fifth player gets no seat and no Welcome.
- **Re-Hello:** changing class or portrait on the phone sends Hello again on `rr_ctrl` (Swift `updateHello(resend:)`, Kotlin `resendHello`).
- **Phone phase** (`TableClient.Phase`): `idle → lookingUp(code) → connecting(host) → connected(slot)`. `connected` comes from `Welcome`.
- **Leave** (`TableClient.leave`): cancels the observer, calls `hub.disconnect()`, and clears the room state and `transportsSetByHost`.
- **Seat freed:** `TableHost.refreshConnected` runs at 10 Hz. Before the room starts, a player with no open `rr_ctrl` stream for 5 s loses the seat (`rules.removePlayer`). After the room starts, the seat is kept and `connected` goes false, so State stops going to that phone.
- **Reconnect:** a player that drops is closed by the host after 3 s of silence. The player's connect loops keep retrying. Its next Hello gets the same slot back. If only the phone's `rr_live` goes away (rr_ctrl still up), a new host closes its own `rr_live` end within 5 s (stream rules in Silence above) and the phone's live loop reconnects: measured from the drop to `connected rr_live`: 4.2–4.5 s with the earlier 3 s stream limit, 9.9 s with the final 5 s limit (5 s plus reconnect backoff). Test switch: `RR_DROP_LIVE=<s>:close|abandon|dup|orphan` / `--es dropLive <s>:…` (player hub, once per launch, `<s>` s after `rr_live` connects): `close` closes the phone's `rr_live`; `abandon` forgets it without closing (the host keeps its end); `dup` tries a second `rr_live` while the first is open (shows the SDK refusal); `orphan` closes it and gives the next 3 `rr_live` connects a 25 ms handshake timeout (the host opens, the phone times out: SF-017).
- **Cast dedupe:** the host keeps the last 64 `cast_id`s per player, because a reliable stream can still deliver a message twice. Phones start `nextCastID` at a random value so a restarted app doesn't reuse recent ids.

## Arena (1v1, no host)

### `arenaMatches` document

| Field | Written by | Value |
| --- | --- | --- |
| `_id` | creator | `{eventId: "dev", matchId}`. `matchId` is 4 letters (Swift `TableHost.makeJoinCode`; Kotlin the same alphabet inline). |
| `format` | creator | `"1v1"` |
| `status` | creator; either phone at the end | `lobby → live` (the creator, once it sees an opponent) `→ done` (each phone at finish), or `cancelled` (the creator leaves while waiting) |
| `seed` | creator | random 1–1,000,000; both phones pick the arena from it (`ArenaStage.forSeed`) |
| `rules` | creator | the rules version: `balance.json` `version` (6 today). Added 2026-11-23; a document without it comes from an older build |
| `createdAt` | creator | epoch ms |
| `players.<playerId>` | each phone, only its own key | `{name, portraitId, peerKey, heroClass, team: 0}` |
| `ends.<playerId>` | each phone, only its own key, once | how the match ended for its hero: `{dead, ms, counter, hp, at, seq}` (`dead` with the knockout's `Hlc` stamp `ms`/`counter`, or standing with `hp` per mille; `at` and `seq` are the end's place in the hero's log). The other phone reads it when the stream didn't bring the ArenaKo (guide 05, "The result and the kill order") |
| `results.<playerId>` | each phone, only its own key | `{placed: 1 or 2, kos, damage, weaknessHits, confirmed, verified, dispute}`; `confirmed: false` = "no result" (the other end never came), rewritten if it arrives; `verified`: the opponent's whole log arrived and was replayed; `dispute`: what in it the rules don't give (null = nothing) |

Every write is `INSERT INTO arenaMatches DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE` with only the fields that phone owns. `players`, `ends` and `results` are maps, so two phones that upsert different keys at the same time both survive the per-key merge. The FINDINGS "Verified correct" table records this check.

- Phones subscribe to `SELECT * FROM arenaMatches WHERE _id.eventId = :eventId`. The host subscribes to the same query (`TableHost.start`) because a relay forwards only documents it holds. FINDINGS records this check.
- **Lobby list:** an observer on `… AND status = 'lobby'` keeps matches with exactly one player who isn't me, created in the last 10 minutes. A match whose `rules` differs from this phone's balance version, or is missing, stays in the list but is not joinable (`ArenaRules.joinable` / Swift `ArenaLobbyRules.joinable`): greyed out with "needs update", and `join` (also the `--es arena join` / `RR_ARENA=join` auto-join, so bots) refuses it. Different balances would mean different card numbers: an unknown card wire id does 0 damage on the other phone. Raid and `PROTOCOL_VERSION` are unaffected.

### Who connects to whom

Each phone builds its own `StreamHub(role: arena)` once it sees an opponent (`found(opponent:)`), and **both call `bind()`**. `ArenaRules.iConnect(my, theirs)` (`shared/.../rules/Arena.kt`: `myPeerKey < theirPeerKey`) decides that the phone with the smaller peer key calls `connect` and sends `ArenaHello` first, on both topics. The other phone checks `match_id` and `protocol_version`. When the Hello arrives on `rr_ctrl`, it answers with its own `ArenaHello` on `rr_ctrl`. Each side starts the countdown when it gets an `ArenaHello` on `rr_ctrl`.

### Phases (`ArenaClient.Phase`)

| Phase | Entered when |
| --- | --- |
| `lobby` | start, or after `leave()` |
| `waiting(matchID)` | `create()` wrote the document |
| `connecting(matchID)` | `join()`, or the creator sees a second player |
| `countdown(until)` | `ArenaHello` on `rr_ctrl`. Length is `countdownMs` from balance (3 s). |
| `live` | countdown done. The hero is built from the shared `ArenaHero`, and a 66 ms loop sends `ArenaState` on 2 of every 3 ticks (about 10 Hz) and `ArenaAim` while dragging. |
| `finished(outcome)` | Both heroes' ends are known (`resolve`: a knockout or `matchMs` fixes a phone's own end; it then waits for the other's, by ArenaKo or the document's `ends.<playerId>`, up to 10 s before showing "no result"; guide 05 "The result and the kill order"). The phone writes its own `results` key and `status: "done"`. The streams stay up for `FINISH_LINGER_MS` (5 s, Swift `finishLingerMs`), then the loop stops and the hub closes; the result screen keeps the last state. |

The traffic is ArenaCast → the target applies it (`receiveHit`) → ArenaHit back. The KO'd phone sends `ArenaKo`. The target dedupes the last 64 `cast_id`s.

**Why the streams linger 5 s after the result, and no longer.** Each phone ends the match on its own clock: a time-out can come a few hundred ms apart (each started its countdown when its Hello arrived), and the other phone learns of a knockout only from this phone's ArenaHit, ArenaKo or ArenaState. So for a moment after my result the other phone may still be live and need my last ArenaState, the ArenaHit for a card already in flight, or my ArenaKo. Nothing after that uses the connection: the result screen, the `arenaResults` record and the prize code are local (the record takes the opponent's device code at `finish`), and there is no rematch. 5 s and not less: in a Pixel 10 vs Pixel 6 test the winner learned of the knockout 2.2 s after the loser's result (reliable `rr_ctrl` gaps up to ~0.9 s). Before 2026-11-23 the hub ran until "Back to the lobby" (`hub(arena): stats …` kept logging on the result screen).

Until the opponent's first `ArenaState`, their card shows their class's full PvP HP (balance `arenaHp`), so the countdown never shows a placeholder (`ArenaClient.found`; `ArenaRules.arenaHp` / Swift `ArenaClient.arenaHp`, both platforms, tested). One consequence, kept on purpose because it is fairer: an opponent who never sends an `ArenaState` now counts as full HP at the time-out, so the match is a draw (if you are at full HP too) where it used to be a win (their HP was 0).

When Ditto failed to start, the Arena has no connection: the lobby greys out CREATE and says why (`ArenaClient.online`, `ArenaOffline.line`), on both platforms.

## Event stats collections

Three more collections sync over the mesh next to `tables` and `arenaMatches`: `runs` (written by the host), `arenaResults` (written by each phone) and `claims` (written by a host, when it marks a prize code claimed). `StatsSync` starts on every device and registers `SELECT * FROM <collection>` for each, the same on every peer so any device can relay any record. The event is a label on the record, never a subscription filter. Finished-run and Arena writes use `ON ID CONFLICT DO UPDATE`; the host's early-leave partial run and `claims` use `DO NOTHING`. Only a hash of a claim code is ever written. Documents, ranking and screens: [10-records-leaderboard-claims.md](10-records-leaderboard-claims.md). Hello now carries `hero_id`, `code_hash` and `bot_mode`, and `PhaseChange` carries `run_id` (protocol stays 6; see [04-messages.md](04-messages.md)).

## Transports (demo control)

- `TransportMode` = `all | wifi | p2pWifi | bluetooth` (Kotlin `ALL | WIFI | P2P_WIFI | BLUETOOTH`), mapped to proto `TransportMode`. P2P Wi-Fi is AWDL on Apple and Wi-Fi Aware on Android, and the two don't talk to each other.
- `TransportSet {wifi, p2pWifi, bluetooth}` holds any mix. `TransportSet(mode)` / `TransportSet.of(mode)` turns a mode into a set. `.mode` gives the single mode a set equals, if there is one.
- **Applying:** read-modify-write `updateTransportConfig`, never a fresh config. Each radio is set to `startedWith && wanted`, where "started with" is what Ditto had at open (Swift `TransportDefaults`, Kotlin `defaultBluetooth/Lan/WifiAware`). Wi-Fi maps to LAN, P2P to AWDL or Wi-Fi Aware, Bluetooth to BLE. Unchanged radios keep their connections, and sync doesn't restart. `status.transportsAvailable` holds the started-with set, and the sheet greys out the rest.
- **Player radios** (System Configuration → NETWORK: `TransportToggles` in `NetworkSheet.swift`, `PlayerConfigSheet`; Compose `TransportToggles` / `SystemConfigContent` on Android): any mix, at least one radio on. Closing the screen (only if the radios changed) calls `TableClient.setLocalTransports(set)`, which saves the set and applies it. Swift saves JSON to UserDefaults `transports`. Kotlin saves a `"101"`-style string to SharedPreferences `transports`. The saved set is re-applied at every launch in the bootstrap (if it isn't All).
- **Test switch:** `RR_TRANSPORTS=ble|lan|p2p|all` (Apple, applied at open) or `--es transports …` (Android, applied after start). Neither is saved.
- **Table-wide switch (host):** `TableHost.setTableTransports(mode)` broadcasts `SetTransports` on `rr_ctrl`, then switches the host 0.4 s later, so the command goes out over the old links. Phones that join later get `SetTransports` after `Welcome`. A phone accepts it only from its `hostPeerKey` and applies the mode as-is. Mode `all` means all radios, not the player's saved set. It sets `transportsSetByHost = (mode != all)`.
- **Tour:** `TableHost.setTour(true)` (or `RR_TOUR=1`) cycles all four modes, 20 s each (`secondsPerMode`). Changing the host's own toggles in System Configuration stops the tour (`HostConfigSheet` in `SystemConfigView.swift`). The host UI no longer has a whole-table picker.
- **8 s safety net:** `TableClient.checkHostReachable` runs every second. If transports were set by the host and there's been no open `rr_ctrl` stream to the host for 8 s (`revertAfter` / `REVERT_AFTER_MS`), it re-applies the player's saved set.

## RTT logs

- Each `StreamHub` writes one CSV row per Pong: `wall_time_ms,role,local_device,peer_key,peer_device,rtt_ms,transports`. `transports` is the direct links joined by `+`, or `routed`.
- Apple: `<Documents>/latency/rtt-<role>-<device>-<ISO time>.csv` (`RttLog.swift`). Android: `<filesDir>/latency/rtt-<role>-<device>-<yyyy-MM-ddTHHmmss>.csv` (`RttLog.kt`). The path is shown as `HubState.rttLogPath`.
- `tools/latency/summarize.py <csv…> [--markdown]` groups rows by device, peer and transports and prints count, median, p95 and max. Its header explains how to pull files off devices (`adb shell run-as …`, `xcrun devicectl device copy from …`, the Mac container path). Results so far are in `docs/latency.md`.

## Swift ↔ Kotlin parity

- The two `StreamHub`s, `TableClient`s, `ArenaClient`s, `TransportMode`/`TransportSet` and `PlayerMetadata` are twins. Change both in the same commit.
- Known differences:
  - Swift `HubPeer.secondsSinceSeen` has no Kotlin twin.
  - Only Swift starts sync on a large stack.
  - Only Swift has `setHost`, because Android has no host.
  - The TCP switch is a listener on Apple and an outbound peer on Android.
  - The Swift `connectLoop` closes a stream that connects after cancellation; Kotlin doesn't check for that.
