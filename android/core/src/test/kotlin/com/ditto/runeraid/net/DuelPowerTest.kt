package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Task 6b round 2: a tournament duel's gauge between the host's States ([DuelPower]): the State's power plus the refill since
 * it arrived, never above the max. Swift twin: RRFormatTests `DuelPowerTests`, the same vectors.
 */
class DuelPowerTest {
    /** stateMilli, stateAtMs, nowMs, refillPerSecond, maxPower → milli. */
    private val vectors = listOf(
        listOf(3_000, 10_000, 10_000, 1, 10, 3_000),   // at the State: its own number
        listOf(3_000, 10_000, 10_050, 1, 10, 3_050),   // 50 ms later: +0.05 point at 1 a second
        listOf(3_000, 10_000, 10_100, 1, 10, 3_100),
        listOf(3_000, 10_000, 11_500, 1, 10, 4_500),
        listOf(3_000, 10_000, 9_900, 1, 10, 3_000),    // a clock before the State: no refill, never less
        listOf(9_950, 10_000, 10_100, 1, 10, 10_000),  // capped at the max
        listOf(10_000, 10_000, 15_000, 1, 10, 10_000), // full stays full
        listOf(0, 10_000, 10_250, 2, 10, 500),         // the room's own rate
        listOf(4_000, 10_000, 20_000, 0, 10, 4_000),   // no refill
        listOf(12_000, 10_000, 10_000, 1, 10, 10_000), // never more than the max, even from the State
        listOf(2_500, 10_000, 13_000, 1, 6, 5_500),    // another max
    )

    @Test fun refillsFromTheStateUpToTheMax() {
        for (v in vectors) {
            assertEquals(v[5], DuelPower.milliAt(v[0], v[1].toLong(), v[2].toLong(), v[3], v[4]), "vector $v")
        }
    }
}
