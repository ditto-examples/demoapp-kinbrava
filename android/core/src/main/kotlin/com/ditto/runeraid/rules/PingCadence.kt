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

fun pingIntervalMs(role: PingRole, topic: PingTopic, streamAgeMs: Long): Long =
    rule("pingInterval", "role" arg role.name, "topic" arg topic.name, "streamAgeMs" arg streamAgeMs)

fun pingDue(role: PingRole, topic: PingTopic, nowMs: Long, streamOpenedAtMs: Long, lastPingMs: Long): Boolean =
    rule("pingDue", "role" arg role.name, "topic" arg topic.name, "nowMs" arg nowMs,
        "streamOpenedAtMs" arg streamOpenedAtMs, "lastPingMs" arg lastPingMs)
