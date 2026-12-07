# PvP Tournament phase 5 (Watching) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Registered players who aren't fighting can press WATCH and follow the current match live on their phone, read-only, up to a spectator cap that never costs the fighters their place; the host's booth screen shows the live match big; a phone whose match is called vibrates and plays a sound.

**Architecture:** The phase-4 match engine gains spectators. A phone that says `TourneyHello { watch: true }` and isn't seated gets `TourneyWelcome { role: SPECTATOR }` while the cap has room (else `role: NONE, full: true`), then receives the same `TourneyMatch` and `TourneyHit` as the fighters and a hand-less `TourneyState` at 5 Hz. The phones reuse their phase-4 match client (one hub per process) in a watch mode and draw the duel screen read-only. The host core also publishes a `TourneyWatchFeed` (the same shape the spectator phone builds from messages), which a new SwiftUI booth view draws big. Every new line of text is shared Kotlin (`Watch`, `PhoneText`, `HostText`).

**Tech Stack:** Kotlin Multiplatform (`shared/`), Swift/SwiftUI (RRFormat, RRNet, both Apple apps), Jetpack Compose (android/app, android/net), protobuf (swift-protobuf + Wire), Ditto 5.2.0 Data Streams.

**Spec:** `docs/superpowers/specs/2026-11-25-pvp-tournament-design.md` ("Watching", "Built for a conference booth", "Screens", "Phases": phase 5). Phase 4's plan (`docs/superpowers/plans/2026-11-29-pvp-tournament-phase-4.md`) holds the match engine this builds on; `docs/tournament-fanout.md` holds the phase-0 measurements.

## Global Constraints

- Ditto 5.2.0, small-peers mode, offline license; Data Streams as in AGENTS.md. Load `data-streams`, `swift-sdk`, `kotlin-sdk` before Ditto code; a skill gap or failure becomes `docs/skill-findings/SF-###.md` plus a `// SKILL-FINDING SF-###:` marker.
- Stream messages only in `proto/runeraid/v1/messages.proto`; fixtures regenerated, `fixturegen --check` passes; protocol **10 → 11** on both (`StreamHub.protocolVersion`, `StreamHub.PROTOCOL_VERSION`) with the history line "11: PvP Tournament watching (TOURNEY_ROLE_SPECTATOR, TourneyHello.watch, TourneyWelcome.full)". Balance version stays **7**.
- Every rule and player-facing line is shared Kotlin; Swift reaches it only through the adapters (`TourneyHostRules`, `TourneyPhoneRules`); RRFormat ↔ android/net twins share test vectors. RRNet has no test target: testable logic goes in RRFormat.
- Player-facing text names players by hero name (fallback class), never "P<n>", slots or peer keys. Phone screens are one stacked column; the booth view (host) may use the iPad's width.
- **Fighters always get their place.** A spectator never takes a fighter's stream, seat or send budget (spec "Watching").
- **No commits** (user rule): each "record the tree id" step is the workspace snapshot script. Never stage `ditto.properties`, `apple/Config/Secrets.xcconfig`, `local.properties`.
- No PixelLab: WATCH uses the existing button frame with no new icon (`tourney_watch` stays unmade until art is approved). The phase ends with `tools/build-all.sh` (12 × PASS), `./gradlew :shared:simulate` and a run on the physical lab devices.

## Decisions (rulings made while planning)

1. **Who may watch:** a frozen entrant (not a bot) of the running 1v1 tournament who is not seated in the called or live match, knocked out or not (spec: "Out of the tournament: the ladder and WATCH stay"). Visitors who never registered watch the booth screen. Cost if wrong: a passer-by can't watch on their phone.
2. **WATCH shows** on the ladder while a match is called or live and mine is not. A phone that is watching **keeps watching from match to match** until STOP WATCHING, Back, or its own match is called. After its own match it goes back to the ladder (one tap to watch again). Cost: one more tap after a loss.
3. **The cap:** `TourneyMatchCore.defaultWatchCap = 4` spectators (fighters not counted), overridable per launch with `RR_TOURNEY_WATCH_CAP=<n>` (host, 0–40; 0 turns watching off). Task 8 measures the iPad host on the lab and sets the final default, recorded in `docs/tournament-fanout.md`. No System Configuration field. Cost: staff can't change it without a launch switch.
4. **Spectators get State at 5 Hz** (every other fighter State), with no hand or power; `TourneyMatch` and `TourneyHit` as the fighters get them. This halves the extra load each spectator adds.
5. **Full:** `TourneyWelcome { role: NONE, full: true }`; the phone shows "Watching is full. We'll keep trying." with the ladder's now line, and says hello again every `watchRetryMs = 15_000` while the watch screen is open. A spectator whose `rr_ctrl` closes (STOP WATCHING closes the hub) frees its place at once. No live score in the document (it would add a sync write per few seconds). Cost: a phone on the full line sees no HP.
6. **One hub, two modes.** The phone's phase-4 `TourneyMatchClient` gets a watch mode on the same `.player` hub (a topic binds once per process). My match being called switches it to fighter mode with a new hello (`watch: false`); the host then moves that peer from spectators to its seat.
7. **The phone's watch screen is the duel screen read-only:** side A's hero in the party card (bottom), side B as the opponent (top), no hand (the row shows "Watching: {a} against {b}"), the Message card shows the newest neutral hit line, a STOP WATCHING button under the party card. No drag, tap or aim. Back (iOS back button, Android Back) stops watching and shows the ladder; it is not blocked.
8. **The booth view** (host detail view) shows the match big while it is counting down, live, or showing its result until NEXT MATCH: the stage art across the top, the two heroes side by side (portrait, name, class, HP bar and numbers, status chips), the clock, a "Starting in {n}" / "{name} wins" / replay banner, and the last 3 hit lines. Between matches it shows the bracket as today. SwiftUI, not SpriteKit (spec "Left to the builder"). Cost: no animated hits on the booth screen.
9. **The call alert:** when YOU'RE UP appears for a new match id (from the ladder, the tournament screen or while watching), the phone vibrates once and plays the system notification sound; never twice for the same match id (a REPLAY doesn't alert again). Phase 4's connect-only-while-the-tournament-screen-is-open rule stays, so the alert needs the app on the Tournament screen. Cost: a phone in a pocket on another screen isn't alerted.
10. **Hit lines are shared text** (`Watch.hitLine`), used by the spectator phone and the booth view. The fighter's own duel lines stay as phase 4 left them (phase-4 ruling 11).
11. **Lab switches:** `RR_TOURNEY_WATCH=1` (Apple phone) / `--ez tourneyWatch true` (Android): press WATCH whenever it shows, so phones nobody can tap can watch in a lab run.
12. **Phase-4 cleanup folded in:** the iPhone's countdown HP uses `Balance.forTournament()` numbers like Android (Task 5).

## Review Focus

1. **A phone that is watching when its own match is called** → it becomes a fighter on the same peer, leaves the spectator list and never counts against the cap; its seat works as in phase 4. Tests: Task 3 `aWatcherWhoseMatchIsCalledBecomesAFighter`; Tasks 5/6 `upWhileWatchingSwitchesToFighter`.
2. **The cap is full, then a spectator leaves** → the waiting phone gets in on its next hello; a full phone is never sent State. Tests: Task 3 `capFullAnswersNoneFull`, `aClosedSpectatorFreesItsPlace`; Tasks 5/6 `fullRetriesAfterWatchRetryMs`.
3. **A spectator sends a cast or an aim** (a changed app) → ignored with a log line, no state change. Test: Task 3 `castFromASpectatorIsIgnored`.
4. **The host relaunches or goes silent while a phone watches** → the phone shows connecting and says hello again; it is a spectator again once the host is back, with no tap. Tests: Tasks 5/6 `noneWelcomeWhileWatchingGoesToConnecting`, `silenceWhileWatchingGoesToConnecting`.
5. **A match ends while phones watch, and the next is called** → spectators see the winner for `resultMs`, then the waiting line, then the next match's CALLED, countdown and duel, without reconnecting. Tests: Task 3 `spectatorsGetTheNextMatchCalled`; Tasks 5/6 `watchingFollowsTheNextMatch`.

---

### Task 1: Messages, fixtures, protocol 11

**Files:**
- Modify: `proto/runeraid/v1/messages.proto`, `tools/fixturegen/Sources/fixturegen/Fixtures.swift`; regenerate `proto/fixtures/*`
- Modify: `apple/Packages/RRNet/Sources/RRNet/StreamHub.swift` (protocolVersion), `android/net/src/main/kotlin/com/ditto/runeraid/net/StreamHub.kt` (PROTOCOL_VERSION)

**Interfaces:**
- Produces (exact): `enum TourneyRole { TOURNEY_ROLE_NONE = 0; TOURNEY_ROLE_FIGHTER = 1; TOURNEY_ROLE_SPECTATOR = 2; }`; `TourneyHello` gains `bool watch = 7;` (true: this phone asks to watch); `TourneyWelcome` gains `bool full = 4;` (with `role: NONE`: the spectator cap is full). A spectator's `TourneyState` leaves `hand` and `power_milli` empty (comment updated). `TourneyWelcome.match_id` for a spectator is the called/live match, "" when none.

- [ ] **Step 1:** Edit the proto and comments; add fixtures `TourneyHello_Watch`, `TourneyWelcome_Spectator`, `TourneyWelcome_Full`, `TourneyState_Spectator` (non-default values in every field they set).
- [ ] **Step 2:** Run `./gradlew :android:proto:test` before regenerating. Expected: FAIL (`everyBodyHasAFixture` or the fixture count).
- [ ] **Step 3:** Regenerate; protocol 11 on both with the history line from Global Constraints.
- [ ] **Step 4:** Run `swift run --package-path tools/fixturegen fixturegen --check`, `swift test --package-path apple/Packages/RRProto`, `./gradlew :android:proto:test`. Expected: PASS.
- [ ] **Step 5:** Record the tree id.

### Task 2: Shared watch rules and text

**Files:**
- Create: `shared/src/commonMain/kotlin/com/ditto/runeraid/tournament/Watch.kt`
- Modify: `shared/.../tournament/Match.kt` (`MatchSeat` gains `portraitId`; `canWatch`), `Ladder.kt` (`PhoneLadder.canWatch`), `Registration.kt` (`PhoneText`, `HostText` fields)
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/tournament/WatchTest.kt`, `MatchTest.kt`, `LadderTest.kt`

**Interfaces:**
- Produces:
  - `data class MatchSeat(slot, playerId, name, heroClass, portraitId: String, bot)` (portrait from the frozen entrant; "" when none).
  - `Match.canWatch(t: TourneyBracket, playerId: String): Boolean` — Decision 1 (1v1, running, a frozen non-bot entrant, not seated in the called/live match).
  - `PhoneLadder.canWatch: Boolean` — Decision 2 (a match is called or live, mine is not, `Match.canWatch`).
  - `data class WatchHit(caster: Int, target: Int, card: Int, damage: Int, weakness: Boolean, blocked: Boolean, reflected: Boolean, knockedOut: Boolean, poison: Boolean, selfCast: Boolean)`; `object Watch { fun hitLine(hit: WatchHit, casterName: String, targetName: String, cardName: String, text: WatchText): String }`.
  - `data class WatchText(hit, weak, blocked, reflected, poison, self, knockout)` with exact copy: `hit = "{caster} hits {target} with {card}: {n}"`, `weak = "{line} Weak spot!"`, `blocked = "{target} blocks {caster}'s {card}"`, `reflected = "{target} reflects {caster}'s {card}"`, `poison = "Poison hurts {target}: {n}"`, `self = "{caster} casts {card}"`, `knockout = "{target} is knocked out!"`. Order: knockedOut → knockout; selfCast → self; poison → poison; blocked → blocked; reflected → reflected; else hit, wrapped by `weak` when `weakness`.
  - `PhoneText` gains `watch = "WATCH"`, `stopWatching = "STOP WATCHING"`, `watchFull = "Watching is full. We'll keep trying."`, `watchWaiting = "No match is on. The next one starts soon."`, `watchingRow = "Watching: {a} against {b}"`, `watchWins = "{name} wins!"`. `HostText` gains `boothWins = "{name} wins!"`. (`startingIn`, `replayed`, `connecting` are reused.)

- [ ] **Step 1: Write the failing tests.** `WatchTest`: `hitLineNamesBothHeroes`, `weakSpotWrapsTheHitLine`, `knockoutWinsOverEveryOtherFlag`, `poisonAndSelfCastLines`, `blockedAndReflectedLines`. `MatchTest`: `canWatchAKnockedOutEntrant`, `cannotWatchMyOwnCalledMatch`, `botsAndStrangersCannotWatch`, `seatsCarryThePortrait`. `LadderTest`: `canWatchOnlyWhileAnotherMatchIsCalledOrLive`.
- [ ] **Step 2:** Run `./gradlew :shared:jvmTest --tests 'com.ditto.runeraid.tournament.*'`. Expected: FAIL (unresolved `Watch`, `canWatch`).
- [ ] **Step 3:** Implement; update every `MatchSeat`, `PhoneText` and `HostText` construction site (Swift adapters in `RuneRaidHostApp.swift` / `RuneRaidPlayerApp.swift`, Android `TournamentScreens.kt` / wherever the texts are built) so the apps still build.
- [ ] **Step 4:** Run `./gradlew :shared:jvmTest :shared:macosArm64Test :android:app:assembleDebug`. Expected: PASS.
- [ ] **Step 5:** Record the tree id.

### Task 3: The host serves spectators (`TourneyMatchCore`)

**Files:**
- Create: `apple/Packages/RRNet/Sources/RRFormat/TourneyWatch.swift` (`TourneyWatchFeed`, `TourneyWatchHit`, `TourneyWatchPhase`)
- Modify: `apple/Packages/RRNet/Sources/RRFormat/TourneyMatchCore.swift`, `TourneyMatchModel.swift` (`TourneyMatchSeat.portraitId`; `TourneyMatchBracket.canWatch(playerID:)`), `TourneySwitch.swift` (`watchCap`), `apple/Packages/RRNet/Sources/RRNet/TournamentMatchHost.swift`, `TourneyModel.swift` (`TourneyHostRules.canWatch`, `watchLine`), `TournamentHost.swift` (applies `RR_TOURNEY_WATCH_CAP`), `apple/RuneRaidHost/RuneRaidHostApp.swift` (adapter)
- Test: `apple/Packages/RRNet/Tests/RRFormatTests/TourneyMatchCoreTests.swift`, `TourneySwitchTests.swift`

**Interfaces:**
- Consumes: Task 1 fields, Task 2 `Match.canWatch`, `MatchSeat.portraitId`, `Watch.hitLine` (through the adapter).
- Produces:
  - `public enum TourneyWatchPhase: Equatable { case waiting, called, countdown, live, finished(winnerSlot: Int), replay }`; `public struct TourneyWatchHit: Equatable { seq: Int; caster, target, card, damage: Int; weakness, blocked, reflected, knockedOut, poison, selfCast: Bool }`; `public struct TourneyWatchFeed: Equatable { matchID: String; phase: TourneyWatchPhase; msLeft: Int64; heroes: [Int: TourneyHeroSnapshot]; hits: [TourneyWatchHit] /* newest first, at most 6 */ }`.
  - `TourneyMatchCore`: `public static let defaultWatchCap = 4`, `public var watchCap: Int`, `public private(set) var watcherCount: Int`, `public private(set) var feed: TourneyWatchFeed?` (nil when no match is called/live and no result is shown).
  - `TourneySwitch.watchCap(_ value: String?) -> Int?` (`RR_TOURNEY_WATCH_CAP`, 0…40, else nil and a log line).
  - `TourneyHostRules.watchLine(_ hit: TourneyWatchHit, casterName: String, targetName: String, cardName: String) -> String`.
- Behaviour pinned (the rest is the builder's): a hello with `watch` from a player seated in the active match is a fighter hello (the flag is ignored; Review Focus 1). Otherwise, with `bracket.canWatch`: already a spectator or `watcherCount < watchCap` → remembered (peer → player), `TourneyWelcome { SPECTATOR, match_id }` and, if a match is active, the current `TourneyMatch`; else `TourneyWelcome { NONE, full: true }`. A hello without `watch` from a spectator peer removes it. Spectators whose `rr_ctrl` is not in `connected()` are dropped at each step. They survive `resetMatch`; when a new match becomes active they get its `TourneyMatch(CALLED)`. `sendMatch` and `forward` go to fighters and spectators; `sendStates` sends spectators the slot −1 view (no hand, no power) on every other state step. A cast or aim from a spectator peer is ignored with a log line. `feed` follows the room (heroes, ms left, phase, last 6 hits) for the booth view.

- [ ] **Step 1: Write the failing tests** (fake send/connected, fake rules, as the phase-4 tests do): `aWatchHelloGetsSpectator`, `capFullAnswersNoneFull`, `aClosedSpectatorFreesItsPlace` (Review Focus 2), `aWatcherWhoseMatchIsCalledBecomesAFighter` (Review Focus 1), `castFromASpectatorIsIgnored` (Review Focus 3), `spectatorStateHasNoHandAndComesAtHalfRate`, `spectatorsGetHitsAndTheMatchPhases`, `spectatorsGetTheNextMatchCalled` (Review Focus 5), `aWatchHelloFromAStrangerGetsNone`, `capZeroTurnsWatchingOff`, `feedFollowsTheLiveRoom`. `TourneySwitchTests.watchCapParses` (`"6"` → 6, `"0"` → 0, `"41"`, `"x"`, nil → nil).
- [ ] **Step 2:** Run `swift test --package-path apple/Packages/RRNet --filter 'TourneyMatchCore|TourneySwitch'`. Expected: FAIL.
- [ ] **Step 3:** Implement; `TournamentHost` sets `watchCap` from the switch at launch (logged `RR_TOURNEY_WATCH_CAP: n`).
- [ ] **Step 4:** Run `swift test --package-path apple/Packages/RRNet`; build the host for the iOS simulator. Expected: PASS, BUILD SUCCEEDED.
- [ ] **Step 5:** Record the tree id.

### Task 4: The booth view (host)

**Files:**
- Create: `apple/Packages/RRNet/Sources/RRNet/HostDuelView.swift`
- Modify: `apple/Packages/RRNet/Sources/RRNet/HostTournamentViews.swift` (`HostTournamentBoardView.content`: `HostDuelView` while `core.feed` is set, the bracket otherwise)

**Interfaces:**
- Consumes: `TourneyMatchCore.feed` (Task 3), `TourneyHostRules.matchSeats` (names, classes, portraits), `stageSeed` → `ArenaStage.forSeed`, `watchLine`, `HostText.startingIn` / `boothWins` / `replayLine`, the Arena's art (`ArenaArtView`, portraits, `Palette`, `.px` fonts).
- Produces: `struct HostDuelView: View` with `init(feed: TourneyWatchFeed, seats: [TourneyMatchSeat], stage: ArenaStage, catalog: RaidCatalog?, line: (TourneyWatchHit) -> String, text: HostText-derived strings)` (the builder fixes how text is passed, following `HostTournamentBoardView`).

- [ ] **Step 1:** Lay out Decision 8 (landscape iPad and Mac; on a narrow window the two heroes stack). The winner's panel gets a gold border on `finished`.
- [ ] **Step 2:** Screenshot on an iPad simulator host with `RR_TOURNEY=1v1 RR_TOURNEY_BOTS=8 RR_TOURNEY_START=1 RR_TOURNEY_PLAY=auto`: countdown, live with hit lines, a result, then the bracket after NEXT MATCH. Expected: hero names only, nothing clipped at the iPad's portrait width.
- [ ] **Step 3:** Build the host for the iOS simulator and macOS. Expected: BUILD SUCCEEDED.
- [ ] **Step 4:** Record the tree id.

### Task 5: The Apple phone watches

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRFormat/TourneyMatchClientCore.swift` (watch mode), `TourneySwitch.swift` (`RR_TOURNEY_WATCH`), `TourneyPick.swift` or a new `RRFormat/TourneyCall.swift` (`Tourney.CallAlert`)
- Modify: `apple/Packages/RRNet/Sources/RRNet/TourneyMatchClient.swift`, `DuelModel.swift` (`spectating`, `watchLine`, `partyLook`), `ArenaView.swift` (`ArenaDuelView` read-only when `spectating`), `TournamentClient.swift` (`watching`, call alert), `TournamentLadderView.swift` (WATCH, the watch screen, STOP WATCHING, the full and waiting lines), `TourneyModel.swift` (`TourneyPhoneRules.watchLine`, `canWatch` field), `apple/RuneRaidPlayer/RuneRaidPlayerApp.swift` (adapter), the countdown HP from `forTournament` (Decision 12)
- Test: `apple/Packages/RRNet/Tests/RRFormatTests/TourneyMatchClientCoreTests.swift`, `TourneyCallTests.swift`, `TourneySwitchTests.swift`

**Interfaces:**
- Consumes: Tasks 1–3.
- Produces:
  - `TourneyMatchStep` gains `.watching` and `.watchFull`; `TourneyMatchClientCore.watch(tournamentID: String, playerID: Data, heroID: String, codeHash: Data)` (hello with `watch: true`; nothing if already watching that tournament), `public private(set) var feed: TourneyWatchFeed?` built from `TourneyMatch` / `TourneyState` / `TourneyHit` (same shape as the host's), `public static let watchRetryMs: Int64 = 15_000`. In watch mode: SPECTATOR welcome → `.watching`; NONE+full → `.watchFull`, hello again every `watchRetryMs`; NONE → `.connecting`, hello every `helloRetryMs`; host silence `hostSilenceMs` → `.connecting`; a FIGHTER welcome is logged and ignored; `cast`/`aim` send nothing. `start(...)` (fighter) from watch mode keeps the hub and says hello with `watch: false`.
  - `Tourney.CallAlert.shouldAlert(lastAlerted: String?, upMatchID: String?) -> Bool` (true only for a non-nil id different from `lastAlerted`).
  - `TourneySwitch.watch(_ value: String?) -> Bool` (`RR_TOURNEY_WATCH=1`).
  - `DuelModel` gains `var spectating: Bool { get }`, `var watchLine: String? { get }`, `var partyLook: (name: String, portraitID: String, classID: String)? { get }` (nil: the phone's own hero, as today); `ArenaClient` returns false / nil / nil.

- [ ] **Step 1: Write the failing tests** (same vectors as Task 6): `watchSaysHelloWithWatch`, `spectatorWelcomeStartsWatching`, `fullRetriesAfterWatchRetryMs` (Review Focus 2), `noneWelcomeWhileWatchingGoesToConnecting`, `silenceWhileWatchingGoesToConnecting` (Review Focus 4), `watchingFollowsTheNextMatch` (Review Focus 5: FINISHED → `finished(winnerSlot)` → after `resultMs` `waiting` → CALLED of a new id → countdown → live), `upWhileWatchingSwitchesToFighter` (Review Focus 1), `spectatorSendsNoCastOrAim`, `spectatorStateFillsTheFeed`. `TourneyCallTests`: the four vectors of `shouldAlert`. `TourneySwitchTests.watchParses`.
- [ ] **Step 2:** Run `swift test --package-path apple/Packages/RRNet --filter 'TourneyMatchClientCore|TourneyCall|TourneySwitch'`. Expected: FAIL.
- [ ] **Step 3:** Implement. The alert: `UINotificationFeedbackGenerator().notificationOccurred(.warning)` and `AudioServicesPlaySystemSound(1007)` (macOS: `NSSound.beep()`), from `TournamentClient` when `ladder.up` changes and `shouldAlert` says so. The watch screen per Decision 7; the full / waiting lines with the ladder's `nowLine` under them.
- [ ] **Step 4:** Run `swift test --package-path apple/Packages/RRNet`; build the player for the iOS simulator and macOS. Smoke on simulators: an iPad simulator host (`RR_TOURNEY=1v1 RR_TOURNEY_BOTS=7 RR_TOURNEY_START=1 RR_TOURNEY_PLAY=auto RR_TRANSPORTS=ble RR_TCP_LISTEN=4040 RR_TCP_LISTEN_LOCAL=1`) and one iPhone simulator (`RR_TOURNEY=register RR_TOURNEY_WATCH=1 RR_AUTOPLAY=1 RR_TCP_CONNECT=127.0.0.1:4040 RR_TRANSPORTS=ble`). Expected: it watches bot matches read-only in one column, switches to YOU'RE UP for its own (alert logged), and after it watches again; a `RR_ARENA_MOCK=2v2` screenshot looks as before.
- [ ] **Step 5:** Record the tree id.

### Task 6: The Android phone watches

**Files:**
- Modify: `android/net/src/main/kotlin/com/ditto/runeraid/net/TourneyMatchClientCore.kt`, `TourneyMatchClient.kt`, `DuelSource.kt` (`DuelUi.spectating`, `watchLine`, `partyLook`), `TournamentClient.kt` (`watching`, call alert), create `TourneyCall.kt` (`TourneyCallAlert`) and `TourneyWatch.kt` (feed types, twins of Task 3's)
- Modify: `android/app/src/main/kotlin/com/ditto/runeraid/android/MainActivity.kt` (`ArenaDuel` read-only when `spectating`; `--ez tourneyWatch true`), `TournamentScreens.kt` (WATCH, watch screen, STOP WATCHING, `BackHandler` stops watching)
- Test: `android/net/src/test/kotlin/com/ditto/runeraid/net/TourneyMatchClientCoreTest.kt`, `TourneyCallTest.kt`

**Interfaces:**
- Produces: the Kotlin spellings of Task 5 (`Step.Watching`, `Step.WatchFull`, `watch(tournamentId, playerId: ByteArray, heroId, codeHash)`, `feed: StateFlow<WatchFeed?>` or a field of the core's state as the builder finds natural, `WATCH_RETRY_MS = 15_000L`, `TourneyCallAlert.shouldAlert(lastAlerted: String?, upMatchId: String?)`). The shared `WatchHit` (Task 2) is used directly. Vibration: `VibrationEffect.createOneShot(300, DEFAULT_AMPLITUDE)` (the app already holds `VIBRATE`); sound: `RingtoneManager.TYPE_NOTIFICATION`.

- [ ] **Step 1: Write the failing tests:** Task 5's names in Kotlin spelling, same vectors.
- [ ] **Step 2:** Run `./gradlew :android:net:testDebugUnitTest --tests '*TourneyMatchClientCore*' --tests '*TourneyCall*'`. Expected: FAIL.
- [ ] **Step 3:** Implement; the watch screen per Decision 7, no visual change to the Arena duel (compare `--es arenaMock 2v2` before and after on a physical phone).
- [ ] **Step 4:** Run `./gradlew :android:net:testDebugUnitTest :android:app:assembleDebug :android:app:assembleRelease`. Expected: PASS, both builds succeed.
- [ ] **Step 5:** Record the tree id.

### Task 7: Docs, skills, findings

**Files:**
- Modify: `AGENTS.md` (switches `RR_TOURNEY_WATCH_CAP`, `RR_TOURNEY_WATCH`, `--ez tourneyWatch true`; a phase-5 sentence in the tournament paragraphs: protocol 11, spectators, the cap), `docs/guide/03-networking.md` (spectator role, rates, the cap), `04-messages.md`, `05-game-rules.md` (`Watch`, `canWatch`), `06-game-flow-and-screens.md` (WATCH, the watch screen, the booth view, the call alert), `02-tools-testing-and-art.md` (switches and a lab recipe with spectators), the four `rune-raid-*` skills, `docs/skill-findings/FINDINGS.md` (phase 5 summary or "none found"), the spec (a dated note with Decisions 1–12), `docs/STATUS.md` (phase-5 entry).

- [ ] **Step 1:** Write the updates; every new switch, field and message change appears in AGENTS.md, guide 02/03/04 and the build-and-test / networking skills.
- [ ] **Step 2:** Run `tools/build-all.sh` and `./gradlew :shared:simulate`. Expected: 12 × PASS; every gate passes (revert `docs/balance-sim.md` if only its date changed).
- [ ] **Step 3:** Record the tree id.

### Task 8: Watching on the physical lab, and the cap

**Files:**
- Modify: `docs/tournament-fanout.md` (an "iPad host, spectators" section), `TourneyMatchCore.defaultWatchCap` if the measurement says so (then guide 03 and AGENTS.md), `docs/STATUS.md`, the workspace's `task-8-report.md`

- [ ] **Step 1:** Install the final build on the iPad mini host and every reachable lab phone; back up each device's app state first.
- [ ] **Step 2:** A 1v1 tournament of 8 on the iPad host (`RR_TOURNEY=1v1 RR_TOURNEY_BOTS=… RR_TOURNEY_START=1 RR_TOURNEY_PLAY=auto RR_TOURNEY_WATCH_CAP=40`), every phone registered with `RR_TOURNEY_WATCH=1` / `--ez tourneyWatch true` and auto-play. Expected: non-fighters watch every match read-only in one column with hero names; each fighter's phone alerts once and fights; the booth view shows each match big.
- [ ] **Step 3: Measure** with the phase-0 safe rule (no stream closed for silence, every spectator's `live` recv ≥ 4/s at the 5 Hz rate, fighters' ≥ 8/s, worst RTT median ≤ 200 ms, 3-minute holds) on LAN and on Bluetooth only, adding spectators one at a time. Set `defaultWatchCap` to the largest Bluetooth-safe count (at least 1 if any is safe, else 0 and say so) and record the table. Expected: the fighters' rates never fall below the rule while spectators are added.
- [ ] **Step 4:** With the cap at 1 (`RR_TOURNEY_WATCH_CAP=1`): a second watcher sees the full line; stopping the first lets the second in within `watchRetryMs` (Review Focus 2). Relaunch the host while phones watch: they reconnect with no tap (Review Focus 4).
- [ ] **Step 5:** Update STATUS with what ran where ("not verified on hardware" for the rest); leave every device as found; the iPad host ends launched with only `RR_HOST_CODE=LABX`, in RAID, nothing open.
