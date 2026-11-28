package com.ditto.runeraid.cocos

/** One opt-in rr_live fault for the physical Android recovery gate. */
data class PocRecoveryFault(val delayMs: Long, val mode: Mode) {
    enum class Mode(val wire: String, val scenario: String) {
        CLOSE("close", "clean-reconnect"),
        ABANDON("abandon", "ungraceful-disappearance"),
    }

    companion object {
        fun parse(spec: String?): PocRecoveryFault? {
            if (spec == null) return null
            val parts = spec.split(":")
            require(parts.size == 2) { "Expected <seconds>:close|abandon" }
            val seconds = parts[0].toDoubleOrNull()
            require(seconds != null && seconds.isFinite() && seconds in 0.0..30.0) {
                "Recovery delay must be between 0 and 30 seconds"
            }
            val mode = Mode.entries.firstOrNull { it.wire == parts[1] }
            requireNotNull(mode) { "Expected <seconds>:close|abandon" }
            return PocRecoveryFault((seconds * 1_000).toLong(), mode)
        }
    }
}

/**
 * The POC twin of production StreamHub's liveness policy, kept free of Ditto and Android for tests.
 * A peer silent on every topic for 3 s loses both streams. A known-pinging topic silent for 5 s, or
 * an accepted stream that never hears its first message, loses only that stream.
 */
class PocStreamLiveness(
    private val peerLimitMs: Long = PEER_SILENCE_MS,
    private val streamLimitMs: Long = STREAM_SILENCE_MS,
) {
    data class Verdict(val peers: List<String>, val streams: List<PocStreamKey>)

    private val lastHeard = HashMap<PocStreamKey, Long>()
    private val lastPeer = HashMap<String, Long>()
    private val pinging = HashSet<PocStreamKey>()
    private val unheardAccepted = HashSet<PocStreamKey>()

    fun opened(key: PocStreamKey, accepted: Boolean, atMs: Long) {
        lastHeard[key] = atMs
        lastPeer[key.peer] = atMs
        if (accepted) unheardAccepted += key else unheardAccepted -= key
    }

    fun heard(key: PocStreamKey, ping: Boolean, atMs: Long) {
        lastHeard[key] = atMs
        lastPeer[key.peer] = atMs
        unheardAccepted -= key
        if (ping) pinging += key
    }

    fun closed(key: PocStreamKey) {
        lastHeard.remove(key)
        unheardAccepted -= key
    }

    fun check(open: List<PocStreamKey>, atMs: Long): Verdict {
        val peers = open.map { it.peer }.distinct()
            .filter { peer -> atMs - (lastPeer[peer] ?: atMs) > peerLimitMs }
            .sorted()
        // SKILL-FINDING SF-016: close a quiet stream before reconnecting its (peer, topic).
        // SKILL-FINDING SF-017: an accepted stream with no first message can be a half-open orphan.
        val streams = open.filter { key ->
            key.peer !in peers && (key in pinging || key in unheardAccepted) &&
                atMs - (lastHeard[key] ?: atMs) > streamLimitMs
        }
        return Verdict(peers, streams)
    }

    companion object {
        const val PEER_SILENCE_MS = 3_000L
        const val STREAM_SILENCE_MS = 5_000L
    }
}

/** One opt-in blocking DQL fault injection for Stage 4 (`<afterSeconds>:<delayMs>` or `<delayMs>`). */
data class PocDqlFault(val afterMs: Long, val delayMs: Long) {
    companion object {
        fun parse(spec: String?): PocDqlFault? {
            if (spec.isNullOrBlank()) return null
            val parts = spec.trim().split(":")
            return when (parts.size) {
                1 -> {
                    val delay = parts[0].toLongOrNull()
                    require(delay != null && delay in 1L..30_000L) {
                        "DQL fault delayMs must be between 1 and 30000"
                    }
                    PocDqlFault(afterMs = 0L, delayMs = delay)
                }
                2 -> {
                    val afterS = parts[0].toDoubleOrNull()
                    val delay = parts[1].toLongOrNull()
                    require(afterS != null && afterS.isFinite() && afterS in 0.0..120.0) {
                        "DQL fault trigger delay must be between 0 and 120 seconds"
                    }
                    require(delay != null && delay in 1L..30_000L) {
                        "DQL fault delayMs must be between 1 and 30000"
                    }
                    PocDqlFault(afterMs = (afterS * 1_000).toLong(), delayMs = delay)
                }
                else -> throw IllegalArgumentException("Expected <afterSeconds>:<delayMs> or <delayMs>")
            }
        }
    }
}
