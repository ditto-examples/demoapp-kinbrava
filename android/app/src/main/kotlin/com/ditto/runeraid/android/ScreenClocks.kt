package com.ditto.runeraid.android

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay

// The clocks of the screens around the fight (Task 7 of docs/superpowers/specs/2026-11-22-android-fight-performance-design.md):
// the room results' "n s", the Arena's countdown and match clock, the lobby's dots. Each lives in the leaf that shows
// it and wakes only when its text changes (a whole-seconds countdown on its second boundaries), so the screen around
// it never recomposes for the time. Android only; iOS is unchanged.

/** Whole seconds shown for [msLeft] (rounded up, so it reads 1 until the time is out; 0 after). */
fun wholeSecondsLeft(msLeft: Long): Int = ((msLeft.coerceAtLeast(0) + 999) / 1000).toInt()

/**
 * Ms until [wholeSecondsLeft] changes, from [msLeft] now: it drops when [msLeft] reaches the next whole second below.
 * Null once the time is out (nothing left to change).
 */
fun msToNextWholeSecond(msLeft: Long): Long? = if (msLeft <= 0) null else (msLeft - 1) % 1000 + 1

/** Ms from [nowMs] to the next multiple of [stepMs] (1..[stepMs]). */
fun msToNextStep(nowMs: Long, stepMs: Long): Long = stepMs - Math.floorMod(nowMs, stepMs)

/** The lobby's "Waiting for the host to start" dots at [nowMs]: none to three, one more every 500 ms. */
fun waitingDots(nowMs: Long): String = ".".repeat(((nowMs / 500) % 4).toInt())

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
