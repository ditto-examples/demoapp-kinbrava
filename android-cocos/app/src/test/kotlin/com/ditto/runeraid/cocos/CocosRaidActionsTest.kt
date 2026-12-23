package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.*
import com.ditto.runeraid.net.MonsterView
import com.ditto.runeraid.rules.*
import kotlin.test.*

class CocosRaidActionsTest {
    private val balance = Balance.default
    private val hero = HeroView(0, "cleric", 1, 100, 100, 0, false, false, false)
    private val fallen = hero.copy(slot = 1, hp = 0, life = HeroLife.UNCONSCIOUS)
    private val slime = MonsterView(2, 301, 100, null, false, false, false)

    private fun table(card: CardDef, heroes: List<HeroView> = listOf(hero, fallen)) = TableUiState(
        phase = TablePhase.Connected(0), roomIndex = 0,
        raid = RaidView(listOf(slime), heroes, emptyList(), 0, 100, listOf(card.wireId), 0, belt = listOf(601), mySlot = 0),
    )

    @Test fun targetSpecificAndAreaAttacks() {
        val spark = balance.card("firebolt")
        val s = table(spark)
        val key = "card/${spark.wireId}"
        assertEquals(RaidPlay.Cast(spark, monster = 2), resolveRaidPlay(balance, s, key, "monster", 2))
        assertNull(resolveRaidPlay(balance, s, key, "monster", 0))
        assertNull(resolveRaidPlay(balance, s, key, "hero", 0))
        val all = balance.cards.first { it.targetsAll && it.isAttack }
        assertEquals(RaidPlay.Cast(all), resolveRaidPlay(balance, table(all), "card/${all.wireId}", "release", 2))
    }

    @Test fun setupAreaAttackPreservesTheSecondMonsterOnTapAndDrag() {
        for (card in balance.cards.filter { it.primaryOnly && it.targetsAll }) {
            val s = table(card)
            val state = s.copy(raid = s.raid!!.copy(monsters = listOf(slime.copy(index = 0), slime)))
            for (target in listOf("monster", "release")) {
                assertEquals(RaidPlay.Cast(card, monster = 2),
                    resolveRaidPlay(balance, state, "card/${card.wireId}", target, 2))
            }
        }
    }

    @Test fun rechecksHandRoomAndPotionAtRelease() {
        val heal = balance.card("heal")
        val s = table(heal)
        val key = "card/${heal.wireId}"
        assertNull(resolveRaidPlay(balance, s.copy(betweenRooms = true), key, "hero", 0))
        assertNull(resolveRaidPlay(balance, s.copy(raid = s.raid!!.copy(hand = emptyList())), key, "hero", 0))
        assertEquals(RaidPlay.Cast(heal, hero = 1), resolveRaidPlay(balance, s, key, "hero", 1))
        assertEquals(RaidPlay.Cast(heal), resolveRaidPlay(balance, s, key, "monster", 2))
        assertEquals(RaidPlay.Potion(601, 1), resolveRaidPlay(balance, s, "potion/601", "hero", 1))
        assertEquals(RaidPlay.Potion(601, 1), resolveRaidPlay(balance, s, "potion/601/0", "hero", 1))
        val duplicates = s.copy(raid = requireNotNull(s.raid).copy(belt = listOf(601, 601)))
        assertEquals(RaidPlay.Potion(601, 1), resolveRaidPlay(balance, duplicates, "potion/601/1", "hero", 1))
        assertNull(resolveRaidPlay(balance, s, "potion/601/1", "hero", 1))
        assertNull(resolveRaidPlay(balance, s, "potion/602/0", "hero", 1))
        assertNull(resolveRaidPlay(balance, s, "potion/602", "hero", 1))
    }

    @Test fun reviveRequiresAnUnconsciousAlly() {
        val revive = balance.card("revive")
        val s = table(revive)
        val key = "card/${revive.wireId}"
        assertEquals(RaidPlay.Cast(revive, hero = 1), resolveRaidPlay(balance, s, key, "release", 2))
        assertEquals(RaidPlay.Cast(revive, hero = 1), resolveRaidPlay(balance, s, key, "monster", 2))
        assertNull(resolveRaidPlay(balance, s, key, "hero", 0))
        assertEquals(RaidPlay.NoAlly("Revive: nobody is knocked down"),
            resolveRaidPlay(balance, table(revive, listOf(hero)), key, "release", 2))
        assertNull(resolveRaidPlay(balance, table(revive, listOf(hero, fallen.copy(life = HeroLife.DEAD))), key, "hero", 1))
    }
}
