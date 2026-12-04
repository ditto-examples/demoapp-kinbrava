package com.ditto.runeraid.android

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Regression test for the tournament duel's match clock (Task 6b, phase 7). A host-run match's end is worked out again
 * from every State's `ms_left`, so `DuelUi.liveEndsAtMs` moves by a few ms ten times a second. Keyed on that deadline,
 * `ArenaMatchClock` recomposed and relaunched its `produceState` effect on every State (seen in a composition trace on
 * the Pixel 10a: 79 clock recompositions and 95 effect restarts in 8 s). Read through [rememberWholeSecondsLeft]'s
 * provider form it recomposes only when the shown number changes. A headless Compose runtime (no UI) drives it.
 * (`SystemClock.elapsedRealtime()` is 0 in these JVM tests, so a deadline of 89 900 shows 90.)
 */
class MatchClockRecompositionTest {
    private class NoNodes : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) {}
        override fun insertBottomUp(index: Int, instance: Unit) {}
        override fun remove(index: Int, count: Int) {}
        override fun move(from: Int, to: Int, count: Int) {}
        override fun onClear() {}
    }

    /** One duel update: the deadline and the power, which changes with every State (as `DuelUi`). */
    private data class Update(val endsAtMs: Long?, val power: Int)

    /**
     * Runs [clock] (the clock leaf, reading the duel state as `ArenaMatchClock` does) through [updates], one frame each,
     * and returns how often the leaf composed again after its first frame and the seconds it showed after each update.
     */
    private fun <T> run(updates: List<T>, clock: @Composable (State<T>) -> Int?): Pair<Int, List<Int?>> = runBlocking {
        val frames = BroadcastFrameClock()
        withContext(frames) {
            val recomposer = Recomposer(coroutineContext)
            val job = launch { recomposer.runRecomposeAndApplyChanges() }
            val composition = Composition(NoNodes(), recomposer)
            val duel = mutableStateOf(updates.first())
            var composed = 0
            var shown: Int? = -1
            val seen = mutableListOf<Int?>()
            composition.setContent {
                composed++
                shown = clock(duel)
            }
            suspend fun settle() = repeat(5) { Snapshot.sendApplyNotifications(); frames.sendFrame(0L); yield() }
            settle()
            val first = composed
            seen += shown
            for (u in updates.drop(1)) {
                duel.value = u
                settle()
                seen += shown
            }
            composition.dispose()
            recomposer.cancel()
            job.cancel()
            (composed - first) to seen
        }
    }

    /** Twenty States 100 ms apart, the end jittering by a few ms, the power ticking: the shown time stays 90. */
    private val jitter = (0 until 20).map { i -> Update(89_900L + listOf(0, 3, -2, 5, 1)[i % 5], power = 1000 + 100 * i) }

    @Test
    fun aJitteringEndNoLongerRecomposesTheClock() {
        val (composed, seen) = run(jitter) { state ->
            val s by rememberWholeSecondsLeft { state.value.endsAtMs ?: 0L }
            s
        }
        assertEquals(List(20) { 90 }, seen)
        assertEquals(0, composed, "the clock composed again on a State")
    }

    @Test
    fun theKeyedFormRecomposedOnEveryState() {
        // The form before Task 6b (ArenaMatchClock read the end in composition and keyed the producer on it): every
        // State that moved the end recomposed the leaf and restarted its effect. Kept as the measured cause.
        val (composed, seen) = run(jitter) { state ->
            val ends by remember(state) { derivedStateOf { state.value.endsAtMs } }
            val s by rememberWholeSecondsLeft(ends ?: 0L)
            s
        }
        assertEquals(List(20) { 90 }, seen)
        assertEquals(jitter.zipWithNext().count { (a, b) -> a.endsAtMs != b.endsAtMs }, composed)
    }

    @Test
    fun aRealNewEndStillShowsAtOnce() {
        // A deadline that really moves (a relaunched host's new ms_left) shows on the next frame, as the keyed form did.
        val updates = listOf(Update(90_000L, 0), Update(89_998L, 100), Update(42_000L, 200), Update(41_999L, 300), Update(null, 400))
        val (_, seen) = run(updates) { state ->
            val s by rememberWholeSecondsLeft { state.value.endsAtMs ?: 0L }
            s
        }
        assertEquals(listOf(90, 90, 42, 42, 0), seen)
    }

    /** Round 2 (review Minor): the real match clock's logic, [rememberMatchClockSeconds], on real [DuelUi] updates. */
    private fun duel(endsAtMs: Long?, power: Int) = com.ditto.runeraid.net.DuelUi(live = true, liveEndsAtMs = endsAtMs,
        me = com.ditto.runeraid.rules.ArenaHeroView(100, 100, power, listOf(1, 2), com.ditto.runeraid.rules.Element.PHYSICAL,
            glowing = false, knockedOut = false))

    @Test
    fun theMatchClockIgnoresAJitteringEnd() {
        val updates = jitter.map { duel(it.endsAtMs, it.power) }
        val (composed, seen) = run(updates) { state -> rememberMatchClockSeconds(state) }
        assertEquals(List(20) { 90 }, seen)
        assertEquals(0, composed, "ArenaMatchClock's seconds recomposed on a State")
    }

    @Test
    fun theMatchClockShowsNoEndThenTheEnd() {
        // No end yet: null ("0:00"); an end arrives: its seconds at once; a real new end; the end goes again: null.
        val updates = listOf(duel(null, 0), duel(null, 100), duel(89_900L, 200), duel(42_000L, 300), duel(null, 400))
        val (_, seen) = run(updates) { state -> rememberMatchClockSeconds(state) }
        assertEquals(listOf(null, null, 90, 42, null), seen)
    }
}
