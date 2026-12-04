package com.ditto.runeraid.cocos

import com.ditto.runeraid.proto.Envelope

/** POC stream topics. The native layer sees only these names and opaque Wire bytes. */
enum class PocStreamTopic(val wire: String, val reliable: Boolean) {
    CTRL("rr_ctrl", true),
    LIVE("rr_live", false),
}

data class PocStreamKey(val peer: String, val topic: PocStreamTopic)

/** The messages of one native stream generation that arrived before its open callback. */
private class Pending<T>(val generation: Long, val messages: MutableList<T>)

/**
 * Generation gate for native stream callbacks. A candidate's receive callback can run before the
 * native registration callback, so messages for a future Open are retained and released by that Open.
 * Not thread-safe: the POC calls it on its session executor.
 */
class PocStreamGenerationGate<T> {
    private val current = HashMap<PocStreamKey, Long>()
    private val closed = HashMap<PocStreamKey, Long>()
    private val pending = HashMap<PocStreamKey, Pending<T>>()

    /** Returns the messages that arrived before this Open, or null for a stale/already-closed Open. */
    fun open(key: PocStreamKey, generation: Long): List<T>? {
        if (generation <= (current[key] ?: Long.MIN_VALUE) || generation <= (closed[key] ?: Long.MIN_VALUE)) return null
        current[key] = generation
        return pending.remove(key)?.takeIf { it.generation == generation }?.messages.orEmpty()
    }

    /** Returns a current message for immediate handling; future-generation messages wait for Open. */
    fun message(key: PocStreamKey, generation: Long, message: T): List<T> {
        if (generation <= (closed[key] ?: Long.MIN_VALUE)) return emptyList()
        when (val openGeneration = current[key]) {
            generation -> return listOf(message)
            else -> if (openGeneration != null && generation < openGeneration) return emptyList()
        }
        val waiting = pending[key]?.takeIf { it.generation == generation }
            ?: Pending<T>(generation, mutableListOf()).also { pending[key] = it }
        check(waiting.messages.size < 1024) { "Native message queue overflow before Open" }
        waiting.messages.add(message)
        return emptyList()
    }

    fun close(key: PocStreamKey, generation: Long): Boolean {
        val openGeneration = current[key]
        val waiting = pending[key]?.generation
        if (openGeneration != generation && waiting != generation) return false
        // Closing an old current stream must not discard messages already buffered for its replacement.
        if (openGeneration != null && openGeneration <= generation) current.remove(key)
        if (waiting == generation) pending.remove(key)
        closed[key] = maxOf(closed[key] ?: Long.MIN_VALUE, generation)
        return true
    }

    fun generation(key: PocStreamKey): Long? = current[key]
    fun isOpen(key: PocStreamKey): Boolean = current.containsKey(key)
    fun isStale(key: PocStreamKey, generation: Long): Boolean =
        generation <= (closed[key] ?: Long.MIN_VALUE) || generation < (current[key] ?: Long.MIN_VALUE)
}

/**
 * Protocol-8 per-(peer, topic) sequence numbers. Not thread-safe: the POC calls it on its session executor.
 * A newly opened stream resets only the receive window; a restarted remote app may start again at sequence 1.
 */
class PocEnvelopeSequencer {
    private val sendSeq = HashMap<PocStreamKey, Int>()
    private val lastSeq = HashMap<PocStreamKey, Int>()

    fun opened(peer: String, topic: PocStreamTopic) {
        lastSeq.remove(PocStreamKey(peer, topic))
    }

    fun next(peer: String, topic: PocStreamTopic): Int {
        val key = PocStreamKey(peer, topic)
        // Int overflow deliberately wraps like the proto uint32 on the wire.
        val next = (sendSeq[key] ?: 0) + 1
        sendSeq[key] = next
        return next
    }

    fun fresh(peer: String, topic: PocStreamTopic, envelope: Envelope): Boolean {
        val key = PocStreamKey(peer, topic)
        val last = lastSeq[key]
        // Same wrap-aware comparison as StreamHub: a uint32 delta in 1 until 2^31 is newer.
        if (last != null && (envelope.seq - last) <= 0) return false
        lastSeq[key] = envelope.seq
        return true
    }
}

/** Explicit per-(peer, topic) lifecycle state machine required by Stage 4. */
enum class PocTopicState {
    IDLE,
    CONNECTING,
    OPEN,
    CLOSING,
    BACKOFF,
}

class PocTopicStateMachine {
    private val states = HashMap<PocStreamKey, PocTopicState>()

    fun state(key: PocStreamKey): PocTopicState = states[key] ?: PocTopicState.IDLE

    fun canConnect(key: PocStreamKey): Boolean = when (state(key)) {
        PocTopicState.IDLE, PocTopicState.BACKOFF -> true
        PocTopicState.CONNECTING, PocTopicState.OPEN, PocTopicState.CLOSING -> false
    }

    fun beginConnect(key: PocStreamKey): Boolean {
        if (!canConnect(key)) return false
        states[key] = PocTopicState.CONNECTING
        return true
    }

    fun opened(key: PocStreamKey) {
        states[key] = PocTopicState.OPEN
    }

    fun beginClosing(key: PocStreamKey): Boolean {
        if (state(key) != PocTopicState.OPEN) return false
        states[key] = PocTopicState.CLOSING
        return true
    }

    fun connectFailed(key: PocStreamKey) {
        if (state(key) == PocTopicState.CONNECTING) {
            states[key] = PocTopicState.BACKOFF
        }
    }

    fun closed(key: PocStreamKey, willReconnect: Boolean) {
        states[key] = if (willReconnect) PocTopicState.BACKOFF else PocTopicState.IDLE
    }

    fun clear(key: PocStreamKey) {
        states.remove(key)
    }

    fun clearAll() {
        states.clear()
    }
}
