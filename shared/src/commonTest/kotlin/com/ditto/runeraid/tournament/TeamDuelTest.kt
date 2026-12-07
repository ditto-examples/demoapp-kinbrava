package com.ditto.runeraid.tournament

import kotlin.test.Test
import kotlin.test.assertEquals

/** The 2v2 duel screen's words (phase 7, Task 6): the screen-reader action per card and hero, and the guard's chip. */
class TeamDuelTest {
    @Test fun castOnNamesTheCardAndTheHero() {
        assertEquals("Cast Heal on Mara", TeamDuel.castOn("Heal", "Mara"))
        assertEquals("Cast Firebolt on Vex", TeamDuel.castOn("Firebolt", "Vex"))
    }

    @Test fun theGuardChipIsOneWord() {
        assertEquals("GUARDED", TeamDuel.text.guarded)
    }
}
