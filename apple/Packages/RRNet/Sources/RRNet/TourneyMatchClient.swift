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
///
/// Phase 7, 2v2 (Task 5; Task 6 the duel screen: `teams`, `canTarget`, `cast(_:at:)`, `aim(card:at:progress:)`): the core's team rules (`TourneyTargets`, set by the player app
/// on `core.targets`), the 2v2 numbers for card costs and full HP (`twoVTwoCatalog`, `twoVTwoFullHp`) and auto-play
/// (`makeTeamPick`, the shared `ArenaBot` with `Balance.forTwoVTwo()`); a tap casts at `core.defaultTarget`; assist and
/// guarded-hit lines and the team result come from the shared text (`hitLine`, `teamName`).
///
/// Booth ping (plan 2026-12-04 Task 4): `link` runs the same hub in the core's quiet link mode (`linking`) while
/// `TournamentClient`'s `TourneyLinkGate` says so, so the iPad booth can draw this phone's ping. Link mode is never
/// `running` or `watching`: nothing on screen changes. After a refusal (`.linkRefused`) the hub closes, and once
/// `linkDue` (30 s) the ticker says hello again on a new hub. `start` and `watch` take the hub over from link mode;
/// `stop` ends it too. The core's clock and `link`'s `nowMs` are the same (`StreamHub.nowMs`).
@MainActor
@Observable
public final class TourneyMatchClient: DuelModel {
    public typealias Step = TourneyMatchStep

    /// The decisions (observable: the screen follows its step and state).
    public let core: TourneyMatchClientCore
    public var step: Step { core.step }
    /// Task 10: the duel's effects reset for another match and between watching and fighting (`DuelModel.fxMatchKey`).
    public var fxMatchKey: String? { watching ? "watch:" + (core.feed?.matchID ?? "") : "fight:" + (core.matchID ?? "") }
    /// Started and not stopped: this phone's match is on screen.
    public private(set) var running = false
    /// Phase 5: watching a tournament's matches (`watch`), until `start`, `stop`.
    public private(set) var watching = false
    /// Booth ping: in link mode (`link`), refused or not, until `stopLink`, `stop`, `start` or `watch`. Never `running`.
    public private(set) var linking = false
    /// The link's player and hero (a retry after a refusal says the same hello).
    @ObservationIgnored private var linkWho: (playerID: Data, heroID: String)?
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
    /// Phase 5: the shared hit line (`TourneyPhoneRules.watchLine`); phase 7: a partner card's line, and the aimed hero's
    /// name for a hit a Guard Ally took.
    @ObservationIgnored public var hitLine: ((TourneyWatchHit, _ caster: String, _ target: String, _ card: String, _ aimed: String?) -> String)?
    /// Phase 7: a team's name from its heroes' names (shared `TeamName.of`, through `TourneyPhoneRules.teamName`).
    @ObservationIgnored public var teamName: (([String]) -> String)?
    /// Phase 7: card names and costs with the 2v2 numbers (`Balance.forTwoVTwo()`), used while the match is 2v2.
    @ObservationIgnored public var twoVTwoCatalog: RaidCatalog?
    /// Phase 7: a class's full HP in a 2v2 match (`Balance.forTwoVTwo()`), shown before the first State.
    @ObservationIgnored public var twoVTwoFullHp: ((String) -> Int)?
    /// Phase 7, `RR_AUTOPLAY=1` in 2v2: a fresh pick for one match (the shared `ArenaBot` with the 2v2 numbers,
    /// `pickForPhone`); one per match, as the 1v1 bot.
    @ObservationIgnored public var makeTeamPick: (() -> ([Int: TourneyHeroSnapshot], Int) -> Int?)?
    /// Phase 5: the watched match's seats from the document (`TourneyPhoneRules.match`), by tournament and match id.
    @ObservationIgnored public var seatLookup: ((_ tournamentID: String, _ matchID: String) -> TourneyPhoneMatch?)?
    /// Phase 5: the watched feed's phase changed (the tournament client checks whether the tournament is over).
    @ObservationIgnored public var onWatchChange: (() -> Void)?
    /// The match id `seatInfo` was looked up for while watching.
    @ObservationIgnored private var seatInfoFor: String?
    @ObservationIgnored private var lastWatchPhase: TourneyWatchPhase?
    @ObservationIgnored private var lastWatchStep: Step?
    /// Game sound: the step the sound edges last saw, and the result sting once per match id.
    @ObservationIgnored private var lastSoundStep: Step?
    @ObservationIgnored private let resultSting = TourneyResultSting()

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
        endLinkMode()
        seatInfoFor = nil
        lastWatchPhase = nil
        lastWatchStep = nil
        running = true
        if wasWatching || matchID != core.matchID || tournamentID != self.tournamentID {
            bot = autoPlay ? provider?.makeBot() : nil
            core.autoPickTeam = autoPlay ? makeTeamPick?() : nil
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
        endLinkMode()
        self.tournamentID = tournamentID
        let hash = TourneyMatchClientCore.helloCodeHash(autoPlay: autoPlay, hex: codeHash())
        core.watch(tournamentID: tournamentID, playerID: playerID, heroID: heroID, codeHash: hash)
        helloBox.set(core.helloEnvelope)
        connect(hostPeerKey)
    }

    /// Booth ping: the quiet link to `tournamentID`'s host (`TourneyLinkGate` `.start`; or again for another tournament
    /// or host). Ignored while a match or watch runs. Nothing on screen changes.
    public func link(tournamentID: String, hostPeerKey: String, playerID: Data, heroID: String) {
        guard !running, !watching else { return }
        if !linking || tournamentID != self.tournamentID {
            AppLog.log("tourney match (phone): link \(tournamentID): connecting to the host for the booth's ping")
        }
        linking = true
        linkWho = (playerID, heroID)
        self.tournamentID = tournamentID
        core.link(tournamentID: tournamentID, playerID: playerID, heroID: heroID, nowMs: StreamHub.nowMs())
        helloBox.set(core.helloEnvelope)
        connect(hostPeerKey)
    }

    /// Booth ping: the link ends (`TourneyLinkGate` `.stop`: the screen went, the tournament ended or this phone is no
    /// entrant any more). The hub closes; the host drops the link once its peer snapshot no longer lists the stream.
    public func stopLink() {
        guard linking else { return }
        AppLog.log("tourney match (phone): link \(tournamentID ?? "") ended")
        endLinkMode()
        core.stop()
        closeHub()
        tournamentID = nil
    }

    private func endLinkMode() {
        linking = false
        linkWho = nil
    }

    /// The hub and its consumer and ticker go.
    private func closeHub() {
        ticker?.cancel(); ticker = nil
        consumer?.cancel(); consumer = nil
        hub?.close(); hub = nil
        hostPeerKey = nil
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
        stopLink() // the link's hub goes: the corrected result shows with none
        // Never a hub: `hostPeerKey` stays nil, so the ticker's `ensureHub` has no host to open one to.
        hostPeerKey = nil
        running = true
        seatInfo = seats
        tournamentID = shown.match.tournamentID
        self.shown = nil
        core.showCorrected(tournamentID: shown.match.tournamentID, matchID: shown.match.matchID, mySlot: mySlot, myTeam: shown.myTeam,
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
        guard running || watching else { stopLink(); return }
        AppLog.log(watching ? "tourney match (phone): stopped watching \(tournamentID ?? "")"
                            : "tourney match (phone): stopped \(core.matchID ?? "")")
        running = false
        watching = false
        endLinkMode()
        seatInfoFor = nil
        lastWatchPhase = nil
        lastWatchStep = nil
        core.stop()
        closeHub()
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
        // A refused link waits for `linkDue` with no hub (the tick says hello again then).
        guard hub == nil, running || watching || (linking && core.step != .linkRefused), let host = hostPeerKey else { return }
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
        guard running || watching || linking else { return }
        if linking {
            linkTick()
            return
        }
        if hub == nil, StreamHub.nowMs() - lastHubTryMs >= 2_000 { ensureHub() }
        if let hub, let host = hostPeerKey {
            core.link(ctrlOpen: hub.state.peers.first { $0.peerKey == host }?.openTopics.contains(.ctrl) ?? false)
        }
        core.tick()
        if !watching { soundEdges() }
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
                                               results: core.results, myTeam: core.myTeam)
            }
            stop()
            onDone?()
        }
    }

    /// Game sound, my own match only (not watching): `ui.ready` as the countdown starts; on the result, victory or defeat
    /// once per match id (a booth correction later plays nothing).
    private func soundEdges() {
        let step = core.step
        defer { lastSoundStep = step }
        switch (lastSoundStep, step) {
        case (.countdown, .countdown), (.finished, .finished): return
        case (_, .countdown): SoundPlayer.shared.cue("ui.ready")
        case (_, .finished(let won, _)):
            if let tid = core.tournamentID, let mid = core.matchID,
               let cue = resultSting.next(tournamentID: tid, matchID: mid, won: won) { SoundPlayer.shared.cue(cue) }
        default: break
        }
    }

    /// Booth ping, link mode: refused (`NONE`, full or not) → the hub closes; 30 s later (`linkDue`) the same hello again
    /// on a new hub. Otherwise the hub is kept open (tried again every 2 s without Ditto) and quiet.
    private func linkTick() {
        let now = StreamHub.nowMs()
        if core.step == .linkRefused {
            if hub != nil {
                AppLog.log("tourney match (phone): link \(tournamentID ?? "") refused by the host; trying again in 30 s")
                let host = hostPeerKey
                consumer?.cancel(); consumer = nil
                hub?.close(); hub = nil
                hostPeerKey = host
            }
            guard core.linkDue(nowMs: now), let tid = tournamentID, let who = linkWho else { return }
            core.link(tournamentID: tid, playerID: who.playerID, heroID: who.heroID, nowMs: now)
            helloBox.set(core.helloEnvelope)
            ensureHub()
            return
        }
        if hub == nil, now - lastHubTryMs >= 2_000 { ensureHub() }
        if let hub, let host = hostPeerKey {
            core.link(ctrlOpen: hub.state.peers.first { $0.peerKey == host }?.openTopics.contains(.ctrl) ?? false)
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

    /// A class's HP before the first state arrives (the countdown): the tournament's numbers (Decision 12; phase 7: the
    /// 2v2 numbers in a 2v2 match), else the Arena's.
    private func fullHp(_ classID: String) -> Int {
        if twoVTwo, let hp = twoVTwoFullHp?(classID) { return hp }
        return fullHp?(classID) ?? provider?.makeHero(classID: classID, startMs: 0).snapshot(nowMs: 0).maxHp ?? 1
    }

    /// Phase 7: the match on screen is 2v2 (four seats in the document or on the wire, or my welcome's slot).
    private var twoVTwo: Bool { core.twoVTwo || (seatInfo?.seats.count ?? 0) == 4 }

    /// A hero by slot, by hero name (fallback class; never a slot).
    private func heroName(_ slot: Int) -> String {
        let cls = seat(slot)?.heroClass ?? core.seats.first { Int($0.slot) == slot }?.heroClass ?? ""
        return PlayerLabel.name(name: seat(slot)?.name, classTitle: catalog?.heroClass(cls)?.name)
    }

    /// Phase 7: a team's name ("Vex & Mara", shared `TeamName.of`), its heroes in slot order.
    private func teamLabel(_ team: Int) -> String {
        let slots = (seatInfo?.seats.filter { $0.team == team }.map(\.slot) ?? []).sorted()
        return teamName?(slots.map(heroName)) ?? ""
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
                                 poisoned: h.poisoned, marked: h.marked, effects: h.effects)
    }

    public var opponent: ArenaOpponent? {
        guard let seat = theirSeat else { return nil }
        let h = opponentHero
        let full = h == nil ? fullHp(seat.heroClass) : 0
        return ArenaOpponent(playerID: seat.playerId, peerKey: "", name: seat.name, classID: seat.heroClass,
                             portraitID: seatInfo?.portraits[seat.playerId] ?? 1, hp: h?.hp ?? full, maxHp: max(1, h?.maxHp ?? full),
                             powerTenths: 0, glow: h.flatMap { $0.glowing ? RaidElement(rawValue: $0.weakness) : nil },
                             knockedOut: h?.knockedOut ?? false, shielded: h?.shielded ?? false, effects: h?.effects ?? "",
                             incomingCard: watching ? 0 : UInt32(clamping: core.incomingCard),
                             incomingAt: watching || core.incomingCard == 0 ? .distantPast
                                : Date(timeIntervalSinceNow: -Double(StreamHub.nowMs() - core.incomingAtMs) / 1000))
    }

    public var otherOpponents: [ArenaOpponent] { [] }
    public var teammates: [ArenaTeammate] { [] }

    public var lastHitTaken: CastFeedback? { watching ? nil : core.lastHitTaken.map(feedback) }
    public var lastResult: CastFeedback? { watching ? nil : core.lastResult.map(feedback) }

    /// Task 8: the duel's effect inputs, fighting and watching: the core's hits and partner cards (`fxHits`), named from the
    /// catalog, and (fighting) my cast the host refused for want of power as NO POWER (`DuelFxInput.tourney`). The slots
    /// are the wire's.
    public var fxInputs: [DuelFxInput] {
        let catalog = catalog
        return DuelFxInput.tourney(hits: core.fxHits, castFeedback: core.lastResult, watching: watching, mySlot: core.mySlot,
                                   name: { catalog?.card($0)?.name }, element: { catalog?.card($0)?.element?.rawValue })
    }

    /// Task 8: the effects' anchors: my slot and the opponent's on the wire (fighting), side A's and side B's first (watching).
    public var mySlot: Int { watching ? 0 : core.mySlot ?? 0 }
    public var opponentSlot: Int { watching ? 1 : core.opponentSlot ?? 1 }

    /// The Message card's line, worded as the Arena's (`ArenaClient.handle` / `cast`). Phase 7: a partner card, and a hit a
    /// Guard Ally took, read the shared lines (`Watch.assistLine`, `Watch.hitLine` with the aimed hero).
    private func feedback(_ f: TourneyClientFeedback) -> CastFeedback {
        let card = catalog?.card(UInt32(clamping: f.card))?.name ?? "a card"
        let them = (twoVTwo ? f.caster.map(heroName) : nil) ?? theirSeat?.name ?? "Your opponent"
        let text: String
        var good = true
        if let caster = f.caster, let target = f.target, let hitLine {
            if case .assist(let a) = f.kind {
                return CastFeedback(id: UInt32(clamping: f.seq), text: hitLine(TourneyWatchHit(seq: f.seq, assist: a), heroName(caster),
                                                                                   heroName(target), card, nil),
                                    good: true, combo: false, seq: f.seq)
            }
            if let aimed = f.aimed {
                let hit = TourneyWatchHit(seq: f.seq, caster: caster, target: target, card: f.card, damage: f.damage, weakness: f.weakness,
                                          blocked: f.blocked, reflected: f.reflected, knockedOut: f.knockedOut, poison: f.poison,
                                          selfCast: false, aimed: aimed)
                // A guarded hit I took (I'm the guard) is bad unless blocked, as the plain hit-taken line (Task 5 review).
                let good = f.kind == .hitTaken ? f.blocked : f.kind != .myHit
                return CastFeedback(id: UInt32(clamping: f.seq), text: hitLine(hit, heroName(caster), heroName(target), card, heroName(aimed)),
                                    good: good, combo: f.weakness, seq: f.seq)
            }
        }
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
        case .guarded, .assist:
            text = "\(card)!" // only without the slots or the shared line (handled above)
        }
        return CastFeedback(id: UInt32(clamping: f.seq), text: text, good: good, combo: f.weakness, seq: f.seq)
    }

    public var secondsLeft: Int { core.secondsLeft }

    /// Task 6b round 2: my gauge fills between the host's States (the room's numbers: 2v2's in a 2v2 match); the next State
    /// corrects it. Nil while watching, counting down or showing the result.
    public func powerMilliNow() -> Int? {
        guard !watching, let cards = catalogCards else { return nil }
        return core.myPowerMilli(at: StreamHub.nowMs(), refillPerSecond: cards.refillPerSecond, maxPower: cards.powerMax)
    }

    public var stage: ArenaStage { ArenaStage.forOverride(core.stageID) ?? ArenaStage.forSeed(0) }

    /// Phase 7: the 2v2 numbers' costs while the match is 2v2 (Divine Shield costs 4 there, not the file's 3).
    public var catalogCards: RaidCatalog? { twoVTwo ? (twoVTwoCatalog ?? catalog) : catalog }

    public var incomingWarning: RaidCard? {
        guard !watching, core.incomingCard != 0, StreamHub.nowMs() - core.incomingAtMs < 600 else { return nil }
        return catalog?.card(UInt32(clamping: core.incomingCard))
    }

    public var playerName: String? { mySeat?.name }

    public var spectating: Bool { watching }

    /// A watched hero by slot: its frozen hero name, else its class's name (`PlayerLabel.name`, never a slot).
    private func watchedName(_ slot: Int) -> String { heroName(slot) }

    /// Phase 4 / 6: my match's result on the match card, "You won!" / "You lost.", or for a staff forfeit "You win: {name}
    /// forfeited." / "This match went to {name} by forfeit." with the opponent's hero name (Decision 7); nil before.
    public var resultLine: String? {
        guard !watching, let text, case .finished(let won, let forfeit) = core.step else { return nil }
        guard forfeit else { return won ? text.youWon : text.youLost }
        // Phase 7: the other team's name in 2v2.
        let name = twoVTwo ? teamLabel(1 - (core.myTeam ?? 0))
            : PlayerLabel.name(name: theirSeat?.name, classTitle: theirSeat.flatMap { catalog?.heroClass($0.heroClass)?.name })
        return (won ? text.youWonForfeit : text.youLostForfeit).replacingOccurrences(of: "{name}", with: name)
    }

    public var watchLine: String? {
        guard watching, let feed = core.feed, let text else { return nil }
        switch feed.phase {
        case .finished(let winner):
            // Phase 7: a 2v2 result names the team, "{team} win" (shared `PhoneText.teamWins` / `Watch.text`).
            if twoVTwo {
                return (feed.forfeit ? text.teamWinsByForfeit : text.teamWins).replacingOccurrences(of: "{team}", with: teamLabel(winner))
            }
            // Phase 6: a staff forfeit's result reads "{name} wins by forfeit" (shared `Watch.text`, as the booth's).
            return (feed.forfeit ? text.winsByForfeit : text.watchWins).replacingOccurrences(of: "{name}", with: watchedName(winner))
        case .replay: return text.replayed
        default:
            guard let hit = feed.hits.first, let hitLine else { return nil }
            let card = catalog?.card(UInt32(clamping: hit.card))?.name ?? text.aCard
            return hitLine(hit, watchedName(hit.caster), watchedName(hit.target), card, hit.aimed.map(watchedName))
        }
    }

    public var watchWinner: Bool {
        guard watching, case .finished = core.feed?.phase else { return false }
        return true
    }

    public var watchWinnerKey: String? { watching ? core.feed?.winnerKey : nil }

    /// "Watching: {a} against {b}" (the hand's row while watching); nil when not watching or no match is named. Phase 7: in
    /// 2v2 the team names, "Watching: Vex & Mara against Tess & Gorin", so who is on which team is plain.
    public var watchRow: String? {
        guard watching, let text, let id = core.feed?.matchID, !id.isEmpty else { return nil }
        let (a, b) = twoVTwo ? (teamLabel(slots: teamSlots(0)), teamLabel(slots: teamSlots(1))) : (watchedName(0), watchedName(1))
        return text.watchingRow.replacingOccurrences(of: "{a}", with: a).replacingOccurrences(of: "{b}", with: b)
    }

    public var partyLook: (name: String, portraitID: Int, classID: String)? {
        guard watching, let s = seat(0) else { return nil }
        return (s.name, seatInfo?.portraits[s.playerId] ?? (s.portraitId > 0 ? s.portraitId : 1), s.heroClass)
    }

    /// A tap: at `core.defaultTarget` (Decision 9; 1v1: the opponent).
    public func cast(_ card: RaidCard) { core.cast(card: Int(card.wireID)) }
    public func aim(card: UInt32, progress: Double) { core.aim(card: Int(card), progress: progress) }
    public func endAim() { core.endAim() }

    // MARK: - Phase 7: the 2v2 duel (Task 6)

    /// The four heroes, the team names and every aim, while the match on screen is 2v2. Fighting: the other team on top
    /// (slot order), then my partner and me. Watching: side B on top, side A below (slot order).
    public var teams: DuelTeams? {
        guard twoVTwo else { return nil }
        let party: [Int], opponents: [Int]
        if watching {
            party = teamSlots(0)
            opponents = teamSlots(1)
        } else {
            guard let me = core.mySlot else { return nil }
            party = [core.partnerSlot].compactMap { $0 } + [me]
            opponents = core.opponents
        }
        let heroes = watching ? (core.feed?.heroes ?? [:]) : core.heroes
        let aims = core.aims.filter { $0.value.card != 0 }.sorted { $0.key < $1.key }
            .map { DuelAim(caster: $0.key, target: $0.value.target, card: UInt32(clamping: $0.value.card), progress: Double($0.value.progress) / 1000) }
        return DuelTeams(opponents: opponents.map { duelHero($0, heroes[$0]) }, party: party.map { duelHero($0, heroes[$0]) },
                         opponentTeam: teamLabel(slots: opponents), partyTeam: teamLabel(slots: party), aims: aims,
                         castOn: text?.castOn ?? "", guardedChip: text?.guardedChip ?? "")
    }

    /// A team's slots in slot order (by the seats' team; slot / 2 before they arrive).
    private func teamSlots(_ team: Int) -> [Int] { (0..<4).filter { core.teamOf($0) == team } }

    /// A team's name from its slots ("Vex & Mara", shared `TeamName.of`).
    private func teamLabel(slots: [Int]) -> String { teamName?(slots.sorted().map(heroName)) ?? "" }

    /// A hero of the 2v2 match by slot; before the first state, full HP (the 2v2 numbers).
    private func duelHero(_ slot: Int, _ h: TourneyHeroSnapshot?) -> DuelHero {
        let cls = seat(slot)?.heroClass ?? core.seats.first { Int($0.slot) == slot }?.heroClass ?? ""
        let full = h == nil ? fullHp(cls.isEmpty ? "warrior" : cls) : 0
        let portrait = seat(slot).map { seatInfo?.portraits[$0.playerId] ?? ($0.portraitId > 0 ? $0.portraitId : 1) } ?? 1
        let isMe = !watching && slot == core.mySlot
        return DuelHero(slot: slot, name: heroName(slot), classID: cls, portraitID: portrait, hp: h?.hp ?? full, maxHp: max(1, h?.maxHp ?? full),
                        hasPower: isMe, weakness: h.flatMap { RaidElement(rawValue: $0.weakness) } ?? .physical,
                        glowing: h?.glowing ?? false, knockedOut: h?.knockedOut ?? false, shielded: h?.shielded ?? false,
                        reflecting: h?.reflecting ?? false, poisoned: h?.poisoned ?? false, marked: h?.marked ?? false,
                        guarded: h?.guarded ?? false, isMe: isMe, effects: h?.effects ?? "")
    }

    public func canTarget(card: UInt32, slot: Int) -> Bool { !watching && core.canTarget(card: Int(card), slot: slot) }

    /// A drop on the hero in `slot` (a slot `canTarget` refuses: nothing sent, "not now").
    public func cast(_ card: RaidCard, at slot: Int) { core.cast(card: Int(card.wireID), target: slot) }

    /// The aim follows the hero under the finger when the card may land there; elsewhere it points where a tap would go.
    public func aim(card: UInt32, at slot: Int?, progress: Double) {
        let target = slot.flatMap { canTarget(card: card, slot: $0) ? $0 : nil }
        core.aim(card: Int(card), target: target, progress: progress)
    }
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
