/// The player apps' Main screen (after the launch splash): its buttons, and which of the top screens shows.
/// Kotlin twin: `MainMenu` (android/core), same rule, text and test vectors.
///
/// Settings (System Configuration) and the Presence Viewer (the mesh graph) open only from the Main screen; the Raid
/// and Arena lobbies have a way back to it instead.
public enum MainMenu {
    /// The four top screens: the Main screen, Raid (join, lobby, fight, results), the Arena (lobby to result) and the
    /// PvP Tournament's lobby (registration).
    public enum Screen: String, Sendable {
        case menu, raid, arena, tournament

        /// The mode next to the brand in a lobby's header; nil on the Main screen.
        public var header: String? {
            switch self {
            case .menu: return nil
            case .raid: return "RAID · WITH A HOST"
            case .arena: return "ARENA PVP · NO HOST"
            case .tournament: return "PVP TOURNAMENT · WITH A HOST"
            }
        }
    }

    /// The Main screen's buttons, top to bottom.
    public enum Item: String, CaseIterable, Sendable {
        case demo, raid, arena, tournament, leaderboards, settings, presence

        public var title: String {
            switch self {
            case .demo: return "DEMO"
            case .raid: return "RAID W/HOST"
            case .arena: return "ARENA PVP"
            case .tournament: return "TOURNAMENT"
            case .leaderboards: return "LEADERBOARDS"
            case .settings: return "SETTINGS"
            case .presence: return "PRESENCE VIEWER"
            }
        }

        /// The button's pixel art (art/icons, installed by `install_art.py`).
        public var icon: String {
            switch self {
            case .demo: return "menu_demo"
            case .raid: return "mode_raid"
            case .arena: return "mode_arena"
            case .tournament: return "menu_tournament"
            case .leaderboards: return "menu_leaderboards"
            case .settings: return "cog"
            case .presence: return "presence"
            }
        }

        /// DEMO is shown but does nothing yet.
        public var opens: Bool { self != .demo }
    }

    /// The screen to show. The player's choice, except that play in progress always shows: an Arena match (created,
    /// joined, the look-only mock) first, then a Raid table being joined or joined (a test switch, bot mode). So a
    /// launch switch or a bot never leaves the phone on the Main screen while it plays.
    public static func screen(chosen: Screen, atTable: Bool, inMatch: Bool) -> Screen {
        if inMatch { return .arena }
        if atTable { return .raid }
        return chosen
    }

    /// The lobby has a way back to the Main screen: the Raid join screen, also while it looks for the table or
    /// connects (going back gives that up), but not once `seated` at a table (LEAVE is the way out, back to the Raid
    /// join screen), and the Arena lobby (not while a match is waiting or on: Cancel and "Back to the lobby" lead
    /// back to it). So after a raid or a match the player lands in that mode's lobby, one tap from the Main screen. The
    /// Tournament lobby has one (a registration is a document, so leaving the lobby keeps it), except while my match
    /// counts down or is live (`inTourneyDuel`, phase 4): going back would stop it. While it is only called or ready,
    /// and after the result, back works.
    public static func canGoBack(screen: Screen, seated: Bool, inMatch: Bool, inTourneyDuel: Bool = false) -> Bool {
        switch screen {
        case .menu: return false
        case .raid: return !seated
        case .arena: return !inMatch
        case .tournament: return !inTourneyDuel
        }
    }
}
