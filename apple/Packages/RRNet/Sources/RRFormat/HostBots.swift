import Foundation

/// Whether the host may seat another Raid host bot (System Configuration's + ADD BOT, `RR_HOST_BOTS`), and the line
/// System Configuration shows when PVP TOURNAMENT mode is why not. A bot takes a Raid seat, so it follows the same pause
/// as a phone (`TableHost.seatsPaused`): in tournament mode no bot is seated, so no invisible raid can hold the host's
/// OPEN REGISTRATION or mode switch ("Finish or leave the raid first", hardware run 3). Host only; no Android twin.
public enum HostBots {
    public enum Add: Equatable, Sendable {
        case allowed
        /// The raid has started or ended (lobby only).
        case notInLobby
        /// All 4 seats are taken.
        case tableFull
        /// The app has no bot engine.
        case noEngine
        /// PVP TOURNAMENT mode: the Raid table takes no new seats, bots included.
        case tournament
        /// The launch is still resolving the last registration (fix6): the seats open in a moment.
        case starting
    }

    /// The seat count a Raid table has.
    public static let seats = 4

    /// The tournament pause is said first: in that mode the other reasons don't matter until the host is back in RAID.
    public static func add(started: Bool, finished: Bool, seated: Int, hasEngine: Bool, seatsPaused: Bool,
                           launching: Bool = false) -> Add {
        if !hasEngine { return .noEngine }
        if seatsPaused { return launching ? .starting : .tournament }
        if started || finished { return .notInLobby }
        if seated >= seats { return .tableFull }
        return .allowed
    }

    /// System Configuration's line under HOST BOTS in PVP TOURNAMENT mode.
    public static let tournamentLine = "Raid bots: switch to RAID first. PvP tournament mode takes no Raid seats."
    /// System Configuration's line under HOST BOTS while the launch resolves the last registration (fix6).
    public static let startingLine = "Raid bots: the Raid table opens once the last registration is closed."
}
