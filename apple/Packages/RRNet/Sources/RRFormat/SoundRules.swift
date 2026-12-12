import Foundation

// Game sound rules the screens follow (plan 3, "Decisions"): which music each screen plays, and the result stings. The
// Director (`SoundDirector`) decides how; these only decide what. The Cocos player's twins: `CocosMusic` (from its
// snapshot) and `TourneyResultSting` (android/core).

/// The host's tournament booth screen: registration and bracket, a booth match, the champion's done view.
public enum BoothMusic: Sendable, Equatable { case lobby, match, champion }

public enum MusicRule {
    /// A phone: the Raid fight plays its wing; the Arena (every phase) the Arena track; the Tournament page the lobby
    /// track, and my match counting down or live, or one I watch, the match track; everything else the menu track.
    /// SETTINGS over a page keeps that page's music (the caller passes the page under it).
    public static func player(screen: MainMenu.Screen, raidFighting: Bool, wing: String, tourneyMatch: Bool) -> MusicChoice {
        switch screen {
        case .menu: .menu
        case .raid: raidFighting ? .raid(wing) : .menu
        case .arena: .arena
        case .tournament: tourneyMatch ? .tourneyMatch : .tourneyLobby
        }
    }

    /// The host: in PVP TOURNAMENT mode its booth screen; otherwise a running Raid room's wing, or the menu track (lobby,
    /// results).
    public static func host(tournamentMode: Bool, booth: BoothMusic, raidRunning: Bool, wing: String?) -> MusicChoice {
        if tournamentMode {
            switch booth {
            case .lobby: return .tourneyLobby
            case .match: return .tourneyMatch
            case .champion: return .champion
            }
        }
        return raidRunning ? .raid(wing ?? "") : .menu
    }
}

/// An Arena match's first result: WIN → victory, LOSE → defeat, DRAW → none.
public enum ArenaSting {
    public static func cue(_ outcome: ArenaOutcome) -> String? {
        switch outcome {
        case .win: "sting.victory"
        case .lose: "sting.defeat"
        case .draw: nil
        }
    }
}

/// A tournament phone's result sting: once per match of a tournament (a later booth correction of the same match plays
/// nothing). Keyed by tournament and match id: every bracket names its matches r1m0, r1m1….
/// Kotlin twin: `TourneyResultSting` (android/core).
public struct TourneyResultSting: Sendable {
    private var played: Set<String> = []
    public init() {}

    public mutating func next(tournamentID: String, matchID: String, won: Bool) -> String? {
        guard played.insert(tournamentID + "/" + matchID).inserted else { return nil }
        return won ? "sting.victory" : "sting.defeat"
    }
}
