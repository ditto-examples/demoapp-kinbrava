package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The host ends a raid (End raid): the room stands still until Back to lobby. */
class EndRaidTest {
    private val b = Balance.default

    private fun room(): RaidRoom = RaidRoom(b, seed = 3).apply {
        addPlayer("a", "warrior", 0)
        startRoom(0)
    }

    @Test fun nothingCanBeCastAfterTheHostEndsTheRaid() {
        val r = room()
        r.end()
        val card = r.view(10_000).players.single().hand.first()
        assertEquals(CastStatus.INVALID, r.cast("a", card, 10_000).status)
        assertTrue(r.ended)
    }

    @Test fun monstersStopAfterTheHostEndsTheRaid() {
        val r = room()
        r.end()
        r.drainEvents()
        r.tick(60_000)
        assertTrue(r.drainEvents().none { it is RaidEvent.MonsterAttack })
        assertEquals(r.view(0).players.single().maxHp, r.view(60_000).players.single().hp)
    }

    @Test fun backToTheLobbyOpensTheTableAgain() {
        val r = room()
        r.end()
        r.reset(1_000)
        assertFalse(r.ended)
        r.startRoom(1_000)
        val card = r.view(2_000).players.single().hand.first()
        assertEquals(CastStatus.OK, r.cast("a", card, 2_000).status)
    }
}
