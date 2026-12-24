package com.ditto.runeraid.bot

import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.rules.HeroLife
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class BotBrainTest {
    private val b = Balance.default
    private fun wire(cardId: String) = b.card(cardId).wireId
    private val healthPotion = b.lootItem("health_potion").wireId

    private fun monster(i: Int, glow: Element? = null, frozen: Boolean = false, poisoned: Boolean = false,
                        marked: Boolean = false, hpPct: Int = 100, ability: String? = null, abilityMsLeft: Long = 2500,
                        abilityTarget: Int? = null, abilityDamage: Int = 0) =
        BotMonster(i, alive = hpPct > 0, hpPct = hpPct, glow = glow, frozen = frozen, poisoned = poisoned, marked = marked,
            abilityWireId = ability?.let { id -> b.abilities.first { it.id == id }.wireId },
            abilityMsLeft = if (ability != null) abilityMsLeft else 0, abilityTarget = if (ability != null) abilityTarget else null,
            abilityDamage = if (ability != null) abilityDamage else 0)

    private fun hero(slot: Int, hp: Int = 100, maxHp: Int = 100, life: HeroLife = HeroLife.UP, away: Boolean = false,
                     shielded: Boolean = false, guarded: Boolean = false) =
        BotHero(slot, hp, maxHp, life, away, shielded = shielded, guarded = guarded)

    private fun view(
        hand: List<String>,
        power: Int = 10,
        monsters: List<BotMonster> = listOf(monster(0)),
        heroes: List<BotHero> = listOf(hero(0), hero(1)),
        belt: List<Int> = emptyList(),
        loot: List<Int> = emptyList(),
        catchId: Int? = null,
        mySlot: Int = 0,
        interruptReady: Boolean = true,
        lethal: Boolean = false,
    ) = BotView(
        nowMs = 10_000, mySlot = mySlot, monsters = monsters, heroes = heroes, hand = hand.map(::wire),
        powerMilli = power * 1000, belt = belt, loot = loot, catchId = catchId, catchDeadlineMs = if (catchId != null) 11_500 else 0,
        interruptReady = interruptReady, lethalSignatures = lethal,
    )

    /** A brain that never makes mistakes, so the priority tests are exact. */
    private fun brain(skill: BotSkill = BotSkill.GOOD, classId: String = "cleric", seed: Long = 1) =
        BotBrain(b, skill, classId, seed, noMistakes = true)

    @Test fun spendsSeedOnTheSeededMonsterAndRecognizesAlternateSetups() {
        val marked = listOf(monster(0, hpPct = 20), monster(1).copy(setups = "Hunt +2 5s Seed 3s"))
        val turn = view(listOf("vine_whip", "root_spike"), monsters = marked)
        assertEquals(BotMove.CastCard(wire("vine_whip"), 1, null), brain(classId = "druid").decide(turn))
    }

    @Test fun warlockFreesADrawSlotInsteadOfCyclingTheOnlyQuickAttack() {
        val bot = brain(classId = "warlock")
        val hand = listOf("hex", "soul_tether", "veil", "imp_pact")
        assertEquals(BotMove.Wait, bot.decide(view(hand, power = 1)))
        assertEquals(BotMove.CastCard(wire("veil"), null, null), bot.decide(view(hand)))
        val mirror = listOf("cinder", "imp_pact", "dark_mirror", "soul_tether")
        assertEquals(BotMove.CastCard(wire("dark_mirror"), null, null),
            bot.decide(view(mirror, heroes = listOf(hero(0, hp = 1)))))
        val playable = listOf("hex", "soul_tether", "veil", "eldritch_blast")
        assertEquals(BotMove.CastCard(wire("eldritch_blast"), 0, null), bot.decide(view(playable)))
    }

    @Test fun druidNeverOverwritesRunningRegenOrTriesToRescueWithIt() {
        val hand = listOf("spring_rain", "briar_seed")
        fun act(mate: BotHero) = brain(classId = "druid").decide(view(hand, heroes = listOf(hero(0), mate)))
        assertEquals(BotMove.CastCard(wire("spring_rain"), null, 1), act(hero(1, hp = 15)))
        assertEquals(BotMove.CastCard(wire("briar_seed"), 0, null), act(hero(1, hp = 15).copy(regenTicks = 2)))
        assertEquals(BotMove.CastCard(wire("briar_seed"), 0, null), act(hero(1, hp = 0, life = HeroLife.UNCONSCIOUS)))
    }

    @Test fun answersAPendingCatchFirst() {
        val move = brain().decide(view(hand = listOf("smite", "heal", "radiant_mark", "divine_shield"), catchId = 7))
        assertIs<BotMove.Catch>(move)
    }

    @Test fun savesAnUnconsciousTeammateWithRevive() {
        val v = view(hand = listOf("smite", "revive", "radiant_mark", "heal"),
            heroes = listOf(hero(0), hero(1, hp = 0, life = HeroLife.UNCONSCIOUS)))
        assertEquals(BotMove.CastCard(wire("revive"), null, 1), brain().decide(v))
    }

    @Test fun savesWithAHealthPotionWhenNoCard() {
        val v = view(hand = listOf("cleave", "shatter_strike", "shield_wall", "flame_brand"), belt = listOf(healthPotion),
            heroes = listOf(hero(0), hero(1, hp = 0, life = HeroLife.UNCONSCIOUS)))
        assertEquals(BotMove.UseItem(healthPotion, 1), brain(classId = "warrior").decide(v))
    }

    @Test fun healsATeammateBelow40Percent() {
        val v = view(hand = listOf("smite", "heal", "radiant_mark", "holy_nova"),
            heroes = listOf(hero(0), hero(1, hp = 30)))
        assertEquals(BotMove.CastCard(wire("heal"), null, 1), brain().decide(v))
    }

    @Test fun healsItselfWhenLowAndNoTeammateNeedsItMore() {
        val hand = listOf("smite", "heal", "radiant_mark", "holy_nova")
        // Low, teammate fine: Heal on yourself (no hero picked = you).
        val v = view(hand = hand, heroes = listOf(hero(0, hp = 30), hero(1)))
        assertEquals(BotMove.CastCard(wire("heal"), null, null), brain().decide(v))
        // Solo too.
        assertEquals(BotMove.CastCard(wire("heal"), null, null), brain().decide(v.copy(heroes = listOf(hero(0, hp = 30)))))
        // A teammate lower than you gets it first.
        val worse = v.copy(heroes = listOf(hero(0, hp = 30), hero(1, hp = 20)))
        assertEquals(BotMove.CastCard(wire("heal"), null, 1), brain().decide(worse))
        // Not low: no self-heal (it attacks).
        val fine = v.copy(heroes = listOf(hero(0, hp = 60), hero(1)))
        assertTrue(brain().decide(fine) != BotMove.CastCard(wire("heal"), null, null))
    }

    @Test fun hitsTheGlowingWeakness() {
        val v = view(hand = listOf("arcane_spark", "firebolt", "frost_lance", "mana_gift"),
            monsters = listOf(monster(0), monster(1, glow = Element.FIRE)))
        assertEquals(BotMove.CastCard(wire("firebolt"), 1, null), brain(classId = "mage").decide(v))
    }

    @Test fun shattersAFrozenMonsterWithPhysical() {
        val v = view(hand = listOf("cleave", "flame_brand", "shield_wall", "taunt"),
            monsters = listOf(monster(0), monster(1, frozen = true)))
        assertEquals(BotMove.CastCard(wire("cleave"), 1, null), brain(classId = "warrior").decide(v))
    }

    @Test fun shieldsItselfWhenLow() {
        val v = view(hand = listOf("cleave", "shield_wall", "flame_brand", "taunt"),
            heroes = listOf(hero(0, hp = 20), hero(1)))
        assertEquals(BotMove.CastCard(wire("shield_wall"), null, null), brain(classId = "warrior").decide(v))
    }

    @Test fun attacksOtherwise() {
        val move = brain(classId = "warrior").decide(view(hand = listOf("cleave", "shield_wall", "flame_brand", "taunt")))
        assertIs<BotMove.CastCard>(move)
        assertTrue(b.cardByWireId(move.cardWireId)!!.isAttack)
        assertEquals(0, move.monster)
    }

    /** Potions are only taken on a Treasure room's results ([BotBrain.resultsMove]); a fight never grabs one. */
    @Test fun grabsLootOnlyOnTheResults() {
        val v = view(hand = listOf("cleave", "shield_wall", "flame_brand", "taunt"), power = 0, loot = listOf(5))
        assertEquals(BotMove.Wait, brain(classId = "warrior").decide(v))
        assertEquals(BotMove.Grab(5), brain(classId = "warrior").resultsMove(v))
        val full = v.copy(belt = List(b.raid.beltSlots) { healthPotion })
        assertEquals(BotMove.Wait, brain(classId = "warrior").resultsMove(full))
    }

    @Test fun keepsPowerForSavesAsCleric() {
        // Smite (2) would leave 2 power, under the expert's reserve for a Heal or Revive.
        val v = view(hand = listOf("smite", "heal", "radiant_mark", "revive"), power = 4)
        assertEquals(BotMove.Wait, brain(skill = BotSkill.EXPERT).decide(v))
        // Enough power: it attacks.
        assertIs<BotMove.CastCard>(brain(skill = BotSkill.EXPERT).decide(v.copy(powerMilli = 7000)))
    }

    @Test fun spendsTheSaveReserveWhenNobodyIsLeftToSave() {
        // Solo (or the last one standing): no teammate to Heal or Revive, so the Cleric attacks.
        val v = view(hand = listOf("smite", "heal", "radiant_mark", "revive"), power = 4, heroes = listOf(hero(0)))
        assertIs<BotMove.CastCard>(brain(skill = BotSkill.EXPERT).decide(v))
        val lastStanding = v.copy(heroes = listOf(hero(0), hero(1, hp = 0, life = HeroLife.DEAD)))
        assertIs<BotMove.CastCard>(brain(skill = BotSkill.EXPERT).decide(lastStanding))
    }

    @Test fun masherPlaysTheFirstAffordableCardAtTheFirstMonster() {
        val v = view(hand = listOf("flame_brand", "cleave", "shield_wall", "taunt"), power = 3,
            monsters = listOf(monster(0, hpPct = 0), monster(1), monster(2, glow = Element.FIRE)),
            heroes = listOf(hero(0, hp = 10), hero(1, hp = 0, life = HeroLife.UNCONSCIOUS)), catchId = 3)
        assertEquals(BotMove.CastCard(wire("cleave"), 1, null), brain(skill = BotSkill.MASHER, classId = "warrior").decide(v))
    }

    @Test fun castsNothingWhenDownOrDead() {
        val hand = listOf("cleave", "shield_wall", "flame_brand", "taunt")
        for (life in listOf(HeroLife.UNCONSCIOUS, HeroLife.DEAD)) {
            val v = view(hand = hand, heroes = listOf(hero(0, hp = 0, life = life), hero(1)), catchId = 2, loot = listOf(1))
            assertEquals(BotMove.Wait, brain(classId = "warrior").decide(v))
            assertEquals(BotMove.Wait, brain(skill = BotSkill.MASHER, classId = "warrior").decide(v))
        }
    }

    private fun missRate(skill: BotSkill): Double {
        val brain = BotBrain(b, skill, "mage", seed = 42)
        val v = view(hand = listOf("arcane_spark", "firebolt", "frost_lance", "mana_gift"),
            monsters = listOf(monster(0), monster(1, glow = Element.FIRE)))
        val best = BotMove.CastCard(wire("firebolt"), 1, null)
        val misses = (1..1000).count { brain.decide(v) != best }
        return misses / 1000.0
    }

    @Test fun casualMissesAboutAQuarterOfWeaknessWindows() {
        val rate = missRate(BotSkill.CASUAL)
        assertTrue(rate in 0.18..0.32, "casual miss rate $rate")
    }

    @Test fun expertMissesAlmostNone() {
        val rate = missRate(BotSkill.EXPERT)
        assertTrue(rate < 0.06, "expert miss rate $rate")
    }

    // ---- Telegraphs ----

    @Test fun shieldsAChargeAimedAtMe() {
        val v = view(hand = listOf("cleave", "shield_wall", "flame_brand", "taunt"),
            monsters = listOf(monster(0, ability = "charge", abilityTarget = 0)))
        assertEquals(BotMove.CastCard(wire("shield_wall"), null, null), brain(classId = "warrior").decide(v))
    }

    @Test fun savesPowerForAShieldItCanAffordInTime() {
        // Shield Wall costs 3; on 2 power it is affordable in 1 s, with 3 s left: wait instead of spending on Cleave.
        val v = view(hand = listOf("cleave", "shield_wall", "flame_brand", "taunt"), power = 2,
            monsters = listOf(monster(0, ability = "charge", abilityTarget = 0, abilityMsLeft = 3000)))
        assertEquals(BotMove.Wait, brain(classId = "warrior").decide(v))
        // Too little time left to raise it anyway: it attacks as before.
        val late = v.copy(monsters = listOf(monster(0, ability = "charge", abilityTarget = 0, abilityMsLeft = 2000)))
        assertIs<BotMove.CastCard>(brain(classId = "warrior").decide(late))
        // Masher never saves.
        assertIs<BotMove.CastCard>(BotBrain(b, BotSkill.MASHER, "warrior", 1, noMistakes = true).decide(v))
    }

    @Test fun savesPowerToTauntForATeammate() {
        // Taunt costs 3; on 2 power (Cleave affordable), with a charge at the teammate 3 s out, wait for it.
        val v = view(hand = listOf("cleave", "taunt", "flame_brand", "shatter_strike"), power = 2,
            monsters = listOf(monster(0, ability = "charge", abilityTarget = 1, abilityMsLeft = 3000)))
        assertEquals(BotMove.Wait, brain(classId = "warrior").decide(v))
        // Nothing to counter with in hand: no reason to wait.
        val noCounter = v.copy(hand = listOf("cleave", "flame_brand", "shatter_strike").map(::wire), powerMilli = 2000)
        assertIs<BotMove.CastCard>(brain(classId = "warrior").decide(noCounter))
    }

    @Test fun doesntGuardOrTauntIntoAKnockout() {
        // A charge for 100 at a 200-HP teammate; Guard Ally would send 50 (Taunt all 100) to a warrior on 30 HP.
        val v = view(hand = listOf("cleave", "guard_ally", "taunt", "flame_brand"), interruptReady = false,
            heroes = listOf(hero(0, hp = 30, maxHp = 300), hero(1, hp = 200, maxHp = 200)),
            monsters = listOf(monster(0, ability = "charge", abilityTarget = 1, abilityMsLeft = 3000, abilityDamage = 100)))
        val move = brain(classId = "warrior").decide(v)
        assertTrue(move != BotMove.CastCard(wire("guard_ally"), null, 1) && move != BotMove.CastCard(wire("taunt"), null, null), "$move")
        // Healthy, it guards.
        val healthy = v.copy(heroes = listOf(hero(0, hp = 300, maxHp = 300), hero(1, hp = 200, maxHp = 200)))
        assertEquals(BotMove.CastCard(wire("guard_ally"), null, 1), brain(classId = "warrior").decide(healthy))
    }

    @Test fun doesntTauntALethalSignatureIntoAKnockout() {
        // Hard: Molten Charge at a 200-HP mage (the host's warning: 200, the mage's max HP). A taunter takes it
        // at *their* max HP, so it would knock out even a full-HP warrior: no Taunt.
        val v = view(hand = listOf("cleave", "taunt", "flame_brand", "shatter_strike"), interruptReady = false, lethal = true,
            heroes = listOf(hero(0, hp = 360, maxHp = 360), hero(1, hp = 200, maxHp = 200)),
            monsters = listOf(monster(0, ability = "molten_charge", abilityTarget = 1, abilityMsLeft = 3000, abilityDamage = 200)))
        val move = brain(classId = "warrior").decide(v)
        assertTrue(move != BotMove.CastCard(wire("taunt"), null, null), "taunted into a knockout: $move")
        // Not lethal (Normal), the same 200 leaves the warrior standing: it taunts.
        assertEquals(BotMove.CastCard(wire("taunt"), null, null), brain(classId = "warrior").decide(v.copy(lethalSignatures = false)))
    }

    @Test fun doesntGuardTheSameLowAllyOverAndOver() {
        val v = view(hand = listOf("cleave", "guard_ally", "taunt", "flame_brand"),
            heroes = listOf(hero(0, hp = 300, maxHp = 300), hero(1, hp = 30, maxHp = 100)))
        val b1 = brain(classId = "warrior")
        assertEquals(BotMove.CastCard(wire("guard_ally"), null, 1), b1.decide(v))
        // The guard ran out 5 s later and the ally is still low: no second guard yet, it attacks.
        val again = b1.decide(v.copy(nowMs = v.nowMs + 5_000))
        assertIs<BotMove.CastCard>(again)
        assertTrue(again.cardWireId != wire("guard_ally"), "re-guarded: $again")
    }

    @Test fun healsThePartyWithHolyNovaAfterASlam() {
        val hand = listOf("smite", "holy_nova", "heal", "radiant_mark")
        val hurt = listOf(hero(0, hp = 70), hero(1, hp = 60))
        val c = brain(classId = "cleric")
        // The slam winds up (nothing to block it with in hand), then lands.
        c.decide(view(hand = hand, power = 0, heroes = hurt, monsters = listOf(monster(0, ability = "slam", abilityTarget = -1))))
        assertEquals(BotMove.CastCard(wire("holy_nova"), null, null), c.decide(view(hand = hand, heroes = hurt)))
        // With nobody hurt (or no slam), Smite is the better attack.
        assertEquals(wire("smite"), (brain(classId = "cleric").decide(view(hand = hand, heroes = hurt)) as BotMove.CastCard).cardWireId)
    }

    @Test fun casualDoesntSavePower() {
        // 5 s left: a Good bot would wait for Shield Wall (see above); Casual spends.
        val v = view(hand = listOf("cleave", "shield_wall", "flame_brand", "taunt"), power = 2,
            monsters = listOf(monster(0, ability = "charge", abilityTarget = 0, abilityMsLeft = 5000)))
        assertEquals(BotMove.Wait, brain(classId = "warrior").decide(v))
        assertIs<BotMove.CastCard>(brain(skill = BotSkill.CASUAL, classId = "warrior").decide(v))
    }

    @Test fun interruptsALethalSignatureWithoutAShield() {
        // A mage has no block, dodge or freeze in this hand: Hard's Molten Charge would kill, so Interrupt.
        val v = view(hand = listOf("arcane_spark", "firebolt", "fireball", "mana_gift"),
            monsters = listOf(monster(0), monster(1, ability = "molten_charge", abilityTarget = 0)), lethal = true)
        assertEquals(BotMove.Interrupt(1), brain(classId = "mage").decide(v))
        // Interrupt already spent: nothing to counter with, it attacks.
        assertIs<BotMove.CastCard>(brain(classId = "mage").decide(v.copy(interruptReady = false)))
    }

    @Test fun guardsATeammateUnderACharge() {
        val v = view(hand = listOf("cleave", "guard_ally", "flame_brand", "shatter_strike"),
            monsters = listOf(monster(0, ability = "charge", abilityTarget = 1)))
        assertEquals(BotMove.CastCard(wire("guard_ally"), null, 1), brain(classId = "warrior").decide(v))
        // A cleric shields them instead.
        val c = view(hand = listOf("smite", "divine_shield", "radiant_mark", "holy_nova"),
            monsters = listOf(monster(0, ability = "charge", abilityTarget = 1)))
        assertEquals(BotMove.CastCard(wire("divine_shield"), null, 1), brain(classId = "cleric").decide(c))
    }

    @Test fun freezesATelegraphingMonster() {
        val v = view(hand = listOf("arcane_spark", "firebolt", "frost_lance", "mana_gift"),
            monsters = listOf(monster(0), monster(1, ability = "slam", abilityTarget = -1)))
        assertEquals(BotMove.CastCard(wire("frost_lance"), 1, null), brain(classId = "mage").decide(v))
    }

    @Test fun skipsACounterThatCannotLandInTime() {
        // 300 ms left: no hand is fast enough, so it plays on.
        val v = view(hand = listOf("cleave", "shield_wall", "flame_brand", "taunt"),
            monsters = listOf(monster(0, ability = "charge", abilityTarget = 0, abilityMsLeft = 300)))
        val move = brain(classId = "warrior").decide(v)
        assertIs<BotMove.CastCard>(move)
        assertTrue(b.cardByWireId(move.cardWireId)!!.isAttack)
    }

    @Test fun masherIgnoresTelegraphs() {
        val v = view(hand = listOf("cleave", "shield_wall", "flame_brand", "taunt"),
            monsters = listOf(monster(0, ability = "molten_charge", abilityTarget = 0)), lethal = true)
        assertEquals(BotMove.CastCard(wire("cleave"), 0, null), brain(skill = BotSkill.MASHER, classId = "warrior").decide(v))
    }

    @Test fun interruptsAPlainChargeThatWouldKnockMeOut() {
        // No block, dodge or freeze in hand; a plain Charge for 37 at a mage on 20 HP: Interrupt.
        val hand = listOf("arcane_spark", "firebolt", "fireball", "mana_gift")
        val low = view(hand = hand, heroes = listOf(hero(0, hp = 20), hero(1)),
            monsters = listOf(monster(0, ability = "charge", abilityTarget = 0, abilityDamage = 37)))
        assertEquals(BotMove.Interrupt(0), brain(classId = "mage").decide(low))
        // At full HP it survives the hit: no Interrupt spent.
        val full = low.copy(heroes = listOf(hero(0, hp = 100), hero(1)))
        assertIs<BotMove.CastCard>(brain(classId = "mage").decide(full))
    }

    @Test fun interruptsAChargeThatWouldKnockOutATeammate() {
        val hand = listOf("arcane_spark", "firebolt", "fireball", "mana_gift")
        val v = view(hand = hand, heroes = listOf(hero(0), hero(1, hp = 15)),
            monsters = listOf(monster(0, ability = "charge", abilityTarget = 1, abilityDamage = 37)))
        assertEquals(BotMove.Interrupt(0), brain(classId = "mage").decide(v))
    }

    @Test fun aGuardedBotStillBlocksASlam() {
        // Guard doesn't stop a slam: a guarded warrior still raises Shield Wall.
        val v = view(hand = listOf("cleave", "shield_wall", "flame_brand", "taunt"),
            heroes = listOf(hero(0, guarded = true), hero(1)),
            monsters = listOf(monster(0, ability = "slam", abilityTarget = -1)))
        assertEquals(BotMove.CastCard(wire("shield_wall"), null, null), brain(classId = "warrior").decide(v))
        // A guarded bot under a charge is covered.
        val charge = v.copy(monsters = listOf(monster(0, ability = "charge", abilityTarget = 0)))
        assertIs<BotMove.CastCard>(brain(classId = "warrior").decide(charge)).let {
            assertTrue(b.cardByWireId(it.cardWireId)!!.isAttack)
        }
    }
}
