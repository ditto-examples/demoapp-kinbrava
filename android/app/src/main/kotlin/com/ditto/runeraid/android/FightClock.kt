package com.ditto.runeraid.android

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import com.ditto.runeraid.net.FIGHT_CLOCK_STEP_MS
import kotlinx.coroutines.delay

// The fight's one clock (docs/superpowers/specs/2026-11-22-android-fight-performance-design.md; Review 1 A6, Review 3
// S4). One loop per screen writes `SystemClock.elapsedRealtime()` on a frame every 50 ms (the step today's `now`
// ticker had), and each reader reads it only where it's drawn: in `graphicsLayer`/`drawBehind`, or behind a
// `derivedStateOf` that changes only when what it shows changes (the room clock's seconds, the countdown's tenths, the
// power number). So the fight body never recomposes for the clock. Android only; iOS is unchanged.

/**
 * The fight clock (elapsedRealtime ms, the base `receivedAtMs` uses), written on a frame every [FIGHT_CLOCK_STEP_MS],
 * so every reader wakes in the same frame. The frame clock pauses while the app is stopped, and so does this.
 */
@Composable
fun rememberFightClock(): State<Long> {
    val clock = remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(clock) {
        // A 50 ms grid: wait for the next step, then write on the next frame (frame-aligned), so the steps average 50 ms
        // as today's `delay(50)` ticker's did, rather than 50 ms plus a frame.
        var next = clock.longValue + FIGHT_CLOCK_STEP_MS
        while (true) {
            val wait = next - SystemClock.elapsedRealtime()
            if (wait > 0) delay(wait)
            val written = withFrameMillis { SystemClock.elapsedRealtime().also { clock.longValue = it } }
            next += FIGHT_CLOCK_STEP_MS
            // Late by more than a step (a long frame, the app stopped): start the grid again from here.
            if (next <= written) next = written + FIGHT_CLOCK_STEP_MS
        }
    }
    return clock
}

/**
 * The fight clock of the screen above ([rememberFightClock], provided around the fight). Static: the State object never
 * changes, so providing it recomposes nothing; readers subscribe by reading `.value` where they draw. Null outside a
 * fight.
 */
val LocalFightClock = staticCompositionLocalOf<State<Long>?> { null }

/** The fight clock above, or a new one when there is none (outside a fight). */
@Composable
fun fightClock(): State<Long> = LocalFightClock.current ?: rememberFightClock()
