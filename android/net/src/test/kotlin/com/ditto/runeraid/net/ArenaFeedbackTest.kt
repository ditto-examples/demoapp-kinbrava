package com.ditto.runeraid.net

import com.ditto.runeraid.net.TableClient.CastFeedback
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The LIVE Message card's first line: the newer feedback by `seq`, never by which one the screen saw change last. */
class ArenaFeedbackTest {
    private val hit = CastFeedback(7, "Mira hit you with Firebolt: 42", false, false, seq = 5)
    private val cast = CastFeedback(0, "Shield Wall!", true, false, seq = 4)

    @Test fun newerSeqWins() {
        assertEquals(hit, ArenaFeedback.newest(hit, cast))
        assertEquals(cast.copy(seq = 6), ArenaFeedback.newest(hit, cast.copy(seq = 6)))
    }
    @Test fun eitherAloneAndNeither() {
        assertEquals(hit, ArenaFeedback.newest(hit, null)); assertEquals(cast, ArenaFeedback.newest(null, cast))
        assertNull(ArenaFeedback.newest(null, null))
    }
    @Test fun sameAnswerWhateverTheScreenSawLast() {
        // A recreated screen (fold / unfold) reads both at once: the newer hit still wins over an older result.
        assertEquals(hit, ArenaFeedback.newest(hit, cast)); assertEquals(hit, ArenaFeedback.newest(hit, cast))
    }
}

/** The duel's sizes (ArenaDuelLayout): always one column; a wide column uses the width; a short one stays usable. */
class ArenaDuelLayoutTest {
    private fun sum(s: ArenaSplit) = s.message + s.backdrop + s.actions + s.hand + s.party

    @Test fun fold5InnerIsOneLargeColumn() {
        val l = ArenaDuelLayout.of(widthDp = 658, heightDp = 700, messageScale = 1.15f, fontScale = 1.3f, tight = false)
        assertEquals(true, l.large); assertEquals(658, l.columnWidth)
        kotlin.test.assertTrue(l.cardMaxWidth > ArenaDuelLayout.CARD_DEFAULT_MAX_DP && l.cardMaxHeight > 140)
        kotlin.test.assertTrue(l.split.backdrop >= ArenaDuelLayout.BACKDROP_LARGE_MIN_DP)
        assertEquals(700 - 3 * ArenaDuelLayout.GAP_DP, sum(l.split))
    }
    @Test fun coverStaysTheSplit() {
        val l = ArenaDuelLayout.of(312, 690, 1.15f, 1.3f, tight = false)
        assertEquals(false, l.large)
        assertEquals(ArenaLayout.split(690 - 24, 1, 1.15f, false), l.split); assertEquals(140, l.cardMaxHeight)
    }
    @Test fun neverTwoColumnsAndAlwaysTheWholeHeight() {
        // Every window, portrait or landscape: one column (the type has no other arrangement), the column at most
        // MAX_COLUMN_DP wide, the heights summing to the area and the party keeping its card (the gauge ≥ 28 dp).
        for (w in listOf(300, 344, 412, 658, 829, 1200, 2000)) for (h in listOf(300, 330, 420, 600, 700, 900)) {
            for (fs in listOf(1f, 1.3f)) {
                val l = ArenaDuelLayout.of(w, h, minOf(fs, 1.15f), fs, tight = h < 520)
                kotlin.test.assertTrue(l.columnWidth <= ArenaDuelLayout.MAX_COLUMN_DP && l.columnWidth <= w)
                // The party never gets less than the plain split gives it (a large card only adds), and always holds the
                // 28 dp gauge.
                val plain = ArenaLayout.split(h - 3 * ArenaDuelLayout.GAP_DP, 1, minOf(fs, 1.15f), h < 520)
                kotlin.test.assertTrue(l.split.party >= plain.party, "$w×$h@$fs party ${l.split.party} < split ${plain.party}")
                kotlin.test.assertTrue(l.split.party >= ArenaLayout.GAUGE_DP, "$w×$h@$fs party ${l.split.party} < gauge")
                assertEquals(h - 3 * ArenaDuelLayout.GAP_DP, sum(l.split), "$w×$h@$fs")
                kotlin.test.assertTrue(l.split.hand >= ArenaDuelLayout.CARD_MIN_DP + 12, "$w×$h hand ${l.split.hand}")
            }
        }
    }
    @Test fun veryWideIsCentredNotStretched() {
        val l = ArenaDuelLayout.of(1600, 900, 1f, 1f, false)
        assertEquals(ArenaDuelLayout.MAX_COLUMN_DP, l.columnWidth); kotlin.test.assertTrue(l.cardMaxWidth <= ArenaDuelLayout.CARD_MAX_DP)
    }
    @Test fun landscapeArenaShrinksFirstThenCards() {
        // Fold5 inner in landscape (about 829 × 600 dp of duel area): one large column if it fits, else the split.
        val fold = ArenaDuelLayout.of(829, 600, 1.15f, 1.3f, tight = false)
        assertEquals(600 - 24, sum(fold.split)); kotlin.test.assertTrue(fold.split.backdrop >= ArenaDuelLayout.BACKDROP_SHORT_MIN_DP)
        // A phone on its side (about 800 × 330): the arena at its floor, the cards smaller, the party unchanged.
        val phone = ArenaDuelLayout.of(800, 330, 1f, 1f, tight = true)
        // (Here even the arena's floor doesn't fit: the cards stop at CARD_MIN_DP and the arena keeps the rest, 72 dp.)
        assertEquals(ArenaDuelLayout.CARD_MIN_DP, phone.cardMaxHeight); assertEquals(306 - 62 - 84 - 88, phone.split.backdrop)
        assertEquals(330 - 24, sum(phone.split))
        assertEquals(ArenaLayout.split(330 - 24, 1, 1f, true).party, phone.split.party)
    }
}
