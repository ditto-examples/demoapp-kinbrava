package com.ditto.runeraid.stats

import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.Difficulty
import com.ditto.runeraid.rules.RaidRoom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The host's `runs` record, built from a finished [RaidRoom] ([RunRecords.fromRoom]): every seat with its run totals,
 * bots and bot-mode phones as bot rows with no code, a phone that sent no hash as a row without one, and the outcome,
 * score, rooms cleared and difficulty from the room.
 */
class RunRecordFromRoomTest {
    private val b = Balance.default.copy(effects = Balance.default.effects.copy(quickWeight = 0))
    /** Monsters that never hurt anyone, so only the test decides who falls and when. */
    private val harmless = b.copy(monsters = b.monsters.map { it.copy(damage = 0) })
    private fun wire(id: String) = b.card(id).wireId

    private fun seat(playerId: String, heroId: String = "hero-$playerId", bot: Boolean = false, hash: String? = "hash-$playerId") =
        RunSeat(playerId, heroId, "DEV$playerId", "Name $playerId", 3, bot, hash)

    private fun room(vararg players: Pair<String, String>, balance: Balance = harmless): RaidRoom =
        RaidRoom(balance, 1).apply {
            difficulty = Difficulty.HARD
            players.forEach { (id, cls) -> addPlayer(id, cls, 0) }
            startRoom(0)
        }

    private fun record(r: RaidRoom, seats: List<RunSeat>, now: Long = 5_000) = RunRecords.fromRoom(
        r, nowMs = now, runId = "run-1", startedAtMs = 1_700_000_000_000, endedAtMs = 1_700_000_300_000,
        hostCode = "HOST", tableLabel = "Table 4", eventName = "DevCon", seats = seats,
    )

    @Test
    fun aLostRunKeepsEverySeatsRunTotalsAndHashes() {
        val r = room("a" to "warrior", "b" to "mage", "c" to "cleric")
        val hp = r.view(0).monsters[0].hp
        assertTrue(r.cast("a", wire("cleave"), 0, monsterIndex = 0).ok)
        val dealt = hp - r.view(0).monsters[0].hp
        r.knockOutForTest("a", 100); r.knockOutForTest("b", 100); r.knockOutForTest("c", 100)
        var now = 100L
        while (!r.lost && now < 120_000) { now += 500; r.tick(now) }
        assertTrue(r.lost, "everyone down for good: the run is lost")

        val rec = assertNotNull(record(r, listOf(seat("a"), seat("b", hash = null), seat("c", hash = "")), now))
        assertEquals(RunOutcome.LOST, rec.outcome)
        assertEquals("hard", rec.difficulty)
        assertEquals(0, rec.roomsCleared)
        assertEquals(listOf("hero-a", "hero-b", "hero-c"), rec.players.map { it.heroId }, "seat order")
        assertEquals(listOf("warrior", "mage", "cleric"), rec.players.map { it.classId }, "classes from the room")
        assertEquals(dealt, rec.players[0].damage)
        assertEquals("hash-a", rec.players[0].codeHash)
        assertNull(rec.players[1].codeHash, "a phone that sent no hash has no code")
        assertNull(rec.players[2].codeHash, "an empty hash is no hash")
        assertFalse(rec.hasBots)
        assertEquals(listOf("hero-a", "hero-b", "hero-c"), rec.team)
        assertEquals("DevCon", rec.eventName)
        assertEquals("Table 4", rec.tableLabel)
        assertEquals("HOST", rec.hostCode)
    }

    @Test
    fun aWonRunCountsTheBossRoomAndKeepsTheScore() {
        val r = room("a" to "warrior")
        var now = 0L
        while (!r.won && now < 3_600_000) {
            r.clearRoomForTest(now)
            now += 1_000
            r.hostContinue(now)
            now += 50
            r.tick(now)
        }
        assertTrue(r.won)
        val rec = assertNotNull(record(r, listOf(seat("a")), now))
        assertEquals(RunOutcome.WON, rec.outcome)
        assertEquals(r.view(now).roomCount, rec.roomsCleared, "every room, the boss room included")
        assertEquals(r.score, rec.score)
    }

    @Test
    fun botsAndBotModePhonesAreBotRowsWithNoCode() {
        val r = room("p" to "warrior", "bot-1" to "cleric")
        r.end()
        val rec = assertNotNull(record(r, listOf(seat("p"), seat("bot-1", heroId = "bot-HOST-1", bot = true, hash = "should-drop"))))
        assertEquals(RunOutcome.ENDED, rec.outcome, "End raid")
        assertTrue(rec.hasBots)
        val bot = rec.players[1]
        assertTrue(bot.isBot)
        assertNull(bot.codeHash, "bots get no codes")
        assertEquals("bot-HOST-1", bot.heroId)
    }

    @Test
    fun aMissingOrRepeatedHeroIdFallsBackToThePlayerId() {
        val r = room("p1" to "warrior", "p2" to "mage")
        r.end()
        val rec = assertNotNull(record(r, listOf(seat("p1", heroId = ""), seat("p2", heroId = "")), 0))
        assertEquals(listOf("p1", "p2"), rec.players.map { it.heroId }, "an older phone (no hero id): its player id")
        val dup = assertNotNull(record(r, listOf(seat("p1", heroId = "same"), seat("p2", heroId = "same")), 0))
        assertEquals(listOf("same", "p2"), dup.players.map { it.heroId }, "every seat keeps a unique id")
    }

    @Test
    fun aSeatTheRoomDoesNotKnowIsLeftOutAndNoRunMeansNoRecord() {
        val r = room("a" to "warrior")
        r.end()
        val rec = assertNotNull(record(r, listOf(seat("a"), seat("ghost"))))
        assertEquals(listOf("hero-a"), rec.players.map { it.heroId })
        assertNull(record(RaidRoom(harmless, 1).apply { addPlayer("a", "warrior", 0) }, listOf(seat("a"))), "not started")
    }

    @Test
    fun theRecordRoundTripsThroughItsDocument() {
        val r = room("a" to "warrior", "bot-1" to "cleric")
        r.end()
        val rec = assertNotNull(record(r, listOf(seat("a"), seat("bot-1", heroId = "bot-HOST-1", bot = true))))
        assertEquals(rec, RecordDocs.runFromJson(RecordDocs.runToJson(rec)))
    }
}
