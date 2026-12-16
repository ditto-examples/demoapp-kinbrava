# 02 — Technical Architecture

Streams carry everything fast and short-lived; documents carry everything that must persist or converge. Raid is a **star** around a host; Arena is a **full mesh** of phones with no host.

## Apps and stack

| Piece | Platforms | Tech |
| --- | --- | --- |
| Rune Raid Host (modes: Host a table, Leaderboard) | iPadOS, macOS | SwiftUI + SpriteKit (`SpriteView`), Ditto Swift SDK 5.2+ |
| Player client (Raid + Arena) | iOS | SwiftUI, light SpriteKit effects, Ditto Swift SDK 5.2+ |
| Player client (Raid + Arena) | Android | Jetpack Compose + effects layer, Ditto Kotlin SDK 5.2+ |
| Shared rules engine | All | C++17 library `cpp/rules` (with `cpp/claims`): damage, power, weakness, combos, catch timing, Arena items and stuns, scoring, seeded RNG. Swift builds it as the SwiftPM C targets `RRRules` / `RRClaims`, Android loads it through JNI (`android/core`), MonoGame calls its C ABI |
| Shared contract | All | `proto/runeraid/v1/messages.proto`, `Balance` JSON, binary test fixtures |

Ditto calls and UI stay native on each platform. The rules engine is plain C++ with no Ditto or UI dependencies. Its own tests run with CMake, and `./gradlew :android:core:test` runs it through JNI on the JVM.

### Repo layout

Full layout and tooling: [07-prototype-plan.md](07-prototype-plan.md). Summary:

```
demoapp-dungeon-crawler/
  docs/                      # these docs
  proto/runeraid/v1/         # messages.proto (source of truth; docs/ holds a copy during design)
  proto/fixtures/            # .bin + expected values per message
  cpp/rules/  cpp/claims/    # C++ rules engine and prize codes (cpp/fx: duel effects)
  apple/                     # Xcode project: host app (iPad/Mac) + player app (iPhone/iPad/Mac)
  android/                   # Gradle modules: core (rules bindings, models), net, proto
  android-cocos/             # Cocos2d-x Android player
  monogame/                  # MonoGame desktop app
  art/                       # source art, palettes, Aseprite files, export scripts
```

## Data Streams setup

- Data Streams are off by default: import the preview API and set `ngn_data_streams_enabled = true` in `systemParameters` when Ditto opens (read once). Leave `ngn_sync_enabled` at its default.
- Swift: `@_spi(PreviewDataStreams) import DittoSwift`. Kotlin: `@file:OptIn(com.ditto.kotlin.PreviewDataStreams::class)`.

### Topics

Topic names must match `^[a-zA-Z0-9_ ]{1,15}$`.

| Topic | Reliability | Raid use | Arena use |
| --- | --- | --- | --- |
| `rr_ctrl` | Reliable | Hello, Cast, Vote, Ping, CatchResult, ItemClaim ↔ Welcome, CastResult, Targeted, PhaseChange, Pong, CatchPrompt, ItemAwarded | ArenaHello, ArenaCast/ArenaHit, ArenaKo, ArenaStun/ArenaStunResult, ItemClaim/ItemAwarded, Ping/Pong |
| `rr_live` | Unreliable | Hello, Aim, DoorHover → State (10 Hz) | ArenaHello, ArenaState (10 Hz), ArenaAim |

### Raid: star around the host

- The host binds both topics at launch and keeps both acceptors alive.
- A phone finds the host's peer key in the `tables` document (join code / QR), then connects. Never connect from inside a presence callback: copy the key out and start a separate task.
- The phone sends Hello first on both streams (the binding peer's first message can be lost).
- One stream per (phone, host, topic): each phone holds 2 streams; the host holds 8 with 4 players.

### Arena: full mesh

- Every phone binds both topics. For each pair, the phone with the **smaller peer key connects** and sends ArenaHello first; the other accepts. That gives exactly one stream per pair per topic.
- **1v1:** 1 pair = 2 streams. **2v2:** 6 pairs = 12 streams (6 per phone).
- Multi-hop: if two phones are out of radio range, Ditto routes their streams through another peer; no relay code in the app.

### Shared connection rules

- No automatic reconnect: on close/error, retry with backoff (250 ms doubling to 4 s). Raid host holds a slot for 15 s.
- Liveness: PING every 1 s on `rr_ctrl`; mark a peer gone after 3 s of silence (Ditto can be slow to detect vanished peers).
- Receive callbacks return immediately: push bytes into a queue; the game loop drains it (host at 20 Hz).
- Swift: keep strong references to every stream and acceptor.
- Check `maxSendSize` once per stream. All messages are well under 100 bytes; the unreliable limit is about 1 KB.
- No once-only guarantee in either mode: dedupe by `cast_id` / `item_id` / `stun_id` / `catch_id` (reliable), drop stale `seq` (unreliable, wraparound-aware).
- Presence isn't proof a topic is bound yet: retry connects with backoff during startup.

## Message format

- One `Envelope` per send, no extra framing. Schema: [proto/runeraid/v1/messages.proto](../proto/runeraid/v1/messages.proto).
- Swift: swift-protobuf (SwiftPM build plugin). Kotlin: Gradle protobuf plugin (javalite) or Square's Wire.
- Rules: never reuse or renumber a field; every enum starts at `*_UNSPECIFIED = 0`; bump `protocol_version` only for breaking changes, and the host/peer shows a "please update" screen for versions it can't serve.

### Authority

- **Raid:** the host owns power, damage, HP, score and combo judging. Phones predict their power bar locally and correct from State.
- **Arena:** each phone owns its own hero. The attacker sends ArenaCast with its buffs applied; the target applies the hit to itself and replies ArenaHit. No anti-cheat (booth demo).

### Arena item judging (no host)

1. All phones seed the shared rules engine with the match seed, so the same item drops at the same moment everywhere. No spawn message.
2. Each item has an **owner phone** that judges it, rotating round-robin.
3. A tap sends ItemClaim to the owner with the tap time corrected by the estimated clock offset (from Ping/Pong round trips).
4. The owner collects claims for 150 ms, picks the earliest (ties → smaller peer key), applies the 300 ms comeback head start for players under 40% HP, and sends ItemAwarded to every phone.

Raid loot uses the same ItemClaim/ItemAwarded messages, judged by the host.

### Arena stuns

- ArenaStun goes to the target on `rr_ctrl`. The target applies it to itself, blocks its own input, replies ArenaStunResult, and shows `stunned` in ArenaState.
- A tap the target made before the stun arrived still counts.

### Raid catch moments

- Host sends CatchPrompt (kind, from_slot, window_ms) to the catching phone; the phone judges timing locally and returns CatchResult (success, accuracy).

## Documents

| Collection | Written by | Synced to | Fields |
| --- | --- | --- | --- |
| `tables` | Host | Phones and tablets at the event | `_id` (eventId:tableNo), eventId, tableNo, hostPeerKey, joinCode, status |
| `runs` | Host, end of run | Other hosts, Big Peer, leaderboard | `_id`, eventId, tableNo, teamName, bracket (duo/trio/squad), playerCount, players [{portraitId, heroClass}], score, durationMs, wings, bossDefeated, combos, weaknessHits, finishedAt |
| `arenaMatches` | Phones | Phones nearby, hosts, Big Peer, leaderboard | `_id`, eventId, format (1v1/2v2), status (lobby/live/done), seed, startAt, `players` map keyed by playerId {name, portraitId, peerKey, heroClass, team, protocol}, `results` map keyed by playerId {placed, kos, damage, weaknessHits} |
| `events` | Staff (booth mode) | All hosts, leaderboard | `_id` (eventId), name, prizePeriod, startsAt, endsAt |

- Badges stay on the phone (UserDefaults / DataStore); players are anonymous.
- Arena: each phone writes only its own key in `results`, so the merge is conflict-free — a nice CRDT side lesson.
- Subscriptions: phones subscribe to `tables` and `arenaMatches` for their eventId; hosts and the leaderboard subscribe to `runs`, `arenaMatches` and `events`.
- Hosts sync with each other peer to peer and with Big Peer when online; gameplay never needs the internet.

### Leaderboard queries

```sql
SELECT teamName, score, durationMs, wings
FROM runs
WHERE eventId = :eventId AND bracket = :bracket AND finishedAt >= :since
ORDER BY score DESC, durationMs ASC
LIMIT 20
```

Arena standings are computed client-side from `arenaMatches` results (wins, then KOs). Verify DQL `ORDER BY` / `LIMIT` behavior during the persistence milestone.

## Debug overlay ("Show the mesh")

Round trip per phone, messages/sec per topic, transport (BLE / Wi-Fi) and route/hops if the SDK exposes them. This is the screen for talks.

## Rendering and performance

- Host scene designed at 480×360 and scaled by the largest whole number that fits; leftover edge filled with the wing color.
- No smoothing: SpriteKit `texture.filteringMode = .nearest`, SwiftUI `.interpolation(.none)`, Compose `FilterQuality.None`.
- Snap sprites to whole native pixels; particles, glows and camera shake move smoothly.
- Network ticks: State / ArenaState 10 Hz, Aim 15 Hz; the host smooths reticles between updates.
- Android effects layer: AGSL `RuntimeShader` (Android 13+) for glow/flash, a small Canvas particle system driven by `withFrameNanos`, Konfetti for bursts, spring animations, strong haptics. Fallback if it still looks flat: libGDX for just the monster strip (spike first; see research).
- Test on the oldest Pixel you'll bring, 4 players, Wi-Fi off.

## Testing

- Golden fixtures: `proto/fixtures/` holds one `.bin` per message plus expected field values, generated once from Swift. Swift and Android tests decode every fixture and compare field by field (not bytes — encoding isn't guaranteed byte-identical across languages).
- Round-trip test per message on each platform.
- Rules engine: JVM unit tests for damage, weakness, combos, scaling, item judging, stun immunity, scoring.
- Network soak: 3 tables + 1 Arena match, 1 hour, no restarts.
