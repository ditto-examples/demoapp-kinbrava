package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals

class RuneRaidRulesTest {
    @Test
    fun weaknessHitTriplesDamage() {
        assertEquals(36, RuneRaidRules.damage(base = 12, weaknessHit = true))
    }

    @Test
    fun normalHitKeepsBaseDamage() {
        assertEquals(12, RuneRaidRules.damage(base = 12, weaknessHit = false))
    }
}
