import Testing
import RRFormat

/// How often a hub Pings one stream. Kotlin twin: `PingCadenceTest` (android/core), same vectors.
struct PingCadenceTests {
    private func due(_ role: PingRole, _ topic: PingTopic, now: Int64, opened: Int64, last: Int64) -> Bool {
        pingDue(role: role, topic: topic, nowMs: now, streamOpenedAtMs: opened, lastPingMs: last)
    }

    @Test func arenaCtrlPingsEvery250msInsideTheFirstFiveSeconds() {
        #expect(pingIntervalMs(role: .arena, topic: .ctrl, streamAgeMs: 0) == 250)
        #expect(pingIntervalMs(role: .arena, topic: .ctrl, streamAgeMs: 4_999) == 250)
        #expect(!due(.arena, .ctrl, now: 10_100, opened: 10_000, last: 10_000))
        #expect(due(.arena, .ctrl, now: 10_250, opened: 10_000, last: 10_000))
        #expect(due(.arena, .ctrl, now: 14_750, opened: 10_000, last: 14_500))
    }

    @Test func arenaCtrlPingsEverySecondAfterTheWindow() {
        #expect(pingIntervalMs(role: .arena, topic: .ctrl, streamAgeMs: 5_000) == 1_000)
        #expect(pingIntervalMs(role: .arena, topic: .ctrl, streamAgeMs: 600_000) == 1_000)
        #expect(!due(.arena, .ctrl, now: 15_250, opened: 10_000, last: 15_000))
        #expect(!due(.arena, .ctrl, now: 15_900, opened: 10_000, last: 15_000))
        #expect(due(.arena, .ctrl, now: 16_000, opened: 10_000, last: 15_000))
    }

    @Test func hostAndPlayerHubsAlwaysPingEverySecond() {
        for role in [PingRole.host, .player] {
            for topic in [PingTopic.ctrl, .live] {
                #expect(pingIntervalMs(role: role, topic: topic, streamAgeMs: 0) == 1_000)
                #expect(pingIntervalMs(role: role, topic: topic, streamAgeMs: 2_000) == 1_000)
                #expect(!due(role, topic, now: 10_250, opened: 10_000, last: 10_000))
                #expect(due(role, topic, now: 11_000, opened: 10_000, last: 10_000))
            }
        }
    }

    @Test func rrLiveIsAlwaysEverySecondEvenInAnArenaHub() {
        #expect(pingIntervalMs(role: .arena, topic: .live, streamAgeMs: 0) == 1_000)
        #expect(!due(.arena, .live, now: 10_250, opened: 10_000, last: 10_000))
        #expect(due(.arena, .live, now: 11_000, opened: 10_000, last: 10_000))
    }

    @Test func aTickThatRunsAFewMsEarlyDoesNotCostAWholeTick() {
        #expect(due(.player, .ctrl, now: 10_960, opened: 0, last: 10_000))
        #expect(!due(.player, .ctrl, now: 10_940, opened: 0, last: 10_000))
        #expect(due(.arena, .ctrl, now: 10_210, opened: 10_000, last: 10_000))
        #expect(!due(.arena, .ctrl, now: 10_190, opened: 10_000, last: 10_000))
    }

    @Test func theWindowIsMeasuredFromWhenTheStreamOpened() {
        #expect(pingIntervalMs(role: .arena, topic: .ctrl, streamAgeMs: 100) == 250)
        #expect(due(.arena, .ctrl, now: 70_250, opened: 70_000, last: 70_000))
    }

    @Test func anOddClockNeverPingsFasterThanTheBurstOrTrapsOnOverflow() {
        #expect(!due(.arena, .ctrl, now: 10_000, opened: 10_000, last: 20_000))
        #expect(pingIntervalMs(role: .arena, topic: .ctrl, streamAgeMs: -5) == 250)
        #expect(due(.player, .ctrl, now: Int64.max, opened: 0, last: Int64.min))
    }
}
