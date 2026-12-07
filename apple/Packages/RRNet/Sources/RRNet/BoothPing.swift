import Foundation
import Observation
import RRFormat

/// Booth ping (plan 2026-12-04 Task 4): what the iPad booth draws of every tournament player's link to it, the 60 s ping
/// graph (`track`) and the link's state (`state`). The samples come from the table hub's `StreamHub.onRtt` through
/// `TournamentMatchHost`; each is kept for the player the engine says that peer speaks for (`TourneyMatchCore.playerOf`),
/// so a phone back on a new peer key continues its own graph (`PingTracks`, Review Focus 1). Times are the hub's clock
/// (`StreamHub.nowMs`), and `nowMs` gives the same clock to the views. Host only.
///
/// Observation: `state` reads the engine's observed `linkRevision`, so a view that draws it redraws when a link changes
/// (Task 4 ruling 5). `tracks` is not observed (Task 6): a sample comes about once a second from every linked or playing
/// phone, so the booth views redraw their graphs on their own 1 s tick (`TimelineView(.periodic)`), not per sample.
@MainActor
@Observable
public final class BoothPing {
    @ObservationIgnored private let core: TourneyMatchCore
    @ObservationIgnored private var tracks = PingTracks()

    public init(core: TourneyMatchCore) {
        self.core = core
    }

    /// One round trip from `peer` (`StreamHub.onRtt`, hopped to the main actor); a peer that speaks for no tournament
    /// player is dropped.
    public func record(peer: String, ms: Int, atMs: Int64) {
        tracks.record(peer: peer, ms: ms, atMs: atMs, playerOf: { [core] in core.playerOf(peer: $0) })
    }

    /// The player's samples of the last minute; nil before the first, and once the last is a minute old (checked against
    /// the clock when asked, not only when another sample arrives).
    public func track(player: String) -> PingTrack? { tracks.track(player: player, nowMs: nowMs) }

    /// The players with a sample in the last minute.
    public var players: [String] { tracks.players(nowMs: nowMs) }

    /// The player's link as the booth says it (`TourneyMatchCore.linkState`).
    public func state(player: String) -> TourneyMatchCore.LinkState {
        _ = core.linkRevision // observed: link changes redraw the views that ask
        return core.linkState(player: player)
    }

    /// The clock `track`'s samples are on (`PingTrack.bins(nowMs:)`, `latest(nowMs:)`).
    public var nowMs: Int64 { StreamHub.nowMs() }
}
