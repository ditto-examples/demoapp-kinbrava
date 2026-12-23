import Foundation

// A host-run PvP Tournament match (phase 4, 1v1) as the Apple host sees it: plain Swift values for the shared C++
// `Match` outputs (cpp/rules/src/tournament/Match.cpp) and the `ArenaRoom` (cpp/rules/src/ArenaRoom.cpp). They live
// in RRFormat (re-exported by RRNet) so the match engine's core (`TourneyMatchCore`) is tested without Ditto. RRNet
// adapts `Match` (`SharedTourneyHostRules`, NativeTournament.swift) and the room (`SharedTourneyMatchRules`,
// NativeArena.swift); the adapters only translate, every rule is in C++.

// MARK: - Shared `Match`

/// One seat of a match (Kotlin `MatchSeat`). 1v1: slot 0 = side A (teamA), slot 1 = side B. 2v2 (phase 7): slots 0–1 are
/// side A's members, 2–3 side B's. `team` is the side (0 = A, 1 = B; in 1v1 the slot, the default). `name` is the frozen
/// hero name; `portraitId` the frozen entrant's portrait (phase 5, the booth view; the adapter reads Kotlin's text back as
/// a number).
public struct TourneyMatchSeat: Equatable, Sendable {
    public var slot: Int
    public var playerId: String
    public var name: String
    public var heroClass: String
    public var portraitId: Int
    public var bot: Bool
    public var team: Int

    public init(slot: Int, playerId: String, name: String, heroClass: String, portraitId: Int = 0, bot: Bool, team: Int? = nil) {
        self.slot = slot; self.playerId = playerId; self.name = name; self.heroClass = heroClass; self.portraitId = portraitId
        self.bot = bot; self.team = team ?? slot
    }
}

/// What a player is in the tournament's match play right now (Kotlin `MatchRole`).
public enum TourneyMatchRole: Equatable, Sendable {
    /// Seated in the match that is `called` or `live`.
    case fighter(matchId: String, slot: Int)
    case none
}

/// How a host-run match ended (Kotlin `ArenaRoomEnd`).
public enum TourneyMatchEnd: String, Sendable, Codable {
    case knockout = "KNOCKOUT"
    case timeHp = "TIME_HP"
    case timeDamage = "TIME_DAMAGE"
    case replay = "REPLAY"
    case forfeit = "FORFEIT"
}

/// A host-run match's result (Kotlin `ArenaRoomResult`). `winnerTeam` nil = no winner (a REPLAY); lists are per slot.
public struct TourneyMatchOutcome: Equatable, Sendable, Codable {
    public var winnerTeam: Int?
    public var how: TourneyMatchEnd
    public var hpPerMille: [Int]
    public var damageDealt: [Int]
    public var endedAtMs: Int64

    public init(winnerTeam: Int?, how: TourneyMatchEnd, hpPerMille: [Int], damageDealt: [Int], endedAtMs: Int64) {
        self.winnerTeam = winnerTeam; self.how = how; self.hpPerMille = hpPerMille; self.damageDealt = damageDealt
        self.endedAtMs = endedAtMs
    }
}

/// The host match engine's state the panel shows (Kotlin `MatchLive`; nothing of it is in the document). `msLeft`: the
/// countdown left while `countdown`, else the match time left; `hpPerMille` per slot; `outcome` once the match has ended.
/// `teamPerMille` (phase 7 Task 4): each team's HP share as the room computes it (sum of HP over sum of max HP, what
/// TIME_HP compares; side A first), which the live line shows; [] = not known (the shared rule falls back per slot).
public struct TourneyMatchLive: Equatable, Sendable, Codable {
    public var msLeft: Int64
    public var hpPerMille: [Int]
    public var countdown: Bool
    public var outcome: TourneyMatchOutcome?
    public var teamPerMille: [Int]

    public init(msLeft: Int64, hpPerMille: [Int], countdown: Bool, outcome: TourneyMatchOutcome?, teamPerMille: [Int] = []) {
        self.msLeft = msLeft; self.hpPerMille = hpPerMille; self.countdown = countdown; self.outcome = outcome
        self.teamPerMille = teamPerMille
    }
}

/// The host panel's button (Kotlin `HostMatchButton`); `startMatchWaiting` is START MATCH shown greyed.
public enum TourneyHostMatchButton: String, Sendable, Codable {
    case nextMatch = "NEXT_MATCH"
    case startMatch = "START_MATCH"
    case startMatchWaiting = "START_MATCH_WAITING"
}

/// One seat (one person; four in 2v2) of the called or live match as the host engine sees it (Kotlin `SeatState`, phase 6 Decision 1): `ready` its
/// phone said Ready (bots always are), `connected` false once its phone was seen in this match and its `rr_ctrl` closed,
/// `noShowMsLeft` the no-show clock left (0 once run out; nil: no clock), `waitedMs` how long it has been waited for.
public struct TourneySeatState: Equatable, Sendable, Codable {
    public var playerId: String
    public var ready: Bool
    public var connected: Bool
    public var noShowMsLeft: Int64?
    public var waitedMs: Int64?

    public init(playerId: String, ready: Bool, connected: Bool, noShowMsLeft: Int64?, waitedMs: Int64?) {
        self.playerId = playerId; self.ready = ready; self.connected = connected; self.noShowMsLeft = noShowMsLeft
        self.waitedMs = waitedMs
    }
}

/// A staff write the engine is still landing (Kotlin `SavingState`, Decision 3): `stillSaving` after 15 s.
public enum TourneySavingState: String, Sendable, Codable {
    case saving = "SAVING"
    case stillSaving = "STILL_SAVING"
}

/// A FORFEIT button of the panel (Kotlin `ForfeitOffer`) for `team` (0 = side A, 1 = side B; in 2v2 the whole team):
/// "FORFEIT Mara" / "FORFEIT Vex & Mara", its confirmation's title and message; `highlighted` once a member's no-show
/// clock has run out.
public struct TourneyForfeitOffer: Equatable, Sendable, Codable {
    public var team: Int
    public var label: String
    public var title: String
    public var message: String
    public var highlighted: Bool

    public init(team: Int, label: String, title: String, message: String, highlighted: Bool) {
        self.team = team; self.label = label; self.title = title; self.message = message; self.highlighted = highlighted
    }
}

/// One choice of the CHANGE RESULT sheet (Kotlin `CorrectionOption`): `team` the winning side 0 / 1 (a team in both
/// formats), nil = PLAY AGAIN; `current` is the winner now (greyed out).
public struct TourneyCorrectionOption: Equatable, Sendable, Codable {
    public var team: Int?
    public var label: String
    public var confirmTitle: String
    public var confirmMessage: String
    public var current: Bool

    public init(team: Int?, label: String, confirmTitle: String, confirmMessage: String, current: Bool) {
        self.team = team; self.label = label; self.confirmTitle = confirmTitle; self.confirmMessage = confirmMessage
        self.current = current
    }
}

/// The CHANGE RESULT sheet (Kotlin `CorrectionSheet`): "Change Vex against Mara" and its options.
public struct TourneyCorrectionSheet: Equatable, Sendable, Codable {
    public var title: String
    public var options: [TourneyCorrectionOption]

    public init(title: String, options: [TourneyCorrectionOption]) { self.title = title; self.options = options }
}

/// The host's match panel (Kotlin `HostMatchPanel`). `title` "NOW: Vex against Mara"; `button` nil = none. Every line
/// was written by the shared rule. Phase 6: `forfeit` a FORFEIT per seat while a match is called or live; `restart`
/// RESTART MATCH while it is live (the countdown too); `changeResult` the match id CHANGE RESULT is offered for;
/// `locked` while a staff write is saving (every match button greyed, CANCEL stays).
public struct TourneyHostMatchPanel: Equatable, Sendable, Codable {
    public var title: String?
    public var seatLines: [String]
    public var button: TourneyHostMatchButton?
    public var statusLine: String?
    public var forfeit: [TourneyForfeitOffer]
    public var restart: Bool
    public var changeResult: String?
    public var locked: Bool

    public init(title: String?, seatLines: [String], button: TourneyHostMatchButton?, statusLine: String?,
                forfeit: [TourneyForfeitOffer] = [], restart: Bool = false, changeResult: String? = nil, locked: Bool = false) {
        self.title = title; self.seatLines = seatLines; self.button = button; self.statusLine = statusLine
        self.forfeit = forfeit; self.restart = restart; self.changeResult = changeResult; self.locked = locked
    }
}

/// Task 6 (ruling f): what a FORFEIT or RESTART MATCH question was asked about: the match the panel's staff buttons act
/// on and its seats' player ids by slot. A confirmation whose target is no longer the engine's is refused (logged).
public struct TourneyStaffTarget: Equatable, Sendable {
    public var matchID: String
    public var players: [String]

    public init(matchID: String, players: [String]) { self.matchID = matchID; self.players = players }
}

/// Task 6 fix round 1: the finished tournament's NEW TOURNAMENT.
public enum TourneyDoneRules {
    /// Greyed while a change of the final saves (a PLAY AGAIN pressed now would forget a tournament about to run again)
    /// and while a PLAY AGAIN landed here but the document still reads done (`reopenedHere`). Once the save reads "Still
    /// saving" (15 s) it is the way out of a write that never answers: pressing it stops the engine and drops the job,
    /// as CANCEL does on a running tournament (a finished one has no CANCEL: nothing to cancel once it is over).
    public static func canStartNew(done: Bool, saving: TourneySavingState?, reopenedHere: Bool) -> Bool {
        done && !reopenedHere && (saving == nil || saving == .stillSaving)
    }
}

/// Task 6 (ruling f): a FORFEIT question on the host panel and what it was asked about.
public struct TourneyForfeitQuestion: Equatable, Sendable {
    public let offer: TourneyForfeitOffer
    public let target: TourneyStaffTarget?

    public init(offer: TourneyForfeitOffer, target: TourneyStaffTarget?) { self.offer = offer; self.target = target }

    /// The panel still offers this FORFEIT (same team and label; its highlight may change) for the same match and seats.
    public func stillOffered(in panel: TourneyHostMatchPanel?, target now: TourneyStaffTarget?) -> Bool {
        guard now == target, let panel else { return false }
        return panel.forfeit.contains { $0.team == offer.team && $0.label == offer.label }
    }
}

/// Task 6 (ruling f): RESTART MATCH's question and the match it was asked about.
public struct TourneyRestartQuestion: Equatable, Sendable {
    public let target: TourneyStaffTarget?

    public init(target: TourneyStaffTarget?) { self.target = target }

    /// The panel still offers RESTART MATCH for the same match and seats.
    public func stillOffered(in panel: TourneyHostMatchPanel?, target now: TourneyStaffTarget?) -> Bool {
        now == target && panel?.restart == true
    }
}

/// The match that is `called` or `live` in the document now (at most one; Kotlin `Match.current`).
public struct TourneyActiveMatch: Equatable, Sendable {
    public var matchId: String
    public var live: Bool

    public init(matchId: String, live: Bool) { self.matchId = matchId; self.live = live }
}

/// One match change for `TournamentHost` to write (`Tourney.resultDocument`) through its write guards. `what` names it
/// in the log ("call r1m0").
public struct TourneyMatchWrite: Equatable, Sendable {
    public var tournamentID: String
    public var result: Tourney.Result
    public var what: String

    public init(tournamentID: String, result: Tourney.Result, what: String) {
        self.tournamentID = tournamentID; self.result = result; self.what = what
    }
}

// MARK: - Shared `MatchRun`

/// A cast's answer from the room (Kotlin `CastStatus`, one to one).
public enum TourneyCastStatus: Sendable, Equatable { case ok, noPower, invalid, noTarget, knockedDown }

/// One hero as a slot's view shows it (Kotlin `ArenaHeroView`). Only the viewing slot keeps `hand` and `powerMilli`.
/// `weakness` is the element's wire word ("fire").
public struct TourneyHeroSnapshot: Equatable, Sendable {
    public var hp: Int
    public var maxHp: Int
    public var powerMilli: Int
    public var hand: [Int]
    public var weakness: String
    public var glowing: Bool
    public var knockedOut: Bool
    public var shielded: Bool
    public var reflecting: Bool
    public var poisoned: Bool
    public var marked: Bool
    /// Phase 7: a partner's Guard Ally is up for this hero (Kotlin `ArenaHeroView.guarded`).
    public var guarded: Bool
    public var effects: String
    /// Private hand information from the host. The UI keeps the complete hand.
    public var blockedCards: [Int] = []

    var forBot: Self {
        var result = self
        result.hand.removeAll { blockedCards.contains($0) }
        return result
    }

    public init(hp: Int, maxHp: Int, powerMilli: Int, hand: [Int], weakness: String, glowing: Bool, knockedOut: Bool,
                shielded: Bool = false, reflecting: Bool = false, poisoned: Bool = false, marked: Bool = false,
                guarded: Bool = false, effects: String = "") {
        self.hp = hp; self.maxHp = maxHp; self.powerMilli = powerMilli; self.hand = hand; self.weakness = weakness
        self.glowing = glowing; self.knockedOut = knockedOut; self.shielded = shielded; self.reflecting = reflecting
        self.poisoned = poisoned; self.marked = marked; self.guarded = guarded; self.effects = effects
    }
}

/// How a host-run match ended (Kotlin `ArenaRoomResult`): the same twin the panel reads.
public typealias TourneyRoomResult = TourneyMatchOutcome

/// One slot's view of the room (Kotlin `ArenaRoomView`): heroes per slot, the match time left, the result once over.
/// `teamPerMille` (phase 7 Task 4): each team's HP share as the room computes it (`MatchRun.teamShare`), side A first.
public struct TourneyRoomSnapshot: Equatable, Sendable {
    public var heroes: [TourneyHeroSnapshot]
    public var remainingMs: Int64
    public var result: TourneyRoomResult?
    public var teamPerMille: [Int]

    public init(heroes: [TourneyHeroSnapshot], remainingMs: Int64, result: TourneyRoomResult?, teamPerMille: [Int] = []) {
        self.heroes = heroes; self.remainingMs = remainingMs; self.result = result; self.teamPerMille = teamPerMille
    }
}

/// What happened in the room, in order (Kotlin `ArenaRoomEvent`). `reflected`: Taunt damage back to the caster.
/// `aimedSlot` (phase 7): the hero the caster aimed at; nil when it is `targetSlot` (it differs only for a guarded hit,
/// where the target is the guard). `assist` (phase 7, 2v2): a partner card landed on the caster's partner.
public enum TourneyRoomEvent: Equatable, Sendable {
    case selfCast(slot: Int, card: Int)
    case hit(casterSlot: Int, targetSlot: Int, aimedSlot: Int? = nil, card: Int, damage: Int, weakness: Bool, blocked: Bool,
             reflected: Int, knockedOut: Bool)
    case assist(TourneyWatchAssist)
    case poison(slot: Int, damage: Int)
    case knockedOut(slot: Int, atMs: Int64)
    case finished(TourneyRoomResult)
}

/// The shared `MatchRun` as the host's match engine needs it. One instance per played match (`makeRoom`); `begin` is
/// called once, when the countdown ends, and nothing else is called before it.
public protocol TourneyMatchRules: AnyObject {
    /// Builds the room: `classIds` per slot (slot 0 = side A), the slots the host plays (bots), and when play begins.
    func begin(classIds: [String], botSlots: Set<Int>, startMs: Int64)
    /// A phone's cast for its seat (INVALID for a bot slot and before `startMs`).
    func cast(slot: Int, card: Int, target: Int, nowMs: Int64) -> TourneyCastStatus
    /// Bots first, then the room's own tick (poison, the time limit, the end).
    func tick(nowMs: Int64)
    /// That slot's view (its own hand and power only).
    func view(slot: Int, nowMs: Int64) -> TourneyRoomSnapshot
    /// In order; empties the list.
    func drainEvents() -> [TourneyRoomEvent]
    /// Set once the match has ended.
    var result: TourneyRoomResult? { get }
    /// Phase 6, a staff FORFEIT of a live match: `team` (0 = side A, 1 = side B; in 2v2 the whole team) forfeits and play
    /// stops at once (`MatchRun.forfeitTeam`); nothing changes once the match is over.
    func forfeit(team: Int, nowMs: Int64)
}

// MARK: - The running tournament's bracket, as the core reads it

/// The shared `Match` over the running tournament's document as it stands now (the host binds `TourneyHostRules` to
/// this device's `TourneyData` and the tournament id; `TournamentMatchHost`). Every change is nil when the rule refuses it.
public protocol TourneyMatchBracket {
    func activeMatch() -> TourneyActiveMatch?
    func seats(matchID: String) -> [TourneyMatchSeat]?
    func stageSeed(matchID: String) -> Int?
    func role(playerID: String) -> TourneyMatchRole
    /// Phase 5 (`Match.canWatch`): a frozen person entrant of the running tournament not seated in the called or live match.
    func canWatch(playerID: String) -> Bool
    func call() -> Tourney.Result?
    func goLive(matchID: String) -> Tourney.Result?
    func replay(matchID: String) -> Tourney.Result?
    /// The result of a live match: `winnerTeam` 0 = side A, 1 = side B (`Match.played`; a team in both formats).
    func played(matchID: String, winnerTeam: Int) -> Tourney.Result?
    /// The match as the document shows it now (fix round 1: a staff action waits until it shows each landed write).
    func match(id: String) -> Tourney.Match?
    /// Phase 6 (`Match.forfeit`): team `loserTeam` of the called or live match forfeits; the other side wins.
    func forfeit(matchID: String, loserTeam: Int) -> Tourney.Result?
    /// Phase 6 (`Match.restart`): `live` → `called`.
    func restart(matchID: String) -> Tourney.Result?
    /// Phase 6 (`Match.correct`): CHANGE RESULT of a done match; `team` the winning side, nil = PLAY AGAIN. `how` `.forfeit` is a
    /// staff FORFEIT overwriting a written result (it may keep the winner); otherwise `.played`.
    func correct(matchID: String, team: Int?, how: Tourney.MatchEnd) -> Tourney.Result?
    /// The host panel (`Match.host`): a `TourneySeatState` per seat of the called or live match, the engine's match,
    /// the match whose result is still shown, RESTART MATCH's line until START MATCH, a staff write saving.
    func panel(seats: [TourneySeatState], live: TourneyMatchLive?, lastMatchID: String?, restarted: Bool,
               saving: TourneySavingState?) -> TourneyHostMatchPanel?
}
