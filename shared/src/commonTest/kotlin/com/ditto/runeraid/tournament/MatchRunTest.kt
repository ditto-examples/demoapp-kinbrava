package com.ditto.runeraid.tournament

import com.ditto.runeraid.rules.ArenaRoomEnd
import com.ditto.runeraid.rules.ArenaRoomEvent
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CastStatus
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
}
