package com.ditto.runeraid.net

/**
 * One Interrupt per run, one Cast per tap: after a tap the INTERRUPT button stays off until the host
 * settles it. A refusal (nothing to stop, knocked down) frees it again; after an OK it stays off until
 * a State shows it spent (States sent before the host spent it still say ready). A Cast whose answer
 * never comes (lost on a reconnect) frees it after [TIMEOUT_MS], so the run's one Interrupt can't be
 * locked away. Twin of RRNet's `InterruptGate` (TableClient.swift).
 */
class InterruptGate {
    /** The Interrupt Cast in flight (null = none). */
    var pendingCastId: Int? = null
        private set
    private var sentAtMs = 0L
    val pending: Boolean get() = pendingCastId != null

    /** A tap at [nowMs]: true (and remembered) if it may send now; false while one is in flight. */
    fun trySend(castId: Int, nowMs: Long): Boolean {
        expire(nowMs)
        if (pending) return false
        pendingCastId = castId
        sentAtMs = nowMs
        return true
    }

    /** The host's answer to a Cast; only this gate's cast counts. */
    fun onCastResult(castId: Int, ok: Boolean) {
        if (castId == pendingCastId && !ok) pendingCastId = null
    }

    /** Every State: once it shows the Interrupt spent, the State says "used" by itself; else the timeout runs. */
    fun onState(interruptReady: Boolean, nowMs: Long) {
        if (!interruptReady) pendingCastId = null else expire(nowMs)
    }

    fun reset() { pendingCastId = null }

    private fun expire(nowMs: Long) {
        if (pending && nowMs - sentAtMs >= TIMEOUT_MS) pendingCastId = null
    }

    companion object {
        /** How long a sent Interrupt may go unanswered before the button comes back. */
        const val TIMEOUT_MS = 2_000L
    }
}
