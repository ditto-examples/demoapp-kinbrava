@_spi(PreviewDataStreams) import DittoSwift
import Foundation
import Observation
import RRFormat
import RRProto
import RRSfx

/// A seated player as the host screen shows them.
public struct TablePlayer: Identifiable, Sendable, Equatable {
    public var id: Int { slot }
    public let slot: Int
    public var peerKey: String
    public var playerID: String      // hex of Hello.player_id; the rules key
    public var deviceName: String
    /// `deviceName` came from presence (the hero name), not the class fallback: it is never replaced by the fallback
    /// once the phone drops out of presence (`SeatName`).
    public var nameKnown = false
    public var classID: String
    public var portraitID: Int
    /// Aim reticle (0…1), shown while the player drags a card.
    public var x: Double = 0.5
    public var y: Double = 0.5
    public var aiming = false
    public var aimCard: UInt32 = 0
    public var connected = true
    /// A host bot: no phone; its `BotEngine` plays the seat in memory (peer key "bot:<n>").
    public var bot: BotLevel?
    public var isBot: Bool { bot != nil }
    /// The run record's view of the seat (event stats): the hero id (frozen once the run starts; a bot's own id), the
    /// phone's claim-code hash (the code stays on the phone) and bot mode, sticky for the run (`RunSeatState`).
    public var seat = RunSeatState()
    /// The device code from presence metadata (`code`), kept for the record after the phone has gone.
    public var deviceCode: String = ""
}

/// Something the host scene should animate.
public struct SceneEvent: Identifiable, Sendable {
    public enum Kind: Sendable {
        /// A player's card landed (damage numbers, combo banners) or a support card was played.
        case cast(slot: Int, cardName: String, outcome: RaidCastOutcome, targetSlot: Int?)
        case attack(monsterIndex: Int, slot: Int, damage: Int, blocked: Bool, dodged: Bool, guardSlot: Int?, knockedDown: Bool)
        case poison(monsterIndex: Int, damage: Int)
        case splash(damage: Int)
        case healed(slot: Int, amount: Int, quality: RaidCatchQuality?)
        case up(slot: Int)
        case loot(slot: Int, name: String)
        case cleared(clean: Bool, points: Int)
        /// A telegraphed ability landed (its hits follow as `attack`s).
        case ability(monsterIndex: Int, name: String, signature: Bool)
        /// A hero's Interrupt cancelled an ability.
        case interrupted(monsterIndex: Int, slot: Int?, name: String)
        /// The room clock ran out.
        case enraged
        /// The boss fell.
        case victory(score: Int)
        /// A monster's recovery landed: it healed `amount` (Adam Fish's Executive Recovery).
        case recovered(monsterIndex: Int, name: String, amount: Int)
        /// A monster entered phase two after its recovery (landed or interrupted).
        case phaseTwo(monsterIndex: Int)
    }
    public let id: Int
    public let kind: Kind
}

/// How a raid ended: shown on the host and every phone until the host goes back to the lobby.
public struct RaidResults: Sendable, Equatable {
    /// True: no connected hero was left up. False: won, or the host ended the raid.
    public let defeat: Bool
    public let roomsCleared: Int
    public let score: Int
    /// The boss fell (RAID_OUTCOME_VICTORY).
    public let victory: Bool
    /// Rooms in the run, the boss room included (0 = unknown).
    public let roomCount: Int

    public init(defeat: Bool, roomsCleared: Int, score: Int, victory: Bool = false, roomCount: Int = 0) {
        self.defeat = defeat; self.roomsCleared = roomsCleared; self.score = score
        self.victory = victory; self.roomCount = roomCount
    }

    /// DEFEAT, VICTORY or RAID OVER (ended by the host).
    public var title: String { victory ? "VICTORY" : (defeat ? "DEFEAT" : "RAID OVER") }
}

/// Host side of a Raid table: join code and `tables` document, seats, the room's rules, and
/// the stream traffic: Hello → Welcome, Cast → CastResult (rr_ctrl), State at 10 Hz (rr_live).
///
/// `tables` document (docs/02-technical-architecture.md, written per the Ditto data-modeling
/// skill): composite `_id` {eventId, tableNo} so permissions can scope by event; one writer
/// (this host), so every field is a plain register. Players subscribe to the event and find
/// the host by `joinCode`.
@MainActor
@Observable
public final class TableHost {
    public static let eventID = "dev"

    public let tableNo: Int
    public private(set) var joinCode: String
    public private(set) var players: [Int: TablePlayer] = [:] {
        // Every name that sat here, so a potion taker who left before CONTINUE still reads as themselves.
        didSet {
            for p in players.values { nameBook.remember(p.playerID, label(p)) }
            mirrorTableUse()
        }
    }
    /// The Raid table in use (a room started or a seat taken), observable: the tournament screens read it
    /// (`TournamentHost.raidTableInUse`). Mirrored from the rules by `mirrorTableUse`.
    public let tableUse = RaidTableUse()
    /// A room started, observable (the rules' own `started` is not: views that only read it never redraw).
    public var roomStarted: Bool { tableUse.roomStarted }

    /// Mirrors the rules' `started` and the seat count into `tableUse`: on every change made here and every tick.
    private func mirrorTableUse() { tableUse.update(roomStarted: rules.started, seated: players.count) }
    /// Every player's label by player id, kept after they leave (the TREASURE row's takers, `NameBook`).
    public private(set) var nameBook = NameBook()
    /// A seated player's label: the hero name, else the class (`PlayerLabel`, `RaidCatalog.className`).
    public func label(_ p: TablePlayer) -> String { PlayerLabel.name(name: p.deviceName, classTitle: catalog.className(p.classID)) }
    /// The name of a seat whose hero name presence never gave: `PlayerLabel`'s class fallback (never the peer key).
    private func unnamedLabel(_ p: TablePlayer) -> String { PlayerLabel.name(name: nil, classTitle: catalog.className(p.classID)) }
    public private(set) var hub: StreamHub?
    public private(set) var error: String?
    public private(set) var tablePublished = false
    /// Why the table takes no new seats (`TournamentHost` sets it, with `pauseLine`). `.tournament`: PVP TOURNAMENT
    /// mode; a Hello from a phone that has no seat is refused with `JOIN_REFUSAL_TOURNAMENT` ("This table is running a
    /// PvP tournament…"). `.launch`: a registration saved by the last launch is still being resolved (fix5 N6); refused
    /// with `JOIN_REFUSAL_STARTING` ("This table is starting up…", fix6: no tournament back-off on the phone). A phone
    /// already seated keeps its seat (the mode can only be entered, and a registration opened, with the table idle).
    public enum SeatPause: Sendable, Equatable { case none, launch, tournament }
    public var seatPause: SeatPause = .none
    /// The line the host shows in place of the JOIN CODE while the seats are paused (the shared `raidPaused` or
    /// `raidStarting`), nil when they aren't: the sidebar, System Configuration and the raid scene all show it (fix6 R2).
    public var pauseLine: String?
    /// The table takes no new seats (either pause).
    public var seatsPaused: Bool { seatPause != .none }
    /// Latest view of the room (10 Hz).
    public private(set) var snapshot: RaidSnapshot?
    /// Host time (`nowMs`) the snapshot was taken at: the scene runs countdowns on from it between snapshots.
    public private(set) var snapshotAtMs: Int64 = 0
    public private(set) var events: [SceneEvent] = []
    public var comboCount: Int { snapshot?.combos ?? 0 }
    /// Set when the presenter switches the whole table's transports; nil = never switched.
    public private(set) var tableTransports: TransportMode?

    public let rules: RaidRules
    public var catalog: RaidCatalog { rules.catalog }
    /// Set when the raid is over (lost, or ended by the host); cleared by `backToLobby()`.
    public private(set) var results: RaidResults?
    /// The room results screen after a cleared room (and after the boss room, into VICTORY); nil while a room is
    /// fought. Refreshed with every State (its countdown) and whenever readiness changes.
    public private(set) var roomResults: RoomResultsBoard?
    /// Between rooms: the results wait for CONTINUE (not the boss room's).
    public var betweenRooms: Bool { roomResults.map { !$0.lastRoom } ?? false }
    /// The players' majority vote (sets the revive window); fixed once the raid has started.
    public var difficulty: RaidDifficulty { rules.difficulty }
    /// Test runs: `RR_AUTOSTART=1` starts the room on the first phone's Hello; `RR_AUTOSTART=3` waits until
    /// three seats are filled (bots included), so several phones can join before it starts.
    public var autoStartSeats = Int(ProcessInfo.processInfo.environment["RR_AUTOSTART"] ?? "") ?? 0
    public var autoStart: Bool { autoStartSeats > 0 }
    /// System Configuration (difficulty, event), saved on this host; `RR_DIFFICULTY`, `RR_EVENT` and
    /// `RR_TABLE_LABEL` win for this launch without being saved.
    public private(set) var settings: SettingsStore<HostSettings>
    /// The event name and table label phones see (the `tables` document). A change made during a run
    /// waits for the lobby, so the run in progress keeps the label it started with.
    public private(set) var sharedEvent = TableEvent()
    /// The event and table this run started with (project 2 stamps run records with it).
    public private(set) var runEvent = TableEvent()
    /// This run's id (the `runs` record's `_id.runId`, sent to phones in PhaseChange.run_id); nil in the lobby.
    public private(set) var runID: String?
    /// When the run's first room started (epoch ms).
    private var runStartedAtMs: Int64 = 0
    /// The last run record this host wrote (diagnostics; a re-send writes the same document again).
    public private(set) var lastRunRecord: Stats.RunRecord?

    private var slotsByPlayer: [String: Int] = [:]
    private var recentCasts: [String: [UInt32]] = [:]
    /// Lobby: when each player's streams were last seen missing (seat freed after 5 s).
    private var lostSince: [String: Date] = [:]  // per player, last 64 cast ids (dedupe)
    private var nextEventID = 1
    private var tick: UInt32 = 0
    private let startUptime = DispatchTime.now().uptimeNanoseconds
    private var loop: Task<Void, Never>?
    private var consumer: Task<Void, Never>?
    private var arenaSubscription: DittoSyncSubscription?

    // Host bots (docs/superpowers/specs/2026-11-18-demo-bots-design.md): seats played by the shared bot
    // in memory. They get the envelopes a phone would get and their replies go through `handle`.
    /// Makes a bot (over the shared C++ `BotPlayer`, NativeRaidBot.swift).
    public var botFactory: ((BotLevel, String) -> BotEngine)?
    /// Bot hero names ("Bot Mira"), from balance.json `bots.names`.
    public var botNames: [String] = ["Mira"]
    private var botEngines: [String: BotEngine] = [:]  // by peer key "bot:<n>"
    private var nextBotNo = 1

    public init(rules: RaidRules) {
        self.rules = rules
        let defaults = UserDefaults.standard
        var no = defaults.integer(forKey: "tableNo")
        if no == 0 { no = Int.random(in: 1...9999); defaults.set(no, forKey: "tableNo") }
        tableNo = no
        // RR_HOST_CODE (test runs) fixes the join code so players can be launched with RR_JOIN_CODE.
        joinCode = ProcessInfo.processInfo.environment["RR_HOST_CODE"].map { String($0.uppercased().prefix(4)) } ?? Self.makeJoinCode()
        let env = ProcessInfo.processInfo.environment
        settings = SettingsStore(key: HostSettings.key, fallback: HostSettings()) { HostSettings.applyLaunchSwitches(&$0, environment: env) }
        rules.setHostDifficulty(settings.effective.difficulty.raid)
        sharedEvent = TableEvent(settings.effective.event)
        runEvent = sharedEvent
        applyDittoOfficeSwitch()
    }

    /// `RR_DITTO_OFFICE=1` (test runs, until the secret entry exists): every run from this launch is Ditto Office, the
    /// hidden one-room level with Adam Fish (asked for again in each lobby, since a run clears it). Never saved.
    public let dittoOfficeSwitch = ProcessInfo.processInfo.environment["RR_DITTO_OFFICE"] == "1"

    /// `RR_FANOUT=1` (test runs, host only): phones without a seat get the same 10 Hz traffic as seated ones, to
    /// measure how many phones one host can stream to. A Hello that finds no seat is not refused (the phone keeps
    /// rr_ctrl and rr_live open with Ping/Pong), and every State tick also sends the lowest seat's State (slot 0's once seated)
    /// on rr_live to each such phone. Seated phones are unaffected; with no seat at all there is no State to send.
    /// The host logs `fanout: <n> peers with rr_live, <sent>/s sent, <refused> refused` every 5 s (`fanOut`).
    public let fanoutTest = ProcessInfo.processInfo.environment["RR_FANOUT"] == "1"

    private func applyDittoOfficeSwitch() {
        guard dittoOfficeSwitch, !rules.started, rules.specialRun == nil else { return }
        if rules.requestDittoOffice() {
            specialRun = rules.specialRun
            snapshot = rules.snapshot(nowMs: nowMs)
            snapshotAtMs = nowMs
            AppLog.log("next run: Ditto Office (RR_DITTO_OFFICE)")
        }
    }

    // MARK: Ditto Office (the hidden level)

    /// The hidden run set for the next run or this one (`RaidSpecialRun.dittoOffice`), nil for a normal run. Mirrors
    /// the rules so the screens update when it changes.
    public private(set) var specialRun: String?

    /// The lobby: no run started and no results screen up (the secret entry and "back to normal" only work here).
    public var inLobby: Bool { !rules.started && results == nil }

    /// The host lobby's DITTO OFFICE banner is up: the next run is Ditto Office.
    public var dittoOfficeNext: Bool { inLobby && specialRun == RaidSpecialRun.dittoOffice }

    /// The secret entry: the presence viewer's search (`SecretEntry`). `adam_fish` in the lobby makes the next run
    /// Ditto Office and returns true (the viewer closes); during a run it does nothing. False for any other search.
    @discardableResult
    public func secretSearch(_ query: String) -> Bool {
        switch SecretEntry.outcome(query, inLobby: inLobby) {
        case .search:
            return false
        case .ignored:
            AppLog.log("secret entry ignored: a run is in progress")
            return false
        case .dittoOffice:
            guard rules.requestDittoOffice() else { return false }
            dittoOfficeChanged()
            AppLog.log("next run: Ditto Office (secret entry)")
            return true
        }
    }

    /// The banner's "back to normal": the next run is the table's normal run again. Lobby only.
    public func backToNormal() {
        guard inLobby, rules.clearDittoOffice() else { return }
        dittoOfficeChanged()
        AppLog.log("next run: back to normal")
    }

    /// The lobby's next run changed: the scene (the Office Cubes or the start wing) and every phone's lobby follow.
    private func dittoOfficeChanged() {
        specialRun = rules.specialRun
        snapshot = rules.snapshot(nowMs: nowMs)
        snapshotAtMs = nowMs
        broadcastPhase()
    }

    // MARK: System Configuration

    /// GRAPHICS from the System Configuration screen (the booth's live match): saved and applied at once.
    public func setEffects(_ choice: EffectsChoice) {
        if choice != settings.saved.effects || choice != settings.effective.effects { settings.update { $0.effects = choice } }
        GraphicsSetting.choice = choice
        AppLog.log("graphics: \(choice.title)")
    }

    /// A SOUND press from the System Configuration screen: saved and applied at once, per field (`SettingsStore.setSound`:
    /// a launch switch on a field the user didn't touch is never saved).
    public func setSound(_ change: SoundChange) {
        settings.setSound(change)
        SoundPlayer.shared.apply(settings.effective.sound)
    }

    /// The host's difficulty (System Configuration): PLAYERS VOTE, or a fixed pick that overrides the votes.
    /// It never changes a run in progress: the rules hold it until the table is back in the lobby.
    public func setDifficultyChoice(_ choice: DifficultyChoice) {
        settings.update { $0.difficulty = choice }
        rules.setHostDifficulty(choice.raid)
        snapshot = rules.snapshot(nowMs: nowMs)
        snapshotAtMs = nowMs
        if !rules.started { broadcastPhase() }
        AppLog.log("difficulty: \(choice.title)\(rules.started ? " (from the next run)" : "")")
    }

    /// The host's fixed difficulty in force (nil = the players' vote).
    public var lockedDifficulty: RaidDifficulty? { rules.lockedDifficulty }
    /// A difficulty change waiting for the next run (`.some(nil)` = back to the players' vote).
    public var pendingDifficulty: RaidDifficulty?? { rules.pendingHostDifficulty }

    /// Event mode, event name and table label (System Configuration). Saved now; phones see it in the
    /// lobby (`tables` document), and a run in progress keeps the label it started with.
    public func setEvent(_ event: EventSettings) {
        guard event != settings.effective.event else { return }
        settings.update { $0.event = event }
        AppLog.log("event: \(event.enabled ? "on" : "off") \"\(event.name)\" table \"\(event.tableLabel)\"")
        shareEventIfInLobby()
    }

    /// The event phones see differs from the settings, and waits for the lobby.
    public var eventPending: Bool { sharedEvent != TableEvent(settings.effective.event) }

    private func shareEventIfInLobby() {
        guard !rules.started else { return }
        let next = TableEvent(settings.effective.event)
        runEvent = next
        guard next != sharedEvent else { return }
        sharedEvent = next
        if let ditto { Task { await publishTable(ditto: ditto) } }
    }

    /// Letters that can't be misread for each other or for digits.
    static func makeJoinCode() -> String {
        let alphabet = Array("ACDEFHJKMNPRTUVWXY")
        return String((0..<4).map { _ in alphabet.randomElement()! })
    }

    /// Host milliseconds since launch (the rules' clock).
    public var nowMs: Int64 { Int64((DispatchTime.now().uptimeNanoseconds - startUptime) / 1_000_000) }

    public func start(ditto: Ditto?) async {
        // The app's GRAPHICS choice for the booth (here, not in init, so a host built by a test leaves the global alone).
        GraphicsSetting.choice = settings.effective.effects
        SoundPlayer.shared.apply(settings.effective.sound)
        guard let ditto, hub == nil else { return }
        self.ditto = ditto
        let hub = StreamHub(ditto: ditto, role: .host)
        self.hub = hub
        do {
            try hub.bind()
        } catch {
            self.error = "Bind failed: \(error.localizedDescription)"
            return
        }
        consumer = Task { [weak self] in
            for await message in hub.messages { self?.handle(message) }
        }
        await publishTable(ditto: ditto)
        // Hosts hold the event's Arena matches too (docs/02, "Subscriptions"), so a host between two
        // phones can relay the lobby document: a peer only forwards documents it holds itself
        // (sync-subscriptions skill, "Trace every hop").
        arenaSubscription = try? ditto.sync.registerSubscription(
            query: "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId",
            arguments: ["eventId": Self.eventID]
        )
        // Game loop at 20 Hz; State goes out every other tick (10 Hz).
        loop = Task { [weak self] in
            var n = 0
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 50_000_000)
                n += 1
                self?.step(sendState: n % 2 == 0)
            }
        }
    }

    // MARK: Room

    public var canStart: Bool { !rules.started && !players.isEmpty }

    public func startRoom() {
        guard !rules.started, results == nil else { return }
        rules.startRoom(nowMs: nowMs)
        mirrorTableUse()
        runEvent = sharedEvent
        // A new run: its record's id, sent to every phone with the phase (phones keep their code under it). Each seat's
        // hero id is frozen and its bot mode counts for the whole run from here.
        for slot in players.keys { players[slot]?.seat.runStarted() }
        runID = UUID().uuidString.lowercased()
        runStartedAtMs = Self.epochMs()
        lastRunRecord = nil
        broadcastPhase()
        AppLog.log("room \(rules.snapshot(nowMs: nowMs).roomIndex + 1) started with \(players.count) player(s)")
    }

    private func step(sendState: Bool) {
        defer { mirrorTableUse() } // anything else that changed the rules' `started`
        tickBots()
        let now = nowMs
        // After the raid is over the room stands still until the host goes back to the lobby.
        let newRoom = results == nil ? rules.tick(nowMs: now) : false
        handleRuleEvents()
        if newRoom { roomResults = nil; broadcastPhase() }
        guard sendState else { return }
        let view = rules.snapshot(nowMs: now)
        snapshot = view
        snapshotAtMs = now
        refreshConnected()
        refreshRoomResults(nowMs: now)
        if view.won && results == nil { finish(defeat: false, view) }
        if view.lost && results == nil { finish(defeat: true, view) }
        sendStates(view, nowMs: now)
    }

    /// The host ends a raid in progress ("Raid over" on every screen).
    public func endRaid() {
        guard rules.started, results == nil else { return }
        rules.end() // nothing can be cast after RAID OVER (a bot restarted on the results screen, a late Cast)
        finish(defeat: false, rules.snapshot(nowMs: nowMs))
    }

    /// Closes the Raid table so the host can leave RAID (the host menu's PVP TOURNAMENT, after asking): a raid in progress
    /// ends as End raid does (its record is written, RAID OVER), the table goes back to the lobby, the bots go, and each
    /// seated phone is told `JOIN_REFUSAL_TOURNAMENT` and loses its seat (the phone leaves the table and its Raid join
    /// screen says "This table is running a PvP tournament…", as a phone turned away at the door). Afterwards
    /// `tableUse.inUse` is false, so the shared mode rule lets the switch through.
    public func closeTable() {
        if rules.started, results == nil { endRaid() }
        if results != nil { backToLobby() }
        for (slot, player) in players {
            if player.isBot {
                botEngines[player.peerKey] = nil
            } else {
                refuse(player.peerKey, .tournament)
            }
            players[slot] = nil
            slotsByPlayer[player.playerID] = nil
            lostSince[player.playerID] = nil
            rules.removePlayer(id: player.playerID)
            AppLog.log("\(player.deviceName) left the table (the host closed it)")
        }
        mirrorTableUse()
        snapshot = rules.snapshot(nowMs: nowMs)
        snapshotAtMs = nowMs
        broadcastPhase()
    }

    /// After the results: players who left during the raid lose their seat, everyone else is back in
    /// the lobby alive, and the table opens to new players again.
    public func backToLobby() {
        guard results != nil else { return }
        for (slot, player) in players where !player.connected {
            players[slot] = nil
            slotsByPlayer[player.playerID] = nil
            lostSince[player.playerID] = nil
            rules.removePlayer(id: player.playerID)
        }
        rules.reset(nowMs: nowMs)
        mirrorTableUse()
        specialRun = rules.specialRun // a hidden run is for one run only (the rules cleared it)
        applyDittoOfficeSwitch()
        results = nil
        roomResults = nil
        runID = nil
        for slot in players.keys { players[slot]?.seat.backToLobby() }
        snapshot = rules.snapshot(nowMs: nowMs)
        snapshotAtMs = nowMs
        broadcastPhase()
        shareEventIfInLobby() // an event change made during the run
        AppLog.log("back to the lobby with \(players.count) player(s)")
    }

    private func finish(defeat: Bool, _ view: RaidSnapshot) {
        // VICTORY: the whole run's results already went out with the boss clear's `.resultsUpdated` (handled
        // earlier in the same step), so every phone has them before the PhaseChange below.
        refreshRoomResults(nowMs: nowMs)
        results = RaidResults(defeat: defeat, roomsCleared: view.roomIndex + (view.cleared ? 1 : 0), score: view.score,
                              victory: view.won, roomCount: view.roomCount)
        broadcastPhase()
        saveRunRecord(final: true)
        AppLog.log(view.won ? "raid won, score \(view.score)"
                   : (defeat ? "raid lost in room \(view.roomIndex + 1), score \(view.score)" : "raid ended by the host, score \(view.score)"))
    }

    // MARK: Run records (event stats)

    static func epochMs() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

    /// This run's `runs` record from the rules and the seats, or nil outside a run.
    private func buildRunRecord() -> Stats.RunRecord? {
        guard let runID else { return nil }
        let seats = players.values.sorted { $0.slot < $1.slot }.map { p in
            RunSeatInput(playerID: p.playerID, heroID: p.seat.heroID, deviceCode: p.isBot ? DeviceCode.current : p.deviceCode,
                         characterName: p.deviceName, portraitID: p.portraitID, isBot: p.isBot || p.seat.isBotRow,
                         codeHash: p.isBot ? nil : p.seat.recordHash)
        }
        return rules.runRecord(runID: runID, startedAtMs: runStartedAtMs, endedAtMs: Self.epochMs(), hostCode: DeviceCode.current,
                               tableLabel: runEvent.tableLabel ?? "", eventName: runEvent.eventName, seats: seats, nowMs: nowMs)
    }

    /// Writes the run's final record (victory, defeat, End raid) with `ON ID CONFLICT DO UPDATE`: one document per run
    /// id, replacing a partial record written when the host left mid-run. The full document shape is written every time
    /// (`writeDocument`: no field left out, so the merge keeps nothing stale). Never blocks the game: failures are logged.
    private func saveRunRecord(final: Bool) {
        guard let ditto, let record = buildRunRecord() else { return }
        if final { lastRunRecord = record }
        StatsSync.write(record.writeDocument, into: Stats.Collections.runs, ditto: ditto,
                        label: "\(record.runId) (\(record.outcome.rawValue), score \(record.score), \(record.players.count) players\(record.hasBots ? ", bots" : ""), \(record.players.filter { $0.codeHash != nil }.count) codes [\(record.players.compactMap { $0.codeHash.map { String($0.prefix(8)) } }.joined(separator: " "))]\(final ? "" : ", run still going"))", onConflict: final ? .update : .keepExisting)
    }

    /// The host app is going to the background or quitting during a run: save what the run has so far (outcome
    /// "ended"), so the players' codes still find a record. Written with `ON ID CONFLICT DO NOTHING`, so this partial
    /// record (or a late retry of it) never replaces anything; the final record replaces it. `wait`: block up to 1.5 s
    /// for the write (quitting). `completion` runs when the write is done (the background task's end); it also runs at
    /// once when there is nothing to save.
    public func saveRunInProgress(wait: Bool, completion: (@Sendable () -> Void)? = nil) {
        guard rules.started, results == nil, let ditto, let record = buildRunRecord() else { completion?(); return }
        let label = "\(record.runId) (run still going: host leaving, \(record.players.count) players)"
        if wait {
            _ = StatsSync.writeAndWait(record.writeDocument, into: Stats.Collections.runs, ditto: ditto, label: label, onConflict: .keepExisting)
            completion?()
        } else {
            StatsSync.write(record.writeDocument, into: Stats.Collections.runs, ditto: ditto, label: label, onConflict: .keepExisting,
                            completion: completion)
        }
    }

    /// The host's CONTINUE on the room results: the next room starts for everyone on the next tick.
    public func hostContinue() {
        guard betweenRooms, rules.hostContinue(nowMs: nowMs) else { return }
        AppLog.log("host continued from room \((roomResults?.roomIndex ?? 0) + 1)'s results")
    }

    /// The rules' results as the host screen shows them (names and portraits from the seats).
    private func refreshRoomResults(nowMs now: Int64) {
        guard let r = rules.results(nowMs: now) else { roomResults = nil; return }
        let rows: [RoomResultsBoard.Row] = r.heroes.compactMap { h in
            guard let p = players.values.first(where: { $0.playerID == h.id }) else { return nil }
            return RoomResultsBoard.Row(slot: p.slot, name: p.deviceName, portraitID: p.portraitID, classID: h.classID,
                                        className: catalog.className(h.classID), bot: p.isBot,
                                        room: h.room, run: h.run, continued: h.continued, away: h.away)
        }.sorted { $0.slot < $1.slot }
        roomResults = RoomResultsBoard(roomIndex: r.roomIndex, kind: r.kind, wingName: catalog.wingName(r.wing), roomCount: r.roomCount,
                                       roomPoints: r.roomPoints, score: r.score, roomMs: r.roomMs, runMs: r.runMs, combos: r.combos,
                                       runCombos: r.runCombos, rows: rows, ready: r.ready, needed: r.needed, msLeft: r.msLeft,
                                       lastRoom: r.lastRoom)
    }

    /// RoomResults for every phone: one row per seated hero, in slot order (`ms_left` as of now; phones count down).
    private func resultsEnvelope(_ r: RaidResultsSnapshot) -> RREnvelope {
        func stats(_ s: RaidHeroStats) -> RRHeroStats {
            var out = RRHeroStats()
            out.damage = UInt32(max(0, s.damage)); out.healing = UInt32(max(0, s.healing)); out.saves = UInt32(max(0, s.saves))
            return out
        }
        var envelope = RREnvelope()
        envelope.roomResults.roomIndex = UInt32(r.roomIndex)
        envelope.roomResults.wing = RaidSnapshot.wingProto(r.wing)
        envelope.roomResults.roomKind = r.kind.proto
        envelope.roomResults.roomCount = UInt32(r.roomCount)
        envelope.roomResults.roomPoints = UInt32(max(0, r.roomPoints))
        envelope.roomResults.score = UInt32(max(0, r.score))
        envelope.roomResults.roomMs = UInt32(max(0, r.roomMs))
        envelope.roomResults.runMs = UInt32(max(0, r.runMs))
        envelope.roomResults.combos = UInt32(r.combos)
        envelope.roomResults.runCombos = UInt32(r.runCombos)
        envelope.roomResults.heroes = r.heroes.compactMap { h -> RRHeroResult? in
            guard let s = slot(of: h.id) else { return nil }
            var row = RRHeroResult()
            row.slot = UInt32(s)
            row.room = stats(h.room)
            row.run = stats(h.run)
            row.continued = h.continued
            row.away = h.away
            return row
        }.sorted { $0.slot < $1.slot }
        envelope.roomResults.ready = UInt32(r.ready)
        envelope.roomResults.needed = UInt32(r.needed)
        envelope.roomResults.msLeft = UInt32(max(0, r.msLeft))
        envelope.roomResults.lastRoom = r.lastRoom
        return envelope
    }

    /// Lobby, room or results, with the difficulty (and the results when over).
    private func phaseEnvelope() -> RREnvelope {
        let view = rules.snapshot(nowMs: nowMs)
        var envelope = RREnvelope()
        if let results {
            envelope.phase.phase = .results
            envelope.phase.outcome = results.victory ? .victory : (results.defeat ? .defeat : .ended)
            envelope.phase.roomsCleared = UInt32(results.roomsCleared)
            envelope.phase.score = UInt32(results.score)
        } else {
            envelope.phase.phase = rules.started ? .room : .lobby
        }
        if rules.started, let runID { envelope.phase.runID = runID }
        envelope.phase.specialRun = rules.specialRun ?? "" // Ditto Office: the lobby (once chosen) and its run
        envelope.phase.roomIndex = UInt32(view.roomIndex)
        envelope.phase.wing = view.wingProto // each room's own wing (the lobby: the run's first room's)
        envelope.phase.roomKind = view.kind.proto
        envelope.phase.difficulty = rules.difficulty.proto
        envelope.phase.difficultySetByHost = rules.lockedDifficulty != nil
        envelope.phase.roomCount = UInt32(view.roomCount)
        return envelope
    }

    private func broadcastPhase() {
        broadcast(phaseEnvelope(), on: .ctrl)
    }

    // MARK: Delivery (phones over the hub, bots in memory)

    private static func isBotPeer(_ peerKey: String) -> Bool { peerKey.hasPrefix("bot:") }

    /// To one seat: a phone over its stream, a bot straight into its engine.
    private func deliver(_ envelope: RREnvelope, to peerKey: String, on topic: StreamTopic) {
        if Self.isBotPeer(peerKey) {
            if let engine = botEngines[peerKey], let bytes = try? envelope.serializedData() { engine.onMessage(bytes, nowMs: BotClock.nowMs()) }
        } else {
            hub?.send(envelope, to: peerKey, on: topic)
        }
    }

    /// To every phone and every bot.
    private func broadcast(_ envelope: RREnvelope, on topic: StreamTopic) {
        hub?.broadcast(envelope, on: topic)
        guard !botEngines.isEmpty, let bytes = try? envelope.serializedData() else { return }
        let now = BotClock.nowMs()
        botEngines.values.forEach { $0.onMessage(bytes, nowMs: now) }
    }

    // MARK: Host bots

    /// Whether another bot can be seated (`HostBots.add`): before the start, with a free seat, and not in PVP
    /// TOURNAMENT mode (a bot takes a Raid seat, so it follows `seatsPaused` as a phone's Hello does).
    public var botAdd: HostBots.Add {
        HostBots.add(started: rules.started, finished: results != nil, seated: players.count, hasEngine: botFactory != nil,
                     seatsPaused: seatsPaused, launching: seatPause == .launch)
    }

    /// Room for another bot: before the start, with a free seat, outside tournament mode.
    public var canAddBot: Bool { botAdd == .allowed }

    /// Seats a bot (lobby only), named from the balance's list. It never disconnects and doesn't vote.
    public func addBot(classID: String, level: BotLevel) {
        if botAdd == .tournament || botAdd == .starting {
            AppLog.log("host bot \(classID) not seated: " + (botAdd == .starting
                ? "the launch is still resolving the last registration" : "PvP tournament mode takes no Raid seats"), level: .error)
            return
        }
        guard canAddBot, let botFactory, let slot = (0..<4).first(where: { players[$0] == nil }) else { return }
        let no = nextBotNo
        nextBotNo += 1
        let peerKey = "bot:\(no)", playerID = "bot-\(no)"
        let name = "Bot \(botNames.isEmpty ? "\(no)" : botNames[(no - 1) % botNames.count])"
        let engine = botFactory(level, classID)
        botEngines[peerKey] = engine
        slotsByPlayer[playerID] = slot
        // A bot's hero id: unique within the table (this host's device code + the bot's number) and never a code. The number
        // starts again at each host launch, so the same id can come back in a later session; harmless, as bots never rank.
        var player = TablePlayer(slot: slot, peerKey: peerKey, playerID: playerID, deviceName: name, classID: classID,
                                 portraitID: Portraits.ids.randomElement() ?? 1, bot: level, deviceCode: DeviceCode.current)
        player.seat.hello(heroID: "bot-\(DeviceCode.current)-\(no)", codeHash: "", botMode: true, fallbackID: playerID, runStarted: false)
        players[slot] = player
        rules.addPlayer(id: playerID, classID: classID, nowMs: nowMs)
        var welcome = RREnvelope()
        welcome.slot = UInt32(slot)
        welcome.welcome.slot = UInt32(slot)
        welcome.welcome.playerCount = UInt32(players.count)
        deliver(welcome, to: peerKey, on: .ctrl)
        broadcastPhase()
        AppLog.log("\(name) (\(level.rawValue) \(classID)) joined seat \(slot + 1)")
    }

    /// Removes a bot (lobby only).
    public func removeBot(slot: Int) {
        guard !rules.started, let player = players[slot], player.isBot else { return }
        players[slot] = nil
        slotsByPlayer[player.playerID] = nil
        botEngines[player.peerKey] = nil
        rules.removePlayer(id: player.playerID)
        broadcastPhase()
        AppLog.log("\(player.deviceName) left the table")
    }

    /// Each bot's turn: what it sends goes through `handle`, as a phone's message would.
    private func tickBots() {
        guard !botEngines.isEmpty else { return }
        let now = BotClock.nowMs()
        for (peerKey, engine) in botEngines {
            for out in engine.tick(nowMs: now) {
                guard let envelope = try? RREnvelope(serializedBytes: out.bytes) else { continue }
                handle(HubMessage(peerKey: peerKey, topic: out.ctrl ? .ctrl : .live, envelope: envelope))
            }
        }
    }

    private func addScene(_ kind: SceneEvent.Kind) {
        events.append(SceneEvent(id: nextEventID, kind: kind))
        nextEventID += 1
        if events.count > 40 { events.removeFirst(events.count - 40) }
    }

    private func slot(of playerID: String?) -> Int? {
        guard let playerID else { return nil }
        return players.values.first { $0.playerID == playerID }?.slot
    }

    private func peer(of playerID: String) -> String? {
        players.values.first { $0.playerID == playerID && $0.connected }?.peerKey
    }

    /// A rules event as the shared host sound rule reads it (`rrsfx_host_event`); nil for an event with no moment.
    private static func hostSoundEvent(_ event: RaidHostEvent) -> rrsfx_host_event? {
        var e = rrsfx_host_event()
        switch event {
        case let .roomStarted(_, kind, _, runStart):
            e.type = RRSFX_HOST_ROOM_STARTED
            e.run_start = runStart
            e.boss = kind == "boss"
        case let .castLanded(_, _, element, attack, weakness, kills, heal):
            e.type = RRSFX_HOST_CAST_LANDED
            e.element = RaidHostSound.element(element)
            e.attack = attack
            e.weakness = weakness
            e.kills = Int32(clamping: kills)
            e.heal = heal
        case let .monsterDied(_, _, cause):
            e.type = RRSFX_HOST_MONSTER_DIED
            e.cause_cast = cause == "card" || cause == "splash" // a card or splash kill is in the cast's kills (its CAST_KILL)
        case let .monsterAttack(_, _, damage, blocked, dodged, guardID, _):
            e.type = RRSFX_HOST_MONSTER_ATTACK
            e.damage = Int32(clamping: damage)
            e.protected_hit = blocked || dodged || guardID != nil
        case .abilityTelegraph: e.type = RRSFX_HOST_ABILITY_TELEGRAPH
        case let .abilityLanded(_, _, hits):
            e.type = RRSFX_HOST_ABILITY_LANDED
            e.hits = Int32(clamping: hits.count) // 0: a heal or a fizzled charge, no hit sound
        case .abilityInterrupted: e.type = RRSFX_HOST_ABILITY_INTERRUPTED
        case let .healed(_, _, _, quality):
            e.type = RRSFX_HOST_HEALED
            e.caught = quality == .caught || quality == .perfect
        case .heroDown: e.type = RRSFX_HOST_HERO_DOWN
        case .itemUsed: e.type = RRSFX_HOST_ITEM_USED
        case .lootClaimed: e.type = RRSFX_HOST_LOOT_CLAIMED
        case .roomCleared: e.type = RRSFX_HOST_ROOM_CLEARED
        case .enraged: e.type = RRSFX_HOST_ENRAGED
        case .phaseTwo: e.type = RRSFX_HOST_PHASE_TWO
        case .monsterRecovered: e.type = RRSFX_HOST_MONSTER_RECOVERED
        case .raidWon: e.type = RRSFX_HOST_RAID_WON
        case .raidLost: e.type = RRSFX_HOST_RAID_LOST
        case .poisonTick, .splash, .catchPrompt, .heroUp, .heroDied, .lootDropped, .resultsUpdated: return nil
        }
        return e
    }

    /// Rules events → messages to the phones involved, and animations on this screen.
    private func handleRuleEvents() {
        guard let hub else { return }
        for event in rules.drainEvents() {
            // The room's sounds, host bots included (game sound plan 4): the shared rule picks the moments.
            if let e = Self.hostSoundEvent(event) { SoundPlayer.shared.raid(RaidHostSound.moments(e)) }
            switch event {
            case let .monsterAttack(monsterIndex, targetID, damage, blocked, dodged, guardID, knockedDown):
                hurt(RaidHit(monsterIndex: monsterIndex, targetID: targetID, damage: damage, blocked: blocked, dodged: dodged,
                             guardID: guardID, knockedDown: knockedDown), ability: 0)
            case let .abilityTelegraph(monsterIndex, telegraph):
                targeted(monsterIndex: monsterIndex, telegraph)
                let ability = catalog.abilities[telegraph.abilityWireID]
                if ability?.kind == .heal {
                    AppLog.log("\(ability?.name ?? "recovery") winding up: the monster heals itself unless it is interrupted")
                } else {
                    AppLog.log("\(ability?.name ?? "ability") winding up on \(telegraph.targetID.flatMap { slot(of: $0) }.map { "P\($0 + 1)" } ?? "everyone")")
                }
            case let .abilityLanded(monsterIndex, abilityWireID, hits):
                // Each hero the ability reached gets a Hurt with the ability's id (and their guard, as for an attack).
                let ability = catalog.abilities[abilityWireID]
                // A heal hits nobody: its effect follows as `.monsterRecovered` (no lunge, nothing fizzled).
                guard ability?.kind != .heal else { continue }
                addScene(.ability(monsterIndex: monsterIndex, name: ability?.name ?? "Ability", signature: ability?.signature ?? false))
                hits.forEach { hurt($0, ability: abilityWireID) }
                if hits.isEmpty { AppLog.log("\(ability?.name ?? "ability") fizzled") }
            case let .monsterRecovered(monsterIndex, abilityWireID, amount, hp):
                let name = catalog.abilities[abilityWireID]?.name ?? "Recovery"
                addScene(.recovered(monsterIndex: monsterIndex, name: name, amount: amount))
                AppLog.log("\(name) landed: monster \(monsterIndex + 1) healed \(amount) to \(hp) HP")
            case let .phaseTwo(monsterIndex):
                addScene(.phaseTwo(monsterIndex: monsterIndex))
                AppLog.log("monster \(monsterIndex + 1) enters phase two")
            case let .abilityInterrupted(monsterIndex, abilityWireID, byID):
                let name = catalog.abilities[abilityWireID]?.name ?? "Ability"
                addScene(.interrupted(monsterIndex: monsterIndex, slot: slot(of: byID), name: name))
                AppLog.log("\(slot(of: byID).map { "P\($0 + 1)" } ?? "a hero") interrupted \(name)")
            case let .enraged(roomIndex):
                addScene(.enraged)
                AppLog.log("room \(roomIndex + 1): the clock ran out, the monsters enrage")
            case let .raidWon(score):
                addScene(.victory(score: score))
                // finish(defeat:) on the next State, from the snapshot (as for a loss)
            case let .poisonTick(monsterIndex, damage, _):
                addScene(.poison(monsterIndex: monsterIndex, damage: damage))
            case let .splash(_, damage, _):
                addScene(.splash(damage: damage))
            case let .catchPrompt(catchID, fromID, toID, windowMs):
                guard let peer = peer(of: toID) else { continue }
                var prompt = RREnvelope()
                prompt.catchPrompt.catchID = UInt32(catchID)
                prompt.catchPrompt.kind = .heal
                prompt.catchPrompt.fromSlot = UInt32(slot(of: fromID) ?? 0)
                prompt.catchPrompt.windowMs = UInt32(windowMs)
                deliver(prompt, to: peer, on: .ctrl)
            case let .healed(fromID, toID, amount, quality):
                guard let toSlot = slot(of: toID) else { continue }
                var healed = RREnvelope()
                healed.healed.fromSlot = UInt32(slot(of: fromID) ?? toSlot)
                healed.healed.toSlot = UInt32(toSlot)
                healed.healed.amount = UInt32(amount)
                healed.healed.quality = quality?.proto ?? .unspecified
                for id in Set([fromID, toID]) { if let peer = peer(of: id) { deliver(healed, to: peer, on: .ctrl) } }
                if amount > 0 { addScene(.healed(slot: toSlot, amount: amount, quality: quality)) }
            case let .heroDown(id):
                if let s = slot(of: id) { AppLog.log("P\(s + 1) knocked down") }
            case let .heroUp(id, _):
                if let s = slot(of: id) { addScene(.up(slot: s)) }
            case let .heroDied(id):
                if let s = slot(of: id) { AppLog.log("P\(s + 1) died") }
            case let .itemUsed(byID, toID, itemWireID):
                if let by = slot(of: byID), let to = slot(of: toID) {
                    AppLog.log("P\(by + 1) used \(catalog.lootNames[itemWireID] ?? "a potion") on P\(to + 1)")
                }
            case .raidLost:
                break // finish(defeat:) on the next State, from the snapshot
            case .lootDropped:
                break // shown from the snapshot
            case let .lootClaimed(lootID, itemWireID, playerID):
                var awarded = RREnvelope()
                awarded.itemAwarded.itemID = UInt32(lootID)
                awarded.itemAwarded.playerID = Data(hex: playerID) ?? Data()
                awarded.itemAwarded.itemType = itemWireID
                broadcast(awarded, on: .ctrl)
                if let s = slot(of: playerID) { addScene(.loot(slot: s, name: catalog.lootNames[itemWireID] ?? "Loot")) }
            case .resultsUpdated:
                // The results opened, or someone continued, went away or came back: every phone and bot gets them.
                if let r = rules.results(nowMs: nowMs) { broadcast(resultsEnvelope(r), on: .ctrl) }
                refreshRoomResults(nowMs: nowMs)
            case .roomStarted, .monsterDied, .castLanded:
                break // sounds only (above)
            case let .roomCleared(roomIndex, clean, points):
                addScene(.cleared(clean: clean, points: points))
                AppLog.log("room \(roomIndex + 1) cleared\(clean ? " with no knockdowns (+\(points))" : "")")
            }
        }
    }

    /// A monster hit (or tried to hit) a hero: Hurt to the hero and their guard, and the hit on this screen.
    /// `ability`: the telegraphed ability's wire id (0 = an ordinary attack).
    private func hurt(_ hit: RaidHit, ability: UInt32) {
        guard let targetSlot = slot(of: hit.targetID) else { return }
        var hurt = RREnvelope()
        hurt.hurt.monsterIndex = UInt32(hit.monsterIndex)
        hurt.hurt.damage = UInt32(hit.damage)
        hurt.hurt.blocked = hit.blocked
        hurt.hurt.dodged = hit.dodged
        hurt.hurt.guardSlot = slot(of: hit.guardID).map { UInt32($0 + 1) } ?? 0
        hurt.hurt.knockedDown = hit.knockedDown
        hurt.hurt.ability = ability
        if let peer = peer(of: hit.targetID) { deliver(hurt, to: peer, on: .ctrl) }
        if let guardID = hit.guardID, let peer = peer(of: guardID) { deliver(hurt, to: peer, on: .ctrl) }
        addScene(.attack(monsterIndex: hit.monsterIndex, slot: targetSlot, damage: hit.damage, blocked: hit.blocked, dodged: hit.dodged,
                         guardSlot: slot(of: hit.guardID), knockedDown: hit.knockedDown))
    }

    /// A telegraph: Targeted to the named hero's phone (a slam: every phone), with the hit it would take uncountered.
    /// A charge goes to the hero it names even under a taunt (the rules decide who it lands on).
    private func targeted(monsterIndex: Int, _ telegraph: RaidTelegraphSnapshot) {
        // A heal is aimed at nobody (the monster heals itself): no hero is warned of a hit; phones show it from the State.
        guard let ability = catalog.abilities[telegraph.abilityWireID], ability.kind != .heal else { return }
        let now = nowMs
        let seats = rules.snapshot(nowMs: now).players
        let targets = ability.kind == .slam || telegraph.targetID == nil ? seats : seats.filter { $0.id == telegraph.targetID }
        for seat in targets {
            guard let peer = peer(of: seat.id) else { continue }
            var envelope = RREnvelope()
            envelope.targeted.monsterIndex = UInt32(monsterIndex)
            envelope.targeted.msUntilHit = UInt32(telegraph.msLeft(now))
            envelope.targeted.damage = UInt32(max(0, rules.abilityDamage(abilityWireID: telegraph.abilityWireID, targetMaxHp: seat.maxHp)))
            deliver(envelope, to: peer, on: .ctrl)
        }
    }

    /// One State per phone, tailored with its own power and hand (docs/02, "Network ticks").
    private func sendStates(_ view: RaidSnapshot, nowMs now: Int64) {
        guard let hub else { return }
        tick &+= 1
        let bySlot = players.values.sorted { $0.slot < $1.slot }
        let monsters: [RRMonsterState] = view.monsters.map { m in
            var ms = RRMonsterState()
            ms.id = m.wireID
            ms.hpPct = UInt32(m.hpPercent)
            ms.glow = m.glowing ? m.weakness.proto : .unspecified
            ms.frozen = m.frozen
            ms.poisoned = m.poisoned
            ms.marked = m.marked
            ms.setups = m.setups
            ms.boss = m.boss
            if let t = m.telegraph {
                // The countdown and sweep come from the rules' telegraph (freeze pauses included), not the event.
                ms.ability = t.abilityWireID
                ms.abilityMs = UInt32(t.msLeft(now))
                ms.abilityWindupMs = UInt32(max(0, t.windupMs))
                ms.abilityTarget = t.targetID.flatMap { slot(of: $0) }.map { UInt32($0 + 1) } ?? 0
            }
            return ms
        }
        let heroes: [RRHeroState] = bySlot.compactMap { player in
            guard let seat = view.players.first(where: { $0.id == player.playerID }) else { return nil }
            var h = RRHeroState()
            h.slot = UInt32(player.slot)
            h.heroClass = catalog.heroClass(seat.classID)?.heroClass ?? .unspecified
            h.portraitID = UInt32(player.portraitID)
            h.hp = UInt32(max(0, seat.hp))
            h.maxHp = UInt32(seat.maxHp)
            h.downMs = UInt32(seat.downMs)
            h.life = seat.life.proto
            h.reviveWindowMs = UInt32(seat.reviveWindowMs)
            h.away = seat.away
            h.shieldMs = UInt32(seat.shieldMs)
            h.hitBy = UInt32(seat.lastHitBy + 1)
            h.vote = seat.vote?.proto ?? .unspecified
            h.shielded = seat.shielded
            h.guarded = seat.guardedBy != nil
            h.regenTicks = UInt32(seat.regenTicks)
            h.ward = UInt32(seat.ward)
            h.taunting = seat.taunting
            h.name = player.deviceName // the hero name from presence metadata (StreamHub names), or the bot's
            h.bot = player.isBot
            return h
        }
        let loot: [RRLootDrop] = view.loot.map { l in
            var d = RRLootDrop()
            d.lootID = UInt32(l.lootID)
            d.itemID = l.itemWireID
            d.claimed = l.claimedBy != nil
            d.claimedBy = l.claimedBy.flatMap { slot(of: $0) }.map { UInt32($0 + 1) } ?? 0 // the TREASURE row's taker
            return d
        }
        func stateEnvelope(for player: TablePlayer) -> RREnvelope? {
            guard let seat = view.players.first(where: { $0.id == player.playerID }) else { return nil }
            var envelope = RREnvelope()
            envelope.slot = UInt32(player.slot)
            envelope.state.tick = tick
            envelope.state.monsters = monsters
            envelope.state.heroHpPct = heroes.map { $0.maxHp == 0 ? 0 : $0.hp * 100 / $0.maxHp }
            envelope.state.yourPowerTenths = UInt32(seat.powerMilli / 100)
            envelope.state.hand = seat.hand
            envelope.state.heroes = heroes
            envelope.state.loot = loot
            envelope.state.score = UInt32(view.score)
            envelope.state.belt = seat.belt
            envelope.state.roomMsLeft = UInt32(max(0, view.roomMsLeft))
            envelope.state.enraged = view.enraged
            envelope.state.interruptReady = seat.interruptReady
            return envelope
        }
        for player in bySlot where player.connected {
            guard let envelope = stateEnvelope(for: player) else { continue }
            deliver(envelope, to: player.peerKey, on: .live)
        }
        // In PVP TOURNAMENT mode the phones without a Raid seat are tournament fighters: no Raid State for them.
        if fanoutTest, seatPause != .tournament { fanOut(bySlot.first.flatMap(stateEnvelope(for:)), hub: hub, nowMs: now) }
    }

    // MARK: Test switch: fan-out (RR_FANOUT, `fanoutTest`)

    private var fanoutSent = 0
    private var fanoutRefused = 0
    private var fanoutSinceMs: Int64?

    private func fanOut(_ envelope: RREnvelope?, hub: StreamHub, nowMs now: Int64) {
        let seated = Set(players.values.map(\.peerKey))
        let unseated = hub.state.peers.filter { $0.openTopics.contains(.live) && !seated.contains($0.peerKey) }
        if let envelope {
            for peer in unseated {
                if hub.send(envelope, to: peer.peerKey, on: .live) { fanoutSent += 1 } else { fanoutRefused += 1 }
            }
        }
        let since = fanoutSinceMs ?? now
        fanoutSinceMs = since
        guard now - since >= 5_000 else { return }
        let perSec = Int((Double(fanoutSent) * 1000 / Double(now - since)).rounded())
        AppLog.log("hub(host): fanout: \(unseated.count) peers with rr_live, \(perSec)/s sent, \(fanoutRefused) refused")
        fanoutSent = 0
        fanoutRefused = 0
        fanoutSinceMs = now
    }

    // MARK: Messages

    /// PvP Tournament match messages (envelope bodies 50–58, plan Decision 1): handed to `TournamentMatchHost`, which
    /// shares this hub (a topic is bound once per process). TableHost never seats, refuses or answers them, so a
    /// `TourneyHello` never reaches `HelloSeat`; with no inbox they are dropped.
    public var tourneyInbox: ((HubMessage) -> Void)?

    private func handle(_ message: HubMessage) {
        if TourneyBodies.isTourney(message.envelope) {
            // A host bot never plays a tournament match through the Raid table.
            if !Self.isBotPeer(message.peerKey) { tourneyInbox?(message) }
            return
        }
        guard let hub else { return }
        // A Hello can't claim a bot's seat.
        if case .hello = message.envelope.body, Self.isBotPeer(message.peerKey) { return }
        switch message.envelope.body {
        case .hello(let hello):
            guard hello.protocolVersion == StreamHub.protocolVersion else {
                AppLog.log("ignoring Hello with protocol \(hello.protocolVersion)")
                return
            }
            let playerID = hello.playerID.map { String(format: "%02x", $0) }.joined()
            // Once the raid has started the table is locked: seated players (alive, unconscious or
            // dead) get their seat back; anyone new is told to wait for the next raid. In PVP TOURNAMENT mode (or while a
            // saved registration resolves at launch) no new seat either (`HelloSeat`, tested).
            let decision = HelloSeat.decide(started: rules.started, seatsPaused: seatsPaused, launching: seatPause == .launch,
                                            hasSeat: slotsByPlayer[playerID] != nil,
                                            freeSeat: (0..<HostBots.seats).contains { players[$0] == nil })
            if case .refuse(let why) = decision {
                let reason: RRJoinRefusal = switch why {
                case .raidInProgress: .raidInProgress
                case .tournament: .tournament
                case .tableFull: .tableFull
                case .starting: .starting
                }
                if message.topic == .ctrl { refuse(message.peerKey, reason) }
                return
            }
            guard let classID = RaidClass.id(for: hello.heroClass) else { return }
            guard let slot = slotFor(player: playerID) else {
                if message.topic == .ctrl { refuse(message.peerKey, .tableFull) }
                return
            }
            var player = players[slot] ?? TablePlayer(slot: slot, peerKey: message.peerKey, playerID: playerID,
                                                       deviceName: "", classID: classID, portraitID: Int(hello.portraitID))
            player.peerKey = message.peerKey
            // Event stats: the hero, the claim-code hash (the code stays on the phone) and bot mode. A phone without a
            // hero id (an older build) is keyed by its player id.
            player.seat.hello(heroID: hello.heroID, codeHash: hello.botMode ? "" : hello.codeHash, botMode: hello.botMode,
                              fallbackID: playerID, runStarted: rules.started)
            if let code = hub.deviceCode(message.peerKey) { player.deviceCode = code }
            // A seated player who comes back after the start keeps their original hero.
            if !rules.started {
                player.classID = classID
                player.portraitID = Int(hello.portraitID)
            }
            // The hero name from presence (Hello carries none); a seat that had one keeps it while presence has none,
            // and one never named reads as its class, never the peer key (`SeatName`).
            let seatName = SeatName.next(current: player.deviceName, known: player.nameKnown,
                                         presence: hub.knownName(message.peerKey), fallback: unnamedLabel(player))
            player.deviceName = seatName.name
            player.nameKnown = seatName.known
            players[slot] = player
            rules.addPlayer(id: playerID, classID: classID, nowMs: nowMs)
            if message.topic == .ctrl {
                // A Hello on rr_ctrl starts a new session: the phone may have restarted and reused cast
                // ids, so forget the old ones (otherwise its casts are dropped as duplicates).
                recentCasts[playerID] = nil
                var welcome = RREnvelope()
                welcome.slot = UInt32(slot)
                welcome.welcome.slot = UInt32(slot)
                welcome.welcome.playerCount = UInt32(players.count)
                hub.send(welcome, to: message.peerKey, on: .ctrl)
                // A phone joining (or rejoining) a switched table follows the table's transports.
                if let mode = tableTransports { hub.send(Self.setTransports(mode), to: message.peerKey, on: .ctrl) }
                send(phaseTo: message.peerKey)
                // A phone (re)joining while the results are up gets them, with whether we already have its CONTINUE.
                if let r = rules.results(nowMs: nowMs) { hub.send(resultsEnvelope(r), to: message.peerKey, on: .ctrl) }
                if autoStart && !rules.started && players.count >= autoStartSeats { startRoom() }
            }
        case .cast(let cast):
            guard let player = players.values.first(where: { $0.peerKey == message.peerKey }) else { return }
            // Reliable is not once-only: dedupe by cast_id (docs/02, "Shared connection rules").
            var seen = recentCasts[player.playerID] ?? []
            if seen.contains(cast.castID) { return }
            seen.append(cast.castID)
            if seen.count > 64 { seen.removeFirst() }
            recentCasts[player.playerID] = seen

            var monsterIndex = -1
            var targetPlayer: String?
            switch cast.target.kind {
            case .monsterIndex(let i): monsterIndex = Int(i)
            case .heroSlot(let s): targetPlayer = players[Int(s)]?.playerID
            case nil: break
            }
            let outcome = rules.cast(playerID: player.playerID, cardWireID: cast.cardID, monsterIndex: monsterIndex,
                                     targetPlayerID: targetPlayer, nowMs: nowMs)
            var reply = RREnvelope()
            reply.castResult.castID = cast.castID
            reply.castResult.outcome = switch outcome.status {
            case .ok: .ok
            case .noPower: .noPower
            case .noTarget: .noTarget
            case .knockedDown: .knockedDown
            case .invalid: .invalid
            }
            reply.castResult.damage = UInt32(outcome.damage)
            reply.castResult.weakness = outcome.weakness
            reply.castResult.combo = outcome.combo
            reply.castResult.kill = outcome.killed
            reply.castResult.combos = outcome.combos.map(\.proto)
            reply.castResult.kills = UInt32(outcome.kills)
            reply.castResult.catchID = UInt32(outcome.catchID)
            deliver(reply, to: message.peerKey, on: .ctrl)
            if outcome.status == .ok, catalog.card(cast.cardID) != nil {
                let name = catalog.card(cast.cardID)?.name ?? "?"
                addScene(.cast(slot: player.slot, cardName: name, outcome: outcome, targetSlot: slot(of: outcome.targetPlayerID)))
                let combos = outcome.combos.map(\.title).joined(separator: " ")
                AppLog.log("P\(player.slot + 1) \(name) → \(outcome.damage)\(outcome.weakness ? " weakness" : "")\(combos.isEmpty ? "" : " " + combos)\(outcome.kills > 0 ? " KILL×\(outcome.kills)" : "")\(slot(of: outcome.targetPlayerID).map { " on P\($0 + 1)" } ?? "")")
            }
            handleRuleEvents()
        case .catchResult(let result):
            guard let player = players.values.first(where: { $0.peerKey == message.peerKey }) else { return }
            _ = rules.catchResult(playerID: player.playerID, catchID: Int(result.catchID), success: result.success,
                                  accuracy: result.accuracy, nowMs: nowMs)
            handleRuleEvents()
        case .itemClaim(let claim):
            guard let player = players.values.first(where: { $0.peerKey == message.peerKey }) else { return }
            // Raid loot: the host judges by arrival order (docs/01, "Treasure loot").
            _ = rules.claimLoot(playerID: player.playerID, lootID: Int(claim.itemID), nowMs: nowMs)
            handleRuleEvents()
        case .difficultyVote(let vote):
            guard let player = players.values.first(where: { $0.peerKey == message.peerKey }), !player.isBot,
                  let pick = RaidDifficulty(proto: vote.difficulty), !rules.started else { return }
            rules.vote(id: player.playerID, difficulty: pick)
            broadcastPhase() // every lobby shows the new majority
        case .continueRoom(let tap):
            // Room results: the rules ignore a late or repeated CONTINUE; an accepted one updates every screen.
            guard let player = players.values.first(where: { $0.peerKey == message.peerKey }) else { return }
            rules.continueRoom(id: player.playerID, roomIndex: Int(tap.roomIndex), nowMs: nowMs)
            handleRuleEvents()
        case .aim(let aim):
            guard let slot = players.values.first(where: { $0.peerKey == message.peerKey })?.slot else { return }
            players[slot]?.aiming = aim.cardID != 0
            players[slot]?.aimCard = aim.cardID
            if aim.cardID != 0 {
                players[slot]?.x = Double(min(max(aim.x, 0), 1))
                players[slot]?.y = Double(min(max(aim.y, 0), 1))
            }
        default:
            break
        }
    }

    private func send(phaseTo peer: String) {
        deliver(phaseEnvelope(), to: peer, on: .ctrl)
    }

    private func refuse(_ peer: String, _ reason: RRJoinRefusal) {
        let why = switch reason {
        case .raidInProgress: "raid in progress"
        case .tournament: "PvP tournament mode"
        default: "table full"
        }
        // RR_FANOUT: a phone without a seat keeps its streams (a JoinRefused makes it leave) and gets State anyway.
        if fanoutTest {
            AppLog.log("fanout: no seat for \(hub?.shortName(peer) ?? peer) (\(why)), not refused (RR_FANOUT)")
            return
        }
        var envelope = RREnvelope()
        envelope.joinRefused.reason = reason
        hub?.send(envelope, to: peer, on: .ctrl)
        AppLog.log("turned a player away: \(why)")
    }

    /// Same player id keeps its slot across reconnects; otherwise the lowest free slot 0–3.
    private func slotFor(player: String) -> Int? {
        if let slot = slotsByPlayer[player] { return slot }
        guard let free = (0..<4).first(where: { players[$0] == nil }) else { return nil }
        slotsByPlayer[player] = free
        return free
    }

    private func refreshConnected() {
        guard let hub else { return }
        let open = Set(hub.state.peers.filter { $0.openTopics.contains(.ctrl) }.map(\.peerKey))
        let now = Date()
        for (slot, player) in players where !player.isBot {
            // Bots never disconnect. Before the room starts, a player gone for 5 s gave up their seat (left the lobby). The
            // grace period matters: the hub's stream list only refreshes about once a second, so a
            // player who just said Hello can look disconnected for a moment.
            if open.contains(player.peerKey) {
                lostSince[player.playerID] = nil
            } else if !rules.started {
                let since = lostSince[player.playerID] ?? now
                lostSince[player.playerID] = since
                if now.timeIntervalSince(since) >= 5 {
                    players[slot] = nil
                    slotsByPlayer[player.playerID] = nil
                    lostSince[player.playerID] = nil
                    rules.removePlayer(id: player.playerID)
                    broadcastPhase() // the majority may have changed
                    AppLog.log("\(player.deviceName) left the lobby")
                    continue
                }
            }
            if player.connected != open.contains(player.peerKey) {
                players[slot]?.connected = open.contains(player.peerKey)
                // During the raid: a dropped phone puts the hero in the protection bubble.
                rules.setAway(id: player.playerID, away: !open.contains(player.peerKey), nowMs: nowMs)
            }
            // Presence may learn the device name after the Hello arrived. A phone gone from presence keeps its hero name,
            // and one never named reads as its class (`SeatName`): a peer key never reaches the seat card, the phones'
            // party frames or the run record.
            let seatName = SeatName.next(current: player.deviceName, known: player.nameKnown,
                                         presence: hub.knownName(player.peerKey), fallback: unnamedLabel(player))
            if seatName.name != player.deviceName { players[slot]?.deviceName = seatName.name }
            if seatName.known != player.nameKnown { players[slot]?.nameKnown = seatName.known }
            if let code = hub.deviceCode(player.peerKey), code != player.deviceCode { players[slot]?.deviceCode = code }
        }
    }

    // MARK: Transports (demo control)

    /// Tell every phone to switch transports, then switch the host.
    /// Phones go first, over the current links, so the command arrives before the host's links change.
    public func setTableTransports(_ mode: TransportMode, bootstrap: DittoBootstrap) {
        guard let hub else { return }
        tableTransports = mode
        hub.broadcast(Self.setTransports(mode), on: .ctrl)
        Task {
            try? await Task.sleep(nanoseconds: 400_000_000)
            await bootstrap.setTransports(mode)
        }
    }

    /// Demo tour: cycle the whole table through every mode, `secondsPerMode` each, until stopped.
    public private(set) var touring = false
    private var tourTask: Task<Void, Never>?
    public static let secondsPerMode: UInt64 = 20

    public func setTour(_ on: Bool, bootstrap: DittoBootstrap) {
        tourTask?.cancel()
        tourTask = nil
        touring = on
        guard on else { return }
        tourTask = Task { [weak self] in
            while !Task.isCancelled {
                for mode in TransportMode.allCases {
                    guard let self, !Task.isCancelled else { return }
                    self.setTableTransports(mode, bootstrap: bootstrap)
                    try? await Task.sleep(nanoseconds: Self.secondsPerMode * 1_000_000_000)
                }
            }
        }
    }

    static func setTransports(_ mode: TransportMode) -> RREnvelope {
        var envelope = RREnvelope()
        envelope.setTransports.mode = mode.proto
        return envelope
    }

    // MARK: tables document

    private var ditto: Ditto?

    /// A fresh join code (never the current one). The `tables` document keeps its `_id` and gets
    /// the new code, and the host's presence metadata follows. Seated players stay: they already
    /// talk to this host by peer key. Players who look up the old code no longer find the table.
    public func newJoinCode(bootstrap: DittoBootstrap) async {
        var code = Self.makeJoinCode()
        while code == joinCode { code = Self.makeJoinCode() }
        let old = joinCode
        joinCode = code
        AppLog.log("join code changed \(old) → \(code)")
        bootstrap.setHost(table: code) // mesh graph HOST · code
        if let ditto { await publishTable(ditto: ditto) }
    }

    private func publishTable(ditto: Ditto) async {
        let peerKey = ditto.presence.graph.localPeer.peerKey
        let doc: [String: Any?] = [
            "_id": ["eventId": Self.eventID, "tableNo": tableNo],
            "hostPeerKey": peerKey,
            "joinCode": joinCode,
            "status": "open",
            // Event mode (System Configuration): labels only; "" = off. Plain registers, one writer (this host).
            "eventName": sharedEvent.eventName ?? "",
            "tableLabel": sharedEvent.tableLabel ?? "",
            "updatedAt": ISO8601DateFormatter().string(from: Date()),
        ]
        do {
            try await ditto.store.execute(
                query: "INSERT INTO tables DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE",
                arguments: ["doc": doc]
            )
            tablePublished = true
            AppLog.log("table \(Self.eventID):\(tableNo) published, code \(joinCode)")
        } catch {
            self.error = "Could not write the tables document: \(error.localizedDescription)"
        }
    }
}

extension Data {
    /// From lowercase hex ("0a1b…"); nil if malformed.
    init?(hex: String) {
        guard hex.count % 2 == 0 else { return nil }
        var bytes: [UInt8] = []
        var i = hex.startIndex
        while i < hex.endIndex {
            let j = hex.index(i, offsetBy: 2)
            guard let b = UInt8(hex[i..<j], radix: 16) else { return nil }
            bytes.append(b)
            i = j
        }
        self.init(bytes)
    }
}
