package com.ditto.runeraid.tournament

import com.ditto.runeraid.rules.ArenaRoomEnd
import com.ditto.runeraid.rules.ArenaRoomEvent
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CardOverride
import com.ditto.runeraid.rules.CastStatus
import com.ditto.runeraid.rules.TournamentBalance
import com.ditto.runeraid.rules.TwoVTwoBalance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MatchRunTest {
    private val balance = Balance.default

    private fun casterOf(e: ArenaRoomEvent): Int? = when (e) {
        is ArenaRoomEvent.SelfCast -> e.slot
        is ArenaRoomEvent.Hit -> e.casterSlot
        else -> null
    }

    @Test fun aBotCastsAtMostEveryBotCastMs() {
        val run = MatchRun(balance, listOf("warrior", "mage"), botSlots = setOf(0, 1), startMs = 1_000)
        val casts = IntArray(2)
        var now = 1_000L
        while (now <= 11_000L) {
            run.tick(now)
            run.drainEvents().forEach { e -> casterOf(e)?.let { casts[it]++ } }
            now += 100
        }
        assertTrue(casts[0] <= 7 && casts[1] <= 7, "casts per slot: ${casts.toList()}")
        assertTrue(casts.sum() > 0, "the bots never cast")
        assertEquals(1_500L, MatchRun.BOT_CAST_MS)
    }

    @Test fun aBotSlotRefusesACastFromAPhone() {
        val run = MatchRun(balance, listOf("warrior", "mage"), botSlots = setOf(1), startMs = 0)
        val hand = run.view(1, 0).heroes[1].hand
        assertTrue(hand.isNotEmpty())
        assertEquals(CastStatus.INVALID, run.cast(1, hand.first(), 0, 20_000))
        // the person's slot still casts as the room decides (not refused for being a person)
        val mine = run.view(0, 20_000).heroes[0].hand.first()
        assertTrue(run.cast(0, mine, 1, 20_000) != CastStatus.INVALID)
    }

    @Test fun aCastBeforeStartIsRefused() {
        val run = MatchRun(balance, listOf("warrior", "mage"), botSlots = emptySet(), startMs = 10_000)
        val card = run.view(0, 9_000).heroes[0].hand.first()
        assertEquals(CastStatus.INVALID, run.cast(0, card, 1, 9_999))
        assertTrue(run.drainEvents().isEmpty(), "a refused cast emits nothing")
        // from startMs on, the room decides
        assertTrue(run.cast(0, card, 1, 10_000) != CastStatus.INVALID)
    }

    @Test fun twoBotsFinishAMatch() {
        val run = MatchRun(balance, listOf("warrior", "mage"), botSlots = setOf(0, 1), startMs = 0)
        val end = balance.forTournament().arena.matchMs + 1
        var now = 0L
        assertNull(run.result)
        while (now < end) { now = minOf(now + 100, end); run.tick(now) }
        assertNotNull(run.result)
        assertTrue(run.drainEvents().any { it is ArenaRoomEvent.Finished })
        assertNotNull(run.spectatorView(now).result)
    }
    /** Phase 6 Task 2: a host FORFEIT of a live match ends the room at once: the other slot wins, how FORFEIT. */
    @Test fun forfeitEndsTheMatchAtOnce() {
        val run = MatchRun(balance, listOf("warrior", "mage"), botSlots = setOf(1), startMs = 0)
        run.tick(2_000)
        assertNull(run.result)
        run.forfeit(1, 2_100)
        assertEquals(0, run.result?.winnerTeam)
        assertEquals(ArenaRoomEnd.FORFEIT, run.result?.how)
        assertTrue(run.drainEvents().any { it is ArenaRoomEvent.Finished })
        val card = run.view(0, 2_200).heroes[0].hand.first()
        assertEquals(CastStatus.INVALID, run.cast(0, card, 1, 2_200))      // play has stopped
    }

    /** Phase 7 Task 4: a staff FORFEIT of a 2v2 team ends the room for the whole team, and the team share is the room's. */
    @Test fun forfeitTeamIn2v2EndsTheMatchForTheWholeTeam() {
        val run = MatchRun(balance, listOf("warrior", "cleric", "mage", "rogue"), botSlots = emptySet(), startMs = 0)
        assertEquals(listOf(1000, 1000), listOf(run.teamShare(0), run.teamShare(1)))
        run.forfeitTeam(1, 500)
        assertEquals(0, run.result?.winnerTeam)
        assertEquals(ArenaRoomEnd.FORFEIT, run.result?.how)
        val again = MatchRun(balance, listOf("warrior", "cleric", "mage", "rogue"), botSlots = emptySet(), startMs = 0)
        again.forfeitTeam(0, 500)
        assertEquals(1, again.result?.winnerTeam)
        val bad = MatchRun(balance, listOf("warrior", "mage"), botSlots = emptySet(), startMs = 0)
        bad.forfeitTeam(2, 500)
        assertNull(bad.result)                                          // no such team: nothing changes
    }

    /** Phase 7: four bots finish a 2v2 match; every hit lands on the other team, every assist on the caster's partner. */
    @Test fun matchRunPlaysA2v2BotMatchToAnEnd() {
        val run = MatchRun(balance, listOf("warrior", "cleric", "mage", "rogue"), botSlots = setOf(0, 1, 2, 3), startMs = 0)
        val end = balance.forTwoVTwo().arena.matchMs + 1
        val events = mutableListOf<ArenaRoomEvent>()
        var now = 0L
        while (now < end && run.result == null) { now = minOf(now + 100, end); run.tick(now); events += run.drainEvents() }
        assertNotNull(run.result)
        assertEquals(4, run.result!!.hpPerMille.size)
        val team = { slot: Int -> if (slot < 2) 0 else 1 }
        val hits = events.filterIsInstance<ArenaRoomEvent.Hit>()
        assertTrue(hits.isNotEmpty())
        assertTrue(hits.all { team(it.casterSlot) != team(it.targetSlot) }, "a hit on the caster's own team")
        assertTrue(events.filterIsInstance<ArenaRoomEvent.Assist>().all { it.targetSlot == (it.casterSlot xor 1) })
        assertTrue(events.any { it is ArenaRoomEvent.Finished })
    }

    /**
     * A 2v2 bot reads the numbers the room plays (`forTwoVTwo()`), not the file's 1v1 ones: with Divine Shield at cost 4
     * in 2v2, a bot Cleric at 3 power doesn't pick it (the room would refuse it and the bot would lose its turn); at 4
     * power, a second later, it shields its glowing partner.
     */
    @Test fun a2v2BotPicksWithTheRoomsNumbers() {
        val b = balance.copy(
            power = balance.power.copy(start = 3),
            effects = balance.effects.copy(quickWeight = 0),
            tournament = TournamentBalance(),
            twoVTwo = TwoVTwoBalance(cards = mapOf("divine_shield" to CardOverride(cost = 4)), arenaReviveHpPct = 25),
            classes = balance.classes.map { c -> if (c.id == "cleric") c.copy(arena2v2Deck = listOf("divine_shield") + (c.arena2v2Deck - "divine_shield")) else c },
        )
        val run = MatchRun(b, listOf("cleric", "rogue", "warrior", "mage"), botSlots = setOf(0), startMs = 0)
        run.tick(0)                                                  // 3 power: Divine Shield costs 4 here, so no pick
        assertTrue(run.drainEvents().isEmpty())
        assertEquals(3_000, run.view(0, 0).heroes[0].powerMilli)
        run.tick(1_000)                                              // 4 power: the turn wasn't burnt, the shield goes on the Rogue
        assertEquals(listOf(ArenaRoomEvent.Assist(0, 1, b.card("divine_shield").wireId, healed = 0, power = 0, revived = false, shielded = true, guarded = false)),
            run.drainEvents())
    }
}
