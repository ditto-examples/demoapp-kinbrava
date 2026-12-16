/// Which hub a stream belongs to (`StreamHub.role`). Kotlin twin: `PingRole`.
public enum PingRole: String, Sendable { case host, player, arena }

/// Which stream topic (`rr_ctrl` reliable, `rr_live` unreliable). Kotlin twin: `PingTopic`.
public enum PingTopic: String, Sendable { case ctrl, live }

/// A Ping on each stream this often, normally. Kotlin twin: `PING_INTERVAL_MS`.
public let pingIntervalDefaultMs: Int64 = 1_000

/// The Arena's burst: Ping on `rr_ctrl` this often while the stream is young. Kotlin twin: `PING_BURST_INTERVAL_MS`.
public let pingBurstIntervalMs: Int64 = 250

/// How long after an Arena `rr_ctrl` stream opens the burst lasts (the 3 s countdown plus margin). Kotlin twin: `PING_BURST_WINDOW_MS`.
public let pingBurstWindowMs: Int64 = 5_000

/// A tick that runs this much early still counts as due. Kotlin twin: `PING_DUE_SLACK_MS`.
public let pingDueSlackMs: Int64 = 50

/// The gap between Pings on one stream, given how long it has been open: 250 ms for an Arena hub's `rr_ctrl` in its
/// first `pingBurstWindowMs` (a negative age counts as young), otherwise one second. Host and Player hubs and every
/// `rr_live` stream always get one second. Kotlin twin: `pingIntervalMs`, same vectors in `PingCadenceTests`.
public func pingIntervalMs(role: PingRole, topic: PingTopic, streamAgeMs: Int64) -> Int64 {
    gameRule("pingInterval", ["role": role.rawValue, "topic": topic.rawValue, "streamAgeMs": streamAgeMs]).long
}

/// True when this stream should be Pinged now: its interval has passed since `lastPingMs`, less `pingDueSlackMs`.
/// All times are one monotonic clock. Never traps on odd clocks; a `lastPingMs` in the future is not due. Liveness,
/// silence limits and the Pong reply are not affected by the rate. Kotlin twin: `pingDue`.
public func pingDue(role: PingRole, topic: PingTopic, nowMs: Int64, streamOpenedAtMs: Int64, lastPingMs: Int64) -> Bool {
    gameRule("pingDue", ["role": role.rawValue, "topic": topic.rawValue, "nowMs": nowMs,
                        "streamOpenedAtMs": streamOpenedAtMs, "lastPingMs": lastPingMs]).flag
}
