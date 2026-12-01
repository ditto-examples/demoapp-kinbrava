package com.ditto.runeraid.tournament

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class BracketTest {
    @Test fun fillSaysHowManyMore() {
        assertEquals(BracketFill(5, false, 8, 3, 4, 1, false), Bracket.fill(5, TourneyFormat.ONE_V_ONE))
        assertEquals(BracketFill(8, true, 8, 0, 4, 4, false), Bracket.fill(8, TourneyFormat.ONE_V_ONE))
        assertEquals(BracketFill(10, false, 16, 6, 8, 2, false), Bracket.fill(10, TourneyFormat.ONE_V_ONE))
        assertEquals(BracketFill(6, false, 8, 2, 4, 2, false), Bracket.fill(6, TourneyFormat.TWO_V_TWO))
        assertEquals(BracketFill(7, false, 8, 1, 4, 3, false), Bracket.fill(7, TourneyFormat.TWO_V_TWO))
    }

    @Test fun fillAtTheEdges() {
        assertEquals(BracketFill(0, false, 2, 2, null, 0, false), Bracket.fill(0, TourneyFormat.ONE_V_ONE))
        assertEquals(BracketFill(1, false, 2, 1, null, 0, false), Bracket.fill(1, TourneyFormat.ONE_V_ONE))
        assertEquals(BracketFill(2, false, 4, 2, null, 0, false), Bracket.fill(2, TourneyFormat.TWO_V_TWO))
        assertEquals(BracketFill(32, true, 32, 0, 16, 16, true), Bracket.fill(32, TourneyFormat.ONE_V_ONE))
        assertEquals(BracketFill(33, false, 32, 0, 32, 1, true), Bracket.fill(33, TourneyFormat.ONE_V_ONE))
        assertEquals(Bracket.fill(0, TourneyFormat.ONE_V_ONE), Bracket.fill(-3, TourneyFormat.ONE_V_ONE))
    }

    @Test fun drawOfEightHasSevenMatches() {
        val m = Bracket.draw((1..8).map { "t$it" }, seed = 42)
        assertEquals(7, m.size); assertEquals(Bracket.matchCount(8), m.size)
        assertEquals(listOf(4, 2, 1), listOf(1, 2, 3).map { r -> m.count { it.round == r } })
        assertEquals((1..8).map { "t$it" }.toSet(), m.filter { it.round == 1 }.flatMap { listOf(it.teamA!!, it.teamB!!) }.toSet())
        assertEquals("r2m0", m.first { it.id == "r1m1" }.feedsMatch)
        assertNull(m.first { it.round == 3 }.feedsMatch)
        assertEquals(m, Bracket.draw((1..8).map { "t$it" }, seed = 42))
        assertNotEquals(m, Bracket.draw((1..8).map { "t$it" }, seed = 43))
    }

    @Test fun drawIgnoresTheOrderTheIdsComeIn() {
        val ids = (1..8).map { "t$it" }
        assertEquals(Bracket.draw(ids, 42), Bracket.draw(ids.reversed(), 42))
        assertEquals(Bracket.draw(ids, 42), Bracket.draw(ids.shuffled(kotlin.random.Random(3)), 42))
    }

    @Test fun drawRefusesAnUnfilledBracket() {
        assertFailsWith<IllegalArgumentException> { Bracket.draw(listOf("a", "b", "c"), 1) }
        assertFailsWith<IllegalArgumentException> { Bracket.draw(listOf("a"), 1) }
        assertFailsWith<IllegalArgumentException> { Bracket.draw(listOf("a", "a"), 1) }
    }

    @Test fun winnersAdvanceToTheChampion() {
        var m = Bracket.draw(listOf("a", "b", "c", "d"), 7)
        val first = Bracket.next(m)!!; assertEquals("r1m0", first.id)
        m = Bracket.advance(m, "r1m0", first.teamA!!, MatchEnd.PLAYED)
        assertEquals(first.teamA, m.first { it.id == "r2m0" }.teamA)
        assertEquals("r1m1", Bracket.next(m)!!.id)
        val second = Bracket.next(m)!!
        m = Bracket.advance(m, "r1m1", second.teamB!!, MatchEnd.FORFEIT)
        assertNull(Bracket.champion(m))
        assertEquals(0, Bracket.matchesBefore(m, first.teamA))
        assertNull(Bracket.matchesBefore(m, first.teamB!!))
        m = Bracket.advance(m, "r2m0", second.teamB, MatchEnd.PLAYED)
        assertEquals(second.teamB, Bracket.champion(m)); assertNull(Bracket.next(m))
    }

    @Test fun matchesBeforeCountsTheQueue() {
        val m = Bracket.draw((1..8).map { "t$it" }, 1)
        val last = m.first { it.id == "r1m3" }
        assertEquals(3, Bracket.matchesBefore(m, last.teamA!!))
    }

    @Test fun aSecondOrWrongResultChangesNothing() {
        var m = Bracket.draw(listOf("a", "b", "c", "d"), 7)
        val f = Bracket.next(m)!!
        m = Bracket.advance(m, f.id, f.teamA!!, MatchEnd.PLAYED)
        assertEquals(m, Bracket.advance(m, f.id, f.teamB!!, MatchEnd.PLAYED))
        assertEquals(m, Bracket.advance(m, "r1m1", "nobody", MatchEnd.PLAYED))
        assertEquals(m, Bracket.advance(m, "r9m9", "a", MatchEnd.PLAYED))
        assertEquals(m, Bracket.advance(m, "r2m0", f.teamA, MatchEnd.PLAYED))
    }

    @Test fun matchesBeforeCountsMatchesStillWaitingForAFeeder() {
        var m = Bracket.draw((1..8).map { "t$it" }, 1)
        for (id in listOf("r1m0", "r1m1")) { val x = m.first { it.id == id }; m = Bracket.advance(m, id, x.teamA!!, MatchEnd.PLAYED) }
        val late = m.first { it.id == "r1m3" }
        m = Bracket.advance(m, "r1m3", late.teamA!!, MatchEnd.PLAYED)        // r1m2 still to play; r2m0 is ready
        assertEquals(2, Bracket.matchesBefore(m, late.teamA!!))             // r1m2 and r2m0 come before r2m1
    }

    @Test fun wireWordsRoundTrip() {
        MatchEnd.entries.forEach { assertEquals(it, MatchEnd.fromWire(it.wire)) }
        MatchStatus.entries.forEach { assertEquals(it, MatchStatus.fromWire(it.wire)) }
        assertNull(MatchEnd.fromWire("draw")); assertNull(MatchEnd.fromWire(null)); assertEquals("test", MatchEnd.TEST.wire)
    }
}
