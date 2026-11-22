package com.ditto.runeraid.net

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Decoded sheets (an animated monster's, MonsterAnimationArt.kt) shared by key while any tile [hold]s them. Decoded once;
 * when the last holder goes they're [recycle]d after [schedule]'s delay (the app: 5 s on the main looper), unless a tile
 * takes them again first (a fold recreates the screen at once).
 *
 * A holder that goes away while the first decode is still running (fold, leaving the room, reconnect) still releases,
 * and the decode it started is kept until the release timer recycles it, never leaked or held for the process's life.
 * Pure (no Android) so the lifecycle is unit tested (SharedDecodesTest).
 */
class SharedDecodes<T : Any>(
    private val recycle: (T) -> Unit,
    private val schedule: (() -> Unit) -> Unit,
) {
    private val loaded = HashMap<Int, T>()
    private val users = HashMap<Int, Int>()

    @Synchronized fun users(key: Int): Int = users[key] ?: 0
    @Synchronized fun loaded(key: Int): T? = loaded[key]

    /**
     * One more user of [key]'s sheets, decoded now unless another holder has them. Pair every call with [release], in a
     * `finally` that also covers this call (as [hold] does): the count goes up before the decode, so a cancellation
     * during it must still release. The decode itself always runs to the end, so its bitmaps are either kept (and
     * released with the rest) or recycled; a cancelled caller then gets the CancellationException.
     */
    suspend fun acquire(key: Int, decode: suspend () -> T?): T? {
        synchronized(this) {
            users[key] = (users[key] ?: 0) + 1
            loaded[key]?.let { return it }
        }
        val decoded = withContext(NonCancellable) { decode() }
        val result = synchronized(this) {
            val existing = loaded[key]
            when {
                existing != null -> { decoded?.let(recycle); existing }
                decoded != null && (users[key] ?: 0) > 0 -> { loaded[key] = decoded; decoded }
                else -> { decoded?.let(recycle); null }
            }
        }
        currentCoroutineContext().ensureActive()
        return result
    }

    /** One user fewer; when none are left after [schedule]'s delay, the sheets are recycled. */
    fun release(key: Int) {
        synchronized(this) { users[key] = ((users[key] ?: 1) - 1).coerceAtLeast(0) }
        schedule {
            val gone = synchronized(this) { if ((users[key] ?: 0) == 0) loaded.remove(key) else null }
            gone?.let(recycle)
        }
    }

    /** Holds [key]'s sheets for as long as the caller's coroutine lives ([onLoaded] gets them once decoded). */
    suspend fun hold(key: Int, decode: suspend () -> T?, onLoaded: (T?) -> Unit) {
        try {
            onLoaded(acquire(key, decode))
            awaitCancellation()
        } finally {
            release(key)
        }
    }
}
