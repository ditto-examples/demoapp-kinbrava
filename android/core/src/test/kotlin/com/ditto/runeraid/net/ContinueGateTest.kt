package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The results screen's CONTINUE: one ContinueRoom per room, none late, none for the boss room, and a rejoin
 * follows what the host says it has. Twin of RRFormat's `ContinueGateTests`.
 */
class ContinueGateTest {
    @Test
    fun aTapSendsTheOpenRoomOnceAndThenWaits() {
        val gate = ContinueGate()
        gate.onResults(roomIndex = 0, lastRoom = false, mineContinued = false)
        assertTrue(gate.canContinue)
        assertEquals(0, gate.trySend())
        assertNull(gate.trySend()) // a double tap sends one ContinueRoom
        assertTrue(gate.waiting)
        assertFalse(gate.canContinue)
        // Someone else's readiness update (ours not counted yet) doesn't bring the button back.
        gate.onResults(roomIndex = 0, lastRoom = false, mineContinued = false)
        assertTrue(gate.waiting)
        assertNull(gate.trySend())
    }

    @Test
    fun nothingToSendWithoutResultsOrAfterTheNextRoomStarted() {
        val gate = ContinueGate()
        assertNull(gate.trySend())
        assertFalse(gate.open)
        gate.onRoomStarted(0)
        gate.onResults(0, lastRoom = false, mineContinued = false)
        gate.onRoomStarted(1) // the host moved on (timeout or host CONTINUE)
        assertFalse(gate.open)
        assertNull(gate.trySend()) // a late tap
    }

    @Test
    fun resultsForARoomAlreadyOverAreIgnored() {
        val gate = ContinueGate()
        gate.onRoomStarted(2)
        assertFalse(gate.onResults(1, lastRoom = false, mineContinued = false))
        assertFalse(gate.open)
        assertTrue(gate.onResults(2, lastRoom = false, mineContinued = false))
        assertEquals(2, gate.openRoom)
    }

    @Test
    fun theBossRoomHasNothingToContinue() {
        val gate = ContinueGate()
        gate.onResults(4, lastRoom = true, mineContinued = false)
        assertTrue(gate.open)
        assertFalse(gate.betweenRooms)
        assertFalse(gate.canContinue)
        assertNull(gate.trySend())
    }

    @Test
    fun aBotTapForAnotherRoomIsDropped() {
        val gate = ContinueGate()
        gate.onResults(1, lastRoom = false, mineContinued = false)
        assertNull(gate.trySend(roomIndex = 0))
        assertEquals(1, gate.trySend(roomIndex = 1))
    }

    @Test
    fun aRejoinFollowsTheHostsReplay() {
        val gate = ContinueGate()
        gate.onResults(0, lastRoom = false, mineContinued = false)
        assertEquals(0, gate.trySend())
        // Reconnected: our ContinueRoom may have been lost with the old streams; the replay says.
        gate.onWelcome()
        gate.onResults(0, lastRoom = false, mineContinued = false)
        assertTrue(gate.canContinue)
        assertEquals(0, gate.trySend())
        gate.onWelcome()
        gate.onResults(0, lastRoom = false, mineContinued = true)
        assertTrue(gate.waiting)
        assertNull(gate.trySend())
    }

    @Test
    fun theHostCountingItAlsoMeansWaiting() {
        val gate = ContinueGate()
        gate.onResults(0, lastRoom = false, mineContinued = true)
        assertTrue(gate.waiting)
        assertNull(gate.trySend())
    }

    @Test
    fun resetForgetsEverything() {
        val gate = ContinueGate()
        gate.onRoomStarted(3)
        gate.onResults(3, lastRoom = false, mineContinued = false)
        gate.reset()
        assertFalse(gate.open)
        assertTrue(gate.onResults(0, lastRoom = false, mineContinued = false)) // a new raid starts at room 0
    }
}
