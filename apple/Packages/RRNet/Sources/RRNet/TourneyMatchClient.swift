@_spi(PreviewDataStreams) import DittoSwift
import Foundation
import Observation
import RRProto
import RRFormat

/// The phone's side of a host-run PvP Tournament match (phase 4, 1v1): a thin shell over the pure
/// `TourneyMatchClientCore` (RRFormat, unit tested), which decides every message and step. This class adds the
/// `.player` `StreamHub` to the host, a 100 ms ticker, the bot for `RR_AUTOPLAY=1`, and the duel screen's model
/// (`DuelModel`), so the Arena's duel screen draws the match.
///
/// - The hub exists only while `TournamentClient` has this phone's match called or live (`ladder.up`, on the tournament
///   screen) and is closed by `stop()`. A player hub only connects (it never binds a topic), so it can't collide with
///   another hub's binding; the Raid's `TableClient` hub is disconnected whenever the tournament screen shows (the screen
///   is the Raid's while at a table), and an Arena match keeps the Arena screen (`MainMenu.screen`).
/// - Every new stream says `TourneyHello` first (`helloProvider`), so a dropped stream that reconnects says hello again
///   with the same player id and the host gives the same slot back (Review Focus 5).
/// - Without Ditto (it failed to start) the screen stays on the connecting line and the hub is tried again every 2 s.
/// Android twin: android/net `TourneyMatchClient` (Task 7).
///
/// Phase 5, watching (Decisions 2, 6, 7): `watch` runs the same hub in the core's watch mode (`watching`), and the duel
/// screen draws the watched match read-only: side A (slot 0) in the party card, side B as the opponent, names and
/// portraits from this phone's copy of the tournament document (`seatLookup`), matched by slot. `start` (my match is
/// called) switches the running hub to fighter mode with a new hello; `stop` (STOP WATCHING, Back) closes it, and the host
/// frees the spectator place once its peer snapshot drops the stream (up to `snapshotGraceMs`, 3 s, after a welcome).
@MainActor
@Observable
public final class TourneyMatchClient: DuelModel {
    public typealias Step = TourneyMatchStep

    /// The decisions (observable: the screen follows its step and state).
    public let core: TourneyMatchClientCore
    public var step: Step { core.step }
    /// Started and not stopped: this phone's match is on screen.
    public private(set) var running = false
    /// Phase 5: watching a tournament's matches (`watch`), until `start`, `stop`.
    public private(set) var watching = false
    public private(set) var hub: StreamHub?
    public private(set) var tournamentID: String?
    public private(set) var hostPeerKey: String?
    /// The match's seats with names and portraits (from the document, `TourneyPhoneRules.match`).
    public var seatInfo: TourneyPhoneMatch?
    /// The duel's "Starting in {n}" (shared `PhoneText.startingIn`).
    public var startingIn: String?

    @ObservationIgnored public var catalog: RaidCatalog?
    /// Arena HP before the first state, and the bot for `RR_AUTOPLAY=1`.
    @ObservationIgnored public var provider: ArenaRulesProvider?
    /// The claim code hash for `TourneyHello.code_hash` (hex, logged only by the host: Decision 9).
    @ObservationIgnored public var codeHash: () -> String = { "" }
    /// The result has been on screen long enough: the ladder shows again.
    @ObservationIgnored public var onDone: (() -> Void)?
    /// Decision 12: a class's full HP in a tournament match (`Balance.forTournament()`), shown before the first State.
    @ObservationIgnored public var fullHp: ((String) -> Int)?
    /// Phase 5: the fixed words (the watched row, "{name} wins!", the replay line).
    @ObservationIgnored public var text: TourneyPhoneText?
    /// Phase 5: the shared hit line (`TourneyPhoneRules.watchLine`).
    @ObservationIgnored public var hitLine: ((TourneyWatchHit, _ caster: String, _ target: String, _ card: String) -> String)?
    /// Phase 5: the watched match's seats from the document (`TourneyPhoneRules.match`), by tournament and match id.
    @ObservationIgnored public var seatLookup: ((_ tournamentID: String, _ matchID: String) -> TourneyPhoneMatch?)?
    /// Phase 5: the watched feed's phase changed (the tournament client checks whether the tournament is over).
    @ObservationIgnored public var onWatchChange: (() -> Void)?
    /// The match id `seatInfo` was looked up for while watching.
    @ObservationIgnored private var seatInfoFor: String?
    @ObservationIgnored private var lastWatchPhase: TourneyWatchPhase?
    @ObservationIgnored private var lastWatchStep: Step?

    @ObservationIgnored private var bootstrap: DittoBootstrap?
    @ObservationIgnored private let helloBox = TourneyHelloBox()
    @ObservationIgnored private let sendBox = TourneySendBox()
    @ObservationIgnored private var consumer: Task<Void, Never>?
    @ObservationIgnored private var ticker: Task<Void, Never>?
    @ObservationIgnored private var bot: ArenaBotRules?
    @ObservationIgnored private var lastHubTryMs: Int64 = 0
    @ObservationIgnored private var hitSeen = 0
    /// `RR_AUTOPLAY=1` (test runs, this launch): the fighter casts with the shared ArenaBot, at most every 1.5 s.
    @ObservationIgnored public let autoPlay = ProcessInfo.processInfo.environment["RR_AUTOPLAY"] == "1"

    public init() {
        let box = sendBox
        core = TourneyMatchClientCore(send: { e, live in box.send?(e, live) }, now: { StreamHub.nowMs() },
                                      log: { AppLog.log($0) }, protocolVersion: StreamHub.protocolVersion)
        box.send = { [weak self] e, live in self?.sendNow(e, live: live) }
    }

    public func attach(bootstrap: DittoBootstrap) { self.bootstrap = bootstrap }

    // MARK: - Start and stop

    /// This phone's match is called or live. The same match again changes nothing; a new match id says hello again;
    /// a new host peer key (a relaunched host) reconnects.
    public func start(tournamentID: String, matchID: String, hostPeerKey: String, playerID: Data, heroID: String) {
        let wasWatching = watching
        if wasWatching {
            AppLog.log("tourney match (phone): YOU'RE UP in \(matchID) while watching: fighter on the same hub")
        } else if !running {
            AppLog.log("tourney match (phone): YOU'RE UP in \(matchID): connecting to the host")
        }
        watching = false
        seatInfoFor = nil
        lastWatchPhase = nil
        lastWatchStep = nil
        running = true
        if wasWatching || matchID != core.matchID || tournamentID != self.tournamentID {
            bot = autoPlay ? provider?.makeBot() : nil
            hitSeen = 0
        }
        self.tournamentID = tournamentID
        if autoPlay {
            core.autoPick = { [weak self] me, glow in
                guard let bot = self?.bot else { return nil }
                let hp = me.maxHp > 0 ? me.hp * 1000 / me.maxHp : 0
                return bot.pick(hand: me.hand.map { UInt32(clamping: $0) }, powerMilli: me.powerMilli, hpPerMille: hp,
                                shielded: me.shielded, opponentGlow: glow.flatMap(RaidElement.init(rawValue:))).map { Int($0) }
            }
        }
        let hash = TourneyMatchClientCore.helloCodeHash(autoPlay: autoPlay, hex: codeHash())
        core.start(tournamentID: tournamentID, matchID: matchID, playerID: playerID, heroID: heroID, codeHash: hash, botMode: autoPlay)
        helloBox.set(core.helloEnvelope)
        connect(hostPeerKey)
    }

    /// Phase 5, WATCH: watch `tournamentID`'s matches through its host, read-only. Called again for the same tournament
    /// it changes nothing (a new host peer key reconnects). Ignored while this phone's own match runs.
    public func watch(tournamentID: String, hostPeerKey: String, playerID: Data, heroID: String) {
        guard !running else { return }
        if !watching || tournamentID != self.tournamentID {
            AppLog.log("tourney match (phone): WATCH \(tournamentID): connecting to the host as a spectator")
            seatInfo = nil
            seatInfoFor = nil
            lastWatchPhase = nil
            lastWatchStep = nil
            hitSeen = 0
        }
        watching = true
        self.tournamentID = tournamentID
        let hash = TourneyMatchClientCore.helloCodeHash(autoPlay: autoPlay, hex: codeHash())
        core.watch(tournamentID: tournamentID, playerID: playerID, heroID: heroID, codeHash: hash)
        helloBox.set(core.helloEnvelope)
        connect(hostPeerKey)
    }

    /// The hub to the host (a new peer key reconnects) and the ticker.
    private func connect(_ hostPeerKey: String) {
        if hostPeerKey != self.hostPeerKey {
            self.hostPeerKey = hostPeerKey
            hub?.connect(to: hostPeerKey)
        }
        ensureHub()
        if ticker == nil {
            ticker = Task { [weak self] in
                while !Task.isCancelled {
                    try? await Task.sleep(nanoseconds: 100_000_000)
                    guard let self else { return } // the client is gone: so is its loop
                    self.tick()
                }
            }
        }
    }

    /// Phase 6 (Decision 7): the result of my last match changed in the document after this client stopped
    /// (`TourneyMatchGate.correction`): it shows again on the match card for `resultMs`, from the document, with no hub
    /// (nothing is sent), then the ladder. `shown` is what was shown before; `seats` names the opponent.
    public func showCorrected(_ shown: TourneyMatchGate.Shown, result: TourneyResult, seats: TourneyPhoneMatch?) {
        guard !running, !watching, let mySlot = shown.mySlot else { return }
        // Never a hub: `hostPeerKey` stays nil, so the ticker's `ensureHub` has no host to open one to.
        hostPeerKey = nil
        running = true
        seatInfo = seats
        tournamentID = shown.match.tournamentID
        self.shown = nil
        core.showCorrected(tournamentID: shown.match.tournamentID, matchID: shown.match.matchID, mySlot: mySlot,
                           results: shown.results, result: result)
        if ticker == nil {
            ticker = Task { [weak self] in
                while !Task.isCancelled {
                    try? await Task.sleep(nanoseconds: 100_000_000)
                    guard let self else { return }
                    self.tick()
                }
            }
        }
    }

    /// The match is over and shown, the tournament was cancelled or is done, the tournament screen went away, or STOP
    /// WATCHING / Back (the hub closes; the host frees the spectator place once its peer snapshot drops the stream, up to
    /// `snapshotGraceMs` (3 s) after a fresh welcome).
    public func stop() {
        guard running || watching else { return }
        AppLog.log(watching ? "tourney match (phone): stopped watching \(tournamentID ?? "")"
                            : "tourney match (phone): stopped \(core.matchID ?? "")")
        running = false
        watching = false
        seatInfoFor = nil
        lastWatchPhase = nil
        lastWatchStep = nil
        core.stop()
        ticker?.cancel(); ticker = nil
        consumer?.cancel(); consumer = nil
        hub?.close(); hub = nil
        hostPeerKey = nil
        tournamentID = nil
        bot = nil
        seatInfo = nil
    }

    /// FINISHED or REPLAY is on screen (`TournamentClient` keeps the match client while the ladder no longer says up).
    public var showingResult: Bool { core.showingResult }

    /// The match this client runs now (`TourneyMatchGate`).
    public var runningMatch: TourneyMatchGate.Match? {
        guard running, let tid = tournamentID, let mid = core.matchID else { return nil }
        return TourneyMatchGate.Match(tournamentID: tid, matchID: mid)
    }
    /// The last match whose FINISHED result was shown to its end: not shown again while the document lags, until the
    /// document calls it again after it was live (`TourneyMatchGate.shownAfter`, applied by `TournamentClient`).
    @ObservationIgnored public var shown: TourneyMatchGate.Shown?

    private func ensureHub() {
        guard hub == nil, running || watching, let host = hostPeerKey else { return }
        lastHubTryMs = StreamHub.nowMs()
        guard let ditto = bootstrap?.ditto else {
            AppLog.log("tourney match (phone): Ditto isn't running; still connecting (tried again in 2 s)", level: .error)
            return
        }
        let hub = StreamHub(ditto: ditto, role: .player)
        let box = helloBox
        hub.helloProvider = { _ in box.get() }
        self.hub = hub
        consumer = Task { [weak self] in
            for await message in hub.messages { self?.handle(message) }
        }
        hub.connect(to: host)
    }

    private func handle(_ message: HubMessage) {
        guard message.peerKey == hostPeerKey else { return }
        core.receive(message.envelope, live: message.topic == .live)
        if let hit = core.lastHitTaken, hit.seq != hitSeen {
            hitSeen = hit.seq
            Haptics.hit(heavy: hit.weakness)
        }
    }

    private func sendNow(_ envelope: RREnvelope, live: Bool) {
        guard let hub, let host = hostPeerKey else { return }
        hub.send(envelope, to: host, on: live ? .live : .ctrl)
    }

    private func tick() {
        guard running || watching else { return }
        if hub == nil, StreamHub.nowMs() - lastHubTryMs >= 2_000 { ensureHub() }
        if let hub, let host = hostPeerKey {
            core.link(ctrlOpen: hub.state.peers.first { $0.peerKey == host }?.openTopics.contains(.ctrl) ?? false)
        }
        core.tick()
        if watching {
            refreshWatchedSeats()
            // A phase or step change (the host's silence drops the step) lets the tournament client decide again.
            let phase = core.feed?.phase
            if phase != lastWatchPhase || core.step != lastWatchStep {
                lastWatchPhase = phase
                lastWatchStep = core.step
                onWatchChange?()
            }
            return
        }
        if core.resultDone {
            // Phase 6: what was shown goes with the memory, so a later change in the document shows again.
            if let tid = tournamentID, let mid = core.matchID {
                shown = TourneyMatchGate.Shown(match: TourneyMatchGate.Match(tournamentID: tid, matchID: mid), mySlot: core.mySlot,
                                               results: core.results)
            }
            stop()
            onDone?()
        }
    }

    /// The watched match's names and portraits come from the document; looked up again while missing (the document
    /// can lag the host's CALLED).
    private func refreshWatchedSeats() {
        guard let tid = tournamentID, let mid = core.feed?.matchID, !mid.isEmpty else { return }
        guard mid != seatInfoFor || seatInfo == nil else { return }
        let found = seatLookup?(tid, mid)
        if found != seatInfo { seatInfo = found }
        seatInfoFor = found == nil ? nil : mid
    }

    // MARK: - DuelModel

    public var isLive: Bool { watching ? core.feed?.phase == .live : core.step == .live }

    public var countdownUntil: Date? {
        if watching {
            guard core.feed?.phase == .countdown, let end = core.countdownEndsAtMs else { return nil }
            return Date(timeIntervalSinceNow: Double(end - StreamHub.nowMs()) / 1000)
        }
        guard case .countdown = core.step, let end = core.countdownEndsAtMs else { return nil }
        return Date(timeIntervalSinceNow: Double(end - StreamHub.nowMs()) / 1000)
    }

    public var countdownLine: String? { startingIn }

    /// Watching: side A (slot 0) is the party card, side B (slot 1) the opponent.
    private var mySeat: TourneyMatchSeat? { (watching ? 0 : core.mySlot).flatMap(seat) }
    private var theirSeat: TourneyMatchSeat? { (watching ? 1 : core.opponentSlot).flatMap(seat) }
    private func seat(_ slot: Int) -> TourneyMatchSeat? { seatInfo?.seats.first { $0.slot == slot } }

    /// A class's HP before the first state arrives (the countdown): the tournament's numbers (Decision 12), else the Arena's.
    private func fullHp(_ classID: String) -> Int {
        fullHp?(classID) ?? provider?.makeHero(classID: classID, startMs: 0).snapshot(nowMs: 0).maxHp ?? 1
    }

    /// My hero (fighting) or side A's (watching).
    private var partyHero: TourneyHeroSnapshot? { watching ? core.feed?.heroes[0] : core.me }
    private var opponentHero: TourneyHeroSnapshot? { watching ? core.feed?.heroes[1] : core.opponent }

    public var me: ArenaHeroSnapshot? {
        if watching { guard mySeat != nil else { return nil } } else { guard core.mySlot != nil else { return nil } }
        guard let h = partyHero else {
            let hp = fullHp(mySeat?.heroClass ?? "warrior")
            return ArenaHeroSnapshot(hp: hp, maxHp: hp, powerMilli: 0, hand: [], weakness: .physical, glowing: false, knockedOut: false,
                                     hpPerMille: 1000)
        }
        return ArenaHeroSnapshot(hp: h.hp, maxHp: h.maxHp, powerMilli: h.powerMilli, hand: h.hand.map { UInt32(clamping: $0) },
                                 weakness: RaidElement(rawValue: h.weakness) ?? .physical, glowing: h.glowing, knockedOut: h.knockedOut,
                                 hpPerMille: h.maxHp > 0 ? h.hp * 1000 / h.maxHp : 0, shielded: h.shielded, reflecting: h.reflecting,
                                 poisoned: h.poisoned, marked: h.marked)
    }

    public var opponent: ArenaOpponent? {
        guard let seat = theirSeat else { return nil }
        let h = opponentHero
        let full = h == nil ? fullHp(seat.heroClass) : 0
        return ArenaOpponent(playerID: seat.playerId, peerKey: "", name: seat.name, classID: seat.heroClass,
                             portraitID: seatInfo?.portraits[seat.playerId] ?? 1, hp: h?.hp ?? full, maxHp: max(1, h?.maxHp ?? full),
                             powerTenths: 0, glow: h.flatMap { $0.glowing ? RaidElement(rawValue: $0.weakness) : nil },
                             knockedOut: h?.knockedOut ?? false, shielded: h?.shielded ?? false,
                             incomingCard: watching ? 0 : UInt32(clamping: core.incomingCard),
                             incomingAt: watching || core.incomingCard == 0 ? .distantPast
                                : Date(timeIntervalSinceNow: -Double(StreamHub.nowMs() - core.incomingAtMs) / 1000))
    }

    public var otherOpponents: [ArenaOpponent] { [] }
    public var teammates: [ArenaTeammate] { [] }

    public var lastHitTaken: CastFeedback? { watching ? nil : core.lastHitTaken.map(feedback) }
    public var lastResult: CastFeedback? { watching ? nil : core.lastResult.map(feedback) }

    /// The Message card's line, worded as the Arena's (`ArenaClient.handle` / `cast`).
    private func feedback(_ f: TourneyClientFeedback) -> CastFeedback {
        let card = catalog?.card(UInt32(clamping: f.card))?.name ?? "a card"
        let them = theirSeat?.name ?? "Your opponent"
        let text: String
        var good = true
        switch f.kind {
        case .hitTaken where f.poison:
            text = "Poison: \(NumberText.grouped(f.damage))"
            good = false
        case .hitTaken:
            text = f.blocked ? "Blocked \(them)'s \(card)!"
                : "\(them) hit you with \(card): \(NumberText.grouped(f.damage))\(f.weakness ? " · WEAKNESS" : "")\(f.reflected ? " · reflected" : "")"
            good = f.blocked
        case .myHit:
            text = f.blocked ? "\(card): blocked!"
                : "\(card) \(NumberText.grouped(f.damage))\(f.weakness ? " · WEAKNESS ×3" : "")\(f.reflected ? " · reflected back" : "")\(f.knockedOut ? " · KO!" : "")"
            good = !f.blocked
        case .selfCast:
            text = "\(card)!"
        case .refused(let status):
            text = status == .noPower ? "\(card): not enough power" : "\(card): not now"
            good = false
        }
        return CastFeedback(id: UInt32(clamping: f.seq), text: text, good: good, combo: f.weakness, seq: f.seq)
    }

    public var secondsLeft: Int { core.secondsLeft }

    public var stage: ArenaStage { ArenaStage.forOverride(core.stageID) ?? ArenaStage.forSeed(0) }

    public var catalogCards: RaidCatalog? { catalog }

    public var incomingWarning: RaidCard? {
        guard !watching, core.incomingCard != 0, StreamHub.nowMs() - core.incomingAtMs < 600 else { return nil }
        return catalog?.card(UInt32(clamping: core.incomingCard))
    }

    public var playerName: String? { mySeat?.name }

    public var spectating: Bool { watching }

    /// A watched hero by slot: its frozen hero name, else its class's name (`PlayerLabel.name`, never a slot).
    private func watchedName(_ slot: Int) -> String {
        let cls = seat(slot)?.heroClass ?? core.seats.first { Int($0.slot) == slot }?.heroClass ?? ""
        return PlayerLabel.name(name: seat(slot)?.name, classTitle: catalog?.heroClass(cls)?.name)
    }

    /// Phase 4 / 6: my match's result on the match card, "You won!" / "You lost.", or for a staff forfeit "You win: {name}
    /// forfeited." / "This match went to {name} by forfeit." with the opponent's hero name (Decision 7); nil before.
    public var resultLine: String? {
        guard !watching, let text, case .finished(let won, let forfeit) = core.step else { return nil }
        guard forfeit else { return won ? text.youWon : text.youLost }
        let name = PlayerLabel.name(name: theirSeat?.name, classTitle: theirSeat.flatMap { catalog?.heroClass($0.heroClass)?.name })
        return (won ? text.youWonForfeit : text.youLostForfeit).replacingOccurrences(of: "{name}", with: name)
    }

    public var watchLine: String? {
        guard watching, let feed = core.feed, let text else { return nil }
        switch feed.phase {
        case .finished(let winner):
            // Phase 6: a staff forfeit's result reads "{name} wins by forfeit" (shared `Watch.text`, as the booth's).
            return (feed.forfeit ? text.winsByForfeit : text.watchWins).replacingOccurrences(of: "{name}", with: watchedName(winner))
        case .replay: return text.replayed
        default:
            guard let hit = feed.hits.first, let hitLine else { return nil }
            let card = catalog?.card(UInt32(clamping: hit.card))?.name ?? text.aCard
            return hitLine(hit, watchedName(hit.caster), watchedName(hit.target), card)
        }
    }

    public var watchWinner: Bool {
        guard watching, case .finished = core.feed?.phase else { return false }
        return true
    }

    public var watchWinnerKey: String? { watching ? core.feed?.winnerKey : nil }

    /// "Watching: {a} against {b}" (the hand's row while watching); nil when not watching or no match is named.
    public var watchRow: String? {
        guard watching, let text, let id = core.feed?.matchID, !id.isEmpty else { return nil }
        return text.watchingRow.replacingOccurrences(of: "{a}", with: watchedName(0)).replacingOccurrences(of: "{b}", with: watchedName(1))
    }

    public var partyLook: (name: String, portraitID: Int, classID: String)? {
        guard watching, let s = seat(0) else { return nil }
        return (s.name, seatInfo?.portraits[s.playerId] ?? (s.portraitId > 0 ? s.portraitId : 1), s.heroClass)
    }

    public func cast(_ card: RaidCard) { core.cast(card: Int(card.wireID)) }
    public func aim(card: UInt32, progress: Double) { core.aim(card: Int(card), progress: progress) }
    public func endAim() { core.endAim() }
}

/// The hello the hub sends first on every new stream (read off the main actor).
private final class TourneyHelloBox: @unchecked Sendable {
    private let lock = NSLock()
    private var hello = RREnvelope()
    func set(_ e: RREnvelope) { lock.withLock { hello = e } }
    func get() -> RREnvelope { lock.withLock { hello } }
}

/// The core's way out, set once the client exists (main actor only).
private final class TourneySendBox {
    var send: ((RREnvelope, Bool) -> Void)?
}
