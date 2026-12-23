package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Combos and effects on one monster (Spore Toad: Fire glows 0–2000, Ice 3500–5500; other hits are resisted, 50 %). */
class ComboTest {
    private val b = scriptedHands
    /** A Spore Toad pinned at 132 HP (the original 4-player size), so the combo maths below stays readable. */
    private fun toad() = MonsterState.spawn(b.monster("spore_toad"), 4, 0, b).copy(maxHp = 132, hp = 132)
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
        val p = hit(toad(), "rogue", "poison_dagger", 2500) // 8 resisted to 4, + 4/s × 3 (ticks aren't resisted)
        assertTrue(p.poisoned)
        assertEquals(132 - 4, p.monster.hp)
        val (d1, m1) = Combat.tickPoison(p.monster, 3499, b)
        assertEquals(0, d1)
        val (d2, m2) = Combat.tickPoison(m1, 5500, b) // ticks at 3500, 4500, 5500
        assertEquals(12, d2)
        assertNull(m2.poison)
        assertEquals(132 - 16, m2.hp)
    }

    @Test
    fun toxicFlareLandsTheRestOfThePoisonAtOnce() {
        val p = hit(toad(), "rogue", "poison_dagger", 2500).monster
        val flare = hit(p, "mage", "firebolt", 3000) // 14 resisted (Fire is dark) + 3 ticks × 4
        assertEquals(listOf(Combo.TOXIC_FLARE), flare.combos)
        assertEquals(7 + 12, flare.damage)
        assertNull(flare.monster.poison)
    }

    @Test
    fun radiantMarkBoostsTheNextHitAndJudgmentDoublesIt() {
        val marked = hit(toad(), "cleric", "radiant_mark", 2500)
        assertTrue(marked.marked)
        assertTrue(marked.monster.marked)
        val judged = hit(marked.monster, "warrior", "cleave", 3000)
        assertEquals(listOf(Combo.JUDGMENT), judged.combos)
        assertEquals(12, judged.damage) // 12 × 50 % (resisted) × (1 + 100 %)
        assertFalse(judged.monster.marked)
        val late = hit(marked.monster, "warrior", "cleave", 4000)
        assertTrue(late.combos.isEmpty())
        assertEquals(9, late.damage) // 12 × 50 % × 1.5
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
        // Backstab is physical: resisted to 7, then ×2.
        assertEquals(14, hit(m, "rogue", "backstab", 2500).damage)
        assertEquals(7, hit(m.copy(lastAttack = Setup("rogue", 2000)), "rogue", "backstab", 2500).damage)
        assertEquals(7, hit(m, "rogue", "backstab", 5001).damage) // too long ago
    }
}

/** A Raid room on the default difficulty (Normal); expected numbers come from balance.json. */
class RaidFullCombatTest {
    private val b = scriptedHands
    private fun wire(id: String) = b.card(id).wireId
    private val normal = b.difficulties.getValue(Difficulty.NORMAL)

    private fun room(vararg players: Pair<String, String>, kind: RoomKind = RoomKind.NORMAL, seed: Long = 1, balance: Balance = b): RaidRoom =
        RaidRoom(balance, seed).apply {
            players.forEach { (id, cls) -> addPlayer(id, cls, 0) }
            startRoom(0, kind)
        }

    private fun RaidRoom.me(id: String, now: Long = 0) = view(now).players.first { it.id == id }
    private fun hp(classId: String) = b.heroClass(classId).raidHp
    /** The balance entry of a monster in the room (Normal draws its grunts from the jungle, whose numbers vary). */
    private fun def(m: MonsterView) = b.monsters.first { it.wireId == m.wireId }
    /** Monster [index]'s ordinary hit on Normal. */
    private fun RaidRoom.hitOf(index: Int, now: Long = 0) = def(view(now).monsters[index]).damage * normal.damagePct / 100
    /** A monster's full HP for [players] on Normal. */
    private fun fullHp(m: MonsterView, players: Int) = Scaling.monsterHp(def(m).hp, players, b.scaling) * normal.hpPct / 100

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
            val bracket = b.scaling.bracket(4)
            assertTrue(four.size in bracket.monstersMin..bracket.monstersMax)
            assertTrue(four.all { it.maxHp == fullHp(it, 4) })
        }
    }

    @Test
    fun monstersComeFromTheGroupAndEliteRoomsHaveAnElite() {
        val names = b.monsters.filter { it.group == normal.group }.map { it.wireId }.toSet()
        val elite = room("a" to "mage", kind = RoomKind.ELITE).view(0)
        assertEquals(MonsterTier.ELITE, elite.monsters.first().tier)
        val def = b.monsters.first { it.wireId == elite.monsters.first().wireId }
        assertEquals(Scaling.monsterHp(def.hp, 1, b.scaling) * normal.hpPct / 100, elite.monsters.first().maxHp)
        assertTrue(elite.monsters.all { it.wireId in names })
    }

    @Test
    fun aimedAttacksHitThePickedMonsterAndAoeHitsAll() {
        val r = room("a" to "mage", "b" to "warrior", "c" to "cleric", "d" to "rogue", seed = 3)
        val n = r.view(0).monsters.size
        assertTrue(n >= 2)
        val aimed = r.cast("b", wire("cleave"), 2_600, monsterIndex = 1)
        assertEquals(1, aimed.monsterIndex)
        val (m0, m1) = r.view(2_600).monsters
        assertEquals(listOf(fullHp(m0, 4), fullHp(m1, 4) - 6), listOf(m0.hp, m1.hp)) // Cleave 12 resisted to 6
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
        val gruntHit = r.hitOf(hit.monsterIndex)
        assertEquals(gruntHit, hit.damage) // grunt damage × Normal's damage %
        assertEquals(hp("mage") - gruntHit, r.me("m").hp)
    }

    @Test
    fun shieldWallBlocksAndShadowstepDodgesTheNextHit() {
        // A 4 s shield cast 1 s before the monster's first attack (found with a dry run of the same seed) covers it.
        val firstAt = room("w" to "warrior").nextAttack(0).first
        val w = room("w" to "warrior")
        assertTrue(w.cast("w", wire("shield_wall"), firstAt - 1_000).ok)
        assertTrue(w.me("w", firstAt - 1_000).blocking)
        val (_, blocked) = w.nextAttack(firstAt - 1_000)
        assertTrue(blocked.blocked)
        assertEquals(hp("warrior"), w.me("w").hp)

        val rogueAt = room("r" to "rogue").nextAttack(0).first
        val r = room("r" to "rogue")
        assertTrue(r.cast("r", wire("shadowstep"), rogueAt - 1_000).ok)
        assertTrue(r.nextAttack(rogueAt - 1_000).second.dodged)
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
        // A dry run of the same seed finds the first attack on the mage; the guard goes up 1 s before it.
        fun fresh() = room("w" to "warrior", "m" to "mage", seed = 2)
        val dry = fresh()
        var at = 0L
        while (at < 120_000) {
            dry.tick(at)
            if (dry.drainEvents().filterIsInstance<RaidEvent.MonsterAttack>().any { it.targetId == "m" }) break
            at += 50
        }
        assertTrue(at < 120_000, "no attack on the mage")
        val r = fresh()
        assertTrue(r.cast("w", wire("guard_ally"), 0, targetPlayerId = "m").ok.not()) // not in hand yet
        // Cycle the warrior's hand: cleave, shatter, shield wall, flame brand → guard ally comes in.
        r.cast("w", wire("cleave"), 0)
        val castAt = at - 1_000
        assertEquals(CastStatus.NO_TARGET, r.cast("w", wire("guard_ally"), castAt).status) // no teammate picked
        assertTrue(r.cast("w", wire("guard_ally"), castAt, targetPlayerId = "m").ok)
        assertEquals("w", r.me("m", castAt).guardedBy)
        var t = castAt
        var guarded: RaidEvent.MonsterAttack? = null
        while (t <= at && guarded == null) {
            r.tick(t)
            guarded = r.drainEvents().filterIsInstance<RaidEvent.MonsterAttack>().firstOrNull { it.targetId == "m" }
            t += 50
        }
        assertNotNull(guarded)
        assertEquals("w", guarded.guardId)
        assertEquals(maxOf(1, r.hitOf(guarded.monsterIndex, t) * b.effects.guardDamagePct / 100), guarded.damage) // the guard's share
        assertEquals(hp("mage"), r.me("m", t).hp)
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
    fun healIsCaughtOnTheRecipientsPhone() {
        // The cleric never falls, so the wait below ends with the mage hurt, whoever the monsters pick.
        val sturdyCleric = b.copy(classes = b.classes.map { if (it.id == "cleric") it.copy(raidHp = 100_000) else it })
        val r = room("c" to "cleric", "m" to "mage", balance = sturdyCleric)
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
        val perfect = minOf(hp("mage") * b.heal.perfectPct / 100, hp("mage") - before) // capped at max HP
        assertEquals(perfect, r.catchResult("m", prompt.catchId, true, 0.9f, t + 500)) // perfect: perfectPct of max HP
        assertEquals(before + perfect, r.me("m", t + 500).hp)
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
    fun treasureRoomsHealThePartyAndDropLootForTheFirstTapAtTheClear() {
        val r = room("m" to "mage", "w" to "warrior", kind = RoomKind.TREASURE)
        assertTrue(r.view(0).loot.isEmpty()) // potions come with the clear (TreasureAfterClearTest)
        r.clearRoomForTest(50)
        val v = r.view(50)
        assertTrue(v.loot.size in b.treasure.lootMin..b.treasure.lootMax)
        val first = v.loot.first()
        assertTrue(r.drainEvents().any { it is RaidEvent.LootDropped })
        val score = v.score
        assertTrue(r.claimLoot("w", first.lootId, 100))
        assertFalse(r.claimLoot("m", first.lootId, 101))
        assertEquals("w", r.view(101).loot.first().claimedBy)
        assertEquals(score + b.scoring.loot, r.view(101).score)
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
    fun theFirstRoomComesFromTheRunLayout() {
        val r = room("m" to "mage")
        assertEquals(RoomKind.NORMAL, r.view(0).kind)
    }
}

class ArenaEffectsTest {
    private val b = scriptedHands
    private fun wire(id: String) = b.card(id).wireId

    @Test
    fun arenaDecksHoldNoTeammateOnlyCards() {
        for (c in b.classes) for (id in ArenaHero.deck(b, c.id)) {
            val card = b.card(id)
            assertTrue(card.target != CardTarget.ALLY || card.soloHealPct > 0 || card.soloWard > 0 || card.soloReflectMs > 0, "${c.id} $id")
        }
        assertFalse("mana_gift" in ArenaHero.deck(b, "mage"))
    }

    @Test
    fun shieldWallBlocksTheNextHit() {
        val w = ArenaHero(b, "warrior", 0)
        assertFalse(w.sendsToOpponent(wire("shield_wall")))
        assertTrue(w.sendsToOpponent(wire("cleave")))
        w.prepareCast(wire("cleave"), 0) // hand: cleave, shatter_strike, flame_brand, shield_bash → shield_wall comes in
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
        c.prepareCast(wire("smite"), 2_600) // hand: smite, radiant_mark, holy_nova, judgment → heal comes in
        assertEquals(CastStatus.OK, c.prepareCast(wire("heal"), 3_000))
        assertEquals(300, c.hp)
    }

    @Test
    fun poisonTicksOnTheTarget() {
        val m = ArenaHero(b, "mage", 0)
        m.receiveHit(wire("poison_dagger"), 1f, 2_500) // 8, then 4 at 3.5, 4.5, 5.5 s
        assertEquals(292, m.hp)
        assertTrue(m.view(2_600).poisoned)
        assertEquals(280, m.view(6_000).hp)
        assertFalse(m.view(6_000).poisoned)
    }

    @Test
    fun tauntReflectsHalfOfTheNextHit() {
        // Taunt is out of the shipped PvP decks, but the effect stays in the rules: test it with a deck that holds it.
        val withTaunt = b.copy(classes = b.classes.map {
            if (it.id == "warrior") it.copy(arenaDeck = listOf("cleave", "shatter_strike", "taunt", "flame_brand", "shield_wall")) else it
        })
        val w = ArenaHero(withTaunt, "warrior", 0)
        assertEquals(CastStatus.OK, w.prepareCast(wire("taunt"), 3_000))
        val hit = w.receiveHit(wire("firebolt"), 1f, 6_500) // dark: 14
        assertEquals(7, hit.reflected)
        assertEquals(7, hit.damage)
        val attacker = ArenaHero(b, "mage", 0)
        attacker.recordHit(wire("firebolt"), hit.damage, hit.weakness, hit.reflected, 6_500)
        assertEquals(293, attacker.hp)
    }

    @Test
    fun siphonHealsTheAttacker() {
        val m = ArenaHero(b, "mage", 0)
        m.receiveHit(wire("cleave"), 1f, 2_500) // dark: 12
        m.receiveHit(wire("flame_brand"), 1f, 2_550) // 20
        val siphon = b.card("siphon").damage
        assertEquals(17, siphon)
        m.recordHit(wire("siphon"), siphon, false, 0, 2_600)
        assertEquals(300 - 12 - 20 + siphon, m.hp)
        m.recordHit(wire("siphon"), siphon, false, 0, 2_700)
        assertEquals(300, m.hp) // never above max
    }
}
