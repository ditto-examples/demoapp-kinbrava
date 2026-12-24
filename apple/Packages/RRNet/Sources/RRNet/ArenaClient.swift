@_spi(PreviewDataStreams) import DittoSwift
import Foundation
import Observation
import RRProto
import RRFormat

// 1v1 Arena (docs/07-prototype-plan.md, Phase 5): no host. Each phone owns its hero.
// - Lobby: `arenaMatches` documents (docs/02, "Documents"), `_id` {eventId, matchId}; `players` and
//   `results` are maps keyed by playerId, and each phone writes only its own key, so concurrent
//   joins merge without conflict (Ditto data-modeling skill: lenient MAP, per-key merge).
// - Streams: both phones bind; the smaller peer key connects and sends ArenaHello first.
// - One start for both heroes (`ArenaStartFlow`, RRFormat): on the Hello exchange both count down; the smaller peer key
//   (the clock owner) names the start in ArenaStart and the other phone moves its countdown to that moment.
// - ArenaState 10 Hz both ways (rr_live); ArenaCast → target applies → ArenaHit back (rr_ctrl).
// - The result: each phone fixes how the match ended for its own hero once (`ArenaEnd`: knocked out at a hybrid
//   logical clock stamp, or standing with an HP share) and sends it (ArenaKo, repeated; and `ends.<playerId>` in the
//   match document, which survives a dropped stream). `resolve` shows a result only from both ends
//   (`ArenaEndRules.result`), so two phones never show different results.
// - The replay check: everything that changes my hero goes out as a numbered, timed log entry (ArenaCast, ArenaHit,
//   ArenaNote), and an `ArenaWitnessRules` (the shared C++ `ArenaWitness`) replays the opponent's hero from theirs.
//   It only watches: this phone uses what the other phone reports (so the two always show the same result), and a
//   difference between the report and the rules is a dispute, written to the log and to `results`.

public struct ArenaHeroSnapshot: Sendable, Equatable {
    public let hp: Int
    public let maxHp: Int
    public let powerMilli: Int
    public let hand: [UInt32]
    public let weakness: RaidElement
    public let glowing: Bool
    public let knockedOut: Bool
    public let hpPerMille: Int
    /// Shield Wall / Divine Shield / Shadowstep up.
    public let shielded: Bool
    /// Taunt: the next hit is partly reflected.
    public let reflecting: Bool
    public let poisoned: Bool
    public let marked: Bool
    public let effects: String

    public init(hp: Int, maxHp: Int, powerMilli: Int, hand: [UInt32], weakness: RaidElement, glowing: Bool, knockedOut: Bool, hpPerMille: Int,
                shielded: Bool = false, reflecting: Bool = false, poisoned: Bool = false, marked: Bool = false, effects: String = "") {
        self.hp = hp; self.maxHp = maxHp; self.powerMilli = powerMilli; self.hand = hand
        self.weakness = weakness; self.glowing = glowing; self.knockedOut = knockedOut; self.hpPerMille = hpPerMille
        self.shielded = shielded; self.reflecting = reflecting; self.poisoned = poisoned; self.marked = marked; self.effects = effects
    }
}

public struct ArenaHitResult: Sendable {
    public let damage: Int
    public let weakness: Bool
    public let knockedOut: Bool
    public let blocked: Bool
    public let reflected: Int
    public init(damage: Int, weakness: Bool, knockedOut: Bool, blocked: Bool = false, reflected: Int = 0) {
        self.damage = damage; self.weakness = weakness; self.knockedOut = knockedOut; self.blocked = blocked; self.reflected = reflected
    }
}

// ArenaOutcome (win / lose / draw) lives in RRFormat (StatsRecords.swift), shared with the Arena record.

/// One phone's hero; implemented over the shared C++ `ArenaHero` (NativeArena.swift).
public protocol ArenaHeroRules: AnyObject {
    func seal(nowMs: Int64)
    func acceptsRegen(cardWireID: UInt32) -> Bool
    func refusal(cardWireID: UInt32, nowMs: Int64) -> String?
    func prepareCast(cardWireID: UInt32, nowMs: Int64) -> RaidCastStatus
    func receiveHit(cardWireID: UInt32, multiplier: Float, nowMs: Int64) -> ArenaHitResult
    func recordHit(cardWireID: UInt32, damage: Int, weakness: Bool, reflected: Int, nowMs: Int64)
    /// My knockout never happened (the opponent was knocked out first, `ArenaEndRules`): back to the HP from before it.
    func voidKnockout()
    /// My blow that knocked the opponent out never happened (I was knocked out first): out of my totals again.
    func voidBlow(damage: Int, weakness: Bool)
    /// Test runs only (`RR_ARENA_SUDDEN`): knocked out now, as a last poison tick would do it.
    func testKnockOut(nowMs: Int64)
    /// True for attack cards (sent as ArenaCast); self cards land on the caster.
    func sendsToOpponent(cardWireID: UInt32) -> Bool
    func snapshot(nowMs: Int64) -> ArenaHeroSnapshot
    var damageDealt: Int { get }
    var weaknessHits: Int { get }
}

/// The replay check on the opponent's hero; implemented over the shared C++ `ArenaWitness`
/// (cpp/rules/src/ArenaWitness.cpp; android/core/…/rules/ArenaWitness.kt explains it). All `localMs` are this phone's own clock.
public protocol ArenaWitnessRules: AnyObject {
    func iCast(castID: UInt32, cardWireID: UInt32, multiplier: Float, localMs: Int64)
    func iAnswered(theirCastID: UInt32, damage: Int, weakness: Bool, reflected: Int, localMs: Int64)
    func theyCast(seq: UInt32, atMs: Int64, castID: UInt32, cardWireID: UInt32, localMs: Int64)
    /// Returns what my hit did by the rules (the replay), or the claim once the log can't be replayed any more. The
    /// client uses the claim either way; the difference is kept in `dispute`.
    func theyTook(seq: UInt32, atMs: Int64, myCastID: UInt32, claimed: ArenaHitResult, localMs: Int64) -> ArenaHitResult
    func theyRecorded(seq: UInt32, atMs: Int64, theirCastID: UInt32, localMs: Int64)
    /// Returns the end by the rules: the claim when it matches the replay or can't be checked, else the replayed one.
    /// The client uses the claim either way; the difference is kept in `dispute`.
    func theirEnd(claim: ArenaEnd, atMs: Int64, logSeq: UInt32, localMs: Int64, matchMinusLocalMs: Int64, clockKnown: Bool) -> ArenaEnd
    /// False once a log entry was missed: nothing after it can be replayed.
    var verified: Bool { get }
    /// The first thing in their log the rules don't allow; nil while everything checks out.
    var dispute: String? { get }
}

/// Arena rules from the shared C++ code (`ArenaHero`, `ArenaRules`, Balance.arena).
public protocol ArenaRulesProvider: AnyObject {
    var matchMs: Int64 { get }
    var countdownMs: Int64 { get }
    /// The rules (balance) version (`Balance.version`): written into a created match as `rules`; the lobby joins only
    /// matches with the same one (`ArenaLobbyRules.joinable`).
    var rulesVersion: Int { get }
    func makeHero(classID: String, startMs: Int64) -> ArenaHeroRules
    func makeHero(classID: String, startMs: Int64, drawKey: String) -> ArenaHeroRules
    func outcome(myHpPerMille: Int, myKo: Bool, theirHpPerMille: Int, theirKo: Bool) -> ArenaOutcome
    func iConnect(myPeerKey: String, theirPeerKey: String) -> Bool
    /// The auto-play bot's card choice for one match (the shared C++ `ArenaBot`); nil: no auto-play casting.
    func makeBot() -> ArenaBotRules?
    /// The replay check for an opponent of class `theirClassID`; nil: their claims are taken as they come.
    func makeWitness(theirClassID: String, drawKey: String) -> ArenaWitnessRules?
}

public extension ArenaRulesProvider {
    func makeHero(classID: String, startMs: Int64, drawKey: String) -> ArenaHeroRules {
        makeHero(classID: classID, startMs: startMs)
    }
    func makeBot() -> ArenaBotRules? { nil }
    func makeWitness(theirClassID: String, drawKey: String) -> ArenaWitnessRules? { nil }
}

/// The shared `ArenaBot` (cpp/rules/src/ArenaBot.cpp): defend, then the glowing weakness, then an attack held for
/// `STALE_AFTER_CASTS` of my casts, then the biggest attack. One per match; it tracks the hand between picks.
public protocol ArenaBotRules: AnyObject {
    /// The card to cast now (its wire id), or nil to wait.
    func pick(hand: [UInt32], powerMilli: Int, hpPerMille: Int, shielded: Bool, opponentGlow: RaidElement?) -> UInt32?
}

/// An open match in the lobby.
public struct ArenaLobbyMatch: Identifiable, Sendable, Equatable {
    public var id: String { matchID }
    public let matchID: String
    public let creatorName: String
    public let creatorClass: String
    public let creatorPortrait: Int
    /// The document's `rules` (the creator's balance version); nil when missing (an older build).
    public var rules: Int? = nil
    /// `ArenaLobbyRules.joinable` against this phone's rules: the lobby greys the others out as "needs update" and
    /// `join` refuses them. Kotlin twin: `LobbyMatch.joinable`.
    public var joinable = true
}

/// The other player, from the match document and their ArenaState.
public struct ArenaOpponent: Sendable, Equatable {
    public let playerID: String
    public let peerKey: String
    public let name: String
    public let classID: String
    public let portraitID: Int
    public var hp = 0
    public var maxHp = 1
    public var powerTenths = 0
    /// Their glowing weakness, nil while dark.
    public var glow: RaidElement?
    public var knockedOut = false
    public var shielded = false
    public var effects = ""
    /// Card they're dragging at us (ArenaAim), and when we last heard.
    public var incomingCard: UInt32 = 0
    public var incomingAt: Date = .distantPast
}

/// A teammate in the party area (2v2; today only the `RR_ARENA_MOCK=2v2` look-only mock). Kotlin twin:
/// `ArenaClient.Teammate`.
public struct ArenaTeammate: Sendable, Equatable {
    public let name: String
    public let classID: String
    public let portraitID: Int
    public var hp: Int
    public var maxHp: Int
    public var powerMilli: Int
}

@MainActor
@Observable
public final class ArenaClient {
    public enum Phase: Equatable {
        case lobby
        case waiting(matchID: String)            // created, waiting for someone to join
        case connecting(matchID: String)         // two players, opening streams
        case countdown(until: Date)
        case live
        case finished(ArenaOutcome)
    }

    public private(set) var phase: Phase = .lobby
    public private(set) var openMatches: [ArenaLobbyMatch] = []
    public private(set) var opponent: ArenaOpponent? {
        didSet { fxKnockOutEdge(ArenaFx.opponent, was: oldValue?.knockedOut == true, now: opponent?.knockedOut == true) }
    }
    public private(set) var me: ArenaHeroSnapshot? {
        didSet { fxKnockOutEdge(ArenaFx.me, was: oldValue?.knockedOut == true, now: me?.knockedOut == true) }
    }
    public private(set) var lastResult: CastFeedback?
    public private(set) var lastHitTaken: CastFeedback?
    /// Task 8: the duel's effect inputs (`DuelModel.fxInputs`), newest last, at most `DuelFxInput.max`: my casts, the
    /// opponent's casts and what they did here, the reports of my hits, my self cards and NO POWER. My slot is 0, the
    /// opponent's 1. Cleared when a match is entered and on `leave`. Kotlin twin: `ArenaClient.UiState.fxInputs`.
    public private(set) var fxInputs: [DuelFxInput] = [] { didSet { koLatch.note(fxInputs) } }
    public private(set) var hub: StreamHub?
    public private(set) var matchID: String?
    /// Task 10: the duel's effects reset when the match changes (`DuelModel.fxMatchKey`).
    public var fxMatchKey: String? { matchID }
    public private(set) var error: String?
    /// The match document's `seed` (1…1,000,000, written by `create`); both phones read the same one, so
    /// `ArenaStage.forSeed` gives them the same arena. 0 until the document is read, when it has no seed (an older
    /// client), and after `leave()`. Kotlin twin: `ArenaClient.UiState.seed`.
    public private(set) var seed: Int = 0
    /// When the duel (or the mock) went live, as a `Date`: a marker that it has, for the screens and tests. The match
    /// clock and the time limit both count on the hero clock (`nowMs - heroStartMs`), never from this.
    public private(set) var liveSince: Date?
    /// More opponents after `opponent`, and your teammates (you are `me`, always last in the party). Real matches are
    /// 1v1 and leave both empty; only the `RR_ARENA_MOCK=2v2` look-only mock fills them (`startMock`).
    public private(set) var otherOpponents: [ArenaOpponent] = []
    public private(set) var teammates: [ArenaTeammate] = []
    /// True while the look-only mock runs (`startMock` until `leave`): no Ditto, no streams, no records.
    public private(set) var mock = false
    /// The `RR_ARENA_STAGE=<id>` test switch, read once at launch and never saved: forces the arena (backdrop and
    /// name); an unknown id is ignored and the match seed picks (`ArenaStage.pick`). Android: `--es arenaStage <id>`.
    public let stageOverride: String? = ProcessInfo.processInfo.environment["RR_ARENA_STAGE"]
    /// Test switches for this launch, never saved (Android `--es arenaSudden` / `--es arenaDelay`), to see a knockout and
    /// a double knockout on real devices. `RR_ARENA_SUDDEN=<s>`: my hero is knocked out that many seconds into the
    /// match. `RR_ARENA_DELAY=<ms>`: every Arena message on rr_ctrl except ArenaHello and ArenaStart
    /// (`ArenaStartFlow.testDelayHoldsBack`) reaches this phone that much later (a slow link), so two knockouts a
    /// moment apart cross in flight while the start stays in step.
    private let testSuddenS = Int(ProcessInfo.processInfo.environment["RR_ARENA_SUDDEN"] ?? "") ?? 0
    private let testDelayMs = UInt64(ProcessInfo.processInfo.environment["RR_ARENA_DELAY"] ?? "") ?? 0
    private var suddenDone = false
    private var lateConsumer: Task<Void, Never>?
    /// The match's arena: both phones read the same `seed`, so they show the same one; the switch wins for this launch.
    public var stage: ArenaStage { ArenaStage.pick(seed: seed, override: stageOverride) }
    /// The selected hero's name (CharacterRoster), shown to opponents in the lobby.
    public var playerName: String?
    /// The selected hero's id (`HeroCharacter.id`): sent in ArenaHello, and the key of this phone's `arenaResults` record.
    public var heroID: String = ""
    /// This phone's own event name (System Configuration): in the Arena each phone stamps its record with its own.
    public var eventNameProvider: () -> String? = { nil }
    /// This phone's claim code for the last match (shown by the result screen; the code never leaves the phone).
    public private(set) var lastClaim: LocalClaim?

    public static let eventID = TableHost.eventID

    private var ditto: Ditto?
    private var catalog: RaidCatalog?
    private var provider: ArenaRulesProvider?
    private var hero: ArenaHeroRules?
    private var playerID = ""
    private var classID = "warrior"
    private var portraitID = 1
    private var subscription: DittoSyncSubscription?
    private var lobbyObserver: DittoStoreObserver?
    private var matchObserver: DittoStoreObserver?
    private var consumer: Task<Void, Never>?
    private var loop: Task<Void, Never>?
    private var nextCastID: UInt32 = 1
    private var pending: [UInt32: RaidCard] = [:]
    private var seenCasts: [UInt32] = []
    private var aimCard: UInt32 = 0
    private var aimProgress: Float = 0
    private var stopsToSend = 0
    private var resultsWritten = false
    // The kill order. `clock` stamps my casts and hears the opponent's.
    private var clock = HlcClock()
    /// How the match ended for each hero, and the result (`resolve`); made in `found`, once the peer keys are known.
    private var ends = EndTracker(mySmallerKey: true)
    /// My clock when my end last went out: it is repeated every `ArenaEndRules.resendMs` until I have theirs.
    private var endSentMs: Int64 = 0
    /// "No result" is showing (their end never came): the real result replaces it when their end arrives.
    private var unconfirmed = false
    /// My blow that knocked them out (damage, weakness): out of my totals again if their knockout is voided.
    private var koBlow: (damage: Int, weakness: Bool)?
    // The replay check.
    /// Replays the opponent's hero from their log; nil before the match is live or without a provider for it.
    private var witness: ArenaWitnessRules?
    /// My clock when my hero was made: log times (`at_ms`) count from it.
    private var heroStartMs: Int64 = 0
    /// My log entries so far.
    private var logSeq: UInt32 = 0
    /// My end's log position, as sent in ArenaKo and kept in the document.
    private var endAtMs: Int64 = 0
    private var endLogSeq: UInt32 = 0
    /// Their end as the document has it, held back a moment: the stream's copy comes with the whole log before it.
    private var docEnd: DocEnd?
    struct DocEnd: Sendable { let claim: ArenaEnd; let atMs: Int64; let logSeq: UInt32; var seenMs: Int64 = 0 }
    /// Their end from the document is used only after this long without the stream's copy. Kotlin twin: `DOC_END_AFTER_MS`.
    static let docEndAfterMs: Int64 = 1_500
    /// My peer key is the smaller one: my monotonic clock is the match clock, and an exact tie of stamps is mine.
    private var smallerKey = true
    /// `StreamHub.nowMs()` when this client was made: `nowMs` counts from it, so the agreed start (decided on
    /// `StreamHub.nowMs()`) converts to the hero's clock exactly (`ArenaStartClock.clientMs`).
    private let startUptimeMs = StreamHub.nowMs()
    /// This match's start (the countdown, ArenaStart, the hero's start); made by the first `beginCountdown` or ArenaStart.
    private var startFlow: ArenaStartFlow?
    /// The opponent's build speaks another protocol: the match stops in connecting with `ArenaLobbyRules.updateBothPhones`.
    private var protocolRefused = false
    private let autoPlay = ProcessInfo.processInfo.environment["RR_AUTOPLAY"] == "1"
    private var lastAutoCast = Date.distantPast
    /// The auto-play bot's choice for this match (`ArenaRulesProvider.makeBot`); `leave` drops it.
    private var bot: ArenaBotRules?
    /// The opponent's hero id and bot mode, from their ArenaHello.
    private var opponentHeroID = ""
    private var opponentBot = false
    /// The order of this client's feedbacks (the last hit on me, my last cast result): `CastFeedback.seq`, so the
    /// Message card shows the newer one (`ArenaFeedback`). Kotlin twin: `nextFeedbackSeq`.
    private var nextFeedbackSeq = 1
    /// Numbers `fxInputs` in order (never reset: a renderer's floor only moves up). Kotlin twin: `ArenaFx`.
    private var fx = ArenaFx()
    /// Final review I1: the knockouts no input reported (my own reflected blow) drawn once, as `.knockOut` inputs.
    private var koLatch = ArenaKoLatch()
    /// The mock's 100 ms ticker (`startMock`); `leave` cancels it, so a real match later never gets mock ticks.
    private var mockTicker: Task<Void, Never>?
    /// Stops the match's streams `finishLingerMs` after the result (`finish`); `leave` cancels it.
    private var lingerTask: Task<Void, Never>?
    /// How long the streams stay up after this phone's result: each phone ends the match on its own clock (since
    /// protocol 9 both time out at the agreed moment, to within the clock-offset error) and learns of a knockout from the other's messages, so for a moment the other
    /// phone may still be live and need my last ArenaState, an ArenaHit for a card already in flight, or my ArenaKo.
    /// Nothing after that needs the connection: the result screen, the record and the prize code are local, and there's
    /// no rematch. Kotlin twin: `ArenaClient.FINISH_LINGER_MS`.
    static let finishLingerMs: UInt64 = 5_000

    private func feedback(id: UInt32, text: String, good: Bool, combo: Bool) -> CastFeedback {
        defer { nextFeedbackSeq += 1 }
        return CastFeedback(id: id, text: text, good: good, combo: combo, seq: nextFeedbackSeq)
    }

    public init() {}

    var nowMs: Int64 { ArenaStartClock.clientMs(uptimeMs: StreamHub.nowMs(), clientStartUptimeMs: startUptimeMs) }

    /// The match clock both phones stamp with: the monotonic clock of the phone with the smaller peer key. The other
    /// phone adds its measured offset (`StreamHub.clockOffsetMs`). Until its first Pong it has no offset and follows
    /// the stamps it hears instead (the time of its last stamp), so its stamps stay near the match clock and still
    /// order cause before effect. Kotlin twin: `ArenaClient.matchNowMs`.
    private var matchNowMs: Int64 {
        let mine = StreamHub.nowMs()
        if smallerKey { return mine }
        guard let key = opponent?.peerKey, let offset = hub?.clockOffsetMs(key) else { return clock.last.ms }
        return mine &+ offset
    }

    public var catalogCards: RaidCatalog? { catalog }
    /// True once `attach` had a running Ditto: matches can be created and joined. When Ditto failed to start, `attach`
    /// still takes the rules (for the look-only mock) but this stays false, and the lobby greys out CREATE and says
    /// why. Kotlin twin: `ArenaClient.online`.
    public private(set) var online = false

    public func attach(ditto: Ditto?, catalog: RaidCatalog, provider: ArenaRulesProvider, playerID: Data) {
        guard self.ditto == nil else { return }
        // The rules first: the look-only mock (`startMock`) needs no Ditto, only the catalog and the provider.
        self.catalog = catalog
        self.provider = provider
        self.playerID = playerID.map { String(format: "%02x", $0) }.joined()
        guard let ditto else { return }
        self.ditto = ditto
        online = true
        do {
            // One stable subscription for the event's matches (sync-subscriptions skill).
            subscription = try ditto.sync.registerSubscription(
                query: "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId",
                arguments: ["eventId": Self.eventID]
            )
            let myID = self.playerID
            let myRules = provider.rulesVersion
            let myProtocol = Int(StreamHub.protocolVersion)
            lobbyObserver = try ditto.store.registerObserver(
                query: "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId AND status = 'lobby'",
                arguments: ["eventId": Self.eventID]
            ) { @Sendable [weak self] result in
                let cutoff = Int(Date().timeIntervalSince1970 * 1000) - 10 * 60 * 1000
                let matches: [ArenaLobbyMatch] = result.items.compactMap { item in
                    let v = item.value
                    guard let id = ((v["_id"] ?? nil) as? [String: Any?])?["matchId"] as? String,
                          let players = (v["players"] ?? nil) as? [String: Any?], players.count == 1,
                          players[myID] == nil,
                          ((v["createdAt"] ?? nil) as? NSNumber)?.intValue ?? 0 > cutoff,
                          let creator = players.values.first as? [String: Any?] else { return nil }
                    let rules = ((v["rules"] ?? nil) as? NSNumber)?.intValue
                    // A creator on another stream protocol (or before the `protocol` key: before 9) is "needs update" too.
                    let protocolVersion = ((creator["protocol"] ?? nil) as? NSNumber)?.intValue
                    return ArenaLobbyMatch(matchID: id,
                                           creatorName: (creator["name"] ?? nil) as? String ?? "?",
                                           creatorClass: (creator["heroClass"] ?? nil) as? String ?? "?",
                                           creatorPortrait: ((creator["portraitId"] ?? nil) as? NSNumber)?.intValue ?? 1,
                                           rules: rules, joinable: ArenaLobbyRules.joinable(matchRules: rules, myRules: myRules)
                                               && ArenaLobbyRules.sameProtocol(theirs: protocolVersion, mine: myProtocol))
                }.sorted { $0.matchID < $1.matchID }
                Task { @MainActor [weak self] in self?.openMatches = matches }
            }
        } catch {
            self.error = "Arena lobby failed: \(error.localizedDescription)"
        }
    }

    // MARK: Lobby

    private func entry(peerKey: String) -> [String: Any?] {
        ["name": playerName ?? ditto?.presence.graph.localPeer.deviceName ?? "?", "portraitId": portraitID,
         "peerKey": peerKey, "heroClass": classID, "team": 0,
         // The stream protocol (from 9): the other phone refuses a duel on another one (ArenaLobbyRules.sameProtocol).
         "protocol": Int(StreamHub.protocolVersion)]
    }

    public func create(classID: String, portraitID: Int) {
        guard let ditto, let provider, phase == .lobby else { return }
        self.classID = classID; self.portraitID = portraitID
        let id = TableHost.makeJoinCode()
        let doc: [String: Any?] = [
            "_id": ["eventId": Self.eventID, "matchId": id],
            "format": "1v1",
            "status": "lobby",
            "seed": Int.random(in: 1...1_000_000),
            // The rules (balance) version: another phone joins only with the same one (ArenaLobbyRules.joinable).
            "rules": provider.rulesVersion,
            "createdAt": Int(Date().timeIntervalSince1970 * 1000),
            "players": [playerID: entry(peerKey: ditto.presence.graph.localPeer.peerKey)],
        ]
        write(doc)
        enterMatch(id)
        phase = .waiting(matchID: id)
    }

    public func join(_ match: ArenaLobbyMatch, classID: String, portraitID: Int) {
        guard let ditto, phase == .lobby, match.joinable else { return } // "needs update": a different rules version or stream protocol
        self.classID = classID; self.portraitID = portraitID
        // Upsert only my own key: `players` is a MAP, so the creator's key survives the merge.
        write(["_id": ["eventId": Self.eventID, "matchId": match.matchID],
               "players": [playerID: entry(peerKey: ditto.presence.graph.localPeer.peerKey)]])
        enterMatch(match.matchID)
        phase = .connecting(matchID: match.matchID)
    }

    /// Debug/test runs: RR_ARENA=create|join.
    public func autoStartIfRequested(classID: String, portraitID: Int) {
        switch ProcessInfo.processInfo.environment["RR_ARENA"] {
        case "create": create(classID: classID, portraitID: portraitID)
        case "join":
            Task { @MainActor [weak self] in
                while let self, self.phase == .lobby {
                    if let match = self.openMatches.first(where: \.joinable) { self.join(match, classID: classID, portraitID: portraitID); return }
                    try? await Task.sleep(nanoseconds: 500_000_000)
                }
            }
        default: break
        }
    }

    /// CLEAR PLAYERS FROM DEVICE: the phone's fresh player id (the `arenaMatches` key and ArenaHello) from now on.
    public func setPlayerID(_ id: Data) {
        playerID = id.map { String(format: "%02x", $0) }.joined()
    }

    public func leave() {
        // The mock's ticker first: a real match later in this process must never get mock ticks.
        mockTicker?.cancel(); mockTicker = nil
        mock = false; otherOpponents = []; teammates = []
        lingerTask?.cancel(); lingerTask = nil
        // Leaving while still waiting for their end: this phone's record is "no result" (theirs may still be decided).
        if phase == .live, ends.mine != nil { finish(.draw, confirmed: false) }
        matchObserver?.cancel(); matchObserver = nil
        stopStreams()
        if case .waiting(let id) = phase { write(["_id": ["eventId": Self.eventID, "matchId": id], "status": "cancelled"]) }
        opponent = nil; me = nil; hero = nil; bot = nil; matchID = nil; liveSince = nil
        lastResult = nil; lastHitTaken = nil; fxInputs = []; koLatch.reset(); resultsWritten = false; pending = [:]; seenCasts = []
        opponentHeroID = ""; opponentBot = false; lastClaim = nil; seed = 0; startFlow = nil; protocolRefused = false
        clock = HlcClock(); ends = EndTracker(mySmallerKey: true); endSentMs = 0; unconfirmed = false; koBlow = nil
        witness = nil; heroStartMs = 0; logSeq = 0; endAtMs = 0; endLogSeq = 0; docEnd = nil; suddenDone = false
        // The error line too ("Update Rune Raid on both phones to play" must not follow into the lobby or the next duel).
        // Kotlin twin: `leave()` replaces its UiState, which clears `error`.
        error = nil
        phase = .lobby
    }

    /// The match loop (state and aim sends), the message consumer and the stream hub. The result screen keeps showing
    /// the last state it had.
    private func stopStreams() {
        loop?.cancel(); loop = nil
        consumer?.cancel(); consumer = nil
        lateConsumer?.cancel(); lateConsumer = nil
        if hub != nil { AppLog.log("arena: streams stopped") }
        hub?.close(); hub = nil
    }

    private func write(_ doc: [String: Any?]) {
        guard let ditto else { return }
        Task {
            do {
                try await ditto.store.execute(query: "INSERT INTO arenaMatches DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE", arguments: ["doc": doc])
            } catch {
                await MainActor.run { self.error = "Arena write failed: \(error.localizedDescription)" }
            }
        }
    }

    private func enterMatch(_ id: String) {
        guard let ditto else { return }
        matchID = id
        fxInputs = []
        koLatch.reset()
        let myID = playerID
        matchObserver = try? ditto.store.registerObserver(
            query: "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId AND _id.matchId = :matchId",
            arguments: ["eventId": Self.eventID, "matchId": id]
        ) { @Sendable [weak self] result in
            guard let v = result.items.first?.value else { return }
            let seed = ((v["seed"] ?? nil) as? NSNumber)?.intValue ?? 0
            Task { @MainActor [weak self] in
                guard let self, self.matchID == id, self.seed != seed else { return }
                self.seed = seed
            }
            guard let players = (v["players"] ?? nil) as? [String: Any?] else { return }
            let others: [(String, String, String, String, Int, Int?)] = players.compactMap { key, value in
                guard key != myID, let p = value as? [String: Any?], let peer = (p["peerKey"] ?? nil) as? String else { return nil }
                return (key, peer, (p["name"] ?? nil) as? String ?? "?", (p["heroClass"] ?? nil) as? String ?? "warrior",
                        ((p["portraitId"] ?? nil) as? NSNumber)?.intValue ?? 1, ((p["protocol"] ?? nil) as? NSNumber)?.intValue)
            }
            let status = (v["status"] ?? nil) as? String ?? ""
            // Their end, when the stream didn't bring it (dropped, or closed after the linger): `ends.<playerId>`.
            let endsMap = (v["ends"] ?? nil) as? [String: Any?] ?? [:]
            let theirEnds: [String: DocEnd] = endsMap.reduce(into: [:]) { out, entry in
                guard entry.key != myID, let e = entry.value as? [String: Any?] else { return }
                let dead = ((e["dead"] ?? nil) as? NSNumber)?.boolValue ?? false
                let ms = ((e["ms"] ?? nil) as? NSNumber)?.int64Value ?? 0
                let counter = ((e["counter"] ?? nil) as? NSNumber)?.int64Value ?? 0
                let hp = ((e["hp"] ?? nil) as? NSNumber)?.intValue ?? 0
                let at = ((e["at"] ?? nil) as? NSNumber)?.int64Value ?? 0
                let seq = ((e["seq"] ?? nil) as? NSNumber)?.int64Value ?? 0
                out[entry.key] = DocEnd(claim: ArenaEnd(death: dead ? Hlc.fromWire(ms: UInt64(clamping: ms), counter: UInt32(clamping: counter)) : nil,
                                                        hpPerMille: dead ? 0 : min(max(hp, 0), 1000)),
                                        atMs: max(0, at), logSeq: UInt32(clamping: seq))
            }
            Task { @MainActor [weak self] in
                guard let self, self.matchID == id, let o = others.sorted(by: { $0.0 < $1.0 }).first else { return }
                self.found(opponent: ArenaOpponent(playerID: o.0, peerKey: o.1, name: o.2, classID: o.3, portraitID: o.4), status: status,
                           protocolVersion: o.5)
                if var end = theirEnds[o.0], self.docEnd == nil { end.seenMs = self.nowMs; self.docEnd = end; self.resolve() }
            }
        }
    }

    /// `protocolVersion`: the `protocol` in their players entry (nil: a build from before protocol 9).
    private func found(opponent: ArenaOpponent, status: String, protocolVersion: Int?) {
        guard self.opponent == nil, let ditto, let provider, let matchID else { return }
        // Until their first ArenaState: full HP of their class's PvP HP (balance `arenaHp`), so the card never shows a
        // placeholder like "0 / 1 HP" during the countdown. Kotlin twin: `ArenaClient.found`.
        var opponent = opponent
        opponent.maxHp = arenaHp(classID: opponent.classID)
        opponent.hp = opponent.maxHp
        self.opponent = opponent
        if case .waiting = phase {
            // Creator: take the match out of the lobby list.
            write(["_id": ["eventId": Self.eventID, "matchId": matchID], "status": "live"])
        }
        phase = .connecting(matchID: matchID)
        guard ArenaLobbyRules.sameProtocol(theirs: protocolVersion, mine: Int(StreamHub.protocolVersion)) else {
            // Another build: no streams, no duel (an old phone would never send or understand ArenaStart).
            refuseProtocol(protocolVersion.map(String.init) ?? "none (before 9)")
            return
        }

        let hub = StreamHub(ditto: ditto, role: .arena)
        let hello = arenaHello()
        hub.helloProvider = { _ in hello }
        self.hub = hub
        let lateNs = testDelayMs * 1_000_000
        if lateNs == 0 {
            consumer = Task { [weak self] in
                for await message in hub.messages { self?.handle(message) }
            }
        } else {
            // `RR_ARENA_DELAY`: one queue and one reader, so the late messages keep their order.
            let (late, feed) = AsyncStream<(UInt64, HubMessage)>.makeStream()
            lateConsumer = Task { [weak self] in
                for await (due, message) in late {
                    let now = DispatchTime.now().uptimeNanoseconds
                    if due > now { try? await Task.sleep(nanoseconds: due - now) }
                    self?.handle(message)
                }
            }
            consumer = Task { [weak self] in
                for await message in hub.messages {
                    var hello = false, start = false
                    if case .arenaHello = message.envelope.body { hello = true }
                    if case .arenaStart = message.envelope.body { start = true }
                    if ArenaStartFlow.testDelayHoldsBack(onCtrl: message.topic == .ctrl, isHello: hello, isStart: start) {
                        feed.yield((DispatchTime.now().uptimeNanoseconds + lateNs, message))
                    }
                    else { self?.handle(message) }
                }
                feed.finish()
            }
        }
        do { try hub.bind() } catch { self.error = "Bind failed: \(error.localizedDescription)" }
        let myKey = ditto.presence.graph.localPeer.peerKey
        smallerKey = provider.iConnect(myPeerKey: myKey, theirPeerKey: opponent.peerKey)
        ends = EndTracker(mySmallerKey: smallerKey)
        if smallerKey {
            hub.connect(to: opponent.peerKey) // smaller peer key connects and says hello first
        }
    }

    /// A class's full PvP HP (balance `arenaHp`, through the shared ArenaHero); an unknown class (a newer build's)
    /// counts as the first class.
    func arenaHp(classID: String) -> Int {
        guard let provider, let id = catalog?.heroClass(classID)?.id ?? catalog?.classes.first?.id else { return 1 }
        return provider.makeHero(classID: id, startMs: nowMs).snapshot(nowMs: nowMs).maxHp
    }

    private func arenaHello() -> RREnvelope {
        var e = RREnvelope()
        e.arenaHello.playerID = Data(stride(from: 0, to: playerID.count, by: 2).compactMap {
            let start = playerID.index(playerID.startIndex, offsetBy: $0)
            return UInt8(playerID[start..<playerID.index(start, offsetBy: 2)], radix: 16)
        })
        e.arenaHello.heroClass = catalog?.heroClass(classID)?.heroClass ?? .warrior
        e.arenaHello.team = 0
        e.arenaHello.matchID = matchID ?? ""
        e.arenaHello.protocolVersion = StreamHub.protocolVersion
        e.arenaHello.portraitID = UInt32(portraitID)
        e.arenaHello.format = .arenaFormat1V1
        e.arenaHello.heroID = heroID
        e.arenaHello.botMode = autoPlay
        return e
    }

    // MARK: Match

    /// The opponent's clock offset from the hub (match = mine + offset), or nil before the first Pong.
    private var offsetMs: Int64? { opponent.flatMap { hub?.clockOffsetMs($0.peerKey) } }

    /// `StreamHub.nowMs()` (the flow's clock) as a `Date`, for the countdown on screen and `liveSince` (`ArenaStartClock.date`).
    private func date(uptimeMs: Int64) -> Date { ArenaStartClock.date(uptimeMs: uptimeMs, nowUptimeMs: StreamHub.nowMs(), now: Date()) }

    /// The Hello exchange: both phones count down (`ArenaStartFlow`). The clock owner (smaller peer key) sends
    /// ArenaStart once, its match clock now + `countdownMs`, and starts there; the other phone shows its own countdown
    /// until ArenaStart moves it (`onArenaStart`). The loop asks the flow every 50 ms at most (each new offset sample is
    /// seen within that), then makes the hero at the agreed moment. The flow runs on `StreamHub.nowMs()`; its start is
    /// converted once: to `nowMs` for the hero (`heroStartMs`, so `at_ms`, power and the weakness cycle, and the time
    /// limit and the match clock on screen, `secondsLeft`) and to a `Date` for `liveSince`. A repeated Hello (a reconnect) does nothing: the
    /// phase is no longer connecting.
    private func beginCountdown() {
        guard case .connecting = phase, !protocolRefused, let provider, let hub, let opponent else { return }
        var flow = startFlow ?? ArenaStartFlow(isClockOwner: smallerKey, countdownMs: provider.countdownMs)
        if let agreed = flow.beginCountdown(localNowMs: StreamHub.nowMs()) {
            var e = RREnvelope()
            e.arenaStart.startMatchMs = UInt64(clamping: agreed)
            hub.send(e, to: opponent.peerKey, on: .ctrl)
            AppLog.log("arena \(matchID ?? ""): sent ArenaStart, agreed \(agreed)")
        }
        startFlow = flow
        if case .countdown = phase {} else { SoundPlayer.shared.cue("ui.ready") }
        phase = .countdown(until: date(uptimeMs: flow.targetLocalMs ?? StreamHub.nowMs() &+ provider.countdownMs))
        loop = Task { [weak self] in
            var heroStart: Int64?
            while heroStart == nil {
                guard !Task.isCancelled, let self, var flow = self.startFlow else { return }
                let now = StreamHub.nowMs()
                heroStart = flow.tick(localNowMs: now, offsetMs: self.offsetMs)
                self.startFlow = flow
                if heroStart == nil {
                    self.retargetCountdown()
                    let wait = min(max((flow.targetLocalMs ?? now) &- now, 1), Self.startPollMs)
                    try? await Task.sleep(nanoseconds: UInt64(wait) * 1_000_000)
                }
            }
            guard let self, let start = heroStart, let flow = self.startFlow else { return }
            self.heroStartMs = ArenaStartClock.clientMs(uptimeMs: start, clientStartUptimeMs: self.startUptimeMs)
            let key = (self.matchID ?? "") + "/"
            self.hero = provider.makeHero(classID: self.classID, startMs: self.heroStartMs, drawKey: key + (self.smallerKey ? "0" : "1"))
            self.logSeq = 0
            // An opponent class this build doesn't know can't be replayed: its claims are taken as they come.
            self.witness = self.opponent.flatMap { o in self.catalog?.heroClass(o.classID).flatMap { provider.makeWitness(theirClassID: $0.id, drawKey: key + (self.smallerKey ? "1" : "0")) } }
            self.liveSince = self.date(uptimeMs: start)
            AppLog.log("arena \(self.matchID ?? ""): \(flow.logLine(heroStartLocalMs: start, offsetMs: self.offsetMs))")
            self.phase = .live
            var n = 0
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 66_000_000) // ~15 Hz: aim; state every other tick (~10 Hz)
                n += 1
                self.tickLive(sendState: n % 3 != 0)
            }
        }
    }

    /// The countdown loop asks `ArenaStartFlow.tick` at least this often (a new clock offset is seen within it).
    static let startPollMs: Int64 = 50

    /// The countdown on screen ends at the flow's start (it may jump by the small difference when ArenaStart lands).
    private func retargetCountdown() {
        guard case .countdown(let until) = phase, let target = startFlow?.targetLocalMs else { return }
        let want = date(uptimeMs: target)
        // A Date from uptime moves by a few µs per call: only a real change (≥ 1 ms) retargets.
        if abs(want.timeIntervalSince(until)) >= 0.001 { phase = .countdown(until: want) }
    }

    /// ArenaStart from the clock owner: the agreed start, turned into this phone's clock by `ArenaStartFlow.onStart`.
    private func onArenaStart(_ msg: RRArenaStart) {
        switch phase {
        case .connecting, .countdown: break
        default:
            AppLog.log("arena \(matchID ?? ""): ArenaStart ignored: the hero has started")
            return
        }
        guard let provider else { return }
        var flow = startFlow ?? ArenaStartFlow(isClockOwner: smallerKey, countdownMs: provider.countdownMs)
        let agreed = ArenaStartFlow.fromWire(msg.startMatchMs)
        let ignored = flow.onStart(startMatchMs: agreed, offsetMs: offsetMs, localNowMs: StreamHub.nowMs())
        startFlow = flow
        if let ignored { AppLog.log("arena \(matchID ?? ""): ArenaStart \(agreed) ignored: \(ignored)") }
        else { AppLog.log("arena \(matchID ?? ""): got ArenaStart, agreed \(agreed)\(flow.waitingForOffset ? ", waiting for a clock offset" : "")") }
        retargetCountdown()
    }

    /// The opponent's build speaks another protocol (`theirs`): say so once, and stay out of the duel. From `found`
    /// there are no streams yet; from their `ArenaHello` the streams and Pings stop here (Kotlin twin: the same). The
    /// phase stays connecting, so the error line stays under the Message card and Cancel (`leave`) still works.
    private func refuseProtocol(_ theirs: String) {
        guard !protocolRefused else { return }
        protocolRefused = true
        AppLog.log("arena \(matchID ?? ""): opponent on protocol \(theirs), mine \(StreamHub.protocolVersion): no duel")
        error = ArenaLobbyRules.updateBothPhones
        stopStreams()
    }

    private func tickLive(sendState: Bool) {
        guard let hub, let hero, let opponent, let provider else { return }
        let now = nowMs
        let mine = hero.snapshot(nowMs: now)
        me = mine
        if sendState {
            var e = RREnvelope()
            e.arenaState.hp = UInt32(mine.hp)
            e.arenaState.maxHp = UInt32(mine.maxHp)
            e.arenaState.powerTenths = UInt32(mine.powerMilli / 100)
            e.arenaState.glow = mine.glowing ? mine.weakness.proto : .unspecified
            e.arenaState.knockedOut = mine.knockedOut
            e.arenaState.shielded = mine.shielded
            e.arenaState.effects = mine.effects
            hub.send(e, to: opponent.peerKey, on: .live)
        }
        // ArenaAim: only to the phone being aimed at (docs/02 topic table).
        if aimCard != 0 || stopsToSend > 0 {
            var e = RREnvelope()
            e.arenaAim.cardID = aimCard
            e.arenaAim.progress = aimProgress
            if aimCard == 0 { stopsToSend -= 1 }
            hub.send(e, to: opponent.peerKey, on: .live)
        }
        if phase == .live {
            // The time limit on the hero's clock, from the agreed start (`heroStartMs`), like Kotlin's.
            let timeUp = nowMs - heroStartMs >= provider.matchMs
            // My hero's match ends when it is knocked out or the clock runs out; the result needs their end too.
            if testSuddenS > 0, !suddenDone, ends.mine == nil, nowMs - heroStartMs >= Int64(testSuddenS) * 1000 {
                suddenDone = true
                hero.testKnockOut(nowMs: nowMs)
                AppLog.log("arena \(matchID ?? ""): test knockout after \(testSuddenS) s (RR_ARENA_SUDDEN)")
            }
            if hero.snapshot(nowMs: nowMs).knockedOut { endMine(dead: true) } else if timeUp { endMine(dead: false) }
            resolve()
            if ends.mine == nil { autoPlayTick(mine) }
        } else {
            resolve() // "no result" showing: still listening for their end
        }
    }

    /// The match is over for my hero: fix how (`ArenaEnd`), keep it in the match document and tell the opponent.
    /// `dead`: knocked out, stamped now on my clock (the blow has landed; a cast's own stamp was heard first, so this is
    /// later than it); else standing with my HP share. Once only: from here on nothing changes my hero.
    private func endMine(dead: Bool) {
        guard ends.mine == nil, let hero, let matchID else { return }
        let t = nowMs
        hero.seal(nowMs: t)
        let end = dead ? ArenaEnd(death: clock.tick(nowMs: matchNowMs), hpPerMille: 0)
                       : ArenaEnd(death: nil, hpPerMille: hero.snapshot(nowMs: t).hpPerMille)
        guard ends.iEnded(end, nowMs: t) else { return }
        endAtMs = t - heroStartMs; endLogSeq = logSeq
        // My own key in `ends` only (a MAP keyed by player id: both phones' entries merge).
        write(["_id": ["eventId": Self.eventID, "matchId": matchID],
               "ends": [playerID: ["dead": dead, "ms": end.death?.ms ?? 0, "counter": end.death?.counter ?? 0, "hp": end.hpPerMille,
                                  "at": endAtMs, "seq": Int(endLogSeq)]]])
        sendEnd()
    }

    /// My end as ArenaKo. Sent again by `resolve` while I wait for theirs, and in answer to a repeat of theirs.
    private func sendEnd() {
        guard let opponent, let end = ends.mine else { return }
        endSentMs = nowMs
        var e = RREnvelope()
        e.arenaKo.knockedOutBy = Data(opponent.playerID.utf8)
        if let stamp = end.death {
            e.arenaKo.hlc.ms = stamp.wire.ms
            e.arenaKo.hlc.counter = stamp.wire.counter
        } else {
            e.arenaKo.standing = true
        }
        e.arenaKo.hpPerMille = UInt32(clamping: end.hpPerMille)
        e.arenaKo.atMs = UInt32(clamping: endAtMs)
        e.arenaKo.logSeq = endLogSeq
        hub?.send(e, to: opponent.peerKey, on: .ctrl)
    }

    /// Their end as their phone reports it, by the stream (`fromStream`) or the match document. The first one counts.
    /// The replay checks it (`ArenaWitnessRules.theirEnd`) and a difference is logged as a dispute, but this phone uses
    /// the report: both phones then hold the same two ends, whatever the replay says.
    private func theyEnded(_ claimed: ArenaEnd, atMs: Int64, logSeq theirLogSeq: UInt32, fromStream: Bool) {
        if ends.theirs != nil {
            // A repeat after my result: they are still waiting, so they missed my end.
            if fromStream, case .finished = phase { sendEnd() }
            return
        }
        let t = nowMs
        let offsetKnown = smallerKey || opponent.flatMap { hub?.clockOffsetMs($0.peerKey) } != nil
        let replayed = witness?.theirEnd(claim: claimed, atMs: atMs, logSeq: theirLogSeq, localMs: t, matchMinusLocalMs: matchNowMs &- t,
                                         clockKnown: offsetKnown)
        if let replayed, replayed != claimed {
            AppLog.log("arena \(matchID ?? ""): their end by the rules is \(replayed), their phone says \(claimed)")
        }
        _ = ends.theyEnded(claimed)
        resolve()
    }

    /// The replay found something their phone reported that the rules don't give (nil: nothing, or no replay).
    private var dispute: String? { witness?.dispute }

    /// Show the result once both ends are known (`ArenaEndRules.result`); never before, so the two phones can't show
    /// different ones. If both heroes were knocked out, the one knocked out first loses: the winner's own knockout is
    /// undone (`voidKnockout`) and the loser's last blow leaves its totals (`voidBlow`). With no end from them for
    /// `ArenaEndRules.giveUpMs` this phone shows "no result", and the real result as soon as their end does arrive.
    /// Called on every message that can change the answer and on every tick.
    private func resolve() {
        guard let hero, let opponent else { return }
        var live = false
        switch phase {
        case .live: live = true
        case .finished where unconfirmed: break
        default: return
        }
        // Their end from the document, when the stream hasn't brought it (with their whole log) after a moment.
        if let d = docEnd, ends.theirs == nil, hub == nil || nowMs - d.seenMs >= Self.docEndAfterMs {
            docEnd = nil
            theyEnded(d.claim, atMs: d.atMs, logSeq: d.logSeq, fromStream: false)
            return // theyEnded resolves
        }
        if live {
            // Their end reached me while I was still playing: my hero's match ends here too.
            if hero.snapshot(nowMs: nowMs).knockedOut { endMine(dead: true) } else if ends.theirs != nil { endMine(dead: false) }
        }
        switch ends.verdict(nowMs: nowMs) {
        case .waiting:
            if ends.mine != nil, nowMs - endSentMs >= ArenaEndRules.resendMs { sendEnd() }
        case .noAnswer:
            guard live else { return }
            unconfirmed = true
            AppLog.log("arena \(matchID ?? ""): no end from \(opponent.name) after \(ArenaEndRules.giveUpMs) ms; mine \(String(describing: ends.mine))")
            lastResult = feedback(id: 0, text: "No result: lost the connection to \(opponent.name)", good: false, combo: false)
            finish(.draw, confirmed: false)
        case .decided(let outcome):
            AppLog.log("arena \(matchID ?? "") ends: mine \(String(describing: ends.mine)), theirs \(String(describing: ends.theirs)) → \(outcome.rawValue)")
            if ends.doubleKnockout {
                if outcome == .win {
                    hero.voidKnockout()
                    lastResult = feedback(id: 0, text: "Double knockout: \(opponent.name) went down first", good: true, combo: false)
                } else {
                    if let blow = koBlow { hero.voidBlow(damage: blow.damage, weakness: blow.weakness) }
                    lastHitTaken = feedback(id: 0, text: "Double knockout: you went down first", good: false, combo: false)
                }
            }
            self.opponent?.knockedOut = ends.theirs?.death != nil && outcome == .win
            // The replay only watches: a dispute is for the log and the `results` document, never for the screen.
            if let why = dispute { AppLog.log("arena \(matchID ?? "") DISPUTED: \(opponent.name)'s phone: \(why)") }
            unconfirmed = false
            finish(outcome, confirmed: true)
        }
    }

    /// `confirmed`: `outcome` comes from both ends (`resolve`); false = the "no result" this phone shows when their end
    /// never came (no prize code; replaced, record and all, if their end arrives later).
    private func finish(_ outcome: ArenaOutcome, confirmed: Bool) {
        guard let hero, let opponent, let matchID else { return }
        let first = phase == .live
        if !first { guard case .finished = phase else { return } }
        let mine = hero.snapshot(nowMs: nowMs)
        me = mine
        phase = .finished(outcome)
        if first, let sting = ArenaSting.cue(outcome) { SoundPlayer.shared.cue(sting) } // the first result only
        if first {
            // The streams stop shortly after the result, not at "Back to the lobby" (finishLingerMs says why the pause).
            lingerTask?.cancel()
            let finishedHub = hub
            lingerTask = Task { @MainActor [weak self] in
                try? await Task.sleep(nanoseconds: Self.finishLingerMs * 1_000_000)
                // Only this match's hub: a newer match (leave, then create or join within the pause) keeps its own.
                guard !Task.isCancelled, let self, case .finished = self.phase, self.matchID == matchID, self.hub === finishedHub
                else { return }
                self.stopStreams()
            }
        }
        if !resultsWritten || confirmed {
            resultsWritten = true
            // My own key in `results` only (conflict-free map merge).
            write(["_id": ["eventId": Self.eventID, "matchId": matchID], "status": "done",
                   "results": [playerID: ["placed": outcome == .win ? 1 : 2,
                                          "kos": outcome == .win && ends.theirs?.death != nil ? 1 : 0,
                                          "damage": hero.damageDealt, "weaknessHits": hero.weaknessHits, "confirmed": confirmed,
                                          // The replay check: did their whole log reach me, and what (if anything) didn't follow the rules.
                                          "verified": witness?.verified == true, "dispute": dispute]]])
            AppLog.log("arena \(matchID) finished: \(outcome.rawValue)\(confirmed ? "" : " (no result)"), dealt \(hero.damageDealt), weakness hits \(hero.weaknessHits), match clock \(smallerKey ? "mine" : "offset \(hub?.clockOffsetMs(opponent.peerKey).map(String.init) ?? "none") ms"), last stamp \(clock.last), replay \(witness?.verified == true ? "verified" : "not verified")\(dispute.map { ", DISPUTE: \($0)" } ?? ""), my log \(logSeq) entries")
            saveRecord(matchID: matchID, outcome: outcome, hpLeft: mine.hp, damage: hero.damageDealt, opponent: opponent, withClaim: confirmed)
        }
    }

    /// This phone's `arenaResults` record (one per match per side; the leaderboard joins the pair by match id) and its
    /// claim code: a fresh code per match, kept on this phone (`ClaimBook`); only its hash goes in the record. A bot
    /// (RR_AUTOPLAY) gets no code. Hashing and the write run off the main actor and never hold up the result screen.
    private func saveRecord(matchID: String, outcome: ArenaOutcome, hpLeft: Int, damage: Int, opponent: ArenaOpponent, withClaim: Bool) {
        guard let ditto else { return }
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        let event = eventNameProvider()
        let mySide = Stats.ArenaSide(heroId: heroID.isEmpty ? playerID : heroID, deviceCode: DeviceCode.current,
                                     characterName: playerName ?? "?", classId: classID, portraitId: portraitID)
        let theirSide = Stats.ArenaSide(heroId: opponentHeroID.isEmpty ? opponent.playerID : opponentHeroID,
                                        deviceCode: hub?.deviceCode(opponent.peerKey) ?? "", characterName: opponent.name,
                                        classId: opponent.classID, portraitId: opponent.portraitID)
        let bots = autoPlay || opponentBot
        let selfBot = autoPlay // read here, off the detached task
        var claim: LocalClaim?
        if !autoPlay, withClaim {
            claim = ClaimBook().addArena(matchId: matchID, heroId: mySide.heroId, characterName: mySide.characterName,
                                         classId: classID, portraitId: portraitID, eventName: event, outcome: outcome.rawValue,
                                         hpLeft: hpLeft, damage: damage, opponentName: opponent.name, atMs: now)
            lastClaim = claim
        }
        let code = claim?.code
        Task.detached {
            let start = DispatchTime.now().uptimeNanoseconds
            let hash = code.flatMap { Stats.ClaimCode.digest(of: $0) }
            if let code, let hash { ClaimHashes.shared.put(code, hash) } // the result screen shows the code once the record holds it
            if code != nil {
                AppLog.log("stats: claim code hashed in \(String(format: "%.1f", Double(DispatchTime.now().uptimeNanoseconds - start) / 1_000_000)) ms")
            }
            let record = Stats.ArenaRecord(matchId: matchID, playedAtMs: now, eventName: event, me: mySide, opponent: theirSide,
                                           outcome: outcome, hpLeft: hpLeft, damageDealt: damage, hasBots: bots, codeHash: hash, selfBot: selfBot)
            StatsSync.write(record.writeDocument, into: Stats.Collections.arenaResults, ditto: ditto,
                            label: "\(matchID)/\(mySide.heroId) (\(outcome.rawValue)\(bots ? ", bots" : "")\(hash == nil ? ", no code" : ""))")
        }
    }

    private func handle(_ message: HubMessage) {
        guard let hub, var opponent, message.peerKey == opponent.peerKey else { return }
        switch message.envelope.body {
        case .arenaHello(let hello):
            guard hello.matchID == matchID else { return }
            guard ArenaLobbyRules.sameProtocol(theirs: Int(hello.protocolVersion), mine: Int(StreamHub.protocolVersion)) else {
                refuseProtocol(String(hello.protocolVersion)); return
            }
            if !hello.heroID.isEmpty { opponentHeroID = hello.heroID }
            opponentBot = hello.botMode
            // Accepting side answers on the same topic so both know the pair is up.
            if message.topic == .ctrl, let provider, let ditto,
               !provider.iConnect(myPeerKey: ditto.presence.graph.localPeer.peerKey, theirPeerKey: opponent.peerKey) {
                hub.send(arenaHello(), to: opponent.peerKey, on: .ctrl)
            }
            if message.topic == .ctrl { beginCountdown() }
        case .arenaStart(let msg):
            onArenaStart(msg)
        case .arenaState(let s):
            opponent.hp = Int(s.hp)
            opponent.maxHp = max(1, Int(s.maxHp))
            opponent.powerTenths = Int(s.powerTenths)
            opponent.glow = RaidElement(proto: s.glow)
            opponent.knockedOut = s.knockedOut
            opponent.shielded = s.shielded
            opponent.effects = String(s.effects.prefix(96))
            self.opponent = opponent
        case .arenaAim(let aim):
            opponent.incomingCard = aim.cardID
            opponent.incomingAt = aim.cardID == 0 ? .distantPast : Date()
            self.opponent = opponent
        case .arenaCast(let cast):
            guard let hero else { return }
            if seenCasts.contains(cast.castID) { return } // reliable isn't once-only
            seenCasts.append(cast.castID)
            if seenCasts.count > 64 { seenCasts.removeFirst() }
            let t = nowMs
            // Their log entry first, also after my hero's match is over (nothing lands any more, but their log goes on).
            witness?.theyCast(seq: cast.logSeq, atMs: Int64(cast.atMs), castID: cast.castID, cardWireID: cast.cardID, localMs: t)
            guard phase == .live, ends.mine == nil else { return }
            // Hear the cast's stamp: everything I stamp from here on (my knockout too) is later than it.
            if cast.hasHlc {
                let matchNow = matchNowMs
                _ = clock.merge(Hlc.fromWire(ms: cast.hlc.ms, counter: cast.hlc.counter)
                    .within(nowMs: matchNow, windowMs: ArenaEndRules.stampWindowMs), nowMs: matchNow)
            }
            let hit = hero.receiveHit(cardWireID: cast.cardID, multiplier: cast.multiplier, nowMs: t)
            witness?.iAnswered(theirCastID: cast.castID, damage: hit.damage, weakness: hit.weakness, reflected: hit.reflected, localMs: t)
            logSeq &+= 1
            var e = RREnvelope()
            e.arenaHit.castID = cast.castID
            e.arenaHit.hpChange = -Int32(clamping: hit.damage)
            e.arenaHit.weakness = hit.weakness
            e.arenaHit.knockedOut = hit.knockedOut
            e.arenaHit.blocked = hit.blocked
            e.arenaHit.reflected = UInt32(clamping: hit.reflected)
            e.arenaHit.atMs = UInt32(clamping: t - heroStartMs)
            e.arenaHit.logSeq = logSeq
            hub.send(e, to: opponent.peerKey, on: .ctrl)
            let name = catalog?.card(cast.cardID)?.name ?? "a card"
            let text = hit.blocked ? "Blocked \(opponent.name)'s \(name)!"
                : "\(opponent.name) hit you with \(name): \(NumberText.grouped(hit.damage))\(hit.weakness ? " · WEAKNESS" : "")\(hit.reflected > 0 ? " · reflected \(hit.reflected)" : "")"
            lastHitTaken = feedback(id: cast.castID, text: text, good: hit.blocked, combo: hit.weakness)
            fxTheirCast(catalog?.card(cast.cardID), hit)
            Haptics.hit(heavy: hit.weakness)
            if hit.knockedOut { endMine(dead: true); resolve() }
        case .arenaHit(let msg):
            guard let hero else { return }
            let card = pending.removeValue(forKey: msg.castID)
            let t = nowMs
            // What my hit did, as their phone reports it (the replay checks the report and only notes a difference);
            // then count it, as one log entry.
            let hit = ArenaHitResult(damage: Int(-msg.hpChange), weakness: msg.weakness, knockedOut: msg.knockedOut,
                                     blocked: msg.blocked, reflected: Int(msg.reflected))
            _ = witness?.theyTook(seq: msg.logSeq, atMs: Int64(msg.atMs), myCastID: msg.castID, claimed: hit, localMs: t)
            hero.recordHit(cardWireID: card?.wireID ?? 0, damage: hit.damage, weakness: hit.weakness, reflected: hit.reflected, nowMs: t)
            // After my end my log is closed: the blow still counts in my totals, but nothing changes my hero's end.
            if ends.mine == nil {
                logSeq &+= 1
                var note = RREnvelope()
                note.arenaNote.logSeq = logSeq
                note.arenaNote.atMs = UInt32(clamping: t - heroStartMs)
                note.arenaNote.castID = msg.castID
                hub.send(note, to: opponent.peerKey, on: .ctrl)
            }
            me = hero.snapshot(nowMs: nowMs)
            let text = hit.blocked ? "\(card?.name ?? "Cast"): blocked!"
                : "\(card?.name ?? "Cast") \(NumberText.grouped(hit.damage))\(hit.weakness ? " · WEAKNESS ×3" : "")\(hit.reflected > 0 ? " · \(hit.reflected) reflected back" : "")\(hit.knockedOut ? " · KO!" : "")"
            lastResult = feedback(id: msg.castID, text: text, good: !hit.blocked, combo: hit.weakness)
            fxMyHit(card, hit)
            if hit.knockedOut {
                if hit.damage > 0 { koBlow = (hit.damage, hit.weakness) }
                opponent.knockedOut = true
                self.opponent = opponent
            }
            if me?.knockedOut == true { resolve() } // a reflected hit may have knocked me out
        case .arenaNote(let note):
            // Their log: a card they cast on themselves, or the moment they counted my answer to their cast.
            if note.cardID != 0 {
                witness?.theyCast(seq: note.logSeq, atMs: Int64(note.atMs), castID: 0, cardWireID: note.cardID, localMs: nowMs)
                fxTheirSelfCast(note.cardID)
            } else {
                witness?.theyRecorded(seq: note.logSeq, atMs: Int64(note.atMs), theirCastID: note.castID, localMs: nowMs)
            }
        case .arenaKo(let msg):
            // How the match ended for their hero, as their phone claims it: knocked out at a stamp (never later than
            // now), or standing with an HP share.
            let death: Hlc? = !msg.standing && msg.hasHlc
                ? Hlc.fromWire(ms: msg.hlc.ms, counter: msg.hlc.counter).noLaterThan(nowMs: matchNowMs, windowMs: ArenaEndRules.stampWindowMs)
                : nil
            theyEnded(ArenaEnd(death: death, hpPerMille: death == nil ? Int(min(msg.hpPerMille, 1000)) : 0),
                      atMs: Int64(msg.atMs), logSeq: msg.logSeq, fromStream: true)
        default:
            break
        }
    }

    // MARK: Casting and aiming

    public func cast(_ card: RaidCard) {
        guard let hub, let hero, let opponent, phase == .live, ends.mine == nil else { return } // my hero's match may be over
        let t = nowMs
        switch hero.prepareCast(cardWireID: card.wireID, nowMs: t) {
        case .ok where !hero.sendsToOpponent(cardWireID: card.wireID):
            // Shields, dodges, taunts and heals land on me: a log entry, so the other phone can replay them.
            logSeq &+= 1
            var note = RREnvelope()
            note.arenaNote.logSeq = logSeq
            note.arenaNote.atMs = UInt32(clamping: t - heroStartMs)
            note.arenaNote.cardID = card.wireID
            hub.send(note, to: opponent.peerKey, on: .ctrl)
            me = hero.snapshot(nowMs: nowMs)
            lastResult = feedback(id: 0, text: "\(card.name)!", good: true, combo: false)
            fxSelfCast(card)
        case .ok:
            let id = nextCastID
            nextCastID &+= 1
            logSeq &+= 1
            var e = RREnvelope()
            e.arenaCast.castID = id
            e.arenaCast.cardID = card.wireID
            e.arenaCast.multiplier = 1.0
            let stamp = clock.tick(nowMs: matchNowMs)
            e.arenaCast.hlc.ms = stamp.wire.ms
            e.arenaCast.hlc.counter = stamp.wire.counter
            e.arenaCast.atMs = UInt32(clamping: t - heroStartMs)
            e.arenaCast.logSeq = logSeq
            witness?.iCast(castID: id, cardWireID: card.wireID, multiplier: 1.0, localMs: t)
            if hub.send(e, to: opponent.peerKey, on: .ctrl) { pending[id] = card }
            me = hero.snapshot(nowMs: nowMs)
            fxMyCast(card)
        case .noPower:
            lastResult = feedback(id: 0, text: "\(card.name): not enough power", good: false, combo: false)
            fxNoPower(card)
        default:
            let reason = hero.refusal(cardWireID: card.wireID, nowMs: t) ?? "Card unavailable"
            lastResult = feedback(id: 0, text: "\(card.name): \(reason)", good: false, combo: false)
        }
    }

    // MARK: Effect inputs (Task 8)

    /// My card cast at the opponent: the bolt leaves now.
    func fxMyCast(_ card: RaidCard) { fxInputs = fx.myCast(fxInputs, card: card.fx) }

    /// What my cast did, as the opponent's phone reports it (`card` nil: a cast this phone no longer knows).
    func fxMyHit(_ card: RaidCard?, _ hit: ArenaHitResult) {
        fxInputs = fx.myHit(fxInputs, card: card?.fx, damage: hit.damage, weakness: hit.weakness, blocked: hit.blocked,
                            knockedOut: hit.knockedOut, reflected: hit.reflected)
    }

    /// The opponent's card at me, and what it did here.
    func fxTheirCast(_ card: RaidCard?, _ hit: ArenaHitResult) {
        fxInputs = fx.theirCast(fxInputs, card: card?.fx, damage: hit.damage, weakness: hit.weakness, blocked: hit.blocked,
                                knockedOut: hit.knockedOut, reflected: hit.reflected)
    }

    /// A card I cast on myself: a shield, a heal of its share of my max HP, or its name.
    func fxSelfCast(_ card: RaidCard) { fxInputs = fx.selfCast(fxInputs, card: card.fx, maxHp: me?.maxHp ?? 1) }

    /// A card the opponent cast on themselves (their ArenaNote): a shield, a heal of its share of their max HP, or its name.
    /// Kotlin twin: the `arena_note` handler.
    func fxTheirSelfCast(_ cardID: UInt32) {
        guard let card = catalog?.card(cardID) else { return }
        fxInputs = fx.theirSelfCast(fxInputs, card: card.fx, maxHp: opponent?.maxHp ?? 1)
    }

    /// `slot`'s knockout state changed (the `me` and `opponent` observers): a knockout no input reported becomes one
    /// `.knockOut` input (`ArenaKoLatch`). Kotlin twin: `ArenaKoLatch.withKnockOuts`, on every state change.
    func fxKnockOutEdge(_ slot: Int, was: Bool, now: Bool) {
        if let list = koLatch.edge(fxInputs, fx: &fx, slot: slot, was: was, now: now) { fxInputs = list }
    }

    /// A card I couldn't afford.
    func fxNoPower(_ card: RaidCard) { fxInputs = fx.noPower(fxInputs, card: card.fx) }

    /// While a card is dragged at the opponent; progress 0…1 (how far up).
    public func aim(card: UInt32, progress: Double) {
        aimCard = card
        aimProgress = Float(min(max(progress, 0), 1))
    }

    public func endAim() {
        aimCard = 0
        stopsToSend = 3
    }

    public var incomingWarning: RaidCard? {
        guard let o = opponent, o.incomingCard != 0, Date().timeIntervalSince(o.incomingAt) < 0.5 else { return nil }
        return catalog?.card(o.incomingCard)
    }

    /// The match clock on screen, on the hero clock like the time limit (`nowMs - heroStartMs`, `tickLive`), so the two
    /// always agree. `liveSince` only says the duel (or the mock) has started.
    public var secondsLeft: Int {
        guard liveSince != nil, let provider else { return 0 }
        return ArenaStartClock.secondsLeft(matchMs: provider.matchMs, elapsedMs: nowMs - heroStartMs)
    }

    private func autoPlayTick(_ mine: ArenaHeroSnapshot) {
        guard autoPlay, let catalog, let opponent, Date().timeIntervalSince(lastAutoCast) > 1.5 else { return }
        // The shared ArenaBot (the same choice as Kotlin's ArenaClient and ArenaSim), one per match.
        if bot == nil { bot = provider?.makeBot() }
        let available = mine.hand.filter { hero?.acceptsRegen(cardWireID: $0) == true }
        guard let wireID = bot?.pick(hand: available, powerMilli: mine.powerMilli, hpPerMille: mine.hpPerMille,
                                     shielded: mine.shielded, opponentGlow: opponent.glow),
              let pick = catalog.card(wireID) else { return }
        lastAutoCast = Date()
        aim(card: pick.wireID, progress: 1)
        cast(pick)
        endAim()
    }

    // MARK: Look-only 2v2 mock

    /// The `RR_ARENA_MOCK=2v2` test switch (for one launch, never saved; Android `--es arenaMock 2v2`): the duel screen at
    /// once with static mock state, for looking at only: opponents Vex and Mara, teammate Gorin, and you. Your hand is
    /// your class's real Arena deck (`ArenaHero`, through the rules provider). No networking: casts and aims go nowhere
    /// (`cast` needs a stream hub). Power and HP tick every 100 ms so it looks alive, until `leave` stops the ticker.
    /// Needs `attach` first (the catalog and rules). Kotlin twin: `ArenaMock` / `ArenaClient.startMock`.
    public func startMock(_ kind: String, classID: String) {
        guard kind == "2v2", let provider, let catalog, phase == .lobby else { return }
        mockTicker?.cancel()
        let snap = provider.makeHero(classID: catalog.heroClass(classID)?.id ?? catalog.classes.first?.id ?? classID, startMs: nowMs)
            .snapshot(nowMs: nowMs)
        let smite = catalog.cards.first { $0.name == "Smite" }?.name ?? "Smite"
        // Each member's max HP is its class's PvP HP (balance `arenaHp`, via the shared ArenaHero), HP at the same share.
        let hp = { (id: String) in provider.makeHero(classID: id, startMs: self.nowMs).snapshot(nowMs: self.nowMs).maxHp }
        let vex = hp("mage"), mara = hp("warrior"), gorin = hp("cleric")
        mock = true
        seed = ArenaStage.all.firstIndex { $0.id == "lava_bridge" } ?? 0
        liveSince = Date()
        heroStartMs = nowMs // the match clock (`secondsLeft`) counts on the hero clock, as in a real duel
        opponent = ArenaOpponent(playerID: "mock-vex", peerKey: "", name: "Vex", classID: "mage", portraitID: 3,
                                 hp: vex * 196 / 300, maxHp: vex, glow: .poison)
        otherOpponents = [ArenaOpponent(playerID: "mock-mara", peerKey: "", name: "Mara", classID: "warrior", portraitID: 6,
                                        hp: mara * 288 / 360, maxHp: mara, shielded: true)]
        teammates = [ArenaTeammate(name: "Gorin", classID: "cleric", portraitID: 9, hp: gorin * 231 / 300, maxHp: gorin, powerMilli: 6_200)]
        me = ArenaHeroSnapshot(hp: snap.maxHp * 7 / 8, maxHp: snap.maxHp, powerMilli: 4_400, hand: snap.hand, weakness: snap.weakness,
                               glowing: snap.glowing, knockedOut: false, hpPerMille: 875, shielded: snap.shielded)
        lastResult = feedback(id: 0, text: "Gorin hit Vex with \(smite): 12", good: true, combo: false)
        phase = .live
        let matchMs = Double(provider.matchMs) / 1000
        mockTicker = Task { @MainActor [weak self] in
            var step = 0
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 100_000_000)
                guard !Task.isCancelled, let self, self.mock else { return }
                step += 1
                self.mockTick(step: step, matchSeconds: matchMs)
            }
        }
    }

    /// One 100 ms step of the mock: power regenerates and wraps (so the gauge keeps filling), HP drifts a little, and
    /// the match clock starts over before it runs out (the mock never ends). Kotlin twin: `ArenaMock.tick`.
    private func mockTick(step: Int, matchSeconds: Double) {
        let max = (catalog?.powerMax ?? 10) * 1000
        if liveSince != nil, Double(nowMs - heroStartMs) / 1000 > matchSeconds - 5 { liveSince = Date(); heroStartMs = nowMs }
        if let m = me {
            me = ArenaHeroSnapshot(hp: m.hp, maxHp: m.maxHp, powerMilli: (m.powerMilli + 60) % (max + 1), hand: m.hand, weakness: m.weakness,
                                   glowing: m.glowing, knockedOut: m.knockedOut, hpPerMille: m.hpPerMille, shielded: m.shielded,
                                   reflecting: m.reflecting, poisoned: m.poisoned, marked: m.marked, effects: m.effects)
        }
        teammates = teammates.map { var t = $0; t.powerMilli = (t.powerMilli + 45) % (max + 1); return t }
        if step % 30 == 0, var o = opponent { o.hp = o.hp > 60 ? o.hp - 12 : o.maxHp; opponent = o }
    }
}
