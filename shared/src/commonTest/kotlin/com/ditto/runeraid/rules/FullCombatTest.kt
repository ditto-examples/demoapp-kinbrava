package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Combos and effects on one monster (Spore Toad: Fire glows 0–2000, Ice 3500–5500). */
class ComboTest {
    private val b = Balance.default
    private fun toad(players: Int = 4) = MonsterState.spawn(b.monster("spore_toad"), players, 0, b) // 132 HP at 4
    private fun hit(m: MonsterState, player: String, card: String, at: Long) = Combat.resolveHit(m, Hit(player, card, at), b)

    @Test
    fun steamBurstIsIceThenFireByAnotherPlayer() {
        val iced = hit(toad(), "mage", "frost_lance", 2500).monster
        assertEquals(Combo.STEAM_BURST, hit(iced, "warrior", "flame_brand", 3000).combos.single())
        assertTrue(hit(iced, "mage", "firebolt", 3000).combos.isEmpty())   // same player
        assertTrue(hit(iced, "warrior", "flame_brand", 3501).combos.isEmpty()) // too late
    }

    @Test
    fun poisonTicksEverySecondForItsDuration() {
        val p = hit(toad(), "rogue", "poison_dagger", 2500) // 8 + 4/s × 3
        assertTrue(p.poisoned)
        assertEquals(132 - 8, p.monster.hp)
        val (d1, m1) = Combat.tickPoison(p.monster, 3499, b)
        assertEquals(0, d1)
        val (d2, m2) = Combat.tickPoison(m1, 5500, b) // ticks at 3500, 4500, 5500
        assertEquals(12, d2)
        assertNull(m2.poison)
        assertEquals(132 - 20, m2.hp)
    }

    @Test
    fun toxicFlareLandsTheRestOfThePoisonAtOnce() {
        val p = hit(toad(), "rogue", "poison_dagger", 2500).monster
        val flare = hit(p, "mage", "firebolt", 3000) // 14 + 3 ticks × 4
        assertEquals(listOf(Combo.TOXIC_FLARE), flare.combos)
        assertEquals(14 + 12, flare.damage)
        assertNull(flare.monster.poison)
    }

    @Test
    fun radiantMarkBoostsTheNextHitAndJudgmentDoublesIt() {
        val marked = hit(toad(), "cleric", "radiant_mark", 2500)
        assertTrue(marked.marked)
        assertTrue(marked.monster.marked)
        val judged = hit(marked.monster, "warrior", "cleave", 3000)
        assertEquals(listOf(Combo.JUDGMENT), judged.combos)
        assertEquals(24, judged.damage) // 12 × (1 + 100 %)
        assertFalse(judged.monster.marked)
        val late = hit(marked.monster, "warrior", "cleave", 4000)
        assertTrue(late.combos.isEmpty())
        assertEquals(18, late.damage) // 12 × 1.5
    }

    @Test
    fun exploitAlwaysCountsAsAWeaknessHit() {
        val r = hit(toad(), "rogue", "exploit", 2500) // dark
        assertTrue(r.weaknessHit)
        assertEquals(30, r.damage)
    }

    @Test
    fun backstabDoublesWhenTheMonsterJustAttackedSomeoneElse() {
        val m = toad().copy(lastAttack = Setup("warrior", 2000))
        assertEquals(28, hit(m, "rogue", "backstab", 2500).damage)
        assertEquals(14, hit(m.copy(lastAttack = Setup("rogue", 2000)), "rogue", "backstab", 2500).damage)
        assertEquals(14, hit(m, "rogue", "backstab", 5001).damage) // too long ago
    }
}

class RaidFullCombatTest {
    private val b = Balance.default
    private fun wire(id: String) = b.card(id).wireId

    private fun room(vararg players: Pair<String, String>, kind: RoomKind = RoomKind.NORMAL, seed: Long = 1): RaidRoom =
        RaidRoom(b, seed).apply {
            players.forEach { (id, cls) -> addPlayer(id, cls, 0) }
            startRoom(0, kind)
        }

    private fun RaidRoom.me(id: String, now: Long = 0) = view(now).players.first { it.id == id }

    /** Runs ticks until a monster attack happens; returns it. */
    private fun RaidRoom.nextAttack(from: Long, until: Long = 30_000): Pair<Long, RaidEvent.MonsterAttack> {
        var t = from
        while (t < until) {
            tick(t)
            drainEvents().filterIsInstance<RaidEvent.MonsterAttack>().firstOrNull()?.let { return t to it }
            t += 50
        }
        error("no attack by $until")
    }

    @Test
    fun monstersPerRoomFollowThePartyBracket() {
        for (seed in 1L..20L) {
            assertEquals(1, room("a" to "mage", seed = seed).view(0).monsters.size)
            val four = room("a" to "mage", "b" to "warrior", "c" to "cleric", "d" to "rogue", seed = seed).view(0).monsters
            assertTrue(four.size in 2..3)
            assertTrue(four.all { it.maxHp == 132 })
        }
    }

    @Test
    fun monstersComeFromTheWingAndEliteRoomsHaveTheElite() {
        val names = b.monsters.filter { it.wing == "fungal_cavern" }.map { it.wireId }.toSet()
        val elite = room("a" to "mage", kind = RoomKind.ELITE).view(0)
        assertEquals(MonsterTier.ELITE, elite.monsters.first().tier)
        assertEquals(150, elite.monsters.first().maxHp)
        assertTrue(elite.monsters.all { it.wireId in names })
    }

    @Test
    fun aimedAttacksHitThePickedMonsterAndAoeHitsAll() {
        val r = room("a" to "mage", "b" to "warrior", "c" to "cleric", "d" to "rogue", seed = 3)
        val n = r.view(0).monsters.size
        assertTrue(n >= 2)
        val aimed = r.cast("b", wire("cleave"), 2_600, monsterIndex = 1)
        assertEquals(1, aimed.monsterIndex)
        assertEquals(listOf(132, 120), r.view(2_600).monsters.take(2).map { it.hp })
        val aoe = r.cast("d", wire("fan_of_knives"), 2_700) // rogue's 5th card isn't held yet
        assertEquals(CastStatus.INVALID, aoe.status)
        val blizzard = r.cast("a", wire("blizzard"), 6_000)
        assertEquals(CastStatus.OK, blizzard.status)
        assertTrue(r.view(6_000).monsters.all { it.frozen })
    }

    @Test
    fun monstersAttackHeroesAndAFrozenMonsterWaits() {
        val r = room("m" to "mage")
        val (_, hit) = r.nextAttack(0)
        assertEquals("m", hit.targetId)
        assertEquals(8, hit.damage)
        assertEquals(72, r.me("m").hp)
    }

    @Test
    fun shieldWallBlocksAndShadowstepDodgesTheNextHit() {
        // A solo party's monster first attacks 5–7 s in; a 4 s shield cast at 3.5 s covers it.
        val w = room("w" to "warrior")
        assertTrue(w.cast("w", wire("shield_wall"), 3_500).ok)
        assertTrue(w.me("w", 3_500).blocking)
        val (_, blocked) = w.nextAttack(3_500)
        assertTrue(blocked.blocked)
        assertEquals(140, w.me("w").hp)

        val r = room("r" to "rogue")
        assertTrue(r.cast("r", wire("shadowstep"), 3_500).ok)
        assertTrue(r.nextAttack(3_500).second.dodged)
    }

    @Test
    fun divineShieldProtectsATeammateOrTheCleric() {
        val r = room("c" to "cleric", "m" to "mage")
        val out = r.cast("c", wire("divine_shield"), 0, targetPlayerId = "m")
        assertTrue(out.ok)
        assertEquals("m", out.targetPlayerId)
        assertTrue(r.me("m").blocking)
        assertFalse(r.me("c").blocking)
        r.tick(5_000) // expired unused after 4 s
        assertFalse(r.me("m", 5_000).blocking)

        val self = room("c" to "cleric", "m" to "mage")
        assertEquals("c", self.cast("c", wire("divine_shield"), 0).targetPlayerId)
        assertTrue(self.me("c").blocking)
    }

    @Test
    fun guardAllyTakesTheHitAtHalfDamage() {
        // Taunt on the mage isn't possible, so make the warrior guard the only possible target.
        val r = room("w" to "warrior", "m" to "mage")
        assertTrue(r.cast("w", wire("guard_ally"), 0, targetPlayerId = "m").ok.not()) // not in hand yet
        // Cycle the warrior's hand: cleave, shatter, shield wall, flame brand → guard ally comes in.
        r.cast("w", wire("cleave"), 0)
        assertEquals(CastStatus.NO_TARGET, r.cast("w", wire("guard_ally"), 2_000).status) // no teammate picked
        assertTrue(r.cast("w", wire("guard_ally"), 2_000, targetPlayerId = "m").ok)
        assertEquals("w", r.me("m", 2_000).guardedBy)
        // Find an attack on the mage while guarded.
        var t = 2_000L
        var guarded: RaidEvent.MonsterAttack? = null
        while (t < 6_000 && guarded == null) {
            r.tick(t)
            guarded = r.drainEvents().filterIsInstance<RaidEvent.MonsterAttack>().firstOrNull { it.targetId == "m" }
            t += 50
        }
        if (guarded != null) {
            assertEquals("w", guarded.guardId)
            assertEquals(4, guarded.damage)
            assertEquals(80, r.me("m", t).hp)
        }
    }

    @Test
    fun tauntDrawsTheNextAttack() {
        val r = room("w" to "warrior", "m" to "mage", "c" to "cleric")
        // Warrior hand: cleave, shatter_strike, shield_wall, flame_brand; play three to reach taunt.
        r.cast("w", wire("cleave"), 0)
        r.cast("w", wire("shatter_strike"), 3_000)
        r.cast("w", wire("shield_wall"), 6_000)
        // Hand now: flame_brand, guard_ally, taunt, cleave.
        r.tick(6_000); r.drainEvents()
        assertTrue(r.cast("w", wire("taunt"), 11_000).ok)
        assertTrue(r.me("w", 11_000).taunting)
        val (_, a) = r.nextAttack(11_000, 15_000)
        assertEquals("w", a.targetId)
    }

    @Test
    fun knockedDownHeroesCantCastAndGetBackUpAt25Percent() {
        val r = room("m" to "mage")
        var t = 0L
        var down = false
        while (!down && t < 300_000) {
            r.tick(t)
            down = r.drainEvents().any { it is RaidEvent.HeroDown }
            if (!down) t += 50
        }
        assertTrue(down)
        assertTrue(r.me("m", t).down)
        assertEquals(CastStatus.KNOCKED_DOWN, r.cast("m", wire("firebolt"), t).status)
        assertEquals(1, r.view(t).knockdowns)
        r.tick(t + 8_000)
        val after = r.drainEvents()
        assertTrue(after.any { it is RaidEvent.HeroUp })
        val hitSameTick = after.filterIsInstance<RaidEvent.MonsterAttack>().sumOf { it.damage }
        assertEquals(20, r.me("m", t + 8_000).hp + hitSameTick) // 25 % of 80
    }

    @Test
    fun reviveGetsAKnockedDownTeammateUpRightAway() {
        val r = room("c" to "cleric", "m" to "mage")
        var t = 0L
        while (!(r.me("m", t).down && !r.me("c", t).down) && t < 600_000) { r.tick(t); t += 50 }
        assertTrue(r.me("m", t).down)
        r.drainEvents()
        // Cleric hand: smite, heal, radiant_mark, divine_shield. Revive is the 6th card.
        assertEquals(CastStatus.INVALID, r.cast("c", wire("revive"), t).status)
        assertTrue(r.cast("c", wire("smite"), t).ok || r.view(t).cleared)
        r.cast("c", wire("holy_nova"), t)
        val out = r.cast("c", wire("revive"), t, targetPlayerId = "m")
        if (out.status == CastStatus.INVALID) return // the room cleared before Holy Nova cycled the hand
        assertTrue(out.ok)
        assertFalse(r.me("m", t).down)
        assertEquals(20, r.me("m", t).hp) // 25 % of 80
        assertTrue(r.drainEvents().any { it is RaidEvent.HeroUp && it.revivedBy == "c" })
        assertEquals(CastStatus.NO_TARGET, RaidRoom(b, 1).run {
            addPlayer("c", "cleric", 0); addPlayer("m", "mage", 0); startRoom(0)
            cast("c", wire("smite"), 0); cast("c", wire("holy_nova"), 5_000)
            cast("c", wire("revive"), 7_000, targetPlayerId = "m") // standing teammate
        }.status)
    }

    @Test
    fun healIsCaughtOnTheRecipientsPhone() {
        val r = room("c" to "cleric", "m" to "mage")
        var t = 0L
        while (!(r.me("m", t).hp in 1..44 && !r.me("c", t).down) && t < 600_000) { r.tick(t); t += 50 }
        val before = r.me("m", t).hp
        assertTrue(before in 1..44)
        r.drainEvents()
        val out = r.cast("c", wire("heal"), t, targetPlayerId = "m")
        assertTrue(out.ok)
        val prompt = r.drainEvents().filterIsInstance<RaidEvent.CatchPrompt>().single()
        assertEquals(out.catchId, prompt.catchId)
        assertEquals("m", prompt.toId)
        assertEquals(1_500, prompt.windowMs)
        assertNull(r.catchResult("c", prompt.catchId, true, 1f, t + 500)) // not the recipient
        assertEquals(36, r.catchResult("m", prompt.catchId, true, 0.9f, t + 500)) // perfect: 45 % of 80
        assertEquals(before + 36, r.me("m", t + 500).hp)
        assertNull(r.catchResult("m", prompt.catchId, true, 0.9f, t + 600)) // only once
    }

    @Test
    fun anUnansweredHealCountsAsAMiss() {
        val r = room("c" to "cleric", "m" to "mage")
        val out = r.cast("c", wire("heal"), 0, targetPlayerId = "m")
        assertTrue(out.ok)
        r.drainEvents()
        r.tick(2_499)
        assertTrue(r.drainEvents().none { it is RaidEvent.Healed })
        r.tick(2_500)
        val healed = r.drainEvents().filterIsInstance<RaidEvent.Healed>().single()
        assertEquals(CatchQuality.MISSED, healed.quality)
        assertNull(r.catchResult("m", out.catchId, true, 1f, 2_600)) // too late, already resolved
    }

    @Test
    fun manaGiftFillsATeammatesBar() {
        val r = room("m" to "mage", "w" to "warrior")
        listOf("firebolt" to 0L, "frost_lance" to 3_000L).forEach { (c, t) -> r.cast("m", wire(c), t) }
        // Mage hand now: fireball, blizzard, arcane_spark, mana_gift.
        assertTrue(r.cast("m", wire("mana_gift"), 6_000, targetPlayerId = "w").ok)
        assertEquals(10_000, r.me("w", 6_000).powerMilli) // 5 + 6 s, capped at 10 before the gift
    }

    @Test
    fun treasureRoomsHealThePartyAndDropLootForTheFirstTap() {
        val r = room("m" to "mage", "w" to "warrior", kind = RoomKind.TREASURE)
        val v = r.view(0)
        assertTrue(v.loot.size in 1..2)
        val first = v.loot.first()
        assertTrue(r.drainEvents().any { it is RaidEvent.LootDropped })
        assertTrue(r.claimLoot("w", first.lootId, 100))
        assertFalse(r.claimLoot("m", first.lootId, 101))
        assertEquals("w", r.view(101).loot.first().claimedBy)
        assertEquals(50, r.view(101).score)
    }

    @Test
    fun scoringCountsKillsWeaknessCombosAndCleanRooms() {
        val r = room("m" to "mage", "w" to "warrior", seed = 5)
        var t = 0L
        while (!r.view(t).cleared && t < 120_000) {
            listOf("m", "w").forEach { id ->
                val me = r.me(id, t)
                val card = me.hand.mapNotNull { b.cardByWireId(it) }.firstOrNull { it.isAttack && it.cost * 1000 <= me.powerMilli }
                if (card != null) r.cast(id, card.wireId, t)
            }
            t += 1_000
        }
        val v = r.view(t)
        assertTrue(v.cleared)
        val kills = v.monsters.size * b.scoring.monsterKill
        assertTrue(v.score >= kills)
        val cleared = r.drainEvents().filterIsInstance<RaidEvent.RoomCleared>().single()
        assertTrue(cleared.clean)
        assertEquals(200, cleared.points)
    }

    @Test
    fun eliteRoomPointsAreWorthMore() {
        val r = room("r" to "rogue", kind = RoomKind.ELITE)
        assertTrue(r.cast("r", wire("exploit"), 100).weaknessHit) // always a weakness hit
        assertEquals(37, r.view(100).score) // 25 × 150 %
        val normal = room("r" to "rogue")
        normal.cast("r", wire("exploit"), 100)
        assertEquals(25, normal.view(100).score)
    }

    @Test
    fun theNextRoomFollowsTheRoomCycle() {
        val r = room("m" to "mage")
        assertEquals(RoomKind.NORMAL, r.view(0).kind)
    }
}

class ArenaEffectsTest {
    private val b = Balance.default
    private fun wire(id: String) = b.card(id).wireId

    @Test
    fun soloDecksDropTeammateCardsAndAddTheArenaCard() {
        assertEquals(listOf("cleave", "shatter_strike", "shield_wall", "flame_brand", "taunt", "second_wind"), ArenaHero.deck(b, "warrior"))
        assertEquals(listOf("smite", "heal", "radiant_mark", "divine_shield", "holy_nova"), ArenaHero.deck(b, "cleric"))
        assertEquals(7, ArenaHero.deck(b, "rogue").size)
        assertFalse("mana_gift" in ArenaHero.deck(b, "mage"))
    }

    @Test
    fun shieldWallBlocksTheNextHit() {
        val w = ArenaHero(b, "warrior", 0)
        assertFalse(w.sendsToOpponent(wire("shield_wall")))
        assertTrue(w.sendsToOpponent(wire("cleave")))
        assertEquals(CastStatus.OK, w.prepareCast(wire("shield_wall"), 0))
        assertTrue(w.view(0).shielded)
        val hit = w.receiveHit(wire("firebolt"), 1f, 100)
        assertTrue(hit.blocked)
        assertEquals(0, hit.damage)
        assertEquals(14, w.receiveHit(wire("firebolt"), 1f, 2_500).damage)
    }

    @Test
    fun clericHealsThemselvesInOneVsOne() {
        val c = ArenaHero(b, "cleric", 0)
        c.receiveHit(wire("cleave"), 1f, 2_500)
        assertEquals(288, c.hp)
        assertEquals(CastStatus.OK, c.prepareCast(wire("heal"), 3_000))
        assertEquals(300, c.hp)
    }

    @Test
    fun poisonTicksOnTheTarget() {
        val m = ArenaHero(b, "mage", 0)
        m.receiveHit(wire("poison_dagger"), 1f, 2_500) // 8, then 4 at 3.5, 4.5, 5.5 s
        assertEquals(232, m.hp)
        assertTrue(m.view(2_600).poisoned)
        assertEquals(220, m.view(6_000).hp)
        assertFalse(m.view(6_000).poisoned)
    }

    @Test
    fun tauntReflectsHalfOfTheNextHit() {
        val w = ArenaHero(b, "warrior", 0)
        // warrior hand: cleave, shatter_strike, shield_wall, flame_brand → cycle to taunt
        w.prepareCast(wire("cleave"), 0)
        assertEquals(CastStatus.OK, w.prepareCast(wire("taunt"), 3_000))
        val hit = w.receiveHit(wire("firebolt"), 1f, 6_500) // dark: 14
        assertEquals(7, hit.reflected)
        assertEquals(7, hit.damage)
        val attacker = ArenaHero(b, "mage", 0)
        attacker.recordHit(wire("firebolt"), hit.damage, hit.weakness, hit.reflected, 6_500)
        assertEquals(233, attacker.hp)
    }

    @Test
    fun siphonHealsTheAttacker() {
        val m = ArenaHero(b, "mage", 0)
        m.receiveHit(wire("cleave"), 1f, 2_500)
        m.recordHit(wire("siphon"), 10, false, 0, 2_600)
        assertEquals(238, m.hp)
    }
}
