import Foundation

/// One phone's Arena start, from the Hello exchange to the hero (protocol 9). Both phones enter the countdown on the
/// Hello exchange (`beginCountdown`). The clock owner (the smaller peer key, whose monotonic clock is the match clock)
/// names the start once: its now + the countdown, sent as `ArenaStart.start_match_ms`, and starts there itself. The
/// other phone keeps its own countdown on screen until `ArenaStart` arrives (`onStart`), then moves it to the agreed
/// moment through `arenaStartDecision`; while that says "wait for an offset" it asks again on every `tick`. With no
/// `ArenaStart` at all its own countdown starts it ("now:no start message"). A match always starts.
///
/// The fallbacks: "late" (the agreed moment has passed, so the owner is already playing) starts at once; "no offset"
/// (no Pong within `arenaStartOffsetWaitMs`) and "implausible" (a start too far ahead to believe) start at
/// `max(own countdown end, now)`, as before protocol 9: the agreed moment is never before the phone's own countdown
/// end, so starting earlier would be a head start. Until the hero starts, every `tick` with an offset decides again
/// with the hub's current one (its best of the recent samples), so a better sample moves the target, earlier or
/// later, by the few ms it corrects; a start once made is final.
///
/// Times: every `local…` value is `StreamHub.nowMs()` (absolute uptime, the base of `clockOffsetMs` and
/// `matchNowMs`); never `ArenaClient.nowMs`. Convert the result once with `ArenaStartClock`. For the owner that
/// clock is the match clock. Kotlin twin: `ArenaStartFlow` (shared/…/rules/ArenaStartFlow.kt), same vectors.
public struct ArenaStartFlow: Sendable {
    public let isClockOwner: Bool
    private let countdownMs: Int64
    /// When the hero starts, on `StreamHub.nowMs()`; nil before the countdown. The countdown on screen ends here.
    public private(set) var targetLocalMs: Int64?
    /// The agreed start on the match clock (sent by the owner, received by the other phone); nil without one.
    public private(set) var agreedMatchMs: Int64?
    /// How the start was decided, for the log: "at", or "now:<reason>".
    public private(set) var via = "now:no start message"
    /// The hero has started (`tick` returned its start).
    public private(set) var started = false
    /// `ArenaStart` came, but there is no clock offset yet: the start waits for one (or for the give-up).
    public private(set) var waitingForOffset = false
    private var receivedAtLocalMs: Int64 = 0
    /// The end of this phone's own countdown (`beginCountdown`): the "no offset" and "implausible" fallbacks never start before it.
    private var ownTargetLocalMs: Int64?

    public init(isClockOwner: Bool, countdownMs: Int64) {
        self.isClockOwner = isClockOwner
        self.countdownMs = countdownMs
    }

    /// The Hello exchange: start the countdown, once. Returns the `start_match_ms` to send when this phone is the
    /// clock owner (the first call only); nil otherwise. A repeated Hello (a reconnect) changes nothing.
    public mutating func beginCountdown(localNowMs: Int64) -> Int64? {
        guard targetLocalMs == nil, !started else { return nil }
        targetLocalMs = localNowMs &+ countdownMs
        ownTargetLocalMs = targetLocalMs
        if isClockOwner {
            let agreed = localNowMs &+ countdownMs // the owner's clock is the match clock
            agreedMatchMs = agreed
            apply(arenaStartDecision(startMatchMs: agreed, offsetMs: nil, localNowMs: localNowMs, isClockOwner: true, waitedMs: 0),
                  localNowMs: localNowMs)
            return agreed
        }
        if agreedMatchMs != nil { evaluate(offsetMs: nil, localNowMs: localNowMs) } // it came before the countdown
        return nil
    }

    /// `ArenaStart` arrived. Returns nil when it was taken, else why it was ignored (for the log): "this phone is the
    /// clock owner", "the hero has started", "a repeat". `startMatchMs` comes from `fromWire`.
    public mutating func onStart(startMatchMs: Int64, offsetMs: Int64?, localNowMs: Int64) -> String? {
        if isClockOwner { return "this phone is the clock owner" }
        if started { return "the hero has started" }
        if agreedMatchMs != nil { return "a repeat" }
        agreedMatchMs = startMatchMs
        receivedAtLocalMs = localNowMs
        if targetLocalMs != nil { evaluate(offsetMs: offsetMs, localNowMs: localNowMs) }
        return nil
    }

    /// Called often (every ~50 ms) with the hub's latest offset. Returns the hero's start, on `StreamHub.nowMs()`,
    /// once: when the target has come and nothing is still waiting for an offset. The hero counts from the target,
    /// not from when this call happened to run. Before the target, an offset re-decides the start (a better sample
    /// retargets); a nil offset after one never puts it back to waiting.
    public mutating func tick(localNowMs: Int64, offsetMs: Int64?) -> Int64? {
        guard let target = targetLocalMs, !started else { return nil }
        if waitingForOffset {
            evaluate(offsetMs: offsetMs, localNowMs: localNowMs)
            if waitingForOffset { return nil }
        } else if !isClockOwner, offsetMs != nil, localNowMs < target {
            evaluate(offsetMs: offsetMs, localNowMs: localNowMs)
        }
        guard let start = targetLocalMs, localNowMs >= start else { return nil }
        started = true
        return start
    }

    /// The developer log line, the same on both platforms: `arena start: agreed <startMatchMs>, mine <my start in
    /// match time>, gap <mine - agreed>, via <at|now:reason>`. "none" without an agreed start, "n/a" without an offset.
    public func logLine(heroStartLocalMs: Int64, offsetMs: Int64?) -> String {
        let mine = isClockOwner ? heroStartLocalMs : offsetMs.map { heroStartLocalMs &+ $0 }
        let gap = mine.flatMap { m in agreedMatchMs.map { m &- $0 } }
        return "arena start: agreed \(agreedMatchMs.map(String.init) ?? "none"), mine \(mine.map(String.init) ?? "n/a"), "
            + "gap \(gap.map(String.init) ?? "n/a"), via \(via)"
    }

    private mutating func evaluate(offsetMs: Int64?, localNowMs: Int64) {
        guard let agreed = agreedMatchMs else { return }
        apply(arenaStartDecision(startMatchMs: agreed, offsetMs: offsetMs, localNowMs: localNowMs, isClockOwner: isClockOwner,
                                 waitedMs: localNowMs &- receivedAtLocalMs), localNowMs: localNowMs)
    }

    private mutating func apply(_ decision: ArenaStartDecision, localNowMs: Int64) {
        switch decision {
        case .at(let local): targetLocalMs = local; via = "at"; waitingForOffset = false
        case .waitForOffset: waitingForOffset = true
        case .now(let reason):
            // "late": the agreed moment has passed, so now. "no offset" / "implausible": its own countdown, never earlier.
            targetLocalMs = reason == "late" ? localNowMs : max(ownTargetLocalMs ?? localNowMs, localNowMs)
            via = "now:\(reason)"; waitingForOffset = false
        }
    }

    /// `ArenaStart.start_match_ms` (uint64) as a match time: a value above Int64.max is clamped, never trapped.
    public static func fromWire(_ raw: UInt64) -> Int64 { Int64(clamping: raw) }

    /// The `RR_ARENA_DELAY` / `--es arenaDelay` test switch holds back Arena messages on rr_ctrl, except `ArenaHello`
    /// and `ArenaStart` (the start must stay in step on a slow link).
    public static func testDelayHoldsBack(onCtrl: Bool, isHello: Bool, isStart: Bool) -> Bool { onCtrl && !isHello && !isStart }
}

/// The Swift Arena keeps three clocks: `StreamHub.nowMs()` (uptime ms: the clock offset, `matchNowMs` and the agreed
/// start), `ArenaClient.nowMs` (uptime minus the client's start: the hero and `at_ms`) and `Date` (what the screens
/// count down with). The agreed start is decided on the first and converted once to each of the others here.
/// Android has one clock (`elapsedRealtime`) and needs none of this.
public enum ArenaStartClock {
    /// `StreamHub.nowMs()` → `ArenaClient.nowMs` (which is `StreamHub.nowMs() - clientStartUptimeMs`).
    public static func clientMs(uptimeMs: Int64, clientStartUptimeMs: Int64) -> Int64 { uptimeMs &- clientStartUptimeMs }

    /// `StreamHub.nowMs()` → `Date`, from one reading of both clocks (`nowUptimeMs` taken at `now`).
    public static func date(uptimeMs: Int64, nowUptimeMs: Int64, now: Date) -> Date {
        now.addingTimeInterval(Double(uptimeMs &- nowUptimeMs) / 1000)
    }

    /// The match clock on screen: whole seconds left, rounded up, from the same quantity as the time limit
    /// (`elapsedMs = ArenaClient.nowMs - heroStartMs`; the limit fires at `elapsedMs >= matchMs`, exactly when this
    /// reads 0). Kotlin twin: `ArenaClient.secondsLeft` (`now() - liveSinceMs`, the same clock as its limit).
    public static func secondsLeft(matchMs: Int64, elapsedMs: Int64) -> Int {
        max(0, Int((Double(matchMs &- elapsedMs) / 1000).rounded(.up)))
    }
}
