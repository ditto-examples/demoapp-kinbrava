import Foundation
import Observation

/// What the duel screen (the SpriteKit `DuelScene`, in `DuelSceneView`) reads and does: the phones' Arena (`ArenaClient`,
/// no host) and a host-run tournament match (`TourneyMatchClient`, phase 4) both drive the same screen through it, so it
/// looks the same: phase-derived `isLive` and `countdownUntil` in place of a phase, `countdownLine`, and the effects'
/// inputs (`fxInputs`, `fxMatchKey`). Android twin: `DuelSource` (android/core, Task 7).
@MainActor
public protocol DuelModel: AnyObject, Observable {
    /// The duel is on (casts count); false during the countdown.
    var isLive: Bool { get }
    /// The countdown's end while counting down; nil otherwise.
    var countdownUntil: Date? { get }
    /// The countdown's second line, "{n}" for the whole seconds left ("Starting in {n}"); nil: the Arena's own
    /// ("Lava Bridge — 3", one line).
    var countdownLine: String? { get }
    var me: ArenaHeroSnapshot? { get }
    /// The opponent the hand is aimed at (a real 1v1's only one).
    var opponent: ArenaOpponent? { get }
    /// More opponents and the teammates (only the look-only 2v2 mock; a 2v2 tournament match uses `teams`).
    var otherOpponents: [ArenaOpponent] { get }
    var teammates: [ArenaTeammate] { get }
    var lastHitTaken: CastFeedback? { get }
    var lastResult: CastFeedback? { get }
    /// The match clock on screen.
    var secondsLeft: Int { get }
    var stage: ArenaStage { get }
    var catalogCards: RaidCatalog? { get }
    /// The card the opponent is dragging at me, while fresh (INCOMING!).
    var incomingWarning: RaidCard? { get }
    /// My hero's name in my party card.
    var playerName: String? { get }
    /// Phase 5: a watched match (read-only: no hand, no drag, tap or aim; the hand's row says who is watched).
    var spectating: Bool { get }
    /// Phase 5, while spectating: the Message card's line (the newest neutral hit, "{name} wins!" or the replay line).
    var watchLine: String? { get }
    /// Phase 5, while spectating: `watchLine` is the winner line ("{name} wins!"); VoiceOver announces only that one.
    var watchWinner: Bool { get }
    /// Task 6: while spectating a winner, the match and its result (`TourneyWatchFeed.winnerKey`); VoiceOver announces the
    /// winner line once per key, not again when its names fill in.
    var watchWinnerKey: String? { get }
    /// Phase 5, while spectating: side A's hero for the party card; nil: the phone's own hero (as before).
    var partyLook: (name: String, portraitID: Int, classID: String)? { get }
    func cast(_ card: RaidCard)
    /// While a card is dragged at the opponent; progress 0…1 (how far up).
    func aim(card: UInt32, progress: Double)
    func endAim()
    /// Phase 7 (Task 6): a 2v2 tournament match, fighting or watching: the four heroes, the team names and every aim. Nil
    /// in 1v1 (the Arena and a 1v1 match), which keep their screen exactly as before.
    var teams: DuelTeams? { get }
    /// Phase 7: `card` may be dropped on the hero in `slot` (the core's `canTarget`, Decision 9).
    func canTarget(card: UInt32, slot: Int) -> Bool
    /// Phase 7: a card dropped on (or cast from the screen reader on) the hero in `slot`; a slot `canTarget` refuses shows
    /// the existing "not now".
    func cast(_ card: RaidCard, at slot: Int)
    /// Phase 7: a card dragged over the hero in `slot` (nil: over no hero, where a tap would send it); progress 0…1.
    func aim(card: UInt32, at slot: Int?, progress: Double)
    /// Task 6b round 2: my power now for the gauge, refilled between the source's updates (a host-run match: the last State
    /// plus the refill since); nil shows `me`'s. The Arena: always nil (its own hero updates the power ~15 times a second).
    /// Android twin: `DuelSource.powerMilliAt`.
    func powerMilliNow() -> Int?
    /// Task 8: the raw inputs of the duel's hit effects (`FxEngine.push(_:origin:)`), newest last, at most `DuelFxInput.max`,
    /// numbered by `seq`. The Arena: its own casts, the opponent's casts and the reports of hits, self cards and NO POWER (me
    /// 0, the opponent 1). A tournament match: the core's hits and partner cards, and NO POWER, by the wire's slots.
    /// Android twin: `ArenaUiState.fxInputs` / `DuelSource.fxHits`.
    var fxInputs: [DuelFxInput] { get }
    /// Task 8: the slots of my hero (side A's while watching) and of the opponent the hand aims at, for the effects'
    /// anchors in 1v1 (2v2 heroes carry their slots in `teams`). The Arena: 0 and 1. Android twin: `DuelUi.mySlot` /
    /// `opponentSlot`.
    var mySlot: Int { get }
    var opponentSlot: Int { get }
    /// Task 10: which match the effects belong to; the duel scene resets its effects (`FxEngine.reset()`) when it changes
    /// (a new Arena match, another tournament match, watching ↔ fighting). Nil: one match for the model's life.
    var fxMatchKey: String? { get }
}

public extension DuelModel {
    func powerMilliNow() -> Int? { nil }
    var mySlot: Int { ArenaFx.me }
    var opponentSlot: Int { ArenaFx.opponent }
    var fxMatchKey: String? { nil }
}

/// Phase 7: one hero of a 2v2 match as the duel screen draws it (name: the hero name, fallback the class's; never a slot).
public struct DuelHero: Equatable, Sendable {
    public let slot: Int
    public let name: String
    public let classID: String
    public let portraitID: Int
    public var hp: Int
    public var maxHp: Int
    /// Only my own hero's power is on the wire: true for me (the gauge reads `me`'s power; fix round 1, as Android: no power in
    /// here, so `teams` doesn't change with every State's power tick).
    public var hasPower: Bool
    public var weakness: RaidElement
    public var glowing: Bool
    public var knockedOut: Bool
    public var shielded: Bool
    public var reflecting: Bool
    public var poisoned: Bool
    public var marked: Bool
    /// A partner's Guard Ally is up for this hero.
    public var guarded: Bool
    /// This phone's hero (fighting only).
    public var isMe: Bool
    public var effects: String

    public init(slot: Int, name: String, classID: String, portraitID: Int, hp: Int, maxHp: Int, hasPower: Bool, weakness: RaidElement,
                glowing: Bool, knockedOut: Bool, shielded: Bool, reflecting: Bool, poisoned: Bool, marked: Bool, guarded: Bool, isMe: Bool, effects: String = "") {
        self.slot = slot; self.name = name; self.classID = classID; self.portraitID = portraitID; self.hp = hp; self.maxHp = maxHp
        self.hasPower = hasPower; self.weakness = weakness; self.glowing = glowing; self.knockedOut = knockedOut
        self.shielded = shielded; self.reflecting = reflecting; self.poisoned = poisoned; self.marked = marked; self.guarded = guarded
        self.isMe = isMe; self.effects = effects
    }
}

/// Phase 7: one hero's aim (`caster` dragging `card` at `target`, progress 0…1).
public struct DuelAim: Equatable, Sendable {
    public let caster: Int
    public let target: Int
    public let card: UInt32
    public let progress: Double
    public init(caster: Int, target: Int, card: UInt32, progress: Double) {
        self.caster = caster; self.target = target; self.card = card; self.progress = progress
    }
}

/// Phase 7: a 2v2 match on the duel screen (Decision 9). Fighting: `opponents` are the other team in slot order (top) and
/// `party` my partner then me. Watching: `opponents` are side B and `party` side A in slot order (no "me").
public struct DuelTeams: Equatable, Sendable {
    public var opponents: [DuelHero]
    public var party: [DuelHero]
    /// "Vex & Mara" (shared `TeamName.of`), for the captions over each pair.
    public var opponentTeam: String
    public var partyTeam: String
    public var aims: [DuelAim]
    /// "Cast {card} on {name}" (shared `TeamDuel.text.castOn`) and the guard's chip ("GUARDED").
    public var castOn: String
    public var guardedChip: String

    public init(opponents: [DuelHero], party: [DuelHero], opponentTeam: String, partyTeam: String, aims: [DuelAim], castOn: String,
                guardedChip: String) {
        self.opponents = opponents; self.party = party; self.opponentTeam = opponentTeam; self.partyTeam = partyTeam; self.aims = aims
        self.castOn = castOn; self.guardedChip = guardedChip
    }

    public var all: [DuelHero] { opponents + party }
    public func hero(_ slot: Int) -> DuelHero? { all.first { $0.slot == slot } }
}

extension ArenaClient: DuelModel {
    public var isLive: Bool { phase == .live }
    public var countdownUntil: Date? { if case .countdown(let until) = phase { until } else { nil } }
    public var countdownLine: String? { nil }
    public var spectating: Bool { false }
    public var watchLine: String? { nil }
    public var watchWinner: Bool { false }
    public var watchWinnerKey: String? { nil }
    public var partyLook: (name: String, portraitID: Int, classID: String)? { nil }
    // The Arena is 1v1 (the phone-to-phone 2v2 is out of scope, Decision 12): no teams, every card at the opponent.
    public var teams: DuelTeams? { nil }
    public func canTarget(card: UInt32, slot: Int) -> Bool { false }
    public func cast(_ card: RaidCard, at slot: Int) { cast(card) }
    public func aim(card: UInt32, at slot: Int?, progress: Double) { aim(card: card, progress: progress) }
}
