package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Spore Toad, solo (60 HP), weaknesses Fire then Ice:
 * Fire glows 0–2000, dark to 3500; Ice glows 3500–5500, dark to 7000.
 */
class CombatTest {
    private val b = Balance.default
    private fun toad(players: Int = 1) = MonsterState.spawn(b.monster("spore_toad"), players, 0, b)
    private fun hit(m: MonsterState, player: String, card: String, at: Long) = Combat.resolveHit(m, Hit(player, card, at), b)

    @Test
    fun normalHitDoesCardDamage() {
        val r = hit(toad(), "a", "cleave", 100)
        assertEquals(12, r.damage)
        assertFalse(r.weaknessHit)
        assertEquals(48, r.monster.hp)
    }

    @Test
    fun weaknessHitTriplesDamage() {
        val r = hit(toad(), "a", "firebolt", 100)
        assertEquals(42, r.damage)
        assertTrue(r.weaknessHit)
    }

    @Test
    fun rightElementOutsideTheGlowIsNormal() {
        assertEquals(14, hit(toad(), "a", "firebolt", 2500).damage)
        assertEquals(14, hit(toad(), "a", "firebolt", 4000).damage) // Ice is glowing
    }

    @Test
    fun frostLanceFreezesForTwoSeconds() {
        val r = hit(toad(), "mage", "frost_lance", 2500)
        assertTrue(r.froze)
        assertTrue(r.monster.isFrozen(4499))
        assertFalse(r.monster.isFrozen(4500))
        assertEquals("mage", r.monster.frozenBy)
        assertFalse(Combat.canAttack(r.monster, 3000))
        assertTrue(Combat.canAttack(r.monster, 4500))
    }

    @Test
    fun shatterComboByAnotherPlayerWithinTheWindow() {
        val frozen = hit(toad(), "mage", "frost_lance", 2500).monster
        val r = hit(frozen, "warrior", "cleave", 3500)
        assertEquals(24, r.damage)
        assertEquals(Combo.SHATTER, r.combo)
        assertTrue(r.shattered)
        assertFalse(r.monster.isFrozen(3501))
        assertNull(r.monster.frozenBy)
    }

    @Test
    fun noComboForTheSamePlayer() {
        val frozen = hit(toad(), "mage", "frost_lance", 2500).monster
        val r = hit(frozen, "mage", "arcane_spark", 2600)
        assertEquals(6, r.damage)
        assertNull(r.combo)
        assertTrue(r.monster.isFrozen(2601)) // still frozen
    }

    @Test
    fun noComboAfterTheWindowEvenWhileStillFrozen() {
        val frozen = hit(toad(), "mage", "frost_lance", 2500).monster
        val r = hit(frozen, "warrior", "cleave", 3501)
        assertEquals(12, r.damage)
        assertNull(r.combo)
        assertTrue(r.monster.isFrozen(3502))
    }

    @Test
    fun nonPhysicalHitDoesNotShatter() {
        val frozen = hit(toad(), "mage", "frost_lance", 2500).monster
        val r = hit(frozen, "warrior", "flame_brand", 2700)
        assertEquals(20, r.damage)
        assertFalse(r.shattered)
        assertEquals(listOf(Combo.STEAM_BURST), r.combos) // fire after ice is its own combo
        assertTrue(r.monster.isFrozen(2701))
    }

    @Test
    fun shatterStrikeShattersLateOrSamePlayerButOnlyScoresAsComboByTheRules() {
        val frozen = hit(toad(players = 4), "mage", "frost_lance", 2500).monster
        val late = hit(frozen, "warrior", "shatter_strike", 4000)
        assertEquals(30, late.damage)
        assertTrue(late.shattered)
        assertNull(late.combo)
        assertFalse(late.monster.isFrozen(4001))

        val inWindow = hit(frozen, "warrior", "shatter_strike", 3000)
        assertEquals(Combo.SHATTER, inWindow.combo)
        assertEquals(30, inWindow.damage) // ×2 once, not twice
    }

    @Test
    fun shatterStrikeOnAnUnfrozenTargetIsANormalHit() {
        val r = hit(toad(), "warrior", "shatter_strike", 100)
        assertEquals(15, r.damage)
        assertFalse(r.shattered)
    }

    @Test
    fun weaknessAndShatterMultiply() {
        // A test balance where the toad is weak to Physical, to check the multipliers stack.
        val weakToPhysical = b.copy(wings = b.wings.map { if (it.id == "fungal_cavern") it.copy(weaknesses = listOf(Element.PHYSICAL)) else it })
        val m = MonsterState.spawn(weakToPhysical.monster("spore_toad"), 4, 0, weakToPhysical)
        val frozen = Combat.resolveHit(m, Hit("mage", "frost_lance", 100), weakToPhysical).monster
        val r = Combat.resolveHit(frozen, Hit("warrior", "cleave", 500), weakToPhysical)
        assertEquals(12 * 3 * 2, r.damage)
    }

    @Test
    fun refreezeExtendsAndResetsTheComboSetup() {
        val first = hit(toad(players = 4), "mage", "frost_lance", 2500).monster // until 4500
        val second = hit(first, "mage2", "frost_lance", 3000).monster           // until 5000
        assertEquals(5000, second.frozenUntilMs)
        assertEquals("mage2", second.frozenBy)
        // "mage" can now combo off mage2's freeze.
        assertEquals(Combo.SHATTER, hit(second, "mage", "arcane_spark", 3900).combo)
    }

    @Test
    fun killingBlowClampsHpAndReportsTheKill() {
        val r = hit(toad(), "a", "firebolt", 0) // 42
        val k = hit(r.monster, "a", "flame_brand", 2500) // 20 ≥ 18 left
        assertEquals(0, k.monster.hp)
        assertTrue(k.killed)
        assertFalse(k.froze)
        val after = hit(k.monster, "a", "cleave", 2600)
        assertEquals(0, after.damage)
        assertFalse(after.killed)
    }

    @Test
    fun aKillingFrostLanceDoesNotFreeze() {
        val m = toad().copy(hp = 5)
        val r = hit(m, "mage", "frost_lance", 2500)
        assertTrue(r.killed)
        assertFalse(r.froze)
    }

    @Test
    fun attackDelayComesFromTheBracketAndTheSeed() {
        val bracket = b.scaling.bracket(3)
        val a = SeededRng(3).let { r -> List(50) { Combat.nextAttackDelayMs(bracket, r) } }
        val again = SeededRng(3).let { r -> List(50) { Combat.nextAttackDelayMs(bracket, r) } }
        assertEquals(a, again)
        assertTrue(a.all { it in 4000..6000 })
    }
}
