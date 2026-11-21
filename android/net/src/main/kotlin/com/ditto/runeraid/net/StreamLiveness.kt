package com.ditto.runeraid.net

/**
 * StreamHub's silence rules, kept free of Ditto and Android so they can be unit tested (Swift twin: RRFormat
 * `StreamLiveness`).
 *
 * Ditto refuses a new stream on a (peer, topic) that still has one open (SF-016), so a stream whose other end is
 * gone must be closed by the app, or every reconnect on that topic fails with `Rejected(ConnectionRejected)`.
 * - **Peer rule** ([peerLimitMs]): a peer that has sent nothing on any topic for longer than the limit is silent;
 *   the hub closes all its streams.
 * - **Pinging rule** ([streamLimitMs]): both hubs ping every open stream once a second. Once a peer has pinged on a
 *   topic, that is remembered for the (peer, topic), across reopens. A stream on such a topic that gets nothing for
 *   longer than the limit (counted from its last message, or from its opening) is closed alone, even while the peer
 *   still talks on the other topic.
 * - **Accepted rule** ([streamLimitMs]): every build sends a Hello first on each stream it connects. A stream this
 *   side *accepted* that hears nothing at all within the limit is closed alone: it is the half-open end left when
 *   the connector's handshake timed out after this side had opened it (SF-017).
 * - A stream this side connected, or an accepted one that got its Hello from a peer that never pings (an older
 *   build), is never closed alone.
 * Not thread-safe: StreamHub calls it under its lock.
 */
class StreamLiveness<T>(val peerLimitMs: Long, val streamLimitMs: Long) {
    data class Stream<T>(val peer: String, val topic: T)

    /** [peers]: silent on every topic, close all their streams. [streams]: silent alone, close just these. */
    data class Verdict<T>(val peers: List<String>, val streams: List<Stream<T>>)

    private val lastHeard = HashMap<Stream<T>, Long>() // last message, or the opening
    private val lastPeer = HashMap<String, Long>()
    private val pinging = HashSet<Stream<T>>() // sticky across reopens
    private val unheardAccepted = HashSet<Stream<T>>() // accepted, nothing heard since opening

    /** A new stream ([accepted]: this side bound the topic and opened the peer's candidate). */
    fun opened(peer: String, topic: T, accepted: Boolean, atMs: Long) {
        val key = Stream(peer, topic)
        lastHeard[key] = atMs
        lastPeer[peer] = atMs
        if (accepted) unheardAccepted += key else unheardAccepted -= key
    }

    /** Any message arrived ([ping]: it was a Ping). */
    fun heard(peer: String, topic: T, ping: Boolean, atMs: Long) {
        val key = Stream(peer, topic)
        lastHeard[key] = atMs
        lastPeer[peer] = atMs
        unheardAccepted -= key
        if (ping) pinging += key
    }

    fun closed(peer: String, topic: T) {
        val key = Stream(peer, topic)
        lastHeard.remove(key)
        unheardAccepted -= key
    }

    /** Milliseconds since the stream's last message (or its opening); null if it isn't open. */
    fun quietMs(peer: String, topic: T, atMs: Long): Long? = lastHeard[Stream(peer, topic)]?.let { atMs - it }

    fun check(open: List<Stream<T>>, atMs: Long): Verdict<T> {
        val peers = mutableListOf<String>()
        for (s in open) if (s.peer !in peers && atMs - (lastPeer[s.peer] ?: atMs) > peerLimitMs) peers += s.peer
        val streams = mutableListOf<Stream<T>>()
        for (s in open) {
            if (s.peer in peers || s in streams) continue
            if (s !in pinging && s !in unheardAccepted) continue
            if (atMs - (lastHeard[s] ?: atMs) > streamLimitMs) streams += s
        }
        return Verdict(peers.sorted(), streams)
    }
}
