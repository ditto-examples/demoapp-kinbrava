import Testing
import RRFormat

/// The Arena's agreed start. Kotlin twin: `ArenaStartRuleTest` (android/core), same vectors.
struct ArenaStartRuleTests {
    private func decide(_ start: Int64, _ offset: Int64?, _ now: Int64, owner: Bool, waited: Int64 = 0) -> ArenaStartDecision {
        arenaStartDecision(startMatchMs: start, offsetMs: offset, localNowMs: now, isClockOwner: owner, waitedMs: waited)
    }

    @Test func theClockOwnerStartsAtTheNamedMomentWhateverItsOffset() {
        #expect(decide(10_000, nil, 9_000, owner: true) == .at(10_000))
        #expect(decide(10_000, 777, 9_000, owner: true) == .at(10_000))
    }

    @Test func theOtherPhoneSubtractsItsOffsetBecauseMatchIsLocalPlusOffset() {
        #expect(decide(10_000, 500, 9_000, owner: false) == .at(9_500))
    }

    @Test func aNegativeOffsetMovesTheStartLater() {
        #expect(decide(10_000, -300, 9_000, owner: false) == .at(10_300))
    }

    @Test func withoutAnOffsetThePhoneWaitsForOne() {
        #expect(decide(10_000, nil, 9_000, owner: false, waited: 0) == .waitForOffset)
        #expect(decide(10_000, nil, 9_000, owner: false, waited: arenaStartOffsetWaitMs - 1) == .waitForOffset)
    }

    @Test func afterTheWaitWithNoOffsetItStartsNow() {
        #expect(decide(10_000, nil, 9_000, owner: false, waited: arenaStartOffsetWaitMs) == .now("no offset"))
        #expect(decide(10_000, nil, 9_000, owner: false, waited: arenaStartOffsetWaitMs + 1_000) == .now("no offset"))
    }

    @Test func aMomentAlreadyPastStartsNow() {
        #expect(decide(10_000, 500, 9_501, owner: false) == .now("late"))
        #expect(decide(10_000, -300, 10_301, owner: false) == .now("late"))
    }

    @Test func aMomentExactlyNowIsNotLate() {
        #expect(decide(10_000, 500, 9_500, owner: false) == .at(9_500))
    }

    @Test func aKnownOffsetWinsOverTheWait() {
        #expect(decide(10_000, 500, 9_000, owner: false, waited: arenaStartOffsetWaitMs * 2) == .at(9_500))
    }

    @Test func theWaitIsTwoAndAHalfSeconds() {
        #expect(arenaStartOffsetWaitMs == 2_500)
    }

    private let cap = arenaStartMaxLeadMs

    @Test func theOwnerWithAPastMomentStartsNowLate() {
        #expect(decide(8_999, nil, 9_000, owner: true) == .now("late"))
    }

    @Test func theOwnerWithExactlyNowStartsAt() {
        #expect(decide(9_000, nil, 9_000, owner: true) == .at(9_000))
    }

    @Test func aLeadExactlyAtTheCapIsStillAtAndOneOverIsImplausible() {
        #expect(decide(9_000 + cap, nil, 9_000, owner: true) == .at(9_000 + cap))
        #expect(decide(9_001 + cap, nil, 9_000, owner: true) == .now("implausible"))
        #expect(decide(10_000 + cap, 1_000, 9_000, owner: false) == .at(9_000 + cap))
        #expect(decide(10_001 + cap, 1_000, 9_000, owner: false) == .now("implausible"))
    }

    @Test func overflowIsSaturatedNotWrapped() {
        #expect(decide(Int64.max, -1, 9_000, owner: false) == .now("implausible"))
        #expect(decide(Int64.min, 1, 9_000, owner: false) == .now("late"))
        #expect(decide(Int64.max, nil, 9_000, owner: true) == .now("implausible"))
        #expect(decide(Int64.max, 5, Int64.min, owner: false) == .now("implausible"))
    }

    @Test func aStartOfZeroIsLateUnlessTheClockIsAtZero() {
        #expect(decide(0, 0, 9_000, owner: false) == .now("late"))
        #expect(decide(0, 0, 0, owner: false) == .at(0))
    }

    @Test func hugeOffsetsGiveAPlausibleDecision() {
        #expect(decide(10_000, Int64.max, 9_000, owner: false) == .now("late"))
        #expect(decide(10_000, Int64.min, 9_000, owner: false) == .now("implausible"))
    }

    @Test func aNegativeWaitStillWaits() {
        #expect(decide(10_000, nil, 9_000, owner: false, waited: -5) == .waitForOffset)
        #expect(decide(10_000, nil, 9_000, owner: false, waited: Int64.min) == .waitForOffset)
    }
}
