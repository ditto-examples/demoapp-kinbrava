package com.ditto.runeraid.net

import com.ditto.runeraid.net.TableClient.CastFeedback
import com.ditto.runeraid.net.TableClient.HurtFeedback
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The squeezed layout's single feedback line shows whichever came last, the hit on you or your cast result,
 * and a room change clears both (review I1: an old hit stuck on the line for the whole room).
 */
class FeedbackLineTest {
    private fun hurt(seq: Long) = HurtFeedback(id = 1, text = "Hit! -21", protected = false, knockedDown = false, seq = seq)
    private fun cast(seq: Long) = CastFeedback(id = 900, text = "Backstab 28 · WEAKNESS ×3", good = true, combo = false, seq = seq)

    @Test
    fun aCastAfterAHitShowsTheCast() {
        val line = FeedbackLine.latest(hurt(seq = 1), cast(seq = 2))
        assertEquals("Backstab 28 · WEAKNESS ×3", (line as FeedbackLine.Line.Cast).feedback.text)
    }

    @Test
    fun aHitAfterACastShowsTheHit() {
        val line = FeedbackLine.latest(hurt(seq = 3), cast(seq = 2))
        assertEquals("Hit! -21", (line as FeedbackLine.Line.Hurt).feedback.text)
    }

    @Test
    fun eitherAloneShows() {
        assertTrue(FeedbackLine.latest(hurt(seq = 1), null) is FeedbackLine.Line.Hurt)
        assertTrue(FeedbackLine.latest(null, cast(seq = 1)) is FeedbackLine.Line.Cast)
        assertNull(FeedbackLine.latest(null, null))
    }

    @Test
    fun aNewRoomClearsTheLine() {
        assertFalse(FeedbackLine.keepAcross(previousRoom = 1, room = 2))
        assertFalse(FeedbackLine.keepAcross(previousRoom = null, room = 0))
        assertTrue(FeedbackLine.keepAcross(previousRoom = 2, room = 2), "another PhaseChange for the same room keeps it")
    }
}
