package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ArenaTest {
    private val b = Balance.default
    private fun wire(id: String) = b.card(id).wireId

    @Test
    fun heroesStartWithArenaHpAndFivePower() {
        val w = ArenaHero(b, "warrior", 0).view(0)
        assertEquals(270, w.maxHp)
        assertEquals(w.maxHp, w.hp)
        assertEquals(5_000, w.powerMilli)
        assertEquals(273, ArenaHero(b, "mage", 0).maxHp)
    }

    @Test
    fun weaknessGlowsTwoSecondsOnTwoOff() {
        val warrior = ArenaHero(b, "warrior", 0) // ice, then fire
        assertEquals(Element.ICE to true, warrior.view(0).let { it.weakness to it.glowing })
        assertFalse(warrior.view(2_000).glowing)
        assertEquals(Element.FIRE to true, warrior.view(4_000).let { it.weakness to it.glowing })
        val mage = ArenaHero(b, "mage", 0) // poison, then ice
        assertEquals(Element.POISON to true, mage.view(0).let { it.weakness to it.glowing })
        assertEquals(Element.ICE to true, mage.view(4_000).let { it.weakness to it.glowing })
    }

    @Test
    fun targetAppliesWeaknessAtArrival() {
        val mage = ArenaHero(b, "mage", 0)
        assertEquals(12, mage.receiveHit(wire("cleave"), 1f, 500).damage) // poison glowing: physical is plain
        val weak = mage.receiveHit(wire("frost_lance"), 1f, 4_500) // ice glowing
        assertEquals(36, weak.damage)
        assertTrue(weak.weakness)
        val plain = mage.receiveHit(wire("frost_lance"), 1f, 6_500) // dark
        assertEquals(12, plain.damage)
        assertFalse(plain.weakness)
        assertEquals(mage.maxHp - 60, mage.hp)
    }

    @Test
    fun multiplierScalesDamage() {
        val warrior = ArenaHero(b, "warrior", 0)
        assertEquals(21, warrior.receiveHit(wire("firebolt"), 1.5f, 2_500).damage) // 14 × 1.5, dark
    }

    @Test
    fun attackerPaysAndCyclesTheHand() {
        val b = scriptedHands
        val mage = ArenaHero(b, "mage", 0)
        assertEquals(CastStatus.OK, mage.prepareCast(wire("frost_lance"), 0))
        assertEquals(2_000, mage.view(0).powerMilli)
        assertEquals(CastStatus.NO_POWER, mage.prepareCast(wire("siphon"), 0))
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
    fun aVoidedKnockoutGivesBackTheHpFromBeforeTheBlow() {
        val m = ArenaHero(b, "mage", 0)
        var before = m.hp
        while (!m.knockedOut) { before = m.hp; m.receiveHit(wire("cleave"), 3f, 0) }
        m.voidKnockout()
        assertFalse(m.knockedOut)
        assertEquals(before, m.hp)
        val fresh = ArenaHero(b, "mage", 0)
        fresh.voidKnockout() // standing: nothing to undo
        assertEquals(fresh.maxHp, fresh.hp)
    }

    @Test
    fun aVoidedKnockoutKeepsTheSiphonOfABlowThatLandedMeanwhile() {
        val m = ArenaHero(b, "mage", 0)
        var before = m.hp
        while (!m.knockedOut) { before = m.hp; m.receiveHit(wire("cleave"), 1f, 0) }
        m.recordHit(wire("siphon"), 17, false, 0, 10) // my Siphon landed on them while I was down
        assertEquals(17, m.damageDealt)
        m.voidKnockout()
        assertEquals(minOf(m.maxHp, before + 17), m.hp)
    }

    @Test
    fun aVoidedBlowLeavesTheTotals() {
        val w = ArenaHero(b, "warrior", 0)
        w.recordHit(wire("cleave"), 36, true, 0, 0); w.recordHit(wire("cleave"), 12, false, 0, 0)
        w.voidBlow(36, true)
        assertEquals(12, w.damageDealt)
        assertEquals(0, w.weaknessHits)
    }

    @Test
    fun theTestKnockoutCanBeVoidedLikeAnyOther() {
        val m = ArenaHero(b, "mage", 0)
        m.receiveHit(wire("cleave"), 1f, 0)
        val before = m.hp
        m.testKnockOut(100)
        assertTrue(m.knockedOut)
        m.voidKnockout()
        assertEquals(before, m.hp)
    }

    @Test
    fun recordHitTallies() {
        val w = ArenaHero(b, "warrior", 0)
        w.recordHit(wire("cleave"), 36, true, 0, 0); w.recordHit(wire("cleave"), 12, false, 0, 0)
        assertEquals(48, w.damageDealt)
        assertEquals(1, w.weaknessHits)
    }

    @Test
    fun everyClassHasEightArenaAttacks() {
        for (c in b.classes) assertEquals(8, ArenaHero.deck(b, c.id).count { b.card(it).isAttack }, c.id)
    }

    @Test
    fun arenaDecksMatchTheSpec() {
        assertEquals(listOf("cleave", "shatter_strike", "flame_brand", "shield_bash", "shield_wall", "second_wind"), ArenaHero.deck(b, "warrior").take(6))
        assertEquals(listOf("smite", "radiant_mark", "holy_nova", "judgment", "heal", "divine_shield"), ArenaHero.deck(b, "cleric").take(6))
        assertEquals(listOf("backstab", "poison_dagger", "exploit", "venom_cloud", "shadowstep", "bandage"), ArenaHero.deck(b, "rogue").take(6))
        assertEquals(listOf("firebolt", "frost_lance", "scorch", "siphon", "mana_shield"), ArenaHero.deck(b, "mage").take(5))
        assertTrue("fireball" in b.heroClass("mage").deck) // Raid keeps Fireball
        assertTrue(b.classes.none { "taunt" in ArenaHero.deck(b, it.id) })
    }

    @Test
    fun raidDecksKeepOriginalCards() {
        assertEquals(listOf("cleave", "shatter_strike", "shield_wall", "flame_brand", "guard_ally", "taunt"), b.heroClass("warrior").deck.take(6))
        assertEquals(listOf("firebolt", "frost_lance", "fireball", "blizzard", "arcane_spark", "mana_gift"), b.heroClass("mage").deck.take(6))
        assertEquals(listOf("smite", "heal", "radiant_mark", "divine_shield", "holy_nova", "revive"), b.heroClass("cleric").deck.take(6))
        assertEquals(listOf("backstab", "poison_dagger", "shadowstep", "exploit", "fan_of_knives", "venom_cloud"), b.heroClass("rogue").deck.take(6))
    }

    /** Every class glows at least one element that another class's PvP deck deals, so its weakness can be hit. */
    @Test
    fun everyClassHasAWeaknessAnOpponentCanHit() {
        for (c in b.classes) {
            val dealtByOthers = b.classes.filter { it.id != c.id }
                .flatMap { o -> ArenaHero.deck(b, o.id).map { b.card(it) }.filter { it.isAttack }.mapNotNull { it.element } }.toSet()
            assertTrue(c.arenaWeaknesses.any { it in dealtByOthers }, "${c.id} glows ${c.arenaWeaknesses}, other classes deal $dealtByOthers")
        }
    }

    @Test
    fun newCardsAreArenaOnlyWithTheirNumbers() {
        with(b.card("shield_bash")) { assertEquals(108, wireId); assertEquals(1, cost); assertEquals(8, damage); assertEquals(Element.PHYSICAL, element); assertTrue(arenaOnly) }
        with(b.card("judgment")) { assertEquals(407, wireId); assertEquals(3, cost); assertEquals(14, damage); assertEquals(Element.HOLY, element); assertTrue(arenaOnly) }
        with(b.card("mana_shield")) { assertEquals(208, wireId); assertEquals(3, cost); assertEquals(CardTarget.CASTER, target); assertEquals(4000L, blockMs); assertTrue(arenaOnly) }
        with(b.card("scorch")) { assertEquals(209, wireId); assertEquals(1, cost); assertEquals(8, damage); assertEquals(Element.FIRE, element); assertTrue(arenaOnly) }
        with(b.card("siphon")) { assertEquals(207, wireId); assertEquals(3, cost); assertEquals(17, damage); assertTrue(siphon); assertTrue(arenaOnly) }
        // PvP class numbers tuned with ./gradlew :android:core:simulateArena (docs/arena-sim.md).
        assertEquals(273, b.heroClass("mage").arenaHp); assertEquals(listOf(Element.POISON, Element.ICE), b.heroClass("mage").arenaWeaknesses)
        assertEquals(193, b.heroClass("cleric").arenaHp)
        assertEquals(listOf(Element.POISON, Element.SHADOW, Element.FIRE, Element.NATURE), b.heroClass("cleric").arenaWeaknesses)
        assertEquals(212, b.forTwoVTwo().heroClass("cleric").arenaHp)
        assertEquals(listOf(Element.FIRE, Element.ICE, Element.NATURE), b.heroClass("rogue").arenaWeaknesses)
        assertEquals(listOf(Element.FIRE, Element.POISON, Element.ICE), b.heroClass("ranger").arenaWeaknesses)
    }

    @Test
    fun lobbyJoinsOnlyTheSameRulesVersion() {
        assertTrue(ArenaRules.joinable(b.version, b.version))
        assertTrue(ArenaRules.joinable(5, 5))
        assertFalse(ArenaRules.joinable(4, 5))   // an older build's match
        assertFalse(ArenaRules.joinable(6, 5))   // a newer build's match
        assertFalse(ArenaRules.joinable(null, 5)) // no `rules` field: a build from before the field
    }

    @Test
    fun manaShieldBlocksOneHitLikeShieldWall() {
        val b = scriptedHands
        val mage = ArenaHero(b, "mage", 0)
        // Cycle until Mana Shield is held (power is topped up by waiting between casts).
        var t = 0L
        var guard = 0
        while (wire("mana_shield") !in mage.view(t).hand && guard++ < 20) {
            t += 20_000
            val held = mage.view(t).hand.first { it != wire("mana_shield") }
            assertEquals(CastStatus.OK, mage.prepareCast(held, t))
        }
        t += 20_000
        assertEquals(CastStatus.OK, mage.prepareCast(wire("mana_shield"), t))
        val first = mage.receiveHit(wire("cleave"), 1f, t + 100)
        assertTrue(first.blocked); assertEquals(0, first.damage)
        val second = mage.receiveHit(wire("cleave"), 1f, t + 200)
        assertFalse(second.blocked); assertTrue(second.damage > 0)

        val m2 = ArenaHero(b, "mage", 0)
        var t2 = 0L
        guard = 0
        while (wire("mana_shield") !in m2.view(t2).hand && guard++ < 20) {
            t2 += 20_000
            assertEquals(CastStatus.OK, m2.prepareCast(m2.view(t2).hand.first { it != wire("mana_shield") }, t2))
        }
        t2 += 20_000
        assertEquals(CastStatus.OK, m2.prepareCast(wire("mana_shield"), t2))
        val late = m2.receiveHit(wire("cleave"), 1f, t2 + 4_001)
        assertFalse(late.blocked); assertTrue(late.damage > 0)
    }

    @Test
    fun smallestArenaDeckStillCycles() {
        val mage = ArenaHero(b, "mage", 0)
        var t = 0L
        var shieldHeldAfterFirstCycle = 0
        for (i in 0 until 10 * 5) {
            t += 20_000
            val hand = mage.view(t).hand
            assertEquals(4, hand.size)
            assertEquals(4, hand.toSet().size)
            if (i >= 5 && wire("mana_shield") in hand) shieldHeldAfterFirstCycle++
            assertEquals(CastStatus.OK, mage.prepareCast(hand[i % 4], t))
        }
        assertTrue(shieldHeldAfterFirstCycle > 0)
    }

    @Test
    fun arenaStillResolvesRetiredRaidCards() {
        val hero = ArenaHero(b, "warrior", 0)
        assertTrue(hero.receiveHit(wire("fan_of_knives"), 1f, 100).damage > 0)
        val taunt = hero.receiveHit(106, 1f, 200)
        assertEquals(0, taunt.damage)
    }

    @Test
    fun validateRejectsUnequalArenaAttacks() {
        val invalid = Balance.default.copy(classes = Balance.default.classes.map {
            if (it.id == "warrior") it.copy(arenaDeck = it.arenaDeck - "cleave" + "taunt") else it
        })
        val e = assertFailsWith<IllegalArgumentException> { invalid.validate() }
        assertTrue("arenaDeck" in e.message.orEmpty(), e.message)
    }
}
