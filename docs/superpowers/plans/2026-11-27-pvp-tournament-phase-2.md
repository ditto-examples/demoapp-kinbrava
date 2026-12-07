# PvP Tournament, phase 2 (Registration, both formats): Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A host can switch to PVP TOURNAMENT, pick 1V1 (2V2 behind a test switch), open registration and see entrants and 2v2 teams arrive; every phone on the mesh finds the open tournament from its Main screen, picks a hero and registers (1v1) or creates, joins or plays solo (2v2), all through two synced document collections.

**Architecture:** Two new collections, `tournaments` (host writes) and `tournamentEntries` (each phone writes its own), shaped by pure shared Kotlin (`tournament/TourneyDocs.kt`) with Swift write twins in RRFormat. Every registration decision and every line of text the screens show comes from one pure shared rule, `tournament/Registration.kt`, called directly on Android and through two RRNet protocols (`TourneyHostRules`, `TourneyPhoneRules`) adapted in the Apple apps, the way `StatsRules` is today. `TournamentSync` (RRNet + android/net) holds the subscriptions on every device; `TournamentHost` (RRNet) and `TournamentClient` (RRNet + android/net twins) hold the host's and the phone's registration state; phase 4 adds streams to those same two classes. No stream message changes.

**Tech Stack:** Kotlin Multiplatform (`:shared`, `kotlin.test`, kotlinx.serialization JSON as in `RecordDocs`), Swift (RRFormat, RRNet, SwiftUI, Swift Testing as in `RRFormatTests`), Jetpack Compose (android/app), Ditto 5.2.0 DQL documents, PixelLab (last task only).

**Spec:** `docs/superpowers/specs/2026-11-25-pvp-tournament-design.md` (read all of it; this plan covers phase 2 only). House style and phase 1 code: `docs/superpowers/plans/2026-11-25-pvp-tournament-phase-0-1.md`, `shared/.../tournament/Bracket.kt`, `Teams.kt`, `shared/.../rules/ArenaRoom.kt`.

## Owner decisions (2026-11-27)

1. **Icons:** "generate all the icons needed for it to look like it belongs in the app. If it's 12 that's fine if it's 48 that's fine too." Task 12 generates every icon the tournament screens need (at least the spec's 12; more if a screen needs one to match the rest of the app), no further approval needed for the batch; the gallery review still happens.
2. **The fill line is in phase 2:** "add the line in now so it looks nice and makes sense to the person running it." Task 3 adds it (from `Bracket.fill`), on the host's registration screen and on the phones' lobby, worded for the organiser (for example "5 registered · 3 more fill a bracket of 8"; at an exact bracket size "8 registered · bracket of 8 ready"; past 32 the full line). START TOURNAMENT stays in phase 3.

## Global Constraints

- Branch `pvp-tournament-rules`. **Nothing is committed, pushed or stashed**: every place a commit step would go says "leave uncommitted". The tree already holds many uncommitted changes, so each implementer lists every file it created or changed in its task report, and the reviewer reads `git diff -- <those files>` plus the new untracked files, not the whole tree.
- **Ditto skills under test (AGENTS.md):** before writing any Ditto code, load `data-modeling`, `write-dql`, `sync-subscriptions` and the SDK skill for the platform (`swift-sdk` / `kotlin-sdk`), from `.agents/skills/`, and follow them. A skill that is wrong, contradicts the 5.2.0 SDK or is silent on something needed gets `docs/skill-findings/SF-###.md` (from `_TEMPLATE.md`, next free number after SF-023), a `FINDINGS.md` row and a `// SKILL-FINDING SF-###:` comment at the workaround. The last two document-shape changes on synced collections (`selfBot`, `protocol`) were made without `data-modeling`; this phase adds two collections, so `data-modeling` is loaded before Task 2 and its decisions are recorded in the doc comments and guide 03.
- **Documents, not stream messages.** Phase 2 adds no proto message. `StreamHub` protocol stays **9**, `balance/balance.json` `version` stays **7**, and the `tournament` balance section stays empty (host-run matches play today's Arena numbers). No fixture regeneration.
- `tournaments` `_id: {eventId: "dev", tournamentId}`, one writer (the host), plain registers, `removed` a map keyed by player id. `tournamentEntries` `_id: {tournamentId, playerId}`, one writer (that phone), plain registers. Both carry `v: 1`. `playerId` is the per-install hex id (`Hello.player_id`, Swift `TableClient.playerIDData` as hex, Kotlin `TableClient` player id). All times are epoch milliseconds **(call: arenaMatches and the stats records already use epoch ms, and `Teams` compares `registeredAtMs`; the spec's ISO-8601 is overruled)**.
- **Format and status words** on the wire: `format` `"1v1"` / `"2v2"`; `status` `"registration"` / `"running"` / `"done"` / `"cancelled"`. Phase 2 writes only `registration` and `cancelled`.
- **One source of truth:** registration rules and every player- or staff-facing tournament line live in `shared/.../tournament/Registration.kt`. Apple reaches them only through `TourneyHostRules` / `TourneyPhoneRules` adapters; no Swift twin of a rule. Swift twins exist only for the write documents (`RRFormat/TourneyDocs.swift`), checked against the same JSON vectors as Kotlin.
- **No Kotlin exception may reach Swift.** Every new shared function returns a value (nullable, enum or empty list) and never throws. The phase 1 functions that throw get `@Throws(IllegalArgumentException::class)` in Task 1, so Swift must call them with `try` (phase 3 and 4 call them; phase 2 does not).
- `Bracket.draw` must not depend on the order its ids arrive in: Task 1 makes it sort the ids itself before the seeded shuffle **(call: removes the hazard instead of documenting it; same pattern as `pairSolos`, which sorts by playerId)**. The spec's rule "same seed, same bracket on a host restart" then holds for any caller.
- `Teams.makeCode(rng, taken)` loops until it finds a free code. Callers pass only the codes of one tournament's entries, so `taken` is tiny next to the 18⁴ = 104,976 codes; Task 1 writes that bound in its KDoc and pins termination with a test where every code but one is taken.
- Largest bracket 32 players (`Bracket.MAX_PLAYERS`); the 33rd and later live entry is not counted and its phone says "This tournament is full."
- **2v2 is a test switch only until phase 7** (spec, "Phases"): the host's 2V2 choice is greyed out unless the launch has `RR_TOURNEY=2v2`. Phones always follow the document's `format`.
- Player-facing text names players by hero name, never a slot; team names are the two hero names "Vex & Mara". Pixelify Sans and `Palette` everywhere; team codes in the same monospaced font as claim codes (guide 10, "Codes are monospaced").
- **Phone screens are one stacked column** on every device and orientation, in the Arena lobby's style (owner's rule; memory "Arena single column").
- Raid and today's Arena behave exactly as before. `TableHost`'s networking, `ArenaClient` and `RaidRoom` are not changed.
- **Placeholder art:** every screen works with the icons missing (both apps already keep an empty icon slot when `UIArt.icon` / `Portraits.icon` returns nothing). Icons are generated only in Task 12, after the owner approves the batch.
- Test switches added here are listed in AGENTS.md's switch table and guide 02 in the existing style (Task 10).
- **Android checks run on the physical lab devices**, not the emulator (AGENTS.md); Apple screens may be checked on simulators while building. Every phase ends with `tools/build-all.sh` (12 × PASS), `./gradlew :shared:simulate`, the RRNet and android/net unit tests (build-all does not run them) and a run on the physical iPad host, an iPhone and at least one Android phone, devices left as found, the iPad host launched with only `RR_HOST_CODE=LABX` (Task 11).

## Review Focus

Inputs the spec implies, most likely to bite at a booth, each pinned by a test in the named task.

1. **The same device registering again** (REGISTER twice, a hero change, WITHDRAW then REGISTER, CLEAR PLAYERS FROM DEVICE): always one entry per device and one count; the place in line (`registeredAt`) is kept on a hero or team change and taken anew after a withdrawal (Task 3, `nextEntry` tests; Task 7 and 8 wire CLEAR PLAYERS to withdraw first).
2. **A tournament a phone must not enter**: host not in presence, another `rules` or `protocol`, `cancelled`, older than 24 h: hidden, or shown greyed with the right line, never registrable (Task 3, lobby tests).
3. **More than 32 players, or two at once for the last place**: the host counts the first 32 by `(registeredAt, playerId)`; everyone after sees "This tournament is full." and REGISTER is off for a phone that isn't in (Task 3).
4. **Team codes typed by people**: lower case with spaces, an unknown code, a full team, a third phone on a code, the creator withdrawing, a partner who registered solo early and joined late: normalised, "No team with that code.", "That team is already full.", the earliest two **to take the code** are the team (Task 3).
5. **Host REMOVE racing the phone**: a removed phone that withdraws and registers again stays removed and uncounted; a host relaunch during registration keeps the same tournament and its entries (Task 3 for the rule, Task 6 by hand for the relaunch).

---

### Task 1: Phase 1 rules made safe to call from Swift

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/ditto/runeraid/tournament/Bracket.kt` (`draw`)
- Modify: `shared/src/commonMain/kotlin/com/ditto/runeraid/tournament/Teams.kt` (`makeCode`, `pairSolos`, `draw`)
- Modify: `shared/src/commonMain/kotlin/com/ditto/runeraid/rules/ArenaRoom.kt` (constructor)
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/tournament/BracketTest.kt`, `TeamsTest.kt`

**Interfaces:**
- Consumes: phase 1 as built (`Bracket.draw(teamIds: List<String>, seed: Long): List<BracketMatch>`, `Teams.makeCode(rng: SeededRng, taken: Set<String>): String`, `Teams.pairSolos(solos: List<TourneyEntry>, seed: Long)`, `Teams.draw(entries, format, seed): TeamDraw`, `ArenaRoom(fileBalance: Balance, classIds: List<String>, startMs: Long)`).
- Produces: the same signatures, now `@Throws(IllegalArgumentException::class)` on `Bracket.draw`, `Teams.pairSolos`, `Teams.draw` and the `ArenaRoom` constructor (`class ArenaRoom @Throws(IllegalArgumentException::class) constructor(...)`), so the RRShared header exports them with an `error:` parameter and Swift must use `try`. `Bracket.draw` gives the same bracket for the same ids in any order.

- [ ] **Step 1: Write the failing tests.**

```kotlin
// BracketTest
@Test fun drawIgnoresTheOrderTheIdsComeIn() {
    val ids = (1..8).map { "t$it" }
    assertEquals(Bracket.draw(ids, 42), Bracket.draw(ids.reversed(), 42))
    assertEquals(Bracket.draw(ids, 42), Bracket.draw(ids.shuffled(kotlin.random.Random(3)), 42))
}
// TeamsTest
@Test fun makeCodeEndsWhenOnlyOneCodeIsFree() {
    val all = buildSet { for (a in Teams.CODE_ALPHABET) for (b in Teams.CODE_ALPHABET) for (c in Teams.CODE_ALPHABET) for (d in Teams.CODE_ALPHABET) add("$a$b$c$d") }
    assertEquals(104_976, all.size)
    assertEquals("YYYY", Teams.makeCode(SeededRng(5), all - "YYYY"))
}
```

- [ ] **Step 2: Run to verify `drawIgnoresTheOrderTheIdsComeIn` fails.** Run: `./gradlew :shared:jvmTest --tests "com.ditto.runeraid.tournament.*"`. Expected: FAIL in `drawIgnoresTheOrderTheIdsComeIn`; `makeCodeEndsWhenOnlyOneCodeIsFree` passes already (it pins today's behaviour).
- [ ] **Step 3: Implement.** `Bracket.draw` sorts `teamIds` (natural `String` order) before the Fisher–Yates shuffle; the `require`s stay. Add the four `@Throws` annotations. `makeCode` KDoc: "Callers pass the codes of one tournament's entries (a few dozen at most), so a free code is found almost at once; with every code taken this never returns." Existing `drawOfEightHasSevenMatches` must still pass; if its `assertNotEquals(seed 43)` flips because the sort changed the draw, pick another seed and say so in the report.
- [ ] **Step 4: Run all shared tests.** Run: `./gradlew :shared:jvmTest :shared:macosArm64Test`. Expected: PASS.
- [ ] **Step 5: Check the Swift export.** Run `xcodebuild … -scheme RuneRaidHost -destination 'platform=macOS' … build` (AGENTS.md command), then `grep -n "error:" $(find shared/build -name RRShared.h -path '*Headers*' | head -1) | grep -E "drawTeamIds|pairSolosSolos|drawEntries|initWithFileBalance"`. Expected: four lines, each ending in an `error:(NSError * _Nullable * _Nullable)error` parameter. If the host app's existing code calls one of them it now fails to build until it uses `try`; nothing does today.
- [ ] **Step 6:** Leave uncommitted.

### Task 2: The two documents (shared Kotlin + Swift write twins)

Load `data-modeling` (references `crdt-types.md`, best-practices "default pattern", "`_id` design", "Soft delete") and `write-dql` (`statements.md`: INSERT … ON ID CONFLICT, EVICT) first. Record in the KDoc of each type which device writes which field and why each field is a register or a map.

**Files:**
- Create: `shared/src/commonMain/kotlin/com/ditto/runeraid/tournament/TourneyDocs.kt`
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/tournament/TourneyDocsTest.kt`
- Create: `apple/Packages/RRNet/Sources/RRFormat/TourneyDocs.swift`
- Test: `apple/Packages/RRNet/Tests/RRFormatTests/TourneyDocsTests.swift`

**Interfaces:**
- Consumes: `TourneyFormat` (Bracket.kt).
- Produces (Kotlin, package `com.ditto.runeraid.tournament`):

```kotlin
enum class TourneyStatus(val wire: String) { REGISTRATION("registration"), RUNNING("running"), DONE("done"), CANCELLED("cancelled") }

/** One `tournaments` document, registration fields only (phase 3 adds entrants, teams, matches, currentMatchId, champion). */
data class TourneyDoc(
    val tournamentId: String, val hostPeerKey: String, val hostName: String,
    val format: TourneyFormat, val status: TourneyStatus,
    val rules: Int?, val protocol: Int?,          // null = missing: "needs update"
    val eventName: String, val tableLabel: String,
    val seed: Long,
    val removed: Map<String, Long>,               // playerId -> removedAt ms
    val createdAtMs: Long, val updatedAtMs: Long,
)

/** One `tournamentEntries` document. teamCode "" = solo (and always "" in 1v1). teamAtMs: when the current teamCode was written. */
data class TourneyEntryDoc(
    val tournamentId: String, val playerId: String,
    val heroId: String, val name: String, val heroClass: String, val portraitId: Int,
    val peerKey: String, val deviceCode: String,
    val registeredAtMs: Long, val withdrawn: Boolean,
    val rules: Int?, val protocol: Int?,
    val teamCode: String, val teamAtMs: Long,
    val bot: Boolean,
)

object TourneyDocs {
    const val TOURNAMENTS = "tournaments"
    const val ENTRIES = "tournamentEntries"
    const val EVENT_ID = "dev"
    const val VERSION = 1
    fun formatWire(f: TourneyFormat): String               // "1v1" / "2v2"
    fun formatOf(wire: String?): TourneyFormat?
    fun tournamentFromJson(json: String): TourneyDoc?        // null: no _id.tournamentId, unknown format or status
    fun entryFromJson(json: String): TourneyEntryDoc?        // null: no _id.tournamentId / _id.playerId
    fun entryWriteDocument(e: TourneyEntryDoc): Map<String, Any?>   // every field, for INSERT … DO UPDATE
}
```

- Produces (Swift, RRFormat, namespace `public enum Tourney {}`): `Tourney.Collections.tournaments` / `.entries` / `.eventID` / `.version`; `Tourney.TournamentDoc` (same fields; `writeDocument: [String: Any?]` with every registration field EXCEPT `removed`, which only `removalDocument` writes; amended 2026-11-27 after review: a relaunch's full rewrite must never be able to un-remove a player, and it must keep `createdAt`, `seed` and `status` from the document it read), `Tourney.EntryDoc` (same fields; `writeDocument`), `Tourney.statusDocument(tournamentID:status:atMs:) -> [String: Any?]` (`{_id, status, updatedAt}`), `Tourney.removalDocument(tournamentID:playerID:atMs:) -> [String: Any?]` (`{_id, removed: {playerID: atMs}, updatedAt}`).

Document shapes (both sides; JSON keys exactly):
- `tournaments`: `_id {eventId, tournamentId}`, `v`, `hostPeerKey`, `hostName`, `format`, `status`, `rules`, `protocol`, `eventName`, `tableLabel`, `seed`, `removed {playerId: ms}` (written only by `removalDocument`; a document without it reads as none removed), `createdAt`, `updatedAt`.
- `tournamentEntries`: `_id {tournamentId, playerId}`, `v`, `heroId`, `name`, `heroClass`, `portraitId`, `peerKey`, `deviceCode`, `registeredAt`, `withdrawn`, `rules`, `protocol`, `teamCode`, `teamAt`, `bot`.

Decisions in this task:
- `tournamentId` is a lowercase UUID **(call: same as a run id; unique across hosts without coordination)**; `seed` random in 1…2³¹−1 **(call: fits every JSON number reader exactly)**.
- Entries carry `protocol` as well as `rules` **(call: the spec lists only `rules`; the Arena needed `protocol` added later, so it is in from the start)**.
- `teamAt` is new **(call: the spec's "two earliest by registeredAt" would let a player who registered solo early and joined a code late push out a partner who took the code first; `Teams` is fed `teamAt` instead, Task 3)**.
- `bot` is new: true only on test entries the host writes for `RR_TOURNEY_BOTS` (Task 5) **(call: test-only exception to "written only by that phone", marked so phase 8 records and clean-up can tell them apart)**.
- A withdrawal is the soft delete `withdrawn: true` (spec field; data-modeling "Soft delete"), never a DQL `DELETE`.
- Host writes are `INSERT INTO tournaments DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE` with the full registration document on OPEN and on a relaunch, and the partial status / removal documents afterwards (a map merge keeps the other `removed` keys). Phone writes are the full entry document with `DO UPDATE` (single writer).

- [ ] **Step 1: Write the failing tests.** One set of JSON vectors, pasted as string constants in both test files (comment: "same vectors as `TourneyDocsTest` / `TourneyDocsTests`"): `V_TOURNAMENT` (1v1, registration, `removed {"p9": 1700000000500}`), `V_ENTRY` (2v2 entry with `teamCode "KHAT"`), `V_ENTRY_BOT`.

```kotlin
@Test fun aTournamentReadsBack() {
    val t = TourneyDocs.tournamentFromJson(V_TOURNAMENT)!!
    assertEquals(TourneyFormat.ONE_V_ONE, t.format); assertEquals(TourneyStatus.REGISTRATION, t.status)
    assertEquals(7, t.rules); assertEquals(9, t.protocol); assertEquals(mapOf("p9" to 1_700_000_000_500L), t.removed)
}
@Test fun missingVersionsReadAsNull() { /* V_TOURNAMENT without rules/protocol -> both null */ }
@Test fun brokenDocumentsAreSkipped() { /* no _id, format "3v3", status "paused", not JSON -> null */ }
@Test fun anEntryRoundTripsThroughItsWriteDocument() {
    val e = TourneyDocs.entryFromJson(V_ENTRY)!!
    assertEquals(e, TourneyDocs.entryFromJson(jsonOf(TourneyDocs.entryWriteDocument(e))))
    assertEquals(setOf("_id", "v", "heroId", "name", "heroClass", "portraitId", "peerKey", "deviceCode", "registeredAt",
        "withdrawn", "rules", "protocol", "teamCode", "teamAt", "bot"), TourneyDocs.entryWriteDocument(e).keys)
}
@Test fun anOldEntryWithoutTheNewFieldsReadsSafely() { /* no teamAt, bot, withdrawn -> teamAtMs = registeredAtMs, bot = false, withdrawn = false */ }
@Test fun floatsAndExtraFieldsAreTolerated() { /* portraitId 3.0, unknown key "x" -> parses */ }
```

Swift (`TourneyDocsTests`): `tournamentWriteDocumentMatchesTheVector` (build `Tourney.TournamentDoc` with `V_TOURNAMENT`'s values except `removed`, compare its `writeDocument` as JSON to `V_TOURNAMENT_WRITE`, the vector without `removed`), `entryWriteDocumentMatchesTheVector`, `statusAndRemovalDocumentsAreMinimal` (exact key sets `{_id, status, updatedAt}` and `{_id, removed, updatedAt}`), `numbersAreNotBooleans` (as in `StatsRecordsTests`), `theCollectionNamesAreFixed`.
- [ ] **Step 2: Run to verify they fail.** `./gradlew :shared:jvmTest --tests "com.ditto.runeraid.tournament.TourneyDocsTest"` and `swift test --package-path apple/Packages/RRNet --filter TourneyDocsTests`. Expected: FAIL (unresolved types).
- [ ] **Step 3: Implement** both files, parsing with the same tolerant helpers `RecordDocs` uses (numbers as long or double, missing optional = null/default).
- [ ] **Step 4: Run to verify they pass.** Same commands. Expected: PASS.
- [ ] **Step 5:** Leave uncommitted.

### Task 3: `Registration`: who is in, teams, and every line of text

**Files:**
- Create: `shared/src/commonMain/kotlin/com/ditto/runeraid/tournament/Registration.kt`
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/tournament/RegistrationTest.kt`

**Interfaces:**
- Consumes: Task 2 types; `Teams.prebuilt`, `Teams.normalizeCode`, `Teams.makeCode`, `TourneyEntry`, `TourneyTeam`, `Bracket.MAX_PLAYERS`, `SeededRng`, `Balance` (class names from `balance.classes`).
- Produces:

```kotlin
/** The registration as the host counts it. accepted: live entries in order of (registeredAtMs, playerId), at most 32. */
data class RegistrationView(
    val tournament: TourneyDoc,
    val accepted: List<TourneyEntryDoc>,
    val overLimit: List<TourneyEntryDoc>,     // live entries after the 32nd
    val teams: List<TourneyTeam>,             // 2v2: complete prebuilt teams; 1v1: empty
    val toPair: List<TourneyEntryDoc>,        // 2v2: solos, half teams and demoted, by playerId; 1v1: empty
    val demoted: List<String>,                // playerIds on a code two earlier entries took
)
data class HostRow(val playerId: String, val name: String, val classId: String, val portraitId: Int, val bot: Boolean,
                   val teamLine: String, val overLimit: Boolean)
data class HostBoard(val title: String, val countLine: String, val teamsLine: String?, val solosLine: String?,
                     val steps: List<String>, val rows: List<HostRow>)
data class LobbyItem(val tournamentId: String, val format: TourneyFormat, val title: String, val place: String,
                     val line: String, val joinable: Boolean, val mine: Boolean, val createdAtMs: Long)
enum class EntryState { NOT_REGISTERED, REGISTERED, FULL, REMOVED, NEEDS_UPDATE, CLOSED }
enum class TeamState { NONE, TEAM, WAITING_FOR_PARTNER, SOLO, DEMOTED }
data class PhoneStatus(val state: EntryState, val teamState: TeamState, val line: String, val teamLine: String?,
                       val teamCode: String, val canRegister: Boolean, val canWithdraw: Boolean, val canLeaveTeam: Boolean)
enum class JoinCheck { OK, BAD_CODE, NO_SUCH_TEAM, TEAM_FULL, OWN_TEAM }
/** What a phone writes about its hero. */
data class EntryHero(val heroId: String, val name: String, val heroClass: String, val portraitId: Int, val peerKey: String, val deviceCode: String)

object Registration {
    const val MAX_AGE_MS = 24L * 60 * 60 * 1000
    fun view(t: TourneyDoc, entries: List<TourneyEntryDoc>): RegistrationView
    fun board(v: RegistrationView, balance: Balance): HostBoard
    fun lobby(tournaments: List<TourneyDoc>, entries: List<TourneyEntryDoc>, myPlayerId: String,
              myRules: Int, myProtocol: Int, inPresence: Set<String>, nowMs: Long): List<LobbyItem>
    fun status(v: RegistrationView, entries: List<TourneyEntryDoc>, myPlayerId: String, myRules: Int, myProtocol: Int): PhoneStatus
    fun joinCheck(v: RegistrationView, typed: String, myPlayerId: String): JoinCheck
    fun joinLine(c: JoinCheck): String?
    fun newTeamCode(v: RegistrationView, entries: List<TourneyEntryDoc>, seed: Long): String
    fun nextEntry(previous: TourneyEntryDoc?, tournamentId: String, playerId: String, hero: EntryHero, teamCode: String,
                  withdrawn: Boolean, rules: Int, protocol: Int, nowMs: Long): TourneyEntryDoc
}
```

Rules the tests pin (none of these functions throws):
- **Live entry:** same `tournamentId`, not `withdrawn`, `playerId` not in `removed`, `rules` and `protocol` equal to the tournament's. `view` sorts live entries by `(registeredAtMs, playerId)`, takes 32 as `accepted`, the rest `overLimit`. In 2v2, `Teams.prebuilt` runs over `accepted` mapped to `TourneyEntry(playerId, heroClass, teamCode, registeredAtMs = teamAtMs)`; `demoted` = entries of `toPair` whose normalised code names a complete team.
- **Team members are listed in the order they took the code** (`teamAtMs`, then playerId), on every screen, so both phones show the same "Team: Vex & Mara" **(call)**. Team name = the two hero names joined by `" & "`.
- **`nextEntry`:** `registeredAtMs` = the previous entry's when there is a previous entry that is not withdrawn, else `nowMs`; `teamAtMs` = the previous entry's when the normalised code is unchanged and the entry was live, else `nowMs`; `withdrawn = true` forces `teamCode = ""` **(call: a re-register must not silently rejoin an old team)**; `teamCode` is stored normalised; `bot = false`.
- **Lobby:** only `REGISTRATION` tournaments, `createdAtMs >= nowMs - MAX_AGE_MS`, and the host's `hostPeerKey` in `inPresence` **or** this phone has a live entry in it **(call: a document from a host that has gone stays `registration` forever; hiding it stops people registering into nothing, and keeping one you're in avoids flicker on a presence blip)**; newest first. `joinable` = same `rules` and `protocol`.
- **Exact copy** (spec wording where it has one):
  - Lobby `title` "PVP TOURNAMENT · 1V1" / "… · 2V2"; `place` the "Table 4 · DevCon" label (`tableLabel`, `eventName`, either may be empty) or `hostName` when both are empty; `line` "5 registered" / "1 registered" / "No one registered yet", or "Needs update" when not joinable.
  - Host `title` "PVP TOURNAMENT · 1V1 · REGISTRATION OPEN"; `countLine` as the lobby line; 2v2 `teamsLine` "2 teams ready · 2 solo players (paired at the start)" (singular "1 team ready", "1 solo player"); `solosLine` "Solos: 3 Warrior · 1 Mage · 2 Cleric" over `toPair` (class names from balance, balance order, classes with 0 left out; null when `toPair` is empty) **(call, spec)**.
  - Host `steps`: 1v1 "Open Rune Raid on your phone", "Press TOURNAMENT", "Pick a hero and press REGISTER"; 2v2 third step "Pick a hero, then CREATE A TEAM, JOIN A TEAM or PLAY SOLO".
  - Host rows in arrival order (`accepted` then `overLimit`); `teamLine` 1v1 ""; 2v2 "Team: Vex & Mara", "Waiting for a partner · KHAT" **(call: staff see the code, to pair people at the booth)**, "Solo", "Solo (team was full)"; over-limit rows "Over the limit of 32". Removed and withdrawn entries are not listed.
  - Phone `line` (amended 2026-11-27 after review; the count and fill are on the lobby card and the host board, not here): NOT_REGISTERED "Pick a hero and press REGISTER." (2v2 "Pick a hero, then make a team, join one or play solo."); REGISTERED "You're in."; FULL "This tournament is full." for a phone with no entry, and for an entry over the 32 limit (a waiting list, can WITHDRAW) "This tournament is full. You're next in line if a place opens." or "This tournament is full. You're number N in line if places open."; REMOVED "The organiser removed your entry. Ask at the booth."; NEEDS_UPDATE "Update Rune Raid on this phone and the host to enter this tournament."; CLOSED "This tournament was cancelled." / "This tournament has started." / "This tournament is over.".
  - Phone `teamLine`: TEAM "Team: Vex & Mara"; WAITING_FOR_PARTNER "Waiting for your partner · code KHAT"; SOLO "Solo: we'll pair you with another class if we can." **(call: the spec has three wordings; this one is the latest decision's, and says what the pairing does)**; DEMOTED "That team is already full. You're registered solo.". `Registration.GIVE_CODE` = "Give this code to your partner" (shown under a waiting team's code).
  - `canRegister`: state NOT_REGISTERED and fewer than 32 accepted; `canWithdraw` and `canLeaveTeam` (2v2, TEAM or WAITING_FOR_PARTNER) only while REGISTERED.
  - `joinLine`: BAD_CODE "A team code is 4 letters.", NO_SUCH_TEAM "No team with that code.", TEAM_FULL "That team is already full.", OK and OWN_TEAM null. `joinCheck` normalises, then: no live entry other than mine carries it → NO_SUCH_TEAM; my own live entry carries it → OWN_TEAM; two other live entries carry it → TEAM_FULL **(call: the phone refuses before writing when it can already see the team is full; a race it couldn't see ends DEMOTED with the spec's line)**.
  - `newTeamCode`: `Teams.makeCode(SeededRng(seed), taken)` with `taken` = the normalised codes of every entry of this tournament, any state.

- [ ] **Step 1: Write the failing tests** (`RegistrationTest`; helpers `t(...)`, `e(id, cls, at, code = "", teamAt = at, withdrawn = false, rules = 7, protocol = 9)`):

```kotlin
@Test fun oneEntryPerDeviceWhateverItDoes() {                       // Review Focus 1
    val r1 = Registration.nextEntry(null, "T", "p1", hero("Vex"), "", false, 7, 9, 1_000)
    val r2 = Registration.nextEntry(r1, "T", "p1", hero("Mara"), "", false, 7, 9, 5_000)   // hero change
    assertEquals(1_000, r2.registeredAtMs); assertEquals("Mara", r2.name)
    val w = Registration.nextEntry(r2, "T", "p1", hero("Mara"), "KHAT", true, 7, 9, 6_000)
    assertTrue(w.withdrawn); assertEquals("", w.teamCode)
    assertEquals(9_000, Registration.nextEntry(w, "T", "p1", hero("Mara"), "", false, 7, 9, 9_000).registeredAtMs)
    assertEquals(1, Registration.view(t(), listOf(r2)).accepted.size)
}
@Test fun theCountLeavesOutWithdrawnRemovedAndOtherVersions() {
    val v = Registration.view(t(removed = mapOf("p3" to 1L)), listOf(e("p1", "mage", 1), e("p2", "mage", 2, withdrawn = true),
        e("p3", "mage", 3), e("p4", "mage", 4, rules = 6), e("p5", "mage", 5, protocol = null), e("p6", "mage", 6).copy(tournamentId = "other")))
    assertEquals(listOf("p1"), v.accepted.map { it.playerId })
}
@Test fun theThirtyThirdIsNotCounted() {                            // Review Focus 3
    val entries = (1..34).map { e("p" + it.toString().padStart(2, '0'), "mage", at = if (it == 34) 32 else it.toLong()) }
    val v = Registration.view(t(), entries)                        // p34 ties p32 on time and sorts after it by id
    assertEquals(32, v.accepted.size); assertEquals(listOf("p34", "p33"), v.overLimit.map { it.playerId })
    assertEquals(EntryState.FULL, Registration.status(v, entries, "p33", 7, 9).state)
    val outsider = Registration.status(v, entries, "newcomer", 7, 9)
    assertEquals("This tournament is full.", outsider.line); assertFalse(outsider.canRegister)
}
@Test fun aRemovedPhoneStaysOut() {                                 // Review Focus 5
    val t = t(removed = mapOf("p1" to 50L))
    val again = Registration.nextEntry(e("p1", "mage", 10, withdrawn = true), "T", "p1", hero("Vex"), "", false, 7, 9, 100)
    val s = Registration.status(Registration.view(t, listOf(again)), listOf(again), "p1", 7, 9)
    assertEquals(EntryState.REMOVED, s.state); assertFalse(s.canRegister)
    assertTrue(Registration.view(t, listOf(again)).accepted.isEmpty())
}
@Test fun theLobbyHidesWhatCantBeEntered() {                        // Review Focus 2
    val now = 100_000_000L
    val open = t(id = "A", host = "pkA", createdAt = now - 1_000)
    val gone = t(id = "B", host = "pkB", createdAt = now - 1_000)
    val old = t(id = "C", host = "pkA", createdAt = now - Registration.MAX_AGE_MS - 1)
    val cancelled = t(id = "D", host = "pkA", createdAt = now, status = TourneyStatus.CANCELLED)
    val newer = t(id = "E", host = "pkA", createdAt = now, rules = 8)
    val items = Registration.lobby(listOf(open, gone, old, cancelled, newer), emptyList(), "me", 7, 9, setOf("pkA"), now)
    assertEquals(listOf("E", "A"), items.map { it.tournamentId })
    assertEquals(listOf(false, true), items.map { it.joinable }); assertEquals("Needs update", items[0].line)
    val mineInGone = Registration.lobby(listOf(gone), listOf(e("me", "mage", 1).copy(tournamentId = "B")), "me", 7, 9, emptySet(), now)
    assertEquals(listOf("B"), mineInGone.map { it.tournamentId })
}
@Test fun teamCodesTypedByPeople() {                                 // Review Focus 4
    val entries = listOf(e("c", "mage", 1, code = "KHAT", teamAt = 1))
    val v = Registration.view(t(format = TourneyFormat.TWO_V_TWO), entries)
    assertEquals(JoinCheck.OK, Registration.joinCheck(v, " khat ", "p"))
    assertEquals(JoinCheck.BAD_CODE, Registration.joinCheck(v, "KHA", "p")); assertEquals("A team code is 4 letters.", Registration.joinLine(JoinCheck.BAD_CODE))
    assertEquals(JoinCheck.NO_SUCH_TEAM, Registration.joinCheck(v, "XYCD", "p"))
    assertEquals(JoinCheck.OWN_TEAM, Registration.joinCheck(v, "KHAT", "c"))
    val full = entries + e("p", "rogue", 2, code = "KHAT", teamAt = 2)
    assertEquals(JoinCheck.TEAM_FULL, Registration.joinCheck(Registration.view(t(format = TourneyFormat.TWO_V_TWO), full), "KHAT", "q"))
}
@Test fun theFirstTwoToTakeTheCodeAreTheTeam() {                    // Review Focus 4
    // s registered first (solo) but took the code last: p keeps the place.
    val es = listOf(e("c", "mage", 2, code = "KHAT", teamAt = 2), e("p", "rogue", 5, code = "KHAT", teamAt = 5), e("s", "cleric", 1, code = "KHAT", teamAt = 9))
    val v = Registration.view(t(format = TourneyFormat.TWO_V_TWO), es)
    assertEquals(listOf("c", "p"), v.teams.single().members.sorted()); assertEquals(listOf("s"), v.demoted)
    val s = Registration.status(v, es, "s", 7, 9)
    assertEquals(TeamState.DEMOTED, s.teamState); assertEquals("That team is already full. You're registered solo.", s.teamLine)
    assertEquals("Team: Cara & Pell", Registration.status(v, es, "p", 7, 9).teamLine)       // creator first on both phones
}
@Test fun whenTheCreatorLeavesThePartnerWaits() {
    val es = listOf(e("c", "mage", 1, code = "KHAT", withdrawn = true), e("p", "rogue", 2, code = "KHAT"))
    val s = Registration.status(Registration.view(t(format = TourneyFormat.TWO_V_TWO), es), es, "p", 7, 9)
    assertEquals(TeamState.WAITING_FOR_PARTNER, s.teamState); assertEquals("Waiting for your partner · code KHAT", s.teamLine)
}
@Test fun theHostBoardSaysWhatItHas() {
    // sixEntries2v2(): 2 complete teams, "h" a Mage alone on code KHAT, 1 solo Cleric
    val b = Registration.board(Registration.view(t(format = TourneyFormat.TWO_V_TWO), sixEntries2v2()), Balance.default)
    assertEquals("PVP TOURNAMENT · 2V2 · REGISTRATION OPEN", b.title); assertEquals("6 registered", b.countLine)
    assertEquals("2 teams ready · 2 solo players (paired at the start)", b.teamsLine)
    assertEquals("Solos: 1 Mage · 1 Cleric", b.solosLine)
    assertEquals("Pick a hero, then CREATE A TEAM, JOIN A TEAM or PLAY SOLO", b.steps[2])
    assertEquals("Waiting for a partner · KHAT", b.rows.first { it.playerId == "h" }.teamLine)
}
@Test fun oneVOneIgnoresTeamCodesAndCountsWords() {
    val v = Registration.view(t(), listOf(e("p1", "mage", 1, code = "KHAT")))
    assertTrue(v.teams.isEmpty() && v.toPair.isEmpty())
    assertEquals("1 registered", Registration.board(v, Balance.default).countLine)
    assertEquals("No one registered yet", Registration.board(Registration.view(t(), emptyList()), Balance.default).countLine)
    assertEquals(TeamState.NONE, Registration.status(v, v.accepted, "p1", 7, 9).teamState)
}
@Test fun aNewTeamCodeIsFreeInThisTournament() {
    val es = listOf(e("a", "mage", 1, code = "KHAT"), e("b", "mage", 2, code = "XYCD", withdrawn = true))
    val code = Registration.newTeamCode(Registration.view(t(format = TourneyFormat.TWO_V_TWO), es), es, 7)
    assertTrue(code !in setOf("KHAT", "XYCD")); assertEquals(code, Teams.normalizeCode(code))
}
```

Hero names in `e(...)` come from a helper map (`c` → "Cara", `p` → "Pell", …). `t(id = "T", host = "pk", format = ONE_V_ONE, status = REGISTRATION, rules = 7, protocol = 9, removed = emptyMap(), createdAt = 0)` builds a `TourneyDoc`; `hero(name)` an `EntryHero`. All of `RegistrationTest` is in `commonTest`, so no JVM-only calls (`String.format`).
- [ ] **Step 2: Run to verify they fail.** `./gradlew :shared:jvmTest --tests "com.ditto.runeraid.tournament.RegistrationTest"`. Expected: FAIL (unresolved `Registration`).
- [ ] **Step 3: Implement `Registration.kt`** with the rules and copy above.
- [ ] **Step 4: Run.** `./gradlew :shared:jvmTest :shared:macosArm64Test`. Expected: PASS.
- [ ] **Step 5:** Leave uncommitted.

### Task 4: `TournamentSync` on every device (Swift + Kotlin)

Load `sync-subscriptions` (SKILL, best-practices "Keep subscriptions stable", "Design for flood-fill"), `write-dql` (EVICT), `swift-sdk` and `kotlin-sdk` (observers, threads, item lifetimes) first.

**Files:**
- Create: `apple/Packages/RRNet/Sources/RRNet/TournamentSync.swift`
- Modify: `apple/Packages/RRNet/Sources/RRNet/DittoBootstrap.swift` (start it next to `StatsSync`; `DittoStatus.tourneyData`, `DittoStatus.tourneyCounts`)
- Create: `android/net/src/main/kotlin/com/ditto/runeraid/net/TournamentSync.kt`
- Modify: `android/net/src/main/kotlin/com/ditto/runeraid/net/DittoService.kt` (start it next to `StatsSync`; `@Volatile var tournaments: TournamentSync?`)

**Interfaces:**
- Consumes: `Tourney.Collections` (Task 2), `TourneyDocs` parse (Kotlin).
- Produces:
  - Swift: `public struct TourneyData: Equatable, Sendable { public var tournaments: [String]; public var entries: [String]; public var version: Int }` (JSON per document) on `DittoStatus.tourneyData` (main actor); `public final class TournamentSync` with `static func write(_ doc: [String: Any?], into collection: String, ditto: Ditto, label: String, completion: (@Sendable (Bool) -> Void)? = nil)` (`ON ID CONFLICT DO UPDATE`, 3 tries, logged `tourney: wrote <collection> <label>`).
  - Kotlin: `data class TourneyRecords(val tournaments: List<TourneyDoc> = emptyList(), val entries: List<TourneyEntryDoc> = emptyList(), val version: Int = 0)`; `class TournamentSync(ditto: Ditto) { val data: StateFlow<TourneyRecords>; companion object { suspend fun write(ditto: Ditto, collection: String, doc: Map<String, Any?>, label: String): Boolean } }`.

Decisions:
- **Subscriptions (every device, host included, so any peer relays):** `SELECT * FROM tournaments WHERE _id.eventId = :eventId AND createdAt >= :since` and `SELECT * FROM tournamentEntries WHERE registeredAt >= :since`, `since` = launch time − 24 h, fixed for the process. **(call: the spec's queries have no age filter, and an `EVICT` of an old document under them is re-synced at once from any peer that still holds it (sync-subscriptions "Lifetime", write-dql "EVICT is local-only and reversible"); with the cutoff in the subscription an evicted document stays gone.)** Then, once at start, `EVICT FROM tournaments WHERE createdAt < :since` and `EVICT FROM tournamentEntries WHERE registeredAt < :since` (local only, logged with the count) — the spec's 24 h eviction **(call)**.
- One local observer per collection with the same query; Swift on a private serial queue via `deliverOn:` and one main-actor consumer (the `StatsSync` pattern, SF-018 note applies); Kotlin hops to `Dispatchers.Default` inside the handler and publishes the parsed `TourneyRecords`. Log `tourney: <collection> N document(s)` when the count changes.
- No parsing in Swift: the Apple apps parse in their adapters (Task 5, 7).

- [ ] **Step 1: Build both.** `./gradlew :android:app:assembleDebug` and the RuneRaidPlayer macOS `xcodebuild` (AGENTS.md). Expected: both succeed.
- [ ] **Step 2: Smoke test on the Mac.** Launch the Mac host and the Mac player. Expected in both logs: no `subscription failed` line and one `tourney: evicted <n> …` line per collection. Documents moving between devices are checked in Task 5 Step 5 (host writes) and Task 7 Step 5 (phone writes, host reads).
- [ ] **Step 3: Note skill findings** (SDK calls that differ from the skills, especially `deliverOn:` and EVICT result counts on 5.2.0) per Global Constraints, or write "none" in the task report.
- [ ] **Step 4:** Leave uncommitted.

### Task 5: The host's registration (`TournamentHost`, adapter, switches)

**Files:**
- Create: `apple/Packages/RRNet/Sources/RRNet/TournamentHost.swift`
- Create: `apple/Packages/RRNet/Sources/RRNet/TourneyModel.swift` (the RRNet snapshots and the two rules protocols, below)
- Create: `apple/Packages/RRNet/Sources/RRFormat/TourneySwitch.swift`
- Test: `apple/Packages/RRNet/Tests/RRFormatTests/TourneySwitchTests.swift`
- Modify: `apple/RuneRaidHost/RuneRaidHostApp.swift` (`SharedTourneyHostRules`, create `TournamentHost`, pass it to `HostLobbyView`)

**Interfaces:**
- Consumes: `TournamentSync.write`, `DittoStatus.tourneyData` (Task 4); `Tourney.TournamentDoc`, `Tourney.EntryDoc`, `Tourney.statusDocument`, `Tourney.removalDocument` (Task 2); Kotlin `Registration.view/board`, `TourneyDocs.*FromJson` through the adapter; `TableHost.sharedEvent`, `TableHost.botNames`, `TableHost.players`, `TableHost.rules.started`.
- Produces:

```swift
// TourneyModel.swift (RRNet): plain twins of Registration's outputs; the adapters only translate.
public enum TourneyFormatChoice: String, Sendable { case oneVOne = "1v1", twoVTwo = "2v2" }
public struct TourneyHostRow: Identifiable, Equatable, Sendable { public var id: String /*playerId*/; public var name: String; public var classID: String; public var portraitID: Int; public var bot: Bool; public var teamLine: String; public var overLimit: Bool }
public struct TourneyHostBoard: Equatable, Sendable { public var title, countLine: String; public var teamsLine, solosLine: String?; public var steps: [String]; public var rows: [TourneyHostRow] }
public protocol TourneyHostRules: AnyObject {
    var rulesVersion: Int { get }                                         // Balance.version
    func board(_ data: TourneyData, tournamentID: String) -> TourneyHostBoard?   // nil: no such document yet
}
// TournamentHost.swift
@MainActor @Observable public final class TournamentHost {
    public enum Mode: Sendable { case raid, tournament }
    public init(bootstrap: DittoBootstrap, table: TableHost, rules: TourneyHostRules)
    public var mode: Mode
    public var format: TourneyFormatChoice
    public let twoVTwoUnlocked: Bool                 // RR_TOURNEY=2v2
    public private(set) var tournamentID: String?    // the open registration, if any
    public var board: TourneyHostBoard? { get }      // rules.board over bootstrap.status.tourneyData
    public var canSwitchMode: Bool { get }
    public func openRegistration()
    public func remove(playerID: String)
    public func cancel()
    public func applyLaunchSwitches()                 // RR_TOURNEY, RR_TOURNEY_BOTS
}
// RRFormat/TourneySwitch.swift
public enum TourneySwitch {
    public enum Host: Equatable { case oneVOne, twoVTwo }
    public enum Phone: Equatable { case register, create, solo, join(String) }
    public struct BotSpec: Equatable { public var classes: [String]; public var team: Bool }   // "warrior+mage" = one prebuilt team
    public static func host(_ value: String?) -> Host?
    public static func phone(_ value: String?) -> Phone?           // join code normalised to upper case; "join:" alone -> nil
    public static func bots(_ value: String?, classes: [String]) -> [BotSpec]   // "3" -> 3 solos in class order; unknown class dropped
}
```

Decisions:
- **Mode switch:** `canSwitchMode` is false while a Raid room has started, any phone or bot is seated at the Raid table (`table.players` not empty) or a registration is open **(call: phase 2 must not change Raid; the Raid table stays published in tournament mode and a phone joining by code just waits in the Raid lobby)**. Mode is not saved; a launch starts in RAID unless a registration is resumed or `RR_TOURNEY` is set.
- **OPEN REGISTRATION** writes the full `Tourney.TournamentDoc` (new UUID, seed, `rules = rules.rulesVersion`, `protocol = StreamHub.protocolVersion`, `hostPeerKey` / `hostName` from `ditto.presence.graph.localPeer`, `eventName` / `tableLabel` from `table.sharedEvent`), saves the id in UserDefaults `tourneyOpenID`. *(Note, 2026-11-27, Task 7 review: as built `hostName` is `"Host #<device code>"` (`DeviceCode.current`), not `localPeer`'s device name, which is the owner's personal device name and every visitor's phone shows it; `hostPeerKey` still comes from `localPeer`. The line above is left as written.)*
- **Relaunch during registration:** if `tourneyOpenID`'s document is still `registration` once `tourneyData` holds it, the host re-adopts it (mode PVP TOURNAMENT, rewrites the full document so `hostPeerKey` is current) with no button **(call: nothing can be lost by continuing a registration, and CANCEL is one tap away; phase 6's RESUME is for running tournaments)**.
- **REMOVE** writes `Tourney.removalDocument`; **CANCEL** writes `statusDocument(… "cancelled" …)` and clears `tourneyOpenID`. There is no un-remove **(call: the confirm dialog says so; a wrongly removed phone is a rare booth case)**.
- **`RR_TOURNEY=1v1|2v2`** (host): PVP TOURNAMENT mode and OPEN REGISTRATION in that format at launch (re-adopts instead when one is open); `2v2` also sets `twoVTwoUnlocked` for this launch.
- **`RR_TOURNEY_BOTS=<n>|<class>,<class>+<class>,…`** (host, needs an open registration): writes one test entry per bot: `playerId` / `heroId` `bot-<deviceCode>-<n>`, name like the Raid's host bots ("Bot " + `TableHost.botNames` in turn), `peerKey ""`, `bot: true`, the tournament's rules and protocol, `registeredAt` now + n ms (stable order); `a+b` gives both the same fresh code (2v2 only; ignored in 1v1). Logged `tourney: wrote bot entry …`.
- `SharedTourneyHostRules` (RuneRaidHostApp.swift, next to `SharedStatsRules`): parses `TourneyData` with `TourneyDocs.tournamentFromJson` / `entryFromJson`, caches the parse by `version`, calls `Registration.view` + `board(…, Balance.default)`, translates. Only translation.

- [ ] **Step 1: Write the failing tests** (`TourneySwitchTests`): `host("1v1") == .oneVOne`, `host("2V2") == nil` (exact values only), `host(nil) == nil`; `phone("join:khat") == .join("KHAT")`, `phone("join:") == nil`, `phone("solo") == .solo`; `bots("3", classes: ["warrior","mage","cleric","rogue"]) == [w, m, c]` solos; `bots("warrior+mage,cleric,dragon", …) == [BotSpec(["warrior","mage"], team: true), BotSpec(["cleric"], team: false)]`; `bots("0", …) == []`, `bots("", …) == []`.
- [ ] **Step 2: Run to verify they fail.** `swift test --package-path apple/Packages/RRNet --filter TourneySwitchTests`. Expected: FAIL.
- [ ] **Step 3: Implement** `TourneySwitch`, `TourneyModel`, `TournamentHost`, the adapter and the wiring in `RuneRaidHostApp.swift` (create after `TableHost`, call `applyLaunchSwitches()` where `RR_HOST_BOTS` is applied).
- [ ] **Step 4: Run.** The filter above, then `swift test --package-path apple/Packages/RRNet`. Expected: PASS. Build the host for macOS and the iPad simulator (AGENTS.md commands). Expected: success.
- [ ] **Step 5: Smoke test on the Mac.** `RR_HOST_CODE=TSTX RR_TOURNEY=1v1 RR_TOURNEY_BOTS=3` on the Mac host. Expected log: `tourney: wrote tournaments …`, three `wrote bot entry` lines, then `tourney: tournamentEntries 3 document(s)`.
- [ ] **Step 6:** Leave uncommitted.

### Task 6: The host's screens

Use the Xcode skills for SwiftUI work (AGENTS.md).

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRNet/HostLobbyView.swift` (`HostLobbyView` takes a `TournamentHost`; the mode switch at the top of `HostMainView`; the detail view shows the tournament board in tournament mode)
- Create: `apple/Packages/RRNet/Sources/RRNet/HostTournamentViews.swift` (`HostModeSwitch`, `HostTournamentControls`, `HostTournamentBoardView`)

**Interfaces:**
- Consumes: `TournamentHost` and `TourneyHostBoard` (Task 5).
- Produces: no API; screens.

What each screen holds (spec "Screens" and "Built for a conference booth"):
- **Mode switch** under the brand row: two pixel buttons RAID (`mode_raid`) | PVP TOURNAMENT (`mode_tournament`, placeholder until Task 12), gold for the current one, disabled when `!canSwitchMode` with a caption saying why ("Finish or leave the raid first" / "Cancel the registration first").
- **RAID mode:** today's main view unchanged.
- **PVP TOURNAMENT mode, before opening:** format picker 1V1 (`tourney_1v1`) | 2V2 (`tourney_2v2`), 2V2 greyed with "2v2 matches aren't playable yet" unless `twoVTwoUnlocked`; OPEN REGISTRATION (the one obvious next button).
- **During registration:** `board.title`, `countLine`, `teamsLine` / `solosLine` (2v2), the rows (portrait, hero name, class name, BOT tag for bots, `teamLine`, over-limit rows muted), each with REMOVE behind a confirmation dialog "Remove Vex from the tournament?" / "Their phone can't register again for this tournament.", and CANCEL TOURNAMENT behind "Cancel this tournament?" / "Every phone sees it was cancelled. Entries are kept for 24 hours, then removed." **(call: CANCEL in phase 2, so a registration can be closed and the host can switch back to RAID; phase 6 extends it to running tournaments)**. No START TOURNAMENT yet (phase 3). JOIN CODE, LEADERBOARD / CLAIM, NETWORK and the event log stay.
- **Detail view in tournament mode** (the booth display, `HostTournamentBoardView`, replaces the raid scene, which keeps its state): large `title`, the three `steps` numbered, the names as they come in (portrait + hero name, newest last, wrapping grid), `countLine`. Before opening: "PVP TOURNAMENT" and "Pick 1V1 or 2V2, then OPEN REGISTRATION".

- [ ] **Step 1: Build** the host for the iPad simulator and macOS. Expected: success.
- [ ] **Step 2: Look at it on the iPad simulator** with `RR_TOURNEY=1v1 RR_TOURNEY_BOTS=5` and with `RR_TOURNEY=2v2 RR_TOURNEY_BOTS=warrior+mage,cleric,mage,rogue+rogue`: screenshots of the main view and the detail view in both, landscape and portrait (`RR_SNAPSHOT=1` or `simctl io … screenshot`). Expected: the copy of Task 3; the 2v2 board shows "2 teams ready · 2 solo players (paired at the start)" and "Solos: 1 Mage · 1 Cleric".
- [ ] **Step 3: Check by hand on the Mac host:** REMOVE a bot (count drops, row goes), CANCEL (mode switch enabled again, switch to RAID), relaunch with an open registration (Review Focus 5: the same tournament comes back with its entries, log `tourney: resumed registration <id>`).
- [ ] **Step 4:** Leave uncommitted. (Rows written by real phones are checked in Task 7 Step 5.)

### Task 7: Apple phone: TOURNAMENT button, lobby and REGISTER (1v1)

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRFormat/MainMenu.swift`, `apple/Packages/RRNet/Tests/RRFormatTests/MainMenuTests.swift`
- Modify: `android/net/src/main/kotlin/com/ditto/runeraid/net/MainMenu.kt`, its test `android/net/src/test/.../MainMenuTest.kt` (the twin moves with the Swift change, same vectors)
- Modify: `apple/Packages/RRNet/Sources/RRNet/TourneyModel.swift` (phone snapshots and `TourneyPhoneRules`)
- Create: `apple/Packages/RRNet/Sources/RRNet/TournamentClient.swift`
- Create: `apple/Packages/RRNet/Sources/RRNet/TournamentLobbyView.swift`
- Modify: `apple/Packages/RRNet/Sources/RRNet/PlayerView.swift` (`.tournament` screen, `RR_TOURNEY`, hero changes and CLEAR PLAYERS), `apple/RuneRaidPlayer/RuneRaidPlayerApp.swift` (`SharedTourneyPhoneRules`, create and attach `TournamentClient` where `ArenaClient` is attached)

**Interfaces:**
- Consumes: Tasks 2–5 (`TournamentSync.write`, `DittoStatus.tourneyData`, `Tourney.EntryDoc`, `TourneySwitch.phone`), Kotlin `Registration.lobby/status/joinCheck/joinLine/newTeamCode/nextEntry` through the adapter, `TableClient.playerIDData`, `DeviceCode.current`, `CharacterRoster.selected`, `StreamHub.protocolVersion`.
- Produces:

```swift
// MainMenu (both platforms, same vectors)
Screen: .tournament, header "PVP TOURNAMENT · WITH A HOST"
Item: .tournament, title "TOURNAMENT", icon "menu_tournament", between .arena and .leaderboards
canGoBack(.tournament, …) == true          // registration is a document; leaving the lobby keeps it (call)
// TourneyModel.swift
public enum TourneyEntryState: Sendable { case notRegistered, registered, full, removed, needsUpdate, closed }
public enum TourneyTeamState: Sendable { case none, team, waitingForPartner, solo, demoted }
public enum TourneyJoinCheck: Sendable { case ok, badCode, noSuchTeam, teamFull, ownTeam }
public struct TourneyLobbyItem: Identifiable, Equatable, Sendable { public var id: String; public var format: TourneyFormatChoice; public var title, place, line: String; public var joinable, mine: Bool }
public struct TourneyPhoneStatus: Equatable, Sendable { public var state: TourneyEntryState; public var teamState: TourneyTeamState; public var line: String; public var teamLine: String?; public var teamCode: String; public var canRegister, canWithdraw, canLeaveTeam: Bool }
public struct TourneyHero: Equatable, Sendable { public var heroID, name, classID: String; public var portraitID: Int; public var peerKey, deviceCode: String }
public protocol TourneyPhoneRules: AnyObject {
    var rulesVersion: Int { get }
    func lobby(_ data: TourneyData, myPlayerID: String, inPresence: Set<String>, nowMs: Int64) -> [TourneyLobbyItem]
    func status(_ data: TourneyData, tournamentID: String, myPlayerID: String) -> TourneyPhoneStatus?
    func joinCheck(_ data: TourneyData, tournamentID: String, typed: String, myPlayerID: String) -> (TourneyJoinCheck, String?)
    func newTeamCode(_ data: TourneyData, tournamentID: String, seed: Int64) -> String
    func nextEntry(_ data: TourneyData, tournamentID: String, myPlayerID: String, hero: TourneyHero, teamCode: String, withdrawn: Bool, nowMs: Int64) -> Tourney.EntryDoc
}
// TournamentClient.swift
@MainActor @Observable public final class TournamentClient {
    public init()
    public func attach(bootstrap: DittoBootstrap, rules: TourneyPhoneRules, playerID: Data)
    public private(set) var lobby: [TourneyLobbyItem]
    public var selectedID: String?                      // defaults to the newest item; kept while it is listed
    public private(set) var status: TourneyPhoneStatus?  // for selectedID
    public private(set) var notice: String?              // the last joinLine, cleared by the next action
    public func register(hero: HeroCharacter)
    public func withdraw()
    public func heroChanged(_ hero: HeroCharacter)       // rewrites a live entry with the new hero
    public func clearPlayer(newPlayerID: Data)           // CLEAR PLAYERS: withdraw first, then switch ids
    public func applyLaunchSwitch(hero: HeroCharacter?)  // RR_TOURNEY=register|create|solo|join:CODE
    // 2v2 (Task 9): createTeam(hero:), joinTeam(code:hero:), playSolo(hero:), leaveTeam()
}
```

Decisions:
- `inPresence` = peer keys in Ditto's presence graph, refreshed by a presence observer (as `TableClient` does for `TableChoice`); `lobby` and `status` recompute on every `tourneyData` or presence change.
- **Hero change while registered** rewrites the entry at once (one hero per device; `registeredAt` kept by `nextEntry`) **(call: the shelf is on the same screen, so the selected hero is the entered hero; the line names nobody, the shelf shows who)**. No hero selected: REGISTER disabled with "Pick or make a hero first.".
- **CLEAR PLAYERS FROM DEVICE** calls `clearPlayer` before the new player id is used (Review Focus 1), so the old entry is withdrawn, not orphaned.
- The phone reports `at: lobby` in presence while on the tournament screen **(call: no new presence value, older builds would not know one)**.
- WITHDRAW needs no confirmation **(call: one tap undoes it; only host actions that remove someone ask first)**.
- `RR_TOURNEY=register` opens the Tournament screen and registers the selected hero (with `RR_HERO` / `RR_CLASS`) into the newest joinable tournament as soon as one appears (polls every 0.5 s like `RR_ARENA=join`).
- `SharedTourneyPhoneRules` in RuneRaidPlayerApp.swift: parse cache by `version`, `Registration.*`, `myRules = Balance.version`, `myProtocol = StreamHub.protocolVersion`, translate `TourneyEntryDoc` to `Tourney.EntryDoc`. Only translation.

**Lobby screen** (`TournamentLobbyView`, one stacked column in the Arena lobby's style, `ArenaBackground` or the lobby background): back arrow and brand header (`MainMenu.Screen.tournament.header`); the open tournaments as cards (`title`, `place`, `line`; tap to select; not joinable greyed); "No tournament open right now. Ask at the booth." when the list is empty; the hero shelf; `status.line`; REGISTER (`tourney_register`) or WITHDRAW. 2v2 buttons come in Task 9; until then a 2v2 tournament's card shows and its buttons are absent.

- [ ] **Step 1: Write the failing tests.** `MainMenuTests` / `MainMenuTest`: titles `["DEMO","RAID W/HOST","ARENA PVP","TOURNAMENT","LEADERBOARDS","SETTINGS","PRESENCE VIEWER"]`, `Item.tournament.icon == "menu_tournament"`, `Screen.tournament.header == "PVP TOURNAMENT · WITH A HOST"`, `canGoBack(.tournament, seated: false, inMatch: false) == true`, `screen(chosen: .tournament, atTable: false, inMatch: false) == .tournament`.
- [ ] **Step 2: Run to verify they fail.** `swift test --package-path apple/Packages/RRNet --filter MainMenuTests`; `./gradlew :android:net:testDebugUnitTest --tests "com.ditto.runeraid.net.MainMenuTest"`. Expected: FAIL.
- [ ] **Step 3: Implement** the MainMenu twins (Android's Main screen button only opens a placeholder until Task 8), then `TourneyModel` phone types, `TournamentClient`, `TournamentLobbyView`, the adapter and the `PlayerView` / app wiring.
- [ ] **Step 4: Run.** Both test commands, then `swift test --package-path apple/Packages/RRNet`; build the player for the iOS simulator and macOS. Expected: PASS, success.
- [ ] **Step 5: End to end on the Mac.** Mac host `RR_TOURNEY=1v1 RR_TOURNEY_BOTS=2`, Mac player and an iPhone simulator, both `RR_HERO=…`, one with `RR_TOURNEY=register`, the other registering by hand. Expected: host count and the phones' lobby card "4 registered · bracket of 4 ready", the registered phones' status "You're in."; WITHDRAW on one → "3 registered · 1 more fills a bracket of 4" on the host and every card; change hero on the other → the host row's name changes, its place doesn't; host REMOVE → that phone says "The organiser removed your entry. Ask at the booth." and REGISTER is off; host CANCEL → "This tournament was cancelled." and the card leaves the list. Screenshots of the lobby on an iPhone simulator in portrait and landscape and on an iPad simulator (one column on each).
- [ ] **Step 6:** Leave uncommitted.

### Task 8: Android phone: TOURNAMENT button, lobby and REGISTER (1v1)

Load `kotlin-sdk` first (observer threads, item lifetimes).

**Files:**
- Create: `android/net/src/main/kotlin/com/ditto/runeraid/net/TournamentClient.kt`
- Create: `android/net/src/main/kotlin/com/ditto/runeraid/net/TournamentSwitch.kt`, test `android/net/src/test/kotlin/com/ditto/runeraid/net/TournamentSwitchTest.kt`
- Create: `android/app/src/main/kotlin/com/ditto/runeraid/android/TournamentScreens.kt` **(call: a new file; `MainActivity.kt` is 4,100 lines)**
- Modify: `android/app/src/main/kotlin/com/ditto/runeraid/android/RuneRaidApp.kt` (create and attach `tournamentClient` next to `arenaClient`; `roster.onSelect` → `heroChanged`; `r.onClear` → `clearPlayer`), `MainActivity.kt` (`MainMenu.Screen.TOURNAMENT` → `TournamentScreen`; `--es tourney`)

**Interfaces:**
- Consumes: `TournamentSync.data`, `TournamentSync.write` (Task 4); `Registration.*`, `TourneyDocs.entryWriteDocument` (Tasks 2–3); `MainMenu` (Task 7); `DittoService.deviceCode`, the presence graph.
- Produces: Kotlin twin of the Swift `TournamentClient`: `class TournamentClient(scope: CoroutineScope, tableClient: TableClient)` with `fun attach(ditto: Ditto, sync: TournamentSync)`, `val state: StateFlow<UiState>` where `data class UiState(val lobby: List<LobbyItem> = emptyList(), val selectedId: String? = null, val status: PhoneStatus? = null, val notice: String? = null, val online: Boolean = false)`, and `select`, `register(hero)`, `withdraw()`, `heroChanged(hero)`, `clearPlayer(newPlayerId: String)`, `applyLaunchSwitch(value: String?, hero: HeroCharacter?)`; `object TournamentSwitch { sealed class Phone { data object Register : Phone(); data object Create : Phone(); data object Solo : Phone(); data class Join(val code: String) : Phone() }; fun phone(value: String?): Phone? }` (same vectors as `TourneySwitch.phone`).
- Behaviour, copy and decisions: exactly Task 7's (the Android client calls `Registration` directly with `Balance.default.version` and `StreamHub.PROTOCOL_VERSION`; the screen is one column, `GameBrand` header, Pixelify, `Palette` twins, the existing hero shelf `HeroShelf`).

- [ ] **Step 1: Write the failing test** `TournamentSwitchTest` with Task 5's phone vectors.
- [ ] **Step 2: Run to verify it fails.** `./gradlew :android:net:testDebugUnitTest --tests "com.ditto.runeraid.net.TournamentSwitchTest"`. Expected: FAIL.
- [ ] **Step 3: Implement** `TournamentSwitch`, `TournamentClient`, `TournamentScreens.kt` and the wiring.
- [ ] **Step 4: Run.** `./gradlew :android:net:testDebugUnitTest :android:app:assembleDebug`. Expected: PASS, success.
- [ ] **Step 5: End to end on a physical phone** (Pixel 10a, `adb devices -l`): install, Mac host `RR_TOURNEY=1v1`, `adb shell am start … --es hero Rhea --es classId mage --es tourney register`, then a second launch registering by hand. Expected: the same checks as Task 7 Step 5 across platforms (Android and the Mac player in one tournament, same counts and lines on both). Screenshot the lobby on the Pixel 10a and on the Fold5 inner screen. Restore the phone (no intent extras are saved; restore its hero if a test hero was made).
- [ ] **Step 6:** Leave uncommitted.

### Task 9: 2v2 teams on both phones and the host's team list

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRNet/TournamentClient.swift`, `TournamentLobbyView.swift`
- Modify: `android/net/src/main/kotlin/com/ditto/runeraid/net/TournamentClient.kt`, `android/app/src/main/kotlin/com/ditto/runeraid/android/TournamentScreens.kt`
- Modify (only if Task 6 left it out): `apple/Packages/RRNet/Sources/RRNet/HostTournamentViews.swift`

**Interfaces:**
- Consumes: `Registration.joinCheck/joinLine/newTeamCode/status`, `Registration.GIVE_CODE` (Task 3) via `TourneyPhoneRules` on Apple.
- Produces (both clients): `createTeam(hero)`, `joinTeam(code, hero)`, `playSolo(hero)`, `leaveTeam()`.

Behaviour:
- **CREATE A TEAM** (`tourney_team_create`): `newTeamCode` with a random seed, then register (or rewrite) with that code; the screen shows the code large (monospaced) with `GIVE_CODE`.
- **JOIN A TEAM** (`tourney_team_join`): a 4-letter field (upper-cases as typed; Android `KeyboardCapitalization.Characters`); on JOIN, `joinCheck`; OK → register with the code; OWN_TEAM → nothing; otherwise `notice = joinLine` and nothing is written.
- **PLAY SOLO** (`tourney_solo`): register with `""`; the solo line shows.
- **Registered:** `teamLine` (and the code while waiting); LEAVE TEAM writes `teamCode ""` and stays registered (spec "Leaving"); WITHDRAW as in 1v1. CREATE / JOIN / PLAY SOLO stay available while SOLO or WAITING_FOR_PARTNER (switching rewrites the code); hidden while TEAM.
- The host's rows and `teamsLine` / `solosLine` come from Task 3 already; check them live.

- [ ] **Step 1: Unit coverage** is Task 3's (`teamCodesTypedByPeople`, `theFirstTwoToTakeTheCodeAreTheTeam`, `whenTheCreatorLeavesThePartnerWaits`). Add to `RegistrationTest` only if wiring shows a case it misses; say so in the report.
- [ ] **Step 2: Build** both phones (Apple iOS simulator + macOS, `:android:app:assembleDebug`) and run `swift test --package-path apple/Packages/RRNet` and `./gradlew :android:net:testDebugUnitTest`. Expected: success, PASS.
- [ ] **Step 3: End to end** (Mac host `RR_TOURNEY=2v2 RR_TOURNEY_BOTS=cleric,mage`, the Mac player, an iPhone simulator, the Pixel 10a): Mac player CREATE → code shown; Pixel 10a JOIN typed in lower case with a space → both show "Team: <creator> & <partner>" in that order; iPhone simulator JOIN the same code → "That team is already full." and no entry written; iPhone PLAY SOLO → solo line; host shows "1 team ready · 3 solo players (paired at the start)" and the solos line; Pixel LEAVE TEAM → the creator shows "Waiting for your partner · code …", the host row "Waiting for a partner · …"; an unknown code → "No team with that code.". Screenshots of each phone state on the Pixel 10a and an iPhone simulator.
- [ ] **Step 4:** Leave uncommitted.

### Task 10: Docs, switches and skills

**Files:**
- Modify: `AGENTS.md` (switch table; "Where things live": one line for `tournaments` / `tournamentEntries`, `TourneyDocs` + `Registration` in `shared/.../tournament/`, Swift write twins in RRFormat, the adapters)
- Modify: `docs/guide/02-tools-testing-and-art.md` (switch tables, a lab recipe for a registration run), `docs/guide/03-networking.md` (new section "The `tournaments` and `tournamentEntries` documents": both tables of fields with writer, the write modes, the subscriptions with the age cutoff and why, the eviction, `TournamentSync`), `docs/guide/05-game-rules.md` (`Registration`: who counts, the 32 cap, `teamAt`, `nextEntry`, the lines, with test names; `Bracket.draw` now sorts; the `@Throws`), `docs/guide/06-game-flow-and-screens.md` (host mode switch and registration screens, phone Tournament lobby, `MainMenu` item), `docs/guide/07-platform-map.md` (TournamentSync, TournamentClient twins; TournamentHost Apple only; the adapters), `docs/guide/09-known-gaps.md` (no START yet, 2v2 switch only, no un-remove)
- Modify: `.agents/skills/rune-raid-networking/SKILL.md`, `rune-raid-game-rules/SKILL.md`, `rune-raid-overview/SKILL.md`, `rune-raid-build-and-test/SKILL.md` (where the new code lives; the new switches)
- Modify: `docs/STATUS.md` (new top entry: what was built, what ran where, "not verified on hardware"), `docs/skill-findings/FINDINGS.md` (phase 2 summary, or "none found")
- Modify: `docs/superpowers/specs/2026-11-25-pvp-tournament-design.md` (one dated note under "Documents": the calls that changed the documents: epoch ms, `teamAt`, entry `protocol`, `bot`, `v`, the age cutoff in the subscriptions)

**Interfaces:**
- Consumes: everything above. Produces: no code.

Switch table lines (AGENTS.md style, in the existing cell):
- `RR_TOURNEY=1v1\|2v2` (host: PVP TOURNAMENT mode and OPEN REGISTRATION in that format at launch, or continue the open one; `2v2` also unlocks the 2V2 choice for this launch) / `RR_TOURNEY=register\|create\|solo\|join:CODE` (player: open the Tournament lobby and enter the newest open tournament with the selected hero; twin `--es tourney …`)
- `RR_TOURNEY_BOTS=<n>\|<class>,<class>+<class>` (host: write test entries for bots into the open registration; `a+b` = one prebuilt 2v2 team)

- [ ] **Step 1: Write the docs** listed. Every behaviour sentence must match the code as built; a reviewer checks each guide claim against the code.
- [ ] **Step 2: Check links and names.** `grep -rn "TournamentSync\|TourneyDocs\|Registration\.\|RR_TOURNEY" docs AGENTS.md .agents/skills` and open each hit. Expected: no name that the code doesn't have.
- [ ] **Step 3:** Leave uncommitted.

### Task 11: Full check and the hardware run

**Files:**
- Modify: `docs/STATUS.md` (results), `docs/skill-findings/` (any finding from the run)

**Interfaces:**
- Consumes: the builds of Tasks 1–10.

- [ ] **Step 1: Full build.** `tools/build-all.sh`. Expected: 12 × PASS in `build/logs/summary.txt`. Then `swift test --package-path apple/Packages/RRNet`, `./gradlew :android:net:testDebugUnitTest :shared:macosArm64Test`. Expected: 0 failures.
- [ ] **Step 2: Balance gates.** `./gradlew :shared:simulate`. Expected: every gate passes and the report differs only in its date line (no rules changed; revert the date-only change, as before).
- [ ] **Step 3: Record and install.** Write down each device's state (heroes, selected hero, saved codes, bot mode, launch switches). Install the final builds on the physical iPad host, an iPhone (iPhone 14 if attached, else iPhone 11), the Galaxy Z Fold5 and the Pixel 10a (others when attached; `adb devices -l`).
- [ ] **Step 4: 1v1 run.** iPad host `devicectl device process launch -e '{"RR_HOST_CODE":"LABX","RR_TOURNEY":"1v1","RR_TOURNEY_BOTS":"2"}' com.ditto.runeraid.host`. iPhone registers by hand; Fold5 by hand; Pixel 10a with `--es tourney register`. Check on every screen: the same count; WITHDRAW and REGISTER again (Pixel); a hero change (Fold5) moves no place; host REMOVE of a bot. One phone with `RR_TRANSPORTS=ble` / `--es transports ble` still sees the tournament and its count (documents over Bluetooth only). CANCEL; every phone shows "This tournament was cancelled.".
- [ ] **Step 5: 2v2 run.** Host `RR_TOURNEY=2v2 RR_TOURNEY_BOTS=warrior+mage,cleric`. iPhone CREATE; Fold5 JOIN with the code typed in lower case; Pixel 10a JOIN the same code → "That team is already full.", then PLAY SOLO; host list and lines as in Task 9; Fold5 LEAVE TEAM → iPhone waits. CANCEL.
- [ ] **Step 6: Clean the lab mesh.** Phase 2 writes no run or Arena records, but the run may have touched them: host `RR_REMOVE_BOT_RECORDS=list`, read it, then `=1` only for what it listed from this run. The cancelled test tournaments stay hidden and are evicted after 24 h.
- [ ] **Step 7: Leave the devices ready.** Restore every phone's heroes, selection and saved settings (drop `claimCodeNext` / `claimCodeNextRun` from any prefs backup you restore); no test switch, bot mode or test hero left; relaunch the iPad host with only `RR_HOST_CODE=LABX` (it opens in RAID mode, as the test tournaments are cancelled).
- [ ] **Step 8: Report in `docs/STATUS.md`** what ran where; anything seen only on a simulator or the Mac is listed under "Not verified on hardware". Leave uncommitted.

### Task 12: The new icons (PixelLab, last)

Everything before this works with the icon slots empty. This task spends credits.

**Files:**
- Modify: `art/icons/icons.json` (12 new items, subjects from the spec's table)
- Installed by `tools/art/install_art.py` into both apps (generated output, not edited by hand)

**Interfaces:**
- Consumes: the icon ids already referenced by Tasks 6–9.

- [ ] **Step 1: The owner approved the batch on 2026-11-27 (all icons the screens need, 12 to 48).** List the batch first in the report: `menu_tournament`, `mode_tournament`, `tourney_1v1`, `tourney_2v2`, `tourney_register`, `tourney_team_create`, `tourney_team_join`, `tourney_solo` (used in phase 2), `tourney_start`, `tourney_watch`, `tourney_ladder`, `tourney_champion` (used from phase 3). Add any further icon a phase 2 screen needs to match the rest of the app; one retry per icon that fails review.
- [ ] **Step 2: Add the approved items** to `art/icons/icons.json` with the spec's subjects, then `tools/art/make_art.py icons <ids>`.
- [ ] **Step 3: Review.** `tools/art/gallery.py icons --open`; show the owner, mark approved, regenerate only rejected ones (within the approved retries).
- [ ] **Step 4: Install.** `tools/art/install_art.py`, rebuild both apps, screenshot the Main screen (both phones) and the host mode switch and format picker. Expected: the art in every slot of Tasks 6–9.
- [ ] **Step 5: Install on the hardware** as in Task 11 Steps 3 and 7 (devices left as found, iPad host with only `RR_HOST_CODE=LABX`), and add the art line to `docs/STATUS.md`. Leave uncommitted.

---

## Self-review (2026-11-27)

- **Spec coverage, phase 2 row:** `tournaments` + `tournamentEntries` (Task 2), `TournamentSync` on all three apps (Task 4: one Swift class serves the host and the Apple phone, one Kotlin class the Android phone), host mode switch, 1V1 / 2V2 picker, registration screen (Tasks 5–6), phones' TOURNAMENT button, lobby and REGISTER (Tasks 7–8), 2v2 team rules, codes, CREATE / JOIN / PLAY SOLO, host team list (`Teams.kt` exists from phase 1; its use is Tasks 3 and 9), icons (Task 12). Documents section: `removed.<playerId>` (Tasks 2, 5), REMOVE (Task 6), "change hero or withdraw only while registration" (Task 3: a closed tournament gives `CLOSED`, nothing registrable), subscriptions and 24 h eviction (Task 4). Booth: "one obvious next button" and confirm-first destructive actions (Task 6), "plain words, hero names" (Task 3 copy).
- **Out on purpose:** START (phase 3; the fill line moved into phase 2 by the owner), RESUME of a running tournament, the vibration call (phase 4+).
- **Types:** `TourneyDoc` / `TourneyEntryDoc` / `RegistrationView` / `PhoneStatus` / `HostBoard` / `LobbyItem` / `JoinCheck` in Kotlin; the Swift snapshots `Tourney*` in RRNet mirror them one to one and are named so in Tasks 5 and 7; `TourneySwitch` (Swift) and `TournamentSwitch` (Kotlin) share vectors.
- **Review Focus:** each of the five has a test in Task 3 or a hand check in Task 6.
- **Spec points this plan overrules or settles** are marked (call) in place: epoch ms times, entry `protocol`, `teamAt`, `bot`, `v`, the age cutoff in the subscriptions, the solo line, CANCEL in phase 2, re-adopting an open registration on relaunch.

## Not in this plan (phase 3 and later)

- START TOURNAMENT, the 2v2 solo pairing at START (`Teams.draw`, now `@Throws`), the frozen `entrants` / `teams` / `matches` in the document, the time estimate, the ladder (phase 3; the fill line is in phase 2 by the owner's decision). Carry from STATUS "Known items": derive one seed per use from the tournament `seed` (bracket draw, team pairing, each match's arena) instead of one `SeededRng(seed)` for all; fix `Bracket.matchesBefore` to count every match not yet done; check `Bracket.fill(...).full` before `try Bracket.draw`.
- Stream messages, protocol 10, `TournamentHost` / `TournamentClient` streams, `ArenaRoom` on the host (phase 4), watching (5), no-shows, RESUME of a running tournament, cancelling a running one (6), 2v2 matches and the 2V2 choice for everyone (7), records (8).
