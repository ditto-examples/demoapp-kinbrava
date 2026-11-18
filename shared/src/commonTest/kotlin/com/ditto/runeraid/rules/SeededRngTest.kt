package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SeededRngTest {
    @Test
    fun matchesTheSplitMix64ReferenceSequence() {
        // Reference values computed independently (Python, 64-bit SplitMix64).
        val zero = SeededRng(0)
        assertEquals(0xE220A8397B1DCDAFuL.toLong(), zero.nextLong())
        assertEquals(0x6E789E6AA1B965F4uL.toLong(), zero.nextLong())
        assertEquals(0x06C45D188009454FuL.toLong(), zero.nextLong())

        val fortyTwo = SeededRng(42)
        assertEquals(listOf(-4767286540954276203L, 2949826092126892291L, 5139283748462763858L), List(3) { fortyTwo.nextLong() })
    }

    @Test
    fun sameSeedSameSequenceDifferentSeedDifferentSequence() {
        val a = SeededRng(1234); val b = SeededRng(1234); val c = SeededRng(1235)
        val sa = List(100) { a.nextInt(1000) }
        assertEquals(sa, List(100) { b.nextInt(1000) })
        assertNotEquals(sa, List(100) { c.nextInt(1000) })
    }

    @Test
    fun nextIntStaysInBoundsAndCoversEveryValue() {
        val rng = SeededRng(7)
        val counts = IntArray(6)
        repeat(60_000) { counts[rng.nextInt(6)]++ }
        // Each face expects 10,000; allow ±5%.
        counts.forEach { assertTrue(it in 9_500..10_500, "counts=${counts.toList()}") }
    }

    @Test
    fun rangeIsInclusiveAtBothEnds() {
        val rng = SeededRng(99)
        val seen = List(2_000) { rng.nextLongInRange(4000, 4002) }.toSet()
        assertEquals(setOf(4000L, 4001L, 4002L), seen)
    }

    @Test
    fun nextDoubleIsInUnitInterval() {
        val rng = SeededRng(5)
        repeat(10_000) { val d = rng.nextDouble(); assertTrue(d >= 0.0 && d < 1.0) }
    }
}
