package com.ditto.runeraid.stats

import com.ditto.runeraid.rules.ArenaResult
import kotlin.test.Test
import kotlin.test.assertEquals

class BotOnlyRecordsTest {
    private val x = F.side("x")
    private val y = F.side("y")

    private fun rec(match: String, me: ArenaSide, opp: ArenaSide, selfBot: Boolean?, outcome: ArenaResult = ArenaResult.WIN) =
        F.arena(match, me, opp, outcome, bots = selfBot == true).copy(selfBot = selfBot, codeHash = if (selfBot == true) null else "hash-${me.heroId}")

    private fun pair(match: String, sx: Boolean?, sy: Boolean?) = listOf(
        rec(match, x, y, sx),
        rec(match, y, x, sy, ArenaResult.LOSE),
    )

    @Test
    fun aRaidWithOnlyBotsIsFound() {
        val run = F.run("r1", listOf(F.row("a", bot = true), F.row("b", bot = true)), host = "H1")
        val found = botOnlyRecords(listOf(run), emptyList())
        assertEquals(listOf(RunId("H1", "r1")), found.runIds)
        assertEquals(1, found.raidCount)
    }

    @Test
    fun aRaidWithOneHumanIsKept() {
        val run = F.run("r1", listOf(F.row("a", bot = true), F.row("b")))
        assertEquals(BotOnlyRecords(emptyList(), emptyList()), botOnlyRecords(listOf(run), emptyList()))
    }

    @Test
    fun aRaidWithNoPlayersIsKept() {
        val run = F.run("r1", emptyList())
        assertEquals(0, botOnlyRecords(listOf(run), emptyList()).raidCount)
    }

    @Test
    fun anArenaMatchWithBothRecordsFromBotsIsFound() {
        val found = botOnlyRecords(emptyList(), pair("m1", true, true))
        assertEquals(listOf(ArenaResultId("m1", "x"), ArenaResultId("m1", "y")), found.arenaIds)
        assertEquals(1, found.arenaMatchCount)
    }

    @Test
    fun aHumanAgainstABotInTheArenaIsKept() {
        assertEquals(0, botOnlyRecords(emptyList(), pair("m1", true, false)).arenaIds.size)
        assertEquals(0, botOnlyRecords(emptyList(), pair("m1", false, true)).arenaIds.size)
    }

    @Test
    fun anArenaMatchWithOnlyOneRecordSyncedIsKept() {
        assertEquals(0, botOnlyRecords(emptyList(), pair("m1", true, true).take(1)).arenaIds.size)
    }

    @Test
    fun aLegacyPairWithoutSelfBotIsKept() {
        val legacy = pair("m1", null, null).map { it.copy(hasBots = true, codeHash = null) }
        assertEquals(0, botOnlyRecords(emptyList(), legacy).arenaIds.size)
    }

    @Test
    fun aPairWithOneBotAndOneUnknownSideIsKept() {
        assertEquals(0, botOnlyRecords(emptyList(), pair("m1", true, null)).arenaIds.size)
    }

    @Test
    fun twoRecordsOfTheSameHeroAreNotAPair() {
        val dup = listOf(rec("m1", x, y, true), rec("m1", x, y, true))
        assertEquals(0, botOnlyRecords(emptyList(), dup).arenaIds.size)
    }

    @Test
    fun nothingToRemoveGivesEmptyListsAndZeroCounts() {
        val none = botOnlyRecords(emptyList(), emptyList())
        assertEquals(emptyList(), none.runIds)
        assertEquals(emptyList(), none.arenaIds)
        assertEquals(0, none.raidCount)
        assertEquals(0, none.arenaMatchCount)
    }

    @Test
    fun theOrderOfTheInputDoesNotChangeTheResult() {
        val runs = listOf(
            F.run("r2", listOf(F.row("a", bot = true)), host = "H2"),
            F.run("r1", listOf(F.row("a", bot = true)), host = "H1"),
        )
        val arena = pair("m2", true, true) + pair("m1", true, true)
        val one = botOnlyRecords(runs, arena)
        val two = botOnlyRecords(runs.reversed(), arena.reversed())
        assertEquals(one, two)
        assertEquals(listOf(RunId("H1", "r1"), RunId("H2", "r2")), one.runIds)
        assertEquals(listOf("m1", "m1", "m2", "m2"), one.arenaIds.map { it.matchId })
    }

    private val z = F.side("z")

    @Test
    fun opponentsThatDoNotPointAtEachOtherAreKept() {
        val recs = listOf(rec("m1", x, y, true), rec("m1", y, z, true))
        assertEquals(0, botOnlyRecords(emptyList(), recs).arenaIds.size)
    }

    @Test
    fun threeRecordsUnderOneMatchAreKept() {
        val recs = pair("m1", true, true) + rec("m1", z, x, true)
        assertEquals(0, botOnlyRecords(emptyList(), recs).arenaIds.size)
    }

    @Test
    fun emptyIdsAreKept() {
        val bots = listOf(F.row("a", bot = true))
        val runs = listOf(F.run("r1", bots, host = ""), F.run("", bots, host = "H"))
        assertEquals(0, botOnlyRecords(runs, emptyList()).raidCount)
        assertEquals(0, botOnlyRecords(emptyList(), pair("", true, true)).arenaIds.size)
        val noHero = listOf(rec("m1", F.side(""), y, true), rec("m1", y, F.side(""), true))
        assertEquals(0, botOnlyRecords(emptyList(), noHero).arenaIds.size)
    }

    @Test
    fun aPrizeCodeMeansAPersonInARaid() {
        val coded = F.row("a", bot = true, codeHash = "hash-a")
        assertEquals(0, botOnlyRecords(listOf(F.run("r1", listOf(coded, F.row("b", bot = true)))), emptyList()).raidCount)
    }

    @Test
    fun aPrizeCodeMeansAPersonInTheArena() {
        val recs = pair("m1", true, true)
        assertEquals(0, botOnlyRecords(emptyList(), listOf(recs[0].copy(codeHash = "h"), recs[1])).arenaIds.size)
        assertEquals(0, botOnlyRecords(emptyList(), listOf(recs[0], recs[1].copy(codeHash = "h"))).arenaIds.size)
    }

    @Test
    fun twoRunsWithTheSameIdAreFoundOnlyIfBothAreBotOnly() {
        val bot = F.run("r1", listOf(F.row("a", bot = true)), host = "H")
        val person = F.run("r1", listOf(F.row("b")), host = "H")
        assertEquals(0, botOnlyRecords(listOf(bot, person), emptyList()).raidCount)
        assertEquals(0, botOnlyRecords(listOf(person, bot), emptyList()).raidCount)
        assertEquals(listOf(RunId("H", "r1")), botOnlyRecords(listOf(bot, bot), emptyList()).runIds)
    }

    @Test
    fun aRealisticMixGivesExactlyTheBotOnlyIds() {
        val runs = listOf(
            F.run("b1", listOf(F.row("a", bot = true)), host = "H"),
            F.run("p1", listOf(F.row("a", bot = true), F.row("b")), host = "H"),
            F.run("b2", listOf(F.row("a", bot = true), F.row("b", bot = true)), host = "H"),
        )
        val arena = pair("bot1", true, true) + pair("human", true, false) + pair("legacy", null, null) + pair("bot2", true, true)
        val found = botOnlyRecords(runs, arena)
        assertEquals(listOf(RunId("H", "b1"), RunId("H", "b2")), found.runIds)
        assertEquals(2, found.raidCount)
        assertEquals(2, found.arenaMatchCount)
        assertEquals(4, found.arenaIds.size)
        assertEquals(listOf("bot1", "bot1", "bot2", "bot2"), found.arenaIds.map { it.matchId })
    }

    private fun noCode(sx: Boolean?, sy: Boolean?) = pair("m1", sx, sy).map { it.copy(codeHash = null) }

    @Test
    fun aRaidWithABotAndAPersonWithoutACodeIsKept() {
        val run = F.run("r1", listOf(F.row("a", bot = true), F.row("b", codeHash = null)))
        assertEquals(0, botOnlyRecords(listOf(run), emptyList()).raidCount)
    }

    @Test
    fun aCodelessPersonAgainstABotInTheArenaIsKept() {
        assertEquals(0, botOnlyRecords(emptyList(), noCode(true, false)).arenaIds.size)
        assertEquals(0, botOnlyRecords(emptyList(), noCode(false, true)).arenaIds.size)
    }

    @Test
    fun aCodelessBotAndAnUnknownSideInTheArenaIsKept() {
        assertEquals(0, botOnlyRecords(emptyList(), noCode(true, null)).arenaIds.size)
        assertEquals(0, botOnlyRecords(emptyList(), noCode(null, true)).arenaIds.size)
    }

    @Test
    fun mirroredOpponentsThatDoNotPointAtEachOtherAreKept() {
        val recs = listOf(rec("m1", y, z, true), rec("m1", x, y, true))
        assertEquals(0, botOnlyRecords(emptyList(), recs).arenaIds.size)
    }
}
