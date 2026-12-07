# PvP Tournament, phase 3 (Bracket, both formats): Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The host's START TOURNAMENT (enabled only on a full bracket) freezes the counted entrants, pairs the 2v2 solos, draws the bracket and writes it into the `tournaments` document as `running`; the host shows the bracket with a champion slot and every phone shows its ladder ("my path", "Your next match: round 2 against Mara, 3 matches from now", out, champion). No match is played; a host test switch records test results so the ladder can be seen moving on hardware.

**Architecture:** One new pure shared rule, `tournament/Ladder.kt`, owns START (the gate, the freeze, the time estimate), the bracket read back from the document, test results, and every host and phone ladder line; `Registration` gains the host's trim line and lists running / finished tournaments in the phone lobby. The frozen bracket lives in the existing `tournaments` document (new fields `entrants`, `teams` (2v2), `matches`, `startedAt`, `champion`), read by Kotlin `TourneyDocs` and written by new Swift write twins in RRFormat, tested on shared JSON vectors. `TournamentHost` (Apple) writes START, the test results and a running tournament's relaunch; both `TournamentClient`s and their screens show the ladder. Documents only: no stream message.

**Tech Stack:** Kotlin Multiplatform (`:shared`, `kotlin.test`, kotlinx.serialization JSON through `DocJson`), Swift (RRFormat, RRNet, SwiftUI, Swift Testing), Jetpack Compose (android/app), Ditto 5.2.0 DQL documents.

**Spec:** `docs/superpowers/specs/2026-11-25-pvp-tournament-design.md` (Phases row 3, "Bracket rules", "2v2 teams", "Documents" with the 2026-11-27 phase-2 note, "Screens", "Built for a conference booth"). Model and house style: `docs/superpowers/plans/2026-11-27-pvp-tournament-phase-2.md`. Code it builds on: `shared/.../tournament/{Bracket,Teams,Registration,TourneyDocs}.kt`, `RRFormat/{TourneyDocs,TourneyResume,TourneySwitch,TourneyPick}.swift`, `RRNet/{TournamentHost,TournamentClient,TourneyModel,HostTournamentViews,TournamentLobbyView}.swift`, `android/net/.../{TournamentClient,TourneyPick}.kt`, `android/app/.../TournamentScreens.kt`, the adapters `SharedTourneyHostRules` (RuneRaidHostApp.swift) and `SharedTourneyPhoneRules` (RuneRaidPlayerApp.swift).

## What phase 2 already has (not rebuilt)

- `Teams.pairSolos(solos, seed)` and `Teams.draw` exist (phase 1, `@Throws` since phase 2) and are tested for fewest same-class teams.
- The fill line is already live on the host board and every lobby card (`Registration.fillLine`: "5 registered · 3 more fill a bracket of 8", "8 registered · bracket of 8 ready", "… · tournament full"); the phone's own status line carries no count (owner decision 2026-11-27). Phase 3 adds only the host's smaller-bracket option and the START line.
- `Registration.view` already splits `accepted` (first 32), `overLimit` (waiting list), complete prebuilt `teams` and `toPair` (solos, half teams, partner on the waiting list, demoted). Its KDoc says phase 3 draws from `teams` + `toPair`, never `Teams.draw` over the 32.

## Decisions (builder's calls; for the owner to review)

- Ruling: **No Swift reader of the bracket.** Swift gets write twins only (`Tourney.Start`, `startDocument`, `resultDocument`, `hostDocument`); every device reads through Kotlin `TourneyDocs` (Android directly, Apple through the `TourneyHostRules` / `TourneyPhoneRules` adapters), and both sides are tested against the same JSON vectors. Same split as phase 2; a Swift reader would be a second copy of the rules.
- Ruling: **1v1 writes no `teams` map.** A 1v1 team is its player (team id = playerId, as `Teams.draw` already does); the reader derives the team of one. Keeps the 32-player document small for Bluetooth (spec field kept for 2v2).
- Ruling: **Frozen entrant = `{heroId, name, heroClass, portraitId, deviceCode, bot}`, no `peerKey`.** Phase 4 finds a fighter by `playerId` in its hello; the live entry still has the peer key if ever needed. `name` is frozen already resolved (a blank name becomes the class name), so every screen shows the same words.
- Ruling: **Document size budget: the START document for 32 players stays under 12 KiB** in both formats (test-pinned; estimate about 9 KiB 1v1, 11 KiB 2v2). It is written once; later per-match changes travel as Ditto deltas. Null match fields are left out of the START write and read as null.
- Ruling: **`v` stays 1, protocol stays 9, balance version stays 7.** The new fields are additive and appear only with `status: running`, which phase-2 phones already read as "This tournament has started."
- Ruling: **One seed per use.** `Ladder.seedFor(seed, use)` derives the pairing seed (`"pair"`), the draw seed (`"draw"`) and the test-result coin (`"test:<matchId>"`) from the tournament `seed` (STATUS known item; phase 4 adds `"arena:<matchId>"`).
- Ruling: **2v2 drawn team names** are the two hero names in the place-in-line order (`registeredAt`, then playerId); prebuilt teams keep the registration order (creator first). Same words as the registration's "Team: …".
- Ruling: **START asks first** ("Start the tournament?") although it is not destructive: it closes registration for good. The dialog shows the time estimate.
- Ruling: **Time estimate** = matches × (`arena.matchMs` + `arena.countdownMs` + 40 s changeover), rounded to the nearest 5 minutes, at least 5: "16 players · 15 matches · about 55 minutes" (the spec's example), "2 players · 1 match · about 5 minutes", 2v2 "8 players · 4 teams · 3 matches · about 10 minutes". The 40 s is `Ladder.CHANGEOVER_MS`, a booth estimate, not a game number, so it is not in `balance.json`.
- Ruling: **Smaller-bracket option on the host only** (spec call): the host board's count line becomes "10 registered · 6 more fill a bracket of 16, or remove 2 to play a bracket of 8" (2v2 "… a bracket of 8 teams, or remove 2 to play a bracket of 4 teams"); lobby cards keep `fillLine` unchanged.
- Ruling: **After START:** REMOVE, RR_TOURNEY_BOTS and RR_TOURNEY_REMOVE do nothing (hidden / logged); phones show no REGISTER, WITHDRAW, team buttons or hero shelf; **no phone writes its entry once it sees `running`** (hero change, the demoted code clear, CLEAR PLAYERS); the waiting list is not in the bracket. The frozen `entrants` are the truth whatever an entry says later.
- Ruling: **CANCEL works on a running tournament too** (same confirmation, message "Every phone sees it was cancelled. The bracket is kept for 24 hours, then removed."), and `RR_TOURNEY=cancel` cancels a running one. Without it a phase-3 host could never leave a started tournament. Phase 6 adds FORFEIT and RESUME.
- Ruling: **Host relaunch with a `running` tournament re-adopts it with no button** (minimum safe behaviour before phase 6's RESUME): PVP TOURNAMENT mode, Raid seats paused, the ladder shown, only `{hostPeerKey, hostName, updatedAt}` rewritten. Nothing can be lost (no match is ever live in phase 3). Another build's running tournament is cancelled, one older than 24 h forgotten, a Raid table in use holds it, as for a registration (checked in the registration's order: too old first, so one that is both too old and from another build is forgotten, not cancelled; as built in Task 5). `RR_TOURNEY=1v1|2v2` is ignored with a log line while one runs. A `done` tournament is forgotten at relaunch.
- Ruling: **Finished:** when the final gets a result the host writes `champion` and `status: done` and clears `tourneyOpenID`; the host shows the champion and NEW TOURNAMENT (back to the format picker) and the mode switch is free again.
- Ruling: **Before phase 4 the ladder shows every match pending** and the next one ("NEXT: Vex against Mara", from `Bracket.next`); `currentMatchId` is not written (phase 4's call). The host's sidebar says "Match play comes in a later build". No WATCH button (phase 5).
- Ruling: **Test results, launch switch only** (the physical iPad can't be tapped): `RR_TOURNEY_START=1` presses START once the bracket is full; `RR_TOURNEY_ADVANCE=<n>|all[:bots]` records the next n (or all) results in play order with `how: "test"` (new `MatchEnd.TEST`, wire `"test"`, never written by a played match; phase 8 records skip it). A team with a person beats a team of bots, or the reverse with `:bots`; otherwise a seeded coin. A relaunch re-adopts the running tournament, so `ADVANCE=1` on each relaunch moves it one match.
- Ruling: **Phone ladder layout:** one stacked column: the headline, the 2v2 partner line, the NEXT line, YOUR PATH (my matches only), then ALL MATCHES as round headings with text rows. No drawn tree on phones (spec: left to the builder); the host draws the tree.
- Ruling: **The phone lobby lists** registration tournaments (as now), running ones (host in presence, or this phone is an entrant), and done ones this phone is an entrant in, all within 24 h; a running or done card opens the ladder in place of the shelf and buttons on the same Tournament screen (no new `MainMenu` screen). Cards: "Started · round 1 of 3", "Started · the final", "Over · Champion: Vex".
- Ruling: **Copy for an unknown slot:** "Winner of Vex / Mara" when both feeders are known, else "To be decided"; the opponent line "Your next match: round 2 against the winner of Vex / Mara, 2 matches from now". 0 matches before: "up next"; 1: "1 match from now". The last round is "the final" / "FINAL".
- Ruling: **A phone not in the bracket** (registered too late for START, on the waiting list, or a visitor) reads "This tournament has started. Follow the ladder below." and sees the ladder without a path.

## Global Constraints

- Branch `pvp-tournament-rules`. **Nothing is committed, pushed or stashed**: every place a commit step would go says "leave uncommitted". Each implementer lists every file it created or changed in its task report; the reviewer reads `git diff -- <those files>` plus new untracked files, not the whole tree.
- **Ditto skills under test (AGENTS.md):** load `data-modeling` (crdt-types MAP, performance "single-digit-KB range" on BLE), `write-dql` (INSERT … ON ID CONFLICT DO UPDATE) and the platform SDK skill before Tasks 2 and 5. A skill that is wrong or silent gets `docs/skill-findings/SF-###.md` (next free number), a `FINDINGS.md` row and a `// SKILL-FINDING SF-###:` comment at the workaround. The START write relies on the per-key MAP merge already noted under SF-026; cite it, don't re-log it.
- **Documents, not stream messages.** No proto change, so no fixture regeneration; `StreamHub` protocol stays **9**, `balance/balance.json` `version` stays **7**, the `tournament` section stays empty. `swift run --package-path tools/fixturegen fixturegen --check` must still pass unchanged.
- **One source of truth:** every START, bracket and ladder decision and every player- or staff-facing line lives in `shared/.../tournament/` (`Ladder.kt`, `Registration.kt`). Apple reaches them only through `TourneyHostRules` / `TourneyPhoneRules`; the adapters only translate. Swift twins exist only for write documents, tested on the same vectors as Kotlin. Change twins together (`Tourney.Pick` / `TourneyPick`).
- **No Kotlin exception may reach Swift.** Every new shared function returns a value (nullable, enum, empty list). `Ladder.freeze` checks `Bracket.fill(...).full` before calling `Bracket.draw` / `Teams.pairSolos` and also catches `IllegalArgumentException` to null.
- Wire words: `status` `"running"` / `"done"` now written; match `status` `"pending"` / `"called"` / `"live"` / `"done"` (phase 3 writes `pending` and `done`); `how` `"played"` / `"forfeit"` / `"test"`; times epoch ms.
- **Hero names in every player- and staff-facing line**, never "P<n>", slots, player ids or peer keys; 2v2 team names "Vex & Mara".
- **Phone screens are one stacked column** on every device and orientation (owner's rule). Pixelify Sans and `Palette` everywhere; ligatures stay off (`.pixelText()`, `NO_LIGATURES`).
- Icons `tourney_start`, `tourney_ladder`, `tourney_champion` already exist in `art/icons` and both apps: **no PixelLab** in this phase.
- 2v2 stays behind `RR_TOURNEY=2v2` on the host; phones follow the document's `format`.
- Raid and today's Arena behave exactly as before; `TableHost` networking, `ArenaClient` and `RaidRoom` are not changed.
- No personal names, UDIDs or adb serials in tracked docs (use device models only).
- Docs: `docs/guide` (03, 05, 06, 02, 07, 09), the `.agents/skills/rune-raid-*` skills, AGENTS.md's switch table and "Where things live", and `docs/STATUS.md` are updated with the behaviour as built (Task 9).
- **Verification commands:** `./gradlew :shared:jvmTest :android:net:test`, `./gradlew :shared:macosArm64Test` for shared changes, `swift test --package-path apple/Packages/RRNet`, `swift run --package-path tools/fixturegen fixturegen --check`, and `tools/build-all.sh` (12 × PASS) last. Android checks run on physical lab devices, not the emulator.

## Review Focus

1. **A phone acting at the moment START is pressed** (a withdrawal, a hero change, a late REGISTER that the host hadn't seen): the bracket is what the host froze; a phone whose entry is in `entrants` is in with the frozen hero, one that isn't reads the not-in line, and no phone writes its entry after it sees `running` (Task 4 `aPhoneTheBracketLeftOutSeesTheLadderOnly`; Task 7/8 `writableEntries` test + hand check).
2. **The count changes between showing START and pressing it** (8 → 7): `freeze` returns null, nothing is written, the host shows "The bracket is no longer full." (Task 3 `freezeRefusesWhatIsNotFull`; Task 5 Step 5).
3. **Awkward 2v2 rosters at START**: 5 solo Warriors and 1 Mage plus prebuilt teams, a counted half team whose partner is on the waiting list, a demoted entry: everyone in the bracket exactly once, prebuilt teams untouched, fewest same-class teams (Task 3 `twoVTwoFreezeKeepsPrebuiltAndPairsTheRest`).
4. **A host relaunch while a tournament runs**, also with `RR_TOURNEY=1v1` set, from another build, or after 24 h: re-adopted with its bracket, never a second registration opened over it (Task 5 `TourneyResumeTests` cases).
5. **A running document a phone can't fully read** (bracket fields missing, a match naming an unknown team, a bracket that isn't a power of two): reads as "started" with no ladder, never a crash or an id on screen (Task 2 `aRunningDocumentWithABrokenBracketHasNoBracket`, Task 4 `noLadderWithoutABracket`).

---

### Task 1: Bracket known items (queue count, seeds, the test result)

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/ditto/runeraid/tournament/Bracket.kt`
- Create: `shared/src/commonMain/kotlin/com/ditto/runeraid/tournament/Ladder.kt` (only `seedFor` in this task)
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/tournament/BracketTest.kt`, create `LadderTest.kt`

**Interfaces:**
- Consumes: phase 1 `Bracket`, `MatchEnd`, `MatchStatus`, `SeededRng`.
- Produces: `enum class MatchEnd(val wire: String) { PLAYED("played"), FORFEIT("forfeit"), TEST("test"); companion object { fun fromWire(w: String?): MatchEnd? } }`; `enum class MatchStatus(val wire: String) { PENDING("pending"), CALLED("called"), LIVE("live"), DONE("done"); companion object { fun fromWire(w: String?): MatchStatus? } }`; `Bracket.matchesBefore` counts every not-done match ordered before mine; `object Ladder { fun seedFor(seed: Long, use: String): Long }` (result in 1…2⁶²; deterministic on every Kotlin target).

- [ ] **Step 1: Write the failing tests.**

```kotlin
// BracketTest
@Test fun matchesBeforeCountsMatchesStillWaitingForAFeeder() {
    var m = Bracket.draw((1..8).map { "t$it" }, 1)
    for (id in listOf("r1m0", "r1m1")) { val x = m.first { it.id == id }; m = Bracket.advance(m, id, x.teamA!!, MatchEnd.PLAYED) }
    val late = m.first { it.id == "r1m3" }
    m = Bracket.advance(m, "r1m3", late.teamA!!, MatchEnd.PLAYED)        // r1m2 still to play; r2m0 is ready
    assertEquals(2, Bracket.matchesBefore(m, late.teamA!!))             // r1m2 and r2m0 come before r2m1
}
@Test fun wireWordsRoundTrip() {
    MatchEnd.entries.forEach { assertEquals(it, MatchEnd.fromWire(it.wire)) }
    MatchStatus.entries.forEach { assertEquals(it, MatchStatus.fromWire(it.wire)) }
    assertNull(MatchEnd.fromWire("draw")); assertEquals("test", MatchEnd.TEST.wire)
}
// LadderTest
@Test fun eachUseGetsItsOwnSeed() {
    assertNotEquals(Ladder.seedFor(42, "pair"), Ladder.seedFor(42, "draw"))
    assertEquals(Ladder.seedFor(42, "draw"), Ladder.seedFor(42, "draw")); assertTrue(Ladder.seedFor(42, "draw") > 0)
    // Step 3 adds: assertEquals(<the printed value>, Ladder.seedFor(42, "draw")), so JVM and macOS native agree
}
```

- [ ] **Step 2: Run to verify they fail.** `./gradlew :shared:jvmTest --tests "com.ditto.runeraid.tournament.*"`. Expected: FAIL (`matchesBefore` returns 1; `wire` / `Ladder` unresolved).
- [ ] **Step 3: Implement.** `matchesBefore`: `matches.count { it.status != DONE && order.compare(it, mine) < 0 }`. `seedFor`: `SeededRng(seed xor fnv1a64(use)).nextLong() ushr 2`, plus 1 if 0 (FNV-1a over the UTF-8 bytes, written out, so no platform `hashCode`). Pin the printed value of `seedFor(42, "draw")` in the test so a change is caught on JVM and macOS native.
- [ ] **Step 4: Run.** `./gradlew :shared:jvmTest :shared:macosArm64Test`. Expected: PASS (`matchesBeforeCountsTheQueue` still 3).
- [ ] **Step 5:** Leave uncommitted.

### Task 2: The frozen bracket in the document (Kotlin reader + Swift write twins)

Load `data-modeling` and `write-dql` first; record in `TourneyDocs.kt`'s KDoc which fields START and a result write, and why `entrants`, `teams` and `matches` are MAPs keyed by id.

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/ditto/runeraid/tournament/TourneyDocs.kt`
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/tournament/TourneyDocsTest.kt`
- Modify: `apple/Packages/RRNet/Sources/RRFormat/TourneyDocs.swift`
- Test: `apple/Packages/RRNet/Tests/RRFormatTests/TourneyDocsTests.swift`

**Interfaces:**
- Consumes: Task 1 wire words; `BracketMatch`.
- Produces (Kotlin):

```kotlin
data class FrozenEntrant(val playerId: String, val heroId: String, val name: String, val heroClass: String,
                         val portraitId: Int, val deviceCode: String, val bot: Boolean)
data class FrozenTeam(val id: String, val members: List<String>, val name: String)   // 1v1: derived, id = playerId
// TourneyDoc gains (defaults keep every phase-2 caller compiling):
//   val entrants: Map<String, FrozenEntrant> = emptyMap(), val teams: Map<String, FrozenTeam> = emptyMap(),
//   val matches: List<BracketMatch> = emptyList(),   // sorted by (round, index)
//   val champion: String? = null, val startedAtMs: Long? = null
```

- Produces (Swift, RRFormat): `Tourney.Entrant`, `Tourney.Team` (`id, members, name`), `Tourney.Match` (`id, round, index, teamA: String?, teamB: String?, status: MatchStatus, winner: String?, how: MatchEnd?, feedsMatch: String?`; `enum MatchStatus: String { pending, called, live, done }`, `enum MatchEnd: String { played, forfeit, test }`), `Tourney.Start` (`entrants: [Entrant]`, `teams: [Team]` (empty in 1v1), `matches: [Match]`), `Tourney.Result` (`matches: [Match]` changed, `champion: String?`);
  `static func startDocument(tournamentID: String, start: Start, atMs: Int64) -> [String: Any?]` = `{_id, status: "running", entrants: {playerId: {heroId, name, heroClass, portraitId, deviceCode, bot}}, teams: {teamId: {members, name}}` (key absent in 1v1) `, matches: {matchId: {round, index, status, feedsMatch?, teamA?, teamB?}}` (nil fields left out) `, startedAt, updatedAt}`;
  `static func resultDocument(tournamentID: String, result: Result, atMs: Int64) -> [String: Any?]` = `{_id, matches: {id: every field, nil as null}, updatedAt}` plus `champion` and `status: "done"` when `result.champion` is set;
  `static func hostDocument(tournamentID: String, hostPeerKey: String, hostName: String, atMs: Int64) -> [String: Any?]` = `{_id, hostPeerKey, hostName, updatedAt}`.

Reader rules (Kotlin, tolerant, never throws): an entrant missing `name`, `heroClass` or `portraitId` is dropped; a match missing `round` / `index` or with an unknown `status` is dropped; `teamA`/`teamB`/`winner`/`how`/`feedsMatch` missing or null read as null; `teams` absent in 1v1 is derived as one `FrozenTeam(id = playerId, members = [playerId], name = entrant.name)` per entrant; in 2v2 a team naming a member not in `entrants` is dropped. Whether the whole bracket is usable is `Ladder.bracketOf`'s call (Task 4).

- [ ] **Step 1: Write the failing tests.** New vectors pasted in both files (comment "same vectors as …"): `V_START_1V1_WRITE` (4 entrants, 3 matches, `startedAt 1700000100000`), `V_START_2V2_WRITE` (8 entrants, 4 teams, 3 matches), `V_RESULT_WRITE` (r1m0 done `winner`, `how "test"`, r2m0 with `teamA`), `V_RESULT_FINAL_WRITE` (adds `champion`, `status "done"`), `V_HOST_WRITE`, and `V_TOURNAMENT_RUNNING_1V1` = `V_TOURNAMENT` merged with `V_START_1V1_WRITE` and `V_RESULT_WRITE`.

```kotlin
@Test fun aRunningTournamentReadsItsBracket() {
    val t = TourneyDocs.tournamentFromJson(V_TOURNAMENT_RUNNING_1V1)!!
    assertEquals(TourneyStatus.RUNNING, t.status); assertEquals(4, t.entrants.size); assertEquals(1_700_000_100_000L, t.startedAtMs)
    assertEquals(listOf("r1m0", "r1m1", "r2m0"), t.matches.map { it.id })
    val r1 = t.matches[0]; assertEquals(MatchStatus.DONE, r1.status); assertEquals(MatchEnd.TEST, r1.how)
    assertEquals(r1.winner, t.matches[2].teamA); assertNull(t.matches[2].teamB)
    assertEquals(t.entrants.keys, t.teams.keys)                       // 1v1: derived team of one
    assertEquals(t.entrants["p1"]!!.name, t.teams["p1"]!!.name)
}
@Test fun aTwoVTwoBracketKeepsItsTeams() { /* V_START_2V2 merged: 4 teams, members in entrants, name "Vex & Mara" */ }
@Test fun aRegistrationDocumentHasNoBracket() { /* V_TOURNAMENT: entrants, teams, matches empty; champion, startedAtMs null */ }
@Test fun aRunningDocumentWithABrokenBracketHasNoBracket() {   // Review Focus 5
    // matches as an array, an entrant without name, a match with status "paused", teams naming "ghost": dropped, no throw
}
```

Swift: `startDocument1v1MatchesTheVector`, `startDocument2v2MatchesTheVector`, `resultDocumentMatchesTheVector`, `finalResultAddsChampionAndDone`, `hostDocumentIsMinimal` (key set `{_id, hostPeerKey, hostName, updatedAt}`), `aStartLeavesNilMatchFieldsOut` (no `winner`, `how`, `teamA` keys in a round-2 match), and the size budget:

```swift
@Test func aFullBracketFitsTheBluetoothBudget() throws {
    // 32 entrants (playerId 32 hex, heroId a UUID, name 16 letters), 1v1: 31 matches; 2v2: 16 teams ("a+b" ids), 15 matches
    for doc in [start1v1Of32, start2v2Of32] {
        let bytes = try JSONSerialization.data(withJSONObject: doc.compactMapValues { $0 }).count
        print("start document: \(bytes) bytes"); #expect(bytes < 12 * 1024)
    }
}
```

- [ ] **Step 2: Run to verify they fail.** `./gradlew :shared:jvmTest --tests "com.ditto.runeraid.tournament.TourneyDocsTest"`; `swift test --package-path apple/Packages/RRNet --filter TourneyDocsTests`. Expected: FAIL (unresolved fields / functions).
- [ ] **Step 3: Implement** both sides with the existing `DocJson` helpers and the phase-2 `[String: Any?]` style (`Tourney.id`). Record the measured sizes in the task report.
- [ ] **Step 4: Run.** Same commands, then `./gradlew :shared:jvmTest :shared:macosArm64Test`. Expected: PASS (every phase-2 `TourneyDocsTest` / `TourneyDocsTests` case unchanged).
- [ ] **Step 5:** Leave uncommitted.

### Task 3: START: the gate, the host's lines and the freeze (shared)

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/ditto/runeraid/tournament/Ladder.kt`, `Registration.kt` (`board`, `HostBoard`, `HostText`)
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/tournament/LadderTest.kt`, `RegistrationTest.kt`

**Interfaces:**
- Consumes: `RegistrationView` (accepted / teams / toPair), `Teams.pairSolos`, `Bracket.draw`, `Bracket.fill`, `Balance` (`arena.matchMs`, `arena.countdownMs`, class names), Task 1–2 types.
- Produces:

```kotlin
data class TourneyBracket(val entrants: Map<String, FrozenEntrant>, val teams: Map<String, FrozenTeam>,
                          val matches: List<BracketMatch>, val champion: String?)
object Ladder {
    const val CHANGEOVER_MS = 40_000L
    fun canStart(v: RegistrationView): Boolean            // REGISTRATION and Bracket.fill(accepted.size, format).full
    fun estimate(players: Int, format: TourneyFormat, balance: Balance): String?   // null unless a full bracket size
    fun freeze(v: RegistrationView, balance: Balance): TourneyBracket?            // null unless canStart
}
// HostBoard gains: val canStart: Boolean, val startLine: String?   (estimate when canStart, else hostText.startLocked; null with nobody)
// HostText gains: start, startTitle, startMessage, startConfirm, startKeep, starting, startFailed, startLocked, notFullAnyMore,
//   ladder, champion, championTbd, playLater, cancelRunningMessage, newTournament
```

Rules and exact copy:
- `freeze`: 1v1: one team per accepted entry (id = playerId). 2v2: `v.teams` as they are, plus `Teams.pairSolos(v.toPair as TourneyEntry(playerId, heroClass), seedFor(seed, "pair"))`; then `Bracket.draw(teamIds, seedFor(seed, "draw"))`. `entrants` from `accepted` only (the waiting list is never frozen), `name` resolved like the host rows (blank → class name). Team `name`: members' hero names joined `" & "`, prebuilt in registration order (as `Registration`'s team line), drawn by `(registeredAtMs, playerId)`.
- Host `countLine` (board only): `fillLine` + `", or remove ${f.over} to play a bracket of ${name(f.smallerSize)}"` when not full and `smallerSize != null`; lobby cards keep `fillLine`.
- `estimate`: "16 players · 15 matches · about 55 minutes"; "2 players · 1 match · about 5 minutes"; 2v2 "8 players · 4 teams · 3 matches · about 10 minutes"; minutes = nearest 5 of matches × (matchMs + countdownMs + 40 s), at least 5.
- `HostText`: start "START TOURNAMENT", startTitle "Start the tournament?", startMessage "Registration closes and the bracket is drawn. Nobody can join, leave or change hero after this.", startConfirm "Start", startKeep "Not yet", starting "Starting the tournament…", startFailed "Could not start the tournament. Press START TOURNAMENT again.", startLocked "Fill the bracket to start", notFullAnyMore "The bracket is no longer full.", ladder "LADDER", champion "CHAMPION", championTbd "To be decided", playLater "Match play comes in a later build", cancelRunningMessage "Every phone sees it was cancelled. The bracket is kept for 24 hours, then removed.", newTournament "NEW TOURNAMENT".

- [ ] **Step 1: Write the failing tests** (reuse `RegistrationTest`'s `t(...)` / `e(...)` helpers; move them to a shared test file `TourneyFixtures.kt` if both tests need them).

```kotlin
@Test fun startOnlyOnAFullBracket() {
    assertFalse(Ladder.canStart(view1v1(7))); assertTrue(Ladder.canStart(view1v1(8)))
    assertFalse(Ladder.canStart(view1v1(8, status = TourneyStatus.RUNNING)))
    assertTrue(Ladder.canStart(view1v1(40)))                         // 32 counted, 8 on the waiting list
    assertFalse(Ladder.canStart(view2v2(2)))                         // 2v2 starts at 4 players
}
@Test fun freezeRefusesWhatIsNotFull() { assertNull(Ladder.freeze(view1v1(7), Balance.default)) }   // Review Focus 2
@Test fun theWaitingListIsNotFrozen() {
    val b = Ladder.freeze(view1v1(40), Balance.default)!!
    assertEquals(32, b.entrants.size); assertEquals(31, b.matches.size)
    assertTrue(b.entrants.keys.none { it in view1v1(40).overLimit.map { e -> e.playerId } })
}
@Test fun theSameRegistrationFreezesTheSameBracket() { /* freeze twice, and with the entries list reversed: equal */ }
@Test fun twoVTwoFreezeKeepsPrebuiltAndPairsTheRest() {      // Review Focus 3
    // 2 prebuilt teams (one Mage+Mage), 5 Warrior solos, 1 Mage solo, 1 half team whose partner is over the limit (16 counted)
    val b = Ladder.freeze(v, Balance.default)!!
    assertEquals(8, b.teams.size); assertEquals(16, b.teams.values.flatMap { it.members }.toSet().size)
    assertTrue(v.teams.all { it.id in b.teams })                     // prebuilt untouched
    val drawn = b.teams.values.filter { it.id !in v.teams.map { t -> t.id } }
    assertEquals(Teams.fewestSameClass(v.toPair.map { it.heroClass }), drawn.count { sameClass(it) })
    assertEquals("Cara & Pell", b.teams.values.first { "c" in it.members }.name)
}
@Test fun theEstimateIsInBoothWords() {
    assertEquals("16 players · 15 matches · about 55 minutes", Ladder.estimate(16, TourneyFormat.ONE_V_ONE, Balance.default))
    assertEquals("2 players · 1 match · about 5 minutes", Ladder.estimate(2, TourneyFormat.ONE_V_ONE, Balance.default))
    assertEquals("8 players · 4 teams · 3 matches · about 10 minutes", Ladder.estimate(8, TourneyFormat.TWO_V_TWO, Balance.default))
    assertNull(Ladder.estimate(7, TourneyFormat.ONE_V_ONE, Balance.default))
}
// RegistrationTest
@Test fun theHostNamesTheSmallerBracket() {
    assertEquals("10 registered · 6 more fill a bracket of 16, or remove 2 to play a bracket of 8", Registration.board(view1v1(10), Balance.default).countLine)
    assertEquals("10 registered · 6 more fill a bracket of 16", Registration.lobby(/* same */).single().line)
    assertEquals("8 registered · bracket of 8 ready", Registration.board(view1v1(8), Balance.default).countLine)
    val b = Registration.board(view1v1(8), Balance.default); assertTrue(b.canStart); assertEquals("8 players · 7 matches · about 25 minutes", b.startLine)
    assertEquals("Fill the bracket to start", Registration.board(view1v1(7), Balance.default).startLine)
}
```

- [ ] **Step 2: Run to verify they fail.** `./gradlew :shared:jvmTest --tests "com.ditto.runeraid.tournament.*"`. Expected: FAIL. Existing `RegistrationTest` cases that assert a host `countLine` with a smaller size below (`grep -n countLine shared/src/commonTest`) now expect the trim suffix: update their expected strings only, and list them in the report.
- [ ] **Step 3: Implement** `Ladder.canStart/estimate/freeze` and the `board` / `HostText` additions.
- [ ] **Step 4: Run.** `./gradlew :shared:jvmTest :shared:macosArm64Test`. Expected: PASS.
- [ ] **Step 5:** Leave uncommitted.

### Task 4: The ladder: reading the bracket, every ladder line, the lobby, test results (shared)

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/ditto/runeraid/tournament/Ladder.kt`, `Registration.kt` (`lobby`, `LobbyItem`)
- Test: `LadderTest.kt`, `RegistrationTest.kt`

**Interfaces:**
- Consumes: Tasks 1–3.
- Produces:

```kotlin
enum class Side { A, B }
data class LadderMatch(val id: String, val a: String, val b: String, val winner: Side?, val next: Boolean, val mine: Boolean)
data class LadderRound(val title: String, val matches: List<LadderMatch>)       // "ROUND 1" … "FINAL"
data class HostLadder(val title: String, val nextLine: String?, val championName: String?, val rounds: List<LadderRound>)
enum class LadderState { IN, OUT, CHAMPION, NOT_IN, OVER }
data class PhoneLadder(val state: LadderState, val line: String, val partnerLine: String?, val nextLine: String?,
                       val championLine: String?, val path: List<LadderMatch>, val rounds: List<LadderRound>)
data class LadderChange(val matches: List<BracketMatch>, val champion: String?)   // the matches that changed
object Ladder {
    fun bracketOf(t: TourneyDoc): TourneyBracket?           // null: not RUNNING/DONE, or the bracket isn't whole
    fun host(t: TourneyDoc): HostLadder?
    fun phone(t: TourneyDoc, myPlayerId: String): PhoneLadder?
    fun lobbyLine(t: TourneyDoc): String?                    // running / done card line
    fun testAdvance(t: TourneyDoc, count: Int, botsWin: Boolean): LadderChange?   // count < 0 = all; null: nothing to do
}
// LobbyItem gains: val stage: TourneyStatus  (REGISTRATION, RUNNING or DONE)
```

Rules and exact copy:
- `bracketOf` is whole when: status RUNNING or DONE; `matches.size == teams.size - 1`, teams a power of two ≥ 2; every non-null `teamA`/`teamB`/`winner` names a team; every team member is an entrant; every round-1 match has both teams. Else null (Review Focus 5).
- Names: a team's frozen `name`; an unknown slot "Winner of <a> / <b>" when both of its feeder's teams are known, else "To be decided". Round titles "ROUND n", last round "FINAL".
- Host: `title` "PVP TOURNAMENT · 1V1 · STARTED" / "… · OVER"; `nextLine` "NEXT: Vex against Mara" (`Bracket.next`; null when done); `championName` the champion team's name or null (screens show `championTbd`).
- Phone (team = the frozen team containing `myPlayerId`): IN "Your next match: round 2 against Mara, 3 matches from now" / "…, 1 match from now" / "…, up next"; final "Your next match: the final against …"; opponent unknown "… against the winner of Vex / Mara, …", or "… against an opponent still to be decided, …" when that feeder's teams aren't known either; OUT "You're out in round 2. Thanks for playing!" (2v2 "Your team is out in round 2. Thanks for playing!"; the final: "in the final"); CHAMPION "You're the champion!" / "Your team is the champion!"; NOT_IN "This tournament has started. Follow the ladder below."; OVER (done, not in) "This tournament is over."; `partnerLine` 2v2 "Your partner: Gorin"; `nextLine` "Next: Vex against Mara" (null when done); `championLine` "Champion: Vex" once done; `path` = rounds' matches with `mine`.
- Lobby (`Registration.lobby`): REGISTRATION as today; RUNNING when the host is in presence or `myPlayerId` is an entrant; DONE only when an entrant; all within `MAX_AGE_MS`; `mine` = entrant for RUNNING/DONE. `line`: "Started · round 1 of 3", "Started · the final", "Over · Champion: Vex"; a running tournament without a whole bracket "Started".
- `testAdvance`: repeatedly `Bracket.next`; winner = the team with a non-bot member when exactly one team has one (`botsWin` picks the other), else `SeededRng(seedFor(seed, "test:<id>")).nextInt(2)`; `Bracket.advance(..., MatchEnd.TEST)`; returns every match that changed and the champion when the final was played.

- [ ] **Step 1: Write the failing tests.**

```kotlin
@Test fun theLadderBeforeAnyMatch() {
    val t = running1v1(8)                                         // frozen by Ladder.freeze over view1v1(8)
    val h = Ladder.host(t)!!
    assertEquals(listOf("ROUND 1", "ROUND 2", "FINAL"), h.rounds.map { it.title })
    assertEquals("NEXT: ${name(h.rounds[0].matches[0].a)} against ${h.rounds[0].matches[0].b}", h.nextLine)
    assertNull(h.championName); assertEquals("To be decided", h.rounds[1].matches[0].a)
}
@Test fun myPathAndHowFarAway() {
    val t = running1v1(8); val me = playerIn(t, "r1m3", Side.A)
    val p = Ladder.phone(t, me)!!
    assertEquals(LadderState.IN, p.state)
    assertEquals("Your next match: round 1 against ${opponent(t, me)}, 3 matches from now", p.line)
    assertEquals(listOf("r1m3", "r2m1", "r3m0"), p.path.map { it.id })
}
@Test fun theLadderMovesWithResults() {
    var t = running1v1(4); val me = playerIn(t, "r1m1", Side.A)
    t = t.applied(Ladder.testAdvance(t, 1, botsWin = false)!!)   // r1m0 played
    assertEquals("Your next match: round 1 against ${opponent(t, me)}, up next", Ladder.phone(t, me)!!.line)
    assertEquals("Started · round 1 of 2", Ladder.lobbyLine(t))
}
@Test fun outAndChampion() {
    // botsWin = true over a 1v1 of 3 bots + me: "You're out in round 1. Thanks for playing!"; all with botsWin = false:
    // CHAMPION "You're the champion!", the change carries champion, host OVER title, nextLine null, lobby "Over · Champion: <me>"
}
@Test fun twoVTwoSaysYourPartnerAndYourTeam() { /* "Your partner: Gorin", "Your team is out in round 1. Thanks for playing!" */ }
@Test fun aPhoneTheBracketLeftOutSeesTheLadderOnly() {          // Review Focus 1
    val p = Ladder.phone(running1v1(8), "late")!!
    assertEquals(LadderState.NOT_IN, p.state); assertEquals("This tournament has started. Follow the ladder below.", p.line)
    assertTrue(p.path.isEmpty()); assertEquals(3, p.rounds.size)
}
@Test fun noLadderWithoutABracket() {                           // Review Focus 5
    assertNull(Ladder.phone(running1v1(8).copy(matches = emptyList()), "p01"))
    assertNull(Ladder.host(registration1v1(8))); assertEquals("Started", Ladder.lobbyLine(running1v1(8).copy(entrants = emptyMap())))
}
@Test fun testResultsPreferPeopleOverBots() { /* a match person vs bot: the person's team wins; botsWin flips it; bot vs bot: same coin for the same seed */ }
@Test fun theLobbyListsStartedTournaments() {
    // running, host in presence, not mine: listed, stage RUNNING; running, host gone, mine: listed; done, not mine: hidden; done, mine: listed
}
```

`running1v1(n)` / `running2v2(n)` build a `TourneyDoc` with status RUNNING from `Ladder.freeze` (test helper `TourneyDoc.applied(change)` merges a `LadderChange` as the document merge would).

- [ ] **Step 2: Run to verify they fail.** `./gradlew :shared:jvmTest --tests "com.ditto.runeraid.tournament.*"`. Expected: FAIL.
- [ ] **Step 3: Implement** the functions above; `Registration.status` keeps "This tournament has started." / "This tournament is over." for its closed states (the phone shows the ladder's line instead when `Ladder.phone` is non-null).
- [ ] **Step 4: Run.** `./gradlew :shared:jvmTest :shared:macosArm64Test :android:net:test`. Expected: PASS (android/net compiles against the new `LobbyItem.stage`).
- [ ] **Step 5:** Leave uncommitted.

### Task 5: The host: START, test results, running relaunch, CANCEL running (Apple)

Load `swift-sdk` first.

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRFormat/TourneyResume.swift`, `TourneySwitch.swift`
- Test: `apple/Packages/RRNet/Tests/RRFormatTests/TourneyResumeTests.swift`, `TourneySwitchTests.swift`
- Modify: `apple/Packages/RRNet/Sources/RRNet/TourneyModel.swift` (snapshots + `TourneyHostRules` additions), `TournamentHost.swift`
- Modify: `apple/RuneRaidHost/RuneRaidHostApp.swift` (`SharedTourneyHostRules`)

**Interfaces:**
- Consumes: Kotlin `Ladder.freeze/host/testAdvance`, `Registration.board` (Tasks 3–4) through the adapter; `Tourney.startDocument/resultDocument/hostDocument` (Task 2); `TournamentSync.write`.
- Produces:

```swift
// TourneyModel.swift
public enum TourneySide: Sendable { case a, b }
public struct TourneyLadderMatch: Identifiable, Equatable, Sendable { public var id, a, b: String; public var winner: TourneySide?; public var next, mine: Bool }
public struct TourneyLadderRound: Equatable, Sendable { public var title: String; public var matches: [TourneyLadderMatch] }
public struct TourneyHostLadder: Equatable, Sendable { public var title: String; public var nextLine, championName: String?; public var rounds: [TourneyLadderRound] }
// TourneyHostBoard gains canStart: Bool, startLine: String?; TourneyHostText gains Task 3's fields
// TourneyHostRules gains:
func ladder(_ data: TourneyData, tournamentID: String) -> TourneyHostLadder?
func stage(_ data: TourneyData, tournamentID: String) -> Tourney.Status?
func freeze(_ data: TourneyData, tournamentID: String) -> Tourney.Start?             // nil: not full any more
func testAdvance(_ data: TourneyData, tournamentID: String, count: Int, botsWin: Bool) -> Tourney.Result?
// TournamentHost
public enum Stage: Sendable { case setup, registration, running, done }
public var stage: Stage { get }                     // from the document's status; .setup with nothing open
public var ladder: TourneyHostLadder? { get }
public private(set) var startState: StartState     // .idle, .writing, .failed, .notFull
public func start()
public func newTournament()                         // .done → .setup, clears the shown tournament
// RRFormat
extension Tourney.ResumeDecision { case adoptRunning(String) }   // new case: rewrite hostDocument, show the ladder
public enum TourneySwitch { public struct Advance: Equatable { public var count: Int /* -1 = all */; public var botsWin: Bool }
    public static func advance(_ value: String?) -> Advance?; public static func start(_ value: String?) -> Bool }
```

Behaviour:
- `start()`: only when `board.canStart` and nothing is writing; `freeze` from the current `tourneyData`; nil → `startState = .notFull` ("The bracket is no longer full.", nothing written); else write `Tourney.startDocument`; failure → `.failed` (`startFailed`); `tourneyOpenID` is kept (the saved id now names a running tournament). Log `tourney: started <id>: <n> players, <m> matches`.
- `remove` and `RR_TOURNEY_BOTS` / `RR_TOURNEY_REMOVE` do nothing unless `stage == .registration` (log line). `cancel()` works in `.registration` and `.running`. `modeLockLine` locks the switch while running with "Cancel the tournament first": `Registration.modeLockLine` gains `tournamentRunning: Boolean = false` (checked after the launch line, before `registrationOpen`), passed through `TourneyHostRules.modeLockLine`.
- Result write landing with a champion: `stage` `.done`, `tourneyOpenID` cleared, mode switch free.
- `Tourney.resume`: `status == .running` → (versions differ → `.cancel(.otherVersion)`; older than 24 h → `.forget(.tooOld)`; Raid table in use → `.hold(.raidTableInUse)`; else `.adoptRunning(id)`); `.done` and `.cancelled` stay `.forget(.closed)`. On `.adoptRunning` the host writes `hostDocument`, takes the tournament (PVP TOURNAMENT, seats paused), logs `tourney: resumed running tournament <id> (ladder only until phase 6)`.
- Launch order in `applyLaunchSwitches`: resume → `RR_TOURNEY` (ignored with `tourney: RR_TOURNEY=<v>: tournament <id> is running; kept` while one runs) → `RR_TOURNEY_BOTS` → `RR_TOURNEY_REMOVE` → `RR_TOURNEY_START=1` (waits up to 10 s for the bracket to be full in `tourneyData`, then `start()`; else `tourney: RR_TOURNEY_START: the bracket is not full (<countLine>); not started`) → `RR_TOURNEY_ADVANCE` (once the running document has loaded; one `resultDocument` with every change; `tourney: RR_TOURNEY_ADVANCE: recorded <k> test result(s)`) → `RR_TOURNEY=cancel`.
- `SharedTourneyHostRules`: translation only (Kotlin `BracketMatch` → `Tourney.Match`, `FrozenEntrant` → `Tourney.Entrant`, `HostLadder` → `TourneyHostLadder`).

- [ ] **Step 1: Write the failing tests.** `TourneyResumeTests`: `aRunningTournamentIsAdoptedNotForgotten` (`.adoptRunning(id)`), `aRunningTournamentFromAnotherBuildIsCancelled`, `aRunningTournamentOlderThanADayIsForgotten`, `aRunningTournamentWaitsForAnIdleRaidTable` (`.hold(.raidTableInUse)`), `aFinishedTournamentIsForgotten` (`.forget(.closed(.done))`). `TourneySwitchTests`: `advance("2") == Advance(count: 2, botsWin: false)`, `advance("all") == Advance(count: -1, botsWin: false)`, `advance("1:bots") == Advance(count: 1, botsWin: true)`, `advance("0") == nil`, `advance("x") == nil`, `advance(nil) == nil`; `start("1") == true`, `start("0") == false`, `start(nil) == false`. Kotlin `RegistrationTest.aRunningTournamentLocksTheModeSwitch` ("Cancel the tournament first").
- [ ] **Step 2: Run to verify they fail.** `swift test --package-path apple/Packages/RRNet --filter "TourneyResumeTests|TourneySwitchTests"`; `./gradlew :shared:jvmTest --tests "com.ditto.runeraid.tournament.RegistrationTest"`. Expected: FAIL.
- [ ] **Step 3: Implement** the RRFormat changes, the model, `TournamentHost` and the adapter.
- [ ] **Step 4: Run.** `swift test --package-path apple/Packages/RRNet`; `./gradlew :shared:jvmTest`; build the host for macOS and the iPad simulator (AGENTS.md commands). Expected: PASS, success.
- [ ] **Step 5: Smoke test on the Mac host** (isolated: `RR_TRANSPORTS=ble RR_TCP_LISTEN=4040 RR_TCP_LISTEN_LOCAL=1`, `RR_HOST_CODE=TSTX`): launch 1 `RR_TOURNEY=1v1 RR_TOURNEY_BOTS=7 RR_TOURNEY_START=1` → log `RR_TOURNEY_START: the bracket is not full (7 registered · 1 more fills a bracket of 8, or remove 3 to play a bracket of 4)`; launch 2 `RR_TOURNEY_BOTS=8 RR_TOURNEY_START=1` → `started … 8 players, 7 matches`; launch 3 plain → `resumed running tournament`; launch 4 `RR_TOURNEY_ADVANCE=3` → `recorded 3 test result(s)`; launch 5 `RR_TOURNEY_ADVANCE=all` → champion written, `tourneyOpenID` cleared; launch 6 plain → RAID. Then 1v1 again to `running` and `RR_TOURNEY=cancel` → cancelled, RAID.
- [ ] **Step 6:** Leave uncommitted.

### Task 6: The host's screens (START, ladder, booth bracket, champion)

Use the Xcode skills for SwiftUI.

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRNet/HostTournamentViews.swift` (`HostTournamentControls`, `HostTournamentBoardView`), `HostLobbyView.swift` only if the detail switch needs the stage
- Create: `apple/Packages/RRNet/Sources/RRNet/HostLadderView.swift` (`HostBracketView`, `LadderMatchBox`, `ChampionBox`)

**Interfaces:**
- Consumes: `TournamentHost.stage/ladder/startState/start()/newTournament()/cancel()`, `TourneyHostBoard.canStart/startLine`, `TourneyHostText` (Task 5).
- Produces: no API; screens.

What each screen holds:
- **Registration (sidebar):** as today, plus `startLine` under the count and START TOURNAMENT (`tourney_start`, the one obvious next button) greyed with `startLocked` when `!canStart`; confirmation `startTitle` / `startLine` + `startMessage` / `startConfirm` / `startKeep`; `starting`, `startFailed`, `notFullAnyMore` lines.
- **Running (sidebar):** `ladder.title`, `nextLine`, `playLater` (muted), the entrant rows without REMOVE, CANCEL TOURNAMENT with `cancelRunningMessage`.
- **Done (sidebar):** `tourney_champion` icon, `champion` heading, `championName`, NEW TOURNAMENT.
- **Booth display (`HostTournamentBoardView`) running / done:** `title` large, `nextLine`, `HostBracketView`: one column per round (`title` on top, `tourney_ladder` icon by the heading `ladder`), match boxes with both names (winner gold, loser muted, the `next` match outlined in gold), a `ChampionBox` at the right (`tourney_champion`, `champion`, the name or `championTbd`). Fits the width; scrolls vertically for 16 and 32.

- [ ] **Step 1: Build** the host for the iPad simulator and macOS. Expected: success.
- [ ] **Step 2: Look at it on an iPad simulator host** with Task 5 Step 5's launches (8 players 1v1; 32 players 1v1 with `RR_TOURNEY_BOTS=32`; 2v2 `RR_TOURNEY=2v2 RR_TOURNEY_BOTS=warrior+mage,cleric,mage,rogue,rogue,warrior,cleric` then START): screenshots of the sidebar and booth display at registration (7 and 8), running before and after `RR_TOURNEY_ADVANCE=3`, and done, landscape and portrait. Expected: Task 3–4 copy, no player id on screen, 32 readable with scrolling.
- [ ] **Step 3: Check by hand on the Mac host:** START greyed at 7 with "Fill the bracket to start"; at 8 the dialog shows "8 players · 7 matches · about 25 minutes"; "Not yet" keeps registration; Start → ladder; CANCEL on the running tournament → RAID free again; after a done run NEW TOURNAMENT → the format picker.
- [ ] **Step 4:** Leave uncommitted.

### Task 7: Apple phone: the ladder

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRNet/TourneyModel.swift` (`TourneyPhoneLadder`, `TourneyLadderState`, `TourneyLobbyItem.stage`, `TourneyPhoneRules.ladder`), `TournamentClient.swift`, `TournamentLobbyView.swift`
- Create: `apple/Packages/RRNet/Sources/RRNet/TournamentLadderView.swift`
- Modify: `apple/Packages/RRNet/Sources/RRFormat/TourneyPick.swift`, test `TourneyPickTests.swift`
- Modify: `apple/RuneRaidPlayer/RuneRaidPlayerApp.swift` (`SharedTourneyPhoneRules.ladder`, `lobby` stage)

**Interfaces:**
- Consumes: Kotlin `Ladder.phone`, `Registration.lobby` (Task 4) through the adapter.
- Produces: `public enum TourneyLadderState: Sendable { case inBracket, out, champion, notIn, over }`; `public struct TourneyPhoneLadder: Equatable, Sendable { state; line; partnerLine, nextLine, championLine: String?; path: [TourneyLadderMatch]; rounds: [TourneyLadderRound] }`; `TourneyPhoneRules.ladder(_ data: TourneyData, tournamentID: String, myPlayerID: String) -> TourneyPhoneLadder?`; `TournamentClient.ladder: TourneyPhoneLadder?` (for `selectedID`); `Tourney.Pick.writable(_ ids: [String], stage: (String) -> Tourney.Status?) -> [String]` (only ids whose stage is `.registration`; twin `TourneyPick.writable`).

Behaviour:
- Every automatic write (`heroChanged` / `followHero`, `leaveFullTeams`, `clearPlayer`'s withdraw-first, `applyLaunchSwitch`) goes through `Tourney.Pick.writable` first; REGISTER / WITHDRAW / team buttons are not shown while `ladder != nil`.
- `TournamentLobbyView`: when `client.ladder != nil` the hero shelf, status line and buttons give way to `TournamentLadderView` (one column): `line` (gold for IN / CHAMPION), `partnerLine`, `nextLine`, `championLine` with `tourney_champion`, heading "YOUR PATH" with `path` rows ("ROUND 1 · Vex against Mara", winner marked, the next one "Up next"), heading "ALL MATCHES" with `tourney_ladder` and each round's rows. Headings come from `TourneyPhoneText` (add `ladder` "LADDER", `yourPath` "YOUR PATH", `allMatches` "ALL MATCHES", `upNext` "Up next" to Kotlin `PhoneText` and the Swift twin).

- [ ] **Step 1: Write the failing test** `TourneyPickTests.writableLeavesStartedTournamentsAlone`: ids `["a","b","c"]` with stages `registration, running, nil` → `["a"]`.
- [ ] **Step 2: Run to verify it fails.** `swift test --package-path apple/Packages/RRNet --filter TourneyPickTests`. Expected: FAIL.
- [ ] **Step 3: Implement** the model, adapter, client guard and views.
- [ ] **Step 4: Run.** `swift test --package-path apple/Packages/RRNet`; build the player for the iOS simulator and macOS. Expected: PASS, success.
- [ ] **Step 5: End to end on the Mac** (isolated mesh as Task 5 Step 5): Mac host 1v1 with `RR_TOURNEY_BOTS=6`, the Mac player and an iPhone simulator register (`RR_TOURNEY=register`), host relaunch `RR_TOURNEY_START=1`. Expected: both phones show the ladder with "Your next match: round 1 against …, N matches from now", their path, ALL MATCHES; a hero change on a phone writes nothing (log); relaunch host `RR_TOURNEY_ADVANCE=2` → the lines move; `RR_TOURNEY_ADVANCE=all:bots` → one phone reads "You're out in round …"; then a fresh 2v2 to START → "Your partner: …". Screenshots on an iPhone simulator portrait and landscape and an iPad simulator (one column).
- [ ] **Step 6:** Leave uncommitted.

### Task 8: Android phone: the ladder

Load `kotlin-sdk` first.

**Files:**
- Modify: `android/net/src/main/kotlin/com/ditto/runeraid/net/TournamentClient.kt` (`UiState.ladder: PhoneLadder?`), `TourneyPick.kt` (`writable`), test `android/net/src/test/kotlin/com/ditto/runeraid/net/TourneyPickTest.kt`
- Modify: `android/app/src/main/kotlin/com/ditto/runeraid/android/TournamentScreens.kt` (`LadderSection`)

**Interfaces:**
- Consumes: `Ladder.phone`, `Registration.lobby`, `Registration.phoneText` (Tasks 4, 7).
- Produces: Kotlin twin of Task 7: `TourneyPick.writable(ids: List<String>, stage: (String) -> TourneyStatus?): List<String>` (same vectors), `UiState.ladder`. Behaviour, copy and layout exactly Task 7's (one column, `GameBrand` header, Pixelify, `Palette`, effects via `Fx.kt` rules if any animation is added; none is planned).

- [ ] **Step 1: Write the failing test** `TourneyPickTest.writableLeavesStartedTournamentsAlone` (Task 7 vectors).
- [ ] **Step 2: Run to verify it fails.** `./gradlew :android:net:testDebugUnitTest --tests "com.ditto.runeraid.net.TourneyPickTest"`. Expected: FAIL.
- [ ] **Step 3: Implement** the client guard, `UiState.ladder` and `LadderSection`.
- [ ] **Step 4: Run.** `./gradlew :android:net:test :android:app:assembleDebug`. Expected: PASS, success.
- [ ] **Step 5: End to end on a physical phone** (Pixel 10, `adb devices -l`): Mac host as Task 7 Step 5, the Pixel registers by hand (`--es hero … --es classId …`), START, ADVANCE. Expected: the Pixel and the Mac player show the same next line and rounds; a hero change on the Pixel writes nothing after START. Screenshots on the Pixel 10 and the Pixel 6 (low-end, small screen). Restore the phone.
- [ ] **Step 6:** Leave uncommitted.

### Task 9: Docs, switches and skills

**Files:**
- Modify: `AGENTS.md` (switch table: `RR_TOURNEY_START`, `RR_TOURNEY_ADVANCE`, `RR_TOURNEY=cancel` also on a running tournament, `RR_TOURNEY=1v1|2v2` ignored while one runs; "Where things live": the bracket fields of `tournaments`, `Ladder` in `shared/.../tournament/`)
- Modify: `docs/guide/03-networking.md` (the `tournaments` field table: `entrants`, `teams` (2v2), `matches`, `startedAt`, `champion`, who writes what and when, the START / result / host documents, the size budget and measured sizes), `05-game-rules.md` (new "### START and the ladder (`tournament/Ladder.kt`)": the gate, freeze, seeds, estimate, every line, test names; `matchesBefore` fix; `MatchEnd.TEST`), `06-game-flow-and-screens.md` (host START / ladder / champion / NEW TOURNAMENT; the phone ladder), `02-tools-testing-and-art.md` (switches and a lab recipe for a bracket run), `07-platform-map.md`, `09-known-gaps.md` (new "## PvP Tournament, phase 3: bracket": no match play, test results only, no RESUME button, no FORFEIT, no WATCH, no `currentMatchId`)
- Modify: `.agents/skills/rune-raid-networking/SKILL.md`, `rune-raid-game-rules/SKILL.md`, `rune-raid-overview/SKILL.md`, `rune-raid-build-and-test/SKILL.md`
- Modify: `docs/STATUS.md` (new top entry), `docs/skill-findings/FINDINGS.md` (phase 3 summary or "none found"), the spec (one dated 2026-11-28 note under "Documents": no `teams` in 1v1, no entrant `peerKey`, null match fields left out, `how: "test"`, `startedAt`)

Switch lines (AGENTS.md style, in the existing cell): `RR_TOURNEY_START=1` (host: press START TOURNAMENT once the open registration's bracket is full, after `RR_TOURNEY_BOTS` / `RR_TOURNEY_REMOVE`; logged and ignored when it isn't full), `RR_TOURNEY_ADVANCE=<n>|all[:bots]` (host: record the next n or all results of the running tournament as test results, people beat bots unless `:bots`; a relaunch re-adopts the running tournament, so it can be repeated).

- [ ] **Step 1: Write the docs.** Every behaviour sentence matches the code as built.
- [ ] **Step 2: Check names.** `grep -rn "Ladder\.\|RR_TOURNEY_START\|RR_TOURNEY_ADVANCE\|startDocument\|adoptRunning" docs AGENTS.md .agents/skills` and open each hit. Expected: no name the code doesn't have; no personal names, UDIDs or serials.
- [ ] **Step 3:** Leave uncommitted.

### Task 10: Full check and the hardware run

**Files:**
- Modify: `docs/STATUS.md` (results), `docs/skill-findings/` (any finding)

**Interfaces:**
- Consumes: Tasks 1–9.

- [ ] **Step 1: Full build and tests.** `tools/build-all.sh` → 12 × PASS in `build/logs/summary.txt`; `swift run --package-path tools/fixturegen fixturegen --check` → no change; `swift test --package-path apple/Packages/RRNet`; `./gradlew :shared:jvmTest :shared:macosArm64Test :android:net:test`. Expected: 0 failures.
- [ ] **Step 2: Balance gates.** `./gradlew :shared:simulate`. Expected: every gate passes and the report differs only in its header line (revert it).
- [ ] **Step 3: Record and install.** Write down each device's state (heroes, selected hero, saved settings, bot mode). Install the final builds on the iPad mini (host), the iPhone 11, the Pixel 10, the Pixel 6a and the Pixel 6 (`adb devices -l`; Mac host and player too if the Mac is unlocked).
- [ ] **Step 4: 1v1 bracket run.** iPad launch 1 `devicectl device process launch -e '{"RR_HOST_CODE":"LABX","RR_TOURNEY":"1v1","RR_TOURNEY_BOTS":"4"}' com.ditto.runeraid.host`; the iPhone registers with `RR_TOURNEY=register`, the Pixel 10 and Pixel 6a by hand (7); launch 2 `RR_TOURNEY_START=1` → logged not full, START greyed (Mac host: "Fill the bracket to start"); the Pixel 6 registers by hand with `--es transports ble` (8); launch 3 `RR_TOURNEY_START=1` → every phone shows its ladder, the same NEXT line, "Your next match: round 1 against …"; a hero change on the Pixel 10 writes nothing (log) and changes nothing on the host; the Bluetooth-only Pixel 6 shows the ladder too. Launch 4 plain → re-adopted, same bracket. Launch 5 `RR_TOURNEY_ADVANCE=2` → lines move on every phone. Launch 6 `RR_TOURNEY_ADVANCE=1:bots` → a phone reads "You're out in round 1. Thanks for playing!". Launch 7 `RR_TOURNEY_ADVANCE=all` → champion on the iPad and "Champion: …" on every phone; the iPad back in RAID after a plain launch 8.
- [ ] **Step 5: 2v2 bracket run.** iPad `RR_TOURNEY=2v2 RR_TOURNEY_BOTS=warrior+mage,cleric,mage`; the iPhone CREATE, the Pixel 10 JOIN, the Pixel 6a and Pixel 6 PLAY SOLO (8); relaunch `RR_TOURNEY_START=1` → "Your partner: …" on the solos (drawn) and the team; `RR_TOURNEY_ADVANCE=1`; then `RR_TOURNEY=cancel` on the running tournament → "This tournament was cancelled." on every phone, the iPad in RAID.
- [ ] **Step 6: Mac click checks** (only if the Mac is unlocked): Task 6 Step 3 on the Mac host with the lab phones.
- [ ] **Step 7: Clean the lab mesh.** `RR_REMOVE_BOT_RECORDS=list`, read it, `=1` only for records from this run (phase 3 writes no run or Arena records; expect none). Remove any test heroes made on the phones.
- [ ] **Step 8: Leave the devices as found.** Restore every phone's heroes, selection and settings (drop `claimCodeNext` / `claimCodeNextRun` from any prefs backup restored); no test switch, bot mode or test hero left; the iPad host relaunched with only `RR_HOST_CODE=LABX`, in RAID, no registration or tournament open (check the log: no `resumed`).
- [ ] **Step 9: Report in `docs/STATUS.md`** what ran where; anything seen only on a simulator or the Mac under "Not verified on hardware". Leave uncommitted.

---

## Self-review (2026-11-28)

- **Spec coverage, phase 3 row:** 2v2 solo pairing at START (Task 3 `freeze`, `pairSolos` with a derived seed); the live count (already in phase 2; the host's smaller-bracket option and START line added in Task 3); START only on a full bracket, counted entries only (Tasks 3, 5, 6); the bracket in the document with readers and Swift write twins on shared vectors (Task 2); ladder screens on the host (Task 6) and phones (Tasks 7, 8); the time estimate (Task 3). "Bracket rules": single elimination, no byes, 32 max (phase 1, used as is); seed fixes draw and teams (Task 1 `seedFor`). "2v2 teams": prebuilt untouched, half teams and demoted paired, "Your partner: Gorin" (Tasks 3, 4). "Documents": `entrants`, `teams`, `matches`, `champion` maps (Task 2; `currentMatchId` deferred, Ruling). STATUS known items: `matchesBefore`, one seed per use, `fill.full` before `draw` (Tasks 1, 3).
- **Out on purpose:** match play, `currentMatchId`, YOU'RE UP and the call vibration (phase 4), WATCH (5), FORFEIT and the RESUME button (6), 2v2 matches (7), records (8).
- **Types:** Kotlin `TourneyBracket` / `FrozenEntrant` / `FrozenTeam` / `LadderMatch` / `LadderRound` / `HostLadder` / `PhoneLadder` / `LadderChange`; Swift `Tourney.Start` / `Tourney.Result` / `Tourney.Match` (RRFormat, writes) and `TourneyHostLadder` / `TourneyPhoneLadder` / `TourneyLadderRound` / `TourneyLadderMatch` (RRNet snapshots); `TourneyPick.writable` twins.
- **Review Focus:** each line has its test in Tasks 2–5, 7–8 or a hand check in Task 5 Step 5.
