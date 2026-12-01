import Foundation
import Observation

/// What the duel screen (`ArenaDuelView`) reads and does: the phones' Arena (`ArenaClient`, no host) and a host-run
/// tournament match (`TourneyMatchClient`, phase 4) both drive the same screen through it, so it looks the same.
/// The members are exactly what `ArenaDuelView` read from `ArenaClient` before (phase-derived `isLive` and
/// `countdownUntil` in place of `phase`), plus `countdownLine`. Android twin: `DuelSource` (android/net, Task 7).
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
    /// More opponents and the teammates (only the look-only 2v2 mock today).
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
}
