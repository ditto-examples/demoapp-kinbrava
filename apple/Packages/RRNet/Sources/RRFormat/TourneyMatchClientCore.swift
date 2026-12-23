import Foundation
import Observation
import RRProto

/// Where a phone's tournament match stands, as its screen shows it (phase 4). Kotlin twin: android/core
/// `TourneyMatchStep` (`TourneyMatchClient.Step` in android/net; Task 7).
public enum TourneyMatchStep: Equatable, Sendable {
    /// Saying hello to the host, or told this phone has no seat yet (`TourneyWelcome { role: NONE }`).
    case connecting
    /// Seated and ready (sent automatically, Decision 3); the host starts the match.
    case ready
    case countdown(secondsLeft: Int)
    case live
    /// Phase 6: `forfeit` when a staff FORFEIT decided it (FINISHED `end: FORFEIT`, or the document's `how: "forfeit"`):
    /// the screen says "You win: {name} forfeited." / "This match went to {name} by forfeit." (Decision 7).
    case finished(won: Bool, forfeit: Bool = false)
    /// A tie: the match is called again and this phone stays ready (Decision 5; the host never re-sends CALLED).
    case replay
    /// Phase 5: welcomed as a spectator; `feed` is the match on screen (or the waiting line between matches).
    case watching
    /// Phase 5: the host's spectator places are taken (`TourneyWelcome { role: NONE, full: true }`); hello again every
    /// `watchRetryMs`.
    case watchFull
    /// Booth ping (Task 2): link mode, welcomed `LINKED`: the phone stays connected and quiet (the hub's 1 s Ping/Pong
    /// keeps the stream alive). The phone's screens show nothing new for it.
    case linked
    /// Booth ping: link mode, refused (`TourneyWelcome { role: NONE }`, full or not, asked or pushed): the shell closes
    /// the hub and links again once `linkDue` (`linkRetryMs`).
    case linkRefused
}

/// Phase 6: a match result as the phone shows it: the winning team (side; in 1v1 also the winner's slot, phase 7) and
/// whether a staff FORFEIT decided it. Kotlin twin: android/core `TourneyResult`.
public struct TourneyResult: Hashable, Sendable {
    public var winnerTeam: Int
    public var forfeit: Bool
    public init(winnerTeam: Int, forfeit: Bool = false) { self.winnerTeam = winnerTeam; self.forfeit = forfeit }
}

/// Phase 7 (Decision 9): where a card goes in a 2v2 match (the shared `TapAim`, through `TourneyTargets`): an attack at an
/// opponent; an `ally` card at the partner (`revive`: only a knocked-out one); a `self` card at me; an `allyOrSelf` card
/// (`meOrPartner`) at me when tapped and at the partner when dragged there. Kotlin twin: `TourneyCardAim` (= `TapAim`).
public enum TourneyCardAim: Equatable, Sendable { case opponent, partner, revive, me, meOrPartner }

/// Phase 7: the shared target rules the core needs in 2v2 (the player app adapts the shared `ArenaBot` with the 2v2
/// numbers): a card's `TapAim`, and `ArenaBot.target` over this phone's copy of the heroes (`targetForPhone`; nil unless all
/// four are known). Kotlin twin: android/core `TourneyTargets` (`SharedTourneyTargets`).
public protocol TourneyTargets: AnyObject {
    func cardAim(_ card: Int) -> TourneyCardAim?
    func botTarget(heroes: [Int: TourneyHeroSnapshot], slot: Int, card: Int) -> Int?
}

/// Phase 7: one hero's aim as the host's `TourneyState.aims` shows it: the card dragged (0: none), at which slot, 0–1000.
/// Kotlin twin: `TourneyHeroAim`.
public struct TourneyHeroAim: Equatable, Sendable {
    public var card: Int
    public var target: Int
    public var progress: Int
    public init(card: Int, target: Int, progress: Int) { self.card = card; self.target = target; self.progress = progress }
}

/// Phase 6 (Task 2 handoff, Decision 7): what the phone has shown of one match's result. `shown`: the result on screen
/// last; `superseded`: results the stream's FINISHED showed and a later FINISHED replaced (a natural end, then the staff
/// forfeit's FINISHED after its write landed). The document's result corrects the screen when it is neither: a booth
/// correction, or a forfeit whose FINISHED never came. A superseded result read from a document that lags is stale and
/// changes nothing. Kotlin twin: android/core `TourneyResultMemory`, the same rule.
public struct TourneyResultMemory: Equatable, Sendable {
    public var shown: TourneyResult?
    public var superseded: [TourneyResult]
    public init(shown: TourneyResult? = nil, superseded: [TourneyResult] = []) { self.shown = shown; self.superseded = superseded }

    /// The document's result `doc` is news: not what is shown, nor a result the stream has since replaced.
    public func corrects(_ doc: TourneyResult) -> Bool { doc != shown && !superseded.contains(doc) }

    /// Fix round 1: the document read `doc`. When it agrees with what is shown, the replica has caught up (a Ditto
    /// register doesn't go back), so no earlier result is stale any more: a later document naming one (the booth undoing
    /// a forfeit, CHANGE RESULT back to the first winner) is a real change and shows.
    public func afterDocument(_ doc: TourneyResult?) -> TourneyResultMemory {
        guard let doc, doc == shown, !superseded.isEmpty else { return self }
        return TourneyResultMemory(shown: shown)
    }

    /// A FINISHED showed `r`: the result shown before it, if another, is superseded.
    mutating func streamed(_ r: TourneyResult) {
        if let s = shown, s != r, !superseded.contains(s) { superseded.append(s) }
        shown = r
    }
}

/// Phase 6, Decision 7: the ladder's line about my last match changed by the booth (`PhoneLadder.correctionLine`, through
/// `TourneyPhoneRules.correctionLine`). The rule only sees a change in the look where it happens, so the line is kept
/// (`next`) through later looks that see none, until my next match is up or another tournament is shown: said once,
/// not again on every document change. Kotlin twin: android/core `TourneyCorrectionNotice`.
public struct TourneyCorrectionNotice: Equatable, Sendable {
    public var tournamentID: String
    public var line: String
    public init(tournamentID: String, line: String) { self.tournamentID = tournamentID; self.line = line }

    /// After one look: `line` the rule's line in this look (nil: no change seen), `tournamentID` the tournament shown,
    /// `up` my match in it is called or live.
    public static func next(_ current: TourneyCorrectionNotice?, line: String?, tournamentID: String?, up: Bool) -> TourneyCorrectionNotice? {
        guard let tournamentID else { return nil }
        if let line { return TourneyCorrectionNotice(tournamentID: tournamentID, line: line) }
        guard let current, current.tournamentID == tournamentID, !up else { return nil }
        return current
    }
}

/// Phase 7 Task 8 (M8): VoiceOver hears the correction line once per correction. The line is kept through later looks
/// (`TourneyCorrectionNotice`) and the ladder asks again each time it appears, so the client counts the corrections it
/// saw (`changed`, once per look whose rule gave a line) and the ladder takes the line to announce (`take`): the shown
/// line the first time after a new correction, nil after that (also when none showed for it). iOS only: Android's polite
/// live region speaks a line only when its text changes.
public struct TourneyCorrectionAnnouncer: Equatable, Sendable {
    /// The corrections seen so far (`TournamentClient.correctionSerial`: the ladder asks again when it changes).
    public private(set) var seen = 0
    private var said = 0
    public init() {}

    /// A look gave a correction line (a new correction, even with the same words as the last).
    public mutating func changed() { seen += 1 }

    /// The ladder shows `line` (nil: no correction shown): what to announce now, at most once per correction.
    public mutating func take(_ line: String?) -> String? {
        guard seen > said else { return nil }
        said = seen
        return line
    }
}

/// One line of feedback in the duel's Message card, as data (the shell names the card and the opponent). `seq` orders
/// it against the other feedback (`ArenaFeedback.newest`).
public struct TourneyClientFeedback: Equatable, Sendable {
    public enum Kind: Equatable, Sendable {
        /// The opponent's card hit me (or a poison tick, `poison`).
        case hitTaken
        /// My card hit the opponent.
        case myHit
        /// A card I cast on myself (shield, heal, …).
        case selfCast
        /// The host refused my cast: the room's answer, nil when the match was not live. Phase 7: also a tap with no
        /// target (`.noTarget`, nothing sent: Revive on a standing partner, every opponent down).
        case refused(TourneyCastStatus?)
        /// Phase 7: my partner's Guard Ally took a hit aimed at me (`caster` hit the guard `target`; `aimed` is me).
        case guarded
        /// Phase 7: a partner card I cast or that landed on me (`TourneyAssist`).
        case assist(TourneyWatchAssist)
    }
    public var seq: Int
    public var kind: Kind
    public var card: Int
    public var damage: Int
    public var weakness: Bool
    public var blocked: Bool
    public var reflected: Bool
    public var knockedOut: Bool
    public var poison: Bool
    /// Phase 7: the hit's or assist's slots (nil for a refusal), so the shell names every hero; `aimed` is set only when
    /// a Guard Ally took the hit (`TourneyHit.aimed_slot`: the hero the caster aimed at; `target` is then the guard).
    public var caster: Int?
    public var target: Int?
    public var aimed: Int?

    public init(seq: Int, kind: Kind, card: Int, damage: Int = 0, weakness: Bool = false, blocked: Bool = false,
                reflected: Bool = false, knockedOut: Bool = false, poison: Bool = false, caster: Int? = nil, target: Int? = nil,
                aimed: Int? = nil) {
        self.seq = seq; self.kind = kind; self.card = card; self.damage = damage; self.weakness = weakness
        self.blocked = blocked; self.reflected = reflected; self.knockedOut = knockedOut; self.poison = poison
        self.caster = caster; self.target = target; self.aimed = aimed
    }
}

/// The phone's side of a host-run PvP Tournament match (phase 4, 1v1), with no Ditto: RRNet's `TourneyMatchClient`
/// wires it to a `.player` StreamHub, the clock and AppLog. The host's side is `TourneyMatchCore`; the contract:
///
/// - `start` says `TourneyHello` on both topics (and `helloEnvelope` is the hub's hello for every new stream); a new
///   match id says it again (Review Focus 2). A `TourneyWelcome { role: FIGHTER }` for this match → `TourneyReady` at once
///   (no tap, Decision 3); every re-welcome (a new `rr_ctrl` session) says Ready again (the host ignores a repeat).
///   `role: NONE` (hello before the host's document says called) → no Ready, hello again every 2 s.
/// - `TourneyMatch` drives the step (CALLED ready, COUNTDOWN, LIVE, FINISHED won/lost by my slot, REPLAY). Time on the
///   wire is relative (`ms_left`, Decision 7): it is counted down on this phone's clock from when it arrived. CALLED
///   during a countdown or duel (a relaunched host) puts the phone back to ready; a NONE welcome then, to connecting.
/// - Only tournament messages for my match restart the 10 s host-silence clock (`isForMyMatch`).
/// - A cast is sent only while the last `TourneyMatch` phase is LIVE; its target is the other slot.
/// - "Me" is the seat whose `player_id` is my own player id bytes (bots carry UTF-8 `bot-…`), or the welcome's slot.
/// - A REPLAY outcome may carry no hp lists; nothing here reads them.
///
/// Phase 5, watching (plan Decisions 2, 5, 6, 7; the host's side is `TourneyMatchCore`'s spectator contract). One hub,
/// two modes: `watch` puts the client in watch mode (a `TourneyHello { watch: true }` on both topics, and as every new
/// stream's hello), `start` back in fighter mode (hello with `watch: false`; the host moves the peer to its seat).
/// - SPECTATOR welcome → `.watching` (its match id, or "" between matches: the feed waits). NONE + `full` → `.watchFull`,
///   hello again every `watchRetryMs`; NONE → `.connecting`, hello again every `helloRetryMs` (the feed goes, and a State
///   still in flight doesn't bring it back). A FIGHTER welcome is logged and ignored.
/// - `feed` follows every `TourneyMatch` (any match id: the host sends the next match's CALLED to its spectators),
///   `TourneyState` of the watched match (heroes, no hand or power) and `TourneyHit` (numbered, newest first), the shape
///   of the host's booth feed. FINISHED shows `finished(winnerTeam)` for `resultMs`, then `waiting`; REPLAY then `called`.
/// - A countdown or live match with no message from the host for `hostSilenceMs` → `.connecting`, hello at once and every
///   `helloRetryMs`; the welcome (or the host's next State or Match, the stream having stayed open) brings it back. While
///   no match is on, the host sends nothing, and nothing is dropped.
/// - Watching with no duel on and nothing from the host for `watchIdleHelloMs`: hello again, the screen kept (Task 8
///   fix round 1: a spectator the host dropped while the match was only called sat on an empty watch screen).
/// - Nothing is sent but hellos: `cast` and `aim` do nothing (`mySlot` stays nil).
///
/// Task 8 fix round 1, Bug 3: the `played` document can reach a fighter before the stream's FINISHED (or FINISHED never
/// comes, its streams down); `documentResult` then shows the document's result, so the winner sees "You won!" too.
///
/// Phase 7, 2v2 (plan Decisions 1, 2, 7, 9, 10). Four seats, slots 0–1 team 0 and 2–3 team 1 (`twoVTwo`: four seats, or a
/// welcome to slot 2 or 3 before they arrive). `myTeam`, `partnerSlot` and `opponents` come from the welcome and seats.
/// - A win is by team: FINISHED reads `winner_team` in 2v2 and `winner_slot` in 1v1 (`winnerTeam(_:twoVTwo:)`); the
///   document's result (`Match.winnerTeam`) and `TourneyResult` carry the team. "You won!" is my team's win.
/// - `cast(card:target:)`: `target` nil is a tap (`defaultTarget`, Decision 9): an attack at the last opponent I cast at,
///   else the shared bot rule's choice (`TourneyTargets.botTarget`, `ArenaBot.target`), never a knocked-out one; an `ally`
///   card at the partner (Revive only a knocked-out one); a self or allyOrSelf card at me. No target: nothing is sent and
///   the feedback is "not now" (`.refused(.noTarget)`). `canTarget` is the drop-target rule. In 1v1 every card goes at the
///   other slot, as before.
/// - Every hero's aim is kept (`aims`); `incomingCard` is an opponent's aim at me.
/// - `TourneyAssist` → `assistLines` (and my own feedback when I cast it or it landed on me); a hit a Guard Ally took
///   carries `aimed`. Spectators get both in `feed.hits`.
/// - `RR_AUTOPLAY=1`: `autoPickTeam` (the shared bot with the 2v2 numbers) casts at `TourneyTargets.botTarget`.
@Observable
public final class TourneyMatchClientCore {
    @ObservationIgnored private let send: (RREnvelope, _ live: Bool) -> Void
    @ObservationIgnored private let now: () -> Int64
    @ObservationIgnored private let log: (String) -> Void
    @ObservationIgnored private let protocolVersion: UInt32

    /// How long FINISHED / REPLAY stays on screen before the ladder (or, after a REPLAY, the ready line).
    public static let resultMs: Int64 = 4_000
    /// After a NONE welcome, hello again this often.
    public static let helloRetryMs: Int64 = 2_000
    /// `RR_AUTOPLAY=1`: one bot cast at most this often (the phones' Arena cadence, `MatchRun.BOT_CAST_MS`).
    public static let autoCastMs: Int64 = 1_500
    /// Aim updates go out at most this often while a card is dragged.
    public static let aimEveryMs: Int64 = 100
    /// Countdown or live with no message from the host this long: back to connecting (Task 7 fix round 2).
    public static let hostSilenceMs: Int64 = 10_000
    /// Phase 5: told watching is full, hello again this often (Decision 5).
    public static let watchRetryMs: Int64 = 15_000
    /// Task 8 fix round 1: watching with no duel on (a called match, between matches) and nothing from the host this
    /// long: say hello again (watch: true), keeping the screen. The host is quiet then, so the silence rule can't tell a
    /// spectator the host has dropped; the host answers a hello with its welcome and the match's phase.
    public static let watchIdleHelloMs: Int64 = 15_000
    /// Booth ping (Task 2): a refused link (NONE, full or not) says hello again this long after (the shell reopens the hub).
    public static let linkRetryMs: Int64 = 30_000

    public private(set) var step: TourneyMatchStep = .connecting
    public private(set) var tournamentID: String?
    public private(set) var matchID: String?
    /// My seat, from the welcome or the match's seats.
    public private(set) var mySlot: Int?
    public private(set) var seats: [RRTourneySeat] = []
    /// `TourneyMatch.stage_id` ("" until the first one).
    public private(set) var stageID = ""
    /// Every hero by slot, from the last `TourneyState`; my own carries my hand and power.
    public private(set) var heroes: [Int: TourneyHeroSnapshot] = [:]
    /// When the last `TourneyState` of my match arrived (`now`); nil before the first one of a duel. Task 6b round 2.
    public private(set) var stateAtMs: Int64?
    public private(set) var lastHitTaken: TourneyClientFeedback?
    public private(set) var lastResult: TourneyClientFeedback?
    /// The card the opponent is dragging at me now (0: none) and when the host last said so.
    public private(set) var incomingCard = 0
    public private(set) var incomingAtMs: Int64 = 0
    /// The countdown's end / the match's end on this phone's clock (`now`), from the last `ms_left`.
    public private(set) var countdownEndsAtMs: Int64?
    public private(set) var liveEndsAtMs: Int64?
    public private(set) var outcome: RRTourneyOutcome?
    /// Phase 6: the results shown for this match (the last FINISHED, or the document's).
    public private(set) var results = TourneyResultMemory()
    /// When FINISHED or REPLAY arrived.
    @ObservationIgnored private var resultAtMs: Int64?
    /// The result on screen came from the document (`documentResult`) and no FINISHED has matched it yet.
    @ObservationIgnored private var resultFromDocument = false
    /// FINISHED has been on screen `resultMs`: the shell stops and the ladder shows.
    public private(set) var resultDone = false
    /// Phase 5: in watch mode (`watch`), until `start` or `stop`.
    public private(set) var isWatching = false
    /// Phase 5: the watched match as the watch screen shows it (the host's booth feed's shape); nil until the host says
    /// which match (or while connecting / full).
    public private(set) var feed: TourneyWatchFeed?
    /// Booth ping (Task 2): in link mode (`link`), until `start`, `watch` or `stop`.
    public private(set) var isLinking = false
    /// Booth ping: when a refused link may say hello again (`linkDue`); nil unless `.linkRefused`.
    public private(set) var linkRetryAtMs: Int64?

    /// `RR_AUTOPLAY=1`: the card to cast now (my hero, the opponent's glowing weakness or nil), or nil to wait (1v1).
    @ObservationIgnored public var autoPick: ((TourneyHeroSnapshot, _ opponentGlow: String?) -> Int?)?
    /// Phase 7, `RR_AUTOPLAY=1` in 2v2: the card to cast now from every hero (by slot) and my slot (the shared `ArenaBot`'s
    /// room-view pick with the 2v2 numbers), or nil to wait. Cast at `targets.botTarget`.
    @ObservationIgnored public var autoPickTeam: ((_ heroes: [Int: TourneyHeroSnapshot], _ mySlot: Int) -> Int?)?
    /// Phase 7: the shared target rules for 2v2 taps and auto-play (nil: a 2v2 tap has no target).
    @ObservationIgnored public var targets: TourneyTargets?
    /// Phase 7: every hero's aim by slot, from the last `TourneyState`.
    public private(set) var aims: [Int: TourneyHeroAim] = [:]
    /// Phase 7: the match's partner cards (`TourneyAssist`), newest first, at most `TourneyWatchFeed.maxHits`.
    public private(set) var assistLines: [TourneyWatchHit] = []
    /// Every hit, poison tick and assist of the match (mine, my partner's, the opponents', and the ones I'm not part of),
    /// numbered with the same seq as `lastHitTaken` / `lastResult` (the watch mode's own seq while watching), newest last, at
    /// most `fxHitCap`. For the effects; cleared where `lastHitTaken` is. Kotlin twin: `fxHits`, `FX_HIT_CAP`.
    public private(set) var fxHits: [TourneyWatchHit] = []
    public static let fxHitCap = 32
    /// Phase 7: the team the welcome gave (2v2; 0 in 1v1).
    @ObservationIgnored private var welcomeTeam = 0
    /// Phase 7: the opponent my last cast went at (a tap's attack goes there while it stands).
    @ObservationIgnored private var lastOpponent: Int?
    /// The slot my running aim points at (`endAim` clears it there).
    @ObservationIgnored private var aimTarget: Int?

    @ObservationIgnored private var playerID = Data()
    @ObservationIgnored private var heroID = ""
    @ObservationIgnored private var codeHash = Data()
    @ObservationIgnored private var botMode = false
    @ObservationIgnored private var lastPhase: RRTourneyPhase = .unspecified
    @ObservationIgnored private var fighter = false
    @ObservationIgnored private var noneAtMs: Int64?
    /// `link(ctrlOpen:)` has seen the host's `rr_ctrl` open since the last welcome or drop.
    @ObservationIgnored private var ctrlSeenOpen = false
    @ObservationIgnored private var lastHelloMs: Int64 = 0
    /// When the host's last message arrived (`hostSilenceMs`).
    @ObservationIgnored private var lastHostMs: Int64 = 0
    @ObservationIgnored private var nextCastID: UInt64 = 1
    @ObservationIgnored private var pending: [UInt64: Int] = [:]
    @ObservationIgnored private var nextSeq = 1
    @ObservationIgnored private var lastAutoMs: Int64?
    @ObservationIgnored private var lastAimMs: Int64?
    /// Watch mode: the last welcome was SPECTATOR (a NONE since: the host's messages in flight are not shown).
    @ObservationIgnored private var spectatorWelcomed = false
    /// Watch mode: hello again this often while not watching (`helloRetryMs` after NONE or silence, `watchRetryMs` when full).
    @ObservationIgnored private var watchRetryEveryMs: Int64?
    @ObservationIgnored private var watchHitSeq = 0
    /// Watch mode: the match whose FINISHED / REPLAY was shown for `resultMs`; the same result again (a re-welcome before
    /// NEXT MATCH) is not shown twice, until that match is called, counts down or is live again (fix round 1; CALLED and
    /// LIVE since Task 6, so a restarted match shows its result again).
    @ObservationIgnored private var resultShownFor: String?
    /// Watch mode (phase 6): the FINISHED result shown for `resultShownFor`; another one (the staff forfeit's FINISHED after
    /// a natural end's) is shown again.
    @ObservationIgnored private var watchShownResult: TourneyResult?
    /// Watch mode (final fix wave, I2): another match's CALLED that came while a result was on screen; it applies when
    /// the result's `resultMs` ends (a COUNTDOWN or LIVE of a match drops it: play has started).
    @ObservationIgnored private var heldCall: RRTourneyMatch?

    public init(send: @escaping (RREnvelope, _ live: Bool) -> Void, now: @escaping () -> Int64, log: @escaping (String) -> Void,
                protocolVersion: UInt32) {
        self.send = send; self.now = now; self.log = log; self.protocolVersion = protocolVersion
        // Casts from a relaunched phone must not repeat ids the host still remembers for this player.
        nextCastID = UInt64(max(1, now())) << 8
    }

    // MARK: - Start and stop

    /// This phone's match is called or live (`ladder.up`). The same match again changes nothing; another match id (or
    /// tournament) starts over and says hello on both topics.
    /// From watch mode (my match was called while watching: Review Focus 1) it always starts over, keeping the hub,
    /// and says hello with `watch: false`.
    public func start(tournamentID: String, matchID: String, playerID: Data, heroID: String, codeHash: Data, botMode: Bool) {
        self.playerID = playerID; self.heroID = heroID; self.codeHash = codeHash; self.botMode = botMode
        guard isWatching || tournamentID != self.tournamentID || matchID != self.matchID else { return }
        if isWatching { say("my match \(matchID) is called while watching: fighter") }
        if isLinking { say("my match \(matchID) is called while linked: fighter") }
        isWatching = false
        isLinking = false
        self.tournamentID = tournamentID
        self.matchID = matchID
        resetMatch()
        say("start \(matchID) in \(tournamentID)")
        sayHello()
    }

    /// Phase 5, WATCH: watch `tournamentID`'s matches through its host (watch mode). Already watching that tournament:
    /// nothing is said again.
    public func watch(tournamentID: String, playerID: Data, heroID: String, codeHash: Data) {
        guard !(isWatching && tournamentID == self.tournamentID) else { return }
        self.playerID = playerID; self.heroID = heroID; self.codeHash = codeHash; self.botMode = false
        self.tournamentID = tournamentID
        matchID = nil
        resetMatch()
        isWatching = true
        isLinking = false
        say("watch \(tournamentID)")
        sayHello()
    }

    /// Booth ping (Task 2, plan Decision 3): link mode, the registered phone's quiet link to the host while its
    /// Tournament screen shows and no match or watch runs (`TourneyLinkGate`). Says `TourneyHello { watch: false }` on
    /// both topics (and as every new stream's hello). `LINKED` → `.linked`, and nothing more is sent (the hub's own
    /// Ping/Pong keeps the stream alive). Any NONE (full or not, answered or pushed while linked) → `.linkRefused`: the
    /// shell closes its hub and calls `link` again once `linkDue`. Already linking this tournament (and not refused):
    /// nothing is said again. Nothing is shown: the step's new cases never reach the phone's screens.
    public func link(tournamentID: String, playerID: Data, heroID: String, nowMs: Int64) {
        guard !(isLinking && tournamentID == self.tournamentID && step != .linkRefused) else { return }
        self.playerID = playerID; self.heroID = heroID; self.codeHash = Data(); self.botMode = false
        self.tournamentID = tournamentID
        matchID = nil
        isWatching = false
        resetMatch()
        isLinking = true
        say("link \(tournamentID)")
        lastHelloMs = nowMs
        let e = helloEnvelope
        send(e, false)
        send(e, true)
    }

    /// Booth ping: a refused link's `linkRetryMs` are up (the shell reopens its hub and calls `link`).
    public func linkDue(nowMs: Int64) -> Bool {
        guard isLinking, step == .linkRefused, let at = linkRetryAtMs else { return false }
        return nowMs >= at
    }

    /// Everything goes (the shell closes its hub).
    public func stop() {
        tournamentID = nil
        matchID = nil
        isWatching = false
        isLinking = false
        resetMatch()
    }

    private func resetMatch() {
        step = .connecting
        mySlot = nil
        seats = []
        stageID = ""
        heroes = [:]
        stateAtMs = nil
        aims = [:]
        assistLines = []
        fxHits = []
        welcomeTeam = 0
        lastOpponent = nil
        aimTarget = nil
        lastHitTaken = nil
        lastResult = nil
        incomingCard = 0
        countdownEndsAtMs = nil
        liveEndsAtMs = nil
        outcome = nil
        results = TourneyResultMemory()
        resultAtMs = nil
        resultFromDocument = false
        resultDone = false
        lastHostMs = now()
        lastPhase = .unspecified
        fighter = false
        noneAtMs = nil
        pending = [:]
        feed = nil
        spectatorWelcomed = false
        watchRetryEveryMs = nil
        watchHitSeq = 0
        resultShownFor = nil
        watchShownResult = nil
        heldCall = nil
        ctrlSeenOpen = false
        linkRetryAtMs = nil
    }

    /// The hello for a new stream on either topic (the hub's `helloProvider`).
    public var helloEnvelope: RREnvelope {
        var e = RREnvelope()
        e.tourneyHello.playerID = playerID
        e.tourneyHello.tournamentID = tournamentID ?? ""
        e.tourneyHello.protocolVersion = protocolVersion
        e.tourneyHello.codeHash = codeHash
        e.tourneyHello.heroID = heroID
        e.tourneyHello.botMode = botMode
        e.tourneyHello.watch = isWatching
        return e
    }

    private func sayHello() {
        lastHelloMs = now()
        let e = helloEnvelope
        send(e, false)
        send(e, true)
    }

    /// The host's `rr_ctrl` stream as the hub's peer list shows it (a snapshot refreshed every 250 ms, so it can lag
    /// the welcome). Only a link seen open that then closes counts: until a new welcome the screen says connecting (a
    /// live duel keeps its screen: the hero stands idle and the same slot comes back on reconnect, Review Focus 5). A
    /// "not open" read before the link was ever seen open (right after the welcome) changes nothing.
    public func link(ctrlOpen: Bool) {
        if ctrlOpen {
            ctrlSeenOpen = true
        } else if ctrlSeenOpen {
            ctrlSeenOpen = false
            if step == .ready || step == .watching || step == .linked { step = .connecting }
        }
    }

    // MARK: - Messages

    public func receive(_ envelope: RREnvelope, live: Bool) {
        if isLinking {
            // Link mode: only the welcome counts; the host sends a linked phone nothing else.
            if case .tourneyWelcome(let w) = envelope.body { lastHostMs = now(); linkWelcomed(w) }
            return
        }
        if isWatching {
            if Self.isForWatch(envelope, matchID: matchID) { lastHostMs = now() }
            switch envelope.body {
            case .tourneyWelcome(let w): watchWelcomed(w)
            case .tourneyMatch(let m): watchMatched(m)
            case .tourneyState(let s): watchStated(s)
            case .tourneyHit(let h): watchHit(h)
            case .tourneyAssist(let a): watchAssist(a)
            default: break
            }
            return
        }
        if Self.isForMyMatch(envelope, matchID: matchID) { lastHostMs = now() }
        switch envelope.body {
        case .tourneyWelcome(let w): welcomed(w)
        case .tourneyMatch(let m): matched(m)
        case .tourneyState(let s): stated(s)
        case .tourneyHit(let h): hit(h)
        case .tourneyCastResult(let r): castResult(r)
        case .tourneyAssist(let a): assisted(a)
        default: break
        }
    }

    /// Only the host's tournament messages for my match restart the silence clock (`hostSilenceMs`), never the Raid's
    /// `rr_ctrl` broadcasts (PhaseChange, RoomResults, SetTransports) that reach every peer of the table's hub (final fix
    /// wave, review #4). A welcome, hit or cast result carries no match id but goes only to this phone.
    static func isForMyMatch(_ envelope: RREnvelope, matchID: String?) -> Bool {
        switch envelope.body {
        case .tourneyWelcome, .tourneyHit, .tourneyCastResult, .tourneyAssist: true
        case .tourneyMatch(let m): m.matchID == matchID
        case .tourneyState(let s): s.matchID == matchID
        default: false
        }
    }

    private func welcomed(_ w: RRTourneyWelcome) {
        guard matchID != nil else { return }
        guard w.role == .fighter, w.matchID == matchID else {
            if noneAtMs == nil { say("welcome: no seat yet in \(matchID ?? "?"); hello again in 2 s") }
            noneAtMs = now()
            fighter = false
            // Final fix wave (review #1): the host doesn't know this match now (it relaunched and hasn't adopted the
            // tournament yet): a duel on screen goes to connecting at once, so the 2 s hello retry starts now.
            if inDuel {
                say("welcome: no seat during the duel in \(matchID ?? "?"): connecting")
                leaveDuel()
                step = .connecting
            }
            return
        }
        noneAtMs = nil
        fighter = true
        ctrlSeenOpen = false // a new session: its link is judged afresh
        mySlot = Int(w.slot)
        welcomeTeam = Int(w.team)
        sendReady()
        if step == .connecting { step = .ready }
        say("welcome: fighter in slot \(w.slot)")
    }

    /// A countdown or live duel is on screen.
    private var inDuel: Bool { if case .countdown = step { return true }; return step == .live }

    /// The duel's screen state goes (its clock, heroes, aim and unanswered casts).
    private func leaveDuel() {
        countdownEndsAtMs = nil
        liveEndsAtMs = nil
        heroes = [:]
        stateAtMs = nil
        aims = [:]
        incomingCard = 0
        pending = [:]
    }

    private func sendReady() {
        var e = RREnvelope()
        e.tourneyReady.matchID = matchID ?? ""
        send(e, false)
    }

    private func matched(_ m: RRTourneyMatch) {
        guard let id = matchID, m.matchID == id else { return }
        seats = m.seats
        if let mine = m.seats.first(where: { $0.playerID == playerID }) { mySlot = Int(mine.slot) }
        if !m.stageID.isEmpty { stageID = m.stageID }
        let at = now()
        lastPhase = m.phase
        switch m.phase {
        case .called:
            // The host sends CALLED only while no match is on (`TourneyMatchCore`: a hello or a Ready while idle), so
            // CALLED during a countdown or duel means the host relaunched and reset the match to `called` (final fix
            // wave, review #1), or staff pressed RESTART MATCH (phase 6, Decision 5: the seats stay ready on the host):
            // back to ready (YOU'RE UP) with no tap. FINISHED is left to the gate (`shownAfter`).
            if fighter, inDuel {
                say("called again during the duel in \(id) (RESTART MATCH, or the host relaunched): ready")
                leaveDuel()
                step = .ready
            } else if fighter, step == .connecting || step == .replay {
                step = .ready
            }
        case .countdown:
            if case .countdown = step {} else {
                // A fresh duel (also after a REPLAY): the last one's screen state goes.
                heroes = [:]; stateAtMs = nil; lastHitTaken = nil; lastResult = nil; incomingCard = 0; outcome = nil
                resultAtMs = nil; liveEndsAtMs = nil; pending = [:]; aims = [:]; assistLines = []; fxHits = []; lastOpponent = nil
                resultFromDocument = false
            }
            countdownEndsAtMs = at + Int64(m.msLeft)
            step = .countdown(secondsLeft: Self.secondsUp(Int64(m.msLeft)))
        case .live:
            liveEndsAtMs = at + Int64(m.msLeft)
            countdownEndsAtMs = nil
            if step != .live { say("live \(id)") }
            step = .live
        case .finished:
            // No outcome (never sent by the host today): "no result" — neither won nor lost is claimed, nothing is shown,
            // and the ladder comes back (the shell stops on `resultDone`). Kotlin twin: the same.
            guard m.hasOutcome else {
                if !resultDone { say("finished \(id): no result (no outcome)") }
                outcome = nil
                resultAtMs = nil
                resultDone = true
                return
            }
            outcome = m.outcome
            // Phase 6 (Task 2 handoff): a second FINISHED (the staff forfeit's, after its write landed) replaces the first
            // even once that one has left the screen; the same result again keeps what is on screen.
            let r = TourneyResult(winnerTeam: Self.winnerTeam(m.outcome, twoVTwo: twoVTwo), forfeit: m.outcome.end == .forfeit)
            let before = results.shown
            if before == r, resultDone { return }
            results.streamed(r)
            // Final review: the same result again (FINISHED after the document's result, or a repeat) keeps the result's
            // clock, so it leaves the screen `resultMs` after it first showed (guide 03: "A late FINISHED changes nothing
            // on screen").
            if before != r || resultAtMs == nil { resultAtMs = at }
            resultDone = false
            let won = myTeam.map { $0 == r.winnerTeam } ?? false
            if before == nil {
                say("finished \(id): \(Self.words(won: won, forfeit: r.forfeit))")
            } else if before != r {
                say("finished \(id) corrected by a later FINISHED: \(Self.words(won: won, forfeit: r.forfeit))")
            } else if resultFromDocument {
                say("finished \(id): FINISHED arrived after the document")
            }
            resultFromDocument = false
            step = .finished(won: won, forfeit: r.forfeit)
        case .replay:
            outcome = m.outcome
            resultAtMs = at
            if step != .replay { say("replay \(id)") }
            step = .replay
            // Still ready: the host keeps it; saying so again is harmless.
            if fighter { sendReady() }
        default:
            break
        }
    }

    private func stated(_ s: RRTourneyState) {
        guard let id = matchID, s.matchID == id else { return }
        let at = now()
        // After a host-silence fallback on a stream that stayed open, the host's states resume but it sends TourneyMatch
        // LIVE only at the start or on a re-hello: my match's state brings the duel back (the silence clock restarted in
        // `receive`).
        if step == .connecting, fighter, lastPhase == .live {
            say("the host is back in \(id): live")
            step = .live
        }
        if lastPhase == .live { liveEndsAtMs = at + Int64(s.msLeft) }
        var next: [Int: TourneyHeroSnapshot] = [:]
        for h in s.heroes {
            let slot = Int(h.slot)
            let mine = slot == mySlot
            next[slot] = TourneyHeroSnapshot(hp: Int(h.hp), maxHp: Int(h.maxHp), powerMilli: mine ? Int(s.powerMilli) : 0,
                                             hand: mine ? s.hand.map { Int($0) } : [], weakness: h.weakness, glowing: h.glowing,
                                             knockedOut: h.knockedOut, shielded: h.shielded, reflecting: h.reflecting,
                                             poisoned: h.poisoned, marked: h.marked, guarded: h.guarded, effects: String(h.effects.prefix(96)))
            if mine { next[slot]?.blockedCards = s.blockedCards.map { Int($0) } }
        }
        heroes = next
        stateAtMs = at
        aims = Self.aims(s.aims)
        // 1v1: any aim not mine (as before); 2v2: an opponent's aim at me.
        let incoming = twoVTwo
            ? s.aims.first { a in mySlot != nil && teamOf(Int(a.slot)) != myTeam && Int(a.targetSlot) == mySlot }
            : s.aims.first { Int($0.slot) != mySlot }
        if let theirs = incoming {
            incomingCard = Int(theirs.cardID)
            incomingAtMs = at
        } else if incomingCard != 0 {
            incomingCard = 0
        }
    }

    private func hit(_ h: RRTourneyHit) {
        let caster = Int(h.casterSlot), target = Int(h.targetSlot)
        let aimed = h.hasAimedSlot ? Int(h.aimedSlot) : nil
        let fxSeq = takeSeq()
        appendFx(TourneyWatchHit(seq: fxSeq, caster: caster, target: target, card: Int(h.cardID), damage: Int(h.damage),
                                 weakness: h.weakness, blocked: h.blocked, reflected: h.reflected, knockedOut: h.knockedOut,
                                 poison: h.poison, selfCast: !h.poison && caster == target, aimed: aimed))
        guard let me = mySlot else { return }
        let kind: TourneyClientFeedback.Kind
        if h.poison {
            guard target == me else { return }
            kind = .hitTaken
        } else if caster == me && target == me {
            kind = .selfCast
        } else if target == me {
            kind = .hitTaken
        } else if caster == me {
            kind = .myHit
        } else if aimed == me {
            kind = .guarded // phase 7: my partner's Guard Ally took it for me
        } else {
            return
        }
        let f = TourneyClientFeedback(seq: fxSeq, kind: kind, card: Int(h.cardID), damage: Int(h.damage), weakness: h.weakness,
                                      blocked: h.blocked, reflected: h.reflected, knockedOut: h.knockedOut, poison: h.poison,
                                      caster: caster, target: target, aimed: aimed)
        if kind == .hitTaken { lastHitTaken = f } else { lastResult = f }
    }

    /// Phase 7: a partner card in my match. Every one is a line (`assistLines`); mine, or one onto me, is my feedback too.
    private func assisted(_ a: RRTourneyAssist) {
        let w = Self.assist(a)
        let seq = takeSeq()
        appendFx(TourneyWatchHit(seq: seq, assist: w))
        guard mySlot != nil else { return }
        assistLines.insert(TourneyWatchHit(seq: seq, assist: w), at: 0)
        if assistLines.count > TourneyWatchFeed.maxHits { assistLines.removeLast(assistLines.count - TourneyWatchFeed.maxHits) }
        guard w.caster == mySlot || w.target == mySlot else { return }
        lastResult = TourneyClientFeedback(seq: seq, kind: .assist(w), card: w.card, caster: w.caster, target: w.target)
    }

    static func assist(_ a: RRTourneyAssist) -> TourneyWatchAssist {
        TourneyWatchAssist(caster: Int(a.casterSlot), target: Int(a.targetSlot), card: Int(a.cardID), healed: Int(a.healed),
                           power: Int(a.power), revived: a.revived, shielded: a.shielded, guarded: a.guarded)
    }

    static func aims(_ lines: [RRTourneyAimLine]) -> [Int: TourneyHeroAim] {
        var out: [Int: TourneyHeroAim] = [:]
        for a in lines where out[Int(a.slot)] == nil {
            out[Int(a.slot)] = TourneyHeroAim(card: Int(a.cardID), target: Int(a.targetSlot), progress: Int(a.progress))
        }
        return out
    }

    /// Phase 7: the winning team of an outcome: `winner_team` in 2v2, `winner_slot` in 1v1 (where team = side = slot).
    /// Kotlin twin: the same.
    public static func winnerTeam(_ o: RRTourneyOutcome, twoVTwo: Bool) -> Int { Int(twoVTwo ? o.winnerTeam : o.winnerSlot) }

    private func castResult(_ r: RRTourneyCastResult) {
        let card = pending.removeValue(forKey: r.castID) ?? 0
        let status: TourneyCastStatus?
        switch r.status {
        case .tourneyCastOk, .tourneyCastUnspecified: return
        case .tourneyCastNoPower: status = .noPower
        case .tourneyCastInvalid: status = .invalid
        case .tourneyCastNoTarget: status = .noTarget
        case .tourneyCastKnockedDown: status = .knockedDown
        case .tourneyCastNotLive: status = nil
        default: return
        }
        lastResult = TourneyClientFeedback(seq: takeSeq(), kind: .refused(status), card: card)
    }

    private func appendFx(_ h: TourneyWatchHit) {
        fxHits.append(h)
        if fxHits.count > Self.fxHitCap { fxHits.removeFirst(fxHits.count - Self.fxHitCap) }
    }

    private func takeSeq() -> Int { defer { nextSeq += 1 }; return nextSeq }

    /// Task 8 Bug 3: the tournament document says my running match `matchID` was played and `winnerTeam` won (`forfeit`:
    /// `how: "forfeit"`, phase 6), and no result is on screen yet (FINISHED is still in flight, or never comes): the result
    /// shows from the document, for `resultMs` like FINISHED's, then the ladder. A late FINISHED then keeps the same
    /// result on screen.
    /// Phase 6 (Decision 7): it is called on every document change, so a document whose result differs from the one
    /// shown (a booth correction, or a forfeit whose FINISHED never came) shows again and is logged, even once the first
    /// result has left the screen (`resultDone`), unless a later FINISHED already replaced that result (a lagging
    /// document, `TourneyResultMemory.corrects`). Nothing changes for another match, with no seat (never welcomed), or
    /// while watching.
    /// Phase 7: the team (`Match.winnerTeam`; in 1v1 the winner's slot), compared with `myTeam`.
    public func documentResult(matchID: String, winnerTeam: Int, forfeit: Bool = false) {
        guard !isWatching, matchID == self.matchID, let me = myTeam else { return }
        let r = TourneyResult(winnerTeam: winnerTeam, forfeit: forfeit)
        results = results.afterDocument(r)
        guard results.corrects(r) else { return }
        let won = me == winnerTeam
        say(results.shown == nil
            ? "finished \(matchID) from the document (before FINISHED): \(Self.words(won: won, forfeit: forfeit))"
            : "finished \(matchID) corrected from the document: \(Self.words(won: won, forfeit: forfeit))")
        show(r, won: won)
        resultFromDocument = true
    }

    /// Phase 6: the result of my last match changed in the document after this client had stopped (`TourneyMatchGate
    /// .correction`): the shell shows it again for `resultMs`, with no hub (nothing is sent), then the ladder.
    /// It never says hello or sends anything: the match is over, and the shell opens no hub for it.
    /// Phase 7: `myTeam` is my team in that match (nil: `mySlot`, the 1v1 side).
    public func showCorrected(tournamentID: String, matchID: String, mySlot: Int, myTeam: Int? = nil, results memory: TourneyResultMemory,
                              result r: TourneyResult) {
        isWatching = false
        self.tournamentID = tournamentID
        self.matchID = matchID
        resetMatch()
        self.mySlot = mySlot
        results = memory
        let won = (myTeam ?? mySlot) == r.winnerTeam
        say("finished \(matchID) corrected from the document after its result was shown: \(Self.words(won: won, forfeit: r.forfeit))")
        show(r, won: won)
    }

    private func show(_ r: TourneyResult, won: Bool) {
        results.shown = r
        leaveDuel()
        lastPhase = .finished
        resultAtMs = now()
        resultDone = false
        step = .finished(won: won, forfeit: r.forfeit)
    }

    private static func words(won: Bool, forfeit: Bool) -> String { (won ? "won" : "lost") + (forfeit ? " (forfeit)" : "") }

    // MARK: - Casting and aiming

    /// The other seat (1v1). Phase 7, 2v2: the first opponent (`opponents`).
    public var opponentSlot: Int? {
        guard let me = mySlot else { return nil }
        if twoVTwo { return opponents.first }
        return seats.map { Int($0.slot) }.first { $0 != me } ?? (me == 0 ? 1 : 0)
    }

    public var me: TourneyHeroSnapshot? { mySlot.flatMap { heroes[$0] } }

    /// Task 6b round 2: my power now, for the gauge between the host's States: the last State's power plus the refill since
    /// it arrived (`DuelPower`, the room's `refillPerSecond` and `maxPower`), while I fight a live duel. Nil otherwise
    /// (watching, the countdown, the result, before the first State): the gauge then shows the State's number. The host's
    /// next State corrects it; casts and affordability still go by the State's power. Kotlin twin: `myPowerMilliAt`.
    public func myPowerMilli(at nowMs: Int64, refillPerSecond: Int, maxPower: Int) -> Int? {
        guard fighter, step == .live, let mine = me, let at = stateAtMs else { return nil }
        return DuelPower.milli(stateMilli: mine.powerMilli, stateAtMs: at, nowMs: nowMs, refillPerSecond: refillPerSecond,
                               maxPower: maxPower)
    }
    public var opponent: TourneyHeroSnapshot? { opponentSlot.flatMap { heroes[$0] } }

    // MARK: - Teams (phase 7)

    /// A four-hero match: four seats, or (before they arrive) a welcome to slot 2 or 3.
    public var twoVTwo: Bool { seats.count == 4 || (mySlot ?? 0) >= 2 }

    /// A slot's team (Decision 1): the seat's `team` in 2v2 (slot / 2 before the seats arrive; my own from the welcome), the
    /// slot itself in 1v1 (team = side = slot).
    public func teamOf(_ slot: Int) -> Int {
        guard twoVTwo else { return slot }
        if let seat = seats.first(where: { Int($0.slot) == slot }) { return Int(seat.team) }
        return slot == mySlot ? welcomeTeam : slot / 2
    }

    /// My team (nil while I have no seat, and while watching).
    public var myTeam: Int? { mySlot.map(teamOf) }

    /// My partner's slot in 2v2 (the other slot of my team), nil in 1v1.
    public var partnerSlot: Int? {
        guard twoVTwo, let me = mySlot, let team = myTeam else { return nil }
        return allSlots.first { $0 != me && teamOf($0) == team }
    }

    /// The other team's slots in slot order (standing or not); in 1v1 the other slot. Empty while watching.
    public var opponents: [Int] {
        guard let me = mySlot else { return [] }
        guard twoVTwo else { return opponentSlot.map { [$0] } ?? [] }
        let team = teamOf(me)
        return allSlots.filter { teamOf($0) != team }
    }

    private var allSlots: [Int] { seats.count == 4 ? seats.map { Int($0.slot) }.sorted() : [0, 1, 2, 3] }

    /// A hero's last state says knocked out (unknown: standing).
    private func down(_ slot: Int) -> Bool { heroes[slot]?.knockedOut == true }

    /// Decision 9: where a tap sends `card` (see the class comment). 1v1: the other slot, for every card (as before).
    public func defaultTarget(card: Int) -> Int? {
        guard let me = mySlot else { return nil }
        guard twoVTwo else { return opponentSlot }
        switch targets?.cardAim(card) {
        case .opponent?:
            let standing = opponents.filter { !down($0) }
            if let last = lastOpponent, standing.contains(last) { return last }
            if let pick = targets?.botTarget(heroes: heroes, slot: me, card: card), standing.contains(pick) { return pick }
            return standing.first
        case .partner?:
            guard let p = partnerSlot, !down(p) else { return nil }
            return p
        case .revive?:
            guard let p = partnerSlot, down(p) else { return nil }
            return p
        case .me?, .meOrPartner?:
            return me
        case nil:
            return nil
        }
    }

    /// Decision 9's drop targets: an attack onto a standing opponent; an `ally` card onto a standing partner (Revive only a
    /// knocked-out one); a self card onto me; an allyOrSelf card onto me or a standing partner. 1v1: the other slot only.
    public func canTarget(card: Int, slot: Int) -> Bool {
        guard let me = mySlot else { return false }
        guard twoVTwo else { return slot == opponentSlot }
        let partner = partnerSlot
        switch targets?.cardAim(card) {
        case .opponent?: return opponents.contains(slot) && !down(slot)
        case .partner?: return slot == partner && !down(slot)
        case .revive?: return slot == partner && down(slot)
        case .me?: return slot == me
        case .meOrPartner?: return slot == me || (slot == partner && !down(slot))
        case nil: return false
        }
    }

    /// Sends the cast at `target` (nil: a tap, `defaultTarget`); false (nothing sent) unless the last `TourneyMatch` said
    /// LIVE, or with no target (then the feedback says "not now"). Task 6: in 2v2 a `target` that `canTarget` refuses (a
    /// drop on the wrong hero) is refused the same way, nothing sent (Review Focus 1); 1v1 is unchanged.
    @discardableResult
    public func cast(card: Int, target: Int? = nil) -> Bool {
        guard !isWatching, lastPhase == .live, step == .live, mySlot != nil, card > 0 else { return false }
        // A tap (nil) aims where `defaultTarget` says; a drop is refused outright when `canTarget` says no (2v2), never
        // replaced by the default.
        let chosen: Int?
        if let dropped = target {
            chosen = !twoVTwo || canTarget(card: card, slot: dropped) ? dropped : nil
        } else {
            chosen = defaultTarget(card: card)
        }
        guard let target = chosen else {
            lastResult = TourneyClientFeedback(seq: takeSeq(), kind: .refused(.noTarget), card: card)
            return false
        }
        if twoVTwo, opponents.contains(target) { lastOpponent = target }
        let id = nextCastID
        nextCastID &+= 1
        var e = RREnvelope()
        e.tourneyCast.castID = id
        e.tourneyCast.cardID = UInt32(card)
        e.tourneyCast.targetSlot = UInt32(target)
        pending[id] = card
        if pending.count > 64, let oldest = pending.keys.min() { pending[oldest] = nil }
        send(e, false)
        return true
    }

    /// A card dragged at `target` (nil: where a tap would send it); `progress` 0…1. At most every `aimEveryMs`, live only.
    public func aim(card: Int, target: Int? = nil, progress: Double) {
        guard !isWatching, step == .live, let target = target ?? defaultTarget(card: card) else { return }
        let at = now()
        if let last = lastAimMs, at - last < Self.aimEveryMs { return }
        lastAimMs = at
        aimTarget = target
        sendAim(card: card, target: target, progress: progress)
    }

    public func endAim() {
        guard !isWatching, step == .live, let target = aimTarget ?? opponentSlot else { return }
        lastAimMs = nil
        aimTarget = nil
        sendAim(card: 0, target: target, progress: 0)
    }

    private func sendAim(card: Int, target: Int, progress: Double) {
        var e = RREnvelope()
        e.tourneyAim.cardID = UInt32(max(0, card))
        e.tourneyAim.targetSlot = UInt32(target)
        e.tourneyAim.progress = UInt32(min(max(progress, 0), 1) * 1000)
        send(e, true)
    }

    // MARK: - The clock

    /// The match clock on screen: whole seconds left, from the last `ms_left`.
    public var secondsLeft: Int {
        guard let end = liveEndsAtMs else { return 0 }
        return Int(max(0, end - now()) / 1000)
    }

    /// About 10 times a second: the countdown's seconds, the result's time on screen, hello again after NONE, auto-play.
    public func tick() {
        let at = now()
        if isLinking { return } // quiet: a refused link is retried by the shell (`linkDue`)
        if isWatching { watchTick(at); return }
        if case .countdown(let s) = step, let end = countdownEndsAtMs {
            let left = Self.secondsUp(max(0, end - at))
            if left != s, left > 0 { step = .countdown(secondsLeft: left) }
        }
        // The host vanished mid-duel (nothing for `hostSilenceMs`: a live duel gets TourneyState at 10 Hz, a countdown a
        // TourneyMatch every second): back to connecting, so the screen isn't held on a dead duel (back works again)
        // while the hub keeps retrying; the host's next Welcome or Match restores the step as usual.
        if inDuel, at - lastHostMs >= Self.hostSilenceMs {
            say("no message from the host for \(Self.hostSilenceMs / 1000) s in \(matchID ?? "?"): connecting")
            step = .connecting
            countdownEndsAtMs = nil
        }
        if let since = resultAtMs, at - since >= Self.resultMs {
            switch step {
            case .finished: if !resultDone { resultDone = true }
            case .replay: step = fighter ? .ready : .connecting; resultAtMs = nil
            default: break
            }
        }
        if step == .connecting, noneAtMs != nil, at - lastHelloMs >= Self.helloRetryMs { sayHello() }
        if step == .live, twoVTwo, let pick = autoPickTeam, let slot = mySlot, lastAutoMs.map { at - $0 >= Self.autoCastMs } ?? true,
           let mine = me, !mine.knockedOut {
            // Phase 7: the shared bot's room-view pick, cast where its own rule aims.
            var eligible = heroes
            eligible[slot] = mine.forBot
            if let card = pick(eligible, slot),
               let target = targets?.botTarget(heroes: heroes, slot: slot, card: card) ?? defaultTarget(card: card) {
                lastAutoMs = at
                aim(card: card, target: target, progress: 1)
                cast(card: card, target: target)
                endAim()
            }
        } else if step == .live, !twoVTwo, let pick = autoPick, lastAutoMs.map { at - $0 >= Self.autoCastMs } ?? true, let mine = me,
                  !mine.knockedOut {
            let glow = opponent.flatMap { $0.glowing ? $0.weakness : nil }
            if let card = pick(mine.forBot, glow) {
                lastAutoMs = at
                aim(card: card, progress: 1)
                cast(card: card)
                endAim()
            }
        }
    }

    /// FINISHED or REPLAY is on screen.
    public var showingResult: Bool {
        switch step {
        case .finished: !resultDone
        case .replay: true
        default: false
        }
    }

    private static func secondsUp(_ ms: Int64) -> Int { Int((ms + 999) / 1000) }

    /// The claim-code hash a hello carries (fighting or watching): none under auto-play (bots get no code), else the
    /// phone's hash from hex (none while it is still being worked out). Kotlin twin: the same.
    public static func helloCodeHash(autoPlay: Bool, hex: String) -> Data {
        autoPlay ? Data() : (TourneyMatchCore.bytes(hex: hex) ?? Data())
    }

    // MARK: - Watching (phase 5)

    /// The host's tournament messages restart the silence clock in watch mode: any match's `TourneyMatch` (the next
    /// match's CALLED comes to spectators), the watched match's State, and the welcome and hits (sent to this phone only).
    static func isForWatch(_ envelope: RREnvelope, matchID: String?) -> Bool {
        switch envelope.body {
        case .tourneyWelcome, .tourneyHit, .tourneyMatch, .tourneyAssist: true
        case .tourneyState(let s): s.matchID == matchID
        default: false
        }
    }

    private func watchWelcomed(_ w: RRTourneyWelcome) {
        switch w.role {
        case .spectator:
            if step != .watching { say("welcome: watching \(w.matchID.isEmpty ? "(no match on)" : w.matchID)") }
            spectatorWelcomed = true
            watchRetryEveryMs = nil
            ctrlSeenOpen = false // a new session: its link is judged afresh
            step = .watching
            if w.matchID.isEmpty {
                // No match is on: the waiting line (a result on screen keeps its time).
                if !watchShowsResult { waitFeed("") }
            } else if w.matchID != feed?.matchID, !resultTimeLeft {
                // Its TourneyMatch follows and builds the feed (held while a result is on screen: `heldCall`).
                feed = nil
                aims = [:]
                matchID = w.matchID
            }
        case .none:
            if w.full {
                if step != .watchFull { say("welcome: watching is full; hello again in \(Self.watchRetryMs / 1000) s") }
                step = .watchFull
                watchRetryEveryMs = Self.watchRetryMs
            } else {
                if step != .connecting { say("welcome: may not watch now; hello again in \(Self.helloRetryMs / 1000) s") }
                step = .connecting
                watchRetryEveryMs = Self.helloRetryMs
            }
            spectatorWelcomed = false
            feed = nil
            aims = [:]
            countdownEndsAtMs = nil
            liveEndsAtMs = nil
            resultAtMs = nil
            heldCall = nil
        case .fighter:
            say("welcome: FIGHTER in \(w.matchID) while watching: ignored")
        default:
            break
        }
    }

    /// The host is back after a silence (its stream stayed open): watching again.
    private func watchResumed() {
        guard step == .connecting else { return }
        say("the host is back: watching")
        step = .watching
        watchRetryEveryMs = nil
    }

    private func watchMatched(_ m: RRTourneyMatch) {
        guard spectatorWelcomed else { return }
        watchResumed()
        let at = now()
        if m.matchID != feed?.matchID {
            // I2: NEXT MATCH while another match's result is on screen: the CALLED waits for the result's time; a
            // COUNTDOWN or LIVE doesn't (play has started).
            if m.phase == .called, resultTimeLeft {
                if heldCall?.matchID != m.matchID { say("\(m.matchID) is called: shown after the result") }
                heldCall = m
                return
            }
            // Another match's message is applied (a COUNTDOWN or LIVE, or a CALLED once the result's time is over,
            // even before the tick releases the hold): it replaces any held call, which would come back stale later.
            heldCall = nil
        }
        var f: TourneyWatchFeed
        if let current = feed, current.matchID == m.matchID {
            f = current
        } else {
            // Another match: the last one's heroes, hits and clocks go.
            if feed != nil { say("watching \(m.matchID)") }
            f = TourneyWatchFeed(matchID: m.matchID, phase: .called, msLeft: 0, heroes: [:], hits: [])
            aims = [:] // Task 6: no stale aim line on the new match's heroes
            fxHits = []
            countdownEndsAtMs = nil
            liveEndsAtMs = nil
            resultAtMs = nil
        }
        matchID = m.matchID
        seats = m.seats
        if !m.stageID.isEmpty { stageID = m.stageID }
        switch m.phase {
        case .called:
            if resultShownFor == m.matchID { resultShownFor = nil } // called again (a relaunched host): its next result shows
            f.phase = .called
            f.forfeit = false
            f.msLeft = 0
            countdownEndsAtMs = nil
            liveEndsAtMs = nil
            resultAtMs = nil
        case .countdown:
            if resultShownFor == m.matchID { resultShownFor = nil } // played again: its next result shows
            if f.phase != .countdown { f.heroes = [:]; f.hits = [] } // a fresh duel (also after a REPLAY)
            f.phase = .countdown
            f.forfeit = false
            f.msLeft = Int64(m.msLeft)
            countdownEndsAtMs = at + Int64(m.msLeft)
            liveEndsAtMs = nil
            resultAtMs = nil
        case .live:
            if resultShownFor == m.matchID { resultShownFor = nil } // played again (a resumed match): its next result shows
            f.phase = .live
            f.forfeit = false
            f.msLeft = Int64(m.msLeft)
            liveEndsAtMs = at + Int64(m.msLeft)
            countdownEndsAtMs = nil
        case .finished:
            let r = m.hasOutcome ? TourneyResult(winnerTeam: Self.winnerTeam(m.outcome, twoVTwo: twoVTwo), forfeit: m.outcome.end == .forfeit) : nil
            // Already shown, unless it is another result (phase 6: the staff forfeit's FINISHED after a natural end's).
            if resultShownFor == m.matchID {
                guard let r, r != watchShownResult else { return }
                say("\(m.matchID): the result changed: shown again")
                resultShownFor = nil
            }
            countdownEndsAtMs = nil
            liveEndsAtMs = nil
            guard let r else {
                // No result to show (never sent by the host today): the waiting line at once.
                resultAtMs = nil
                feed = Self.waiting(m.matchID)
                return
            }
            let phase = TourneyWatchPhase.finished(winnerTeam: r.winnerTeam)
            if f.phase != phase || f.forfeit != r.forfeit { resultAtMs = at }
            f.phase = phase
            f.forfeit = r.forfeit
            watchShownResult = r
            f.msLeft = 0
        case .replay:
            guard resultShownFor != m.matchID else { return } // already shown
            countdownEndsAtMs = nil
            liveEndsAtMs = nil
            if f.phase != .replay { resultAtMs = at }
            f.phase = .replay
            f.forfeit = false
            f.msLeft = 0
        default:
            return
        }
        feed = f
    }

    private func watchStated(_ s: RRTourneyState) {
        guard spectatorWelcomed, var f = feed, s.matchID == f.matchID else { return }
        watchResumed()
        var next: [Int: TourneyHeroSnapshot] = [:]
        for h in s.heroes {
            next[Int(h.slot)] = TourneyHeroSnapshot(hp: Int(h.hp), maxHp: Int(h.maxHp), powerMilli: 0, hand: [], weakness: h.weakness,
                                                    glowing: h.glowing, knockedOut: h.knockedOut, shielded: h.shielded,
                                                    reflecting: h.reflecting, poisoned: h.poisoned, marked: h.marked, guarded: h.guarded, effects: String(h.effects.prefix(96)))
        }
        f.heroes = next
        aims = Self.aims(s.aims)
        if f.phase == .live {
            f.msLeft = Int64(s.msLeft)
            liveEndsAtMs = now() + Int64(s.msLeft)
        }
        feed = f
    }

    private func watchHit(_ h: RRTourneyHit) {
        guard spectatorWelcomed, var f = feed else { return }
        watchHitSeq += 1
        let w = TourneyWatchHit(seq: watchHitSeq, caster: Int(h.casterSlot), target: Int(h.targetSlot), card: Int(h.cardID),
                                damage: Int(h.damage), weakness: h.weakness, blocked: h.blocked, reflected: h.reflected,
                                knockedOut: h.knockedOut, poison: h.poison,
                                selfCast: !h.poison && h.casterSlot == h.targetSlot,
                                aimed: h.hasAimedSlot ? Int(h.aimedSlot) : nil)
        appendFx(w)
        f.hits.insert(w, at: 0)
        if f.hits.count > TourneyWatchFeed.maxHits { f.hits.removeLast(f.hits.count - TourneyWatchFeed.maxHits) }
        feed = f
    }

    /// Phase 7: a partner card of the watched match, among its hits.
    private func watchAssist(_ a: RRTourneyAssist) {
        guard spectatorWelcomed, var f = feed else { return }
        watchHitSeq += 1
        let w = TourneyWatchHit(seq: watchHitSeq, assist: Self.assist(a))
        appendFx(w)
        f.hits.insert(w, at: 0)
        if f.hits.count > TourneyWatchFeed.maxHits { f.hits.removeLast(f.hits.count - TourneyWatchFeed.maxHits) }
        feed = f
    }

    /// How long since the host's last message for the watched (or my) match (`TourneyWatchGate`).
    public var hostQuietMs: Int64 { now() - lastHostMs }

    /// A FINISHED or REPLAY of the watched match is on screen.
    private var watchShowsResult: Bool {
        switch feed?.phase {
        case .finished, .replay: true
        default: false
        }
    }

    /// A FINISHED or REPLAY is on screen and its `resultMs` hasn't ended.
    private var resultTimeLeft: Bool {
        guard watchShowsResult, let since = resultAtMs else { return false }
        return now() - since < Self.resultMs
    }

    private static func waiting(_ matchID: String) -> TourneyWatchFeed {
        TourneyWatchFeed(matchID: matchID, phase: .waiting, msLeft: 0, heroes: [:], hits: [])
    }

    private func waitFeed(_ matchID: String) {
        countdownEndsAtMs = nil
        liveEndsAtMs = nil
        resultAtMs = nil
        aims = [:]
        feed = Self.waiting(matchID)
    }

    /// Watch mode's clock: the result's time on screen, the host's silence, and hello again while not watching.
    private func watchTick(_ at: Int64) {
        if let since = resultAtMs, at - since >= Self.resultMs, var f = feed {
            resultAtMs = nil
            switch f.phase {
            case .finished: resultShownFor = f.matchID; waitFeed(f.matchID)
            case .replay: resultShownFor = f.matchID; f.phase = .called; feed = f // the host keeps it called; START MATCH plays it again
            default: break
            }
            if let held = heldCall {
                heldCall = nil
                watchMatched(held)
            }
        }
        let duelOn = feed?.phase == .countdown || feed?.phase == .live
        if step == .watching, let f = feed, duelOn, at - lastHostMs >= Self.hostSilenceMs {
            say("no message from the host for \(Self.hostSilenceMs / 1000) s while watching \(f.matchID): connecting")
            step = .connecting
            watchRetryEveryMs = Self.helloRetryMs
            sayHello()
        } else if step == .watching, !duelOn, at - lastHostMs >= Self.watchIdleHelloMs, at - lastHelloMs >= Self.watchIdleHelloMs {
            // No duel on, so the host is quiet: a hello checks that it still lists this phone (it answers with the welcome).
            say("no message from the host for \(Self.watchIdleHelloMs / 1000) s while watching \(feed?.matchID ?? "") (no duel on): hello again")
            sayHello()
        }
        if step != .watching, let every = watchRetryEveryMs, at - lastHelloMs >= every { sayHello() }
    }

    // MARK: - Link mode (booth ping, Task 2)

    private func linkWelcomed(_ w: RRTourneyWelcome) {
        switch w.role {
        case .linked:
            if step != .linked { say("welcome: linked to \(tournamentID ?? "?")") }
            ctrlSeenOpen = false // a new session: its link is judged afresh
            linkRetryAtMs = nil
            step = .linked
        case .none:
            // Refused (the idle cap, the host on Bluetooth only, or not an entrant), also unasked while linked.
            guard step != .linkRefused else { return }
            linkRetryAtMs = now() + Self.linkRetryMs
            say("welcome: link refused\(w.full ? " (full)" : ""); hello again in \(Self.linkRetryMs / 1000) s")
            step = .linkRefused
        default:
            // FIGHTER or SPECTATOR (final review M2): the host still seats me, e.g. my last match's `played` write
            // hasn't landed. A refusal with a short retry, so the link comes back once the host lists me as linked.
            guard step != .linkRefused else { return }
            linkRetryAtMs = now() + Self.helloRetryMs
            say("welcome: role \(w.role.rawValue) while linking: hello again in \(Self.helloRetryMs / 1000) s")
            step = .linkRefused
        }
    }

    private func say(_ text: String) { log("tourney match (phone): \(text)") }
}

/// Whether the phone's match client starts, keeps or stops for this phone's called or live match (`TournamentClient`).
/// Pure, so the rules are tested: a result on screen keeps its ~4 s even when the document has moved on or my next match
/// is called (then the next one starts); a result already shown is not shown again while the document still names that
/// match (a slow or failing `played` write) — until the document calls it again after it was live (`shownAfter`);
/// leaving the tournament screen always stops.
public enum TourneyMatchGate {
    public struct Match: Equatable, Sendable {
        public var tournamentID: String
        public var matchID: String
        public init(tournamentID: String, matchID: String) { self.tournamentID = tournamentID; self.matchID = matchID }
    }

    public enum Action: Equatable, Sendable {
        /// Nothing to do.
        case none
        /// Start it (or tell the running client about it: the same match changes nothing).
        case start
        /// Leave the running client as it is (its result is on screen).
        case keep
        case stop
    }

    /// `target`: my running tournament's called or live match (nil: none, or the screen doesn't show); `running`: the
    /// match the client runs now; `shown`: the last match whose FINISHED result was shown to its end.
    public static func decide(screenActive: Bool, target: Match?, running: Match?, showingResult: Bool, shown: Match?) -> Action {
        guard screenActive else { return running == nil ? .none : .stop }
        guard let target else {
            guard running != nil else { return .none }
            return showingResult ? .keep : .stop
        }
        if let running, running != target, showingResult { return .keep }
        if running == nil, target == shown { return .none }
        return .start
    }

    /// The last match whose result was shown to its end; `sawLive`: the document has named it `live` since. Phase 6:
    /// `sawDone`: the document has named it `done` (since it ran here); `mySlot` and `results`: what was shown, so a later
    /// change in the document is seen (`correction`).
    /// Phase 7: `myTeam` my team in it (nil: `mySlot`, the 1v1 side), so a corrected 2v2 result is read by team.
    public struct Shown: Equatable, Sendable {
        public var match: Match
        public var sawLive: Bool
        public var sawDone: Bool
        public var mySlot: Int?
        public var results: TourneyResultMemory
        public var myTeam: Int?
        public init(match: Match, sawLive: Bool = false, sawDone: Bool = false, mySlot: Int? = nil,
                    results: TourneyResultMemory = TourneyResultMemory(), myTeam: Int? = nil) {
            self.match = match; self.sawLive = sawLive; self.sawDone = sawDone; self.mySlot = mySlot; self.results = results
            self.myTeam = myTeam
        }

        /// My team in the shown match (the 1v1 side is my slot).
        public var team: Int? { myTeam ?? mySlot }
    }

    /// `shown` after a look at the document (`target` my called or live match, `targetLive` whether it says `live`). The
    /// same match read `live` is remembered as seen live; read `called` after that, it was called again (a host relaunched
    /// after a failed `played` write sends a live match back to called), so the memory goes and the match starts again.
    /// Another match, none, or `called` without a `live` since (its live write was slow when the result showed) keeps it.
    /// Phase 6: `shownDone`, the document names the shown match `done` now. Once it has, the match named called or live
    /// again is being played again (PLAY AGAIN, or RESTART after it ended, then NEXT MATCH), so the memory goes.
    /// Kotlin twin: `TourneyMatchGate.shownAfter` (Task 7).
    public static func shownAfter(_ shown: Shown?, target: Match?, targetLive: Bool, shownDone: Bool = false) -> Shown? {
        guard var shown else { return nil }
        if shownDone {
            shown.sawDone = true
            return shown
        }
        guard target == shown.match else { return shown }
        if shown.sawDone { return nil }
        if targetLive {
            shown.sawLive = true
            return shown
        }
        return shown.sawLive ? nil : shown
    }

    /// Phase 6 (Decision 7, Task 2 handoff): the document's result `document` of the shown match (nil: not done) as the
    /// shown result's correction, or nil: no result was shown, the document agrees, or it is a result a later FINISHED
    /// already replaced (the document lags). The tournament client then shows it again (`showCorrected`).
    public static func correction(_ shown: Shown?, document: TourneyResult?) -> TourneyResult? {
        guard let shown, shown.mySlot != nil, shown.results.shown != nil, let document, shown.results.corrects(document) else { return nil }
        return document
    }
}

/// Booth ping (Task 2, plan Decision 3): whether a registered phone keeps its quiet tournament link to the host
/// (`TourneyMatchClientCore.link`). Kotlin twin: the same rule.
/// - `.start`: the Tournament screen shows, this phone is an entrant (an accepted entry of the open registration, or in
///   the frozen bracket), there is a tournament id, no match or watch runs, and it is not linked yet.
/// - `.stop`: linked (in link mode, refused or not) and any of those turned false. A running match or watch is never
///   `.stop`: it takes the hub over (`start` / `watch` from link mode).
/// - otherwise `.none`.
///
/// The `linked` input means "in link mode, refused or not" (`TourneyMatchClientCore.isLinking`), so leaving the screen
/// while refused still stops. Link mode is never "running": the shells never show YOU'RE UP or the watch card for it.
public enum TourneyLinkGate {
    public enum Action: Equatable, Sendable { case none, start, stop }

    public static func decide(screenActive: Bool, entrant: Bool, tournamentID: String?, matchOrWatchRunning: Bool, linked: Bool) -> Action {
        if matchOrWatchRunning { return .none }
        let wanted = screenActive && entrant && tournamentID != nil
        if wanted { return linked ? .none : .start }
        return linked ? .stop : .none
    }

    /// Task 4: the tournament the shell links to (the gate's `tournamentID`; nil: not an entrant of any). One of the
    /// lobby's tournaments this phone is in (`mine`: a live entry of an open registration, or in the frozen bracket of a
    /// running one), the selected one first, else the first listed (newest); never a done or cancelled one.
    public static func target(_ items: [(id: String, mine: Bool, stage: Tourney.Status)], selected: String?) -> String? {
        let open = items.filter { $0.mine && ($0.stage == .registration || $0.stage == .running) }.map(\.id)
        if let selected, open.contains(selected) { return selected }
        return open.first
    }
}

/// Whether watching goes on (phase 5, fix round 1). The tournament document can say `done` before the final's FINISHED
/// arrives on the stream, so watching is kept while the tournament runs, while a result shows, and while the feed counts
/// down or is live until the host has been quiet for `hostSilenceMs`; otherwise it ends. A `cancelled` tournament ends
/// it at once (final fix wave, M2). Kotlin twin: the same rule.
public enum TourneyWatchGate {
    /// `running`: the document says the tournament runs; `cancelled`: it says cancelled; `phase`: the feed's (nil: none); `hostQuietMs`: since the host's
    /// last message (`TourneyMatchClientCore.hostQuietMs`).
    public static func keep(running: Bool, cancelled: Bool, phase: TourneyWatchPhase?, hostQuietMs: Int64) -> Bool {
        if running { return true }
        if cancelled { return false } // CANCEL: the host drops its spectators without a word, so nothing more will come
        switch phase {
        case .finished, .replay: return true
        case .countdown, .live: return hostQuietMs < TourneyMatchClientCore.hostSilenceMs
        case .waiting, .called, nil: return false
        }
    }
}
