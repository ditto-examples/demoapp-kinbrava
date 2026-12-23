import Foundation
import RRFormat
import RRProto
import Testing

// The host's match engine core (`TourneyMatchCore`, driven by RRNet's `TournamentMatchHost`) against a fake hub, a fake
// bracket and a fake room: who gets a seat, who may cast, the countdown, REPLAY, the result and CANCEL (plan Review
// Focus 1, 2, 5). No Ditto; writes land at once (or fail) as the test says.

private let playerA = "0a0a", playerB = "0b0b"
private let peerA = "peer-a", peerB = "peer-b"
/// Phase 5: entrants of the tournament who are not seated in r1m0 (they may watch), and a stranger.
private let playerC = "0c0c", playerD = "0d0d", stranger = "0e0e"
private let peerC = "peer-c", peerD = "peer-d", peerE = "peer-e"
/// Phase 7 (2v2): an entrant seated in no 2v2 match here (a watcher), and its peer.
private let playerW = "0f0f", peerW = "peer-w"

private final class FakeRoom: TourneyMatchRules {
    var begun: (classIds: [String], botSlots: Set<Int>, startMs: Int64)?
    var casts: [(slot: Int, card: Int, target: Int)] = []
    var events: [TourneyRoomEvent] = []
    var result: TourneyRoomResult?
    /// The shared MatchRun could not be built: the room shows no heroes.
    var broken = false
    /// Heroes in the room: one per class it was begun with (2 before `begin`).
    var count: Int { begun?.classIds.count ?? 2 }
    /// Phase 7: the slots that are knocked out (a cast at one is NO_TARGET, as the shared room).
    var down: Set<Int> = []
    /// Phase 7: each team's share as the room computes it (`MatchRun.teamShare`).
    var teamShares = [1000, 1000]
    /// Phase 7: slots with a guard up.
    var guarded: Set<Int> = []

    private func team(_ slot: Int) -> Int { slot < count / 2 ? 0 : 1 }

    func begin(classIds: [String], botSlots: Set<Int>, startMs: Int64) { begun = (classIds, botSlots, startMs) }
    /// As the shared rule, reduced: card 101 is an attack (an opponent only), card 316 a partner card (my partner only,
    /// in 2v2). A refused cast changes nothing and makes no event.
    func cast(slot: Int, card: Int, target: Int, nowMs: Int64) -> TourneyCastStatus {
        guard (0..<count).contains(target), !down.contains(target) else { return .noTarget }
        if card == 316 {
            guard count == 4, target == slot ^ 1 else { return .noTarget }
            casts.append((slot, card, target))
            events.append(.assist(TourneyWatchAssist(caster: slot, target: target, card: card, healed: 30, power: 0, revived: false,
                                                     shielded: false, guarded: false)))
            return .ok
        }
        guard team(target) != team(slot) else { return .noTarget }
        casts.append((slot, card, target))
        events.append(.hit(casterSlot: slot, targetSlot: target, card: card, damage: 5, weakness: false, blocked: false,
                           reflected: 0, knockedOut: false))
        return .ok
    }
    var ticks = 0
    /// Phase 6: the teams the host forfeited (`forfeit`).
    var forfeited: [Int] = []
    func tick(nowMs: Int64) { ticks += 1 }
    func forfeit(team: Int, nowMs: Int64) {
        forfeited.append(team)
        if result == nil {
            result = TourneyRoomResult(winnerTeam: 1 - team, how: .forfeit, hpPerMille: Array(repeating: 800, count: count),
                                       damageDealt: Array(repeating: 20, count: count), endedAtMs: nowMs)
        }
    }
    func view(slot: Int, nowMs: Int64) -> TourneyRoomSnapshot {
        let hero = { (i: Int) in
            var hero = TourneyHeroSnapshot(hp: self.down.contains(i) ? 0 : 80, maxHp: 100, powerMilli: i == slot ? 3000 : 0,
                                hand: i == slot ? [101, 102] : [], weakness: "fire", glowing: false, knockedOut: self.down.contains(i),
                                guarded: self.guarded.contains(i))
            if i == slot { hero.blockedCards = [102] }
            return hero
        }
        return TourneyRoomSnapshot(heroes: broken ? [] : (0..<count).map(hero), remainingMs: broken ? 0 : 170_000, result: result,
                                   teamPerMille: broken ? [] : teamShares)
    }
    func drainEvents() -> [TourneyRoomEvent] { defer { events = [] }; return events }
}

/// The shared `Match` reduced to what the engine reads: one bracket match "r1m0" between A and B. Phase 6: r1m0 may
/// feed "r2m0" (`fedStatus`; nil = r1m0 is the final), which is then called or live with the same seats.
private final class FakeBracket: TourneyMatchBracket {
    var status: Tourney.MatchStatus = .pending
    var bBot = false
    var champion: String?
    /// r1m0's winner and how, once done.
    var winner: String?
    var how: Tourney.MatchEnd?
    /// Phase 6: the status of r2m0, the match r1m0 feeds; nil = r1m0 is the final.
    var fedStatus: Tourney.MatchStatus?
    /// Final fix wave, C1: a second feeder "r1m1" of r2m0 (its side B), between the same seats; nil = none.
    var siblingStatus: Tourney.MatchStatus?
    var siblingWinner: String?
    /// The bracket match the fake plays (phase 5: the next match gets another id).
    var matchName = "r1m0"
    /// The tournament's frozen people (phase 5, `Match.canWatch`).
    var entrants: Set<String> = [playerA, playerB, playerC, playerD, playerW]
    /// Phase 7: a 2v2 match. Side A = Vex (A) & Gorin (C), side B = Mara (B) & Ash (D); teamA / teamB keep the ids
    /// playerA / playerB as the sides' team ids.
    var twoVTwo = false
    /// Phase 6: what the engine gave the panel last.
    var lastSeats: [TourneySeatState] = []
    var lastRestarted = false
    var lastSaving: TourneySavingState?
    func lastRestartedAfterPanel(_ rig: Rig) -> Bool { _ = rig.host.panel; return lastRestarted }
    var seatList: [TourneyMatchSeat] {
        if twoVTwo {
            return [TourneyMatchSeat(slot: 0, playerId: playerA, name: "Vex", heroClass: "warrior", bot: false, team: 0),
                    TourneyMatchSeat(slot: 1, playerId: playerC, name: "Gorin", heroClass: "cleric", bot: false, team: 0),
                    TourneyMatchSeat(slot: 2, playerId: playerB, name: "Mara", heroClass: "mage", bot: bBot, team: 1),
                    TourneyMatchSeat(slot: 3, playerId: playerD, name: "Ash", heroClass: "rogue", bot: bBot, team: 1)]
        }
        return [TourneyMatchSeat(slot: 0, playerId: playerA, name: "Vex", heroClass: "warrior", bot: false),
                TourneyMatchSeat(slot: 1, playerId: playerB, name: "Mara", heroClass: "mage", bot: bBot)]
    }

    private func match(_ s: Tourney.MatchStatus, winner: String? = nil, how: Tourney.MatchEnd? = nil,
                       fed: Tourney.MatchStatus? = nil, reopen: Bool = false) -> Tourney.Result {
        var ms = [Tourney.Match(id: matchName, round: 1, index: 0, teamA: playerA, teamB: playerB, status: s, winner: winner,
                                how: winner == nil ? nil : (how ?? .played), feedsMatch: fedStatus == nil ? nil : "r2m0")]
        if let fed { ms.append(Tourney.Match(id: "r2m0", round: 2, index: 0, teamA: winner, status: fed)) }
        return Tourney.Result(matches: ms, champion: fedStatus == nil ? winner : nil, reopen: reopen)
    }
    /// A write landed: the document now says what it wrote.
    func apply(_ r: Tourney.Result) {
        for m in r.matches {
            if m.id == matchName { status = m.status; winner = m.winner; how = m.how }
            if m.id == "r2m0" { fedStatus = m.status }
            if m.id == "r1m1", siblingStatus != nil { siblingStatus = m.status; siblingWinner = m.winner }
        }
        if r.reopen { champion = nil } else if r.champion != nil { champion = r.champion }
    }

    private var activeID: String? {
        if status == .called || status == .live { return matchName }
        if siblingStatus == .called || siblingStatus == .live { return "r1m1" }
        if fedStatus == .called || fedStatus == .live { return "r2m0" }
        return nil
    }
    func activeMatch() -> TourneyActiveMatch? {
        activeID.map { TourneyActiveMatch(matchId: $0, live: ($0 == matchName ? status : $0 == "r1m1" ? siblingStatus : fedStatus) == .live) }
    }
    func seats(matchID: String) -> [TourneyMatchSeat]? { seatList }
    func stageSeed(matchID: String) -> Int? { 7 }
    func role(playerID: String) -> TourneyMatchRole {
        guard let id = activeID, let s = seatList.first(where: { $0.playerId == playerID }) else { return .none }
        return .fighter(matchId: id, slot: s.slot)
    }
    func canWatch(playerID: String) -> Bool { entrants.contains(playerID) && role(playerID: playerID) == .none }
    func call() -> Tourney.Result? { status == .pending ? match(.called) : nil }
    func goLive(matchID: String) -> Tourney.Result? {
        if matchID == "r1m1", siblingStatus != nil { return siblingStatus == .called ? Tourney.Result(matches: [sibling(.live)], champion: nil) : nil }
        if matchID == "r2m0" {
            return fedStatus == .called ? Tourney.Result(matches: [Tourney.Match(id: "r2m0", round: 2, index: 0, teamA: winner, status: .live)],
                                                         champion: nil) : nil
        }
        return status == .called ? match(.live) : nil
    }
    /// The document's match as read back (fix round 1: the engine waits until it shows what was written).
    func match(id: String) -> Tourney.Match? {
        if id == "r2m0" { return fedStatus.map { Tourney.Match(id: "r2m0", round: 2, index: 0, teamA: winner, teamB: siblingWinner, status: $0) } }
        if id == "r1m1", siblingStatus != nil { return siblingStatus.map { sibling($0, winner: siblingWinner) } }
        guard id == matchName else { return nil }
        return Tourney.Match(id: matchName, round: 1, index: 0, teamA: playerA, teamB: playerB, status: status, winner: winner,
                             how: how, feedsMatch: fedStatus == nil ? nil : "r2m0")
    }
    func replay(matchID: String) -> Tourney.Result? { status == .live ? match(.called) : nil }
    /// r1m1 as written: it feeds r2m0's side B.
    private func sibling(_ s: Tourney.MatchStatus, winner: String? = nil) -> Tourney.Match {
        Tourney.Match(id: "r1m1", round: 1, index: 1, teamA: playerA, teamB: playerB, status: s, winner: winner,
                      how: winner == nil ? nil : .played, feedsMatch: "r2m0")
    }
    /// Strict about teams (phase 7): anything but 0 / 1 (a slot passed as a team) is refused, as the shared rule does.
    func played(matchID: String, winnerTeam: Int) -> Tourney.Result? {
        guard winnerTeam == 0 || winnerTeam == 1 else { return nil }
        let winnerSlot = winnerTeam
        if matchID == "r1m1", siblingStatus != nil {
            // As `Bracket.advance`: the fed match is read again from the bracket now (side A = r1m0's winner as shown).
            guard siblingStatus == .live else { return nil }
            let w = winnerSlot == 0 ? playerA : playerB
            return Tourney.Result(matches: [sibling(.done, winner: w),
                                            Tourney.Match(id: "r2m0", round: 2, index: 0, teamA: winner, teamB: w, status: fedStatus ?? .pending)],
                                  champion: nil)
        }
        return status == .live ? match(.done, winner: winnerSlot == 0 ? playerA : playerB, fed: fedStatus) : nil
    }
    func forfeit(matchID: String, loserTeam: Int) -> Tourney.Result? {
        guard matchID == matchName, status == .called || status == .live, loserTeam == 0 || loserTeam == 1 else { return nil }
        return match(.done, winner: loserTeam == 0 ? playerB : playerA, how: .forfeit, fed: fedStatus)
    }
    func restart(matchID: String) -> Tourney.Result? { matchID == matchName && status == .live ? match(.called) : nil }
    func correct(matchID: String, team: Int?, how: Tourney.MatchEnd) -> Tourney.Result? {
        guard matchID == matchName, status == .done, fedStatus == nil || fedStatus == .pending || fedStatus == .called else { return nil }
        let fed: Tourney.MatchStatus? = fedStatus == nil ? nil : .pending
        guard let slot = team else { return match(.pending, fed: fed, reopen: fedStatus == nil) }
        guard slot == 0 || slot == 1 else { return nil }
        let w = slot == 0 ? playerA : playerB
        if w == winner {
            if how == .played || how == self.how { return nil }
            // As Kotlin: only `how` changes (the fed match is left as it is); the final still names the champion.
            return match(.done, winner: w, how: how)
        }
        return match(.done, winner: w, how: how, fed: fed)
    }
    func panel(seats: [TourneySeatState], live: TourneyMatchLive?, lastMatchID: String?, restarted: Bool,
               saving: TourneySavingState?) -> TourneyHostMatchPanel? {
        lastSeats = seats; lastRestarted = restarted; lastSaving = saving
        if champion != nil { return nil }
        let locked = saving != nil
        guard let active = activeMatch() else {
            let kept = lastMatchID != nil && live?.outcome?.winnerTeam != nil ? "wins \(lastMatchID ?? "")" : nil
            return TourneyHostMatchPanel(title: nil, seatLines: [], button: .nextMatch, statusLine: kept, locked: locked)
        }
        if active.live {
            return TourneyHostMatchPanel(title: "NOW", seatLines: [], button: nil, statusLine: nil, restart: true, locked: locked)
        }
        let state = { (id: String) in seats.first { $0.playerId == id } }
        let all = seatList.allSatisfy { $0.bot || (state($0.playerId)?.ready == true && state($0.playerId)?.connected == true) }
        return TourneyHostMatchPanel(title: "NOW", seatLines: [], button: all ? .startMatch : .startMatchWaiting, statusLine: nil,
                                     locked: locked)
    }
}

private final class Rig {
    struct Sent { let envelope: RREnvelope; let peer: String; let live: Bool }
    let rules = FakeBracket()
    var rooms: [FakeRoom] = []
    var writes: [TourneyMatchWrite] = []
    var writeOK = true
    /// The store observer delivers our own write before its completion comes back (Ditto may do this).
    var echoBeforeDone = false
    /// Writes wait until the test lands them (`land`).
    var holdWrites = false
    var held: [(Bool) -> Void] = []
    var brokenRooms = false
    /// Fix round 1: a landed write reaches the bracket (the store observer) only on `deliver()`.
    var lagObserver = false
    var undelivered: [Tourney.Result] = []
    /// Fix round 1: the host's write path refuses this write (as `TournamentHost.matchWrite`'s guards).
    var refuse: ((TourneyMatchWrite) -> Bool)?
    /// The store (not the observer) holds a champion: the tournament is `done` there.
    var storeDone = false
    var running = true
    var nowMs: Int64 = 1_000
    var sent: [Sent] = []
    var logs: [String] = []
    var connected: Set<String> = [peerA, peerB, "peer-a2", "peer-x", peerC, peerD, peerE, peerW]
    var host: TourneyMatchCore!

    init(status: Tourney.MatchStatus = .called, bBot: Bool = false, twoVTwo: Bool = false) {
        rules.status = status
        rules.bBot = bBot
        rules.twoVTwo = twoVTwo
        host = TourneyMatchCore(
            context: { [unowned self] in running ? ("t1", rules) : nil },
            makeRoom: { [unowned self] in let r = FakeRoom(); r.broken = brokenRooms; rooms.append(r); return r },
            send: { [unowned self] e, peer, live in sent.append(Sent(envelope: e, peer: peer, live: live)) },
            connected: { [unowned self] in connected },
            write: { [unowned self] w, done in
                writes.append(w)
                /// The write reaches the store (unless refused) and then the observer, at once or on `deliver()`.
                let land = { (ok: Bool) -> Bool in
                    let ok = ok && !(self.refuse?(w) ?? false)
                    guard ok else { return false }
                    if w.result.champion != nil { self.storeDone = true } else if w.result.reopen { self.storeDone = false }
                    if self.lagObserver { self.undelivered.append(w.result) } else { self.rules.apply(w.result) }
                    return true
                }
                if holdWrites {
                    held.append { ok in done(land(ok)) }
                    return
                }
                let ok = land(writeOK)
                if echoBeforeDone { host.step(sendState: false) }
                done(ok)
            },
            now: { [unowned self] in nowMs }, log: { [unowned self] in logs.append($0) },
            countdownMs: 3_000, protocolVersion: 10, stageID: { _ in "lava_bridge" })
    }

    var room: FakeRoom? { rooms.last }

    /// The store observer catches up: every landed write reaches the bracket.
    func deliver() {
        let pending = undelivered
        undelivered = []
        pending.forEach(rules.apply)
    }

    /// `TournamentHost.matchWrite`: a finished tournament takes only a change of its final.
    func refuseLikeTheHost() { refuse = { [unowned self] w in storeDone && !w.result.changesFinal } }

    /// The document's r1m0 status changes (and its result goes, unless done).
    func status(_ st: Tourney.MatchStatus) {
        rules.status = st
        if st != .done { rules.winner = nil; rules.how = nil }
    }

    /// The held writes land (or fail) now, in order.
    func land(_ ok: Bool) {
        let pending = held
        held = []
        pending.forEach { $0(ok) }
    }

    func welcomes(to peer: String) -> [RRTourneyWelcome] {
        sent.compactMap { if $0.peer == peer, case .tourneyWelcome(let w) = $0.envelope.body { return w }; return nil }
    }
    func matches(to peer: String) -> [RRTourneyMatch] {
        sent.compactMap { if $0.peer == peer, case .tourneyMatch(let m) = $0.envelope.body { return m }; return nil }
    }
    func castResults(to peer: String) -> [RRTourneyCastResult] {
        sent.compactMap { if $0.peer == peer, case .tourneyCastResult(let r) = $0.envelope.body { return r }; return nil }
    }

    func hello(_ player: String, from peer: String, live: Bool = false, watch: Bool = false) {
        var e = RREnvelope()
        e.tourneyHello.playerID = TourneyMatchCore.bytes(hex: player)!
        e.tourneyHello.tournamentID = "t1"
        e.tourneyHello.protocolVersion = 10
        e.tourneyHello.watch = watch
        host.receive(peer: peer, live: live, envelope: e)
    }

    func aim(from peer: String, card: UInt32 = 101) {
        var e = RREnvelope()
        e.tourneyAim.cardID = card
        e.tourneyAim.targetSlot = 1
        e.tourneyAim.progress = 500
        host.receive(peer: peer, live: true, envelope: e)
    }

    func states(to peer: String) -> [RRTourneyState] {
        sent.compactMap { if $0.peer == peer, case .tourneyState(let s) = $0.envelope.body { return s }; return nil }
    }
    func hits(to peer: String) -> [RRTourneyHit] {
        sent.compactMap { if $0.peer == peer, case .tourneyHit(let h) = $0.envelope.body { return h }; return nil }
    }

    func ready(from peer: String, matchID: String? = nil) {
        var e = RREnvelope()
        e.tourneyReady.matchID = matchID ?? rules.matchName
        host.receive(peer: peer, live: false, envelope: e)
    }

    func assists(to peer: String) -> [RRTourneyAssist] {
        sent.compactMap { if $0.peer == peer, case .tourneyAssist(let a) = $0.envelope.body { return a }; return nil }
    }

    /// 2v2: all four people seated and ready (or side B bots), START MATCH written, the countdown over: live.
    func goLive2v2() {
        var people = [(playerA, peerA), (playerC, peerC)]
        if !rules.bBot { people += [(playerB, peerB), (playerD, peerD)] }
        for (p, peer) in people { hello(p, from: peer); ready(from: peer) }
        host.startMatch()
        run(3_100)
    }

    func cast(_ id: UInt64, from peer: String, card: UInt32 = 101, target: UInt32 = 1) {
        var e = RREnvelope()
        e.tourneyCast.castID = id
        e.tourneyCast.cardID = card
        e.tourneyCast.targetSlot = target
        host.receive(peer: peer, live: false, envelope: e)
    }

    /// The clock moves on by `ms` in 50 ms steps, as the 20 Hz loop would.
    func run(_ ms: Int64) {
        var left = ms
        var n = 0
        while left > 0 {
            nowMs += 50
            left -= 50
            n += 1
            host.step(sendState: n % 2 == 0)
        }
    }

    /// Both people seated and ready (or B a bot), START MATCH written, the countdown over: live.
    func goLive() {
        hello(playerA, from: peerA)
        ready(from: peerA)
        if !rules.bBot {
            hello(playerB, from: peerB)
            ready(from: peerB)
        }
        host.startMatch()
        run(3_100)
    }
}

struct TourneyMatchCoreTests {
    @Test func helloFromAFighterGetsItsSlot() {
        let rig = Rig()
        rig.hello(playerB, from: peerB)
        let w = rig.welcomes(to: peerB)
        #expect(w.count == 1)
        #expect(w.first?.role == .fighter)
        #expect(w.first?.slot == 1)
        #expect(w.first?.matchID == "r1m0")
        // The same phone's Hello on its second topic is not welcomed again.
        rig.hello(playerB, from: peerB, live: true)
        #expect(rig.welcomes(to: peerB).count == 1)
        // and the match's phase follows the welcome
        #expect(rig.matches(to: peerB).last?.phase == .called)
    }

    @Test func helloBeforeTheCallGetsNone() {
        let rig = Rig(status: .pending)
        rig.hello(playerA, from: peerA)
        #expect(rig.welcomes(to: peerA).map(\.role) == [RRTourneyRole.none])
        // Called now: the phone, still connected, is promoted by a fresh Hello.
        rig.rules.status = .called
        rig.hello(playerA, from: peerA)
        #expect(rig.welcomes(to: peerA).last?.role == .fighter)
        #expect(rig.welcomes(to: peerA).last?.slot == 0)
        // After it is done: none again.
        rig.rules.status = .done
        rig.hello(playerA, from: peerA)
        #expect(rig.welcomes(to: peerA).last?.role == RRTourneyRole.none)
    }

    @Test func startMatchNeedsEveryPersonReady() {
        let rig = Rig(bBot: true)
        rig.hello(playerA, from: peerA)
        rig.host.startMatch()
        #expect(rig.writes.isEmpty)
        #expect(rig.host.panel?.button == .startMatchWaiting)
        rig.ready(from: peerA)
        #expect(rig.host.panel?.button == .startMatch)
        rig.host.startMatch()
        #expect(rig.writes.map(\.result.matches.first?.status) == [.live])
        #expect(rig.matches(to: peerA).last?.phase == .countdown)
        #expect(rig.matches(to: peerA).last?.msLeft == 3_000)
        rig.run(3_100)
        #expect(rig.room?.begun?.classIds == ["warrior", "mage"])
        #expect(rig.room?.begun?.botSlots == [1])
        #expect(rig.matches(to: peerA).last?.phase == .live)
        #expect(rig.matches(to: peerA).last?.stageID == "lava_bridge")
    }

    @Test func goLiveFailingStaysCalled() {
        let rig = Rig(bBot: true)
        rig.writeOK = false
        rig.hello(playerA, from: peerA)
        rig.ready(from: peerA)
        rig.host.startMatch()
        #expect(rig.writes.count == 1)
        rig.run(4_000)
        #expect(rig.rooms.isEmpty)
        #expect(rig.host.panel?.button == .startMatch) // START MATCH stays enabled
    }

    @Test func castFromAnUnseatedPeerIsIgnored() {
        let rig = Rig()
        rig.goLive()
        rig.cast(1, from: "peer-x")
        #expect(rig.room?.casts.isEmpty == true)
        #expect(rig.castResults(to: "peer-x").isEmpty)
        // A peer that said hello for a player who isn't seated is no better.
        rig.hello("0c0c", from: "peer-x")
        rig.cast(2, from: "peer-x")
        #expect(rig.room?.casts.isEmpty == true)
        rig.cast(3, from: peerA)
        #expect(rig.room?.casts.count == 1)
        #expect(rig.castResults(to: peerA).map(\.status) == [.tourneyCastOk])
    }

    @Test func duplicateCastIdIsIgnored() {
        let rig = Rig()
        rig.goLive()
        rig.cast(7, from: peerA)
        rig.cast(7, from: peerA)
        #expect(rig.room?.casts.count == 1)
        #expect(rig.castResults(to: peerA).count == 1)
        rig.cast(8, from: peerA)
        #expect(rig.room?.casts.count == 2)
    }

    @Test func castDuringCountdownIsIgnored() {
        let rig = Rig()
        rig.hello(playerA, from: peerA); rig.ready(from: peerA)
        rig.hello(playerB, from: peerB); rig.ready(from: peerB)
        rig.host.startMatch()
        rig.run(1_000)
        rig.cast(1, from: peerA)
        #expect(rig.rooms.allSatisfy { $0.casts.isEmpty })
        #expect(rig.castResults(to: peerA).map(\.status) == [.tourneyCastNotLive])
        rig.run(2_100)
        rig.cast(2, from: peerA)
        #expect(rig.room?.casts.count == 1)
    }

    @Test func aReturningFighterGetsTheSameSlot() {
        let rig = Rig()
        rig.goLive()
        // A's phone drops and comes back on a new stream (a new peer key here): same player id, same slot.
        rig.hello(playerA, from: "peer-a2")
        #expect(rig.welcomes(to: "peer-a2").last?.slot == 0)
        #expect(rig.welcomes(to: "peer-a2").last?.role == .fighter)
        #expect(rig.matches(to: "peer-a2").last?.phase == .live)
        // Its casts count again; the old peer's no longer do.
        rig.cast(5, from: "peer-a2")
        #expect(rig.room?.casts.map(\.slot) == [0])
        rig.cast(6, from: peerA)
        #expect(rig.room?.casts.count == 1)
    }

    @Test func stateGoesToEachFighterOnLive() {
        let rig = Rig()
        rig.goLive()
        let states = rig.sent.filter { if case .tourneyState = $0.envelope.body { return true }; return false }
        #expect(states.allSatisfy { $0.live })
        let toA = states.filter { $0.peer == peerA }.compactMap { if case .tourneyState(let s) = $0.envelope.body { return s }; return nil }
        #expect(!toA.isEmpty)
        #expect(toA.last?.hand == [101, 102])
        #expect(toA.last?.blockedCards == [102])
        #expect(toA.last?.heroes.count == 2)
        // A hit goes to both fighters on rr_ctrl.
        rig.cast(1, from: peerA)
        rig.run(100)
        let hits = rig.sent.filter { if case .tourneyHit = $0.envelope.body { return true }; return false }
        #expect(Set(hits.map(\.peer)) == [peerA, peerB])
        #expect(hits.allSatisfy { !$0.live })
    }

    @Test func replayWritesCalledAgain() {
        let rig = Rig()
        rig.goLive()
        rig.room?.result = TourneyRoomResult(winnerTeam: nil, how: .replay, hpPerMille: [500, 500], damageDealt: [40, 40], endedAtMs: 0)
        rig.run(100)
        #expect(rig.writes.last?.result.matches.first?.status == .called)
        #expect(rig.rules.status == .called)
        #expect(rig.matches(to: peerA).last?.phase == .replay)
        #expect(rig.matches(to: peerB).last?.phase == .replay)
        // Played again from the start: START MATCH again (both stay ready), a fresh room.
        #expect(rig.host.panel?.button == .startMatch)
        rig.host.startMatch()
        rig.run(3_100)
        #expect(rig.rooms.count == 2)
    }

    @Test func finishWritesPlayedAndOffersNextMatch() {
        let rig = Rig()
        rig.goLive()
        rig.room?.result = TourneyRoomResult(winnerTeam: 1, how: .knockout, hpPerMille: [0, 300], damageDealt: [70, 100], endedAtMs: 0)
        rig.run(100)
        let w = rig.writes.last
        #expect(w?.result.matches.first?.status == .done)
        #expect(w?.result.matches.first?.winner == playerB)
        let finished = rig.matches(to: peerA).last
        #expect(finished?.phase == .finished)
        #expect(finished?.outcome.winnerSlot == 1)
        #expect(finished?.outcome.end == .knockout)
        #expect(finished?.outcome.hpPerMille == [0, 300])
        // The fake's match was the final: no panel (the champion). A bracket with more matches offers NEXT MATCH.
        #expect(rig.host.panel == nil)
        rig.rules.champion = nil
        #expect(rig.host.panel?.button == .nextMatch)
        // Nothing more is written for that match.
        let count = rig.writes.count
        rig.run(1_000)
        #expect(rig.writes.count == count)
    }

    @Test func theResultLineStaysUntilNextMatchIsPressed() {
        let rig = Rig()
        rig.goLive()
        rig.room?.result = TourneyRoomResult(winnerTeam: 1, how: .knockout, hpPerMille: [0, 300], damageDealt: [70, 100], endedAtMs: 0)
        rig.run(100)
        rig.rules.champion = nil                // not the final
        rig.run(2_000)                          // the loop keeps running; the line must not go away on its own
        #expect(rig.host.panel?.statusLine == "wins r1m0")
        #expect(rig.host.panel?.button == .nextMatch)
        rig.rules.status = .pending             // the document offers the next call
        rig.host.nextMatch()
        #expect(rig.host.panel?.statusLine == nil)
    }

    @Test func nextMatchWritesCalled() {
        let rig = Rig(status: .pending)
        #expect(rig.host.panel?.button == .nextMatch)
        rig.host.nextMatch()
        #expect(rig.writes.map(\.result.matches.first?.status) == [.called])
        // Nothing to call while one is called.
        rig.host.nextMatch()
        #expect(rig.writes.count == 1)
    }

    @Test func cancelDuringALiveMatchStopsIt() {
        let rig = Rig()
        rig.goLive()
        rig.host.stop()
        rig.room?.result = TourneyRoomResult(winnerTeam: 0, how: .knockout, hpPerMille: [300, 0], damageDealt: [100, 70], endedAtMs: 0)
        rig.run(1_000)
        #expect(rig.writes.count == 1) // only START MATCH's
        rig.cast(9, from: peerA)
        #expect(rig.room?.casts.isEmpty == true)
    }

    @Test func autoPlayPressesNextAndStart() {
        let rig = Rig(status: .pending, bBot: true)
        rig.host.autoPlay = true
        rig.run(600)
        #expect(rig.rules.status == .called)
        rig.hello(playerA, from: peerA)
        rig.ready(from: peerA)
        rig.run(600)
        #expect(rig.rules.status == .live)
    }

    @Test func noRunningTournamentWelcomesNoneAndStops() {
        let rig = Rig()
        rig.goLive()
        rig.running = false // CANCEL landed, NEW TOURNAMENT, RAID: the tournament isn't running here any more
        rig.run(100)
        rig.cast(4, from: peerA)
        #expect(rig.room?.casts.isEmpty == true)
        rig.hello(playerA, from: peerA)
        #expect(rig.welcomes(to: peerA).last?.role == RRTourneyRole.none)
    }

    // MARK: Fix round 1

    @Test func ourOwnResultEchoingBackFirstStillLogsTheResult() {
        let rig = Rig()
        rig.echoBeforeDone = true
        rig.goLive()
        rig.room?.result = TourneyRoomResult(winnerTeam: 1, how: .knockout, hpPerMille: [0, 300], damageDealt: [70, 100], endedAtMs: 0)
        rig.run(100)
        #expect(rig.logs.contains("tourney match: result r1m0 Mara knockout"))
        #expect(!rig.logs.contains { $0.contains("match engine stopped") })
        #expect(!rig.logs.contains { $0.contains("landed after the match stopped") })
        #expect(rig.rules.status == .done)
    }

    @Test func aRoomThatFailsToBuildGoesBackToCalled() {
        let rig = Rig()
        rig.brokenRooms = true
        rig.goLive()
        #expect(rig.writes.last?.result.matches.first?.status == .called)
        #expect(rig.rules.status == .called)
        #expect(rig.logs.contains { $0.contains("could not be built") })
        #expect(rig.matches(to: peerA).last?.phase == .replay)
        #expect(rig.host.panel?.button == .startMatch) // START MATCH again
        #expect(rig.host.live == nil)                  // no replay line for a room that never ran
    }

    @Test func aNotLiveCastDoesNotTakeAnIdFromTheWindow() {
        let rig = Rig()
        rig.hello(playerA, from: peerA); rig.ready(from: peerA)
        rig.hello(playerB, from: peerB); rig.ready(from: peerB)
        rig.host.startMatch()
        rig.run(1_000)
        rig.cast(1, from: peerA) // the countdown: refused, not remembered
        #expect(rig.castResults(to: peerA).map(\.status) == [.tourneyCastNotLive])
        rig.run(2_100)
        rig.cast(1, from: peerA)
        #expect(rig.room?.casts.count == 1)
    }

    @Test func aCastAfterTheResultIsIgnored() {
        let rig = Rig()
        rig.goLive()
        rig.writeOK = false // the result's write fails, so the match stays over and unwritten
        rig.room?.result = TourneyRoomResult(winnerTeam: 0, how: .knockout, hpPerMille: [300, 0], damageDealt: [100, 70], endedAtMs: 0)
        rig.run(100)
        rig.cast(11, from: peerA)
        #expect(rig.room?.casts.isEmpty == true)
        #expect(rig.castResults(to: peerA).last?.status == .tourneyCastNotLive)
    }

    @Test func theCastWindowForgetsTheOldestAfter64() {
        let rig = Rig()
        rig.goLive()
        for id in 1...65 { rig.cast(UInt64(id), from: peerA) }
        #expect(rig.room?.casts.count == 65)
        rig.cast(1, from: peerA)  // 1 fell out of the last 64
        #expect(rig.room?.casts.count == 66)
        rig.cast(65, from: peerA) // still remembered
        #expect(rig.room?.casts.count == 66)
    }

    @Test func aFailedReplayWriteIsTriedAgain() {
        let rig = Rig()
        rig.goLive()
        rig.writeOK = false
        rig.room?.result = TourneyRoomResult(winnerTeam: nil, how: .replay, hpPerMille: [500, 500], damageDealt: [40, 40], endedAtMs: 0)
        rig.run(100)
        #expect(rig.writes.count == 2) // START MATCH's, then the failed replay
        #expect(rig.rules.status == .live)
        // Final fix wave (review #3): the phones are told REPLAY at once, as FINISHED is, so a failing write never
        // leaves them on a frozen LIVE 0:00; START MATCH waits for the write.
        #expect(rig.matches(to: peerA).last?.phase == .replay)
        #expect(rig.matches(to: peerB).last?.phase == .replay)
        #expect(rig.host.panel?.button == nil)
        rig.writeOK = true
        rig.run(TourneyMatchCore.resultRetryMs + 100)
        #expect(rig.writes.count == 3)
        #expect(rig.rules.status == .called)
        // Told once only.
        #expect(rig.matches(to: peerA).filter { $0.phase == .replay }.count == 1)
        #expect(rig.host.panel?.button == .startMatch)
    }

    @Test func cancelWhileThePlayedWriteIsInFlightWins() {
        let rig = Rig()
        rig.goLive()
        rig.holdWrites = true
        rig.room?.result = TourneyRoomResult(winnerTeam: 0, how: .knockout, hpPerMille: [300, 0], damageDealt: [100, 70], endedAtMs: 0)
        rig.run(100)
        #expect(rig.held.count == 1)
        rig.host.stop()          // CANCEL pressed
        rig.land(true)           // the played write lands after it
        #expect(rig.logs.contains { $0.contains("landed after the match stopped; ignored") })
        #expect(!rig.logs.contains { $0.hasPrefix("tourney match: result r1m0 ") && !$0.contains("landed after") })
        let count = rig.writes.count
        rig.run(TourneyMatchCore.resultRetryMs + 100)
        #expect(rig.writes.count == count) // never retried
        #expect(!rig.host.writing)
    }

    @Test func aRelaunchedHostPlaysTheResetMatchFromTheStart() {
        // The document still says live when the relaunched host's engine starts (idle): nothing to press yet.
        let rig = Rig(status: .live, bBot: true)
        rig.hello(playerA, from: peerA)
        #expect(rig.welcomes(to: peerA).last?.role == .fighter)
        rig.ready(from: peerA)
        #expect(rig.host.panel?.button == nil)
        rig.host.startMatch()
        #expect(rig.writes.isEmpty)
        // The relaunch reset lands: called again. The phone says hello again and is ready; START MATCH plays it anew.
        rig.rules.status = .called
        rig.run(100)
        rig.hello(playerA, from: peerA)
        rig.ready(from: peerA)
        #expect(rig.host.panel?.button == .startMatch)
        rig.host.startMatch()
        rig.run(3_100)
        #expect(rig.rooms.count == 1)
        #expect(rig.room?.begun?.classIds == ["warrior", "mage"])
        #expect(rig.matches(to: peerA).last?.phase == .live)
    }

    /// Final fix wave (review #1), end to end: a relaunched host (a fresh engine, the reset to `called` landed) and a
    /// phone still showing the live duel. The phone's hub says hello again; the welcome and CALLED take it back to ready
    /// (YOU'RE UP), its Ready makes START MATCH work, and the new countdown and LIVE reach it.
    @Test func aRelaunchedHostTakesALivePhoneBackToReadyAndPlaysAgain() {
        let rig = Rig(status: .called, bBot: true)
        var toHost: [RREnvelope] = []
        var clock: Int64 = 50_000
        let phone = TourneyMatchClientCore(send: { e, _ in toHost.append(e) }, now: { clock }, log: { _ in }, protocolVersion: 10)
        phone.start(tournamentID: "t1", matchID: "r1m0", playerID: TourneyMatchCore.bytes(hex: playerA)!, heroID: "h",
                    codeHash: Data(), botMode: false)
        // Before the relaunch: the phone was in the live duel.
        var w = RREnvelope(); w.tourneyWelcome.role = .fighter; w.tourneyWelcome.slot = 0; w.tourneyWelcome.matchID = "r1m0"
        phone.receive(w, live: false)
        var m = RREnvelope(); m.tourneyMatch.matchID = "r1m0"; m.tourneyMatch.phase = .live; m.tourneyMatch.msLeft = 120_000
        phone.receive(m, live: false)
        #expect(phone.step == .live)
        toHost = []
        var delivered = 0
        /// Moves messages both ways until nothing new is sent.
        func pump() {
            for _ in 0..<10 {
                let out = toHost; toHost = []
                for e in out { rig.host.receive(peer: peerA, live: false, envelope: e) }
                let back = rig.sent.dropFirst(delivered).filter { $0.peer == peerA }
                delivered = rig.sent.count
                for s in back { phone.receive(s.envelope, live: s.live) }
                if toHost.isEmpty { break }
            }
        }
        // The hub's new stream says the hello.
        toHost.append(phone.helloEnvelope)
        pump()
        #expect(phone.step == .ready)
        #expect(!phone.cast(card: 101))
        #expect(rig.host.panel?.button == .startMatch)
        rig.host.startMatch()
        pump()
        if case .countdown = phone.step {} else { Issue.record("no countdown on the phone: \(phone.step)") }
        rig.run(3_100)
        clock += 3_100
        pump()
        #expect(phone.step == .live)
        #expect(phone.cast(card: 101))
        pump()
        #expect(rig.room?.casts.count == 1)
    }

    @Test func startMatchSaysWhyItWasIgnored() {
        let rig = Rig(status: .pending)
        rig.host.startMatch()
        #expect(rig.logs.last == "tourney match: START MATCH ignored (no match is called)")
        rig.running = false
        rig.host.startMatch()
        #expect(rig.logs.last == "tourney match: START MATCH ignored (no running tournament)")
        rig.running = true
        rig.rules.status = .called
        rig.host.startMatch()
        #expect(rig.logs.last == "tourney match: START MATCH ignored (not every seat is ready)")
    }

    @Test func parkedOnlyWithNoTournamentAndNothingInFlight() {
        let rig = Rig()
        #expect(!rig.host.parked)
        rig.running = false
        rig.run(50)
        #expect(rig.host.parked)
    }

    @Test func tableHostForwardsTourneyBodiesAndNeverSeatsThem() {
        // TableHost.handle returns for these before its own switch (HelloSeat never sees a TourneyHello).
        var bodies: [RREnvelope] = []
        var e = RREnvelope(); e.tourneyHello.protocolVersion = 10; bodies.append(e)
        e = RREnvelope(); e.tourneyWelcome.slot = 1; bodies.append(e)
        e = RREnvelope(); e.tourneyMatch.matchID = "r1m0"; bodies.append(e)
        e = RREnvelope(); e.tourneyReady.matchID = "r1m0"; bodies.append(e)
        e = RREnvelope(); e.tourneyCast.castID = 1; bodies.append(e)
        e = RREnvelope(); e.tourneyAim.cardID = 1; bodies.append(e)
        e = RREnvelope(); e.tourneyCastResult.castID = 1; bodies.append(e)
        e = RREnvelope(); e.tourneyHit.damage = 1; bodies.append(e)
        e = RREnvelope(); e.tourneyState.msLeft = 1; bodies.append(e)
        #expect(bodies.allSatisfy(TourneyBodies.isTourney))
        var raid = RREnvelope(); raid.hello.protocolVersion = 10
        #expect(!TourneyBodies.isTourney(raid))
        raid = RREnvelope(); raid.cast.castID = 1
        #expect(!TourneyBodies.isTourney(raid))
        #expect(!TourneyBodies.isTourney(RREnvelope()))
    }

    @Test func hexRoundTrips() {
        #expect(TourneyMatchCore.hex(TourneyMatchCore.bytes(hex: "0a1bff")!) == "0a1bff")
        #expect(TourneyMatchCore.bytes(hex: "bot-ABCD-1") == nil)
        #expect(TourneyMatchCore.bytes(hex: "") == nil)
    }

    // MARK: Phase 5: watching (plan Task 3; Review Focus 1, 2, 3, 5)

    @Test func aWatchHelloGetsSpectator() {
        let rig = Rig()
        rig.hello(playerC, from: peerC, watch: true)
        let w = rig.welcomes(to: peerC)
        #expect(w.count == 1)
        #expect(w.first?.role == .spectator)
        #expect(w.first?.matchID == "r1m0")
        #expect(w.first?.full == false)
        #expect(rig.host.watcherCount == 1)
        // The match's phase follows the welcome, as for a fighter.
        #expect(rig.matches(to: peerC).last?.phase == .called)
        #expect(rig.matches(to: peerC).last?.matchID == "r1m0")
        // Its second topic's Hello is not welcomed again and takes no second place.
        rig.hello(playerC, from: peerC, live: true, watch: true)
        #expect(rig.welcomes(to: peerC).count == 1)
        #expect(rig.host.watcherCount == 1)
        #expect(rig.logs.contains { $0.hasPrefix("tourney match: ") && $0.contains("watching") })
    }

    /// Booth watcher strip (plan 2026-12-04 Task 6): the players watching, each once, sorted.
    @Test func watcherPlayersListsEachWatchingPlayerOnce() {
        let rig = Rig()
        #expect(rig.host.watcherPlayers.isEmpty)
        rig.hello(playerD, from: peerD, watch: true)
        rig.hello(playerC, from: peerC, watch: true)
        rig.hello(playerC, from: peerC, live: true, watch: true)
        #expect(rig.host.watcherPlayers == [playerC, playerD].sorted())
    }

    @Test func aWatchHelloWithNoMatchOnIsASpectatorWithNoMatch() {
        let rig = Rig(status: .pending)
        rig.hello(playerC, from: peerC, watch: true)
        #expect(rig.welcomes(to: peerC).last?.role == .spectator)
        #expect(rig.welcomes(to: peerC).last?.matchID == "")
        #expect(rig.matches(to: peerC).isEmpty)
    }

    @Test func capFullAnswersNoneFull() {
        let rig = Rig()
        #expect(TourneyMatchCore.defaultWatchCap == 4)
        #expect(rig.host.watchCap == 4)
        rig.host.watchCap = 1
        rig.hello(playerC, from: peerC, watch: true)
        rig.hello(playerD, from: peerD, watch: true)
        #expect(rig.welcomes(to: peerD).last?.role == RRTourneyRole.none)
        #expect(rig.welcomes(to: peerD).last?.full == true)
        #expect(rig.host.watcherCount == 1)
        // Already a spectator: welcomed again at the cap.
        rig.hello(playerC, from: peerC, watch: true)
        #expect(rig.welcomes(to: peerC).last?.role == .spectator)
        #expect(rig.host.watcherCount == 1)
        // A full phone is never sent the match or State.
        rig.goLive()
        rig.run(1_000)
        #expect(rig.matches(to: peerD).isEmpty)
        #expect(rig.states(to: peerD).isEmpty)
        #expect(!rig.states(to: peerC).isEmpty)
    }

    /// Final fix wave, M3: while the host is on Bluetooth only (the table switched with `TableHost.tableTransports`, or
    /// the host's own radios) the cap in force is 0, so every WATCH is answered "full", unless `RR_TOURNEY_WATCH_CAP` was given at launch; the change
    /// is logged once each way.
    @Test func bluetoothOnlyMeansNoSpectatorsUnlessTheCapWasGiven() {
        typealias C = TourneyMatchCore
        #expect(C.effectiveWatchCap(cap: 4, capGiven: false, bluetoothOnly: false) == 4)
        #expect(C.effectiveWatchCap(cap: 4, capGiven: false, bluetoothOnly: true) == 0)
        #expect(C.effectiveWatchCap(cap: 2, capGiven: true, bluetoothOnly: true) == 2)
        #expect(C.effectiveWatchCap(cap: 0, capGiven: true, bluetoothOnly: false) == 0)
        let rig = Rig()
        var ble = true
        rig.host.bluetoothOnly = { ble }
        #expect(rig.host.effectiveWatchCap == 0)
        rig.hello(playerC, from: peerC, watch: true)
        #expect(rig.welcomes(to: peerC).last?.role == RRTourneyRole.none)
        #expect(rig.welcomes(to: peerC).last?.full == true)
        #expect(rig.host.watcherCount == 0)
        #expect(rig.logs.filter { $0.contains("Bluetooth only") && $0.contains("cap is 0") }.count == 1)
        rig.hello(playerD, from: peerD, watch: true)
        #expect(rig.logs.filter { $0.contains("Bluetooth only") && $0.contains("cap is 0") }.count == 1)
        // The host back on all transports: the launch cap again.
        ble = false
        rig.hello(playerC, from: peerC, watch: true)
        #expect(rig.welcomes(to: peerC).last?.role == .spectator)
        #expect(rig.logs.contains { $0.contains("cap is 4 again") })
        // RR_TOURNEY_WATCH_CAP given at launch: it holds on Bluetooth only too.
        let given = Rig()
        given.host.bluetoothOnly = { true }
        given.host.watchCap = 1
        given.host.watchCapGiven = true
        #expect(given.host.effectiveWatchCap == 1)
        given.hello(playerC, from: peerC, watch: true)
        #expect(given.welcomes(to: peerC).last?.role == .spectator)
    }

    @Test func aClosedSpectatorFreesItsPlace() {
        let rig = Rig()
        rig.host.watchCap = 1
        rig.hello(playerC, from: peerC, watch: true)
        rig.hello(playerD, from: peerD, watch: true)
        #expect(rig.welcomes(to: peerD).last?.full == true)
        // STOP WATCHING closes C's hub: its rr_ctrl is gone at the next step (once the welcome's snapshot grace is over).
        rig.run(TourneyMatchCore.snapshotGraceMs)
        rig.connected.remove(peerC)
        rig.run(50)
        #expect(rig.host.watcherCount == 0)
        rig.hello(playerD, from: peerD, watch: true)
        #expect(rig.welcomes(to: peerD).last?.role == .spectator)
        #expect(rig.host.watcherCount == 1)
        // A closed stream frees its place on the next Hello too, with no step in between.
        rig.connected.insert(peerC)
        rig.nowMs += TourneyMatchCore.snapshotGraceMs
        rig.connected.remove(peerD)
        rig.hello(playerC, from: peerC, watch: true)
        #expect(rig.welcomes(to: peerC).last?.role == .spectator)
        #expect(rig.host.watcherCount == 1)
        // A Hello without `watch` from a spectator peer removes it.
        rig.hello(playerC, from: peerC)
        #expect(rig.welcomes(to: peerC).last?.role == RRTourneyRole.none)
        #expect(rig.host.watcherCount == 0)
    }

    // MARK: Fix round 1 (Task 8 Bug 1): the hub's peer snapshot lags a new rr_ctrl

    /// The hub publishes its peer list every 250 ms, so a spectator's new `rr_ctrl` is missing from `connected()` for up
    /// to a snapshot after its welcome. Hardware: `is watching (1 of 40)` then `stopped watching (… closed)` ~50 ms later.
    @Test func aNewSpectatorIsNotDroppedBeforeTheSnapshotShowsItsStream() {
        let rig = Rig()
        rig.connected.remove(peerC) // its rr_ctrl opened after the last snapshot
        rig.hello(playerC, from: peerC, watch: true)
        #expect(rig.welcomes(to: peerC).last?.role == .spectator)
        rig.run(50)
        #expect(rig.host.watcherCount == 1)
        #expect(!rig.logs.contains { $0.contains("stopped watching") })
        // The next snapshot shows it; it stays, and the match reaches it.
        rig.run(250)
        rig.connected.insert(peerC)
        rig.goLive()
        rig.run(500)
        #expect(rig.host.watcherCount == 1)
        #expect(rig.matches(to: peerC).contains { $0.phase == .live })
        #expect(!rig.states(to: peerC).isEmpty)
        // Seen open, then closed (STOP WATCHING) after the grace: freed at the next step.
        rig.connected.remove(peerC)
        rig.run(50)
        #expect(rig.host.watcherCount == 0)
    }

    /// The hardware case: joined while the match was only called, then START MATCH; the spectator must get the countdown.
    @Test func aSpectatorWhoJoinedWhileCalledGetsTheCountdown() {
        let rig = Rig()
        rig.connected.remove(peerC)
        rig.hello(playerC, from: peerC, watch: true)
        rig.run(100)
        rig.connected.insert(peerC)
        rig.run(200)
        rig.goLive()
        #expect(rig.matches(to: peerC).map(\.phase).contains(.countdown))
        #expect(rig.host.watcherCount == 1)
    }

    /// One whose stream never shows up in the snapshot is dropped after `snapshotGraceMs`, freeing its place.
    @Test func aSpectatorWhoseStreamNeverShowsIsDroppedAfterTheGrace() {
        let rig = Rig()
        rig.connected.remove(peerC)
        rig.hello(playerC, from: peerC, watch: true)
        rig.run(TourneyMatchCore.snapshotGraceMs - 100)
        #expect(rig.host.watcherCount == 1)
        rig.run(200)
        #expect(rig.host.watcherCount == 0)
        #expect(rig.logs.contains { $0.contains("stopped watching") })
    }

    /// A watcher back on a new stream from the same peer (the snapshot still shows the old one closed) is welcomed again
    /// and kept through the grace, not pruned at once.
    @Test func aRewelcomedSpectatorGetsTheGraceAgain() {
        let rig = Rig()
        rig.hello(playerC, from: peerC, watch: true)
        rig.run(TourneyMatchCore.snapshotGraceMs + 100)
        #expect(rig.host.watcherCount == 1)
        rig.connected.remove(peerC) // the old stream closed; the snapshot hasn't shown the new one yet
        rig.hello(playerC, from: peerC, watch: true)
        #expect(rig.welcomes(to: peerC).last?.role == .spectator)
        rig.run(100)
        #expect(rig.host.watcherCount == 1)
    }

    /// Fighters have the same lag in readiness: a just-welcomed, ready fighter counts at once (START MATCH enabled).
    @Test func aJustWelcomedReadyFighterCountsBeforeTheSnapshot() {
        let rig = Rig()
        rig.connected.remove(peerA)
        rig.connected.remove(peerB)
        rig.hello(playerA, from: peerA); rig.ready(from: peerA)
        rig.hello(playerB, from: peerB); rig.ready(from: peerB)
        #expect(rig.host.panel?.button == .startMatch)
        // Never shown in a snapshot: after the grace it no longer counts.
        rig.run(TourneyMatchCore.snapshotGraceMs + 100)
        #expect(rig.host.panel?.button == .startMatchWaiting)
    }

    @Test func aWatcherWhoseMatchIsCalledBecomesAFighter() {
        let rig = Rig(status: .pending)
        rig.host.watchCap = 1
        rig.hello(playerA, from: peerA, watch: true)
        #expect(rig.welcomes(to: peerA).last?.role == .spectator)
        #expect(rig.host.watcherCount == 1)
        // A's match is called: it leaves the spectators (its place is free at once) ...
        rig.rules.status = .called
        rig.run(50)
        #expect(rig.host.watcherCount == 0)
        // ... and its Hello (still flagged watch, from the same peer) is a fighter's: slot 0, the flag ignored.
        rig.hello(playerA, from: peerA, watch: true)
        #expect(rig.welcomes(to: peerA).last?.role == .fighter)
        #expect(rig.welcomes(to: peerA).last?.slot == 0)
        #expect(rig.host.watcherCount == 0)
        rig.ready(from: peerA)
        rig.hello(playerB, from: peerB)
        rig.ready(from: peerB)
        #expect(rig.host.panel?.button == .startMatch)
        // It never counts against the cap: C still gets the one place.
        rig.hello(playerC, from: peerC, watch: true)
        #expect(rig.welcomes(to: peerC).last?.role == .spectator)
        rig.host.startMatch()
        rig.run(3_100)
        rig.cast(1, from: peerA)
        #expect(rig.room?.casts.map(\.slot) == [0])
    }

    @Test func aWatcherSayingAFighterHelloBeforeTheStepIsMovedToItsSeat() {
        let rig = Rig(status: .pending)
        rig.hello(playerA, from: peerA, watch: true)
        rig.rules.status = .called
        rig.hello(playerA, from: peerA) // no step in between
        #expect(rig.welcomes(to: peerA).last?.role == .fighter)
        #expect(rig.host.watcherCount == 0)
    }

    @Test func castFromASpectatorIsIgnored() {
        let rig = Rig()
        rig.goLive()
        rig.hello(playerC, from: peerC, watch: true)
        rig.cast(1, from: peerC)
        #expect(rig.room?.casts.isEmpty == true)
        #expect(rig.castResults(to: peerC).isEmpty)
        #expect(rig.logs.contains { $0.hasPrefix("tourney match: cast ignored (a spectator") })
        rig.aim(from: peerC)
        rig.run(200)
        #expect(rig.states(to: peerA).last?.aims.isEmpty == true)
        #expect(rig.logs.contains { $0.hasPrefix("tourney match: aim ignored (a spectator") })
        #expect(rig.host.live?.outcome == nil)
    }

    @Test func spectatorStateHasNoHandAndComesAtHalfRate() {
        let rig = Rig()
        rig.hello(playerC, from: peerC, watch: true)
        rig.goLive()
        rig.sent = []
        rig.run(2_000) // 40 steps, 20 state steps
        let toA = rig.states(to: peerA), toC = rig.states(to: peerC)
        #expect(toA.count == 20)
        #expect(toC.count == 10)
        let stateSends = rig.sent.filter { s in
            if s.peer == peerC, case .tourneyState = s.envelope.body { return true }
            return false
        }
        #expect(stateSends.allSatisfy { $0.live })
        #expect(toC.allSatisfy { $0.hand.isEmpty && $0.blockedCards.isEmpty && $0.powerMilli == 0 && $0.heroes.count == 2 && $0.matchID == "r1m0" })
        #expect(toC.last?.msLeft == 170_000)
        // The fighters' aims reach the spectators too.
        rig.aim(from: peerA)
        rig.run(200) // two state steps: one of them is the spectators'
        #expect(rig.states(to: peerC).last?.aims.map(\.slot) == [0])
    }

    @Test func spectatorsGetHitsAndTheMatchPhases() {
        let rig = Rig()
        rig.hello(playerC, from: peerC, watch: true)
        rig.goLive()
        let phases = rig.matches(to: peerC).map(\.phase)
        #expect(phases.contains(.countdown))
        #expect(phases.last == .live)
        rig.cast(1, from: peerA)
        #expect(rig.hits(to: peerC).count == 1)
        #expect(rig.hits(to: peerC).first?.casterSlot == 0)
        #expect(rig.hits(to: peerC).first?.damage == 5)
        let hitSends = rig.sent.filter { s in
            if s.peer == peerC, case .tourneyHit = s.envelope.body { return true }
            return false
        }
        #expect(hitSends.allSatisfy { !$0.live })
        rig.room?.result = TourneyRoomResult(winnerTeam: 1, how: .knockout, hpPerMille: [0, 300], damageDealt: [70, 100], endedAtMs: 0)
        rig.run(100)
        #expect(rig.matches(to: peerC).last?.phase == .finished)
        #expect(rig.matches(to: peerC).last?.outcome.winnerSlot == 1)
    }

    @Test func spectatorsGetTheNextMatchCalled() {
        let rig = Rig()
        rig.hello(playerC, from: peerC, watch: true)
        rig.goLive()
        rig.room?.result = TourneyRoomResult(winnerTeam: 1, how: .knockout, hpPerMille: [0, 300], damageDealt: [70, 100], endedAtMs: 0)
        rig.run(100)
        #expect(rig.rules.status == .done)
        #expect(rig.matches(to: peerC).last?.phase == .finished)
        // NEXT MATCH: the next match is called (another id); the spectator gets its CALLED with no new Hello.
        rig.rules.champion = nil
        rig.rules.matchName = "r1m1"
        rig.rules.status = .called
        rig.run(50)
        #expect(rig.host.watcherCount == 1)
        #expect(rig.matches(to: peerC).last?.matchID == "r1m1")
        #expect(rig.matches(to: peerC).last?.phase == .called)
        // and then its countdown and its duel.
        rig.hello(playerA, from: peerA); rig.ready(from: peerA)
        rig.hello(playerB, from: peerB); rig.ready(from: peerB)
        rig.host.startMatch()
        rig.run(3_100)
        let phases = rig.matches(to: peerC).filter { $0.matchID == "r1m1" }.map(\.phase)
        #expect(phases.contains(.countdown))
        #expect(phases.last == .live)
        #expect(rig.states(to: peerC).last?.matchID == "r1m1")
    }

    @Test func aWatchHelloFromAStrangerGetsNone() {
        let rig = Rig()
        rig.hello(stranger, from: peerE, watch: true)
        #expect(rig.welcomes(to: peerE).last?.role == RRTourneyRole.none)
        #expect(rig.welcomes(to: peerE).last?.full == false)
        #expect(rig.host.watcherCount == 0)
        // Another tournament's id is no better.
        var e = RREnvelope()
        e.tourneyHello.playerID = TourneyMatchCore.bytes(hex: playerC)!
        e.tourneyHello.tournamentID = "t0"
        e.tourneyHello.protocolVersion = 10
        e.tourneyHello.watch = true
        rig.host.receive(peer: peerC, live: false, envelope: e)
        #expect(rig.welcomes(to: peerC).last?.role == RRTourneyRole.none)
        #expect(rig.host.watcherCount == 0)
        // No running tournament here: none.
        rig.running = false
        rig.hello(playerC, from: peerC, watch: true)
        #expect(rig.welcomes(to: peerC).last?.role == RRTourneyRole.none)
        #expect(rig.host.watcherCount == 0)
    }

    @Test func capZeroTurnsWatchingOff() {
        let rig = Rig()
        rig.host.watchCap = 0
        rig.hello(playerC, from: peerC, watch: true)
        #expect(rig.welcomes(to: peerC).last?.role == RRTourneyRole.none)
        #expect(rig.welcomes(to: peerC).last?.full == true)
        #expect(rig.host.watcherCount == 0)
        rig.goLive()
        rig.run(500)
        #expect(rig.states(to: peerC).isEmpty)
        #expect(rig.matches(to: peerC).isEmpty)
    }

    /// Task 5: `feed.hits` keeps six, `fxHits` every hit, poison tick and assist of the match (to 32), newest last.
    @Test func forwardKeepsEveryEventBeyondSix() {
        let rig = Rig(status: .pending)
        rig.host.nextMatch()
        rig.run(50)
        rig.hello(playerA, from: peerA); rig.ready(from: peerA)
        rig.hello(playerB, from: peerB); rig.ready(from: peerB)
        rig.host.startMatch()
        rig.run(3_200)
        #expect(rig.host.fxHits.isEmpty)
        var events: [TourneyRoomEvent] = (0..<8).map { _ in
            .hit(casterSlot: 0, targetSlot: 1, card: 101, damage: 5, weakness: false, blocked: false, reflected: 0, knockedOut: false)
        }
        events.append(.selfCast(slot: 1, card: 201))
        events.append(.poison(slot: 0, damage: 3))
        rig.room?.events = events
        rig.run(50)
        #expect(rig.host.feed?.hits.count == 6)
        #expect(rig.host.fxHits.count == 10)
        let seqs = rig.host.fxHits.map(\.seq)
        #expect(seqs == seqs.sorted() && Set(seqs).count == 10)
        #expect(rig.host.fxHits.last?.poison == true && rig.host.fxHits[8].selfCast)
        #expect(rig.host.feed?.hits.first == rig.host.fxHits.last)
    }

    @Test func feedFollowsTheLiveRoom() {
        let rig = Rig(status: .pending)
        #expect(rig.host.feed == nil)
        rig.host.nextMatch()
        rig.run(50)
        #expect(rig.host.feed?.matchID == "r1m0")
        #expect(rig.host.feed?.phase == .called)
        rig.hello(playerA, from: peerA); rig.ready(from: peerA)
        rig.hello(playerB, from: peerB); rig.ready(from: peerB)
        rig.host.startMatch()
        #expect(rig.host.feed?.phase == .countdown)
        #expect(rig.host.feed?.msLeft == 3_000)
        rig.run(3_200)
        #expect(rig.host.feed?.phase == .live)
        #expect(rig.host.feed?.msLeft == 170_000)
        #expect(rig.host.feed?.heroes.count == 2)
        #expect(rig.host.feed?.heroes[0]?.hp == 80)
        #expect(rig.host.feed?.heroes.values.allSatisfy { $0.hand.isEmpty && $0.powerMilli == 0 } == true)
        // Hits: newest first, at most 6, increasing seq.
        rig.cast(1, from: peerA, target: 1)
        #expect(rig.host.feed?.hits.count == 1)
        #expect(rig.host.feed?.hits.first == TourneyWatchHit(seq: rig.host.feed?.hits.first?.seq ?? -1, caster: 0, target: 1, card: 101,
                                                               damage: 5, weakness: false, blocked: false, reflected: false,
                                                               knockedOut: false, poison: false, selfCast: false))
        for id in 2...8 { rig.cast(UInt64(id), from: peerA) }
        let hits = rig.host.feed?.hits ?? []
        #expect(hits.count == 6)
        #expect(zip(hits, hits.dropFirst()).allSatisfy { $0.seq > $1.seq })
        // A poison tick and a self-cast as `forward` reports them.
        rig.room?.events = [.selfCast(slot: 1, card: 201), .poison(slot: 0, damage: 3), .knockedOut(slot: 0, atMs: 0)]
        rig.run(50)
        let top = rig.host.feed?.hits.prefix(2).map { $0 } ?? []
        #expect(top.first?.poison == true)
        #expect(top.first?.target == 0)
        #expect(top.first?.caster == 1)
        #expect(top.first?.knockedOut == true)
        #expect(top.last?.selfCast == true)
        #expect(top.last?.card == 201)
        // The result is shown until NEXT MATCH (the document moved on).
        rig.room?.result = TourneyRoomResult(winnerTeam: 1, how: .knockout, hpPerMille: [0, 300], damageDealt: [70, 100], endedAtMs: 0)
        rig.run(100)
        #expect(rig.host.feed?.phase == .finished(winnerTeam: 1))
        #expect(rig.host.feed?.matchID == "r1m0")
        rig.run(1_000)
        #expect(rig.host.feed?.phase == .finished(winnerTeam: 1))
        rig.host.stop()
        #expect(rig.host.feed == nil)
    }

    @Test func feedShowsAReplayUntilStartMatch() {
        let rig = Rig()
        rig.goLive()
        rig.room?.result = TourneyRoomResult(winnerTeam: nil, how: .replay, hpPerMille: [500, 500], damageDealt: [40, 40], endedAtMs: 0)
        rig.run(100)
        #expect(rig.rules.status == .called)
        #expect(rig.host.feed?.phase == .replay)
        rig.run(1_000)
        #expect(rig.host.feed?.phase == .replay)
        rig.host.startMatch()
        #expect(rig.host.feed?.phase == .countdown)
        #expect(rig.host.feed?.hits.isEmpty == true)
    }

    /// Task 4 ruling 1: the final's `played` write ends the tournament here (no context any more), and its "{name} wins"
    /// stays on the booth until `stop()`. Both orders: the write's completion first, or the document saying the
    /// tournament is over before the completion comes back.
    @Test(arguments: [false, true]) func theFinalsResultStaysInTheFeed(documentFirst: Bool) {
        let rig = Rig()
        rig.hello(playerC, from: peerC, watch: true)
        rig.goLive()
        rig.cast(1, from: peerA)
        rig.holdWrites = true
        rig.room?.result = TourneyRoomResult(winnerTeam: 1, how: .knockout, hpPerMille: [0, 300], damageDealt: [70, 100], endedAtMs: 0)
        rig.run(50)
        #expect(rig.host.feed?.phase == .finished(winnerTeam: 1))
        if documentFirst {
            rig.rules.status = .done
            rig.running = false
            rig.run(200)
            #expect(rig.host.feed?.phase == .finished(winnerTeam: 1))
        }
        rig.land(true)
        rig.running = false
        rig.run(1_000)
        #expect(!rig.logs.contains { $0.contains("landed after the match stopped") })
        #expect(rig.host.feed?.matchID == "r1m0")
        #expect(rig.host.feed?.phase == .finished(winnerTeam: 1))
        #expect(rig.host.feed?.heroes.count == 2)
        #expect(rig.host.feed?.hits.count == 1)
        #expect(rig.host.parked)
        // NEW TOURNAMENT / CANCEL / RAID: gone.
        rig.host.stop()
        #expect(rig.host.feed == nil)
    }

    /// Task 4 ruling 2: no tournament runs here any more: the spectators go (nothing is sent to them again).
    @Test func spectatorsClearWhenTheTournamentStops() {
        let rig = Rig()
        rig.hello(playerC, from: peerC, watch: true)
        rig.hello(playerD, from: peerD, watch: true)
        #expect(rig.host.watcherCount == 2)
        rig.running = false
        rig.run(50)
        #expect(rig.host.watcherCount == 0)
        #expect(rig.logs.contains { $0.hasPrefix("tourney match: ") && $0.contains("spectator(s) dropped") })
        // Running again: they are not spectators until they say a watch Hello again.
        rig.running = true
        rig.sent = []
        rig.goLive()
        rig.run(500)
        #expect(rig.matches(to: peerC).isEmpty)
        #expect(rig.states(to: peerD).isEmpty)
    }

    /// Task 4 ruling 3: the same player watching again from another peer (a new stream) keeps its place at the cap; the
    /// old peer gets nothing more.
    @Test func aWatcherOnANewPeerKeepsItsPlaceAtTheCap() {
        let rig = Rig()
        rig.host.watchCap = 1
        rig.hello(playerC, from: peerC, watch: true)
        #expect(rig.welcomes(to: peerC).last?.role == .spectator)
        rig.hello(playerC, from: "peer-x", watch: true)
        #expect(rig.welcomes(to: "peer-x").last?.role == .spectator)
        #expect(rig.welcomes(to: "peer-x").last?.full == false)
        #expect(rig.host.watcherCount == 1)
        rig.goLive()
        let before = rig.states(to: peerC).count
        rig.run(1_000)
        #expect(rig.states(to: peerC).count == before)
        #expect(!rig.states(to: "peer-x").isEmpty)
    }
    // MARK: Phase 6: the staff actions and the no-show clock (plan Task 2; Decisions 1–5, 9; Review Focus 1–3, 5)

    private func seat(_ rig: Rig, _ player: String) -> TourneySeatState? {
        _ = rig.host.panel
        return rig.rules.lastSeats.first { $0.playerId == player }
    }
    private func finished(_ rig: Rig, to peer: String) -> [RRTourneyMatch] { rig.matches(to: peer).filter { $0.phase == .finished } }

    @Test func theNoShowClockStartsWhenTheEngineFirstSeesTheCall() {
        let rig = Rig(status: .pending)
        rig.run(5_000)                          // nothing called yet: no clock
        #expect(seat(rig, playerA) == nil)
        rig.host.nextMatch()                    // NEXT MATCH: the engine sees the call now
        rig.run(10_000)
        #expect(seat(rig, playerA)?.noShowMsLeft == 50_000)
        #expect(seat(rig, playerA)?.waitedMs == 10_000)
        #expect(seat(rig, playerA)?.ready == false)
        #expect(seat(rig, playerA)?.connected == true) // never seen: not "connection lost"
        rig.run(55_000)
        #expect(seat(rig, playerA)?.noShowMsLeft == 0)  // run out (never below 0)
        #expect(seat(rig, playerA)?.waitedMs == 65_000)
        #expect(TourneyMatchCore.defaultNoShowMs == 60_000)
    }

    @Test func readyStopsTheNoShowClock() {
        let rig = Rig()
        rig.run(50)                             // the engine sees the called match
        rig.hello(playerA, from: peerA)
        rig.ready(from: peerA)
        rig.run(20_000)
        #expect(seat(rig, playerA)?.ready == true)
        #expect(seat(rig, playerA)?.noShowMsLeft == nil)
        #expect(seat(rig, playerB)?.noShowMsLeft == 40_000)
        // A bot gets no clock.
        let bots = Rig(bBot: true)
        bots.run(20_000)
        #expect(seat(bots, playerB)?.ready == true)
        #expect(seat(bots, playerB)?.noShowMsLeft == nil)
    }

    @Test func forfeitIsOfferedAtOnce() {
        // No clock has to run out: FORFEIT is there from the call (the clock is a hint only).
        let rig = Rig()
        rig.run(50)
        rig.host.forfeit(team: 1)
        let m = rig.writes.last?.result.matches.first { $0.id == "r1m0" }
        #expect(m?.status == .done)
        #expect(m?.winner == playerA)
        #expect(m?.how == .forfeit)
        #expect(rig.logs.contains { $0.hasPrefix("tourney match: staff: FORFEIT Mara") })
    }

    @Test func forfeitOfACalledMatchWritesForfeitAndSendsFinishedAfterTheWrite() {
        let rig = Rig()
        rig.rules.fedStatus = .pending          // not the final
        rig.hello(playerA, from: peerA)
        rig.hello(playerC, from: peerC, watch: true)
        rig.run(50)
        rig.holdWrites = true
        rig.host.forfeit(team: 1)
        #expect(rig.writes.last?.result.matches.first?.how == .forfeit)
        #expect(rig.writes.last?.result.champion == nil)
        #expect(finished(rig, to: peerA).isEmpty)
        rig.land(true)
        for peer in [peerA, peerC] {
            let f = finished(rig, to: peer)
            #expect(f.count == 1)
            #expect(f.first?.outcome.winnerSlot == 0)
            #expect(f.first?.outcome.end == .forfeit)
        }
        // The booth shows "{name} wins by forfeit" until NEXT MATCH.
        rig.run(2_000)
        #expect(rig.host.feed?.phase == .finished(winnerTeam: 0))
        #expect(rig.host.feed?.forfeit == true)
        #expect(rig.host.live?.outcome?.how == .forfeit)
        rig.status(.pending)
        rig.host.nextMatch()
        #expect(rig.host.feed?.forfeit != true)
    }

    @Test func forfeitOfACalledFinalWritesTheChampion() {
        let rig = Rig()                         // r1m0 is the final
        rig.run(50)
        rig.host.forfeit(team: 0)
        #expect(rig.writes.last?.result.champion == playerB)
        #expect(rig.rules.champion == playerB)
        #expect(rig.host.saving == nil)
    }

    @Test func forfeitOfALiveMatchStopsPlayAtOnce() {
        let rig = Rig()
        rig.goLive()
        rig.holdWrites = true
        rig.host.forfeit(team: 0)
        #expect(rig.room?.forfeited == [0])
        let ticks = rig.room?.ticks ?? 0
        rig.run(1_000)
        #expect(rig.room?.ticks == ticks)       // no more ticks or bot moves
        rig.cast(5, from: peerB)
        #expect(rig.room?.casts.isEmpty == true)
        #expect(rig.castResults(to: peerB).last?.status == .tourneyCastNotLive)
        #expect(finished(rig, to: peerA).isEmpty)
        rig.land(true)
        let f = finished(rig, to: peerA).last
        #expect(f?.outcome.winnerSlot == 1)
        #expect(f?.outcome.end == .forfeit)
        #expect(f?.outcome.hpPerMille == [800, 800])
        #expect(rig.rules.winner == playerB && rig.rules.how == .forfeit)
    }

    /// Review Focus 1.
    @Test func aForfeitWinsOverAPlayerWhoJustArrived() {
        let rig = Rig()
        rig.run(50)
        rig.hello(playerA, from: peerA); rig.ready(from: peerA)
        rig.holdWrites = true
        rig.host.forfeit(team: 1)               // Mara never came
        rig.hello(playerB, from: peerB); rig.ready(from: peerB) // and arrives in the same moment
        rig.host.startMatch()
        #expect(rig.writes.count == 1)          // only the forfeit
        rig.land(true)
        #expect(rig.rules.winner == playerA && rig.rules.how == .forfeit)
        let f = finished(rig, to: peerB).last
        #expect(f?.outcome.winnerSlot == 0)
        #expect(f?.outcome.end == .forfeit)
    }

    /// Review Focus 2.
    @Test func forfeitWinsOverANaturalEndInTheSameTick() {
        let rig = Rig()
        rig.goLive()
        rig.holdWrites = true
        // The room has ended on its own (Mara won), and staff confirm "Mara forfeits" before the step sees it.
        rig.room?.result = TourneyRoomResult(winnerTeam: 1, how: .knockout, hpPerMille: [0, 300], damageDealt: [70, 100], endedAtMs: 0)
        rig.host.forfeit(team: 1)
        rig.run(1_000)
        #expect(rig.writes.count == 2)          // START MATCH's, then the forfeit only
        rig.land(true)
        rig.run(1_000)
        #expect(rig.writes.count == 2)
        #expect(rig.rules.winner == playerA && rig.rules.how == .forfeit)
        #expect(finished(rig, to: peerA).map(\.outcome.winnerSlot) == [0])
        #expect(!rig.logs.contains { $0.hasPrefix("tourney match: result r1m0") })
    }

    /// Review Focus 2.
    @Test func forfeitWhileTheAutomaticResultIsWritingOverwritesIt() {
        let rig = Rig()
        rig.goLive()
        rig.holdWrites = true
        rig.room?.result = TourneyRoomResult(winnerTeam: 1, how: .knockout, hpPerMille: [0, 300], damageDealt: [70, 100], endedAtMs: 0)
        rig.run(100)                            // the automatic result (Mara wins) is being written
        #expect(rig.writes.count == 2)
        rig.host.forfeit(team: 1)               // staff: Mara forfeits
        #expect(rig.writes.count == 2)          // waits for the write in flight, never races it
        rig.land(true)                          // the automatic result lands
        #expect(rig.rules.winner == playerB)
        rig.run(50)
        #expect(rig.writes.count == 3)
        let m = rig.writes.last?.result.matches.first { $0.id == "r1m0" }
        #expect(m?.winner == playerA && m?.how == .forfeit)
        rig.land(true)
        #expect(rig.rules.winner == playerA && rig.rules.how == .forfeit)
        #expect(rig.rules.champion == playerA)
        #expect(finished(rig, to: peerA).last?.outcome.winnerSlot == 0)
        #expect(finished(rig, to: peerA).last?.outcome.end == .forfeit)
        #expect(!rig.logs.contains("tourney match: result r1m0 Mara knockout"))
        rig.run(10_000)
        #expect(rig.writes.count == 3)          // exactly once
    }

    @Test func restartSendsCalledAndFightersReadyAgain() {
        let rig = Rig()
        rig.goLive()
        rig.run(1_000)
        rig.host.restartMatch()
        #expect(rig.writes.last?.result.matches.first?.status == .called)
        #expect(rig.rules.status == .called)
        let called = rig.matches(to: peerA).last
        #expect(called?.phase == .called)
        #expect(called?.seats.allSatisfy(\.ready) == true) // both back to ready, no tap
        #expect(rig.host.panel?.button == .startMatch)
        #expect(rig.rules.lastRestarted)        // "This match starts again from the beginning."
        rig.host.startMatch()
        #expect(!rig.rules.lastRestartedAfterPanel(rig))
        rig.run(3_100)
        #expect(rig.rooms.count == 2)           // a fresh room: full health
        #expect(rig.matches(to: peerA).last?.phase == .live)
    }

    @Test func restartAfterTheMatchEndedPlaysItAgain() {
        // Not the final: the written result becomes PLAY AGAIN (its fed match hasn't started).
        let rig = Rig()
        rig.rules.fedStatus = .pending
        rig.goLive()
        rig.room?.result = TourneyRoomResult(winnerTeam: 1, how: .knockout, hpPerMille: [0, 300], damageDealt: [70, 100], endedAtMs: 0)
        rig.run(100)
        #expect(rig.rules.status == .done)
        rig.host.restartMatch()
        let m = rig.writes.last?.result.matches.first { $0.id == "r1m0" }
        #expect(m?.status == .pending && m?.winner == nil)
        #expect(rig.rules.status == .pending)
        #expect(rig.host.panel?.button == .nextMatch)
        #expect(rig.host.panel?.statusLine == nil) // the old result line is gone
        // The final: PLAY AGAIN reopens the tournament.
        let final = Rig()
        final.goLive()
        final.room?.result = TourneyRoomResult(winnerTeam: 0, how: .knockout, hpPerMille: [300, 0], damageDealt: [100, 70], endedAtMs: 0)
        final.run(100)
        #expect(final.rules.champion == playerA)
        final.host.restartMatch()
        #expect(final.writes.last?.result.reopen == true)
        #expect(final.rules.champion == nil)
        #expect(final.rules.status == .pending)
    }

    /// Review Focus 3.
    @Test func aFailedStaffWriteIsRetriedUntilItLands() {
        #expect(TourneyMatchCore.retryDelaysMs == [1_000, 2_000, 4_000, 5_000])
        let rig = Rig()
        rig.hello(playerA, from: peerA)
        rig.run(50)
        rig.writeOK = false
        rig.host.forfeit(team: 1)
        #expect(rig.writes.count == 1)
        rig.run(950)
        #expect(rig.writes.count == 1)
        rig.run(50)
        #expect(rig.writes.count == 2)          // 1 s
        rig.run(2_000)
        #expect(rig.writes.count == 3)          // 2 s
        rig.run(4_000)
        #expect(rig.writes.count == 4)          // 4 s
        rig.run(5_000)
        #expect(rig.writes.count == 5)          // then every 5 s
        rig.run(5_000)
        #expect(rig.writes.count == 6)
        #expect(finished(rig, to: peerA).isEmpty)
        #expect(rig.writes.allSatisfy { $0.result == rig.writes[0].result }) // the same change every time
        rig.writeOK = true
        rig.run(5_000)
        #expect(rig.writes.count == 7)
        #expect(rig.rules.status == .done)
        #expect(finished(rig, to: peerA).count == 1)
        rig.run(20_000)
        #expect(rig.writes.count == 7)
        #expect(rig.host.saving == nil)
    }

    /// Review Focus 3.
    @Test func finishedIsSentOnlyAfterTheWriteLands() {
        let rig = Rig()
        rig.hello(playerA, from: peerA)
        rig.hello(playerB, from: peerB)
        rig.run(50)
        rig.holdWrites = true
        rig.host.forfeit(team: 0)
        #expect(rig.host.saving == .saving)
        rig.land(false)
        #expect(finished(rig, to: peerA).isEmpty && finished(rig, to: peerB).isEmpty)
        rig.run(1_000)                          // tried again
        #expect(rig.held.count == 1)
        rig.land(true)
        #expect(finished(rig, to: peerA).count == 1 && finished(rig, to: peerB).count == 1)
        #expect(rig.host.saving == nil)
    }

    /// Review Focus 3.
    @Test func otherButtonsAreLockedWhileSaving() {
        let rig = Rig()
        rig.rules.fedStatus = .pending
        rig.hello(playerA, from: peerA); rig.ready(from: peerA)
        rig.hello(playerB, from: peerB); rig.ready(from: peerB)
        rig.run(50)
        rig.holdWrites = true
        rig.host.forfeit(team: 1)
        #expect(rig.host.panel?.locked == true)
        #expect(rig.rules.lastSaving == .saving)
        rig.host.startMatch()
        rig.host.nextMatch()
        rig.host.restartMatch()
        rig.host.forfeit(team: 0)
        rig.host.correct(matchID: "r1m0", team: 1)
        #expect(rig.writes.count == 1)
        #expect(rig.logs.contains { $0.contains("staff: FORFEIT ignored (saving)") })
        rig.run(14_900)
        #expect(rig.host.saving == .saving)
        rig.run(200)
        #expect(rig.host.saving == .stillSaving) // "Still saving. Keep the iPad on; the result is kept."
        _ = rig.host.panel
        #expect(rig.rules.lastSaving == .stillSaving)
        rig.land(true)
        #expect(rig.host.saving == nil)
        #expect(rig.host.panel?.locked == false)
    }

    @Test func cancelWinsOverASavingAction() {
        let rig = Rig()
        rig.hello(playerA, from: peerA)
        rig.run(50)
        rig.holdWrites = true
        rig.host.forfeit(team: 1)
        rig.host.stop()                         // CANCEL TOURNAMENT
        #expect(rig.host.saving == nil)
        rig.land(true)                          // the forfeit lands after it
        #expect(finished(rig, to: peerA).isEmpty)
        rig.run(20_000)
        #expect(rig.writes.count == 1)          // never tried again
    }

    /// Review Focus 4 (the engine's side): the next match was called, not started.
    @Test func correctUncallsACalledFedMatch() {
        let rig = Rig(status: .done)
        rig.rules.winner = playerA
        rig.rules.how = .played
        rig.rules.fedStatus = .called           // r2m0, fed by r1m0, is called
        rig.hello(playerA, from: peerA)
        #expect(rig.welcomes(to: peerA).last?.matchID == "r2m0")
        rig.run(50)
        let sentBefore = rig.matches(to: peerA).count
        rig.host.correct(matchID: "r1m0", team: 1)
        let w = rig.writes.last?.result.matches
        #expect(w?.first { $0.id == "r1m0" }?.winner == playerB)
        #expect(w?.first { $0.id == "r2m0" }?.status == .pending)
        #expect(rig.rules.fedStatus == .pending)
        rig.run(50)
        // The engine parks; CALLED is withdrawn through the document only (nothing is sent).
        #expect(rig.host.feed == nil)
        #expect(rig.matches(to: peerA).count == sentBefore)
        rig.hello(playerA, from: peerA)
        #expect(rig.welcomes(to: peerA).last?.role == RRTourneyRole.none)
        #expect(rig.logs.contains { $0.hasPrefix("tourney match: staff: CHANGE RESULT r1m0") })
    }

    @Test func correctOfAStartedFedMatchIsRefused() {
        let rig = Rig(status: .done)
        rig.rules.winner = playerA
        rig.rules.fedStatus = .live
        rig.host.correct(matchID: "r1m0", team: 1)
        rig.run(1_000)
        #expect(rig.writes.isEmpty)
        #expect(rig.host.saving == nil)
        #expect(rig.logs.contains { $0.contains("staff: CHANGE RESULT r1m0 refused") })
    }

    @Test func aDroppedFighterShowsConnectionLost() {
        let rig = Rig()
        rig.hello(playerA, from: peerA); rig.ready(from: peerA)
        rig.run(50)
        #expect(seat(rig, playerA)?.connected == true)
        rig.connected.remove(peerA)
        rig.run(TourneyMatchCore.snapshotGraceMs + 100)
        #expect(seat(rig, playerA)?.connected == false)
        #expect(seat(rig, playerA)?.ready == true) // the seat is kept (Decision 8)
        #expect(seat(rig, playerB)?.connected == true) // never seen in this match: not lost
    }

    @Test func aReconnectedFighterLosesTheConnectionLostLine() {
        let rig = Rig()
        rig.hello(playerA, from: peerA); rig.ready(from: peerA)
        rig.connected.remove(peerA)
        rig.run(TourneyMatchCore.snapshotGraceMs + 100)
        #expect(seat(rig, playerA)?.connected == false)
        rig.hello(playerA, from: "peer-a2")
        #expect(seat(rig, playerA)?.connected == true)
    }

    @Test func autoForfeitPressesWhenTheClockRunsOut() {
        let rig = Rig()
        rig.host.autoForfeit = true
        rig.host.noShowMs = 10_000
        rig.hello(playerA, from: peerA); rig.ready(from: peerA)
        rig.run(50)
        rig.run(9_900)
        #expect(rig.writes.isEmpty)
        rig.run(200)
        let m = rig.writes.last?.result.matches.first
        #expect(m?.winner == playerA && m?.how == .forfeit)
        #expect(rig.logs.contains { $0.contains("RR_TOURNEY_FORFEIT: FORFEIT Mara") })
        rig.run(20_000)
        #expect(rig.writes.count == 1)          // once
    }

    @Test func restartSwitchPressesOnceIntoTheFirstLiveMatch() {
        let rig = Rig(bBot: true)
        rig.host.restartAfterMs = 5_000
        rig.goLive()
        rig.run(4_800)
        #expect(rig.writes.count == 1)
        rig.run(300)
        #expect(rig.writes.count == 2)
        #expect(rig.writes.last?.result.matches.first?.status == .called)
        #expect(rig.logs.contains { $0.contains("RR_TOURNEY_RESTART: RESTART MATCH") })
        rig.host.startMatch()
        rig.run(3_100)
        rig.run(10_000)
        #expect(rig.writes.count == 3)          // only START MATCH again: pressed once
    }

    @Test func aStaffActionCancelsAPendingAutoPress() {
        let rig = Rig(bBot: true)
        rig.rules.fedStatus = .pending
        rig.host.restartAfterMs = 5_000
        rig.goLive()
        rig.run(1_000)
        rig.host.forfeit(team: 1)               // staff first
        #expect(rig.writes.count == 2)
        rig.run(10_000)
        #expect(rig.writes.count == 2)          // the lab RESTART never comes
        #expect(rig.logs.contains { $0.contains("RR_TOURNEY_RESTART: cancelled") })
    }
    // MARK: Fix round 1 (the observer lags the write's completion; the host refuses a write)

    /// Critical 1: in the final Mara knocks Vex out and staff confirm "Vex forfeits" as that result lands. The overwrite
    /// (same winner, how forfeit) is a change of the final, so the finished tournament takes it.
    @Test func aForfeitOverTheFinalsOwnResultLands() {
        let rig = Rig()                         // r1m0 is the final
        rig.refuseLikeTheHost()
        rig.goLive()
        rig.holdWrites = true
        rig.room?.result = TourneyRoomResult(winnerTeam: 1, how: .knockout, hpPerMille: [0, 300], damageDealt: [70, 100], endedAtMs: 0)
        rig.run(100)
        rig.host.forfeit(team: 0)
        rig.land(true)                          // the automatic result lands: the tournament is done
        rig.run(50)
        #expect(rig.writes.count == 3)
        rig.land(true)
        #expect(rig.rules.how == .forfeit && rig.rules.winner == playerB)
        #expect(rig.host.saving == nil)
        #expect(rig.writes.last?.result.champion == playerB)
    }

    /// Important 2a: RESTART just after the final ended on its own, while the observer still shows it live. The engine
    /// waits for the document, then writes PLAY AGAIN (reopen), never a stale `called`.
    @Test func aRestartJustAfterTheFinalEndedWaitsForTheDocument() {
        let rig = Rig()
        rig.refuseLikeTheHost()
        rig.goLive()
        rig.lagObserver = true
        rig.room?.result = TourneyRoomResult(winnerTeam: 0, how: .knockout, hpPerMille: [300, 0], damageDealt: [100, 70], endedAtMs: 0)
        rig.run(100)                            // the result's write completes; the observer has not shown it yet
        #expect(rig.storeDone && rig.rules.status == .live)
        rig.host.restartMatch()
        rig.run(1_000)
        #expect(rig.writes.count == 2)          // nothing computed from the stale bracket
        rig.deliver()
        rig.run(50)
        #expect(rig.writes.count == 3)
        #expect(rig.writes.last?.result.reopen == true)
        #expect(rig.host.saving != nil)         // final fix wave, C1: saving until the document shows it
        rig.deliver()
        rig.run(50)
        #expect(rig.host.saving == nil)
        #expect(rig.rules.champion == nil && rig.rules.status == .pending)
    }

    /// Task 6 ruling b (supersedes fix round 1's 10 s give-up for these): the echo of the staff job's own match is waited
    /// for with no limit, however late the observer is, so a stale `called` is never computed; CANCEL is the way out.
    @Test func aStaffActionWaitsForItsOwnMatchsEchoWithNoLimit() {
        let rig = Rig()
        rig.refuseLikeTheHost()
        rig.goLive()
        rig.lagObserver = true
        rig.room?.result = TourneyRoomResult(winnerTeam: 0, how: .knockout, hpPerMille: [300, 0], damageDealt: [100, 70], endedAtMs: 0)
        rig.run(100)
        rig.host.restartMatch()
        rig.run(TourneyMatchCore.staffConfirmMs * 3)
        #expect(rig.writes.count == 2)          // nothing computed from the stale bracket, even after 30 s
        #expect(rig.host.saving == .stillSaving)
        #expect(!rig.logs.contains { $0.contains("going on") })
        rig.deliver()
        rig.run(50)
        #expect(rig.writes.count == 3)
        #expect(rig.writes.last?.result.reopen == true)
        #expect(rig.host.saving != nil)         // final fix wave, C1: saving until the document shows it
        rig.deliver()
        rig.run(50)
        #expect(rig.host.saving == nil)
    }

    /// Task 6 ruling b, the fed match: CHANGE RESULT right after START MATCH of its fed match waits for START's echo with
    /// no limit, then the rule refuses it (the fed match started); nothing is un-called.
    @Test func aCorrectionWaitsForItsFedMatchsEchoWithNoLimit() {
        let rig = Rig(status: .done)
        rig.rules.winner = playerA
        rig.rules.how = .played
        rig.rules.fedStatus = .called
        rig.hello(playerA, from: peerA); rig.ready(from: peerA, matchID: "r2m0")
        rig.hello(playerB, from: peerB); rig.ready(from: peerB, matchID: "r2m0")
        rig.lagObserver = true
        rig.host.startMatch()                   // START of r2m0 lands; the document still shows it called
        rig.host.correct(matchID: "r1m0", team: 1)
        rig.run(TourneyMatchCore.staffConfirmMs * 3)
        #expect(rig.writes.count == 1)
        #expect(!rig.logs.contains { $0.contains("going on") })
        rig.deliver()
        rig.run(50)
        #expect(rig.writes.count == 1)
        #expect(rig.logs.contains { $0.contains("staff: CHANGE RESULT r1m0 refused (the rule refused it") })
        #expect(rig.rules.fedStatus == .live)
    }

    /// Each try is computed again from the document: a try the host refused is not sent again as it was when the
    /// document has moved on (here the fed match started meanwhile, so the rule now refuses the correction).
    @Test func aRefusedStaffWriteIsComputedAgain() {
        let rig = Rig(status: .done)
        rig.rules.winner = playerA
        rig.rules.how = .played
        rig.rules.fedStatus = .called
        var refuseOnce = true
        rig.refuse = { _ in defer { refuseOnce = false }; return refuseOnce }
        rig.host.correct(matchID: "r1m0", team: 1)
        #expect(rig.writes.count == 1)          // refused
        rig.rules.fedStatus = .live             // the document moved on before the retry
        rig.run(TourneyMatchCore.retryDelaysMs[0] + 100)
        #expect(rig.writes.count == 1)          // computed again: the rule refuses now, nothing is re-sent
        #expect(rig.logs.contains { $0.contains("staff: CHANGE RESULT r1m0 refused (the rule refused it") })
        #expect(rig.host.saving == nil)
    }

    /// Task 6 ruling c: the engine's own guard. The document shows the fed match `called` although START landed here and
    /// the countdown runs (a document behind the engine): the shared rule would un-call it, so the engine refuses.
    @Test func aCorrectionNeverTouchesTheMatchThisEngineStarted() {
        let rig = Rig(status: .done)
        rig.rules.winner = playerA
        rig.rules.how = .played
        rig.rules.fedStatus = .called
        rig.hello(playerA, from: peerA); rig.ready(from: peerA, matchID: "r2m0")
        rig.hello(playerB, from: peerB); rig.ready(from: peerB, matchID: "r2m0")
        rig.host.startMatch()                   // START of r2m0 lands and is read back: the countdown runs
        #expect(rig.rules.fedStatus == .live)
        rig.host.correct(matchID: "r1m0", team: 1)    // the rule refuses (the fed match is live); START's echo is seen
        #expect(rig.writes.count == 1)
        rig.rules.fedStatus = .called           // the document now shows r2m0 called again, behind the engine
        rig.host.correct(matchID: "r1m0", team: 1)
        #expect(rig.writes.count == 1)          // not the rule: the engine's guard refused it
        #expect(rig.logs.contains { $0.contains("staff: CHANGE RESULT r1m0 refused (its fed match r2m0 has started here)") })
        #expect(rig.host.saving == nil)
        rig.run(3_100)
        #expect(rig.rooms.count == 1)           // the match went on
    }

    /// Task 6 ruling a: CANCEL forgets a write that never answered, so it can't hold a later staff action, and its late
    /// answer changes nothing (no count below zero, no echo to wait for).
    @Test func cancelForgetsAWriteThatNeverAnswered() {
        let rig = Rig()
        rig.hello(playerA, from: peerA); rig.ready(from: peerA)
        rig.hello(playerB, from: peerB); rig.ready(from: peerB)
        rig.holdWrites = true
        rig.host.startMatch()                   // START's write never answers
        #expect(rig.held.count == 1)
        rig.host.stop()                         // CANCEL pressed
        rig.host.forgetWrites()                 // CANCEL landed (or NEW TOURNAMENT, RAID): the tournament is gone here
        rig.holdWrites = false
        rig.run(50)                             // the next tournament's match is called (the same fake)
        rig.host.forfeit(team: 1)
        #expect(rig.writes.count == 2)          // not held up by the write from before CANCEL
        #expect(rig.host.saving == nil)
        rig.land(false)                         // the old write answers at last
        rig.host.correct(matchID: "r1m0", team: 1)
        #expect(rig.writes.count == 3)
        #expect(rig.host.saving == nil)
        #expect(rig.logs.contains { $0.contains("landed after CANCEL") || $0.contains("landed after the match stopped") })
    }

    /// Task 6 fix round 1 (IMPORTANT): CANCEL pressed but its write failed, so the tournament still runs. A staff write
    /// that was out before CANCEL is still waited for, so it can't land over a FORFEIT pressed after the failed CANCEL;
    /// the FORFEIT is computed once it has answered, and the staff decision is the recorded one.
    @Test func aFailedCancelStillWaitsForTheWritesOut() {
        let rig = Rig(bBot: true)
        rig.goLive()
        rig.holdWrites = true
        rig.host.restartMatch()                 // RESTART's write is held (RR_TOURNEY_SLOW_WRITES, or a slow store)
        #expect(rig.held.count == 1)
        rig.host.stop()                         // CANCEL pressed; its write fails: nothing is forgotten
        rig.holdWrites = false
        rig.run(50)
        rig.host.forfeit(team: 1)               // staff FORFEIT on the same match
        rig.run(2_000)
        #expect(rig.writes.count == 2)          // waits for the RESTART still out
        rig.land(true)                          // the old RESTART lands now
        rig.run(100)
        #expect(rig.writes.count == 3)
        #expect(rig.writes.last?.result.matches.first?.how == .forfeit)
        #expect(rig.rules.status == .done && rig.rules.how == .forfeit && rig.rules.winner == playerA)
        #expect(rig.host.saving == nil)
    }

    /// Task 6 ruling f: FORFEIT and RESTART confirmed from a question asked about another match (or other players) are
    /// refused with a log line; the question's target matches → it goes through.
    @Test func aStaleConfirmationIsRefused() {
        let rig = Rig(bBot: true)
        rig.hello(playerA, from: peerA)
        rig.run(50)
        let asked = rig.host.staffTarget
        #expect(asked == TourneyStaffTarget(matchID: "r1m0", players: [playerA, playerB]))
        // The match changed while the question was open: r1m0 is gone, r1m1 is called.
        rig.rules.matchName = "r1m1"
        rig.run(50)
        #expect(rig.host.staffTarget?.matchID == "r1m1")
        rig.host.forfeit(team: 1, expected: asked)
        rig.host.restartMatch(expected: asked)
        #expect(rig.writes.isEmpty)
        #expect(rig.host.saving == nil)
        #expect(rig.logs.contains { $0.contains("staff: FORFEIT ignored (asked about r1m0") })
        #expect(rig.logs.contains { $0.contains("staff: RESTART MATCH ignored (asked about r1m0") })
        // Same match, other players (a fed match called again with a corrected side).
        rig.host.forfeit(team: 1, expected: TourneyStaffTarget(matchID: "r1m1", players: [playerC, playerB]))
        #expect(rig.writes.isEmpty)
        // The question's own target: FORFEIT goes through.
        rig.host.forfeit(team: 1, expected: rig.host.staffTarget)
        #expect(rig.writes.count == 1)
        #expect(rig.writes.last?.result.matches.first?.how == .forfeit)
    }

    // MARK: Task 6 (the leftovers wave)

    /// Decision 10: lab auto-play waits until the last result has been on the phones for `resultMs` before START MATCH
    /// (a spectator's winner line is not cut short); NEXT MATCH is not held.
    @Test func autoPlayWaitsForTheResultBeforeStart() {
        let rig = Rig(bBot: true)
        rig.host.autoPlay = true
        rig.goLive()
        rig.room?.result = TourneyRoomResult(winnerTeam: 0, how: .knockout, hpPerMille: [300, 0], damageDealt: [100, 70], endedAtMs: 0)
        rig.run(50)
        let finishedAt = rig.nowMs
        #expect(finished(rig, to: peerA).count == 1)
        // The next match (another id): NEXT MATCH at once, its person ready at once.
        rig.rules.champion = nil
        rig.rules.matchName = "r1m1"
        rig.status(.pending)
        rig.run(600)
        #expect(rig.rules.status == .called)
        rig.hello(playerA, from: peerA); rig.ready(from: peerA, matchID: "r1m1")
        rig.run(finishedAt + TourneyMatchClientCore.resultMs - 300 - rig.nowMs)
        #expect(rig.rules.status == .called)     // START MATCH waits out the winner's 4 s
        #expect(rig.logs.filter { $0.contains("RR_TOURNEY_PLAY: START MATCH waits") }.count == 1)
        rig.run(800)
        #expect(rig.rules.status == .live)
    }

    /// Phase-5 leftover: the Bluetooth-only line is logged whenever the cap in force is 0 because of Bluetooth, also
    /// when the launch cap itself is 0 and was not given (it used to compare the two caps, which were equal then).
    @Test func bluetoothOnlyLogsWhenTheDefaultCapIsZero() {
        let rig = Rig()
        rig.host.watchCap = 0
        rig.host.bluetoothOnly = { true }
        rig.hello(playerC, from: peerC, watch: true)
        #expect(rig.welcomes(to: peerC).last?.full == true)
        #expect(rig.logs.filter { $0.contains("Bluetooth only") && $0.contains("cap is 0") }.count == 1)
        // Given at launch: the switch holds, no Bluetooth line.
        let given = Rig()
        given.host.watchCap = 0
        given.host.watchCapGiven = true
        given.host.bluetoothOnly = { true }
        given.hello(playerC, from: peerC, watch: true)
        #expect(given.welcomes(to: peerC).last?.full == true)
        #expect(!given.logs.contains { $0.contains("Bluetooth only") })
    }

    /// Important 2b: a write still out is always waited for, however long, so it can never land over the staff write.
    @Test func aStaffActionNeverComputesWhileAWriteIsOut() {
        let rig = Rig()
        rig.goLive()
        rig.holdWrites = true
        rig.room?.result = TourneyRoomResult(winnerTeam: 1, how: .knockout, hpPerMille: [0, 300], damageDealt: [70, 100], endedAtMs: 0)
        rig.run(100)
        rig.host.forfeit(team: 1)
        rig.run(30_000)
        #expect(rig.writes.count == 2)
        rig.land(true)
        rig.run(50)
        #expect(rig.writes.count == 3)
        #expect(rig.writes.last?.result.matches.first?.how == .forfeit)
    }

    /// Important 2c: CHANGE RESULT right after START MATCH on its fed match. START lands first (the observer lags), the
    /// countdown runs; the correction is refused and the started match is never un-called.
    @Test func aCorrectionNeverUncallsAMatchThatStarted() {
        let rig = Rig(status: .done)
        rig.rules.winner = playerA
        rig.rules.how = .played
        rig.rules.fedStatus = .called           // r2m0 (Vex against Mara here) is called
        rig.hello(playerA, from: peerA); rig.ready(from: peerA, matchID: "r2m0")
        rig.hello(playerB, from: peerB); rig.ready(from: peerB, matchID: "r2m0")
        rig.holdWrites = true
        rig.lagObserver = true
        rig.host.startMatch()                   // START MATCH for r2m0 is out
        #expect(rig.writes.last?.result.matches.first?.id == "r2m0")
        rig.host.correct(matchID: "r1m0", team: 1)
        #expect(rig.writes.count == 1)
        rig.land(true)                          // START lands; the document still shows r2m0 called
        rig.run(1_000)
        #expect(rig.writes.count == 1)          // no correction from the stale bracket
        rig.deliver()
        rig.run(3_000)
        #expect(rig.writes.count == 1)
        #expect(rig.logs.contains { $0.contains("staff: CHANGE RESULT r1m0 refused") })
        #expect(rig.rules.fedStatus == .live)
        #expect(rig.rooms.count == 1)           // the match went on
    }

    /// Minor: one try at a time; a slow answer is waited for, so an older try can never land after a newer one.
    @Test func oneStaffTryIsOutAtATime() {
        let rig = Rig()
        rig.run(50)
        rig.holdWrites = true
        rig.host.forfeit(team: 1)
        rig.run(30_000)
        #expect(rig.held.count == 1)
        #expect(rig.writes.count == 1)
        rig.land(true)
        #expect(rig.host.saving == nil)
    }

    // MARK: Phase 7 Task 4: 2v2 (side A = Vex & Gorin in slots 0–1, side B = Mara & Ash in slots 2–3)

    @Test func a2v2MatchSeatsFourAndSendsTeams() {
        let rig = Rig(twoVTwo: true)
        rig.hello(playerC, from: peerC)
        rig.hello(playerD, from: peerD)
        #expect(rig.welcomes(to: peerC).last.map { [$0.slot, $0.team] } == [1, 0])
        #expect(rig.welcomes(to: peerD).last.map { [$0.slot, $0.team] } == [3, 1])
        #expect(rig.welcomes(to: peerD).last?.role == .fighter)
        let m = rig.matches(to: peerD).last
        #expect(m?.seats.map(\.slot) == [0, 1, 2, 3])
        #expect(m?.seats.map(\.team) == [0, 0, 1, 1])
        rig.goLive2v2()
        #expect(rig.room?.begun?.classIds == ["warrior", "cleric", "mage", "rogue"])
        rig.room?.guarded = [2]
        rig.run(200)
        for peer in [peerA, peerB, peerC, peerD] {
            let st = rig.states(to: peer).last
            #expect(st?.heroes.count == 4)
            #expect(st?.heroes.map(\.guarded) == [false, false, true, false])
        }
        #expect(rig.host.feed?.heroes.count == 4)
        #expect(rig.host.staffTarget?.players == [playerA, playerC, playerB, playerD])
    }

    @Test func castHonoursTargetSlot() {
        let rig = Rig(twoVTwo: true)
        rig.goLive2v2()
        rig.cast(1, from: peerA, target: 3)
        rig.cast(2, from: peerC, target: 2)
        rig.cast(3, from: peerD, target: 0)
        #expect(rig.room?.casts.map { [$0.slot, $0.target] } == [[0, 3], [1, 2], [3, 0]])
        #expect(rig.castResults(to: peerA).map(\.status) == [.tourneyCastOk])
        #expect(rig.hits(to: peerB).map { [$0.casterSlot, $0.targetSlot] } == [[0, 3], [1, 2], [3, 0]])
        // A plain hit leaves aimed_slot unset; a guarded one names the aimed hero.
        #expect(rig.hits(to: peerB).allSatisfy { !$0.hasAimedSlot })
        rig.room?.events.append(.hit(casterSlot: 0, targetSlot: 3, aimedSlot: 2, card: 101, damage: 4, weakness: false, blocked: false,
                                     reflected: 0, knockedOut: false))
        rig.room?.events.append(.hit(casterSlot: 0, targetSlot: 2, aimedSlot: 2, card: 101, damage: 4, weakness: false, blocked: false,
                                     reflected: 0, knockedOut: false))
        rig.run(50)
        let last = rig.hits(to: peerB).suffix(2)
        #expect(last.map(\.hasAimedSlot) == [true, false])
        #expect(last.first?.aimedSlot == 2 && last.first?.targetSlot == 3)
    }

    /// Review Focus 1: an attack at my own partner, or at a knocked-out opponent, is NO_TARGET and nothing happens.
    @Test func castAtTheWrongTeamGetsNoTarget() {
        let rig = Rig(twoVTwo: true)
        rig.goLive2v2()
        rig.cast(1, from: peerA, target: 1)          // my partner
        rig.cast(2, from: peerB, target: 3)          // Mara at Ash
        rig.room?.down = [2]
        rig.cast(3, from: peerA, target: 2)          // Mara is down
        rig.cast(4, from: peerC, card: 316, target: 0)  // a partner card is fine
        #expect(rig.castResults(to: peerA).map(\.status) == [.tourneyCastNoTarget, .tourneyCastNoTarget])
        #expect(rig.castResults(to: peerB).map(\.status) == [.tourneyCastNoTarget])
        #expect(rig.castResults(to: peerC).map(\.status) == [.tourneyCastOk])
        #expect(rig.room?.casts.map(\.slot) == [1])
        #expect(rig.hits(to: peerA).isEmpty)
    }

    @Test func assistIsSentToFightersAndSpectators() {
        let rig = Rig(twoVTwo: true)
        rig.hello(playerW, from: peerW, watch: true)
        #expect(rig.welcomes(to: peerW).last?.role == .spectator)
        rig.goLive2v2()
        rig.cast(1, from: peerA, card: 316, target: 1)
        for peer in [peerA, peerB, peerC, peerD, peerW] {
            let a = rig.assists(to: peer)
            #expect(a.count == 1)
            #expect(a.first.map { [$0.casterSlot, $0.targetSlot, $0.cardID, $0.healed] } == [0, 1, 316, 30])
        }
        #expect(rig.hits(to: peerW).isEmpty)
        let line = rig.host.feed?.hits.first
        #expect(line?.assist == TourneyWatchAssist(caster: 0, target: 1, card: 316, healed: 30, power: 0, revived: false,
                                                   shielded: false, guarded: false))
        #expect(line?.caster == 0 && line?.target == 1)
    }

    @Test func outcomeCarriesTheWinningTeam() {
        let rig = Rig(twoVTwo: true)
        rig.hello(playerW, from: peerW, watch: true)
        rig.goLive2v2()
        rig.room?.teamShares = [583, 1000]
        rig.run(200)
        #expect(rig.host.live?.teamPerMille == [583, 1000])      // ruling 1: the room's share on the live line
        rig.room?.result = TourneyRoomResult(winnerTeam: 1, how: .knockout, hpPerMille: [0, 0, 412, 1000],
                                             damageDealt: [100, 70, 300, 50], endedAtMs: 0)
        rig.run(100)
        for peer in [peerA, peerC, peerB, peerD, peerW] {
            let o = finished(rig, to: peer).last?.outcome
            #expect(o?.winnerTeam == 1)
            #expect(o?.winnerSlot == 0)                       // 2v2 leaves winner_slot at its default
            #expect(o?.hpPerMille == [0, 0, 412, 1000])
        }
        #expect(rig.rules.winner == playerB)                  // side B's team id
        #expect(rig.host.feed?.phase == .finished(winnerTeam: 1))
        #expect(rig.logs.contains { $0.contains("result r1m0 Mara & Ash") })
    }

    @Test func aReplayIn2v2SendsNoWinningTeam() {
        let rig = Rig(twoVTwo: true)
        rig.goLive2v2()
        rig.room?.result = TourneyRoomResult(winnerTeam: nil, how: .replay, hpPerMille: [500, 500, 500, 500],
                                             damageDealt: [0, 0, 0, 0], endedAtMs: 0)
        rig.run(100)
        let r = rig.matches(to: peerD).last { $0.phase == .replay }
        #expect(r?.outcome.winnerTeam == -1)
        #expect(rig.rules.status == .called)
    }

    /// Review Focus 3: staff FORFEIT the whole team, never one player.
    @Test func forfeitTeamIn2v2() {
        let rig = Rig(twoVTwo: true)
        rig.goLive2v2()
        rig.holdWrites = true
        rig.host.forfeit(team: 2)                          // a slot is not a team
        #expect(rig.writes.count == 1)                     // only START MATCH's
        #expect(rig.room?.forfeited.isEmpty == true)
        rig.room?.teamShares = [700, 400]
        rig.host.forfeit(team: 1)
        #expect(rig.room?.forfeited == [1])
        #expect(rig.logs.contains { $0.hasPrefix("tourney match: staff: FORFEIT Mara & Ash") })
        rig.land(true)
        #expect(rig.rules.winner == playerA && rig.rules.how == .forfeit)
        for peer in [peerA, peerD] {
            let o = finished(rig, to: peer).last?.outcome
            #expect(o?.winnerTeam == 0 && o?.end == .forfeit)
            #expect(o?.hpPerMille.count == 4)
        }
        #expect(rig.logs.contains { $0.contains("landed: Vex & Gorin win by forfeit") })
        #expect(rig.host.live?.teamPerMille == [700, 400])  // fix round 1: the team shares at the press, as a natural end
        // A called 2v2 match forfeited before play: four full bars.
        let called = Rig(twoVTwo: true)
        called.run(50)
        called.host.forfeit(team: 0)
        #expect(called.rules.winner == playerB)
        #expect(called.host.live?.outcome?.hpPerMille == [1000, 1000, 1000, 1000])
        #expect(called.host.live?.outcome?.winnerTeam == 1)
    }

    /// Review Focus 3: a fighter drops: its partner plays on, nobody forfeits by themselves.
    @Test func aDroppedFighterIn2v2KeepsItsPartnerPlaying() {
        let rig = Rig(twoVTwo: true)
        rig.goLive2v2()
        rig.connected.remove(peerC)
        rig.run(TourneyMatchCore.snapshotGraceMs + 100)
        #expect(seat(rig, playerC)?.connected == false)
        #expect(seat(rig, playerA)?.connected == true)
        rig.cast(1, from: peerA, target: 2)
        #expect(rig.castResults(to: peerA).map(\.status) == [.tourneyCastOk])
        #expect(rig.room?.forfeited.isEmpty == true)
        #expect(rig.room?.result == nil)
        #expect(rig.writes.count == 1)                     // only START MATCH's
        let sent = rig.states(to: peerA).count
        rig.run(500)
        #expect(rig.states(to: peerA).count > sent)
    }

    @Test func autoPlayPlaysA2v2TournamentToTheChampion() {
        let rig = Rig(status: .pending, bBot: true, twoVTwo: true)
        rig.host.autoPlay = true
        rig.run(600)
        #expect(rig.rules.status == .called)
        rig.hello(playerA, from: peerA); rig.ready(from: peerA)
        rig.hello(playerC, from: peerC); rig.ready(from: peerC)
        rig.run(600)
        #expect(rig.rules.status == .live)
        rig.run(3_100)
        #expect(rig.room?.begun?.botSlots == [2, 3])
        rig.room?.result = TourneyRoomResult(winnerTeam: 1, how: .knockout, hpPerMille: [0, 0, 200, 900],
                                             damageDealt: [10, 10, 10, 10], endedAtMs: 0)
        rig.run(600)
        #expect(rig.rules.status == .done)
        #expect(rig.rules.champion == playerB)
        #expect(rig.writes.map { $0.result.matches.first?.status } == [.called, .live, .done])
    }

    @Test func staffSwitchesWorkIn2v2() {
        // RR_TOURNEY_FORFEIT=auto: Ash never comes, so his whole team forfeits.
        let f = Rig(twoVTwo: true)
        f.host.autoForfeit = true
        f.host.noShowMs = 10_000
        for (p, peer) in [(playerA, peerA), (playerC, peerC), (playerB, peerB)] { f.hello(p, from: peer); f.ready(from: peer) }
        f.run(10_200)
        #expect(f.rules.winner == playerA && f.rules.how == .forfeit)
        #expect(f.logs.contains { $0.contains("RR_TOURNEY_FORFEIT: FORFEIT Mara & Ash") })
        f.run(20_000)
        #expect(f.writes.count == 1)                       // once
        // RR_TOURNEY_RESTART: pressed once in the first live 2v2 match.
        let r = Rig(bBot: true, twoVTwo: true)
        r.host.restartAfterMs = 5_000
        r.goLive2v2()
        r.run(5_100)
        #expect(r.writes.last?.result.matches.first?.status == .called)
        #expect(r.logs.contains { $0.contains("RR_TOURNEY_RESTART: RESTART MATCH") })
        // RR_TOURNEY_CORRECT=r1m0:b on a played 2v2 match: side B wins instead.
        let c = Rig(twoVTwo: true)
        c.goLive2v2()
        c.room?.result = TourneyRoomResult(winnerTeam: 0, how: .knockout, hpPerMille: [100, 0, 0, 0], damageDealt: [1, 1, 1, 1], endedAtMs: 0)
        c.run(100)
        #expect(c.rules.winner == playerA)
        c.host.correct(matchID: "r1m0", team: TourneySwitch.correct("r1m0:b")?.team)
        c.run(100)
        #expect(c.rules.winner == playerB)
        #expect(c.logs.contains { $0.contains("CHANGE RESULT r1m0: Mara & Ash win") })
    }

    /// Review Focus 5: 1v1 sends what it sent before; the 2v2 fields stay at their defaults.
    @Test func oneVOneOutcomeStillFillsWinnerSlot() {
        let rig = Rig()
        rig.hello(playerB, from: peerB)
        #expect(rig.welcomes(to: peerB).last.map { [$0.slot, $0.team] } == [1, 0])
        #expect(rig.matches(to: peerB).last?.seats.map(\.team) == [0, 0])
        rig.goLive()
        rig.cast(1, from: peerA)
        #expect(rig.hits(to: peerB).last.map { $0.hasAimedSlot } == false)
        rig.room?.result = TourneyRoomResult(winnerTeam: 1, how: .knockout, hpPerMille: [0, 412], damageDealt: [10, 20], endedAtMs: 0)
        rig.run(100)
        let o = finished(rig, to: peerA).last?.outcome
        #expect(o?.winnerSlot == 1)
        #expect(o?.winnerTeam == 0)
        #expect(rig.states(to: peerA).last?.heroes.allSatisfy { !$0.guarded } == true)
        #expect(rig.assists(to: peerA).isEmpty)
        #expect(rig.rules.winner == playerB)
    }

}

/// Task 6: the host screens' small pure rules (questions that close themselves; the spectator's winner announcement).
struct TourneyTask6ScreenRuleTests {
    private let target = TourneyStaffTarget(matchID: "r1m0", players: [playerA, playerB])
    private func offer(_ slot: Int, _ label: String, highlighted: Bool = false) -> TourneyForfeitOffer {
        TourneyForfeitOffer(team: slot, label: label, title: "\(label)?", message: "m", highlighted: highlighted)
    }
    private func panel(_ offers: [TourneyForfeitOffer], restart: Bool = false) -> TourneyHostMatchPanel {
        TourneyHostMatchPanel(title: "NOW", seatLines: [], button: nil, statusLine: nil, forfeit: offers, restart: restart)
    }

    /// Ruling f: a FORFEIT question stays while its offer is there for the same match and seats (its highlight may
    /// light up meanwhile); it closes once the offer, the match or the seats changed, or the panel went.
    @Test func aForfeitQuestionClosesWhenItsOfferGoes() {
        let q = TourneyForfeitQuestion(offer: offer(1, "FORFEIT Mara"), target: target)
        #expect(q.stillOffered(in: panel([offer(0, "FORFEIT Vex"), offer(1, "FORFEIT Mara", highlighted: true)]), target: target))
        #expect(!q.stillOffered(in: panel([offer(0, "FORFEIT Vex")]), target: target))
        #expect(!q.stillOffered(in: panel([offer(1, "FORFEIT Juno")]), target: target))
        #expect(!q.stillOffered(in: panel([offer(1, "FORFEIT Mara")]), target: TourneyStaffTarget(matchID: "r1m1", players: [playerA, playerB])))
        #expect(!q.stillOffered(in: nil, target: target))
        let r = TourneyRestartQuestion(target: target)
        #expect(r.stillOffered(in: panel([], restart: true), target: target))
        #expect(!r.stillOffered(in: panel([], restart: false), target: target))
        #expect(!r.stillOffered(in: panel([], restart: true), target: nil))
    }

    /// Task 6 fix round 1 (MEDIUM): NEW TOURNAMENT on a finished tournament is greyed while a change of the final saves
    /// or a PLAY AGAIN landed but isn't read back; once the save is "Still saving" it is the way out (it stops the engine
    /// and drops the job, as CANCEL does on a running one; a finished tournament has no CANCEL).
    @Test func newTournamentFreesAStuckChangeOfTheFinal() {
        typealias D = TourneyDoneRules
        #expect(D.canStartNew(done: true, saving: nil, reopenedHere: false))
        #expect(!D.canStartNew(done: true, saving: .saving, reopenedHere: false))
        #expect(D.canStartNew(done: true, saving: .stillSaving, reopenedHere: false))
        #expect(!D.canStartNew(done: true, saving: nil, reopenedHere: true))
        #expect(!D.canStartNew(done: false, saving: nil, reopenedHere: false))
        #expect(!D.canStartNew(done: false, saving: .stillSaving, reopenedHere: false))
    }

    /// Phase-5 leftover: the spectator's winner is announced once per result. The key is the match and its result, so a
    /// class name turning into the hero name changes nothing; a forfeit after a natural end, or a replayed match's new
    /// result (the key goes nil in between), is a new announcement.
    @Test func theWinnerKeyIsTheMatchAndItsResult() {
        func feed(_ phase: TourneyWatchPhase, id: String = "r1m0", forfeit: Bool = false) -> TourneyWatchFeed {
            TourneyWatchFeed(matchID: id, phase: phase, msLeft: 0, heroes: [:], hits: [], forfeit: forfeit)
        }
        #expect(feed(.finished(winnerTeam: 1)).winnerKey == feed(.finished(winnerTeam: 1)).winnerKey)
        #expect(feed(.finished(winnerTeam: 1)).winnerKey != nil)
        #expect(feed(.finished(winnerTeam: 1)).winnerKey != feed(.finished(winnerTeam: 0)).winnerKey)
        #expect(feed(.finished(winnerTeam: 1)).winnerKey != feed(.finished(winnerTeam: 1), forfeit: true).winnerKey)
        #expect(feed(.finished(winnerTeam: 1)).winnerKey != feed(.finished(winnerTeam: 1), id: "r1m1").winnerKey)
        for other in [TourneyWatchPhase.waiting, .called, .countdown, .live, .replay] { #expect(feed(other).winnerKey == nil) }
    }

    // MARK: - Final fix wave (phase 6 final review)

    /// r1m0 done (Vex won, played), its fed match r2m0 pending, and the other feeder r1m1 live between the same seats.
    private func siblingRig() -> Rig {
        let rig = Rig(status: .done)
        rig.rules.winner = playerA
        rig.rules.how = .played
        rig.rules.fedStatus = .pending
        rig.rules.siblingStatus = .called
        rig.hello(playerA, from: peerA); rig.ready(from: peerA, matchID: "r1m1")
        rig.hello(playerB, from: peerB); rig.ready(from: peerB, matchID: "r1m1")
        rig.host.startMatch()
        rig.run(3_100)
        return rig
    }

    /// C1 (scenario a): r1m1 ends on its own while a CHANGE RESULT of r1m0 has landed but the document doesn't show it
    /// yet. The automatic result is not computed from that stale bracket (it would put the old winner back into r2m0's
    /// side A); it is written once the document shows the change, and keeps the corrected winner.
    @Test func aNaturalEndHeldBehindAChangeWaitsForTheDocument() {
        let rig = siblingRig()
        #expect(rig.rules.siblingStatus == .live)
        #expect(rig.writes.count == 1)
        rig.lagObserver = true
        rig.host.correct(matchID: "r1m0", team: 1)      // Mara won r1m0 after all
        #expect(rig.writes.count == 2)
        #expect(rig.writes.last?.result.matches.first { $0.id == "r2m0" }?.teamA == playerB)
        rig.room?.result = TourneyRoomResult(winnerTeam: 0, how: .knockout, hpPerMille: [400, 0], damageDealt: [100, 60], endedAtMs: 0)
        rig.run(2_000)
        #expect(rig.writes.count == 2)                        // nothing computed from the stale bracket
        #expect(rig.host.saving != nil)
        rig.deliver()
        rig.run(100)
        #expect(rig.writes.count == 3)
        let fed = rig.writes.last?.result.matches.first { $0.id == "r2m0" }
        #expect(fed?.teamA == playerB)                        // the corrected winner keeps r2m0's side A
        #expect(fed?.teamB == playerA)
        #expect(rig.host.saving == nil)
    }

    /// C1 (scenario b): after a FORFEIT of a called match has landed, START MATCH within the observer's lag writes no
    /// `live` over it; the panel stays locked until the document shows the forfeit.
    @Test func aForfeitOfACalledMatchHoldsStartUntilTheDocumentShowsIt() {
        let rig = Rig()
        rig.rules.fedStatus = .pending
        rig.hello(playerA, from: peerA); rig.ready(from: peerA)
        rig.hello(playerB, from: peerB); rig.ready(from: peerB)
        rig.lagObserver = true
        rig.host.forfeit(team: 1)
        #expect(rig.writes.count == 1)
        rig.host.startMatch()
        rig.run(500)
        rig.host.startMatch()
        #expect(rig.writes.count == 1)
        #expect(!rig.writes.contains { $0.result.matches.contains { $0.status == .live } })
        #expect(rig.host.panel?.locked == true)
        #expect(rig.logs.contains("tourney match: START MATCH ignored (a staff action is saving)"))
        rig.deliver()
        rig.run(100)
        #expect(rig.host.saving == nil)
        #expect(rig.matches(to: peerA).last { $0.phase == .finished }?.outcome.end == .forfeit)
        rig.host.startMatch()
        #expect(rig.writes.count == 1)
    }

    /// C1 (scenario c): a CHANGE RESULT that un-calls the called fed match has landed; START MATCH and NEXT MATCH within
    /// the observer's lag write nothing (no stale `live` or `called` for r2m0).
    @Test func aChangeThatUncallsTheFedMatchHoldsStartAndNext() {
        let rig = Rig(status: .done)
        rig.rules.winner = playerA
        rig.rules.how = .played
        rig.rules.fedStatus = .called
        rig.hello(playerA, from: peerA); rig.ready(from: peerA, matchID: "r2m0")
        rig.hello(playerB, from: peerB); rig.ready(from: peerB, matchID: "r2m0")
        rig.lagObserver = true
        rig.host.correct(matchID: "r1m0", team: 1)
        #expect(rig.writes.count == 1)
        rig.host.startMatch(); rig.host.nextMatch()
        rig.run(500)
        rig.host.startMatch(); rig.host.nextMatch()
        #expect(rig.writes.count == 1)
        rig.deliver()
        rig.run(100)
        #expect(rig.rules.fedStatus == .pending)
        #expect(rig.host.saving == nil)
        rig.host.startMatch()
        #expect(rig.writes.count == 1)
        #expect(rig.rules.fedStatus == .pending)
    }

    /// M4: RESUME's live → called reset goes through the engine's write path: a staff action pressed meanwhile waits for
    /// it to land and to show, and is computed from the reset document (the reset never lands over it).
    @Test func resumesResetGoesThroughTheEngineWritePath() {
        let rig = Rig(status: .live)                          // RESUME: the document still shows r1m0 live
        rig.rules.fedStatus = .pending
        rig.run(50)
        #expect(rig.host.engineIdle)
        let reset = Tourney.Result(matches: [Tourney.Match(id: "r1m0", round: 1, index: 0, teamA: playerA, teamB: playerB,
                                                           status: .called, feedsMatch: "r2m0")], champion: nil)
        rig.holdWrites = true
        rig.lagObserver = true
        var answered: Bool?
        #expect(rig.host.hostWrite(reset, tournamentID: "t1", what: "RESUME reset of t1") { answered = $0 })
        #expect(!rig.host.engineIdle)                         // a second reset waits
        rig.host.forfeit(team: 1)
        rig.run(500)
        #expect(rig.writes.count == 1)                        // only the reset: the FORFEIT waits for it
        rig.land(true)
        #expect(answered == true)
        rig.run(500)
        #expect(rig.writes.count == 1)                        // and for the document to show it
        rig.deliver()
        rig.run(100)
        #expect(rig.writes.count == 2)
        let m = rig.writes.last?.result.matches.first { $0.id == "r1m0" }
        #expect(m?.status == .done && m?.how == .forfeit && m?.winner == playerA)
        rig.land(true)
        rig.deliver()
        rig.run(100)
        #expect(rig.rules.status == .done && rig.rules.how == .forfeit)
        #expect(rig.host.saving == nil)
    }

    /// M4: the reset is refused (answered false at once) while the engine is busy.
    @Test func aHostWriteWaitsForAnIdleEngine() {
        let rig = Rig()
        rig.goLive()
        var answered: Bool?
        let r = Tourney.Result(matches: [], champion: nil)
        #expect(!rig.host.hostWrite(r, tournamentID: "t1", what: "RESUME reset of t1") { answered = $0 })
        #expect(answered == nil)
        #expect(rig.writes.count == 1)
    }

    /// M5: while a FORFEIT of a live match is saving, a fighter whose phone says hello again is never told CALLED; it is
    /// told the forfeit's outcome-to-be as FINISHED (phase 7 Task 8), and the same FINISHED follows once the write lands.
    @Test func aReWelcomeDuringALiveForfeitSaveIsNotCalled() {
        let rig = Rig()
        rig.goLive()
        rig.holdWrites = true
        rig.host.forfeit(team: 0)
        rig.run(500)
        rig.hello(playerB, from: "peer-x")                    // Mara's phone timed out and is back on a new stream
        // Phase 7 Task 8 (M5): the forfeit's outcome-to-be, not the LIVE it was in at the press.
        #expect(rig.matches(to: "peer-x").last?.phase == .finished)
        #expect(!rig.matches(to: "peer-x").contains { $0.phase == .called })
        rig.land(true)
        #expect(rig.matches(to: "peer-x").last?.phase == .finished)
    }

    /// Phase 7 Task 8: CANCEL in the confirm phase (the staff write landed, the document doesn't show it yet) logs that
    /// the write landed, not that it was dropped before it landed.
    @Test func stopInTheConfirmPhaseSaysTheWriteLanded() {
        let rig = Rig()
        rig.goLive()
        rig.lagObserver = true
        rig.host.forfeit(team: 1)
        rig.run(100)
        #expect(rig.host.saving != nil)                       // landed, waiting for the document
        rig.host.stop()
        #expect(rig.logs.contains { $0.contains("its write landed; stopped before the document showed it") })
        #expect(!rig.logs.contains { $0.contains("dropped (stopped before its write landed)") })
    }

    /// Phase 7 Task 8 (M5): a fighter re-welcomed while a FORFEIT saves is sent the forfeit's outcome-to-be: never the
    /// COUNTDOWN it was in at the press (its `msLeft` frozen at the press), nor a natural FINISHED the forfeit reverses.
    @Test func aReWelcomeDuringAForfeitSaveGetsTheForfeitOutcome() {
        // Pressed during the countdown.
        let rig = Rig()
        rig.hello(playerA, from: peerA); rig.ready(from: peerA)
        rig.hello(playerB, from: peerB); rig.ready(from: peerB)
        rig.host.startMatch()
        rig.run(1_000)                                        // counting down, about 2 s left
        rig.holdWrites = true
        rig.host.forfeit(team: 1)                             // Mara forfeits
        rig.run(2_000)
        rig.hello(playerB, from: "peer-x")                    // Mara's phone is back on a new stream
        let a = rig.matches(to: "peer-x").last
        #expect(a?.phase == .finished)
        #expect(a?.outcome.winnerSlot == 0 && a?.outcome.end == .forfeit)
        #expect(!rig.matches(to: "peer-x").contains { $0.phase == .countdown })
        rig.land(true)
        #expect(rig.matches(to: "peer-x").last?.phase == .finished)
        #expect(rig.matches(to: "peer-x").last?.outcome.winnerSlot == 0)

        // Pressed over a natural end the forfeit reverses (Mara knocked Vex out; staff: Mara forfeits).
        let ended = Rig()
        ended.goLive()
        ended.holdWrites = true
        ended.room?.result = TourneyRoomResult(winnerTeam: 1, how: .knockout, hpPerMille: [0, 300], damageDealt: [70, 100], endedAtMs: 0)
        ended.run(100)                                        // the natural result's write is out
        ended.host.forfeit(team: 1)
        ended.run(500)
        ended.hello(playerA, from: "peer-x")                  // Vex's phone is back on a new stream
        let b = ended.matches(to: "peer-x").last
        #expect(b?.phase == .finished)
        #expect(b?.outcome.winnerSlot == 0 && b?.outcome.end == .forfeit)
        #expect(!ended.matches(to: "peer-x").contains { $0.outcome.end == .knockout })

        // 2v2: side B forfeits; a re-welcomed side-A partner is told side A wins (`winner_team`).
        let team = Rig(twoVTwo: true)
        team.goLive2v2()
        team.holdWrites = true
        team.host.forfeit(team: 1)
        team.run(500)
        team.hello(playerC, from: "peer-x")
        let c = team.matches(to: "peer-x").last
        #expect(c?.phase == .finished)
        #expect(c?.outcome.winnerTeam == 0 && c?.outcome.end == .forfeit)
        team.land(true)
        #expect(team.matches(to: "peer-x").last?.outcome.winnerTeam == 0)
    }

    /// M6: a CHANGE RESULT of another match stops nothing that runs, so the booth feed of the live match keeps moving.
    @Test func theBoothFeedMovesOnDuringAChangeOfAnotherMatch() {
        let rig = siblingRig()
        rig.holdWrites = true
        rig.host.correct(matchID: "r1m0", team: 1)
        #expect(rig.host.saving != nil)
        let hits = rig.host.feed?.hits.count ?? 0
        rig.cast(9, from: peerA)
        rig.run(100)
        #expect((rig.host.feed?.hits.count ?? 0) > hits)
        #expect(rig.host.feed?.phase == .live)
    }

    /// M6: FORFEIT and RESTART still hold the booth's frame until their write lands.
    @Test func theBoothFeedHoldsDuringARestart() {
        let rig = Rig()
        rig.goLive()
        rig.holdWrites = true
        rig.host.restartMatch()
        let feed = rig.host.feed
        rig.run(500)
        #expect(rig.host.feed == feed)
    }

    /// M7: a staff action the rule refuses stops nothing: a RESTART pressed while START's write is out on a match that is
    /// only called is refused at once, and START's countdown still runs when its write lands.
    @Test func aRefusedStaffActionStopsNothing() {
        let rig = Rig()
        rig.hello(playerA, from: peerA); rig.ready(from: peerA)
        rig.hello(playerB, from: peerB); rig.ready(from: peerB)
        rig.holdWrites = true
        rig.host.startMatch()
        rig.host.restartMatch()                               // a stale lab press: the document shows r1m0 called
        #expect(rig.logs.contains { $0.hasPrefix("tourney match: staff: RESTART MATCH r1m0 refused") })
        #expect(rig.host.saving == nil)
        rig.land(true)
        #expect(rig.matches(to: peerA).last?.phase == .countdown)
        rig.run(3_100)
        #expect(rig.room != nil)
        #expect(rig.writes.count == 1)
    }

}

// MARK: - Booth ping (plan 2026-12-04 Task 3): the host answers a registered phone's link Hello (Decisions 1–3; Review
// Focus 3, 4, 5). A link Hello is the plain `TourneyHello` (watch = false) from a player not seated in the active match.

/// `n` entrants beyond the fake bracket's people, with their peers (listed as open in the hub's snapshot).
private func idleEntrants(_ n: Int, from start: Int = 0x1000) -> [(player: String, peer: String)] {
    (0..<n).map { i in (String(format: "%04x", start + i), "peer-l\(i)-\(start)") }
}

private extension Rig {
    /// The shell's `linkContext`: tournament "t1" with these entrants.
    func linkEntrants(_ players: Set<String>) {
        host.linkContext = { TourneyLinkContext(tournamentID: "t1", entrants: players) }
    }
}

extension TourneyMatchCoreTests {
    @Test func anEntrantDuringRegistrationIsLinked() {
        let rig = Rig(status: .pending)
        rig.running = false
        rig.linkEntrants([playerA])
        rig.hello(playerA, from: peerA)
        #expect(rig.welcomes(to: peerA).count == 1)
        #expect(rig.welcomes(to: peerA).last?.role == .linked)
        #expect(rig.welcomes(to: peerA).last?.full == false)
        #expect(rig.host.playerOf(peer: peerA) == playerA)
        #expect(rig.host.linkState(player: playerA) == .linked)
        #expect(rig.host.linkCount == 1)
        // Its second topic's Hello is not welcomed again.
        rig.hello(playerA, from: peerA, live: true)
        #expect(rig.welcomes(to: peerA).count == 1)
        #expect(rig.logs.filter { $0.contains("linked") }.count == 1)
        // A linked peer keeps the loop running (pruning and the Bluetooth rule need its steps).
        #expect(!rig.host.parked)
    }

    @Test func aStrangerIsNotLinked() {
        let rig = Rig(status: .pending)
        rig.running = false
        rig.linkEntrants([playerA])
        rig.hello(playerB, from: peerB)
        // Fix round 1: its entry may not have reached this host yet, so it waits up to `pendingLinkMs` for it.
        #expect(rig.welcomes(to: peerB).isEmpty)
        rig.run(TourneyMatchCore.pendingLinkMs + 50)
        #expect(rig.welcomes(to: peerB).last?.role == RRTourneyRole.none)
        #expect(rig.welcomes(to: peerB).last?.full == false)
        #expect(rig.host.linkState(player: playerB) == .notLinked)
        #expect(rig.host.playerOf(peer: peerB) == nil)
        // No context (the default) answers NONE as before.
        let plain = Rig(status: .pending)
        plain.hello(playerC, from: peerC)
        #expect(plain.welcomes(to: peerC).last?.role == RRTourneyRole.none)
    }

    @Test func theSeventeenthIdleLinkIsRefusedUntilAPlaceFrees() {
        #expect(TourneyMatchCore.idleLinkCap == 16)
        let rig = Rig(status: .pending)
        rig.running = false
        let people = idleEntrants(17)
        rig.linkEntrants(Set(people.map(\.player)))
        for p in people { rig.connected.insert(p.peer) }
        for p in people.prefix(16) { rig.hello(p.player, from: p.peer) }
        #expect(rig.host.linkCount == 16)
        let last = people[16]
        rig.hello(last.player, from: last.peer)
        #expect(rig.welcomes(to: last.peer).last?.role == RRTourneyRole.none)
        #expect(rig.welcomes(to: last.peer).last?.full == true)
        #expect(rig.host.linkState(player: last.player) == .busy)
        // A linked player back on a new peer keeps its place at the cap (its old peer is replaced).
        rig.connected.insert("peer-new0")
        rig.hello(people[0].player, from: "peer-new0")
        #expect(rig.welcomes(to: "peer-new0").last?.role == .linked)
        #expect(rig.host.linkCount == 16)
        #expect(rig.host.playerOf(peer: people[0].peer) == nil)
        // One linked phone leaves: its rr_ctrl closes; once the welcome's snapshot grace is over it frees its place.
        rig.connected.remove(people[1].peer)
        rig.run(TourneyMatchCore.snapshotGraceMs + 50)
        #expect(rig.host.linkCount == 15)
        #expect(rig.host.linkState(player: last.player) == .busy)
        // The 17th's next Hello (30 s later) is LINKED.
        rig.hello(last.player, from: last.peer)
        #expect(rig.welcomes(to: last.peer).last?.role == .linked)
        #expect(rig.host.linkState(player: last.player) == .linked)
        #expect(rig.host.linkCount == 16)
    }

    /// Review Focus 5 (the ruling): linked phones never say hello again, so the host drops them itself.
    @Test func bluetoothOnlyRefusesAndDropsIdleLinks() {
        let rig = Rig(status: .pending)
        rig.running = false
        var ble = false
        rig.host.bluetoothOnly = { ble }
        rig.linkEntrants([playerA, playerC])
        rig.hello(playerA, from: peerA)
        #expect(rig.welcomes(to: peerA).last?.role == .linked)
        let before = rig.welcomes(to: peerA).count
        // 1. The host goes to Bluetooth only: at its next step every linked peer is told NONE + full, unasked.
        ble = true
        rig.run(50)
        #expect(rig.welcomes(to: peerA).count == before + 1)
        #expect(rig.welcomes(to: peerA).last?.role == RRTourneyRole.none)
        #expect(rig.welcomes(to: peerA).last?.full == true)
        #expect(rig.host.linkCount == 0)
        #expect(rig.host.linkState(player: playerA) == .bluetooth)
        rig.run(500)
        #expect(rig.welcomes(to: peerA).count == before + 1)
        #expect(rig.logs.filter { $0.contains("Bluetooth only") && $0.contains("link") }.count == 1)
        // 2. A later Hello is refused while it stays Bluetooth only.
        rig.hello(playerA, from: peerA)
        #expect(rig.welcomes(to: peerA).last?.role == RRTourneyRole.none)
        #expect(rig.welcomes(to: peerA).last?.full == true)
        #expect(rig.host.linkCount == 0)
        rig.hello(playerC, from: peerC)
        #expect(rig.welcomes(to: peerC).last?.full == true)
        #expect(rig.logs.filter { $0.contains("Bluetooth only") && $0.contains("link") }.count == 1)
        // 3. Back on all transports: LINKED again.
        ble = false
        rig.hello(playerA, from: peerA)
        #expect(rig.welcomes(to: peerA).last?.role == .linked)
        #expect(rig.host.linkState(player: playerA) == .linked)
    }

    /// Review Focus 3.
    @Test func aLinkedEntrantCalledBecomesAFighterAndFreesItsPlace() {
        let rig = Rig(status: .pending)
        rig.linkEntrants([playerA, playerB, playerC])
        rig.hello(playerA, from: peerA)
        #expect(rig.welcomes(to: peerA).last?.role == .linked)
        #expect(rig.host.linkCount == 1)
        rig.host.nextMatch()
        #expect(rig.rules.status == .called)
        rig.hello(playerA, from: peerA)
        #expect(rig.welcomes(to: peerA).last?.role == .fighter)
        #expect(rig.host.linkCount == 0)
        #expect(rig.host.linkState(player: playerA) == .notLinked)
        #expect(rig.host.playerOf(peer: peerA) == playerA)
        // A linked entrant who presses WATCH leaves the links too.
        rig.hello(playerC, from: peerC)
        #expect(rig.host.linkCount == 1)
        rig.hello(playerC, from: peerC, watch: true)
        #expect(rig.welcomes(to: peerC).last?.role == .spectator)
        #expect(rig.host.linkCount == 0)
        #expect(rig.host.playerOf(peer: peerC) == playerC)
    }

    @Test func idleLinksPauseDuringAMatch() {
        let rig = Rig()
        rig.linkEntrants([playerA, playerB, playerC])
        rig.hello(playerC, from: peerC)
        #expect(rig.welcomes(to: peerC).last?.role == .linked)
        #expect(!rig.host.pingPaused(peer: peerC))
        rig.hello(playerA, from: peerA); rig.ready(from: peerA)
        rig.hello(playerB, from: peerB); rig.ready(from: peerB)
        rig.host.startMatch()
        #expect(rig.matches(to: peerA).last?.phase == .countdown)
        #expect(rig.host.pingPaused(peer: peerC))
        #expect(!rig.host.pingPaused(peer: peerA))
        rig.run(3_100)
        #expect(rig.room != nil)
        #expect(rig.host.pingPaused(peer: peerC))
        #expect(!rig.host.pingPaused(peer: peerA))
        rig.room?.result = TourneyRoomResult(winnerTeam: 1, how: .knockout, hpPerMille: [0, 300], damageDealt: [70, 100], endedAtMs: 0)
        rig.run(100)
        #expect(rig.matches(to: peerA).last?.phase == .finished)
        #expect(!rig.host.pingPaused(peer: peerC))
        // A paused link is still linked (it was never dropped).
        #expect(rig.host.linkState(player: playerC) == .linked)
    }

    @Test func watchersAndFightersDontCountAgainstTheCap() {
        let rig = Rig()
        let watchers = idleEntrants(4, from: 0x2000)
        let idle = idleEntrants(17)
        rig.rules.entrants.formUnion(watchers.map(\.player))
        rig.linkEntrants(Set(idle.map(\.player) + watchers.map(\.player) + [playerA, playerB]))
        for p in watchers + idle { rig.connected.insert(p.peer) }
        for w in watchers { rig.hello(w.player, from: w.peer, watch: true) }
        #expect(rig.host.watcherCount == 4)
        rig.hello(playerA, from: peerA)
        #expect(rig.welcomes(to: peerA).last?.role == .fighter)
        for p in idle.prefix(16) { rig.hello(p.player, from: p.peer) }
        #expect(rig.host.linkCount == 16)
        #expect(rig.host.watcherCount == 4)
        rig.hello(idle[16].player, from: idle[16].peer)
        #expect(rig.welcomes(to: idle[16].peer).last?.full == true)
        #expect(rig.host.linkState(player: idle[16].player) == .busy)
        #expect(rig.host.watcherCount == 4)
    }

    // MARK: Task 4 (the wiring's rulings)

    /// Ruling 3: CANCEL, NEW TOURNAMENT and RAID (`stop()`) leave no link behind: each linked phone is told NONE.
    @Test func stopDropsTheLinks() {
        let rig = Rig(status: .pending)
        rig.running = false
        rig.linkEntrants([playerA, playerC])
        rig.hello(playerA, from: peerA)
        rig.hello(playerC, from: peerC)
        #expect(rig.host.linkCount == 2)
        rig.host.stop()
        #expect(rig.host.linkCount == 0)
        #expect(rig.welcomes(to: peerA).last?.role == RRTourneyRole.none)
        #expect(rig.welcomes(to: peerC).last?.role == RRTourneyRole.none)
        #expect(rig.host.linkState(player: playerA) == .notLinked)
        #expect(rig.host.playerOf(peer: peerA) == nil)
        #expect(rig.logs.contains { $0.contains("2 link(s) dropped (stopped)") })
        // Fix round 1: a link still waiting for its entry is answered NONE by stop() too.
        rig.hello(playerB, from: peerB)
        #expect(rig.welcomes(to: peerB).isEmpty)
        #expect(!rig.host.parked)
        rig.host.stop()
        #expect(rig.welcomes(to: peerB).map(\.role) == [RRTourneyRole.none])
        #expect(rig.host.parked)
        // Nothing linked: stop says nothing more.
        let n = rig.welcomes(to: peerA).count
        rig.host.stop()
        #expect(rig.welcomes(to: peerA).count == n)
    }

    /// Ruling 6: a link is kept with the tournament it was made for; another tournament listing the same player drops it.
    @Test func aLinkForAnotherTournamentIsPruned() {
        let rig = Rig(status: .pending)
        rig.running = false
        rig.linkEntrants([playerA])
        rig.hello(playerA, from: peerA)
        #expect(rig.host.linkCount == 1)
        rig.host.linkContext = { TourneyLinkContext(tournamentID: "t2", entrants: [playerA]) }
        rig.run(50)
        #expect(rig.host.linkCount == 0)
        #expect(rig.welcomes(to: peerA).last?.role == RRTourneyRole.none)
        #expect(rig.logs.contains { $0.contains("unlinked (no longer an entrant here)") })
    }

    /// Ruling 4: the shell's context reads the frozen bracket once there is one, else the registration's accepted entries,
    /// so START (registration → frozen bracket) never leaves a gap that would drop every link.
    @Test func startKeepsTheLinks() {
        typealias C = TourneyLinkContext
        #expect(C.of(tournamentID: nil, frozen: ["a"], accepted: ["a"]) == nil)
        #expect(C.of(tournamentID: "t1", frozen: [], accepted: ["a", "b"]) == C(tournamentID: "t1", entrants: ["a", "b"]))
        #expect(C.of(tournamentID: "t1", frozen: ["a", "b"], accepted: []) == C(tournamentID: "t1", entrants: ["a", "b"]))
        #expect(C.of(tournamentID: "t1", frozen: ["a", "b"], accepted: ["a", "b", "c"]) == C(tournamentID: "t1", entrants: ["a", "b"]))
        // Nothing readable yet: a context with nobody (never nil while a tournament is shown).
        #expect(C.of(tournamentID: "t1", frozen: [], accepted: []) == C(tournamentID: "t1", entrants: []))

        let rig = Rig(status: .pending)
        rig.running = false
        var frozen: [String] = []
        var accepted = [playerA, playerC]
        rig.host.linkContext = { C.of(tournamentID: "t1", frozen: frozen, accepted: accepted) }
        rig.hello(playerA, from: peerA)
        rig.hello(playerC, from: peerC)
        #expect(rig.host.linkCount == 2)
        let welcomes = rig.welcomes(to: peerA).count
        // START: the document reads running with its frozen bracket; the board's accepted entries may not read any more.
        frozen = [playerA, playerC]
        rig.run(500)
        accepted = []
        rig.running = true
        rig.run(500)
        #expect(rig.host.linkCount == 2)
        #expect(rig.welcomes(to: peerA).count == welcomes)
        #expect(rig.host.linkState(player: playerC) == .linked)
    }

    /// Ruling 5: every link change moves the observed `linkRevision` (the booth redraws its link states from it).
    @Test func everyLinkChangeMovesTheRevision() {
        let rig = Rig(status: .pending)
        rig.running = false
        let people = idleEntrants(17)
        rig.linkEntrants(Set(people.map(\.player)))
        for p in people { rig.connected.insert(p.peer) }
        var seen = rig.host.linkRevision
        func moved() -> Bool {
            defer { seen = rig.host.linkRevision }
            return rig.host.linkRevision != seen
        }
        rig.hello(people[0].player, from: people[0].peer)
        #expect(moved())                                                    // linked
        for p in people.dropFirst().prefix(15) { rig.hello(p.player, from: p.peer) }
        _ = moved()
        rig.hello(people[16].player, from: people[16].peer)
        #expect(moved())                                                    // refused: busy
        rig.connected.remove(people[1].peer)
        rig.run(TourneyMatchCore.snapshotGraceMs + 50)
        #expect(moved())                                                    // dropped (closed)
        rig.run(TourneyMatchCore.busyForgetMs)
        #expect(rig.host.linkState(player: people[16].player) == .notLinked)
        #expect(moved())                                                    // busy forgotten
        rig.run(500)
        #expect(!moved())                                                   // nothing changed: no redraw
        rig.host.stop()
        #expect(moved())                                                    // stopped
    }

    // MARK: Fix round 1: a hello that arrives before its entry

    /// The phone links once it reads back its own entry, which can be before the host has it: the host waits for the
    /// entry (up to `pendingLinkMs`) rather than refusing, so the phone is not sent into its 30 s retry.
    @Test func anEntrantListedAfterItsHelloIsLinkedWithoutARefusal() {
        let rig = Rig(status: .pending)
        rig.running = false
        var entrants: Set<String> = []
        rig.host.linkContext = { TourneyLinkContext(tournamentID: "t1", entrants: entrants) }
        rig.hello(playerA, from: peerA)
        #expect(rig.welcomes(to: peerA).isEmpty)
        #expect(!rig.host.parked)                      // the loop keeps running for it
        #expect(rig.host.linkCount == 0)
        rig.run(2_000)
        #expect(rig.welcomes(to: peerA).isEmpty)
        entrants = [playerA]                           // its entry arrives
        rig.run(50)
        #expect(rig.welcomes(to: peerA).map(\.role) == [.linked])
        #expect(rig.host.linkCount == 1)
        #expect(rig.host.linkState(player: playerA) == .linked)
        rig.run(TourneyMatchCore.pendingLinkMs)
        #expect(rig.welcomes(to: peerA).count == 1)
    }

    @Test func aPendingLinkIsRefusedAfterTenSeconds() {
        #expect(TourneyMatchCore.pendingLinkMs == 10_000)
        let rig = Rig(status: .pending)
        rig.running = false
        rig.linkEntrants([playerC])
        rig.hello(playerA, from: peerA)
        rig.run(TourneyMatchCore.pendingLinkMs - 100)
        #expect(rig.welcomes(to: peerA).isEmpty)
        rig.run(200)
        #expect(rig.welcomes(to: peerA).map(\.role) == [RRTourneyRole.none])
        #expect(rig.welcomes(to: peerA).last?.full == false)
        #expect(rig.host.linkCount == 0)
        #expect(rig.host.parked)
        // A pending peer whose stream closed just goes (nothing to answer).
        rig.hello(playerB, from: peerB)
        rig.connected.remove(peerB)
        rig.run(TourneyMatchCore.snapshotGraceMs + 100)
        #expect(rig.welcomes(to: peerB).isEmpty)
        #expect(rig.host.parked)
        // A pending link is promoted under the cap and the Bluetooth rule as a hello would be.
        rig.host.bluetoothOnly = { true }
        var entrants: Set<String> = [playerC]
        rig.host.linkContext = { TourneyLinkContext(tournamentID: "t1", entrants: entrants) }
        rig.hello(playerA, from: peerA)
        entrants.insert(playerA)
        rig.run(50)
        #expect(rig.welcomes(to: peerA).last?.role == RRTourneyRole.none)
        #expect(rig.welcomes(to: peerA).last?.full == true)
    }

    /// A waiting link Hello from a player whose match is then called is settled by its fighter Hello: never linked later.
    @Test func aPendingLinkEndsWhenThePlayerBecomesAFighter() {
        let rig = Rig(status: .pending)
        var entrants: Set<String> = [playerB, playerC]
        rig.host.linkContext = { TourneyLinkContext(tournamentID: "t1", entrants: entrants) }
        rig.hello(playerA, from: peerA)
        #expect(rig.welcomes(to: peerA).isEmpty)
        rig.host.nextMatch()
        rig.hello(playerA, from: peerA)
        #expect(rig.welcomes(to: peerA).last?.role == .fighter)
        entrants.insert(playerA)
        rig.run(500)
        #expect(rig.host.linkCount == 0)
        #expect(rig.welcomes(to: peerA).filter { $0.role == .linked }.isEmpty)
    }
}

