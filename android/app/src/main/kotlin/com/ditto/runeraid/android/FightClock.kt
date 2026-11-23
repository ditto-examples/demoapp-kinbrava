package com.ditto.runeraid.android

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import kotlinx.coroutines.delay

// The fight's one clock (docs/superpowers/specs/2026-11-22-android-fight-performance-design.md; Review 1 A6, Review 3
// S4). One loop per screen writes `SystemClock.elapsedRealtime()` on a frame every 50 ms (the step today's `now`
// ticker had), and each reader reads it only where it's drawn: in `graphicsLayer`/`drawBehind`, or behind a
// `derivedStateOf` that changes only when what it shows changes (the room clock's seconds, the countdown's tenths, the
// power number). So the fight body never recomposes for the clock. Android only; iOS is unchanged.

/** The step between the clock's writes (ms): today's `now` ticker's. */
const val FIGHT_CLOCK_STEP_MS = 50L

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

/** The last second's 83 ms flash on [now]. */
fun flashOn(now: Long): Boolean = (now / 83) % 2 == 0L

/**
 * A countdown in tenths, rounded half up as `String.format("%.1f")` rounds [ms] / 1000: 2450 → 25 ("2.5s"). The
 * countdown text changes exactly when this does.
 */
fun countdownTenths(ms: Int): Int = (ms.coerceAtLeast(0) + 50) / 100

/** "2.4s" from [countdownTenths], formatted by hand (no `String.format` 10 times a second). */
fun tenthsText(tenths: Int): String = "${tenths / 10}.${tenths % 10}s"

/** "2.4s" for [ms] left; the same text as `String.format(Locale.US, "%.1fs", ms / 1000.0)`. */
fun telegraphSeconds(ms: Int): String = tenthsText(countdownTenths(ms))

/** The room clock's whole seconds for [ms] left (rounded up, so it reads 0:01 until the clock runs out). */
fun roomClockSeconds(ms: Int): Int = (ms.coerceAtLeast(0) + 999) / 1000

/** "1:05" for [secs] ([roomClockSeconds]), formatted by hand. */
fun roomClockSecondsText(secs: Int): String {
    val s = secs % 60
    return "${secs / 60}:" + (if (s < 10) "0$s" else "$s")
}

/** "1:05" (rounded up, so it reads 0:01 until the clock runs out). */
fun roomClockText(ms: Int): String = roomClockSecondsText(roomClockSeconds(ms))
