package com.ditto.runeraid.net

/**
 * Android's portrait hold for a fight on a cover screen, pinned down by the unit tests (`ScreenFitTest`). iPhones and the
 * Duo don't need it (their shorter side is at least 375 points). Pure; the activity applies it.
 */
object ScreenFit {
    /**
     * A window whose shorter side is under this (dp) can't hold a fight sideways: monsters, hand and party need more
     * height than it has. The Fold5's cover screen (344 dp) is under it; the Pixel 10a (411 dp) and every unfolded
     * screen are over it, so they keep rotating freely.
     */
    const val MIN_FIGHT_SIDE_DP = 380

    /**
     * Whether to hold the phone in portrait: only in a room (a fight or its room results) on a window whose shorter
     * side is under [MIN_FIGHT_SIDE_DP]. The shorter side doesn't change when the phone turns, so the answer can't flip
     * back and forth with the rotation it causes; it changes when the phone folds or unfolds, and on leaving the room.
     * [smallestWidthDp] 0 (unknown) never locks.
     */
    fun lockPortrait(inRoom: Boolean, smallestWidthDp: Int): Boolean =
        inRoom && smallestWidthDp in 1 until MIN_FIGHT_SIDE_DP
}
