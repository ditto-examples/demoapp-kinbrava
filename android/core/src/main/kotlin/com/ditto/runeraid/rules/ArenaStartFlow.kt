package com.ditto.runeraid.rules

/**
 * One phone's Arena start, from the Hello exchange to the hero (protocol 9). Both phones enter the countdown on the
 * Hello exchange ([beginCountdown]). The clock owner (the smaller peer key, whose monotonic clock is the match clock)
 * names the start once: its now + the countdown, sent as `ArenaStart.start_match_ms`, and starts there itself. The
 * other phone keeps its own countdown on screen until `ArenaStart` arrives ([onStart]), then moves it to the agreed
 * moment through [arenaStartDecision]; while that says "wait for an offset" it asks again on every [tick]. With no
 * `ArenaStart` at all its own countdown starts it ("now:no start message"). A match always starts.
 *
 * The fallbacks: "late" (the agreed moment has passed, so the owner is already playing) starts at once; "no offset"
 * (no Pong within [ARENA_START_OFFSET_WAIT_MS]) and "implausible" (a start too far ahead to believe) start at
 * `max(own countdown end, now)`, as before protocol 9: the agreed moment is never before the phone's own countdown
 * end, so starting earlier would be a head start. Until the hero starts, every [tick] with an offset decides again
 * with the hub's current one (its best of the recent samples), so a better sample moves the target, earlier or
 * later, by the few ms it corrects; a start once made is final.
 *
 * Times: every `local…` value is this phone's own monotonic clock, the base of `StreamHub.clockOffsetMs` (Android
 * `StreamHub.monotonicMs()` == `ArenaClient.now()`; Swift `StreamHub.nowMs()`). For the owner that clock is the
 * match clock. Not thread-safe: the client calls it under its own lock (Android) or on the main actor (Swift).
 * Swift twin: `ArenaStartFlow` (RRFormat), same vectors in the tests.
 */
class ArenaStartFlow(val isClockOwner: Boolean, private val countdownMs: Long) {
    private val flow = LongArray(11).also { it[4] = countdownMs; it[5] = if (isClockOwner) 1 else 0 }
    val targetLocalMs: Long? get() = flow[0].takeIf { flow[6] != 0L }
    val agreedMatchMs: Long? get() = flow[1].takeIf { flow[7] != 0L }
    val started: Boolean get() = flow[9] != 0L
    val waitingForOffset: Boolean get() = flow[8] != 0L
    val via: String get() = when (flow[10]) {
        1L -> "at"
        2L -> "now:late"
        3L -> "now:no offset"
        4L -> "now:implausible"
        else -> "now:no start message"
    }

    fun beginCountdown(localNowMs: Long): Long? =
        if (NativePeerClock.start(flow,0,localNowMs,0,0,0) != 0) agreedMatchMs else null

    fun onStart(startMatchMs: Long, offsetMs: Long?, localNowMs: Long): String? =
        when (NativePeerClock.start(flow,1,localNowMs,startMatchMs,offsetMs ?: 0,if (offsetMs == null) 0 else 1)) {
            1 -> "this phone is the clock owner"
            2 -> "the hero has started"
            3 -> "a repeat"
            else -> null
        }

    fun tick(localNowMs: Long, offsetMs: Long?): Long? =
        if (NativePeerClock.start(flow,2,localNowMs,0,offsetMs ?: 0,if (offsetMs == null) 0 else 1) != 0) targetLocalMs else null

    /**
     * The developer log line, the same on both platforms: `arena start: agreed <startMatchMs>, mine <my start in match
     * time>, gap <mine - agreed>, via <at|now:reason>`. "none" without an agreed start, "n/a" without an offset.
     */
    fun logLine(heroStartLocalMs: Long, offsetMs: Long?): String {
        val mine = if (isClockOwner) heroStartLocalMs else offsetMs?.let { heroStartLocalMs + it }
        val agreed = agreedMatchMs
        val gap = if (mine != null && agreed != null) mine - agreed else null
        return "arena start: agreed ${agreed ?: "none"}, mine ${mine ?: "n/a"}, gap ${gap ?: "n/a"}, via $via"
    }

    companion object {
        /** `ArenaStart.start_match_ms` (uint64) as Wire hands it over: a value above Long.MAX arrives negative; clamp it. */
        fun fromWire(raw: Long): Long = if (raw < 0) Long.MAX_VALUE else raw

        /**
         * The `--es arenaDelay` / `RR_ARENA_DELAY` test switch holds back Arena messages on rr_ctrl, except
         * `ArenaHello` and `ArenaStart` (the start must stay in step on a slow link).
         */
        fun testDelayHoldsBack(onCtrl: Boolean, isHello: Boolean, isStart: Boolean): Boolean = onCtrl && !isHello && !isStart
    }
}
