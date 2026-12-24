package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HandTest {
    @Test
    fun holdsTheFirstFourAndCyclesPlayedCardsToTheBottom() {
        val hand = Hand.deal(listOf("a", "b", "c", "d", "e"), 4)
        assertEquals(listOf("a", "b", "c", "d"), hand.held)
        val after = hand.play("b")
        assertEquals(listOf("a", "c", "d", "e"), after.held)
        assertEquals(listOf("a", "c", "d", "e", "b"), after.order)
    }

    @Test
    fun aDeckSmallerThanTheHandHoldsEverything() {
        val hand = Hand.deal(listOf("a", "b", "c"), 4)
        assertEquals(listOf("a", "b", "c"), hand.held)
        assertEquals(listOf("b", "c", "a"), hand.play("a").held)
    }
}

class RaidRoomTest {
    private val b = scriptedHands
    private fun wire(id: String) = b.card(id).wireId

    private fun room(vararg players: Pair<String, String>): RaidRoom =
        RaidRoom(b, seed = 1).apply {
            players.forEach { (id, cls) -> addPlayer(id, cls, 0) }
            startRoom(0)
        }

    @Test
    fun monsterIsScaledForThePlayersSeatedAtRoomStart() {
        // A grunt's HP × (hpBase + hpPerPlayer × players), × the default difficulty's (Normal) hpPct.
        val normal = b.difficulties.getValue(Difficulty.NORMAL)
        fun hpOf(wireId: Int, players: Int): Int {
            val pct = normal.hpPct * (normal.partyHpPct[players] ?: 100) / 100
            return Scaling.monsterHp(b.monsters.first { it.wireId == wireId }.hp, players, b.scaling) * pct / 100
        }
        assertTrue(room("w" to "warrior", "m" to "mage").view(0).monsters.all { it.maxHp == hpOf(it.wireId, 2) })
        val solo = room("w" to "warrior").view(0).monster!!
        assertEquals(hpOf(solo.wireId, 1), solo.maxHp)
        assertTrue(hpOf(solo.wireId, 2) > hpOf(solo.wireId, 1))
    }

    @Test
    fun handsComeFromTheClassDeck() {
        val v = room("w" to "warrior", "m" to "mage").view(0)
        assertEquals(listOf(101, 102, 104, 103), v.players.first { it.id == "w" }.hand)
        assertEquals(listOf(201, 202, 203, 204), v.players.first { it.id == "m" }.hand)
    }

    @Test
    fun castingSpendsPowerAndCyclesTheHand() {
        val r = room("m" to "mage")
        val out = r.cast("m", wire("frost_lance"), 0)
        assertEquals(CastStatus.OK, out.status)
        val me = r.view(0).players.single()
        assertEquals(2_000, me.powerMilli) // 5 − 3
        assertEquals(listOf(201, 203, 204, 205), me.hand)
    }

    @Test
    fun noPowerIsRejectedWithoutSpendingOrCycling() {
        val r = room("m" to "mage")
        assertEquals(CastStatus.NO_POWER, r.cast("m", wire("blizzard"), 0).status) // costs 6, has 5
        val me = r.view(0).players.single()
        assertEquals(5_000, me.powerMilli)
        assertEquals(listOf(201, 202, 203, 204), me.hand)
        assertEquals(CastStatus.OK, r.cast("m", wire("blizzard"), 1_000).status) // refilled to 6
    }

    @Test
    fun cardsNotInYourHandOrUnknownAreInvalid() {
        val r = room("w" to "warrior", "m" to "mage")
        assertEquals(CastStatus.INVALID, r.cast("w", wire("frost_lance"), 0).status) // mage card
        assertEquals(CastStatus.INVALID, r.cast("w", wire("second_wind"), 0).status) // Arena only
        assertEquals(CastStatus.INVALID, r.cast("m", wire("arcane_spark"), 0).status) // 5th card, not held yet
        assertEquals(CastStatus.INVALID, r.cast("m", 999, 0).status)
        assertEquals(CastStatus.INVALID, r.cast("nobody", wire("cleave"), 0).status)
    }

    @Test
    fun shatterComboBetweenTwoPlayersInArrivalOrder() {
        val r = room("w" to "warrior", "m" to "mage")
        assertTrue(r.cast("m", wire("frost_lance"), 100).froze)
        assertTrue(r.view(200).monster!!.frozen)
        val shatter = r.cast("w", wire("cleave"), 600)
        assertTrue(shatter.combo)
        assertTrue(shatter.shattered)
        assertFalse(r.view(700).monster!!.frozen)
    }

    @Test
    fun killClearsTheRoomAndTheNextOneStartsAfterThePause() {
        val r = room("m" to "mage")
        var now = 0L
        var killed = false
        while (!killed && now < 600_000) {
            now += 1_000
            val me = r.view(now).players.single()
            val card = me.hand.firstOrNull { b.cardByWireId(it)!!.let { c -> c.isAttack && c.cost * 1000 <= me.powerMilli } } ?: continue
            killed = r.cast("m", card, now).killed
        }
        assertTrue(killed)
        assertTrue(r.view(now).cleared)
        assertEquals(CastStatus.NO_TARGET, r.cast("m", r.view(now).players.single().hand.first(), now + 1).status)
        val pause = b.raid.resultsTimeoutMs
        assertFalse(r.tick(now + pause - 1))
        assertTrue(r.tick(now + pause))
        val v = r.view(now + pause)
        assertEquals(1, v.roomIndex)
        assertFalse(v.cleared)
        // Normal's second room: the jungle's treasure room (Ruin Crossing).
        assertEquals(RoomKind.TREASURE, v.kind)
        assertEquals("jungle_ruin_crossing", v.wing)
        assertTrue(v.monsters.all { m ->
            val def = b.monsters.first { it.wireId == m.wireId }
            val treasureHp = Scaling.monsterHp(def.hp, 1, b.scaling) * (b.treasure.hpPct * b.difficulties.getValue(Difficulty.NORMAL).hpPct / 100) / 100
            m.hp == m.maxHp && m.maxHp == treasureHp
        }) // treasure hpPct on top of Normal's
    }

    @Test
    fun rejoiningKeepsPowerAndHand() {
        val r = room("m" to "mage")
        r.cast("m", wire("frost_lance"), 0)
        assertTrue(r.addPlayer("m", "mage", 500))
        assertEquals(2_500, r.view(500).players.single().powerMilli)
        assertFalse(r.addPlayer("x", "bard", 0))
    }

    @Test
    fun hpPercentNeverShowsZeroWhileAlive() {
        val m = MonsterView(0, 301, "T", MonsterTier.GRUNT, hp = 1, maxHp = 132, weakness = Element.FIRE, glowing = true,
            frozen = false, poisoned = false, marked = false)
        assertEquals(1, m.hpPercent)
        assertEquals(0, m.copy(hp = 0).hpPercent)
        assertEquals(100, m.copy(hp = 132).hpPercent)
    }

    @Test
    fun sameSeedSameWeaknessPhase() {
        val a = room("m" to "mage").view(1234).monster!!
        val c = room("m" to "mage").view(1234).monster!!
        assertEquals(a.weakness to a.glowing, c.weakness to c.glowing)
        assertNull(RaidRoom(b, 1).view(0).monster)
    }
}
