package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Heal can target yourself (user decision 2026-11-21): Heal is `allyOrSelf`. On yourself it lands at once (you can't
 * catch your own throw) for the card's `soloHealPct` of max HP, the same as the 1v1 solo heal; on a teammate it is
 * still caught. Guard Ally, Mana Gift and Revive stay teammate-only. A self-heal is healing, never a save.
 */
class HealSelfTest {
    private val b = Balance.default
    /** Monsters that never hurt anyone, so only the test decides who is hurt. */
    private val harmless = b.copy(monsters = b.monsters.map { it.copy(damage = 0) })
    private fun wire(id: String) = b.card(id).wireId

    private fun room(vararg players: Pair<String, String>): RaidRoom =
        RaidRoom(harmless, 1).apply {
            players.forEach { (id, cls) -> addPlayer(id, cls, 0) }
            startRoom(0)
        }

    private fun RaidRoom.me(id: String, now: Long = 0) = view(now).players.first { it.id == id }

    @Test
    fun healIsAllyOrSelfAndOnlyHealChanged() {
        assertEquals(CardTarget.ALLY_OR_SELF, b.card("heal").target)
        assertTrue(b.card("heal").soloHealPct > 0)
        listOf("guard_ally", "mana_gift", "revive").forEach { assertEquals(CardTarget.ALLY, b.card(it).target, it) }
    }

    @Test
    fun healWithNoTeammatePickedHealsTheCasterAtOnceBySoloHealPct() {
        val r = room("c" to "cleric", "m" to "mage")
        val max = r.me("c").maxHp
        r.setHeroHpForTest("c", 10)
        r.drainEvents()
        val out = r.cast("c", wire("heal"), 0)
        assertEquals(CastStatus.OK, out.status)
        assertEquals("c", out.targetPlayerId)
        assertEquals(0, out.catchId) // no catch: it lands at once
        val events = r.drainEvents()
        assertTrue(events.none { it is RaidEvent.CatchPrompt })
        val healed = events.filterIsInstance<RaidEvent.Healed>().single()
        val amount = max * b.card("heal").soloHealPct / 100
        assertEquals(RaidEvent.Healed("c", "c", amount, null), healed)
        assertEquals(10 + amount, r.me("c").hp)
    }

    @Test
    fun healPickingYourselfIsTheSameSelfHeal() {
        val r = room("c" to "cleric", "m" to "mage")
        val max = r.me("c").maxHp
        r.setHeroHpForTest("c", 10)
        val out = r.cast("c", wire("heal"), 0, targetPlayerId = "c")
        assertEquals(CastStatus.OK, out.status)
        assertEquals(0, out.catchId)
        assertEquals(10 + max * b.card("heal").soloHealPct / 100, r.me("c").hp)
    }

    @Test
    fun aSoloClericCanHealThemselves() {
        val r = room("c" to "cleric")
        r.setHeroHpForTest("c", 10)
        assertEquals(CastStatus.OK, r.cast("c", wire("heal"), 0).status)
        assertTrue(r.me("c").hp > 10)
    }

    @Test
    fun healOnATeammateIsStillCaught() {
        val r = room("c" to "cleric", "m" to "mage")
        r.drainEvents()
        val out = r.cast("c", wire("heal"), 0, targetPlayerId = "m")
        assertEquals(CastStatus.OK, out.status)
        assertTrue(out.catchId != 0)
        val prompt = r.drainEvents().filterIsInstance<RaidEvent.CatchPrompt>().single()
        assertEquals("m", prompt.toId)
    }

    @Test
    fun guardAllyManaGiftAndReviveStillRefuseYourself() {
        val w = room("w" to "warrior", "m" to "mage")
        // One play brings Guard Ally into the warrior's hand (FullCombatTest).
        assertTrue(w.cast("w", wire("cleave"), 0).ok)
        assertTrue(wire("guard_ally") in w.me("w").hand)
        assertEquals(CastStatus.NO_TARGET, w.cast("w", wire("guard_ally"), 0).status)
        assertEquals(CastStatus.NO_TARGET, w.cast("w", wire("guard_ally"), 0, targetPlayerId = "w").status)

        val m = room("m" to "mage", "w" to "warrior")
        listOf("firebolt" to 0L, "frost_lance" to 3_000L).forEach { (c, t) -> m.cast("m", wire(c), t) }
        assertTrue(wire("mana_gift") in m.me("m", 6_000).hand)
        assertEquals(CastStatus.NO_TARGET, m.cast("m", wire("mana_gift"), 6_000).status)
        assertEquals(CastStatus.NO_TARGET, m.cast("m", wire("mana_gift"), 6_000, targetPlayerId = "m").status)

        // Cleric deck: smite, heal, radiant_mark, divine_shield, holy_nova, revive. Two plays draw Revive.
        val c = room("c" to "cleric", "m" to "mage")
        c.cast("c", wire("smite"), 0)
        c.cast("c", wire("radiant_mark"), 2_500)
        assertTrue(wire("revive") in c.me("c", 2_500).hand)
        assertEquals(CastStatus.NO_TARGET, c.cast("c", wire("revive"), 2_500).status)
        assertEquals(CastStatus.NO_TARGET, c.cast("c", wire("revive"), 2_500, targetPlayerId = "c").status)
    }

    @Test
    fun aSelfHealCountsAsHealingNeverASave() {
        val r = room("c" to "cleric", "m" to "mage")
        r.setHeroHpForTest("c", 10)
        assertTrue(r.cast("c", wire("heal"), 0).ok)
        val restored = r.me("c").hp - 10
        r.clearRoomForTest(1_000)
        val res = assertNotNull(r.results(1_000))
        val mine = res.heroes.first { it.id == "c" }
        assertEquals(restored, mine.room.healing)
        assertEquals(0, mine.room.saves)
    }

    @Test
    fun aCaughtHealThatMayGoOnYouNeedsASoloAmount() {
        val bad = b.copy(cards = b.cards.map { if (it.id == "heal") it.copy(soloHealPct = 0) else it })
        assertFailsWith<IllegalArgumentException> { bad.validate() }
    }
}
