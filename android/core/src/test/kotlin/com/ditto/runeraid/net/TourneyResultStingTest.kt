package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Twin of RRFormat's `SoundRulesTests.tourneyStingOncePerMatch` (same vector). */
class TourneyResultStingTest {
    @Test
    fun tourneyStingOncePerMatch() {
        val s = TourneyResultSting()
        assertEquals("sting.victory", s.next("t1", "r1m0", won = true))
        assertNull(s.next("t1", "r1m0", won = false), "a booth correction plays nothing")
        assertEquals("sting.defeat", s.next("t1", "r1m1", won = false))
    }

    /** Every bracket names its matches r1m0, r1m1…: a second tournament the same day still plays its stings. */
    @Test
    fun tourneyStingInTheNextTournament() {
        val s = TourneyResultSting()
        assertEquals("sting.victory", s.next("t1", "r1m0", won = true))
        assertEquals("sting.defeat", s.next("t2", "r1m0", won = false))
    }
}
