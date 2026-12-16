package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals

class ScalingTest {
    private val s = Balance.default.scaling

    @Test
    fun matchesTheShippedTable() {
        // ×0.75, ×1.4, ×2.05, ×2.7 (balance.json: 0.1 + 0.65 × players, tuned in the challenge-engine slice 1)
        assertEquals(listOf(45, 84, 123, 162), (1..4).map { Scaling.monsterHp(60, it, s) })
        assertEquals(listOf(450, 840, 1230, 1620), (1..4).map { Scaling.monsterHp(600, it, s) })
    }

    @Test
    fun roundsHalfUp() {
        // The original design formula (0.6 + 0.4 × players), whose products land on .2, .0 and .4.
        val design = ScalingBalance(hpBase = 0.6, hpPerPlayer = 0.4)
        assertEquals(11, Scaling.monsterHp(8, 2, design)) // 8 × 1.4 = 11.2
        assertEquals(9, Scaling.monsterHp(5, 3, design))  // 5 × 1.8 = 9.0
        assertEquals(4, Scaling.monsterHp(3, 2, design))  // 3 × 1.4 = 4.2
        assertEquals(15, Scaling.monsterHp(7, 4, design)) // 7 × 2.2 = 15.4
        assertEquals(1, Scaling.monsterHp(1, 1, design))
        assertEquals(4, Scaling.monsterHp(5, 1, s))        // 5 × 0.75 = 3.75 → 4
        assertEquals(14, Scaling.monsterHp(5, 4, s))       // 5 × 2.7 = 13.5 → 14 (half up)
    }
}
