import Foundation
import RRFormat
import RRProto
import Testing

// The phone's side of a host-run tournament match (`TourneyMatchClientCore`, driven by RRNet's `TourneyMatchClient`)
// against a fake hub: what it says when, which step the screen shows, and that it never casts outside live play
// (plan Decisions 3, 5, 7; Review Focus 2). The host's contract is Task 4's `TourneyMatchCore`.

private let me = Data([0x0a, 0x0a])
private let them = Data([0x0b, 0x0b])

private final class Wire {
    var sent: [(envelope: RREnvelope, live: Bool)] = []
    var nowMs: Int64 = 10_000
    /// Phase 6: what the core logged (a corrected result is logged).
    var logs: [String] = []
    var hellos: [(RREnvelope, Bool)] { sent.filter { if case .tourneyHello = $0.envelope.body { return true }; return false } }
    var readies: [RREnvelope] { sent.map(\.envelope).filter { if case .tourneyReady = $0.body { return true }; return false } }
    var casts: [RRTourneyCast] { sent.compactMap { if case .tourneyCast(let c) = $0.envelope.body { return c }; return nil } }
}

private func makeCore(_ wire: Wire) -> TourneyMatchClientCore {
    TourneyMatchClientCore(send: { wire.sent.append(($0, $1)) }, now: { wire.nowMs }, log: { wire.logs.append($0) }, protocolVersion: 10)
}

private func welcome(_ role: RRTourneyRole, slot: Int = 0, match: String = "r1m0") -> RREnvelope {
    var e = RREnvelope()
    e.tourneyWelcome.role = role
    e.tourneyWelcome.slot = UInt32(slot)
    e.tourneyWelcome.matchID = role == .fighter ? match : ""
    return e
}

/// Slot 0 = `me` unless `meSecond`.
private func match(_ phase: RRTourneyPhase, msLeft: UInt32 = 0, winner: Int32? = nil, id: String = "r1m0", meSecond: Bool = false,
                   forfeit: Bool = false) -> RREnvelope {
    var e = RREnvelope()
    e.tourneyMatch.matchID = id
    e.tourneyMatch.phase = phase
    e.tourneyMatch.stageID = "lava_bridge"
    e.tourneyMatch.msLeft = msLeft
    e.tourneyMatch.seats = [meSecond ? them : me, meSecond ? me : them].enumerated().map { i, p in
        var s = RRTourneySeat()
        s.slot = UInt32(i); s.playerID = p; s.heroClass = "mage"; s.ready = true
        return s
    }
    if let winner {
        e.tourneyMatch.outcome.winnerSlot = winner
        e.tourneyMatch.outcome.end = winner < 0 ? .replay : (forfeit ? .forfeit : .knockout)
    }
    return e
}

private func started(_ wire: Wire, slot: Int = 0) -> TourneyMatchClientCore {
    let core = makeCore(wire)
    core.start(tournamentID: "t1", matchID: "r1m0", playerID: me, heroID: "hero-1", codeHash: Data([1, 2]), botMode: false)
    core.receive(welcome(.fighter, slot: slot), live: false)
    return core
}

@Suite struct TourneyMatchClientCoreTests {
    @Test func helloOnConnectThenReadyAfterFighterWelcome() {
        let wire = Wire()
        let core = makeCore(wire)
        core.start(tournamentID: "t1", matchID: "r1m0", playerID: me, heroID: "hero-1", codeHash: Data([1, 2]), botMode: false)
        #expect(core.step == .connecting)
        // A new stream gets the hello (the hub's helloProvider), and start says it on both topics.
        guard case .tourneyHello(let h) = core.helloEnvelope.body else { Issue.record("no hello"); return }
        #expect(h.playerID == me && h.tournamentID == "t1" && h.protocolVersion == 10 && h.heroID == "hero-1" && h.codeHash == Data([1, 2]))
        #expect(wire.hellos.count == 2)
        #expect(Set(wire.hellos.map(\.1)) == [false, true])
        #expect(wire.readies.isEmpty)
        core.receive(welcome(.fighter, slot: 1), live: false)
        #expect(core.step == .ready)
        #expect(core.mySlot == 1)
        #expect(wire.readies.count == 1)
        if case .tourneyReady(let r) = wire.readies.first?.body { #expect(r.matchID == "r1m0") }
        #expect(wire.sent.last?.live == false)
    }

    @Test func noneWelcomeSendsNoReady() {
        let wire = Wire()
        let core = makeCore(wire)
        core.start(tournamentID: "t1", matchID: "r1m0", playerID: me, heroID: "h", codeHash: Data(), botMode: false)
        core.receive(welcome(.none), live: false)
        #expect(wire.readies.isEmpty)
        #expect(core.step == .connecting)
        #expect(core.mySlot == nil)
        // Said too early (the host's document not called yet): hello again after 2 s, so a fresh hello promotes it.
        let before = wire.hellos.count
        wire.nowMs += 1_000; core.tick()
        #expect(wire.hellos.count == before)
        wire.nowMs += 1_100; core.tick()
        #expect(wire.hellos.count == before + 2)
    }

    @Test func castOnlyWhileLive() {
        let wire = Wire()
        let core = started(wire)
        #expect(!core.cast(card: 101))
        core.receive(match(.countdown, msLeft: 3_000), live: false)
        #expect(core.step == .countdown(secondsLeft: 3))
        #expect(!core.cast(card: 101))
        core.receive(match(.live, msLeft: 180_000), live: false)
        #expect(core.step == .live)
        #expect(core.cast(card: 101))
        #expect(core.cast(card: 102))
        #expect(wire.casts.map(\.cardID) == [101, 102])
        #expect(wire.casts.map(\.targetSlot) == [1, 1])
        #expect(Set(wire.casts.map(\.castID)).count == 2)
        core.receive(match(.finished, winner: 0), live: false)
        #expect(!core.cast(card: 101))
        #expect(wire.casts.count == 2)
    }

    @Test func stateUpdatesMeAndOpponent() {
        let wire = Wire()
        let core = started(wire)
        core.receive(match(.live, msLeft: 180_000), live: false)
        var e = RREnvelope()
        e.tourneyState.matchID = "r1m0"
        e.tourneyState.msLeft = 120_000
        e.tourneyState.heroes = [(0, 80, 100), (1, 30, 120)].map { slot, hp, max in
            var h = RRTourneyHeroState()
            h.slot = UInt32(slot); h.hp = UInt32(hp); h.maxHp = UInt32(max); h.weakness = "fire"; h.glowing = slot == 1
            return h
        }
        e.tourneyState.hand = [101, 102, 103]
        e.tourneyState.powerMilli = 3_000
        core.receive(e, live: true)
        #expect(core.me?.hand == [101, 102, 103])
        #expect(core.me?.powerMilli == 3_000)
        #expect(core.me?.hp == 80)
        #expect(core.opponent?.hp == 30 && core.opponent?.maxHp == 120 && core.opponent?.glowing == true)
        #expect(core.secondsLeft == 120)
        // Another match's state changes nothing.
        e.tourneyState.matchID = "r9m9"
        e.tourneyState.hand = []
        core.receive(e, live: true)
        #expect(core.me?.hand == [101, 102, 103])
    }

    @Test func finishedShowsWonForMySlot() {
        let wire = Wire()
        let core = started(wire, slot: 1)
        core.receive(match(.live, msLeft: 180_000, meSecond: true), live: false)
        core.receive(match(.finished, winner: 1, meSecond: true), live: false)
        #expect(core.step == .finished(won: true))
        #expect(core.showingResult)
        let lost = started(Wire(), slot: 0)
        lost.receive(match(.finished, winner: 1), live: false)
        #expect(lost.step == .finished(won: false))
        // The result shows for 4 s, then the ladder.
        wire.nowMs += 3_900; core.tick()
        #expect(!core.resultDone)
        wire.nowMs += 200; core.tick()
        #expect(core.resultDone)
    }

    @Test func replayGoesBackToReady() {
        let wire = Wire()
        let core = started(wire)
        core.receive(match(.live, msLeft: 180_000), live: false)
        // A REPLAY outcome may carry no hp lists at all.
        core.receive(match(.replay, winner: -1), live: false)
        #expect(core.step == .replay)
        #expect(core.showingResult)
        wire.nowMs += 4_100; core.tick()
        // Called again, still ready (the host never re-sends CALLED after a REPLAY).
        #expect(core.step == .ready)
        #expect(!core.resultDone)
        core.receive(match(.countdown, msLeft: 2_500), live: false)
        #expect(core.step == .countdown(secondsLeft: 3))
        // The countdown counts down on the phone's clock between the host's seconds.
        wire.nowMs += 1_000; core.tick()
        #expect(core.step == .countdown(secondsLeft: 2))
        core.receive(match(.live, msLeft: 180_000), live: false)
        #expect(core.cast(card: 101))
    }

    @Test func aNewMatchIdSendsANewHello() {
        let wire = Wire()
        let core = started(wire)
        core.receive(match(.live, msLeft: 180_000), live: false)
        core.receive(match(.finished, winner: 0), live: false)
        let before = wire.hellos.count
        // The same match again: nothing new.
        core.start(tournamentID: "t1", matchID: "r1m0", playerID: me, heroID: "hero-1", codeHash: Data(), botMode: false)
        #expect(wire.hellos.count == before)
        core.start(tournamentID: "t1", matchID: "r2m0", playerID: me, heroID: "hero-1", codeHash: Data(), botMode: false)
        #expect(wire.hellos.count == before + 2)
        #expect(core.step == .connecting)
        #expect(core.matchID == "r2m0")
        #expect(core.me == nil)
        // The old match's messages no longer count.
        core.receive(match(.live, msLeft: 1_000, id: "r1m0"), live: false)
        #expect(core.step == .connecting)
        core.receive(welcome(.fighter, slot: 0, match: "r2m0"), live: false)
        #expect(core.step == .ready)
    }

    @Test func autoPlayCastsAtMostEveryBotInterval() {
        let wire = Wire()
        let core = started(wire)
        core.autoPick = { me, _ in me.hand.first }
        core.receive(match(.live, msLeft: 180_000), live: false)
        var e = RREnvelope()
        e.tourneyState.matchID = "r1m0"
        e.tourneyState.heroes = [RRTourneyHeroState(), RRTourneyHeroState()]
        e.tourneyState.heroes[1].slot = 1
        e.tourneyState.hand = [101]
        core.receive(e, live: true)
        core.tick()
        #expect(wire.casts.count == 1)
        wire.nowMs += 1_000; core.tick()
        #expect(wire.casts.count == 1)
        wire.nowMs += 600; core.tick()
        #expect(wire.casts.count == 2)
    }

    @Test func hitsBecomeFeedback() {
        let wire = Wire()
        let core = started(wire)
        core.receive(match(.live, msLeft: 180_000), live: false)
        var hit = RREnvelope()
        hit.tourneyHit.casterSlot = 1; hit.tourneyHit.targetSlot = 0; hit.tourneyHit.cardID = 7; hit.tourneyHit.damage = 12
        core.receive(hit, live: false)
        #expect(core.lastHitTaken?.kind == .hitTaken && core.lastHitTaken?.damage == 12)
        hit.tourneyHit.casterSlot = 0; hit.tourneyHit.targetSlot = 1; hit.tourneyHit.weakness = true
        core.receive(hit, live: false)
        #expect(core.lastResult?.kind == .myHit && core.lastResult?.weakness == true)
        #expect((core.lastResult?.seq ?? 0) > (core.lastHitTaken?.seq ?? 0))
        #expect(core.cast(card: 5))
        var refused = RREnvelope()
        refused.tourneyCastResult.castID = wire.casts.last?.castID ?? 0
        refused.tourneyCastResult.status = .tourneyCastNoPower
        core.receive(refused, live: false)
        #expect(core.lastResult?.kind == .refused(.noPower) && core.lastResult?.card == 5)
    }

    /// Task 7 fix round 1 (M3): a FINISHED without an outcome is "no result": neither won nor lost is claimed, no result
    /// is shown, and the ladder comes back at once (the shell stops on `resultDone`). Kotlin twin, same vectors.
    @Test func aFinishedWithNoOutcomeClaimsNoResult() {
        let wire = Wire()
        let core = started(wire)
        core.receive(match(.live, msLeft: 180_000), live: false)
        core.receive(match(.finished), live: false)
        if case .finished = core.step { Issue.record("claimed a result") }
        #expect(!core.showingResult)
        #expect(core.resultDone)
        #expect(core.outcome == nil)
        #expect(!core.cast(card: 101))
        // With an outcome it is still won or lost by my slot.
        let other = started(Wire(), slot: 0)
        other.receive(match(.finished, winner: 0), live: false)
        #expect(other.step == .finished(won: true))
    }

    // MARK: - Task 7 fix round 2: host silence (Kotlin twin, same vectors)

    private func stateOf(_ ms: UInt32 = 120_000) -> RREnvelope {
        var e = RREnvelope()
        e.tourneyState.matchID = "r1m0"
        e.tourneyState.msLeft = ms
        e.tourneyState.heroes = [(0, 80, 100), (1, 30, 120)].map { slot, hp, max in
            var h = RRTourneyHeroState(); h.slot = UInt32(slot); h.hp = UInt32(hp); h.maxHp = UInt32(max); return h
        }
        return e
    }

    /// The host vanished mid-duel: no message for 10 s → connecting (back works again, the hub keeps retrying).
    @Test func hostSilenceDuringLiveFallsBackToConnecting() {
        let wire = Wire()
        let core = started(wire)
        core.receive(match(.live, msLeft: 180_000), live: false)
        wire.nowMs += 9_900; core.tick()
        #expect(core.step == .live)
        wire.nowMs += 100; core.tick()
        #expect(core.step == .connecting)
        #expect(!core.cast(card: 101))
        // The host comes back: its messages restore the step as usual.
        core.receive(match(.live, msLeft: 100_000), live: false)
        #expect(core.step == .live)
        // The countdown falls back the same way.
        let w = Wire(); w.nowMs = 50_000
        let other = started(w)
        other.receive(match(.countdown, msLeft: 3_000), live: false)
        if case .countdown = other.step {} else { Issue.record("not counting down") }
    }

    /// Every message from the host restarts the silence clock (a live duel gets TourneyState at 10 Hz).
    @Test func aStateArrivingResetsTheSilenceClock() {
        let wire = Wire()
        let core = started(wire)
        core.receive(match(.live, msLeft: 180_000), live: false)
        wire.nowMs += 9_000; core.tick()
        core.receive(stateOf(), live: true)
        wire.nowMs += 9_000; core.tick()
        #expect(core.step == .live)
        wire.nowMs += 1_000; core.tick()
        #expect(core.step == .connecting)
        // Countdown: silence counts from the last TourneyMatch.
        let w2 = Wire()
        let cd = started(w2)
        cd.receive(match(.countdown, msLeft: 30_000), live: false)
        w2.nowMs += 9_999; cd.tick()
        if case .countdown = cd.step {} else { Issue.record("not counting down") }
        w2.nowMs += 1; cd.tick()
        #expect(cd.step == .connecting)
    }

    /// Fix round 3: a stall on a stream that stays open. After the silence fallback the host's TourneyState resumes (it
    /// sends TourneyMatch LIVE only at the start or on a re-hello): the state for my match restores live and a cast goes
    /// out. A countdown is restored by its next TourneyMatch. Kotlin twin, same vectors.
    @Test func aStateAfterTheSilenceFallbackRestoresLive() {
        let wire = Wire()
        let core = started(wire)
        core.receive(match(.live, msLeft: 180_000), live: false)
        wire.nowMs += TourneyMatchClientCore.hostSilenceMs; core.tick()
        #expect(core.step == .connecting)
        // Another match's state changes nothing.
        var other = stateOf()
        other.tourneyState.matchID = "r9m9"
        core.receive(other, live: true)
        #expect(core.step == .connecting)
        core.receive(stateOf(), live: true)
        #expect(core.step == .live)
        #expect(core.cast(card: 101))
        #expect(wire.casts.map(\.cardID) == [101])
        // The silence clock restarted with that state.
        wire.nowMs += 9_900; core.tick()
        #expect(core.step == .live)
        // Countdown: its next TourneyMatch restores it.
        let w2 = Wire()
        let cd = started(w2)
        cd.receive(match(.countdown, msLeft: 30_000), live: false)
        w2.nowMs += TourneyMatchClientCore.hostSilenceMs; cd.tick()
        #expect(cd.step == .connecting)
        cd.receive(match(.countdown, msLeft: 2_000), live: false)
        #expect(cd.step == .countdown(secondsLeft: 2))
    }

    /// The back gate follows: blocked during the duel, open again once the host's silence dropped it to connecting.
    @Test func canGoBackAgainAfterHostSilence() {
        let wire = Wire()
        let core = started(wire)
        core.receive(match(.live, msLeft: 180_000), live: false)
        func back() -> Bool {
            let duel: Bool = { if case .countdown = core.step { return true }; return core.step == .live }()
            return MainMenu.canGoBack(screen: .tournament, seated: false, inMatch: false, inTourneyDuel: duel)
        }
        #expect(!back())
        wire.nowMs += TourneyMatchClientCore.hostSilenceMs; core.tick()
        #expect(back())
    }

    // MARK: - Fix round 1

    /// I1: the hub's peer list is a 250 ms snapshot. A "not open" read right after the welcome (the link was never seen
    /// open) keeps Ready; only an open link that then closes says connecting, and the next welcome brings Ready back.
    @Test func aStaleLinkReadRightAfterTheWelcomeKeepsReady() {
        let wire = Wire()
        let core = started(wire)
        #expect(core.step == .ready)
        core.link(ctrlOpen: false)
        #expect(core.step == .ready)
        core.link(ctrlOpen: true)
        core.link(ctrlOpen: true)
        #expect(core.step == .ready)
        core.link(ctrlOpen: false)
        #expect(core.step == .connecting)
        // Still closed: nothing more; the reconnect's welcome brings Ready back.
        core.link(ctrlOpen: false)
        core.receive(welcome(.fighter), live: false)
        #expect(core.step == .ready)
        // A stale read after that second welcome keeps Ready again.
        core.link(ctrlOpen: false)
        #expect(core.step == .ready)
    }

    /// A live duel keeps its screen when the link drops (the hero stands idle; same slot on reconnect).
    @Test func aDropMidDuelKeepsTheDuel() {
        let wire = Wire()
        let core = started(wire)
        core.receive(match(.live, msLeft: 180_000), live: false)
        core.link(ctrlOpen: true)
        core.link(ctrlOpen: false)
        #expect(core.step == .live)
    }

    // MARK: - Final fix wave (Kotlin twin, same names and vectors)

    /// Review #1: the host relaunched mid-duel and reset the match to `called`. The phone's hub reconnects, the host
    /// welcomes it (FIGHTER, a Ready goes out) and sends CALLED: back to ready (YOU'RE UP), the dead duel's clock and heroes
    /// gone, no cast. START MATCH then plays it again.
    @Test func calledDuringLiveGoesBackToReady() {
        let wire = Wire()
        let core = started(wire)
        core.receive(match(.live, msLeft: 180_000), live: false)
        core.receive(stateOf(), live: true)
        #expect(core.step == .live)
        let readies = wire.readies.count
        core.receive(welcome(.fighter), live: false)
        #expect(wire.readies.count == readies + 1)
        core.receive(match(.called), live: false)
        #expect(core.step == .ready)
        #expect(core.me == nil && core.opponent == nil)
        #expect(core.secondsLeft == 0)
        #expect(!core.cast(card: 101))
        #expect(wire.casts.isEmpty)
        // Ready is not a duel: the silence clock doesn't drop it.
        wire.nowMs += TourneyMatchClientCore.hostSilenceMs; core.tick()
        #expect(core.step == .ready)
        core.receive(match(.countdown, msLeft: 3_000), live: false)
        #expect(core.step == .countdown(secondsLeft: 3))
        core.receive(match(.live, msLeft: 180_000), live: false)
        #expect(core.cast(card: 101))
    }

    @Test func calledDuringCountdownGoesBackToReady() {
        let wire = Wire()
        let core = started(wire)
        core.receive(match(.countdown, msLeft: 3_000), live: false)
        #expect(core.step == .countdown(secondsLeft: 3))
        core.receive(match(.called), live: false)
        #expect(core.step == .ready)
        #expect(core.countdownEndsAtMs == nil)
        // The countdown's clock no longer moves the step.
        wire.nowMs += 1_000; core.tick()
        #expect(core.step == .ready)
        // A FINISHED result on screen is left alone (the gate decides).
        let w2 = Wire()
        let done = started(w2)
        done.receive(match(.finished, winner: 0), live: false)
        done.receive(match(.called), live: false)
        #expect(done.step == .finished(won: true))
    }

    /// Review #1, the phone first: its hello reaches the relaunched host before it adopted the tournament, so it gets
    /// NONE: connecting at once (not after 10 s of a frozen duel), hello again every 2 s, then ready on the FIGHTER welcome.
    @Test func noneWelcomeDuringLiveGoesToConnecting() {
        let wire = Wire()
        let core = started(wire)
        core.receive(match(.live, msLeft: 180_000), live: false)
        core.receive(stateOf(), live: true)
        core.receive(welcome(.none), live: false)
        #expect(core.step == .connecting)
        #expect(core.me == nil)
        #expect(!core.cast(card: 101))
        // A state still in flight doesn't bring the duel back (no seat now).
        core.receive(stateOf(), live: true)
        #expect(core.step == .connecting)
        let before = wire.hellos.count
        wire.nowMs += TourneyMatchClientCore.helloRetryMs; core.tick()
        #expect(wire.hellos.count == before + 2)
        core.receive(welcome(.fighter), live: false)
        #expect(core.step == .ready)
        core.receive(match(.called), live: false)
        #expect(core.step == .ready)
    }

    /// Review #4: the Raid's `rr_ctrl` broadcasts reach every peer of the table's hub; they (and another match's
    /// messages) don't restart the silence clock, so a host that stopped serving the match still drops the duel.
    @Test func aRaidMessageDoesNotResetTheSilenceClock() {
        let wire = Wire()
        let core = started(wire)
        core.receive(match(.live, msLeft: 180_000), live: false)
        wire.nowMs += 9_000; core.tick()
        var raid = RREnvelope()
        raid.phase = RRPhaseChange()
        core.receive(raid, live: false)
        core.receive(match(.live, msLeft: 1_000, id: "r9m9"), live: false)
        var other = stateOf()
        other.tourneyState.matchID = "r9m9"
        core.receive(other, live: true)
        #expect(core.step == .live)
        wire.nowMs += 1_000; core.tick()
        #expect(core.step == .connecting)
    }

    private typealias Gate = TourneyMatchGate
    private static let m1 = TourneyMatchGate.Match(tournamentID: "t", matchID: "r1m0")
    private static let m2 = TourneyMatchGate.Match(tournamentID: "t", matchID: "r2m0")

    /// M1: "You won!" keeps its ~4 s when my next match is called meanwhile; then the next match starts.
    @Test func theResultKeepsItsTimeWhenTheNextMatchIsCalled() {
        #expect(Gate.decide(screenActive: true, target: Self.m2, running: Self.m1, showingResult: true, shown: nil) == .keep)
        #expect(Gate.decide(screenActive: true, target: Self.m2, running: nil, showingResult: false, shown: Self.m1) == .start)
        #expect(Gate.decide(screenActive: true, target: Self.m2, running: Self.m1, showingResult: false, shown: nil) == .start)
    }

    /// M2: a result already shown is not shown again while the document still names that match (a slow `played` write).
    @Test func aShownResultIsNotRepeatedWhileTheDocumentLags() {
        #expect(Gate.decide(screenActive: true, target: Self.m1, running: nil, showingResult: false, shown: Self.m1) == .none)
        #expect(Gate.decide(screenActive: true, target: Self.m1, running: nil, showingResult: false, shown: nil) == .start)
        #expect(Gate.decide(screenActive: true, target: Self.m1, running: Self.m1, showingResult: false, shown: nil) == .start)
    }

    /// Task 7 (Kotlin first): a shown match is forgotten once the document names it `called` after having named it
    /// `live` since it was shown (a host relaunched after a failed `played` write calls it again), so it starts again; a
    /// document that still says `live` (a slow write), or another match, keeps the memory. Kotlin twin, same vectors.
    @Test func aShownMatchCalledAgainAfterItWasLiveStartsAgain() {
        var shown: Gate.Shown? = Gate.Shown(match: Self.m1)
        // The document lags: still live. Shown stays, nothing starts.
        shown = Gate.shownAfter(shown, target: Self.m1, targetLive: true)
        #expect(Gate.decide(screenActive: true, target: Self.m1, running: nil, showingResult: false, shown: shown?.match) == .none)
        shown = Gate.shownAfter(shown, target: Self.m1, targetLive: true)
        #expect(shown?.match == Self.m1)
        // Another match or none: the memory stays.
        #expect(Gate.shownAfter(shown, target: Self.m2, targetLive: false) == shown)
        #expect(Gate.shownAfter(shown, target: nil, targetLive: false) == shown)
        // Called again after live: forgotten, and it starts.
        shown = Gate.shownAfter(shown, target: Self.m1, targetLive: false)
        #expect(shown == nil)
        #expect(Gate.decide(screenActive: true, target: Self.m1, running: nil, showingResult: false, shown: shown?.match) == .start)
        // Shown while the document still said called (its live write slow): a called read alone doesn't forget it.
        let early = Gate.Shown(match: Self.m1)
        #expect(Gate.shownAfter(early, target: Self.m1, targetLive: false) == early)
        #expect(Gate.shownAfter(Gate.shownAfter(early, target: Self.m1, targetLive: true), target: Self.m1, targetLive: false) == nil)
    }

    /// Up gone: stop, unless the result is on screen; leaving the screen always stops.
    @Test func stopRules() {
        #expect(Gate.decide(screenActive: true, target: nil, running: Self.m1, showingResult: false, shown: nil) == .stop)
        #expect(Gate.decide(screenActive: true, target: nil, running: Self.m1, showingResult: true, shown: nil) == .keep)
        #expect(Gate.decide(screenActive: false, target: Self.m1, running: Self.m1, showingResult: true, shown: nil) == .stop)
        #expect(Gate.decide(screenActive: true, target: nil, running: nil, showingResult: false, shown: nil) == .none)
        #expect(Gate.decide(screenActive: false, target: nil, running: nil, showingResult: false, shown: nil) == .none)
    }
}

// MARK: - Phase 5: watching (Task 5; Kotlin twin Task 6, the same names and vectors)

/// Two other players: the match a spectator watches (side A slot 0, side B slot 1).
private let sideA = Data([0x0c, 0x0c])
private let sideB = Data([0x0d, 0x0d])

private extension Wire {
    /// Everything but hellos (a spectator sends nothing else).
    var nonHellos: [RREnvelope] { sent.map(\.envelope).filter { if case .tourneyHello = $0.body { return false }; return true } }
    func helloBodies() -> [RRTourneyHello] { sent.compactMap { if case .tourneyHello(let h) = $0.envelope.body { return h }; return nil } }
}

private func spectatorWelcome(match: String = "r1m0") -> RREnvelope {
    var e = RREnvelope()
    e.tourneyWelcome.role = .spectator
    e.tourneyWelcome.matchID = match
    return e
}

private func noneWelcome(full: Bool) -> RREnvelope {
    var e = RREnvelope()
    e.tourneyWelcome.role = .none
    e.tourneyWelcome.full = full
    return e
}

/// A match between `sideA` and `sideB` (or `seats` in slot order).
private func watched(_ phase: RRTourneyPhase, msLeft: UInt32 = 0, winner: Int32? = nil, id: String = "r1m0",
                     seats: [Data] = [sideA, sideB], forfeit: Bool = false) -> RREnvelope {
    var e = RREnvelope()
    e.tourneyMatch.matchID = id
    e.tourneyMatch.phase = phase
    e.tourneyMatch.stageID = "lava_bridge"
    e.tourneyMatch.msLeft = msLeft
    e.tourneyMatch.seats = seats.enumerated().map { i, p in
        var s = RRTourneySeat(); s.slot = UInt32(i); s.playerID = p; s.heroClass = i == 0 ? "warrior" : "mage"; s.ready = true
        return s
    }
    if let winner {
        e.tourneyMatch.outcome.winnerSlot = winner
        e.tourneyMatch.outcome.end = winner < 0 ? .replay : (forfeit ? .forfeit : .knockout)
    }
    return e
}

/// A spectator's State: no hand, no power. Side A 80/100 (weakness fire), side B 30/120 (glowing).
private func watchedState(id: String = "r1m0", msLeft: UInt32 = 120_000) -> RREnvelope {
    var e = RREnvelope()
    e.tourneyState.matchID = id
    e.tourneyState.msLeft = msLeft
    e.tourneyState.heroes = [(0, 80, 100), (1, 30, 120)].map { slot, hp, max in
        var h = RRTourneyHeroState()
        h.slot = UInt32(slot); h.hp = UInt32(hp); h.maxHp = UInt32(max); h.weakness = "fire"; h.glowing = slot == 1
        return h
    }
    return e
}

private func hitOf(caster: UInt32, target: UInt32, card: UInt32, damage: UInt32 = 0, weakness: Bool = false,
                   poison: Bool = false) -> RREnvelope {
    var e = RREnvelope()
    e.tourneyHit.casterSlot = caster; e.tourneyHit.targetSlot = target; e.tourneyHit.cardID = card
    e.tourneyHit.damage = damage; e.tourneyHit.weakness = weakness; e.tourneyHit.poison = poison
    return e
}

private func watching(_ wire: Wire, match: String = "r1m0") -> TourneyMatchClientCore {
    let core = makeCore(wire)
    core.watch(tournamentID: "t1", playerID: me, heroID: "hero-1", codeHash: Data([1, 2]))
    core.receive(spectatorWelcome(match: match), live: false)
    return core
}

extension TourneyMatchClientCoreTests {
    /// WATCH says `TourneyHello { watch: true }` on both topics (and as every new stream's hello); WATCH again for the
    /// same tournament says nothing more.
    @Test func watchSaysHelloWithWatch() {
        let wire = Wire()
        let core = makeCore(wire)
        core.watch(tournamentID: "t1", playerID: me, heroID: "hero-1", codeHash: Data([1, 2]))
        #expect(core.step == .connecting)
        #expect(core.feed == nil)
        let hellos = wire.helloBodies()
        #expect(hellos.count == 2)
        #expect(Set(wire.hellos.map(\.1)) == [false, true])
        #expect(hellos.allSatisfy { $0.watch && $0.playerID == me && $0.tournamentID == "t1" && $0.heroID == "hero-1" && $0.protocolVersion == 10 })
        guard case .tourneyHello(let h) = core.helloEnvelope.body else { Issue.record("no hello"); return }
        #expect(h.watch)
        core.watch(tournamentID: "t1", playerID: me, heroID: "hero-1", codeHash: Data([1, 2]))
        #expect(wire.hellos.count == 2)
        #expect(wire.readies.isEmpty)
    }

    /// SPECTATOR → watching (no Ready); the match it names arrives as `TourneyMatch` and becomes the feed. A SPECTATOR
    /// welcome with no match ("") → watching, the feed waiting.
    @Test func spectatorWelcomeStartsWatching() {
        let wire = Wire()
        let core = watching(wire)
        #expect(core.step == .watching)
        #expect(wire.readies.isEmpty)
        core.receive(watched(.called), live: false)
        #expect(core.feed?.matchID == "r1m0")
        #expect(core.feed?.phase == .called)
        #expect(core.mySlot == nil)
        let idle = watching(Wire(), match: "")
        #expect(idle.step == .watching)
        #expect(idle.feed == TourneyWatchFeed(matchID: "", phase: .waiting, msLeft: 0, heroes: [:], hits: []))
    }

    /// Review Focus 2: NONE + full → watchFull, hello again every 15 s (not 2 s); a SPECTATOR welcome then → watching,
    /// and the retries stop.
    @Test func fullRetriesAfterWatchRetryMs() {
        let wire = Wire()
        let core = makeCore(wire)
        core.watch(tournamentID: "t1", playerID: me, heroID: "hero-1", codeHash: Data())
        core.receive(noneWelcome(full: true), live: false)
        #expect(core.step == .watchFull)
        #expect(core.feed == nil)
        #expect(TourneyMatchClientCore.watchRetryMs == 15_000)
        wire.nowMs += 14_900; core.tick()
        #expect(wire.hellos.count == 2)
        wire.nowMs += 100; core.tick()
        #expect(wire.hellos.count == 4)
        #expect(wire.helloBodies().allSatisfy { $0.watch })
        core.receive(spectatorWelcome(), live: false)
        #expect(core.step == .watching)
        // The full retries stop (the host speaks at +5 s, so the idle hello of `watchIdleHelloMs` isn't due either).
        wire.nowMs += 5_000
        core.receive(watched(.called), live: false)
        wire.nowMs += 10_000; core.tick()
        #expect(wire.hellos.count == 4)
    }

    /// Review Focus 4: NONE (not full) while watching → connecting, the feed gone, hello again every 2 s; a State still
    /// in flight doesn't bring the watch back; the next SPECTATOR welcome does.
    @Test func noneWelcomeWhileWatchingGoesToConnecting() {
        let wire = Wire()
        let core = watching(wire)
        core.receive(watched(.live, msLeft: 180_000), live: false)
        core.receive(watchedState(), live: true)
        core.receive(noneWelcome(full: false), live: false)
        #expect(core.step == .connecting)
        #expect(core.feed == nil)
        core.receive(watchedState(), live: true)
        #expect(core.step == .connecting)
        #expect(core.feed == nil)
        wire.nowMs += 1_900; core.tick()
        #expect(wire.hellos.count == 2)
        wire.nowMs += 100; core.tick()
        #expect(wire.hellos.count == 4)
        #expect(wire.helloBodies().allSatisfy { $0.watch })
        core.receive(spectatorWelcome(), live: false)
        #expect(core.step == .watching)
    }

    /// Review Focus 4: a countdown or live match with no message from the host for 10 s → connecting and hello again at
    /// once, then every 2 s; the SPECTATOR welcome brings it back with no tap. Between matches the host sends nothing,
    /// so the waiting feed is never dropped for silence; it only says hello again (watching) every `watchIdleHelloMs`
    /// (fix round 1 of Task 8: a spectator the host had dropped finds out).
    @Test func silenceWhileWatchingGoesToConnecting() {
        let wire = Wire()
        let core = watching(wire)
        core.receive(watched(.live, msLeft: 180_000), live: false)
        wire.nowMs += 9_900; core.tick()
        #expect(core.step == .watching)
        wire.nowMs += 100; core.tick()
        #expect(core.step == .connecting)
        #expect(wire.hellos.count == 4)
        wire.nowMs += 2_000; core.tick()
        #expect(wire.hellos.count == 6)
        core.receive(spectatorWelcome(), live: false)
        #expect(core.step == .watching)
        let w2 = Wire()
        let idle = watching(w2, match: "")
        w2.nowMs += 14_900; idle.tick()
        #expect(w2.hellos.count == 2)
        w2.nowMs += 100; idle.tick()
        #expect(idle.step == .watching)
        #expect(idle.feed?.phase == .waiting)
        #expect(w2.hellos.count == 4)
    }

    /// Review Focus 5: FINISHED shows the winner for `resultMs`, then the waiting feed; the next match's CALLED,
    /// countdown and LIVE follow on the same streams (no hello), with the last match's hits and heroes gone.
    @Test func watchingFollowsTheNextMatch() {
        let wire = Wire()
        let core = watching(wire)
        core.receive(watched(.live, msLeft: 180_000), live: false)
        core.receive(watchedState(), live: true)
        core.receive(hitOf(caster: 0, target: 1, card: 7, damage: 12), live: false)
        core.receive(watched(.finished, winner: 1), live: false)
        #expect(core.feed?.phase == .finished(winnerSlot: 1))
        #expect(core.step == .watching)
        wire.nowMs += 3_900; core.tick()
        #expect(core.feed?.phase == .finished(winnerSlot: 1))
        wire.nowMs += 200; core.tick()
        #expect(core.feed?.phase == .waiting)
        #expect(core.step == .watching)
        core.receive(watched(.called, id: "r1m1"), live: false)
        #expect(core.feed?.matchID == "r1m1")
        #expect(core.feed?.phase == .called)
        #expect(core.feed?.hits == [])
        #expect(core.feed?.heroes == [:])
        core.receive(watched(.countdown, msLeft: 3_000, id: "r1m1"), live: false)
        #expect(core.feed?.phase == .countdown)
        #expect(core.feed?.msLeft == 3_000)
        #expect(core.countdownEndsAtMs == wire.nowMs + 3_000)
        core.receive(watched(.live, msLeft: 180_000, id: "r1m1"), live: false)
        #expect(core.feed?.phase == .live)
        #expect(core.secondsLeft == 180)
        #expect(core.step == .watching)
        #expect(wire.hellos.count == 2)
    }

    /// Review Focus 1: my own match is called while watching (CALLED reaches the spectator; the document says up):
    /// `start` keeps the hub and says hello with `watch: false` on both topics; the FIGHTER welcome makes it ready.
    @Test func upWhileWatchingSwitchesToFighter() {
        let wire = Wire()
        let core = watching(wire)
        core.receive(watched(.live, msLeft: 180_000), live: false)
        core.receive(watched(.called, id: "r1m1", seats: [them, me]), live: false)
        #expect(core.feed?.matchID == "r1m1")
        core.start(tournamentID: "t1", matchID: "r1m1", playerID: me, heroID: "hero-1", codeHash: Data(), botMode: false)
        #expect(core.step == .connecting)
        #expect(core.feed == nil)
        let hellos = wire.helloBodies()
        #expect(hellos.count == 4)
        #expect(hellos.suffix(2).allSatisfy { !$0.watch && $0.tournamentID == "t1" })
        guard case .tourneyHello(let h) = core.helloEnvelope.body else { Issue.record("no hello"); return }
        #expect(!h.watch)
        core.receive(welcome(.fighter, slot: 1, match: "r1m1"), live: false)
        #expect(core.step == .ready)
        #expect(core.mySlot == 1)
        #expect(wire.readies.count == 1)
        core.receive(watched(.live, msLeft: 180_000, id: "r1m1", seats: [them, me]), live: false)
        #expect(core.cast(card: 101))
        #expect(wire.casts.map(\.targetSlot) == [0])
    }

    /// A spectator never casts or aims, not even with auto-play set (a changed app would be ignored by the host anyway).
    @Test func spectatorSendsNoCastOrAim() {
        let wire = Wire()
        let core = watching(wire)
        core.autoPick = { _, _ in 101 }
        core.receive(watched(.live, msLeft: 180_000), live: false)
        core.receive(watchedState(), live: true)
        #expect(!core.cast(card: 101))
        core.aim(card: 101, progress: 0.5)
        core.endAim()
        wire.nowMs += 2_000; core.tick()
        wire.nowMs += 2_000; core.tick()
        #expect(wire.nonHellos.isEmpty)
    }

    /// The spectator's State fills the feed's heroes (no hand, no power) and time; every TourneyHit becomes a numbered
    /// feed hit, newest first (self-cast: caster = target, not poison). Another match's State changes nothing.
    @Test func spectatorStateFillsTheFeed() {
        let wire = Wire()
        let core = watching(wire)
        core.receive(watched(.live, msLeft: 180_000), live: false)
        core.receive(watchedState(), live: true)
        let feed = core.feed
        #expect(feed?.msLeft == 120_000)
        #expect(feed?.heroes[0] == TourneyHeroSnapshot(hp: 80, maxHp: 100, powerMilli: 0, hand: [], weakness: "fire", glowing: false, knockedOut: false))
        #expect(feed?.heroes[1] == TourneyHeroSnapshot(hp: 30, maxHp: 120, powerMilli: 0, hand: [], weakness: "fire", glowing: true, knockedOut: false))
        #expect(core.secondsLeft == 120)
        #expect(core.me == nil && core.opponent == nil)
        core.receive(hitOf(caster: 0, target: 1, card: 7, damage: 12, weakness: true), live: false)
        core.receive(hitOf(caster: 1, target: 1, card: 9), live: false)
        core.receive(hitOf(caster: 1, target: 0, card: 0, damage: 3, poison: true), live: false)
        #expect(core.feed?.hits == [
            TourneyWatchHit(seq: 3, caster: 1, target: 0, card: 0, damage: 3, weakness: false, blocked: false, reflected: false,
                            knockedOut: false, poison: true, selfCast: false),
            TourneyWatchHit(seq: 2, caster: 1, target: 1, card: 9, damage: 0, weakness: false, blocked: false, reflected: false,
                            knockedOut: false, poison: false, selfCast: true),
            TourneyWatchHit(seq: 1, caster: 0, target: 1, card: 7, damage: 12, weakness: true, blocked: false, reflected: false,
                            knockedOut: false, poison: false, selfCast: false),
        ])
        var other = watchedState(id: "r9m9", msLeft: 5_000)
        other.tourneyState.heroes[0].hp = 1
        core.receive(other, live: true)
        #expect(core.feed?.heroes[0]?.hp == 80)
        #expect(core.feed?.msLeft == 120_000)
    }

    // MARK: Fix round 1 (Kotlin twin, the same names and vectors)

    /// A result already shown is not shown again for the same match id (a re-welcome before NEXT MATCH repeats FINISHED);
    /// another match's result is. A REPLAY shown is not repeated either, until that match counts down again.
    @Test func aRepeatedFinishedDoesNotShowTheResultAgain() {
        let wire = Wire()
        let core = watching(wire)
        core.receive(watched(.live, msLeft: 180_000), live: false)
        core.receive(watched(.finished, winner: 1), live: false)
        wire.nowMs += 4_100; core.tick()
        #expect(core.feed?.phase == .waiting)
        core.receive(watched(.finished, winner: 1), live: false)
        #expect(core.feed?.phase == .waiting)
        wire.nowMs += 4_100; core.tick()
        #expect(core.feed?.phase == .waiting)
        // The next match's result shows.
        core.receive(watched(.called, id: "r1m1"), live: false)
        core.receive(watched(.live, msLeft: 180_000, id: "r1m1"), live: false)
        core.receive(watched(.finished, winner: 0, id: "r1m1"), live: false)
        #expect(core.feed?.phase == .finished(winnerSlot: 0))
        // REPLAY: shown once, then called; a repeat stays called; after a new countdown it shows again.
        let w2 = Wire()
        let rp = watching(w2)
        rp.receive(watched(.live, msLeft: 180_000), live: false)
        rp.receive(watched(.replay, winner: -1), live: false)
        #expect(rp.feed?.phase == .replay)
        w2.nowMs += 4_100; rp.tick()
        #expect(rp.feed?.phase == .called)
        rp.receive(watched(.replay, winner: -1), live: false)
        #expect(rp.feed?.phase == .called)
        rp.receive(watched(.countdown, msLeft: 3_000), live: false)
        rp.receive(watched(.live, msLeft: 180_000), live: false)
        rp.receive(watched(.replay, winner: -1), live: false)
        #expect(rp.feed?.phase == .replay)
    }

    /// The final: the `done` document can sync before the stream's FINISHED. Watching is kept while the tournament runs,
    /// while a result shows, and while the feed counts down or is live until the host has been quiet `hostSilenceMs`;
    /// otherwise it ends (`TourneyWatchGate.keep`).
    @Test func theFinalsResultShowsEvenIfTheDocumentEndsFirst() {
        typealias G = TourneyWatchGate
        #expect(G.keep(running: true, cancelled: false, phase: nil, hostQuietMs: 0))
        #expect(G.keep(running: true, cancelled: false, phase: .waiting, hostQuietMs: 60_000))
        #expect(G.keep(running: false, cancelled: false, phase: .live, hostQuietMs: 0))
        #expect(G.keep(running: false, cancelled: false, phase: .live, hostQuietMs: 9_999))
        #expect(!G.keep(running: false, cancelled: false, phase: .live, hostQuietMs: 10_000))
        #expect(G.keep(running: false, cancelled: false, phase: .countdown, hostQuietMs: 5_000))
        #expect(G.keep(running: false, cancelled: false, phase: .finished(winnerSlot: 1), hostQuietMs: 60_000))
        #expect(G.keep(running: false, cancelled: false, phase: .replay, hostQuietMs: 60_000))
        #expect(!G.keep(running: false, cancelled: false, phase: .waiting, hostQuietMs: 0))
        #expect(!G.keep(running: false, cancelled: false, phase: .called, hostQuietMs: 0))
        #expect(!G.keep(running: false, cancelled: false, phase: nil, hostQuietMs: 0))
        // With the core: the document ends mid-final, then FINISHED arrives; the winner shows for resultMs, then it ends.
        let wire = Wire()
        let core = watching(wire)
        core.receive(watched(.live, msLeft: 180_000), live: false)
        wire.nowMs += 3_000
        #expect(core.hostQuietMs == 3_000)
        #expect(G.keep(running: false, cancelled: false, phase: core.feed?.phase, hostQuietMs: core.hostQuietMs))
        core.receive(watched(.finished, winner: 0), live: false)
        #expect(core.hostQuietMs == 0)
        #expect(G.keep(running: false, cancelled: false, phase: core.feed?.phase, hostQuietMs: core.hostQuietMs))
        wire.nowMs += 4_100; core.tick()
        #expect(!G.keep(running: false, cancelled: false, phase: core.feed?.phase, hostQuietMs: core.hostQuietMs))
    }

    /// Task 6 ruling (both twins): the "result shown" mark for a match is cleared by its CALLED and LIVE too, not only by
    /// its COUNTDOWN, so a restarted match (a relaunched host calls it again, or resumes it live) shows its result again.
    @Test func aRestartedMatchShowsItsResultAgain() {
        let wire = Wire()
        let core = watching(wire)
        core.receive(watched(.live, msLeft: 180_000), live: false)
        core.receive(watched(.finished, winner: 1), live: false)
        wire.nowMs += 4_100; core.tick()
        #expect(core.feed?.phase == .waiting)
        // Called again (a relaunched host): its next result shows.
        core.receive(watched(.called), live: false)
        #expect(core.feed?.phase == .called)
        core.receive(watched(.live, msLeft: 180_000), live: false)
        core.receive(watched(.finished, winner: 0), live: false)
        #expect(core.feed?.phase == .finished(winnerSlot: 0))
        // LIVE alone (the host resumes the match): the same winner shows again.
        let w2 = Wire()
        let lv = watching(w2)
        lv.receive(watched(.live, msLeft: 180_000), live: false)
        lv.receive(watched(.finished, winner: 1), live: false)
        w2.nowMs += 4_100; lv.tick()
        #expect(lv.feed?.phase == .waiting)
        lv.receive(watched(.live, msLeft: 60_000), live: false)
        #expect(lv.feed?.phase == .live)
        lv.receive(watched(.finished, winner: 1), live: false)
        #expect(lv.feed?.phase == .finished(winnerSlot: 1))
        // A REPLAY shown, then the match called again: its next REPLAY shows.
        let w3 = Wire()
        let rp = watching(w3)
        rp.receive(watched(.live, msLeft: 180_000), live: false)
        rp.receive(watched(.replay, winner: -1), live: false)
        w3.nowMs += 4_100; rp.tick()
        #expect(rp.feed?.phase == .called)
        rp.receive(watched(.called), live: false)
        rp.receive(watched(.replay, winner: -1), live: false)
        #expect(rp.feed?.phase == .replay)
    }

    // MARK: Task 8 fix round 1 (Kotlin twin, the same names and vectors)

    /// Bug 1, the phone's half: welcomed `watching` while the match was only called, then dropped by the host (no State,
    /// no countdown ever comes). The host is quiet while a match is only called, so the 10 s silence rule (countdown and
    /// live only) never fired and the screen sat empty for minutes. Now, with nothing from the host for
    /// `watchIdleHelloMs` while no duel is on, the phone says hello again (watch: true), keeping its screen; the host's
    /// welcome and the match's phase put it back on the feed.
    @Test func aCalledWatchWithNoMessageSaysHelloAgain() {
        #expect(TourneyMatchClientCore.watchIdleHelloMs == 15_000)
        let wire = Wire()
        let core = watching(wire)
        core.receive(watched(.called), live: false)
        wire.nowMs += 14_900; core.tick()
        #expect(wire.hellos.count == 2)
        wire.nowMs += 100; core.tick()
        #expect(wire.hellos.count == 4)
        #expect(wire.helloBodies().allSatisfy { $0.watch })
        #expect(core.step == .watching)
        #expect(core.feed?.phase == .called)
        // Not again until another quiet spell.
        wire.nowMs += 1_000; core.tick()
        #expect(wire.hellos.count == 4)
        // The host's answer: the welcome and the match's countdown; the feed follows.
        core.receive(spectatorWelcome(), live: false)
        core.receive(watched(.countdown, msLeft: 3_000), live: false)
        #expect(core.feed?.phase == .countdown)
        #expect(core.step == .watching)
        // A welcome with no TourneyMatch yet (the feed nil) is covered too.
        let w2 = Wire()
        let bare = watching(w2)
        #expect(bare.feed == nil)
        w2.nowMs += 15_000; bare.tick()
        #expect(w2.hellos.count == 4)
        #expect(bare.step == .watching)
    }

    /// Bug 3: the `played` document reached the winner before the stream's FINISHED (or FINISHED never came: its streams
    /// were down), the gate saw no match up and stopped the client, and "You won!" never showed. The document's result
    /// now finishes the duel (`documentResult`), so the gate keeps it for `resultMs`, then the ladder.
    @Test func theDocumentsResultFinishesTheDuelWhenFinishedNeverCame() {
        typealias G = TourneyMatchGate
        let wire = Wire()
        let core = started(wire, slot: 1)
        core.receive(match(.live, msLeft: 180_000, meSecond: true), live: false)
        let running = G.Match(tournamentID: "t1", matchID: "r1m0")
        // Before: no match up any more, no result on screen → the gate stops it (the hardware bug).
        #expect(G.decide(screenActive: true, target: nil, running: running, showingResult: core.showingResult, shown: nil) == .stop)
        core.documentResult(matchID: "r1m0", winnerSlot: 1)
        #expect(core.step == .finished(won: true))
        #expect(core.showingResult)
        #expect(G.decide(screenActive: true, target: nil, running: running, showingResult: core.showingResult, shown: nil) == .keep)
        // My next match called meanwhile: still kept while the result shows.
        let next = G.Match(tournamentID: "t1", matchID: "r2m0")
        #expect(G.decide(screenActive: true, target: next, running: running, showingResult: core.showingResult, shown: nil) == .keep)
        // FINISHED arriving late changes nothing on screen.
        core.receive(match(.finished, winner: 1, meSecond: true), live: false)
        #expect(core.step == .finished(won: true))
        wire.nowMs += 4_100; core.tick()
        #expect(core.resultDone)
        #expect(!core.showingResult)
        // The loser, after the host-silence fallback (its streams were down): lost, shown.
        let w2 = Wire()
        let lost = started(w2, slot: 0)
        lost.receive(match(.live, msLeft: 180_000), live: false)
        w2.nowMs += 10_000; lost.tick()
        #expect(lost.step == .connecting)
        lost.documentResult(matchID: "r1m0", winnerSlot: 1)
        #expect(lost.step == .finished(won: false))
        #expect(lost.showingResult)
    }

    /// `documentResult` changes nothing when the same result was already shown (phase 6: a different one corrects it,
    /// `aCorrectedResultShowsTheChangedLine`), for another match, before any seat (no welcome), or while watching.
    @Test func theDocumentsResultIsIgnoredWhenItDoesNotApply() {
        let wire = Wire()
        let core = started(wire, slot: 0)
        core.receive(match(.live, msLeft: 180_000), live: false)
        core.receive(match(.finished, winner: 0), live: false)
        core.documentResult(matchID: "r1m0", winnerSlot: 0)
        #expect(core.step == .finished(won: true))
        wire.nowMs += 4_100; core.tick()
        #expect(core.resultDone)
        core.documentResult(matchID: "r1m0", winnerSlot: 0)
        #expect(core.resultDone)
        #expect(!core.showingResult)
        let other = started(Wire(), slot: 0)
        other.receive(match(.live, msLeft: 180_000), live: false)
        other.documentResult(matchID: "r1m9", winnerSlot: 0)
        #expect(other.step == .live)
        let unseated = makeCore(Wire())
        unseated.start(tournamentID: "t1", matchID: "r1m0", playerID: me, heroID: "h", codeHash: Data(), botMode: false)
        unseated.documentResult(matchID: "r1m0", winnerSlot: 0)
        #expect(unseated.step == .connecting)
        let w = watching(Wire())
        w.receive(watched(.live, msLeft: 180_000), live: false)
        w.documentResult(matchID: "r1m0", winnerSlot: 0)
        #expect(w.step == .watching)
        #expect(w.feed?.phase == .live)
    }

    // MARK: Final fix wave (Kotlin twin, the same names and vectors)

    /// I2: NEXT MATCH pressed while a spectator still shows the last result: the next match's CALLED (and a re-welcome
    /// naming it) waits until the winner has been on screen for `resultMs`, then applies. A COUNTDOWN or LIVE of the new
    /// match doesn't wait (play has started), and the held CALLED is dropped.
    @Test func aCalledNextMatchWaitsForTheResult() {
        let wire = Wire()
        let core = watching(wire)
        core.receive(watched(.live, msLeft: 180_000), live: false)
        core.receive(watchedState(), live: true)
        core.receive(watched(.finished, winner: 1), live: false)
        wire.nowMs += 1_500; core.tick()
        core.receive(watched(.called, id: "r1m1", seats: [them, me]), live: false)
        core.receive(spectatorWelcome(match: "r1m1"), live: false)
        #expect(core.feed?.matchID == "r1m0")
        #expect(core.feed?.phase == .finished(winnerSlot: 1))
        #expect(core.seats.map(\.playerID) == [sideA, sideB])
        wire.nowMs += 2_400; core.tick()
        #expect(core.feed?.phase == .finished(winnerSlot: 1))
        wire.nowMs += 200; core.tick()
        #expect(core.feed?.matchID == "r1m1")
        #expect(core.feed?.phase == .called)
        #expect(core.feed?.heroes == [:])
        #expect(core.feed?.hits == [])
        #expect(core.seats.map(\.playerID) == [them, me])
        #expect(core.step == .watching)
        // A COUNTDOWN of the new match preempts the result; the held CALLED never comes back.
        let w2 = Wire()
        let cd = watching(w2)
        cd.receive(watched(.live, msLeft: 180_000), live: false)
        cd.receive(watched(.finished, winner: 0), live: false)
        w2.nowMs += 1_000; cd.tick()
        cd.receive(watched(.called, id: "r1m1"), live: false)
        #expect(cd.feed?.phase == .finished(winnerSlot: 0))
        cd.receive(watched(.countdown, msLeft: 3_000, id: "r1m1"), live: false)
        #expect(cd.feed?.matchID == "r1m1")
        #expect(cd.feed?.phase == .countdown)
        cd.receive(watched(.live, msLeft: 180_000, id: "r1m1"), live: false)
        w2.nowMs += 3_100; cd.tick()
        #expect(cd.feed?.phase == .live)
        // LIVE alone preempts too.
        let w3 = Wire()
        let lv = watching(w3)
        lv.receive(watched(.live, msLeft: 180_000), live: false)
        lv.receive(watched(.finished, winner: 0), live: false)
        lv.receive(watched(.called, id: "r1m1"), live: false)
        lv.receive(watched(.live, msLeft: 180_000, id: "r1m1"), live: false)
        #expect(lv.feed?.matchID == "r1m1")
        #expect(lv.feed?.phase == .live)
        w3.nowMs += 4_100; lv.tick()
        #expect(lv.feed?.phase == .live)
        // Phase 6: a duplicate CALLED inside the hold, and one more after the hold ended but before the next tick
        // (applied at once). The held call is dropped once applied, so no stale CALLED comes back after the next
        // match's result.
        let w4 = Wire()
        let dup = watching(w4)
        dup.receive(watched(.live, msLeft: 180_000), live: false)
        dup.receive(watched(.finished, winner: 1), live: false)
        w4.nowMs += 1_000; dup.tick()
        dup.receive(watched(.called, id: "r1m1"), live: false)
        w4.nowMs += 1_000; dup.tick()
        dup.receive(watched(.called, id: "r1m1"), live: false)
        #expect(dup.feed?.matchID == "r1m0")
        #expect(dup.feed?.phase == .finished(winnerSlot: 1))
        w4.nowMs += 2_050 // 4.05 s: the result's time is over, the next tick hasn't run
        dup.receive(watched(.called, id: "r1m1"), live: false)
        #expect(dup.feed?.matchID == "r1m1")
        #expect(dup.feed?.phase == .called)
        w4.nowMs += 50; dup.tick()
        #expect(dup.feed?.phase == .called)
        dup.receive(watched(.countdown, msLeft: 3_000, id: "r1m1"), live: false)
        dup.receive(watched(.live, msLeft: 180_000, id: "r1m1"), live: false)
        dup.receive(watched(.finished, winner: 0, id: "r1m1"), live: false)
        #expect(dup.feed?.phase == .finished(winnerSlot: 0))
        w4.nowMs += 4_100; dup.tick()
        #expect(dup.feed?.matchID == "r1m1")
        #expect(dup.feed?.phase == .waiting)
        w4.nowMs += 1_000; dup.tick()
        #expect(dup.feed?.phase == .waiting)
    }

    /// M2: CANCEL during a watched live match ends watching at once; only `done` keeps a countdown, a live feed or a
    /// result on screen (the final's FINISHED can come after the `done` document).
    @Test func aCancelledTournamentEndsWatchingAtOnce() {
        typealias G = TourneyWatchGate
        #expect(!G.keep(running: false, cancelled: true, phase: .live, hostQuietMs: 0))
        #expect(!G.keep(running: false, cancelled: true, phase: .countdown, hostQuietMs: 0))
        #expect(!G.keep(running: false, cancelled: true, phase: .finished(winnerSlot: 0), hostQuietMs: 0))
        #expect(!G.keep(running: false, cancelled: true, phase: .replay, hostQuietMs: 0))
        #expect(!G.keep(running: false, cancelled: true, phase: nil, hostQuietMs: 0))
        #expect(G.keep(running: false, cancelled: false, phase: .live, hostQuietMs: 0))
        #expect(G.keep(running: false, cancelled: false, phase: .finished(winnerSlot: 0), hostQuietMs: 0))
    }

    /// M5: a phone under auto-play (a bot) sends no claim-code hash in its hello, fighting or watching; a person's phone
    /// sends its hash (none while it isn't worked out yet, or if it isn't hex).
    @Test func autoPlaySendsNoClaimCodeHash() {
        #expect(TourneyMatchClientCore.helloCodeHash(autoPlay: true, hex: "0a1b") == Data())
        #expect(TourneyMatchClientCore.helloCodeHash(autoPlay: false, hex: "0a1b") == Data([0x0a, 0x1b]))
        #expect(TourneyMatchClientCore.helloCodeHash(autoPlay: false, hex: "") == Data())
        #expect(TourneyMatchClientCore.helloCodeHash(autoPlay: false, hex: "0g") == Data())
    }

    // MARK: Phase 6 (Task 5): forfeit, corrected results, RESTART (Kotlin twin: the same names and vectors)

    /// Decision 7: a staff FORFEIT's FINISHED (`end: FORFEIT`) shows the forfeit line on both phones: the winner "You win:
    /// {name} forfeited.", the forfeiter "This match went to {name} by forfeit." (the shell fills the name). Review Focus 1:
    /// a phone that just arrived (ready, the match only called) shows it too.
    @Test func aForfeitFinishedShowsTheForfeitLine() {
        let wire = Wire()
        let winner = started(wire, slot: 0)
        #expect(winner.step == .ready)
        winner.receive(match(.finished, winner: 0, forfeit: true), live: false)
        #expect(winner.step == .finished(won: true, forfeit: true))
        #expect(winner.showingResult)
        #expect(winner.results.shown == TourneyResult(winnerSlot: 0, forfeit: true))
        let loser = started(Wire(), slot: 1)
        loser.receive(match(.live, msLeft: 180_000, meSecond: true), live: false)
        loser.receive(match(.finished, winner: 0, meSecond: true, forfeit: true), live: false)
        #expect(loser.step == .finished(won: false, forfeit: true))
        // A played end is not a forfeit.
        let played = started(Wire(), slot: 0)
        played.receive(match(.finished, winner: 0), live: false)
        #expect(played.step == .finished(won: true, forfeit: false))
        // The forfeit shows for `resultMs`, then the ladder.
        wire.nowMs += 4_100; winner.tick()
        #expect(winner.resultDone)
    }

    /// Decision 7: the document's result (`how: "forfeit"`) shows the forfeit line when FINISHED hasn't come; the
    /// FINISHED that follows changes nothing.
    @Test func aForfeitReadFromTheDocumentShowsTheForfeitLine() {
        let wire = Wire()
        let core = started(wire, slot: 0)
        core.receive(match(.live, msLeft: 180_000), live: false)
        core.documentResult(matchID: "r1m0", winnerSlot: 1, forfeit: true)
        #expect(core.step == .finished(won: false, forfeit: true))
        #expect(core.showingResult)
        core.receive(match(.finished, winner: 1, forfeit: true), live: false)
        #expect(core.step == .finished(won: false, forfeit: true))
        #expect(!wire.logs.contains { $0.contains("corrected") })
        wire.nowMs += 4_100; core.tick()
        #expect(core.resultDone)
    }

    /// Decision 7: a spectator's feed carries the forfeit ("{name} wins by forfeit"); the next match's feed doesn't. A
    /// forfeit that replaces a result already shown (staff over a natural end) is shown again.
    @Test func aSpectatorSeesWinsByForfeit() {
        let wire = Wire()
        let core = watching(wire)
        core.receive(watched(.live, msLeft: 180_000), live: false)
        core.receive(watched(.finished, winner: 1, forfeit: true), live: false)
        #expect(core.feed?.phase == .finished(winnerSlot: 1))
        #expect(core.feed?.forfeit == true)
        wire.nowMs += 4_100; core.tick()
        #expect(core.feed?.phase == .waiting)
        core.receive(watched(.called, id: "r1m1"), live: false)
        #expect(core.feed?.forfeit == false)
        // A natural end, shown to its end, then the staff forfeit's FINISHED: shown again, as a forfeit.
        let w2 = Wire()
        let late = watching(w2)
        late.receive(watched(.live, msLeft: 180_000), live: false)
        late.receive(watched(.finished, winner: 0), live: false)
        #expect(late.feed?.forfeit == false)
        w2.nowMs += 4_100; late.tick()
        #expect(late.feed?.phase == .waiting)
        late.receive(watched(.finished, winner: 1, forfeit: true), live: false)
        #expect(late.feed?.phase == .finished(winnerSlot: 1))
        #expect(late.feed?.forfeit == true)
        // The same result again (a re-welcome) is not shown twice.
        w2.nowMs += 4_100; late.tick()
        late.receive(watched(.finished, winner: 1, forfeit: true), live: false)
        #expect(late.feed?.phase == .waiting)
    }

    /// Decision 7 / Review Focus 4: the booth changed my last result. While the client still has the match (the result on
    /// screen or just done), the document's new winner shows again and is logged. After the client stopped, the gate
    /// sees the change (`correction`) and the shell shows it from the document (`showCorrected`). PLAY AGAIN: the match
    /// is forgotten once the document said it was done, so it starts again when called. The ladder's line ("The booth
    /// changed your last result: …" / "The booth will replay your last match.", shared `PhoneLadder.correctionLine`) is
    /// kept once said, through later document changes, until my next match is up or another tournament is shown.
    @Test func aCorrectedResultShowsTheChangedLine() {
        typealias G = TourneyMatchGate
        let wire = Wire()
        let core = started(wire, slot: 0)
        core.receive(match(.live, msLeft: 180_000), live: false)
        core.receive(match(.finished, winner: 0), live: false)
        wire.nowMs += 4_100; core.tick()
        #expect(core.resultDone)
        core.documentResult(matchID: "r1m0", winnerSlot: 1)
        #expect(core.step == .finished(won: false, forfeit: false))
        #expect(!core.resultDone)
        #expect(core.showingResult)
        #expect(wire.logs.contains { $0.contains("corrected") && $0.contains("lost") })
        // The same document again: nothing more.
        let logged = wire.logs.count
        core.documentResult(matchID: "r1m0", winnerSlot: 1)
        #expect(wire.logs.count == logged)
        // After the client stopped: the gate sees the change, once.
        let m1 = G.Match(tournamentID: "t1", matchID: "r1m0")
        let shown = G.Shown(match: m1, mySlot: 0, results: TourneyResultMemory(shown: TourneyResult(winnerSlot: 0, forfeit: false)))
        #expect(G.correction(shown, document: TourneyResult(winnerSlot: 1, forfeit: false)) == TourneyResult(winnerSlot: 1, forfeit: false))
        #expect(G.correction(shown, document: TourneyResult(winnerSlot: 0, forfeit: false)) == nil)
        #expect(G.correction(shown, document: nil) == nil)
        #expect(G.correction(G.Shown(match: m1), document: TourneyResult(winnerSlot: 1, forfeit: false)) == nil)
        let w2 = Wire()
        let again = makeCore(w2)
        again.showCorrected(tournamentID: "t1", matchID: "r1m0", mySlot: 0, results: shown.results,
                            result: TourneyResult(winnerSlot: 1, forfeit: false))
        #expect(again.step == .finished(won: false, forfeit: false))
        #expect(again.showingResult)
        #expect(w2.sent.isEmpty)
        #expect(w2.logs.contains { $0.contains("corrected") })
        w2.nowMs += 4_100; again.tick()
        #expect(again.resultDone)
        // PLAY AGAIN: the document said done, then the match is called again: forgotten, so it starts.
        var s: G.Shown? = G.Shown(match: m1)
        s = G.shownAfter(s, target: nil, targetLive: false, shownDone: true)
        #expect(s?.sawDone == true)
        s = G.shownAfter(s, target: m1, targetLive: false)
        #expect(s == nil)
        #expect(G.decide(screenActive: true, target: m1, running: nil, showingResult: false, shown: s?.match) == .start)
        // Called again before the result left the screen: the client remembers the done document (`sawDone`).
        #expect(G.shownAfter(G.Shown(match: m1, sawDone: true), target: m1, targetLive: false) == nil)
        #expect(G.shownAfter(G.Shown(match: m1, sawDone: true), target: m1, targetLive: true) == nil)
        // The ladder's line: said once, kept through later looks with no change, gone when my next match is up or
        // another tournament shows.
        typealias N = TourneyCorrectionNotice
        let changed = "The booth changed your last result: Mara beat Vex."
        let replay = "The booth will replay your last match."
        var notice = N.next(nil, line: changed, tournamentID: "t1", up: false)
        #expect(notice == N(tournamentID: "t1", line: changed))
        notice = N.next(notice, line: nil, tournamentID: "t1", up: false)
        #expect(notice?.line == changed)
        #expect(N.next(notice, line: nil, tournamentID: "t1", up: true) == nil)
        #expect(N.next(notice, line: nil, tournamentID: "t2", up: false) == nil)
        #expect(N.next(notice, line: nil, tournamentID: nil, up: false) == nil)
        notice = N.next(notice, line: replay, tournamentID: "t1", up: false)
        #expect(notice?.line == replay)
        #expect(N.next(nil, line: nil, tournamentID: "t1", up: false) == nil)
    }

    /// Decision 5: RESTART MATCH during the duel sends CALLED (no re-welcome): back to ready with no tap, the duel's
    /// state gone, no casts; START MATCH plays it again from the countdown, and its result shows as usual.
    @Test func aRestartDuringLiveGoesBackToReady() {
        let wire = Wire()
        let core = started(wire)
        core.receive(match(.live, msLeft: 180_000), live: false)
        core.receive(stateOf(), live: true)
        #expect(core.me != nil)
        core.receive(match(.called), live: false)
        #expect(core.step == .ready)
        #expect(core.me == nil && core.opponent == nil)
        #expect(core.secondsLeft == 0)
        #expect(!core.showingResult && !core.resultDone)
        #expect(!core.cast(card: 101))
        #expect(wire.casts.isEmpty)
        wire.nowMs += TourneyMatchClientCore.hostSilenceMs; core.tick()
        #expect(core.step == .ready)
        core.receive(match(.countdown, msLeft: 3_000), live: false)
        #expect(core.step == .countdown(secondsLeft: 3))
        core.receive(match(.live, msLeft: 180_000), live: false)
        #expect(core.cast(card: 101))
        core.receive(match(.finished, winner: 1), live: false)
        #expect(core.step == .finished(won: false, forfeit: false))
        #expect(core.showingResult)
    }

    /// Task 2 handoff: a natural end's FINISHED at once, then the staff forfeit's after its write landed, after the first
    /// result has left the screen: the last FINISHED is the truth, shown and logged. A stale document (the natural
    /// result, read late) doesn't take it back; the document agreeing changes nothing.
    @Test func aSecondFinishedAfterTheResultCorrectsIt() {
        let wire = Wire()
        let core = started(wire, slot: 0)
        core.receive(match(.live, msLeft: 180_000), live: false)
        core.receive(match(.finished, winner: 0), live: false)
        #expect(core.step == .finished(won: true, forfeit: false))
        wire.nowMs += 4_100; core.tick()
        #expect(core.resultDone)
        core.receive(match(.finished, winner: 1, forfeit: true), live: false)
        #expect(core.step == .finished(won: false, forfeit: true))
        #expect(!core.resultDone)
        #expect(core.showingResult)
        #expect(wire.logs.contains { $0.contains("corrected") && $0.contains("lost") })
        core.documentResult(matchID: "r1m0", winnerSlot: 0)
        #expect(core.step == .finished(won: false, forfeit: true))
        #expect(core.results == TourneyResultMemory(shown: TourneyResult(winnerSlot: 1, forfeit: true),
                                                    superseded: [TourneyResult(winnerSlot: 0, forfeit: false)]))
        // The same stale result after the client stopped: the gate doesn't take it back either.
        let shown = TourneyMatchGate.Shown(match: TourneyMatchGate.Match(tournamentID: "t1", matchID: "r1m0"), mySlot: 0,
                                           results: core.results)
        #expect(TourneyMatchGate.correction(shown, document: TourneyResult(winnerSlot: 0, forfeit: false)) == nil)
        // The document agrees: it has caught up, so nothing is stale any more (fix round 1).
        core.documentResult(matchID: "r1m0", winnerSlot: 1, forfeit: true)
        #expect(core.step == .finished(won: false, forfeit: true))
        #expect(core.results == TourneyResultMemory(shown: TourneyResult(winnerSlot: 1, forfeit: true)))
        // The same FINISHED again once shown to its end: nothing more.
        wire.nowMs += 4_100; core.tick()
        #expect(core.resultDone)
        core.receive(match(.finished, winner: 1, forfeit: true), live: false)
        #expect(core.resultDone)
        // A second FINISHED while the first is still on screen: replaced at once, its time starts again.
        let w2 = Wire()
        let quick = started(w2, slot: 0)
        quick.receive(match(.finished, winner: 0), live: false)
        w2.nowMs += 2_000; quick.tick()
        quick.receive(match(.finished, winner: 1, forfeit: true), live: false)
        #expect(quick.step == .finished(won: false, forfeit: true))
        w2.nowMs += 3_000; quick.tick()
        #expect(!quick.resultDone)
        w2.nowMs += 1_100; quick.tick()
        #expect(quick.resultDone)
    }

    /// Fix round 1 (review Important 1): natural end A, the staff forfeit of A within the 4 s (B by forfeit), then the
    /// booth undoes it: CHANGE RESULT → A WINS (`how: "played"`). Once the document has agreed with the forfeit, A is no
    /// longer stale: the undo shows and is logged, in the running client and through the gate after it stopped.
    @Test func anUndoBackToTheFirstWinnerShows() {
        let wire = Wire()
        let core = started(wire, slot: 0)
        core.receive(match(.live, msLeft: 180_000), live: false)
        core.receive(match(.finished, winner: 0), live: false)
        wire.nowMs += 2_000; core.tick()
        core.receive(match(.finished, winner: 1, forfeit: true), live: false)
        #expect(core.step == .finished(won: false, forfeit: true))
        core.documentResult(matchID: "r1m0", winnerSlot: 1, forfeit: true)
        #expect(core.results == TourneyResultMemory(shown: TourneyResult(winnerSlot: 1, forfeit: true)))
        wire.nowMs += 4_100; core.tick()
        #expect(core.resultDone)
        core.documentResult(matchID: "r1m0", winnerSlot: 0)
        #expect(core.step == .finished(won: true, forfeit: false))
        #expect(core.showingResult)
        #expect(wire.logs.contains { $0.contains("corrected from the document") && $0.contains("won") })
        // After the client stopped: the gate keeps the stale result out until the document agrees, then lets the undo in.
        let m1 = TourneyMatchGate.Match(tournamentID: "t1", matchID: "r1m0")
        let stale = TourneyResultMemory(shown: TourneyResult(winnerSlot: 1, forfeit: true),
                                        superseded: [TourneyResult(winnerSlot: 0, forfeit: false)])
        #expect(TourneyMatchGate.correction(TourneyMatchGate.Shown(match: m1, mySlot: 0, results: stale),
                                            document: TourneyResult(winnerSlot: 0, forfeit: false)) == nil)
        let caughtUp = stale.afterDocument(TourneyResult(winnerSlot: 1, forfeit: true))
        #expect(caughtUp == TourneyResultMemory(shown: TourneyResult(winnerSlot: 1, forfeit: true)))
        #expect(stale.afterDocument(TourneyResult(winnerSlot: 0, forfeit: false)) == stale)
        #expect(stale.afterDocument(nil) == stale)
        #expect(TourneyMatchGate.correction(TourneyMatchGate.Shown(match: m1, mySlot: 0, results: caughtUp),
                                            document: TourneyResult(winnerSlot: 0, forfeit: false))
                == TourneyResult(winnerSlot: 0, forfeit: false))
    }
}
