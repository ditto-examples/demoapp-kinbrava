package com.ditto.runeraid.cocos

import com.ditto.runeraid.proto.Envelope
import com.ditto.runeraid.proto.Ping
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PocArenaProtocolTest {
    private val peer = "peer-a"
    private val otherPeer = "peer-b"

    @Test
    fun sendSequencesAreIndependentPerPeerAndTopic() {
        val sequencer = PocEnvelopeSequencer()

        assertEquals(1, sequencer.next(peer, PocStreamTopic.CTRL))
        assertEquals(2, sequencer.next(peer, PocStreamTopic.CTRL))
        assertEquals(1, sequencer.next(peer, PocStreamTopic.LIVE))
        assertEquals(1, sequencer.next(otherPeer, PocStreamTopic.CTRL))
    }

    @Test
    fun receiveRejectsDuplicatesAndOldSequenceNumbers() {
        val sequencer = PocEnvelopeSequencer()
        sequencer.opened(peer, PocStreamTopic.CTRL)

        assertTrue(sequencer.fresh(peer, PocStreamTopic.CTRL, envelope(1)))
        assertFalse(sequencer.fresh(peer, PocStreamTopic.CTRL, envelope(1)))
        assertFalse(sequencer.fresh(peer, PocStreamTopic.CTRL, envelope(0)))
        assertTrue(sequencer.fresh(peer, PocStreamTopic.CTRL, envelope(2)))
        assertTrue(sequencer.fresh(peer, PocStreamTopic.LIVE, envelope(1)))
        assertTrue(sequencer.fresh(otherPeer, PocStreamTopic.CTRL, envelope(1)))
    }

    @Test
    fun newStreamAcceptsARestartedRemoteSequenceWithoutResettingSendSequence() {
        val sequencer = PocEnvelopeSequencer()
        sequencer.opened(peer, PocStreamTopic.CTRL)
        assertTrue(sequencer.fresh(peer, PocStreamTopic.CTRL, envelope(40)))
        assertEquals(1, sequencer.next(peer, PocStreamTopic.CTRL))

        sequencer.opened(peer, PocStreamTopic.CTRL)

        assertTrue(sequencer.fresh(peer, PocStreamTopic.CTRL, envelope(1)))
        assertFalse(sequencer.fresh(peer, PocStreamTopic.CTRL, envelope(1)))
        assertEquals(2, sequencer.next(peer, PocStreamTopic.CTRL))
    }

    @Test
    fun receiveComparisonWrapsLikeUInt32() {
        val sequencer = PocEnvelopeSequencer()
        sequencer.opened(peer, PocStreamTopic.CTRL)

        assertTrue(sequencer.fresh(peer, PocStreamTopic.CTRL, envelope(Int.MAX_VALUE)))
        assertTrue(sequencer.fresh(peer, PocStreamTopic.CTRL, envelope(Int.MIN_VALUE)))
        assertTrue(sequencer.fresh(peer, PocStreamTopic.CTRL, envelope(-1)))
        assertTrue(sequencer.fresh(peer, PocStreamTopic.CTRL, envelope(0)))
        assertFalse(sequencer.fresh(peer, PocStreamTopic.CTRL, envelope(-1)))
    }

    private fun envelope(seq: Int) = Envelope(seq = seq, ping = Ping(client_time_ms = 1))
}

class PocStreamGenerationGateTest {
    private val peer = "peer-a"
    private val key = PocStreamKey(peer, PocStreamTopic.CTRL)

    @Test
    fun messageBeforeOpenIsHeldAndReleasedInArrivalOrder() {
        val gate = PocStreamGenerationGate<String>()

        assertTrue(gate.message(key, 7, "first").isEmpty())
        assertTrue(gate.message(key, 7, "second").isEmpty())
        assertFalse(gate.isOpen(key))

        val released = gate.open(key, 7)

        assertEquals(listOf("first", "second"), released)
        assertTrue(gate.isOpen(key))
    }

    @Test
    fun messageAfterOpenIsHandledImmediately() {
        val gate = PocStreamGenerationGate<String>()

        gate.open(key, 3)

        assertEquals(listOf("hello"), gate.message(key, 3, "hello"))
    }

    @Test
    fun aStaleOpenIsRejected() {
        val gate = PocStreamGenerationGate<String>()
        gate.open(key, 5)

        assertNull(gate.open(key, 4))
        assertEquals(5L, gate.generation(key))
    }

    @Test
    fun aMessageForAnOlderGenerationIsDropped() {
        val gate = PocStreamGenerationGate<String>()
        gate.open(key, 5)

        assertTrue(gate.message(key, 4, "stale").isEmpty())
    }

    @Test
    fun aClosedStreamRejectsLaterMessages() {
        val gate = PocStreamGenerationGate<String>()
        gate.open(key, 2)

        assertTrue(gate.close(key, 2))

        assertTrue(gate.message(key, 2, "after close").isEmpty())
        assertFalse(gate.isOpen(key))
    }

    @Test
    fun aMessageForAFutureGenerationWaitsForItsOwnOpen() {
        val gate = PocStreamGenerationGate<String>()
        gate.open(key, 5)

        assertTrue(gate.message(key, 6, "next").isEmpty())
        assertEquals(listOf("next"), gate.open(key, 6))
    }

    @Test
    fun closingTheCurrentGenerationKeepsFutureMessages() {
        val gate = PocStreamGenerationGate<String>()
        gate.open(key, 5)
        assertTrue(gate.message(key, 6, "next").isEmpty())

        assertTrue(gate.close(key, 5))

        assertTrue(gate.isStale(key, 5))
        assertEquals(listOf("next"), gate.open(key, 6))
    }

    @Test
    fun aPendingOnlyCloseDiscardsOnlyThatGeneration() {
        val gate = PocStreamGenerationGate<String>()
        gate.open(key, 5)
        assertTrue(gate.message(key, 6, "orphaned").isEmpty())

        assertTrue(gate.close(key, 6))

        assertFalse(gate.isOpen(key))
        assertNull(gate.open(key, 6))
        assertTrue(gate.message(key, 6, "late").isEmpty())
        assertTrue(gate.message(key, 7, "replacement").isEmpty())
        assertEquals(listOf("replacement"), gate.open(key, 7))
    }
}

class PocTopicStateMachineTest {
    private val key = PocStreamKey("peer-a", PocStreamTopic.LIVE)

    @Test
    fun transitionsEnforceSingleInFlightConnectAndReconnectBackoff() {
        val machine = PocTopicStateMachine()
        assertEquals(PocTopicState.IDLE, machine.state(key))
        assertTrue(machine.canConnect(key))

        assertTrue(machine.beginConnect(key))
        assertEquals(PocTopicState.CONNECTING, machine.state(key))
        assertFalse(machine.beginConnect(key))

        machine.connectFailed(key)
        assertEquals(PocTopicState.BACKOFF, machine.state(key))
        assertTrue(machine.canConnect(key))

        assertTrue(machine.beginConnect(key))
        machine.opened(key)
        assertEquals(PocTopicState.OPEN, machine.state(key))
        assertFalse(machine.beginConnect(key))

        assertTrue(machine.beginClosing(key))
        assertEquals(PocTopicState.CLOSING, machine.state(key))
        assertFalse(machine.canConnect(key))

        machine.closed(key, willReconnect = true)
        assertEquals(PocTopicState.BACKOFF, machine.state(key))
        assertTrue(machine.canConnect(key))

        machine.closed(key, willReconnect = false)
        assertEquals(PocTopicState.IDLE, machine.state(key))
    }
}
