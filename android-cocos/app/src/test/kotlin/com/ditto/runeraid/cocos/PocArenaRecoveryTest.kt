package com.ditto.runeraid.cocos

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PocRecoveryFaultTest {
    @Test
    fun parsesTheTwoPhysicalFaults() {
        assertNull(PocRecoveryFault.parse(null))
        assertEquals(
            PocRecoveryFault(2_000, PocRecoveryFault.Mode.CLOSE),
            PocRecoveryFault.parse("2:close"),
        )
        assertEquals(
            PocRecoveryFault(2_500, PocRecoveryFault.Mode.ABANDON),
            PocRecoveryFault.parse("2.5:abandon"),
        )
    }

    @Test
    fun rejectsUnknownOrUnboundedFaults() {
        assertFailsWith<IllegalArgumentException> { PocRecoveryFault.parse("2:dup") }
        assertFailsWith<IllegalArgumentException> { PocRecoveryFault.parse("close") }
        assertFailsWith<IllegalArgumentException> { PocRecoveryFault.parse("31:close") }
    }
}

class PocStreamLivenessTest {
    private val ctrl = PocStreamKey("peer-a", PocStreamTopic.CTRL)
    private val live = PocStreamKey("peer-a", PocStreamTopic.LIVE)

    @Test
    fun peerSilenceClosesBothStreams() {
        val liveness = PocStreamLiveness()
        liveness.opened(ctrl, accepted = false, atMs = 0)
        liveness.opened(live, accepted = false, atMs = 0)

        val verdict = liveness.check(listOf(ctrl, live), atMs = 3_001)

        assertEquals(listOf("peer-a"), verdict.peers)
        assertTrue(verdict.streams.isEmpty())
    }

    @Test
    fun oneQuietPingingStreamIsHalfOpenWhileTheOtherIsHeard() {
        val liveness = PocStreamLiveness()
        liveness.opened(ctrl, accepted = false, atMs = 0)
        liveness.opened(live, accepted = false, atMs = 0)
        liveness.heard(ctrl, ping = true, atMs = 0)
        liveness.heard(live, ping = true, atMs = 0)
        liveness.heard(ctrl, ping = true, atMs = 5_001)

        val verdict = liveness.check(listOf(ctrl, live), atMs = 5_001)

        assertTrue(verdict.peers.isEmpty())
        assertEquals(listOf(live), verdict.streams)
    }

    @Test
    fun unheardAcceptedStreamIsClosedButHeardAcceptedStreamNeedsPingHistory() {
        val liveness = PocStreamLiveness()
        liveness.opened(ctrl, accepted = true, atMs = 0)
        liveness.opened(live, accepted = true, atMs = 0)
        liveness.heard(ctrl, ping = false, atMs = 1)
        liveness.heard(ctrl, ping = true, atMs = 5_001)

        val verdict = liveness.check(listOf(ctrl, live), atMs = 5_001)

        assertTrue(verdict.peers.isEmpty())
        assertEquals(listOf(live), verdict.streams)
    }
}

class PocDqlFaultTest {
    @Test
    fun parsesImmediateAndDelayedDqlFaults() {
        assertNull(PocDqlFault.parse(null))
        assertNull(PocDqlFault.parse("  "))
        assertEquals(PocDqlFault(afterMs = 0L, delayMs = 2_000L), PocDqlFault.parse("2000"))
        assertEquals(PocDqlFault(afterMs = 5_500L, delayMs = 10_000L), PocDqlFault.parse("5.5:10000"))
    }

    @Test
    fun rejectsInvalidDqlFaults() {
        assertFailsWith<IllegalArgumentException> { PocDqlFault.parse("0") }
        assertFailsWith<IllegalArgumentException> { PocDqlFault.parse("31000") }
        assertFailsWith<IllegalArgumentException> { PocDqlFault.parse("121:2000") }
        assertFailsWith<IllegalArgumentException> { PocDqlFault.parse("1:2:3") }
    }
}
