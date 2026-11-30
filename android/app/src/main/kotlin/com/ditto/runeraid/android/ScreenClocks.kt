package com.ditto.runeraid.android

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import com.ditto.runeraid.net.msToNextStep
import com.ditto.runeraid.net.msToNextWholeSecond
import com.ditto.runeraid.net.wholeSecondsLeft
import kotlinx.coroutines.delay

// The clocks of the screens around the fight (Task 7 of docs/superpowers/specs/2026-11-22-android-fight-performance-design.md):
// the room results' "n s", the Arena's countdown and match clock, the lobby's dots. Each lives in the leaf that shows
// it and wakes only when its text changes (a whole-seconds countdown on its second boundaries), so the screen around
// it never recomposes for the time. Android only; iOS is unchanged.

/**
 * The whole seconds left until [deadlineMs] (elapsedRealtime), recomputed only on its second boundaries
 * ([msToNextWholeSecond]); it stops at 0. Read it in the leaf that shows the number.
 */
@Composable
fun rememberWholeSecondsLeft(deadlineMs: Long): State<Int> =
    produceState(wholeSecondsLeft(deadlineMs - SystemClock.elapsedRealtime()), deadlineMs) {
        while (true) {
            val left = deadlineMs - SystemClock.elapsedRealtime()
            value = wholeSecondsLeft(left)
            delay(msToNextWholeSecond(left) ?: break)
        }
    }

/** elapsedRealtime, refreshed on every multiple of [stepMs] (the lobby dots' 500 ms); never runs when [running] is false. */
@Composable
fun rememberSteppedNow(stepMs: Long, running: Boolean = true): State<Long> =
    produceState(SystemClock.elapsedRealtime(), stepMs, running) {
        while (running) {
            delay(msToNextStep(SystemClock.elapsedRealtime(), stepMs))
            value = SystemClock.elapsedRealtime()
        }
    }
