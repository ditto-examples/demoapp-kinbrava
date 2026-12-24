package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals

class RuneRaidRulesTest {
    @Test
    fun bannerRunsTheRealEngine() {
        // Toad 180 HP × 1.4 (duo) = 252. Frost Lance 12 × 3 (Ice glowing) = 36.
        // Cleave 12 × 50 % (resisted: Physical isn't a weakness) × 2 (Shatter) = 12.
        assertEquals(
            "Rune Raid rules ${RuneRaidRules.VERSION}, balance v18: Spore Toad 252 HP; " +
                "Frost Lance 36 (weakness), Cleave 12 (shatter), 204 HP left",
            RuneRaidRules.banner(),
        )
    }
}
