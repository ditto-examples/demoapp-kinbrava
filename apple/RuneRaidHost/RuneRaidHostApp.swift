import RRNet
import SwiftUI

@main
struct RuneRaidHostApp: App {
    @State private var dittoBootstrap: DittoBootstrap
    @State private var table: TableHost
    /// The PvP Tournament registration (mode, OPEN / REMOVE / CANCEL, relaunch, `RR_TOURNEY` / `RR_TOURNEY_BOTS`).
    @State private var tournament: TournamentHost
    /// Removes records played only by bots: System Configuration's row and the `RR_REMOVE_BOT_RECORDS` switch.
    @State private var botCleanup: BotRecordsCleanup
    /// The launch work (Ditto, the table, RR_HOST_BOTS, the launch switches) runs once per process.
    @State private var launch = LaunchOnce()
    @Environment(\.scenePhase) private var scenePhase

    #if os(macOS)
    private static let willTerminate = NSApplication.willTerminateNotification
    #else
    private static let willTerminate = UIApplication.willTerminateNotification
    #endif

    init() {
        let bootstrap = DittoBootstrap()
        let table = TableHost(rules: SharedRaidRules())
        _dittoBootstrap = State(initialValue: bootstrap)
        _table = State(initialValue: table)
        // Phase 4: the host plays each match through the shared MatchRun (one per match), with the tournament's countdown.
        _tournament = State(initialValue: TournamentHost(
            bootstrap: bootstrap, table: table, rules: SharedTourneyHostRules(), makeRoom: { SharedTourneyMatchRules() },
            countdownMs: SharedGame.countdown))
        _botCleanup = State(initialValue: BotRecordsCleanup(bootstrap: bootstrap))
    }

    var body: some Scene {
        #if os(macOS)
        // One window on the Mac: a second one (File → New Window, or a restored session) opened a second Ditto on the
        // locked store and seated RR_HOST_BOTS again. With a single `Window` there is no New Window, a restore brings
        // back only it, and a launch always shows it (hardware run 2). `launch` below also keeps the launch work to once.
        Window("KinBrava Mesh Server", id: "main") { content }
            .defaultLaunchBehavior(.presented)
        #else
        WindowGroup { content }
        #endif
    }

    /// The host's one view, with its launch work (run once per process: `launch`).
    private var content: some View {
        HostLobbyView(table: table, bootstrap: dittoBootstrap, tournament: tournament, botRecords: BotRecordsRemoval(
            status: botCleanup.status,
            count: { [botCleanup] in
                await botCleanup.botOnlyRecordCounts().map { BotRecordsFound(raids: $0.raids, arenaMatches: $0.arenaMatches, token: $0) }
            },
            remove: { [botCleanup] found in
                guard let token = found.token as? BotRecordsCleanup.BotOnlyFound else {
                    botCleanup.status.result = "The list to remove could not be read. Open the row again."
                    return
                }
                _ = await botCleanup.performRemoval(token)
            }))
            .launchSplash(title: "KinBrava Mesh Server") // KinBrava Mesh Server / Powered by Ditto, each cold launch (RR_SPLASH=0 skips)
            .pixelText() // Pixelify Sans without its "fi"/"fl" ligatures, which read as an "A" (PixelFont)
            // Leaving during a run: save the run's record so far, so the players' codes find it (event stats).
            .onChange(of: scenePhase) { _, phase in
                guard phase == .background else { return }
                #if os(iOS)
                // iOS seldom sends willTerminate (a swipe-kill sends none): ask for background time so the write ends.
                let task = BackgroundTask.begin()
                table.saveRunInProgress(wait: false) { BackgroundTask.end(task) }
                #else
                table.saveRunInProgress(wait: false)
                #endif
            }
            .onReceive(NotificationCenter.default.publisher(for: Self.willTerminate)) { _ in
                table.saveRunInProgress(wait: true)
            }
            .task {
                // Once per process, however many windows appear (LaunchOnce).
                guard launch.claim() else { return }
                // Game sound: the saved SOUND settings (and RR_SOUND / RR_MUSIC / RR_SFX) first, then the player.
                // RR_SOUND_LOG=1 logs every command (os_log category "sound").
                SoundPlayer.shared.log = ProcessInfo.processInfo.environment["RR_SOUND_LOG"] == "1"
                SoundPlayer.shared.apply(table.settings.effective.sound)
                SoundPlayer.shared.start()
                AppLog.log("\(SharedGame.banner)")
                DebugSnapshots.startIfRequested()
                dittoBootstrap.setHost(table: table.joinCode) // presence metadata: the mesh graph's HOST node
                dittoBootstrap.status.installStatsRules(SharedStatsRules()) // leaderboard and claims (shared C++ rules)
                await dittoBootstrap.start()
                // Host bots: the shared C++ bot plays empty seats (names from balance.json bots.names).
                table.botFactory = { level, classID in SharedBotEngine(level: level, classID: classID) }
                table.botNames = SharedGame.botNames
                await table.start(ditto: dittoBootstrap.ditto)
                // PvP Tournament: re-adopt an open registration, then RR_TOURNEY=1v1|2v2 and RR_TOURNEY_BOTS (test runs).
                // RR_HOST_BOTS=warrior:good,cleric:expert (test runs): host bots, seated once a registration saved by the
                // last launch is resolved without re-adopting it (at once when nothing is saved), before RR_TOURNEY (fix6 P3).
                let hostBots = HostBotSpec.parse(ProcessInfo.processInfo.environment["RR_HOST_BOTS"])
                tournament.applyLaunchSwitches(seatHostBots: hostBots.isEmpty ? nil : {
                    for spec in hostBots {
                        table.addBot(classID: spec.classID, level: spec.level.flatMap(BotLevel.init(rawValue:)) ?? .good)
                    }
                })
                // RR_TOUR=1: start the transport tour at launch (unattended demos, test runs).
                if ProcessInfo.processInfo.environment["RR_TOUR"] == "1" { table.setTour(true, bootstrap: dittoBootstrap) }
                // RR_REMOVE_BOT_RECORDS=list|1 (lab clean-up, this launch only): list or remove the bot-only records once per process.
                if let mode = ProcessInfo.processInfo.environment["RR_REMOVE_BOT_RECORDS"] { await botCleanup.runLaunchSwitch(mode) }
            }
    }
}

#if os(iOS)
/// Background time to finish saving the active raid.
enum BackgroundTask {
    /// One begun task. Ended once: by the write finishing or by iOS's expiration handler, whichever comes first (a task
    /// that isn't ended in time, about 30 s, gets the whole app killed instead of suspended).
    final class Token: @unchecked Sendable {
        private let lock = NSLock()
        private var id = UIBackgroundTaskIdentifier.invalid
        fileprivate func set(_ v: UIBackgroundTaskIdentifier) { lock.withLock { id = v } }
        fileprivate func take() -> UIBackgroundTaskIdentifier { lock.withLock { defer { id = .invalid }; return id } }
    }

    @MainActor static func begin() -> Token {
        let token = Token()
        let id = UIApplication.shared.beginBackgroundTask(withName: "runeraid-run-record") {
            AppLog.log("stats: background task expired before the run record finished", level: .error)
            // iOS needs the task ended before this handler returns, so end it right here (it runs on the main thread),
            // through the same lock as the completion path so it is never ended twice.
            let id = token.take()
            if id != .invalid { UIApplication.shared.endBackgroundTask(id) }
        }
        token.set(id)
        return token
    }

    /// The completion path (from a detached task): hops to the main actor to end the task.
    static func end(_ token: Token) {
        let id = token.take()
        guard id != .invalid else { return }
        Task { @MainActor in UIApplication.shared.endBackgroundTask(id) }
    }
}
#endif

/// The host's "remove bot-only records" (docs/superpowers/specs/2026-11-26-bot-records-cleanup-design.md): the shared
/// Kotlin rule `BotOnlyRules` picks the records from the stats this host holds (the leaderboard's parse), and
/// `StatsSync.removeRecords` deletes exactly those ids mesh-wide. Two steps, so the set the user confirms is the set
/// deleted: `botOnlyRecordCounts()` runs the rule once and returns a `BotOnlyFound` (counts to show, ids inside);
/// `removeBotOnlyRecords(_:)` deletes exactly that value's ids and never runs the rule again, so a record that syncs in
/// while the dialog is open is never removed unseen. Host only; System Configuration and the lab switch call it.
@MainActor
final class BotRecordsCleanup {
    private let bootstrap: DittoBootstrap

    init(bootstrap: DittoBootstrap) { self.bootstrap = bootstrap }

    /// The last result and whether a removal runs. Owned here (not by the sheet) so it survives the sheet closing.
    let status = BotRecordsStatus()

    /// `RR_REMOVE_BOT_RECORDS`: the records from the mesh get this long to arrive before the switch counts.
    static let settleSeconds: UInt64 = 20
    /// Give up waiting for Ditto and the stats rules after this long.
    static let readySeconds = 60
    /// The switch acts once per process: a second Mac window (Cmd-N) runs the same `.task` and must not run it again.
    private static var launchSwitchStarted = false

    /// What the rule found at one moment. Only `botOnlyRecordCounts()` makes one (the ids are private to this file), so
    /// a removal can only ever delete ids that came from the rule and were shown as these counts.
    struct BotOnlyFound: Sendable {
        /// Raids (`runs` documents) to remove.
        var raids: Int { ids.raids }
        /// Arena matches (two `arenaResults` each) to remove.
        var arenaMatches: Int { ids.arenaMatches }
        var isEmpty: Bool { ids.isEmpty }
        fileprivate let ids: Stats.RemovalSet
        /// One recognisable line per record (dry run, developer log).
        fileprivate let lines: [String]
    }

    /// Runs the rule now. nil until Ditto and the stats rules are running.
    func botOnlyRecordCounts() async -> BotOnlyFound? {
        guard bootstrap.stats != nil, let rules = bootstrap.status.statsRules as? SharedStatsRules else { return nil }
        let data = bootstrap.status.statsData // one snapshot: the lines describe exactly the picked records
        let ids = rules.botOnly(data)
        AppLog.log("stats: bot-only records found: \(ids.raids) raids, \(ids.arenaMatches) Arena matches "
            + "(\(ids.runs.count) runs, \(ids.arenaResults.count) arenaResults documents)")
        return BotOnlyFound(ids: ids, lines: rules.botOnlyLines(ids, data))
    }

    /// Removes `found` and keeps the outcome in `status` (the row reads it, also after the sheet was closed and reopened).
    func performRemoval(_ found: BotOnlyFound) async -> Stats.RemovalReport {
        guard !status.running else { return Stats.RemovalReport(failure: "A removal is already running") }
        status.running = true
        status.result = nil
        let report = await removeBotOnlyRecords(found)
        status.result = BotRecordsText.result(report)
        status.running = false
        return report
    }

    /// `RR_REMOVE_BOT_RECORDS=list|1` (host, this launch, once per process, never saved): waits for Ditto and the stats
    /// rules, gives the mesh `settleSeconds` to deliver records, counts, then `list` logs what would be removed and removes
    /// nothing, `1` removes. Every outcome writes a `stats: RR_REMOVE_BOT_RECORDS` line.
    func runLaunchSwitch(_ mode: String) async {
        guard mode == "1" || mode == "list" else {
            AppLog.log("stats: \(BotRecordsText.unknownSwitch(mode))", level: .error)
            return
        }
        guard !Self.launchSwitchStarted else { return }
        Self.launchSwitchStarted = true
        let tag = "stats: RR_REMOVE_BOT_RECORDS=\(mode)"
        func cancelled() { AppLog.log("\(tag): cancelled, nothing removed", level: .error) }
        var ready = false
        for _ in 0..<Self.readySeconds {
            if await botOnlyRecordCounts() != nil { ready = true; break }
            do { try await Task.sleep(nanoseconds: 1_000_000_000) } catch { return cancelled() }
        }
        guard ready else { AppLog.log("\(tag): not ready (Ditto or the stats rules never started in \(Self.readySeconds) s); nothing removed", level: .error); return }
        do { try await Task.sleep(nanoseconds: Self.settleSeconds * 1_000_000_000) } catch { return cancelled() }
        if Task.isCancelled { return cancelled() }
        guard let found = await botOnlyRecordCounts() else {
            AppLog.log("\(tag): not ready (the count was unavailable after the \(Self.settleSeconds) s wait); nothing removed", level: .error)
            return
        }
        if Task.isCancelled { return cancelled() }
        if mode == "list" {
            AppLog.log("\(tag): \(BotRecordsText.dryRunCounts(raids: found.raids, arenaMatches: found.arenaMatches))")
            for line in found.lines { AppLog.log("\(tag): \(line)") }
            return
        }
        guard !found.isEmpty else { AppLog.log("\(tag): found 0 raids, 0 Arena matches; removed nothing"); return }
        let report = await performRemoval(found)
        AppLog.log("\(tag): found \(found.raids) raids, \(found.arenaMatches) Arena matches; "
            + "removed \(report.raids) raids, \(report.arenaMatches)\(BotRecordsText.arenaCountIsApproximate(report) ? " (approximate)" : "") Arena matches"
            + (report.failure.map { "; failure: \($0)" } ?? ""),
            level: report.failure == nil ? .info : .error)
    }

    /// Deletes exactly `found`'s ids (the confirmed set) and reports what Ditto removed: `raids`, `arenaMatches`, and
    /// `failure` when a delete failed (the raids may still be removed then: "removed N raids; the Arena records failed,
    /// run it again"). Empty: no statement, (0, 0). Pressed twice with the same value: the second removes nothing.
    func removeBotOnlyRecords(_ found: BotOnlyFound) async -> Stats.RemovalReport {
        guard let stats = bootstrap.stats else {
            return Stats.RemovalReport(failure: "Ditto isn't running yet")
        }
        return await stats.removeRecords(found.ids)
    }
}
