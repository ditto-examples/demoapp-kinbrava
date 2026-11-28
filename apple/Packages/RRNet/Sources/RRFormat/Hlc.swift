import Foundation

/// A hybrid logical clock stamp: `ms` follows the match clock, `counter` orders events inside one millisecond and
/// whenever a clock had to wait for a later stamp it heard. The Arena stamps every attack with one, so both phones
/// agree which hero went down first (`ArenaEndRules`). Kotlin twin: `Hlc` (shared/…/rules/Hlc.kt, which explains
/// the guarantees), same vectors in `HlcTest`.
public struct Hlc: Sendable, Equatable, Comparable {
    public let ms: Int64
    public let counter: Int

    public init(ms: Int64, counter: Int) { self.ms = ms; self.counter = counter }

    public static let zero = Hlc(ms: 0, counter: 0)

    public static func < (a: Hlc, b: Hlc) -> Bool { a.ms != b.ms ? a.ms < b.ms : a.counter < b.counter }

    public static let maxCounter = 1_000_000

    /// A cast's stamp as its target takes it: no more than `windowMs` before or after the target's match clock. A clock
    /// that is far off (or a phone that lies about when it cast) would otherwise win every tie, or drag both clocks
    /// into the future.
    public func within(nowMs: Int64, windowMs: Int64) -> Hlc {
        if ms < nowMs - windowMs { return Hlc(ms: nowMs - windowMs, counter: 0) }
        if ms > nowMs + windowMs { return Hlc(ms: nowMs + windowMs, counter: 0) }
        return self
    }

    /// A reported knockout as the other phone takes it: a hero can't have been knocked out later than now on the
    /// receiver's match clock (plus `windowMs` for clock error).
    public func noLaterThan(nowMs: Int64, windowMs: Int64) -> Hlc {
        ms > nowMs + windowMs ? Hlc(ms: nowMs + windowMs, counter: 0) : self
    }

    /// A stamp off the wire (uint64 ms, uint32 counter): clamped, so nothing a peer sends can trap or overflow.
    /// Same values as Kotlin's `Hlc.fromWire`.
    public static func fromWire(ms: UInt64, counter: UInt32) -> Hlc {
        Hlc(ms: Int64(clamping: ms), counter: counter > UInt32(maxCounter) ? maxCounter : Int(counter))
    }

    /// The stamp's wire values (a stamp is never negative; clamped all the same).
    public var wire: (ms: UInt64, counter: UInt32) { (UInt64(clamping: ms), UInt32(clamping: counter)) }
}

/// One phone's clock. Kotlin twin: `HlcClock`.
public struct HlcClock: Sendable {
    public private(set) var last = Hlc.zero

    public init() {}

    /// A local event or a send at match time `nowMs`: a stamp later than every stamp made or heard so far.
    public mutating func tick(nowMs: Int64) -> Hlc {
        last = nowMs > last.ms ? Hlc(ms: nowMs, counter: 0) : Hlc(ms: last.ms, counter: last.counter &+ 1)
        return last
    }

    /// A message stamped `remote` arrived at match time `nowMs`: a stamp later than it and than all of mine.
    public mutating func merge(_ remote: Hlc, nowMs: Int64) -> Hlc {
        let ms = max(nowMs, last.ms, remote.ms)
        let counter: Int
        if ms == last.ms && ms == remote.ms { counter = max(last.counter, remote.counter) &+ 1 }
        else if ms == last.ms { counter = last.counter &+ 1 }
        else if ms == remote.ms { counter = remote.counter &+ 1 }
        else { counter = 0 }
        last = Hlc(ms: ms, counter: counter)
        return last
    }
}

/// The other phone's monotonic clock minus mine, from Ping/Pong: the sample with the shortest round trip (of the last
/// `keep`) wins, as in NTP. Kotlin twin: `ClockOffset`.
public struct ClockOffset: Sendable {
    public static let keep = 16
    /// 100 years in ms.
    public static let maxClockMs: Int64 = 3_155_760_000_000
    private var samples: [(rtt: Int, offset: Int64)] = []

    public init() {}

    /// A Pong arrived at `nowMs` (my clock), `rttMs` after its Ping left, saying the responder's clock read `responderMs`.
    public mutating func add(nowMs: Int64, rttMs: Int, responderMs: Int64) {
        // A clock outside 0…maxClockMs is not a monotonic clock in ms: ignore it (and the sums can't overflow).
        guard rttMs >= 0, (0...Self.maxClockMs).contains(nowMs), (0...Self.maxClockMs).contains(responderMs) else { return }
        samples.append((rttMs, responderMs - (nowMs - Int64(rttMs / 2))))
        if samples.count > Self.keep { samples.removeFirst() }
    }

    /// Their clock − mine in ms; nil before the first Pong.
    public var offsetMs: Int64? { samples.min { $0.rtt < $1.rtt }?.offset }
}

/// How the match ended for one hero, fixed once by that hero's own phone and sent to the other (ArenaKo on the stream,
/// `ends.<playerId>` in the `arenaMatches` document). `death`: the stamp of the moment the hero was knocked out, on the
/// phone's own clock as the blow landed; nil = standing with `hpPerMille` of its HP when the match ended for it.
/// Kotlin twin: `ArenaEnd`.
public struct ArenaEnd: Sendable, Equatable {
    public let death: Hlc?
    public let hpPerMille: Int
    public init(death: Hlc?, hpPerMille: Int) { self.death = death; self.hpPerMille = hpPerMille }
    public var knockedOut: Bool { death != nil }
}

public enum EndVerdict: Sendable, Equatable {
    /// The other hero's end isn't here yet: keep sending mine.
    case waiting
    /// Both ends are known: the same pure function of the same two facts on both phones.
    case decided(ArenaOutcome)
    /// Nothing came for `ArenaEndRules.giveUpMs`: no result on this phone (until the other end does arrive).
    case noAnswer
}

/// The Arena's result. A phone never decides alone: the result is `result` of both heroes' ends, so two phones that
/// have a result always have the same one. Kotlin twin: `ArenaEndRules` (shared/…/rules/Hlc.kt).
public enum ArenaEndRules {
    public static let resendMs: Int64 = 300
    public static let giveUpMs: Int64 = 10_000
    public static let stampWindowMs: Int64 = 2_000

    /// From my side: both knocked out → the hero knocked out first (the earlier stamp) loses, an exact tie goes to the
    /// smaller peer key; one knocked out → it loses; both standing (time-out) → the higher HP share wins, the same
    /// share is a draw.
    public static func result(mine: ArenaEnd, theirs: ArenaEnd, mySmallerKey: Bool) -> ArenaOutcome {
        switch (mine.death, theirs.death) {
        case let (m?, t?):
            if m < t { return .lose }
            if m > t { return .win }
            return mySmallerKey ? .win : .lose
        case (_?, nil): return .lose
        case (nil, _?): return .win
        case (nil, nil):
            if mine.hpPerMille > theirs.hpPerMille { return .win }
            if mine.hpPerMille < theirs.hpPerMille { return .lose }
            return .draw
        }
    }
}

/// One phone's two ends for a match, fed by its ArenaClient and asked for the `verdict`. The first end of each side
/// counts; repeats are ignored. Kotlin twin: `EndTracker`.
public struct EndTracker: Sendable {
    private let mySmallerKey: Bool
    public private(set) var mine: ArenaEnd?
    public private(set) var theirs: ArenaEnd?
    private var sinceMs: Int64 = 0

    public init(mySmallerKey: Bool) { self.mySmallerKey = mySmallerKey }

    /// My hero's match is over as `end`. False if it already was.
    public mutating func iEnded(_ end: ArenaEnd, nowMs: Int64) -> Bool {
        guard mine == nil else { return false }
        mine = end; sinceMs = nowMs
        return true
    }

    /// The other phone's end arrived (stream or document). False for a repeat.
    public mutating func theyEnded(_ end: ArenaEnd) -> Bool {
        guard theirs == nil else { return false }
        theirs = end
        return true
    }

    public func verdict(nowMs: Int64) -> EndVerdict {
        guard let mine else { return .waiting }
        guard let theirs else { return nowMs - sinceMs >= ArenaEndRules.giveUpMs ? .noAnswer : .waiting }
        return .decided(ArenaEndRules.result(mine: mine, theirs: theirs, mySmallerKey: mySmallerKey))
    }

    /// Both heroes were knocked out; `verdict` says whose knockout stands.
    public var doubleKnockout: Bool { mine?.death != nil && theirs?.death != nil }
}
