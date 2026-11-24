package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The `--es hero` / `--es classId` switch's choice. Swift twin: `HeroSwitchTests` in RRFormat (same vectors). */
class HeroSwitchTest {
    private val heroes = listOf(
        HeroCharacter("a", "HwWar", "warrior", 1),
        HeroCharacter("b", "HwMage", "mage", 2),
        HeroCharacter("c", "Twin", "rogue", 3),
        HeroCharacter("d", "Twin", "cleric", 4),
    )

    @Test fun offWithoutAName() {
        assertNull(HeroSwitch.choose(heroes, null, "mage"))
        assertNull(HeroSwitch.choose(heroes, "", null))
    }

    @Test fun selectsAnExistingHeroByName() {
        assertEquals(HeroSwitch.Choice.Select("a"), HeroSwitch.choose(heroes, "HwWar", null))
        assertEquals(HeroSwitch.Choice.Select("a"), HeroSwitch.choose(heroes, "HwWar", "warrior"))
        assertEquals(HeroSwitch.Choice.Select("c"), HeroSwitch.choose(heroes, "Twin", null)) // the first one
        assertEquals(HeroSwitch.Choice.Select("d"), HeroSwitch.choose(heroes, "Twin", "cleric"))
    }

    @Test fun createsWhenMissing() {
        assertEquals(HeroSwitch.Choice.Create("New", "warrior"), HeroSwitch.choose(heroes, "New", null))
        assertEquals(HeroSwitch.Choice.Create("New", "rogue"), HeroSwitch.choose(heroes, "New", "rogue"))
        assertEquals(HeroSwitch.Choice.Create("New", "warrior"), HeroSwitch.choose(emptyList(), "New", ""))
    }

    /** Another class asked for: the saved hero is left alone and a new one of that class is made. */
    @Test fun anotherClassMakesANewHero() {
        assertEquals(HeroSwitch.Choice.Create("HwWar", "mage"), HeroSwitch.choose(heroes, "HwWar", "mage"))
    }

    /** Switches are never saved: selecting a saved hero doesn't ask to save; a created hero is saved. */
    @Test fun selectingIsForThisLaunchOnly() {
        val made = HeroCharacter("new", "New", "rogue", 5)
        val selected = HeroSwitch.apply(heroes, "HwMage", null) { _, _ -> made }!!
        assertEquals(HeroSwitch.Applied(heroes, "b", save = false), selected)
        val created = HeroSwitch.apply(heroes, "New", "rogue") { n, c -> made.copy(name = n, classId = c) }!!
        assertEquals(HeroSwitch.Applied(heroes + made, "new", save = true), created)
        assertNull(HeroSwitch.apply(heroes, null, null) { _, _ -> made })
    }
}
