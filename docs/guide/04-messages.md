# Stream messages

Every Data Streams send carries one protobuf `Envelope`, with no extra framing. The schema lives only in `proto/runeraid/v1/messages.proto` (package `runeraid.v1`, `java_package com.ditto.runeraid.proto`, `swift_prefix "RR"`). How the streams work is in [03-networking.md](03-networking.md).

## Protocol 14

Install the same version on the host and all peers. Balance 9 changed legal hands and replay decisions. Balance 10 adjusts PvP weaknesses and HP without changing the wire format. Balance 11 adds Hunter’s Mark and new follow-ups. Its Hunt countdown travels with the existing setup labels. Balance 12 changes the Ranger and Rogue PvP weaknesses and HP. Balance 13 retunes PvP health and weakness rotations, doubles health and the Ditto Office encounter. Balance 14 consumes one-hit reflection even when a ward absorbs all damage. Balance 15 changes PvP health and the Cleric weakness cycle. Balance 16 stops timed effects at the Arena deadline or an earlier local finish. Balance 17 preserves the HP of a standing player when late hit replies arrive. Balance 18 shortens Grove Song from six ticks to five in 1v1. Peer Arena requires matching balance versions. `HeroClass` appends Druid 5, Warlock 6, Ranger 7 and Monk 8. `Element` appends Nature 6 and Shadow 7. Existing wire IDs stay stable. The host adds active combo timers in `MonsterState.setups` (12), and regeneration and ward indicators in `HeroState.regen_ticks` (18) and `ward` (19). Empty or zero clears each indicator. The clients display these values without advancing the server's clock.

In PvP, `ArenaState.effects` (10) and `TourneyHeroState.effects` (12) carry a public label such as “Curse 3s Ward 7” or “Regen 2”. An empty label clears it. The hero's simulation owns the timers, damage and healing. Spectators can see these effects while hands stay private.

## Envelope

| Field | Meaning |
| --- | --- |
| `seq = 1` | Set by `StreamHub.send` per sender and per (peer, topic). The receiver drops stale or duplicate values on both topics. |
| `slot = 2` | Raid seat 0–3. `TableHost` sets it on `Welcome` and `State`. Arena leaves it at 0. |
| `oneof body` | one message, field numbers 10–43 and 50–59 below |

`protocol_version` in `Hello` and `ArenaHello` is `StreamHub.protocolVersion` = **14** (Kotlin `PROTOCOL_VERSION`; 13 came with the tournament booth ping (`TourneyRole.LINKED`): an older host would answer a linking entrant `NONE`, and an older phone never links, so the booth would show no ping for it; 12 came with PvP Tournament 2v2 (`TourneySeat.team`, `TourneyWelcome.team`, `TourneyOutcome.winner_team`, `TourneyHeroState.guarded`, `TourneyHit.aimed_slot` and the new `TourneyAssist`): an older host would run a 2v2 match as 1v1 and an older phone couldn't tell its team, target a slot or read a team result; 11 came with the PvP Tournament watching fields (`TourneyHello.watch`, `TourneyRole.SPECTATOR`, `TourneyWelcome.full`): an older phone would never ask to watch, and an older host would answer a watching hello as if it asked for a seat; 10 came with the PvP Tournament match messages 50–58 (`TourneyHello` … `TourneyState`): an older phone has no way to answer a `TourneyHello`, so a host-run match would stall on it; 9 came with the Arena's agreed start, `ArenaStart`, which an older phone would never send or understand, so its hero would start on its own clock again; Arena phones also write `protocol` in their `arenaMatches` players entry and refuse a duel on another one with "Update Rune Raid on both phones to play" (guide 03); 8 came with the Arena's kill order: `ArenaCast.hlc`, `ArenaKo` as each hero's end (`hlc`, `standing`, `hp_per_mille`) and `Pong.responder_time_ms`, without which two phones can't agree on a result; 2 came with hero death, 3 with the challenge engine, 4 with themed runs (the castle monsters 341–349, the ability `blood_tithe` 706 and the castle `Wing` values), 5 with the room results (`RoomResults` and `ContinueRoom`; an old phone would never show the results or send CONTINUE, so every room would wait out the 10 s timeout), 6 with Normal's Greenmaw jungle (the jungle monsters 351–361, the ability `thunder_rush` 707 and `Wing` 9–12; an old phone would show the jungle with blank names and sprites, and its bots couldn't read Thunder Rush), 7 with Ditto Office (Adam Fish 362, his moves 708–711 including the new heal kind, `Wing` 13 `OFFICE_CUBES` and `PhaseChange.special_run`; an old phone couldn't name, draw or warn about him). Receivers ignore a Hello with a different version (the host logs `ignoring Hello with protocol N`; a protocol-9-or-newer Arena phone also shows the update line), so every device at a table or in an Arena match needs the same build generation. Bump it only for breaking changes.

## Messages

"Rate" is what the code does today. Topics: `ctrl` = `rr_ctrl` (reliable), `live` = `rr_live` (unreliable).

### Both modes (handled inside StreamHub)

| # | Message | Topic | Sender → receiver | Rate |
| --- | --- | --- | --- | --- |
| 13 | `Ping {client_time_ms}` | ctrl | every hub → every connected peer | 1/s |
| 24 | `Pong {client_time_ms, responder_time_ms}` | ctrl | echo of a Ping, plus the responder's monotonic clock in ms (uint64). From it and the round trip each hub keeps the peer's clock offset (`StreamHub.clockOffsetMs`, rules `ClockOffset`), the time base of the Arena's stamps | 1/s |

### Raid, phone → host

| # | Message | Topic | Sent by | Handled by | Rate |
| --- | --- | --- | --- | --- | --- |
| 10 | `Hello {player_id, hero_class, protocol_version, portrait_id, hero_id, code_hash, bot_mode}` | both | `StreamHub.connectLoop` via `helloProvider`, and again on a class or portrait change, and when a claim code's hash is ready or changes | `TableHost.handle` (seat, Welcome) | once per stream |
| 11 | `Cast {cast_id, card_id, target: monster_index \| hero_slot}` | ctrl | `TableClient.cast`; `useItem` (a belt potion: `card_id` = its loot wire id, 600s, `hero_slot` = the teammate, unset = yourself); `interrupt` (**Interrupt: `card_id` 900** = `raid.interruptWireId`, `monster_index` = the telegraphing monster) | `TableHost.handle` → `rules.cast` | per card played |
| 14 | `Aim {card_id, x, y}` | live | `TableClient.sendAimTick` | `TableHost` (reticle) | ~15 Hz while dragging. `card_id 0` (stopped) is sent 3 times. |
| 16 | `CatchResult {catch_id, success, accuracy}` | ctrl | `TableClient.answerCatch` | `rules.catchResult` | per CatchPrompt |
| 36 | `ItemClaim {item_id, tap_time_ms}` | ctrl | `TableClient.claimLoot` | `rules.claimLoot` (first to arrive wins) | per tap |
| 17 | `DifficultyVote {difficulty}` | ctrl | the lobby's Easy / Normal / Hard picker | `rules.vote` (majority, ties to the easier) | per pick |
| 18 | `ContinueRoom {room_index}` | ctrl | `TableClient.continueRoom` (the phone's CONTINUE button; bots tap it after their reading time) | `TableHost.handle` → `rules.continueRoom`; ignored for another room (a late tap), a repeat, an unseated player or a lost / ended raid | once per room per phone (nothing is re-sent automatically after a reconnect: the replayed `RoomResults.continued` decides whether the CONTINUE still counts, and the button comes back if it wasn't) |
| 12 | `Vote {door_index}` | ctrl | not sent yet | — | — |
| 15 | `DoorHover {optional door_index}` | live | not sent yet | — | — |

### Raid, host → phone

| # | Message | Topic | Sent by `TableHost` | Rate |
| --- | --- | --- | --- | --- |
| 20 | `Welcome {slot, player_count}` | ctrl | on a Hello received on ctrl | once per session |
| 21 | `CastResult {cast_id, outcome, damage, weakness, combo, kill, combos[packed], kills, catch_id}` | ctrl | reply to every new Cast | per cast |
| 23 | `PhaseChange {phase, room_index, wing, doors[packed], room_kind, difficulty, outcome, rooms_cleared, score, room_count, difficulty_set_by_host, run_id, special_run}` | ctrl | broadcast on each new room, in the lobby (a difficulty change), at the results, and to a rejoining phone. `phase` is `LOBBY`, `ROOM` or `RESULTS`; `wing` is the room's wing (lobby: the difficulty's first room's); `room_kind` NORMAL / TREASURE / ELITE / **BOSS**; `room_count` = the run's rooms including the boss (Easy 3, Normal 4, Hard 5), on every PhaseChange; `difficulty_set_by_host` (11) = the host fixed the difficulty in System Configuration, so phones show "SET BY HOST" and stop voting (appended, so no protocol bump: old phones ignore it); `special_run` (13) = a hidden run's id (`"ditto_office"`), in the lobby once the host chose it and through that run, empty for a normal run; at RESULTS, `outcome` DEFEAT / ENDED / **VICTORY** with `rooms_cleared` (a victory: `room_count`) and `score`. `doors` is unused. | per room / change |
| 25 | `State {tick, monsters[], hero_hp_pct[], your_power_tenths, hand[], heroes[], loot[], score, belt[], room_ms_left, enraged, interrupt_ready}` | live | `sendStates`, one per connected phone, with that phone's own power, hand, belt and `interrupt_ready` (its Interrupt is unused this run). `room_ms_left` is the room clock (frozen at the clear), `enraged` once it ran out | 10 Hz |
| 26 | `CatchPrompt {catch_id, kind, from_slot, window_ms}` | ctrl | to the heal recipient only | per heal |
| 27 | `Hurt {monster_index, damage, blocked, dodged, guard_slot (+1), knocked_down, ability}` | ctrl | to the hero attacked and to their guard. `ability` = the telegraphed ability's wire id for an ability hit (0 = a plain attack); a slam sends one Hurt per hero hit | per monster attack / ability hit |
| 28 | `Healed {from_slot, to_slot, amount, quality}` | ctrl | to the healer and the recipient | per heal |
| 37 | `ItemAwarded {item_id, player_id, item_type}` | ctrl | broadcast when loot is claimed | per claim |
| 40 | `SetTransports {mode}` | ctrl | `setTableTransports` broadcast, and after Welcome when the table is switched | per switch |
| 22 | `Targeted {monster_index, ms_until_hit, damage}` | ctrl | on every telegraph (`AbilityTelegraph`): a charge goes only to the named hero's phone (even under a taunt), a slam to every seat; host bots get it too. `ms_until_hit` = lands-at − now at the event; `damage` = the uncountered hit for that hero (`rules.abilityDamage`: difficulty, enrage, a lethal signature ≥ max HP). Phones buzz on it and show "Uncountered: -N HP". The countdown phones draw comes from `MonsterState.ability_ms`, not from this | per telegraph |
| 41 | `RoomResults {room_index, wing, room_kind, room_count, room_points, score, room_ms, run_ms, combos, run_combos, heroes[HeroResult {slot, room: HeroStats, run: HeroStats, continued, away}], ready, needed, ms_left, last_room}` | ctrl | `TableHost.resultsEnvelope`, broadcast on every `RaidEvent.ResultsUpdated` (the room cleared, someone continued, went away or came back), replayed to a phone whose Hello arrives while the results are up. After the **boss** room it goes out once, with `last_room = true`, `ms_left` 0 and the rows' `run` = the whole run, before the VICTORY `PhaseChange`. `HeroStats {damage, healing, saves}`. Everything is as of the clear; `ms_left` is the value at send time and phones count down locally. The room has no name on the wire: phones derive it from `wing` + `room_kind`. | on open and on each readiness change |
| 29 | `JoinRefused {reason}` | ctrl | to a new phone whose Hello arrives after the raid started (`RAID_IN_PROGRESS`), with every seat taken (`TABLE_FULL`), or while the host is in PVP TOURNAMENT mode (`TOURNAMENT`; an older phone reads it as `RAID_IN_PROGRESS`'s line) | per refused Hello |

The `State` sub-messages are `MonsterState {id, hp_pct, glow, frozen, poisoned, marked, ability, ability_ms, ability_windup_ms, ability_target, boss, setups}` (`ability` = the wire id winding up, 0 = none, at most one monster per room; `ability_ms` = ms until it lands, freeze pauses included; `ability_windup_ms` = the full wind-up for the sweep, longer if frozen; `ability_target` = the charge's slot + 1, 0 = all heroes; `boss` = the run's boss), `HeroState {slot, hero_class, portrait_id, hp, max_hp, down_ms, shielded, guarded, taunting, name, life, revive_window_ms, away, shield_ms, hit_by, vote, bot, regen_ticks, ward}` (in slot order; `name` is the hero name from presence metadata, or a host bot's name; `bot` marks a host bot, shown with a BOT tag) and `LootDrop {loot_id, item_id, claimed, claimed_by}` (`claimed_by` = the taker's slot + 1, 0 = on the floor or the taker's seat is gone; the phones' TREASURE row labels a taken potion "YOU" or with the taker's name).

### Arena, phone ↔ phone

| # | Message | Topic | Sent by `ArenaClient` | Rate |
| --- | --- | --- | --- | --- |
| 30 | `ArenaHello {player_id, hero_class, team, match_id, protocol_version, portrait_id, format, hero_id, bot_mode}` | both (connector), ctrl (reply) | the connecting phone on each stream; the accepting phone answers on ctrl | once |
| 31 | `ArenaState {hp, max_hp, power_tenths, glow, shielded, knocked_out, stunned, stun_immune, stun_charges, effects}` | live | `tickLive`. The stun fields aren't set yet. | ~10 Hz |
| 32 | `ArenaAim {card_id, progress}` | live | `tickLive` while dragging. `card_id 0` is sent 3 times when the drag stops. | ~15 Hz while dragging |
| 33 | `ArenaCast {cast_id, card_id, multiplier, hlc, at_ms, log_seq}` | ctrl | `cast` for attack cards (`multiplier` 1.0). `hlc` (`HlcStamp {ms, counter}`): when it was cast, a hybrid logical clock stamp on the match clock. `at_ms`, `log_seq`: this entry of the caster's log (below) | per card |
| 34 | `ArenaHit {cast_id, hp_change (sint32), weakness, blocked, knocked_out, reflected, at_ms, log_seq}` | ctrl | the target, in reply to ArenaCast: what the hit did, and this entry of the target's log. The attacker replays it and counts what the rules give | per cast |
| 35 | `ArenaKo {knocked_out_by, hlc, cast_id, standing, hp_per_mille, at_ms, log_seq}` | ctrl | how the match ended for the sender's hero, fixed once: knocked out (`hlc` = the stamp of the moment the blow landed) or `standing` = true with `hp_per_mille` (the time-out, or the other end arrived first). Repeated every 300 ms until the sender has the other phone's end, and in answer to a repeat, so receivers take repeats (the first counts). The same end is written to `arenaMatches` `ends.<playerId>`. `at_ms`: the hero's clock when the end was fixed; `log_seq`: how many log entries came before it. `knocked_out_by` and `cast_id` are informational (guide 05, "The result and the kill order") | per match, repeated |
| 42 | `ArenaNote {log_seq, at_ms, card_id, cast_id}` | ctrl | a log entry with no message of its own: `card_id` ≠ 0 = I cast that card on myself (shield, dodge, heal); `cast_id` ≠ 0 = I counted your ArenaHit for my cast (Siphon heals me, a reflected share hurts me) | per self card and per answered cast |
| 43 | `ArenaStart {start_match_ms (uint64)}` | ctrl | the agreed start of an Arena match: a moment on the match clock (`matchNowMs`: the smaller peer key's monotonic clock). Sent once per match by the clock owner (the phone with the smaller peer key, whether it created or joined the match) when it enters the countdown on the Hello exchange: its match clock now + `countdownMs`. Each phone turns it into its own clock with `arenaStartDecision` (through `ArenaStartFlow`): the clock owner uses it as is, the other phone subtracts its clock offset, waits up to `ARENA_START_OFFSET_WAIT_MS` (2.5 s) for an offset, starts at once if the moment has passed, and at its own countdown's end (never earlier) if it is more than 10 s ahead or no offset came within the wait; until its hero starts it re-decides with each new offset. Without it (it is sent once, so a lost one too) the other phone starts when its own countdown ends. A repeat is ignored. Not held back by `RR_ARENA_DELAY` / `arenaDelay` (guide 03, "One start for both heroes") | once per match |
| 38 | `ArenaStun` | ctrl | not sent yet | — |
| 39 | `ArenaStunResult` | ctrl | not sent yet | — |

**Event stats fields (appended, so the protocol stays 6).** `Hello.hero_id` (5) is the phone's `HeroCharacter.id`; `Hello.code_hash` (6) is the hash of the claim code for the next run (the code itself never leaves the phone); `Hello.bot_mode` (7) marks a phone that plays by itself, so its row is a bot row with no code. `PhaseChange.run_id` (12) is the run's id from the first room to the results (empty in the lobby). `ArenaHello.hero_id` (8) and `bot_mode` (9) tell the other phone who it plays, for its `arenaResults` record. Old builds ignore these fields: a new host with an old phone has no hero id (it keys the row by the player id) and no hash; an old host writes no records. See [10-records-leaderboard-claims.md](10-records-leaderboard-claims.md).

**The Arena log.** `log_seq` counts a hero's log entries from 1 (ArenaCast, ArenaHit and ArenaNote share the count) and `at_ms` is ms on that hero's own clock since the hero was made (after the countdown). The other phone replays the hero from the log (`ArenaWitness`, guide 05 "The replay check"); a missing number stops the replay.

`ArenaKo.knocked_out_by` is declared `bytes`. Both apps put the UTF-8 bytes of the opponent's **hex** player id in it, not the raw 16 bytes that `ArenaHello.player_id` carries. Nothing reads it.

### PvP Tournament match, phone ↔ host (protocol 10; watching added in 11, 2v2 in 12)

A tournament match is run by the host on its own clock (`MatchRun`, guide 05); the two fighters' phones only send casts and show what the host sends. All ten messages (50–59) sit on the same two topics the Raid uses, and the host receives them on **`TableHost`'s hub** (a topic can be bound once per process): `TableHost.handle` hands bodies 50–59 to `tourneyInbox` before its own `switch`, so a `TourneyHello` is never seated or refused as a Raid `Hello`. A phone is only a client (it connects, never binds). Decision logic lives in the pure `TourneyMatchCore` (host, RRFormat) and `TourneyMatchClientCore` (phones, RRFormat and `android/net` twins); the shells only move bytes (guide 03, "The tournament match streams").

| # | Message | Topic | Sender → receiver | Rate |
| --- | --- | --- | --- | --- |
| 50 | `TourneyHello {player_id, tournament_id, protocol_version, code_hash, hero_id, bot_mode, watch}` (`watch = true` asks to watch: **field 7**) | both | phone → host, first on every new stream; `code_hash` is carried and logged only (records are phase 8). A linking phone (protocol 13) sends it with `watch = false`, an empty `code_hash` and `bot_mode` false | once per stream, and every 2 s while the answer is "no seat"; a linking phone: once per stream, again 30 s after a refusal |
| 51 | `TourneyWelcome {role, slot, match_id, full, team}` (`full` is **field 4**; `team` **5**, the fighter's team in 2v2, 0 in 1v1) | ctrl | host → phone, answers the Hello on `rr_ctrl`: `FIGHTER` with the seat, `SPECTATOR` (watching, below), `LINKED` (an idle entrant the booth pings, below), or `NONE` (not in the called or live match, nothing running; the host keeps no seat for it). `NONE` + `full` is a refused watch or link. A linked phone is also told unasked: `NONE` + `full` when the host goes Bluetooth only, a plain `NONE` when the host stops or no longer lists it | once per Hello (and pushed to linked phones, above) |
| 52 | `TourneyMatch {match_id, phase, stage_id, seats, ms_left, outcome}` (`TourneySeat {slot, player_id, hero_class, ready, bot, team}`, `team` **6**; `TourneyOutcome {winner_slot, end, hp_per_mille, damage_dealt, winner_team}`, `winner_team` **5**) | ctrl | host → every fighter (and spectator): `CALLED`, `COUNTDOWN`, `LIVE`, `FINISHED`, `REPLAY`. Times are **relative** (`ms_left` at send), never a wall clock. A `REPLAY` outcome can have empty `hp_per_mille`. The host sends `CALLED` only while no match is on, so a phone on a countdown or duel takes it as "ready again" (a relaunched host) | on every phase change (`FINISHED` / `REPLAY` at once, before the result's write); `CALLED` again whenever a seat becomes ready |
| 53 | `TourneyReady {match_id}` | ctrl | phone → host, sent by itself on a `FIGHTER` Welcome (no tap) | once per Welcome |
| 54 | `TourneyCast {cast_id, card_id, target_slot}` | ctrl | phone → host. Ignored from a peer that is not the seat's, for a duplicate `cast_id` (last 64 per player) and outside live play. `target_slot` goes to the room as sent (2v2: which opponent, or my partner; the room answers `NO_TARGET` for a slot that doesn't take the card) | per card |
| 55 | `TourneyAim {card_id, target_slot, progress}` | live | phone → host while aiming; `card_id 0` ends it | at most every 100 ms |
| 56 | `TourneyCastResult {cast_id, status}` | ctrl | host → the casting phone. `status` 1–5 are the shared `CastStatus` one to one; `NOT_LIVE` (6) is the answer outside live play | per cast |
| 57 | `TourneyHit {caster_slot, target_slot, card_id, damage, weakness, blocked, reflected, knocked_out, poison, aimed_slot}` | ctrl | host → every fighter and spectator (a poison tick has `poison = true`, `card_id` 0, `caster_slot` = who applied it; in 2v2 an opponent of the poisoned hero). `aimed_slot` (**10**, `optional`) is set only for a hit a Guard Ally took: the hero the caster aimed at, while `target_slot` is the guard who lost the HP | per hit |
| 58 | `TourneyState {match_id, ms_left, heroes, hand, power_milli, aims, blocked_cards}` | live | host → each fighter, tailored (`hand`, `power_milli` and `blocked_cards` only in the fighter's own copy; the other heroes' aim lines drive INCOMING! and, in 2v2, the aim badges). `TourneyHeroState.guarded` (**11**): a partner's Guard Ally is up for that hero | every other 20 Hz step (10/s) |
| 59 | `TourneyAssist {caster_slot, target_slot, card_id, healed, power, revived, shielded, guarded}` | ctrl | host → every fighter and spectator: a partner card that landed on the caster's partner (2v2 only; the shared `ArenaRoomEvent.Assist`). `healed` = HP gained (Heal, Revive, Holy Nova's party heal), `power` = whole power points gained after the bar's cap (Mana Gift), the flags say what the card did. The phones and the booth turn it into `Watch.assistLine` ("Vex heals Mara") | per partner card |

The optional list in `TourneyState.blocked_cards` (field 7, packed card IDs) tells autoplay which heals would be refused because stronger regeneration is active. The host considers both teammates for party healing. Each state replaces the entire list. An empty list clears it. A fighter still sees their whole hand, and spectators receive no private cards.

**Watching (protocol 11, no new message).** A phone that wants to watch sends the same `TourneyHello` with `watch = true` on `rr_ctrl` (the host ignores the `rr_live` copy). The host answers `TourneyWelcome {role: SPECTATOR (2), match_id}` (`match_id` is "" while no match is on), `{role: NONE, full: true}` when the spectator cap is reached (the cap in force is 0 while the host is on Bluetooth only, unless `RR_TOURNEY_WATCH_CAP` was given at launch), or a plain `{role: NONE}` with no `full` when the phone may not watch (not a frozen human entrant, or a fighter in the match, or no tournament runs here). A spectator gets `TourneyMatch` and `TourneyHit` as the fighters do, and `TourneyState` on `rr_live` at **5 Hz** (every other fighter State) tailored the same way as a fighter's but with **no `hand` and no `power_milli`**. A spectator's `TourneyCast` and `TourneyAim` are ignored (logged). Rate of a spectator's Hello: once per stream; again every 15 s while the answer is "full"; every 2 s after a plain `NONE`, and after 10 s with no message from the host during a countdown or live match (then every 2 s until welcomed); and every 15 s while watching with no duel on (a called match, between matches) and nothing from the host (the idle hello, so a phone the host has dropped finds out). Fixtures: `TourneyHello_Watch`, `TourneyWelcome_Spectator`, `TourneyWelcome_Full`, `TourneyState_Spectator`.

**2v2 (protocol 12).** Slots 0–1 are team 0 (side A, its members in `TourneyTeam.members` order), slots 2–3 team 1. A 2v2 match fills `TourneySeat.team`, `TourneyWelcome.team` and `TourneyOutcome.winner_team` (−1 on a replay) and leaves `winner_slot` at 0; a 1v1 match fills `winner_slot` (−1 on a replay) and leaves every 2v2 field at its default, so its bytes are the same as under protocol 11. A cast at a slot on the wrong team, or a non-Revive card at a knocked-out slot, gets `TOURNEY_CAST_NO_TARGET`. Fixtures: `TourneySeat_Team`, `TourneyWelcome_Team`, `TourneyOutcome_WinnerTeam`, `TourneyHeroState_Guarded`, `TourneyHit_Guarded`, `TourneyAssist`.

**Booth ping (protocol 13, no new message; plan 2026-12-04).** One new enum value, `TourneyRole.LINKED = 3`. An entrant's phone with its Tournament screen open, neither fighting nor watching, sends `TourneyHello` with `watch = false` (as a fighter's, but for a match it isn't seated in); the host answers `TourneyWelcome {role: LINKED}` and sends it nothing else: no `TourneyMatch`, no `TourneyState`, no seat and no spectator place. The link exists so the host's 1 s Ping/Pong measures the phone's round trip for the booth's graph. The host answers `{role: NONE, full: true}` when it already has `idleLinkCap` (16) idle links or is on Bluetooth only, and pushes the same to every linked phone when it goes Bluetooth only; a plain `{role: NONE}` to a player who is not an entrant (after waiting up to 10 s for its entry), to a linked phone the host no longer lists (or that was linked for another tournament), and to every linked or waiting phone on `stop()`. A refused phone says hello again 30 s later while its screen shows. Fixture: `TourneyWelcome_Linked`. Guide 03, "Booth ping: the link mode".

Enums: `TourneyRole` (`NONE`, `FIGHTER`, `SPECTATOR`, `LINKED`), `TourneyPhase`, `TourneyEnd` (`KNOCKOUT`, `TIME_HP`, `TIME_DAMAGE`, `REPLAY`, `FORFEIT`), `TourneyCastStatus`. A seat's `player_id` is the raw bytes for a person and the UTF-8 `bot-…` id for a bot. Fixtures for all of them are in `proto/fixtures`.

## Enums

`HeroClass`, `Element`, `Phase`, `Wing` (1–4 the dungeon wings; 5 `CASTLE_GREAT_HALL`, 6 `CASTLE_CHAPEL_CRYPT`, 7 `CASTLE_THRONE_ROOM`, 8 `LAVA_THRONE`; 9 `JUNGLE_TRAIL`, 10 `JUNGLE_RUIN_CROSSING`, 11 `JUNGLE_TEMPLE_COURTYARD`, 12 `JUNGLE_BOSS_CRATER`; 13 `OFFICE_CUBES` (Ditto Office); the host sends it in `PhaseChange` for the background, phones ignore it), `DoorType`, `CastOutcome`, `Combo`, `RoomKind` (… `ROOM_KIND_BOSS = 4`), `CatchQuality`, `CatchKind`, `HeroLife`, `Difficulty`, `JoinRefusal`, `RaidOutcome` (`DEFEAT`, `ENDED`, `RAID_OUTCOME_VICTORY = 3`), `ArenaFormat`, `TransportMode`. Each one starts at `*_UNSPECIFIED = 0`. The apps map them to the shared rules types: Swift in RRNet (`TransportMode.proto`, `RaidClass`, `RaidElement(proto:)`, …), Kotlin in `TableClient.heroClassOf`, `elementOf`, `TransportMode.fromProto`, etc.

## Code generation

| | Swift | Kotlin |
| --- | --- | --- |
| Package | `apple/Packages/RRProto` (SwiftPM) | `android/proto` (Kotlin/JVM Gradle module) |
| Tool | swift-protobuf 1.41.0, `SwiftProtobufPlugin` build plugin (it compiles protoc from source, so there's nothing to install) | Wire 7.2.2 (`gradle/libs.versions.toml`), `wire { sourcePath { srcDir(rootProject.file("proto")) }; kotlin {} }` |
| Input | `Sources/RRProto/runeraid/v1/messages.proto` is a symlink to `proto/runeraid/v1/messages.proto`; `swift-protobuf-config.json` sets public visibility | `proto/` directly |
| Output | generated at build time into the build directory; types are `RREnvelope`, `RRHello`, … `RRProto.swift` re-exports `SwiftProtobuf` | `android/proto/build/generated/source/wire` (`:android:proto`, Wire); types are `com.ditto.runeraid.proto.Envelope`, `Hello`, … (`Envelope.ADAPTER.encode/decode`) |
| Build note | `xcodebuild` needs `-skipPackagePluginValidation`. Xcode GUI builds ask once to trust the plugin. | none |

Never edit generated code.

## Fixtures

`tools/fixturegen` (a Swift executable that depends on RRProto) writes one `Envelope` per message body to `proto/fixtures/`. `<Name>.bin` holds the protobuf bytes and `<Name>.expected.json` holds canonical proto3 JSON with sorted keys. Every field is set to a non-default value. There are edge cases too: `Cast_HeroTarget`, `DoorHover_Zero` vs `DoorHover_Unset`, `ItemClaim_Negative`, and `Ping` with the max `uint32` seq. There are 66 fixtures today (38 before the Arena's and the tournament's messages; the challenge engine set every new State / MonsterState / PhaseChange / Hurt field in the existing ones; `RoomResults` and `ContinueRoom` came with the room results). The list is in `tools/fixturegen/Sources/fixturegen/Fixtures.swift`.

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
