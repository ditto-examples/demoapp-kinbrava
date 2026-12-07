# Bot Records Clean-up Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Bots never appear where people are looked up or named, MY CODES agrees with the leaderboard, and the host can remove records played only by bots from the mesh.

**Architecture:** The rules are pure functions in `shared/src/commonMain/kotlin/com/ditto/runeraid/stats/` with Swift twins in `apple/Packages/RRNet/Sources/RRFormat/` (RRNet cannot link the shared framework). The host's `StatsSync.swift` runs one DQL `DELETE` for the ids the rule returns; System Configuration shows the count and asks first.

**Tech Stack:** Kotlin Multiplatform (`:shared`), Swift (RRNet, RRFormat, host app), Ditto 5.2.0 DQL.

**Spec:** `docs/superpowers/specs/2026-11-26-bot-records-cleanup-design.md`

## Global Constraints

- Branch `pvp-tournament-rules`. Do not commit, push or stash; leave changes uncommitted (owner's rule). Where a step would commit, skip it.
- Never delete a record that has a human player. A bot-only raid: every player row has `isBot`. A bot-only Arena match: every record of the match is from bot play, and both sides' records are present.
- `claims` documents are never deleted.
- Rules live only in `shared/.../stats/`; each Swift twin in `RRFormat` behaves the same and has the same tests.
- Before writing Ditto code load the Ditto skills `write-dql`, `swift-sdk`, `sync-subscriptions`; if one is wrong or silent, add `docs/skill-findings/SF-###.md` from `_TEMPLATE.md`, a row in `FINDINGS.md`, and a `// SKILL-FINDING SF-###:` comment.
- Player-facing text names heroes, never "P<n>".
- Never edit generated code. Never commit secrets.
- Tests first in every task. `./gradlew :shared:jvmTest` and `swift test --package-path apple/Packages/RRNet` stay green.
- No PixelLab generations.

## Review Focus

1. An Arena match where only one side's record has synced: it must be kept (not provably bot-only). Test in Task 2.
2. A raid with one human among bots, and a human-against-bot Arena match: kept, and the human's code still found by lookup. Tests in Tasks 1 and 2.
3. The action pressed with nothing to remove, or pressed twice: no error, count 0. Test in Task 3 (rule level) and checked by hand in Task 4.
4. A name that appears on a bot row and, later, on a human row: the human use still names the player. Test in Task 1.
5. A record that returns from a long-offline device after removal: the action can simply be run again; documented, checked by reading in Task 4.

---

### Task 1: Read paths never return or name a bot

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/ditto/runeraid/stats/Claims.kt` (`RecordLookup.hits`), `Leaderboard.kt` (`latestNames`, and a shared helper), `PhoneCodes.kt` (`ranked`)
- Modify: the Swift twins in `apple/Packages/RRNet/Sources/RRFormat/StatsRecords.swift` (and any other RRFormat file that holds the twin of these three)
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/stats/ClaimsAndLookupTest.kt`, `LeaderboardTest.kt`, `PhoneCodesTest.kt` (fixtures in `StatsFixtures.kt`), and the matching RRFormat tests under `apple/Packages/RRNet/Tests/`
- Docs: `docs/guide/10-records-leaderboard-claims.md`

**Interfaces:**
- Produces: `fun arenaMatchHasBots(records: List<ArenaResultRecord>, matchId: String): Boolean` (or the existing type names for an Arena record) in `Leaderboard.kt`, true when any record of that match has `hasBots`; used by `Leaderboard.build` and `PhoneCodes.ranked`. Swift twin with the same name.

- [ ] **Step 1: Write the failing tests**
  - `lookupNeverReturnsABotArenaRecord`: an Arena record written by a phone in bot mode is not in `RecordLookup.hits` by code or by name; the human opponent's record of the same match is.
  - `aNameSeenOnlyOnBotRowsIsNotADisplayName`: `latestNames` ignores a bot row; when the same id later has a human row, that name is used.
  - `myCodesRankingMatchesTheLeaderboard`: with my record clean and my opponent's record `hasBots`, `PhoneCodes.ranked` says not ranked, as `Leaderboard.build` leaves the match out.
- [ ] **Step 2: Run them, expect failures** — `./gradlew :shared:jvmTest --tests "com.ditto.runeraid.stats.*"`
- [ ] **Step 3: Implement** the helper and the three fixes; `Leaderboard.build` uses the helper for its existing rule (no behaviour change there).
- [ ] **Step 4: Run** `./gradlew :shared:jvmTest` — all green.
- [ ] **Step 5: Swift twins**: the same three tests, then the same fixes; `swift test --package-path apple/Packages/RRNet` green.
- [ ] **Step 6: Guide 10**: correct the sentences about lookups and names so they match the code.

### Task 2: The rule for "played only by bots"

**Files:**
- Create: `shared/src/commonMain/kotlin/com/ditto/runeraid/stats/BotOnlyRecords.kt`
- Create: `apple/Packages/RRNet/Sources/RRFormat/BotOnlyRecords.swift`
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/stats/BotOnlyRecordsTest.kt`, and the RRFormat twin test

**Interfaces:**
- Produces:
  - `data class BotOnlyRecords(val runIds: List<RunId>, val arenaIds: List<ArenaResultId>)` using the existing id types of the `runs` and `arenaResults` documents (`_id {hostCode, runId}` and `_id {matchId, heroId}`), with `val raidCount: Int` and `val arenaMatchCount: Int`.
  - `fun botOnlyRecords(runs: List<RunRecord>, arena: List<ArenaResultRecord>): BotOnlyRecords`, ids in a fixed sorted order.
  - Swift twin with the same names.

- [ ] **Step 1: Write the failing tests** in `BotOnlyRecordsTest.kt`:
  - `aRaidWithOnlyBotsIsFound`, `aRaidWithOneHumanIsKept`, `aRaidWithNoPlayersIsKept`;
  - `anArenaMatchWithBothRecordsFromBotsIsFound` (both ids returned);
  - `aHumanAgainstABotInTheArenaIsKept` (both records kept);
  - `anArenaMatchWithOnlyOneRecordSyncedIsKept`;
  - `nothingToRemoveGivesEmptyListsAndZeroCounts`;
  - `theOrderOfTheInputDoesNotChangeTheResult`.
  How "from bot play" is read off an Arena record: use the fields the record already has (the spec's recon: `hasBots = autoPlay || opponentBot`); a match is bot-only when both records exist and each says its own side played as a bot. If the record cannot tell "I was a bot" from "my opponent was a bot", stop and report rather than guess.
- [ ] **Step 2: Run, expect failure** (unresolved `botOnlyRecords`).
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./gradlew :shared:jvmTest` and `:shared:compileKotlinIosSimulatorArm64` — green (common code only, no JVM-only API).
- [ ] **Step 5: Swift twin** with the same tests; `swift test --package-path apple/Packages/RRNet` green.

### Task 3: Host delete in `StatsSync`

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRNet/StatsSync.swift`
- Test: RRNet tests for the id-to-query step (pure part), if the file's structure allows a pure function; otherwise the check is Task 4's hardware run.

**Interfaces:**
- Consumes: `botOnlyRecords` (Swift twin) from Task 2.
- Produces: `func botOnlyRecordCounts() async -> (raids: Int, arenaMatches: Int)` and `func removeBotOnlyRecords() async throws -> (raids: Int, arenaMatches: Int)` on the host's stats sync object.

- [ ] **Step 1:** Load the Ditto skills named in Global Constraints; note in the report what they say on `DELETE … WHERE _id IN (…)` with composite `_id`s on 5.2.0.
- [ ] **Step 2: Write the failing test** for the pure part: given a `BotOnlyRecords`, the statements and arguments produced (one `DELETE FROM runs`, one `DELETE FROM arenaResults`, ids passed as arguments, never string-built); an empty input produces no statement.
- [ ] **Step 3: Implement**: read the two collections as the leaderboard does, apply the rule, run the deletes, return what was removed. Log one developer line with the counts.
- [ ] **Step 4:** `swift test --package-path apple/Packages/RRNet` green; build the host for macOS (AGENTS.md command).

### Task 4: The host's row, the test switch, docs, hardware

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRNet/SystemConfigView.swift` (host PRIZES section), the host app's launch-switch handling (where `RR_STATS` and `RR_CLAIM_*` are read)
- Docs: `AGENTS.md` (switch list), `docs/guide/02-tools-testing-and-art.md`, `docs/guide/10-records-leaderboard-claims.md`, `docs/guide/09-known-gaps.md` (the "test records stay in the mesh" entry), `.agents/skills/rune-raid-build-and-test/SKILL.md`, `docs/STATUS.md`

**Interfaces:**
- Consumes: `botOnlyRecordCounts()`, `removeBotOnlyRecords()` from Task 3.

- [ ] **Step 1:** In PRIZES add the row **REMOVE BOT-ONLY RECORDS**. It shows the count ("5 raids and 2 Arena matches played only by bots"; "No bot-only records" when zero, and then the row does nothing). A tap opens a confirm dialog with the count and the two limits from the spec (offline devices get it on their next sync; a device offline more than 7 days can bring a record back, run it again). After it, the row shows how many were removed.
- [ ] **Step 2:** `RR_REMOVE_BOT_RECORDS=1` (host, one launch, never saved): runs the action once after sync has started and logs the counts.
- [ ] **Step 3:** Docs listed above, true to the code.
- [ ] **Step 4:** `tools/build-all.sh` — 12 × PASS in `build/logs/summary.txt`.
- [ ] **Step 5: Hardware** (the `rune-raid-build-and-test` skill has the recipes; devices are left as found; the iPad host ends launched with only `RR_HOST_CODE=LABX`): install on the lab host; before, list the bot-only records it would remove and confirm they are the known lab bot raids (5 as of 2026-11-26) and nothing with a human; run the action; confirm they are gone on the host and, after sync, on one iPhone and one Android phone; confirm a record with a human player is still there and still found by CLAIM search. Report what ran where.
