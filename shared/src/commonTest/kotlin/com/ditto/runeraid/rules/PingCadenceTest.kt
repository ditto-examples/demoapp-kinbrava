package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** How often a hub Pings one stream. Swift twin: `PingCadenceTests` (RRFormatTests), same vectors. */
class PingCadenceTest {
    private fun due(role: PingRole, topic: PingTopic, now: Long, opened: Long, last: Long) =
        pingDue(role, topic, now, opened, last)

    @Test
    fun arenaCtrlPingsEvery250msInsideTheFirstFiveSeconds() {
        assertEquals(250, pingIntervalMs(PingRole.ARENA, PingTopic.CTRL, streamAgeMs = 0))
        assertEquals(250, pingIntervalMs(PingRole.ARENA, PingTopic.CTRL, streamAgeMs = 4_999))
        assertFalse(due(PingRole.ARENA, PingTopic.CTRL, now = 10_100, opened = 10_000, last = 10_000))
        assertTrue(due(PingRole.ARENA, PingTopic.CTRL, now = 10_250, opened = 10_000, last = 10_000))
        assertTrue(due(PingRole.ARENA, PingTopic.CTRL, now = 14_750, opened = 10_000, last = 14_500))
    }

    @Test
    fun arenaCtrlPingsEverySecondAfterTheWindow() {
        assertEquals(1_000, pingIntervalMs(PingRole.ARENA, PingTopic.CTRL, streamAgeMs = 5_000))
        assertEquals(1_000, pingIntervalMs(PingRole.ARENA, PingTopic.CTRL, streamAgeMs = 600_000))
        assertFalse(due(PingRole.ARENA, PingTopic.CTRL, now = 15_250, opened = 10_000, last = 15_000))
        assertFalse(due(PingRole.ARENA, PingTopic.CTRL, now = 15_900, opened = 10_000, last = 15_000))
        assertTrue(due(PingRole.ARENA, PingTopic.CTRL, now = 16_000, opened = 10_000, last = 15_000))
    }

    @Test
    fun hostAndPlayerHubsAlwaysPingEverySecond() {
        for (role in listOf(PingRole.HOST, PingRole.PLAYER)) for (topic in PingTopic.entries) {
            assertEquals(1_000, pingIntervalMs(role, topic, streamAgeMs = 0))
            assertEquals(1_000, pingIntervalMs(role, topic, streamAgeMs = 2_000))
            assertFalse(due(role, topic, now = 10_250, opened = 10_000, last = 10_000))
            assertTrue(due(role, topic, now = 11_000, opened = 10_000, last = 10_000))
        }
    }

    @Test
    fun rrLiveIsAlwaysEverySecondEvenInAnArenaHub() {
        assertEquals(1_000, pingIntervalMs(PingRole.ARENA, PingTopic.LIVE, streamAgeMs = 0))
        assertFalse(due(PingRole.ARENA, PingTopic.LIVE, now = 10_250, opened = 10_000, last = 10_000))
        assertTrue(due(PingRole.ARENA, PingTopic.LIVE, now = 11_000, opened = 10_000, last = 10_000))
    }

    @Test
    fun aTickThatRunsAFewMsEarlyDoesNotCostAWholeTick() {
        // ticks are 250 ms apart, give or take: 960 ms since the last 1 s Ping still counts as due
        assertTrue(due(PingRole.PLAYER, PingTopic.CTRL, now = 10_960, opened = 0, last = 10_000))
        assertFalse(due(PingRole.PLAYER, PingTopic.CTRL, now = 10_940, opened = 0, last = 10_000))
        assertTrue(due(PingRole.ARENA, PingTopic.CTRL, now = 10_210, opened = 10_000, last = 10_000))
        assertFalse(due(PingRole.ARENA, PingTopic.CTRL, now = 10_190, opened = 10_000, last = 10_000))
    }

    @Test
    fun theWindowIsMeasuredFromWhenTheStreamOpened() {
        // a stream reopened by a reconnect gets its own burst
        assertEquals(250, pingIntervalMs(PingRole.ARENA, PingTopic.CTRL, streamAgeMs = 100))
        assertTrue(due(PingRole.ARENA, PingTopic.CTRL, now = 70_250, opened = 70_000, last = 70_000))
    }

    @Test
    fun anOddClockNeverPingsFasterThanTheBurstOrTrapsOnOverflow() {
        assertFalse(due(PingRole.ARENA, PingTopic.CTRL, now = 10_000, opened = 10_000, last = 20_000)) // last in the future
        assertEquals(250, pingIntervalMs(PingRole.ARENA, PingTopic.CTRL, streamAgeMs = -5)) // opened "in the future"
        assertTrue(due(PingRole.PLAYER, PingTopic.CTRL, now = Long.MAX_VALUE, opened = 0, last = Long.MIN_VALUE))
    }
}
