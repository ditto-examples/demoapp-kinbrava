import Foundation
import RRFormat

// Event stats screens' data (spec project 2): the synced records as the device holds them, and the rankings and
// lookups over them. Ranking, lookup and claim rules are the shared Kotlin `Leaderboard` / `RecordLookup` / `Claims` /
// `PhoneCodes` (shared/…/stats); RRNet can't link RRShared, so each app adapts them to `StatsRules` (like `RaidRules`).

/// Every `runs`, `arenaResults` and `claims` document on this device, as Ditto JSON (`StatsSync` keeps it live).
/// `version` goes up on every change, so a rules adapter can parse once per change.
public struct StatsData: Equatable, Sendable {
    public var runs: [String] = []
    public var arena: [String] = []
    public var claims: [String] = []
    public var version = 0

    public init(runs: [String] = [], arena: [String] = [], claims: [String] = [], version: Int = 0) {
        self.runs = runs; self.arena = arena; self.claims = claims; self.version = version
    }
}

/// One team's best won run on a difficulty board.
public struct StatsTeamRow: Equatable, Sendable, Identifiable {
    public var rank: Int
    public var names: [String]
    public var score: Int
    public var playedAtMs: Int64
    public var tableLabel: String
    public var runID: String
    public var id: String { runID }
    public init(rank: Int, names: [String], score: Int, playedAtMs: Int64, tableLabel: String, runID: String) {
        self.rank = rank; self.names = names; self.score = score; self.playedAtMs = playedAtMs; self.tableLabel = tableLabel; self.runID = runID
    }
}

public struct StatsDifficultyBoard: Equatable, Sendable, Identifiable {
    public var difficulty: String
    public var teams: [StatsTeamRow]
    public var id: String { difficulty }
    public init(difficulty: String, teams: [StatsTeamRow]) { self.difficulty = difficulty; self.teams = teams }
}

/// One hero's best single run for damage or healing.
public struct StatsPlayerRow: Equatable, Sendable, Identifiable {
    public var rank: Int
    public var heroKey: String
    public var name: String
    public var classID: String
    public var portraitID: Int
    public var value: Int
    public var playedAtMs: Int64
    public var tableLabel: String
    public var difficulty: String
    public var id: String { heroKey }
    public init(rank: Int, heroKey: String, name: String, classID: String, portraitID: Int, value: Int, playedAtMs: Int64,
                tableLabel: String, difficulty: String) {
        self.rank = rank; self.heroKey = heroKey; self.name = name; self.classID = classID; self.portraitID = portraitID
        self.value = value; self.playedAtMs = playedAtMs; self.tableLabel = tableLabel; self.difficulty = difficulty
    }
}

/// One hero on the Arena most-wins board.
public struct StatsArenaRow: Equatable, Sendable, Identifiable {
    public var rank: Int
    public var heroKey: String
    public var name: String
    public var classID: String
    public var portraitID: Int
    public var wins: Int
    public var matches: Int
    public var winPercent: Int
    public var lastPlayedAtMs: Int64
    public var id: String { heroKey }
    public init(rank: Int, heroKey: String, name: String, classID: String, portraitID: Int, wins: Int, matches: Int, winPercent: Int,
                lastPlayedAtMs: Int64) {
        self.rank = rank; self.heroKey = heroKey; self.name = name; self.classID = classID; self.portraitID = portraitID
        self.wins = wins; self.matches = matches; self.winPercent = winPercent; self.lastPlayedAtMs = lastPlayedAtMs
    }
}

/// Every board for one filter (bots never appear).
public struct StatsBoards: Equatable, Sendable {
    public var teams: [StatsDifficultyBoard] = []
    public var damage: [StatsPlayerRow] = []
    public var healing: [StatsPlayerRow] = []
    public var arena: [StatsArenaRow] = []
    public init(teams: [StatsDifficultyBoard] = [], damage: [StatsPlayerRow] = [], healing: [StatsPlayerRow] = [], arena: [StatsArenaRow] = []) {
        self.teams = teams; self.damage = damage; self.healing = healing; self.arena = arena
    }
    public var isEmpty: Bool { teams.isEmpty && damage.isEmpty && healing.isEmpty && arena.isEmpty }
}

/// A code's claim state: unclaimed, claimed (by one host), or claimed twice (two hosts, offline, then synced).
public enum StatsClaimState: Equatable, Sendable { case unclaimed, claimed, claimedTwice }

/// One host's claim mark.
public struct StatsClaimMark: Equatable, Sendable {
    public var hostCode: String
    public var claimedAtMs: Int64
    public init(hostCode: String, claimedAtMs: Int64) { self.hostCode = hostCode; self.claimedAtMs = claimedAtMs }
}

/// One record a code or a search found: a player's row in a run, or one side of an Arena match.
public struct StatsHit: Equatable, Sendable, Identifiable {
    public var kind: Stats.RecordKind
    public var recordID: String
    public var codeHash: String?
    public var playedAtMs: Int64
    public var eventName: String?
    /// The run's table label and host device code (empty for the Arena).
    public var tableLabel: String
    public var hostCode: String
    /// Run: the team's latest names; Arena: the two sides.
    public var team: [String]
    public var difficulty: String
    /// Run: "won" / "lost" / "ended"; Arena: "win" / "lose" / "draw" (the player's side).
    public var outcome: String
    public var characterName: String
    public var classID: String
    public var portraitID: Int
    public var score: Int
    public var damage: Int
    public var healing: Int
    public var saves: Int
    public var hpLeft: Int
    public var opponentName: String
    public var hasBots: Bool
    public var claim: StatsClaimState
    public var claims: [StatsClaimMark]
    public var id: String { "\(kind.rawValue):\(recordID):\(codeHash ?? characterName)" }

    public init(kind: Stats.RecordKind, recordID: String, codeHash: String?, playedAtMs: Int64, eventName: String?, tableLabel: String,
                hostCode: String, team: [String], difficulty: String, outcome: String, characterName: String, classID: String,
                portraitID: Int, score: Int, damage: Int, healing: Int, saves: Int, hpLeft: Int, opponentName: String, hasBots: Bool,
                claim: StatsClaimState, claims: [StatsClaimMark]) {
        self.kind = kind; self.recordID = recordID; self.codeHash = codeHash; self.playedAtMs = playedAtMs; self.eventName = eventName
        self.tableLabel = tableLabel; self.hostCode = hostCode; self.team = team; self.difficulty = difficulty; self.outcome = outcome
        self.characterName = characterName; self.classID = classID; self.portraitID = portraitID; self.score = score
        self.damage = damage; self.healing = healing; self.saves = saves; self.hpLeft = hpLeft; self.opponentName = opponentName
        self.hasBots = hasBots; self.claim = claim; self.claims = claims
    }
}

/// Where one of this phone's codes stands (shared `PhoneCodes.status`): only a registered code is shown.
public struct StatsCodeStatus: Equatable, Sendable {
    public var registered: Bool
    public var ranked: Bool
    public var claim: StatsClaimState
    public var hit: StatsHit?
    public init(registered: Bool, ranked: Bool, claim: StatsClaimState, hit: StatsHit?) {
        self.registered = registered; self.ranked = ranked; self.claim = claim; self.hit = hit
    }
    public static let unknown = StatsCodeStatus(registered: false, ranked: false, claim: .unclaimed, hit: nil)
}

/// The shared Kotlin stats rules, adapted by each app (host: `SharedStatsRules` in RuneRaidHostApp.swift; player: the
/// same in RuneRaidPlayerApp.swift). Only translation lives in the adapters.
public protocol StatsRules: AnyObject {
    /// Parses `data` ahead of use. `StatsSync` calls it on its private queue (off the main thread) before it publishes
    /// the snapshot, so the screens' calls below find it already parsed. Must be thread-safe.
    func prepare(_ data: StatsData)
    /// `Leaderboard.build`: `event` nil or blank = all time.
    func boards(_ data: StatsData, event: String?) -> StatsBoards
    /// `RecordLookup.byCodeHash` with each hit's `Claims.status`.
    func lookup(codeHash: String, _ data: StatsData) -> [StatsHit]
    /// `RecordLookup.byName` (inclusive window) with each hit's claim status.
    func search(name: String, fromMs: Int64, toMs: Int64, _ data: StatsData) -> [StatsHit]
    /// `PhoneCodes.status` for one of this phone's codes.
    func codeStatus(recordID: String, codeHash: String?, _ data: StatsData) -> StatsCodeStatus
}

/// Words and times for the stats screens (the same on both platforms; numbers through `NumberText`).
public enum StatsText {
    /// "Nov 20 14:05" in the device's time zone.
    public static func when(_ ms: Int64) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "MMM d HH:mm"
        return f.string(from: Date(timeIntervalSince1970: Double(ms) / 1000))
    }

    /// "EASY" / "NORMAL" / "HARD", "DITTO OFFICE" for a Ditto Office run (`Stats.RunLabel`, twin of Kotlin `RunLabel`).
    public static func difficulty(_ d: String) -> String { Stats.RunLabel.title(d) }

    /// "Easy" / "Normal" / "Hard", "Ditto Office" in detail lines.
    public static func difficultyWord(_ d: String) -> String { Stats.RunLabel.word(d) }

    /// "Mira · Bran · Tess".
    public static func team(_ names: [String]) -> String { names.joined(separator: " · ") }

    public static func outcome(_ o: String) -> String {
        switch o {
        case "won": "VICTORY"
        case "lost": "DEFEAT"
        case "ended": "ENDED"
        case "win": "WIN"
        case "lose": "LOSS"
        case "draw": "DRAW"
        default: o.uppercased()
        }
    }

    /// "this host" or "host #ABCD".
    public static func host(_ code: String) -> String { code == DeviceCode.current ? "this host" : "host #\(code)" }

    /// The claim line on a result card and in MY CODES.
    public static func claim(_ state: StatsClaimState, _ marks: [StatsClaimMark]) -> String {
        switch state {
        case .unclaimed: return "UNCLAIMED"
        case .claimed:
            guard let m = marks.first else { return "CLAIMED" }
            return "CLAIMED by \(host(m.hostCode)) at \(when(m.claimedAtMs))"
        case .claimedTwice:
            return "CLAIMED TWICE: " + marks.map { "\(host($0.hostCode)) at \(when($0.claimedAtMs))" }.joined(separator: "; ")
        }
    }
}
