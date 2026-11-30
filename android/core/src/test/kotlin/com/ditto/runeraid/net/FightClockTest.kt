package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FightClockTest {
    @Test
    fun telegraphSecondsMatchesStringFormat() {
        for (ms in -200..30_000) {
            val expected = String.format(java.util.Locale.US, "%.1fs", ms.coerceAtLeast(0) / 1000.0)
            assertEquals(expected, telegraphSeconds(ms), "ms=$ms")
        }
    }

    @Test
    fun tenthsChangeExactlyWhenTheTextDoes() {
        for (ms in 1..30_000) {
            assertEquals(telegraphSeconds(ms) != telegraphSeconds(ms - 1), countdownTenths(ms) != countdownTenths(ms - 1), "ms=$ms")
        }
    }

    @Test
    fun roomClockTextMatchesStringFormat() {
        for (ms in -1_000..700_000 step 7) {
            val s = (ms.coerceAtLeast(0) + 999) / 1000
            assertEquals("${s / 60}:" + "%02d".format(s % 60), roomClockText(ms), "ms=$ms")
        }
        assertEquals("0:01", roomClockText(1))
        assertEquals("0:00", roomClockText(0))
        assertEquals("1:05", roomClockText(64_001))
        assertEquals("10:00", roomClockText(600_000))
    }

    @Test
    fun warnColourAtTenSecondsMatchesTheMilliseconds() {
        for (ms in 1..20_000) assertEquals(ms <= 10_000, roomClockSeconds(ms) <= 10, "ms=$ms")
    }

    @Test
    fun lastSecondFlashKeepsItsCadence() {
        assertTrue(flashOn(0)); assertTrue(flashOn(82)); assertFalse(flashOn(83)); assertTrue(flashOn(166))
        for (t in 0L..5_000L) {
            assertEquals((t / 83) % 2 == 0L, flashOn(t))
        }
    }
}
