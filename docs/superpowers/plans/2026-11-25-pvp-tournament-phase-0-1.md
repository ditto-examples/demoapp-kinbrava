# PvP Tournament, phases 0 and 1 — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Measure how many phones one host can stream to (phase 0), and build the tournament's pure rules in shared Kotlin: bracket fill and draw, 2v2 teams, and the host-run 1v1 match engine `ArenaRoom` (phase 1).

**Architecture:** Phase 0 adds one host test switch that sends Raid-sized traffic to every connected phone, seated or not, and a measured run on the lab devices. Phase 1 adds three pure Kotlin units in `shared/` with no Ditto and no UI: `Bracket`, `Teams` (package `tournament`) and `ArenaRoom` (package `rules`), which drives the existing `ArenaHero` on one clock the way `RaidRoom` drives a raid. No app screen, document or stream message changes in this plan.

**Tech Stack:** Kotlin Multiplatform (`:shared`, `kotlin.test`), Swift (RRNet `TableHost` / `StreamHub`) for the phase 0 switch, the lab devices.

**Spec:** `docs/superpowers/specs/2026-11-25-pvp-tournament-design.md` (read it first; this plan covers its phases 0 and 1 only).

## Global Constraints

- Game rules live only in `shared/` (no Ditto, no UI). Game numbers only in `balance/balance.json`; this plan adds none.
- Never edit generated code (`shared/build`, protobuf output, `proto/fixtures`). No proto change in this plan.
- Today's Arena and Raid must behave exactly as before: `ArenaHero`, `ArenaRules`, `ArenaWitness`, `RaidRoom` are not changed (Task 5 may only *add* nothing to them; it uses their public API).
- Before touching `StreamHub` / `TableHost` (Task 1) load the Ditto skills `data-streams` and `swift-sdk`; a skill that is wrong or silent gets a `docs/skill-findings/SF-###.md` (AGENTS.md).
- A full bracket only: team counts 2, 4, 8, 16 (and 32 in 1v1). `Bracket.MAX_PLAYERS = 32`. No byes.
- Team code: 4 letters from `ACDEFHJKMNPRTUVWXY`.
- No draws: time limit → higher team HP share → more damage dealt → replay.
- Developer logs may use slots; nothing in this plan is player-facing text.
- **Commits:** do not commit or push unless the user asks in the session. Work on a branch (`pvp-tournament-rules`), not `main`.
- Android checks run on the physical lab devices, not the emulator. Leave devices as found: the iPad host ends launched with only `RR_HOST_CODE=LABX`.
- Done for phase 1 means `./gradlew :shared:jvmTest` passes and `tools/build-all.sh` shows 12 × PASS.

## Review Focus

Inputs the spec implies that are most likely to bite at a booth; each has a test in the named task.

1. **Registration counts at the edges** (0, 1, exactly full, 33): `Bracket.fill` never throws and never reports a size above 32 (Task 3).
2. **Team codes typed by people**: lower case, spaces around, same code on three entries, two entries with the same `registeredAt` → normalised, earliest two win, deterministic tie-break (Task 4).
3. **A result reported twice or for the wrong team** (the host presses twice, a restart replays): `Bracket.advance` leaves the bracket unchanged (Task 3).
4. **A cast the room must refuse without charging power**: from a slot not in the match, at your own hero, at a knocked-out hero, after the match ended (Task 5).
5. **Time going backwards** (`nowMs` smaller than the last call, as after a host clock hiccup): `ArenaRoom` treats it as the last time it saw; no crash, no un-ending of a finished match (Task 6).

---

## Phase 0 — Measure

### Task 1: Host fan-out test switch `RR_FANOUT=1`

Raid seats 4 phones; a fifth phone's Hello gets no seat and no `State`. The tournament needs to know how many phones can hold `rr_ctrl` + `rr_live` with 10 Hz traffic. This switch gives unseated phones the same traffic as seated ones.

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRNet/TableHost.swift` (next to the other `ProcessInfo.processInfo.environment[...]` switches, lines ~125–182; the 10 Hz state send)
- Modify: `apple/Packages/RRNet/Sources/RRNet/TableClient.swift`, `android/net/src/main/java/.../TableClient.kt` only if Step 1 finds they act on a `State` while unseated
- Modify: `AGENTS.md` (switch list), `docs/guide/02-tools-testing-and-art.md` (Apple switch table)

**Interfaces:**
- Produces: host env switch `RR_FANOUT=1`; host log line every 5 s `fanout: <n> peers with rr_live, <sent>/s sent, <refused> refused`.

- [ ] **Step 1: Confirm what an unseated phone does today.** Read `TableHost.handle` (Hello, `slotFor`) and both `TableClient`s' `State` handling. Write down in the task report: (a) does a fifth phone keep both streams open with Ping/Pong; (b) does a `TableClient` that never got `Welcome` ignore `State`. If (b) is "no", add the guard (drop `State` unless the phase is `connected`) on both platforms, same behaviour.
- [ ] **Step 2: Add `public let fanoutTest = ProcessInfo.processInfo.environment["RR_FANOUT"] == "1"` to `TableHost`.** When true, the 10 Hz loop also sends the current `State` envelope (the one built for slot 0) on `rr_live` to every hub peer that has an open `rr_live` stream and no seat. Seated phones are unaffected. Count sends and `send(...) == false` results, and add the `fanout:` line to the hub's 5 s log.
- [ ] **Step 3: Build.** Run: `xcodebuild -project apple/RuneRaid.xcodeproj -scheme RuneRaidHost -destination 'platform=macOS' -skipPackagePluginValidation ARCHS=arm64 CODE_SIGN_IDENTITY=- build` and `./gradlew :android:app:assembleDebug`. Expected: both succeed.
- [ ] **Step 4: Smoke test on the Mac.** Mac host with `RR_HOST_CODE=FANX RR_FANOUT=1`, five players (Mac player + simulators over LAN, `RR_JOIN_CODE=FANX`). Expected in the host log: `fanout: 1 peers with rr_live, 10/s sent, 0 refused` (±1/s), and the fifth player's `stats` line shows `live` receive ≈ 10/s.
- [ ] **Step 5: Document the switch** in `AGENTS.md` and guide 02 ("`RR_FANOUT=1` (host: send State to phones without a seat too; fan-out measurements)").

### Task 2: Measure the fan-out on the lab devices

**Files:**
- Create: `docs/tournament-fanout.md`
- Modify: `docs/superpowers/specs/2026-11-25-pvp-tournament-design.md` ("Watching": replace the open risk with the measured cap)

**Interfaces:**
- Consumes: `RR_FANOUT=1` (Task 1), `RR_TRANSPORTS=all|lan|p2p|ble`, `RR_HOST_CODE`, Android `--es joinCode`, the 5 s `stats` lines (RTT median, recv/s per topic, `max gap ms ctrl … live …`).
- Produces: `docs/tournament-fanout.md` with the table below and one line: **"Safe phones per host: N (Bluetooth-only), M (P2P Wi-Fi), K (LAN)"**. Phase 5 reads this as the spectator cap.

- [ ] **Step 1: Install** the Task 1 builds on the physical iPad host and every lab phone (`adb devices -l`; iPhone 14; the Mac player counts as one more peer). Note each phone's current state (hero, saved code, bot mode) to restore later.
- [ ] **Step 2: Run the matrix.** Host: `devicectl device process launch -e '{"RR_HOST_CODE":"LABX","RR_FANOUT":"1","RR_TRANSPORTS":"<mode>"}' com.ditto.runeraid.host…` (recipe in guide 02). For each mode in `ble`, `p2p`, `all`: join 4 phones, then 6, then every phone available; hold each step 3 minutes. Phones join with `RR_JOIN_CODE=LABX` / `--es joinCode LABX` and the matching transports switch.
- [ ] **Step 3: Collect** per step, from the host log and each phone's log (`adb logcat -s RuneRaid`): RTT median and worst median across phones, lowest `live` recv/s on any phone, longest `max gap ms live`, number of streams closed by the silence rules, host `refused` count.
- [ ] **Step 4: Write `docs/tournament-fanout.md`**: date, builds, devices, one table row per (mode, phone count) with those columns, and the verdict. A step is **safe** when, for the whole 3 minutes, no stream was closed for silence, every phone's `live` recv stayed ≥ 8/s, and the worst RTT median was ≤ 200 ms. The safe count per mode is the largest safe step.
- [ ] **Step 5: Update the spec's "Watching" section** with the three numbers and the chosen spectator cap (the Bluetooth-only number minus the 2 or 4 fighters, at least 0).
- [ ] **Step 6: Restore the devices**: remove test launches, restore heroes and saved codes, relaunch the iPad host with only `RR_HOST_CODE=LABX`.

If the hardware is not at hand, stop after Task 1 and report Task 2 as "not run"; phase 1 does not depend on it.

---

## Phase 1 — Rules

All new Kotlin goes in `shared/src/commonMain/kotlin/com/ditto/runeraid/`, tests in `shared/src/commonTest/kotlin/com/ditto/runeraid/` (same sub-package), `kotlin.test` as in `rules/ArenaTest.kt`.

### Task 3: `Bracket` — fill, draw, advance, ladder

**Files:**
- Create: `shared/src/commonMain/kotlin/com/ditto/runeraid/tournament/Bracket.kt`
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/tournament/BracketTest.kt`

**Interfaces:**
- Consumes: `com.ditto.runeraid.rules.SeededRng(seed: Long)` (`nextInt(bound)`).
- Produces:

```kotlin
package com.ditto.runeraid.tournament

enum class TourneyFormat(val teamSize: Int, val minPlayers: Int) { ONE_V_ONE(1, 2), TWO_V_TWO(2, 4) }

/** All sizes are in players. */
data class BracketFill(
    val registered: Int,
    val full: Boolean,        // registered is exactly a bracket size
    val nextSize: Int,        // the bracket to fill: smallest size >= registered (capped at 32)
    val missing: Int,         // nextSize - registered, 0 when full or over 32
    val smallerSize: Int?,    // largest size < registered, null if none
    val over: Int,            // registered - smallerSize, 0 when smallerSize is null
    val atCapacity: Boolean,  // registered >= 32: phones show "This tournament is full"
)

enum class MatchStatus { PENDING, CALLED, LIVE, DONE }
enum class MatchEnd { PLAYED, FORFEIT }

data class BracketMatch(
    val id: String,           // "r<round>m<index>", round from 1, index from 0: "r1m0"
    val round: Int, val index: Int,
    val teamA: String?, val teamB: String?,   // null until the feeding match is done
    val status: MatchStatus = MatchStatus.PENDING,
    val winner: String? = null, val how: MatchEnd? = null,
    val feedsMatch: String?,  // null for the final; winner of index i feeds index i/2, as teamA when i is even
)

object Bracket {
    const val MAX_PLAYERS = 32
    fun sizes(format: TourneyFormat): List<Int>           // 1v1: 2,4,8,16,32   2v2: 4,8,16,32
    fun fill(registered: Int, format: TourneyFormat): BracketFill
    fun draw(teamIds: List<String>, seed: Long): List<BracketMatch>   // every round's matches; round 1 teams from a seeded shuffle
    fun next(matches: List<BracketMatch>): BracketMatch?  // not DONE, both teams known; lowest round, then lowest index
    fun advance(matches: List<BracketMatch>, matchId: String, winner: String, how: MatchEnd): List<BracketMatch>
    fun champion(matches: List<BracketMatch>): String?    // the final's winner
    fun matchesBefore(matches: List<BracketMatch>, teamId: String): Int?  // matches played before this team's next one; null if out or champion
    fun matchCount(teams: Int): Int                       // teams - 1
}
```

- [ ] **Step 1: Write the failing tests** in `BracketTest`:

```kotlin
@Test fun fillSaysHowManyMore() {
    assertEquals(BracketFill(5, false, 8, 3, 4, 1, false), Bracket.fill(5, TourneyFormat.ONE_V_ONE))
    assertEquals(BracketFill(8, true, 8, 0, 4, 4, false), Bracket.fill(8, TourneyFormat.ONE_V_ONE))
    assertEquals(BracketFill(10, false, 16, 6, 8, 2, false), Bracket.fill(10, TourneyFormat.ONE_V_ONE))
    assertEquals(BracketFill(6, false, 8, 2, 4, 2, false), Bracket.fill(6, TourneyFormat.TWO_V_TWO))
    assertEquals(BracketFill(7, false, 8, 1, 4, 3, false), Bracket.fill(7, TourneyFormat.TWO_V_TWO))
}
@Test fun fillAtTheEdges() {                               // Review Focus 1
    assertEquals(BracketFill(0, false, 2, 2, null, 0, false), Bracket.fill(0, TourneyFormat.ONE_V_ONE))
    assertEquals(BracketFill(1, false, 2, 1, null, 0, false), Bracket.fill(1, TourneyFormat.ONE_V_ONE))
    assertEquals(BracketFill(2, false, 4, 2, null, 0, false), Bracket.fill(2, TourneyFormat.TWO_V_TWO))
    assertEquals(BracketFill(32, true, 32, 0, 16, 16, true), Bracket.fill(32, TourneyFormat.ONE_V_ONE))
    assertEquals(BracketFill(33, false, 32, 0, 32, 1, true), Bracket.fill(33, TourneyFormat.ONE_V_ONE))
    assertEquals(Bracket.fill(0, TourneyFormat.ONE_V_ONE), Bracket.fill(-3, TourneyFormat.ONE_V_ONE))
}
@Test fun drawOfEightHasSevenMatches() {
    val m = Bracket.draw((1..8).map { "t$it" }, seed = 42)
    assertEquals(7, m.size); assertEquals(Bracket.matchCount(8), m.size)
    assertEquals(listOf(4, 2, 1), listOf(1, 2, 3).map { r -> m.count { it.round == r } })
    assertEquals((1..8).map { "t$it" }.toSet(), m.filter { it.round == 1 }.flatMap { listOf(it.teamA!!, it.teamB!!) }.toSet())
    assertEquals("r2m0", m.first { it.id == "r1m1" }.feedsMatch)
    assertNull(m.first { it.round == 3 }.feedsMatch)
    assertEquals(m, Bracket.draw((1..8).map { "t$it" }, seed = 42))          // same seed, same draw
    assertNotEquals(m, Bracket.draw((1..8).map { "t$it" }, seed = 43))
}
@Test fun drawRefusesAnUnfilledBracket() {
    assertFailsWith<IllegalArgumentException> { Bracket.draw(listOf("a", "b", "c"), 1) }
    assertFailsWith<IllegalArgumentException> { Bracket.draw(listOf("a"), 1) }
    assertFailsWith<IllegalArgumentException> { Bracket.draw(listOf("a", "a"), 1) }
}
@Test fun winnersAdvanceToTheChampion() {
    var m = Bracket.draw(listOf("a", "b", "c", "d"), 7)
    val first = Bracket.next(m)!!; assertEquals("r1m0", first.id)
    m = Bracket.advance(m, "r1m0", first.teamA!!, MatchEnd.PLAYED)
    assertEquals(first.teamA, m.first { it.id == "r2m0" }.teamA)
    assertEquals("r1m1", Bracket.next(m)!!.id)
    val second = Bracket.next(m)!!
    m = Bracket.advance(m, "r1m1", second.teamB!!, MatchEnd.FORFEIT)
    assertNull(Bracket.champion(m))
    assertEquals(0, Bracket.matchesBefore(m, first.teamA!!))
    assertNull(Bracket.matchesBefore(m, first.teamB!!))                        // out
    m = Bracket.advance(m, "r2m0", second.teamB!!, MatchEnd.PLAYED)
    assertEquals(second.teamB, Bracket.champion(m)); assertNull(Bracket.next(m))
}
@Test fun matchesBeforeCountsTheQueue() {
    val m = Bracket.draw((1..8).map { "t$it" }, 1)
    val last = m.first { it.id == "r1m3" }
    assertEquals(3, Bracket.matchesBefore(m, last.teamA!!))
}
@Test fun aSecondOrWrongResultChangesNothing() {            // Review Focus 3
    var m = Bracket.draw(listOf("a", "b", "c", "d"), 7)
    val f = Bracket.next(m)!!
    m = Bracket.advance(m, f.id, f.teamA!!, MatchEnd.PLAYED)
    assertEquals(m, Bracket.advance(m, f.id, f.teamB!!, MatchEnd.PLAYED))     // already decided
    assertEquals(m, Bracket.advance(m, "r1m1", "nobody", MatchEnd.PLAYED))    // not in that match
    assertEquals(m, Bracket.advance(m, "r9m9", "a", MatchEnd.PLAYED))         // no such match
    assertEquals(m, Bracket.advance(m, "r2m0", f.teamA!!, MatchEnd.PLAYED))   // other team not known yet
}
```

- [ ] **Step 2: Run to verify they fail.** Run: `./gradlew :shared:jvmTest --tests "com.ditto.runeraid.tournament.BracketTest"`. Expected: FAIL (unresolved `Bracket`).
- [ ] **Step 3: Implement `Bracket.kt`** with the Interfaces above. `fill` clamps a negative count to 0. `draw` requires a team count that is a power of two from 2 to 32 with distinct ids, shuffles with Fisher–Yates on `SeededRng(seed)`, and pairs neighbours. `advance` returns the same list for any refused call (it never throws) and sets the match `DONE`.
- [ ] **Step 4: Run to verify they pass.** Same command. Expected: PASS.

### Task 4: `Teams` — codes, prebuilt teams, class-mixing solo pairing

**Files:**
- Create: `shared/src/commonMain/kotlin/com/ditto/runeraid/tournament/Teams.kt`
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/tournament/TeamsTest.kt`

**Interfaces:**
- Consumes: `TourneyFormat` (Task 3), `SeededRng`.
- Produces:

```kotlin
/** One registered device. registeredAtMs is the phone's wall clock when it registered. teamCode "" = solo. */
data class TourneyEntry(val playerId: String, val classId: String, val teamCode: String = "", val registeredAtMs: Long = 0)

/** id: the member playerIds sorted and joined with "+" (1v1: the playerId). */
data class TourneyTeam(val id: String, val members: List<String>, val prebuilt: Boolean)

data class TeamDraw(
    val teams: List<TourneyTeam>,
    val demoted: List<String>,   // playerIds that typed a code already taken by two earlier entries: paired as solos
)

object Teams {
    const val CODE_ALPHABET = "ACDEFHJKMNPRTUVWXY"
    const val CODE_LENGTH = 4
    fun normalizeCode(typed: String): String              // trim, upper case; "" if not 4 letters of the alphabet
    fun makeCode(rng: SeededRng, taken: Set<String>): String
    /** Registration view: complete prebuilt teams, and everyone still to be paired (solos, half teams, demoted). */
    fun prebuilt(entries: List<TourneyEntry>): Pair<List<TourneyTeam>, List<TourneyEntry>>
    fun pairSolos(solos: List<TourneyEntry>, seed: Long): List<TourneyTeam>   // requires an even count
    fun draw(entries: List<TourneyEntry>, format: TourneyFormat, seed: Long): TeamDraw
    /** Fewest same-class teams any pairing of these classes can have. */
    fun fewestSameClass(classIds: List<String>): Int
}
```

Rules the tests pin: on one code the two entries with the smallest `(registeredAtMs, playerId)` are the team and any others are demoted; a code with one entry is a solo; entries are compared after `normalizeCode`; `draw` for `ONE_V_ONE` ignores codes and returns one team per entry; `draw` requires `Bracket.fill(entries.size, format).full`.

`pairSolos` algorithm (the signature and tests don't fix it): shuffle the solos with `SeededRng(seed)`; group by `classId` keeping the shuffled order; repeat until empty: order the non-empty groups by size descending, then `classId`; take the first player of the first group and the first player of the second group (of the first group again when it is the only one left). `fewestSameClass` = `max(0, (largest − (n − largest)) / 2)` for an even `n`.

- [ ] **Step 1: Write the failing tests** in `TeamsTest`:

```kotlin
private fun e(id: String, cls: String, code: String = "", at: Long = 0) = TourneyEntry(id, cls, code, at)

@Test fun codesAreFourLettersOfTheJoinAlphabet() {
    val code = Teams.makeCode(SeededRng(1), emptySet())
    assertEquals(4, code.length); assertTrue(code.all { it in Teams.CODE_ALPHABET })
    val taken = setOf(code)
    assertNotEquals(code, Teams.makeCode(SeededRng(1), taken))
}
@Test fun typedCodesAreNormalised() {                        // Review Focus 2
    assertEquals("KHAT", Teams.normalizeCode(" khat "))
    assertEquals("", Teams.normalizeCode("KHA")); assertEquals("", Teams.normalizeCode("KHAB"))   // B is not in the alphabet
    val (teams, rest) = Teams.prebuilt(listOf(e("p1", "mage", "KHAT", 10), e("p2", "mage", " khat", 20)))
    assertEquals(listOf(TourneyTeam("p1+p2", listOf("p1", "p2"), true)), teams); assertTrue(rest.isEmpty())
}
@Test fun aCodeTakesTheTwoEarliest() {                       // Review Focus 2
    val entries = listOf(e("p3", "rogue", "KHAT", 30), e("p1", "mage", "KHAT", 10), e("p2", "cleric", "KHAT", 20), e("p4", "warrior"))
    val d = Teams.draw(entries, TourneyFormat.TWO_V_TWO, 5)
    assertEquals(listOf("p3"), d.demoted)
    assertTrue(TourneyTeam("p1+p2", listOf("p1", "p2"), true) in d.teams)
    assertTrue(TourneyTeam("p3+p4", listOf("p3", "p4"), false) in d.teams)
    val tie = listOf(e("b", "mage", "KHAT", 10), e("c", "mage", "KHAT", 10), e("a", "mage", "KHAT", 10), e("d", "mage"))
    assertEquals(listOf("c"), Teams.draw(tie, TourneyFormat.TWO_V_TWO, 5).demoted)   // same time: by playerId
}
@Test fun aHalfTeamIsPairedAsASolo() {
    val d = Teams.draw(listOf(e("p1", "mage", "KHAT"), e("p2", "warrior"), e("p3", "mage", "XYCD"), e("p4", "cleric", "XYCD")), TourneyFormat.TWO_V_TWO, 9)
    assertEquals(setOf("p1+p2", "p3+p4"), d.teams.map { it.id }.toSet()); assertTrue(d.demoted.isEmpty())
}
@Test fun solosMixClassesWheneverPossible() {
    val classes = listOf("warrior", "mage", "cleric", "rogue")
    for (n in 2..32 step 2) for (seed in 1L..40L) {
        val rng = SeededRng(seed * 1000 + n)
        val solos = (0 until n).map { e("p$it", classes[rng.nextInt(if (seed % 3 == 0L) 2 else 4)]) }
        val teams = Teams.pairSolos(solos, seed)
        assertEquals(solos.map { it.playerId }.sorted(), teams.flatMap { it.members }.sorted())     // everyone once
        val byId = solos.associateBy { it.playerId }
        val same = teams.count { t -> byId[t.members[0]]!!.classId == byId[t.members[1]]!!.classId }
        assertEquals(Teams.fewestSameClass(solos.map { it.classId }), same, "n=$n seed=$seed")
    }
}
@Test fun fiveWarriorsAndAMage() {
    val solos = (1..5).map { e("w$it", "warrior") } + e("m", "mage")
    val teams = Teams.pairSolos(solos, 3)
    assertEquals(1, teams.count { "m" in it.members }); assertEquals(2, Teams.fewestSameClass(solos.map { it.classId }))   // 1 mixed team, 2 warrior teams
}
@Test fun theSeedFixesTheDraw() {
    val solos = (1..8).map { e("p$it", if (it % 2 == 0) "mage" else "warrior") }
    assertEquals(Teams.pairSolos(solos, 11), Teams.pairSolos(solos.reversed(), 11))   // input order doesn't matter
    assertTrue((1L..20L).map { Teams.pairSolos(solos, it) }.toSet().size > 1)
}
@Test fun prebuiltTeamsMayShareAClass() {
    val d = Teams.draw(listOf(e("p1", "mage", "KHAT"), e("p2", "mage", "KHAT"), e("p3", "mage"), e("p4", "warrior")), TourneyFormat.TWO_V_TWO, 1)
    assertTrue(TourneyTeam("p1+p2", listOf("p1", "p2"), true) in d.teams)
}
@Test fun oneVOneIgnoresCodes() {
    val d = Teams.draw(listOf(e("p1", "mage", "KHAT"), e("p2", "mage", "KHAT")), TourneyFormat.ONE_V_ONE, 1)
    assertEquals(listOf(TourneyTeam("p1", listOf("p1"), false), TourneyTeam("p2", listOf("p2"), false)), d.teams.sortedBy { it.id })
}
@Test fun drawNeedsAFullBracket() {
    assertFailsWith<IllegalArgumentException> { Teams.draw((1..6).map { e("p$it", "mage") }, TourneyFormat.TWO_V_TWO, 1) }
    assertFailsWith<IllegalArgumentException> { Teams.pairSolos((1..3).map { e("p$it", "mage") }, 1) }
}
```

- [ ] **Step 2: Run to verify they fail.** Run: `./gradlew :shared:jvmTest --tests "com.ditto.runeraid.tournament.TeamsTest"`. Expected: FAIL (unresolved `Teams`).
- [ ] **Step 3: Implement `Teams.kt`.** `pairSolos` sorts its input by `playerId` before the shuffle so the input order doesn't matter. Members of a team are listed sorted by `playerId`.
- [ ] **Step 4: Run to verify they pass.** Same command. Expected: PASS.

### Task 5: `ArenaRoom` — the host-run 1v1 match: casts, views, events

**Files:**
- Create: `shared/src/commonMain/kotlin/com/ditto/runeraid/rules/ArenaRoom.kt`
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/rules/ArenaRoomTest.kt`

**Interfaces:**
- Consumes (unchanged, `rules/Arena.kt`): `ArenaHero(balance, classId, startMs)` with `prepareCast(cardWireId, nowMs): CastStatus`, `sendsToOpponent(cardWireId)`, `receiveHit(cardWireId, multiplier, nowMs): ArenaHitOutcome`, `recordHit(cardWireId, damage, weakness, reflected, nowMs)`, `tick(nowMs): Int`, `view(nowMs): ArenaHeroView`, `knockedOut`, `damageDealt`; `CastStatus { OK, NO_POWER, INVALID, NO_TARGET, KNOCKED_DOWN }`; `Balance.default`, `balance.card(id).wireId`, `balance.arena.matchMs`.
- Produces:

```kotlin
package com.ditto.runeraid.rules

sealed class ArenaRoomEvent {
    data class SelfCast(val slot: Int, val cardWireId: Int) : ArenaRoomEvent()
    data class Hit(val casterSlot: Int, val targetSlot: Int, val cardWireId: Int, val damage: Int, val weakness: Boolean,
                   val blocked: Boolean, val reflected: Int, val knockedOut: Boolean) : ArenaRoomEvent()
    data class Poison(val slot: Int, val damage: Int) : ArenaRoomEvent()
    data class KnockedOut(val slot: Int, val atMs: Long) : ArenaRoomEvent()
    data class Finished(val result: ArenaRoomResult) : ArenaRoomEvent()
}

enum class ArenaRoomEnd { KNOCKOUT, TIME_HP, TIME_DAMAGE, REPLAY, FORFEIT }

/** winnerTeam null = no winner (REPLAY). Lists are per slot. */
data class ArenaRoomResult(val winnerTeam: Int?, val how: ArenaRoomEnd, val hpPerMille: List<Int>, val damageDealt: List<Int>, val endedAtMs: Long)

/** heroes per slot. In view(slot) only that slot keeps hand and powerMilli; the others have hand = emptyList(), powerMilli = 0. */
data class ArenaRoomView(val heroes: List<ArenaHeroView>, val remainingMs: Long, val result: ArenaRoomResult?)

/** classIds per slot; this phase requires exactly 2 (slot 0 = team 0, slot 1 = team 1). startMs: when the countdown ended. */
class ArenaRoom(balance: Balance, classIds: List<String>, startMs: Long) {
    val slots: Int
    fun teamOf(slot: Int): Int                       // slot < slots / 2 -> 0, else 1 (ready for 2v2)
    val result: ArenaRoomResult?
    fun cast(slot: Int, cardWireId: Int, targetSlot: Int, nowMs: Long): CastStatus
    fun tick(nowMs: Long)
    fun view(slot: Int, nowMs: Long): ArenaRoomView
    fun spectatorView(nowMs: Long): ArenaRoomView    // no hands, no power
    fun drainEvents(): List<ArenaRoomEvent>          // in order; empties the list
    fun forfeit(team: Int, nowMs: Long)              // host FORFEIT: the other team wins, how = FORFEIT (built in Task 6)
}
```

`cast` order (decides behaviour the tests pin): `tick(nowMs)`; finished → `INVALID`; unknown `slot` → `INVALID`; if the card is an attack (`sendsToOpponent`): the target must be a valid slot on the other team and not knocked out, else `NO_TARGET` **before** `prepareCast`, so no power is spent; then `prepareCast`; on `OK` an attack runs `receiveHit(card, 1f, nowMs)` on the target and `recordHit` on the caster and emits `Hit`; a non-attack ignores `targetSlot` and emits `SelfCast`. A knockout emits `KnockedOut` (target before caster when a reflected share knocks the caster out too).

- [ ] **Step 1: Write the failing tests** in `ArenaRoomTest` (`private val b = Balance.default`; `private fun wire(id: String) = b.card(id).wireId`; pick card ids the way `ArenaTest` does, from each class's opening hand: `room.view(0, 0).heroes[0].hand`):

```kotlin
@Test fun startsLikeTwoArenaHeroes() {
    val room = ArenaRoom(b, listOf("warrior", "mage"), 0)
    val v = room.view(0, 0)
    assertEquals(listOf(420, 300), v.heroes.map { it.hp }); assertEquals(b.arena.matchMs, v.remainingMs); assertNull(v.result)
    assertEquals(0, room.teamOf(0)); assertEquals(1, room.teamOf(1))
}
@Test fun anAttackLandsAtOnceOnTheHostClock() {
    val room = ArenaRoom(b, listOf("warrior", "mage"), 0)
    val attack = room.view(0, 0).heroes[0].hand.first { b.cardByWireId(it)!!.isAttack }
    assertEquals(CastStatus.OK, room.cast(0, attack, 1, 100))
    val hit = room.drainEvents().filterIsInstance<ArenaRoomEvent.Hit>().single()
    assertEquals(0 to 1, hit.casterSlot to hit.targetSlot); assertTrue(hit.damage > 0)
    assertEquals(300 - hit.damage, room.view(1, 100).heroes[1].hp)
    assertTrue(room.drainEvents().isEmpty())
}
@Test fun aPhoneSeesOnlyItsOwnHandAndPower() {
    val room = ArenaRoom(b, listOf("warrior", "mage"), 0)
    val mine = room.view(0, 0); val spec = room.spectatorView(0)
    assertEquals(4, mine.heroes[0].hand.size); assertEquals(5_000, mine.heroes[0].powerMilli)
    assertTrue(mine.heroes[1].hand.isEmpty()); assertEquals(0, mine.heroes[1].powerMilli)
    assertTrue(spec.heroes.all { it.hand.isEmpty() && it.powerMilli == 0 })
    assertEquals(mine.heroes.map { it.hp }, spec.heroes.map { it.hp })
}
@Test fun refusedCastsCostNothing() {                        // Review Focus 4
    val room = ArenaRoom(b, listOf("warrior", "mage"), 0)
    val attack = room.view(0, 0).heroes[0].hand.first { b.cardByWireId(it)!!.isAttack }
    val before = room.view(0, 0)
    assertEquals(CastStatus.NO_TARGET, room.cast(0, attack, 0, 0))    // myself
    assertEquals(CastStatus.NO_TARGET, room.cast(0, attack, 7, 0))    // no such slot
    assertEquals(CastStatus.INVALID, room.cast(2, attack, 0, 0))      // not in the match
    assertEquals(CastStatus.INVALID, room.cast(-1, attack, 0, 0))
    assertEquals(CastStatus.INVALID, room.cast(0, 999_999, 1, 0))     // unknown card
    assertEquals(before, room.view(0, 0)); assertTrue(room.drainEvents().isEmpty())
}
@Test fun aShieldBlocksTheNextHit() {
    val room = ArenaRoom(b, listOf("warrior", "mage"), 0)
    assertEquals(CastStatus.OK, room.cast(1, wire("mana_shield"), 1, 0))            // use the Mage's block card id from balance.json
    assertEquals(listOf(ArenaRoomEvent.SelfCast(1, wire("mana_shield"))), room.drainEvents())
    val attack = room.view(0, 0).heroes[0].hand.first { b.cardByWireId(it)!!.isAttack }
    room.cast(0, attack, 1, 100)
    assertTrue(room.drainEvents().filterIsInstance<ArenaRoomEvent.Hit>().single().blocked)
    assertEquals(300, room.view(1, 100).heroes[1].hp)
}
@Test fun sameCastsGiveTheSameMatch() {
    fun play(): ArenaRoomView { val r = ArenaRoom(b, listOf("rogue", "cleric"), 0); scriptedCasts(r); return r.spectatorView(60_000) }
    assertEquals(play(), play())
}
```

Use the real card ids from `balance/balance.json` (`arenaDeck` of each class) where the sketch names one; if the Mage's opening hand doesn't hold its block card at 0 ms, cast until it does. `scriptedCasts` is a test helper: every 700 ms each slot casts the first card in its hand at the other slot, for 60 s.

- [ ] **Step 2: Run to verify they fail.** Run: `./gradlew :shared:jvmTest --tests "com.ditto.runeraid.rules.ArenaRoomTest"`. Expected: FAIL (unresolved `ArenaRoom`).
- [ ] **Step 3: Implement `ArenaRoom.kt`** as above. `require(classIds.size == 2)` with the message "2v2 comes in phase 7". `view` and `spectatorView` call the room's own `tick(nowMs)` first, so poison that lands during a view is still reported as an event. Leave `forfeit` and the end rules for Task 6 (`result` stays null here).
- [ ] **Step 4: Run to verify they pass**, and that nothing else moved: `./gradlew :shared:jvmTest`. Expected: PASS, including the existing `ArenaTest`, `ArenaWitnessTest`.

### Task 6: `ArenaRoom` — how a match ends

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/ditto/runeraid/rules/ArenaRoom.kt`
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/rules/ArenaRoomEndTest.kt`

**Interfaces:**
- Consumes: Task 5.
- Produces: `ArenaRoom.result`, `ArenaRoomEvent.Finished`, `ArenaRoomEvent.Poison`, and `forfeit(team, nowMs)`, which ends the match with the other team as winner, `how = FORFEIT`.

End rules (spec "No draws"), checked in `tick` and after every cast:

1. **Knockout:** a team with every hero knocked out loses, `how = KNOCKOUT`, at the time of the call that saw it. If both teams are down in the same call: after a cast, the target's team went down first, so the caster's team wins; in a `tick` (two poisons), fall through to rule 3's damage comparison.
2. **Time:** at `startMs + balance.arena.matchMs` the higher team HP share wins (`sum(hp) * 1000 / sum(maxHp)`), `how = TIME_HP`.
3. **Equal share:** more `damageDealt` (team sum) wins, `how = TIME_DAMAGE`.
4. **Still equal:** `winnerTeam = null`, `how = REPLAY`.

After the end: `cast` returns `INVALID`, `tick` and `forfeit` change nothing, views keep the final state and `remainingMs` of the end, `Finished` is emitted once. `nowMs` smaller than the largest `nowMs` seen is replaced by that largest value in every call.

- [ ] **Step 1: Write the failing tests** in `ArenaRoomEndTest`:

```kotlin
@Test fun aKnockoutEndsTheMatch() {
    val room = ArenaRoom(b, listOf("warrior", "rogue"), 0)
    var now = 0L
    while (room.result == null && now < b.arena.matchMs) {           // only the warrior attacks
        now += 500
        val hand = room.view(0, now).heroes[0].hand
        hand.firstOrNull { b.cardByWireId(it)!!.isAttack }?.let { room.cast(0, it, 1, now) }
    }
    val r = room.result!!
    assertEquals(0, r.winnerTeam); assertEquals(ArenaRoomEnd.KNOCKOUT, r.how); assertEquals(0, r.hpPerMille[1])
    val events = room.drainEvents()
    assertEquals(1, events.count { it is ArenaRoomEvent.Finished })
    assertTrue(events.indexOfFirst { it is ArenaRoomEvent.KnockedOut } < events.indexOfFirst { it is ArenaRoomEvent.Finished })
}
@Test fun atTheTimeLimitTheHigherShareWins() {
    val room = ArenaRoom(b, listOf("warrior", "mage"), 0)
    val attack = room.view(1, 0).heroes[1].hand.first { b.cardByWireId(it)!!.isAttack }
    room.cast(1, attack, 0, 0)                                        // the mage scratches the warrior once
    room.tick(b.arena.matchMs - 1); assertNull(room.result)
    room.tick(b.arena.matchMs)
    assertEquals(1, room.result!!.winnerTeam); assertEquals(ArenaRoomEnd.TIME_HP, room.result!!.how)
    assertEquals(0L, room.spectatorView(b.arena.matchMs + 5_000).remainingMs)
}
@Test fun nobodyPlayedMeansReplay() {
    val room = ArenaRoom(b, listOf("mage", "mage"), 0)
    room.tick(b.arena.matchMs)
    assertEquals(ArenaRoomResult(null, ArenaRoomEnd.REPLAY, listOf(1000, 1000), listOf(0, 0), b.arena.matchMs), room.result)
}
@Test fun equalShareGoesToTheDamageDealt() {
    // Mirror match: slot 0 hits once and slot 1's heal brings it back to full, or both end at full after
    // slot 0's hit was healed. Build it with real cards from balance.json (Cleric: an attack, then a self heal).
    val room = clericMirrorWhereOnlySlot0DealtDamageAndBothEndFull()
    room.tick(b.arena.matchMs)
    assertEquals(0, room.result!!.winnerTeam); assertEquals(ArenaRoomEnd.TIME_DAMAGE, room.result!!.how)
}
@Test fun nothingChangesAfterTheEnd() {                      // Review Focus 4
    val room = ArenaRoom(b, listOf("warrior", "mage"), 0)
    room.forfeit(team = 1, nowMs = 5_000)
    val r = room.result!!
    assertEquals(0, r.winnerTeam); assertEquals(ArenaRoomEnd.FORFEIT, r.how); assertEquals(5_000, r.endedAtMs)
    room.drainEvents()
    val final = room.spectatorView(5_000)
    val attack = room.view(0, 5_000).heroes[0].hand.first { b.cardByWireId(it)!!.isAttack }
    assertEquals(CastStatus.INVALID, room.cast(0, attack, 1, 6_000))
    room.forfeit(0, 7_000); room.tick(b.arena.matchMs + 1)
    assertEquals(r, room.result); assertEquals(final, room.spectatorView(999_999)); assertTrue(room.drainEvents().isEmpty())
}
@Test fun aClockThatStepsBackIsHeldStill() {                 // Review Focus 5
    val room = ArenaRoom(b, listOf("warrior", "mage"), 0)
    room.tick(10_000)
    val at10 = room.spectatorView(10_000)
    assertEquals(at10, room.spectatorView(4_000))                     // earlier time: same as the last seen
    val attack = room.view(0, 3_000).heroes[0].hand.first { b.cardByWireId(it)!!.isAttack }
    assertEquals(CastStatus.OK, room.cast(0, attack, 1, 3_000))       // lands at 10 000
    room.tick(b.arena.matchMs); val r = room.result!!
    room.tick(0); assertEquals(r, room.result)
}
@Test fun poisonTicksAreEventsAndCanKnockOut() {
    // Rogue poisons, then nobody acts: Poison events arrive from tick(), each with the damage ArenaHero.tick returned.
    val room = ArenaRoom(b, listOf("rogue", "mage"), 0)
    castUntilPoisoned(room, attacker = 0, target = 1)
    room.drainEvents(); val hp = room.view(1, 20_000).heroes[1].hp
    val poison = room.drainEvents().filterIsInstance<ArenaRoomEvent.Poison>()
    assertTrue(poison.isNotEmpty()); assertTrue(poison.all { it.slot == 1 })
    assertEquals(hp, room.spectatorView(20_000).heroes[1].hp)
}
```

`clericMirrorWhereOnlySlot0DealtDamageAndBothEndFull` and `castUntilPoisoned` are test helpers built from real `arenaDeck` cards; if no card combination gives an exactly equal share with unequal damage, replace that test with one that constructs the tie through `forfeit`-free play of two identical scripted sides plus one extra blocked-then-healed hit, and say so in the task report.

- [ ] **Step 2: Run to verify they fail.** Run: `./gradlew :shared:jvmTest --tests "com.ditto.runeraid.rules.ArenaRoomEndTest"`. Expected: FAIL.
- [ ] **Step 3: Implement the end rules** in `ArenaRoom.kt`: the monotonic `nowMs` clamp at the top of every public function, per-hero `tick` (emitting `Poison` when it returns > 0), knockout detection, the time limit, `forfeit`, and `Finished` once.
- [ ] **Step 4: Run all shared tests.** Run: `./gradlew :shared:jvmTest`. Expected: PASS.

### Task 7: Simulator parity and docs

The host-run engine must play the same game as today's Arena, or the class balance tuned with `simulateArena` no longer holds.

**Files:**
- Modify: `shared/src/jvmMain/kotlin/com/ditto/runeraid/bot/ArenaSim.kt`
- Test: `shared/src/jvmTest/kotlin/com/ditto/runeraid/bot/ArenaSimTest.kt`
- Modify: `docs/guide/05-game-rules.md` (new section "The Tournament: `Bracket`, `Teams`, `ArenaRoom`" after "The Arena"; module layout table; Tests), `docs/guide/07-platform-map.md` (note: no Swift twins yet), `.agents/skills/rune-raid-game-rules/SKILL.md` (where the tournament rules live), `docs/STATUS.md` (entry for phases 0–1, what ran where)

**Interfaces:**
- Consumes: `ArenaRoom` (Tasks 5–6), `ArenaBot.pick(hand, powerMilli, hpPerMille, shielded, opponentGlow)`, the existing `ArenaSim.play` / `fullTable(balance, matchesPerPair)` / `report`.
- Produces: `ArenaSim.playRoom(balance: Balance, a: String, b: String, seed: Long): String?` (winner's class id, null on a replay), `ArenaSim.roomTable(balance: Balance, matchesPerPair: Int): Map<String, Double>` (overall win rate per class, same shape as `table`), and a "Host-run (Tournament) duels" table in `docs/arena-sim.md` written by `./gradlew :shared:simulateArena`.

- [ ] **Step 1: Read `ArenaSim.play`** and note how it steps time, when each bot acts and what link delay it models; `playRoom` uses the same step and the same bot timing, with zero delay between cast and hit (the host applies both).
- [ ] **Step 2: Write the failing tests** in `ArenaSimTest`:

```kotlin
@Test fun roomDuelsEndWithAWinner() {
    val classes = Balance.default.classes.map { it.id }
    for (a in classes) for (bb in classes) for (seed in 1L..5L) {
        val w = ArenaSim.playRoom(Balance.default, a, bb, seed)
        assertTrue(w == null || w == a || w == bb)
    }
}
@Test fun hostRunDuelsKeepTheClassBalance() {
    val phone = ArenaSim.table(Balance.default, 200)
    val room = ArenaSim.roomTable(Balance.default, 200)
    for ((cls, rate) in phone) assertTrue(kotlin.math.abs(rate - room.getValue(cls)) <= 0.05, "$cls: phone $rate, host-run ${room[cls]}")
}
```

- [ ] **Step 3: Run to verify they fail.** Run: `./gradlew :shared:jvmTest --tests "com.ditto.runeraid.bot.ArenaSimTest"`. Expected: FAIL (unresolved `playRoom`).
- [ ] **Step 4: Implement `playRoom` and `roomTable`**, and add the host-run table to `report` without touching the hand-written tuning notes that `docs/arena-sim.md` keeps.
- [ ] **Step 5: Run.** `./gradlew :shared:jvmTest` → PASS. `./gradlew :shared:simulateArena` → `docs/arena-sim.md` has both tables. If `hostRunDuelsKeepTheClassBalance` fails by more than 5 points for a class, **stop and report the two tables**: that is a balance decision for the user (retune for host-run play, or accept), not something to fix by loosening the test.
- [ ] **Step 6: Update the docs** listed under Files. Guide 05 gets the rules as built: fill sizes, the draw, the team-code rule, the solo pairing algorithm, the `ArenaRoom` cast order and the four end rules, each with its test name.
- [ ] **Step 7: Full check.** Run: `tools/build-all.sh`. Expected: 12 × PASS in `build/logs/summary.txt` (the new public Kotlin types must export cleanly into the `RRShared` framework). Report what ran where; nothing in phase 1 has device behaviour, so "not verified on hardware" lists only Task 2 if it was skipped.

---

## Not in this plan (next plans, per the spec's phases)

- Swift twins of `Bracket.fill` / the ladder helpers in `RRFormat` (phase 2–3, when a phone first shows the count).
- Documents, `TournamentSync`, every screen, the icons (phase 2), messages and `TournamentHost` / `TournamentClient` (phase 4), 2v2 match rules in `ArenaRoom` (phase 7).
