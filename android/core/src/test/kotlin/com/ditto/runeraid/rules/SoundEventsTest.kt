package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The rules events the Raid sounds hang on: they decode from the shared C++ room's JSON. */
class SoundEventsTest {
    private val b = Balance.default

    @Test
    fun roomStartedDecodes() {
        val room = RaidRoom(b, 1)
        room.addPlayer("a", "mage", 0)
        room.drainEvents()
        room.startRoom(0)
        val started = room.drainEvents().filterIsInstance<RaidEvent.RoomStarted>().single()
        assertEquals(RaidEvent.RoomStarted(0, "normal", room.wing, true), started)
    }

    @Test
    fun castLandedDecodes() {
        val room = RaidRoom(b, 1)
        room.addPlayer("a", "mage", 0)
        room.startRoom(0)
        room.setMonsterHpForTest(0, 1)
        room.drainEvents()
        val card = b.card("firebolt")
        assertTrue(room.cast("a", card.wireId, 0, 0).ok)
        val events = room.drainEvents()
        val died = events.indexOfFirst { it is RaidEvent.MonsterDied }
        val landed = events.indexOfFirst { it is RaidEvent.CastLanded }
        assertTrue(died in 0 until landed, "MonsterDied comes before CastLanded: $events")
        assertEquals(RaidEvent.MonsterDied(0, "a", "card"), events[died])
        val l = events[landed] as RaidEvent.CastLanded
        assertEquals("a", l.byId)
        assertEquals(card.wireId, l.cardWireId)
        assertEquals("fire", l.element)
        assertTrue(l.attack && !l.heal && l.kills >= 1)
    }
}
