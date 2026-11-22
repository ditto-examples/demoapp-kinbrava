package com.ditto.runeraid.net

/**
 * Hands a shown thing over to its replacement without a gap: the hold on what's on screen is [release]d only once the
 * next one has [arrived]. RoomBackdropView uses it with SharedDecodes holds (H = the hold's Job), so a room background
 * whose decode takes longer than the 5 s release delay can't leave the panel drawing the previous, recycled bitmap.
 * Main thread only (a composable's effects); pure so it's unit tested (HoldHandoffTest).
 */
class HoldHandoff<H : Any>(private val release: (H) -> Unit) {
    private var shown: H? = null
    private var pending: H? = null

    /** A new hold whose image is on its way; a still-pending older one is let go (its image never got shown). */
    fun start(hold: H) {
        pending?.let(release)
        pending = hold
    }

    /** [hold]'s image is on screen now: the previous shown hold is let go. A superseded hold's late arrival is ignored. */
    fun arrived(hold: H) {
        if (pending !== hold) return
        shown?.let(release)
        shown = hold
        pending = null
    }

    /** Nothing is shown any more (no room, or the panel left): let every hold go. */
    fun clear() {
        pending?.let(release)
        shown?.let(release)
        pending = null
        shown = null
    }
}
