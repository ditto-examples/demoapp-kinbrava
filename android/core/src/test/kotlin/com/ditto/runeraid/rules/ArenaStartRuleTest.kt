package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals

/** The Arena's agreed start. Swift twin: `ArenaStartRuleTests` (RRFormatTests), same vectors. */
class ArenaStartRuleTest {
    private fun decide(start: Long, offset: Long?, now: Long, owner: Boolean, waited: Long = 0) =
        arenaStartDecision(start, offset, now, owner, waited)

    @Test
    fun theClockOwnerStartsAtTheNamedMomentWhateverItsOffset() {
        assertEquals(ArenaStartDecision.At(10_000), decide(10_000, null, 9_000, owner = true))
        assertEquals(ArenaStartDecision.At(10_000), decide(10_000, 777, 9_000, owner = true))
    }

    @Test
    fun theOtherPhoneSubtractsItsOffsetBecauseMatchIsLocalPlusOffset() {
        // match = local + 500, so match 10_000 is local 9_500
        assertEquals(ArenaStartDecision.At(9_500), decide(10_000, 500, 9_000, owner = false))
    }

    @Test
    fun aNegativeOffsetMovesTheStartLater() {
        // match = local - 300, so match 10_000 is local 10_300
        assertEquals(ArenaStartDecision.At(10_300), decide(10_000, -300, 9_000, owner = false))
    }

    @Test
    fun withoutAnOffsetThePhoneWaitsForOne() {
        assertEquals(ArenaStartDecision.WaitForOffset, decide(10_000, null, 9_000, owner = false, waited = 0))
        assertEquals(
            ArenaStartDecision.WaitForOffset,
            decide(10_000, null, 9_000, owner = false, waited = ARENA_START_OFFSET_WAIT_MS - 1),
        )
    }

    @Test
    fun afterTheWaitWithNoOffsetItStartsNow() {
        assertEquals(
            ArenaStartDecision.Now("no offset"),
            decide(10_000, null, 9_000, owner = false, waited = ARENA_START_OFFSET_WAIT_MS),
        )
        assertEquals(
            ArenaStartDecision.Now("no offset"),
            decide(10_000, null, 9_000, owner = false, waited = ARENA_START_OFFSET_WAIT_MS + 1_000),
        )
    }

    @Test
    fun aMomentAlreadyPastStartsNow() {
        assertEquals(ArenaStartDecision.Now("late"), decide(10_000, 500, 9_501, owner = false))
        assertEquals(ArenaStartDecision.Now("late"), decide(10_000, -300, 10_301, owner = false))
    }

    @Test
    fun aMomentExactlyNowIsNotLate() {
        assertEquals(ArenaStartDecision.At(9_500), decide(10_000, 500, 9_500, owner = false))
    }

    @Test
    fun aKnownOffsetWinsOverTheWait() {
        assertEquals(
            ArenaStartDecision.At(9_500),
            decide(10_000, 500, 9_000, owner = false, waited = ARENA_START_OFFSET_WAIT_MS * 2),
        )
    }

    @Test
    fun theWaitIsTwoAndAHalfSeconds() {
        assertEquals(2_500L, ARENA_START_OFFSET_WAIT_MS)
    }

    private val cap = ARENA_START_MAX_LEAD_MS

    @Test
    fun theOwnerWithAPastMomentStartsNowLate() {
        assertEquals(ArenaStartDecision.Now("late"), decide(8_999, null, 9_000, owner = true))
    }

    @Test
    fun theOwnerWithExactlyNowStartsAt() {
        assertEquals(ArenaStartDecision.At(9_000), decide(9_000, null, 9_000, owner = true))
    }

    @Test
    fun aLeadExactlyAtTheCapIsStillAtAndOneOverIsImplausible() {
        assertEquals(ArenaStartDecision.At(9_000 + cap), decide(9_000 + cap, null, 9_000, owner = true))
        assertEquals(ArenaStartDecision.Now("implausible"), decide(9_001 + cap, null, 9_000, owner = true))
        assertEquals(ArenaStartDecision.At(9_000 + cap), decide(10_000 + cap, 1_000, 9_000, owner = false))
        assertEquals(ArenaStartDecision.Now("implausible"), decide(10_001 + cap, 1_000, 9_000, owner = false))
    }

    @Test
    fun overflowIsSaturatedNotWrapped() {
        assertEquals(ArenaStartDecision.Now("implausible"), decide(Long.MAX_VALUE, -1, 9_000, owner = false))
        assertEquals(ArenaStartDecision.Now("late"), decide(Long.MIN_VALUE, 1, 9_000, owner = false))
        assertEquals(ArenaStartDecision.Now("implausible"), decide(Long.MAX_VALUE, null, 9_000, owner = true))
        assertEquals(ArenaStartDecision.Now("implausible"), decide(Long.MAX_VALUE, 5, Long.MIN_VALUE, owner = false))
    }

    @Test
    fun aStartOfZeroIsLateUnlessTheClockIsAtZero() {
        assertEquals(ArenaStartDecision.Now("late"), decide(0, 0, 9_000, owner = false))
        assertEquals(ArenaStartDecision.At(0), decide(0, 0, 0, owner = false))
    }

    @Test
    fun hugeOffsetsGiveAPlausibleDecision() {
        assertEquals(ArenaStartDecision.Now("late"), decide(10_000, Long.MAX_VALUE, 9_000, owner = false))
        assertEquals(ArenaStartDecision.Now("implausible"), decide(10_000, Long.MIN_VALUE, 9_000, owner = false))
    }

    @Test
    fun aNegativeWaitStillWaits() {
        assertEquals(ArenaStartDecision.WaitForOffset, decide(10_000, null, 9_000, owner = false, waited = -5))
        assertEquals(ArenaStartDecision.WaitForOffset, decide(10_000, null, 9_000, owner = false, waited = Long.MIN_VALUE))
    }
}
