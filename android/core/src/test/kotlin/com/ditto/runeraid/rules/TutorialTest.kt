package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertTrue

class TutorialTest {
    @Test fun practiceAndGuideUseTheAndroidCatalog() {
        val balance = Balance.default
        val menu = balance.tutorialPage("")
        assertTrue("Learn 1v1 PvP" in menu && "Practice 1v1 PvP" in menu)
        assertTrue("Choose your class" in balance.tutorialPage("spar"))
        val practice = balance.tutorialPage("spar/cleric/warrior/......")
        assertTrue("Pip / Warrior bot" in practice && "Holy Light" in practice && "Fight!" in practice)
        val duel = balance.tutorialPage("duel")
        assertTrue("Pip / Rogue bot" in duel && "Firebolt" in duel && "Mana" in duel)
        assertTrue("Skeleton Archer" in balance.tutorialPage("start"))
        assertTrue("Shield Bash" in balance.tutorialPage("warrior/arenaDeck"))
        val doubles = balance.tutorialPage("cleric/arena2v2Deck")
        assertTrue("Cost: 4 Holy Light" in doubles)
        assertTrue("Heals you or an ally for 20% HP" in doubles)
    }
}
