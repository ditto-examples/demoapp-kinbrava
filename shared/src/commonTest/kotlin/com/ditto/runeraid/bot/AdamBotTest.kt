package com.ditto.runeraid.bot

import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.HeroLife
import com.ditto.runeraid.rules.RaidRoom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Bots against Adam Fish (Ditto Office): his chop and rock are charges and his salute a slam (the usual counters),
 * Executive Recovery is a heal on himself (Interrupt it, else freeze him; never a shield), and a bot keeps its one
 * Interrupt for the recovery until it has seen it, unless the hit would knock the bot itself out.
 */
class AdamBotTest {
    private val b = Balance.default
    private fun wire(cardId: String) = b.card(cardId).wireId
    private val adam = b.monster("adam_fish")
    private fun ability(id: String) = b.abilities.first { it.id == id }.wireId

    private fun adamMonster(ability: String?, target: Int? = -1, msLeft: Long = 3_000, damage: Int = 0, hpPct: Int = 20) =
        BotMonster(0, alive = true, hpPct = hpPct, glow = null, frozen = false, poisoned = false, marked = false,
            abilityWireId = ability?.let(::ability), abilityMsLeft = if (ability != null) msLeft else 0,
            abilityTarget = if (ability != null) target else null, boss = true, abilityDamage = if (ability != null) damage else 0,
            wireId = adam.wireId)

    private fun view(hand: List<String>, monster: BotMonster, heroes: List<BotHero> = listOf(BotHero(0, 200, 200, HeroLife.UP, false), BotHero(1, 200, 200, HeroLife.UP, false)),
                     interruptReady: Boolean = true, power: Int = 10, mySlot: Int = 0) = BotView(
        nowMs = 10_000, mySlot = mySlot, monsters = listOf(monster), heroes = heroes, hand = hand.map(::wire), powerMilli = power * 1000,
        belt = emptyList(), loot = emptyList(), catchId = null, catchDeadlineMs = 0, interruptReady = interruptReady,
    )

    private fun brain(classId: String, skill: BotSkill = BotSkill.EXPERT) = BotBrain(b, skill, classId, 1, noMistakes = true)

    @Test fun interruptsTheRecovery() {
        for (skill in listOf(BotSkill.CASUAL, BotSkill.GOOD, BotSkill.EXPERT)) {
            val move = brain("warrior", skill).decide(view(listOf("shield_wall", "cleave", "taunt", "guard_ally"), adamMonster("executive_recovery")))
            assertEquals(BotMove.Interrupt(0), move, "$skill")
        }
    }

    @Test fun neverShieldsAgainstTheRecovery() {
        // Interrupt spent: no shield (it hurts nobody); a mage freezes him to stall the heal.
        val warrior = brain("warrior").decide(view(listOf("shield_wall", "cleave", "taunt", "guard_ally"), adamMonster("executive_recovery"), interruptReady = false))
        assertIs<BotMove.CastCard>(warrior)
        assertEquals(wire("cleave"), warrior.cardWireId, "keeps hitting him")
        val mage = brain("mage").decide(view(listOf("firebolt", "frost_lance", "fireball", "arcane_spark"), adamMonster("executive_recovery"), interruptReady = false))
        assertEquals(BotMove.CastCard(wire("frost_lance"), 0, null), mage)
    }

    @Test fun keepsTheInterruptForTheRecoveryUntilItHasComeUp() {
        // A chop that would knock out a teammate: on another boss the bot would Interrupt; on Adam it keeps it.
        val heroes = listOf(BotHero(0, 200, 200, HeroLife.UP, false), BotHero(1, 40, 200, HeroLife.UP, false))
        val chopOnMate = adamMonster("karate_chop", target = 1, damage = 80, hpPct = 60)
        val brain = brain("mage")
        val move = brain.decide(view(listOf("firebolt", "arcane_spark", "fireball", "mana_gift"), chopOnMate, heroes = heroes))
        assertTrue(move !is BotMove.Interrupt, "saved for the recovery: $move")
        // A hit that would knock the bot itself out is still worth it.
        val meLow = listOf(BotHero(0, 40, 200, HeroLife.UP, false), BotHero(1, 200, 200, HeroLife.UP, false))
        assertEquals(BotMove.Interrupt(0), brain("mage").decide(view(listOf("firebolt", "arcane_spark", "fireball", "mana_gift"),
            adamMonster("karate_chop", target = 0, damage = 80, hpPct = 60), heroes = meLow)))
        // Once the recovery has come up (someone else interrupted it), the Interrupt is free again.
        brain.decide(view(listOf("firebolt", "arcane_spark", "fireball", "mana_gift"), adamMonster("executive_recovery"), heroes = heroes))
        brain.decide(view(listOf("firebolt", "arcane_spark", "fireball", "mana_gift"), adamMonster(null, hpPct = 20), heroes = heroes))
        assertEquals(BotMove.Interrupt(0), brain.decide(view(listOf("firebolt", "arcane_spark", "fireball", "mana_gift"), chopOnMate, heroes = heroes)))
    }

    @Test fun aSecondAdamFightWithTheSameBotAgainKeepsTheInterruptForTheRecovery() {
        // Host bots and phone autoplay bots live for the whole app session: the recovery seen in fight one must not
        // count in fight two (the raid ends: PhaseChange LOBBY/RESULTS -> BotPlayer.clearRaid -> brain.newRaid).
        val heroes = listOf(BotHero(0, 200, 200, HeroLife.UP, false), BotHero(1, 40, 200, HeroLife.UP, false))
        val hand = listOf("firebolt", "arcane_spark", "fireball", "mana_gift")
        val chopOnMate = adamMonster("karate_chop", target = 1, damage = 80, hpPct = 60)
        val brain = brain("mage")
        fun fight() {
            val first = brain.decide(view(hand, chopOnMate, heroes = heroes))
            assertTrue(first !is BotMove.Interrupt, "saved for the recovery: $first")
            brain.decide(view(hand, adamMonster("executive_recovery"), heroes = heroes))
            brain.decide(view(hand, adamMonster(null, hpPct = 20), heroes = heroes))
            assertEquals(BotMove.Interrupt(0), brain.decide(view(hand, chopOnMate, heroes = heroes)), "free once it has come up")
        }
        fight()
        brain.newRaid()
        fight()
    }

    @Test fun aBotToldToMissTheRecoveryLetsItThrough() {
        // The simulator's human-like table: on some recoveries nobody notices the Interrupt prompt.
        val brain = brain("mage")
        brain.ignoreRecovery = true
        val move = brain.decide(view(listOf("firebolt", "frost_lance", "fireball", "arcane_spark"), adamMonster("executive_recovery")))
        assertTrue(move !is BotMove.Interrupt, "$move")
        assertTrue(move != BotMove.CastCard(wire("frost_lance"), 0, null), "no freeze either: it wasn't noticed")
        brain.ignoreRecovery = false
        assertEquals(BotMove.Interrupt(0), brain.decide(view(listOf("firebolt", "frost_lance", "fireball", "arcane_spark"), adamMonster("executive_recovery"))))
    }

    @Test fun theOfficeProfileIsFoundFromAdam() {
        assertEquals(b.specialRuns.getValue(RaidRoom.DITTO_OFFICE), b.specialRunForBoss(adam.wireId))
        assertNull(b.specialRunForBoss(b.monster("iron_tyrant").wireId))
    }
}
