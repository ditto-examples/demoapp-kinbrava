package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArenaRoomEndTest {
    /** The file's numbers with no `tournament` overrides: a no-op while that section is empty, kept so these tests stay on today's Arena numbers if overrides return. */
    /** The mechanics on the plain Arena numbers: no `tournament` or `twoVTwo` overrides (the file's tuned 2v2 numbers are the simulator's). */
    private val b = Balance.default.copy(tournament = TournamentBalance(), twoVTwo = TwoVTwoBalance(arenaReviveHpPct = Balance.default.twoVTwo.arenaReviveHpPct))
    private fun wire(id: String) = b.card(id).wireId

    /**
     * Cleric mirror. Slot 0: Smite and Radiant Mark at slot 1 (opening hand), which cycles Divine Shield in; Divine
     * Shield at 3 s. Slot 1: Smite at slot 0, which the shield blocks (0 damage) and which cycles Heal in; Heal (30 %)
     * brings slot 1 back to full. Both end at full HP (1000 / 1000), slot 0 dealt 20, slot 1 dealt 0.
     */
    private fun clericMirrorWhereOnlySlot0DealtDamageAndBothEndFull(): ArenaRoom {
        val room = ArenaRoom(b, listOf("cleric", "cleric"), 0)
        assertEquals(CastStatus.OK, room.cast(0, wire("smite"), 1, 0))
        assertEquals(CastStatus.OK, room.cast(0, wire("radiant_mark"), 1, 0))
        assertEquals(CastStatus.OK, room.cast(0, wire("divine_shield"), 0, 3_000))
        assertEquals(CastStatus.OK, room.cast(1, wire("smite"), 0, 3_100))
        assertEquals(CastStatus.OK, room.cast(1, wire("heal"), 1, 3_100))
        val v = room.spectatorView(3_100)
        assertEquals(listOf(1000, 1000), v.heroes.map { it.hpPerMille })
        val hits = room.drainEvents().filterIsInstance<ArenaRoomEvent.Hit>()
        assertEquals(listOf(12, 8, 0), hits.map { it.damage }); assertTrue(hits.last().blocked)
        return room
    }

    /** [attacker] casts Poison Dagger at [target] at 0 ms (the Rogue's opening hand holds it) until [target] is poisoned. */
    private fun castUntilPoisoned(room: ArenaRoom, attacker: Int, target: Int) {
        var now = 0L
        while (!room.view(target, now).heroes[target].poisoned) {
            assertTrue(now < 10_000, "never poisoned")
            if (wire("poison_dagger") in room.view(attacker, now).heroes[attacker].hand) room.cast(attacker, wire("poison_dagger"), target, now)
            if (!room.view(target, now).heroes[target].poisoned) now += 500
        }
    }


    /** HP at which Poison Dagger (8 at once, then 4 for each of 3 ticks) leaves a hero alive for the poison to finish. */
    private val poisonWindow = 9..20

    /**
     * Rogue duels where each pair is attacker to target. Every 100 ms an attacker whose target is above [poisonWindow]
     * casts the first of Backstab (14), Exploit (30), Shadowstep or Bandage (a dodge and a heal, cast here to cycle
     * the other cards back into the hand) that leaves the target in or above the window. When every target is inside the window and every
     * attacker holds Poison Dagger with the power for it (every card here costs 3 or less; the attackers wait for 3 power), all the daggers go out at that same ms. Returns that ms.
     * [preferExploit]: attackers that try Exploit before Backstab (they end with the target at another HP, so with another damage total).
     */
    private fun rogueDaggersWhenEveryTargetIsInThePoisonWindow(room: ArenaRoom, pairs: List<Pair<Int, Int>>, preferExploit: Set<Int> = emptySet()): Long {
        val dagger = wire("poison_dagger")
        var now = 0L
        while (true) {
            assertTrue(now < b.arena.matchMs, "never reached the poison window")
            val views = pairs.associate { (a, t) -> a to room.view(a, now) }
            val targetHp = pairs.associate { (a, t) -> a to views.getValue(a).heroes[t].hp }
            if (pairs.all { (a, _) -> targetHp.getValue(a) in poisonWindow }) {
                if (pairs.all { (a, _) -> dagger in views.getValue(a).heroes[a].hand && views.getValue(a).heroes[a].powerMilli >= b.card("poison_dagger").cost * 1000 }) {
                    for ((a, t) in pairs) assertEquals(CastStatus.OK, room.cast(a, dagger, t, now))
                    return now
                }
            } else {
                for ((a, t) in pairs) {
                    if (targetHp.getValue(a) <= poisonWindow.last) continue
                    val v = views.getValue(a).heroes[a]
                    val card = (if (a in preferExploit) listOf("exploit", "backstab", "shadowstep", "bandage") else listOf("backstab", "exploit", "shadowstep", "bandage")).map { b.card(it) }
                        .filter { it.wireId in v.hand && v.powerMilli >= 3_000 }
                        .firstOrNull { targetHp.getValue(a) - (if (it.alwaysWeakness) it.damage * b.weakness.multiplier else it.damage) >= poisonWindow.first }
                    if (card != null) assertEquals(CastStatus.OK, room.cast(a, card.wireId, t, now))
                }
            }
            now += 100
        }
    }

    @Test fun aKnockoutEndsTheMatch() {
        val room = ArenaRoom(b, listOf("warrior", "rogue"), 0)
        var now = 0L
        while (room.result == null && now < b.arena.matchMs) {           // only the warrior attacks
            now += 500
            val hand = room.view(0, now).heroes[0].hand
            hand.firstOrNull { b.cardByWireId(it)!!.isAttack }?.let { room.cast(0, it, 1, now) }
        }
        val r = room.result!!
        assertEquals(0, r.winnerTeam); assertEquals(ArenaRoomEnd.KNOCKOUT, r.how); assertEquals(0, r.hpPerMille[1])
        val events = room.drainEvents()
        assertEquals(1, events.count { it is ArenaRoomEvent.Finished })
        assertTrue(events.indexOfFirst { it is ArenaRoomEvent.KnockedOut } < events.indexOfFirst { it is ArenaRoomEvent.Finished })
    }

    @Test fun atTheTimeLimitTheHigherShareWins() {
        val room = ArenaRoom(b, listOf("warrior", "mage"), 0)
        val attack = room.view(1, 0).heroes[1].hand.first { b.cardByWireId(it)!!.isAttack }
        room.cast(1, attack, 0, 0)                                        // the mage scratches the warrior once
        room.tick(b.arena.matchMs - 1); assertNull(room.result)
        room.tick(b.arena.matchMs)
        assertEquals(1, room.result!!.winnerTeam); assertEquals(ArenaRoomEnd.TIME_HP, room.result!!.how)
        assertEquals(0L, room.spectatorView(b.arena.matchMs + 5_000).remainingMs)
    }

    @Test fun nobodyPlayedMeansReplay() {
        val room = ArenaRoom(b, listOf("mage", "mage"), 0)
        room.tick(b.arena.matchMs)
        assertEquals(ArenaRoomResult(null, ArenaRoomEnd.REPLAY, listOf(1000, 1000), listOf(0, 0), b.arena.matchMs), room.result)
    }

    @Test fun equalShareGoesToTheDamageDealt() {
        // Mirror match: slot 0 hits once and slot 1's heal brings it back to full, or both end at full after
        // slot 0's hit was healed. Build it with real cards from balance.json (Cleric: an attack, then a self heal).
        val room = clericMirrorWhereOnlySlot0DealtDamageAndBothEndFull()
        room.tick(b.arena.matchMs)
        assertEquals(0, room.result!!.winnerTeam); assertEquals(ArenaRoomEnd.TIME_DAMAGE, room.result!!.how)
    }

    @Test fun atTheTimeLimitWithEqualSharesPoisonDamageDecides() {
        // Poison is damage (user decision 2026-11-26). Rogue (slot 0) against Cleric (slot 1), both at full HP at the end.
        // 2.5 s (the Cleric's poison glow is dark): Poison Dagger 8 + 3 ticks of 4 (3.5, 4.5, 5.5 s); the Cleric's Smite 12.
        // The Rogue cycles Shadowstep to reach Bandage (15 % of 250) and heals back to full; the Cleric heals (30 %) at 6 s.
        // Without poison the Rogue dealt 8 against 12; with it 20 against 12, so the Rogue's team wins on damage.
        val room = ArenaRoom(b, listOf("rogue", "cleric"), 0)
        assertEquals(CastStatus.OK, room.cast(0, wire("poison_dagger"), 1, 2_500))
        assertEquals(CastStatus.OK, room.cast(1, wire("smite"), 0, 2_500))
        assertEquals(CastStatus.OK, room.cast(0, wire("shadowstep"), 0, 2_600))
        assertEquals(CastStatus.OK, room.cast(0, wire("bandage"), 0, 3_000))
        room.tick(5_600)
        assertEquals(280, room.spectatorView(5_600).heroes[1].hp)
        assertEquals(CastStatus.OK, room.cast(1, wire("heal"), 1, 6_000))
        room.tick(b.arena.matchMs)
        val r = room.result!!
        assertEquals(listOf(1000, 1000), r.hpPerMille)
        assertEquals(ArenaRoomEnd.TIME_DAMAGE, r.how); assertEquals(0, r.winnerTeam)
        assertEquals(listOf(20, 12), r.damageDealt)
    }

    @Test fun theResultsDamageDealtIncludesPoisonCreditedToThePoisoner() {
        val room = ArenaRoom(b, listOf("rogue", "mage"), 0)
        castUntilPoisoned(room, attacker = 0, target = 1)
        room.tick(20_000)
        room.forfeit(team = 1, nowMs = 20_000)
        val events = room.drainEvents()
        val hits = events.filterIsInstance<ArenaRoomEvent.Hit>().filter { it.casterSlot == 0 }.sumOf { it.damage }
        val poison = events.filterIsInstance<ArenaRoomEvent.Poison>().filter { it.slot == 1 }.sumOf { it.damage }
        assertTrue(poison > 0)
        assertEquals(listOf(hits + poison, 0), room.result!!.damageDealt)
    }

    @Test fun nothingChangesAfterTheEnd() {                      // Review Focus 4
        val room = ArenaRoom(b, listOf("warrior", "mage"), 0)
        room.forfeit(team = 1, nowMs = 5_000)
        val r = room.result!!
        assertEquals(0, r.winnerTeam); assertEquals(ArenaRoomEnd.FORFEIT, r.how); assertEquals(5_000, r.endedAtMs)
        room.drainEvents()
        val final = room.spectatorView(5_000)
        val attack = room.view(0, 5_000).heroes[0].hand.first { b.cardByWireId(it)!!.isAttack }
        assertEquals(CastStatus.INVALID, room.cast(0, attack, 1, 6_000))
        room.forfeit(0, 7_000); room.tick(b.arena.matchMs + 1)
        assertEquals(r, room.result); assertEquals(final, room.spectatorView(999_999)); assertTrue(room.drainEvents().isEmpty())
    }

    @Test fun aCastAtAKnockedOutHeroIsRefusedAndCostsNothing() {   // Review Focus 4
        // In 1v1 a knockout ends the match at once, so a cast at the knocked-out hero meets "after the end" first: INVALID.
        val room = ArenaRoom(b, listOf("warrior", "rogue"), 0)
        var now = 0L
        while (room.result == null && now < b.arena.matchMs) {
            now += 500
            room.view(0, now).heroes[0].hand.firstOrNull { b.cardByWireId(it)!!.isAttack }?.let { room.cast(0, it, 1, now) }
        }
        assertTrue(room.spectatorView(now).heroes[1].knockedOut)
        room.drainEvents()
        val before = room.view(0, now + 10_000)                               // power full again if it were still running
        for (card in before.heroes[0].hand) assertEquals(CastStatus.INVALID, room.cast(0, card, 1, now + 10_000))
        assertEquals(before, room.view(0, now + 10_000)); assertTrue(room.drainEvents().isEmpty())
    }

    @Test fun aClockThatStepsBackIsHeldStill() {                 // Review Focus 5
        val room = ArenaRoom(b, listOf("warrior", "mage"), 0)
        room.tick(10_000)
        val at10 = room.spectatorView(10_000)
        assertEquals(at10, room.spectatorView(4_000))                     // earlier time: same as the last seen
        val attack = room.view(0, 3_000).heroes[0].hand.first { b.cardByWireId(it)!!.isAttack }
        assertEquals(CastStatus.OK, room.cast(0, attack, 1, 3_000))       // lands at 10 000
        room.tick(b.arena.matchMs); val r = room.result!!
        room.tick(0); assertEquals(r, room.result)
    }

    @Test fun poisonTicksAreEventsAndCanKnockOut() {
        // Rogue poisons, then nobody acts: Poison events arrive from tick(), each with the damage ArenaHero.tick returned.
        val room = ArenaRoom(b, listOf("rogue", "mage"), 0)
        castUntilPoisoned(room, attacker = 0, target = 1)
        room.drainEvents(); val hp = room.view(1, 20_000).heroes[1].hp
        val poison = room.drainEvents().filterIsInstance<ArenaRoomEvent.Poison>()
        assertTrue(poison.isNotEmpty()); assertTrue(poison.all { it.slot == 1 })
        assertEquals(hp, room.spectatorView(20_000).heroes[1].hp)
    }

    @Test fun aPoisonTickThatKnocksOutTheLastHeroEndsTheMatchAsAKnockout() {
        // Slot 0 (Rogue) works the idle Warrior down to the poison window, then Poison Dagger: the dagger itself
        // leaves slot 1 alive, a poison tick inside tick() knocks it out.
        val room = ArenaRoom(b, listOf("rogue", "warrior"), 0)
        val at = rogueDaggersWhenEveryTargetIsInThePoisonWindow(room, listOf(0 to 1))
        assertNull(room.result)
        val afterDagger = room.spectatorView(at).heroes[1]
        assertTrue(afterDagger.hp > 0 && afterDagger.poisoned)
        room.drainEvents()
        room.tick(at + 3 * b.effects.poisonTickMs)
        val r = room.result!!
        assertEquals(0, r.winnerTeam); assertEquals(ArenaRoomEnd.KNOCKOUT, r.how); assertEquals(0, r.hpPerMille[1])
        val events = room.drainEvents()
        assertTrue(events.filterIsInstance<ArenaRoomEvent.Poison>().all { it.slot == 1 } && events.any { it is ArenaRoomEvent.Poison })
        assertTrue(events.none { it is ArenaRoomEvent.Hit })                      // no blow knocked it out
        assertEquals(listOf(1), events.filterIsInstance<ArenaRoomEvent.KnockedOut>().map { it.slot })
        assertTrue(events.indexOfFirst { it is ArenaRoomEvent.KnockedOut } < events.indexOfFirst { it is ArenaRoomEvent.Finished })
        assertEquals(1, events.count { it is ArenaRoomEvent.Finished })
    }

    @Test fun bothTeamsDownInOneTickWithEqualDamageDealtIsAReplayNotATimeLimitEnd() {
        // Rogue mirror, both poisoned at the same ms with the same damage dealt. One tick() lands both knockouts, the events
        // don't say who went first, so the damage comparison decides: equal -> how = REPLAY, no winner (before the time limit).
        val room = ArenaRoom(b, listOf("rogue", "rogue"), 0)
        val at = rogueDaggersWhenEveryTargetIsInThePoisonWindow(room, listOf(0 to 1, 1 to 0))
        assertNull(room.result)
        room.drainEvents()
        room.tick(at + 3 * b.effects.poisonTickMs)
        val r = room.result!!
        assertNull(r.winnerTeam); assertEquals(ArenaRoomEnd.REPLAY, r.how); assertEquals(listOf(0, 0), r.hpPerMille)
        assertTrue(r.endedAtMs < b.arena.matchMs)
        assertEquals(r.damageDealt[0], r.damageDealt[1])
        val events = room.drainEvents()
        assertEquals(listOf(0, 1), events.filterIsInstance<ArenaRoomEvent.KnockedOut>().map { it.slot })
        assertEquals(1, events.count { it is ArenaRoomEvent.Finished })
    }

    @Test fun bothTeamsDownInOneTickGoToTheDamageDealtAndAreReportedAsTimeDamage() {
        // As above, but slot 1 spends Exploit first, so the two end with different damage totals (250 and 324, poison ticks
        // included since 2026-11-26; 246 and 312 before): the match is won by slot 1's team,
        // with how = TIME_DAMAGE although neither the time limit nor a single knockout was reached.
        val room = ArenaRoom(b, listOf("rogue", "rogue"), 0)
        val at = rogueDaggersWhenEveryTargetIsInThePoisonWindow(room, listOf(0 to 1, 1 to 0), preferExploit = setOf(1))
        room.drainEvents()
        room.tick(at + 3 * b.effects.poisonTickMs)
        val r = room.result!!
        assertEquals(listOf(0, 0), r.hpPerMille); assertTrue(r.endedAtMs < b.arena.matchMs)
        assertEquals(ArenaRoomEnd.TIME_DAMAGE, r.how)
        assertEquals(listOf(250, 324), r.damageDealt); assertEquals(1, r.winnerTeam)   // both are down; the one that dealt more wins
    }

    // ---- 2v2 (phase 7) ----

    private fun withHp(hp: Map<String, Int>) = b.copy(classes = b.classes.map { c -> c.copy(arenaHp = hp[c.id] ?: c.arenaHp) })

    @Test fun aTeamIsOutOnlyWhenBothHeroesAreDown() {
        val room = ArenaRoom(withHp(mapOf("mage" to 1, "rogue" to 1)), listOf("warrior", "cleric", "mage", "rogue"), 0)
        assertEquals(CastStatus.OK, room.cast(0, wire("cleave"), 2, 0))
        assertTrue(room.spectatorView(0).heroes[2].knockedOut)
        assertNull(room.result)                                                 // the Rogue still stands
        room.tick(10_000); assertNull(room.result)
        assertEquals(CastStatus.OK, room.cast(0, wire("shatter_strike"), 3, 10_000))
        val r = room.result!!
        assertEquals(0, r.winnerTeam); assertEquals(ArenaRoomEnd.KNOCKOUT, r.how); assertEquals(4, r.hpPerMille.size)
    }

    @Test fun timeOutUsesTeamHpShare() {
        // Team 0 has a hero down but keeps 420 of 421 HP; team 1 keeps 490 of 550: team 0 wins on the share.
        val room = ArenaRoom(withHp(mapOf("mage" to 1)), listOf("warrior", "mage", "cleric", "rogue"), 0)
        assertEquals(CastStatus.OK, room.cast(3, wire("backstab"), 1, 0))
        assertEquals(CastStatus.OK, room.cast(0, wire("flame_brand"), 3, 0))     // fire glows on the Rogue: 60
        room.tick(b.arena.matchMs - 1); assertNull(room.result)
        room.tick(b.arena.matchMs)
        val r = room.result!!
        assertEquals(0, r.winnerTeam); assertEquals(ArenaRoomEnd.TIME_HP, r.how)
        assertEquals(listOf(1000, 0, 1000, 760), r.hpPerMille)
    }
}
