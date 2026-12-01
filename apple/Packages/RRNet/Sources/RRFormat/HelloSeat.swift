import Foundation

/// Whether a phone's Hello on the Raid table gets a seat, or which `JoinRefused` reason it is sent (`TableHost` maps
/// the reason to `RRJoinRefusal`). Pure, so the refusals are tested (`HelloSeatTests`). Host only; no Android twin:
/// Android is never a host.
///
/// A phone that already has a seat (same player id) always gets it back: after the start, in PVP TOURNAMENT mode, at a
/// full table. Anyone new is refused, in this order: the raid has started (`raidInProgress`: wait for the next raid),
/// the table takes no new seats (`TableHost.seatsPaused`: `tournament` in PVP TOURNAMENT mode, `starting` while a
/// registration saved by the last launch is still being resolved, fix6, so a phone is told the seats open in a moment
/// and bot mode doesn't back off as for a tournament), no seat is free (`tableFull`).
public enum HelloSeat {
    public enum Decision: Equatable, Sendable {
        case seat
        case refuse(Refusal)
    }

    /// The `JoinRefusal` reasons (proto `JoinRefusal`; `JOIN_REFUSAL_TOURNAMENT` = 3, `JOIN_REFUSAL_STARTING` = 4).
    public enum Refusal: Equatable, Sendable { case raidInProgress, tournament, tableFull, starting }

    /// `launching`: the pause is the launch's (`TableHost.SeatPause.launch`), not tournament mode's.
    public static func decide(started: Bool, seatsPaused: Bool, launching: Bool = false, hasSeat: Bool, freeSeat: Bool) -> Decision {
        if hasSeat { return .seat }
        if started { return .refuse(.raidInProgress) }
        if seatsPaused { return .refuse(launching ? .starting : .tournament) }
        if !freeSeat { return .refuse(.tableFull) }
        return .seat
    }
}
