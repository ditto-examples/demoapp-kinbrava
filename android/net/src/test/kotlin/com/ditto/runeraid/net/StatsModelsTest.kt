package com.ditto.runeraid.net

import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.stats.ArenaRecord
import com.ditto.runeraid.stats.ArenaSide
import com.ditto.runeraid.stats.LocalClaim
import com.ditto.runeraid.stats.RunOutcome
import com.ditto.runeraid.stats.RunPlayerRow
import com.ditto.runeraid.stats.RunRecord
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The phone's stats screens glue: which codes are shown, MY CODES order and lines, the leaderboard filter. */
class StatsModelsTest {
    private fun row(hero: String, hash: String?, bot: Boolean = false, damage: Int = 100) =
        RunPlayerRow(hero, "D-$hero", hero.uppercase(), "mage", 1, bot, damage, 10, 1, hash)

    private fun run(id: String, players: List<RunPlayerRow>, event: String? = "LabTest2", at: Long = 1_000) =
        RunRecord.create(id, at - 100, at, "HOST", "Table 1", event, "normal", RunOutcome.WON, 1234, 4, players)

    private val data = StatsRecords(
        runs = listOf(
            run("r1", listOf(row("a", "h-a"), row("b", "h-b"))),
            run("r2", listOf(row("a", "h-a2"), row("bot", null, bot = true)), at = 2_000),
            run("r3", listOf(row("c", "h-c", damage = 999)), event = "Other", at = 3_000),
        ),
        arena = listOf(ArenaRecord("m1", 4_000, "LabTest2", ArenaSide("a", "D-a", "A", "mage", 1), ArenaSide("c", "D-c", "C", "warrior", 2),
            ArenaResult.WIN, 50, 300, false, "h-m1")),
    )

    private fun claim(code: String, recordId: String, kind: String = "run") =
        LocalClaim(code = code, kind = kind, recordId = recordId, characterName = "A", score = 1234, tableLabel = "Table 1", atMs = 10)

    @Test
    fun aCodeIsShownOnlyOnceARecordHoldsItsHash() {
        assertTrue(StatsModels.codeRow(claim("X", "r1"), "h-a", data).showCode)
        assertFalse(StatsModels.codeRow(claim("X", "r1"), null, data).showCode) // still hashing
        assertFalse(StatsModels.codeRow(claim("X", "r9"), "h-zz", data).showCode) // the host never saved it
        val withBot = StatsModels.codeRow(claim("Y", "r2"), "h-a2", data)
        assertTrue(withBot.showCode)
        assertFalse(withBot.status.ranked)
    }

    @Test
    fun myCodesAreNewestFirstWithTheirLines() {
        val hashes = mapOf("X" to "h-a", "M" to "h-m1")
        val rows = StatsModels.myCodes(listOf(claim("X", "r1"), claim("M", "m1", kind = "arena").copy(opponentName = "C", damage = 300, score = null)),
            { hashes[it] }, data)
        assertEquals(listOf("M", "X"), rows.map { it.claim.code })
        assertEquals("A vs C · 300 damage", StatsModels.codeLine(rows[0]))
        assertEquals("A · Normal · score 1,234 · Table 1", StatsModels.codeLine(rows[1]))
        assertEquals(4_000L, rows[0].playedAtMs)
    }

    @Test
    fun theLeaderboardFollowsTheEventFilterAndHidesBots() {
        val event = StatsModels.boards(data, "labtest2", allTime = false)
        assertEquals(listOf("A", "B"), event.damage.map { it.name })
        assertTrue(event.damage.none { it.heroId == "bot" })
        val all = StatsModels.boards(data, "labtest2", allTime = true)
        assertEquals("C", all.damage.first().name)
        assertEquals(1, all.arena.size)
    }

    @Test
    fun hashesAreWorkedOutOnceAndInvalidCodesHaveNone() = runBlocking {
        val code = "RR-7KQ4-2M9X-PA7"
        assertEquals("043bbb05e5b249499cfb0c28e0a9e35ce0b34daec8756630f10159ffa7f5409c", ClaimHashes.hash(code))
        assertEquals(ClaimHashes.get(code), ClaimHashes.hash(code))
        assertNull(ClaimHashes.hash("not a code"))
    }

    @Test
    fun wordsAndTimes() {
        assertEquals("VICTORY", StatsModels.outcomeText("won"))
        assertEquals("LOSS", StatsModels.outcomeText("lose"))
        assertEquals("Mira · Bran", StatsModels.team(listOf("Mira", "Bran")))
        assertTrue(StatsModels.whenText(0).matches(Regex("[A-Z][a-z]{2} \\d{1,2} \\d{2}:\\d{2}")))
    }
}
