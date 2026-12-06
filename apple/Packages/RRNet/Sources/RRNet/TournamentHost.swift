@_spi(PreviewDataStreams) import DittoSwift
import Foundation
import Observation

/// The host's PvP Tournament registration (phase 2): the RAID | PVP TOURNAMENT mode, the format, the open registration
/// and its writes (OPEN, REMOVE, CANCEL), the relaunch that re-adopts it, and the host test switches. Every rule and line
/// of text comes from the shared `Registration` through `TourneyHostRules`; the documents are RRFormat's `Tourney.*`,
/// written with `TournamentSync.write`. Phase 4: `matches` (`TournamentMatchHost`) plays the matches on the Raid table's
/// hub; NEXT MATCH / START MATCH are `nextMatch()` / `startMatch()` here, and its writes go through `matchWrite`, with the
/// same CANCEL guards as START. No Android twin: Android is never a host.
///
/// - Mode is not saved: a launch starts in RAID unless a registration is resumed or `RR_TOURNEY` is set. In tournament
///   mode the Raid table stays published but takes no new seats (`TableHost.seatsPaused`: a Hello is refused with
///   `JOIN_REFUSAL_TOURNAMENT`, and the host shows `text.raidPaused` in place of the JOIN CODE).
/// - OPEN REGISTRATION writes the full `Tourney.TournamentDoc` and saves its id in UserDefaults `tourneyOpenID`. It is
///   refused while the Raid table is in use (`openLockLine`, the mode switch's line), however the host got to PVP
///   TOURNAMENT.
/// - Relaunch: once this device's tournament documents have loaded, the saved registration is re-adopted with no button
///   when it is still `registration` and at most 24 h old (`Tourney.resume`), by rewriting the document it read
///   (keeping `createdAt`, `seed`, `status`; this launch's `hostPeerKey`), logged `tourney: resumed registration <id>`.
///   CANCEL stays usable meanwhile: once the rewrite lands, a cancel that was written or is still writing is written
///   again (`rewriteLanded`, as OPEN's), so the rewrite's `status: registration` can never reopen it.
/// - A saved registration opened by another build (`rules` / `protocol` differ) is cancelled, not re-adopted, the same
///   way as a timed-out wait's (fix5 N2). From launch until the saved registration is resolved the Raid seats are paused
///   (fix5 N6, `TableHost.SeatPause.launch`: a phone is refused with `JOIN_REFUSAL_STARTING` and every host screen shows
///   `text.raidStarting` in place of the JOIN CODE, fix6); resolved without re-adopting, they open again in whatever mode
///   the host is in (never a mode change, fix6 Q3), and `RR_HOST_BOTS` is seated then (fix6 P3).
/// - Until the saved registration is resolved (`resolvingSaved`, `Tourney.LaunchGate`) no other can open; a wait that
///   times out (20 s) cancels the saved one first. A cancel that fails (or finds Ditto not running) is tried again every
///   5 s in the background, with the seats still paused (fix6 P5); after 3 failed tries the saved registration is handed
///   to the operator as this launch's open one (fix6b: PVP TOURNAMENT, its board, CANCEL TOURNAMENT with the failure
///   line), so phones never register into a tournament this host neither shows nor can cancel, and the operator can
///   always get the host back to RAID. A Raid table in use holds it until the table is idle.
/// - REMOVE writes `Tourney.removalDocument` (no un-remove); CANCEL writes the `cancelled` status and, once that write
///   has succeeded, clears `tourneyOpenID`.
/// - Phase 3: START (`start()`, only on a full bracket) freezes the counted entrants with the shared `Ladder.freeze` and
///   writes `Tourney.startDocument` (`status: running`); `tourneyOpenID` is kept, now naming a running tournament. From
///   then on REMOVE and the bot switches do nothing, the mode switch says "Cancel the tournament first", and CANCEL
///   still works. Phase 6 (plan Decision 6): a relaunch that finds its saved tournament running shows the RESUME card
///   (`Tourney.ResumeDecision.offerResume`, `Stage.resumeOffered`, `resumeCard`) in PVP TOURNAMENT mode, the Raid seats
///   paused. Nothing is written and the match engine stays parked (a phone's hello gets `role: NONE`) until RESUME
///   (`resume()`, or a switch that implies it, `TourneySwitch.impliesResume`), which writes `Tourney.hostDocument`
///   (`Tourney.adoptRunningWrites`) until it lands (1 s, 2 s, 4 s, then every 5 s, `Tourney.ResumeOffer`), then serves,
///   then writes a live match back to `called`. CANCEL TOURNAMENT on the card cancels it. Test results come only from
///   `RR_TOURNEY_ADVANCE`; the one that records the
///   final writes `champion` + `status: done`, and the host clears `tourneyOpenID` (`stage` `.done`, the mode is free;
///   NEW TOURNAMENT goes back to the format picker).
@MainActor
@Observable
public final class TournamentHost {
    public enum Mode: Sendable { case raid, tournament }

    /// UserDefaults key of the open registration's tournament id.
    public static let openKey = "tourneyOpenID"
    /// UserDefaults key: the saved tournament was `running` when this host last knew it (final review #2), so a relaunch
    /// that can't read it in time holds it instead of cancelling it (`Tourney.afterWait`). Cleared with `openKey`.
    public static let runningKey = "tourneyOpenRunning"

    /// Forget the saved tournament (both keys).
    private static func clearSaved() {
        UserDefaults.standard.removeObject(forKey: openKey)
        UserDefaults.standard.removeObject(forKey: runningKey)
    }

    @ObservationIgnored private let bootstrap: DittoBootstrap
    @ObservationIgnored private let table: TableHost
    @ObservationIgnored private let rules: TourneyHostRules
    @ObservationIgnored private var launchTask: Task<Void, Never>?
    @ObservationIgnored private var watchTask: Task<Void, Never>?
    /// `RR_TOURNEY=cancel`: once its CANCEL has been written, switch back to RAID.
    @ObservationIgnored private var raidAfterCancel = false
    /// The launch's seat pause (fix5 N6) is on: from init, while a saved registration is resolved.
    @ObservationIgnored private var launchPaused = false
    /// `RR_HOST_BOTS`, seated once the saved registration is resolved without re-adopting (fix6 P3).
    @ObservationIgnored private var pendingHostBots: (() -> Void)?
    /// The saved registration's failed cancel, tried again in the background (fix6 P5).
    @ObservationIgnored private var cancelRetryTask: Task<Void, Never>?

    /// The tournament the host shows: the open registration, the running tournament, or (until NEW TOURNAMENT) the one
    /// that just finished; nil in setup.
    public private(set) var tournamentID: String?
    /// The furthest status this host has written or read for `tournamentID` (`stage` never goes back to an older one
    /// while an observer delivery lags behind the host's own write).
    private var knownStatus: Tourney.Status?
    /// The open registration's document as written (its rules and protocol go into the test bots' entries).
    private var openDoc: Tourney.TournamentDoc?
    /// Set only through `setMode`, which also pauses or resumes new Raid seats.
    private var currentMode: Mode = .raid
    private var currentFormat: TourneyFormatChoice = .oneVOne
    /// The saved registration's resolution at launch (`Tourney.LaunchGate`): no second registration while it is open.
    private var gate: Tourney.LaunchGate

    /// Phase 6: the RESUME card of the running tournament found at relaunch (`Tourney.ResumeOffer`); nil otherwise. While
    /// it is parked the stage reads `.resumeOffered` and the engine serves nothing.
    private var resumeOffer: Tourney.ResumeOffer?
    /// Final review M3: tournaments this host forgot while they were `done` (NEW TOURNAMENT, or RR_TOURNEY=cancel on a
    /// finished one): a stuck change of the final landing later leaves them done, never `cancelled`.
    @ObservationIgnored private var endedHere: Set<String> = []
    /// RESUME's write loop (cancelled by CANCEL and when the tournament is forgotten).
    @ObservationIgnored private var resumeTask: Task<Void, Never>?
    /// This launch's switches press RESUME once the card shows (`TourneySwitch.impliesResume`; `RR_TOURNEY=cancel` wins).
    @ObservationIgnored private var resumeImplied = false
    /// The switches that would press RESUME, for the log lines.
    @ObservationIgnored private var resumeSwitchNames: [String] = []

    /// Phase 4: the match engine on the Raid table's hub (nil when the app gave no `makeRoom`). Its writes go through
    /// `matchWrite` (this host's write path and CANCEL guards); it stops on CANCEL, NEW TOURNAMENT and RAID.
    public private(set) var matches: TournamentMatchHost?

    /// `makeRoom`: a fresh shared `MatchRun` adapter per played match (phase 4); `countdownMs`: the match countdown
    /// (`balance.arena.countdownMs` after the tournament overrides).
    public init(bootstrap: DittoBootstrap, table: TableHost, rules: TourneyHostRules,
                makeRoom: (@MainActor () -> TourneyMatchRules)? = nil, countdownMs: Int64 = 3_000) {
        self.bootstrap = bootstrap
        self.table = table
        self.rules = rules
        gate = Tourney.LaunchGate(savedID: UserDefaults.standard.string(forKey: Self.openKey))
        // fix5 N6: with a registration saved from the last launch, the Raid table takes no new seat (phones and host bots
        // alike) until it is resolved, so a seat taken in the first seconds can never hold it while phones keep
        // registering into a tournament this host neither shows nor can cancel. Resolved without re-adopting: RAID again.
        launchPaused = gate.resolvingSaved
        applySeatPause()
        if let makeRoom {
            let m = TournamentMatchHost(
                table: table, rules: rules, data: { [weak bootstrap] in bootstrap?.status.tourneyData ?? TourneyData() },
                tournamentID: { [weak self] in self?.runningID }, shownID: { [weak self] in self?.shownID }, makeRoom: makeRoom,
                write: { [weak self] change in await self?.matchWrite(change) ?? false }, countdownMs: countdownMs)
            // Final fix wave, M3: a host on Bluetooth only takes no spectators unless RR_TOURNEY_WATCH_CAP was given: the
            // presenter switched the whole table (`tableTransports`), or this host's radios are Bluetooth only (System
            // Configuration's NETWORK toggles, `RR_TRANSPORTS=ble`).
            m.core.bluetoothOnly = { [weak table, weak bootstrap] in
                MainActor.assumeIsolated {
                    table?.tableTransports == .bluetooth || bootstrap?.status.transportSet == TransportSet(.bluetooth)
                }
            }
            // Booth ping (plan 2026-12-04 Task 4): who may stay linked (`linkContext` below).
            m.core.linkContext = { [weak self] in MainActor.assumeIsolated { self?.linkContext } }
            matches = m
            table.tourneyInbox = { [weak m] in m?.receive($0) }
        }
    }

    /// RAID or PVP TOURNAMENT. A change is ignored unless `canSwitchMode`. Going to RAID with a finished tournament
    /// shown clears it (as NEW TOURNAMENT).
    public var mode: Mode {
        get { currentMode }
        set {
            guard newValue != currentMode, canSwitchMode else { return }
            if newValue == .raid, stage == .done { newTournament() }
            setMode(newValue)
        }
    }

    /// Where the shown tournament stands (phase 3). `resumeOffered` (phase 6): a running tournament found at relaunch,
    /// shown as the RESUME card until RESUME's host document has landed (the engine is parked meanwhile).
    public enum Stage: Sendable, Equatable { case setup, registration, resumeOffered, running, done }

    /// From the document's status (or what this host wrote, if further on); `.setup` with nothing shown. A cancelled
    /// document keeps the stage it had until CANCEL's write is done and the host forgets it.
    public var stage: Stage {
        guard let tournamentID else { return .setup }
        let read = rules.stage(bootstrap.status.tourneyData, tournamentID: tournamentID)
        let rank = { (s: Tourney.Status?) -> Int in
            switch s {
            case .registration: 0
            case .running: 1
            case .done: 2
            case .cancelled, nil: -1
            }
        }
        let status = rank(read) >= rank(knownStatus) ? read : knownStatus
        switch status {
        case .running: return resumeParked ? .resumeOffered : .running
        case .done: return .done
        case .registration, .cancelled, nil: return .registration
        }
    }

    /// The RESUME card is up for the shown tournament (with RESUME, or `resuming` while its write lands).
    private var resumeParked: Bool {
        guard let resumeOffer, resumeOffer.tournamentID == tournamentID else { return false }
        return resumeOffer.parked
    }

    /// Phase 6: what the RESUME card says (shared `Ladder.resumeCard`); nil unless the stage is `.resumeOffered`, and while
    /// the bracket can't be read whole (RESUME and CANCEL still work then).
    public var resumeCard: TourneyResumeCard? {
        guard let tournamentID, stage == .resumeOffered else { return nil }
        return rules.resumeCard(bootstrap.status.tourneyData, tournamentID: tournamentID)
    }

    /// RESUME was pressed and its host document is being written (the card says `resuming`; RESUME is greyed).
    public var resuming: Bool { stage == .resumeOffered && resumeOffer?.phase == .resuming }

    /// The running or finished tournament's ladder (shared `Ladder.host`), also under the RESUME card; nil in setup and
    /// registration, and while the document's bracket can't be read whole.
    public var ladder: TourneyHostLadder? {
        guard let tournamentID, stage == .running || stage == .done || stage == .resumeOffered else { return nil }
        return rules.ladder(bootstrap.status.tourneyData, tournamentID: tournamentID)
    }

    /// Phase 5, the booth view (Decision 8): the match the engine shows (`TourneyMatchCore.feed`) once its countdown has
    /// begun: counting down, live, or its result until NEXT MATCH (the final's until NEW TOURNAMENT / CANCEL / RAID), with
    /// every seat (two, or four in 2v2) and the arena. nil while a match is only called, between matches, and while the
    /// seats can't be read.
    public var booth: TourneyBooth? {
        guard let feed = matches?.core.feed, feed.phase != .called, feed.phase != .waiting, let tournamentID else { return nil }
        let data = bootstrap.status.tourneyData
        guard let seats = rules.matchSeats(data, tournamentID: tournamentID, matchID: feed.matchID), seats.count == 2 || seats.count == 4
        else { return nil }
        let seed = rules.stageSeed(data, tournamentID: tournamentID, matchID: feed.matchID) ?? 0
        return TourneyBooth(feed: feed, seats: seats, stage: ArenaStage.forSeed(seed))
    }

    /// Plan 2026-12-04 Task 11: the booth's hit effects, every hit, poison tick and assist of the shown match in the order
    /// they happened (`TourneyMatchCore.fxHits`, newest last, at most 32; observed); [] while no engine runs.
    public var boothFxHits: [TourneyWatchHit] { matches?.core.fxHits ?? [] }

    /// Class and card names for the booth view.
    public var catalog: RaidCatalog { table.catalog }

    /// One watched hit as the booth shows it (shared `Watch.hitLine`; a partner card's `Watch.assistLine`, phase 7), the
    /// heroes named by hero name (fallback class).
    public func watchLine(_ hit: TourneyWatchHit, seats: [TourneyMatchSeat]) -> String {
        let name = { (slot: Int) -> String in
            let seat = seats.first { $0.slot == slot }
            return PlayerLabel.name(name: seat?.name, classTitle: seat.map { self.catalog.className($0.heroClass) })
        }
        let card = hit.poison ? "" : (catalog.card(UInt32(clamping: hit.card))?.name ?? "")
        return rules.watchLine(hit, casterName: name(hit.caster), targetName: name(hit.target), cardName: card,
                               aimedName: hit.aimed.map(name))
    }

    /// The live stage's round line (plan 2026-12-04 Task 6 fix 1): the ladder's round title of `matchID`, then "MATCH n"
    /// (shared `HostText.matchTitle`, `Ladder.matchNumber`) when its round has more than one match: "ROUND 1 · MATCH 2";
    /// the final reads "FINAL" alone. nil while the ladder can't be read or doesn't hold the match.
    public func stageRoundLine(matchID: String) -> String? {
        guard let round = ladder?.rounds.first(where: { $0.matches.contains { $0.id == matchID } }) else { return nil }
        guard round.matches.count > 1, let n = rules.matchNumber(matchID) else { return round.title }
        return "\(round.title) · \(text.matchTitle.replacingOccurrences(of: "{n}", with: "\(n)"))"
    }

    /// Phase 7: a side's name on the booth, "Vex & Mara" (shared `TeamName.of` over its heroes' names in slot order, each
    /// named by hero name, fallback class).
    public func teamName(_ team: Int, seats: [TourneyMatchSeat]) -> String {
        rules.teamName(seats.filter { $0.team == team }.sorted { $0.slot < $1.slot }.map {
            PlayerLabel.name(name: $0.name, classTitle: catalog.className($0.heroClass))
        })
    }

    /// The running or finished tournament's entrants, from its frozen bracket (shared `Ladder.hostRows`), so they always
    /// match the ladder; [] in setup and registration (the registration board's `rows` are the live entries).
    public var frozenRows: [TourneyHostRow] {
        guard let tournamentID, stage == .running || stage == .done || stage == .resumeOffered else { return [] }
        return rules.hostRows(bootstrap.status.tourneyData, tournamentID: tournamentID)
    }

    /// The champions screen's line, "Vex & Mara beat Kai & Juno in the final" (shared `Ladder.championsLine`); nil until
    /// the tournament is done, and while its bracket can't be read whole.
    public var championsLine: String? {
        guard let tournamentID, stage == .done else { return nil }
        return rules.championsLine(bootstrap.status.tourneyData, tournamentID: tournamentID)
    }

    /// START's write: `.writing` while in flight, `.failed` after a failed write (`text.startFailed`), `.notFull` when
    /// START found the bracket no longer full (`text.notFullAnyMore`, nothing written; `.idle` again once it is full). Back to
    /// `.idle` on the next START.
    public enum StartState: Sendable, Equatable { case idle, writing, failed, notFull }
    /// `.notFull` reads `.idle` again as soon as the board offers START (the bracket filled again).
    public var startState: StartState {
        guard startWrite == .notFull, let tournamentID,
              rules.board(bootstrap.status.tourneyData, tournamentID: tournamentID)?.canStart == true else { return startWrite }
        return .idle
    }
    private var startWrite: StartState = .idle

    /// The Raid table takes no new seats in tournament mode (a phone already seated keeps its seat).
    private func setMode(_ mode: Mode) {
        currentMode = mode
        if mode == .raid { matches?.stop(); matches?.forgetWrites() }
        applySeatPause()
    }

    /// The table's pause and the line the host shows for it: tournament mode first, then the launch's.
    private func applySeatPause() {
        let pause: TableHost.SeatPause = currentMode == .tournament ? .tournament : (launchPaused ? .launch : .none)
        if table.seatPause != pause { table.seatPause = pause }
        let line: String? = switch pause {
        case .tournament: rules.hostText.raidPaused
        case .launch: rules.hostText.raidStarting
        case .none: nil
        }
        if table.pauseLine != line { table.pauseLine = line }
    }

    /// The saved registration was resolved without being re-adopted (forgotten or cancelled), or nothing was saved: the
    /// launch's seat pause ends, leaving the mode as it is (fix6 Q3: a PVP TOURNAMENT pick the operator made is never
    /// undone), and `RR_HOST_BOTS` is seated now (fix6 P3; refused with a log line if the host is in tournament mode).
    private func launchResolved() {
        if launchPaused {
            launchPaused = false
            applySeatPause()
        }
        if let seat = pendingHostBots {
            pendingHostBots = nil
            seat()
        }
    }

    /// 1V1 or 2V2 for the next OPEN REGISTRATION (phase 7: 2V2 is open to everyone); no change while a registration is
    /// open (it follows the open tournament's format).
    public var format: TourneyFormatChoice {
        get { currentFormat }
        set {
            guard tournamentID == nil else { return }
            currentFormat = newValue
        }
    }

    /// The open registration's board (the shared rule over this device's tournament documents); nil before OPEN and
    /// until the host's own document has arrived in `DittoStatus.tourneyData`.
    public var board: TourneyHostBoard? {
        guard let tournamentID else { return nil }
        return rules.board(bootstrap.status.tourneyData, tournamentID: tournamentID)
    }

    /// True from launch until the saved registration (`tourneyOpenID`) is resolved: re-adopted, forgotten, or cancelled
    /// after a timed-out wait. Meanwhile OPEN REGISTRATION is refused and the mode can't change; if it stays unresolved
    /// (the Raid table was in use, or the timeout's cancel failed), it stays true for this launch.
    public var resolvingSaved: Bool { gate.resolvingSaved }

    /// Where the saved registration's resolution stands, for the screens (Task 6 shows a line per case from the shared
    /// rule; no text here).
    public enum LaunchState: Sendable, Equatable {
        /// Nothing saved, or the saved registration was re-adopted, forgotten or cancelled: OPEN may proceed.
        case ready
        /// Waiting for this device's tournament documents to decide about the saved registration.
        case waitingForDocuments
        /// The wait timed out; the cancel of the saved registration is being written.
        case cancellingSaved
        /// The Raid table is in use; the saved registration is resolved again once it is idle (checked once a second).
        case heldRaidTableInUse
        /// The timed-out wait's cancel failed: relaunch the host to try again.
        case heldCancelFailed
        /// The wait timed out with Ditto not running: relaunch the host to try again.
        case heldNoSync
    }

    public var launchState: LaunchState {
        switch gate.phase {
        case .done: .ready
        case .resolving: .waitingForDocuments
        case .cancellingSaved: .cancellingSaved
        case .held(.raidTableInUse): .heldRaidTableInUse
        case .held(.cancelFailed): .heldCancelFailed
        case .held(.noSync): .heldNoSync
        // A running tournament not read yet (final review #2): still waiting for this device's documents.
        case .held(.runningUnread): .waitingForDocuments
        }
    }

    /// The Raid table is in use: a room started or a phone or bot seated (leaving RAID then waits). Read from
    /// `TableHost.tableUse`, the observable mirror of the rules' `started` and the seats: the rules themselves are not
    /// observable, so a view that read them during a raid never redrew after BACK TO LOBBY (fix4, `RaidTableUse`).
    /// Every user reads this one: the mode switch, OPEN REGISTRATION, `RR_TOURNEY` and the relaunch hold.
    public var raidTableInUse: Bool { table.tableUse.inUse }

    /// The host screens' fixed words (shared `Registration.hostText`).
    public var text: TourneyHostText { rules.hostText }

    /// The line for an unresolved saved registration (shared `Registration.hostLaunchLine`); nil when `.ready`.
    public var launchLine: String? { rules.launchLine(launchState) }

    /// Why the mode switch is greyed out (shared `Registration.modeLockLine`; `canSwitchMode` is true exactly when nil); nil
    /// when it can be used.
    public var modeLockLine: String? {
        let stage = stage
        return rules.modeLockLine(registrationOpen: stage == .registration, raidTableInUse: raidTableInUse,
                                  inRaid: currentMode == .raid, launch: launchState,
                                  tournamentRunning: stage == .running || stage == .resumeOffered)
    }

    /// The REMOVE question for one entrant.
    public func removeTitle(_ name: String) -> String { rules.removeTitle(name) }

    /// CANCEL's write: `.writing` while it is in flight (the button waits), `.failed` after a failed write (the screen
    /// shows `text.cancelFailed`; CANCEL can be pressed again). Back to `.idle` on the next CANCEL or OPEN.
    public enum CancelState: Sendable, Equatable { case idle, writing, failed }
    public private(set) var cancelState: CancelState = .idle

    /// False while the saved registration is being resolved, while a registration is open (CANCEL first), and when
    /// leaving RAID with the Raid table in use (a room started or a seat taken; phase 2 must not change Raid). Going back
    /// to RAID never needs the table idle (call: a phone that joins the still-published Raid table while the host is in
    /// tournament mode must not lock the host out of RAID, where it can serve that phone). One decision, the shared
    /// `Registration.modeLockLine`: the switch is free exactly when it gives no reason.
    public var canSwitchMode: Bool { modeLockLine == nil }

    /// Why OPEN REGISTRATION is greyed out by the Raid table (shared `Registration.openLockLine`, the mode switch's line);
    /// nil when it isn't. An unresolved saved registration is said by `launchLine`.
    /// Ditto not running yet (or it failed to start) gives the shared `openNoSync` line (fix5 N4).
    /// "Running" reads the observable `DittoStatus.started` (set once sync is on), so the setup redraws when Ditto comes
    /// up (fix6 Q4: `bootstrap.ditto` is not observable).
    public var openLockLine: String? {
        rules.openLockLine(raidTableInUse: raidTableInUse, syncRunning: bootstrap.status.started && bootstrap.ditto != nil)
    }

    /// OPEN REGISTRATION can be pressed: the saved registration is resolved, the Raid table is idle and Ditto is running.
    public var canOpen: Bool { launchState == .ready && openLockLine == nil }

    /// OPEN's write failed three times (nothing is open): the setup shows `text.openFailed` under OPEN until the next
    /// OPEN (fix5 N4).
    public private(set) var openFailedShown = false

    // MARK: - Registration

    /// Opens a registration in `format`: writes the full tournament document and saves its id (`tourneyOpenID`).
    public func openRegistration() {
        // The gate first, so a refused OPEN always says why (the mode can't be PVP TOURNAMENT while it refuses).
        switch gate.open(openID: tournamentID) {
        case .allowed: break
        case .alreadyOpen:
            AppLog.log("tourney: OPEN REGISTRATION refused: \(tournamentID ?? "") is already open", level: .error)
            return
        case .waitingForSaved:
            AppLog.log("tourney: OPEN REGISTRATION refused: the saved registration from the last launch is not resolved "
                + "(\(launchState))", level: .error)
            return
        }
        guard currentMode == .tournament else {
            AppLog.log("tourney: OPEN REGISTRATION refused: the host is in RAID mode", level: .error)
            return
        }
        if let why = openLockLine {
            AppLog.log("tourney: OPEN REGISTRATION refused: the Raid table is in use (\(why))", level: .error)
            return
        }
        guard let ditto = bootstrap.ditto else {
            AppLog.log("tourney: can't open a registration: Ditto isn't running", level: .error)
            openFailedShown = true
            return
        }
        openFailedShown = false
        let now = Self.nowMs()
        let me = ditto.presence.graph.localPeer
        let doc = Tourney.TournamentDoc(
            tournamentId: UUID().uuidString.lowercased(), hostPeerKey: me.peerKey, hostName: "Host #\(DeviceCode.current)",
            format: currentFormat.wire, status: .registration, rules: rules.rulesVersion,
            protocol: Int(StreamHub.protocolVersion), eventName: table.sharedEvent.eventName ?? "",
            tableLabel: table.sharedEvent.tableLabel ?? "", seed: Int64.random(in: 1...Int64(Int32.max)),
            createdAtMs: now, updatedAtMs: now)
        cancelState = .idle
        take(doc)
        let id = doc.tournamentId
        TournamentSync.write(doc.writeDocument, into: Tourney.Collections.tournaments, ditto: ditto, label: "registration \(id)") { [weak self] ok in
            // Off the main actor (TournamentSync.write): hop before touching state.
            Task { @MainActor in
                if ok { self?.openWritten(id) } else { self?.openFailed(id) }
            }
        }
    }

    /// OPEN's full document landed. If the operator cancelled meanwhile (the host forgot `id`, or a cancel write is
    /// still running), that document may have put `status: registration` back over the cancel: write cancelled again.
    private func openWritten(_ id: String) { rewriteLanded(id, after: "open") }

    /// A document for `id` that carries a status (OPEN's, a relaunch's rewrite, START's `running`, the final result's
    /// `done`) landed. If the operator cancelled meanwhile (the host forgot `id`, or a cancel write is still running, which may have
    /// landed first) it may have put the registration back over the cancel: write cancelled again.
    /// `leavesDone`: the write named a champion (the final's result, or a change of it). Final review M3: for a
    /// tournament that ended here and was then forgotten (NEW TOURNAMENT, `endedHere`) nothing is cancelled: it stays done.
    private func rewriteLanded(_ id: String, after what: String, leavesDone: Bool = false) {
        guard Tourney.cancelAgain(afterFullWriteOf: id, openID: tournamentID, cancelWriting: cancelState == .writing,
                                  endedHere: endedHere, leavesDone: leavesDone) else {
            if leavesDone, endedHere.contains(id), tournamentID != id {
                AppLog.log("tourney: \(what) of \(id) landed after NEW TOURNAMENT; it ended here, so it stays done (not cancelled)",
                           level: .error)
            }
            return
        }
        guard let ditto = bootstrap.ditto else { return }
        AppLog.log("tourney: tournament \(id) was cancelled while its \(what) write was in flight; writing cancelled again", level: .error)
        let doc = Tourney.statusDocument(tournamentID: id, status: .cancelled, atMs: Self.nowMs())
        TournamentSync.write(doc, into: Tourney.Collections.tournaments, ditto: ditto, label: "cancelled \(id) (after \(what))")
    }

    /// Removes one entry for good (the tournament's `removed` map): that player id can't register again for it (a phone
    /// that clears its players gets a new id, so `text.removeMessage` promises only that this entry is out).
    /// `done` (optional): whether the removal was written (false when it was refused or failed).
    public func remove(playerID: String, done: (@Sendable (Bool) -> Void)? = nil) {
        guard let tournamentID, let ditto = bootstrap.ditto else { done?(false); return }
        guard stage == .registration, startWrite != .writing else {
            AppLog.log("tourney: REMOVE \(playerID) ignored: tournament \(tournamentID) has started or is starting", level: .error)
            done?(false)
            return
        }
        let doc = Tourney.removalDocument(tournamentID: tournamentID, playerID: playerID, atMs: Self.nowMs())
        TournamentSync.write(doc, into: Tourney.Collections.tournaments, ditto: ditto, label: "removal \(playerID) from \(tournamentID)",
                             completion: done)
    }

    /// Cancels the open registration or the running tournament: every phone sees it was cancelled; the host can switch
    /// back to RAID. The tournament (and `tourneyOpenID`) is kept until the write has succeeded: on a failure it stays
    /// open, so the operator can cancel again and a relaunch resumes it. Nothing to cancel once it is over. Phase 6: also
    /// from the RESUME card, where it wins over a RESUME in flight (dropped; RESUME is offered again if the cancel fails).
    public func cancel() {
        guard let tournamentID, stage == .registration || stage == .running || stage == .resumeOffered else { return }
        guard let ditto = bootstrap.ditto else {
            AppLog.log("tourney: can't cancel \(tournamentID): Ditto isn't running; still open", level: .error)
            cancelState = .failed
            return
        }
        guard cancelState != .writing else { return }
        cancelState = .writing
        // CANCEL wins: a match in play stops now, and `matchWrite` refuses while this write is in flight.
        matches?.stop()
        if var offer = resumeOffer, offer.tournamentID == tournamentID, offer.phase == .resuming {
            offer.cancelPressed()
            resumeOffer = offer
            resumeTask?.cancel()
            resumeTask = nil
            AppLog.log("tourney: CANCEL TOURNAMENT on the RESUME card: the RESUME of \(tournamentID) in flight is dropped")
        }
        let doc = Tourney.statusDocument(tournamentID: tournamentID, status: .cancelled, atMs: Self.nowMs())
        TournamentSync.write(doc, into: Tourney.Collections.tournaments, ditto: ditto, label: "cancelled \(tournamentID)") { [weak self] ok in
            // Off the main actor (TournamentSync.write): hop before touching state.
            Task { @MainActor in self?.cancelDone(tournamentID, ok: ok) }
        }
    }

    private func cancelDone(_ id: String, ok: Bool) {
        if tournamentID == id { cancelState = ok ? .idle : .failed }
        let switchToRaid = raidAfterCancel
        raidAfterCancel = false
        guard ok else {
            AppLog.log("tourney: cancelling \(id) failed; it is still open (CANCEL again)", level: .error)
            dropHostBots(because: "RR_TOURNEY=cancel could not close tournament \(id)")
            return
        }
        if tournamentID == id { forgetOpen() }
        if switchToRaid {
            mode = .raid
            AppLog.log("tourney: RR_TOURNEY=cancel: cancelled tournament \(id); the host is in \(currentMode == .raid ? "RAID" : "PVP TOURNAMENT")")
            // RR_HOST_BOTS kept through a re-adopted registration (fix6b): seated now that the host is in RAID.
            if currentMode == .raid, let seat = pendingHostBots {
                pendingHostBots = nil
                seat()
            }
        }
    }

    private func dropHostBots(because why: String) {
        guard pendingHostBots != nil else { return }
        pendingHostBots = nil
        AppLog.log("tourney: RR_HOST_BOTS not seated: \(why)", level: .error)
    }

    private func take(_ doc: Tourney.TournamentDoc) {
        tournamentID = doc.tournamentId
        openDoc = doc
        knownStatus = doc.status
        startWrite = .idle
        setMode(.tournament)
        currentFormat = doc.format == .twoVTwo ? .twoVTwo : .oneVOne
        UserDefaults.standard.set(doc.tournamentId, forKey: Self.openKey)
        UserDefaults.standard.set(doc.status == .running, forKey: Self.runningKey)
    }

    private func forgetOpen() {
        // Final review M3: a change of its final still landing later must not cancel a tournament that ended here.
        if stage == .done, let id = tournamentID { endedHere.insert(id) }
        matches?.stop()
        // Task 6 fix round 1: only now (CANCEL landed, NEW TOURNAMENT, the tournament forgotten) are the writes still out
        // forgotten; a CANCEL whose write failed keeps them, so a staff action after it still waits for them.
        matches?.forgetWrites()
        resumeTask?.cancel()
        resumeTask = nil
        resumeOffer = nil
        tournamentID = nil
        openDoc = nil
        knownStatus = nil
        startWrite = .idle
        Self.clearSaved()
    }

    /// OPEN's write failed three times: nothing reached the store, so there is no registration.
    private func openFailed(_ id: String) {
        guard tournamentID == id else { return }
        forgetOpen()
        openFailedShown = true
        AppLog.log("tourney: registration \(id) was not written; nothing is open", level: .error)
    }

    // MARK: - START and the finished tournament (phase 3)

    /// START TOURNAMENT: only while the board offers it and nothing is being written. Freezes the bracket from this
    /// device's documents now (`Ladder.freeze`); the count may have changed since START was shown, and then nothing is
    /// written (`.notFull`). Otherwise writes `Tourney.startDocument` (`status: running`); `tourneyOpenID` is kept.
    public func start() {
        guard let tournamentID, stage == .registration else {
            AppLog.log("tourney: START refused: no registration is open (\(stage))", level: .error)
            return
        }
        guard startWrite != .writing, cancelState != .writing else { return }
        guard let ditto = bootstrap.ditto else {
            AppLog.log("tourney: can't start \(tournamentID): Ditto isn't running", level: .error)
            startWrite = .failed
            return
        }
        let data = bootstrap.status.tourneyData
        guard rules.board(data, tournamentID: tournamentID)?.canStart == true,
              let frozen = rules.freeze(data, tournamentID: tournamentID) else {
            startWrite = .notFull
            AppLog.log("tourney: START \(tournamentID): the bracket is no longer full; nothing written", level: .error)
            return
        }
        startWrite = .writing
        let doc = Tourney.startDocument(tournamentID: tournamentID, start: frozen, atMs: Self.nowMs())
        let line = "\(frozen.entrants.count) players, \(frozen.matches.count) matches"
        TournamentSync.write(doc, into: Tourney.Collections.tournaments, ditto: ditto, label: "start \(tournamentID)") { [weak self] ok in
            // Off the main actor (TournamentSync.write): hop before touching state.
            Task { @MainActor in self?.startDone(tournamentID, ok: ok, line: line) }
        }
    }

    private func startDone(_ id: String, ok: Bool, line: String) {
        guard tournamentID == id else {
            // Cancelled and forgotten while START was in flight: its `running` may have landed over the cancel.
            if ok { rewriteLanded(id, after: "start") }
            return
        }
        guard ok else {
            startWrite = .failed
            AppLog.log("tourney: starting \(id) failed; registration is still open (START again)", level: .error)
            return
        }
        startWrite = .idle
        knownStatus = .running
        UserDefaults.standard.set(true, forKey: Self.runningKey)
        AppLog.log("tourney: started \(id): \(line)")
        rewriteLanded(id, after: "start")
    }

    /// After the final: back to the format picker (`.done` → `.setup`), still in PVP TOURNAMENT. Nothing is written.
    public func newTournament() {
        guard canStartNew else {
            if stage == .done {
                AppLog.log("tourney: NEW TOURNAMENT ignored: a change of the final is saving or has not been read back yet",
                           level: .error)
            }
            return
        }
        if let saving = matches?.saving {
            AppLog.log("tourney: NEW TOURNAMENT while a change of the final is \(saving == .stillSaving ? "still saving" : "saving"): "
                + "the change is dropped (it may still land in the old tournament's document)", level: .error)
        }
        forgetOpen()
    }

    /// Phase 6: NEW TOURNAMENT is offered on a finished tournament, but not while a staff change of the final is saving
    /// and not while a PLAY AGAIN of the final has landed but the document still reads `done` (this host knows it runs
    /// again: `knownStatus` `.running`); pressing it then would forget a tournament that is about to run again.
    /// Fix round 1: once the save reads "Still saving", NEW TOURNAMENT is the way out of a stuck change of the final (it
    /// stops the engine and drops the job: `forgetOpen`). `TourneyDoneRules.canStartNew`.
    public var canStartNew: Bool {
        TourneyDoneRules.canStartNew(done: stage == .done, saving: matches?.saving, reopenedHere: knownStatus == .running)
    }

    /// Phase 6: the staff match actions are greyed (a staff change is saving, or CANCEL is being written). CANCEL itself
    /// stays live.
    public var staffLocked: Bool { matches?.saving != nil || cancelState == .writing }

    /// `RR_TOURNEY_START=1`: press START once the bracket is full in this device's documents (bots' entries are still
    /// arriving) and every entry `RR_TOURNEY_REMOVE` removed in this launch (`removed`) is gone from it (Task 8 Bug 2),
    /// waiting up to 10 s; then wait for START's write.
    private func applyStartSwitch(removed: [String] = []) async {
        guard let tournamentID, stage == .registration else {
            AppLog.log("tourney: RR_TOURNEY_START: no registration is open (\(stage)); not started", level: .error)
            return
        }
        func ready() -> Bool {
            guard let board = rules.board(bootstrap.status.tourneyData, tournamentID: tournamentID) else { return false }
            return board.canStart && TourneySwitch.removalsLanded(removed, listed: board.rows.map(\.id))
        }
        for _ in 0..<Self.startWaitSteps where !ready() {
            do { try await Task.sleep(nanoseconds: Self.loadWaitStepNs) } catch { return }
        }
        guard let board = rules.board(bootstrap.status.tourneyData, tournamentID: tournamentID), ready() else {
            let board = rules.board(bootstrap.status.tourneyData, tournamentID: tournamentID)
            let left = removed.filter { id in board?.rows.contains { $0.id == id } == true }
            AppLog.log("tourney: RR_TOURNEY_START: the bracket is not full (\(board?.countLine ?? "not loaded"))"
                       + (left.isEmpty ? "" : " or RR_TOURNEY_REMOVE's \(left.joined(separator: ", ")) still listed")
                       + "; not started", level: .error)
            return
        }
        AppLog.log("tourney: RR_TOURNEY_START: starting \(tournamentID) (\(board.countLine))")
        start()
        while startWrite == .writing {
            do { try await Task.sleep(nanoseconds: Self.loadWaitStepNs) } catch { return }
        }
    }

    /// `RR_TOURNEY_ADVANCE`: once the running document has loaded, record the next test results in one
    /// `Tourney.resultDocument`; the final's result writes the champion, and the host then clears `tourneyOpenID`.
    private func applyAdvanceSwitch(_ value: String) async {
        guard let advance = TourneySwitch.advance(value) else {
            AppLog.log("tourney: RR_TOURNEY_ADVANCE=\(value) is not a number above 0 or all (optionally :bots); ignored", level: .error)
            return
        }
        // Wait for the running document only when this host knows it runs (re-adopted, or START just written); otherwise
        // there is nothing to wait for.
        guard let tournamentID, stage == .running || startWrite == .writing else {
            AppLog.log("tourney: RR_TOURNEY_ADVANCE: no tournament is running (\(stage)); nothing recorded", level: .error)
            return
        }
        for _ in 0..<Self.loadWaitSteps where rules.stage(bootstrap.status.tourneyData, tournamentID: tournamentID) != .running {
            do { try await Task.sleep(nanoseconds: Self.loadWaitStepNs) } catch { return }
        }
        guard rules.stage(bootstrap.status.tourneyData, tournamentID: tournamentID) == .running, let ditto = bootstrap.ditto else {
            AppLog.log("tourney: RR_TOURNEY_ADVANCE: tournament \(tournamentID) is not running here (\(stage)); nothing recorded",
                       level: .error)
            return
        }
        guard let result = rules.testAdvance(bootstrap.status.tourneyData, tournamentID: tournamentID, count: advance.count,
                                             botsWin: advance.botsWin) else {
            AppLog.log("tourney: RR_TOURNEY_ADVANCE: nothing left to record in \(tournamentID)", level: .error)
            return
        }
        let recorded = result.matches.filter { $0.status == .done }.count
        let doc = Tourney.resultDocument(tournamentID: tournamentID, result: result, atMs: Self.nowMs())
        let ok = await withCheckedContinuation { (done: CheckedContinuation<Bool, Never>) in
            TournamentSync.write(doc, into: Tourney.Collections.tournaments, ditto: ditto,
                                 label: "test results \(tournamentID)") { done.resume(returning: $0) }
        }
        guard ok else {
            AppLog.log("tourney: RR_TOURNEY_ADVANCE: writing the test results of \(tournamentID) failed", level: .error)
            return
        }
        AppLog.log("tourney: RR_TOURNEY_ADVANCE: recorded \(recorded) test result(s)")
        if let champion = result.champion { finished(tournamentID, champion: champion) }
    }

    /// The final's result was written: the tournament is over. `tourneyOpenID` is cleared (a relaunch starts in RAID) and
    /// the mode switch is free; the host keeps showing it until NEW TOURNAMENT.
    private func finished(_ id: String, champion: String) {
        guard tournamentID == id else {
            // Cancelled and forgotten while the result was in flight (as `startDone`): its `done` may have landed over
            // the cancel, so the cancel is written again (`Tourney.cancelAgain` is true once `id` is no longer shown), unless
            // it ended here before NEW TOURNAMENT (final review M3): then it stays done.
            rewriteLanded(id, after: "final result", leavesDone: true)
            return
        }
        knownStatus = .done
        Self.clearSaved()
        AppLog.log("tourney: tournament \(id) is over; champion \(champion)")
        // A CANCEL in flight (or done) must win over the result's `status: done`.
        rewriteLanded(id, after: "final result", leavesDone: true)
    }

    // MARK: - Match play (phase 4)

    /// The tournament the match engine serves: this host's, while it runs.
    private var runningID: String? { stage == .running ? tournamentID : nil }

    /// Booth ping (plan Decision 2, Task 4 ruling 4): who may stay linked to this host. The shown tournament while it is
    /// in registration, running or on the RESUME card; its entrants are the frozen bracket's people once the document has
    /// one, else the open registration's accepted entries (`TourneyLinkContext.of`), so START never leaves a gap. Asked at
    /// every engine step and link Hello: cached per tournament, stage and documents version.
    @ObservationIgnored private var linkContextCache: (key: String, value: TourneyLinkContext?)?
    private var linkContext: TourneyLinkContext? {
        let stage = stage
        let id = stage == .registration || stage == .running || stage == .resumeOffered ? tournamentID : nil
        let data = bootstrap.status.tourneyData
        let key = "\(id ?? "-")|\(stage)|\(data.version)"
        if let c = linkContextCache, c.key == key { return c.value }
        let value = id.flatMap { id in
            TourneyLinkContext.of(tournamentID: id, frozen: rules.hostRows(data, tournamentID: id).map(\.id),
                                  accepted: rules.board(data, tournamentID: id)?.rows.filter { !$0.overLimit }.map(\.id) ?? [])
        }
        linkContextCache = (key, value)
        return value
    }
    /// Phase 6: the running or finished tournament this host shows (a staff action on the final after it ended).
    private var shownID: String? { stage == .running || stage == .done ? tournamentID : nil }

    // MARK: - Staff actions (phase 6; each confirmed on the screen first)

    /// FORFEIT `team` (0 = side A, 1 = side B; in 2v2 the whole team) of the called or live match, or of the one just
    /// played. `expected` (Task 6, ruling f): the target its question was asked about (`staffTarget`); the engine refuses
    /// it, logged, once stale.
    public func forfeit(team: Int, expected: TourneyStaffTarget? = nil) { matches?.forfeit(team: team, expected: expected) }
    /// RESTART MATCH (the countdown or live match; a result just written becomes PLAY AGAIN); `expected` as for `forfeit`.
    public func restartMatch(expected: TourneyStaffTarget? = nil) { matches?.restartMatch(expected: expected) }
    /// The match the panel's FORFEIT and RESTART MATCH act on now, with its seats (a question captures it).
    public var staffTarget: TourneyStaffTarget? { matches?.staffTarget }
    /// CHANGE RESULT of `matchID`: `team` the winning side 0 / 1, nil = PLAY AGAIN.
    public func correctResult(matchID: String, team: Int?) { matches?.correct(matchID: matchID, team: team) }
    /// The CHANGE RESULT sheet for `matchID` (shared `Match.correctionSheet`); nil unless it can be corrected.
    public func correctionSheet(matchID: String) -> TourneyCorrectionSheet? {
        guard let shownID else { return nil }
        return rules.correctionSheet(bootstrap.status.tourneyData, tournamentID: shownID, matchID: matchID)
    }

    /// NEXT MATCH (1v1 and 2v2).
    public func nextMatch() { matches?.nextMatch() }

    /// START MATCH (enabled once every seat of the called match is ready).
    public func startMatch() { matches?.startMatch() }

    /// A match change (call, live, replay, result) through the same guards as START and the test results: only for
    /// the tournament this host runs, never while a CANCEL is being written; once it lands a cancel that raced it is
    /// written again (`rewriteLanded`), and the final's result ends the tournament (`finished`).
    private func matchWrite(_ change: TourneyMatchWrite) async -> Bool {
        // `RR_TOURNEY_SLOW_WRITES` (lab, Task 6): a staff write is held this long before it goes to Ditto, so its answer
        // (and the document change) come that much later and "Saving the result…" can be seen. The guards run after it.
        // Final fix wave, M4: RESUME's reset now comes this way too (through the engine's write path), and is held as before.
        if change.what.hasPrefix("staff ") || change.what.hasPrefix(Self.resetWhat) { await slowWrite(change.what) }
        let id = change.tournamentID
        // Phase 6: a finished tournament still takes a change of its final's result (CHANGE RESULT or a staff FORFEIT over
        // it: each names the champion; PLAY AGAIN reopens it), until NEW TOURNAMENT. Anything else is refused, and the
        // engine computes its next try again from the document (fix round 1).
        let finalFix = stage == .done && change.result.changesFinal
        guard tournamentID == id, stage == .running || finalFix, cancelState != .writing, let ditto = bootstrap.ditto else {
            AppLog.log("tourney match: \(change.what) not written: tournament \(id) is not running here, is being cancelled, "
                + "or Ditto isn't running", level: .error)
            return false
        }
        let doc = Tourney.resultDocument(tournamentID: id, result: change.result, atMs: Self.nowMs())
        let ok = await withCheckedContinuation { (done: CheckedContinuation<Bool, Never>) in
            TournamentSync.write(doc, into: Tourney.Collections.tournaments, ditto: ditto, label: "match \(change.what) in \(id)") {
                done.resume(returning: $0)
            }
        }
        guard ok else { return false }
        if let champion = change.result.champion {
            finished(id, champion: champion)
        } else {
            if change.result.reopen { reopened(id) }
            rewriteLanded(id, after: "match \(change.what)")
        }
        return true
    }

    /// The `TourneyMatchWrite.what` prefix of RESUME's live-match reset.
    private static let resetWhat = "RESUME reset of "

    /// `RR_TOURNEY_SLOW_WRITES=<ms>` (host, Task 6): each staff and RESUME document write is held this long; 0 = none.
    private var slowWritesMs: Int64 = 0

    /// Waits out `RR_TOURNEY_SLOW_WRITES` before one staff or RESUME write (logged; nothing when the switch is off).
    private func slowWrite(_ what: String) async {
        guard slowWritesMs > 0 else { return }
        AppLog.log("tourney: RR_TOURNEY_SLOW_WRITES: holding \(what) for \(slowWritesMs) ms")
        try? await Task.sleep(nanoseconds: UInt64(slowWritesMs) * 1_000_000)
    }

    /// `RR_TOURNEY_SLOW_WRITES=<ms>` (host, Task 6): 0…30000 ms; a bad value is logged and ignored (full speed).
    private func applySlowWritesSwitch(_ value: String?) {
        guard let value else { return }
        guard let ms = TourneySwitch.slowWritesMs(value) else {
            AppLog.log("tourney: RR_TOURNEY_SLOW_WRITES=\(value) is not 0…\(TourneySwitch.maxSlowWritesMs) ms; ignored (writes at full speed)",
                       level: .error)
            return
        }
        slowWritesMs = ms
        AppLog.log("tourney: RR_TOURNEY_SLOW_WRITES: each staff and RESUME write is held \(ms) ms")
    }

    /// PLAY AGAIN on the final landed (phase 6): the tournament runs again, so it is saved again as running (a relaunch
    /// finds it) and the mode stays locked.
    private func reopened(_ id: String) {
        guard tournamentID == id else { return }
        knownStatus = .running
        UserDefaults.standard.set(id, forKey: Self.openKey)
        UserDefaults.standard.set(true, forKey: Self.runningKey)
        AppLog.log("tourney: tournament \(id) runs again: its final will be played again")
    }

    /// `RR_TOURNEY_PLAY=auto`: once the running document has loaded, the engine presses NEXT MATCH and START MATCH
    /// itself through the whole tournament (logged by the engine, `tourney match: RR_TOURNEY_PLAY: …`).
    private func applyPlaySwitch() async {
        guard let tournamentID, stage == .running || startWrite == .writing else {
            AppLog.log("tourney: RR_TOURNEY_PLAY: no tournament is running (\(stage)); nothing played", level: .error)
            return
        }
        for _ in 0..<Self.loadWaitSteps where rules.stage(bootstrap.status.tourneyData, tournamentID: tournamentID) != .running {
            do { try await Task.sleep(nanoseconds: Self.loadWaitStepNs) } catch { return }
        }
        guard stage == .running, let matches else {
            AppLog.log("tourney: RR_TOURNEY_PLAY: tournament \(tournamentID) is not running here (\(stage)); nothing played",
                       level: .error)
            return
        }
        matches.autoPlay = true
        AppLog.log("tourney: RR_TOURNEY_PLAY=auto: playing tournament \(tournamentID) to the end")
    }

    /// RR_TOURNEY_START waits this long for the bracket to fill (40 × 250 ms = 10 s).
    private static let startWaitSteps = 40

    // MARK: - Launch: resume, RR_TOURNEY, RR_TOURNEY_BOTS

    /// At launch, once Ditto has started: re-adopts the saved open registration, then applies the host test switches
    /// (this launch only, never saved). `RR_TOURNEY=1v1|2v2`: PVP TOURNAMENT and OPEN REGISTRATION in that format (a
    /// re-adopted registration is kept instead). `RR_TOURNEY_BOTS=<n>|<class>,<class>+<class>,…`: one test entry per
    /// bot in the open registration (`TourneySwitch.bots`). `RR_TOURNEY_REMOVE=<playerId>,…`: REMOVE those entries.
    /// `RR_TOURNEY_START=1`: START once the bracket is full (up to 10 s). `RR_TOURNEY_ADVANCE=<n>|all[:bots]`: record
    /// test results in the running tournament. `RR_TOURNEY_PLAY=auto` (phase 4): play every match with no taps (NEXT
    /// MATCH, START MATCH once every seat is ready). `RR_TOURNEY_WATCH_CAP=<n>` (phase 5, at once): the spectator cap. `RR_TOURNEY=cancel`: last, CANCEL the open registration or running
    /// tournament and go back to RAID (a lab host nobody can tap is left with nothing open). Runs once per process.
    /// Phase 6: `RR_TOURNEY=resume`, and `RR_TOURNEY_ADVANCE` / `_PLAY=auto` / `_FORFEIT` / `_RESTART` / `_CORRECT`, press
    /// RESUME once the RESUME card shows (`TourneySwitch.impliesResume`; the launch waits for it to land before those
    /// switches); `RR_TOURNEY=cancel` wins and cancels the tournament from the card.
    ///
    /// `seatHostBots` (`RR_HOST_BOTS`) runs once the saved registration is resolved without re-adopting it, or at once
    /// when nothing is saved, so before `RR_TOURNEY` (which then stays in RAID: the table is in use). With a registration
    /// re-adopted the bots are not seated (logged).
    public func applyLaunchSwitches(seatHostBots: (() -> Void)? = nil) {
        guard launchTask == nil else { return }
        let env = ProcessInfo.processInfo.environment
        pendingHostBots = seatHostBots
        resumeSwitchNames = TourneySwitch.resumeSwitches(env: env)
        resumeImplied = TourneySwitch.impliesResume(env: env)
        applyWatchCapSwitch(env["RR_TOURNEY_WATCH_CAP"])
        applyNoShowSwitch(env["RR_TOURNEY_NOSHOW"])
        applySlowWritesSwitch(env["RR_TOURNEY_SLOW_WRITES"])
        launchTask = Task { [weak self] in
            await self?.resumeSaved()
            // Phase 6: the switches after this one need the tournament served, so a RESUME they implied must land first.
            await self?.waitForImpliedResume()
            let cancelling = TourneySwitch.host(env["RR_TOURNEY"]) == .cancel
            if !cancelling { self?.applyFormatSwitch(env["RR_TOURNEY"]) }
            if let bots = env["RR_TOURNEY_BOTS"] { await self?.writeBots(bots) }
            // Task 8 Bug 2: START waits for the removals' writes and for the board to show them.
            var removed: [String] = []
            if let ids = env["RR_TOURNEY_REMOVE"] { removed = await self?.applyRemoveSwitch(ids) ?? [] }
            if TourneySwitch.start(env["RR_TOURNEY_START"]) { await self?.applyStartSwitch(removed: removed) }
            if let advance = env["RR_TOURNEY_ADVANCE"] { await self?.applyAdvanceSwitch(advance) }
            if let play = env["RR_TOURNEY_PLAY"] {
                if !TourneySwitch.play(play) {
                    AppLog.log("tourney: RR_TOURNEY_PLAY=\(play) is not auto; ignored", level: .error)
                } else if cancelling {
                    AppLog.log("tourney: RR_TOURNEY_PLAY=auto ignored: RR_TOURNEY=cancel wins in this launch", level: .error)
                } else {
                    await self?.applyPlaySwitch()
                }
            }
            // Phase 6 lab presses (host only; RR_TOURNEY=cancel wins).
            let staffSwitches = ["RR_TOURNEY_FORFEIT", "RR_TOURNEY_RESTART", "RR_TOURNEY_CORRECT"].filter { env[$0] != nil }
            if cancelling, !staffSwitches.isEmpty {
                AppLog.log("tourney: \(staffSwitches.joined(separator: ", ")) ignored: RR_TOURNEY=cancel wins in this launch", level: .error)
            } else if !staffSwitches.isEmpty {
                await self?.applyStaffSwitches(forfeit: env["RR_TOURNEY_FORFEIT"], restart: env["RR_TOURNEY_RESTART"],
                                               correct: env["RR_TOURNEY_CORRECT"])
            }
            if cancelling { self?.applyCancelSwitch() }
        }
    }

    /// `RR_TOURNEY_NOSHOW=<seconds>` (phase 6): the no-show hint clock for this launch (5…600 s). Anything else is logged
    /// and the default (60 s) stays.
    private func applyNoShowSwitch(_ value: String?) {
        guard let value else { return }
        guard let ms = TourneySwitch.noShowMs(value) else {
            AppLog.log("tourney: RR_TOURNEY_NOSHOW=\(value) is not 5…600 seconds; the clock stays "
                       + "\((matches?.noShowMs ?? TourneyMatchCore.defaultNoShowMs) / 1000) s", level: .error)
            return
        }
        guard let matches else {
            AppLog.log("tourney: RR_TOURNEY_NOSHOW=\(value) ignored: this host plays no matches", level: .error)
            return
        }
        matches.noShowMs = ms
        AppLog.log("tourney: RR_TOURNEY_NOSHOW: \(ms / 1000) s")
    }

    /// Phase 6 lab presses, once the shown tournament's document has loaded: `RR_TOURNEY_FORFEIT=auto` (press FORFEIT for
    /// a seat when its no-show clock runs out), `RR_TOURNEY_RESTART=<seconds>` (press RESTART MATCH once, that long into
    /// the first live match), `RR_TOURNEY_CORRECT=<matchId>:a|b|again` (one CHANGE RESULT now). A bad value is logged and
    /// ignored.
    private func applyStaffSwitches(forfeit: String?, restart: String?, correct: String?) async {
        if let forfeit, !TourneySwitch.forfeit(forfeit) {
            AppLog.log("tourney: RR_TOURNEY_FORFEIT=\(forfeit) is not auto; ignored", level: .error)
        }
        if let restart, TourneySwitch.restartMs(restart) == nil {
            AppLog.log("tourney: RR_TOURNEY_RESTART=\(restart) is not 1…600 seconds; ignored", level: .error)
        }
        if let correct, TourneySwitch.correct(correct) == nil {
            AppLog.log("tourney: RR_TOURNEY_CORRECT=\(correct) is not <matchId>:a|b|again; ignored", level: .error)
        }
        let autoForfeit = TourneySwitch.forfeit(forfeit)
        let restartMs = TourneySwitch.restartMs(restart)
        let fix = TourneySwitch.correct(correct)
        guard autoForfeit || restartMs != nil || fix != nil else { return }
        guard let tournamentID, let matches else {
            AppLog.log("tourney: RR_TOURNEY_FORFEIT / RESTART / CORRECT: no tournament is shown here (\(stage)); nothing pressed",
                       level: .error)
            return
        }
        let shown = { (s: Tourney.Status?) in s == .running || s == .done }
        for _ in 0..<Self.loadWaitSteps where !shown(rules.stage(bootstrap.status.tourneyData, tournamentID: tournamentID)) {
            do { try await Task.sleep(nanoseconds: Self.loadWaitStepNs) } catch { return }
        }
        guard shownID == tournamentID else {
            AppLog.log("tourney: RR_TOURNEY_FORFEIT / RESTART / CORRECT: tournament \(tournamentID) has not started here (\(stage)); "
                       + "nothing pressed", level: .error)
            return
        }
        if autoForfeit {
            matches.autoForfeit = true
            AppLog.log("tourney: RR_TOURNEY_FORFEIT=auto: FORFEIT is pressed for a seat whose no-show clock runs out")
        }
        if let restartMs {
            matches.restartAfterMs = restartMs
            AppLog.log("tourney: RR_TOURNEY_RESTART: RESTART MATCH \(restartMs / 1000) s into the first live match")
        }
        if let fix {
            AppLog.log("tourney: RR_TOURNEY_CORRECT: CHANGE RESULT \(fix.matchID) → \(fix.team.map { $0 == 0 ? "a" : "b" } ?? "again")")
            matches.correct(matchID: fix.matchID, team: fix.team)
        }
    }

    /// `RR_TOURNEY_WATCH_CAP=<n>` (phase 5): how many phones may watch a match at once for this launch (0…40; 0 answers
    /// every WATCH "full", it does not turn watching off). Given, it also holds while the table is switched to Bluetooth
    /// only (otherwise the cap in force there is 0: `TourneyMatchCore.effectiveWatchCap`). Anything else is logged and the
    /// default stays.
    private func applyWatchCapSwitch(_ value: String?) {
        guard let value else { return }
        guard let cap = TourneySwitch.watchCap(value) else {
            AppLog.log("tourney: RR_TOURNEY_WATCH_CAP=\(value) is not 0…\(TourneySwitch.maxWatchCap); the cap stays "
                       + "\(matches?.watchCap ?? TourneyMatchCore.defaultWatchCap)", level: .error)
            return
        }
        guard let matches else {
            AppLog.log("tourney: RR_TOURNEY_WATCH_CAP=\(value) ignored: this host plays no matches", level: .error)
            return
        }
        matches.watchCap = cap
        AppLog.log("tourney: RR_TOURNEY_WATCH_CAP: \(cap) (also on Bluetooth only)")
    }

    /// `RR_TOURNEY_REMOVE`: REMOVE each listed entry from the open registration (the button's write); refused with a log
    /// line when none is open. Returns once every write has landed (Task 8 Bug 2: `RR_TOURNEY_START` comes after), with
    /// the ids whose removal was written.
    private func applyRemoveSwitch(_ value: String) async -> [String] {
        let ids = TourneySwitch.removals(value)
        if let tournamentID, stage != .registration {
            AppLog.log("tourney: RR_TOURNEY_REMOVE=\(value): tournament \(tournamentID) has started; ignored", level: .error)
            return []
        }
        guard let tournamentID, bootstrap.ditto != nil, !ids.isEmpty else {
            AppLog.log("tourney: RR_TOURNEY_REMOVE=\(value): no open registration (or no ids, or Ditto isn't running); ignored",
                       level: .error)
            return []
        }
        var written: [String] = []
        for id in ids {
            AppLog.log("tourney: RR_TOURNEY_REMOVE: removing \(id) from \(tournamentID)")
            let ok = await withCheckedContinuation { (done: CheckedContinuation<Bool, Never>) in
                remove(playerID: id) { done.resume(returning: $0) }
            }
            if ok { written.append(id) }
        }
        return written
    }

    /// `RR_TOURNEY=cancel`: CANCEL the open registration through `cancel()` (its write, its failure line), then RAID
    /// once it is written. A tournament that just finished (`RR_TOURNEY_ADVANCE` recorded the final in this launch) has
    /// nothing to cancel: NEW TOURNAMENT and RAID, so the Raid seats open again. With none open, nothing to do but say so.
    private func applyCancelSwitch() {
        if let tournamentID, stage == .done {
            newTournament()
            mode = .raid
            AppLog.log("tourney: RR_TOURNEY=cancel: tournament \(tournamentID) is over; nothing to cancel; the host is in "
                + (currentMode == .raid ? "RAID" : "PVP TOURNAMENT"))
            if currentMode == .raid, let seat = pendingHostBots {
                pendingHostBots = nil
                seat()
            }
            return
        }
        guard let tournamentID, stage == .registration || stage == .running || stage == .resumeOffered else {
            AppLog.log("tourney: RR_TOURNEY=cancel: no registration or running tournament is open (\(launchState), \(stage)); "
                + "nothing cancelled", level: .error)
            return
        }
        let what = switch stage {
        case .running: "running tournament"
        case .resumeOffered: "running tournament (not resumed, from the RESUME card)"
        default: "registration"
        }
        AppLog.log("tourney: RR_TOURNEY=cancel: cancelling \(what) \(tournamentID)")
        raidAfterCancel = true
        cancel()
        if cancelState != .writing { // refused at once (Ditto not running): logged by cancel()
            raidAfterCancel = false
            dropHostBots(because: "RR_TOURNEY=cancel could not close tournament \(tournamentID)")
        }
    }

    /// How long the launch waits for this device's tournament documents (or the host's new one) to load.
    private static let loadWaitSteps = 80, loadWaitStepNs: UInt64 = 250_000_000

    private var documentsLoaded: Bool {
        let status = bootstrap.status
        guard bootstrap.tournaments != nil, status.tourneyData.version > 0,
              let count = status.tourneyCounts[Tourney.Collections.tournaments] else { return false }
        return count == status.tourneyData.tournaments.count
    }

    private func resumeSaved() async {
        guard let saved = UserDefaults.standard.string(forKey: Self.openKey), !saved.isEmpty else {
            gate.decided()
            launchResolved()
            return
        }
        for _ in 0..<Self.loadWaitSteps {
            if let ditto = bootstrap.ditto {
                let me = ditto.presence.graph.localPeer
                let found = rules.tournament(bootstrap.status.tourneyData, tournamentID: saved)
                switch Tourney.resume(savedID: saved, loaded: documentsLoaded, found: found,
                                      raidTableInUse: raidTableInUse,
                                      hostPeerKey: me.peerKey, hostName: "Host #\(DeviceCode.current)", nowMs: Self.nowMs(),
                                      rulesVersion: rules.rulesVersion, protocolVersion: Int(StreamHub.protocolVersion)) {
                case .nothingSaved:
                    gate.decided()
                    launchResolved()
                    return
                case .wait:
                    break
                case .forget(let reason):
                    Self.clearSaved()
                    gate.decided()
                    launchResolved()
                    AppLog.log("tourney: not resuming registration \(saved): \(Self.text(reason))")
                    return
                case .cancel(.timedOut):
                    // `resume` never returns it (only `afterWait`); decide as after the wait.
                    await decideAfterWait(why: "after the timed-out wait")
                    return
                case .cancel(.otherVersion):
                    AppLog.log("tourney: registration \(saved) was opened by another build (rules \(found?.rules.map(String.init) ?? "none"), "
                        + "protocol \(found?.protocol.map(String.init) ?? "none"); this build \(rules.rulesVersion), \(StreamHub.protocolVersion)); "
                        + "cancelling it", level: .error)
                    await cancelSaved(why: "opened by another build")
                    return
                case .hold(let reason):
                    gate.hold(reason)
                    AppLog.log("tourney: registration \(saved) not resumed yet: the Raid table is in use (as RR_TOURNEY); "
                        + "resolved again once it is idle, no OPEN REGISTRATION until then", level: .error)
                    watchRaidTable()
                    return
                case .adopt(let doc):
                    guard gate.mayAdopt(openID: tournamentID) else {
                        // Can't happen while the gate refuses OPEN; kept as a guard. A registration is open, so the gate is done.
                        gate.decided()
                        AppLog.log("tourney: registration \(saved) not resumed: \(tournamentID ?? "") is already open", level: .error)
                        return
                    }
                    adopted(doc)
                    AppLog.log("tourney: resumed registration \(saved)")
                    // Wait for it: a later CANCEL (RR_TOURNEY=cancel, RR_TOURNEY_REMOVE, the operator) must be ordered after it.
                    let ok = await withCheckedContinuation { (done: CheckedContinuation<Bool, Never>) in
                        TournamentSync.write(doc.writeDocument, into: Tourney.Collections.tournaments, ditto: ditto,
                                             label: "registration \(saved) (resumed)") { done.resume(returning: $0) }
                    }
                    if ok {
                        // CANCEL is live from `take` on: if it was pressed while the rewrite was in flight, the rewrite
                        // may have landed over it.
                        rewriteLanded(saved, after: "relaunch")
                    } else {
                        AppLog.log("tourney: rewriting the resumed registration \(saved) failed", level: .error)
                    }
                    return
                case .offerResume(let id):
                    offerResume(id, found: found)
                    return
                }
            }
            do { try await Task.sleep(nanoseconds: Self.loadWaitStepNs) } catch {
                AppLog.log("tourney: the wait for registration \(saved) was cancelled; it stays saved (\(launchState))", level: .error)
                return
            }
        }
        AppLog.log("tourney: saved tournament \(saved) not resolved in time (the tournament documents did not load); "
            + "deciding on what this device has now", level: .error)
        await decideAfterWait(why: "after the timed-out wait")
    }

    /// The saved running tournament `id` (`found`, as read back) is this launch's: PVP TOURNAMENT with the RESUME card
    /// (phase 6, Decision 6), the Raid seats paused, the engine parked and nothing written until RESUME. A switch that
    /// implies RESUME presses it now; `RR_TOURNEY=cancel` wins (its CANCEL comes at the end of the launch switches).
    private func offerResume(_ id: String, found: Tourney.TournamentDoc?) {
        guard gate.mayAdopt(openID: tournamentID), let doc = found else {
            gate.decided()
            AppLog.log("tourney: running tournament \(id) not resumed: \(tournamentID ?? "") is already open", level: .error)
            return
        }
        resumeOffer = Tourney.ResumeOffer(tournamentID: id)
        adopted(doc)
        AppLog.log("tourney: running tournament \(id) found at launch: RESUME card shown; nothing is written and no match "
            + "is served until RESUME (or CANCEL TOURNAMENT)")
        if resumeImplied {
            AppLog.log("tourney: \(resumeSwitchNames.joined(separator: ", ")) implies RESUME: pressing RESUME on \(id)")
            resume()
        } else if !resumeSwitchNames.isEmpty {
            AppLog.log("tourney: \(resumeSwitchNames.joined(separator: ", ")) would press RESUME on \(id); RR_TOURNEY=cancel "
                + "wins: it is cancelled instead", level: .error)
        } else {
            AppLog.log("tourney: waiting for RESUME or CANCEL TOURNAMENT on \(id)")
        }
    }

    /// RESUME (phase 6): only on the RESUME card, never while a CANCEL is being written, one at a time. Writes the host
    /// document (`Tourney.adoptRunningWrites`: who serves it) until it lands, retried after 1 s, 2 s, 4 s, then every 5 s;
    /// then the engine serves the tournament (the stage reads `.running`) and a match that was live is written back to
    /// `called`, so it starts again from the beginning.
    public func resume() {
        guard let tournamentID, stage == .resumeOffered, var offer = resumeOffer, offer.tournamentID == tournamentID else {
            AppLog.log("tourney: RESUME ignored: no RESUME card is shown (\(stage))", level: .error)
            return
        }
        guard let g = offer.press(cancelWriting: cancelState == .writing) else {
            AppLog.log("tourney: RESUME of \(tournamentID) ignored: "
                + (cancelState == .writing ? "CANCEL TOURNAMENT is being written" : "it is already being written"), level: .error)
            return
        }
        resumeOffer = offer
        AppLog.log("tourney: RESUME \(tournamentID): writing its host document")
        resumeTask?.cancel()
        let id = tournamentID
        resumeTask = Task { [weak self] in await self?.runResume(id, generation: g) }
    }

    /// RESUME's host-document write, tried until it lands or the RESUME is dropped (CANCEL, the tournament forgotten).
    private func runResume(_ id: String, generation g: Int) async {
        while !Task.isCancelled {
            guard tournamentID == id, resumeOffer?.phase == .resuming else { return }
            var ok = false
            if let ditto = bootstrap.ditto {
                let me = ditto.presence.graph.localPeer
                // The reset is written after the host document lands, from a fresh read (`resetLiveMatch`).
                let writes = Tourney.adoptRunningWrites(tournamentID: id, hostPeerKey: me.peerKey, hostName: "Host #\(DeviceCode.current)",
                                                        reset: nil, atMs: Self.nowMs())
                await slowWrite("RESUME host of \(id)")
                ok = await withCheckedContinuation { (done: CheckedContinuation<Bool, Never>) in
                    TournamentSync.write(writes.host, into: Tourney.Collections.tournaments, ditto: ditto,
                                         label: "host of \(id) (RESUME)") { done.resume(returning: $0) }
                }
            } else {
                AppLog.log("tourney: RESUME \(id): Ditto isn't running", level: .error)
            }
            guard tournamentID == id, var offer = resumeOffer else { return }
            let next = offer.written(ok: ok, generation: g)
            resumeOffer = offer
            switch next {
            case .drop:
                AppLog.log("tourney: RESUME \(id): a write answered after the RESUME was dropped; ignored")
                return
            case .serve:
                resumeTask = nil
                AppLog.log("tourney: resumed running tournament \(id): its host document landed; serving it")
                matches?.wake()
                await resetLiveMatch(id)
                return
            case .retry(let ms):
                AppLog.log("tourney: RESUME \(id): writing its host document failed (\(offer.failures) tries); trying again in "
                    + "\(Double(ms) / 1000) s", level: .error)
                do { try await Task.sleep(nanoseconds: UInt64(ms) * 1_000_000) } catch { return }
            }
        }
    }

    /// After RESUME landed: a match that was live when the host stopped goes back to `called` (phase 4, plan Decision 6:
    /// the engine's room is gone, so it is played again from the start; the shared `Match.relaunch`, from a fresh read).
    /// No status in it (no cancel race); written through the same guards as the other writes, while the engine is idle,
    /// and tried again after 1 s, 2 s, 4 s, then every 5 s (`Tourney.ResumeOffer.retryDelayMs`) until it lands or no
    /// match is live any more.
    private func resetLiveMatch(_ id: String) async {
        var failures = 0
        while !Task.isCancelled {
            guard tournamentID == id, stage == .running else { return }
            if cancelState != .writing, matches?.core.engineIdle ?? true, let ditto = bootstrap.ditto {
                guard let reset = rules.relaunch(bootstrap.status.tourneyData, tournamentID: id) else {
                    if failures > 0 { AppLog.log("tourney: running tournament \(id) has no live match to reset any more") }
                    return
                }
                if let core = matches?.core {
                    // Final fix wave, M4: through the engine's write path (counted in its `inFlight`, with an echo), so a
                    // staff action pressed meanwhile waits for the reset to land and show, and never lands under it.
                    let what = Self.resetWhat + id
                    let answer: Bool? = await withCheckedContinuation { (done: CheckedContinuation<Bool?, Never>) in
                        if !core.hostWrite(reset, tournamentID: id, what: what, done: { done.resume(returning: $0) }) {
                            done.resume(returning: nil)
                        }
                    }
                    switch answer {
                    case true?:
                        AppLog.log("tourney: resumed running tournament \(id): its live match is called again")
                        return
                    case false?:
                        AppLog.log("tourney: resetting the live match of the running tournament \(id) failed", level: .error)
                    case nil:
                        AppLog.log("tourney: running tournament \(id): its live match's reset waits (the match engine is busy)",
                                   level: .error)
                    }
                } else {
                    let doc = Tourney.resultDocument(tournamentID: id, result: reset, atMs: Self.nowMs())
                    if await writeReset(doc, of: id, ditto: ditto) { return }
                }
            } else {
                AppLog.log("tourney: running tournament \(id): its live match's reset waits (a CANCEL or match write is in "
                    + "flight, or Ditto isn't running)", level: .error)
            }
            failures += 1
            let ms = Tourney.ResumeOffer.retryDelayMs(failures: failures)
            AppLog.log("tourney: trying the reset of \(id)'s live match again in \(Double(ms) / 1000) s", level: .error)
            do { try await Task.sleep(nanoseconds: UInt64(ms) * 1_000_000) } catch { return }
        }
    }

    /// Writes the relaunch reset of `id`'s live match straight to Ditto (only a host that plays no matches, `matches` nil);
    /// true once it landed (logged either way).
    private func writeReset(_ reset: [String: Any?], of id: String, ditto: Ditto) async -> Bool {
        await slowWrite("RESUME reset of \(id)")
        let resetOK = await withCheckedContinuation { (done: CheckedContinuation<Bool, Never>) in
            TournamentSync.write(reset, into: Tourney.Collections.tournaments, ditto: ditto,
                                 label: "live match of \(id) back to called (resumed)") { done.resume(returning: $0) }
        }
        if resetOK {
            AppLog.log("tourney: resumed running tournament \(id): its live match is called again")
            rewriteLanded(id, after: "relaunch reset")
        } else {
            AppLog.log("tourney: resetting the live match of the running tournament \(id) failed", level: .error)
        }
        return resetOK
    }

    /// The launch switches after `resumeSaved` need the tournament served and its live match reset: when the switches
    /// implied RESUME and it was pressed, wait (up to 20 s, as the other launch waits, plus `RR_TOURNEY_SLOW_WRITES`'s
    /// hold of each of RESUME's two writes: `TourneySwitch.resumeWaitMs`) for its host document to land and
    /// then for the document to show no live match (`resetLiveMatch` landed and was read back; `TourneySwitch.resumeWait`),
    /// so `RR_TOURNEY_ADVANCE` / `_CORRECT` / `_RESTART` never compute from the stale live match. Both keep trying after.
    private func waitForImpliedResume() async {
        guard resumeImplied, let id = tournamentID, resumeOffer?.tournamentID == id else { return }
        func wait() -> TourneySwitch.ResumeWait {
            TourneySwitch.resumeWait(served: stage != .resumeOffered,
                                     liveInDocument: rules.relaunch(bootstrap.status.tourneyData, tournamentID: id) != nil)
        }
        // Lab run (final fix wave): the usual 20 s, plus RR_TOURNEY_SLOW_WRITES's hold of RESUME's two writes.
        let waitMs = TourneySwitch.resumeWaitMs(slowWritesMs: slowWritesMs)
        let steps = Int((waitMs + Int64(Self.loadWaitStepNs / 1_000_000) - 1) / Int64(Self.loadWaitStepNs / 1_000_000))
        if slowWritesMs > 0 {
            AppLog.log("tourney: RR_TOURNEY_SLOW_WRITES: the switches after RESUME wait up to \(waitMs / 1000) s for it and its reset")
        }
        for _ in 0..<steps where wait() != .settled {
            do { try await Task.sleep(nanoseconds: Self.loadWaitStepNs) } catch { return }
        }
        switch wait() {
        case .settled:
            AppLog.log("tourney: RESUME of \(id) landed and no match is live in its document; the switches after it run")
        case .resume:
            AppLog.log("tourney: RESUME of \(id) has not landed in \(waitMs / 1000) s; the switches after it find "
                + "nothing running (RESUME keeps trying)", level: .error)
        case .reset:
            AppLog.log("tourney: RESUME of \(id) landed, but its live match is not shown back to called after "
                + "\(waitMs / 1000) s; the switches after it run on the document as it is (the reset keeps trying)",
                level: .error)
        }
    }

    /// Final review #2. The wait timed out, or a held cancel is about to be tried again: decide on a fresh read
    /// (`Tourney.afterWait`) rather than cancel blind. A running tournament read now shows the RESUME card; one this host last
    /// knew running but can't read yet is held and decided again in 5 s (never cancelled); a registration is cancelled
    /// as in phase 2.
    private func decideAfterWait(why: String) async {
        guard let saved = UserDefaults.standard.string(forKey: Self.openKey), !saved.isEmpty else {
            gate.decided()
            launchResolved()
            return
        }
        let ditto = bootstrap.ditto
        let found = ditto == nil ? nil : rules.tournament(bootstrap.status.tourneyData, tournamentID: saved)
        let decision = Tourney.afterWait(
            savedID: saved, loaded: ditto != nil && documentsLoaded, found: found,
            lastKnownRunning: UserDefaults.standard.bool(forKey: Self.runningKey), raidTableInUse: raidTableInUse,
            hostPeerKey: ditto?.presence.graph.localPeer.peerKey ?? "", hostName: "Host #\(DeviceCode.current)",
            nowMs: Self.nowMs(), rulesVersion: rules.rulesVersion, protocolVersion: Int(StreamHub.protocolVersion))
        switch decision {
        case .nothingSaved:
            gate.decided()
            launchResolved()
        case .forget(let reason):
            Self.clearSaved()
            gate.decided()
            launchResolved()
            AppLog.log("tourney: not resuming tournament \(saved): \(Self.text(reason))")
        case .offerResume(let id):
            if ditto != nil {
                offerResume(id, found: found)
            } else {
                holdRunning(saved, why: why) // can't happen (nothing is read without Ditto); kept as a guard
            }
        case .hold(.runningUnread):
            holdRunning(saved, why: why)
        case .hold(let reason):
            gate.hold(reason)
            AppLog.log("tourney: tournament \(saved) not resumed yet: the Raid table is in use; resolved again once it is idle",
                       level: .error)
            watchRaidTable()
        case .cancel(let reason):
            if reason == .otherVersion {
                AppLog.log("tourney: tournament \(saved) was opened by another build; cancelling it", level: .error)
            }
            await cancelSaved(why: reason == .otherVersion ? "opened by another build" : why)
        case .adopt, .wait:
            // `afterWait` never returns these; cancel as phase 2 did.
            await cancelSaved(why: why)
        }
    }

    /// A tournament this host last knew running can't be read yet: held (seats paused, no OPEN) and decided again in 5 s.
    private func holdRunning(_ saved: String, why: String) {
        if gate.phase != .held(.runningUnread) {
            AppLog.log("tourney: running tournament \(saved) can't be read yet (\(why)); held, not cancelled: decided "
                + "again every \(Self.cancelRetryNs / 1_000_000_000) s (seats paused, no OPEN REGISTRATION until then)",
                level: .error)
        }
        gate.hold(.runningUnread)
        retryCancel(why: why)
    }

    /// The saved registration or running tournament is this launch's (PVP TOURNAMENT, seats paused by the mode). With
    /// `RR_HOST_BOTS` set, the bots wait for `RR_TOURNEY=cancel` to close it, or are not seated at all.
    private func adopted(_ doc: Tourney.TournamentDoc) {
        let saved = doc.tournamentId
        take(doc)
        gate.decided()
        launchPaused = false // tournament mode pauses the seats from here on
        applySeatPause()
        guard pendingHostBots != nil else { return }
        if TourneySwitch.host(ProcessInfo.processInfo.environment["RR_TOURNEY"]) == .cancel {
            // fix6b: RR_TOURNEY=cancel closes it and goes back to RAID; the bots are seated then (cancelDone).
            AppLog.log("tourney: RR_HOST_BOTS waits: tournament \(saved) was resumed; seated once RR_TOURNEY=cancel has closed it")
        } else {
            pendingHostBots = nil
            AppLog.log("tourney: RR_HOST_BOTS not seated: tournament \(saved) was resumed (PVP TOURNAMENT takes no Raid seats)",
                       level: .error)
        }
    }

    /// While the saved registration is held by the Raid table: once a second (call: a timer, kept simple; the table's
    /// use is observable now, `TableHost.tableUse`), check whether the table is idle (no room
    /// started, nobody seated); then resolve again (`resumeSaved`: adopt if still valid, else forget).
    private func watchRaidTable() {
        guard watchTask == nil else { return }
        watchTask = Task { [weak self] in
            while let self, self.gate.phase == .held(.raidTableInUse) {
                do { try await Task.sleep(nanoseconds: 1_000_000_000) } catch { return }
                guard !self.raidTableInUse, self.gate.retryWhenRaidTableIdle() else { continue }
                AppLog.log("tourney: the Raid table is idle; resolving the saved registration again")
                self.watchTask = nil
                await self.resumeSaved()
                return
            }
            self?.watchTask = nil
        }
    }

    /// The wait timed out, or the saved registration was opened by another build: cancel it (so none is left open with
    /// nobody serving it) and only then clear it. If the cancel can't be written, the id stays saved, OPEN stays refused
    /// and the seats stay paused, and the cancel is tried again every 5 s in the background (fix6 P5) until it is written.
    private func cancelSaved(why: String) async {
        guard let saved = gate.cancelSaved() else { return }
        guard let ditto = bootstrap.ditto else {
            gate.noSync()
            AppLog.log("tourney: registration \(saved) could not be cancelled (\(why)): Ditto isn't running", level: .error)
            cancelHeld(why: why)
            return
        }
        let doc = Tourney.statusDocument(tournamentID: saved, status: .cancelled, atMs: Self.nowMs())
        let ok = await withCheckedContinuation { (done: CheckedContinuation<Bool, Never>) in
            TournamentSync.write(doc, into: Tourney.Collections.tournaments, ditto: ditto, label: "cancelled \(saved) (\(why))") {
                done.resume(returning: $0)
            }
        }
        gate.cancelWritten(ok: ok)
        if ok {
            Self.clearSaved()
            AppLog.log("tourney: cancelled registration \(saved) \(why)")
            launchResolved()
        } else {
            AppLog.log("tourney: cancelling registration \(saved) failed", level: .error)
            cancelHeld(why: why)
        }
    }

    /// The saved registration's cancel failed: try again in 5 s, or after `cancelTriesBeforeHandOver` failures hand it to
    /// the operator (fix6b P5).
    private func cancelHeld(why: String) {
        if gate.handOverDue { handOverSaved(); return }
        AppLog.log("tourney: trying the cancel again in \(Self.cancelRetryNs / 1_000_000_000) s (seats paused, no OPEN "
            + "REGISTRATION until then; \(gate.cancelFailures) of \(Tourney.LaunchGate.cancelTriesBeforeHandOver) tries failed)",
            level: .error)
        retryCancel(why: why)
    }

    /// Ruling (fix6b P5): after 3 failed cancels the saved registration is taken as this launch's open one, without
    /// rewriting it: PVP TOURNAMENT, its board (with REMOVE) and CANCEL TOURNAMENT showing the failure line. Phones see a
    /// registration the host shows and can cancel; CANCEL is the operator's retry, and once it is written the host can
    /// go back to RAID. No background retry and no log lines after this.
    private func handOverSaved() {
        guard let saved = gate.handOver() else { return }
        tournamentID = saved
        openDoc = rules.tournament(bootstrap.status.tourneyData, tournamentID: saved)
        if let doc = openDoc { currentFormat = doc.format == .twoVTwo ? .twoVTwo : .oneVOne }
        launchPaused = false
        setMode(.tournament)
        cancelState = .failed
        dropHostBots(because: "the saved registration \(saved) could not be closed and is shown for CANCEL")
        AppLog.log("tourney: could not cancel registration \(saved) after \(Tourney.LaunchGate.cancelTriesBeforeHandOver) tries; "
            + "showing it in PVP TOURNAMENT for CANCEL TOURNAMENT", level: .error)
    }

    /// How often a failed cancel of the saved registration is tried again.
    private static let cancelRetryNs: UInt64 = 5_000_000_000

    /// While the saved registration's cancel is held (it failed, or Ditto wasn't running): try it again every 5 s, as
    /// `watchRaidTable` resolves a Raid-table hold (`Tourney.LaunchGate.cancelSaved` accepts a held gate).
    private func retryCancel(why: String) {
        guard cancelRetryTask == nil else { return }
        cancelRetryTask = Task { [weak self] in
            do { try await Task.sleep(nanoseconds: Self.cancelRetryNs) } catch { return }
            guard let self else { return }
            self.cancelRetryTask = nil
            guard self.gate.retryDue else { return }
            if self.gate.phase != .held(.runningUnread) {
                AppLog.log("tourney: deciding again about the saved tournament before trying its cancel again (\(why))")
            }
            // Final review #2: decide on a fresh read first; a running tournament gets the RESUME card, never a blind cancel.
            await self.decideAfterWait(why: why)
        }
    }

    private static func text(_ reason: Tourney.ForgetReason) -> String {
        switch reason {
        case .notFound: "no such document on this device (older than 24 h, or never written)"
        case .closed(let status): "it is \(status.rawValue)"
        case .tooOld: "older than 24 h"
        }
    }

    private func applyFormatSwitch(_ value: String?) {
        guard let value else { return }
        guard let pick = TourneySwitch.host(value) else {
            AppLog.log("tourney: RR_TOURNEY=\(value) is not 1v1, 2v2, cancel or resume on a host; ignored", level: .error)
            return
        }
        if pick == .resume {
            // Pressed in `offerResume` once the card shows (`resumeImplied`); only said here when there is none.
            if resumeOffer == nil {
                if gate.resolvingSaved {
                    AppLog.log("tourney: RR_TOURNEY=resume: no RESUME card yet (\(launchState)); RESUME is pressed once it shows")
                } else {
                    AppLog.log("tourney: RR_TOURNEY=resume: no running tournament was found at launch; nothing to resume",
                               level: .error)
                }
            }
            return
        }
        if let tournamentID {
            if stage == .running || stage == .resumeOffered {
                AppLog.log("tourney: RR_TOURNEY=\(value): tournament \(tournamentID) is running\(stage == .resumeOffered ? " (RESUME card)" : ""); kept")
            } else {
                AppLog.log("tourney: RR_TOURNEY=\(value): registration \(tournamentID) is already open; kept")
            }
            return
        }
        guard !gate.resolvingSaved else {
            AppLog.log("tourney: RR_TOURNEY=\(value): the saved registration is unresolved this launch; ignored", level: .error)
            return
        }
        mode = .tournament
        guard currentMode == .tournament else {
            AppLog.log("tourney: RR_TOURNEY=\(value): the Raid table is in use; staying in RAID", level: .error)
            return
        }
        format = pick == .twoVTwo ? .twoVTwo : .oneVOne
        openRegistration()
    }

    /// `RR_TOURNEY_BOTS`: one test entry per bot (`bot: true`, `peerKey` ""), ids `bot-<deviceCode>-<n>`, names as the
    /// Raid's host bots ("Bot " + `TableHost.botNames` in turn, then numbered: `TourneySwitch.botName`, so no two bots in
    /// one tournament share a name), `registeredAt` now + n ms so the order is stable; a
    /// prebuilt pair shares a fresh code from the shared rule (2v2; in 1v1 both are solos).
    private func writeBots(_ value: String) async {
        guard let tournamentID, let doc = openDoc, let ditto = bootstrap.ditto, stage == .registration else {
            if let tournamentID, stage != .registration {
                AppLog.log("tourney: RR_TOURNEY_BOTS=\(value): tournament \(tournamentID) has started; ignored", level: .error)
            } else {
                AppLog.log("tourney: RR_TOURNEY_BOTS=\(value) needs an open registration; ignored", level: .error)
            }
            return
        }
        let specs = TourneySwitch.bots(value, classes: table.catalog.classes.map(\.id))
        guard !specs.isEmpty else {
            AppLog.log("tourney: RR_TOURNEY_BOTS=\(value) names no bots; ignored", level: .error)
            return
        }
        // The team codes come from the shared rule, which reads the tournament document: wait for it to load.
        for _ in 0..<Self.loadWaitSteps where rules.tournament(bootstrap.status.tourneyData, tournamentID: tournamentID) == nil {
            do { try await Task.sleep(nanoseconds: Self.loadWaitStepNs) } catch { return }
        }
        let twoVTwo = doc.format == .twoVTwo
        let teamCount = twoVTwo ? specs.filter(\.team).count : 0
        var codes = rules.newTeamCodes(bootstrap.status.tourneyData, tournamentID: tournamentID, count: teamCount,
                                       seed: Int64.random(in: 1...Int64(Int32.max)))
        guard codes.count == teamCount else {
            AppLog.log("tourney: RR_TOURNEY_BOTS=\(value): registration \(tournamentID) did not load; no bots written", level: .error)
            return
        }
        let names = table.botNames
        let device = DeviceCode.current
        let now = Self.nowMs()
        var n = 0
        for spec in specs {
            let code = twoVTwo && spec.team ? codes.removeFirst() : ""
            for classID in spec.classes {
                n += 1
                let id = "bot-\(device)-\(n)"
                let name = TourneySwitch.botName(n, names: names)
                let at = now + Int64(n)
                let entry = Tourney.EntryDoc(
                    tournamentId: tournamentID, playerId: id, heroId: id, name: name, heroClass: classID,
                    portraitId: Portraits.ids.randomElement() ?? 1, peerKey: "", deviceCode: device, registeredAtMs: at,
                    withdrawn: false, rules: doc.rules, protocol: doc.protocol, teamCode: code, teamAtMs: at, bot: true)
                let label = "\(id) (\(name), \(classID)\(code.isEmpty ? "" : ", team \(code)"))"
                TournamentSync.write(entry.writeDocument, into: Tourney.Collections.entries, ditto: ditto, label: "bot entry \(label)") { ok in
                    if ok { AppLog.log("tourney: wrote bot entry \(label) into \(tournamentID)") } // AppLog is thread-safe
                }
            }
        }
    }

    private static func nowMs() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }
}
