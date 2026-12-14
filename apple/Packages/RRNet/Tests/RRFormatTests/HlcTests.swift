import Testing
import RRFormat

/// The Arena's kill order. Kotlin twin: `HlcTest` (android/core), same vectors.
struct HlcTests {
    @Test func tickFollowsTheClockAndCountsInsideOneMillisecond() {
        var c = HlcClock()
        #expect(c.tick(nowMs: 100) == Hlc(ms: 100, counter: 0))
        #expect(c.tick(nowMs: 100) == Hlc(ms: 100, counter: 1))
        #expect(c.tick(nowMs: 90) == Hlc(ms: 100, counter: 2))
        #expect(c.tick(nowMs: 101) == Hlc(ms: 101, counter: 0))
    }

    @Test func mergeIsLaterThanEverythingHeard() {
        var c = HlcClock()
        _ = c.tick(nowMs: 101)
        #expect(c.merge(Hlc(ms: 101, counter: 5), nowMs: 100) == Hlc(ms: 101, counter: 6))
        #expect(c.merge(Hlc(ms: 200, counter: 2), nowMs: 150) == Hlc(ms: 200, counter: 3))
        #expect(c.merge(Hlc(ms: 50, counter: 9), nowMs: 300) == Hlc(ms: 300, counter: 0))
        #expect(c.merge(Hlc(ms: 10, counter: 0), nowMs: 300) == Hlc(ms: 300, counter: 1))
    }

    @Test func aStampMadeAfterHearingAnotherIsAlwaysLater() {
        var b = HlcClock()
        let cast = Hlc(ms: 60_000, counter: 0)
        _ = b.merge(cast, nowMs: 50_000)
        #expect(b.tick(nowMs: 50_001) > cast)
    }

    @Test func stampsOrderByTimeThenCounter() {
        #expect(Hlc(ms: 5, counter: 9) < Hlc(ms: 6, counter: 0))
        #expect(Hlc(ms: 5, counter: 0) < Hlc(ms: 5, counter: 1))
        #expect(Hlc(ms: 5, counter: 1) == Hlc(ms: 5, counter: 1))
    }

    @Test func aCastStampStaysInsideTheWindow() {
        #expect(Hlc(ms: 100, counter: 4).within(nowMs: 5_000, windowMs: 2_000) == Hlc(ms: 3_000, counter: 0))
        #expect(Hlc(ms: 9_000, counter: 4).within(nowMs: 5_000, windowMs: 2_000) == Hlc(ms: 7_000, counter: 0))
        #expect(Hlc(ms: 4_000, counter: 4).within(nowMs: 5_000, windowMs: 2_000) == Hlc(ms: 4_000, counter: 4))
    }

    @Test func wireStampsCannotOverflow() {
        #expect(Hlc.fromWire(ms: 12, counter: 3) == Hlc(ms: 12, counter: 3))
        #expect(Hlc.fromWire(ms: .max, counter: .max) == Hlc(ms: .max, counter: Hlc.maxCounter))
        #expect(Hlc.fromWire(ms: 12, counter: UInt32(Hlc.maxCounter) + 1) == Hlc(ms: 12, counter: Hlc.maxCounter))
        var c = HlcClock()
        _ = c.merge(Hlc.fromWire(ms: .max, counter: .max), nowMs: 100) // nothing traps afterwards
        let next = c.tick(nowMs: 200)
        #expect(next > Hlc(ms: .max, counter: Hlc.maxCounter))
        #expect(next.wire.ms == UInt64(Int64.max))
        #expect(Hlc(ms: -5, counter: -1).wire == (0, 0))
        var o = ClockOffset()
        o.add(nowMs: 1_000, rttMs: 10, responderMs: -5); o.add(nowMs: 1_000, rttMs: 10, responderMs: .max); o.add(nowMs: -1, rttMs: 10, responderMs: 5)
        #expect(o.offsetMs == nil)
    }

    @Test func clockOffsetTakesTheShortestRoundTrip() {
        var o = ClockOffset()
        #expect(o.offsetMs == nil)
        o.add(nowMs: 1_000, rttMs: 40, responderMs: 5_980)
        #expect(o.offsetMs == 5_000)
        o.add(nowMs: 2_000, rttMs: 10, responderMs: 7_001)
        #expect(o.offsetMs == 5_006)
        o.add(nowMs: 3_000, rttMs: 90, responderMs: 8_000)
        #expect(o.offsetMs == 5_006)
        for _ in 0..<ClockOffset.keep { o.add(nowMs: 4_000, rttMs: 50, responderMs: 8_975) }
        #expect(o.offsetMs == 5_000)
    }

    @Test func aReportedKnockoutCannotBeInTheFuture() {
        #expect(Hlc(ms: 9_000, counter: 4).noLaterThan(nowMs: 5_000, windowMs: 2_000) == Hlc(ms: 7_000, counter: 0))
        #expect(Hlc(ms: 100, counter: 4).noLaterThan(nowMs: 5_000, windowMs: 2_000) == Hlc(ms: 100, counter: 4))
    }

    private let down = ArenaEnd(death: Hlc(ms: 5, counter: 0), hpPerMille: 0)
    private func standing(_ hp: Int) -> ArenaEnd { ArenaEnd(death: nil, hpPerMille: hp) }
    private func dead(_ ms: Int64, _ c: Int = 0) -> ArenaEnd { ArenaEnd(death: Hlc(ms: ms, counter: c), hpPerMille: 0) }

    @Test func theResultIsAFunctionOfBothEnds() {
        #expect(ArenaEndRules.result(mine: down, theirs: standing(10), mySmallerKey: true) == .lose)
        #expect(ArenaEndRules.result(mine: standing(10), theirs: down, mySmallerKey: true) == .win)
        #expect(ArenaEndRules.result(mine: down, theirs: dead(5, 1), mySmallerKey: true) == .lose)
        #expect(ArenaEndRules.result(mine: dead(6), theirs: dead(5, 9), mySmallerKey: true) == .win)
        #expect(ArenaEndRules.result(mine: down, theirs: down, mySmallerKey: true) == .win)
        #expect(ArenaEndRules.result(mine: down, theirs: down, mySmallerKey: false) == .lose)
        #expect(ArenaEndRules.result(mine: standing(600), theirs: standing(500), mySmallerKey: true) == .win)
        #expect(ArenaEndRules.result(mine: standing(400), theirs: standing(500), mySmallerKey: true) == .lose)
        #expect(ArenaEndRules.result(mine: standing(500), theirs: standing(500), mySmallerKey: true) == .draw)
    }

    @Test func twoPhonesWithBothEndsNeverDisagree() {
        let ends = [down, dead(5, 1), dead(9), standing(0), standing(500), standing(1000)]
        for a in ends { for b in ends {
            let mine = ArenaEndRules.result(mine: a, theirs: b, mySmallerKey: true)
            let theirs = ArenaEndRules.result(mine: b, theirs: a, mySmallerKey: false)
            #expect((mine == .win && theirs == .lose) || (mine == .lose && theirs == .win) || (mine == .draw && theirs == .draw))
        } }
    }

    // Two phones: what each ArenaClient does with its EndTracker, minus the network.

    private struct Phone {
        var ends: EndTracker
        init(smaller: Bool) { ends = EndTracker(mySmallerKey: smaller) }
        mutating func end(_ e: ArenaEnd, now: Int64) -> ArenaEnd { _ = ends.iEnded(e, nowMs: now); return ends.mine! }
        /// Their end arrives; a phone still playing ends as standing with `hp` at that moment.
        mutating func hears(_ e: ArenaEnd, now: Int64, hp: Int = 700) -> ArenaEnd {
            _ = ends.theyEnded(e); _ = ends.iEnded(ArenaEnd(death: nil, hpPerMille: hp), nowMs: now); return ends.mine!
        }
    }

    @Test func aPhoneNeverDecidesAlone() {
        var a = Phone(smaller: true)
        _ = a.end(dead(1_000), now: 1_000)
        #expect(a.ends.verdict(nowMs: 1_000) == .waiting)
        #expect(a.ends.verdict(nowMs: 10_999) == .waiting)
        #expect(a.ends.verdict(nowMs: 11_000) == .noAnswer)
        _ = a.ends.theyEnded(dead(900))
        #expect(a.ends.verdict(nowMs: 60_000) == .decided(.win))
    }

    @Test func aLoneKnockout() {
        var a = Phone(smaller: true), b = Phone(smaller: false)
        let aEnd = a.end(dead(1_000), now: 1_000)
        let bEnd = b.hears(aEnd, now: 1_040)
        #expect(b.ends.verdict(nowMs: 1_040) == .decided(.win))
        _ = a.ends.theyEnded(bEnd)
        #expect(a.ends.verdict(nowMs: 1_080) == .decided(.lose))
    }

    @Test func twoKnockoutsInsideOneLinkDelayHaveOneWinner() {
        var a = Phone(smaller: true), b = Phone(smaller: false)
        let aEnd = a.end(dead(1_000), now: 1_000)
        let bEnd = b.end(dead(1_010), now: 1_010)
        #expect(a.ends.verdict(nowMs: 1_020) == .waiting && b.ends.verdict(nowMs: 1_020) == .waiting)
        _ = a.ends.theyEnded(bEnd); _ = b.hears(aEnd, now: 1_060)
        #expect(a.ends.doubleKnockout && b.ends.doubleKnockout)
        #expect(a.ends.verdict(nowMs: 1_060) == .decided(.lose))
        #expect(b.ends.verdict(nowMs: 1_060) == .decided(.win))
    }

    @Test func aTimeOutUsesTheSameTwoNumbersOnBothPhones() {
        var a = Phone(smaller: true), b = Phone(smaller: false)
        let aEnd = a.end(standing(400), now: 90_000)
        let bEnd = b.hears(aEnd, now: 90_050, hp: 350)
        _ = a.ends.theyEnded(bEnd)
        #expect(a.ends.verdict(nowMs: 90_100) == .decided(.win))
        #expect(b.ends.verdict(nowMs: 90_100) == .decided(.lose))
    }

    @Test func repeatsNeverChangeAnEnd() {
        var a = Phone(smaller: true)
        _ = a.end(dead(1_000), now: 1_000)
        let again = a.ends.iEnded(standing(900), nowMs: 1_100)
        let first = a.ends.theyEnded(dead(900))
        let repeated = a.ends.theyEnded(standing(1000))
        #expect(!again && first && !repeated)
        #expect(a.ends.verdict(nowMs: 1_200) == .decided(.win))
    }
}
