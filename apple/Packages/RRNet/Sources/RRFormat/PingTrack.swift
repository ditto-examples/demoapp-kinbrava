import Foundation

/// Booth ping (plan 2026-12-04 Task 4): one player's round trips to the host over the last minute, as the host's
/// `StreamHub` measured them on `rr_ctrl` (`StreamHub.onRtt`), for the booth's 60 s graph. Times are the hub's monotonic
/// milliseconds (`StreamHub.nowMs`); the graph asks with the same clock. Host only (no Kotlin twin: Android is never a host).
public struct PingTrack: Sendable, Equatable {
    /// The graph's window: 60 one-second bins.
    public static let windowSeconds = 60
    /// `latest` is nil once the last sample is this old (the phone stopped answering, or its link closed).
    public static let staleMs: Int64 = 3_000

    private struct Sample: Sendable, Equatable {
        let atMs: Int64
        let ms: Int
    }

    /// Oldest first; only the last `windowSeconds` are kept.
    private var samples: [Sample] = []

    public init() {}

    /// How many samples are kept now (tests).
    public var sampleCount: Int { samples.count }

    /// When the last sample came; nil before the first.
    public var lastAtMs: Int64? { samples.last?.atMs }

    public mutating func record(ms: Int, atMs: Int64) {
        samples.append(Sample(atMs: atMs, ms: ms))
        let oldest = (Self.second(atMs) - Int64(Self.windowSeconds) + 1) * 1000
        if let keep = samples.firstIndex(where: { $0.atMs >= oldest }), keep > 0 { samples.removeFirst(keep) }
    }

    /// 60 entries, oldest first, one per whole second of the clock, the last being the second `nowMs` is in: the median
    /// (the upper one of an even count, as the hub's summary) of that second's samples, nil where no sample came (a gap).
    public func bins(nowMs: Int64) -> [Int?] {
        let last = Self.second(nowMs)
        let first = last - Int64(Self.windowSeconds) + 1
        var buckets = [[Int]](repeating: [], count: Self.windowSeconds)
        for s in samples {
            let sec = Self.second(s.atMs)
            guard sec >= first, sec <= last else { continue }
            buckets[Int(sec - first)].append(s.ms)
        }
        return buckets.map { b in b.isEmpty ? nil : b.sorted()[b.count / 2] }
    }

    /// The last sample while it is under `staleMs` old; nil otherwise.
    public func latest(nowMs: Int64) -> Int? {
        guard let s = samples.last, nowMs - s.atMs < Self.staleMs else { return nil }
        return s.ms
    }

    /// The whole second `ms` is in (floor, also below zero).
    private static func second(_ ms: Int64) -> Int64 { ms >= 0 ? ms / 1000 : (ms - 999) / 1000 }
}

/// Every tournament player's `PingTrack`, kept per player and not per peer (plan Decision 5): a phone back on a new peer
/// key (its stream dropped and came back) continues its own graph (Review Focus 1). `playerOf` is the engine's
/// `TourneyMatchCore.playerOf(peer:)`; a peer that speaks for nobody (a Raid phone, a stranger) is not kept.
public struct PingTracks: Sendable, Equatable {
    private var tracks: [String: PingTrack] = [:]

    public init() {}

    /// The players with a track, sorted.
    public var players: [String] { tracks.keys.sorted() }

    public func track(player: String) -> PingTrack? { tracks[player] }

    /// Fix round 1: the player's track while it has a sample in the minute before `nowMs` (nil otherwise), so a player
    /// who left is gone when asked even if no other sample came since.
    public func track(player: String, nowMs: Int64) -> PingTrack? {
        guard let t = tracks[player], Self.fresh(t, nowMs: nowMs) else { return nil }
        return t
    }

    /// The players with a sample in the minute before `nowMs`, sorted.
    public func players(nowMs: Int64) -> [String] { tracks.filter { Self.fresh($0.value, nowMs: nowMs) }.keys.sorted() }

    private static func fresh(_ t: PingTrack, nowMs: Int64) -> Bool {
        (t.lastAtMs ?? .min) > nowMs - Int64(PingTrack.windowSeconds) * 1000
    }

    /// One round trip from `peer`; returns the player it was kept for (nil: nobody). A track with no sample in the last
    /// minute is forgotten here (the player left; it starts again if they come back).
    @discardableResult
    public mutating func record(peer: String, ms: Int, atMs: Int64, playerOf: (String) -> String?) -> String? {
        let player = playerOf(peer)
        if let player { tracks[player, default: PingTrack()].record(ms: ms, atMs: atMs) }
        let horizon = atMs - Int64(PingTrack.windowSeconds) * 1000
        tracks = tracks.filter { ($0.value.lastAtMs ?? .min) > horizon }
        return player
    }
}

/// Booth ping (plan 2026-12-04, spec "The ping display"): the ping steps in one place. Green under `goodBelowMs`, yellow
/// under `fairBelowMs`, red from it up; the booth graph's dashed line sits at `fairBelowMs`. `PingColor` (RRNet) paints
/// these steps, on the booth and on the Raid lobby's link chips alike.
public enum PingBand: Sendable, Equatable {
    case good, fair, poor

    public static let goodBelowMs = 60
    public static let fairBelowMs = 150

    public static func of(_ ms: Int) -> PingBand {
        ms < goodBelowMs ? .good : ms < fairBelowMs ? .fair : .poor
    }
}
