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

    @Test func autoPlaySkipsBlockedHealingUntilTheHostClearsIt() {
        let wire = Wire()
        let core = started(wire)
        core.autoPick = { me, _ in me.hand.first }
        core.receive(match(.live, msLeft: 180_000), live: false)
        var e = RREnvelope()
        e.tourneyState.matchID = "r1m0"
        e.tourneyState.heroes = [RRTourneyHeroState(), RRTourneyHeroState()]
        e.tourneyState.heroes[1].slot = 1
        e.tourneyState.hand = [1012, 1001]
        e.tourneyState.blockedCards = [1012]
        core.receive(e, live: true)
        core.tick()
        #expect(wire.casts.map(\.cardID) == [1001])
        #expect(core.me?.hand == [1012, 1001])
        wire.nowMs += TourneyMatchClientCore.autoCastMs
        e.tourneyState.blockedCards = []
        core.receive(e, live: true)
        core.tick()
        #expect(wire.casts.map(\.cardID) == [1001, 1012])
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
        #expect(core.feed?.phase == .finished(winnerTeam: 1))
        #expect(core.step == .watching)
        wire.nowMs += 3_900; core.tick()
        #expect(core.feed?.phase == .finished(winnerTeam: 1))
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
        #expect(core.feed?.phase == .finished(winnerTeam: 0))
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
        #expect(G.keep(running: false, cancelled: false, phase: .finished(winnerTeam: 1), hostQuietMs: 60_000))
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
        #expect(core.feed?.phase == .finished(winnerTeam: 0))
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
        #expect(lv.feed?.phase == .finished(winnerTeam: 1))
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
        core.documentResult(matchID: "r1m0", winnerTeam: 1)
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
        lost.documentResult(matchID: "r1m0", winnerTeam: 1)
        #expect(lost.step == .finished(won: false))
        #expect(lost.showingResult)
    }

    /// Final review: the document's result shows first and the matching FINISHED arrives 2 s later. The result keeps its
    /// first clock (it leaves the screen at the original 4 s, not 4 s after FINISHED), and the late FINISHED is logged
    /// once. Kotlin twin: `aLateFinishedKeepsTheDocumentsResultClock`, the same steps.
    @Test func aLateFinishedKeepsTheDocumentsResultClock() {
        let wire = Wire()
        let core = started(wire, slot: 1)
        core.receive(match(.live, msLeft: 180_000, meSecond: true), live: false)
        core.documentResult(matchID: "r1m0", winnerTeam: 1)
        #expect(wire.logs.contains { $0.contains("from the document (before FINISHED)") })
        wire.nowMs += 2_000; core.tick()
        core.receive(match(.finished, winner: 1, meSecond: true), live: false)
        #expect(core.step == .finished(won: true))
        #expect(wire.logs.filter { $0.contains("FINISHED arrived after the document") }.count == 1)
        core.receive(match(.finished, winner: 1, meSecond: true), live: false)
        #expect(wire.logs.filter { $0.contains("FINISHED arrived after the document") }.count == 1)
        wire.nowMs += 2_100; core.tick()
        #expect(core.resultDone)
        #expect(!core.showingResult)
    }

    /// `documentResult` changes nothing when the same result was already shown (phase 6: a different one corrects it,
    /// `aCorrectedResultShowsTheChangedLine`), for another match, before any seat (no welcome), or while watching.
    @Test func theDocumentsResultIsIgnoredWhenItDoesNotApply() {
        let wire = Wire()
        let core = started(wire, slot: 0)
        core.receive(match(.live, msLeft: 180_000), live: false)
        core.receive(match(.finished, winner: 0), live: false)
        core.documentResult(matchID: "r1m0", winnerTeam: 0)
        #expect(core.step == .finished(won: true))
        wire.nowMs += 4_100; core.tick()
        #expect(core.resultDone)
        core.documentResult(matchID: "r1m0", winnerTeam: 0)
        #expect(core.resultDone)
        #expect(!core.showingResult)
        let other = started(Wire(), slot: 0)
        other.receive(match(.live, msLeft: 180_000), live: false)
        other.documentResult(matchID: "r1m9", winnerTeam: 0)
        #expect(other.step == .live)
        let unseated = makeCore(Wire())
        unseated.start(tournamentID: "t1", matchID: "r1m0", playerID: me, heroID: "h", codeHash: Data(), botMode: false)
        unseated.documentResult(matchID: "r1m0", winnerTeam: 0)
        #expect(unseated.step == .connecting)
        let w = watching(Wire())
        w.receive(watched(.live, msLeft: 180_000), live: false)
        w.documentResult(matchID: "r1m0", winnerTeam: 0)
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
        #expect(core.feed?.phase == .finished(winnerTeam: 1))
        #expect(core.seats.map(\.playerID) == [sideA, sideB])
        wire.nowMs += 2_400; core.tick()
        #expect(core.feed?.phase == .finished(winnerTeam: 1))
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
        #expect(cd.feed?.phase == .finished(winnerTeam: 0))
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
        #expect(dup.feed?.phase == .finished(winnerTeam: 1))
        w4.nowMs += 2_050 // 4.05 s: the result's time is over, the next tick hasn't run
        dup.receive(watched(.called, id: "r1m1"), live: false)
        #expect(dup.feed?.matchID == "r1m1")
        #expect(dup.feed?.phase == .called)
        w4.nowMs += 50; dup.tick()
        #expect(dup.feed?.phase == .called)
        dup.receive(watched(.countdown, msLeft: 3_000, id: "r1m1"), live: false)
        dup.receive(watched(.live, msLeft: 180_000, id: "r1m1"), live: false)
        dup.receive(watched(.finished, winner: 0, id: "r1m1"), live: false)
        #expect(dup.feed?.phase == .finished(winnerTeam: 0))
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
        #expect(!G.keep(running: false, cancelled: true, phase: .finished(winnerTeam: 0), hostQuietMs: 0))
        #expect(!G.keep(running: false, cancelled: true, phase: .replay, hostQuietMs: 0))
        #expect(!G.keep(running: false, cancelled: true, phase: nil, hostQuietMs: 0))
        #expect(G.keep(running: false, cancelled: false, phase: .live, hostQuietMs: 0))
        #expect(G.keep(running: false, cancelled: false, phase: .finished(winnerTeam: 0), hostQuietMs: 0))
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
        #expect(winner.results.shown == TourneyResult(winnerTeam: 0, forfeit: true))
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
        core.documentResult(matchID: "r1m0", winnerTeam: 1, forfeit: true)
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
        #expect(core.feed?.phase == .finished(winnerTeam: 1))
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
        #expect(late.feed?.phase == .finished(winnerTeam: 1))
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
        core.documentResult(matchID: "r1m0", winnerTeam: 1)
        #expect(core.step == .finished(won: false, forfeit: false))
        #expect(!core.resultDone)
        #expect(core.showingResult)
        #expect(wire.logs.contains { $0.contains("corrected") && $0.contains("lost") })
        // The same document again: nothing more.
        let logged = wire.logs.count
        core.documentResult(matchID: "r1m0", winnerTeam: 1)
        #expect(wire.logs.count == logged)
        // After the client stopped: the gate sees the change, once.
        let m1 = G.Match(tournamentID: "t1", matchID: "r1m0")
        let shown = G.Shown(match: m1, mySlot: 0, results: TourneyResultMemory(shown: TourneyResult(winnerTeam: 0, forfeit: false)))
        #expect(G.correction(shown, document: TourneyResult(winnerTeam: 1, forfeit: false)) == TourneyResult(winnerTeam: 1, forfeit: false))
        #expect(G.correction(shown, document: TourneyResult(winnerTeam: 0, forfeit: false)) == nil)
        #expect(G.correction(shown, document: nil) == nil)
        #expect(G.correction(G.Shown(match: m1), document: TourneyResult(winnerTeam: 1, forfeit: false)) == nil)
        let w2 = Wire()
        let again = makeCore(w2)
        again.showCorrected(tournamentID: "t1", matchID: "r1m0", mySlot: 0, results: shown.results,
                            result: TourneyResult(winnerTeam: 1, forfeit: false))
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

    /// Phase 7 Task 8 (M8): VoiceOver hears a correction once: not again when the ladder reappears with the same kept
    /// line (the view's `onChange(initial: true)` asks on every appearance), but again for a new correction, even one
    /// whose words are the same.
    @Test func aCorrectionIsAnnouncedOncePerCorrection() {
        let changed = "The booth changed your last result: Mara beat Vex."
        var a = TourneyCorrectionAnnouncer()
        #expect(a.take(nil) == nil)                     // no correction yet
        a.changed()                                     // the client saw a correction line in a look
        #expect(a.take(changed) == changed)             // the ladder shows it: said
        #expect(a.take(changed) == nil)                 // the ladder appears again: not said again
        #expect(a.take(changed) == nil)
        a.changed()                                     // the booth changed it once more, same words
        #expect(a.take(changed) == changed)
        #expect(a.take(changed) == nil)
        a.changed()                                     // seen while the ladder was not on screen, gone before it showed
        #expect(a.take(nil) == nil)
        #expect(a.take(changed) == nil)                 // a later appearance with an older kept line says nothing new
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
        core.documentResult(matchID: "r1m0", winnerTeam: 0)
        #expect(core.step == .finished(won: false, forfeit: true))
        #expect(core.results == TourneyResultMemory(shown: TourneyResult(winnerTeam: 1, forfeit: true),
                                                    superseded: [TourneyResult(winnerTeam: 0, forfeit: false)]))
        // The same stale result after the client stopped: the gate doesn't take it back either.
        let shown = TourneyMatchGate.Shown(match: TourneyMatchGate.Match(tournamentID: "t1", matchID: "r1m0"), mySlot: 0,
                                           results: core.results)
        #expect(TourneyMatchGate.correction(shown, document: TourneyResult(winnerTeam: 0, forfeit: false)) == nil)
        // The document agrees: it has caught up, so nothing is stale any more (fix round 1).
        core.documentResult(matchID: "r1m0", winnerTeam: 1, forfeit: true)
        #expect(core.step == .finished(won: false, forfeit: true))
        #expect(core.results == TourneyResultMemory(shown: TourneyResult(winnerTeam: 1, forfeit: true)))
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
        core.documentResult(matchID: "r1m0", winnerTeam: 1, forfeit: true)
        #expect(core.results == TourneyResultMemory(shown: TourneyResult(winnerTeam: 1, forfeit: true)))
        wire.nowMs += 4_100; core.tick()
        #expect(core.resultDone)
        core.documentResult(matchID: "r1m0", winnerTeam: 0)
        #expect(core.step == .finished(won: true, forfeit: false))
        #expect(core.showingResult)
        #expect(wire.logs.contains { $0.contains("corrected from the document") && $0.contains("won") })
        // After the client stopped: the gate keeps the stale result out until the document agrees, then lets the undo in.
        let m1 = TourneyMatchGate.Match(tournamentID: "t1", matchID: "r1m0")
        let stale = TourneyResultMemory(shown: TourneyResult(winnerTeam: 1, forfeit: true),
                                        superseded: [TourneyResult(winnerTeam: 0, forfeit: false)])
        #expect(TourneyMatchGate.correction(TourneyMatchGate.Shown(match: m1, mySlot: 0, results: stale),
                                            document: TourneyResult(winnerTeam: 0, forfeit: false)) == nil)
        let caughtUp = stale.afterDocument(TourneyResult(winnerTeam: 1, forfeit: true))
        #expect(caughtUp == TourneyResultMemory(shown: TourneyResult(winnerTeam: 1, forfeit: true)))
        #expect(stale.afterDocument(TourneyResult(winnerTeam: 0, forfeit: false)) == stale)
        #expect(stale.afterDocument(nil) == stale)
        #expect(TourneyMatchGate.correction(TourneyMatchGate.Shown(match: m1, mySlot: 0, results: caughtUp),
                                            document: TourneyResult(winnerTeam: 0, forfeit: false))
                == TourneyResult(winnerTeam: 0, forfeit: false))
    }
}

// MARK: - Phase 7: 2v2 (plan Decisions 1, 2, 7, 9, 10; Review Focus 1, 3, 4). Kotlin twin: the same vectors in
// `TourneyMatchClientCoreTest` (there with the shared rule, `SharedTourneyTargets`; here a fake that answers as it does).

private let mate = Data([0x0c, 0x0c])
private let oppA = Data([0x0d, 0x0d])
private let oppB = Data([0x0e, 0x0e])

/// The shared `ArenaBot.tapAim` / `targetForPhone` for the cards these vectors use: 101 Cleave and 201 Firebolt (fire)
/// attacks, 104 Shield Wall (self), 404 Heal (allyOrSelf), 105 Guard Ally and 206 Mana Gift (ally), 406 Revive. An attack's
/// bot target: the standing opponent whose glowing weakness the card hits, else the lowest HP share, ties to the lower slot.
private final class FakeTargets: TourneyTargets {
    func cardAim(_ card: Int) -> TourneyCardAim? {
        switch card {
        case 101, 201: .opponent
        case 104: .me
        case 404: .meOrPartner
        case 105, 206: .partner
        case 406: .revive
        default: nil
        }
    }

    func botTarget(heroes: [Int: TourneyHeroSnapshot], slot: Int, card: Int) -> Int? {
        guard heroes.count == 4, cardAim(card) == .opponent else { return nil }
        let them = (slot < 2 ? [2, 3] : [0, 1]).filter { heroes[$0]?.knockedOut == false }
        let weak = them.filter { card == 201 && heroes[$0]?.glowing == true && heroes[$0]?.weakness == "fire" }
        let pool = weak.isEmpty ? them : weak
        return pool.min { a, b in
            let ha = heroes[a]!, hb = heroes[b]!
            let pa = ha.hp * 1000 / max(1, ha.maxHp), pb = hb.hp * 1000 / max(1, hb.maxHp)
            return pa != pb ? pa < pb : a < b
        }
    }
}

/// A 2v2 match: slots 0–3 hold `order`, team = slot / 2. `winnerTeam` fills `winner_team` (2v2 leaves `winner_slot` at 0).
private func match4(_ phase: RRTourneyPhase, msLeft: UInt32 = 0, order: [Data] = [me, mate, oppA, oppB], winnerTeam: Int32? = nil,
                    id: String = "r1m0") -> RREnvelope {
    var e = RREnvelope()
    e.tourneyMatch.matchID = id
    e.tourneyMatch.phase = phase
    e.tourneyMatch.stageID = "lava_bridge"
    e.tourneyMatch.msLeft = msLeft
    e.tourneyMatch.seats = order.enumerated().map { i, p in
        var s = RRTourneySeat()
        s.slot = UInt32(i); s.playerID = p; s.heroClass = "cleric"; s.ready = true; s.team = UInt32(i / 2)
        return s
    }
    if let winnerTeam {
        e.tourneyMatch.outcome.winnerTeam = winnerTeam
        e.tourneyMatch.outcome.end = winnerTeam < 0 ? .replay : .knockout
    }
    return e
}

private func welcome4(slot: Int) -> RREnvelope {
    var e = welcome(.fighter, slot: slot)
    e.tourneyWelcome.team = UInt32(slot / 2)
    return e
}

/// Every hero's state (HP of 300 unless `hp`), `ko` knocked out, `glow` slots glowing fire; `aims` (slot, card, target, ‰).
private func state4(hp: [Int: Int] = [:], ko: Set<Int> = [], glow: Set<Int> = [], guarded: Set<Int> = [],
                    aims: [(Int, Int, Int, Int)] = [], hand: [UInt32] = [], power: UInt32 = 0) -> RREnvelope {
    var e = RREnvelope()
    e.tourneyState.matchID = "r1m0"
    e.tourneyState.msLeft = 100_000
    e.tourneyState.heroes = (0..<4).map { slot in
        var h = RRTourneyHeroState()
        h.slot = UInt32(slot); h.hp = UInt32(ko.contains(slot) ? 0 : hp[slot] ?? 300); h.maxHp = 300
        h.weakness = "fire"; h.glowing = glow.contains(slot); h.knockedOut = ko.contains(slot); h.guarded = guarded.contains(slot)
        return h
    }
    e.tourneyState.aims = aims.map { slot, card, target, progress in
        var a = RRTourneyAimLine()
        a.slot = UInt32(slot); a.cardID = UInt32(card); a.targetSlot = UInt32(target); a.progress = UInt32(progress)
        return a
    }
    e.tourneyState.hand = hand
    e.tourneyState.powerMilli = power
    return e
}

/// A fighter in a live 2v2 match at `slot` (seats in `order`), the four heroes standing.
private func live4(_ wire: Wire, slot: Int = 0, order: [Data] = [me, mate, oppA, oppB]) -> TourneyMatchClientCore {
    let core = makeCore(wire)
    core.targets = FakeTargets()
    core.start(tournamentID: "t1", matchID: "r1m0", playerID: me, heroID: "hero-1", codeHash: Data(), botMode: false)
    core.receive(welcome4(slot: slot), live: false)
    core.receive(match4(.called, order: order), live: false)
    core.receive(match4(.live, msLeft: 100_000, order: order), live: false)
    core.receive(state4(), live: true)
    return core
}

private func hit(caster: Int, target: Int, aimed: Int? = nil, card: Int = 101, damage: Int = 12) -> RREnvelope {
    var e = RREnvelope()
    e.tourneyHit.casterSlot = UInt32(caster); e.tourneyHit.targetSlot = UInt32(target); e.tourneyHit.cardID = UInt32(card)
    e.tourneyHit.damage = UInt32(damage)
    if let aimed { e.tourneyHit.aimedSlot = UInt32(aimed) }
    return e
}

private func assist(caster: Int, target: Int, card: Int, healed: Int = 0, power: Int = 0, revived: Bool = false,
                    shielded: Bool = false, guarded: Bool = false) -> RREnvelope {
    var e = RREnvelope()
    e.tourneyAssist.casterSlot = UInt32(caster); e.tourneyAssist.targetSlot = UInt32(target); e.tourneyAssist.cardID = UInt32(card)
    e.tourneyAssist.healed = UInt32(healed); e.tourneyAssist.power = UInt32(power)
    e.tourneyAssist.revived = revived; e.tourneyAssist.shielded = shielded; e.tourneyAssist.guarded = guarded
    return e
}

@Suite struct TourneyMatchClientCore2v2Tests {
    /// My team and partner come from the welcome and the seats; the opponents are the other team's slots.
    @Test func aFighterIn2v2KnowsItsPartnerAndOpponents() {
        let core = live4(Wire(), slot: 1, order: [mate, me, oppA, oppB])
        #expect(core.mySlot == 1 && core.myTeam == 0 && core.partnerSlot == 0 && core.opponents == [2, 3])
        // Before any seats arrive, the welcome alone (slot 2, team 1) places me.
        let early = makeCore(Wire())
        early.start(tournamentID: "t1", matchID: "r1m0", playerID: me, heroID: "h", codeHash: Data(), botMode: false)
        early.receive(welcome4(slot: 2), live: false)
        #expect(early.myTeam == 1 && early.partnerSlot == 3 && early.opponents == [0, 1])
        // Every hero's aim is kept; the incoming warning is an opponent's aim at me only.
        core.receive(state4(aims: [(2, 101, 0, 400), (3, 201, 1, 700), (0, 105, 1, 900)]), live: true)
        #expect(core.aims == [2: TourneyHeroAim(card: 101, target: 0, progress: 400), 3: TourneyHeroAim(card: 201, target: 1, progress: 700),
                              0: TourneyHeroAim(card: 105, target: 1, progress: 900)])
        #expect(core.incomingCard == 201)
        core.receive(state4(aims: [(2, 101, 0, 400)]), live: true)
        #expect(core.aims.count == 1)
        #expect(core.incomingCard == 0)
    }

    /// A tap: the bot rule's choice (the lowest HP share) until I pick an opponent; then that one.
    @Test func tapAttackGoesToTheLastTargetedOpponent() {
        let wire = Wire()
        let core = live4(wire)
        core.receive(state4(hp: [2: 150, 3: 270]), live: true)
        #expect(core.defaultTarget(card: 101) == 2)
        #expect(core.cast(card: 101, target: 3))
        #expect(core.defaultTarget(card: 101) == 3)
        #expect(core.cast(card: 201))
        #expect(wire.casts.map(\.targetSlot) == [3, 3])
        // The glow of the card's element wins over the HP share when nothing was picked yet.
        let fresh = live4(Wire())
        fresh.receive(state4(hp: [2: 150], glow: [3]), live: true)
        #expect(fresh.defaultTarget(card: 201) == 3)
        #expect(fresh.defaultTarget(card: 101) == 2)
    }

    /// Review Focus 4: one opponent down, a tap goes to the standing one; both down, no cast.
    @Test func tapAttackSkipsAKnockedOutOpponent() {
        let wire = Wire()
        let core = live4(wire)
        #expect(core.cast(card: 101, target: 3))
        core.receive(state4(ko: [3]), live: true)
        #expect(core.defaultTarget(card: 101) == 2)
        #expect(core.cast(card: 101))
        #expect(wire.casts.map(\.targetSlot) == [3, 2])
        core.receive(state4(ko: [2, 3]), live: true)
        #expect(core.defaultTarget(card: 101) == nil)
        #expect(!core.cast(card: 101))
        #expect(wire.casts.count == 2)
        #expect(core.lastResult?.kind == .refused(.noTarget))
    }

    /// An `ally` card goes to the partner; a self card and a tapped allyOrSelf card to me (Decision 2: a tapped Heal is mine).
    @Test func tapPartnerCardGoesToThePartner() {
        let wire = Wire()
        let core = live4(wire, slot: 2, order: [oppA, oppB, me, mate])
        #expect(core.defaultTarget(card: 105) == 3)
        #expect(core.defaultTarget(card: 206) == 3)
        #expect(core.defaultTarget(card: 104) == 2)
        #expect(core.defaultTarget(card: 404) == 2)
        #expect(core.cast(card: 105))
        #expect(core.cast(card: 404))
        #expect(core.cast(card: 404, target: 3))                 // dragged onto the partner
        #expect(wire.casts.map(\.targetSlot) == [3, 2, 3])
        #expect(core.canTarget(card: 404, slot: 3) && core.canTarget(card: 404, slot: 2) && !core.canTarget(card: 404, slot: 0))
        #expect(!core.canTarget(card: 104, slot: 3))
        #expect(!core.canTarget(card: 101, slot: 3))             // never an attack at my own partner
        // A knocked-out partner takes no partner card.
        core.receive(state4(ko: [3]), live: true)
        #expect(core.defaultTarget(card: 105) == nil)
        #expect(!core.canTarget(card: 105, slot: 3))
        #expect(!core.cast(card: 105))
        #expect(wire.casts.count == 3)
    }

    /// Revive only onto a knocked-out partner (Decision 2); a tap on a standing partner sends nothing and says "not now".
    @Test func reviveOnlyTargetsAKnockedOutPartner() {
        let wire = Wire()
        let core = live4(wire)
        #expect(core.defaultTarget(card: 406) == nil)
        #expect(!core.canTarget(card: 406, slot: 1))
        #expect(!core.cast(card: 406))
        #expect(wire.casts.isEmpty)
        #expect(core.lastResult?.kind == .refused(.noTarget) && core.lastResult?.card == 406)
        core.receive(state4(ko: [1]), live: true)
        #expect(core.defaultTarget(card: 406) == 1)
        #expect(core.canTarget(card: 406, slot: 1) && !core.canTarget(card: 406, slot: 2) && !core.canTarget(card: 406, slot: 0))
        #expect(core.cast(card: 406))
        #expect(wire.casts.map(\.targetSlot) == [1])
        #expect(core.canTarget(card: 101, slot: 2) && !core.canTarget(card: 101, slot: 1) && !core.canTarget(card: 101, slot: 0))
    }

    /// A 2v2 win is by team (`winner_team`; `winner_slot` stays 0): slot 2 is team 1.
    @Test func myTeamWins() {
        let core = live4(Wire(), slot: 2, order: [oppA, oppB, me, mate])
        core.receive(match4(.finished, order: [oppA, oppB, me, mate], winnerTeam: 1), live: false)
        #expect(core.step == .finished(won: true))
        #expect(core.results.shown == TourneyResult(winnerTeam: 1))
        // From the document (`Match.winnerTeam`) when FINISHED never came.
        let doc = live4(Wire(), slot: 3, order: [oppA, oppB, mate, me])
        doc.documentResult(matchID: "r1m0", winnerTeam: 1)
        #expect(doc.step == .finished(won: true))
    }

    /// Slot 1 is team 0: team 1 winning is a loss (neither `winner_slot` 0 nor my slot 1 decides it).
    @Test func myTeamLoses() {
        let core = live4(Wire(), slot: 1, order: [mate, me, oppA, oppB])
        core.receive(match4(.finished, order: [mate, me, oppA, oppB], winnerTeam: 1), live: false)
        #expect(core.step == .finished(won: false))
        let doc = live4(Wire(), slot: 1, order: [mate, me, oppA, oppB])
        doc.documentResult(matchID: "r1m0", winnerTeam: 1)
        #expect(doc.step == .finished(won: false))
        // A corrected result after the client stopped compares my team too.
        let fixed = makeCore(Wire())
        fixed.showCorrected(tournamentID: "t1", matchID: "r1m0", mySlot: 1, myTeam: 0, results: TourneyResultMemory(),
                            result: TourneyResult(winnerTeam: 0))
        #expect(fixed.step == .finished(won: true))
    }

    /// A spectator gets all four heroes (one guarded), every aim, a guarded hit with its aimed hero, and the team result.
    @Test func aSpectatorSeesFourHeroes() {
        let core = makeCore(Wire())
        core.watch(tournamentID: "t1", playerID: me, heroID: "h", codeHash: Data())
        var w = RREnvelope()
        w.tourneyWelcome.role = .spectator
        w.tourneyWelcome.matchID = "r1m0"
        core.receive(w, live: false)
        let order = [oppA, oppB, mate, them]
        core.receive(match4(.live, msLeft: 100_000, order: order), live: false)
        core.receive(state4(guarded: [1], aims: [(0, 101, 2, 500), (3, 201, 1, 300)]), live: true)
        #expect(core.feed?.heroes.count == 4)
        #expect(core.feed?.heroes[1]?.guarded == true && core.feed?.heroes[0]?.guarded == false)
        #expect(core.aims.count == 2)
        core.receive(hit(caster: 3, target: 0, aimed: 1), live: false)
        #expect(core.feed?.hits.first?.aimed == 1 && core.feed?.hits.first?.target == 0)
        core.receive(match4(.finished, order: order, winnerTeam: 1), live: false)
        #expect(core.feed?.phase == .finished(winnerTeam: 1))
        #expect(core.myTeam == nil && core.partnerSlot == nil && core.opponents.isEmpty)
    }

    /// `TourneyAssist` gives partner lines: every assist in the match in `assistLines` (newest first), mine or onto me as
    /// the Message card's feedback; a guarded hit aimed at me is feedback too.
    @Test func assistShowsALine() {
        let core = live4(Wire())
        core.receive(assist(caster: 1, target: 0, card: 105, guarded: true), live: false)
        #expect(core.assistLines.first?.assist == TourneyWatchAssist(caster: 1, target: 0, card: 105, healed: 0, power: 0, revived: false,
                                                                      shielded: false, guarded: true))
        #expect(core.lastResult?.kind == .assist(TourneyWatchAssist(caster: 1, target: 0, card: 105, healed: 0, power: 0, revived: false,
                                                                     shielded: false, guarded: true)))
        core.receive(assist(caster: 0, target: 1, card: 206, power: 3), live: false)
        #expect(core.assistLines.map(\.card) == [206, 105])
        #expect(core.lastResult?.card == 206)
        let before = core.lastResult
        core.receive(assist(caster: 2, target: 3, card: 404, healed: 40), live: false)
        #expect(core.assistLines.map(\.card) == [404, 206, 105])
        #expect(core.lastResult == before)                         // the other team's: a line, not my feedback
        // My partner (slot 1) took a hit aimed at me: my feedback names the guard and me as the aimed hero.
        core.receive(hit(caster: 2, target: 1, aimed: 0), live: false)
        #expect(core.lastResult?.kind == .guarded && core.lastResult?.target == 1 && core.lastResult?.aimed == 0 && core.lastResult?.caster == 2)
        // I guarded my partner: the hit I took says whom it was aimed at.
        core.receive(hit(caster: 3, target: 0, aimed: 1), live: false)
        #expect(core.lastHitTaken?.aimed == 1 && core.lastHitTaken?.kind == .hitTaken)
        // A spectator's feed keeps assists among the hits.
        let spectator = makeCore(Wire())
        spectator.watch(tournamentID: "t1", playerID: me, heroID: "h", codeHash: Data())
        var w = RREnvelope()
        w.tourneyWelcome.role = .spectator
        w.tourneyWelcome.matchID = "r1m0"
        spectator.receive(w, live: false)
        spectator.receive(match4(.live, msLeft: 100_000, order: [oppA, oppB, mate, them]), live: false)
        spectator.receive(assist(caster: 2, target: 3, card: 406, healed: 75, revived: true), live: false)
        #expect(spectator.feed?.hits.first?.assist?.revived == true)
    }

    /// Task 6 (Review Focus 1): a drop on a hero `canTarget` refuses (my partner for an attack, an opponent for a partner
    /// card, a standing partner for Revive, a knocked-out opponent) sends nothing and says "not now", as a tap with no target.
    @Test func aDropOnAWrongHeroIsRefused() {
        let wire = Wire()
        let core = live4(wire)
        #expect(!core.cast(card: 101, target: 1))
        #expect(core.lastResult?.kind == .refused(.noTarget) && core.lastResult?.card == 101)
        #expect(!core.cast(card: 101, target: 0))
        #expect(!core.cast(card: 105, target: 2))
        #expect(!core.cast(card: 406, target: 1))
        #expect(core.lastResult?.kind == .refused(.noTarget) && core.lastResult?.card == 406)
        core.receive(state4(ko: [2]), live: true)
        #expect(!core.cast(card: 101, target: 2))
        #expect(wire.casts.isEmpty)
        #expect(core.cast(card: 101, target: 3))
        #expect(wire.casts.map(\.targetSlot) == [3])
    }

    @Test func teamAutoPlayFiltersOnlyTheBotHand() {
        let wire = Wire()
        let core = live4(wire)
        var state = state4()
        state.tourneyState.hand = [1012, 101]
        state.tourneyState.blockedCards = [1012]
        core.receive(state, live: true)
        core.autoPickTeam = { heroes, slot in heroes[slot]?.hand.first }
        core.tick()
        #expect(wire.casts.map(\.cardID) == [101])
        #expect(core.me?.hand == [1012, 101])
    }

    /// Task 6 (Task 5 review, Minor 2): `RR_AUTOPLAY=1` in 2v2 casts the bot's pick (`autoPickTeam`, given every hero and my
    /// slot) at `targets.botTarget` (here 3, the lower HP share), even when a tap would go elsewhere (the last opponent I
    /// cast at, 2): it aims there, casts there and ends the aim there, not at `opponentSlot`; then waits `autoCastMs`.
    @Test func autoPlayIn2v2CastsAtTheBotTarget() {
        let wire = Wire()
        let core = live4(wire)
        var asked: [(Int, Int)] = []
        core.autoPickTeam = { heroes, slot in asked.append((heroes.count, slot)); return 101 }
        #expect(core.cast(card: 101, target: 2))                 // a drag: the tap's target is now 2
        core.receive(state4(hp: [2: 270, 3: 150]), live: true)
        #expect(core.defaultTarget(card: 101) == 2)
        wire.sent.removeAll()
        core.tick()
        #expect(asked.count == 1 && asked[0] == (4, 0))
        let aims = wire.sent.compactMap { if case .tourneyAim(let a) = $0.envelope.body { return a }; return nil }
        #expect(aims.map(\.targetSlot) == [3, 3])
        #expect(aims.map(\.cardID) == [101, 0])
        #expect(aims.first?.progress == 1000)
        #expect(wire.casts.map(\.targetSlot) == [3])
        // At most one cast per `autoCastMs`.
        wire.nowMs += TourneyMatchClientCore.autoCastMs - 1
        core.tick()
        #expect(wire.casts.count == 1)
        wire.nowMs += 1
        core.tick()
        #expect(wire.casts.map(\.targetSlot) == [3, 3])
        // Knocked out: no pick is asked for.
        core.receive(state4(ko: [0]), live: true)
        wire.nowMs += TourneyMatchClientCore.autoCastMs
        core.tick()
        #expect(asked.count == 2 && wire.casts.count == 2)
    }

    /// The seat's `team` decides, not slot / 2: here slots 0–1 are team 1 and slots 2–3 team 0. As slot 0 I am team 1, my
    /// partner is 1, the opponents 2 and 3; auto-play casts at an opponent; team 1 winning is my win.
    @Test func aSeatsTeamIsReadFromTheSeat() {
        let wire = Wire()
        let core = makeCore(wire)
        core.targets = FakeTargets()
        core.start(tournamentID: "t1", matchID: "r1m0", playerID: me, heroID: "hero-1", codeHash: Data(), botMode: false)
        var w = welcome(.fighter, slot: 0)
        w.tourneyWelcome.team = 1
        core.receive(w, live: false)
        func swapped(_ phase: RRTourneyPhase, msLeft: UInt32 = 0, winnerTeam: Int32? = nil) -> RREnvelope {
            var e = match4(phase, msLeft: msLeft, winnerTeam: winnerTeam)
            for i in e.tourneyMatch.seats.indices { e.tourneyMatch.seats[i].team = i < 2 ? 1 : 0 }
            return e
        }
        core.receive(swapped(.called), live: false)
        core.receive(swapped(.live, msLeft: 100_000), live: false)
        core.receive(state4(hp: [2: 150, 3: 270]), live: true)
        #expect(core.myTeam == 1 && core.partnerSlot == 1 && core.opponents == [2, 3])
        #expect(core.teamOf(2) == 0 && core.teamOf(1) == 1)
        core.autoPickTeam = { _, _ in 101 }
        core.tick()
        #expect(wire.casts.map(\.targetSlot) == [2])
        #expect(!core.canTarget(card: 101, slot: 1) && core.canTarget(card: 105, slot: 1))
        core.receive(swapped(.finished, winnerTeam: 1), live: false)
        #expect(core.step == .finished(won: true))
    }

    /// Task 6 (Task 5 review): the watched feed moving to another match drops the last match's aims, so no stale aim line
    /// is drawn on the new match's heroes.
    @Test func watchingAnotherMatchClearsTheAims() {
        let core = makeCore(Wire())
        core.watch(tournamentID: "t1", playerID: me, heroID: "h", codeHash: Data())
        var w = RREnvelope()
        w.tourneyWelcome.role = .spectator
        w.tourneyWelcome.matchID = "r1m0"
        core.receive(w, live: false)
        let order = [oppA, oppB, mate, them]
        core.receive(match4(.live, msLeft: 100_000, order: order), live: false)
        core.receive(state4(aims: [(0, 101, 2, 500)]), live: true)
        #expect(core.aims.count == 1)
        core.receive(match4(.countdown, msLeft: 3_000, order: order, id: "r1m1"), live: false)
        #expect(core.feed?.matchID == "r1m1")
        #expect(core.aims.isEmpty)
        // A NONE welcome (no longer watching) drops them too.
        core.receive(match4(.live, msLeft: 100_000, order: order, id: "r1m1"), live: false)
        var s = state4(aims: [(1, 101, 3, 500)])
        s.tourneyState.matchID = "r1m1"
        core.receive(s, live: true)
        #expect(core.aims.count == 1)
        var none = RREnvelope()
        none.tourneyWelcome.role = .none
        core.receive(none, live: false)
        #expect(core.aims.isEmpty)
    }

    /// Ruling 5: 1v1 is as before. Every card (attack or not) goes at the other slot, `winner_slot` decides, no partner.
    @Test func oneVOneStillCastsAtTheOpponent() {
        let wire = Wire()
        let core = started(wire, slot: 1)
        core.targets = FakeTargets()
        core.receive(match(.live, msLeft: 180_000, meSecond: true), live: false)
        #expect(core.myTeam == 1 && core.partnerSlot == nil && core.opponents == [0])
        #expect(core.defaultTarget(card: 101) == 0 && core.defaultTarget(card: 104) == 0 && core.defaultTarget(card: 406) == 0)
        #expect(core.cast(card: 104))
        #expect(core.cast(card: 101))
        core.aim(card: 101, progress: 0.5)
        guard case .tourneyAim(let a) = wire.sent.last?.envelope.body else { Issue.record("no aim"); return }
        #expect(a.targetSlot == 0)
        #expect(wire.casts.map(\.targetSlot) == [0, 0])
        core.receive(match(.finished, winner: 1, meSecond: true), live: false)
        #expect(core.step == .finished(won: true))
    }
}

/// Task 6b round 2: my gauge between States refills from the last State's power and when it arrived, only while I fight a
/// live duel; the next State replaces it; watching, the countdown and the result show the State's number (nil). Kotlin
/// twin: `myPowerRefillsBetweenStatesOnlyWhileLive`, `aSpectatorHasNoRefillingGauge`.
@Suite struct TourneyMatchClientCorePowerTests {
    private func state(_ power: UInt32) -> RREnvelope {
        var e = RREnvelope()
        e.tourneyState.matchID = "r1m0"
        e.tourneyState.msLeft = 120_000
        e.tourneyState.powerMilli = power
        e.tourneyState.heroes = [(0, 80, 100), (1, 30, 120)].map { slot, hp, max in
            var h = RRTourneyHeroState()
            h.slot = UInt32(slot); h.hp = UInt32(hp); h.maxHp = UInt32(max)
            return h
        }
        return e
    }

    @Test func myPowerRefillsBetweenStatesOnlyWhileLive() {
        let wire = Wire()
        let core = started(wire)
        core.receive(match(.countdown, msLeft: 3_000), live: false)
        #expect(core.myPowerMilli(at: wire.nowMs, refillPerSecond: 1, maxPower: 10) == nil)
        core.receive(match(.live, msLeft: 120_000), live: false)
        #expect(core.myPowerMilli(at: wire.nowMs, refillPerSecond: 1, maxPower: 10) == nil) // live, no State yet
        core.receive(state(3_000), live: true)
        #expect(core.stateAtMs == 10_000)
        #expect(core.myPowerMilli(at: 10_000, refillPerSecond: 1, maxPower: 10) == 3_000)
        #expect(core.myPowerMilli(at: 10_080, refillPerSecond: 1, maxPower: 10) == 3_080)
        wire.nowMs = 10_100
        core.receive(state(1_000), live: true) // a cast spent power: the host's number wins
        #expect(core.stateAtMs == 10_100)
        #expect(core.myPowerMilli(at: 10_150, refillPerSecond: 1, maxPower: 10) == 1_050)
        #expect(core.myPowerMilli(at: 30_000, refillPerSecond: 1, maxPower: 10) == 10_000)
        core.receive(match(.finished, winner: 0), live: false)
        #expect(core.myPowerMilli(at: 10_200, refillPerSecond: 1, maxPower: 10) == nil)
    }

    @Test func aSpectatorHasNoRefillingGauge() {
        let wire = Wire()
        let core = watching(wire)
        core.receive(watched(.live, msLeft: 120_000), live: false)
        core.receive(watchedState(), live: true)
        #expect(core.myPowerMilli(at: wire.nowMs + 50, refillPerSecond: 1, maxPower: 10) == nil)
    }
}

// MARK: - Link mode (booth ping, Task 2)

// A registered phone on its Tournament screen keeps a quiet link to the iPad (`TourneyLinkGate`, the core's link mode),
// so the booth can draw its ping. Kotlin twin: the same tests and vectors in `TourneyMatchClientCoreTest`.
private func linkedWelcome() -> RREnvelope {
    var e = RREnvelope()
    e.tourneyWelcome.role = .linked
    return e
}

extension TourneyMatchClientCoreTests {
    @Test func theGateStartsALinkForAnEntrantOnTheScreen() {
        typealias G = TourneyLinkGate
        #expect(G.decide(screenActive: true, entrant: true, tournamentID: "t1", matchOrWatchRunning: false, linked: false) == .start)
        // Already linked: nothing to do.
        #expect(G.decide(screenActive: true, entrant: true, tournamentID: "t1", matchOrWatchRunning: false, linked: true) == G.Action.none)
    }

    @Test func leavingTheScreenStopsTheLinkAndReturningStartsIt() {
        typealias G = TourneyLinkGate
        #expect(G.decide(screenActive: false, entrant: true, tournamentID: "t1", matchOrWatchRunning: false, linked: true) == .stop)
        #expect(G.decide(screenActive: false, entrant: true, tournamentID: "t1", matchOrWatchRunning: false, linked: false) == G.Action.none)
        #expect(G.decide(screenActive: true, entrant: true, tournamentID: "t1", matchOrWatchRunning: false, linked: false) == .start)
        // With the core: stop drops link mode; a new link says hello again.
        let wire = Wire()
        wire.nowMs = 0
        let core = makeCore(wire)
        core.link(tournamentID: "t1", playerID: me, heroID: "hero-1", nowMs: 0)
        core.receive(linkedWelcome(), live: false)
        #expect(core.isLinking)
        core.stop()
        #expect(!core.isLinking)
        #expect(core.step == .connecting)
        wire.nowMs = 5_000
        core.link(tournamentID: "t1", playerID: me, heroID: "hero-1", nowMs: 5_000)
        #expect(wire.hellos.count == 4)
        #expect(core.isLinking)
    }

    @Test func aMatchOrWatchTakesTheHubOver() {
        typealias G = TourneyLinkGate
        #expect(G.decide(screenActive: true, entrant: true, tournamentID: "t1", matchOrWatchRunning: true, linked: true) == G.Action.none)
        #expect(G.decide(screenActive: true, entrant: true, tournamentID: "t1", matchOrWatchRunning: true, linked: false) == G.Action.none)
        // With the core: my match called while linked → fighter on the same hub (hello watch: false), link mode ends.
        let wire = Wire()
        let core = makeCore(wire)
        core.link(tournamentID: "t1", playerID: me, heroID: "hero-1", nowMs: wire.nowMs)
        core.receive(linkedWelcome(), live: false)
        core.start(tournamentID: "t1", matchID: "r1m0", playerID: me, heroID: "hero-1", codeHash: Data(), botMode: false)
        #expect(!core.isLinking)
        #expect(core.step == .connecting)
        #expect(wire.hellos.count == 4)
        core.receive(welcome(.fighter), live: false)
        #expect(core.step == .ready)
        #expect(wire.readies.count == 1)
    }

    @Test func noTournamentOrNotAnEntrantNeverLinks() {
        typealias G = TourneyLinkGate
        #expect(G.decide(screenActive: true, entrant: true, tournamentID: nil, matchOrWatchRunning: false, linked: false) == G.Action.none)
        #expect(G.decide(screenActive: true, entrant: false, tournamentID: "t1", matchOrWatchRunning: false, linked: false) == G.Action.none)
    }

    @Test func aLinkEndsWhenTheTournamentEnds() {
        typealias G = TourneyLinkGate
        #expect(G.decide(screenActive: true, entrant: true, tournamentID: nil, matchOrWatchRunning: false, linked: true) == .stop)
        #expect(G.decide(screenActive: true, entrant: false, tournamentID: "t1", matchOrWatchRunning: false, linked: true) == .stop)
    }

    @Test func aLinkedWelcomeIsQuiet() {
        let wire = Wire()
        let core = makeCore(wire)
        core.link(tournamentID: "t1", playerID: me, heroID: "hero-1", nowMs: wire.nowMs)
        #expect(core.step == .connecting)
        #expect(wire.hellos.count == 2)
        #expect(Set(wire.hellos.map(\.1)) == [false, true])
        #expect(wire.helloBodies().allSatisfy { !$0.watch && $0.tournamentID == "t1" && $0.playerID == me && $0.heroID == "hero-1" })
        guard case .tourneyHello(let h) = core.helloEnvelope.body else { Issue.record("no hello"); return }
        #expect(!h.watch && h.tournamentID == "t1")
        core.receive(linkedWelcome(), live: false)
        #expect(core.step == .linked)
        #expect(core.feed == nil && core.mySlot == nil)
        // Quiet: no Ready, no hello again, not on a repeat link, nor over a minute of ticks; a stray match message changes nothing.
        let sent = wire.sent.count
        core.link(tournamentID: "t1", playerID: me, heroID: "hero-1", nowMs: wire.nowMs)
        for _ in 0..<60 { wire.nowMs += 1_000; core.tick() }
        core.receive(match(.called), live: false)
        #expect(wire.sent.count == sent)
        #expect(core.step == .linked)
        #expect(!core.linkDue(nowMs: wire.nowMs))
    }

    @Test func aRefusedLinkRetriesAfter30s() {
        let wire = Wire()
        wire.nowMs = 0
        let core = makeCore(wire)
        core.link(tournamentID: "t1", playerID: me, heroID: "hero-1", nowMs: 0)
        core.receive(noneWelcome(full: true), live: false)
        #expect(core.step == .linkRefused)
        #expect(TourneyMatchClientCore.linkRetryMs == 30_000)
        #expect(core.linkRetryAtMs == 30_000)
        #expect(!core.linkDue(nowMs: 29_999))
        #expect(core.linkDue(nowMs: 30_000))
        // The core says nothing by itself (the shell closed the hub); the shell links again when due.
        wire.nowMs = 30_000; core.tick()
        #expect(wire.hellos.count == 2)
        core.link(tournamentID: "t1", playerID: me, heroID: "hero-1", nowMs: 30_000)
        #expect(wire.hellos.count == 4)
        #expect(core.step == .connecting)
        #expect(!core.linkDue(nowMs: 30_000))
        // A plain NONE (not an entrant) is refused the same way.
        core.receive(noneWelcome(full: false), live: false)
        #expect(core.step == .linkRefused)
        #expect(core.linkRetryAtMs == 60_000)
    }

    @Test func anUnsolicitedRefusalWhileLinkedRetriesAfter30s() {
        let wire = Wire()
        wire.nowMs = 0
        let core = makeCore(wire)
        core.link(tournamentID: "t1", playerID: me, heroID: "hero-1", nowMs: 0)
        core.receive(linkedWelcome(), live: false)
        #expect(core.step == .linked)
        // The host went Bluetooth-only and pushes NONE + full with no hello asked.
        wire.nowMs = 5_000
        core.receive(noneWelcome(full: true), live: false)
        #expect(core.step == .linkRefused)
        #expect(!core.linkDue(nowMs: 34_999))
        #expect(core.linkDue(nowMs: 35_000))
        #expect(wire.hellos.count == 2)
    }

    /// Final review M2: in link mode a FIGHTER or SPECTATOR welcome (the host still seats me: my last match's `played`
    /// write hasn't landed) is a refusal with the 2 s hello retry, not ignored. Kotlin twin: the same vectors.
    @Test func aFighterOrSpectatorWelcomeWhileLinkingRetriesAfter2s() {
        let wire = Wire()
        wire.nowMs = 0
        let core = makeCore(wire)
        core.link(tournamentID: "t1", playerID: me, heroID: "hero-1", nowMs: 0)
        wire.nowMs = 1_000
        core.receive(welcome(.fighter), live: false)
        #expect(core.step == .linkRefused)
        #expect(!core.linkDue(nowMs: 2_999))
        #expect(core.linkDue(nowMs: 3_000))
        // The shell links again; this time the host answers SPECTATOR: the same short retry.
        wire.nowMs = 3_000
        core.link(tournamentID: "t1", playerID: me, heroID: "hero-1", nowMs: 3_000)
        #expect(wire.hellos.count == 4)
        wire.nowMs = 3_500
        core.receive(spectatorWelcome(), live: false)
        #expect(core.step == .linkRefused)
        #expect(!core.linkDue(nowMs: 5_499))
        #expect(core.linkDue(nowMs: 5_500))
        // Then LINKED: linked, no retry pending.
        core.link(tournamentID: "t1", playerID: me, heroID: "hero-1", nowMs: 5_500)
        core.receive(linkedWelcome(), live: false)
        #expect(core.step == .linked)
        #expect(!core.linkDue(nowMs: 60_000))
        #expect(core.isLinking)
    }

    /// Task 4: which tournament the shell links to. One of mine still in registration or running (the frozen bracket),
    /// the selected one first; never a done or cancelled one, and never one I'm not in.
    @Test func theLinkTargetIsMyOpenOrRunningTournament() {
        typealias G = TourneyLinkGate
        #expect(G.target([], selected: nil) == nil)
        #expect(G.target([("t1", false, .registration), ("t2", false, .running)], selected: "t1") == nil)
        #expect(G.target([("t1", true, .done), ("t2", true, .cancelled)], selected: "t1") == nil)
        #expect(G.target([("t1", false, .registration), ("t2", true, .registration)], selected: "t1") == "t2")
        #expect(G.target([("t1", true, .running), ("t2", true, .registration)], selected: nil) == "t1")
        #expect(G.target([("t1", true, .running), ("t2", true, .registration)], selected: "t2") == "t2")
    }
}

/// Task 5 (spritekit duel and hit effects): `fxHits` lists every hit, poison tick and assist. Kotlin twin: same names, same inputs.
@Suite struct TourneyMatchClientCoreFxHitsTests {
    @Test func everyHitAndAssistIsNumberedInOrder() {
        let core = started(Wire())
        core.receive(match(.live, msLeft: 180_000), live: false)
        core.receive(hitOf(caster: 1, target: 0, card: 7, damage: 12), live: false)
        core.receive(hitOf(caster: 0, target: 1, card: 8, damage: 5), live: false)
        core.receive(assist(caster: 0, target: 0, card: 105, healed: 20), live: false)
        #expect(core.fxHits.count == 3)
        let seqs = core.fxHits.map(\.seq)
        #expect(seqs == seqs.sorted() && Set(seqs).count == 3)
        #expect(core.fxHits.map(\.card) == [7, 8, 105])
        #expect(core.fxHits[2].assist != nil && core.fxHits[0].assist == nil)
        #expect(core.fxHits[0].aimed == nil)
        #expect(core.fxHits[0].seq == core.lastHitTaken?.seq)
    }

    @Test func partnersHitOnOpponentIsKept() {
        let core = live4(Wire())
        core.receive(hit(caster: 1, target: 2, damage: 9), live: false)
        #expect(core.fxHits.count == 1)
        #expect(core.fxHits[0].caster == 1 && core.fxHits[0].target == 2 && core.fxHits[0].damage == 9)
        #expect(core.lastResult == nil)
        #expect(core.lastHitTaken == nil)
    }

    @Test func poisonTickOnOpponentIsKept() {
        let core = live4(Wire())
        core.receive(hitOf(caster: 3, target: 2, card: 101, damage: 4, poison: true), live: false)
        #expect(core.fxHits.count == 1)
        #expect(core.fxHits[0].poison && !core.fxHits[0].selfCast && core.fxHits[0].target == 2 && core.fxHits[0].caster == 3)
        #expect(core.lastHitTaken == nil)
    }

    @Test func fxHitsKeepTheNewest32() {
        let core = live4(Wire())
        for i in 1...40 { core.receive(hit(caster: 1, target: 2, card: 100 + i), live: false) }
        #expect(core.fxHits.count == 32)
        #expect(core.fxHits.first?.card == 109)
        #expect(core.fxHits.last?.card == 140)
    }

    @Test func fxHitsClearOnNewCountdown() {
        let core = live4(Wire())
        core.receive(hit(caster: 1, target: 2), live: false)
        #expect(core.fxHits.count == 1)
        core.receive(match4(.countdown, msLeft: 3_000, order: [me, mate, oppA, oppB]), live: false)
        #expect(core.fxHits.isEmpty)
    }

    @Test func watchingFillsFxHits() {
        let core = watching(Wire())
        core.receive(watched(.called), live: false)
        core.receive(hitOf(caster: 1, target: 0, card: 7, damage: 12), live: false)
        core.receive(assist(caster: 0, target: 1, card: 206, power: 3), live: false)
        #expect(core.fxHits.map(\.card) == [7, 206])
        #expect(core.fxHits.map(\.seq) == [1, 2])
        #expect(core.fxHits[1].assist != nil)
    }
}
