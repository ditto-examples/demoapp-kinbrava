# PvP Tournament phase 6 (When things go wrong) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Booth staff are always in charge of a tournament. Neither a missing player, a dropped phone, a host relaunch, nor a mistake can block it or lose it. Staff get:
- **FORFEIT** for either fighter at any time a match is called or playing, with a 60 s no-show clock shown as a hint;
- **RESTART MATCH**;
- **CHANGE RESULT** for a recorded match, until the match it feeds has started;
- a **RESUME** card when the host app comes back with a tournament running.

A staff decision always wins over anything automatic, and it is saved until it lands.

**Architecture:** The rules are pure functions:
- in the shared Kotlin `Match`: `forfeit`, `restart`, `correct`, the panel's buttons and lines;
- in `Ladder`: the resume card.

The phase-4/5 host match engine (`TourneyMatchCore`, RRFormat) applies them through one **staff action queue**:
- a confirmed action stops the engine at once and discards any automatic result not yet written (generation bump);
- it writes one document change, retried until it lands;
- then it tells the phones over the streams (the fast path; phones also read every result from the document).

RESUME changes the relaunch rule (`Tourney.ResumeDecision`) from "re-adopt with no button" to "offer RESUME". The wire already carries `TOURNEY_END_FORFEIT`, so there is **no proto change and the protocol stays 11**.

**Tech Stack:** Kotlin Multiplatform (`shared/`), Swift/SwiftUI (RRFormat, RRNet, both Apple apps), Jetpack Compose (android/app, android/net), Ditto 5.2.0 Data Streams.

**Spec:** `docs/superpowers/specs/2026-11-25-pvp-tournament-design.md`, these sections:
- "Built for a conference booth": a missing player never blocks; destructive actions ask first; Recoverable.
- "Flow of one match": Things that go wrong.
- "Screens": the host's START MATCH / FORFEIT / RESTART MATCH.
- "Phases": phase 6.

The phase-4 plan (`docs/superpowers/plans/2026-11-29-pvp-tournament-phase-4.md`, Decisions 5–6) has the REPLAY and relaunch rules this builds on. The phase-5 ledger `.superpowers/sdd/2026-11-30-pvp-tournament-phase-5/progress.md` has the leftovers Task 6 takes.

**Owner decisions, 2026-12-01:**
- staff always override everything else, and forfeits must be stable;
- FORFEIT is available at once, and the 60 s clock is a hint;
- a recorded result can be changed until the match it feeds has started.

## Global Constraints

- **Ditto:** 5.2.0, small-peers mode, offline license; Data Streams as in AGENTS.md. Load `data-streams`, `swift-sdk` and `kotlin-sdk` before Ditto code, and `write-dql` before documents. A skill gap or failure becomes `docs/skill-findings/SF-###.md` plus a `// SKILL-FINDING SF-###:` marker.
- **No stream-message change:** protocol stays **11**, balance version **7**, and `fixturegen --check` still passes.
  - A forfeit is `TOURNEY_END_FORFEIT` / `TourneyOutcome.winner_slot` on the wire, and `how: "forfeit"` (`MatchEnd.FORFEIT`) in the document.
  - A corrected result is a document change only.
- **Shared rules and text:** every rule and every player- or staff-facing line is shared Kotlin (`Match`, `Ladder`, `Watch`, `HostText`, `PhoneText`). Swift reaches it only through the adapters (`TourneyHostRules`, `TourneyPhoneRules` and the two apps' adapters). The RRFormat ↔ android/net twins share test vectors. RRNet has no test target, so testable logic goes in RRFormat.
- **Names and layout:** text names players by hero name (fallback class), never "P<n>", slots or peer keys. Phone screens are one stacked column.
- **Staff always win:**
  - A confirmed FORFEIT, RESTART MATCH or CHANGE RESULT is never refused because of match state: a player arriving, a match ending on its own, or a result being written.
  - The only refusals: the match is unknown, or 2v2 (phase 7), or a correction would change a match that has already started (owner decision).
  - Anything destructive asks first (spec): FORFEIT, RESTART MATCH, CHANGE RESULT and CANCEL each open a confirmation.
  - FORFEIT is never automatic (spec "call: manual"); only the lab switch `RR_TOURNEY_FORFEIT=auto` presses it.
- **No commits** (user rule): each "record the tree id" step is the workspace snapshot script. Never stage `ditto.properties`, `apple/Config/Secrets.xcconfig` or `local.properties`.
- **No PixelLab:** the new buttons use the existing frames, with no new icon.
- **The phase ends with:**
  - `tools/build-all.sh` (12 × PASS);
  - `./gradlew :shared:simulate` (gates pass; revert `docs/balance-sim.md` if only its header changed);
  - a run on the physical lab devices.
- **On devices:**
  - never uninstall apps; back up and restore each device;
  - never use the personal iPhone "iPhone Duo";
  - the iPad host ends launched with only `RR_HOST_CODE=LABX`, in RAID, with nothing open;
  - the lab is shared with another agent, so ask the controller which devices are free.

## Decisions (rulings made while planning)

1. **FORFEIT is always there.** From the moment a match is called, through the countdown and live play, the panel offers **FORFEIT {name}** for both seats.
   - The no-show clock (`Match.NO_SHOW_MS = 60_000`) is a hint only. It runs for each seat whose person isn't ready, from when the engine first sees the match called: on NEXT MATCH, or after RESUME.
   - The seat line counts down: "Mara: not here yet · 0:42".
   - At 0 the line reads "Mara: not here yet · 1:00 waited" and that seat's FORFEIT button is highlighted (warn tint).
   - A seat whose phone dropped reads "Mara: connection lost".
   - Bots are always ready and get no clock.
2. **Staff always win.** A confirmed staff action goes into the engine's queue and is applied at once:
   - it stops the engine (no more casts or bot moves);
   - it discards an automatic result that isn't written yet (generation bump), or overwrites one that is (Decision 4's correction rule);
   - it cancels any pending lab auto-press for that match.
   
   It is never refused because a player just arrived or the match ended on its own in the same moment. One action at a time: while one is saving, the other match buttons are greyed with "Saving…". CANCEL TOURNAMENT always stays available and wins over everything.
3. **Stable saving.** Each staff action is one document change (`Tourney.resultDocument`). The host retries a failed or unconfirmed write until it lands: 1 s, 2 s, 4 s, then every 5 s. The panel shows "Saving the result…" and, after 15 s, "Still saving. Keep the iPad on; the result is kept." The streams' FINISHED is sent only after the write lands, so phones never see a result the document doesn't have.
   - If the host app dies before the write lands, the action is lost: RESUME shows the match as it was in the document, and staff press it again. The panel says nothing was saved; guide 09 records this.
4. **CHANGE RESULT.** Every `done` match whose fed match is still `pending` or `called` (not live, not done) can be corrected; the final can be corrected until NEW TOURNAMENT. The options are "{a} WINS", "{b} WINS" and "PLAY AGAIN".
   - `Match.correct(t, matchId, winnerSlot: Int?)`: a staff correction writes `how: "played"` for a winner and clears `how` for PLAY AGAIN.
   - The corrected winner replaces the old one in the fed match. If the fed match was `called`, it goes back to `pending`: its fighters may have changed, and staff press NEXT MATCH again.
   - PLAY AGAIN sets the match back to `pending` with no winner and removes the old winner from the fed match. `Bracket.next` then calls it first, because it is the earliest ready match.
   - Correcting the final rewrites `champion`. PLAY AGAIN on the final clears `champion` and sets `status` back to `running`. The RRFormat write twin `Tourney.resultDocument` learns to write `champion: null` and `status: "running"`.
   - Where: the panel offers **CHANGE RESULT** for the match just played, and the host's bracket view makes every correctable match tappable. Both open the same sheet.
5. **RESTART MATCH** is offered while a match counts down or is live. It sends `live` → `called` (`Match.restart`, the same move as REPLAY), drops the engine and sends CALLED. Both phones go back to ready with no tap (phase 4), and START MATCH starts the match again at full health. The panel's status line reads "This match starts again from the beginning." until START MATCH.
6. **RESUME.** A relaunched host whose saved tournament is `running` no longer re-adopts it on its own. It shows a **RESUME card** in PVP TOURNAMENT mode:
   - "A TOURNAMENT IS RUNNING";
   - "1V1 · 8 players · round 2 of 3";
   - "Next: Vex against Mara", or "Vex against Mara was playing and will start again.";
   - **RESUME**, and CANCEL TOURNAMENT.
   
   RESUME runs today's adoption writes (`Tourney.adoptRunningWrites`). Until then nothing is written and the engine stays parked: a phone's hello gets `role: NONE` and the phones keep retrying. Finished and cancelled tournaments are forgotten as today.
7. **Phone wording** (shared text):
   - the winner of a forfeit: "You win: {name} forfeited.";
   - the forfeiter: "This match went to {name} by forfeit.";
   - spectators and the booth: "{name} wins by forfeit";
   - the ladder line: "{a} beat {b} by forfeit".
   
   A phone whose own last match was corrected shows on its ladder: "The booth changed your last result: {a} beat {b}." or "The booth will replay your last match." Every phone reads results from the document (phase-5 `documentResult`, which now also reads `how` and notices a changed winner).
8. **Drop and reconnect** keep phase 4's rule: the seat is kept, the hero stands idle, and the same player gets the same slot back. Phase 6 adds only the seat line and the buttons.
9. **Lab switches** (the iPad host can't be tapped from the Mac):
   - `RR_TOURNEY=resume`. RESUME is also implied by `RR_TOURNEY_ADVANCE`, `RR_TOURNEY_PLAY=auto`, `RR_TOURNEY_FORFEIT`, `RR_TOURNEY_RESTART` and `RR_TOURNEY_CORRECT`.
   - `RR_TOURNEY_NOSHOW=<seconds>` (5–600): the hint clock.
   - `RR_TOURNEY_FORFEIT=auto`: press FORFEIT for a seat when its clock runs out.
   - `RR_TOURNEY_RESTART=<seconds>`: press RESTART MATCH once, that many seconds into the first live match.
   - `RR_TOURNEY_CORRECT=<matchId>:a|b|again`: one CHANGE RESULT once the document loads.
   - A bad value is logged and ignored. These switches are host only.
10. **Phase-5 leftovers** go in Task 6, plus two rulings: lab auto-play waits out the 4 s result before START MATCH, and test bots get unique names. The rest stays in guide 09.

## Review Focus

1. **Staff confirm FORFEIT just as the missing player's phone arrives** → the forfeit is recorded (staff win), and the arriving phone shows "This match went to {name} by forfeit." Tests: Task 2 `aForfeitWinsOverAPlayerWhoJustArrived`; Tasks 5/6 vectors.
2. **FORFEIT or RESTART is confirmed in the same moment the match ends on its own, or while its automatic result is being written** → the staff decision is the recorded result (the automatic one is discarded or overwritten), exactly once. Tests: Task 2 `forfeitWinsOverANaturalEndInTheSameTick`, `forfeitWhileTheAutomaticResultIsWritingOverwritesIt`, `restartAfterTheMatchEndedPlaysItAgain`.
3. **The staff write fails or Ditto is slow** → the panel says it is saving, retries until it lands, sends nothing to phones before then, and offers no other match action but CANCEL. Tests: Task 2 `aFailedStaffWriteIsRetriedUntilItLands`, `finishedIsSentOnlyAfterTheWriteLands`.
4. **CHANGE RESULT after the next match was called (not started), and PLAY AGAIN on the final** → the fed match goes back to `pending` with the corrected side; the final's champion is cleared and the tournament runs again. Phones show the change. Tests: Task 1 `correctingAMatchWhoseFedMatchIsCalledUncallsIt`, `correctingAMatchWhoseFedMatchStartedIsNull`, `playAgainOnTheFinalReopensTheTournament`; Tasks 5/6 `aCorrectedResultShowsTheChangedLine`.
5. **The host relaunches with a match called and a clock half run** → RESUME shows the card; after RESUME the clock starts again at 60 s and phones get in with no tap. Tests: Task 3 `aRunningTournamentOffersResume`, `resumeWritesTheAdoptionThenServes`; Task 2 `theNoShowClockStartsWhenTheEngineFirstSeesTheCall`.

---

### Task 1: Shared rules and text

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/ditto/runeraid/tournament/Match.kt`, `Bracket.kt` (if `correct` needs a helper), `Ladder.kt`, `Watch.kt`, `Registration.kt` (`HostText` and `PhoneText` fields and English values), `TourneyDocs.kt` (`LadderChange` gains `reopen: Boolean = false`; the reader/writer form clears `champion` and writes `status: running` when set)
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/tournament/MatchTest.kt`, `LadderTest.kt`, `WatchTest.kt`, `TourneyDocsTest.kt`

**Interfaces:**
- Produces (exact):
  - `const val Match.NO_SHOW_MS = 60_000L`.
  - `fun Match.forfeit(t: TourneyBracket, matchId: String, loserSlot: Int): LadderChange?`. Called or live, 1v1; `MatchEnd.FORFEIT`; null otherwise.
  - `fun Match.restart(t: TourneyBracket, matchId: String): LadderChange?`. `live` → `called`.
  - `fun Match.correctable(t: TourneyBracket, matchId: String): Boolean`.
  - `fun Match.correct(t: TourneyBracket, matchId: String, winnerSlot: Int?): LadderChange?`. Per Decision 4; null when not correctable or nothing changes.
  - `data class SeatState(val playerId: String, val ready: Boolean, val connected: Boolean, val noShowMsLeft: Long?, val waitedMs: Long?)`.
  - `Match.host(t, seats: List<SeatState>, live: MatchLive?, text: HostText, lastMatchId: String? = null, restarted: Boolean = false, saving: SavingState? = null): HostMatchPanel?`. Replaces `ready: Set<String>`; update every caller and both adapters.
  - `enum class SavingState { SAVING, STILL_SAVING }`.
  - `HostMatchPanel` gains:
    - `forfeit: List<ForfeitOffer>`, with `data class ForfeitOffer(val slot: Int, val label: String, val title: String, val message: String, val highlighted: Boolean)`;
    - `restart: Boolean`;
    - `changeResult: String?` (the match id the panel offers CHANGE RESULT for);
    - `locked: Boolean` (saving).
  - `fun Match.correctionSheet(t: TourneyBracket, matchId: String, text: HostText): CorrectionSheet?`, with `data class CorrectionSheet(val title: String, val options: List<CorrectionOption>)` and `data class CorrectionOption(val winnerSlot: Int?, val label: String, val confirmTitle: String, val confirmMessage: String)`.
  - `fun Ladder.resumeCard(t: TourneyBracket, text: HostText): ResumeCard?`, with `data class ResumeCard(val title: String, val line: String, val next: String?)`.
  - `Watch.resultLine` gives the forfeit form for `ArenaRoomEnd.FORFEIT`. The phone ladder's done-match line uses `beatByForfeit` when `how == FORFEIT`.
  - `fun PhoneLadder.correctionLine(before: TourneyBracket?, now: TourneyBracket, playerId: String, text: PhoneText): String?`. The changed-result line for my last match.
- New text (exact English):
  - `HostText`, seats and forfeit:
    - `seatNoShow = "{name}: not here yet · {m}:{ss}"`
    - `seatWaited = "{name}: not here yet · {m}:{ss} waited"`
    - `seatLost = "{name}: connection lost"`
    - `forfeitButton = "FORFEIT {name}"`, `forfeitTitle = "{name} forfeits?"`
    - `forfeitMessage = "{other} goes through to the next round."`, `forfeitFinalMessage = "{other} wins the tournament."`
    - `forfeitConfirm = "FORFEIT"`, `forfeitKeep = "KEEP WAITING"`
  - `HostText`, restart:
    - `restart = "RESTART MATCH"`, `restartTitle = "Restart this match?"`
    - `restartMessage = "Both heroes start again at full health."`
    - `restartConfirm = "RESTART"`, `restartKeep = "KEEP PLAYING"`
    - `restartedLine = "This match starts again from the beginning."`
  - `HostText`, saving and results:
    - `saving = "Saving the result…"`, `stillSaving = "Still saving. Keep the iPad on; the result is kept."`
    - `winsByForfeit = "{name} wins by forfeit"`
  - `HostText`, CHANGE RESULT:
    - `changeResult = "CHANGE RESULT"`, `changeTitle = "Change {a} against {b}"`
    - `changeWins = "{name} WINS"`, `changeAgain = "PLAY AGAIN"`
    - `changeConfirmTitle = "Change the result?"`
    - `changeConfirmWins = "{name} goes through instead."`, `changeConfirmAgain = "The match is played again."`
    - `changeConfirm = "CHANGE"`, `changeKeep = "KEEP RESULT"`
  - `HostText`, RESUME:
    - `resumeTitle = "A TOURNAMENT IS RUNNING"`, `resumeLine = "{format} · {n} players · round {r} of {rounds}"`
    - `resumeNext = "Next: {a} against {b}"`, `resumeInterrupted = "{a} against {b} was playing and will start again."`
    - `resume = "RESUME"`, `resuming = "Resuming…"`
  - `PhoneText`:
    - `youWonForfeit = "You win: {name} forfeited."`, `youLostForfeit = "This match went to {name} by forfeit."`
    - `beatByForfeit = "{a} beat {b} by forfeit"`
    - `resultChanged = "The booth changed your last result: {a} beat {b}."`, `resultReplay = "The booth will replay your last match."`
  - `WatchText`: `winsByForfeit = "{name} wins by forfeit"`.

- [ ] **Step 1: Write the failing tests:**
  - forfeit:
    - `forfeitOfACalledMatchAdvancesTheOtherSide`
    - `forfeitOfALiveMatchAdvancesTheOtherSide`
    - `forfeitOfTheFinalNamesTheChampion`
    - `forfeitOfAPendingOrDoneMatchIsNull`
    - `forfeitIn2v2IsNull`
  - restart:
    - `restartSendsALiveMatchBackToCalled`
    - `restartOfACalledMatchIsNull`
  - correction:
    - `correctToTheOtherWinnerSwapsTheFedSide`
    - `correctingAMatchWhoseFedMatchIsCalledUncallsIt`
    - `correctingAMatchWhoseFedMatchStartedIsNull` (fed `live` or `done`)
    - `playAgainSetsPendingAndClearsTheFedSide`
    - `playAgainIsCalledFirstByNext`
    - `correctTheFinalChangesTheChampion`
    - `playAgainOnTheFinalReopensTheTournament` (`reopen = true`, champion null)
    - `correctingToTheSameWinnerIsNull`
  - panel:
    - `panelOffersForfeitForBothSeatsFromTheCall`
    - `panelCountsTheNoShowClockDown` (42 000 → "Mara: not here yet · 0:42", not highlighted)
    - `panelHighlightsForfeitWhenTheClockRunsOut` (line `seatWaited`; final → `forfeitFinalMessage`)
    - `panelShowsConnectionLost`
    - `panelOffersRestartWhileLiveOrCountdown`
    - `panelShowsTheRestartedLineUntilStart`
    - `panelLocksWhileSaving` (`saving` → status `saving`, `locked`; STILL_SAVING → `stillSaving`)
    - `panelOffersChangeResultForTheMatchJustPlayed`
    - `forfeitResultLine`
  - sheet and resume card:
    - `correctionSheetOptions`
    - `resumeCardForARunningTournament` (next line; interrupted live → `resumeInterrupted`)
    - `resumeCardIsNullUnlessRunning`
  - lines:
    - `watchResultLineForAForfeit`
    - `phoneLadderLineForAForfeit`
    - `correctionLineForMyLastMatch` (changed winner, replay, unchanged → null)
  - documents:
    - `aReopeningChangeWritesRunningAndNoChampion` (TourneyDocsTest)
- [ ] **Step 2:** Run `./gradlew :shared:jvmTest --tests '*tournament*'`. Expected: FAIL (unresolved references).
- [ ] **Step 3:** Implement. The clock values come from the engine. `{m}:{ss}` rounds up, as the live clock does.
- [ ] **Step 4:** Run `./gradlew :shared:jvmTest`. Expected: PASS.
- [ ] **Step 5:** Record the tree id.

### Task 2: The host engine: the staff action queue, FORFEIT, RESTART, CHANGE RESULT, the clock

**Files:**
- Modify:
  - `apple/Packages/RRNet/Sources/RRFormat/TourneyMatchCore.swift`;
  - `TourneyMatchModel.swift` (`TourneyHostRules` and the panel model gain Task 1's shapes);
  - `TourneyDocs.swift` (`Tourney.resultDocument` writes `reopen` as in the Kotlin docs test vector);
  - `TourneySwitch.swift` (parse `RR_TOURNEY_NOSHOW`, `RR_TOURNEY_FORFEIT`, `RR_TOURNEY_RESTART`, `RR_TOURNEY_CORRECT`).
- Modify:
  - `apple/RuneRaidHost/RuneRaidHostApp.swift` (the adapter);
  - `apple/Packages/RRNet/Sources/RRNet/TournamentMatchHost.swift` (pass-throughs and switches).
- Test:
  - `apple/Packages/RRNet/Tests/RRFormatTests/TourneyMatchCoreTests.swift`;
  - the switch tests;
  - `TourneyDocsTests` (reopen vector).

**Interfaces:**
- Consumes: Task 1 through `TourneyHostRules`.
- Produces:
  - `TourneyMatchCore.forfeit(slot: Int)`, `restartMatch()` and `correct(matchID: String, winnerSlot: Int?)`. All are queued staff actions per Decisions 2–3 and logged as `staff:`.
  - `noShowMs: Int64` (default `60_000`), `autoForfeit: Bool`, `restartAfterMs: Int64?`, and `retryDelaysMs = [1_000, 2_000, 4_000, 5_000]`.
- A forfeit sends FINISHED after its write lands:
  - a *called* match gets `TourneyMatch { phase: FINISHED, outcome: { winner_slot, end: FORFEIT } }` to the fighters and spectators;
  - a *live* one ends the room (`ArenaRoom.forfeit`) at once, so play stops, and its result write is the staff write.
- The booth feed shows `winsByForfeit` until NEXT MATCH.
- A correction stops nothing that runs, because only a non-started fed match can change. It un-calls a called fed match (engine parked, CALLED withdrawn: the phones see the document).

- [ ] **Step 1: Write the failing tests:**
  - the clock:
    - `theNoShowClockStartsWhenTheEngineFirstSeesTheCall`
    - `readyStopsTheNoShowClock`
  - forfeit:
    - `forfeitIsOfferedAtOnce`
    - `forfeitOfACalledMatchWritesForfeitAndSendsFinishedAfterTheWrite`
    - `forfeitOfACalledFinalWritesTheChampion`
    - `forfeitOfALiveMatchStopsPlayAtOnce`
  - staff win:
    - `aForfeitWinsOverAPlayerWhoJustArrived`
    - `forfeitWinsOverANaturalEndInTheSameTick`
    - `forfeitWhileTheAutomaticResultIsWritingOverwritesIt`
  - restart:
    - `restartSendsCalledAndFightersReadyAgain`
    - `restartAfterTheMatchEndedPlaysItAgain`. The staff action wins: the written result is corrected to PLAY AGAIN when its fed match hasn't started.
  - saving:
    - `aFailedStaffWriteIsRetriedUntilItLands`
    - `finishedIsSentOnlyAfterTheWriteLands`
    - `otherButtonsAreLockedWhileSaving`
    - `cancelWinsOverASavingAction`
  - correction:
    - `correctUncallsACalledFedMatch`
    - `correctOfAStartedFedMatchIsRefused`
  - connection:
    - `aDroppedFighterShowsConnectionLost`
    - `aReconnectedFighterLosesTheConnectionLostLine`
  - lab presses:
    - `autoForfeitPressesWhenTheClockRunsOut`
    - `restartSwitchPressesOnceIntoTheFirstLiveMatch`
    - `aStaffActionCancelsAPendingAutoPress`
  - switches:
    - `noShowSwitchRange`
    - `forfeitSwitchAutoOnly`
    - `restartSwitchSeconds`
    - `correctSwitchParses`
- [ ] **Step 2:** Run `swift test --package-path apple/Packages/RRNet --filter TourneyMatchCore`. Expected: FAIL.
- [ ] **Step 3:** Implement. "Connected" reuses the phase-5 snapshot grace. A seat is "connection lost" only once it was seen open in this match.
- [ ] **Step 4:** Run `swift test --package-path apple/Packages/RRNet`. Expected: PASS. Build the host for the iOS simulator. Expected: BUILD SUCCEEDED.
- [ ] **Step 5:** Record the tree id.

### Task 3: RESUME after a host relaunch

**Files:**
- Modify:
  - `apple/Packages/RRNet/Sources/RRFormat/TourneyResume.swift`: `ResumeDecision.offerResume(String)` replaces `adoptRunning` at launch and in `afterWait`.
  - `TourneySwitch.swift`: `RR_TOURNEY=resume`, `impliesResume`.
  - `apple/Packages/RRNet/Sources/RRNet/TournamentHost.swift`: a `resumeOffered` stage; `resume()` runs the existing `adoptRunning` writes with Task 2's retry; switches that imply RESUME; CANCEL from the card.
  - `apple/RuneRaidHost/RuneRaidHostApp.swift`: `resumeCard` through the adapter.
- Test: `apple/Packages/RRNet/Tests/RRFormatTests/TourneyResumeTests.swift`

**Interfaces:**
- Produces:
  - `Tourney.ResumeDecision.offerResume(String)`
  - `TournamentHost.resume()`
  - `TournamentHost.resumeCard: TourneyResumeCard?`
  - `TourneySwitch.impliesResume(env:) -> Bool`
- The engine stays parked until RESUME's host document has landed.

- [ ] **Step 1: Write the failing tests:**
  - `aRunningTournamentOffersResume` (update the old `adoptRunning` tests)
  - `resumeWritesTheAdoptionThenServes`
  - `afterWaitOffersResumeForARunningRead`
  - `cancelFromTheResumeCardCancels`
  - `resumeSwitchAndImpliedSwitches`
  - `aDoneOrCancelledTournamentIsStillForgotten`
- [ ] **Step 2:** Run `swift test --package-path apple/Packages/RRNet --filter TourneyResume`. Expected: FAIL.
- [ ] **Step 3:** Implement. Keep the phase-3 hold rules (`runningUnread`) as they are; a held tournament shows the card once read.
- [ ] **Step 4:** Run `swift test --package-path apple/Packages/RRNet`. Expected: PASS. Build the host for the simulator. Expected: BUILD SUCCEEDED.
- [ ] **Step 5:** Record the tree id.

### Task 4: Host screens

**Files:**
- Modify:
  - `apple/Packages/RRNet/Sources/RRNet/HostTournamentViews.swift`:
    - the match panel: FORFEIT {name} (highlighted when the offer says so), RESTART MATCH and CHANGE RESULT, each with a `confirmationDialog` from its texts; the greyed "Saving…" state;
    - the bracket: correctable `done` matches are tappable and open the correction sheet, then its confirmation;
    - the RESUME card with RESUME and CANCEL TOURNAMENT.
  - `HostDuelView.swift`: the `winsByForfeit` banner; a forfeit of a called match shows the result banner until NEXT MATCH.
- Shots: `.superpowers/sdd/2026-12-01-pvp-tournament-phase-6/shots/`

**Interfaces:** consumes Task 2's panel and actions, and Task 3's `resumeCard` / `resume()`.

- [ ] **Step 1:** Build and run the host on the iPad simulator. Use `RR_TOURNEY=1v1 RR_TOURNEY_BOTS=1 RR_TOURNEY_START=1 RR_TOURNEY_NOSHOW=5`, with a simulator phone registered and then closed. Capture each of these:
  - the clock;
  - the highlighted FORFEIT and its confirmation;
  - the forfeit result;
  - RESTART MATCH's confirmation in a live bot match (`RR_TOURNEY_BOTS=2`);
  - CHANGE RESULT from the panel and from the bracket;
  - the RESUME card after a relaunch with no switches.
  
  Check VoiceOver labels on every new button.
- [ ] **Step 2:** Run `xcodebuild` for the host on iOS simulator and macOS. Expected: BUILD SUCCEEDED.
- [ ] **Step 3:** Record the tree id.

### Task 5: Phones (both twins)

**Files:**
- Modify:
  - `apple/Packages/RRNet/Sources/RRFormat/TourneyMatchClientCore.swift` and `android/net/src/main/kotlin/com/ditto/runeraid/net/TourneyMatchClientCore.kt`:
    - a FINISHED with `end == FORFEIT`, and `documentResult` with `how == forfeit`, carry `forfeit: Bool` into the result step;
    - the document's winner is re-read whenever the document changes.
  - Both shells: `TourneyMatchClient`, `DuelModel.swift` / `DuelSource.kt`.
  - The ladder lines in the `TournamentClient` twins: `beatByForfeit` and `correctionLine`.
  - The `RuneRaidPlayerApp.swift` adapter.
- Test: `apple/Packages/RRNet/Tests/RRFormatTests/TourneyMatchClientCoreTests.swift`, `android/net/src/test/kotlin/com/ditto/runeraid/net/TourneyMatchClientCoreTest.kt`, and the `TournamentClient` line tests on both.

**Interfaces:**
- Consumes: Task 1's text and `PhoneLadder.correctionLine`.
- Produces: the shared vectors.
  - `aForfeitFinishedShowsTheForfeitLine` (winner: `youWonForfeit`; loser: `youLostForfeit`)
  - `aForfeitReadFromTheDocumentShowsTheForfeitLine`
  - `aSpectatorSeesWinsByForfeit`
  - `aCorrectedResultShowsTheChangedLine` (changed winner and PLAY AGAIN)
  - `aRestartDuringLiveGoesBackToReady`

- [ ] **Step 1:** Write the failing vectors in both twins.
- [ ] **Step 2:** Run `swift test --package-path apple/Packages/RRNet --filter TourneyMatchClientCore` and `./gradlew :android:net:test`. Expected: FAIL.
- [ ] **Step 3:** Implement in both twins and both shells.
- [ ] **Step 4:** Run both suites. Expected: PASS. Build the player for the iOS simulator and `./gradlew :android:app:assembleDebug`. Capture the forfeit result and the changed-result line on an iPhone simulator and on a physical Android phone (ask which is free).
- [ ] **Step 5:** Record the tree id.

### Task 6: Phase-5 leftovers

**Files:**
- Modify:
  - Both `TourneyMatchClientCore` twins: the stale `heldCall`.
  - `TournamentClient.swift:175` / `TournamentClient.kt:222`: comments.
  - `docs/tournament-fanout.md:3`.
  - `TourneyMatchCore.swift`: the Bluetooth-only log line when the cap is 0 and not given, and auto-play waits `resultMs` after a result before START MATCH.
  - `ArenaView.swift`: the winner announcement once per match id.
  - The host's `RR_TOURNEY_BOTS` naming: unique names in one tournament.
- Test:
  - Both client-core files: extend `aCalledNextMatchWaitsForTheResult` with a duplicate CALLED inside the hold. Assert the held call is dropped once applied, and no stale CALLED appears after the next result.
  - `TourneyMatchCoreTests`: `autoPlayWaitsForTheResultBeforeStart`, `bluetoothOnlyLogsWhenTheDefaultCapIsZero`.
  - A unique-bot-names test where the naming lives.

- [ ] **Step 1:** Write the failing tests above.
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3:** Fix each item.
- [ ] **Step 4:** Run `swift test --package-path apple/Packages/RRNet` and `./gradlew :shared:jvmTest :android:net:test`. Expected: PASS.
- [ ] **Step 5:** Record the tree id.

### Task 7: Docs, skills and the full check

**Files:**
- Modify:
  - AGENTS.md:
    - switch rows `RR_TOURNEY=resume`, `RR_TOURNEY_NOSHOW`, `RR_TOURNEY_FORFEIT`, `RR_TOURNEY_RESTART`, `RR_TOURNEY_CORRECT`;
    - phase 6 in the tournament paragraph;
    - "Not yet" becomes 2v2 (7) and records (8).
  - `docs/guide/02`, `03`, `05`, `06`, `09`. Guide 09 gets a "PvP Tournament, phase 6" section with the lost-before-saved case, and drops the phase-6 "not yet" lines.
  - The four `rune-raid-*` skills.
  - `docs/skill-findings/FINDINGS.md`: a phase-6 summary, or "none found".
  - The spec: a phase-6 "as built" note under "Flow of one match", with the owner decisions.
  - `docs/STATUS.md`.

- [ ] **Step 1:** Update the docs. Every number and line must match the code.
- [ ] **Step 2:** Run `tools/build-all.sh`. Expected: 12 × PASS. Run `./gradlew :shared:simulate`. Expected: gates pass; revert `docs/balance-sim.md` if only its header changed.
- [ ] **Step 3:** Record the tree id.

### Task 8: The physical lab

**Files:**
- Modify: `docs/STATUS.md` (what ran where), and the workspace's `task-8-report.md`.

- [ ] **Step 1:** Ask the controller which devices are free. Back up each one, then install the final build on the iPad mini host and the free lab phones.
- [ ] **Step 2: No-show.** Run a 1v1 of 4 (2 phones, 2 bots) with `RR_TOURNEY_NOSHOW=10 RR_TOURNEY_FORFEIT=auto RR_TOURNEY_PLAY=auto`. Force-stop one registered phone before its match. Expected:
  - the forfeit is recorded after 10 s and the other side goes through;
  - the stopped phone, relaunched, shows "This match went to {name} by forfeit." and its ladder line;
  - spectators see "{name} wins by forfeit".
- [ ] **Step 3: Drop and RESTART.** In a live phone-against-phone match, turn one phone's radios off for 20 s, then back on. Expected: "connection lost" in the host log/panel; the seat comes back and its casts count again. Then relaunch with `RR_TOURNEY_RESTART=20`. Expected: both phones go back to ready and the match plays again.
- [ ] **Step 4: CHANGE RESULT.** Relaunch with `RR_TOURNEY_CORRECT=<a done round-1 match>:b`. Expected: the fed match shows the new side, and both phones of the corrected match show the changed-result line.
- [ ] **Step 5: RESUME.** Relaunch the host mid-match with no switches. Expected: the RESUME card, nothing written. Relaunch with `RR_TOURNEY=resume`. Expected: phones reconnect with no tap and the interrupted match starts again.
- [ ] **Step 6:** Update STATUS with what ran where, and "not verified on hardware" for the rest (the confirmation dialogs need a tap). Restore every device. The iPad host ends launched with only `RR_HOST_CODE=LABX`, in RAID, with nothing open.
