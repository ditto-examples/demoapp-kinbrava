package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArenaRoomTest {
    /** The file's numbers with no `tournament` overrides: a no-op while that section is empty, kept so these tests stay on today's Arena numbers if overrides return. */
    private val b = Balance.default.copy(tournament = TournamentBalance())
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
}
