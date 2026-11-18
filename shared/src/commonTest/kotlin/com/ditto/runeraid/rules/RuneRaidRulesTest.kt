package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals

class RuneRaidRulesTest {
    @Test
    fun bannerRunsTheRealEngine() {
        // Toad 60 HP × 1.4 (duo) = 84. Frost Lance 12 × 3 (Ice glowing) = 36. Cleave 12 × 2 (Shatter) = 24.
        assertEquals(
            "Rune Raid rules ${RuneRaidRules.VERSION}, balance v2: Spore Toad 84 HP; " +
                "Frost Lance 36 (weakness), Cleave 24 (shatter), 24 HP left",
            RuneRaidRules.banner(),
        )
    }
}
