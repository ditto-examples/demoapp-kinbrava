package com.ditto.runeraid.rules

/**
 * How long a phone with no clock offset yet waits, after receiving `ArenaStart`, before it starts at once
 * ([ArenaStartDecision.Now] "no offset"). Swift twin: `arenaStartOffsetWaitMs`.
 */
const val ARENA_START_OFFSET_WAIT_MS = 2_500L

/** When a phone starts its Arena match, on its own monotonic clock. Swift twin: `ArenaStartDecision`. */
sealed class ArenaStartDecision {
    /** Start when this phone's own monotonic clock reads [localMs]. */
    data class At(val localMs: Long) : ArenaStartDecision()

    /** No offset to the opponent yet and the wait is not over: ask again on the next offset sample (or the next tick). */
    object WaitForOffset : ArenaStartDecision() {
        override fun toString() = "WaitForOffset"
    }

    /**
     * Give up on the agreed moment; [reason] is "late" (it has passed), "no offset" (the wait ran out) or "implausible"
     * (too far ahead). [ArenaStartFlow] starts at once for "late", else at `max(own countdown end, now)`.
     */
    data class Now(val reason: String) : ArenaStartDecision()
}

/** The furthest ahead of now a start may be to be believed (a countdown is a few seconds). Swift twin: `arenaStartMaxLeadMs`. */
const val ARENA_START_MAX_LEAD_MS = 10_000L

/** `a - b` that stops at the Long limits instead of wrapping (the Swift twin saturates the same way). */
private fun saturatingSub(a: Long, b: Long): Long = when {
    b > 0 && a < Long.MIN_VALUE + b -> Long.MIN_VALUE
    b < 0 && a > Long.MAX_VALUE + b -> Long.MAX_VALUE
    else -> a - b
}

/**
 * Turns the agreed start (`ArenaStart.start_match_ms`, a moment on the match clock) into this phone's own start.
 *
 * Match clock (`ArenaClient.matchNowMs`): the monotonic clock of the phone with the smaller peer key (the clock
 * owner); the other phone's match time is `local + offsetMs` (`StreamHub.clockOffsetMs`). So for the other phone
 * `local = startMatchMs - offsetMs`: a positive offset (its clock is behind the owner's) starts it earlier on its own
 * clock, a negative one later. The owner's local clock is the match clock.
 *
 * Clock: [localNowMs] is this phone's monotonic clock (`StreamHub.monotonicMs()`, the same `elapsedRealtime` base as
 * `now()`), and the returned [ArenaStartDecision.At] is on that same clock.
 *
 * Branch order (never throws, never wraps):
 * 1. The owner's local start is [startMatchMs]. Otherwise, with no [offsetMs] the phone waits (`WaitForOffset`)
 *    until [waitedMs] (time since `ArenaStart` arrived, negative counts as 0) reaches [ARENA_START_OFFSET_WAIT_MS],
 *    then `Now("no offset")`. With an offset the local start is `startMatchMs - offsetMs`, saturating at the Long limits.
 * 2. Local start before [localNowMs]: `Now("late")` (exactly now is still `At`).
 * 3. Local start more than [ARENA_START_MAX_LEAD_MS] after [localNowMs]: `Now("implausible")` (exactly at the cap is `At`).
 * 4. Otherwise `At(local)`.
 */
fun arenaStartDecision(
    startMatchMs: Long,
    offsetMs: Long?,
    localNowMs: Long,
    isClockOwner: Boolean,
    waitedMs: Long,
): ArenaStartDecision {
    val local = when {
        isClockOwner -> startMatchMs
        offsetMs == null -> {
            return if (waitedMs >= ARENA_START_OFFSET_WAIT_MS) ArenaStartDecision.Now("no offset") else ArenaStartDecision.WaitForOffset
        }
        else -> saturatingSub(startMatchMs, offsetMs)
    }
    if (local < localNowMs) return ArenaStartDecision.Now("late")
    if (saturatingSub(local, localNowMs) > ARENA_START_MAX_LEAD_MS) return ArenaStartDecision.Now("implausible")
    return ArenaStartDecision.At(local)
}
