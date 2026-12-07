/// How long a phone with no clock offset yet waits, after receiving `ArenaStart`, before it starts at once
/// (`.now("no offset")`). Kotlin twin: `ARENA_START_OFFSET_WAIT_MS`.
public let arenaStartOffsetWaitMs: Int64 = 2_500

/// When a phone starts its Arena match, on its own monotonic clock. Kotlin twin: `ArenaStartDecision`.
public enum ArenaStartDecision: Sendable, Equatable {
    /// Start when this phone's own monotonic clock reads `localMs`.
    case at(Int64)
    /// No offset to the opponent yet and the wait is not over: ask again on the next offset sample (or tick).
    case waitForOffset
    /// Give up on the agreed moment; the reason is "late" (it has passed), "no offset" (the wait ran out) or
    /// "implausible" (too far ahead). `ArenaStartFlow` starts at once for "late", else at `max(own countdown end, now)`.
    case now(String)
}

/// The furthest ahead of now a start may be to be believed (a countdown is a few seconds). Kotlin twin: `ARENA_START_MAX_LEAD_MS`.
public let arenaStartMaxLeadMs: Int64 = 10_000

/// `a - b` that stops at the Int64 limits instead of trapping (the Kotlin twin saturates the same way).
private func saturatingSub(_ a: Int64, _ b: Int64) -> Int64 {
    let (r, overflow) = a.subtractingReportingOverflow(b)
    return overflow ? (b > 0 ? Int64.min : Int64.max) : r
}

/// Turns the agreed start (`ArenaStart.start_match_ms`, a moment on the match clock) into this phone's own start.
///
/// Match clock (`ArenaClient.matchNowMs`): the monotonic clock of the phone with the smaller peer key (the clock
/// owner); the other phone's match time is `local + offsetMs` (`StreamHub.clockOffsetMs`). So for the other phone
/// `local = startMatchMs - offsetMs`: a positive offset starts it earlier on its own clock, a negative one later.
/// The owner's local clock is the match clock.
///
/// Clock: pass `localNowMs = StreamHub.nowMs()` (absolute uptime, the base of `clockOffsetMs` and `matchNowMs`); the
/// returned `.at` is on that same base. Never compare it against `ArenaClient.nowMs`, which is uptime minus the
/// client's own start.
///
/// Branch order (never traps, never wraps):
/// 1. The owner's local start is `startMatchMs`. Otherwise, with no `offsetMs` the phone waits (`.waitForOffset`)
///    until `waitedMs` (time since `ArenaStart` arrived, negative counts as 0) reaches `arenaStartOffsetWaitMs`, then
///    `.now("no offset")`. With an offset the local start is `startMatchMs - offsetMs`, saturating at the Int64 limits.
/// 2. Local start before `localNowMs`: `.now("late")` (exactly now is still `.at`).
/// 3. Local start more than `arenaStartMaxLeadMs` after `localNowMs`: `.now("implausible")` (exactly the cap is `.at`).
/// 4. Otherwise `.at(local)`.
/// Kotlin twin: `arenaStartDecision`, same vectors.
public func arenaStartDecision(startMatchMs: Int64, offsetMs: Int64?, localNowMs: Int64, isClockOwner: Bool, waitedMs: Int64) -> ArenaStartDecision {
    let local: Int64
    if isClockOwner {
        local = startMatchMs
    } else if let offsetMs {
        local = saturatingSub(startMatchMs, offsetMs)
    } else {
        return waitedMs >= arenaStartOffsetWaitMs ? .now("no offset") : .waitForOffset
    }
    if local < localNowMs { return .now("late") }
    if saturatingSub(local, localNowMs) > arenaStartMaxLeadMs { return .now("implausible") }
    return .at(local)
}
