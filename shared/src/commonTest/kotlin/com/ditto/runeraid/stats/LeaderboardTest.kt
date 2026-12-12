package com.ditto.runeraid.stats

import com.ditto.runeraid.rules.ArenaResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LeaderboardTest {
    private val a = F.row("a", damage = 500, healing = 0)
    private val b = F.row("b", classId = "cleric", damage = 100, healing = 400)

    // ---- Top teams ----

    @Test
    fun aTeamShowsOnlyItsBestWonRunPerDifficulty() {
        val runs = listOf(
            F.run("r1", listOf(a, b), score = 1_200, endedAt = 10),
            F.run("r2", listOf(a, b), score = 1_500, endedAt = 20),
            F.run("r3", listOf(a, b), score = 9_000, endedAt = 30, outcome = RunOutcome.LOST),
            F.run("r4", listOf(a, b), score = 9_000, endedAt = 40, outcome = RunOutcome.ENDED),
            F.run("r5", listOf(F.row("c"), F.row("d")), score = 1_300, endedAt = 50),
            F.run("r6", listOf(a, b), score = 800, endedAt = 60, difficulty = "easy"),
        )
        val boards = Leaderboard.topTeams(runs, null)
        assertEquals(listOf("easy", "normal"), boards.map { it.difficulty })
        val normal = boards.single { it.difficulty == "normal" }.teams
        assertEquals(listOf("r2" to 1_500, "r5" to 1_300), normal.map { it.runId to it.score })
        assertEquals(listOf(1, 2), normal.map { it.rank })
        assertEquals(listOf("r6"), boards.single { it.difficulty == "easy" }.teams.map { it.runId })
    }

    @Test
    fun theSameHeroesInAnyOrderAreTheSameTeam() {
        val runs = listOf(
            F.run("r1", listOf(a, b), score = 1_000, endedAt = 10),
            F.run("r2", listOf(b, a), score = 1_100, endedAt = 20),
        )
        val team = Leaderboard.topTeams(runs, null).single().teams.single()
        assertEquals("r2", team.runId)
        assertEquals(listOf("a", "b"), team.heroIds)
        assertEquals(listOf("A", "B"), team.names)
        assertEquals(RunRecord.teamKey(listOf("b", "a")), RunRecord.teamKey(listOf("a", "b")))
    }

    @Test
    fun aTeamWithOneMoreHeroIsADifferentTeam() {
        val runs = listOf(
            F.run("r1", listOf(a, b), score = 1_000),
            F.run("r2", listOf(a, b, F.row("c")), score = 1_100),
        )
        assertEquals(2, Leaderboard.topTeams(runs, null).single().teams.size)
    }

    @Test
    fun equalScoresGoToWhoeverGotThereFirst() {
        val runs = listOf(
            F.run("late", listOf(F.row("c"), F.row("d")), score = 1_000, endedAt = 50),
            F.run("early", listOf(a, b), score = 1_000, endedAt = 10),
        )
        assertEquals(listOf("early", "late"), Leaderboard.topTeams(runs, null).single().teams.map { it.runId })
    }

    @Test
    fun runsWithBotsAreNeverRanked() {
        val botted = F.run("bots", listOf(F.row("x", damage = 99_999, healing = 99_999), F.row("bot1", bot = true)), score = 99_999)
        val runs = listOf(botted, F.run("r1", listOf(a, b), score = 1_000))
        assertTrue(botted.hasBots)
        assertEquals(listOf("r1"), Leaderboard.topTeams(runs, null).flatMap { it.teams }.map { it.runId })
        assertTrue(Leaderboard.topDamage(runs, null).none { it.heroId == "x" })
        assertTrue(Leaderboard.topHealing(runs, null).none { it.heroId == "x" })
    }

    @Test
    fun theLatestNameWins() {
        val runs = listOf(
            F.run("r1", listOf(F.row("a", name = "Mira", damage = 900), b), score = 1_500, endedAt = 10),
            // Renamed later; this run is lost (and botted) so it ranks nowhere, but it still carries the newest name.
            F.run("r2", listOf(F.row("a", name = "Mirabel"), F.row("bot", bot = true)), outcome = RunOutcome.LOST, endedAt = 30),
            F.run("r3", listOf(F.row("a", name = "Mira the Old"), b), outcome = RunOutcome.LOST, endedAt = 20),
        )
        assertEquals("Mirabel", Leaderboard.latestNames(runs, emptyList())["a"])
        assertEquals(listOf("Mirabel", "B"), Leaderboard.topTeams(runs, null).single().teams.single().names)
        assertEquals("Mirabel", Leaderboard.topDamage(runs, null).first().name)
    }

    @Test
    fun anArenaMatchCanCarryTheLatestNameToo() {
        val runs = listOf(F.run("r1", listOf(F.row("a", name = "Mira"), b), endedAt = 10))
        val arena = F.both("m1", F.side("a", name = "Mirabel"), F.side("z"), at = 20)
        assertEquals("Mirabel", Leaderboard.topTeams(runs, null, arena).single().teams.single().names.first())
    }

    @Test
    fun rowsCarryWhenAndWhere() {
        val runs = listOf(F.run("r1", listOf(a, b), endedAt = 1_234, table = "Big iPad", host = "HQ12"))
        val team = Leaderboard.topTeams(runs, null).single().teams.single()
        assertEquals(1_234L, team.playedAtMs)
        assertEquals("Big iPad", team.tableLabel)
        assertEquals("HQ12", team.hostCode)
        val top = Leaderboard.topDamage(runs, null).first()
        assertEquals(1_234L, top.playedAtMs)
        assertEquals("Big iPad", top.tableLabel)
        assertEquals("normal", top.difficulty)
    }

    @Test
    fun theEventFilterMatchesTheLabelLooselyAndNullMeansAllTime() {
        val runs = listOf(
            F.run("dev", listOf(a, b), score = 1_000, event = "\u00a0DevCon 2026\u00a0"),
            F.run("other", listOf(F.row("c"), F.row("d")), score = 2_000, event = "Other"),
            F.run("none", listOf(F.row("e"), F.row("f")), score = 3_000, event = null),
        )
        assertEquals(listOf("dev"), Leaderboard.topTeams(runs, "  devcon 2026 ").single().teams.map { it.runId })
        assertEquals(listOf("none", "other", "dev"), Leaderboard.topTeams(runs, null).single().teams.map { it.runId })
        assertTrue(Leaderboard.matchesEvent("DevCon", "devcon"))
        assertTrue(Leaderboard.matchesEvent(null, null))
        assertTrue(!Leaderboard.matchesEvent(null, "DevCon"))
        // A blank filter is no filter.
        assertEquals(3, Leaderboard.topTeams(runs, " ").single().teams.size)
    }

    @Test
    fun aRunWhoseTeamDisagreesWithItsSeatsNeverBreaksTheBoard() {
        // Built with the plain constructor and a team naming a hero who isn't seated.
        val bad = RunRecord("bad", 0, 10, "HOST", "T", null, "normal", RunOutcome.WON, 5_000, 4, false, listOf("ghost", "a"), listOf(a, b))
        val boards = Leaderboard.topTeams(listOf(bad, F.run("r1", listOf(F.row("c"), F.row("d")))), null)
        val top = boards.single().teams.first()
        // Ranked under the team its seats make up.
        assertEquals("bad" to listOf("a", "b"), top.runId to top.heroIds)
        assertEquals(listOf("A", "B"), top.names)
        // A seat flagged as a bot still keeps the run off the boards even if hasBots says no.
        val sneaky = RunRecord("s", 0, 10, "HOST", "T", null, "normal", RunOutcome.WON, 9_000, 4, false, listOf("x", "y"),
            listOf(F.row("x"), F.row("y", bot = true)))
        assertTrue(Leaderboard.topTeams(listOf(sneaky), null).isEmpty())
        // Empty seats, empty ids: no crash, nothing ranked for them.
        val empty = RunRecord("e", 0, 10, "HOST", "T", null, "normal", RunOutcome.WON, 9_000, 4, false, emptyList(), emptyList())
        assertTrue(Leaderboard.build(listOf(empty), emptyList(), null).teams.isEmpty())
    }

    @Test
    fun aRunSyncedTwiceIsCountedOnce() {
        val r = F.run("r1", listOf(a, b), score = 1_000)
        assertEquals(1, Leaderboard.topTeams(listOf(r, r), null).single().teams.size)
        assertEquals(2, Leaderboard.topDamage(listOf(r, r), null).size)
    }

    // ---- Top players ----

    @Test
    fun eachHeroShowsItsBestSingleRunForDamageAndHealing() {
        val runs = listOf(
            F.run("r1", listOf(F.row("a", damage = 500), F.row("b", healing = 400, damage = 100)), endedAt = 10),
            F.run("r2", listOf(F.row("a", damage = 700), F.row("b", healing = 300, damage = 50)), endedAt = 20, outcome = RunOutcome.LOST),
        )
        val dmg = Leaderboard.topDamage(runs, null)
        assertEquals(listOf("a" to 700, "b" to 100), dmg.map { it.heroId to it.value })
        assertEquals(listOf("r2", "r1"), dmg.map { it.runId })
        assertEquals(listOf(1, 2), dmg.map { it.rank })
        val heal = Leaderboard.topHealing(runs, null)
        // Heroes who never healed are left off the healing board.
        assertEquals(listOf("b" to 400), heal.map { it.heroId to it.value })
        assertEquals("cleric", Leaderboard.topHealing(listOf(F.run("r", listOf(F.row("b", classId = "cleric", healing = 5)))), null).single().classId)
    }

    @Test
    fun aPlayerIsAHeroOnADevice() {
        val runs = listOf(
            F.run("r1", listOf(F.row("a", device = "AAAA", damage = 500), F.row("x")), endedAt = 10),
            F.run("r2", listOf(F.row("a", device = "BBBB", damage = 300), F.row("y")), endedAt = 20),
        )
        val top = Leaderboard.topDamage(runs, null).filter { it.heroId == "a" }
        assertEquals(listOf("AAAA" to 500, "BBBB" to 300), top.map { it.deviceCode to it.value })
    }

    @Test
    fun equalPlayerNumbersGoToWhoeverGotThereFirst() {
        val runs = listOf(
            F.run("r1", listOf(F.row("late", damage = 500)), endedAt = 50),
            F.run("r2", listOf(F.row("early", damage = 500)), endedAt = 10),
        )
        assertEquals(listOf("early", "late"), Leaderboard.topDamage(runs, null).map { it.heroId })
    }

    // ---- Arena ----

    private val ann = F.side("ann")
    private val bo = F.side("bo")
    private val cy = F.side("cy")
    private val di = F.side("di")

    @Test
    fun aMatchWrittenByBothPhonesCountsOnce() {
        val board = Leaderboard.arenaWins(F.both("m1", ann, bo), null)
        assertEquals(1, board.size)
        assertEquals("ann", board.single().heroId)
        assertEquals(1, board.single().wins)
        assertEquals(1, board.single().matches)
        assertEquals(100, board.single().winPercent)
    }

    @Test
    fun oneSyncedRecordIsEnoughForBothHeroes() {
        // Only the loser's phone synced: the winner still gets the win; the loser gets the match.
        val records = listOf(F.arena("m1", bo, ann, ArenaResult.LOSE)) + F.both("m2", bo, cy, at = 2_000)
        val board = Leaderboard.arenaWins(records, null)
        val annRow = board.single { it.heroId == "ann" }
        assertEquals(1 to 1, annRow.wins to annRow.matches)
        val boRow = board.single { it.heroId == "bo" }
        assertEquals(1 to 2, boRow.wins to boRow.matches)
        assertEquals(50, boRow.winPercent)
    }

    @Test
    fun theSameRecordSyncedTwiceCountsOnce() {
        val r = F.arena("m1", ann, bo, ArenaResult.WIN)
        assertEquals(1, Leaderboard.arenaWins(listOf(r, r, r), null).single().matches)
    }

    @Test
    fun mostWinsThenFewerMatchesThenEarliest() {
        val records =
            // ann: 2 wins in 2 matches; reaches 2 wins at t=40.
            F.both("m1", ann, di, at = 10) + F.both("m2", ann, di, at = 40) +
                // bo: 2 wins in 3 matches (a draw too).
                F.both("m3", bo, di, at = 5) + F.both("m4", bo, di, at = 6) + F.both("m5", bo, di, at = 7, draw = true) +
                // cy: 2 wins in 2 matches, reached at t=30 (earlier than ann).
                F.both("m6", cy, di, at = 20) + F.both("m7", cy, di, at = 30)
        val board = Leaderboard.arenaWins(records, null)
        assertEquals(listOf("cy", "ann", "bo"), board.map { it.heroId })
        assertEquals(listOf(1, 2, 3), board.map { it.rank })
        assertEquals(30L, board[0].reachedAtMs)
        assertEquals(3, board[2].matches)
        assertEquals(1, board[2].draws)
        assertEquals(67, board[2].winPercent)
        // di never won: not on a most-wins board.
        assertTrue(board.none { it.heroId == "di" })
    }

    @Test
    fun matchesWithABotAreNeverRanked() {
        val records = listOf(
            F.arena("m1", ann, bo, ArenaResult.WIN),
            F.arena("m1", bo, ann, ArenaResult.LOSE, bots = true),
            F.arena("m2", cy, di, ArenaResult.WIN, bots = true),
        )
        assertEquals(emptyList(), Leaderboard.arenaWins(records, null))
    }

    @Test
    fun arenaRowsUseTheLatestNameAndTheEventFilter() {
        val records = F.both("m1", F.side("ann", name = "Ann"), bo, at = 10, event = "DevCon") +
            F.both("m2", F.side("ann", name = "Annie"), bo, at = 20, event = "Other")
        val devcon = Leaderboard.arenaWins(records, "devcon")
        assertEquals(1, devcon.single().wins)
        assertEquals("Annie", devcon.single().name)
        assertEquals(2, Leaderboard.arenaWins(records, null).single().wins)
        assertEquals(20L, Leaderboard.arenaWins(records, null).single().lastPlayedAtMs)
    }

    @Test
    fun buildPutsEveryBoardTogether() {
        val runs = listOf(F.run("r1", listOf(a, b)))
        val view = Leaderboard.build(runs, F.both("m1", ann, bo), null)
        assertEquals(1, view.teams.size)
        assertEquals(2, view.damage.size)
        assertEquals(1, view.healing.size)
        assertEquals(1, view.arena.size)
    }

    @Test
    fun aNameSeenOnlyOnBotRowsIsNotADisplayName() {
        val botRun = F.run("rb", listOf(F.row("a", name = "Real"), F.row("bot1", name = "Botty", bot = true)), endedAt = 50)
        assertEquals(mapOf("a" to "Real"), Leaderboard.latestNames(listOf(botRun), emptyList()).filterKeys { it == "a" || it == "bot1" })
        // A bot-mode Arena record names nobody.
        val botArena = F.arena("mb", F.side("z", name = "Zed"), F.side("y", name = "Why"), ArenaResult.WIN, bots = true).copy(codeHash = null)
        assertEquals(emptyMap(), Leaderboard.latestNames(emptyList(), listOf(botArena)))
        // A human's record against a bot names the human only.
        val humanVsBot = F.arena("mh", F.side("h", name = "Human"), F.side("z", name = "Zed"), ArenaResult.WIN, bots = true)
        assertEquals(mapOf("h" to "Human"), Leaderboard.latestNames(emptyList(), listOf(humanVsBot)))
        // The same id later on a human row: that name is used.
        val early = F.run("r1", listOf(F.row("bot1", name = "Botty", bot = true)), endedAt = 10)
        val later = F.run("r2", listOf(F.row("bot1", name = "Human Now")), endedAt = 20)
        assertEquals("Human Now", Leaderboard.latestNames(listOf(early, later), emptyList())["bot1"])
        // A bot row newer than the human row does not take the name.
        val newerBot = F.run("r3", listOf(F.row("bot1", name = "Botty", bot = true)), endedAt = 30)
        assertEquals("Human Now", Leaderboard.latestNames(listOf(early, later, newerBot), emptyList())["bot1"])
    }

    @Test
    fun arenaMatchHasBotsLooksAtEveryRecordOfTheMatch() {
        val recs = listOf(
            F.arena("m1", F.side("a"), F.side("b"), ArenaResult.WIN),
            F.arena("m1", F.side("b"), F.side("a"), ArenaResult.LOSE, bots = true),
            F.arena("m2", F.side("a"), F.side("c"), ArenaResult.WIN),
        )
        assertTrue(arenaMatchHasBots(recs, "m1"))
        assertEquals(false, arenaMatchHasBots(recs, "m2"))
        assertEquals(false, arenaMatchHasBots(recs, "nope"))
    }
}
