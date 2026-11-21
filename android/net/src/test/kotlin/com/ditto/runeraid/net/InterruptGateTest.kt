package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A double tap on INTERRUPT must send one Cast, and the button stays off until the host settles it. */
class InterruptGateTest {
    @Test
    fun aSecondTapWhileTheFirstIsInFlightSendsNothing() {
        val gate = InterruptGate()
        assertTrue(gate.trySend(castId = 7, nowMs = 0))
        assertFalse(gate.trySend(castId = 8, nowMs = 10))
        assertTrue(gate.pending)
    }

    @Test
    fun staysPendingAfterAnOkUntilAStateShowsItSpent() {
        val gate = InterruptGate()
        gate.trySend(7, nowMs = 0)
        gate.onCastResult(castId = 7, ok = true)
        // A State sent before the host spent it still says ready: the button must stay off.
        gate.onState(interruptReady = true, nowMs = 100)
        assertTrue(gate.pending)
        assertFalse(gate.trySend(8, nowMs = 150))
        gate.onState(interruptReady = false, nowMs = 200)
        assertFalse(gate.pending)
    }

    @Test
    fun aRefusedInterruptFreesTheButton() {
        val gate = InterruptGate()
        gate.trySend(7, nowMs = 0)
        gate.onCastResult(castId = 8, ok = false) // someone else's cast: ignored
        assertTrue(gate.pending)
        gate.onCastResult(castId = 7, ok = false) // nothing to stop: the Interrupt is still unused
        assertFalse(gate.pending)
        assertTrue(gate.trySend(9, nowMs = 60))
        assertEquals(9, gate.pendingCastId)
    }

    @Test
    fun aLostCastTimesOutSoTheButtonComesBack() {
        val gate = InterruptGate()
        gate.trySend(7, nowMs = 1_000)
        // No CastResult, and States still say ready (the host never got it): locked only for a moment.
        gate.onState(interruptReady = true, nowMs = 1_000 + InterruptGate.TIMEOUT_MS - 1)
        assertTrue(gate.pending)
        gate.onState(interruptReady = true, nowMs = 1_000 + InterruptGate.TIMEOUT_MS)
        assertFalse(gate.pending)
        assertTrue(gate.trySend(8, nowMs = 1_000 + InterruptGate.TIMEOUT_MS + 10))
    }

    @Test
    fun aTapAfterTheTimeoutMaySendEvenWithoutAState() {
        val gate = InterruptGate()
        gate.trySend(7, nowMs = 0)
        assertFalse(gate.trySend(8, nowMs = InterruptGate.TIMEOUT_MS - 1))
        assertTrue(gate.trySend(9, nowMs = InterruptGate.TIMEOUT_MS))
        assertEquals(9, gate.pendingCastId)
    }

    @Test
    fun resetClearsIt() {
        val gate = InterruptGate()
        gate.trySend(7, nowMs = 0)
        gate.reset()
        assertFalse(gate.pending)
    }
}
