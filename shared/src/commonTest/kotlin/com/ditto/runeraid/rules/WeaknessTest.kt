package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WeaknessTest {
    private val w = Balance.default.weakness // glow 2000, dark 1500
    private val els = listOf(Element.FIRE, Element.ICE)

    private fun at(t: Long, start: Long = 0) = Weakness.at(t, start, els, w)

    @Test
    fun firstElementGlowsThenGoesDark() {
        assertEquals(WeaknessState(Element.FIRE, true, 2000), at(0))
        assertEquals(WeaknessState(Element.FIRE, true, 2000), at(1999))
        assertEquals(WeaknessState(Element.FIRE, false, 3500), at(2000))
        assertEquals(WeaknessState(Element.FIRE, false, 3500), at(3499))
    }

    @Test
    fun secondElementFollowsAndTheCycleRepeats() {
        assertEquals(WeaknessState(Element.ICE, true, 5500), at(3500))
        assertEquals(WeaknessState(Element.ICE, false, 7000), at(5500))
        assertEquals(WeaknessState(Element.FIRE, true, 9000), at(7000))
    }

    @Test
    fun cycleStartOffsetShiftsTheWindows() {
        assertEquals(WeaknessState(Element.FIRE, true, 2500), at(500, start = 500))
        // Before the start time the cycle runs backwards consistently (no negative index).
        assertEquals(WeaknessState(Element.ICE, false, 500), at(0, start = 500))
    }

    @Test
    fun onlyTheGlowingElementIsAWeaknessHit() {
        assertTrue(Weakness.isWeaknessHit(Element.FIRE, 100, 0, els, w))
        assertFalse(Weakness.isWeaknessHit(Element.ICE, 100, 0, els, w))
        assertFalse(Weakness.isWeaknessHit(Element.FIRE, 2500, 0, els, w)) // dark
        assertTrue(Weakness.isWeaknessHit(Element.ICE, 4000, 0, els, w))
        assertFalse(Weakness.isWeaknessHit(Element.PHYSICAL, 100, 0, els, w))
    }
}
