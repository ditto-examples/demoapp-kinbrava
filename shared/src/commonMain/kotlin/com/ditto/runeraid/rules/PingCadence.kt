package com.ditto.runeraid.rules

/** Which hub a stream belongs to (`StreamHub.role`). Swift twin: `PingRole` (RRFormat). */
enum class PingRole { HOST, PLAYER, ARENA }

/** Which stream topic (`rr_ctrl` reliable, `rr_live` unreliable). Swift twin: `PingTopic`. */
enum class PingTopic { CTRL, LIVE }

/** A Ping on each stream this often, normally. Kotlin and Swift hubs tick every 250 ms and decide each tick. */
const val PING_INTERVAL_MS: Long = 1_000

/** The Arena's burst: Ping on `rr_ctrl` this often while the stream is young, so the countdown gets clock-offset samples. */
const val PING_BURST_INTERVAL_MS: Long = 250

/** How long after an Arena `rr_ctrl` stream opens the burst lasts (the 3 s countdown plus margin). */
const val PING_BURST_WINDOW_MS: Long = 5_000

/** A tick that runs this much early still counts as due (ticks are 250 ms apart, give or take scheduling jitter). */
const val PING_DUE_SLACK_MS: Long = 50

private fun saturatingElapsed(a: Long, b: Long): Long = when {
    b > 0 && a < Long.MIN_VALUE + b -> Long.MIN_VALUE
    b < 0 && a > Long.MAX_VALUE + b -> Long.MAX_VALUE
    else -> a - b
}

/**
 * The gap between Pings on one stream, given how long the stream has been open: 250 ms for an Arena hub's `rr_ctrl`
 * in its first [PING_BURST_WINDOW_MS] (a negative age counts as young), otherwise one second. Host and Player hubs
 * and every `rr_live` stream always get one second. Swift twin: `pingIntervalMs`, same vectors in `PingCadenceTest`.
 */
fun pingIntervalMs(role: PingRole, topic: PingTopic, streamAgeMs: Long): Long =
    if (role == PingRole.ARENA && topic == PingTopic.CTRL && streamAgeMs < PING_BURST_WINDOW_MS) PING_BURST_INTERVAL_MS
    else PING_INTERVAL_MS

/**
 * True when this stream should be Pinged now: its interval (for its age on [nowMs] − [streamOpenedAtMs]) has passed
 * since [lastPingMs], less [PING_DUE_SLACK_MS]. All times are one monotonic clock. Never traps on odd clocks: a
 * [lastPingMs] in the future is not due. Liveness, silence limits and the Pong reply are not affected by the rate:
 * only the Pings sent change. Swift twin: `pingDue`.
 */
fun pingDue(role: PingRole, topic: PingTopic, nowMs: Long, streamOpenedAtMs: Long, lastPingMs: Long): Boolean {
    val interval = pingIntervalMs(role, topic, saturatingElapsed(nowMs, streamOpenedAtMs))
    return saturatingElapsed(nowMs, lastPingMs) >= interval - PING_DUE_SLACK_MS
}
