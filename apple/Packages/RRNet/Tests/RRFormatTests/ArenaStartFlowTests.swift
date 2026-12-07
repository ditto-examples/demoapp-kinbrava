import Foundation
import Testing
import RRFormat

/// One phone's Arena start. Kotlin twin: `ArenaStartFlowTest` (shared commonTest), same vectors.
struct ArenaStartFlowTests {
    let countdown: Int64 = 3_000

    @Test func theClockOwnerNamesTheStartOnceAndStartsThere() {
        var flow = ArenaStartFlow(isClockOwner: true, countdownMs: countdown)
        #expect(flow.beginCountdown(localNowMs: 10_000) == 13_000)
        #expect(flow.targetLocalMs == 13_000)
        #expect(flow.agreedMatchMs == 13_000)
        #expect(flow.via == "at")
        #expect(flow.beginCountdown(localNowMs: 11_000) == nil) // a repeated Hello: no second ArenaStart
        #expect(flow.targetLocalMs == 13_000)
        #expect(flow.tick(localNowMs: 12_999, offsetMs: nil) == nil)
        #expect(flow.tick(localNowMs: 13_020, offsetMs: nil) == 13_000)
        #expect(flow.started)
        #expect(flow.tick(localNowMs: 13_100, offsetMs: nil) == nil)
        #expect(flow.beginCountdown(localNowMs: 20_000) == nil)
        #expect(flow.logLine(heroStartLocalMs: 13_000, offsetMs: nil) == "arena start: agreed 13000, mine 13000, gap 0, via at")
    }

    @Test func theOtherPhoneNeverSendsAndRetargetsToTheAgreedMoment() {
        var flow = ArenaStartFlow(isClockOwner: false, countdownMs: countdown)
        #expect(flow.beginCountdown(localNowMs: 5_000) == nil)
        #expect(flow.targetLocalMs == 8_000)
        #expect(flow.onStart(startMatchMs: 13_000, offsetMs: 4_950, localNowMs: 5_040) == nil)
        #expect(flow.targetLocalMs == 8_050)
        #expect(flow.via == "at")
        #expect(flow.tick(localNowMs: 8_000, offsetMs: 4_950) == nil)
        #expect(flow.tick(localNowMs: 8_060, offsetMs: 4_950) == 8_050)
        #expect(flow.logLine(heroStartLocalMs: 8_050, offsetMs: 4_950) == "arena start: agreed 13000, mine 13000, gap 0, via at")
        #expect(flow.logLine(heroStartLocalMs: 8_050, offsetMs: 4_953) == "arena start: agreed 13000, mine 13003, gap 3, via at")
    }

    @Test func withoutAnOffsetItWaitsForTheFirstSample() {
        var flow = ArenaStartFlow(isClockOwner: false, countdownMs: countdown)
        _ = flow.beginCountdown(localNowMs: 5_000)
        #expect(flow.onStart(startMatchMs: 13_000, offsetMs: nil, localNowMs: 5_040) == nil)
        #expect(flow.waitingForOffset)
        #expect(flow.tick(localNowMs: 6_000, offsetMs: nil) == nil)
        #expect(flow.tick(localNowMs: 6_100, offsetMs: 4_950) == nil)
        #expect(!flow.waitingForOffset)
        #expect(flow.targetLocalMs == 8_050)
        #expect(flow.tick(localNowMs: 8_050, offsetMs: 4_950) == 8_050)
        #expect(flow.via == "at")
    }

    @Test func theWaitHoldsTheStartPastItsOwnCountdownButGivesUpAfterTheWait() {
        var flow = ArenaStartFlow(isClockOwner: false, countdownMs: countdown)
        _ = flow.beginCountdown(localNowMs: 5_000)
        #expect(flow.onStart(startMatchMs: 13_000, offsetMs: nil, localNowMs: 7_000) == nil)
        #expect(flow.tick(localNowMs: 8_000, offsetMs: nil) == nil)
        #expect(flow.tick(localNowMs: 9_499, offsetMs: nil) == nil)
        #expect(flow.tick(localNowMs: 9_500, offsetMs: nil) == 9_500)
        #expect(flow.via == "now:no offset")
        #expect(flow.logLine(heroStartLocalMs: 9_500, offsetMs: nil) == "arena start: agreed 13000, mine n/a, gap n/a, via now:no offset")
    }

    @Test func aSampleJustInsideTheWaitStillStartsAtTheAgreedMoment() {
        var flow = ArenaStartFlow(isClockOwner: false, countdownMs: countdown)
        _ = flow.beginCountdown(localNowMs: 5_000)
        #expect(flow.onStart(startMatchMs: 13_000, offsetMs: nil, localNowMs: 5_040) == nil)
        #expect(flow.tick(localNowMs: 6_000, offsetMs: nil) == nil)
        #expect(flow.tick(localNowMs: 7_440, offsetMs: 4_950) == nil) // waited 2_400 ms of the 2_500: the sample is used
        #expect(!flow.waitingForOffset)
        #expect(flow.targetLocalMs == 8_050)
        #expect(flow.via == "at")
        #expect(flow.tick(localNowMs: 8_050, offsetMs: 4_950) == 8_050)
        #expect(flow.via == "at")
    }

    @Test func theOtherPhonesSecondBeginCountdownChangesNothing() {
        var flow = ArenaStartFlow(isClockOwner: false, countdownMs: countdown)
        #expect(flow.beginCountdown(localNowMs: 5_000) == nil)
        #expect(flow.beginCountdown(localNowMs: 6_000) == nil) // a repeated Hello
        #expect(flow.targetLocalMs == 8_000)
        #expect(flow.agreedMatchMs == nil)
        #expect(flow.via == "now:no start message")
        #expect(!flow.waitingForOffset)
        #expect(flow.onStart(startMatchMs: 13_000, offsetMs: 4_950, localNowMs: 6_100) == nil)
        #expect(flow.targetLocalMs == 8_050)
        #expect(flow.beginCountdown(localNowMs: 6_200) == nil) // and once ArenaStart has moved it
        #expect(flow.targetLocalMs == 8_050)
        #expect(flow.via == "at")
    }

    @Test func aStartThatHasPassedStartsAtOnce() {
        var flow = ArenaStartFlow(isClockOwner: false, countdownMs: countdown)
        _ = flow.beginCountdown(localNowMs: 5_000)
        #expect(flow.onStart(startMatchMs: 13_000, offsetMs: 4_950, localNowMs: 8_100) == nil)
        #expect(flow.targetLocalMs == 8_100)
        #expect(flow.via == "now:late")
        #expect(flow.tick(localNowMs: 8_100, offsetMs: 4_950) == 8_100)
        #expect(flow.logLine(heroStartLocalMs: 8_100, offsetMs: 4_950) == "arena start: agreed 13000, mine 13050, gap 50, via now:late")
    }

    @Test func anImplausibleStartFallsBackToItsOwnCountdown() {
        var flow = ArenaStartFlow(isClockOwner: false, countdownMs: countdown)
        _ = flow.beginCountdown(localNowMs: 5_000)
        #expect(flow.onStart(startMatchMs: .max, offsetMs: 0, localNowMs: 5_040) == nil)
        #expect(flow.via == "now:implausible")
        #expect(flow.targetLocalMs == 8_000) // its own countdown, never earlier
        #expect(flow.tick(localNowMs: 5_040, offsetMs: 0) == nil)
        #expect(flow.tick(localNowMs: 7_999, offsetMs: 0) == nil)
        #expect(flow.tick(localNowMs: 8_000, offsetMs: 0) == 8_000)
        #expect(flow.via == "now:implausible")
    }

    @Test func anImplausibleStartAfterItsOwnCountdownStartsAtOnce() {
        var flow = ArenaStartFlow(isClockOwner: false, countdownMs: countdown)
        _ = flow.beginCountdown(localNowMs: 5_000)
        #expect(flow.onStart(startMatchMs: .max, offsetMs: nil, localNowMs: 7_000) == nil) // waits for an offset past 8_000
        #expect(flow.tick(localNowMs: 8_000, offsetMs: nil) == nil)
        #expect(flow.tick(localNowMs: 8_500, offsetMs: 0) == 8_500) // implausible; the own countdown is over: now
        #expect(flow.via == "now:implausible")
    }

    @Test func theNoOffsetGiveUpNeverStartsBeforeItsOwnCountdown() {
        // The review's vector: ArenaStart one link delay after the countdown began, no Pong within the 2_500 ms wait.
        var flow = ArenaStartFlow(isClockOwner: false, countdownMs: countdown)
        _ = flow.beginCountdown(localNowMs: 5_000)
        #expect(flow.onStart(startMatchMs: 13_000, offsetMs: nil, localNowMs: 5_040) == nil)
        #expect(flow.tick(localNowMs: 7_540, offsetMs: nil) == nil) // the wait is over, but its own countdown ends at 8_000
        #expect(!flow.waitingForOffset)
        #expect(flow.via == "now:no offset")
        #expect(flow.targetLocalMs == 8_000)
        #expect(flow.tick(localNowMs: 7_999, offsetMs: nil) == nil)
        #expect(flow.tick(localNowMs: 8_000, offsetMs: nil) == 8_000)
        #expect(flow.logLine(heroStartLocalMs: 8_000, offsetMs: nil) == "arena start: agreed 13000, mine n/a, gap n/a, via now:no offset")
    }

    @Test func aSampleAfterTheGiveUpStillMovesItToTheAgreedMoment() {
        var flow = ArenaStartFlow(isClockOwner: false, countdownMs: countdown)
        _ = flow.beginCountdown(localNowMs: 5_000)
        #expect(flow.onStart(startMatchMs: 13_000, offsetMs: nil, localNowMs: 5_040) == nil)
        #expect(flow.tick(localNowMs: 7_540, offsetMs: nil) == nil) // gave up: its own countdown, 8_000
        #expect(flow.tick(localNowMs: 7_600, offsetMs: 4_950) == nil) // the first Pong, before the start: local 8_050
        #expect(flow.targetLocalMs == 8_050)
        #expect(flow.via == "at")
        #expect(flow.tick(localNowMs: 8_000, offsetMs: 4_950) == nil)
        #expect(flow.tick(localNowMs: 8_050, offsetMs: 4_950) == 8_050)
    }

    @Test func aLateStartBeforeItsOwnCountdownEndsStartsAtOnce() {
        // The agreed moment has passed (local 5_000 < now 5_040): the owner is already playing, so now, not 8_000.
        var flow = ArenaStartFlow(isClockOwner: false, countdownMs: countdown)
        _ = flow.beginCountdown(localNowMs: 5_000)
        #expect(flow.onStart(startMatchMs: 13_000, offsetMs: 8_000, localNowMs: 5_040) == nil)
        #expect(flow.via == "now:late")
        #expect(flow.targetLocalMs == 5_040)
        #expect(flow.tick(localNowMs: 5_040, offsetMs: 8_000) == 5_040)
    }

    @Test func aBetterOffsetBeforeTheStartMovesTheTargetEitherWayAndTheStartIsFinal() {
        var flow = ArenaStartFlow(isClockOwner: false, countdownMs: countdown)
        _ = flow.beginCountdown(localNowMs: 5_000)
        #expect(flow.onStart(startMatchMs: 13_000, offsetMs: 4_950, localNowMs: 5_040) == nil)
        #expect(flow.targetLocalMs == 8_050)
        #expect(flow.tick(localNowMs: 6_000, offsetMs: 4_970) == nil) // a shorter round trip: local 8_030 (earlier)
        #expect(flow.targetLocalMs == 8_030)
        #expect(flow.tick(localNowMs: 7_000, offsetMs: 4_940) == nil) // and later again
        #expect(flow.targetLocalMs == 8_060)
        #expect(flow.tick(localNowMs: 7_100, offsetMs: nil) == nil) // no offset now (never after one): the target stays
        #expect(flow.targetLocalMs == 8_060)
        #expect(flow.via == "at")
        #expect(flow.tick(localNowMs: 8_059, offsetMs: 4_940) == nil)
        #expect(flow.tick(localNowMs: 8_060, offsetMs: 4_940) == 8_060)
        #expect(flow.tick(localNowMs: 8_070, offsetMs: 4_900) == nil) // after the start nothing changes
        #expect(flow.targetLocalMs == 8_060)
        #expect(flow.via == "at")
        #expect(flow.logLine(heroStartLocalMs: 8_060, offsetMs: 4_940) == "arena start: agreed 13000, mine 13000, gap 0, via at")
    }

    @Test func aNewOffsetThatMakesTheStartPastStartsAtOnce() {
        var flow = ArenaStartFlow(isClockOwner: false, countdownMs: countdown)
        _ = flow.beginCountdown(localNowMs: 5_000)
        #expect(flow.onStart(startMatchMs: 13_000, offsetMs: 4_950, localNowMs: 5_040) == nil) // local 8_050
        #expect(flow.tick(localNowMs: 8_045, offsetMs: 4_960) == 8_045) // the new sample puts it at 8_040, already past
        #expect(flow.via == "now:late")
    }

    @Test func theClockOwnerNeverRetargets() {
        var flow = ArenaStartFlow(isClockOwner: true, countdownMs: countdown)
        #expect(flow.beginCountdown(localNowMs: 10_000) == 13_000)
        #expect(flow.tick(localNowMs: 11_000, offsetMs: 500) == nil)
        #expect(flow.targetLocalMs == 13_000)
        #expect(flow.tick(localNowMs: 13_000, offsetMs: 500) == 13_000)
    }

    @Test func withNoArenaStartItsOwnCountdownStartsIt() {
        var flow = ArenaStartFlow(isClockOwner: false, countdownMs: countdown)
        _ = flow.beginCountdown(localNowMs: 5_000)
        #expect(flow.tick(localNowMs: 7_999, offsetMs: 4_950) == nil)
        #expect(flow.tick(localNowMs: 8_000, offsetMs: 4_950) == 8_000)
        #expect(flow.via == "now:no start message")
        #expect(flow.logLine(heroStartLocalMs: 8_000, offsetMs: 4_950) == "arena start: agreed none, mine 12950, gap n/a, via now:no start message")
    }

    @Test func aRepeatOrLateArenaStartIsIgnored() {
        var flow = ArenaStartFlow(isClockOwner: false, countdownMs: countdown)
        _ = flow.beginCountdown(localNowMs: 5_000)
        #expect(flow.onStart(startMatchMs: 13_000, offsetMs: 4_950, localNowMs: 5_040) == nil)
        #expect(flow.onStart(startMatchMs: 13_500, offsetMs: 4_950, localNowMs: 5_100) == "a repeat")
        #expect(flow.targetLocalMs == 8_050)
        #expect(flow.tick(localNowMs: 8_050, offsetMs: 4_950) != nil)
        #expect(flow.onStart(startMatchMs: 14_000, offsetMs: 4_950, localNowMs: 8_100) == "the hero has started")
        var owner = ArenaStartFlow(isClockOwner: true, countdownMs: countdown)
        _ = owner.beginCountdown(localNowMs: 1_000)
        #expect(owner.onStart(startMatchMs: 9_000, offsetMs: nil, localNowMs: 1_100) == "this phone is the clock owner")
        #expect(owner.targetLocalMs == 4_000)
    }

    @Test func anArenaStartBeforeTheCountdownIsKeptForIt() {
        var flow = ArenaStartFlow(isClockOwner: false, countdownMs: countdown)
        #expect(flow.onStart(startMatchMs: 13_000, offsetMs: 4_950, localNowMs: 5_000) == nil)
        #expect(flow.targetLocalMs == nil)
        #expect(flow.tick(localNowMs: 9_000, offsetMs: 4_950) == nil)
        #expect(flow.beginCountdown(localNowMs: 5_010) == nil)
        #expect(flow.waitingForOffset)
        #expect(flow.tick(localNowMs: 5_060, offsetMs: 4_950) == nil)
        #expect(flow.targetLocalMs == 8_050)
        #expect(flow.via == "at")
    }

    @Test func theWireValueIsClampedNotTrapped() {
        #expect(ArenaStartFlow.fromWire(13_000) == 13_000)
        #expect(ArenaStartFlow.fromWire(.max) == .max)
        #expect(ArenaStartFlow.fromWire(UInt64(Int64.max) + 1) == .max)
    }

    @Test func theTestDelayHoldsBackOnlyCtrlMessagesOtherThanHelloAndStart() {
        #expect(ArenaStartFlow.testDelayHoldsBack(onCtrl: true, isHello: false, isStart: false))
        #expect(!ArenaStartFlow.testDelayHoldsBack(onCtrl: true, isHello: true, isStart: false))
        #expect(!ArenaStartFlow.testDelayHoldsBack(onCtrl: true, isHello: false, isStart: true))
        #expect(!ArenaStartFlow.testDelayHoldsBack(onCtrl: false, isHello: false, isStart: false))
    }

    @Test func phonesOnDifferentProtocolsNeverDuel() {
        #expect(ArenaLobbyRules.sameProtocol(theirs: 9, mine: 9))
        #expect(!ArenaLobbyRules.sameProtocol(theirs: 8, mine: 9))
        #expect(!ArenaLobbyRules.sameProtocol(theirs: 10, mine: 9))
        #expect(!ArenaLobbyRules.sameProtocol(theirs: nil, mine: 9))
        #expect(ArenaLobbyRules.updateBothPhones == "Update Rune Raid on both phones to play")
    }
}

/// The Swift Arena's three clocks: the agreed start lives on `StreamHub.nowMs()` (uptime) and is converted once.
struct ArenaStartClockTests {
    @Test func uptimeToTheClientsOwnClock() {
        // ArenaClient.nowMs = uptime - the client's start
        #expect(ArenaStartClock.clientMs(uptimeMs: 108_050, clientStartUptimeMs: 100_000) == 8_050)
    }

    @Test func uptimeToADate() {
        let now = Date(timeIntervalSince1970: 1_000)
        #expect(ArenaStartClock.date(uptimeMs: 108_050, nowUptimeMs: 105_050, now: now) == Date(timeIntervalSince1970: 1_003))
        #expect(ArenaStartClock.date(uptimeMs: 104_550, nowUptimeMs: 105_050, now: now) == Date(timeIntervalSince1970: 999.5))
    }

    @Test func theMatchClockReadsZeroExactlyWhenTheTimeLimitFires() {
        // The same quantity as the limit (`nowMs - heroStartMs >= matchMs`), rounded up like Kotlin's `secondsLeft`.
        #expect(ArenaStartClock.secondsLeft(matchMs: 180_000, elapsedMs: 0) == 180)
        #expect(ArenaStartClock.secondsLeft(matchMs: 180_000, elapsedMs: 1) == 180)
        #expect(ArenaStartClock.secondsLeft(matchMs: 180_000, elapsedMs: 1_000) == 179)
        #expect(ArenaStartClock.secondsLeft(matchMs: 180_000, elapsedMs: 179_999) == 1)
        #expect(ArenaStartClock.secondsLeft(matchMs: 180_000, elapsedMs: 180_000) == 0)
        #expect(ArenaStartClock.secondsLeft(matchMs: 180_000, elapsedMs: 200_000) == 0)
        #expect(ArenaStartClock.secondsLeft(matchMs: 180_000, elapsedMs: -500) == 181) // before the start: never trapped
    }
}
