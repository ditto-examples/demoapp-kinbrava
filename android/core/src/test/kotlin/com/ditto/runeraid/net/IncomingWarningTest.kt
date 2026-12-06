package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * INCOMING!'s freshness, one rule for every duel screen (the match client's `incomingWarning()`, the Arena client's, and
 * the Cocos duel adapter that redraws when it goes stale; Task 6 fold-in 3).
 */
class IncomingWarningTest {
    @Test fun freshForHalfASecondAfterTheAimArrived() {
        assertTrue(IncomingWarning.fresh(card = 201, atMs = 1_000, nowMs = 1_000))
        assertTrue(IncomingWarning.fresh(card = 201, atMs = 1_000, nowMs = 1_500))
        assertFalse(IncomingWarning.fresh(card = 201, atMs = 1_000, nowMs = 1_501))
        assertFalse(IncomingWarning.fresh(card = 0, atMs = 1_000, nowMs = 1_000), "no card: no warning")
        assertEquals(500L, IncomingWarning.FRESH_MS)
    }

    @Test fun staleInIsTheFirstMomentItIsNoLongerFresh() {
        assertEquals(501L, IncomingWarning.staleInMs(card = 201, atMs = 1_000, nowMs = 1_000))
        assertEquals(1L, IncomingWarning.staleInMs(card = 201, atMs = 1_000, nowMs = 1_500))
        assertFalse(IncomingWarning.fresh(201, 1_000, 1_500 + IncomingWarning.staleInMs(201, 1_000, 1_500)!!))
        assertNull(IncomingWarning.staleInMs(card = 201, atMs = 1_000, nowMs = 1_501))
        assertNull(IncomingWarning.staleInMs(card = 0, atMs = 1_000, nowMs = 1_000))
    }
}
