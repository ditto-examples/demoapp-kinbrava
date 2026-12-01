# PvP Tournament phase 4 (1v1 matches) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A whole 1v1 tournament plays end to end: the host calls each match, the two fighters' phones connect to the host over Data Streams, the host runs the duel on its own clock through the shared `ArenaRoom`, writes the result into the `tournaments` document, and the winner moves on until there is a champion.

**Architecture:** The host owns every match. Shared Kotlin gets a pure `MatchRun` (an `ArenaRoom` plus host-driven bot seats) and pure `Match` rules (who fights, what each screen says, how a result changes the bracket). The Apple host reaches them through a new `TourneyMatchRules` adapter, and a new `TournamentMatchHost` (RRNet) handles the match messages on the TableHost's existing `StreamHub` (a topic is bound once per process). Each phone gets a `TourneyMatchClient` twin (RRNet + android/net) that connects only while its match is called or live, and the existing duel screen is driven by it through a small duel model both clients implement.

**Tech Stack:** Kotlin Multiplatform (`shared/`), Swift/SwiftUI (RRNet, RRFormat, the two Apple apps), Jetpack Compose (android/app, android/net), protobuf (swift-protobuf + Wire), Ditto 5.2.0 Data Streams and DQL sync.

**Spec:** `docs/superpowers/specs/2026-11-25-pvp-tournament-design.md` (sections "A match", "Screens", "Phases": phase 4). Read with this plan. Phase 3's plan (`docs/superpowers/plans/2026-11-28-pvp-tournament-phase-3.md`) holds the bracket document this builds on.

## Global Constraints

- Ditto 5.2.0, small-peers mode, the offline license; Data Streams as in AGENTS.md ("Data Streams setup"). Load `data-streams`, `swift-sdk`, `kotlin-sdk` (and `write-dql` for the document writes) before writing Ditto code; any skill gap or failure becomes `docs/skill-findings/SF-###.md` plus a `// SKILL-FINDING SF-###:` marker.
- Stream messages only in `proto/runeraid/v1/messages.proto`, new numbers **50+**; fixtures regenerated (`swift run --package-path tools/fixturegen fixturegen`), `fixturegen --check` passes; protocol version **9 → 10** on both (`StreamHub.protocolVersion`, `StreamHub.PROTOCOL_VERSION`), its history comment updated. Repeated enum fields `[packed = true]`.
- Balance version stays **7**; tournament matches use `Balance.forTournament()` (applied inside `ArenaRoom`); the countdown is `balance.arena.countdownMs` (3000), the match `balance.arena.matchMs` (180000).
- Every rule and every player-facing line is shared Kotlin (`shared/.../tournament/`, `shared/.../rules/`); Swift reaches it only through adapters (`TourneyHostRules`, `TourneyPhoneRules`, the new `TourneyMatchRules`); Swift/Kotlin twins (RRFormat ↔ android/net) share test vectors.
- Player-facing text names players by hero name (fallback class), never "P<n>", slots or peer keys. Phone screens are one stacked column (the Arena single-column rule holds for the duel).
- **No commits** (user rule): every task's "Commit" step is replaced by recording a tree id in the ledger (`git write-tree` via the workspace's snapshot script). Never stage `ditto.properties`, `apple/Config/Secrets.xcconfig`, `local.properties`.
- No PixelLab. The phase ends with `tools/build-all.sh` (12 × PASS), `./gradlew :shared:simulate` (gates pass) and a run on the physical lab devices.
- 2v2 matches are phase 7: a running 2v2 tournament shows the existing "later build" line and offers no NEXT MATCH.

## Decisions (rulings made while planning; the spec leaves them to the builder or to later phases)

1. **Shared hub.** `TournamentMatchHost` uses `TableHost.hub` (a second `bind()` throws). TableHost forwards the tournament bodies (field numbers 50–58) to a `tourneyInbox` closure before its own `switch`, so a `TourneyHello` never reaches `HelloSeat` (which would refuse it with `JOIN_REFUSAL_TOURNAMENT`).
2. **Calling a match.** Whenever the tournament runs and no match is `called` or `live`, the host shows **NEXT MATCH**; pressing it writes the next match of `Bracket.next` as `called`. The first match is called the same way after START.
3. **Ready is automatic.** A fighter's phone that sees its match `called` connects, says `TourneyHello`, gets `TourneyWelcome { role: FIGHTER }` and sends `TourneyReady` with no tap. **START MATCH** is enabled when every seat is ready (bots are always ready). START MATCH writes `live` (one write), then a 3 s countdown, then live play.
4. **Bots.** A bot entrant (`FrozenEntrant.bot`) is played by the host inside `MatchRun` with the shared `ArenaBot`, one cast at most every 1500 ms (the phone auto-play cadence, `ArenaClient.autoPlayTick`). Bot-against-bot matches play live like any other. The phone's `RR_AUTOPLAY=1` / `--ez autoPlay true` makes a fighter phone cast with `ArenaBot` too (lab runs).
5. **REPLAY** (`ArenaRoomEnd.REPLAY`): the match goes back to `called` (one write) and the panel says so; fighters stay connected and ready again.
6. **Host relaunch mid-match** (spec: "a match that was live starts again from the beginning"): on re-adopting a running tournament, a `live` match is rewritten to `called`. RESUME as a button, no-show FORFEIT, RESTART MATCH and drop handling beyond "seat kept, hero idle, same slot back on reconnect" are phase 6. Until then the operator's ways out of a stuck match are CANCEL and the `RR_TOURNEY_ADVANCE` switch. Cost if wrong: a no-show at an event stalls the bracket until CANCEL.
7. **Time on the wire is relative.** `TourneyMatch` carries `ms_left` (countdown or match time left at send), never a wall clock, so phones need no clock sync.
8. **Stage.** The match's stage is `ArenaStage.forSeed((Ladder.seedFor(t.seed, "arena:" + matchId) and 0x7fffffff).toInt())` on the host; its id goes in `TourneyMatch.stage_id`, so both phones draw the same one.
9. **No records or claim codes** (phase 8). `TourneyHello.code_hash` is carried and logged only.
10. **Watching** is phase 5: a phone that says hello and isn't in the called/live match gets `TourneyWelcome { role: NONE }` and the host keeps no seat for it.
11. **START is no longer a dead end** once 1v1 plays, so the phase-3 ruling (START visible, documented as lab-only) is retired: guide 09 and STATUS drop the warning for 1v1.
12. **D1 M2 (parked in phase 3)** is fixed here (Task 3): a kept cancelled pick is let go when the phone has a listed RUNNING tournament of its own, because a called match must be on screen.

## Review Focus

1. **A cast from a phone that isn't seated in the live match, a duplicate `cast_id`, or a cast during the countdown** → ignored with a log line, no state change (spec: "dedupes cast ids per player and ignores casts from anyone who is not seated"). Test in Task 4 (`TournamentMatchHostTests`).
2. **A fighter's phone says hello before its match is called, or after it is done** → `TourneyWelcome { role: NONE }`, no seat; when the match is then called, the phone (still connected) is promoted by a fresh hello. Test in Task 4 and the phone twins (Tasks 6, 7).
3. **The host relaunches while a match is live** → the document's match goes back to `called`, the bracket is unchanged, both phones show YOU'RE UP again (a phone on the old countdown or duel goes back to ready on the host's CALLED, or to connecting on a NONE welcome; final fix wave). Test in Task 2 (`MatchTest.relaunchResetsALiveMatchToCalled`), Task 4, and the final fix wave (`calledDuringLiveGoesBackToReady`, `calledDuringCountdownGoesBackToReady`, `noneWelcomeDuringLiveGoesToConnecting` on both twins; `aRelaunchedHostTakesALivePhoneBackToReadyAndPlaysAgain`).
4. **A tie that ends in REPLAY** → the match is not advanced, it is `called` again. Test in Task 2.
5. **A fighter's phone drops mid-match and comes back** → its hero stands idle, the same player id gets the same slot back, its casts count again. Test in Task 4.

---

### Task 1: Messages, fixtures, protocol 10

**Files:**
- Modify: `proto/runeraid/v1/messages.proto` (envelope `oneof body`, new messages)
- Modify: `tools/fixturegen/Sources/fixturegen/Fixtures.swift`
- Regenerate: `proto/fixtures/*` (generated, never edited by hand)
- Modify: `apple/Packages/RRNet/Sources/RRNet/StreamHub.swift:138` (protocolVersion 10 + history comment), `android/net/src/main/kotlin/com/ditto/runeraid/net/StreamHub.kt:631`
- Test: `apple/Packages/RRProto/Tests/RRProtoTests/FixtureTests.swift`, `android/proto/src/test/kotlin/.../FixtureTest.kt`

**Interfaces:**
- Produces (envelope body numbers and fields; exact):
  - `TourneyHello tourney_hello = 50` — `bytes player_id = 1; string tournament_id = 2; uint32 protocol_version = 3; bytes code_hash = 4; string hero_id = 5; bool bot_mode = 6;`
  - `TourneyWelcome tourney_welcome = 51` — `TourneyRole role = 1; uint32 slot = 2; string match_id = 3;` with `enum TourneyRole { TOURNEY_ROLE_NONE = 0; TOURNEY_ROLE_FIGHTER = 1; }`
  - `TourneyMatch tourney_match = 52` — `string match_id = 1; TourneyPhase phase = 2; string stage_id = 3; repeated TourneySeat seats = 4; uint32 ms_left = 5; TourneyOutcome outcome = 6;` with `enum TourneyPhase { TOURNEY_PHASE_UNSPECIFIED = 0; CALLED = 1; COUNTDOWN = 2; LIVE = 3; FINISHED = 4; REPLAY = 5; }` (prefix `TOURNEY_PHASE_` on every value), `message TourneySeat { uint32 slot = 1; bytes player_id = 2; string hero_class = 3; bool ready = 4; bool bot = 5; }`, `message TourneyOutcome { int32 winner_slot = 1; TourneyEnd end = 2; repeated uint32 hp_per_mille = 3; repeated uint32 damage_dealt = 4; }` (`winner_slot` −1 on replay), `enum TourneyEnd { TOURNEY_END_UNSPECIFIED = 0; KNOCKOUT = 1; TIME_HP = 2; TIME_DAMAGE = 3; REPLAY = 4; FORFEIT = 5; }` (prefixed)
  - `TourneyReady tourney_ready = 53` — `string match_id = 1;`
  - `TourneyCast tourney_cast = 54` — `uint64 cast_id = 1; uint32 card_id = 2; uint32 target_slot = 3;`
  - `TourneyAim tourney_aim = 55` — `uint32 card_id = 1; uint32 target_slot = 2; uint32 progress = 3;`
  - `TourneyCastResult tourney_cast_result = 56` — `uint64 cast_id = 1; TourneyCastStatus status = 2;` with `enum TourneyCastStatus { …UNSPECIFIED = 0; OK = 1; NO_POWER = 2; INVALID = 3; NO_TARGET = 4; KNOCKED_DOWN = 5; NOT_LIVE = 6; }` (prefixed `TOURNEY_CAST_`; values 1–5 are the shared `CastStatus` (`rules/Raid.kt:22`) one to one; `NOT_LIVE` is the host's answer outside a live match)
  - `TourneyHit tourney_hit = 57` — `uint32 caster_slot = 1; uint32 target_slot = 2; uint32 card_id = 3; uint32 damage = 4; bool weakness = 5; bool blocked = 6; bool reflected = 7; bool knocked_out = 8; bool poison = 9;` (a poison tick: `poison = true`, `caster_slot` = the hero who applied it, `card_id = 0`)
  - `TourneyState tourney_state = 58` — `string match_id = 1; uint32 ms_left = 2; repeated TourneyHeroState heroes = 3; repeated uint32 hand = 4 [packed = true]; uint32 power_milli = 5; repeated TourneyAimLine aims = 6;` with `message TourneyHeroState { uint32 slot = 1; uint32 hp = 2; uint32 max_hp = 3; string weakness = 4; bool glowing = 5; bool knocked_out = 6; bool shielded = 7; bool reflecting = 8; bool poisoned = 9; bool marked = 10; }`, `message TourneyAimLine { uint32 slot = 1; uint32 card_id = 2; uint32 target_slot = 3; uint32 progress = 4; }` (`hand` / `power_milli` only in a fighter's own copy)
- Directions/topics (spec table): Hello on both topics (like Raid `Hello`), Welcome / Match / Ready / Cast / CastResult / Hit on `rr_ctrl`, Aim and State on `rr_live`.

- [ ] **Step 1:** Add the messages and the envelope fields above; one fixture per new body in `Fixtures.swift` (names `TourneyHello`, `TourneyWelcome_Fighter`, `TourneyWelcome_None`, `TourneyMatch_Called`, `TourneyMatch_Finished`, `TourneyReady`, `TourneyCast`, `TourneyAim`, `TourneyCastResult`, `TourneyHit`, `TourneyHit_Poison`, `TourneyState_Fighter`), with non-default values in every field.
- [ ] **Step 2:** Run `./gradlew :android:proto:test` before regenerating. Expected: FAIL in `everyBodyHasAFixture` (no fixture files yet).
- [ ] **Step 3:** Regenerate fixtures; set protocol 10 on both platforms with the comment line "10: PvP Tournament matches (Tourney* messages 50–58)".
- [ ] **Step 4:** Run `swift run --package-path tools/fixturegen fixturegen --check`, `swift test --package-path apple/Packages/RRProto`, `./gradlew :android:proto:test`. Expected: all PASS.
- [ ] **Step 5:** Record the tree id in the ledger.

### Task 2: Shared match rules (`MatchRun`, `Match`)

**Files:**
- Create: `shared/src/commonMain/kotlin/com/ditto/runeraid/tournament/MatchRun.kt`, `shared/src/commonMain/kotlin/com/ditto/runeraid/tournament/Match.kt`
- Modify: `shared/src/commonMain/kotlin/com/ditto/runeraid/tournament/Ladder.kt` (phone ladder up/now lines), `Registration.kt` (`HostText`, `PhoneText` new fields; `playLater` → `twoVTwoLater`)
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/tournament/MatchRunTest.kt`, `MatchTest.kt`, `LadderTest.kt`

**Interfaces:**
- Consumes: `ArenaRoom` (`rules/ArenaRoom.kt`: `cast`, `tick`, `view`, `drainEvents`, `result`, `forfeit`), `ArenaBot` (`rules/ArenaBot.kt:18`, `pick(hand, powerMilli, hpPerMille, shielded, opponentGlow)`), `Bracket.next` / `Bracket.advance` / `Bracket.champion`, `Ladder.bracketOf`, `Ladder.seedFor`, `TourneyDocs` reader types (`TourneyBracket`, `BracketMatch`, `FrozenEntrant`), `ArenaStage` ids.
- Produces:
  - `class MatchRun(balance: Balance, classIds: List<String>, botSlots: Set<Int>, startMs: Long)` with `fun cast(slot: Int, cardWireId: Int, targetSlot: Int, nowMs: Long): CastStatus` (refuses a bot slot), `fun tick(nowMs: Long)` (drives bots at most every `BOT_CAST_MS = 1500`, then `ArenaRoom.tick`), `fun view(slot: Int, nowMs: Long): ArenaRoomView`, `fun spectatorView(nowMs: Long): ArenaRoomView`, `fun drainEvents(): List<ArenaRoomEvent>`, `val result: ArenaRoomResult?`. `startMs` is when play begins (after the countdown).
  - `object Match`:
    - `fun seats(t: TourneyBracket, matchId: String): List<MatchSeat>?` — `data class MatchSeat(slot: Int, playerId: String, name: String, heroClass: String, bot: Boolean)`; slot 0 = side A, slot 1 = side B; null unless the match exists, both sides are known and the format is 1v1.
    - `fun stageSeed(t: TourneyBracket, matchId: String): Int` — Decision 8.
    - `fun role(t: TourneyBracket, playerId: String): MatchRole` — `sealed class MatchRole { data class Fighter(matchId: String, slot: Int) ; object None }`: Fighter only when that player is seated in a `called` or `live` match.
    - `fun call(t: TourneyBracket): LadderChange?` — the next match of `Bracket.next` set to `called`; null when one is already `called`/`live`, or none is left, or 2v2.
    - `fun goLive(t: TourneyBracket, matchId: String): LadderChange?` (`called` → `live`), `fun replay(t, matchId): LadderChange?` (`live` → `called`), `fun played(t: TourneyBracket, matchId: String, winnerSlot: Int): LadderChange?` (via `Bracket.advance` with `MatchEnd.PLAYED`; sets the champion on the final, as `testAdvance` does), `fun relaunch(t: TourneyBracket): LadderChange?` (every `live` → `called`; null when none).
    - `fun host(t: TourneyBracket, ready: Set<String>, live: MatchLive?, text: HostText): HostMatchPanel?` — `data class MatchLive(msLeft: Long, hpPerMille: List<Int>, countdown: Boolean, outcome: ArenaRoomResult?)`; `data class HostMatchPanel(title: String?, seatLines: List<String>, button: HostMatchButton?, statusLine: String?)`; `enum class HostMatchButton { NEXT_MATCH, START_MATCH, START_MATCH_WAITING }` (WAITING = shown greyed).
    - Reuse `LadderChange` from `Ladder` (same shape as `testAdvance` returns) so the Swift write twin is the existing `Tourney.resultDocument`.
  - `PhoneLadder` gains `up: PhoneUp?` — `data class PhoneUp(matchId: String, live: Boolean, line: String)` set when my match is `called` or `live`; and `nowLine: String?` ("Now playing: …") when someone else's match is `live`.
- Exact text (shared, `HostText` / `PhoneText`; no defaults, as in phase 3):
  - Host: `now = "NOW: {a} against {b}"`, `seatReady = "{name} · ready"`, `seatWaiting = "{name} · not here yet"`, `seatBot = "{name} · bot"`, `nextMatch = "NEXT MATCH"`, `startMatch = "START MATCH"`, `startingIn = "Starting in {n}"`, `liveLine = "{a} {pa}% · {b} {pb}% · {m}:{ss} left"`, `wins = "{name} wins"`, `replayLine = "A tie. The match will be replayed."`, `twoVTwoLater = "2v2 matches come in a later build"` (replaces `playLater`).
  - Phone: `youreUp = "YOU'RE UP"`, `upCalled = "Your match against {name} is next. Stay close to the booth."`, `upLive = "Your match against {name} is on."`, `connecting = "Connecting to the host…"`, `readyWait = "Ready. The host starts the match."`, `startingIn = "Starting in {n}"`, `youWon = "You won!"`, `youLost = "You lost."`, `replayed = "A tie. The match will be replayed."`, `nowPlaying = "Now playing: {a} against {b}"`.

- [ ] **Step 1: Write the failing tests.** `MatchRunTest`: `aBotCastsAtMostEveryBotCastMs` (bot-vs-bot, tick every 100 ms for 10 s: each slot's casts ≤ 7), `aBotSlotRefusesACastFromAPhone`, `twoBotsFinishAMatch` (tick to `matchMs` + 1: `result != null`). `MatchTest`: `seatsPutSideAInSlotZero`, `seatsAreNullForAnUnknownSideOr2v2`, `callPicksBracketNextAndOnlyOne` (a second `call` returns null), `goLiveNeedsCalled`, `playedAdvancesTheWinnerAndCrownsOnTheFinal`, `replayGoesBackToCalledAndDoesNotAdvance` (Review Focus 4), `relaunchResetsALiveMatchToCalled` (Review Focus 3), `roleIsFighterOnlyInACalledOrLiveMatch` (pending / done match → None; Review Focus 2), `stageSeedIsStable` (pin one value), `hostPanelOffersNextMatchWhenNothingIsCalled`, `startMatchIsWaitingUntilEveryPersonIsReady` (bots count as ready), `hostLinesUseHeroNames`. `LadderTest`: `phoneUpWhenMyMatchIsCalled`, `nowPlayingWhenAnotherMatchIsLive`.
- [ ] **Step 2:** Run `./gradlew :shared:jvmTest --tests 'com.ditto.runeraid.tournament.*'`. Expected: FAIL (unresolved `MatchRun`, `Match`).
- [ ] **Step 3:** Implement `MatchRun`, `Match` and the ladder/text additions with the signatures above. Bots pick with `ArenaBot.pick` from their own `view(slot)` and cast at the other slot.
- [ ] **Step 4:** Run `./gradlew :shared:jvmTest :shared:macosArm64Test`. Expected: all PASS.
- [ ] **Step 5:** Record the tree id in the ledger.

### Task 3: Swift write twins, relaunch reset, D1 M2

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRFormat/TourneyResume.swift` (re-adopt calls `relaunch`), `apple/Packages/RRNet/Sources/RRNet/TourneyModel.swift` (`TourneyHostRules` gains `call`, `goLive`, `replay`, `played`, `relaunch`, `matchSeats`, `stageSeed`, `role`, `matchPanel`; `TourneyPhoneRules` gains the `up` / `nowLine` fields), `apple/RuneRaidHost/RuneRaidHostApp.swift` (`SharedTourneyHostRules`), `apple/RuneRaidPlayer/RuneRaidPlayerApp.swift` (`SharedTourneyPhoneRules`)
- Modify: `apple/Packages/RRNet/Sources/RRFormat/TourneyPick.swift`, `android/net/src/main/kotlin/com/ditto/runeraid/net/TourneyPick.kt`
- Test: `apple/Packages/RRNet/Tests/RRFormatTests/TourneyPickTests.swift`, `TourneyResumeTests.swift`, `android/net/src/test/kotlin/com/ditto/runeraid/net/TourneyPickTest.kt`

**Interfaces:**
- Consumes: Task 2's `Match.*` (through the adapters), the existing `Tourney.resultDocument(tournamentID:result:atMs:)` for every `LadderChange` write (call, live, replay, played, relaunch are all a `matches` rewrite).
- Produces: `Tourney.Pick.kept(picked:left:closed:before:listed:mineRunning:)` / Kotlin `kept(picked, left, closed, before, listed, mineRunning)` — `mineRunning`: listed RUNNING tournament ids that hold a live entry of mine. Returns nil when `mineRunning` is not empty and does not contain `picked`; otherwise as today.

- [ ] **Step 1: Write the failing tests** (same vectors on both twins): `keptLetsGoForMyRunningTournament` (picked "b" cancelled, mineRunning {"a"} → nil), `keptKeepsWhenMyRunningIsThePick` (mineRunning {"b"} → "b"), `keptUnchangedWithNoRunning` (mineRunning {} → existing vectors). `TourneyResumeTests.adoptRunningRewritesALiveMatch` (a doc with a `live` match: the adopt decision carries a rewrite).
- [ ] **Step 2:** Run `swift test --package-path apple/Packages/RRNet --filter 'TourneyPick|TourneyResume'` and `./gradlew :android:net:testDebugUnitTest --tests '*TourneyPick*'`. Expected: FAIL.
- [ ] **Step 3:** Implement; wire `mineRunning` in both `TournamentClient`s (`TournamentClient.swift`, android/net `TournamentClient.kt`) where `kept` is called today; the host's adopt path writes `relaunch`'s change before anything else (after the existing hostDocument rewrite).
- [ ] **Step 4:** Run both test suites in full (`swift test --package-path apple/Packages/RRNet`, `./gradlew :android:net:testDebugUnitTest`). Expected: PASS.
- [ ] **Step 5:** Record the tree id.

### Task 4: The host runs a match (`TournamentMatchHost`)

**Files:**
- Create: `apple/Packages/RRNet/Sources/RRNet/TournamentMatchHost.swift`, `apple/Packages/RRNet/Sources/RRNet/TourneyMatchModel.swift` (the `TourneyMatchRules` protocol and its plain Swift snapshots)
- Modify: `apple/Packages/RRNet/Sources/RRNet/TableHost.swift` (`tourneyInbox`, before the `switch` in `handle(_:)` ~l.899), `TournamentHost.swift` (owns the match host; NEXT MATCH / START MATCH entry points; the 2v2 guard; the `RR_TOURNEY_PLAY` switch), `apple/RuneRaidHost/RuneRaidHostApp.swift` (`SharedTourneyMatchRules` wrapping `MatchRun`)
- Modify: `apple/Packages/RRNet/Sources/RRFormat/TourneySwitch.swift` (parse `RR_TOURNEY_PLAY=auto`)
- Test: `apple/Packages/RRNet/Tests/RRNetTests/TournamentMatchHostTests.swift` (create the test target folder if RRNet has none; follow the package's existing test layout), `RRFormatTests/TourneySwitchTests.swift`

**Interfaces:**
- Consumes: Task 1 messages, Task 2 rules via `TourneyHostRules` (Task 3) and `TourneyMatchRules`, `TableHost.hub`, `StreamHub.send(_:to:on:)`, `hub.state.peers`, `TournamentSync.write`.
- Produces:
  - `public protocol TourneyMatchRules: AnyObject { func begin(classIds: [String], botSlots: Set<Int>, startMs: Int64); func cast(slot: Int, card: Int, target: Int, nowMs: Int64) -> TourneyCastStatus; func tick(nowMs: Int64); func view(slot: Int, nowMs: Int64) -> TourneyRoomSnapshot; func drainEvents() -> [TourneyRoomEvent]; var result: TourneyRoomResult? { get } }` (snapshots mirror `ArenaRoomView` / `ArenaRoomEvent` / `ArenaRoomResult`).
  - `@MainActor @Observable final class TournamentMatchHost` with `init(table: TableHost, rules: TourneyHostRules, makeRoom: () -> TourneyMatchRules, write: (doc) async -> Bool)`, `var panel: TourneyHostMatchPanel?`, `func nextMatch()`, `func startMatch()`, `func stop()`.
  - `TableHost.tourneyInbox: ((HubMessage) -> Void)?` — called for envelope bodies 50–58; TableHost does nothing else with them.
  - `TourneySwitch.play(env) -> Bool` (`RR_TOURNEY_PLAY=auto`: press NEXT MATCH whenever it shows and START MATCH once every seat is ready, through the whole tournament; logged).
- Behaviour pinned here (the rest is the builder's): hello → `Match.role` → Welcome (fighter: remember peer key ↔ player id ↔ slot; same player id keeps its slot on a new peer key); Ready marks the seat; START MATCH: write `goLive`, then `TourneyMatch(COUNTDOWN, ms_left)` each second for `countdownMs`, then `begin(... startMs: now)` and `LIVE`; a 20 Hz loop ticks the room, sends each fighter its own `TourneyState` at 10 Hz on `rr_live` and every event as `TourneyHit` on `rr_ctrl`; a cast is applied only from the seated peer of a live match, deduped by the last 64 `cast_id`s per player, answered with `TourneyCastResult`; on `result`: REPLAY → write `replay`, send `TourneyMatch(REPLAY)`; else write `played`, send `TourneyMatch(FINISHED, outcome)`, and the panel offers NEXT MATCH (or shows the champion on the final). Writes go through the same write/CANCEL guards phase 3 uses (`rewriteLanded` / `cancelAgain`): CANCEL during a match stops the room and wins.

- [ ] **Step 1: Write the failing tests** with a fake hub/sender and a fake `TourneyMatchRules`: `helloFromAFighterGetsItsSlot`, `helloBeforeTheCallGetsNone` (Review Focus 2), `startMatchNeedsEveryPersonReady`, `castFromAnUnseatedPeerIsIgnored`, `duplicateCastIdIsIgnored`, `castDuringCountdownIsIgnored` (Review Focus 1), `aReturningFighterGetsTheSameSlot` (Review Focus 5), `replayWritesCalledAgain`, `finishWritesPlayedAndOffersNextMatch`, `cancelDuringALiveMatchStopsIt`, `tableHostForwardsTourneyBodiesAndNeverSeatsThem`. `TourneySwitchTests.playAutoParses`.
- [ ] **Step 2:** Run `swift test --package-path apple/Packages/RRNet --filter 'TournamentMatchHost|TourneySwitch'`. Expected: FAIL.
- [ ] **Step 3:** Implement as pinned above; `SharedTourneyMatchRules` wraps `MatchRun` the way `SharedRaidRules` wraps `RaidRoom`.
- [ ] **Step 4:** Run `swift test --package-path apple/Packages/RRNet` and build the host for the iOS simulator (AGENTS.md "Build host (iPad sim)"). Expected: PASS, BUILD SUCCEEDED.
- [ ] **Step 5:** Record the tree id.

### Task 5: Host screens for a match

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRNet/HostTournamentViews.swift` (`HostTournamentControls.running` ~l.226: replace the `playLater` line with the match panel; the booth detail `HostTournamentBoardView.content` ~l.400: the panel's title and live line above `HostBracketView`)
- Modify: `apple/Packages/RRNet/Sources/RRNet/HostLadderView.swift` (the `called` / `live` match box marked: a gold outline for live, "UP" tag for called)

**Interfaces:**
- Consumes: `TournamentMatchHost.panel`, `nextMatch()`, `startMatch()` (Task 4), Task 2 text.
- Produces: no new API.

- [ ] **Step 1:** Sidebar while running (1v1): `panel.title`, one line per seat (`seatLines`), the button (`NEXT MATCH` / `START MATCH`, greyed with the waiting seats listed for `START_MATCH_WAITING`), `statusLine` (countdown, live line, winner, replay). 2v2: the `twoVTwoLater` line and no button. The frozen rows and CANCEL stay as in phase 3.
- [ ] **Step 2:** Screenshot on an iPad simulator host (never the Mac host near the lab, per the build-and-test skill) with `RR_TOURNEY=1v1 RR_TOURNEY_BOTS=8 RR_TOURNEY_START=1 RR_TOURNEY_PLAY=auto`: NEXT MATCH, a bot match live (line ticking, box outlined), a result, the champion. Expected: hero names only, no overlap at the iPad's smallest sidebar width.
- [ ] **Step 3:** Build the host for the iOS simulator and macOS. Expected: BUILD SUCCEEDED.
- [ ] **Step 4:** Record the tree id.

### Task 6: The Apple phone plays its match

**Files:**
- Create: `apple/Packages/RRNet/Sources/RRNet/TourneyMatchClient.swift`, `apple/Packages/RRNet/Sources/RRNet/DuelModel.swift`
- Modify: `apple/Packages/RRNet/Sources/RRNet/ArenaView.swift` (`ArenaDuelView` ~l.131 takes `any DuelModel` instead of `ArenaClient`), `ArenaClient.swift` (conforms to `DuelModel`, no behaviour change), `TournamentClient.swift` (starts/stops the match client from `ladder.up`), `TournamentLadderView.swift` (YOU'RE UP card, connecting/ready/countdown lines, the duel, the result card, then the ladder; `nowLine`)
- Test: `apple/Packages/RRNet/Tests/RRNetTests/TourneyMatchClientTests.swift`

**Interfaces:**
- Consumes: Task 1 messages, `ladder.up` (Task 3 adapter), `Tourney.TournamentDoc.hostPeerKey`, `TableClient.currentCodeHash()`-style hashing (`Stats.ClaimCode.digest(of:)` of the claim book's next code) for `code_hash`, `ArenaStage` (by `stage_id`), `ArenaBotRules` for `RR_AUTOPLAY`.
- Produces:
  - `@MainActor public protocol DuelModel: AnyObject, Observable` with the members `ArenaDuelView` reads today (`phase`-derived `isLive`, `me`, `opponent`, `lastHitTaken`, `lastResult`, `secondsLeft`, `stage`, `teammates`, `otherOpponents`, `catalogCards`) and `cast(_:)`, `aim(...)`, `endAim()`. The builder fixes the exact member list from `ArenaDuelView`'s current reads; `ArenaClient` keeps its own names by conforming.
  - `@MainActor @Observable final class TourneyMatchClient: DuelModel` with `enum Step { connecting, ready, countdown(secondsLeft: Int), live, finished(won: Bool), replay }`, `func start(tournamentID: String, matchID: String, hostPeerKey: String, playerID: Data, heroID: String)`, `func stop()`.
- Hub rule: the client makes a `.player` `StreamHub`, binds it only while `ladder.up` is set, and closes it on `stop()` (a topic binds once per process: log and show the `connecting` line if `bind()` throws). It sends `TourneyHello` on both topics on connect and again whenever `ladder.up` changes match id; `TourneyReady` after a FIGHTER welcome; it never sends a cast unless the last `TourneyMatch` phase is LIVE.

- [ ] **Step 1: Write the failing tests** with a fake hub: `helloOnConnectThenReadyAfterFighterWelcome`, `noneWelcomeSendsNoReady`, `castOnlyWhileLive`, `stateUpdatesMeAndOpponent` (a `TourneyState` with my `hand`/`power_milli` drives `me`), `finishedShowsWonForMySlot`, `replayGoesBackToReady`, `aNewMatchIdSendsANewHello` (Review Focus 2).
- [ ] **Step 2:** Run `swift test --package-path apple/Packages/RRNet --filter TourneyMatchClient`. Expected: FAIL.
- [ ] **Step 3:** Implement; refactor `ArenaDuelView` onto `DuelModel` without changing the Arena's look (compare a `RR_ARENA_MOCK=2v2` screenshot before and after).
- [ ] **Step 4:** Run `swift test --package-path apple/Packages/RRNet`; build the player for the iOS simulator and macOS. Smoke on simulators: iPad simulator host (`RR_TOURNEY=1v1 RR_TOURNEY_BOTS=7 RR_TOURNEY_START=1 RR_TOURNEY_PLAY=auto`, `RR_TRANSPORTS=ble RR_TCP_LISTEN=4040 RR_TCP_LISTEN_LOCAL=1`) and one iPhone simulator player (`RR_TOURNEY=register RR_AUTOPLAY=1 RR_TCP_CONNECT=127.0.0.1:4040 RR_TRANSPORTS=ble`). Expected: YOU'RE UP → countdown → duel (one column) → result → ladder, through to the champion line or "You're out".
- [ ] **Step 5:** Record the tree id.

### Task 7: The Android phone plays its match

**Files:**
- Create: `android/net/src/main/kotlin/com/ditto/runeraid/net/TourneyMatchClient.kt`, `android/net/src/main/kotlin/com/ditto/runeraid/net/DuelSource.kt`
- Modify: `android/net/.../ArenaClient.kt` (implements `DuelSource`, no behaviour change), `android/net/.../TournamentClient.kt` (starts/stops the match client from `UiState.ladder.up`), `android/app/src/main/kotlin/com/ditto/runeraid/android/MainActivity.kt` (`ArenaDuel` ~l.3448 takes a `DuelSource`), `android/app/.../TournamentScreens.kt` (YOU'RE UP, lines, duel, result, `nowLine`)
- Test: `android/net/src/test/kotlin/com/ditto/runeraid/net/TourneyMatchClientTest.kt`

**Interfaces:**
- Consumes: as Task 6, Kotlin side (`ArenaRoomView`'s `ArenaHeroView` is already the shared type Android's duel uses; `ArenaBot` directly for `--ez autoPlay true`).
- Produces: `interface DuelSource { val duel: StateFlow<DuelUi>; fun cast(cardWireId: Int); fun aim(cardWireId: Int, progress: Float); fun endAim() }` with `data class DuelUi(live: Boolean, me: ArenaHeroView?, opponent: …, lastHitTaken: …, lastResult: …, secondsLeft: Int, stage: ArenaStage?, teammates: …, otherOpponents: …)` — the builder copies the field types from `ArenaClient.UiState`; `class TourneyMatchClient : DuelSource` with `sealed class Step { Connecting; Ready; Countdown(secondsLeft: Int); Live; Finished(won: Boolean); Replay }`, `fun start(tournamentId, matchId, hostPeerKey, playerId: ByteArray, heroId)`, `fun stop()`. Same hub rule and the same test vectors as Task 6.

- [ ] **Step 1: Write the failing tests:** the seven names of Task 6, Kotlin spelling.
- [ ] **Step 2:** Run `./gradlew :android:net:testDebugUnitTest --tests '*TourneyMatchClient*'`. Expected: FAIL.
- [ ] **Step 3:** Implement; `ArenaDuel` moves onto `DuelSource` with no visual change (compare `--es arenaMock 2v2` before and after on a physical phone).
- [ ] **Step 4:** Run `./gradlew :android:net:testDebugUnitTest :android:app:assembleDebug :android:app:assembleRelease`. Expected: PASS, both builds succeed.
- [ ] **Step 5:** Record the tree id.

### Task 8: Docs, skills, findings

**Files:**
- Modify: `AGENTS.md` (the `RR_TOURNEY_PLAY=auto` switch; the "Tournament bracket (phase 3)" paragraph gains a phase-4 sentence: matches, messages 50–58, protocol 10, `TournamentMatchHost` on TableHost's hub), `docs/guide/03-networking.md` (the Tourney messages and their topics, the shared hub, the phone's match hub), `05-game-rules.md` (`MatchRun`, `Match`, REPLAY, relaunch), `06-game-flow-and-screens.md` (host panel, YOU'RE UP, the duel driven by the host), `02-tools-testing-and-art.md` (the new switch and a lab recipe for a whole 1v1 tournament), `09` (drop the 1v1 START warning, Decision 11), the four `rune-raid-*` skills, `docs/skill-findings/FINDINGS.md` (phase 4 summary or "none found"), the spec (a dated note for Decisions 1–12), `docs/STATUS.md` (phase-4 entry).

- [ ] **Step 1:** Write the updates; every new switch and message appears in AGENTS.md, guide 02/03 and the build-and-test / networking skills.
- [ ] **Step 2:** Run `tools/build-all.sh` and `./gradlew :shared:simulate`. Expected: 12 × PASS; every gate passes, `docs/balance-sim.md` header reverted if only its date changed.
- [ ] **Step 3:** Record the tree id.

### Task 9: A whole 1v1 tournament on the physical lab

**Files:**
- Modify: `docs/STATUS.md` (results), the workspace's `task-9-report.md`

- [ ] **Step 1:** Install the final build on the physical iPad mini host, the iPhone 11, iPhone 14, Pixel 10, Pixel 6a, Pixel 6 (and the Fold5 / Pixel 10a when reachable); back up each device's app state first.
- [ ] **Step 2:** A 1v1 tournament of 8: the real phones registered, bots for the rest; the iPad driven by launch switches (`RR_TOURNEY=1v1 RR_TOURNEY_BOTS=… RR_TOURNEY_START=1 RR_TOURNEY_PLAY=auto`), at least one phone played by hand and the rest with `RR_AUTOPLAY=1` / `--ez autoPlay true`; one phone Bluetooth only. Expected: every match plays to a result written in the document, the ladders move, a champion; YOU'RE UP and the duel appear on each fighter in one column with hero names.
- [ ] **Step 3:** Relaunch the host during a live match. Expected: the match goes back to called, both phones show YOU'RE UP, it replays from the start (Review Focus 3).
- [ ] **Step 4:** Drop one fighter's Wi-Fi/Bluetooth for 10 s mid-match. Expected: its hero idles, it reconnects to the same slot and its casts count (Review Focus 5).
- [ ] **Step 5:** Update STATUS with what ran where ("not verified on hardware" for anything else); leave every device as found; the iPad host ends launched with only `RR_HOST_CODE=LABX`, in RAID, nothing open.
