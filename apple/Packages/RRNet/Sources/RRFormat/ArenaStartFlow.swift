import RRRules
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
/// clock is the match clock. Kotlin twin: `ArenaStartFlow` (android/core/…/rules/ArenaStartFlow.kt), same vectors.
public struct ArenaStartFlow: Sendable {
    public let isClockOwner: Bool
    private var flow = rr_start_flow()
    public var targetLocalMs: Int64? { flow.counting == 0 ? nil : flow.target }
    public var agreedMatchMs: Int64? { flow.has_agreed == 0 ? nil : flow.agreed }
    public var started: Bool { flow.started != 0 }
    public var waitingForOffset: Bool { flow.waiting != 0 }
    public var via: String {
        switch flow.via {
        case 1: return "at"
        case 2: return "now:late"
        case 3: return "now:no offset"
        case 4: return "now:implausible"
        default: return "now:no start message"
        }
    }
    public init(isClockOwner: Bool, countdownMs: Int64) {
        self.isClockOwner = isClockOwner
        flow.owner = isClockOwner ? 1 : 0
        flow.countdown = countdownMs
    }
    public mutating func beginCountdown(localNowMs: Int64) -> Int64? {
        rr_start_countdown(&flow, localNowMs) == 0 ? nil : agreedMatchMs
    }
    public mutating func onStart(startMatchMs: Int64, offsetMs: Int64?, localNowMs: Int64) -> String? {
        switch rr_start_receive(&flow,startMatchMs,localNowMs,offsetMs ?? 0,offsetMs == nil ? 0 : 1) {
        case 1: return "this phone is the clock owner"
        case 2: return "the hero has started"
        case 3: return "a repeat"
        default: return nil
        }
    }
    public mutating func tick(localNowMs: Int64, offsetMs: Int64?) -> Int64? {
        rr_start_tick(&flow,localNowMs,offsetMs ?? 0,offsetMs == nil ? 0 : 1) == 0 ? nil : targetLocalMs
    }

    public func logLine(heroStartLocalMs: Int64, offsetMs: Int64?) -> String {
        let mine = isClockOwner ? heroStartLocalMs : offsetMs.map { heroStartLocalMs &+ $0 }
        let gap = mine.flatMap { m in agreedMatchMs.map { m &- $0 } }
        return "arena start: agreed \(agreedMatchMs.map(String.init) ?? "none"), mine \(mine.map(String.init) ?? "n/a"), "
            + "gap \(gap.map(String.init) ?? "n/a"), via \(via)"
    }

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
