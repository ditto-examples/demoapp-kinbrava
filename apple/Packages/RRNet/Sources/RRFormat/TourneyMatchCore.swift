import Foundation
import Observation
import RRProto

/// The envelope bodies of a PvP Tournament match (fields 50–58, plan Decision 1): `TableHost` hands these to the match
/// engine before its own `switch` and never seats, refuses or answers them.
public enum TourneyBodies {
    public static func isTourney(_ envelope: RREnvelope) -> Bool {
        switch envelope.body {
        case .tourneyHello, .tourneyWelcome, .tourneyMatch, .tourneyReady, .tourneyCast, .tourneyAim, .tourneyCastResult,
             .tourneyHit, .tourneyState, .tourneyAssist: true
        default: false
        }
    }
}

/// Booth ping (plan 2026-12-04, Decision 2): who may stay linked to the host. During registration the live accepted
/// entries of the open registration; once running, the frozen bracket's people. The shell builds it (`linkContext`).
public struct TourneyLinkContext: Equatable, Sendable {
    public var tournamentID: String
    /// Hex player ids.
    public var entrants: Set<String>
    public init(tournamentID: String, entrants: Set<String>) {
        self.tournamentID = tournamentID
        self.entrants = entrants
    }

    /// The shell's context (Task 4 ruling 4): the frozen bracket's people once the tournament has one (`frozen`, read from
    /// the running document), else the open registration's accepted entries. Neither readable yet gives a context with
    /// nobody, never nil while a tournament is shown, so START (registration → frozen bracket) leaves no gap that would
    /// drop every link (each phone would then wait 30 s to link again). nil only with no tournament shown.
    public static func of(tournamentID: String?, frozen: [String], accepted: [String]) -> TourneyLinkContext? {
        guard let tournamentID else { return nil }
        return TourneyLinkContext(tournamentID: tournamentID, entrants: Set(frozen.isEmpty ? accepted : frozen))
    }
}

/// The host's PvP Tournament match engine (phase 4, 1v1; phase 7, 2v2), with no Ditto: `TournamentMatchHost` (RRNet) wires it to
/// TableHost's hub, the host clock, AppLog and `TournamentHost`'s write path. Every rule and line comes from the shared
/// `Match` (`TourneyMatchBracket`) and `MatchRun` (`TourneyMatchRules`); this class only moves messages and time.
///
/// - Hello → `Match.role` → Welcome, on `rr_ctrl` Hellos only (a phone's second topic is not welcomed twice; every new
///   `rr_ctrl` stream is a new session and is welcomed again, with the match's phase). A fighter's peer key is kept for
///   its player id; a Hello from the same player id on a new peer key replaces the old one (same slot, its casts count
///   again, the old peer's no longer do: Review Focus 5). Anyone else gets `role: NONE` and no seat (Decision 10).
/// - Ready marks the seat (bots always are). START MATCH writes `live`, then `TourneyMatch(COUNTDOWN, ms_left)` each
///   second for `countdownMs`, then `begin(startMs: now)` and `LIVE`. While a write is in flight nothing else starts; a
///   failed `live` write stays `called` (START MATCH stays enabled), logged.
/// - Live: `step` (20 Hz) ticks the room; each fighter gets its own `TourneyState` at 10 Hz on `rr_live` and every event
///   as `TourneyHit` on `rr_ctrl`. A cast counts only from a seated fighter's current peer, in a live match after play
///   has begun, once per `cast_id` (the last 64 per player); otherwise it is ignored with a log line (a seated fighter
///   outside live play is answered `NOT_LIVE`): Review Focus 1.
/// - The end: `TourneyMatch(REPLAY)` (a tie) or `FINISHED` with the outcome (a winner) goes out at once, then `called`
///   (REPLAY) or `played` is written, tried again every 5 s if it fails (final fix wave: a failed `called` write no longer
///   leaves the phones on a frozen LIVE 0:00; START MATCH waits for the write, as the engine is not idle until it lands). The panel then offers NEXT MATCH, or
///   nothing after the final (the champion).
/// - `stop()` drops the room and every seat; a write still in flight is ignored when it lands.
///
/// Phase 5, watching (plan Decisions 1, 3–6):
/// - A Hello with `watch` from a player seated in the active match is a fighter's Hello (the flag is ignored). Otherwise a
///   player the shared rule lets watch (`Match.canWatch`) is welcomed `SPECTATOR` while there is a place (`watchCap`,
///   fighters never counted; a spectator saying hello again keeps its place), with the active match's `TourneyMatch`;
///   with no place, `NONE` + `full`. Anyone else gets `NONE`. A Hello without `watch` from a spectator's peer ends its
///   watching, and so does its `rr_ctrl` closing (checked at each step and before each watch Hello; a peer welcomed
///   less than `snapshotGraceMs` ago counts as open, since the hub's peer snapshot lags a new stream).
/// - Spectators get every `TourneyMatch` and `TourneyHit` the fighters get, and every other fighter State (5 Hz) as the
///   slot −1 view: every hero, the aims, no hand, no power. They stay from match to match; a newly called match is sent
///   to them at once (CALLED), and a spectator seated in it leaves the list (its fighter Hello takes it to its seat). Their
///   casts and aims are ignored with a log line. `stop()` drops them, and so does no tournament running here any more.
/// - `feed` is the match as the booth view shows it (phase, time, heroes, the last hits), for as long as `live` and
///   `lastPlayedID` keep the match on the panel; the final's result stays after the tournament is over here, until
///   `stop()` (NEW TOURNAMENT, CANCEL, RAID).
///
/// Phase 7, 2v2 (plan Decisions 1, 8, 10): four seats (slots 0–1 side A, 2–3 side B). Every winner, forfeit and correction
/// is a **team** (0 = side A, 1 = side B), never a slot; in 1v1 the two are the same number. On the wire 2v2 fills
/// `TourneySeat.team`, `TourneyWelcome.team` and `TourneyOutcome.winner_team` (−1 = replay) and leaves `winner_slot` at 0;
/// 1v1 fills `winner_slot` and leaves every 2v2 field at its default, so its messages are byte for byte as before. A cast's
/// `target_slot` goes to the room as sent, and the room decides: an attack needs a standing opponent (NO_TARGET at my
/// partner, at a knocked-out opponent, or at a slot not in the match); a partner card needs my partner, standing except
/// for Revive; any other non-attack at an opponent is NO_TARGET in 2v2 (in 1v1 a non-attack is a self cast whatever the
/// slot). A partner card is sent as `TourneyAssist` to the fighters and the spectators; a
/// guarded hit carries `aimed_slot`. The live line's team HP is the room's own team share (`TourneyRoomSnapshot.teamPerMille`).
///
/// Phase 6, when things go wrong (plan Decisions 1–5, 9):
/// - The no-show clock (`noShowMs`, a hint only) runs for each person seat that isn't ready, from when the engine first
///   sees the match called; the panel gets a `TourneySeatState` per seat. A seat is "connection lost" only once its phone
///   was seen in this match and its `rr_ctrl` is no longer open (the snapshot grace as for spectators).
/// - Staff actions (`forfeit(team:)`, `restartMatch()`, `correct(matchID:team:)`, logged `staff:`) are queued and
///   always win: FORFEIT and RESTART stop the engine at once (a live room is forfeited, so play stops) and discard an
///   automatic result not written yet (generation bump); one written already is overwritten through the correction rule
///   (`Match.correct`, how `forfeit` for a FORFEIT; PLAY AGAIN for a RESTART). Each is one document change, written until
///   it lands: tried again after 1 s, 2 s, 4 s, then every 5 s (`retryDelaysMs`), one try at a time, each try computed
///   from the document only once no other write is out and the document shows every landed write (fix round 1).
///   Meanwhile `saving` (`stillSaving` after 15 s) locks the other match buttons; only `stop()` (CANCEL) wins over it. FINISHED (a forfeit) and CALLED (a
///   restart) go out only once the write has landed and the document shows it (final fix wave, C1: the job lasts until
///   then, so NEXT MATCH, START MATCH and the automatic result are never computed from a bracket without it). A FORFEIT
///   or RESTART the rule refuses on a settled document stops nothing (M7); a re-welcomed fighter is told the phase at the
///   press while one saves (M5); only those two hold the booth's frame (M6). A correction stops nothing that runs (only a match whose fed match
///   hasn't started can change); it un-calls a called fed match through the document alone.
/// - Lab presses: `autoForfeit` (`RR_TOURNEY_FORFEIT=auto`) presses FORFEIT for the team of a seat whose clock ran out;
///   `restartAfterMs` (`RR_TOURNEY_RESTART`) presses RESTART MATCH once, that long into the first live match. A staff
///   action on a match cancels its pending lab presses.
///
/// Booth ping (plan 2026-12-04 Task 3, Decisions 1–3): a Hello without `watch` on `rr_ctrl` from a player not seated in
/// the active match is a link Hello. An entrant of `linkContext()`'s tournament is welcomed `LINKED` (its old peer
/// replaced) while fewer than `idleLinkCap` others are linked; at the cap it gets `NONE` + `full` (`linkState` `.busy`).
/// On Bluetooth only (`bluetoothOnly()`) no phone is linked: since linked phones never say hello again, the engine finds
/// it itself at each `receive` and `step`, tells every linked peer `NONE` + `full` at once and drops them (logged once
/// each way); a link Hello meanwhile gets `NONE` + `full`. Anyone else gets `NONE`, as before. Linked peers are pruned as
/// spectators are (`isOpen`, the snapshot grace), and when the context no longer lists them (told `NONE`). A linked
/// player who becomes a fighter or a spectator leaves the links (fighters and spectators never count against the cap).
/// While the active match counts down or is live, linked peers are not pinged (`pingPaused`). The engine is not
/// `parked` while a phone is linked (its steps prune the links and apply the Bluetooth rule).
/// Task 4: each link keeps the tournament it was made for, and a context naming another tournament drops it (told
/// `NONE`); `stop()` (CANCEL, NEW TOURNAMENT, RAID) drops every link the same way; `linkRevision` (observed) moves on
/// every change the booth shows.
@Observable
public final class TourneyMatchCore {
    /// The running tournament and its bracket now; nil when none runs here.
    public typealias Context = (tournamentID: String, bracket: TourneyMatchBracket)

    @ObservationIgnored private let context: () -> Context?
    @ObservationIgnored private let makeRoom: () -> TourneyMatchRules
    @ObservationIgnored private let send: (RREnvelope, String, _ live: Bool) -> Void
    @ObservationIgnored private let connected: () -> Set<String>
    @ObservationIgnored private let writeOut: (TourneyMatchWrite, @escaping (Bool) -> Void) -> Void
    @ObservationIgnored private let now: () -> Int64
    @ObservationIgnored private let log: (String) -> Void
    @ObservationIgnored private let countdownMs: Int64
    @ObservationIgnored private let protocolVersion: UInt32
    @ObservationIgnored private let stageID: (Int) -> String
    /// Phase 6: the running or finished tournament this host shows, for a staff action once none runs here (the final's
    /// CHANGE RESULT, or a FORFEIT confirmed as the final's own result landed).
    @ObservationIgnored private let shown: () -> Context?

    /// `RR_TOURNEY_PLAY=auto`: press NEXT MATCH and START MATCH whenever the panel offers them (every 10th step).
    public var autoPlay = false
    /// The engine's match as the panel shows it (countdown, live line, outcome); nil before START MATCH.
    public private(set) var live: TourneyMatchLive?
    /// The match whose result (a winner) the panel still shows: kept after its `played` write lands, until NEXT MATCH is
    /// pressed (or another match is called, or the engine stops).
    public private(set) var lastPlayedID: String?
    /// Player ids of the seated phones that said Ready.
    public private(set) var ready: Set<String> = []
    /// A match write is in flight (nothing else starts meanwhile).
    public private(set) var writing = false
    /// Phase 5: how many phones may watch at once (fighters not counted); 0 answers every WATCH "full" (it is not off). `RR_TOURNEY_WATCH_CAP`
    /// sets it at launch. Lowering it never drops a spectator; it only turns new ones away.
    public var watchCap = TourneyMatchCore.defaultWatchCap
    /// Final fix wave, M3: `RR_TOURNEY_WATCH_CAP` was given at launch, so `watchCap` holds on Bluetooth only too.
    public var watchCapGiven = false
    /// Final fix wave, M3: the host is on Bluetooth only (the shell: the table switched with `TableHost.tableTransports`,
    /// or the host's own radios).
    @ObservationIgnored public var bluetoothOnly: () -> Bool = { false }
    /// The cap in force now (`effectiveWatchCap(cap:capGiven:bluetoothOnly:)`).
    public var effectiveWatchCap: Int {
        Self.effectiveWatchCap(cap: watchCap, capGiven: watchCapGiven, bluetoothOnly: bluetoothOnly())
    }
    /// The phones watching now.
    public private(set) var watcherCount = 0
    /// The match as the booth view shows it; nil when no match is called or live and no result is shown.
    public private(set) var feed: TourneyWatchFeed?

    /// Phase 6: the no-show hint clock per seat (`RR_TOURNEY_NOSHOW` sets it at launch).
    public var noShowMs: Int64 = TourneyMatchCore.defaultNoShowMs
    /// `RR_TOURNEY_FORFEIT=auto`: press FORFEIT for a seat when its no-show clock runs out.
    public var autoForfeit = false
    /// `RR_TOURNEY_RESTART=<seconds>`: press RESTART MATCH once, this long into the first live match.
    public var restartAfterMs: Int64?
    /// A staff action's write is landing (`stillSaving` after `stillSavingMs`); nil otherwise.
    public private(set) var saving: TourneySavingState?
    /// RESTART MATCH landed: the panel's "This match starts again from the beginning." until START MATCH.
    public private(set) var restarted = false

    private enum Engine {
        case idle
        case countdown(endsAtMs: Int64, second: Int64)
        case live(TourneyMatchRules)
        /// Over, its result not written yet (tried at `retryAtMs`).
        case ended(TourneyMatchRules, TourneyRoomResult, retryAtMs: Int64)
    }
    @ObservationIgnored private var engine: Engine = .idle
    /// Bumped by `stop()` and by a staff FORFEIT or RESTART: a write that lands after it changes nothing.
    @ObservationIgnored private var generation = 0
    /// Every write still out, whatever its generation (a staff action waits for them). Task 6 (ruling a, fix round 1):
    /// counted per `flightEpoch`; `forgetWrites()` (the tournament is gone here, not merely CANCEL pressed) starts a new
    /// epoch at 0, so a write that never answers can't hold a later staff action, and its late answer neither counts
    /// down nor leaves an echo.
    @ObservationIgnored private var inFlight = 0
    /// Bumped only by `forgetWrites()` (not by `stop()`, nor by a staff FORFEIT or RESTART, which must still wait for the
    /// write they overtake).
    @ObservationIgnored private var flightEpoch = 0

    /// One staff action, from the press until its write lands (plan Decisions 2, 3).
    private struct Staff {
        enum Action: Equatable { case forfeit(team: Int), restart, correct(team: Int?) }
        let action: Action
        let matchID: String
        /// "FORFEIT", "RESTART MATCH", "CHANGE RESULT" and what it does, for the log.
        let kind: String
        let label: String
        let startedAt: Int64
        /// A FORFEIT's outcome, sent as FINISHED once the write lands, and each team's HP share at the press (the panel's
        /// `TourneyMatchLive.teamPerMille`, as `ended` gives a natural end).
        var outcome: TourneyRoomResult?
        var outcomeTeams: [Int] = []
        /// The last try's document change (computed again for each try).
        var change: Tourney.Result?
        var tournamentID = ""
        var tries = 0
        var nextTryAt: Int64 = 0
        /// A try is out (its answer is waited for).
        var trying = false
        /// Final fix wave, C1: the write landed and the job now waits until the document shows it (`shows`), so every
        /// `staff == nil` guard (NEXT MATCH, START MATCH, the automatic result, auto-play, the lab presses) also covers
        /// the observer's lag: no engine write is ever computed from a bracket that doesn't show the staff write yet.
        var landed = false
        /// Final fix wave, M5: what a (re)welcomed fighter is told while a FORFEIT or RESTART saves, never a CALLED the
        /// match isn't in. FORFEIT: its outcome-to-be, as FINISHED (phase 7 Task 8). RESTART: the match's phase at the
        /// press (LIVE, COUNTDOWN, FINISHED or CALLED).
        var atPress: RREnvelope?
        /// FORFEIT and RESTART stop the engine (and hold the booth's frame); CHANGE RESULT stops nothing that runs.
        var stopsEngine: Bool { if case .correct = action { return false }; return true }
    }
    @ObservationIgnored private var staff: Staff?
    /// Fix round 1: every landed write (match id → what it wrote, when) the document doesn't show yet.
    @ObservationIgnored private var echoes: [String: (match: Tourney.Match, at: Int64)] = [:]
    /// Which staff action is current (a late answer for an older one changes nothing).
    @ObservationIgnored private var staffNo = 0
    /// When the engine first saw the current match called (the no-show clock); nil before.
    @ObservationIgnored private var calledSeenAt: Int64?
    /// When play began in the live match (`RR_TOURNEY_RESTART`).
    @ObservationIgnored private var liveSince: Int64?
    /// Matches a staff action touched: no lab press for them any more.
    @ObservationIgnored private var labCancelled: Set<String> = []
    /// Matches `RR_TOURNEY_FORFEIT` already pressed for.
    @ObservationIgnored private var autoForfeited: Set<String> = []
    /// `RR_TOURNEY_RESTART`: the first match that went live, and whether the press is used (or cancelled).
    @ObservationIgnored private var restartSwitchMatch: String?
    @ObservationIgnored private var restartSwitchDone = false
    /// The shown result was a staff FORFEIT (the booth feed's `forfeit`).
    @ObservationIgnored private var feedForfeit = false
    @ObservationIgnored private var steps = 0
    @ObservationIgnored private var autoIdleLogged = false
    /// Task 6 (Decision 10): when the last FINISHED or REPLAY went to the phones; auto-play's START MATCH waits until it
    /// has been on screen for `TourneyMatchClientCore.resultMs`.
    @ObservationIgnored private var resultSentAt: Int64?
    @ObservationIgnored private var autoWaitLogged = false

    // The match being served and its seats.
    @ObservationIgnored private var matchID: String?
    @ObservationIgnored private var seats: [TourneyMatchSeat] = []
    @ObservationIgnored private var peerOfPlayer: [String: String] = [:]
    @ObservationIgnored private var playerOfPeer: [String: String] = [:]
    @ObservationIgnored private var recentCasts: [String: [UInt64]] = [:]
    @ObservationIgnored private var aims: [Int: (line: RRTourneyAimLine, atMs: Int64)] = [:]

    // Phase 5: the spectators (peer key → player id) and the booth feed's parts.
    @ObservationIgnored private var spectators: [String: String] = [:] {
        didSet { if watcherCount != spectators.count { watcherCount = spectators.count } }
    }
    /// Fighter State sends since play began: spectators get every second one.
    @ObservationIgnored private var stateSends = 0
    /// When each peer was last welcomed on `rr_ctrl` (`snapshotGraceMs`); kept only while the grace runs.
    @ObservationIgnored private var welcomedAt: [String: Int64] = [:]
    /// Spectator peers whose aim was already logged (a changed app could send ten a second).
    @ObservationIgnored private var aimLogged: Set<String> = []
    @ObservationIgnored private var feedHeroes: [Int: TourneyHeroSnapshot] = [:]
    @ObservationIgnored private var feedHits: [TourneyWatchHit] = []
    /// Every hit, poison tick and assist of the match in the order they happened, newest last, at most `fxHitCap` (the booth's
    /// effects; `feedHits` stays the phones' six). Cleared with `feedHits`.
    public private(set) var fxHits: [TourneyWatchHit] = []
    public static let fxHitCap = 32
    @ObservationIgnored private var hitSeq = 0
    /// Whether the last watch Hello found the Bluetooth-only cap of 0 in force (logged once each way).
    @ObservationIgnored private var bluetoothCapLogged = false

    /// A linked phone: its player and the tournament it was linked for (Task 4 ruling 6: `pruneLinks` drops a link whose
    /// tournament is not the context's any more).
    private struct Link: Equatable {
        let player: String
        let tournamentID: String
    }
    // Booth ping (plan 2026-12-04 Task 3): the linked phones (peer key → link).
    @ObservationIgnored private var linked: [String: Link] = [:] {
        didSet {
            if linkCount != linked.count { linkCount = linked.count }
            if linked != oldValue { linkRevision &+= 1 }
        }
    }
    /// Fix round 1: link Hellos from players the context doesn't list yet (peer key → player, tournament, when), each
    /// settled at a step: linked once listed, `NONE` after `pendingLinkMs`, dropped when its stream closes.
    private struct PendingLink: Equatable {
        let player: String
        let tournamentID: String
        let atMs: Int64
    }
    @ObservationIgnored private var pendingLinks: [String: PendingLink] = [:]
    /// Players refused at the idle cap → when (`.busy` until linked, or `busyForgetMs` after the last refusal).
    @ObservationIgnored private var busy: [String: Int64] = [:] {
        didSet { if Set(busy.keys) != Set(oldValue.keys) { linkRevision &+= 1 } }
    }
    /// Whether the engine last found the host on Bluetooth only for links (logged once each way).
    @ObservationIgnored private var linkBluetoothLogged = false {
        didSet { if linkBluetoothLogged != oldValue { linkRevision &+= 1 } }
    }
    /// Task 4 ruling 5 (observed): moves on every link change the booth shows (linked, refused at the cap, dropped, busy
    /// forgotten, the Bluetooth-only rule found or left), so a view reading `linkState` redraws.
    public private(set) var linkRevision = 0
    /// Who may stay linked now (set by the shell); nil = nobody.
    @ObservationIgnored public var linkContext: () -> TourneyLinkContext? = { nil }
    /// The phones linked now (idle, not fighters or spectators).
    public private(set) var linkCount = 0
    /// The players watching now (hex player ids, sorted; a player on two peers once), for the booth's watcher strip.
    /// Observed through `watcherCount`; a spectator swapped for another (same count) shows on the booth's next 1 s tick,
    /// which reads this inside its `TimelineView` (`HostDuelView.watchers`).
    public var watcherPlayers: [String] {
        _ = watcherCount
        return Set(spectators.values).sorted()
    }

    public static let castMemory = 64
    public static let resultRetryMs: Int64 = 5_000
    /// Auto-play looks at the panel every this many steps (500 ms at 20 Hz).
    public static let autoEverySteps = 10
    /// Phase 5 (Decision 3): spectators per host unless `RR_TOURNEY_WATCH_CAP` says otherwise. 4 carried safely on LAN
    /// in the iPad-host measurement (docs/tournament-fanout.md, "iPad host, spectators"); on Bluetooth only the cap in
    /// force is 0 by itself (`effectiveWatchCap`), because on Bluetooth alone even the fighters failed once the other
    /// entrants' phones were on the mesh.
    public static let defaultWatchCap = 4

    /// Final fix wave, M3: on a host on Bluetooth only no phone may watch (the cap in force is 0, so WATCH is
    /// answered "full"): there even the fighters failed with the other entrants' phones on the mesh, and the spectators'
    /// State would cost the fighters their place. `RR_TOURNEY_WATCH_CAP` given at launch (`capGiven`) overrides it.
    public static func effectiveWatchCap(cap: Int, capGiven: Bool, bluetoothOnly: Bool) -> Int {
        bluetoothOnly && !capGiven ? 0 : cap
    }
    /// Task 8 fix round 1: `connected()` is the hub's peer snapshot, published every 250 ms, so a `rr_ctrl` that just said
    /// hello may not be in it yet. For this long after its welcome a peer counts as open whatever the snapshot says (a
    /// spectator is not pruned, a ready fighter counts); after it, the snapshot decides (one that never shows is gone).
    public static let snapshotGraceMs: Int64 = 3_000
    /// Booth ping: phones linked at once, fighters and spectators not counted.
    public static let idleLinkCap = 16
    /// A player refused at the cap reads `.busy` this long after its last refusal (a refused phone says hello again
    /// every 30 s while its Tournament screen shows; after this it is taken to have left).
    public static let busyForgetMs: Int64 = 45_000
    /// Fix round 1: a link Hello from a player this host doesn't list yet (its entry may not have arrived) waits this long
    /// for the entry before it is answered `NONE` (the phone would otherwise wait out its 30 s retry).
    public static let pendingLinkMs: Int64 = 10_000

    /// Phase 6 (`Match.NO_SHOW_MS`): the no-show hint clock unless `RR_TOURNEY_NOSHOW` says otherwise.
    public static let defaultNoShowMs: Int64 = 60_000
    /// A failed staff write is tried again after 1 s, 2 s, 4 s, then every 5 s (Decision 3).
    public static let retryDelaysMs: [Int64] = [1_000, 2_000, 4_000, 5_000]
    /// The panel says "Still saving…" once a staff write has taken this long.
    public static let stillSavingMs: Int64 = 15_000
    /// Fix round 1: the longest a staff action waits for the document to show a write that landed (the observer can
    /// deliver after the write's completion), for a match other than the staff job's own and its fed match. Task 6
    /// (ruling b): the echoes of those two are waited for with no limit, like a write still out; CANCEL is the way out.
    public static let staffConfirmMs: Int64 = 10_000

    /// `write` runs the change through the host's write path and calls back with whether it landed (on the caller's
    /// thread; the host hops to the main actor first).
    public init(context: @escaping () -> Context?, makeRoom: @escaping () -> TourneyMatchRules,
                send: @escaping (RREnvelope, String, _ live: Bool) -> Void, connected: @escaping () -> Set<String>,
                write: @escaping (TourneyMatchWrite, @escaping (Bool) -> Void) -> Void, now: @escaping () -> Int64,
                log: @escaping (String) -> Void, countdownMs: Int64, protocolVersion: UInt32, stageID: @escaping (Int) -> String,
                shown: @escaping () -> Context? = { nil }) {
        self.context = context; self.makeRoom = makeRoom; self.send = send; self.connected = connected; self.writeOut = write
        self.now = now; self.log = log; self.countdownMs = countdownMs; self.protocolVersion = protocolVersion; self.stageID = stageID
        self.shown = shown
    }

    // MARK: - The panel and its buttons

    /// The host's match panel (shared `Match.host`); nil with no running tournament or nothing left to play.
    public var panel: TourneyHostMatchPanel? {
        guard let c = context() else { return nil }
        return c.bracket.panel(seats: seatStates(c), live: live, lastMatchID: lastPlayedID, restarted: restarted, saving: saving)
    }

    /// Each seat of the match being served as the panel shows it (phase 6, Decision 1): ready, connected (a phone seen
    /// in this match whose `rr_ctrl` is open, or welcomed within `snapshotGraceMs`; never seen counts as connected), and
    /// the no-show clock while the match is only called. Bots are ready, connected and have no clock.
    public var seatStates: [TourneySeatState] { context().map { seatStates($0) } ?? [] }

    private func seatStates(_ c: Context) -> [TourneySeatState] {
        guard matchID != nil else { return [] }
        let open = connected()
        let at = now()
        let clockOn = idle && calledSeenAt != nil && c.bracket.activeMatch().map { $0.matchId == matchID && !$0.live } == true
        return seats.map { s in
            if s.bot { return TourneySeatState(playerId: s.playerId, ready: true, connected: true, noShowMsLeft: nil, waitedMs: nil) }
            let isReady = ready.contains(s.playerId)
            let isConnected = peerOfPlayer[s.playerId].map { isOpen($0, in: open, at: at) } ?? true
            var left: Int64?
            var waited: Int64?
            if clockOn, !isReady, let since = calledSeenAt {
                waited = max(0, at - since)
                left = max(0, noShowMs - (waited ?? 0))
            }
            return TourneySeatState(playerId: s.playerId, ready: isReady, connected: isConnected, noShowMsLeft: left, waitedMs: waited)
        }
    }

    /// The peer's `rr_ctrl` is in the hub's snapshot, or it was welcomed less than `snapshotGraceMs` ago.
    private func isOpen(_ peer: String, in open: Set<String>, at: Int64) -> Bool {
        if open.contains(peer) { return true }
        guard let since = welcomedAt[peer] else { return false }
        return at - since < Self.snapshotGraceMs
    }

    private var idle: Bool { if case .idle = engine { return true }; return false }

    /// Task 6 (ruling f): the match FORFEIT and RESTART MATCH act on now (the called or live one, else the one whose result
    /// was just written) and its seats; a question captures it, and its confirmation passes it back.
    public var staffTarget: TourneyStaffTarget? {
        guard let id = matchID ?? lastPlayedID else { return nil }
        let list = seats.isEmpty ? ((context() ?? shown())?.bracket.seats(matchID: id) ?? []) : seats
        return TourneyStaffTarget(matchID: id, players: list.sorted { $0.slot < $1.slot }.map(\.playerId))
    }

    /// A confirmation asked about `expected` is refused once the engine's target is another (logged).
    private func stale(_ kind: String, _ expected: TourneyStaffTarget?) -> Bool {
        guard let expected else { return false }
        let now = staffTarget
        guard now != expected else { return false }
        say("staff: \(kind) ignored (asked about \(expected.matchID) \(expected.players.joined(separator: "/")); "
            + "now \(now.map { "\($0.matchID) \($0.players.joined(separator: "/"))" } ?? "no match"))")
        return true
    }

    /// Nothing to do until a tournament runs here again: none runs, no match is on and no write is in flight (the
    /// host's 20 Hz loop stops then, and starts again with the next button press or auto-play).
    /// Booth ping: not while a phone is linked (its steps prune the links and apply the Bluetooth rule).
    public var parked: Bool { context() == nil && idle && !writing && staff == nil && linked.isEmpty && pendingLinks.isEmpty }
    /// Fix round 1: link Hellos waiting for their entry (the shell keeps its loop running while any wait).
    public var pendingLinkCount: Int { pendingLinks.count }

    /// No match is on and no write is in flight (the relaunch reset's retry waits for it).
    public var engineIdle: Bool { idle && !writing && staff == nil }

    /// NEXT MATCH: the next match becomes `called` (`Match.call`).
    public func nextMatch() {
        guard staff == nil else {
            say("NEXT MATCH ignored (a staff action is saving)")
            return
        }
        guard !writing, idle, let c = refresh() else {
            say("NEXT MATCH ignored (\(writing ? "a write is in flight" : idle ? "no running tournament" : "a match is on"))")
            return
        }
        guard let result = c.bracket.call(), let id = result.matches.first?.id else {
            say("NEXT MATCH: nothing to call")
            return
        }
        clearLastResult()
        write(result, tid: c.tournamentID, what: "call \(id)") { [weak self] ok in
            self?.say(ok ? "called \(id)" : "calling \(id) failed; NEXT MATCH again")
            // The engine sees the call now if the document already shows it (the no-show clock starts).
            if ok { _ = self?.refresh() }
        }
        updateFeed()
    }

    /// START MATCH: only once every seat is ready; writes `live`, then the countdown.
    public func startMatch() {
        guard staff == nil else {
            say("START MATCH ignored (a staff action is saving)")
            return
        }
        let c = refresh()
        guard !writing, idle, let c, let id = matchID, panel?.button == .startMatch else {
            let why = writing ? "a write is in flight"
                : !idle ? "a match is on"
                : c == nil ? "no running tournament"
                : matchID == nil ? "no match is called"
                : c?.bracket.activeMatch()?.live == true ? "the match is live in the document"
                : "not every seat is ready"
            say("START MATCH ignored (\(why))")
            return
        }
        guard let result = c.bracket.goLive(matchID: id) else {
            say("START MATCH: \(id) can't go live")
            return
        }
        write(result, tid: c.tournamentID, what: "live \(id)") { [weak self] ok in
            guard let self else { return }
            guard ok else {
                self.say("going live with \(id) failed; it stays called (START MATCH again)")
                return
            }
            let ends = self.now() + self.countdownMs
            self.restarted = false
            self.engine = .countdown(endsAtMs: ends, second: (self.countdownMs + 999) / 1000)
            self.live = TourneyMatchLive(msLeft: self.countdownMs, hpPerMille: self.seats.map { _ in 1000 }, countdown: true, outcome: nil,
                                         teamPerMille: [1000, 1000])
            self.feedHeroes = [:]
            self.feedHits = []; self.fxHits = []
            self.sendMatch(.countdown, msLeft: self.countdownMs)
            self.say("live \(id)")
        }
    }

    /// Final fix wave, M4: a write the host makes outside the engine's own flow (RESUME's live → called reset) goes
    /// through the engine's write path. Only while the engine is idle with nothing out; false at once otherwise (`done`
    /// is then not called). It is `writing` until it answers (NEXT MATCH, START MATCH and a second reset wait) and is
    /// counted in `inFlight` with its echo, so a staff action pressed meanwhile waits for it to land and to show, and is
    /// computed from the document it wrote (the reset can never land over it). `done` always answers, even after a stop.
    @discardableResult
    public func hostWrite(_ result: Tourney.Result, tournamentID: String, what: String, done: @escaping (Bool) -> Void) -> Bool {
        guard engineIdle, inFlight == 0 else { return false }
        writing = true
        inFlight += 1
        let gen = generation
        let epoch = flightEpoch
        writeOut(TourneyMatchWrite(tournamentID: tournamentID, result: result, what: what)) { [weak self] ok in
            guard let self else { done(ok); return }
            if epoch == self.flightEpoch {
                self.inFlight -= 1
                if ok { self.wrote(result) }
            }
            if gen == self.generation { self.writing = false }
            done(ok)
            self.updateFeed()
        }
        return true
    }

    /// CANCEL, NEW TOURNAMENT, RAID: the room and every seat go; nothing more is written for this match; auto-play off.
    public func stop() {
        let busy = !idle || writing || staff != nil
        // Phase 7 Task 8: a job whose write landed is only waiting for the document to show it (the confirm phase).
        if let s = staff {
            say(s.landed ? "staff: \(s.label): its write landed; stopped before the document showed it"
                         : "staff: \(s.label) dropped (stopped before its write landed)")
        }
        generation += 1
        // Task 6 fix round 1: the writes still out are NOT forgotten here. CANCEL's own write can fail, and then the
        // tournament still runs: a staff action after it must still wait for them (`forgetWrites` once it is gone).
        resultSentAt = nil
        engine = .idle
        writing = false
        autoPlay = false
        staff = nil
        staffNo += 1
        if saving != nil { saving = nil }
        resetMatch(to: nil)
        dropSpectators(because: "stopped")
        dropLinks(because: "stopped")
        if busy { say("stopped") }
        updateFeed()
    }

    /// Task 6 (ruling a, fix round 1): the tournament is gone here (CANCEL landed, NEW TOURNAMENT, RAID). The writes still
    /// out belong to the old epoch: nothing waits for them any more (one that never answers can't hold a later staff
    /// action), and a late answer neither counts down nor leaves an echo. Not on CANCEL pressed: its write can fail.
    public func forgetWrites() {
        if inFlight > 0 || !echoes.isEmpty { say("\(inFlight) write(s) still out forgotten (the tournament is gone here)") }
        flightEpoch += 1
        inFlight = 0
        echoes = [:]
    }

    // MARK: - Messages (TableHost.tourneyInbox)

    /// A message from a phone; `live` is the topic (`rr_live`, else `rr_ctrl`).
    public func receive(peer: String, live: Bool, envelope: RREnvelope) {
        dropLinksOnBluetooth()
        switch envelope.body {
        case .tourneyHello(let hello): self.hello(hello, peer: peer, live: live)
        case .tourneyReady(let r): readied(r, from: peer)
        case .tourneyCast(let c): cast(c, from: peer)
        case .tourneyAim(let a): aimed(a, from: peer)
        default: break // host → phone bodies have no business here
        }
        updateFeed()
    }

    private func hello(_ hello: RRTourneyHello, peer: String, live: Bool) {
        guard hello.protocolVersion == protocolVersion else {
            say("ignoring TourneyHello with protocol \(hello.protocolVersion)")
            return
        }
        let player = Self.hex(hello.playerID)
        let c = refresh()
        if !hello.codeHash.isEmpty, !live { say("hello from \(player): code hash \(Self.hex(hello.codeHash).prefix(8)) (logged only)") }
        guard let c, hello.tournamentID == c.tournamentID, let id = matchID,
              case .fighter(let mid, let slot) = c.bracket.role(playerID: player), mid == id else {
            if hello.watch {
                // The phone's second topic says the same Hello: only rr_ctrl is answered.
                if !live { watch(player, peer: peer, context: c, tournamentID: hello.tournamentID) }
                return
            }
            if let p = spectators.removeValue(forKey: peer) { say("\(p) stopped watching") }
            // Booth ping: a link Hello (only rr_ctrl is answered).
            if !live { link(player, peer: peer, tournamentID: hello.tournamentID) }
            return
        }
        // Seated in the active match: a fighter, whatever `watch` says (Review Focus 1).
        if spectators.removeValue(forKey: peer) != nil { say("\(name(player)) stops watching: \(id) is theirs") }
        unlink(player, because: "a fighter in \(id)")
        if let old = peerOfPlayer[player], old != peer {
            playerOfPeer[old] = nil
            say("\(name(player)) is back on another peer: slot \(slot) kept")
        }
        peerOfPlayer[player] = peer
        playerOfPeer[peer] = player
        guard !live else { return }
        // A new rr_ctrl session: the phone may have restarted and reused cast ids.
        recentCasts[player] = nil
        welcome(peer, role: .fighter, slot: slot, matchID: id, team: wireTeam(slot))
        send(currentMatch(), peer, false)
    }

    /// A watch Hello on `rr_ctrl` from a phone that is not seated in the active match.
    private func watch(_ player: String, peer: String, context c: Context?, tournamentID: String) {
        guard let c, tournamentID == c.tournamentID, c.bracket.canWatch(playerID: player) else {
            if spectators.removeValue(forKey: peer) != nil { say("\(player) stopped watching (may not watch now)") }
            say("watch refused (\(player) may not watch)")
            welcome(peer, role: .none, slot: 0, matchID: "")
            return
        }
        pruneSpectators()
        let cap = effectiveWatchCap
        // The Bluetooth rule is in force (not "the caps differ": a launch cap of 0 not given is the same number).
        let bluetoothCap = bluetoothOnly() && !watchCapGiven
        if bluetoothCap != bluetoothCapLogged {
            bluetoothCapLogged = bluetoothCap
            say(bluetoothCap ? "the host is on Bluetooth only: the spectator cap is 0 (RR_TOURNEY_WATCH_CAP not given)"
                             : "the host is not on Bluetooth only: the spectator cap is \(watchCap) again")
        }
        // The same player back on another peer (a new stream) keeps its place.
        let old = spectators.filter { $0.value == player && $0.key != peer }.map(\.key)
        let already = spectators[peer] != nil || !old.isEmpty
        guard already || spectators.count < cap else {
            say("watching is full (\(spectators.count) of \(cap)): \(player) waits")
            var e = RREnvelope()
            e.tourneyWelcome.role = .none
            e.tourneyWelcome.full = true
            send(e, peer, false)
            return
        }
        for p in old { spectators[p] = nil }
        spectators[peer] = player
        unlink(player, because: "watching")
        if !already { say("\(player) is watching (\(spectators.count) of \(cap))") }
        welcome(peer, role: .spectator, slot: 0, matchID: matchID ?? "")
        if matchID != nil { send(currentMatch(), peer, false) }
    }

    /// Every spectator goes (`stop()`, or no tournament runs here any more: Task 4 ruling 2); logged once.
    private func dropSpectators(because why: String) {
        guard !spectators.isEmpty else { return }
        say("\(spectators.count) spectator(s) dropped (\(why))")
        spectators = [:]
    }

    /// Spectators whose `rr_ctrl` has closed (STOP WATCHING closes the phone's hub) free their place. One welcomed less
    /// than `snapshotGraceMs` ago is kept: the hub's snapshot may not list its new stream yet (Task 8 Bug 1: pruned ~50 ms
    /// after its welcome). After the grace one that never showed goes too.
    private func pruneSpectators() {
        let at = now()
        welcomedAt = welcomedAt.filter { at - $0.value < Self.snapshotGraceMs }
        guard !spectators.isEmpty else { return }
        let open = connected()
        for (peer, player) in spectators where !isOpen(peer, in: open, at: at) {
            spectators[peer] = nil
            say("\(player) stopped watching (\(peer.prefix(17)) closed)")
        }
    }

    // MARK: - Booth ping: links (plan 2026-12-04 Task 3)

    /// The player a peer speaks for: a fighter's, a spectator's or a linked phone's peer; nil otherwise.
    public func playerOf(peer: String) -> String? {
        if let p = playerOfPeer[peer], peerOfPlayer[p] == peer { return p }
        return spectators[peer] ?? linked[peer]?.player
    }

    /// A linked peer is not pinged while the active match counts down or is live (fighters and spectators always are).
    public func pingPaused(peer: String) -> Bool {
        guard linked[peer] != nil else { return false }
        switch engine {
        case .countdown, .live: return true
        case .idle, .ended: return false
        }
    }

    public enum LinkState: Equatable, Sendable { case linked, bluetooth, busy, notLinked }

    /// What the booth says about a player's link: `.bluetooth` while the host is on Bluetooth only, `.busy` for a player
    /// refused at the idle cap (until linked, or `busyForgetMs` after its last refusal), `.linked`, else `.notLinked`.
    public func linkState(player: String) -> LinkState {
        if bluetoothOnly() { return .bluetooth }
        if linked.values.contains(where: { $0.player == player }) { return .linked }
        if let at = busy[player], now() - at < Self.busyForgetMs { return .busy }
        return .notLinked
    }

    /// A link Hello on `rr_ctrl` from a player not seated in the active match (`watch` not set).
    private func link(_ player: String, peer: String, tournamentID: String, pendingSince: Int64? = nil) {
        pendingLinks[peer] = nil
        // Fix round 1: this tournament, but the player isn't listed (yet): its entry may not have reached this host. Wait
        // for it (`settlePendingLinks`) rather than refusing; a peer already linked and no longer listed is refused.
        if let lc = linkContext(), lc.tournamentID == tournamentID, !lc.entrants.contains(player), linked[peer] == nil {
            if pendingSince == nil { say("\(player) is not listed here yet: waiting up to \(Self.pendingLinkMs / 1000) s for its entry") }
            pendingLinks[peer] = PendingLink(player: player, tournamentID: tournamentID, atMs: pendingSince ?? now())
            return
        }
        guard let lc = linkContext(), lc.tournamentID == tournamentID, lc.entrants.contains(player) else {
            if let p = linked.removeValue(forKey: peer) { say("\(p.player) unlinked (not an entrant of \(tournamentID) here)") }
            busy[player] = nil
            welcome(peer, role: .none, slot: 0, matchID: "")
            return
        }
        if bluetoothOnly() {
            // `receive` already dropped every link (`dropLinksOnBluetooth`).
            noteBluetoothLinks("\(player)'s link refused")
            refuseLink(peer)
            return
        }
        pruneLinks()
        // The same player back on another peer (a new stream) keeps its place, and its old peer goes.
        let old = linked.filter { $0.value.player == player && $0.key != peer }.map(\.key)
        let already = linked[peer]?.player == player || !old.isEmpty
        guard already || linked.count < Self.idleLinkCap else {
            busy[player] = now()
            say("links are full (\(linked.count) of \(Self.idleLinkCap)): \(player) waits")
            refuseLink(peer)
            return
        }
        for p in old { linked[p] = nil }
        linked[peer] = Link(player: player, tournamentID: tournamentID)
        busy[player] = nil
        if !already { say("\(player) linked (\(linked.count) of \(Self.idleLinkCap))") }
        welcome(peer, role: .linked, slot: 0, matchID: "")
    }

    /// Fix round 1, at every step: each waiting link Hello is linked once the context lists its player (through `link`, so
    /// the cap and the Bluetooth rule apply as to a Hello), dropped when its stream closed (no answer: nobody is there),
    /// and answered `NONE` once the context names another tournament or none, or after `pendingLinkMs`.
    private func settlePendingLinks() {
        guard !pendingLinks.isEmpty else { return }
        let at = now()
        let open = connected()
        let lc = linkContext()
        for (peer, p) in pendingLinks.sorted(by: { $0.key < $1.key }) {
            if !open.contains(peer), at - p.atMs >= Self.snapshotGraceMs {
                pendingLinks[peer] = nil
                say("\(p.player)'s waiting link dropped (\(peer.prefix(17)) closed)")
            } else if lc?.tournamentID == p.tournamentID, lc?.entrants.contains(p.player) == true {
                link(p.player, peer: peer, tournamentID: p.tournamentID, pendingSince: p.atMs)
            } else if lc?.tournamentID != p.tournamentID || at - p.atMs >= Self.pendingLinkMs {
                pendingLinks[peer] = nil
                say("\(p.player) is not an entrant of \(p.tournamentID) here: link refused")
                welcome(peer, role: .none, slot: 0, matchID: "")
            }
        }
    }

    private func refuseLink(_ peer: String) {
        var e = RREnvelope()
        e.tourneyWelcome.role = .none
        e.tourneyWelcome.full = true
        send(e, peer, false)
    }

    /// A linked player became a fighter or a spectator: it leaves the links (on any peer).
    private func unlink(_ player: String, because why: String) {
        // A link Hello still waiting for its entry is settled by this too (never linked later as an idle phone).
        for p in pendingLinks.filter({ $0.value.player == player }).map(\.key) { pendingLinks[p] = nil }
        let peers = linked.filter { $0.value.player == player }.map(\.key)
        guard !peers.isEmpty else { return }
        for p in peers { linked[p] = nil }
        say("\(player) unlinked (\(why))")
    }

    /// The ruling for Bluetooth only: linked phones never say hello again, so the host tells every one `NONE` + `full`
    /// at once and drops them. Logged once each way, and only once links are concerned (a drop or a refused link Hello).
    private func dropLinksOnBluetooth() {
        guard bluetoothOnly() else {
            if linkBluetoothLogged {
                linkBluetoothLogged = false
                say("the host is not on Bluetooth only: links are taken again")
            }
            return
        }
        guard !linked.isEmpty else { return }
        noteBluetoothLinks("\(linked.count) link(s) dropped")
        for peer in linked.keys.sorted() { refuseLink(peer) }
        linked = [:]
    }

    /// Every link goes, each phone told `NONE` (Task 4 ruling 3: CANCEL, NEW TOURNAMENT and RAID leave no link behind;
    /// the phone's gate links again 30 s later if it still should). Logged once.
    private func dropLinks(because why: String) {
        for peer in pendingLinks.keys.sorted() { welcome(peer, role: .none, slot: 0, matchID: "") }
        if !pendingLinks.isEmpty { say("\(pendingLinks.count) waiting link(s) answered NONE (\(why))") }
        pendingLinks = [:]
        guard !linked.isEmpty else { return }
        say("\(linked.count) link(s) dropped (\(why))")
        for peer in linked.keys.sorted() { welcome(peer, role: .none, slot: 0, matchID: "") }
        linked = [:]
    }

    private func noteBluetoothLinks(_ what: String) {
        guard !linkBluetoothLogged else { return }
        linkBluetoothLogged = true
        say("the host is on Bluetooth only: \(what), no new links")
    }

    /// Linked peers whose `rr_ctrl` has closed go (as spectators, with the snapshot grace), and so do those the context no
    /// longer lists (no tournament to link to, another tournament, an entry removed): those are told `NONE`.
    private func pruneLinks() {
        let at = now()
        busy = busy.filter { at - $0.value < Self.busyForgetMs }
        guard !linked.isEmpty else { return }
        let open = connected()
        let lc = linkContext()
        for (peer, link) in linked {
            let player = link.player
            if !isOpen(peer, in: open, at: at) {
                linked[peer] = nil
                say("\(player) unlinked (\(peer.prefix(17)) closed)")
            } else if lc?.tournamentID != link.tournamentID || lc?.entrants.contains(player) != true {
                linked[peer] = nil
                say("\(player) unlinked (no longer an entrant here)")
                welcome(peer, role: .none, slot: 0, matchID: "")
            }
        }
    }

    private func readied(_ r: RRTourneyReady, from peer: String) {
        _ = refresh()
        guard let player = playerOfPeer[peer], r.matchID == matchID, idle else { return }
        if ready.insert(player).inserted {
            say("ready \(name(player))")
            // A staff action is saving: its own message (FINISHED, CALLED) follows once it lands.
            if staff == nil { sendMatch(.called, msLeft: 0) }
        }
    }

    private func cast(_ c: RRTourneyCast, from peer: String) {
        guard spectators[peer] == nil else {
            say("cast ignored (a spectator: \(peer.prefix(17)))")
            return
        }
        guard let player = playerOfPeer[peer], peerOfPlayer[player] == peer,
              let slot = seats.first(where: { $0.playerId == player && !$0.bot })?.slot else {
            say("cast ignored (not seated: \(peer.prefix(17)))")
            return
        }
        var seen = recentCasts[player] ?? []
        guard !seen.contains(c.castID) else {
            say("cast ignored (duplicate cast \(c.castID) from slot \(slot))")
            return
        }
        guard case .live(let room) = engine, room.result == nil else {
            // Not remembered: a refused cast changes nothing (Review Focus 1).
            say("cast ignored (not live: slot \(slot))")
            reply(c.castID, .tourneyCastNotLive, to: peer)
            return
        }
        seen.append(c.castID)
        if seen.count > Self.castMemory { seen.removeFirst(seen.count - Self.castMemory) }
        recentCasts[player] = seen
        let at = now()
        let status = room.cast(slot: slot, card: Int(c.cardID), target: Int(c.targetSlot), nowMs: at)
        reply(c.castID, Self.wire(status), to: peer)
        forward(room.drainEvents())
        if let r = room.result { ended(room, r, at: at) }
    }

    private func aimed(_ a: RRTourneyAim, from peer: String) {
        guard spectators[peer] == nil else {
            if aimLogged.insert(peer).inserted { say("aim ignored (a spectator: \(peer.prefix(17)); said once)") }
            return
        }
        guard let player = playerOfPeer[peer], peerOfPlayer[player] == peer,
              let slot = seats.first(where: { $0.playerId == player })?.slot else { return }
        var line = RRTourneyAimLine()
        line.slot = UInt32(slot); line.cardID = a.cardID; line.targetSlot = a.targetSlot; line.progress = a.progress
        aims[slot] = (line, now())
    }

    // MARK: - The loop

    /// One 50 ms step: the countdown, the room, the states (`sendState`, every other step), the result's write, auto-play.
    public func step(sendState: Bool) {
        steps += 1
        _ = refresh()
        pruneSpectators()
        dropLinksOnBluetooth()
        pruneLinks()
        settlePendingLinks()
        let at = now()
        switch engine {
        case .idle:
            break
        case .countdown(let ends, let second):
            if at >= ends {
                begin(at: at)
            } else {
                let left = ends - at
                live?.msLeft = left
                let s = (left + 999) / 1000
                if s != second {
                    engine = .countdown(endsAtMs: ends, second: s)
                    sendMatch(.countdown, msLeft: left)
                }
            }
        case .live(let room):
            room.tick(nowMs: at)
            forward(room.drainEvents())
            if let r = room.result {
                ended(room, r, at: at)
            } else if sendState {
                sendStates(room, at: at)
            }
        case .ended(_, _, let retryAt):
            if at >= retryAt, !writing { writeResult() }
        }
        driveStaff(at: at)
        updateSaving(at: at)
        if staff == nil { labPresses(at: at) }
        if autoPlay, steps % Self.autoEverySteps == 0 { autoPress() }
        updateFeed()
    }

    private func begin(at: Int64) {
        let room = makeRoom()
        room.begin(classIds: seats.map(\.heroClass), botSlots: Set(seats.filter(\.bot).map(\.slot)), startMs: at)
        engine = .live(room)
        aims = [:]
        stateSends = 0
        let view = room.view(slot: 0, nowMs: at)
        guard !view.heroes.isEmpty else {
            // The shared MatchRun could not be built: never leave the match live with nobody in it. Back to called
            // (a replay write), and the phones are told REPLAY; START MATCH plays it again.
            say("the room could not be built for \(matchID ?? "?"); back to called (START MATCH again)")
            let r = TourneyRoomResult(winnerTeam: nil, how: .replay, hpPerMille: [], damageDealt: [], endedAtMs: at)
            engine = .ended(room, r, retryAtMs: at)
            live = nil
            sendMatch(.replay, msLeft: 0, outcome: r)
            writeResult()
            return
        }
        live = TourneyMatchLive(msLeft: view.remainingMs, hpPerMille: Self.perMille(view), countdown: false, outcome: nil,
                                teamPerMille: view.teamPerMille)
        feedHeroes = Self.watchHeroes(room.view(slot: -1, nowMs: at))
        sendMatch(.live, msLeft: view.remainingMs)
        say("play began in \(matchID ?? "?")")
        liveSince = at
        if restartAfterMs != nil, !restartSwitchDone {
            if restartSwitchMatch == nil {
                restartSwitchMatch = matchID
            } else if restartSwitchMatch != matchID {
                restartSwitchDone = true
                say("RR_TOURNEY_RESTART: \(restartSwitchMatch ?? "?") was over first; not pressed")
            }
        }
    }

    private func ended(_ room: TourneyMatchRules, _ r: TourneyRoomResult, at: Int64) {
        engine = .ended(room, r, retryAtMs: at)
        let endView = room.view(slot: -1, nowMs: at)
        live = TourneyMatchLive(msLeft: 0, hpPerMille: r.hpPerMille, countdown: false, outcome: r, teamPerMille: endView.teamPerMille)
        feedHeroes = Self.watchHeroes(endView)
        sendMatch(r.winnerTeam == nil ? .replay : .finished, msLeft: 0, outcome: r)
        writeResult()
    }

    /// REPLAY → `called` again; a winner → `played` (champion on the final). A failed write is tried again in 5 s. The
    /// phones already have the REPLAY or FINISHED (`ended`, `begin`).
    private func writeResult() {
        // A staff action saving (a correction: nothing else runs then) writes first; this one waits for it.
        guard case .ended(let room, let r, _) = engine, !writing, staff == nil, let c = context(), let id = matchID else { return }
        let replay = r.winnerTeam == nil
        let result = replay ? c.bracket.replay(matchID: id) : c.bracket.played(matchID: id, winnerTeam: r.winnerTeam ?? -1)
        guard let result else {
            say("the result of \(id) can't be recorded (the rule refused it); the match is dropped")
            engine = .idle
            return
        }
        write(result, tid: c.tournamentID, what: (replay ? "replay " : "result ") + id) { [weak self] ok in
            guard let self else { return }
            guard ok else {
                self.engine = .ended(room, r, retryAtMs: self.now() + Self.resultRetryMs)
                self.say("writing the result of \(id) failed; trying again in \(Self.resultRetryMs / 1000) s")
                return
            }
            self.engine = .idle
            if replay {
                // The phones were told REPLAY when the match ended (`ended`); not again, or they show it twice.
                self.say("replay \(id)")
            } else {
                self.say("result \(id) \(r.winnerTeam.map { self.teamName($0, in: self.seats) } ?? "?") \(r.how)")
            }
        }
    }

    private func autoPress() {
        guard !writing, idle, staff == nil else { return }
        let p = panel
        switch p?.button {
        case .nextMatch:
            autoIdleLogged = false
            say("RR_TOURNEY_PLAY: NEXT MATCH")
            nextMatch()
        case .startMatch:
            autoIdleLogged = false
            // Decision 10: the last winner (or replay line) stays on the phones for its full time first.
            if let since = resultSentAt, now() - since < TourneyMatchClientCore.resultMs {
                if !autoWaitLogged {
                    autoWaitLogged = true
                    say("RR_TOURNEY_PLAY: START MATCH waits for the last result's \(TourneyMatchClientCore.resultMs / 1000) s on the phones")
                }
                return
            }
            autoWaitLogged = false
            say("RR_TOURNEY_PLAY: START MATCH")
            startMatch()
        case .startMatchWaiting:
            break
        case nil:
            if p == nil, !autoIdleLogged {
                autoIdleLogged = true
                say("RR_TOURNEY_PLAY: nothing to press (no match left, or the bracket isn't readable)")
            }
        }
    }

    // MARK: - Staff actions (phase 6)

    /// FORFEIT: `team` (0 = side A, 1 = side B; in 2v2 the whole team, never one player) of the called or live match (or
    /// of the match whose result was just written) forfeits; the other side wins. Play stops at once; FINISHED goes out
    /// once the write has landed. `expected` (ruling f): what the confirmation's question was asked about; nil for a lab press.
    public func forfeit(team: Int, expected: TourneyStaffTarget? = nil) {
        guard staff == nil else { say("staff: FORFEIT ignored (saving)"); return }
        _ = refresh()
        if stale("FORFEIT", expected) { return }
        guard let id = matchID ?? lastPlayedID, team == 0 || team == 1 else {
            say("staff: FORFEIT ignored (\(team == 0 || team == 1 ? "no match is called, live or just played" : "no team \(team)"))")
            return
        }
        let loser = teamName(team, in: staffSeats(id))
        let at = now()
        var job = Staff(action: .forfeit(team: team), matchID: id, kind: "FORFEIT", label: "FORFEIT \(loser) in \(id)", startedAt: at)
        if refusedUpFront(job, at: at) { return }
        job.atPress = currentMatch()
        (job.outcome, job.outcomeTeams) = stopForStaff(at: at, forfeitTeam: team, seatCount: staffSeats(id).count)
        // Phase 7 Task 8 (M5): a fighter (re)welcomed while it saves is told the forfeit's outcome-to-be, never a
        // COUNTDOWN frozen at the press nor a natural FINISHED the forfeit reverses (the same FINISHED follows on landing).
        if let o = job.outcome, matchID == id { job.atPress = matchEnvelope(.finished, msLeft: 0, outcome: o) }
        beginStaff(job, at: at)
    }

    /// RESTART MATCH: a live match (the countdown too) goes back to `called` and plays again from the beginning; one whose
    /// result was just written is corrected to PLAY AGAIN while its fed match hasn't started (staff win).
    public func restartMatch(expected: TourneyStaffTarget? = nil) {
        guard staff == nil else { say("staff: RESTART MATCH ignored (saving)"); return }
        _ = refresh()
        if stale("RESTART MATCH", expected) { return }
        guard let id = matchID ?? lastPlayedID else {
            say("staff: RESTART MATCH ignored (no match is live or just played)")
            return
        }
        let at = now()
        var job = Staff(action: .restart, matchID: id, kind: "RESTART MATCH", label: "RESTART MATCH \(id)", startedAt: at)
        if refusedUpFront(job, at: at) { return }
        job.atPress = currentMatch()
        stopForStaff(at: at, forfeitTeam: nil, seatCount: 0)
        beginStaff(job, at: at)
    }

    /// Final fix wave, M7: a FORFEIT or RESTART the rule refuses on the document as it is now is refused before anything
    /// stops (no generation bump, so a START or result in flight still lands as usual), logged as a refusal in the queue
    /// is. Only when the document is known to lag behind a landed write (an echo still pending) is the decision left to
    /// the queue, which waits for it, as before.
    private func refusedUpFront(_ job: Staff, at: Int64) -> Bool {
        guard let c = context() ?? shown() else { return false }
        if echoesPending(c.bracket, at: at, noLimit: ownIDs(job.matchID, c.bracket)) { return false }
        guard staffChange(job, c.bracket) == nil else { return false }
        say("staff: \(job.kind) \(job.matchID) refused (the rule refused it: an unknown match or team, one not called or live, "
            + "or a fed match already started); nothing stopped")
        return true
    }

    /// The staff job's own match and the match it feeds: their echoes are waited for with no limit (Task 6 ruling b).
    private func ownIDs(_ matchID: String, _ b: TourneyMatchBracket) -> Set<String> {
        Set([matchID] + [b.match(id: matchID)?.feedsMatch].compactMap { $0 })
    }

    /// CHANGE RESULT of a done match: `team` the winning side (0 = A, 1 = B; a team in both formats), nil = PLAY AGAIN.
    /// Stops nothing that runs: only a match whose fed match hasn't started can change; a called fed match is un-called
    /// through the document.
    public func correct(matchID id: String, team: Int?) {
        guard staff == nil else { say("staff: CHANGE RESULT ignored (saving)"); return }
        let names = (context() ?? shown())?.bracket.seats(matchID: id) ?? []
        let what = team.map { w in "\(teamName(w, in: names)) \(names.count > 2 ? "win" : "wins")" } ?? "PLAY AGAIN"
        let at = now()
        beginStaff(Staff(action: .correct(team: team), matchID: id, kind: "CHANGE RESULT",
                         label: "CHANGE RESULT \(id): \(what)", startedAt: at), at: at)
    }

    /// FORFEIT and RESTART stop the engine now: a live room is forfeited (play stops), no more ticks or bot moves, and an
    /// automatic result not written yet is discarded (the generation bump; one in flight is waited for and then
    /// overwritten). Returns a FORFEIT's outcome, with the heroes' state at the moment it was pressed.
    @discardableResult
    private func stopForStaff(at: Int64, forfeitTeam: Int?, seatCount: Int) -> (TourneyRoomResult?, [Int]) {
        let n = max(2, seatCount)
        var hp = Array(repeating: 1000, count: n)
        var damage = Array(repeating: 0, count: n)
        var teams = [1000, 1000]
        switch engine {
        case .live(let room):
            if let t = forfeitTeam { room.forfeit(team: t, nowMs: at) }
            _ = room.drainEvents()
            let view = room.view(slot: -1, nowMs: at)
            teams = view.teamPerMille
            if let r = room.result {
                hp = r.hpPerMille; damage = r.damageDealt
            } else {
                hp = Self.perMille(view)
            }
        case .ended(let room, let r, _):
            hp = r.hpPerMille; damage = r.damageDealt
            teams = room.view(slot: -1, nowMs: at).teamPerMille
        case .idle:
            if let l = live, let o = l.outcome { hp = o.hpPerMille; damage = o.damageDealt; teams = l.teamPerMille }
        case .countdown:
            break
        }
        generation += 1
        writing = false
        engine = .idle
        guard let t = forfeitTeam else { return (nil, teams) }
        return (TourneyRoomResult(winnerTeam: 1 - t, how: .forfeit, hpPerMille: hp, damageDealt: damage, endedAtMs: at), teams)
    }

    private func beginStaff(_ job: Staff, at: Int64) {
        staffNo += 1
        staff = job
        say("staff: \(job.label)")
        cancelLabPresses(job.matchID)
        updateSaving(at: at)
        driveStaff(at: at)
    }

    /// A staff action on `id` cancels its pending lab presses (Decision 2).
    private func cancelLabPresses(_ id: String) {
        labCancelled.insert(id)
        if autoForfeit, !autoForfeited.contains(id) {
            autoForfeited.insert(id)
            say("RR_TOURNEY_FORFEIT: cancelled for \(id) (a staff action)")
        }
        if restartAfterMs != nil, !restartSwitchDone, restartSwitchMatch == id {
            restartSwitchDone = true
            say("RR_TOURNEY_RESTART: cancelled (a staff action on \(id))")
        }
    }

    /// Each try (Decision 3; fix round 1): waits until no other write is out (one in flight always lands first, so it can
    /// never land over this one) and until the document shows every write that landed (`echoes`, at most `staffConfirmMs`
    /// each); then computes the change from the document as it is now and writes it. One try at a time: a slow answer is
    /// waited for, never raced by a second try. A failed or refused try is computed again for the next one; when the rule
    /// now refuses but the document already shows the last change, that change has landed.
    private func driveStaff(at: Int64) {
        if let job = staff, job.landed {
            confirmStaff(job)
            return
        }
        guard var job = staff, !job.trying, at >= job.nextTryAt, inFlight == 0 else { return }
        guard let c = context() ?? shown() else {
            refuseStaff(job, because: "no tournament is shown here")
            return
        }
        if echoesPending(c.bracket, at: at, noLimit: ownIDs(job.matchID, c.bracket)) { return }
        guard let change = staffChange(job, c.bracket) else {
            if let last = job.change, Self.shows(c.bracket, last) {
                say("staff: \(job.label): the document already shows it")
                staffLanded(job)
            } else {
                refuseStaff(job, because: "the rule refused it: an unknown match or team, one not called or live, or a fed match already started")
            }
            return
        }
        // CHANGE RESULT never touches the match this engine has started (a fed match whose START landed).
        if case .correct = job.action, !idle, let id = matchID, change.matches.contains(where: { $0.id == id }) {
            refuseStaff(job, because: "its fed match \(id) has started here")
            return
        }
        job.change = change
        job.tournamentID = c.tournamentID
        job.tries += 1
        job.trying = true
        staff = job
        let no = staffNo
        let gen = generation
        let epoch = flightEpoch
        let attempt = job.tries
        let label = job.label
        inFlight += 1
        writeOut(TourneyMatchWrite(tournamentID: job.tournamentID, result: change, what: "staff \(label)")) { [weak self] ok in
            guard let self else { return }
            if epoch == self.flightEpoch {
                self.inFlight -= 1
                if ok { self.wrote(change) }
            }
            guard gen == self.generation, no == self.staffNo, var job = self.staff, attempt == job.tries else {
                if gen != self.generation { self.say("staff: \(label): its write landed after CANCEL; ignored") }
                return
            }
            if ok {
                job.landed = true
                self.staff = job
                self.confirmStaff(job)
                return
            }
            let delay = Self.retryDelaysMs[min(attempt - 1, Self.retryDelaysMs.count - 1)]
            job.trying = false
            job.nextTryAt = self.now() + delay
            self.staff = job
            self.say("staff: \(label): the write failed or was refused (try \(attempt)); trying again in \(delay / 1000) s")
        }
    }

    /// Final fix wave, C1: the staff write landed; the job ends (the phones are told, the buttons and the automatic
    /// result go on) only once the document shows its change, with no time limit (as the job's own echo, Task 6 ruling
    /// b; CANCEL and NEW TOURNAMENT are the way out). With no tournament shown here any more there is nothing to protect.
    private func confirmStaff(_ job: Staff) {
        guard let change = job.change, let c = context() ?? shown() else {
            staffLanded(job)
            return
        }
        guard Self.shows(c.bracket, change) else { return }
        staffLanded(job)
    }

    /// A write landed: until the document shows it, a staff action waits (`echoesPending`).
    private func wrote(_ change: Tourney.Result) {
        let at = now()
        for m in change.matches { echoes[m.id] = (m, at) }
    }

    /// Whether a landed write is not in the document yet; one not shown after `staffConfirmMs` is given up (logged), and the
    /// try that follows is computed from the document as it is (a refusal is computed again on the next try). Task 6
    /// (ruling b): the matches in `noLimit` (the staff job's own and its fed match) are waited for however long.
    private func echoesPending(_ b: TourneyMatchBracket, at: Int64, noLimit: Set<String>) -> Bool {
        for (id, e) in echoes {
            if let m = b.match(id: id), Self.same(m, e.match) {
                echoes[id] = nil
            } else if !noLimit.contains(id), at - e.at >= Self.staffConfirmMs {
                echoes[id] = nil
                say("staff: the document still doesn't show \(id) as written after \(Self.staffConfirmMs / 1000) s; going on")
            }
        }
        return !echoes.isEmpty
    }

    /// The document shows every match of `change` as written.
    private static func shows(_ b: TourneyMatchBracket, _ change: Tourney.Result) -> Bool {
        change.matches.allSatisfy { w in b.match(id: w.id).map { same($0, w) } ?? false }
    }

    private static func same(_ a: Tourney.Match, _ b: Tourney.Match) -> Bool {
        a.status == b.status && a.winner == b.winner && a.how == b.how && a.teamA == b.teamA && a.teamB == b.teamB
    }

    /// The one document change: FORFEIT through `Match.forfeit`, or over a result already written through the correction
    /// rule with how `forfeit`; RESTART through `Match.restart`, or PLAY AGAIN over a written result; CHANGE RESULT
    /// through `Match.correct`.
    private func staffChange(_ job: Staff, _ b: TourneyMatchBracket) -> Tourney.Result? {
        switch job.action {
        case .forfeit(let team):
            b.forfeit(matchID: job.matchID, loserTeam: team) ?? b.correct(matchID: job.matchID, team: 1 - team, how: .forfeit)
        case .restart:
            b.restart(matchID: job.matchID) ?? b.correct(matchID: job.matchID, team: nil, how: .played)
        case .correct(let w):
            b.correct(matchID: job.matchID, team: w, how: .played)
        }
    }

    private func refuseStaff(_ job: Staff, because why: String) {
        say("staff: \(job.kind) \(job.matchID) refused (\(why))")
        staff = nil
        updateSaving(at: now())
        updateFeed()
    }

    /// The write landed: now the phones are told (a forfeit's FINISHED, a restart's CALLED).
    private func staffLanded(_ job: Staff) {
        staff = nil
        let at = now()
        let mine = matchID == job.matchID
        switch job.action {
        case .forfeit:
            guard let o = job.outcome else { break }
            live = TourneyMatchLive(msLeft: 0, hpPerMille: o.hpPerMille, countdown: false, outcome: o, teamPerMille: job.outcomeTeams)
            feedForfeit = true
            if mine {
                sendMatch(.finished, msLeft: 0, outcome: o)
            } else {
                lastPlayedID = job.matchID
            }
            let list = staffSeats(job.matchID)
            let winner = o.winnerTeam.map { teamName($0, in: list) } ?? "?"
            say("staff: \(job.label) landed: \(winner) \(list.count > 2 ? "win" : "wins") by forfeit")
        case .restart:
            let called = job.change?.matches.first { $0.id == job.matchID }?.status == .called
            live = nil
            feedHeroes = [:]
            feedHits = []; fxHits = []
            feedForfeit = false
            if called, mine {
                restarted = true
                calledSeenAt = at
                sendMatch(.called, msLeft: 0)
                say("staff: \(job.label) landed: called again, starts from the beginning")
            } else {
                if lastPlayedID == job.matchID { lastPlayedID = nil }
                say("staff: \(job.label) landed: played again (PLAY AGAIN)")
            }
        case .correct:
            if lastPlayedID == job.matchID {
                lastPlayedID = nil
                live = nil
                feedForfeit = false
            }
            say("staff: \(job.label) landed")
        }
        updateSaving(at: at)
        updateFeed()
    }

    private func updateSaving(at: Int64) {
        let next: TourneySavingState? = staff.map { at - $0.startedAt >= Self.stillSavingMs ? .stillSaving : .saving }
        if next != saving { saving = next }
    }

    /// `RR_TOURNEY_FORFEIT=auto` and `RR_TOURNEY_RESTART` (lab only; FORFEIT is never automatic otherwise).
    private func labPresses(at: Int64) {
        if autoForfeit, idle, !writing, let id = matchID, !labCancelled.contains(id), !autoForfeited.contains(id),
           let c = context(),
           let out = seatStates(c).first(where: { !$0.ready && ($0.noShowMsLeft ?? 1) <= 0 }),
           let seat = seats.first(where: { $0.playerId == out.playerId }) {
            autoForfeited.insert(id)
            say("RR_TOURNEY_FORFEIT: FORFEIT \(teamName(seat.team, in: seats)) (\(seat.name)'s no-show clock ran out in \(id))")
            forfeit(team: seat.team)
            return
        }
        if let after = restartAfterMs, !restartSwitchDone, case .live = engine, let id = matchID, id == restartSwitchMatch,
           !labCancelled.contains(id), let since = liveSince, at - since >= after {
            restartSwitchDone = true
            say("RR_TOURNEY_RESTART: RESTART MATCH (\(after / 1000) s into \(id))")
            restartMatch()
        }
    }

    // MARK: - The match being served

    /// Follows the document's called or live match; a different one (or none) drops the old match's seats (and stops the
    /// room, logged). Returns the running tournament.
    private func refresh() -> Context? {
        // Our own result write is in flight: the document may already show it (the observer can deliver before the
        // write's completion), the final's even as a tournament that no longer runs here. Its callback finishes the
        // match; until then nothing is reset here.
        if case .ended = engine, writing { return context() }
        // Phase 6: a staff action is saving. The match and its seats stay as they were until its write lands, so its
        // FINISHED or CALLED reaches the phones that were (or just came) in it.
        if staff != nil { return context() }
        guard let c = context() else {
            if matchID != nil || !idle {
                let wasIdle = idle
                if !wasIdle { stopEngine(because: "the tournament is not running here any more") }
                // The final's `played` write landed and the tournament is over here: its "{name} wins" stays on the booth
                // (`feed`) until `stop()` (Task 4 ruling 1). A match stopped mid-play keeps nothing.
                resetMatch(to: nil, keepResult: wasIdle)
            }
            dropSpectators(because: "no tournament runs here")
            return nil
        }
        let active = c.bracket.activeMatch()
        var called = false
        if active?.matchId != matchID {
            if !idle { stopEngine(because: "\(matchID ?? "?") is no longer called or live in the document") }
            resetMatch(to: active?.matchId, keepResult: true)
            called = active != nil
        }
        // The no-show clock starts when the engine first sees the match called (NEXT MATCH, or a relaunch's reset).
        if let a = active, !a.live, calledSeenAt == nil { calledSeenAt = now() }
        if let id = matchID, seats.isEmpty { seats = c.bracket.seats(matchID: id) ?? [] }
        if called { callSpectators(c) }
        return c
    }

    /// A new match is active: a spectator seated in it leaves the list (its fighter Hello seats it; it never counts
    /// against the cap), the rest are sent its `TourneyMatch` (Review Focus 1, 5).
    private func callSpectators(_ c: Context) {
        guard !spectators.isEmpty else { return }
        for (peer, player) in spectators where !c.bracket.canWatch(playerID: player) {
            spectators[peer] = nil
            say("\(name(player)) stops watching: \(matchID ?? "?") is theirs")
        }
        guard !spectators.isEmpty else { return }
        let e = currentMatch()
        for peer in spectators.keys { send(e, peer, false) }
    }

    private func stopEngine(because why: String) {
        generation += 1
        engine = .idle
        writing = false
        say("match engine stopped: \(why)")
    }

    private func clearLastResult() {
        lastPlayedID = nil
        feedForfeit = false
        if live != nil, matchID == nil { live = nil }
    }

    /// `keepResult`: the document just moved on from a match that ended with a winner (its `played` write landed): the
    /// "{name} wins" line is kept until NEXT MATCH.
    private func resetMatch(to id: String?, keepResult: Bool = false) {
        let kept = keepResult && id == nil && live?.outcome?.winnerTeam != nil ? matchID : nil
        matchID = id
        seats = []
        peerOfPlayer = [:]
        playerOfPeer = [:]
        recentCasts = [:]
        aims = [:]
        aimLogged = []
        if !ready.isEmpty { ready = [] }
        lastPlayedID = kept
        calledSeenAt = nil
        liveSince = nil
        if restarted { restarted = false }
        if kept == nil {
            if live != nil { live = nil }
            feedHeroes = [:]
            feedHits = []; fxHits = []
            feedForfeit = false
        }
    }

    // MARK: - Writes

    private func write(_ result: Tourney.Result, tid: String, what: String, then: @escaping (Bool) -> Void) {
        writing = true
        inFlight += 1
        let gen = generation
        let epoch = flightEpoch
        writeOut(TourneyMatchWrite(tournamentID: tid, result: result, what: what)) { [weak self] ok in
            guard let self else { return }
            if epoch == self.flightEpoch {
                self.inFlight -= 1
                if ok { self.wrote(result) }
            }
            guard gen == self.generation else {
                self.say("\(what) landed after the match stopped; ignored")
                return
            }
            self.writing = false
            then(ok)
            self.updateFeed()
        }
    }

    // MARK: - Sending

    private func welcome(_ peer: String, role: RRTourneyRole, slot: Int, matchID: String, team: Int = 0) {
        // Its rr_ctrl is open now (the Hello came on it), whatever the hub's last snapshot says.
        if role != .none { welcomedAt[peer] = now() }
        var e = RREnvelope()
        e.tourneyWelcome.role = role
        e.tourneyWelcome.slot = UInt32(slot)
        e.tourneyWelcome.matchID = matchID
        e.tourneyWelcome.team = UInt32(clamping: max(0, team))
        send(e, peer, false)
    }

    private func reply(_ castID: UInt64, _ status: RRTourneyCastStatus, to peer: String) {
        var e = RREnvelope()
        e.tourneyCastResult.castID = castID
        e.tourneyCastResult.status = status
        send(e, peer, false)
    }

    /// The person fighters' current peers.
    private var fighterPeers: [String] { seats.filter { !$0.bot }.compactMap { peerOfPlayer[$0.playerId] } }

    /// Everyone the match's `TourneyMatch` and `TourneyHit` go to: the fighters, then the spectators (never both).
    private var matchPeers: [String] { fighterPeers + spectators.keys.sorted() }

    /// The match's phase as a (re)welcomed fighter should see it now.
    private func currentMatch() -> RREnvelope {
        // Final fix wave, M5: a FORFEIT or RESTART saving: a FORFEIT's outcome-to-be (phase 7 Task 8), a RESTART's phase
        // at the press (its own FINISHED or CALLED follows once the write lands), never CALLED for a match that was live.
        if let e = staff?.atPress { return e }
        switch engine {
        case .idle:
            // A result with a winner still shown for this match (its write landed, or a staff FORFEIT's did).
            if let o = live?.outcome, o.winnerTeam != nil { return matchEnvelope(.finished, msLeft: 0, outcome: o) }
            return matchEnvelope(.called, msLeft: 0, outcome: nil)
        case .countdown(let ends, _): return matchEnvelope(.countdown, msLeft: max(0, ends - now()), outcome: nil)
        case .live(let room): return matchEnvelope(.live, msLeft: room.view(slot: 0, nowMs: now()).remainingMs, outcome: nil)
        case .ended(_, let r, _): return matchEnvelope(r.winnerTeam == nil ? .replay : .finished, msLeft: 0, outcome: r)
        }
    }

    private func sendMatch(_ phase: RRTourneyPhase, msLeft: Int64, outcome: TourneyRoomResult? = nil) {
        if phase == .finished || phase == .replay { resultSentAt = now() }
        let e = matchEnvelope(phase, msLeft: msLeft, outcome: outcome)
        for peer in matchPeers { send(e, peer, false) }
    }

    private func matchEnvelope(_ phase: RRTourneyPhase, msLeft: Int64, outcome: TourneyRoomResult?) -> RREnvelope {
        var e = RREnvelope()
        e.tourneyMatch.matchID = matchID ?? ""
        e.tourneyMatch.phase = phase
        if let id = matchID, let seed = context()?.bracket.stageSeed(matchID: id) { e.tourneyMatch.stageID = stageID(seed) }
        e.tourneyMatch.seats = seats.map { s in
            var seat = RRTourneySeat()
            seat.slot = UInt32(s.slot)
            seat.playerID = Self.bytes(hex: s.playerId) ?? Data(s.playerId.utf8)
            seat.heroClass = s.heroClass
            seat.ready = s.bot || ready.contains(s.playerId)
            seat.bot = s.bot
            seat.team = UInt32(clamping: wireTeam(s.slot))
            return seat
        }
        e.tourneyMatch.msLeft = UInt32(clamping: max(0, msLeft))
        if let o = outcome {
            // 1v1 fills winner_slot (the winner's slot is its team), 2v2 winner_team; each leaves the other at 0.
            if twoVTwo {
                e.tourneyMatch.outcome.winnerTeam = Int32(o.winnerTeam ?? -1)
            } else {
                e.tourneyMatch.outcome.winnerSlot = Int32(o.winnerTeam ?? -1)
            }
            e.tourneyMatch.outcome.end = Self.wire(o.how)
            e.tourneyMatch.outcome.hpPerMille = o.hpPerMille.map { UInt32(clamping: max(0, $0)) }
            e.tourneyMatch.outcome.damageDealt = o.damageDealt.map { UInt32(clamping: max(0, $0)) }
        }
        return e
    }

    /// Every room event as a TourneyHit to the fighters and the spectators (`rr_ctrl`), and into the booth feed. A poison
    /// tick names an opponent of the poisoned hero as its caster (the other slot in 1v1, the first of the other team in 2v2:
    /// the room's event doesn't say which opponent applied it, and the shared poison line names only the target) and
    /// carries the knockout that follows it. Phase 7: a guarded hit carries `aimed_slot`; a partner card goes out as a
    /// `TourneyAssist` (same peers) and into the feed as an assist line.
    private func forward(_ events: [TourneyRoomEvent]) {
        guard !events.isEmpty else { return }
        let peers = matchPeers
        for (i, event) in events.enumerated() {
            var hit = RRTourneyHit()
            var selfCast = false
            switch event {
            case .selfCast(let slot, let card):
                selfCast = true
                hit.casterSlot = UInt32(slot); hit.targetSlot = UInt32(slot); hit.cardID = UInt32(clamping: card)
            case let .hit(caster, target, aimed, card, damage, weakness, blocked, reflected, knockedOut):
                hit.casterSlot = UInt32(caster); hit.targetSlot = UInt32(target); hit.cardID = UInt32(clamping: card)
                if let aimed, aimed != target { hit.aimedSlot = UInt32(clamping: max(0, aimed)) }
                hit.damage = UInt32(clamping: max(0, damage)); hit.weakness = weakness; hit.blocked = blocked
                hit.reflected = reflected > 0; hit.knockedOut = knockedOut
            case .poison(let slot, let damage):
                hit.poison = true
                hit.targetSlot = UInt32(slot)
                let side = seats.first { $0.slot == slot }?.team
                hit.casterSlot = UInt32(seats.first { $0.team != side }?.slot ?? slot)
                hit.damage = UInt32(clamping: max(0, damage))
                if i + 1 < events.count, case .knockedOut(let ko, _) = events[i + 1], ko == slot { hit.knockedOut = true }
            case .knockedOut(let slot, _):
                say("slot \(slot) knocked out")
                continue
            case .finished:
                continue
            case .assist(let a):
                var body = RRTourneyAssist()
                body.casterSlot = UInt32(clamping: max(0, a.caster)); body.targetSlot = UInt32(clamping: max(0, a.target))
                body.cardID = UInt32(clamping: max(0, a.card)); body.healed = UInt32(clamping: max(0, a.healed))
                body.power = UInt32(clamping: max(0, a.power))
                body.revived = a.revived; body.shielded = a.shielded; body.guarded = a.guarded
                var e = RREnvelope()
                e.tourneyAssist = body
                for peer in peers { send(e, peer, false) }
                hitSeq += 1
                feedHits.insert(TourneyWatchHit(seq: hitSeq, assist: a), at: 0)
                appendFx(feedHits[0])
                if feedHits.count > TourneyWatchFeed.maxHits { feedHits.removeLast(feedHits.count - TourneyWatchFeed.maxHits) }
                continue
            }
            var e = RREnvelope()
            e.tourneyHit = hit
            for peer in peers { send(e, peer, false) }
            hitSeq += 1
            feedHits.insert(TourneyWatchHit(seq: hitSeq, caster: Int(hit.casterSlot), target: Int(hit.targetSlot), card: Int(hit.cardID),
                                            damage: Int(hit.damage), weakness: hit.weakness, blocked: hit.blocked,
                                            reflected: hit.reflected, knockedOut: hit.knockedOut, poison: hit.poison,
                                            selfCast: selfCast, aimed: hit.hasAimedSlot ? Int(hit.aimedSlot) : nil), at: 0)
            appendFx(feedHits[0])
            if feedHits.count > TourneyWatchFeed.maxHits { feedHits.removeLast(feedHits.count - TourneyWatchFeed.maxHits) }
        }
    }

    private func appendFx(_ h: TourneyWatchHit) {
        fxHits.append(h)
        if fxHits.count > Self.fxHitCap { fxHits.removeFirst(fxHits.count - Self.fxHitCap) }
    }

    /// Each fighter's own TourneyState (`rr_live`): its hand and power, every hero, the aims of the last second. Every
    /// second call the spectators get the slot −1 view (no hand, no power) with the same aims (Decision 4: 5 Hz).
    private func sendStates(_ room: TourneyMatchRules, at: Int64) {
        let id = matchID ?? ""
        let aimLines = aims.values.filter { at - $0.atMs < 1_000 && $0.line.cardID != 0 }.map(\.line).sorted { $0.slot < $1.slot }
        for seat in seats where !seat.bot {
            guard let peer = peerOfPlayer[seat.playerId] else { continue }
            let view = room.view(slot: seat.slot, nowMs: at)
            var e = RREnvelope()
            e.tourneyState.matchID = id
            e.tourneyState.msLeft = UInt32(clamping: max(0, view.remainingMs))
            e.tourneyState.heroes = Self.heroStates(view)
            if seat.slot < view.heroes.count {
                e.tourneyState.hand = view.heroes[seat.slot].hand.map { UInt32(clamping: $0) }
                e.tourneyState.blockedCards = view.heroes[seat.slot].blockedCards.map { UInt32(clamping: $0) }
                e.tourneyState.powerMilli = UInt32(clamping: max(0, view.heroes[seat.slot].powerMilli))
            }
            e.tourneyState.aims = aimLines
            send(e, peer, true)
        }
        let view = room.view(slot: -1, nowMs: at)
        live = TourneyMatchLive(msLeft: view.remainingMs, hpPerMille: Self.perMille(view), countdown: false, outcome: nil,
                                teamPerMille: view.teamPerMille)
        feedHeroes = Self.watchHeroes(view)
        stateSends += 1
        // The first State after play begins, then every second one.
        guard stateSends % 2 == 1, !spectators.isEmpty else { return }
        var e = RREnvelope()
        e.tourneyState.matchID = id
        e.tourneyState.msLeft = UInt32(clamping: max(0, view.remainingMs))
        e.tourneyState.heroes = Self.heroStates(view) // the slot −1 view: no hand, no power is set
        e.tourneyState.aims = aimLines
        for peer in spectators.keys.sorted() { send(e, peer, true) }
    }

    private static func heroStates(_ view: TourneyRoomSnapshot) -> [RRTourneyHeroState] {
        view.heroes.enumerated().map { i, h in
            var s = RRTourneyHeroState()
            s.slot = UInt32(i); s.hp = UInt32(clamping: max(0, h.hp)); s.maxHp = UInt32(clamping: max(0, h.maxHp))
            s.weakness = h.weakness; s.glowing = h.glowing; s.knockedOut = h.knockedOut; s.shielded = h.shielded
            s.reflecting = h.reflecting; s.poisoned = h.poisoned; s.marked = h.marked; s.guarded = h.guarded; s.effects = h.effects
            return s
        }
    }

    // MARK: - The booth feed

    private func updateFeed() {
        // A FORFEIT or RESTART saving: the booth keeps what it showed until the write lands. A CHANGE RESULT stops nothing
        // that runs (final fix wave, M6), so the live match's feed goes on.
        guard staff?.stopsEngine != true else { return }
        let next = makeFeed()
        if next != feed { feed = next }
    }

    /// Follows the engine: CALLED while the active match waits for START MATCH (or REPLAY / the winner while its result
    /// is still shown), then the countdown, live, and the end; nil once neither `matchID` nor `lastPlayedID` is set.
    private func makeFeed() -> TourneyWatchFeed? {
        guard let id = matchID ?? lastPlayedID else { return nil }
        let phase: TourneyWatchPhase
        var ms: Int64 = 0
        switch engine {
        case .countdown: phase = .countdown; ms = live?.msLeft ?? 0
        case .live: phase = .live; ms = live?.msLeft ?? 0
        case .ended(_, let r, _): phase = Self.watchPhase(r)
        case .idle:
            if let o = live?.outcome { phase = Self.watchPhase(o) }
            else if matchID != nil { phase = .called }
            else { return nil }
        }
        var forfeit = false
        if case .finished = phase { forfeit = feedForfeit }
        return TourneyWatchFeed(matchID: id, phase: phase, msLeft: max(0, ms), heroes: feedHeroes, hits: feedHits, forfeit: forfeit)
    }

    private static func watchPhase(_ r: TourneyRoomResult) -> TourneyWatchPhase {
        r.winnerTeam.map { .finished(winnerTeam: $0) } ?? .replay
    }

    /// Every hero of the slot −1 view, keyed by slot, never with a hand or power.
    private static func watchHeroes(_ view: TourneyRoomSnapshot) -> [Int: TourneyHeroSnapshot] {
        var out: [Int: TourneyHeroSnapshot] = [:]
        for (i, h) in view.heroes.enumerated() {
            var h = h
            h.hand = []
            h.powerMilli = 0
            out[i] = h
        }
        return out
    }

    // MARK: - Helpers

    private func name(_ player: String) -> String { seats.first { $0.playerId == player }?.name ?? player }

    /// The match being served has four seats (2v2).
    private var twoVTwo: Bool { seats.count == 4 }

    /// The team a seat's message carries: its side in 2v2; 0 (the default) in 1v1, which sends no team.
    private func wireTeam(_ slot: Int) -> Int { twoVTwo ? (seats.first { $0.slot == slot }?.team ?? 0) : 0 }

    /// The seats a staff action on `id` names: the served match's, else the document's.
    private func staffSeats(_ id: String) -> [TourneyMatchSeat] {
        seats.isEmpty || matchID != id ? ((context() ?? shown())?.bracket.seats(matchID: id) ?? seats) : seats
    }

    /// A side's name for the log: its heroes in slot order, "Vex & Mara" in 2v2, the hero in 1v1 ("team n" if unknown).
    private func teamName(_ team: Int, in list: [TourneyMatchSeat]) -> String {
        let names = list.filter { $0.team == team }.sorted { $0.slot < $1.slot }.map(\.name)
        return names.isEmpty ? "team \(team)" : names.joined(separator: " & ")
    }

    private func say(_ text: String) { log("tourney match: \(text)") }

    private static func perMille(_ v: TourneyRoomSnapshot) -> [Int] { v.heroes.map { $0.maxHp > 0 ? $0.hp * 1000 / $0.maxHp : 0 } }

    /// Lowercase hex, as player ids are written everywhere else.
    public static func hex(_ data: Data) -> String { data.map { String(format: "%02x", $0) }.joined() }

    /// From hex ("0a1b…"); nil if malformed (a bot's id "bot-ABCD-1" goes on the wire as its UTF-8 bytes).
    public static func bytes(hex: String) -> Data? {
        guard hex.count % 2 == 0, !hex.isEmpty else { return nil }
        var out = Data()
        var i = hex.startIndex
        while i < hex.endIndex {
            let j = hex.index(i, offsetBy: 2)
            guard let b = UInt8(hex[i..<j], radix: 16) else { return nil }
            out.append(b)
            i = j
        }
        return out
    }

    private static func wire(_ s: TourneyCastStatus) -> RRTourneyCastStatus {
        switch s {
        case .ok: .tourneyCastOk
        case .noPower: .tourneyCastNoPower
        case .invalid: .tourneyCastInvalid
        case .noTarget: .tourneyCastNoTarget
        case .knockedDown: .tourneyCastKnockedDown
        }
    }

    private static func wire(_ e: TourneyMatchEnd) -> RRTourneyEnd {
        switch e {
        case .knockout: .knockout
        case .timeHp: .timeHp
        case .timeDamage: .timeDamage
        case .replay: .replay
        case .forfeit: .forfeit
        }
    }
}
