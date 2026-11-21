package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * StreamHub's silence rules ([StreamLiveness]):
 * - a peer silent on every topic loses all its streams (peer limit);
 * - a stream the peer pings on (remembered per peer and topic, across reopens) that goes quiet loses only that
 *   stream, even while rr_ctrl stays busy (stream limit);
 * - a stream this side accepted that hears nothing at all (no Hello) loses only that stream: the half-open rr_live
 *   left on the host when the phone's connect timed out after the host had opened it (SF-017);
 * - a stream this side connected, or an accepted one that got its Hello from a peer that never pings (an older
 *   build), is never closed alone.
 * Twin of RRFormat's `StreamLivenessTests`.
 */
class StreamLivenessTest {
    private enum class T { CTRL, LIVE }
    private val both = listOf(StreamLiveness.Stream("p", T.CTRL), StreamLiveness.Stream("p", T.LIVE))
    private val none = StreamLiveness.Verdict<T>(emptyList(), emptyList())
    private val liveOnly = StreamLiveness.Verdict(emptyList(), listOf(StreamLiveness.Stream("p", T.LIVE)))

    /** Peer limit 3 s, stream limit 5 s. */
    private fun opened(accepted: Boolean = true) = StreamLiveness<T>(peerLimitMs = 3_000, streamLimitMs = 5_000).apply {
        opened("p", T.CTRL, accepted, 0)
        opened("p", T.LIVE, accepted, 0)
    }

    private fun StreamLiveness<T>.ctrlBusy(until: Long) {
        for (t in 0L..until step 1_000) heard("p", T.CTRL, ping = true, atMs = t)
    }

    @Test
    fun aPeerSilentOnEveryTopicLosesAllItsStreams() {
        val l = opened()
        assertEquals(none, l.check(both, 3_000))
        assertEquals(StreamLiveness.Verdict(listOf("p"), emptyList()), l.check(both, 3_001))
    }

    @Test
    fun aLiveStreamThatStopsPingingClosesAloneWhileCtrlStaysUp() {
        val l = opened()
        l.heard("p", T.LIVE, ping = true, atMs = 1_000)
        l.ctrlBusy(10_000)
        assertEquals(none, l.check(both, 6_000))
        assertEquals(liveOnly, l.check(both, 6_001))
        assertEquals(liveOnly, l.check(both, 10_000))
    }

    @Test
    fun anAcceptedStreamThatNeverHearsAnythingClosesAlone() {
        // C1: the phone's rr_live connect timed out after the host opened it; the phone never had the stream,
        // so no Hello and no Ping ever arrive on the host's half while rr_ctrl stays busy.
        val l = opened()
        l.ctrlBusy(10_000)
        assertEquals(none, l.check(both, 5_000))
        assertEquals(liveOnly, l.check(both, 5_001))
    }

    @Test
    fun aConnectedStreamThatHearsNothingIsLeftAlone() {
        // An older host sends nothing on rr_live in the lobby; the phone must not drop it.
        val l = opened(accepted = false)
        l.ctrlBusy(30_000)
        assertEquals(none, l.check(both, 30_000))
    }

    @Test
    fun anAcceptedStreamFromAnOlderBuildIsLeftAloneOnceItSaidHello() {
        // An older build pings on rr_ctrl only: its rr_live sends a Hello and then may stay quiet.
        val l = opened()
        l.heard("p", T.LIVE, ping = false, atMs = 500)
        l.ctrlBusy(20_000)
        assertEquals(none, l.check(both, 20_000))
    }

    @Test
    fun anyMessageOnLiveKeepsItAlive() {
        val l = opened()
        l.heard("p", T.LIVE, ping = true, atMs = 1_000)
        for (t in 1_000L..10_000L step 100) {
            l.heard("p", T.CTRL, ping = false, atMs = t)
            l.heard("p", T.LIVE, ping = false, atMs = t) // State at 10 Hz
        }
        assertEquals(none, l.check(both, 10_000))
    }

    @Test
    fun aPeerThatPingedIsTimedOnAReopenedStreamFromItsOpening() {
        // Pinging is remembered per (peer, topic), so a reopened connected stream is timed from the start.
        val l = opened(accepted = false)
        l.heard("p", T.LIVE, ping = true, atMs = 1_000)
        l.ctrlBusy(7_000)
        l.closed("p", T.LIVE)
        l.opened("p", T.LIVE, accepted = false, atMs = 8_000)
        for (t in 8_000L..14_000L step 1_000) l.heard("p", T.CTRL, ping = true, atMs = t)
        assertEquals(none, l.check(both, 13_000))
        assertEquals(liveOnly, l.check(both, 13_001))
    }

    @Test
    fun aSilentPeerIsReportedOnceNotAlsoPerStream() {
        val l = opened()
        l.heard("p", T.LIVE, ping = true, atMs = 500)
        assertEquals(StreamLiveness.Verdict(listOf("p"), emptyList()), l.check(both, 9_000))
    }

    @Test
    fun onlyOpenStreamsAreChecked() {
        val l = opened()
        l.heard("p", T.LIVE, ping = true, atMs = 500)
        l.ctrlBusy(9_000)
        assertEquals(none, l.check(listOf(StreamLiveness.Stream("p", T.CTRL)), 9_000))
        assertEquals(none, l.check(emptyList(), 60_000))
    }

    @Test
    fun quietTimeIsTheGapSinceTheLastMessage() {
        val l = opened()
        l.heard("p", T.LIVE, ping = true, atMs = 1_200)
        assertEquals(2_800L, l.quietMs("p", T.LIVE, 4_000))
        assertNull(l.quietMs("q", T.LIVE, 4_000))
    }
}
