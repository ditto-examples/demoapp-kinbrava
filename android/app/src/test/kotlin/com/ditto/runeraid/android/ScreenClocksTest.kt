package com.ditto.runeraid.android

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The other screens' clocks (ScreenClocks.kt): a whole-seconds countdown wakes exactly when its number changes, never
 * earlier and never later, and the lobby's dots wake on their 500 ms grid.
 */
class ScreenClocksTest {
    @Test
    fun wholeSecondsLeftRoundsUpAndStopsAtZero() {
        assertEquals(0, wholeSecondsLeft(-5))
        assertEquals(0, wholeSecondsLeft(0))
        assertEquals(1, wholeSecondsLeft(1))
        assertEquals(1, wholeSecondsLeft(1000))
        assertEquals(2, wholeSecondsLeft(1001))
        assertEquals(15, wholeSecondsLeft(15_000))
    }

    @Test
    fun wholeSecondsLeftMatchesTheBoardsAndTheArenasOwnMaths() {
        val board = com.ditto.runeraid.net.RoomResultsBoard(0, "normal", "W", 5, 0, 0, 0, 0, 0, 0, emptyList(), 0, 2,
            msLeft = 15_000, lastRoom = false, receivedAtMs = 1_000)
        for (now in 1_000L..17_000L step 13) {
            assertEquals(board.secondsLeft(now), wholeSecondsLeft(board.receivedAtMs + board.msLeft - now), "now=$now")
            // ArenaClient.secondsLeft: ceil((matchMs - (now - since)) / 1000.0), at least 0.
            val arena = maxOf(0, kotlin.math.ceil((90_000 - (now - 1_000)) / 1000.0).toInt())
            assertEquals(arena, wholeSecondsLeft(1_000 + 90_000 - now), "now=$now")
        }
    }

    @Test
    fun theWakeLandsExactlyOnTheNextChange() {
        for (left in 1L..12_000L) {
            val wait = msToNextWholeSecond(left)!!
            assertTrue(wait in 1..1000, "left=$left wait=$wait")
            // Unchanged until the wake, changed at it.
            assertEquals(wholeSecondsLeft(left), wholeSecondsLeft(left - wait + 1), "left=$left")
            assertEquals(wholeSecondsLeft(left) - 1, wholeSecondsLeft(left - wait), "left=$left")
        }
        assertEquals(1000, msToNextWholeSecond(3_000))
        assertEquals(500, msToNextWholeSecond(2_500))
        assertEquals(1, msToNextWholeSecond(2_001))
    }

    @Test
    fun aFinishedCountdownNeverWakes() {
        assertNull(msToNextWholeSecond(0))
        assertNull(msToNextWholeSecond(-30))
    }

    @Test
    fun stepsWakeOnTheirGrid() {
        assertEquals(500, msToNextStep(1_000, 500))
        assertEquals(1, msToNextStep(1_499, 500))
        assertEquals(499, msToNextStep(1_501, 500))
        for (now in 0L..3_000L) {
            val wait = msToNextStep(now, 500)
            assertTrue(wait in 1..500)
            assertEquals(now / 500 + 1, (now + wait) / 500, "now=$now")
        }
    }

    @Test
    fun lobbyDotsCountZeroToThree() {
        assertEquals("", waitingDots(0))
        assertEquals(".", waitingDots(500))
        assertEquals("...", waitingDots(1_999))
        assertEquals("", waitingDots(2_000))
    }
}
