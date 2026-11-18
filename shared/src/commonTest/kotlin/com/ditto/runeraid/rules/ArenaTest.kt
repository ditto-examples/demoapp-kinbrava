package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ArenaTest {
    private val b = Balance.default
    private fun wire(id: String) = b.card(id).wireId

    @Test
    fun heroesStartWithArenaHpAndFivePower() {
        val w = ArenaHero(b, "warrior", 0).view(0)
        assertEquals(420, w.maxHp)
        assertEquals(420, w.hp)
        assertEquals(5_000, w.powerMilli)
        assertEquals(240, ArenaHero(b, "mage", 0).maxHp)
    }

    @Test
    fun weaknessGlowsTwoSecondsOnTwoOff() {
        val mage = ArenaHero(b, "mage", 0) // physical, then fire
        assertEquals(Element.PHYSICAL to true, mage.view(0).let { it.weakness to it.glowing })
        assertFalse(mage.view(2_000).glowing)
        assertEquals(Element.FIRE to true, mage.view(4_000).let { it.weakness to it.glowing })
    }

    @Test
    fun targetAppliesWeaknessAtArrival() {
        val mage = ArenaHero(b, "mage", 0)
        val weak = mage.receiveHit(wire("cleave"), 1f, 500) // physical glowing
        assertEquals(36, weak.damage)
        assertTrue(weak.weakness)
        val plain = mage.receiveHit(wire("cleave"), 1f, 2_500) // dark
        assertEquals(12, plain.damage)
        assertFalse(plain.weakness)
        assertEquals(240 - 48, mage.hp)
    }

    @Test
    fun multiplierScalesDamage() {
        val warrior = ArenaHero(b, "warrior", 0)
        assertEquals(21, warrior.receiveHit(wire("firebolt"), 1.5f, 2_500).damage) // 14 × 1.5, dark
    }

    @Test
    fun attackerPaysAndCyclesTheHand() {
        val mage = ArenaHero(b, "mage", 0)
        assertEquals(CastStatus.OK, mage.prepareCast(wire("frost_lance"), 0))
        assertEquals(2_000, mage.view(0).powerMilli)
        assertEquals(CastStatus.NO_POWER, mage.prepareCast(wire("fireball"), 0))
        assertEquals(CastStatus.INVALID, mage.prepareCast(wire("cleave"), 0))
    }

    @Test
    fun knockOutStopsEverything() {
        val mage = ArenaHero(b, "mage", 0)
        var now = 500L
        while (!mage.knockedOut) { mage.receiveHit(wire("flame_brand"), 3f, now); now += 4_000 }
        assertEquals(0, mage.hp)
        assertEquals(0, mage.receiveHit(wire("cleave"), 1f, now).damage)
        assertEquals(CastStatus.INVALID, mage.prepareCast(wire("firebolt"), now + 60_000))
        assertFalse(mage.view(now).glowing)
    }

    @Test
    fun resultsAndPairRule() {
        assertEquals(ArenaResult.WIN, ArenaRules.result(100, false, 0, true))
        assertEquals(ArenaResult.LOSE, ArenaRules.result(0, true, 900, false))
        assertEquals(ArenaResult.WIN, ArenaRules.result(600, false, 500, false))
        assertEquals(ArenaResult.DRAW, ArenaRules.result(500, false, 500, false))
        assertTrue(ArenaRules.iConnect("pkA", "pkB"))
        assertFalse(ArenaRules.iConnect("pkB", "pkA"))
    }

    @Test
    fun recordHitTallies() {
        val w = ArenaHero(b, "warrior", 0)
        w.recordHit(wire("cleave"), 36, true, 0, 0); w.recordHit(wire("cleave"), 12, false, 0, 0)
        assertEquals(48, w.damageDealt)
        assertEquals(1, w.weaknessHits)
    }
}
