package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Stars on the top of each results column and "#1 DAMAGE" ranks. Twin of RRFormat's `ResultsRankingTests`. */
class ResultsRankingTest {
    @Test
    fun theTopValueIsStarredTiesToo() {
        assertEquals(listOf(false, true, false), ResultsRanking.stars(listOf(120, 340, 90)))
        assertEquals(listOf(true, false, true), ResultsRanking.stars(listOf(5, 2, 5)))
    }

    @Test
    fun aColumnOfZerosHasNoStar() {
        assertEquals(listOf(false, false), ResultsRanking.stars(listOf(0, 0)))
        assertEquals(emptyList(), ResultsRanking.stars(emptyList()))
    }

    @Test
    fun ranksCountTheValuesAbove() {
        val damage = listOf(120, 340, 90, 340)
        assertEquals(1, ResultsRanking.rank(damage, 1))
        assertEquals(1, ResultsRanking.rank(damage, 3))
        assertEquals(3, ResultsRanking.rank(damage, 0))
        assertEquals(4, ResultsRanking.rank(damage, 2))
    }

    @Test
    fun nothingDoneHasNoRank() {
        assertNull(ResultsRanking.rank(listOf(0, 10), 0))
        assertNull(ResultsRanking.rank(listOf(10), 3))
    }
}

/** The "+N" on the power bar when the next room starts, as the bar shows whole points. Twin of RRFormat's `PowerRefillTests`. */
class PowerRefillTest {
    @Test
    fun theFinishersHeldPowerGivesTheRealGain() {
        // 9 power, a 3-cost finisher: the host holds 6; the next room starts at 10.
        assertEquals(4, PowerRefill.amount(heldTenths = 60, maxPower = 10, betweenRoomPower = 6))
    }

    @Test
    fun countsWholePointsLikeTheBar() {
        // The bar shows 4 (4.5 floored) and then 10 (10.5 capped at 10).
        assertEquals(6, PowerRefill.amount(heldTenths = 45, maxPower = 10, betweenRoomPower = 6))
        assertEquals(6, PowerRefill.amount(heldTenths = 0, maxPower = 10, betweenRoomPower = 6))
        assertEquals(1, PowerRefill.amount(heldTenths = 95, maxPower = 10, betweenRoomPower = 6))
    }

    @Test
    fun fullPowerGainsNothing() {
        assertEquals(0, PowerRefill.amount(heldTenths = 100, maxPower = 10, betweenRoomPower = 6))
    }
}

/** The phone's rank line: only real ranks; nothing done, no line. */
class RankLineTest {
    @Test
    fun onlyRealRanksShow() {
        assertEquals("#1 DAMAGE · #2 HEALING",
            ResultsRanking.rankLine(listOf(300, 100), listOf(5, 20), listOf(0, 1), 0))
        assertEquals("#1 SAVES", ResultsRanking.rankLine(listOf(0, 100), listOf(0, 0), listOf(1, 0), 0))
    }

    @Test
    fun nothingDoneHasNoLine() {
        assertNull(ResultsRanking.rankLine(listOf(0, 100), listOf(0, 9), listOf(0, 0), 0))
    }
}
