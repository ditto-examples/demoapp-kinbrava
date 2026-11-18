package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals

class ScalingTest {
    private val s = Balance.default.scaling

    @Test
    fun matchesTheDesignTable() {
        // ×1.0, ×1.4, ×1.8, ×2.2 (docs/01-game-design.md)
        assertEquals(listOf(60, 84, 108, 132), (1..4).map { Scaling.monsterHp(60, it, s) })
        assertEquals(listOf(600, 840, 1080, 1320), (1..4).map { Scaling.monsterHp(600, it, s) })
    }

    @Test
    fun roundsHalfUp() {
        assertEquals(11, Scaling.monsterHp(8, 2, s)) // 8 × 1.4 = 11.2
        assertEquals(9, Scaling.monsterHp(5, 3, s))  // 5 × 1.8 = 9.0
        assertEquals(4, Scaling.monsterHp(3, 2, s))  // 3 × 1.4 = 4.2
        assertEquals(15, Scaling.monsterHp(7, 4, s)) // 7 × 2.2 = 15.4
        assertEquals(1, Scaling.monsterHp(1, 1, s))
    }
}
