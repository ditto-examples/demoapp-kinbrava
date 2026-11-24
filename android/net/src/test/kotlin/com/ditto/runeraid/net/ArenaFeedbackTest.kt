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
        // MAX_COLUMN_DP wide unless it fills a tablet, the heights summing to the area and the party keeping its card (the gauge ≥ 28 dp).
        for (w in listOf(300, 344, 412, 658, 829, 1200, 2000)) for (h in listOf(300, 330, 420, 600, 700, 900)) {
            for (fs in listOf(1f, 1.3f)) for (fill in listOf(false, true)) {
                val l = ArenaDuelLayout.of(w, h, minOf(fs, 1.15f), fs, tight = h < 520, fillWidth = fill)
                kotlin.test.assertTrue(l.columnWidth <= (if (fill) w else ArenaDuelLayout.MAX_COLUMN_DP) && l.columnWidth <= w)
                kotlin.test.assertTrue(4 * l.cardMaxWidth + 3 * ArenaDuelLayout.CARD_GAP_DP <= maxOf(l.columnWidth, 4 * ArenaDuelLayout.CARD_DEFAULT_MAX_DP + 24) || !l.large)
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
    @Test fun aTabletFillsTheWidthAPhoneStaysCentred() {
        // Tablet (smallest width ≥ TABLET_SW_DP, user 2026-11-23 "grow wider"): the column is the whole width, cards bigger.
        val tab = ArenaDuelLayout.of(1600, 900, 1f, 1f, false, fillWidth = true)
        assertEquals(1600, tab.columnWidth); kotlin.test.assertTrue(tab.cardMaxWidth > ArenaDuelLayout.CARD_MAX_DP)
        assertEquals(900 - 24, sum(tab.split))
        // A phone on its side, as wide but not a tablet: the centred cap, nothing changes.
        val phone = ArenaDuelLayout.of(1600, 900, 1f, 1f, false)
        assertEquals(ArenaDuelLayout.MAX_COLUMN_DP, phone.columnWidth); kotlin.test.assertTrue(phone.cardMaxWidth <= ArenaDuelLayout.CARD_MAX_DP)
    }
    @Test fun tabletLandscapeGrowsWiderInOneColumn() {
        // Pixel Tablet in landscape: about 1232 × 700 dp of duel area at font 1.0.
        val l = ArenaDuelLayout.of(1232, 700, 1f, 1f, tight = false, fillWidth = true)
        assertEquals(1232, l.columnWidth); assertEquals(true, l.large)
        assertEquals(700 - 24, sum(l.split))
        // Cards past the phone cap, at the card aspect, within their quarter of the row and within the height.
        kotlin.test.assertTrue(l.cardMaxWidth > ArenaDuelLayout.CARD_MAX_DP && l.cardMaxHeight > ArenaDuelLayout.CARD_TALL_MAX_DP, "$l")
        kotlin.test.assertTrue(4 * l.cardMaxWidth + 3 * ArenaDuelLayout.CARD_GAP_DP <= l.columnWidth)
        assertEquals(l.cardMaxHeight + 12, l.split.hand)
        // The arena keeps its share of the height it splits with the hand, and its large minimum; the card keeps its aspect.
        val room = l.split.hand + l.split.backdrop
        kotlin.test.assertTrue(l.split.backdrop >= Math.round(room * ArenaDuelLayout.TABLET_ARENA_SHARE) && l.split.backdrop >= ArenaDuelLayout.BACKDROP_LARGE_MIN_DP, "$l")
        assertEquals(Math.round(l.cardMaxHeight / ArenaDuelLayout.CARD_ASPECT), l.cardMaxWidth)
        kotlin.test.assertTrue(l.split.party >= ArenaDuelLayout.largeMemberDp(1f))
        // 2v2 (two party cards) in landscape: no room for the large hand, so the cards keep the width a quarter of the old
        // 720 dp column gave them; the whole height is still used.
        val two = ArenaDuelLayout.of(1232, 700, 1f, 1f, tight = false, partySize = 2, fillWidth = true)
        assertEquals(700 - 24, sum(two.split)); assertEquals(1232, two.columnWidth)
        assertEquals((ArenaDuelLayout.MAX_COLUMN_DP - 3 * ArenaDuelLayout.CARD_GAP_DP) / 4, two.cardMaxWidth)
    }
    @Test fun tabletPortraitGrowsWiderInOneColumn() {
        // Pixel Tablet in portrait: about 768 × 1150 dp. Wider than the old 720 cap; each card a quarter of the row.
        val l = ArenaDuelLayout.of(768, 1150, 1f, 1f, tight = false, fillWidth = true)
        assertEquals(768, l.columnWidth); assertEquals(1150 - 24, sum(l.split))
        assertEquals((768 - 3 * ArenaDuelLayout.CARD_GAP_DP) / 4, l.cardMaxWidth)
        assertEquals(Math.round(l.cardMaxWidth * ArenaDuelLayout.CARD_ASPECT), l.cardMaxHeight)
        kotlin.test.assertTrue(l.split.backdrop >= l.split.hand)
    }
    @Test fun fillWidthChangesNothingAtOrUnderTheCap() {
        // Fold5 inner (658 wide), the cover, phones: the same layout whichever way fillWidth is (they're never tablets anyway).
        for (w in listOf(312, 344, 412, 658, 720)) for (h in listOf(330, 600, 700, 900)) for (fs in listOf(1f, 1.3f)) {
            assertEquals(ArenaDuelLayout.of(w, h, minOf(fs, 1.15f), fs, h < 520), ArenaDuelLayout.of(w, h, minOf(fs, 1.15f), fs, h < 520, fillWidth = true), "$w×$h@$fs")
        }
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
