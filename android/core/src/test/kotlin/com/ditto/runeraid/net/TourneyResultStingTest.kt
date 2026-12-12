package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Twin of RRFormat's `SoundRulesTests.tourneyStingOncePerMatch` (same vector). */
class TourneyResultStingTest {
    @Test
    fun tourneyStingOncePerMatch() {
        val s = TourneyResultSting()
        assertEquals("sting.victory", s.next("r1m0", won = true))
        assertNull(s.next("r1m0", won = false), "a booth correction plays nothing")
        assertEquals("sting.defeat", s.next("r1m1", won = false))
    }
}
