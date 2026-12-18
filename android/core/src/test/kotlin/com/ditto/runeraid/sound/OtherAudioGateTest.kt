package com.ditto.runeraid.sound

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OtherAudioGateTest {
    @Test
    fun ownVoicesAreNotOtherAudio() {
        val gate = OtherAudioGate()
        for (t in 0L..3000L step 250L) assertNull(gate.observe(2, 2, t))
    }

    @Test
    fun otherAudioAfterHold() {
        val gate = OtherAudioGate()
        assertNull(gate.observe(3, 2, 0))
        assertNull(gate.observe(3, 2, 999))
        assertEquals(true, gate.observe(3, 2, 1000))
        assertNull(gate.observe(3, 2, 1500))
    }

    @Test
    fun flickerIsIgnored() {
        val gate = OtherAudioGate()
        assertNull(gate.observe(3, 2, 0))
        assertNull(gate.observe(2, 2, 500))
        assertNull(gate.observe(3, 2, 900))
        assertNull(gate.observe(3, 2, 1899))
        assertEquals(true, gate.observe(3, 2, 1900))
    }

    @Test
    fun stopsAfterHold() {
        val gate = OtherAudioGate()
        gate.observe(3, 2, 0)
        assertEquals(true, gate.observe(3, 2, 1000))
        assertNull(gate.observe(2, 2, 2000))
        assertNull(gate.observe(2, 2, 2999))
        assertEquals(false, gate.observe(2, 2, 3000))
    }

    @Test
    fun resetSeedsTheSettledValue() {
        val gate = OtherAudioGate()
        gate.reset(true)
        assertNull(gate.observe(3, 2, 0))
        assertNull(gate.observe(2, 2, 100))
        assertEquals(false, gate.observe(2, 2, 1100))
        gate.reset(false)
        assertNull(gate.observe(2, 2, 5000))
    }
}
