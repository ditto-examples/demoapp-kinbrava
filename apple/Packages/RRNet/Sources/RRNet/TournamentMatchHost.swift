import Foundation
import Observation
import RRProto

/// The host's PvP Tournament match engine on the Raid table's hub (phase 4, 1v1; phase 7, 2v2; plan Decision 1: a topic is bound once
/// per process, so the match shares TableHost's `StreamHub`). A thin shell: every decision is RRFormat's
/// `TourneyMatchCore` (tested without Ditto, `TourneyMatchCoreTests`); this class wires it to `TableHost.tourneyInbox`,
/// the hub's sends and open streams, the host clock (`TableHost.nowMs`), AppLog, the 20 Hz loop and `TournamentHost`'s
/// write path (`write`, which keeps phase 3's CANCEL guards). Its log lines start `tourney match:`.
///
/// Booth ping (plan 2026-12-04 Task 4): the table hub's host-only hooks are set here once the hub exists (`installHooks`):
/// `onRtt` feeds `ping` (`BoothPing`), and `skipPing` reads a lock-guarded copy of the peers `TourneyMatchCore.pingPaused`
/// names (refreshed after every message and step, on the main actor). `TournamentHost` sets `core.linkContext`. The loop
/// also runs while any phone is linked (ruling 2), so closed links are pruned and the Bluetooth-only rule is applied
/// during registration, when no button starts it.
@MainActor
@Observable
public final class TournamentMatchHost {
    @ObservationIgnored public let core: TourneyMatchCore
    @ObservationIgnored private var loop: Task<Void, Never>?
    /// Which loop is current (a cancelled one that ends late must not forget a newer one).
    @ObservationIgnored private var loopNo = 0
    /// Booth ping: every tournament player's ping graph and link state.
    public let ping: BoothPing
    @ObservationIgnored private weak var table: TableHost?
    /// The hub `installHooks` last hooked (the table's hub is made once Ditto runs, after this engine).
    @ObservationIgnored private weak var hookedHub: StreamHub?
    /// The peers whose Pings are held now (`core.pingPaused`), read by the hub's ping tick off the main actor.
    @ObservationIgnored private let paused = PausedPeers()
    /// Loop steps since the last booth ping log line.
    @ObservationIgnored private var stepsSinceLog = 0

    /// `tournamentID`: the running tournament (nil otherwise); `write`: `TournamentHost`'s guarded write (true once it
    /// landed); `makeRoom`: a fresh shared `MatchRun` adapter per played match.
    /// `shownID` (phase 6): the running or finished tournament this host shows, for a staff action once none runs (the
    /// final's CHANGE RESULT).
    public init(table: TableHost, rules: TourneyHostRules, data: @escaping @MainActor () -> TourneyData,
                tournamentID: @escaping @MainActor () -> String?, shownID: @escaping @MainActor () -> String? = { nil },
                makeRoom: @escaping @MainActor () -> TourneyMatchRules,
                write: @escaping @MainActor (TourneyMatchWrite) async -> Bool, countdownMs: Int64) {
        // Every closure below runs on the main actor: the core is driven only from here (the loop, the inbox, the panel).
        core = TourneyMatchCore(
            context: { [weak rules] in
                MainActor.assumeIsolated {
                    guard let rules, let id = tournamentID() else { return nil }
                    return (id, HostRulesBracket(rules: rules, data: data(), tournamentID: id))
                }
            },
            makeRoom: { MainActor.assumeIsolated { makeRoom() } },
            send: { [weak table] envelope, peer, live in
                MainActor.assumeIsolated {
                    let sent = table?.hub?.send(envelope, to: peer, on: live ? .live : .ctrl) ?? false
                    // Final review: a result the phone never got is worth a line (the phone falls back on the document).
                    if !sent, case .tourneyMatch(let m)? = envelope.body, m.phase == .finished || m.phase == .replay {
                        AppLog.log("tourney match: \(m.phase == .finished ? "FINISHED" : "REPLAY") for \(m.matchID) not sent to \(peer) (no open stream, or the send failed)")
                    }
                }
            },
            connected: { [weak table] in
                MainActor.assumeIsolated {
                    Set(table?.hub?.state.peers.filter { $0.openTopics.contains(.ctrl) }.map(\.peerKey) ?? [])
                }
            },
            write: { change, done in
                Task { @MainActor in done(await write(change)) }
            },
            now: { [weak table] in MainActor.assumeIsolated { table?.nowMs ?? 0 } },
            log: { AppLog.log($0) },
            countdownMs: countdownMs, protocolVersion: StreamHub.protocolVersion,
            stageID: { ArenaStage.forSeed($0).id },
            shown: { [weak rules] in
                MainActor.assumeIsolated {
                    guard let rules, let id = shownID() else { return nil }
                    return (id, HostRulesBracket(rules: rules, data: data(), tournamentID: id))
                }
            })
        ping = BoothPing(core: core)
        self.table = table
    }

    /// Sets the table hub's booth-ping hooks once it exists (and again if it is ever replaced).
    private func installHooks() {
        guard let hub = table?.hub, hub !== hookedHub else { return }
        hookedHub = hub
        hub.onRtt = { [weak self] peer, ms, atMs in
            Task { @MainActor in self?.ping.record(peer: peer, ms: ms, atMs: atMs) }
        }
        let paused = paused
        hub.skipPing = { paused.contains($0) }
    }

    /// The peers whose Pings the hub holds now: idle links while a match counts down or is live.
    private func refreshPaused() {
        let peers = table?.hub?.state.peers.map(\.peerKey) ?? []
        paused.set(Set(peers.filter { core.pingPaused(peer: $0) }))
    }

    /// One line every 10 s while the loop runs: each player's last ping (lab checks; `BoothPing` keeps the graphs).
    private func logPing() {
        stepsSinceLog += 1
        guard stepsSinceLog >= 200 else { return }
        stepsSinceLog = 0
        let now = ping.nowMs
        let lines = ping.players.map { p in "\(p): \(ping.track(player: p)?.latest(nowMs: now).map { "\($0) ms" } ?? "no sample")" }
        guard !lines.isEmpty || core.linkCount > 0 else { return }
        AppLog.log("tourney match: booth ping: \(core.linkCount) linked; \(lines.isEmpty ? "no samples" : lines.joined(separator: ", "))")
    }

    /// The 20 Hz loop (countdown, room, states, result retries, auto-play) runs only while there is match work: it starts
    /// with NEXT MATCH, START MATCH or auto-play, ends by itself once no tournament runs here and nothing is in flight
    /// (`TourneyMatchCore.parked`), and `stop()` cancels it.
    private func ensureLoop() {
        guard loop == nil else { return }
        loopNo += 1
        let no = loopNo
        loop = Task { [weak self] in
            var n = 0
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 50_000_000)
                guard let self, !Task.isCancelled else { return }
                n += 1
                self.installHooks()
                self.core.step(sendState: n % 2 == 0)
                self.refreshPaused()
                self.logPing()
                if self.core.parked { break }
            }
            if let self, self.loopNo == no { self.loop = nil }
        }
    }

    /// The host's match panel (shared `Match.host`); nil with no running tournament or nothing left to play.
    public var panel: TourneyHostMatchPanel? { core.panel }
    /// The spectator cap (`RR_TOURNEY_WATCH_CAP`, phase 5). Only the launch switch sets it, so setting it also marks it
    /// given: it then holds on a table switched to Bluetooth only too (`TourneyMatchCore.effectiveWatchCap`).
    public var watchCap: Int {
        get { core.watchCap }
        set {
            core.watchCap = newValue
            core.watchCapGiven = true
        }
    }
    /// `RR_TOURNEY_PLAY=auto`.
    public var autoPlay: Bool {
        get { core.autoPlay }
        set {
            core.autoPlay = newValue
            if newValue { ensureLoop() }
        }
    }
    /// RESUME landed (phase 6): run the loop, so the no-show clock and the panel move with no button press (it ends by
    /// itself again once parked).
    public func wake() { ensureLoop() }
    public func nextMatch() { ensureLoop(); core.nextMatch() }
    public func startMatch() { ensureLoop(); core.startMatch() }

    // Phase 6: the staff actions (each confirmed on the screen first) and the lab switches.

    /// FORFEIT `team` (0 = side A, 1 = side B; in 2v2 the whole team) of the called or live match (or the one just played);
    /// `expected` (Task 6): what the confirmation's question was asked about, refused (logged) once the match or its seats changed.
    public func forfeit(team: Int, expected: TourneyStaffTarget? = nil) { ensureLoop(); core.forfeit(team: team, expected: expected) }
    /// RESTART MATCH; `expected` as for `forfeit`.
    public func restartMatch(expected: TourneyStaffTarget? = nil) { ensureLoop(); core.restartMatch(expected: expected) }
    /// The match FORFEIT and RESTART MATCH act on now, and its seats (a question captures it).
    public var staffTarget: TourneyStaffTarget? { core.staffTarget }
    /// CHANGE RESULT of `matchID`: `team` the winning side, nil = PLAY AGAIN.
    public func correct(matchID: String, team: Int?) { ensureLoop(); core.correct(matchID: matchID, team: team) }
    /// A staff write is landing (`stillSaving` after 15 s).
    public var saving: TourneySavingState? { core.saving }
    /// `RR_TOURNEY_NOSHOW`: the no-show hint clock.
    public var noShowMs: Int64 {
        get { core.noShowMs }
        set { core.noShowMs = newValue }
    }
    /// `RR_TOURNEY_FORFEIT=auto`.
    public var autoForfeit: Bool {
        get { core.autoForfeit }
        set {
            core.autoForfeit = newValue
            if newValue { ensureLoop() }
        }
    }
    /// `RR_TOURNEY_RESTART=<seconds>`, in ms.
    public var restartAfterMs: Int64? {
        get { core.restartAfterMs }
        set {
            core.restartAfterMs = newValue
            if newValue != nil { ensureLoop() }
        }
    }
    /// CANCEL, NEW TOURNAMENT, RAID: the engine drops the match and the loop ends.
    public func stop() {
        // The core also drops every link (each phone told NONE; Task 4 ruling 3).
        core.stop()
        refreshPaused()
        loop?.cancel()
        loop = nil
    }

    /// The tournament is gone here (CANCEL landed, NEW TOURNAMENT, RAID): the writes still out are forgotten
    /// (`TourneyMatchCore.forgetWrites`). Not on CANCEL pressed: its write can fail and the tournament then runs on.
    public func forgetWrites() { core.forgetWrites() }

    /// `TableHost.tourneyInbox`.
    /// Ruling 2: while any phone is linked or waiting to be, the loop runs (it ends by itself once parked: no link, no
    /// waiting link and no match work).
    public func receive(_ message: HubMessage) {
        installHooks()
        core.receive(peer: message.peerKey, live: message.topic == .live, envelope: message.envelope)
        refreshPaused()
        // Fix round 1: a link Hello waiting for its entry needs the steps too (they link or refuse it).
        if core.linkCount > 0 || core.pendingLinkCount > 0 { ensureLoop() }
    }
}

/// `TourneyHostRules` bound to one read of this device's documents and the running tournament.
private struct HostRulesBracket: TourneyMatchBracket {
    let rules: TourneyHostRules
    let data: TourneyData
    let tournamentID: String

    func activeMatch() -> TourneyActiveMatch? { rules.activeMatch(data, tournamentID: tournamentID) }
    func seats(matchID: String) -> [TourneyMatchSeat]? { rules.matchSeats(data, tournamentID: tournamentID, matchID: matchID) }
    func stageSeed(matchID: String) -> Int? { rules.stageSeed(data, tournamentID: tournamentID, matchID: matchID) }
    func role(playerID: String) -> TourneyMatchRole { rules.role(data, tournamentID: tournamentID, playerID: playerID) }
    func canWatch(playerID: String) -> Bool { rules.canWatch(data, tournamentID: tournamentID, playerID: playerID) }
    func call() -> Tourney.Result? { rules.call(data, tournamentID: tournamentID) }
    func goLive(matchID: String) -> Tourney.Result? { rules.goLive(data, tournamentID: tournamentID, matchID: matchID) }
    func replay(matchID: String) -> Tourney.Result? { rules.replay(data, tournamentID: tournamentID, matchID: matchID) }
    func played(matchID: String, winnerTeam: Int) -> Tourney.Result? {
        rules.played(data, tournamentID: tournamentID, matchID: matchID, winnerTeam: winnerTeam)
    }
    func forfeit(matchID: String, loserTeam: Int) -> Tourney.Result? {
        rules.forfeit(data, tournamentID: tournamentID, matchID: matchID, loserTeam: loserTeam)
    }
    func match(id: String) -> Tourney.Match? { rules.bracketMatch(data, tournamentID: tournamentID, matchID: id) }
    func restart(matchID: String) -> Tourney.Result? { rules.restart(data, tournamentID: tournamentID, matchID: matchID) }
    func correct(matchID: String, team: Int?, how: Tourney.MatchEnd) -> Tourney.Result? {
        rules.correct(data, tournamentID: tournamentID, matchID: matchID, team: team, how: how)
    }
    func panel(seats: [TourneySeatState], live: TourneyMatchLive?, lastMatchID: String?, restarted: Bool,
               saving: TourneySavingState?) -> TourneyHostMatchPanel? {
        rules.matchPanel(data, tournamentID: tournamentID, seats: seats, live: live, lastMatchID: lastMatchID, restarted: restarted,
                         saving: saving)
    }
}

/// The peers whose Pings the host holds now, written on the main actor and read by the hub's ping tick.
private final class PausedPeers: @unchecked Sendable {
    private let lock = NSLock()
    private var peers: Set<String> = []
    func set(_ new: Set<String>) { lock.withLock { if peers != new { peers = new } } }
    func contains(_ peer: String) -> Bool { lock.withLock { peers.contains(peer) } }
}
