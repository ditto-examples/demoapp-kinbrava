package com.ditto.runeraid.sound

/**
 * Debounce for "another app's audio is playing" (Android, game sound). Other audio means more active media playbacks than
 * the game's own live voices. The value changes only after the new reading held for [holdMs]; a flicker resets the clock.
 * Call [observe] on every playback callback and once more [holdMs] later, so a steady reading can commit.
 */
class OtherAudioGate(private val holdMs: Long = 1000) {
    private var current = false
    private var pending: Boolean? = null
    private var since = 0L

    /** Sets the settled value from a reading taken outside the gate (launch / resume), dropping any pending change. */
    fun reset(value: Boolean) {
        current = value
        pending = null
    }

    /** True while a changed reading waits out its hold (the caller should look again). */
    val isPending: Boolean get() = pending != null

    /** The new "other audio playing" value when it changed after being stable for [holdMs]; otherwise null. */
    fun observe(activeMedia: Int, ownVoices: Int, nowMs: Long): Boolean? {
        val other = activeMedia > ownVoices
        if (other == current) {
            pending = null
            return null
        }
        if (pending != other) {
            pending = other
            since = nowMs
        }
        if (nowMs - since < holdMs) return null
        current = other
        pending = null
        return other
    }
}
