import Foundation

// Watching a PvP Tournament match (phase 5): what the host's booth view (`TourneyMatchCore.feed`) and a spectator phone
// show of the match being played. Plain values, no rules: the hit lines are the shared `Watch.hitLine` (through
// `TourneyHostRules.watchLine` / `TourneyPhoneRules.watchLine`), the names come from the match's seats.

/// Where the watched match is.
public enum TourneyWatchPhase: Equatable, Sendable {
    /// No match is on (a phone between matches; the host's feed is nil then instead).
    case waiting
    /// The match is called; START MATCH not pressed yet.
    case called
    case countdown
    case live
    /// Over with a winner: the team (side) 0 = A, 1 = B (in 1v1 also the winner's slot).
    case finished(winnerTeam: Int)
    /// Over with no winner: it is played again from the start.
    case replay
}

/// One partner card of a 2v2 match as `TourneyAssist` carries it (shared `WatchAssist`, phase 7): `caster` cast `card` (wire
/// id) on its partner `target`; `healed` HP gained, `power` whole power points gained after the cap, and what it did.
public struct TourneyWatchAssist: Equatable, Sendable, Codable {
    public var caster: Int
    public var target: Int
    public var card: Int
    public var healed: Int
    public var power: Int
    public var revived: Bool
    public var shielded: Bool
    public var guarded: Bool

    public init(caster: Int, target: Int, card: Int, healed: Int, power: Int, revived: Bool, shielded: Bool, guarded: Bool) {
        self.caster = caster; self.target = target; self.card = card; self.healed = healed; self.power = power
        self.revived = revived; self.shielded = shielded; self.guarded = guarded
    }
}

/// One hit as `TourneyHit` carries it (shared `WatchHit`), numbered: `seq` increases with every hit, so a view can tell a
/// new one from the last it showed. `card` is the card index; `damage` the damage dealt. Phase 7: `assist` set makes it a
/// partner card's line instead (shared `Watch.assistLine`; `caster`, `target` and `card` then repeat the assist's), kept in
/// the same list so hits and assists stay in the order they happened.
public struct TourneyWatchHit: Equatable, Sendable, Codable {
    public var seq: Int
    public var caster: Int
    public var target: Int
    public var card: Int
    public var damage: Int
    public var weakness: Bool
    public var blocked: Bool
    public var reflected: Bool
    public var knockedOut: Bool
    public var poison: Bool
    public var selfCast: Bool
    public var assist: TourneyWatchAssist?
    /// Phase 7: set only when a Guard Ally took the hit (`TourneyHit.aimed_slot`): the hero the caster aimed at; `target`
    /// is then the guard (shared `WatchHit.aimed`, `WatchText.guardedHit`).
    public var aimed: Int?

    public init(seq: Int, caster: Int, target: Int, card: Int, damage: Int, weakness: Bool, blocked: Bool, reflected: Bool,
                knockedOut: Bool, poison: Bool, selfCast: Bool, assist: TourneyWatchAssist? = nil, aimed: Int? = nil) {
        self.seq = seq; self.caster = caster; self.target = target; self.card = card; self.damage = damage
        self.weakness = weakness; self.blocked = blocked; self.reflected = reflected; self.knockedOut = knockedOut
        self.poison = poison; self.selfCast = selfCast; self.assist = assist; self.aimed = aimed
    }

    /// A partner card's line (phase 7).
    public init(seq: Int, assist a: TourneyWatchAssist) {
        self.init(seq: seq, caster: a.caster, target: a.target, card: a.card, damage: 0, weakness: false, blocked: false,
                  reflected: false, knockedOut: false, poison: false, selfCast: false, assist: a)
    }
}

/// The watched match now. `msLeft`: the countdown left while `countdown`, else the match time left (0 once over).
/// `heroes` per slot (four in 2v2), with no hand and no power (empty before play begins). `hits`: newest first, at most `maxHits`.
public struct TourneyWatchFeed: Equatable, Sendable {
    public var matchID: String
    public var phase: TourneyWatchPhase
    public var msLeft: Int64
    public var heroes: [Int: TourneyHeroSnapshot]
    public var hits: [TourneyWatchHit]
    /// Phase 6: the `finished` match was won by a staff FORFEIT (the booth says "{name} wins by forfeit").
    public var forfeit: Bool

    /// The hits a feed keeps.
    public static let maxHits = 6

    /// Task 6 (phase-5 leftover): while it shows a winner, the match and its result ("r1m0 1", "r1m0 1 forfeit"); nil
    /// otherwise. A spectator's screen reader announces the winner line when this changes to a new key, so the line's
    /// names filling in (class → hero) never announce it again; a forfeit after a natural end, or a replayed match's new
    /// result (nil in between), does.
    public var winnerKey: String? {
        guard case .finished(let w) = phase else { return nil }
        return "\(matchID) \(w)" + (forfeit ? " forfeit" : "")
    }

    public init(matchID: String, phase: TourneyWatchPhase, msLeft: Int64, heroes: [Int: TourneyHeroSnapshot], hits: [TourneyWatchHit],
                forfeit: Bool = false) {
        self.matchID = matchID; self.phase = phase; self.msLeft = msLeft; self.heroes = heroes; self.hits = hits
        self.forfeit = forfeit
    }
}

/// How the host's booth groups a match's heroes (phase 7 Task 4, fix round 1): one group per team, side A first, each in
/// slot order, so a 2v2 match reads as two pairs and never as a grid by rows. A side with no seat is left out. The gap
/// between the groups (where "against" sits) is at least twice the gap inside one.
public enum TourneyBoothLayout {
    public struct Group: Equatable, Sendable {
        public var team: Int
        public var seats: [TourneyMatchSeat]
    }

    /// Points, at the booth's scale 1.
    public static let withinTeamGap: Double = 8
    public static let betweenTeamsGap: Double = 20

    public static func pairs(_ seats: [TourneyMatchSeat]) -> [Group] {
        [0, 1].compactMap { team in
            let mine = seats.filter { $0.team == team }.sorted { $0.slot < $1.slot }
            return mine.isEmpty ? nil : Group(team: team, seats: mine)
        }
    }
}
