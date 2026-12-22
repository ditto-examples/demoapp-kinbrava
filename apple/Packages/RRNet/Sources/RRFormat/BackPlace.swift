import Foundation

/// Where a screen's back button (`BackButton`, RRNet) returns to: its word after the chevron ("‹ MENU") and what
/// VoiceOver says ("Back to the menu"). Every screen opened from the host's menu or table screen, and the phone's
/// SETTINGS, MY CODES, LEADERBOARD and mesh graph, goes back with one of these (2026-12-17: one standard back button).
public enum BackPlace: String, CaseIterable, Sendable {
    /// The host's menu, or the phone's Main screen.
    case menu
    /// The tutorial options above the class guide.
    case tutorial
    /// The host's table screen in RAID mode.
    case raid
    /// The host's table screen in PVP TOURNAMENT mode.
    case tournament
    /// A phone's lobby (Raid join or lobby, Arena, Tournament).
    case lobby
    /// A phone's Raid fight or its results.
    case game

    /// The word after the chevron.
    public var title: String {
        switch self {
        case .menu: "MENU"
        case .tutorial: "TUTORIAL"
        case .raid: "RAID"
        case .tournament: "TOURNAMENT"
        case .lobby: "LOBBY"
        case .game: "GAME"
        }
    }

    /// The accessibility label.
    public var spoken: String { "Back to the \(title.lowercased())" }

    /// The host: the menu while it shows, else the table screen in its mode.
    public static func host(menu: Bool, tournament: Bool) -> BackPlace { menu ? .menu : (tournament ? .tournament : .raid) }

    /// A phone: the Main screen, a Raid room (fight or results), or any lobby.
    public static func phone(menu: Bool, inRoom: Bool) -> BackPlace { menu ? .menu : (inRoom ? .game : .lobby) }
}
