package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One phone's Arena start, from the Hello exchange to the hero. Swift twin: `ArenaStartFlowTests` (RRFormatTests), same vectors. */
class ArenaStartFlowTest {
    private val countdown = 3_000L

    @Test
    fun theClockOwnerNamesTheStartOnceAndStartsThere() {
        val flow = ArenaStartFlow(isClockOwner = true, countdownMs = countdown)
        assertEquals(13_000L, flow.beginCountdown(localNowMs = 10_000))
        assertEquals(13_000L, flow.targetLocalMs)
        assertEquals(13_000L, flow.agreedMatchMs)
        assertEquals("at", flow.via)
        // A repeated Hello (a reconnect during the countdown): no second ArenaStart, the countdown stays.
        assertNull(flow.beginCountdown(localNowMs = 11_000))
        assertEquals(13_000L, flow.targetLocalMs)
        assertNull(flow.tick(12_999, null))
        assertEquals(13_000L, flow.tick(13_020, null)) // the hero counts from the agreed moment, not the late wake
        assertTrue(flow.started)
        assertNull(flow.tick(13_100, null)) // once
        assertNull(flow.beginCountdown(localNowMs = 20_000)) // a Hello after the start changes nothing
        assertEquals("arena start: agreed 13000, mine 13000, gap 0, via at", flow.logLine(13_000, null))
    }

    @Test
    fun theOtherPhoneNeverSendsAndRetargetsToTheAgreedMoment() {
        val flow = ArenaStartFlow(isClockOwner = false, countdownMs = countdown)
        assertNull(flow.beginCountdown(localNowMs = 5_000)) // its own countdown, as before
        assertEquals(8_000L, flow.targetLocalMs)
        // match = local + 4_950: match 13_000 is local 8_050
        assertNull(flow.onStart(13_000, offsetMs = 4_950, localNowMs = 5_040))
        assertEquals(8_050L, flow.targetLocalMs)
        assertEquals("at", flow.via)
        assertNull(flow.tick(8_000, 4_950)) // its own countdown's end no longer starts it
        assertEquals(8_050L, flow.tick(8_060, 4_950))
        assertEquals("arena start: agreed 13000, mine 13000, gap 0, via at", flow.logLine(8_050, 4_950))
        // The offset moved by 3 ms since: the gap shows it.
        assertEquals("arena start: agreed 13000, mine 13003, gap 3, via at", flow.logLine(8_050, 4_953))
    }

    @Test
    fun withoutAnOffsetItWaitsForTheFirstSample() {
        val flow = ArenaStartFlow(isClockOwner = false, countdownMs = countdown)
        flow.beginCountdown(localNowMs = 5_000)
        assertNull(flow.onStart(13_000, offsetMs = null, localNowMs = 5_040))
        assertTrue(flow.waitingForOffset)
        assertNull(flow.tick(6_000, null))
        // The first sample: match = local + 4_950.
        assertNull(flow.tick(6_100, 4_950))
        assertFalse(flow.waitingForOffset)
        assertEquals(8_050L, flow.targetLocalMs)
        assertEquals(8_050L, flow.tick(8_050, 4_950))
        assertEquals("at", flow.via)
    }

    @Test
    fun theWaitHoldsTheStartPastItsOwnCountdownButGivesUpAfterTheWait() {
        val flow = ArenaStartFlow(isClockOwner = false, countdownMs = countdown)
        flow.beginCountdown(localNowMs = 5_000)
        assertNull(flow.onStart(13_000, offsetMs = null, localNowMs = 7_000)) // late ArenaStart, still no offset
        assertNull(flow.tick(8_000, null)) // own countdown over, but waiting (2_500 ms from arrival)
        assertNull(flow.tick(9_499, null))
        assertEquals(9_500L, flow.tick(9_500, null)) // no sample within the wait: start at once
        assertEquals("now:no offset", flow.via)
        assertEquals("arena start: agreed 13000, mine n/a, gap n/a, via now:no offset", flow.logLine(9_500, null))
    }

    @Test
    fun aSampleJustInsideTheWaitStillStartsAtTheAgreedMoment() {
        val flow = ArenaStartFlow(isClockOwner = false, countdownMs = countdown)
        flow.beginCountdown(localNowMs = 5_000)
        assertNull(flow.onStart(13_000, offsetMs = null, localNowMs = 5_040))
        assertNull(flow.tick(6_000, null))
        assertNull(flow.tick(7_440, 4_950)) // waited 2_400 ms of the 2_500: the sample is used
        assertFalse(flow.waitingForOffset)
        assertEquals(8_050L, flow.targetLocalMs)
        assertEquals("at", flow.via)
        assertEquals(8_050L, flow.tick(8_050, 4_950))
        assertEquals("at", flow.via)
    }

    @Test
    fun theOtherPhonesSecondBeginCountdownChangesNothing() {
        val flow = ArenaStartFlow(isClockOwner = false, countdownMs = countdown)
        assertNull(flow.beginCountdown(localNowMs = 5_000))
        assertNull(flow.beginCountdown(localNowMs = 6_000)) // a repeated Hello
        assertEquals(8_000L, flow.targetLocalMs)
        assertNull(flow.agreedMatchMs)
        assertEquals("now:no start message", flow.via)
        assertFalse(flow.waitingForOffset)
        assertNull(flow.onStart(13_000, offsetMs = 4_950, localNowMs = 6_100))
        assertEquals(8_050L, flow.targetLocalMs)
        assertNull(flow.beginCountdown(localNowMs = 6_200)) // and once ArenaStart has moved it
        assertEquals(8_050L, flow.targetLocalMs)
        assertEquals("at", flow.via)
    }

    @Test
    fun aStartThatHasPassedStartsAtOnce() {
        val flow = ArenaStartFlow(isClockOwner = false, countdownMs = countdown)
        flow.beginCountdown(localNowMs = 5_000)
        assertNull(flow.onStart(13_000, offsetMs = 4_950, localNowMs = 8_100)) // local 8_050 is past
        assertEquals(8_100L, flow.targetLocalMs)
        assertEquals("now:late", flow.via)
        assertEquals(8_100L, flow.tick(8_100, 4_950))
        assertEquals("arena start: agreed 13000, mine 13050, gap 50, via now:late", flow.logLine(8_100, 4_950))
    }

    @Test
    fun anImplausibleStartFallsBackToItsOwnCountdown() {
        val flow = ArenaStartFlow(isClockOwner = false, countdownMs = countdown)
        flow.beginCountdown(localNowMs = 5_000)
        assertNull(flow.onStart(Long.MAX_VALUE, offsetMs = 0, localNowMs = 5_040))
        assertEquals("now:implausible", flow.via)
        assertEquals(8_000L, flow.targetLocalMs) // its own countdown, never earlier
        assertNull(flow.tick(5_040, 0))
        assertNull(flow.tick(7_999, 0))
        assertEquals(8_000L, flow.tick(8_000, 0))
        assertEquals("now:implausible", flow.via)
    }

    @Test
    fun anImplausibleStartAfterItsOwnCountdownStartsAtOnce() {
        val flow = ArenaStartFlow(isClockOwner = false, countdownMs = countdown)
        flow.beginCountdown(localNowMs = 5_000)
        assertNull(flow.onStart(Long.MAX_VALUE, offsetMs = null, localNowMs = 7_000)) // waits for an offset past 8_000
        assertNull(flow.tick(8_000, null))
        assertEquals(8_500L, flow.tick(8_500, 0)) // the first sample says implausible; the own countdown is over: now
        assertEquals("now:implausible", flow.via)
    }

    @Test
    fun theNoOffsetGiveUpNeverStartsBeforeItsOwnCountdown() {
        // The review's vector: ArenaStart one link delay after the countdown began, no Pong within the 2_500 ms wait.
        val flow = ArenaStartFlow(isClockOwner = false, countdownMs = countdown)
        flow.beginCountdown(localNowMs = 5_000)
        assertNull(flow.onStart(13_000, offsetMs = null, localNowMs = 5_040))
        assertNull(flow.tick(7_540, null)) // the wait is over, but its own countdown ends at 8_000
        assertFalse(flow.waitingForOffset)
        assertEquals("now:no offset", flow.via)
        assertEquals(8_000L, flow.targetLocalMs)
        assertNull(flow.tick(7_999, null))
        assertEquals(8_000L, flow.tick(8_000, null))
        assertEquals("arena start: agreed 13000, mine n/a, gap n/a, via now:no offset", flow.logLine(8_000, null))
    }

    @Test
    fun aSampleAfterTheGiveUpStillMovesItToTheAgreedMoment() {
        val flow = ArenaStartFlow(isClockOwner = false, countdownMs = countdown)
        flow.beginCountdown(localNowMs = 5_000)
        assertNull(flow.onStart(13_000, offsetMs = null, localNowMs = 5_040))
        assertNull(flow.tick(7_540, null)) // gave up: its own countdown, 8_000
        assertNull(flow.tick(7_600, 4_950)) // the first Pong, before the start: match 13_000 is local 8_050
        assertEquals(8_050L, flow.targetLocalMs)
        assertEquals("at", flow.via)
        assertNull(flow.tick(8_000, 4_950))
        assertEquals(8_050L, flow.tick(8_050, 4_950))
    }

    @Test
    fun aLateStartBeforeItsOwnCountdownEndsStartsAtOnce() {
        // The agreed moment has passed (local 5_000 < now 5_040): the owner is already playing, so now, not 8_000.
        val flow = ArenaStartFlow(isClockOwner = false, countdownMs = countdown)
        flow.beginCountdown(localNowMs = 5_000)
        assertNull(flow.onStart(13_000, offsetMs = 8_000, localNowMs = 5_040))
        assertEquals("now:late", flow.via)
        assertEquals(5_040L, flow.targetLocalMs)
        assertEquals(5_040L, flow.tick(5_040, 8_000))
    }

    @Test
    fun aBetterOffsetBeforeTheStartMovesTheTargetEitherWayAndTheStartIsFinal() {
        val flow = ArenaStartFlow(isClockOwner = false, countdownMs = countdown)
        flow.beginCountdown(localNowMs = 5_000)
        assertNull(flow.onStart(13_000, offsetMs = 4_950, localNowMs = 5_040))
        assertEquals(8_050L, flow.targetLocalMs)
        assertNull(flow.tick(6_000, 4_970)) // a shorter round trip: match 13_000 is local 8_030 (earlier)
        assertEquals(8_030L, flow.targetLocalMs)
        assertNull(flow.tick(7_000, 4_940)) // and later again
        assertEquals(8_060L, flow.targetLocalMs)
        assertNull(flow.tick(7_100, null)) // no offset now (never after one): the target stays
        assertEquals(8_060L, flow.targetLocalMs)
        assertEquals("at", flow.via)
        assertNull(flow.tick(8_059, 4_940))
        assertEquals(8_060L, flow.tick(8_060, 4_940))
        assertNull(flow.tick(8_070, 4_900)) // after the start nothing changes
        assertEquals(8_060L, flow.targetLocalMs)
        assertEquals("at", flow.via)
        assertEquals("arena start: agreed 13000, mine 13000, gap 0, via at", flow.logLine(8_060, 4_940))
    }

    @Test
    fun aNewOffsetThatMakesTheStartPastStartsAtOnce() {
        val flow = ArenaStartFlow(isClockOwner = false, countdownMs = countdown)
        flow.beginCountdown(localNowMs = 5_000)
        assertNull(flow.onStart(13_000, offsetMs = 4_950, localNowMs = 5_040)) // local 8_050
        assertEquals(8_045L, flow.tick(8_045, 4_960)) // the new sample puts it at 8_040, already past
        assertEquals("now:late", flow.via)
    }

    @Test
    fun theClockOwnerNeverRetargets() {
        val flow = ArenaStartFlow(isClockOwner = true, countdownMs = countdown)
        assertEquals(13_000L, flow.beginCountdown(localNowMs = 10_000))
        assertNull(flow.tick(11_000, 500))
        assertEquals(13_000L, flow.targetLocalMs)
        assertEquals(13_000L, flow.tick(13_000, 500))
    }

    @Test
    fun withNoArenaStartItsOwnCountdownStartsIt() {
        val flow = ArenaStartFlow(isClockOwner = false, countdownMs = countdown)
        flow.beginCountdown(localNowMs = 5_000)
        assertNull(flow.tick(7_999, 4_950))
        assertEquals(8_000L, flow.tick(8_000, 4_950))
        assertEquals("now:no start message", flow.via)
        assertEquals("arena start: agreed none, mine 12950, gap n/a, via now:no start message", flow.logLine(8_000, 4_950))
    }

    @Test
    fun aRepeatOrLateArenaStartIsIgnored() {
        val flow = ArenaStartFlow(isClockOwner = false, countdownMs = countdown)
        flow.beginCountdown(localNowMs = 5_000)
        assertNull(flow.onStart(13_000, 4_950, 5_040))
        assertEquals("a repeat", flow.onStart(13_500, 4_950, 5_100))
        assertEquals(8_050L, flow.targetLocalMs)
        assertNotNull(flow.tick(8_050, 4_950))
        assertEquals("the hero has started", flow.onStart(14_000, 4_950, 8_100))
        val owner = ArenaStartFlow(isClockOwner = true, countdownMs = countdown)
        owner.beginCountdown(1_000)
        assertEquals("this phone is the clock owner", owner.onStart(9_000, null, 1_100))
        assertEquals(4_000L, owner.targetLocalMs)
    }

    @Test
    fun anArenaStartBeforeTheCountdownIsKeptForIt() {
        val flow = ArenaStartFlow(isClockOwner = false, countdownMs = countdown)
        assertNull(flow.onStart(13_000, 4_950, 5_000))
        assertNull(flow.targetLocalMs)
        assertNull(flow.tick(9_000, 4_950)) // no countdown, no start
        assertNull(flow.beginCountdown(5_010))
        assertTrue(flow.waitingForOffset) // the countdown takes no offset: the next tick brings it
        assertNull(flow.tick(5_060, 4_950))
        assertEquals(8_050L, flow.targetLocalMs)
        assertEquals("at", flow.via)
    }

    @Test
    fun theWireValueNeverGoesNegative() {
        assertEquals(13_000L, ArenaStartFlow.fromWire(13_000))
        assertEquals(Long.MAX_VALUE, ArenaStartFlow.fromWire(-1)) // uint64 above Long.MAX arrives negative from Wire
        assertEquals(Long.MAX_VALUE, ArenaStartFlow.fromWire(Long.MIN_VALUE))
    }

    @Test
    fun theTestDelayHoldsBackOnlyCtrlMessagesOtherThanHelloAndStart() {
        assertTrue(ArenaStartFlow.testDelayHoldsBack(onCtrl = true, isHello = false, isStart = false))
        assertFalse(ArenaStartFlow.testDelayHoldsBack(onCtrl = true, isHello = true, isStart = false))
        assertFalse(ArenaStartFlow.testDelayHoldsBack(onCtrl = true, isHello = false, isStart = true))
        assertFalse(ArenaStartFlow.testDelayHoldsBack(onCtrl = false, isHello = false, isStart = false))
    }

    @Test
    fun phonesOnDifferentProtocolsNeverDuel() {
        assertTrue(ArenaRules.sameProtocol(9, 9))
        assertFalse(ArenaRules.sameProtocol(8, 9))   // an older build
        assertFalse(ArenaRules.sameProtocol(10, 9))  // a newer build
        assertFalse(ArenaRules.sameProtocol(null, 9)) // no `protocol` in its players entry: a build from before 9
        assertEquals("Update Rune Raid on both phones to play", ArenaRules.UPDATE_BOTH_PHONES)
    }
}
