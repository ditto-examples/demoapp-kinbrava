package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Arena's kill order. Swift twin: `HlcTests` (RRFormatTests), same vectors. */
class HlcTest {
    @Test
    fun tickFollowsTheClockAndCountsInsideOneMillisecond() {
        val c = HlcClock()
        assertEquals(Hlc(100, 0), c.tick(100))
        assertEquals(Hlc(100, 1), c.tick(100))
        assertEquals(Hlc(100, 2), c.tick(90)) // the clock went back: the stamp still goes forward
        assertEquals(Hlc(101, 0), c.tick(101))
    }

    @Test
    fun mergeIsLaterThanEverythingHeard() {
        val c = HlcClock()
        c.tick(101)
        assertEquals(Hlc(101, 6), c.merge(Hlc(101, 5), 100))
        assertEquals(Hlc(200, 3), c.merge(Hlc(200, 2), 150)) // a remote clock ahead of mine
        assertEquals(Hlc(300, 0), c.merge(Hlc(50, 9), 300))  // my clock ahead of both
        assertEquals(Hlc(300, 1), c.merge(Hlc(10, 0), 300))
    }

    @Test
    fun aStampMadeAfterHearingAnotherIsAlwaysLater() {
        // B's clock is 10 s behind A's: its answer to A's cast is still later than that cast.
        val b = HlcClock()
        val cast = Hlc(60_000, 0)
        b.merge(cast, 50_000)
        assertTrue(b.tick(50_001) > cast)
    }

    @Test
    fun stampsOrderByTimeThenCounter() {
        assertTrue(Hlc(5, 9) < Hlc(6, 0))
        assertTrue(Hlc(5, 0) < Hlc(5, 1))
        assertEquals(0, Hlc(5, 1).compareTo(Hlc(5, 1)))
    }

    @Test
    fun aCastStampStaysInsideTheWindow() {
        assertEquals(Hlc(3_000, 0), Hlc(100, 4).within(5_000, 2_000))
        assertEquals(Hlc(7_000, 0), Hlc(9_000, 4).within(5_000, 2_000))
        assertEquals(Hlc(4_000, 4), Hlc(4_000, 4).within(5_000, 2_000))
    }

    @Test
    fun wireStampsCannotOverflow() {
        assertEquals(Hlc(12, 3), Hlc.fromWire(12, 3))
        assertEquals(Hlc(Long.MAX_VALUE, Hlc.MAX_COUNTER), Hlc.fromWire(-1, -1)) // uint64 / uint32 max as signed
        assertEquals(Hlc(12, Hlc.MAX_COUNTER), Hlc.fromWire(12, Hlc.MAX_COUNTER + 1))
        val c = HlcClock()
        c.merge(Hlc.fromWire(-1, -1), 100) // nothing traps afterwards
        assertTrue(c.tick(200) > Hlc(Long.MAX_VALUE, Hlc.MAX_COUNTER))
        val o = ClockOffset()
        o.add(1_000, 10, -5); o.add(1_000, 10, Long.MAX_VALUE); o.add(-1, 10, 5)
        assertNull(o.offsetMs)
    }

    @Test
    fun clockOffsetTakesTheShortestRoundTrip() {
        val o = ClockOffset()
        assertNull(o.offsetMs)
        o.add(1_000, 40, 5_980)
        assertEquals(5_000L, o.offsetMs)
        o.add(2_000, 10, 7_001)
        assertEquals(5_006L, o.offsetMs)
        o.add(3_000, 90, 8_000) // a slow round trip doesn't replace it
        assertEquals(5_006L, o.offsetMs)
        repeat(ClockOffset.KEEP) { o.add(4_000, 50, 8_975) } // …until it is too old
        assertEquals(5_000L, o.offsetMs)
    }

    @Test
    fun aReportedKnockoutCannotBeInTheFuture() {
        assertEquals(Hlc(7_000, 0), Hlc(9_000, 4).noLaterThan(5_000, 2_000))
        assertEquals(Hlc(100, 4), Hlc(100, 4).noLaterThan(5_000, 2_000)) // a late-arriving old stamp is fine
    }

    private val down = ArenaEnd(Hlc(5, 0), 0)
    private fun standing(hp: Int) = ArenaEnd(null, hp)

    @Test
    fun theResultIsAFunctionOfBothEnds() {
        assertEquals(ArenaResult.LOSE, ArenaEndRules.result(down, standing(10), true))
        assertEquals(ArenaResult.WIN, ArenaEndRules.result(standing(10), down, true))
        assertEquals(ArenaResult.LOSE, ArenaEndRules.result(down, ArenaEnd(Hlc(5, 1), 0), true)) // I went down first
        assertEquals(ArenaResult.WIN, ArenaEndRules.result(ArenaEnd(Hlc(6, 0), 0), ArenaEnd(Hlc(5, 9), 0), true))
        assertEquals(ArenaResult.WIN, ArenaEndRules.result(down, down, true))   // an exact tie: the smaller key
        assertEquals(ArenaResult.LOSE, ArenaEndRules.result(down, down, false))
        assertEquals(ArenaResult.WIN, ArenaEndRules.result(standing(600), standing(500), true)) // time-out
        assertEquals(ArenaResult.LOSE, ArenaEndRules.result(standing(400), standing(500), true))
        assertEquals(ArenaResult.DRAW, ArenaEndRules.result(standing(500), standing(500), true))
    }

    @Test
    fun twoPhonesWithBothEndsNeverDisagree() {
        val ends = listOf(down, ArenaEnd(Hlc(5, 1), 0), ArenaEnd(Hlc(9, 0), 0), standing(0), standing(500), standing(1000))
        for (a in ends) for (b in ends) {
            val mine = ArenaEndRules.result(a, b, true)
            val theirs = ArenaEndRules.result(b, a, false)
            val ok = setOf(mine, theirs) == setOf(ArenaResult.WIN, ArenaResult.LOSE) || (mine == ArenaResult.DRAW && theirs == ArenaResult.DRAW)
            assertTrue(ok, "$a vs $b: $mine / $theirs")
        }
    }

    // ---- Two phones: what each ArenaClient does with its EndTracker, minus the network ----

    private class Phone(smaller: Boolean) {
        val ends = EndTracker(smaller)
        fun end(e: ArenaEnd, now: Long): ArenaEnd { ends.iEnded(e, now); return ends.mine!! }
        /** Their end arrives; a phone still playing ends as standing with [hp] at that moment. */
        fun hears(e: ArenaEnd, now: Long, hp: Int = 700): ArenaEnd { ends.theyEnded(e); ends.iEnded(ArenaEnd(null, hp), now); return ends.mine!! }
        fun result(now: Long) = ends.verdict(now)
    }

    @Test
    fun aPhoneNeverDecidesAlone() {
        val a = Phone(true)
        a.end(ArenaEnd(Hlc(1_000, 0), 0), 1_000)
        assertEquals(EndVerdict.Waiting, a.result(1_000))
        assertEquals(EndVerdict.Waiting, a.result(10_999))
        assertEquals(EndVerdict.NoAnswer, a.result(11_000)) // no result, not a loss
        a.ends.theyEnded(ArenaEnd(Hlc(900, 0), 0)) // …and the real result when their end does arrive
        assertEquals(EndVerdict.Decided(ArenaResult.WIN), a.result(60_000))
    }

    @Test
    fun aLoneKnockout() {
        val a = Phone(true); val b = Phone(false)
        val aEnd = a.end(ArenaEnd(Hlc(1_000, 0), 0), 1_000)
        val bEnd = b.hears(aEnd, 1_040) // B was standing: its end is fixed by A's
        assertEquals(EndVerdict.Decided(ArenaResult.WIN), b.result(1_040))
        a.ends.theyEnded(bEnd)
        assertEquals(EndVerdict.Decided(ArenaResult.LOSE), a.result(1_080))
    }

    @Test
    fun twoKnockoutsInsideOneLinkDelayHaveOneWinner() {
        val a = Phone(true); val b = Phone(false)
        val aEnd = a.end(ArenaEnd(Hlc(1_000, 0), 0), 1_000)
        val bEnd = b.end(ArenaEnd(Hlc(1_010, 0), 0), 1_010) // neither has heard of the other yet
        assertEquals(EndVerdict.Waiting, a.result(1_020)); assertEquals(EndVerdict.Waiting, b.result(1_020))
        a.ends.theyEnded(bEnd); b.hears(aEnd, 1_060)
        assertTrue(a.ends.doubleKnockout && b.ends.doubleKnockout)
        assertEquals(EndVerdict.Decided(ArenaResult.LOSE), a.result(1_060)) // A went down first
        assertEquals(EndVerdict.Decided(ArenaResult.WIN), b.result(1_060))
    }

    @Test
    fun aTimeOutUsesTheSameTwoNumbersOnBothPhones() {
        val a = Phone(true); val b = Phone(false)
        val aEnd = a.end(ArenaEnd(null, 400), 90_000)      // A's clock ran out first
        val bEnd = b.hears(aEnd, 90_050, hp = 350)          // B took a last hit after A's last report of B's HP
        a.ends.theyEnded(bEnd)
        assertEquals(EndVerdict.Decided(ArenaResult.WIN), a.result(90_100))
        assertEquals(EndVerdict.Decided(ArenaResult.LOSE), b.result(90_100))
    }

    @Test
    fun repeatsNeverChangeAnEnd() {
        val a = Phone(true)
        a.end(ArenaEnd(Hlc(1_000, 0), 0), 1_000)
        assertFalse(a.ends.iEnded(ArenaEnd(null, 900), 1_100))
        assertTrue(a.ends.theyEnded(ArenaEnd(Hlc(900, 0), 0)))
        assertFalse(a.ends.theyEnded(ArenaEnd(null, 1000)))
        assertEquals(EndVerdict.Decided(ArenaResult.WIN), a.result(1_200))
    }
}
