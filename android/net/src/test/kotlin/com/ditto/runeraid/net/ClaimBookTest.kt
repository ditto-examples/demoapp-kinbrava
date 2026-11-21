package com.ditto.runeraid.net

import com.ditto.runeraid.stats.ClaimCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The phone's own claim codes (kept on the phone; only hashes travel): a fresh code for every run, never reused; kept
 * across a restart mid-run; saved with the player's row when the run starts (so a player who leaves early still has
 * it), finished with that run's results; bot runs use up their code without saving it; one fresh code per Arena match;
 * CLEAR PLAYERS removes them. Twin of RRFormat's `ClaimBookTests`.
 */
class ClaimBookTest {
    private class MemoryStore : KeyValueStore {
        val map = mutableMapOf<String, String?>()
        override fun getString(key: String) = map[key]
        override fun putString(key: String, value: String?) { map[key] = value }
        override fun remove(keys: Collection<String>) { keys.forEach { map.remove(it) } }
    }

    private fun start(book: ClaimBook, run: String = "run-1", keep: Boolean = true) =
        book.startRun(run, keep, "HOST", "hero-1", "Mira", "mage", 3, "DevCon", "Table 4", 1_000)

    private fun finish(book: ClaimBook, run: String = "run-1", outcome: String = "won") =
        book.finishRun(run, outcome, 4_200, 900, 15, 1)

    @Test
    fun theNextRunsCodeIsMadeOnceAndSurvivesARestart() {
        val disk = MemoryStore()
        val code = ClaimBook(disk).nextCode
        assertTrue(ClaimCode.isValid(code))
        assertEquals(code, ClaimBook(disk).nextCode, "a restarted phone keeps its code (and the host keeps its hash)")
        assertTrue(ClaimBook(disk).entries.isEmpty(), "nothing saved until a run starts")
        start(ClaimBook(disk))
        assertEquals(code, ClaimBook(disk).nextCode, "restarted mid-run: still the run's code")
    }

    @Test
    fun aRunSavesTheCodeAtTheStartAndTheResultAtTheEnd() {
        val disk = MemoryStore()
        val book = ClaimBook(disk)
        val code = book.nextCode
        val started = assertNotNull(start(book))
        assertEquals(code, started.code)
        assertEquals("run-1", started.recordId)
        assertNull(started.outcome, "left early: the code is there without a result")
        assertEquals(listOf(code), ClaimCodeHistory.codes(disk))
        start(book) // a reconnect replays the start: still one entry
        assertEquals(1, book.entries.size)

        val done = finish(book)
        assertEquals("won", done?.outcome)
        assertEquals(900, done?.damage)
        assertEquals(1, book.entries.size)
        assertNotEquals(code, book.nextCode, "the next run gets a fresh code")
        assertNull(finish(book, outcome = "lost"), "results twice: nothing more to finish")
    }

    @Test
    fun anotherRunsResultsNeverTouchThisRunsEntry() {
        val book = ClaimBook(MemoryStore())
        val code = start(book, "run-0")!!.code
        assertNull(finish(book, "run-X"), "a different host's results")
        assertNull(book.entries.single().outcome)
        assertEquals(code, book.nextCode)
    }

    @Test
    fun aCodeFromARunLeftEarlyIsNeverUsedForTheNextRun() {
        val book = ClaimBook(MemoryStore())
        val left = start(book, "run-1")!!.code // the phone left run-1 before its results
        assertEquals(left, start(book, "run-1")!!.code, "back in the same run: the same code")
        val next = start(book, "run-2")!!
        assertNotEquals(left, next.code, "a new run never reuses the old run's code")
        assertEquals(next.code, book.nextCode)
        assertEquals(listOf("run-1", "run-2"), book.entries.map { it.recordId })
    }

    @Test
    fun leavingMidRunMovesToAFreshCode() {
        val book = ClaimBook(MemoryStore())
        val code = start(book)!!.code
        book.leftRun()
        assertNotEquals(code, book.nextCode, "the next table's Hello carries a fresh code")
        val again = book.nextCode
        book.leftRun() // leaving a lobby: nothing to move on from
        assertEquals(again, book.nextCode)
    }

    @Test
    fun aBotRunUsesUpItsCodeWithoutSavingIt() {
        val book = ClaimBook(MemoryStore())
        val code = book.nextCode
        assertNull(start(book, "run-1", keep = false), "bots get no code")
        assertTrue(book.entries.isEmpty())
        // Bot mode off before the boss: the code was the bot run's; it must not come back for the next run.
        assertNull(finish(book))
        assertNotEquals(code, book.nextCode)
        val bot2 = book.nextCode
        start(book, "run-2", keep = false)
        assertNotEquals(bot2, start(book, "run-3")!!.code, "a run left as a bot: the next run still gets a fresh code")
    }

    @Test
    fun resultsForARunThisPhoneNeverSawStartDoNotRotate() {
        val book = ClaimBook(MemoryStore())
        val code = book.nextCode
        assertNull(finish(book, outcome = "ended"))
        assertEquals(code, book.nextCode)
    }

    @Test
    fun eachArenaMatchGetsItsOwnCodeAndTheRaidCodeStays() {
        val book = ClaimBook(MemoryStore())
        val raid = book.nextCode
        val a = book.addArena("m1", "hero-1", "Mira", "mage", 3, null, "win", 40, 120, "Bran", 2_000)
        val b = book.addArena("m2", "hero-1", "Mira", "mage", 3, null, "lose", 0, 60, "Bran", 3_000)
        assertNotEquals(a.code, b.code)
        assertEquals("arena", a.kind)
        assertEquals(raid, book.nextCode)
        assertEquals(listOf(a.code, b.code), book.entries.map { it.code })
    }

    @Test
    fun clearPlayersRemovesTheCodesAndTheNextCode() {
        val disk = MemoryStore()
        val book = ClaimBook(disk)
        val code = book.nextCode
        start(book)
        PlayerReset.clearSaved(disk)
        assertTrue(ClaimCodeHistory.codes(disk).isEmpty())
        assertNull(disk.getString(ClaimBook.NEXT_RUN_KEY))
        assertNotEquals(code, ClaimBook(disk).nextCode, "the next person gets a new code")
    }

    @Test
    fun anEarlyBuildsPlainListStillReads() {
        val disk = MemoryStore()
        disk.putString(ClaimCodeHistory.KEY, "RR-7KQ4-2M\nRR-AAAA-BB")
        assertEquals(listOf("RR-7KQ4-2M", "RR-AAAA-BB"), ClaimCodeHistory.codes(disk))
        assertTrue(ClaimCodeHistory.entries(disk).isEmpty())
    }
}
