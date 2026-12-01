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
    /// Over with a winner (slot 0 = side A, 1 = side B).
    case finished(winnerSlot: Int)
    /// Over with no winner: it is played again from the start.
    case replay
}

/// One hit as `TourneyHit` carries it (shared `WatchHit`), numbered: `seq` increases with every hit, so a view can tell a
/// new one from the last it showed. `card` is the card index; `damage` the damage dealt.
public struct TourneyWatchHit: Equatable, Sendable {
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

    public init(seq: Int, caster: Int, target: Int, card: Int, damage: Int, weakness: Bool, blocked: Bool, reflected: Bool,
                knockedOut: Bool, poison: Bool, selfCast: Bool) {
        self.seq = seq; self.caster = caster; self.target = target; self.card = card; self.damage = damage
        self.weakness = weakness; self.blocked = blocked; self.reflected = reflected; self.knockedOut = knockedOut
        self.poison = poison; self.selfCast = selfCast
    }
}

/// The watched match now. `msLeft`: the countdown left while `countdown`, else the match time left (0 once over).
/// `heroes` per slot, with no hand and no power (empty before play begins). `hits`: newest first, at most `maxHits`.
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
