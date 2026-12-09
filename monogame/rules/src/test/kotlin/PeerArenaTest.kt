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
}
