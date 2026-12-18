import Foundation
import RRSfx

// Game sound rules the screens follow: which music each screen plays, and the result stings. The Director
// (`SoundDirector`) decides how; these only decide what. No logic lives here: every rule is the shared cpp/sfx (rrsfx.h,
// rrsfx/Rules.h), which every app uses; these are thin facades that keep the public names.

/// The host's tournament booth screen: registration and bracket, a booth match, the champion's done view.
public enum BoothMusic: Sendable, Equatable { case lobby, match, champion }

public enum MusicRule {
    /// A phone: the Raid fight plays its wing; the Arena (every phase) the Arena track; the Tournament page the lobby
    /// track, and my match counting down or live, or one I watch, the match track; everything else the menu track.
    /// SETTINGS over a page keeps that page's music (the caller passes the page under it).
    public static func player(screen: MainMenu.Screen, raidFighting: Bool, wing: String, tourneyMatch: Bool) -> MusicChoice {
        let s: Int32
        switch screen {
        case .menu: s = RRSFX_SCREEN_MENU
        case .raid: s = RRSFX_SCREEN_RAID
        case .arena: s = RRSFX_SCREEN_ARENA
        case .tournament: s = RRSFX_SCREEN_TOURNAMENT
        }
        return choice(rrsfx_music_player(s, raidFighting, tourneyMatch), wing: wing)
    }

    /// The host: in PVP TOURNAMENT mode its booth screen; otherwise a running Raid room's wing, or the menu track (lobby,
    /// results).
    public static func host(tournamentMode: Bool, booth: BoothMusic, raidRunning: Bool, wing: String?) -> MusicChoice {
        let b: Int32
        switch booth {
        case .lobby: b = RRSFX_BOOTH_LOBBY
        case .match: b = RRSFX_BOOTH_MATCH
        case .champion: b = RRSFX_BOOTH_CHAMPION
        }
        return choice(rrsfx_music_host(tournamentMode, b, raidRunning), wing: wing ?? "")
    }

    /// The rule picks the context; the caller's wing goes with RAID_WING only.
    private static func choice(_ context: Int32, wing: String) -> MusicChoice {
        context == RRSFX_MUSIC_RAID_WING ? .raid(wing) : MusicChoice(context: context)
    }
}

/// An Arena match's first result: WIN → victory, LOSE → defeat, DRAW → none.
public enum ArenaSting {
    public static func cue(_ outcome: ArenaOutcome) -> String? {
        let o: Int32
        switch outcome {
        case .win: o = RRSFX_ARENA_WIN
        case .lose: o = RRSFX_ARENA_LOSE
        case .draw: o = RRSFX_ARENA_DRAW
        }
        let i = Int(rrsfx_arena_sting(o))
        return i >= 0 && i < SoundDirector.cueIDs.count ? SoundDirector.cueIDs[i] : nil
    }
}

/// A tournament phone's result sting: once per match of a tournament (a later booth correction of the same match plays
/// nothing). Keyed by tournament and match id: every bracket names its matches r1m0, r1m1…. Owns one `rrsfx_stings`.
public final class TourneyResultSting: @unchecked Sendable {
    private let stings: OpaquePointer?
    public init() { stings = rrsfx_stings_new() }
    deinit { rrsfx_stings_free(stings) }

    public func next(tournamentID: String, matchID: String, won: Bool) -> String? {
        let i = Int(rrsfx_stings_next(stings, tournamentID, matchID, won))
        return i >= 0 && i < SoundDirector.cueIDs.count ? SoundDirector.cueIDs[i] : nil
    }
}
