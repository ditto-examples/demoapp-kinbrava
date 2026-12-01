import Foundation
import Testing
import RRFormat

/// The host's relaunch decision: an open registration it saved (`tourneyOpenID`) is re-adopted with no button, from the
/// document it read back, keeping `createdAt`, `seed` and `status`; never one older than 24 h. A running tournament shows
/// the RESUME card (phase 6) and is adopted only when RESUME is pressed (`Tourney.ResumeOffer`).
struct TourneyResumeTests {
    static let now: Int64 = 1_800_000_000_000

    static func doc(status: Tourney.Status = .registration, createdAtMs: Int64 = now - 3_600_000) -> Tourney.TournamentDoc {
        Tourney.TournamentDoc(tournamentId: "t-1", hostPeerKey: "pkOld", hostName: "Old iPad", format: .twoVTwo, status: status,
                              rules: 7, protocol: 9, eventName: "DevCon", tableLabel: "Table 4", seed: 123_456,
                              createdAtMs: createdAtMs, updatedAtMs: createdAtMs + 10)
    }

    static func decide(saved: String? = "t-1", loaded: Bool = true, found: Tourney.TournamentDoc?,
                       raidTableInUse: Bool = false) -> Tourney.ResumeDecision {
        Tourney.resume(savedID: saved, loaded: loaded, found: found, raidTableInUse: raidTableInUse, hostPeerKey: "pkNew",
                       hostName: "Booth iPad", nowMs: now, rulesVersion: rules, protocolVersion: proto)
    }

    /// This build's versions in `decide` (the document's are 7 and 9).
    static let rules = 7, proto = 9

    /// fix5 N2: a registration opened by another build (balance or protocol bump) is cancelled at relaunch, never
    /// re-adopted with its old versions (every updated phone would read "Needs update"); a Raid table in use doesn't hold it.
    @Test func aRegistrationFromAnotherBuildIsCancelled() {
        func decide(rules: Int, proto: Int, raidTableInUse: Bool = false) -> Tourney.ResumeDecision {
            Tourney.resume(savedID: "t-1", loaded: true, found: Self.doc(), raidTableInUse: raidTableInUse, hostPeerKey: "pkNew",
                           hostName: "Booth iPad", nowMs: Self.now, rulesVersion: rules, protocolVersion: proto)
        }
        #expect(decide(rules: 8, proto: 9) == .cancel(.otherVersion))
        #expect(decide(rules: 7, proto: 10) == .cancel(.otherVersion))
        #expect(decide(rules: 8, proto: 9, raidTableInUse: true) == .cancel(.otherVersion))
        var noVersions = Self.doc()
        noVersions.rules = nil
        #expect(Tourney.resume(savedID: "t-1", loaded: true, found: noVersions, raidTableInUse: false, hostPeerKey: "pkNew",
                               hostName: "Booth iPad", nowMs: Self.now, rulesVersion: 7, protocolVersion: 9) == .cancel(.otherVersion))
        guard case .adopt = decide(rules: 7, proto: 9) else { Issue.record("same build should be adopted"); return }
        // The cancel goes through the gate as a timed-out wait's: OPEN stays refused until it is written.
        var gate = Tourney.LaunchGate(savedID: "t-1")
        #expect(gate.cancelSaved() == "t-1")
        #expect(gate.phase == .cancellingSaved("t-1") && gate.open(openID: nil) == .waitingForSaved)
        #expect(gate.cancelSaved() == "t-1") // still unresolved: the same id
        gate.cancelWritten(ok: true)
        #expect(gate.open(openID: nil) == .allowed && gate.cancelSaved() == nil)
    }

    @Test func nothingSavedMeansNothingToResume() {
        #expect(Self.decide(saved: nil, found: Self.doc()) == .nothingSaved)
        #expect(Self.decide(saved: "", found: Self.doc()) == .nothingSaved)
    }

    @Test func itWaitsUntilTheDocumentsHaveLoaded() {
        #expect(Self.decide(loaded: false, found: nil) == .wait)
    }

    @Test func anOpenRegistrationIsReAdoptedKeepingWhatTheDocumentSays() {
        guard case .adopt(let next) = Self.decide(found: Self.doc()) else { Issue.record("not adopted"); return }
        var expected = Self.doc()
        expected.hostPeerKey = "pkNew"
        expected.hostName = "Booth iPad"
        expected.updatedAtMs = Self.now
        #expect(next == expected)
        // The fields a relaunch must never change.
        #expect(next.createdAtMs == Self.doc().createdAtMs && next.seed == 123_456 && next.status == .registration)
        #expect(next.format == .twoVTwo && next.rules == 7 && next.protocol == 9)
    }

    @Test func aMissingClosedOrOldTournamentIsForgotten() {
        #expect(Self.decide(found: nil) == .forget(.notFound))
        var other = Self.doc()
        other.tournamentId = "t-2"
        #expect(Self.decide(found: other) == .forget(.notFound))
        #expect(Self.decide(found: Self.doc(status: .cancelled)) == .forget(.closed(.cancelled)))
        #expect(Self.decide(found: Self.doc(status: .done)) == .forget(.closed(.done)))
        #expect(Self.decide(found: Self.doc(createdAtMs: Self.now - Tourney.Queries.maxAgeMs - 1)) == .forget(.tooOld))
        // Exactly 24 h old is still inside the window the subscriptions keep.
        guard case .adopt = Self.decide(found: Self.doc(createdAtMs: Self.now - Tourney.Queries.maxAgeMs)) else {
            Issue.record("24 h exactly should be adopted"); return
        }
    }

    // MARK: A running tournament (phase 6, Decision 6): the RESUME card, nothing written until RESUME.

    @Test func aRunningTournamentOffersResume() {
        #expect(Self.decide(found: Self.doc(status: .running)) == .offerResume("t-1"))
        // 24 h exactly is still inside the window.
        #expect(Self.decide(found: Self.doc(status: .running, createdAtMs: Self.now - Tourney.Queries.maxAgeMs)) == .offerResume("t-1"))
        // The card is up: the engine is parked (a phone's hello gets role NONE) and nothing is written.
        let offer = Tourney.ResumeOffer(tournamentID: "t-1")
        #expect(offer.phase == .offered && offer.showsCard && offer.parked)
        #expect(offer.tournamentID == "t-1")
    }

    /// RESUME writes today's adoption (`adoptRunningWrites`: the host document, then the live match's reset). The engine
    /// stays parked until the host document has landed; a failed write is tried again after 1 s, 2 s, 4 s, then every 5 s
    /// (the staff writes' policy, `TourneyMatchCore.retryDelaysMs`).
    @Test func resumeWritesTheAdoptionThenServes() {
        var offer = Tourney.ResumeOffer(tournamentID: "t-1")
        guard let g = offer.press(cancelWriting: false) else { Issue.record("RESUME refused"); return }
        #expect(offer.phase == .resuming && offer.showsCard && offer.parked)
        // One RESUME at a time.
        #expect(offer.press(cancelWriting: false) == nil)
        #expect(offer.written(ok: false, generation: g) == .retry(afterMs: 1_000))
        #expect(offer.written(ok: false, generation: g) == .retry(afterMs: 2_000))
        #expect(offer.written(ok: false, generation: g) == .retry(afterMs: 4_000))
        #expect(offer.written(ok: false, generation: g) == .retry(afterMs: 5_000))
        #expect(offer.written(ok: false, generation: g) == .retry(afterMs: 5_000))
        #expect(offer.phase == .resuming && offer.parked)
        #expect(offer.written(ok: true, generation: g) == .serve)
        #expect(offer.phase == .served && !offer.parked && !offer.showsCard)
        // Served: RESUME again does nothing, and a late answer changes nothing.
        #expect(offer.press(cancelWriting: false) == nil)
        #expect(offer.written(ok: false, generation: g) == .drop && offer.phase == .served)
        // The same policy for the reset write that follows.
        #expect((1...6).map { Tourney.ResumeOffer.retryDelayMs(failures: $0) } == [1_000, 2_000, 4_000, 5_000, 5_000, 5_000])
        #expect(Tourney.ResumeOffer.retryDelayMs(failures: 1) == TourneyMatchCore.retryDelaysMs[0])
    }

    /// CANCEL TOURNAMENT on the card wins: RESUME waits while a cancel is being written, a RESUME in flight is dropped (its
    /// answer is ignored; the card offers RESUME again if the cancel fails), and a landed cancel closes the card.
    @Test func cancelFromTheResumeCardCancels() {
        var offer = Tourney.ResumeOffer(tournamentID: "t-1")
        #expect(offer.press(cancelWriting: true) == nil && offer.phase == .offered)
        guard let g = offer.press(cancelWriting: false) else { Issue.record("RESUME refused"); return }
        offer.cancelPressed()
        #expect(offer.phase == .offered && offer.showsCard && offer.parked)
        #expect(offer.written(ok: true, generation: g) == .drop)
        #expect(offer.phase == .offered && offer.parked)
        // The cancel landed: no card, nothing served, RESUME does nothing.
        offer.closed()
        #expect(offer.phase == .closed && !offer.showsCard && offer.parked)
        #expect(offer.press(cancelWriting: false) == nil)
        // A cancel pressed on the plain card closes it the same way.
        var plain = Tourney.ResumeOffer(tournamentID: "t-1")
        plain.cancelPressed()
        #expect(plain.phase == .offered)
        plain.closed()
        #expect(plain.phase == .closed)
        // A cancel after RESUME served doesn't un-serve it (the running tournament's own CANCEL takes over).
        var served = Tourney.ResumeOffer(tournamentID: "t-1")
        let s = served.press(cancelWriting: false)!
        _ = served.written(ok: true, generation: s)
        served.cancelPressed()
        #expect(served.phase == .served)
    }

    @Test func afterWaitOffersResumeForARunningRead() {
        // The observer had not delivered the whole set within 20 s, or Ditto came up late: the document itself is enough.
        let running = Self.doc(status: .running)
        #expect(TourneyAfterWaitTests.decide(found: running, lastKnownRunning: true) == .offerResume("t-1"))
        #expect(TourneyAfterWaitTests.decide(found: running, lastKnownRunning: false) == .offerResume("t-1"))
        #expect(TourneyAfterWaitTests.decide(loaded: true, found: running, lastKnownRunning: true) == .offerResume("t-1"))
        // The same rules as a relaunch otherwise: another build, too old, the Raid table.
        #expect(TourneyAfterWaitTests.decide(found: running, lastKnownRunning: true, rules: 8) == .cancel(.otherVersion))
        #expect(TourneyAfterWaitTests.decide(found: Self.doc(status: .running, createdAtMs: Self.now - Tourney.Queries.maxAgeMs - 1),
                                             lastKnownRunning: true) == .forget(.tooOld))
        #expect(TourneyAfterWaitTests.decide(found: running, lastKnownRunning: true, raidTableInUse: true) == .hold(.raidTableInUse))
        // Phase 3's hold is unchanged: unread but last known running is held, never cancelled; read later, the card.
        #expect(TourneyAfterWaitTests.decide(found: nil, lastKnownRunning: true) == .hold(.runningUnread))
    }

    /// `RR_TOURNEY=resume` presses RESUME once the card shows; so do the switches that need the tournament served. A bad
    /// value implies nothing (it is logged and ignored), and `RR_TOURNEY=cancel` wins over all of them.
    @Test func resumeSwitchAndImpliedSwitches() {
        #expect(TourneySwitch.host("resume") == .resume)
        #expect(TourneySwitch.host("Resume") == nil && TourneySwitch.host("resume ") == nil)
        #expect(!TourneySwitch.impliesResume(env: [:]))
        #expect(TourneySwitch.impliesResume(env: ["RR_TOURNEY": "resume"]))
        #expect(TourneySwitch.impliesResume(env: ["RR_TOURNEY_ADVANCE": "all"]))
        #expect(TourneySwitch.impliesResume(env: ["RR_TOURNEY_PLAY": "auto"]))
        #expect(TourneySwitch.impliesResume(env: ["RR_TOURNEY_FORFEIT": "auto"]))
        #expect(TourneySwitch.impliesResume(env: ["RR_TOURNEY_RESTART": "20"]))
        #expect(TourneySwitch.impliesResume(env: ["RR_TOURNEY_CORRECT": "r1m0:a"]))
        // Bad values, and switches that don't need it.
        #expect(!TourneySwitch.impliesResume(env: ["RR_TOURNEY_ADVANCE": "0", "RR_TOURNEY_PLAY": "yes", "RR_TOURNEY_FORFEIT": "1",
                                                   "RR_TOURNEY_RESTART": "0", "RR_TOURNEY_CORRECT": "r1m0"]))
        #expect(!TourneySwitch.impliesResume(env: ["RR_TOURNEY": "1v1", "RR_TOURNEY_NOSHOW": "30", "RR_TOURNEY_START": "1",
                                                   "RR_TOURNEY_WATCH_CAP": "2"]))
        // Cancel wins.
        #expect(!TourneySwitch.impliesResume(env: ["RR_TOURNEY": "cancel", "RR_TOURNEY_PLAY": "auto", "RR_TOURNEY_ADVANCE": "all"]))
        // The names, for the log line (in a fixed order), whether or not cancel wins.
        #expect(TourneySwitch.resumeSwitches(env: ["RR_TOURNEY_PLAY": "auto", "RR_TOURNEY": "resume", "RR_TOURNEY_CORRECT": "r1m0:b"])
                == ["RR_TOURNEY=resume", "RR_TOURNEY_PLAY", "RR_TOURNEY_CORRECT"])
        #expect(TourneySwitch.resumeSwitches(env: ["RR_TOURNEY": "cancel", "RR_TOURNEY_ADVANCE": "2"]) == ["RR_TOURNEY_ADVANCE"])
    }

    /// Task 4 (review handoff): the switches an implied RESUME lets through wait for RESUME to land and then for the
    /// relaunch reset (live → called) to show in the document, never computing from the stale live match.
    /// Lab run (final fix wave): the implied-RESUME wait covers the writes `RR_TOURNEY_SLOW_WRITES` holds (RESUME's
    /// host document and its live-match reset), on top of the usual 20 s.
    @Test func theImpliedResumeWaitCoversSlowWrites() {
        #expect(TourneySwitch.resumeWaitMs(slowWritesMs: 0) == 20_000)
        #expect(TourneySwitch.resumeWaitMs(slowWritesMs: 16_000) == 52_000)
        #expect(TourneySwitch.resumeWaitMs(slowWritesMs: TourneySwitch.maxSlowWritesMs) == 80_000)
        #expect(TourneySwitch.resumeWaitMs(slowWritesMs: -5) == 20_000)
    }

    @Test func impliedResumeSwitchesWaitForTheReset() {
        #expect(TourneySwitch.resumeWait(served: false, liveInDocument: true) == .resume)
        #expect(TourneySwitch.resumeWait(served: false, liveInDocument: false) == .resume)
        #expect(TourneySwitch.resumeWait(served: true, liveInDocument: true) == .reset)
        #expect(TourneySwitch.resumeWait(served: true, liveInDocument: false) == .settled)
    }

    @Test func aDoneOrCancelledTournamentIsStillForgotten() {
        #expect(Self.decide(found: Self.doc(status: .done)) == .forget(.closed(.done)))
        #expect(Self.decide(found: Self.doc(status: .cancelled)) == .forget(.closed(.cancelled)))
        #expect(TourneyAfterWaitTests.decide(found: Self.doc(status: .done), lastKnownRunning: true) == .forget(.closed(.done)))
        #expect(TourneyAfterWaitTests.decide(found: Self.doc(status: .cancelled), lastKnownRunning: true) == .forget(.closed(.cancelled)))
    }

    /// Phase 4 (plan Decision 6): a relaunch re-adopting a running tournament whose match was `live` writes, after the
    /// host rewrite, the shared `Match.relaunch` change (that match back to `called`), so it is played again from the
    /// start. The live → called rule itself is the shared `Match.relaunch` (Kotlin `MatchTest.relaunchResetsALiveMatchToCalled`);
    /// RRFormat can't run it, so the reset arrives as the adapter's `Tourney.Result`.
    @Test func adoptRunningRewritesALiveMatch() {
        let reset = Tourney.Result(matches: [Tourney.Match(id: "r1m0", round: 1, index: 0, teamA: "pA", teamB: "pB", status: .called,
                                                           feedsMatch: "r2m0")], champion: nil)
        let writes = Tourney.adoptRunningWrites(tournamentID: "t-1", hostPeerKey: "pkNew", hostName: "Booth iPad", reset: reset,
                                                atMs: Self.now)
        #expect(writes.host["hostPeerKey"] as? String == "pkNew" && writes.host["hostName"] as? String == "Booth iPad")
        #expect(writes.host["matches"] == nil && writes.host["status"] == nil)
        guard let rewrite = writes.reset else { Issue.record("the live match is not rewritten"); return }
        let matches = rewrite["matches"] as? [String: [String: Any?]]
        #expect(matches?["r1m0"]?["status"] as? String == "called")
        #expect(matches?["r1m0"]?["winner"] as? String == nil)
        // A match result never carries the tournament's status (no cancel race), and no champion.
        #expect(rewrite["status"] == nil && rewrite["champion"] == nil)
        // Nothing live: only the host rewrite.
        #expect(Tourney.adoptRunningWrites(tournamentID: "t-1", hostPeerKey: "pkNew", hostName: "Booth iPad", reset: nil,
                                           atMs: Self.now).reset == nil)
    }

    @Test func aRunningTournamentFromAnotherBuildIsCancelled() {
        func decide(rules: Int, proto: Int, raidTableInUse: Bool = false) -> Tourney.ResumeDecision {
            Tourney.resume(savedID: "t-1", loaded: true, found: Self.doc(status: .running), raidTableInUse: raidTableInUse,
                           hostPeerKey: "pkNew", hostName: "Booth iPad", nowMs: Self.now, rulesVersion: rules, protocolVersion: proto)
        }
        #expect(decide(rules: 8, proto: 9) == .cancel(.otherVersion))
        #expect(decide(rules: 7, proto: 10) == .cancel(.otherVersion))
        #expect(decide(rules: 8, proto: 9, raidTableInUse: true) == .cancel(.otherVersion))
    }

    @Test func aRunningTournamentOlderThanADayIsForgotten() {
        #expect(Self.decide(found: Self.doc(status: .running, createdAtMs: Self.now - Tourney.Queries.maxAgeMs - 1)) == .forget(.tooOld))
    }

    @Test func aRunningTournamentWaitsForAnIdleRaidTable() {
        #expect(Self.decide(found: Self.doc(status: .running), raidTableInUse: true) == .hold(.raidTableInUse))
    }

    @Test func aFinishedTournamentIsForgotten() {
        #expect(Self.decide(found: Self.doc(status: .done)) == .forget(.closed(.done)))
        #expect(Self.decide(found: Self.doc(status: .done), raidTableInUse: true) == .forget(.closed(.done)))
        #expect(Self.decide(found: Self.doc(status: .cancelled)) == .forget(.closed(.cancelled)))
    }

    @Test func aRaidTableInUseHoldsTheRegistrationAsRRTourneyDoes() {
        // Same rule as RR_TOURNEY: tournament mode needs the Raid table idle. The registration stays saved.
        #expect(Self.decide(found: Self.doc(), raidTableInUse: true) == .hold(.raidTableInUse))
        // Anything that would be forgotten is still forgotten (nothing to keep).
        #expect(Self.decide(found: Self.doc(status: .cancelled), raidTableInUse: true) == .forget(.closed(.cancelled)))
        #expect(Self.decide(loaded: false, found: nil, raidTableInUse: true) == .wait)
    }
}

/// Final review #2: the relaunch's timed-out wait and every background retry decide again on a fresh read
/// (`Tourney.afterWait`), so a saved running tournament is never cancelled because Ditto or its observer was slow.
struct TourneyAfterWaitTests {
    static func decide(saved: String? = "t-1", loaded: Bool = false, found: Tourney.TournamentDoc?, lastKnownRunning: Bool,
                       raidTableInUse: Bool = false, rules: Int = 7) -> Tourney.ResumeDecision {
        Tourney.afterWait(savedID: saved, loaded: loaded, found: found, lastKnownRunning: lastKnownRunning,
                          raidTableInUse: raidTableInUse, hostPeerKey: "pkNew", hostName: "Booth iPad",
                          nowMs: TourneyResumeTests.now, rulesVersion: rules, protocolVersion: 9)
    }

    @Test func aRunningTournamentThatCantBeReadIsHeldNotCancelled() {
        #expect(Self.decide(found: nil, lastKnownRunning: true) == .hold(.runningUnread))
        var other = TourneyResumeTests.doc(status: .running)
        other.tournamentId = "t-2"
        #expect(Self.decide(found: other, lastKnownRunning: true) == .hold(.runningUnread))
        // Once the documents have loaded without it, it is really gone: forgotten, never cancelled.
        #expect(Self.decide(loaded: true, found: nil, lastKnownRunning: true) == .forget(.notFound))
    }

    @Test func aClosedTournamentIsNeverCancelledOver() {
        // A finished bracket must not be turned into "cancelled" by a late retry.
        #expect(Self.decide(found: TourneyResumeTests.doc(status: .done), lastKnownRunning: true) == .forget(.closed(.done)))
        #expect(Self.decide(found: TourneyResumeTests.doc(status: .done), lastKnownRunning: false) == .forget(.closed(.done)))
        #expect(Self.decide(found: TourneyResumeTests.doc(status: .cancelled), lastKnownRunning: false) == .forget(.closed(.cancelled)))
    }

    @Test func aRegistrationIsStillCancelledAfterTheWaitAsInPhase2() {
        #expect(Self.decide(found: nil, lastKnownRunning: false) == .cancel(.timedOut))
        #expect(Self.decide(found: TourneyResumeTests.doc(), lastKnownRunning: false) == .cancel(.timedOut))
        #expect(Self.decide(loaded: true, found: TourneyResumeTests.doc(), lastKnownRunning: false) == .cancel(.timedOut))
        #expect(Self.decide(found: TourneyResumeTests.doc(), lastKnownRunning: true) == .cancel(.timedOut))
        #expect(Self.decide(saved: nil, found: nil, lastKnownRunning: true) == .nothingSaved)
    }

    @Test func aRunningHoldIsRetriedAndNeverHandedOver() {
        var gate = Tourney.LaunchGate(savedID: "t-1")
        gate.hold(.runningUnread)
        #expect(gate.retryDue && gate.resolvingSaved && gate.open(openID: nil) == .waitingForSaved)
        #expect(!gate.handOverDue)
        let retried = gate.retryWhenRaidTableIdle()
        #expect(!retried) // not a Raid-table hold
        // Read on a later retry: the RESUME card, and the gate is done.
        #expect(gate.mayAdopt(openID: nil))
        gate.decided()
        #expect(!gate.retryDue && gate.open(openID: nil) == .allowed)
        // The cancel holds are retried too, a Raid-table hold is not (it waits for the table).
        var failed = Tourney.LaunchGate(savedID: "t-1")
        _ = failed.timedOut()
        failed.cancelWritten(ok: false)
        #expect(failed.retryDue)
        var table = Tourney.LaunchGate(savedID: "t-1")
        table.hold(.raidTableInUse)
        #expect(!table.retryDue)
    }
}

/// No second registration while the saved one is unresolved (`Tourney.LaunchGate`).
struct TourneyLaunchGateTests {
    @Test func withNothingSavedOpenIsAllowedAtOnce() {
        let gate = Tourney.LaunchGate(savedID: nil)
        #expect(!gate.resolvingSaved)
        #expect(gate.open(openID: nil) == .allowed)
        #expect(gate.open(openID: "t-9") == .alreadyOpen)
        #expect(Tourney.LaunchGate(savedID: "").open(openID: nil) == .allowed)
    }

    @Test func openPressedDuringTheWaitIsRefused() {
        var gate = Tourney.LaunchGate(savedID: "t-1")
        #expect(gate.resolvingSaved)
        #expect(gate.open(openID: nil) == .waitingForSaved)
        gate.decided() // adopted or forgotten
        #expect(!gate.resolvingSaved)
        #expect(gate.open(openID: nil) == .allowed)
    }

    @Test func adoptIsRefusedWhenARegistrationIsAlreadyOpen() {
        let gate = Tourney.LaunchGate(savedID: "t-1")
        #expect(gate.mayAdopt(openID: nil))
        #expect(!gate.mayAdopt(openID: "t-2"))
        #expect(gate.mayAdopt(openID: "t-1")) // the same one again is harmless
    }

    @Test func aTimeoutCancelsTheSavedOneAndOnlyThenAllowsOpen() {
        var gate = Tourney.LaunchGate(savedID: "t-1")
        #expect(gate.timedOut() == "t-1") // write the cancel for this id
        #expect(gate.resolvingSaved)
        #expect(gate.open(openID: nil) == .waitingForSaved) // not while the cancel is being written
        gate.cancelWritten(ok: true)
        #expect(!gate.resolvingSaved)
        #expect(gate.open(openID: nil) == .allowed)
    }

    @Test func aTimeoutWithAFailingCancelKeepsOpenRefused() {
        var gate = Tourney.LaunchGate(savedID: "t-1")
        _ = gate.timedOut()
        gate.cancelWritten(ok: false)
        #expect(gate.resolvingSaved)
        #expect(gate.open(openID: nil) == .waitingForSaved)
        #expect(gate.phase == .held(.cancelFailed))
        // Not a Raid-table hold: an idle table changes nothing (the operator must relaunch).
        let retried = gate.retryWhenRaidTableIdle()
        #expect(!retried)
        #expect(gate.phase == .held(.cancelFailed) && gate.open(openID: nil) == .waitingForSaved)
    }

    @Test func aHeldRegistrationKeepsOpenRefusedForThisLaunch() {
        var gate = Tourney.LaunchGate(savedID: "t-1")
        gate.hold(.raidTableInUse)
        #expect(gate.resolvingSaved && gate.open(openID: nil) == .waitingForSaved)
        var none = Tourney.LaunchGate(savedID: nil)
        #expect(none.timedOut() == nil)
    }

    @Test func noSyncAtTheTimeoutIsHeldAndStaysHeld() {
        var gate = Tourney.LaunchGate(savedID: "t-1")
        _ = gate.timedOut()
        gate.noSync()
        #expect(gate.phase == .held(.noSync))
        let retried = gate.retryWhenRaidTableIdle()
        #expect(!retried)
        #expect(gate.open(openID: nil) == .waitingForSaved)
    }

    // Round 2: a Raid-table hold is not a dead end.

    static let now: Int64 = 1_800_000_000_000

    static func resume(_ doc: Tourney.TournamentDoc?, raidTableInUse: Bool) -> Tourney.ResumeDecision {
        Tourney.resume(savedID: "t-1", loaded: true, found: doc, raidTableInUse: raidTableInUse, hostPeerKey: "pkNew",
                       hostName: "Booth iPad", nowMs: now, rulesVersion: 7, protocolVersion: 9)
    }

    @Test func heldByTheRaidTableThenTheTableEmptiesThenItIsAdopted() {
        var gate = Tourney.LaunchGate(savedID: "t-1")
        let doc = TourneyResumeTests.doc()
        #expect(Self.resume(doc, raidTableInUse: true) == .hold(.raidTableInUse))
        gate.hold(.raidTableInUse)
        #expect(gate.phase == .held(.raidTableInUse))
        let retried = gate.retryWhenRaidTableIdle()
        #expect(retried) // resolve again
        #expect(gate.phase == .resolving && gate.open(openID: nil) == .waitingForSaved)
        guard case .adopt = Self.resume(doc, raidTableInUse: false) else { Issue.record("not adopted"); return }
        #expect(gate.mayAdopt(openID: nil))
        gate.decided()
        #expect(!gate.resolvingSaved)
    }

    @Test func heldByTheRaidTableThenTheDocumentClosedThenItIsForgottenAndOpenAllowed() {
        var gate = Tourney.LaunchGate(savedID: "t-1")
        gate.hold(.raidTableInUse)
        let retried = gate.retryWhenRaidTableIdle()
        #expect(retried)
        // Meanwhile the tournament was cancelled elsewhere, or it has aged past 24 h.
        #expect(Self.resume(TourneyResumeTests.doc(status: .cancelled), raidTableInUse: false) == .forget(.closed(.cancelled)))
        #expect(Self.resume(TourneyResumeTests.doc(createdAtMs: Self.now - Tourney.Queries.maxAgeMs - 1), raidTableInUse: false)
                == .forget(.tooOld))
        gate.decided()
        #expect(gate.open(openID: nil) == .allowed)
    }

    /// F1: a relaunch's rewrite (or OPEN's write) that lands after, or while, a CANCEL is written is followed by
    /// `cancelled` again; one that lands with the registration still open and no cancel in flight is left alone.
    @Test func aFullWriteAfterACancelIsCancelledAgain() {
        #expect(!Tourney.cancelAgain(afterFullWriteOf: "t-1", openID: "t-1", cancelWriting: false))
        #expect(Tourney.cancelAgain(afterFullWriteOf: "t-1", openID: "t-1", cancelWriting: true))   // cancel in flight
        #expect(Tourney.cancelAgain(afterFullWriteOf: "t-1", openID: nil, cancelWriting: false))    // cancel done, forgotten
        #expect(Tourney.cancelAgain(afterFullWriteOf: "t-1", openID: "t-2", cancelWriting: false))
    }

    /// fix6 P5: a failed (or unsynced) cancel of the saved registration can be tried again from the hold, and only a
    /// written cancel lets OPEN through.
    /// Final review M3: a change of the final (it keeps a champion) that lands after NEW TOURNAMENT, for a tournament that
    /// ended here, is not followed by `cancelled`: the finished tournament keeps reading done. A PLAY AGAIN (it reopens
    /// the document) still is, and so is a tournament forgotten without ending here.
    @Test func aChangedFinalLandingAfterNewTournamentStaysDone() {
        #expect(!Tourney.cancelAgain(afterFullWriteOf: "t-1", openID: nil, cancelWriting: false, endedHere: ["t-1"], leavesDone: true))
        #expect(!Tourney.cancelAgain(afterFullWriteOf: "t-1", openID: "t-2", cancelWriting: true, endedHere: ["t-1"], leavesDone: true))
        #expect(Tourney.cancelAgain(afterFullWriteOf: "t-1", openID: nil, cancelWriting: false, endedHere: ["t-1"], leavesDone: false))
        #expect(Tourney.cancelAgain(afterFullWriteOf: "t-1", openID: nil, cancelWriting: false, endedHere: ["t-9"], leavesDone: true))
        #expect(Tourney.cancelAgain(afterFullWriteOf: "t-1", openID: nil, cancelWriting: false))
    }

    @Test func aHeldCancelIsTriedAgainUntilItIsWritten() {
        var gate = Tourney.LaunchGate(savedID: "t-1")
        _ = gate.timedOut()
        gate.cancelWritten(ok: false)
        #expect(gate.cancelSaved() == "t-1")
        #expect(gate.phase == .cancellingSaved("t-1") && gate.open(openID: nil) == .waitingForSaved)
        gate.noSync()
        #expect(gate.cancelSaved() == "t-1")
        gate.cancelWritten(ok: true)
        #expect(gate.phase == .done && gate.open(openID: nil) == .allowed)
        #expect(gate.cancelSaved() == nil) // nothing left to cancel
    }

    /// fix6b P5: after 3 failed cancels (writes or no sync) the saved registration is handed to the operator.
    @Test func aCancelThatKeepsFailingIsHandedOver() {
        var gate = Tourney.LaunchGate(savedID: "t-1")
        _ = gate.timedOut()
        gate.noSync()
        #expect(!gate.handOverDue && gate.handOver() == nil)
        _ = gate.cancelSaved()
        gate.cancelWritten(ok: false)
        #expect(!gate.handOverDue)
        _ = gate.cancelSaved()
        #expect(!gate.handOverDue) // not while a cancel is being written
        gate.cancelWritten(ok: false)
        #expect(gate.cancelFailures == 3 && gate.handOverDue)
        #expect(gate.handOver() == "t-1")
        #expect(gate.phase == .done && !gate.resolvingSaved)
        #expect(gate.open(openID: "t-1") == .alreadyOpen) // it is the open one now
        // nothing saved: nothing to hand over
        var none = Tourney.LaunchGate(savedID: nil)
        #expect(none.handOver() == nil)
    }

    @Test func retryingIsOnlyForARaidTableHold() {
        var resolving = Tourney.LaunchGate(savedID: "t-1")
        let resolvingRetried = resolving.retryWhenRaidTableIdle()
        #expect(!resolvingRetried)
        #expect(resolving.phase == .resolving)
        var done = Tourney.LaunchGate(savedID: nil)
        let doneRetried = done.retryWhenRaidTableIdle()
        #expect(!doneRetried)
        #expect(done.phase == .done)
    }
}
