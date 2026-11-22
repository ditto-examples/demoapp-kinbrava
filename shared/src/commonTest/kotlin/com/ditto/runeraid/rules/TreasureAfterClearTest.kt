package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Treasure after the fight (docs/superpowers/specs/2026-11-21-messages-treasure-names-design.md, Decided 2): a
 * Treasure room is an ordinary fight, and its potions (`treasure.lootMin..lootMax`) and party heal
 * (`treasure.partyHealPct`) arrive with its clear. They can be taken on the results screen; the next room clears them.
 */
class TreasureAfterClearTest {
    private val b = Balance.default
    /** Monsters that never hurt anyone, so only the test decides who falls and when. */
    private val harmless = b.copy(monsters = b.monsters.map { it.copy(damage = 0) })

    private fun room(vararg players: Pair<String, String>, balance: Balance = harmless, kind: RoomKind? = RoomKind.TREASURE): RaidRoom =
        RaidRoom(balance, 1).apply {
            difficulty = Difficulty.NORMAL
            players.forEach { (id, cls) -> addPlayer(id, cls, 0) }
            startRoom(0, kind)
        }

    private fun RaidRoom.me(id: String, now: Long = 0) = view(now).players.first { it.id == id }

    /** Everyone continues: the next room starts on the next tick. */
    private fun RaidRoom.next(nowMs: Long) {
        assertTrue(hostContinue(nowMs))
        assertTrue(tick(nowMs))
    }

    @Test
    fun aTreasureRoomStartsWithNoLootAndNoHeal() {
        val r = room("w" to "warrior", "m" to "mage", kind = RoomKind.NORMAL)
        r.setHeroHpForTest("w", 10)
        r.knockOutForTest("m", 10)
        r.clearRoomForTest(20)
        r.drainEvents()
        r.next(30)
        assertEquals(RoomKind.TREASURE, r.view(30).kind)
        val events = r.drainEvents()
        assertTrue(events.none { it is RaidEvent.LootDropped }, "$events")
        assertTrue(events.none { it is RaidEvent.Healed || it is RaidEvent.HeroUp }, "$events")
        assertTrue(r.view(30).loot.isEmpty())
        assertEquals(10, r.me("w", 30).hp)
        assertEquals(HeroLife.UNCONSCIOUS, r.me("m", 30).life)
    }

    @Test
    fun theClearDropsThePotionsAndHealsTheLivingParty() {
        val r = room("w" to "warrior", "m" to "mage", "c" to "cleric")
        assertTrue(r.view(0).loot.isEmpty(), "no potions during the fight")
        val wMax = r.me("w").maxHp
        val mMax = r.me("m").maxHp
        val cMax = r.me("c").maxHp
        r.setHeroHpForTest("w", 10)
        r.knockOutForTest("m", 10)
        r.setHeroHpForTest("c", cMax - 1)
        r.drainEvents()
        r.clearRoomForTest(20)
        val events = r.drainEvents()
        val drops = events.filterIsInstance<RaidEvent.LootDropped>()
        assertTrue(drops.size in b.treasure.lootMin..b.treasure.lootMax, "${drops.size} drops")
        assertEquals(drops.map { it.lootId }, r.view(20).loot.map { it.lootId })
        assertTrue(r.view(20).loot.all { it.claimedBy == null })
        // Every living hero is healed the rules' amount (pctOf: at least 1 HP), standing, down or nearly full.
        val pct = b.treasure.partyHealPct
        assertEquals(minOf(wMax, 10 + r.pctOf(wMax, pct)), r.me("w", 20).hp)
        assertEquals(HeroLife.UP, r.me("m", 20).life)
        assertEquals(r.pctOf(mMax, pct), r.me("m", 20).hp)
        assertEquals(cMax, r.me("c", 20).hp, "no overheal")
        val healed = events.filterIsInstance<RaidEvent.Healed>().associate { it.toId to it.amount }
        assertEquals(mapOf("w" to minOf(wMax - 10, r.pctOf(wMax, pct)), "m" to r.pctOf(mMax, pct), "c" to 1), healed)
        assertTrue(events.any { it is RaidEvent.RoomCleared })
        assertTrue(r.results(20) != null, "the results are up")
    }

    @Test
    fun theDeadGetNoTreasureHeal() {
        val r = room("w" to "warrior", "m" to "mage")
        r.knockOutForTest("m", 0)
        val now = b.raid.reviveWindowMs.getValue(Difficulty.NORMAL)
        r.tick(now)
        assertEquals(HeroLife.DEAD, r.me("m", now).life)
        r.drainEvents()
        r.clearRoomForTest(now + 10)
        assertEquals(HeroLife.DEAD, r.me("m", now + 10).life)
        assertTrue(r.drainEvents().filterIsInstance<RaidEvent.Healed>().none { it.toId == "m" })
    }

    @Test
    fun potionsAreTakenOnTheResultsScreenFirstTapWins() {
        val slots = b.raid.beltSlots
        val bal = harmless.copy(loot = listOf(b.lootItem("health_potion")), treasure = b.treasure.copy(lootMin = slots + 2, lootMax = slots + 2))
        val r = room("w" to "warrior", "m" to "mage", balance = bal)
        r.clearRoomForTest(10)
        val scoreAtClear = r.view(10).score
        val drops = r.view(10).loot
        r.drainEvents()
        assertTrue(r.claimLoot("w", drops[0].lootId, 100))
        assertFalse(r.claimLoot("m", drops[0].lootId, 101), "taken: first tap wins")
        assertEquals("w", r.view(101).loot.first().claimedBy)
        assertEquals(scoreAtClear + b.scoring.loot, r.view(101).score)
        assertTrue(r.drainEvents().any { it is RaidEvent.LootClaimed && it.lootId == drops[0].lootId && it.playerId == "w" })
        for (i in 1 until slots) assertTrue(r.claimLoot("w", drops[i].lootId, 110L + i))
        assertFalse(r.claimLoot("w", drops[slots].lootId, 200), "belt full")
        assertEquals(slots, r.me("w", 200).belt.size)
        // Unconscious heroes can't grab.
        r.knockOutForTest("m", 300)
        assertFalse(r.claimLoot("m", drops[slots].lootId, 310))
        assertTrue(r.view(310).loot[slots].claimedBy == null)
    }

    /** A potion's points (+50) show on the Treasure room's own results, not in the next room's. */
    @Test
    fun potionPointsCountOnTheTreasureResults() {
        val r = room("w" to "warrior", "m" to "mage")
        r.clearRoomForTest(10)
        val atClear = r.results(10)!!
        val drops = r.view(10).loot
        r.drainEvents()
        assertTrue(r.claimLoot("w", drops[0].lootId, 20))
        val after = r.results(20)!!
        assertEquals(atClear.roomPoints + b.scoring.loot, after.roomPoints)
        assertEquals(atClear.score + b.scoring.loot, after.score)
        assertEquals(r.view(20).score, after.score)
        assertTrue(r.drainEvents().any { it is RaidEvent.ResultsUpdated && it.roomIndex == atClear.roomIndex }, "phones get the new board")
        // The next room's count starts after the potions: clearing it at once scores only that room's points.
        r.next(30)
        val before = r.view(30).score
        r.clearRoomForTest(40)
        assertEquals(r.view(40).score - before, r.results(40)!!.roomPoints)
    }

    @Test
    fun untakenPotionsAreGoneWhenTheNextRoomStarts() {
        val r = room("w" to "warrior", "m" to "mage")
        r.clearRoomForTest(10)
        val drops = r.view(10).loot
        assertTrue(drops.isNotEmpty())
        assertTrue(r.claimLoot("w", drops[0].lootId, 20))
        r.next(30)
        assertTrue(r.view(30).loot.isEmpty())
        assertFalse(r.claimLoot("m", drops[1].lootId, 40), "gone with the results")
        // The potion taken stays in the belt.
        assertEquals(1, r.me("w", 40).belt.size)
    }

    @Test
    fun normalEliteAndBossClearsDropNothing() {
        for (kind in listOf(RoomKind.NORMAL, RoomKind.ELITE, RoomKind.BOSS)) {
            val r = room("w" to "warrior", "m" to "mage", kind = kind)
            r.setHeroHpForTest("w", 10)
            r.setHeroHpForTest("m", 12)
            r.drainEvents()
            r.clearRoomForTest(10)
            val events = r.drainEvents()
            assertTrue(events.none { it is RaidEvent.LootDropped }, "$kind: $events")
            // No party heal for anyone (every living hero, not just one).
            assertTrue(events.none { it is RaidEvent.Healed || it is RaidEvent.HeroUp }, "$kind healed: $events")
            assertTrue(r.view(10).loot.isEmpty(), "$kind")
            assertEquals(10, r.me("w", 10).hp, "$kind")
            assertEquals(12, r.me("m", 10).hp, "$kind")
        }
    }
}
