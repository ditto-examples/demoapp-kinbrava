package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PlayerNamesTest {
    @Test
    fun cleanKeepsLettersDigitsAndSimplePunctuationUpToTwelve() {
        assertEquals("Freya", PlayerNames.clean("Freya"))
        assertEquals("Sir Bones", PlayerNames.clean("  Sir   Bones"))
        assertEquals("O'Neil-2", PlayerNames.clean("O'Neil-2!!"))
        assertEquals("Aaaaaaaaaaaa", PlayerNames.clean("Aaaaaaaaaaaaaaaa"))
        assertEquals("Zoë", PlayerNames.clean("Zoë<script>").take(3))
    }

    @Test
    fun emptyAndBlockedNamesHaveAProblem() {
        assertNotNull(PlayerNames.problem("   "))
        assertNotNull(PlayerNames.problem("Shit Lord"))
        assertNull(PlayerNames.problem("Freya"))
    }
}
