package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertTrue

class TutorialTest {
    @Test fun practiceAndGuideUseTheAndroidCatalog() {
        val balance = Balance.default
        val menu = balance.tutorialPage("")
        assertTrue("Card combos" in menu)
        val combos = balance.tutorialPage("combo")
        balance.classes.forEach { assertTrue(it.name in combos, it.name) }
        assertTrue("Hunter’s Mark" in combos && "Hunt" in balance.tutorialPage("ranger/deck"))
        assertTrue("Cleave" in balance.tutorialPage("comboHuntTrap"))
        assertTrue("Flame Brand" in balance.tutorialPage("comboSet:kindle"))
        assertTrue("Low Kick" in balance.tutorialPage("comboSet:jab"))
        assertTrue("Eldritch Blast" in balance.tutorialPage("comboHex"))
        assertTrue("Spring Rain" in balance.tutorialPage("comboHeal"))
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
        assertTrue("Heals you or an ally for 15% HP" in doubles)
    }
}
