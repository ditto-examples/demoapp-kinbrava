package com.ditto.runeraid.android

// The effects timeline (docs/superpowers/specs/2026-11-22-android-fight-performance-design.md, "Decided 6"; guide 06,
// "Adding an effect on Android"): which effects are alive at a time and how far along each one is. Pure (no Compose,
// no clock): `Fx.kt` drives it from a frame clock that runs only while something is alive. Android only.

/** One kind of effect: how long it plays, whether it loops, and whether it carries information. */
interface FxEffect {
    /** How long one play lasts (ms). An effect of 0 ms or less is never active. */
    val durationMs: Long

    /** A looping effect restarts at the end of each play and stays until it's removed. */
    val loops: Boolean get() = false

    /**
     * True when the effect tells the player something no text does (so it still shows with reduced effects). Decorative
     * motion is false: reduced effects leave it out.
     */
    val carriesInfo: Boolean get() = false
}

/** Whether [effect] shows at this effects level: decorative motion is left out with reduced effects. */
fun fxShows(effect: FxEffect, reduced: Boolean): Boolean = !reduced || effect.carriesInfo

/** The effects added to one layer, in the order they were added. Main thread only (not synchronized). */
class FxTimeline<E : FxEffect> {
    /**
     * [effect] starting at [atMs] (the same clock the reader passes as `nowMs`). [id] is unique within the timeline
     * (insertion order), so the same effect added twice at the same time is two entries with two keys.
     */
    data class Entry<E>(val effect: E, val atMs: Long, val id: Long)

    /** An effect alive now, [progress] from 0 (its start) towards 1 (its end; a loop wraps back to 0). */
    data class Active<E>(val effect: E, val progress: Float)

    private val list = ArrayList<Entry<E>>()
    private var nextId = 0L

    /** Everything added and not yet pruned or removed, in the order it was added. */
    val entries: List<Entry<E>> get() = list.toList()

    val size: Int get() = list.size

    /** Adds [effect], starting at [atMs] (it may be in the future: it is not active until then). */
    fun add(effect: E, atMs: Long) {
        list += Entry(effect, atMs, nextId++)
    }

    /** Removes every entry of [effect] (a loop, or an effect cut short). True when something was removed. */
    fun remove(effect: E): Boolean = list.removeAll { it.effect == effect }

    fun clear() = list.clear()

    /** Removes every entry [drop] matches, keeping the order. True when something was removed. */
    fun removeIf(drop: (E) -> Boolean): Boolean = list.removeAll { drop(it.effect) }

    /** The effects alive at [nowMs] with their progress, in the order they were added. Changes nothing. */
    fun active(nowMs: Long): List<Active<E>> {
        if (list.isEmpty()) return emptyList()
        val out = ArrayList<Active<E>>(list.size)
        for (e in list) progress(e, nowMs)?.let { out += Active(e.effect, it) }
        return out
    }

    /** [entry]'s progress at [nowMs], or null when it isn't alive (not started, ended, or 0 ms long). */
    fun progress(entry: Entry<E>, nowMs: Long): Float? {
        val d = entry.effect.durationMs
        val t = nowMs - entry.atMs
        if (d <= 0 || t < 0) return null
        if (entry.effect.loops) return (t % d).toFloat() / d
        return if (t >= d) null else t.toFloat() / d
    }

    /** Drops the effects that have ended by [nowMs], keeping the order of the rest. True when something was dropped. */
    fun prune(nowMs: Long): Boolean = list.removeAll { ended(it, nowMs) }

    /**
     * True when nothing is alive at [nowMs] or later: every effect has ended (an effect that starts later still counts,
     * so a clock keeps running for it).
     */
    fun isEmpty(nowMs: Long): Boolean = list.all { ended(it, nowMs) }

    private fun ended(e: Entry<E>, nowMs: Long): Boolean {
        val d = e.effect.durationMs
        if (d <= 0) return true
        if (e.effect.loops) return false
        return nowMs - e.atMs >= d
    }
}
