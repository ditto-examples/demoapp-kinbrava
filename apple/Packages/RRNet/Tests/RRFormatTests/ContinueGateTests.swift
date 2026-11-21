import Testing
import RRFormat

/// The results screen's CONTINUE: one ContinueRoom per room, none late, none for the boss room, and a rejoin
/// follows what the host says it has. Kotlin twin: `ContinueGateTest` in android/net.
struct ContinueGateTests {
    @Test func aTapSendsTheOpenRoomOnceAndThenWaits() {
        var gate = ContinueGate()
        gate.onResults(roomIndex: 0, lastRoom: false, mineContinued: false)
        #expect(gate.canContinue)
        do { let sent = gate.trySend(); #expect(sent == 0) }
        do { let sent = gate.trySend(); #expect(sent == nil) }
        #expect(gate.waiting)
        #expect(!gate.canContinue)
        gate.onResults(roomIndex: 0, lastRoom: false, mineContinued: false)
        #expect(gate.waiting)
        do { let sent = gate.trySend(); #expect(sent == nil) }
    }

    @Test func nothingToSendWithoutResultsOrAfterTheNextRoomStarted() {
        var gate = ContinueGate()
        do { let sent = gate.trySend(); #expect(sent == nil) }
        #expect(!gate.open)
        gate.onRoomStarted(0)
        gate.onResults(roomIndex: 0, lastRoom: false, mineContinued: false)
        gate.onRoomStarted(1)
        #expect(!gate.open)
        do { let sent = gate.trySend(); #expect(sent == nil) }
    }

    @Test func resultsForARoomAlreadyOverAreIgnored() {
        var gate = ContinueGate()
        gate.onRoomStarted(2)
        do { let accepted = gate.onResults(roomIndex: 1, lastRoom: false, mineContinued: false); #expect(!accepted) }
        #expect(!gate.open)
        do { let accepted = gate.onResults(roomIndex: 2, lastRoom: false, mineContinued: false); #expect(accepted) }
        #expect(gate.openRoom == 2)
    }

    @Test func theBossRoomHasNothingToContinue() {
        var gate = ContinueGate()
        gate.onResults(roomIndex: 4, lastRoom: true, mineContinued: false)
        #expect(gate.open)
        #expect(!gate.betweenRooms)
        #expect(!gate.canContinue)
        do { let sent = gate.trySend(); #expect(sent == nil) }
    }

    @Test func aBotTapForAnotherRoomIsDropped() {
        var gate = ContinueGate()
        gate.onResults(roomIndex: 1, lastRoom: false, mineContinued: false)
        do { let sent = gate.trySend(roomIndex: 0); #expect(sent == nil) }
        do { let sent = gate.trySend(roomIndex: 1); #expect(sent == 1) }
    }

    @Test func aRejoinFollowsTheHostsReplay() {
        var gate = ContinueGate()
        gate.onResults(roomIndex: 0, lastRoom: false, mineContinued: false)
        do { let sent = gate.trySend(); #expect(sent == 0) }
        gate.onWelcome()
        gate.onResults(roomIndex: 0, lastRoom: false, mineContinued: false)
        #expect(gate.canContinue)
        do { let sent = gate.trySend(); #expect(sent == 0) }
        gate.onWelcome()
        gate.onResults(roomIndex: 0, lastRoom: false, mineContinued: true)
        #expect(gate.waiting)
        do { let sent = gate.trySend(); #expect(sent == nil) }
    }

    @Test func theHostCountingItAlsoMeansWaiting() {
        var gate = ContinueGate()
        gate.onResults(roomIndex: 0, lastRoom: false, mineContinued: true)
        #expect(gate.waiting)
        do { let sent = gate.trySend(); #expect(sent == nil) }
    }

    @Test func resetForgetsEverything() {
        var gate = ContinueGate()
        gate.onRoomStarted(3)
        gate.onResults(roomIndex: 3, lastRoom: false, mineContinued: false)
        gate.reset()
        #expect(!gate.open)
        do { let accepted = gate.onResults(roomIndex: 0, lastRoom: false, mineContinued: false); #expect(accepted) }
    }
}

/// Stars on the top of each results column and "#1 DAMAGE" ranks. Kotlin twin: `ResultsRankingTest`.
struct ResultsRankingTests {
    @Test func theTopValueIsStarredTiesToo() {
        #expect(ResultsRanking.stars([120, 340, 90]) == [false, true, false])
        #expect(ResultsRanking.stars([5, 2, 5]) == [true, false, true])
    }

    @Test func aColumnOfZerosHasNoStar() {
        #expect(ResultsRanking.stars([0, 0]) == [false, false])
        #expect(ResultsRanking.stars([]) == [])
    }

    @Test func ranksCountTheValuesAbove() {
        let damage = [120, 340, 90, 340]
        #expect(ResultsRanking.rank(damage, 1) == 1)
        #expect(ResultsRanking.rank(damage, 3) == 1)
        #expect(ResultsRanking.rank(damage, 0) == 3)
        #expect(ResultsRanking.rank(damage, 2) == 4)
    }

    @Test func nothingDoneHasNoRank() {
        #expect(ResultsRanking.rank([0, 10], 0) == nil)
        #expect(ResultsRanking.rank([10], 3) == nil)
    }
}

/// The "+N" on the power bar when the next room starts, as the bar shows whole points. Kotlin twin: `PowerRefillTest`.
struct PowerRefillTests {
    @Test func theFinishersHeldPowerGivesTheRealGain() {
        #expect(PowerRefill.amount(heldTenths: 60, maxPower: 10, betweenRoomPower: 6) == 4)
    }

    @Test func countsWholePointsLikeTheBar() {
        #expect(PowerRefill.amount(heldTenths: 45, maxPower: 10, betweenRoomPower: 6) == 6)
        #expect(PowerRefill.amount(heldTenths: 0, maxPower: 10, betweenRoomPower: 6) == 6)
        #expect(PowerRefill.amount(heldTenths: 95, maxPower: 10, betweenRoomPower: 6) == 1)
    }

    @Test func fullPowerGainsNothing() {
        #expect(PowerRefill.amount(heldTenths: 100, maxPower: 10, betweenRoomPower: 6) == 0)
    }
}

/// The phone's rank line: only real ranks; nothing done, no line. Kotlin twin: `RankLineTest`.
struct RankLineTests {
    @Test func onlyRealRanksShow() {
        #expect(ResultsRanking.rankLine(damage: [300, 100], healing: [5, 20], saves: [0, 1], index: 0) == "#1 DAMAGE · #2 HEALING")
        #expect(ResultsRanking.rankLine(damage: [0, 100], healing: [0, 0], saves: [1, 0], index: 0) == "#1 SAVES")
    }

    @Test func nothingDoneHasNoLine() {
        #expect(ResultsRanking.rankLine(damage: [0, 100], healing: [0, 9], saves: [0, 0], index: 0) == nil)
    }
}
