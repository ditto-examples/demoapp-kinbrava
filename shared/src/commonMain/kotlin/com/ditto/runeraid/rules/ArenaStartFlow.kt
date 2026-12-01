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
    /** When the hero starts, on this phone's clock; null before the countdown. The countdown on screen ends here. */
    var targetLocalMs: Long? = null
        private set

    /** The agreed start on the match clock (sent by the owner, received by the other phone); null without one. */
    var agreedMatchMs: Long? = null
        private set

    /** How the start was decided, for the log: "at", or "now:<reason>". */
    var via: String = "now:no start message"
        private set

    /** The hero has started ([tick] returned its start). */
    var started = false
        private set

    /** `ArenaStart` came, but there is no clock offset yet: the start waits for one (or for the give-up). */
    var waitingForOffset = false
        private set

    private var receivedAtLocalMs = 0L

    /** The end of this phone's own countdown ([beginCountdown]): the "no offset" and "implausible" fallbacks never start before it. */
    private var ownTargetLocalMs: Long? = null

    /**
     * The Hello exchange: start the countdown, once. Returns the `start_match_ms` to send when this phone is the clock
     * owner (the first call only); null otherwise. A repeated Hello (a reconnect) changes nothing.
     */
    fun beginCountdown(localNowMs: Long): Long? {
        if (targetLocalMs != null || started) return null
        targetLocalMs = localNowMs + countdownMs
        ownTargetLocalMs = targetLocalMs
        if (isClockOwner) {
            val agreed = localNowMs + countdownMs // the owner's clock is the match clock
            agreedMatchMs = agreed
            apply(arenaStartDecision(agreed, null, localNowMs, true, 0), localNowMs)
            return agreed
        }
        if (agreedMatchMs != null) evaluate(null, localNowMs) // it came before the countdown
        return null
    }

    /**
     * `ArenaStart` arrived. Returns null when it was taken, else why it was ignored (for the log): "this phone is the
     * clock owner", "the hero has started", "a repeat". [startMatchMs] comes from [fromWire].
     */
    fun onStart(startMatchMs: Long, offsetMs: Long?, localNowMs: Long): String? {
        if (isClockOwner) return "this phone is the clock owner"
        if (started) return "the hero has started"
        if (agreedMatchMs != null) return "a repeat"
        agreedMatchMs = startMatchMs
        receivedAtLocalMs = localNowMs
        if (targetLocalMs != null) evaluate(offsetMs, localNowMs)
        return null
    }

    /**
     * Called often (every ~50 ms) with the hub's latest offset. Returns the hero's start, on this phone's clock, once:
     * when the target has come and nothing is still waiting for an offset. The hero counts from the target, not from
     * when this call happened to run. Before the target, an offset re-decides the start (a better sample retargets);
     * a null offset after one never puts it back to waiting.
     */
    fun tick(localNowMs: Long, offsetMs: Long?): Long? {
        val target = targetLocalMs ?: return null
        if (started) return null
        if (waitingForOffset) {
            evaluate(offsetMs, localNowMs)
            if (waitingForOffset) return null
        } else if (!isClockOwner && offsetMs != null && localNowMs < target) {
            evaluate(offsetMs, localNowMs)
        }
        val start = targetLocalMs ?: target
        if (localNowMs < start) return null
        started = true
        return start
    }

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

    private fun evaluate(offsetMs: Long?, localNowMs: Long) {
        val agreed = agreedMatchMs ?: return
        apply(arenaStartDecision(agreed, offsetMs, localNowMs, isClockOwner, localNowMs - receivedAtLocalMs), localNowMs)
    }

    private fun apply(decision: ArenaStartDecision, localNowMs: Long) {
        when (decision) {
            is ArenaStartDecision.At -> { targetLocalMs = decision.localMs; via = "at"; waitingForOffset = false }
            ArenaStartDecision.WaitForOffset -> waitingForOffset = true
            is ArenaStartDecision.Now -> {
                // "late": the agreed moment has passed, so now. "no offset" / "implausible": its own countdown, never earlier.
                targetLocalMs = if (decision.reason == "late") localNowMs else maxOf(ownTargetLocalMs ?: localNowMs, localNowMs)
                via = "now:${decision.reason}"; waitingForOffset = false
            }
        }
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
