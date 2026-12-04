package com.ditto.runeraid.android

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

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

/**
 * [rememberWholeSecondsLeft] for a deadline that is re-sent with every update: a tournament match's end is worked out
 * again from each host State's `ms_left` (`TourneyMatchClientCore.liveEndsAtMs`), so it moves by a few ms ten times a
 * second. [deadlineMs] is read only inside the producer (a snapshot read), never in composition: a new deadline restarts
 * the wait for the next second, not the caller's composition or the producer's effect (Task 6b: keyed on the deadline,
 * the match clock recomposed and relaunched its effect on every State). The number is the same as the keyed form's.
 */
@Composable
fun rememberWholeSecondsLeft(deadlineMs: () -> Long): State<Int> {
    val latest = rememberUpdatedState(deadlineMs)
    val initial = Snapshot.withoutReadObservation { wholeSecondsLeft(deadlineMs() - SystemClock.elapsedRealtime()) }
    return produceState(initial) {
        snapshotFlow { latest.value() }.collectLatest { deadline ->
            while (true) {
                val left = deadline - SystemClock.elapsedRealtime()
                value = wholeSecondsLeft(left)
                delay(msToNextWholeSecond(left) ?: break)
            }
        }
    }
}

/**
 * The duel's match clock (`ArenaMatchClock`): the whole seconds left to [com.ditto.runeraid.net.DuelUi.liveEndsAtMs], or
 * null when there is no end (the clock shows "0:00"). Only whether there is an end is read in composition; the end itself
 * only inside the producer ([rememberWholeSecondsLeft]'s provider form), so a tournament match's end, worked out again
 * from every host State, recomposes nothing until the shown second changes (Task 6b).
 */
@Composable
fun rememberMatchClockSeconds(state: State<com.ditto.runeraid.net.DuelUi>): Int? {
    val hasEnd by remember(state) { derivedStateOf { state.value.liveEndsAtMs != null } }
    if (!hasEnd) return null
    val s by rememberWholeSecondsLeft { state.value.liveEndsAtMs ?: 0L }
    return s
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
