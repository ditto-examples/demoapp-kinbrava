package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArenaRoomTest {
    /** The file's numbers with no `tournament` overrides: a no-op while that section is empty, kept so these tests stay on today's Arena numbers if overrides return. */
    /** The mechanics on the plain Arena numbers: no `tournament` or `twoVTwo` overrides (the file's tuned 2v2 numbers are the simulator's). */
    private val b = Balance.default.copy(tournament = TournamentBalance(), twoVTwo = TwoVTwoBalance(arenaReviveHpPct = Balance.default.twoVTwo.arenaReviveHpPct))
    private fun wire(id: String) = b.card(id).wireId

    /** Every 700 ms each slot casts the first card in its hand at the other slot, for 60 s. */
    private fun scriptedCasts(room: ArenaRoom) {
        var t = 0L
        while (t <= 60_000) {
            for (slot in 0 until room.slots) {
                val card = room.view(slot, t).heroes[slot].hand.firstOrNull() ?: continue
                room.cast(slot, card, 1 - slot, t)
            }
            t += 700
        }
    }

    @Test fun startsLikeTwoArenaHeroes() {
        val room = ArenaRoom(b, listOf("warrior", "mage"), 0)
        val v = room.view(0, 0)
        assertEquals(listOf(420, 300), v.heroes.map { it.hp }); assertEquals(b.arena.matchMs, v.remainingMs); assertNull(v.result)
        assertEquals(0, room.teamOf(0)); assertEquals(1, room.teamOf(1))
    }

    @Test fun anAttackLandsAtOnceOnTheHostClock() {
        val room = ArenaRoom(b, listOf("warrior", "mage"), 0)
        val attack = room.view(0, 0).heroes[0].hand.first { b.cardByWireId(it)!!.isAttack }
        assertEquals(CastStatus.OK, room.cast(0, attack, 1, 100))
        val hit = room.drainEvents().filterIsInstance<ArenaRoomEvent.Hit>().single()
        assertEquals(0 to 1, hit.casterSlot to hit.targetSlot); assertTrue(hit.damage > 0)
        assertEquals(300 - hit.damage, room.view(1, 100).heroes[1].hp)
        assertTrue(room.drainEvents().isEmpty())
    }

    @Test fun aPhoneSeesOnlyItsOwnHandAndPower() {
        val room = ArenaRoom(b, listOf("warrior", "mage"), 0)
        val mine = room.view(0, 0); val spec = room.spectatorView(0)
        assertEquals(4, mine.heroes[0].hand.size); assertEquals(5_000, mine.heroes[0].powerMilli)
        assertTrue(mine.heroes[1].hand.isEmpty()); assertEquals(0, mine.heroes[1].powerMilli)
        assertTrue(spec.heroes.all { it.hand.isEmpty() && it.powerMilli == 0 })
        assertEquals(mine.heroes.map { it.hp }, spec.heroes.map { it.hp })
    }

    @Test fun refusedCastsCostNothing() {                        // Review Focus 4
        val room = ArenaRoom(b, listOf("warrior", "mage"), 0)
        val attack = room.view(0, 0).heroes[0].hand.first { b.cardByWireId(it)!!.isAttack }
        val before = room.view(0, 0)
        assertEquals(CastStatus.NO_TARGET, room.cast(0, attack, 0, 0))    // myself
        assertEquals(CastStatus.NO_TARGET, room.cast(0, attack, 7, 0))    // no such slot
        assertEquals(CastStatus.INVALID, room.cast(2, attack, 0, 0))      // not in the match
        assertEquals(CastStatus.INVALID, room.cast(-1, attack, 0, 0))
        assertEquals(CastStatus.INVALID, room.cast(0, 999_999, 1, 0))     // unknown card
        assertEquals(before, room.view(0, 0)); assertTrue(room.drainEvents().isEmpty())
    }

    @Test fun aShieldBlocksTheNextHit() {
        val room = ArenaRoom(b, listOf("warrior", "mage"), 0)
        // The Mage's opening hand doesn't hold Mana Shield at 0 ms: cast its first card until it does.
        while (wire("mana_shield") !in room.view(1, 0).heroes[1].hand) {
            assertEquals(CastStatus.OK, room.cast(1, room.view(1, 0).heroes[1].hand.first(), 0, 0))
        }
        room.drainEvents()
        assertEquals(CastStatus.OK, room.cast(1, wire("mana_shield"), 1, 0))            // use the Mage's block card id from balance.json
        assertEquals(listOf(ArenaRoomEvent.SelfCast(1, wire("mana_shield"))), room.drainEvents())
        val attack = room.view(0, 0).heroes[0].hand.first { b.cardByWireId(it)!!.isAttack }
        room.cast(0, attack, 1, 100)
        assertTrue(room.drainEvents().filterIsInstance<ArenaRoomEvent.Hit>().single().blocked)
        assertEquals(300, room.view(1, 100).heroes[1].hp)
    }

    @Test fun sameCastsGiveTheSameMatch() {
        fun play(): ArenaRoomView { val r = ArenaRoom(b, listOf("rogue", "cleric"), 0); scriptedCasts(r); return r.spectatorView(60_000) }
        assertEquals(play(), play())
    }

    // ---- 2v2 (phase 7): slots 0–1 are team 0, slots 2–3 team 1 ----

    /**
     * Test-only 2v2 decks: [front] cards first in that class's `arena2v2Deck` (so they are in the opening hand), and
     * [hp] in place of `arenaHp`. Built with copy, so no validation runs.
     */
    private fun twoVTwo(front: Map<String, List<String>> = emptyMap(), hp: Map<String, Int> = emptyMap(), oneVOne: Map<String, List<String>> = emptyMap()) =
        b.copy(classes = b.classes.map { c ->
            val f = front[c.id].orEmpty(); val f1 = oneVOne[c.id].orEmpty()
            c.copy(arena2v2Deck = f + (c.arena2v2Deck - f.toSet()), arenaDeck = f1 + (c.arenaDeck - f1.toSet()), arenaHp = hp[c.id] ?: c.arenaHp)
        })

    private fun hp(room: ArenaRoom, at: Long) = room.spectatorView(at).heroes.map { it.hp }

    @Test fun fourHeroesMakeTwoTeams() {
        val room = ArenaRoom(b, listOf("warrior", "cleric", "mage", "rogue"), 0)
        assertEquals(4, room.slots)
        assertEquals(listOf(0, 0, 1, 1), (0..3).map { room.teamOf(it) })
        assertEquals(listOf(1, 0, 3, 2), (0..3).map { room.partnerOf(it) })
        assertNull(room.partnerOf(4)); assertNull(room.partnerOf(-1))
        assertEquals(listOf(420, 300, 300, 250), hp(room, 0))
        val oneVOne = ArenaRoom(b, listOf("warrior", "mage"), 0)
        assertNull(oneVOne.partnerOf(0)); assertNull(oneVOne.partnerOf(1))
        for (n in listOf(0, 1, 3, 5)) assertFailsWith<IllegalArgumentException> { ArenaRoom(b, List(n) { "warrior" }, 0) }
        // Four heroes deal from the 2v2 deck, two from the 1v1 deck.
        val bal = twoVTwo(front = mapOf("warrior" to listOf("guard_ally")))
        assertTrue(wire("guard_ally") in ArenaRoom(bal, listOf("warrior", "cleric", "mage", "rogue"), 0).view(0, 0).heroes[0].hand)
        assertFalse(wire("guard_ally") in ArenaRoom(bal, listOf("warrior", "mage"), 0).view(0, 0).heroes[0].hand)
    }

    @Test fun attackAtMyPartnerIsRefused() {
        val room = ArenaRoom(b, listOf("warrior", "cleric", "mage", "rogue"), 0)
        val before = room.view(0, 0)
        assertEquals(CastStatus.NO_TARGET, room.cast(0, wire("cleave"), 1, 0))
        assertEquals(CastStatus.NO_TARGET, room.cast(2, wire("firebolt"), 3, 0))
        assertEquals(before, room.view(0, 0)); assertTrue(room.drainEvents().isEmpty())
    }

    @Test fun attackAtAKnockedOutOpponentIsRefused() {
        val room = ArenaRoom(twoVTwo(hp = mapOf("mage" to 1)), listOf("warrior", "cleric", "mage", "rogue"), 0)
        assertEquals(CastStatus.OK, room.cast(0, wire("cleave"), 2, 0))
        assertTrue(room.view(1, 0).heroes[2].knockedOut); assertNull(room.result)
        room.drainEvents()
        val before = room.view(1, 0)
        assertEquals(CastStatus.NO_TARGET, room.cast(1, wire("smite"), 2, 0))
        assertEquals(before, room.view(1, 0)); assertTrue(room.drainEvents().isEmpty())
        assertEquals(CastStatus.OK, room.cast(1, wire("smite"), 3, 0))    // the standing opponent
    }

    @Test fun healOnPartnerHeals30Percent() {
        val room = ArenaRoom(twoVTwo(front = mapOf("cleric" to listOf("heal"))), listOf("cleric", "rogue", "warrior", "mage"), 0)
        assertEquals(CastStatus.OK, room.cast(2, wire("flame_brand"), 1, 0))   // fire glows on the Rogue at 0 ms: 60
        assertEquals(CastStatus.OK, room.cast(3, wire("firebolt"), 1, 0))      // 42
        assertEquals(148, hp(room, 0)[1]); room.drainEvents()
        assertEquals(CastStatus.OK, room.cast(0, wire("heal"), 1, 0))
        assertEquals(listOf(300, 148 + 75), hp(room, 0).take(2))               // 30 % of the Rogue's 250
        assertEquals(2_000, room.view(0, 0).heroes[0].powerMilli)
        assertEquals(listOf(ArenaRoomEvent.Assist(0, 1, wire("heal"), healed = 75, power = 0, revived = false, shielded = false, guarded = false)), room.drainEvents())
    }

    @Test fun divineShieldOnPartnerBlocksTheirNextHit() {
        val room = ArenaRoom(twoVTwo(front = mapOf("cleric" to listOf("divine_shield"))), listOf("cleric", "warrior", "mage", "rogue"), 0)
        assertEquals(CastStatus.OK, room.cast(0, wire("divine_shield"), 1, 0))
        assertEquals(listOf(ArenaRoomEvent.Assist(0, 1, wire("divine_shield"), healed = 0, power = 0, revived = false, shielded = true, guarded = false)), room.drainEvents())
        val v = room.spectatorView(0)
        assertTrue(v.heroes[1].shielded); assertFalse(v.heroes[0].shielded)
        assertEquals(CastStatus.OK, room.cast(3, wire("backstab"), 1, 100))
        assertTrue(room.drainEvents().filterIsInstance<ArenaRoomEvent.Hit>().single().blocked)
        assertEquals(420, hp(room, 100)[1])
        assertEquals(CastStatus.OK, room.cast(3, wire("poison_dagger"), 1, 200))   // the shield is used up
        assertEquals(412, hp(room, 200)[1])
    }

    @Test fun guardAllyTakesThePartnersNextHitAtHalf() {
        val room = ArenaRoom(twoVTwo(front = mapOf("warrior" to listOf("guard_ally"))), listOf("warrior", "mage", "rogue", "cleric"), 0)
        assertEquals(CastStatus.OK, room.cast(0, wire("guard_ally"), 1, 0))
        assertEquals(listOf(ArenaRoomEvent.Assist(0, 1, wire("guard_ally"), healed = 0, power = 0, revived = false, shielded = false, guarded = true)), room.drainEvents())
        assertTrue(room.spectatorView(0).heroes[1].guarded); assertFalse(room.spectatorView(0).heroes[0].guarded)
        // Poison glows on the Mage at 100 ms: Poison Dagger is a weakness hit (8 × 3 = 24), the guard takes half: 12.
        assertEquals(CastStatus.OK, room.cast(2, wire("poison_dagger"), 1, 100))
        val hit = room.drainEvents().filterIsInstance<ArenaRoomEvent.Hit>().single()
        assertEquals(0, hit.targetSlot); assertEquals(12, hit.damage); assertTrue(hit.weakness)
        assertEquals(listOf(408, 300), hp(room, 100).take(2))
        assertFalse(room.spectatorView(100).heroes[1].guarded)                 // one hit only
        assertEquals(CastStatus.OK, room.cast(2, wire("backstab"), 1, 200))
        assertEquals(286, hp(room, 200)[1])
    }

    @Test fun guardEndsAfterGuardMs() {
        val room = ArenaRoom(twoVTwo(front = mapOf("warrior" to listOf("guard_ally"))), listOf("warrior", "mage", "rogue", "cleric"), 0)
        assertEquals(CastStatus.OK, room.cast(0, wire("guard_ally"), 1, 0))
        assertTrue(room.spectatorView(3_999).heroes[1].guarded)
        assertFalse(room.spectatorView(4_000).heroes[1].guarded)
        assertEquals(CastStatus.OK, room.cast(2, wire("exploit"), 1, 4_000))     // always weak: 30, on the Mage
        assertEquals(listOf(420, 270), hp(room, 4_000).take(2))
    }

    @Test fun guardOnAKnockedOutGuardDoesNothing() {
        val room = ArenaRoom(twoVTwo(front = mapOf("warrior" to listOf("guard_ally")), hp = mapOf("warrior" to 5)), listOf("warrior", "mage", "rogue", "cleric"), 0)
        assertEquals(CastStatus.OK, room.cast(0, wire("guard_ally"), 1, 0))
        assertEquals(CastStatus.OK, room.cast(3, wire("smite"), 0, 0))          // the guard goes down first
        assertFalse(room.spectatorView(0).heroes[1].guarded)
        assertEquals(CastStatus.OK, room.cast(2, wire("backstab"), 1, 100))
        assertEquals(286, hp(room, 100)[1])
    }

    @Test fun manaGiftAddsThreePowerCapped() {
        val bal = twoVTwo(front = mapOf("mage" to listOf("mana_gift")))
        val room = ArenaRoom(bal, listOf("mage", "warrior", "rogue", "cleric"), 0)
        assertEquals(CastStatus.OK, room.cast(0, wire("mana_gift"), 1, 0))
        assertEquals(8_000, room.view(1, 0).heroes[1].powerMilli)
        assertEquals(2_000, room.view(0, 0).heroes[0].powerMilli)
        assertEquals(listOf(ArenaRoomEvent.Assist(0, 1, wire("mana_gift"), healed = 0, power = 3, revived = false, shielded = false, guarded = false)), room.drainEvents())
        val capped = ArenaRoom(bal, listOf("mage", "warrior", "rogue", "cleric"), 0)
        assertEquals(CastStatus.OK, capped.cast(0, wire("mana_gift"), 1, 3_000))   // the Warrior has 8 of 10
        assertEquals(10_000, capped.view(1, 3_000).heroes[1].powerMilli)
    }

    @Test fun reviveBringsAKnockedOutPartnerBackAt25Percent() {
        val bal = twoVTwo(front = mapOf("cleric" to listOf("revive")), hp = mapOf("mage" to 40))
        val room = ArenaRoom(bal, listOf("cleric", "mage", "rogue", "warrior"), 0)
        assertEquals(CastStatus.OK, room.cast(2, wire("poison_dagger"), 1, 0))   // 24, poisoned
        assertEquals(CastStatus.OK, room.cast(2, wire("backstab"), 1, 0))        // 14
        assertEquals(CastStatus.OK, room.cast(3, wire("cleave"), 1, 0))          // down
        assertTrue(room.spectatorView(0).heroes[1].knockedOut); assertNull(room.result)
        room.drainEvents()
        assertEquals(CastStatus.OK, room.cast(0, wire("revive"), 1, 100))
        val me = room.view(1, 100).heroes[1]
        assertEquals(10, me.hp); assertFalse(me.knockedOut); assertFalse(me.poisoned)
        assertEquals(0, me.powerMilli)                                           // an empty power bar
        assertEquals(bal.heroClass("mage").arena2v2Deck.take(4).map { wire(it) }, me.hand)   // a fresh hand
        assertEquals(listOf(ArenaRoomEvent.Assist(0, 1, wire("revive"), healed = 10, power = 0, revived = true, shielded = false, guarded = false)), room.drainEvents())
        assertEquals(CastStatus.OK, room.cast(3, wire("shatter_strike"), 1, 200))
        assertTrue(room.drainEvents().any { it == ArenaRoomEvent.KnockedOut(1, 200) })   // down again, reported again
    }

    @Test fun reviveOnAStandingPartnerIsRefused() {
        val room = ArenaRoom(twoVTwo(front = mapOf("cleric" to listOf("revive"))), listOf("cleric", "mage", "rogue", "warrior"), 0)
        val before = room.view(0, 0)
        assertEquals(CastStatus.NO_TARGET, room.cast(0, wire("revive"), 1, 0))
        assertEquals(CastStatus.NO_TARGET, room.cast(0, wire("revive"), 0, 0))
        assertEquals(before, room.view(0, 0)); assertTrue(room.drainEvents().isEmpty())
    }

    @Test fun partnerCardOnAKnockedOutPartnerIsRefused() {
        val bal = twoVTwo(front = mapOf("cleric" to listOf("heal", "divine_shield"), "warrior" to listOf("guard_ally"), "mage" to listOf("mana_gift")), hp = mapOf("rogue" to 1))
        val room = ArenaRoom(bal, listOf("cleric", "rogue", "warrior", "mage"), 0)
        assertEquals(CastStatus.OK, room.cast(2, wire("cleave"), 1, 0))
        room.drainEvents()
        val before = room.view(0, 0)
        assertEquals(CastStatus.NO_TARGET, room.cast(0, wire("heal"), 1, 0))
        assertEquals(CastStatus.NO_TARGET, room.cast(0, wire("divine_shield"), 1, 0))
        assertEquals(before, room.view(0, 0)); assertTrue(room.drainEvents().isEmpty())
        // Guard Ally and Mana Gift need the partner: not myself, not an opponent.
        val other = ArenaRoom(bal, listOf("warrior", "mage", "cleric", "rogue"), 0)
        val start = listOf(other.view(0, 0), other.view(1, 0))
        assertEquals(CastStatus.NO_TARGET, other.cast(0, wire("guard_ally"), 0, 0))
        assertEquals(CastStatus.NO_TARGET, other.cast(0, wire("guard_ally"), 2, 0))
        assertEquals(CastStatus.NO_TARGET, other.cast(1, wire("mana_gift"), 3, 0))
        assertEquals(start, listOf(other.view(0, 0), other.view(1, 0))); assertTrue(other.drainEvents().isEmpty())
    }

    @Test fun partnerCardsIn1v1KeepTheirSelfForm() {
        val bal = twoVTwo(oneVOne = mapOf("cleric" to listOf("heal", "divine_shield"), "warrior" to listOf("guard_ally")))
        val room = ArenaRoom(bal, listOf("cleric", "warrior"), 0)
        assertEquals(CastStatus.OK, room.cast(1, wire("shatter_strike"), 0, 0))  // 15
        room.drainEvents()
        assertEquals(CastStatus.OK, room.cast(0, wire("heal"), 1, 0))            // aimed at the opponent: heals me
        assertEquals(300, hp(room, 0)[0])
        assertEquals(CastStatus.OK, room.cast(0, wire("divine_shield"), 1, 1_000))
        assertTrue(room.spectatorView(1_000).heroes[0].shielded); assertFalse(room.spectatorView(1_000).heroes[1].shielded)
        assertEquals(listOf(ArenaRoomEvent.SelfCast(0, wire("heal")), ArenaRoomEvent.SelfCast(0, wire("divine_shield"))), room.drainEvents())
        assertEquals(CastStatus.NO_TARGET, room.cast(1, wire("guard_ally"), 0, 1_000))   // ally only: no partner in 1v1
        assertEquals(CastStatus.NO_TARGET, room.cast(1, wire("guard_ally"), 1, 1_000))
    }

    @Test fun holyNovaHitsBothOpponentsAndHealsBothTeammates() {
        val room = ArenaRoom(b, listOf("cleric", "warrior", "mage", "rogue"), 0)
        assertEquals(CastStatus.OK, room.cast(3, wire("exploit"), 1, 0))         // 30
        assertEquals(CastStatus.OK, room.cast(3, wire("backstab"), 1, 0))        // 14
        assertEquals(CastStatus.OK, room.cast(2, wire("firebolt"), 0, 0))        // 14
        assertEquals(CastStatus.OK, room.cast(2, wire("frost_lance"), 0, 0))     // 12 (no glow on the Cleric's ice)
        assertEquals(listOf(274, 376, 300, 250), hp(room, 0)); room.drainEvents()
        assertEquals(CastStatus.OK, room.cast(0, wire("holy_nova"), 2, 0))
        val hits = room.drainEvents()
        assertEquals(listOf(2, 3), hits.filterIsInstance<ArenaRoomEvent.Hit>().map { it.targetSlot })
        assertEquals(listOf(300, 418, 290, 240), hp(room, 0))                   // +30 (capped at 300) and +42: 10 % each
        assertEquals(ArenaRoomEvent.Assist(0, 1, wire("holy_nova"), healed = 42, power = 0, revived = false, shielded = false, guarded = false),
            hits.filterIsInstance<ArenaRoomEvent.Assist>().single())
    }

    // ---- Task 1 review fixes (phase 7, Task 2) ----

    @Test fun aGuardedHitNamesTheAimedHero() {
        val room = ArenaRoom(twoVTwo(front = mapOf("warrior" to listOf("guard_ally"))), listOf("warrior", "mage", "rogue", "cleric"), 0)
        assertEquals(CastStatus.OK, room.cast(0, wire("guard_ally"), 1, 0))
        room.drainEvents()
        assertEquals(CastStatus.OK, room.cast(2, wire("poison_dagger"), 1, 100))   // aimed at the Mage, the guard takes it
        val guarded = room.drainEvents().filterIsInstance<ArenaRoomEvent.Hit>().single()
        assertEquals(0, guarded.targetSlot); assertEquals(1, guarded.aimedSlot)
        assertEquals(CastStatus.OK, room.cast(2, wire("backstab"), 1, 200))        // no guard left: the Mage itself
        val plain = room.drainEvents().filterIsInstance<ArenaRoomEvent.Hit>().single()
        assertEquals(1, plain.targetSlot); assertEquals(1, plain.aimedSlot)
    }

    @Test fun anAllCardSkipsAHeroKnockedOutEarlierInTheSameCast() {
        // The Warrior (1 HP) guards the Mage; Holy Nova at the Mage lands on the guard and knocks it out, so the
        // Warrior gets no second strike of the same cast.
        val bal = twoVTwo(front = mapOf("warrior" to listOf("guard_ally")), hp = mapOf("warrior" to 1))
        val room = ArenaRoom(bal, listOf("cleric", "rogue", "mage", "warrior"), 0)
        assertEquals(CastStatus.OK, room.cast(3, wire("guard_ally"), 2, 0))
        room.drainEvents()
        assertEquals(CastStatus.OK, room.cast(0, wire("holy_nova"), 2, 0))
        val hit = room.drainEvents().filterIsInstance<ArenaRoomEvent.Hit>().single()
        assertEquals(3, hit.targetSlot); assertEquals(2, hit.aimedSlot); assertTrue(hit.knockedOut)
        assertEquals(listOf(300, 250, 300, 0), hp(room, 0)); assertNull(room.result)
    }

    @Test fun aRevivedGuardDoesNotGuardAgain() {
        val bal = twoVTwo(front = mapOf("warrior" to listOf("guard_ally"), "cleric" to listOf("revive")), hp = mapOf("warrior" to 8))
        val room = ArenaRoom(bal, listOf("warrior", "cleric", "mage", "rogue"), 0)
        assertEquals(CastStatus.OK, room.cast(0, wire("guard_ally"), 1, 0))     // the Warrior guards the Cleric
        assertEquals(CastStatus.OK, room.cast(3, wire("backstab"), 0, 0))       // the guard goes down
        assertEquals(CastStatus.OK, room.cast(1, wire("revive"), 0, 100))       // and comes back at 2 HP
        assertEquals(2, hp(room, 100)[0])
        assertFalse(room.spectatorView(100).heroes[1].guarded)
        room.drainEvents()
        assertEquals(CastStatus.OK, room.cast(2, wire("firebolt"), 1, 200))     // the Cleric takes it herself
        val hit = room.drainEvents().filterIsInstance<ArenaRoomEvent.Hit>().single()
        assertEquals(1, hit.targetSlot); assertEquals(1, hit.aimedSlot)
        assertEquals(listOf(2, 286), hp(room, 200).take(2))
    }

    @Test fun manaGiftReportsThePowerActuallyGained() {
        val bal = twoVTwo(front = mapOf("mage" to listOf("mana_gift")))
        val capped = ArenaRoom(bal, listOf("mage", "warrior", "rogue", "cleric"), 0)
        assertEquals(CastStatus.OK, capped.cast(0, wire("mana_gift"), 1, 3_000))   // the Warrior has 8 of 10: +2
        assertEquals(10_000, capped.view(1, 3_000).heroes[1].powerMilli)
        assertEquals(listOf(ArenaRoomEvent.Assist(0, 1, wire("mana_gift"), healed = 0, power = 2, revived = false, shielded = false, guarded = false)), capped.drainEvents())
        val full = ArenaRoom(bal, listOf("mage", "warrior", "rogue", "cleric"), 0)
        assertEquals(CastStatus.OK, full.cast(0, wire("mana_gift"), 1, 5_000))     // full bar: nothing gained
        assertEquals(0, full.drainEvents().filterIsInstance<ArenaRoomEvent.Assist>().single().power)
    }

    @Test fun aNonAttackAtAnOpponentIn2v2IsRefused() {
        val bal = twoVTwo(front = mapOf("cleric" to listOf("heal", "divine_shield"), "warrior" to listOf("shield_wall"), "rogue" to listOf("shadowstep")))
        val room = ArenaRoom(bal, listOf("warrior", "cleric", "mage", "rogue"), 0)
        val before = (0..3).map { room.view(it, 0) }
        assertEquals(CastStatus.NO_TARGET, room.cast(1, wire("heal"), 2, 0))          // allyOrSelf at an opponent
        assertEquals(CastStatus.NO_TARGET, room.cast(1, wire("divine_shield"), 3, 0))
        assertEquals(CastStatus.NO_TARGET, room.cast(0, wire("shield_wall"), 2, 0))   // self at an opponent
        assertEquals(CastStatus.NO_TARGET, room.cast(3, wire("shadowstep"), 0, 0))
        assertEquals(before, (0..3).map { room.view(it, 0) }); assertTrue(room.drainEvents().isEmpty())
        // At myself they are self-casts.
        assertEquals(CastStatus.OK, room.cast(0, wire("shield_wall"), 0, 0))
        assertEquals(CastStatus.OK, room.cast(1, wire("divine_shield"), 1, 0))
        assertEquals(listOf(ArenaRoomEvent.SelfCast(0, wire("shield_wall")), ArenaRoomEvent.SelfCast(1, wire("divine_shield"))), room.drainEvents())
    }

    /** Phase 7 Task 4: a team's HP share is its HP sum over its max-HP sum (what TIME_HP compares), not the mean of shares. */
    @Test fun teamShareIsTheSumOfHpOverTheSumOfMaxHp() {
        val room = ArenaRoom(twoVTwo(hp = mapOf("mage" to 1)), listOf("warrior", "cleric", "mage", "rogue"), 0)
        assertEquals(1000, room.teamShare(0)); assertEquals(1000, room.teamShare(1))
        assertEquals(CastStatus.OK, room.cast(0, wire("cleave"), 2, 0))   // the Mage (1 HP) is down, the Rogue full
        assertTrue(room.view(0, 0).heroes[2].knockedOut)
        assertEquals(250 * 1000 / 251, room.teamShare(1))                // 996, where the mean of shares says 500
        assertEquals(1000, room.teamShare(0))
    }

    @Test fun aNonAttackAtTheOpponentIn1v1IsStillASelfCast() {
        val bal = twoVTwo(oneVOne = mapOf("warrior" to listOf("shield_wall"), "cleric" to listOf("divine_shield")))
        val room = ArenaRoom(bal, listOf("warrior", "cleric"), 0)
        assertEquals(CastStatus.OK, room.cast(0, wire("shield_wall"), 1, 0))
        assertEquals(CastStatus.OK, room.cast(1, wire("divine_shield"), 0, 0))
        val v = room.spectatorView(0)
        assertTrue(v.heroes[0].shielded); assertTrue(v.heroes[1].shielded)
        assertEquals(listOf(ArenaRoomEvent.SelfCast(0, wire("shield_wall")), ArenaRoomEvent.SelfCast(1, wire("divine_shield"))), room.drainEvents())
    }
}
