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
| `rr_live` | `StreamTopic.live` / `LIVE` | unreliable | State, Aim, ArenaState, ArenaAim |

Roles are `HubRole.host | player | arena`. The role names the RTT log file and the log prefix.

### Streams

- There is one `DittoStream` per (peer, topic), stored in `streams[Key(peer, topic)]`. `register` replaces and closes an older stream for the same key, resets `lastSeq` for it (a restarted app starts at seq 1), and reads `maxSendSize` (default 1024).
- **Accept side** (`bind()`): `bindTopic` for both topics. The handler opens the candidate inside the callback, registers the stream, and watches it close. Bind throws if a topic is already bound in this process.
- **Connect side** (`connect(to:)`): one loop per topic (`connectLoop`). Each loop calls `dataStreams.connect(peerKey, topic, reliability, timeoutMs: 4000)`, registers the stream, sends `helloProvider(topic)` if one is set, waits for the close, then tries again. Backoff starts at 250 ms, doubles up to 4 s, and adds up to 25 % random jitter. It resets to 250 ms after a good connect. `connect` to a new peer cancels the old loops and closes streams to other peers. `disconnect()` cancels the loops and closes every stream.
- **Receive:** the stream callback only copies the bytes into a queue (Swift `AsyncStream` buffering the newest 1024; Kotlin `Channel(1024, DROP_OLDEST)`). A separate task decodes `Envelope`.
- **Dedupe:** per (peer, topic), a message is dropped unless `seq − lastSeq`, as an unsigned 32-bit number, is between 1 and 2³¹−1. This handles wraparound and applies to both topics.
- **Send:** `send(envelope, to:, on:)` stamps the next seq for that (peer, topic), encodes it, refuses anything larger than `maxSendSize`, and calls `sendAndForget`. It returns false when there's no open stream. `broadcast` sends to every peer with an open stream on that topic.
- **Ping/Pong:** `everySecond()` sends `Ping{client_time_ms}` on `rr_ctrl` to every connected peer, in both directions. The receiver answers with `Pong` (echoing the time), and the sender records `nowMs32() − client_time_ms`. `nowMs32` is monotonic milliseconds truncated to 32 bits (`DispatchTime` / `SystemClock.elapsedRealtime`). Ping and Pong never reach the app.
- **Silence:** any message from a peer updates `lastSeen`. A peer with open streams that is silent for more than 3 s (`silenceLimit` / `SILENCE_LIMIT_MS`) has all its streams closed. On a player, the connect loops then reconnect.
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

The host writes it once in `TableHost.publishTable` with `INSERT INTO tables DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE`:

| Field | Value |
| --- | --- |
| `_id` | `{eventId: "dev", tableNo}`. `tableNo` is random 1–9999, saved per install (UserDefaults `tableNo`). |
| `hostPeerKey` | the host's presence peer key |
| `joinCode` | 4 letters from `ACDEFHJKMNPRTUVWXY` (`TableHost.makeJoinCode`), new every launch unless `RR_HOST_CODE` is set |
| `status` | `"open"` (nothing sets another value) |
| `updatedAt` | ISO-8601 string, set at launch |

- The host is the only writer, so every field is a plain register. The event id is fixed: `TableHost.eventID` / `TableClient.EVENT_ID` = `"dev"`.
- **Players** subscribe to the whole event: `SELECT * FROM tables WHERE _id.eventId = :eventId` (`TableClient.attach`).
- `join()` registers a local store observer: `… AND joinCode = :code AND status = 'open'`. If several documents match, it picks the newest `updatedAt` with a non-empty `hostPeerKey` and calls `found(host:)`, which runs `hub.connect(to: host)` and starts the aim loop.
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
        P->>H: Ping (rr_ctrl)
        H->>P: Pong
    end
    P->>H: Aim (rr_live, ~15 Hz while dragging), Cast (rr_ctrl)
    H->>P: State (rr_live, 10 Hz, tailored), CastResult / Hurt / Healed / ... (rr_ctrl)
```

- **Hello** (`TableHost.handle`): `protocolVersion` must be `StreamHub.protocolVersion` (1). `playerID` is the hex of `Hello.player_id`, 16 random bytes saved per install (Swift UserDefaults `playerID`, Kotlin SharedPreferences `playerId`). An unknown class is ignored. A Hello on either topic seats or updates the player. Only a Hello on `rr_ctrl` sends `Welcome`, clears that player's cast-id dedupe list, and sends `SetTransports` / `PhaseChange` if needed. With `RR_AUTOSTART=1` it also starts the room.
- **Slots** (`slotFor`): the same player id keeps its slot. Otherwise the player gets the lowest free slot from 0 to 3. A fifth player gets no seat and no Welcome.
- **Re-Hello:** changing class or portrait on the phone sends Hello again on `rr_ctrl` (Swift `updateHello(resend:)`, Kotlin `resendHello`).
- **Phone phase** (`TableClient.Phase`): `idle → lookingUp(code) → connecting(host) → connected(slot)`. `connected` comes from `Welcome`.
- **Leave** (`TableClient.leave`): cancels the observer, calls `hub.disconnect()`, and clears the room state and `transportsSetByHost`.
- **Seat freed:** `TableHost.refreshConnected` runs at 10 Hz. Before the room starts, a player with no open `rr_ctrl` stream for 5 s loses the seat (`rules.removePlayer`). After the room starts, the seat is kept and `connected` goes false, so State stops going to that phone.
- **Reconnect:** a player that drops is closed by the host after 3 s of silence. The player's connect loops keep retrying. Its next Hello gets the same slot back.
- **Cast dedupe:** the host keeps the last 64 `cast_id`s per player, because a reliable stream can still deliver a message twice. Phones start `nextCastID` at a random value so a restarted app doesn't reuse recent ids.

## Arena (1v1, no host)

### `arenaMatches` document

| Field | Written by | Value |
| --- | --- | --- |
| `_id` | creator | `{eventId: "dev", matchId}`. `matchId` is 4 letters (Swift `TableHost.makeJoinCode`; Kotlin the same alphabet inline). |
| `format` | creator | `"1v1"` |
| `status` | creator; either phone at the end | `lobby → live` (the creator, once it sees an opponent) `→ done` (each phone at finish), or `cancelled` (the creator leaves while waiting) |
| `seed` | creator | random 1–1,000,000 (not read) |
| `createdAt` | creator | epoch ms |
| `players.<playerId>` | each phone, only its own key | `{name, portraitId, peerKey, heroClass, team: 0}` |
| `results.<playerId>` | each phone, only its own key | `{placed: 1 or 2, kos, damage, weaknessHits}` |

Every write is `INSERT INTO arenaMatches DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE` with only the fields that phone owns. `players` and `results` are maps, so two phones that upsert different keys at the same time both survive the per-key merge. The FINDINGS "Verified correct" table records this check.

- Phones subscribe to `SELECT * FROM arenaMatches WHERE _id.eventId = :eventId`. The host subscribes to the same query (`TableHost.start`) because a relay forwards only documents it holds. FINDINGS records this check.
- **Lobby list:** an observer on `… AND status = 'lobby'` keeps matches with exactly one player who isn't me, created in the last 10 minutes.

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
| `finished(outcome)` | KO on either side or `matchMs` reached. The phone writes its own `results` key and `status: "done"`. |

The traffic is ArenaCast → the target applies it (`receiveHit`) → ArenaHit back. The KO'd phone sends `ArenaKo`. The target dedupes the last 64 `cast_id`s.

## Transports (demo control)

- `TransportMode` = `all | wifi | p2pWifi | bluetooth` (Kotlin `ALL | WIFI | P2P_WIFI | BLUETOOTH`), mapped to proto `TransportMode`. P2P Wi-Fi is AWDL on Apple and Wi-Fi Aware on Android, and the two don't talk to each other.
- `TransportSet {wifi, p2pWifi, bluetooth}` holds any mix. `TransportSet(mode)` / `TransportSet.of(mode)` turns a mode into a set. `.mode` gives the single mode a set equals, if there is one.
- **Applying:** read-modify-write `updateTransportConfig`, never a fresh config. Each radio is set to `startedWith && wanted`, where "started with" is what Ditto had at open (Swift `TransportDefaults`, Kotlin `defaultBluetooth/Lan/WifiAware`). Wi-Fi maps to LAN, P2P to AWDL or Wi-Fi Aware, Bluetooth to BLE. Unchanged radios keep their connections, and sync doesn't restart. `status.transportsAvailable` holds the started-with set, and the sheet greys out the rest.
- **Player network sheet** (`NetworkSheet.swift`; Compose on Android): any mix, at least one radio on. Close calls `TableClient.setLocalTransports(set)`, which saves the set and applies it. Swift saves JSON to UserDefaults `transports`. Kotlin saves a `"101"`-style string to SharedPreferences `transports`. The saved set is re-applied at every launch in the bootstrap (if it isn't All).
- **Test switch:** `RR_TRANSPORTS=ble|lan|p2p|all` (Apple, applied at open) or `--es transports …` (Android, applied after start). Neither is saved.
- **Table-wide switch (host):** `TableHost.setTableTransports(mode)` broadcasts `SetTransports` on `rr_ctrl`, then switches the host 0.4 s later, so the command goes out over the old links. Phones that join later get `SetTransports` after `Welcome`. A phone accepts it only from its `hostPeerKey` and applies the mode as-is. Mode `all` means all radios, not the player's saved set. It sets `transportsSetByHost = (mode != all)`.
- **Tour:** `TableHost.setTour(true)` (or `RR_TOUR=1`) cycles all four modes, 20 s each (`secondsPerMode`). Changing the host's own toggles in the network sheet stops the tour (`HostNetworkSheet` in `HostLobbyView.swift`). The host UI no longer has a whole-table picker.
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
