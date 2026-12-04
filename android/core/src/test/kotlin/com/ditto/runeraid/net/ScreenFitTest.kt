package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** When the player app holds a phone in portrait (a fight on a window too short to play sideways). Window sizes in dp, from the lab phones. */
class ScreenFitTest {
    private val foldCover = 344 // Galaxy Z Fold5 cover screen: 344 x 882
    private val pixel = 411 // Pixel 10a: 411 x 923
    private val foldInner = 690 // Galaxy Z Fold5 inner screen: 690 x 829

    @Test
    fun aFightOnTheFoldCoverIsHeldInPortrait() {
        assertTrue(ScreenFit.lockPortrait(inRoom = true, smallestWidthDp = foldCover))
    }

    @Test
    fun outsideARoomEveryWindowRotates() {
        assertFalse(ScreenFit.lockPortrait(inRoom = false, smallestWidthDp = foldCover))
        assertFalse(ScreenFit.lockPortrait(inRoom = false, smallestWidthDp = pixel))
    }

    @Test
    fun thePixelAndTheInnerScreenRotateInAFight() {
        assertFalse(ScreenFit.lockPortrait(inRoom = true, smallestWidthDp = pixel))
        assertFalse(ScreenFit.lockPortrait(inRoom = true, smallestWidthDp = foldInner))
    }

    @Test
    fun anUnknownWindowSizeNeverLocks() {
        // Configuration.SMALLEST_SCREEN_WIDTH_DP_UNDEFINED is 0.
        assertFalse(ScreenFit.lockPortrait(inRoom = true, smallestWidthDp = 0))
    }
}
