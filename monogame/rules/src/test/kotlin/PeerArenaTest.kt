package com.ditto.runeraid.desktop

import com.ditto.runeraid.proto.*
import com.ditto.runeraid.rules.ArenaEndRules
import com.ditto.runeraid.rules.Balance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PeerArenaTest {
    @Test fun lateEndReplacesUnconfirmedResultExactlyOnce() {
        val reports = mutableListOf<TourneyMatch>()
        val rules = PeerArena("MAGE", "mage", "cleric", true) { e -> e.tourney_match?.let(reports::add) }
        val start = Balance.default.arena.countdownMs
        val end = start + Balance.default.arena.matchMs
        val reconnect = end + ArenaEndRules.GIVE_UP_MS
        rules.update(0, listOf(Envelope(arena_hello = ArenaHello(match_id = "MAGE", protocol_version = 13))))
        rules.update(start, emptyList())
        rules.update(end, emptyList())
        rules.update(reconnect - 1, emptyList())
        assertEquals(0, reports.size)
        rules.update(reconnect, emptyList())
        rules.update(reconnect + 50, emptyList())
        assertNull(reports.single().outcome)
        assertEquals(TourneyPhase.TOURNEY_PHASE_FINISHED, reports.single().phase)
        val late = Envelope(arena_ko = ArenaKo(standing = true, hp_per_mille = 1000, at_ms = Balance.default.arena.matchMs.toInt()))
        rules.update(reconnect + 1000, listOf(late))
        rules.update(reconnect + 1050, listOf(late))
        assertEquals(2, reports.size)
        assertNotNull(reports.last().outcome)
    }

    private class Match {
        val start = Balance.default.arena.countdownMs
        val output = mutableListOf<Envelope>()
        val rules = PeerArena("MAGE", "mage", "cleric", true, output::add)

        init {
            rules.update(0, listOf(Envelope(arena_hello = ArenaHello(match_id = "MAGE", protocol_version = 13))))
            rules.update(start, emptyList())
        }

        fun state() = output.mapNotNull { it.tourney_state }.last()
    }

    @Test fun standingOpponentOwnsItsEndEvenWhenTheWitnessDisagrees() {
        val match = Match()
        val end = match.start + Balance.default.arena.matchMs
        match.rules.update(end, listOf(Envelope(arena_ko = ArenaKo(
            standing = true, hp_per_mille = 900, at_ms = Balance.default.arena.matchMs.toInt()))))
        assertEquals(0, match.output.single { it.tourney_match != null }.tourney_match!!.outcome!!.winner_slot)
    }

    @Test fun remoteStateExposesCurrentWeaknessAndKnockout() {
        val match = Match()
        val lit = ArenaState(hp = 120, max_hp = 300, glow = Element.ELEMENT_ICE)
        match.rules.update(match.start + 100, listOf(Envelope(arena_state = lit)))
        val opponent = match.state().heroes[1]
        assertEquals(true, opponent.glowing)
        assertEquals("ice", opponent.weakness)
        assertEquals(false, opponent.knocked_out)
        match.rules.update(match.start + 200, listOf(Envelope(arena_state = lit.copy(
            hp = 0, glow = Element.ELEMENT_UNSPECIFIED, knocked_out = true))))
        val down = match.state().heroes[1]
        assertEquals(false, down.glowing)
        assertEquals("", down.weakness)
        assertEquals(true, down.knocked_out)
    }

    @Test fun doubleKnockoutsRestoreWinnerHealthAndRemoveLosingBlowFromTotals() {
        for (localWins in listOf(false, true)) {
            val match = Match()
            var now = match.start + 10_000
            val card = match.state().hand.first { Balance.default.cardByWireId(it)!!.isAttack }
            val cast = TourneyCast(cast_id = 1, card_id = card, target_slot = 1)
            match.rules.update(now, listOf(Envelope(tourney_cast = cast)))
            assertEquals(1, match.output.single { it.arena_cast != null }.arena_cast!!.cast_id)
            // A blow is in flight from both fighters. Let our incoming blows reach knockout first.
            var id = 0
            while (match.output.none { it.arena_ko != null }) {
                check(++id < 100)
                now += 100
                match.rules.update(now, listOf(Envelope(arena_cast = ArenaCast(
                    cast_id = id, card_id = card, multiplier = 1f, at_ms = (now - match.start).toInt(), log_seq = id))))
            }
            assertEquals(true, match.state().heroes[0].knocked_out)
            val theirDeath = now + if (localWins) -1 else 1
            match.rules.update(now + 5, listOf(
                Envelope(arena_hit = ArenaHit(cast_id = 1, hp_change = -22, knocked_out = true)),
                Envelope(arena_ko = ArenaKo(hlc = HlcStamp(ms = theirDeath), log_seq = id + 1))))
            val outcome = match.output.single { it.tourney_match != null }.tourney_match!!.outcome!!
            assertEquals(if (localWins) 0 else 1, outcome.winner_slot)
            assertEquals(if (localWins) 22 else 0, outcome.damage_dealt[0])
            assertEquals(localWins, outcome.hp_per_mille[0] > 0)
            // The C# writer reads raw HP from the state that immediately precedes this result.
            assertEquals(localWins, match.state().heroes[0].hp > 0)
            assertEquals(!localWins, match.state().heroes[0].knocked_out)
        }
    }
}
