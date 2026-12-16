import Foundation

// The host's relaunch rule for an open registration or a running tournament (`TournamentHost` in RRNet applies it). Pure, so it is tested
// (`TourneyResumeTests`).

/// What the RESUME card says (shared `Ladder.resumeCard`, phase 6 Decision 6): `title` "A TOURNAMENT IS RUNNING", `line`
/// "1V1 · 8 players · round 2 of 3", `next` "Next: Vex against Mara" or "Vex against Mara was playing and will start
/// again." (nil when no match can be named).
public struct TourneyResumeCard: Equatable, Sendable, Codable {
    public var title: String
    public var line: String
    public var next: String?
    public init(title: String, line: String, next: String?) { self.title = title; self.line = line; self.next = next }
}

extension Tourney {
    /// What a relaunched host does with the registration it saved (`tourneyOpenID`), from `resume(…)`.
    public enum ResumeDecision: Equatable {
        /// No registration was open when the host last ran.
        case nothingSaved
        /// The tournament documents haven't loaded yet: ask again on the next change.
        case wait
        /// Re-adopt it with no button: write this full document (the one read back, with this launch's `hostPeerKey`,
        /// `hostName` and `updatedAt`; `createdAt`, `seed`, `status` and every other field kept).
        case adopt(TournamentDoc)
        /// A started tournament (phase 6, plan Decision 6): show the RESUME card (`ResumeOffer`) in PVP TOURNAMENT mode,
        /// with the Raid seats paused. Nothing is written and the match engine stays parked (a phone's hello gets `role:
        /// NONE`) until RESUME, which writes today's adoption (`adoptRunningWrites`: `Tourney.hostDocument`, then a live
        /// match back to `called`); CANCEL TOURNAMENT on the card cancels it. Phases 3–5 re-adopted it with no button.
        case offerResume(String)
        /// Clear `tourneyOpenID` and start in RAID.
        case forget(ForgetReason)
        /// Keep `tourneyOpenID` and stay in RAID this launch (the next launch tries again); no OPEN this launch.
        case hold(HoldReason)
        /// Write `cancelled` for it, then clear `tourneyOpenID` (`LaunchGate.cancelSaved`, as a timed-out wait): it can't be
        /// served by this build, and every phone on this build would read "Needs update" (fix5 N2).
        case cancel(CancelReason)
    }

    /// Why the saved registration is cancelled at launch rather than re-adopted.
    public enum CancelReason: Equatable, Sendable {
        /// It was opened by another build: its `rules` (balance version) or `protocol` differ from this build's.
        case otherVersion
        /// The 20 s wait timed out (or a retry found it still unread) for a registration (phase 2's rule, `afterWait`).
        case timedOut
    }

    /// Why the saved registration is held (`resume` returns only `raidTableInUse`; the gate also holds for the others).
    public enum HoldReason: Equatable, Sendable {
        /// A Raid room has started or a seat is taken (`RR_HOST_BOTS`): tournament mode needs the Raid table idle, the
        /// same rule as `RR_TOURNEY` and the mode switch. Not a dead end: once the table is idle the host resolves again
        /// (`LaunchGate.retryWhenRaidTableIdle`).
        case raidTableInUse
        /// The timed-out wait's cancel could not be written. Held until the host is relaunched.
        case cancelFailed
        /// The wait timed out with Ditto not running, so no cancel could be written. Held until the host is relaunched.
        case noSync
        /// Final review #2: a tournament this host last knew `running` could not be read after the wait (Ditto or its
        /// observer was slow). Held, never cancelled: decided again every 5 s (`afterWait`) until it is read (re-adopted)
        /// or the documents load without it (forgotten). Never handed over (`handOverDue` counts only failed cancels).
        case runningUnread
    }

    public enum ForgetReason: Equatable {
        /// Not in this device's documents: older than this launch's 24 h cutoff (the subscriptions and observers leave it
        /// out) or never written.
        case notFound
        /// Cancelled or over: nothing to resume (a running one is `offerResume`, phase 6).
        case closed(Status)
        /// Created more than 24 h ago (phones no longer offer it).
        case tooOld
    }

    /// A full registration document for `id` (OPEN's, or a relaunch's rewrite) has landed. It carries `status:
    /// registration`, so when the operator cancelled meanwhile (`openID` is no longer `id`) or a cancel is still being
    /// written (`cancelWriting`; it may have landed first), `cancelled` must be written again.
    ///
    /// Final review M3: `endedHere` holds the ids this host forgot while they were `done` (NEW TOURNAMENT); a write that
    /// `leavesDone` (it names a champion: a changed final) landing for one of them is not followed by `cancelled`, so a
    /// finished tournament keeps reading done. A PLAY AGAIN that lands late (it reopens the document) still is.
    public static func cancelAgain(afterFullWriteOf id: String, openID: String?, cancelWriting: Bool,
                                   endedHere: Set<String> = [], leavesDone: Bool = false) -> Bool {
        if leavesDone, endedHere.contains(id) { return false }
        return openID != id || cancelWriting
    }

    /// The relaunch rule. `loaded`: the host's local tournament documents have been delivered at least once (its own
    /// write is in its store, so once loaded, a missing document is really gone). `found`: the document whose
    /// `tournamentId` is `savedID`, as read back. `raidTableInUse`: a Raid room has started or a seat is taken.
    /// `rulesVersion` / `protocolVersion`: this build's (`Balance.version`, `StreamHub.protocolVersion`); a registration
    /// opened by another build is cancelled (it needs no idle Raid table), never re-adopted with its old versions.
    public static func resume(savedID: String?, loaded: Bool, found: TournamentDoc?, raidTableInUse: Bool,
                              hostPeerKey: String, hostName: String, nowMs: Int64,
                              rulesVersion: Int, protocolVersion: Int) -> ResumeDecision {
        guard let savedID, !savedID.isEmpty else { return .nothingSaved }
        guard loaded else { return .wait }
        guard var doc = found, doc.tournamentId == savedID else { return .forget(.notFound) }
        guard doc.status == .registration || doc.status == .running else { return .forget(.closed(doc.status)) }
        // Same order for a registration and a running tournament: too old first, then another build, then the Raid table.
        guard doc.createdAtMs >= Queries.since(nowMs: nowMs) else { return .forget(.tooOld) }
        guard doc.rules == rulesVersion, doc.protocol == protocolVersion else { return .cancel(.otherVersion) }
        guard !raidTableInUse else { return .hold(.raidTableInUse) }
        if doc.status == .running { return .offerResume(savedID) }
        doc.hostPeerKey = hostPeerKey
        doc.hostName = hostName
        doc.updatedAtMs = nowMs
        return .adopt(doc)
    }

    /// What re-adopting the running tournament `tournamentID` writes, in order (phase 4, plan Decision 6): `host`, the
    /// `hostDocument` rewrite (who serves it), then `reset`, the shared `Match.relaunch` change (`relaunch` of
    /// `TourneyHostRules`: every `live` match back to `called`, played again from the start) as a `resultDocument`; nil
    /// when nothing was live. Neither carries the tournament's `status`.
    public static func adoptRunningWrites(tournamentID: String, hostPeerKey: String, hostName: String, reset: Result?,
                                          atMs: Int64) -> (host: [String: Any?], reset: [String: Any?]?) {
        (hostDocument(tournamentID: tournamentID, hostPeerKey: hostPeerKey, hostName: hostName, atMs: atMs),
         reset.map { resultDocument(tournamentID: tournamentID, result: $0, atMs: atMs) })
    }

    /// The RESUME card's state for a running tournament found at relaunch (phase 6, plan Decision 6). Pure, so the host's
    /// order is tested (`TourneyResumeTests`): nothing is written until RESUME (`press`); the match engine stays parked
    /// until RESUME's host document has landed (`written` → `.serve`); a failed write is tried again after 1 s, 2 s, 4 s,
    /// then every 5 s (`retryDelayMs`, the staff writes' policy `TourneyMatchCore.retryDelaysMs`). CANCEL TOURNAMENT on the
    /// card wins: RESUME waits while a cancel is being written, a RESUME in flight is dropped (`cancelPressed`; the card
    /// offers RESUME again if the cancel fails) and a landed cancel closes the card (`closed`).
    public struct ResumeOffer: Equatable, Sendable {
        public enum Phase: Equatable, Sendable {
            /// The card shows RESUME.
            case offered
            /// RESUME was pressed: its host document is being written (the card says `resuming`).
            case resuming
            /// The host document landed: the engine serves the tournament; no card.
            case served
            /// The tournament was cancelled from the card (or forgotten): no card, nothing served.
            case closed
        }

        /// What the host does after a RESUME write answered.
        public enum Next: Equatable, Sendable {
            /// It landed: unpark the engine, then write the live match's reset.
            case serve
            /// It failed: write it again after this long.
            case retry(afterMs: Int64)
            /// Not this RESUME any more (cancelled, already served, or an older press): ignore the answer.
            case drop
        }

        public let tournamentID: String
        public private(set) var phase: Phase = .offered
        /// Failed host-document writes of the current RESUME.
        public private(set) var failures = 0
        /// Bumped by every press and every cancel, so an answer for an older RESUME is dropped.
        private var generation = 0

        public init(tournamentID: String) { self.tournamentID = tournamentID }

        /// The engine serves nothing for this tournament (phones get `role: NONE`).
        public var parked: Bool { phase != .served }
        /// The RESUME card is on screen (with RESUME, or `resuming` while it writes).
        public var showsCard: Bool { phase == .offered || phase == .resuming }

        /// RESUME: the generation its writes belong to; nil when it is refused (already resuming, served or closed, or a
        /// CANCEL is being written).
        public mutating func press(cancelWriting: Bool) -> Int? {
            guard phase == .offered, !cancelWriting else { return nil }
            generation += 1
            failures = 0
            phase = .resuming
            return generation
        }

        /// RESUME's host document write (`generation` from `press`) answered.
        public mutating func written(ok: Bool, generation g: Int) -> Next {
            guard phase == .resuming, g == generation else { return .drop }
            if ok {
                phase = .served
                return .serve
            }
            failures += 1
            return .retry(afterMs: Self.retryDelayMs(failures: failures))
        }

        /// CANCEL TOURNAMENT was pressed on the card: a RESUME in flight is dropped (the card is back to RESUME until the
        /// cancel lands). Nothing changes once served (the running tournament's CANCEL) or closed.
        public mutating func cancelPressed() {
            guard phase == .resuming else { return }
            generation += 1
            phase = .offered
        }

        /// The cancel landed, or the tournament was forgotten: no card.
        public mutating func closed() {
            generation += 1
            phase = .closed
        }

        /// The wait before the next try after `failures` failed writes (≥ 1): 1 s, 2 s, 4 s, then every 5 s.
        public static func retryDelayMs(failures: Int) -> Int64 {
            let delays = TourneyMatchCore.retryDelaysMs
            return delays[min(max(failures, 1), delays.count) - 1]
        }
    }

    /// Final review #2. What the host does when the relaunch's 20 s wait timed out, and again before every background
    /// retry of a held cancel: decide on a fresh read instead of cancelling blind.
    /// - The saved document is readable and no longer a registration: the relaunch rule (`resume`, with the document
    ///   itself as proof it loaded): a running one shows the RESUME card (`offerResume`), a finished or cancelled one forgotten,
    ///   and the usual too-old / other-build / Raid-table cases.
    /// - Not readable, but this host last knew it `running` (`lastKnownRunning`, saved with `tourneyOpenID`): held
    ///   (`.hold(.runningUnread)`), or forgotten once the documents have `loaded` without it. Never cancelled; once read, the
    ///   card.
    /// - Otherwise (a registration, read or not): cancelled (`.cancel(.timedOut)`), as in phase 2.
    /// Never returns `.adopt` or `.wait`.
    public static func afterWait(savedID: String?, loaded: Bool, found: TournamentDoc?, lastKnownRunning: Bool,
                                 raidTableInUse: Bool, hostPeerKey: String, hostName: String, nowMs: Int64,
                                 rulesVersion: Int, protocolVersion: Int) -> ResumeDecision {
        guard let savedID, !savedID.isEmpty else { return .nothingSaved }
        let doc = found?.tournamentId == savedID ? found : nil
        if let doc, doc.status != .registration {
            return resume(savedID: savedID, loaded: true, found: doc, raidTableInUse: raidTableInUse, hostPeerKey: hostPeerKey,
                          hostName: hostName, nowMs: nowMs, rulesVersion: rulesVersion, protocolVersion: protocolVersion)
        }
        if doc == nil, lastKnownRunning { return loaded ? .forget(.notFound) : .hold(.runningUnread) }
        return .cancel(.timedOut)
    }

    /// No second registration while the saved one is unresolved. From launch until the resume decision is final
    /// (`resolvingSaved`), OPEN REGISTRATION is refused and the mode can't change. A wait that times out cancels the
    /// saved registration (status document) before anything else may open, so no registration is ever left open with
    /// nobody serving it; if that cancel can't be written, the saved id is kept and OPEN stays refused until a retry
    /// (`cancelSaved` again from the hold, every 5 s in `TournamentHost`, fix6 P5) writes it.
    public struct LaunchGate: Equatable {
        public enum Phase: Equatable {
            /// Waiting for the resume decision.
            case resolving
            /// The wait timed out: the cancel of the saved registration is being written.
            case cancellingSaved(String)
            /// Unresolved for now; the id stays saved. A Raid-table hold is resolved again once the table is idle; a failed
            /// or unsynced cancel is tried again (`cancelSaved` accepts a held gate, fix6 P5).
            case held(HoldReason)
            /// Nothing saved, adopted, forgotten or cancelled.
            case done
        }

        public enum OpenCheck: Equatable { case allowed, waitingForSaved, alreadyOpen }

        public private(set) var phase: Phase
        private let savedID: String?
        /// How many times the saved registration's cancel has failed (a failed write, or Ditto not running; fix6b).
        public private(set) var cancelFailures = 0
        /// After this many failed cancels the saved registration is handed to the operator (`handOver`).
        public static let cancelTriesBeforeHandOver = 3

        public init(savedID: String?) {
            let id = savedID.flatMap { $0.isEmpty ? nil : $0 }
            self.savedID = id
            phase = id == nil ? .done : .resolving
        }

        public var resolvingSaved: Bool { phase != .done }

        /// May OPEN REGISTRATION write a new tournament? `openID`: the registration open now, if any.
        public func open(openID: String?) -> OpenCheck {
            if openID != nil { return .alreadyOpen }
            return resolvingSaved ? .waitingForSaved : .allowed
        }

        /// May the saved registration be re-adopted? Never over another open one.
        public func mayAdopt(openID: String?) -> Bool { openID == nil || openID == savedID }

        /// Adopted, forgotten or nothing saved.
        public mutating func decided() { phase = .done }

        /// Held (see `HoldReason`).
        public mutating func hold(_ reason: HoldReason) { phase = .held(reason) }

        /// The Raid table is idle (no room started, nobody seated): a Raid-table hold goes back to `resolving`, so the
        /// host decides again (adopt if still valid, else forget). True when it did; any other phase is unchanged.
        public mutating func retryWhenRaidTableIdle() -> Bool {
            guard phase == .held(.raidTableInUse) else { return false }
            phase = .resolving
            return true
        }

        /// The wait timed out with Ditto not running: nothing could be cancelled.
        public mutating func noSync() {
            phase = .held(.noSync)
            cancelFailures += 1
        }

        /// The held cancel has failed `cancelTriesBeforeHandOver` times: stop retrying in the background and hand the
        /// saved registration to the operator (fix6b P5).
        /// A hold the host decides again every 5 s in the background (`afterWait`): a failed or unsynced cancel, or a
        /// running tournament not read yet. A Raid-table hold waits for the table instead (`retryWhenRaidTableIdle`).
        public var retryDue: Bool {
            phase == .held(.cancelFailed) || phase == .held(.noSync) || phase == .held(.runningUnread)
        }

        public var handOverDue: Bool {
            (phase == .held(.cancelFailed) || phase == .held(.noSync)) && cancelFailures >= Self.cancelTriesBeforeHandOver
        }

        /// The saved registration becomes this launch's open one (the host shows its board with CANCEL TOURNAMENT):
        /// returns its id and the gate is done; nil (unchanged) unless `handOverDue`.
        public mutating func handOver() -> String? {
            guard handOverDue, let savedID else { return nil }
            phase = .done
            return savedID
        }

        /// The wait timed out: returns the id whose cancel must be written now (nil if nothing was saved).
        public mutating func timedOut() -> String? { cancelSaved() }

        /// The saved registration is to be cancelled (a timed-out wait, or `ResumeDecision.cancel`): returns the id whose
        /// cancel must be written now (nil if nothing was saved or it is already resolved). OPEN stays refused until then.
        public mutating func cancelSaved() -> String? {
            guard let savedID, resolvingSaved else { return nil }
            phase = .cancellingSaved(savedID)
            return savedID
        }

        /// The saved registration's cancel (`cancelSaved`) was written (`ok`) or failed.
        public mutating func cancelWritten(ok: Bool) {
            phase = ok ? .done : .held(.cancelFailed)
            if !ok { cancelFailures += 1 }
        }
    }
}
