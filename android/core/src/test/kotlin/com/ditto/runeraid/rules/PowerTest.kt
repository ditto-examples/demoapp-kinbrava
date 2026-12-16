package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PowerTest {
    private val p = Balance.default.power // max 10, start 5, +1/s

    @Test
    fun startsAtFiveAndRefillsOnePerSecond() {
        val bar = PowerBar.start(1_000, p)
        assertEquals(5, bar.at(1_000))
        assertEquals(5, bar.at(1_999))
        assertEquals(6, bar.at(2_000))
        assertEquals(8, bar.at(4_500))
    }

    @Test
    fun capsAtMax() {
        assertEquals(10, PowerBar.start(0, p).at(60_000))
    }

    @Test
    fun timeBeforeTheAnchorDoesNotDrain() {
        assertEquals(5, PowerBar.start(1_000, p).at(0))
    }

    @Test
    fun spendingKeepsTheFractionalRefill() {
        val bar = PowerBar.start(0, p)
        val after = bar.spend(3, 1_500)!! // 6.5 − 3 = 3.5
        assertEquals(3_500, after.milliAt(1_500))
        assertEquals(4, after.at(2_000))
    }

    @Test
    fun cannotSpendMoreThanYouHave() {
        val bar = PowerBar.start(0, p)
        assertNull(bar.spend(6, 999))
        assertEquals(0, bar.spend(6, 1_000)!!.at(1_000))
    }

    @Test
    fun gainIsCapped() {
        assertEquals(10, PowerBar.start(0, p).gain(30, 0).at(0))
    }
}
