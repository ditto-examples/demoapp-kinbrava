@file:OptIn(com.ditto.kotlin.PreviewDataStreams::class)

package com.ditto.runeraid.net

import android.os.SystemClock
import android.util.Log
import com.ditto.kotlin.Ditto
import com.ditto.kotlin.DittoAcceptor
import com.ditto.kotlin.DittoPresenceGraph
import com.ditto.kotlin.DittoReliability
import com.ditto.kotlin.DittoStream
import com.ditto.kotlin.open
import com.ditto.runeraid.proto.Envelope
import com.ditto.runeraid.proto.Ping
import com.ditto.runeraid.proto.Pong
import com.ditto.runeraid.rules.PingRole
import com.ditto.runeraid.rules.PingTopic
import com.ditto.runeraid.rules.pingDue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

// StreamHub: the one place that touches the Data Streams preview API on Android
// (docs/07-prototype-plan.md, "The StreamHub interface"). Written from the Ditto data-streams
// skill and kotlin-sdk references/data-streams.md (5.2.0). Same behavior as the Swift
// apple/Packages/RRNet/Sources/RRNet/StreamHub.swift:
// - Host binds rr_ctrl (reliable) + rr_live (unreliable); player connects to the host on both,
//   one loop per topic, backoff 250 ms → 4 s.
// - The connecting side sends Hello first on each stream.
// - Receive callbacks only copy bytes into a channel; decoding happens on a coroutine.
// - Drop stale/duplicate seq per (peer, topic), wraparound-aware.
// - Ping every 1 s on every open stream (Pong on the same topic; RTT from rr_ctrl); an Arena hub's rr_ctrl every
//   250 ms for its first 5 s (PingCadence, for the countdown's clock-offset samples). A peer silent on every
//   topic for 3 s has all its streams closed. One stream is closed alone after 5 s if the peer pings on that
//   topic and it went quiet, or if we accepted it and never heard its Hello ([StreamLiveness]). Ditto refuses a
//   second stream on a (peer, topic) that still has one open (SF-016), and a connect that timed out can leave our
//   accepted end open (SF-017), so a half-open rr_live must be closed here or the phone's reconnects fail with
//   Rejected(ConnectionRejected) forever.

enum class StreamTopic(val wire: String, val reliability: DittoReliability) {
    CTRL("rr_ctrl", DittoReliability.Reliable),
    LIVE("rr_live", DittoReliability.Unreliable),
}

enum class HubRole { HOST, PLAYER, ARENA }

data class HubPeer(
    val peerKey: String,
    val deviceName: String,
    val openTopics: Set<StreamTopic>,
    val rttMs: Int?,
    val rttMedianMs: Int?,
    /** The last 60 round trips (one per second), oldest first, for the live graph. */
    val rttHistory: List<Int>,
    /** Direct Ditto connections between us and this peer. Empty = routed via another peer. */
    val transports: List<String>,
    val receivedPerSec: Map<StreamTopic, Int>,
)

data class MeshLink(val a: String, val b: String, val type: String)

/** A decoded message for the app (Ping/Pong are handled inside the hub). */
data class HubMessage(val peerKey: String, val topic: StreamTopic, val envelope: Envelope)

data class HubState(
    val peers: List<HubPeer> = emptyList(),
    val mesh: List<MeshLink> = emptyList(),
    val localName: String = "",
    val events: List<String> = emptyList(),
    val rttLogPath: String = "",
)

class StreamHub(
    private val ditto: Ditto,
    val role: HubRole,
    rttLogDir: File,
    parentScope: CoroutineScope,
) {
    private data class Key(val peer: String, val topic: StreamTopic)
    private class Inbound(val peer: String, val topic: StreamTopic, val data: ByteArray)

    /** Player: the Hello sent first on each new stream. */
    @Volatile var helloProvider: ((StreamTopic) -> Envelope)? = null

    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]) + Dispatchers.Default)
    private val lock = Any()
    // Guarded by `lock`.
    private val acceptors = mutableListOf<DittoAcceptor>()
    private val streams = HashMap<Key, DittoStream>()
    /** When each open stream was registered and when it was last Pinged (`SystemClock.elapsedRealtime()`), for [pingDue]. */
    private class PingClock(val openedAtMs: Long, var lastPingMs: Long)
    private val pingClock = HashMap<Key, PingClock>()
    private val maxSize = HashMap<Key, Long>()
    private val sendSeq = HashMap<Key, Int>()
    private val lastSeq = HashMap<Key, Int>()
    private val received = HashMap<Key, Int>()
    private var receivedPerSec = HashMap<Key, Int>()
    private val lastSeen = HashMap<String, Long>()
    private val liveness = StreamLiveness<StreamTopic>(SILENCE_LIMIT_MS, STREAM_SILENCE_LIMIT_MS)
    private val maxGapMs = HashMap<Key, Long>() // longest gap between messages per stream since the last stats line
    private val rtts = HashMap<String, ArrayDeque<Int>>()
    /** Each peer's monotonic clock minus mine, from rr_ctrl Pongs ([clockOffsetMs]). */
    private val clockOffsets = HashMap<String, com.ditto.runeraid.rules.ClockOffset>()
    private var names = mapOf<String, String>()
    /** Every name a peer has had in presence this session: a peer that just left presence keeps its hero name (twin of Swift). */
    private val knownNames = HashMap<String, String>()
    /** Each peer's device code (presence metadata `code`), for the stats records. */
    private var codes = mapOf<String, String>()
    private var transports = mapOf<String, List<String>>()
    private var mesh = listOf<MeshLink>()
    private val events = ArrayDeque<String>()
    private val connectJobs = HashMap<StreamTopic, Job>()
    private var connectTarget: String? = null
    private var closed = false
    private var secondsRunning = 0

    // The receive callback runs on the connection's driver thread: trySend and return.
    private val inbound = Channel<Inbound>(capacity = 1024, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val _messages = MutableSharedFlow<HubMessage>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val messages: SharedFlow<HubMessage> = _messages.asSharedFlow()

    private val localName = ditto.presence.graph.localPeer.deviceName
    private val rttLog = RttLog.create(rttLogDir, role.name.lowercase(), localName)
    private val _state = MutableStateFlow(HubState(localName = localName, rttLogPath = rttLog?.path ?: "(not writable)"))
    val state: StateFlow<HubState> = _state.asStateFlow()

    init {
        scope.launch { for (item in inbound) handle(item) }
        scope.launch {
            var tick = 0
            while (isActive) {
                delay(250)
                tick++
                if (tick % 4 == 0) everySecond()
                sendPings()
                publish()
            }
        }
        scope.launch {
            ditto.presence.observe().collect { graph -> updatePresence(graph) }
        }
    }

    // ---- Host ----

    /** Host: bind both topics. Throws if a topic is already bound. */
    fun bind() {
        for (topic in StreamTopic.entries) {
            val acceptor = ditto.dataStreams.bindTopic(topic.wire, topic.reliability) { candidate ->
                // Nothing may throw out of here: an unopened candidate times the connector out.
                try {
                    val peer = candidate.peerKeyString()
                    // Logged before open, so "callback never ran" can be told from "opened, then closed".
                    note("accept ${topic.wire} from ${shortName(peer)}: candidate")
                    val stream = candidate.open { msg -> take(peer, topic) { msg.payload() } }
                    val replaced = register(stream, peer, topic, accepted = true)
                    note("accept ${topic.wire} from ${shortName(peer)}: opened${if (replaced) ", closed the older one" else ""}")
                    scope.launch {
                        val status = closeStatus(stream)
                        unregister(stream, peer, topic)
                        note("${topic.wire} from ${shortName(peer)} closed: $status")
                    }
                } catch (t: Throwable) {
                    note("accept on ${topic.wire} failed: $t")
                }
            }
            synchronized(lock) { acceptors += acceptor }
        }
        note("bound ${StreamTopic.entries.joinToString(" + ") { it.wire }}")
    }

    // ---- Player ----

    /** Player: connect to [peerKey] on both topics and keep reconnecting until [disconnect]. */
    fun connect(peerKey: String) {
        val old: List<Job> = synchronized(lock) {
            if (connectTarget == peerKey) return
            connectTarget = peerKey
            val previous = connectJobs.values.toList()
            connectJobs.clear()
            for (topic in StreamTopic.entries) connectJobs[topic] = scope.launch { connectLoop(peerKey, topic) }
            previous
        }
        old.forEach { it.cancel() }
        closeStreams("connecting to another host") { it.peer != peerKey }
    }

    fun disconnect() {
        val old = synchronized(lock) {
            connectTarget = null
            connectJobs.values.toList().also { connectJobs.clear() }
        }
        old.forEach { it.cancel() }
        closeStreams("disconnect") { true }
    }

    private suspend fun connectLoop(peer: String, topic: StreamTopic) {
        var backoff = 250L
        var attempt = 0
        while (currentCoroutineContext().isActive) {
            attempt++
            try {
                note("connect ${topic.wire} to ${shortName(peer)}: attempt $attempt")
                val gate = TestGate() // --es dropLive …:abandon mutes a stream without closing it
                // Launched from our own coroutine, never from a presence callback (data-streams skill).
                val timeoutMs = takeTestTimeout(topic) ?: 4_000L
                if (timeoutMs != 4_000L) note("TEST dropLive: connect ${topic.wire} with a $timeoutMs ms handshake timeout")
                val stream = ditto.dataStreams.connect(
                    peer = peer,
                    topic = topic.wire,
                    reliability = topic.reliability,
                    timeoutMs = timeoutMs,
                ) { candidate ->
                    candidate.open { msg -> if (!gate.abandoned.get()) take(peer, topic) { msg.payload() } }
                }
                register(stream, peer, topic, accepted = false)
                helloProvider?.invoke(topic)?.let { send(it, peer, topic) }
                note("connected ${topic.wire} to ${shortName(peer)} (attempt $attempt)")
                backoff = 250
                attempt = 0
                val drop = scheduleTestDrop(stream, peer, topic, gate)
                val status = closeStatus(stream)
                if (drop != null && !gate.fired.get()) { drop.cancel(); synchronized(testDropLock) { testDropDone = false } } // re-arm
                if (gate.abandoned.get()) { note("abandoned ${topic.wire} to ${shortName(peer)} closed: $status"); return }
                unregister(stream, peer, topic)
                note("${topic.wire} to ${shortName(peer)} closed: $status")
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive() // a cancellation can arrive wrapped (kotlin-sdk skill)
                // `Rejected(InvalidTarget)`: Ditto has no route to that peer key (SF-019). Say whether presence has it, so
                // "the host is gone / a stale table" can be told from "the host is here but the stream won't open".
                val presenceNote = if (synchronized(lock) { names[peer] } == null) " [not in presence]" else ""
                note("connect ${topic.wire} failed (retry in $backoff ms): ${e.message}$presenceNote")
            }
            delay(backoff + Random.nextLong(0, backoff / 4 + 1))
            backoff = minOf(backoff * 2, 4_000)
        }
    }

    // ---- Sending ----

    /** Stamps the per-(peer, topic) seq and sends. Returns false if there's no open stream. */
    fun send(envelope: Envelope, peer: String, topic: StreamTopic): Boolean {
        val key = Key(peer, topic)
        val (stream, seq, limit) = synchronized(lock) {
            val s = streams[key] ?: return false
            val next = (sendSeq[key] ?: 0) + 1 // Int overflow wraps like proto uint32
            sendSeq[key] = next
            Triple(s, next, maxSize[key] ?: 1024L)
        }
        return try {
            val bytes = Envelope.ADAPTER.encode(envelope.copy(seq = seq))
            if (bytes.size > limit) {
                note("message of ${bytes.size} bytes exceeds maxSendSize $limit")
                false
            } else {
                stream.sendAndForget(bytes)
                true
            }
        } catch (t: Throwable) {
            note("send on ${topic.wire} failed: ${t.message}")
            false
        }
    }

    fun broadcast(envelope: Envelope, topic: StreamTopic) {
        val peers = synchronized(lock) { streams.keys.filter { it.topic == topic }.map { it.peer } }
        peers.forEach { send(envelope, it, topic) }
    }

    fun close() {
        val (jobs, accs, open) = synchronized(lock) {
            closed = true
            Triple(connectJobs.values.toList(), acceptors.toList(), streams.values.toList() + testAbandoned).also {
                connectJobs.clear(); acceptors.clear(); streams.clear(); pingClock.clear(); testAbandoned.clear()
            }
        }
        // Order (kotlin-sdk data-streams.md, "Closing"): cancel jobs → streams → acceptors.
        jobs.forEach { it.cancel() }
        open.forEach { it.close() }
        accs.forEach { it.close() }
        inbound.close()
        scope.cancel()
    }

    /**
     * A message from a stream's receive callback into the hub's queue.
     * SKILL-FINDING SF-021: `payload()` throws a fatal DittoException ("Resource … InternalDittoInbound is not active
     * … Current state is Stopped") when the stream was closed while the message was on its way; uncaught in the
     * callback it kills the app (seen 5 s after an Arena result, as the hub closed). A message for a closed stream
     * is dropped instead.
     */
    private fun take(peer: String, topic: StreamTopic, payload: () -> ByteArray) {
        val bytes = try {
            payload()
        } catch (t: Throwable) {
            Log.w(TAG, "hub(${role.name.lowercase()}): dropped a ${topic.wire} message from ${shortName(peer)} on a closed stream: ${t.message}")
            return
        }
        inbound.trySend(Inbound(peer, topic, bytes))
    }

    // ---- Stream bookkeeping ----

    /** Returns true when it replaced (and closed) an older stream for the same peer and topic. */
    private fun register(stream: DittoStream, peer: String, topic: StreamTopic, accepted: Boolean): Boolean {
        val key = Key(peer, topic)
        val limit = runCatching { stream.maxSendSize() }.getOrDefault(1024L)
        val previous = synchronized(lock) {
            if (closed) { stream.close(); return false }
            val old = streams.put(key, stream)
            val now = SystemClock.elapsedRealtime()
            liveness.opened(peer, topic, accepted, now)
            pingClock[key] = PingClock(now, now) // the first Ping is one interval after the stream opens
            maxSize[key] = limit
            lastSeq.remove(key) // a new stream may come from a restarted app with seq starting at 1
            lastSeen[peer] = SystemClock.elapsedRealtime()
            old
        }
        if (previous != null && previous !== stream) { previous.close(); return true }
        return false
    }

    private fun unregister(stream: DittoStream, peer: String, topic: StreamTopic) {
        val key = Key(peer, topic)
        synchronized(lock) {
            if (streams[key] === stream) { streams.remove(key); pingClock.remove(key); liveness.closed(peer, topic) }
        }
    }

    /** How a stream ended, for the log: `ClosedByRemote`, `ClosedByLocal`, or the error. */
    private suspend fun closeStatus(stream: DittoStream): String =
        try { "${stream.waitUntilClosed()}" } catch (c: CancellationException) { throw c } catch (t: Throwable) { "error ${t.message}" }

    private fun closeStreams(why: String, match: (Key) -> Boolean) {
        val doomed = synchronized(lock) {
            val keys = streams.keys.filter(match)
            keys.mapNotNull { k -> streams.remove(k)?.let { pingClock.remove(k); liveness.closed(k.peer, k.topic); k to it } }
        }
        for ((key, stream) in doomed) {
            note("closing ${key.topic.wire} with ${shortName(key.peer)}: $why")
            stream.close()
        }
    }

    // ---- Test switch: drop one stream (--es dropLive <s>:close|abandon|dup|orphan) ----

    /** Test switch state for one connected stream (--es dropLive). */
    private class TestGate {
        val abandoned = java.util.concurrent.atomic.AtomicBoolean(false)
        val fired = java.util.concurrent.atomic.AtomicBoolean(false)
    }

    private var testShortConnects = 0 // guarded by `lock`; --es dropLive …:orphan

    /** `orphan`: the next few rr_live connects use a handshake timeout far below the round trip. */
    private fun takeTestTimeout(topic: StreamTopic): Long? = synchronized(lock) {
        if (topic != StreamTopic.LIVE || testShortConnects <= 0) null else { testShortConnects--; 25L }
    }

    private val testAbandoned = mutableListOf<DittoStream>() // guarded by `lock`; closed by close()

    private fun scheduleTestDrop(stream: DittoStream, peer: String, topic: StreamTopic, gate: TestGate): Job? {
        if (role != HubRole.PLAYER || topic != StreamTopic.LIVE) return null
        val drop = testDrop ?: return null
        synchronized(testDropLock) { if (testDropDone) return null; testDropDone = true }
        return scope.launch {
            delay((drop.first * 1000).toLong())
            gate.fired.set(true)
            if (drop.second == "close") {
                note("TEST dropLive: closing this phone's rr_live (rr_ctrl stays up)")
                stream.close()
            } else if (drop.second == "orphan") {
                note("TEST dropLive: closing this phone's rr_live; the next rr_live connects time out after 25 ms")
                synchronized(lock) { testShortConnects = 3 }
                stream.close()
            } else if (drop.second == "abandon") {
                note("TEST dropLive: abandoning this phone's rr_live without closing it (rr_ctrl stays up)")
                gate.abandoned.set(true)
                unregister(stream, peer, topic)
                synchronized(lock) {
                    testAbandoned += stream
                    if (connectTarget == peer) connectJobs[topic] = scope.launch { connectLoop(peer, topic) }
                }
            } else {
                note("TEST dropLive: second rr_live connect while the first is open")
                try {
                    val extra = ditto.dataStreams.connect(peer = peer, topic = topic.wire, reliability = topic.reliability, timeoutMs = 4_000) { it.open() }
                    note("TEST dropLive: second rr_live opened")
                    delay(2_000)
                    extra.close()
                } catch (c: CancellationException) {
                    throw c
                } catch (e: Exception) {
                    note("TEST dropLive: second rr_live failed: ${e.message}")
                }
            }
        }
    }

    // ---- Receiving ----

    private fun handle(item: Inbound) {
        val envelope = try {
            Envelope.ADAPTER.decode(item.data)
        } catch (t: Throwable) {
            note("undecodable ${item.data.size}-byte message on ${item.topic.wire}")
            return
        }
        val key = Key(item.peer, item.topic)
        val fresh = synchronized(lock) {
            lastSeen[item.peer] = SystemClock.elapsedRealtime()
            val now = SystemClock.elapsedRealtime()
            liveness.quietMs(item.peer, item.topic, now)?.let { gap -> maxGapMs[key] = maxOf(maxGapMs[key] ?: 0L, gap) }
            liveness.heard(item.peer, item.topic, ping = envelope.ping != null, atMs = now)
            val last = lastSeq[key]
            // Wraparound-aware: (seq - last) as uint32 in 1 until 2^31 counts as newer.
            if (last != null && (envelope.seq - last) <= 0) {
                false
            } else {
                lastSeq[key] = envelope.seq
                received[key] = (received[key] ?: 0) + 1
                true
            }
        }
        if (!fresh) return

        val ping = envelope.ping
        val pong = envelope.pong
        when {
            // Pong on the same topic: keeps that stream's liveness fresh both ways.
            ping != null -> send(Envelope(pong = Pong(client_time_ms = ping.client_time_ms, responder_time_ms = monotonicMs())), item.peer, item.topic)
            pong != null -> {
                if (item.topic != StreamTopic.CTRL) return // RTT (graph, CSV) is measured on rr_ctrl only
                val rtt = nowMs32() - pong.client_time_ms // Int wrap = uint32 difference
                val route = synchronized(lock) {
                    val q = rtts.getOrPut(item.peer) { ArrayDeque() }
                    q.addLast(rtt)
                    if (q.size > 60) q.removeFirst()
                    if (pong.responder_time_ms != 0L) {
                        clockOffsets.getOrPut(item.peer) { com.ditto.runeraid.rules.ClockOffset() }.add(monotonicMs(), rtt, pong.responder_time_ms)
                    }
                    transports[item.peer].orEmpty()
                }
                rttLog?.append(item.peer, shortName(item.peer), rtt, route)
            }
            else -> _messages.tryEmit(HubMessage(item.peer, item.topic, envelope))
        }
    }

    /**
     * [peer]'s [monotonicMs] minus mine, measured from rr_ctrl Pongs (the shortest recent round trip); null before the
     * first Pong. The Arena's match clock: the phone with the larger peer key adds it to its own clock (ArenaClient).
     */
    fun clockOffsetMs(peer: String): Long? = synchronized(lock) { clockOffsets[peer]?.offsetMs }

    // ---- Liveness, pings, metrics ----

    private fun everySecond() {
        val verdict = synchronized(lock) {
            receivedPerSec = HashMap(received)
            received.clear()
            liveness.check(streams.keys.map { StreamLiveness.Stream(it.peer, it.topic) }, SystemClock.elapsedRealtime())
        }
        for (peer in verdict.peers) {
            note("${shortName(peer)} silent for 3 s, closing its streams")
            closeStreams("peer silent for 3 s") { it.peer == peer } // a player's connect loop then reconnects
        }
        // SKILL-FINDING SF-016: Ditto refuses a new stream while a half-open one stays open; close quiet streams ourselves.
        // SKILL-FINDING SF-017: a connect that timed out (HandshakeTimedOut) can leave our accepted end open; StreamLiveness closes an accepted stream that never hears its Hello.
        for (quiet in verdict.streams) {
            // Half-open: the other side's end of this stream is gone, but the peer still talks on the other topic.
            note("${quiet.topic.wire} from ${shortName(quiet.peer)} silent for ${STREAM_SILENCE_LIMIT_MS / 1000} s while the peer is still up, closing it")
            closeStreams("stream silent for ${STREAM_SILENCE_LIMIT_MS / 1000} s") { it.peer == quiet.peer && it.topic == quiet.topic }
        }
        secondsRunning++
        if (secondsRunning % 5 == 0) printSummary()
    }

    /**
     * Every 250 ms tick: Ping each open stream that is due ([pingDue]). 1 s per stream, except an Arena hub's `rr_ctrl`,
     * which gets 250 ms for its first 5 s so the 3 s countdown has about 12 clock-offset samples, not 3. Streams that
     * everySecond just closed are already out of `streams`, so they get no Ping. Liveness is unchanged: it still runs
     * once a second, and a Ping only ever makes a peer more recently heard. Twin: `StreamHub.sendPings` (Swift).
     */
    private fun sendPings() {
        val now = SystemClock.elapsedRealtime()
        val pingRole = when (role) { HubRole.HOST -> PingRole.HOST; HubRole.PLAYER -> PingRole.PLAYER; HubRole.ARENA -> PingRole.ARENA }
        val due = synchronized(lock) {
            streams.keys.filter { key ->
                val clock = pingClock[key] ?: return@filter false
                val topic = if (key.topic == StreamTopic.CTRL) PingTopic.CTRL else PingTopic.LIVE
                pingDue(pingRole, topic, now, clock.openedAtMs, clock.lastPingMs).also { if (it) clock.lastPingMs = now }
            }
        }
        if (due.isEmpty()) return
        val ping = Envelope(ping = Ping(client_time_ms = nowMs32()))
        due.forEach { send(ping, it.peer, it.topic) }
    }

    /** One line per peer every 5 s, for logcat. */
    private fun printSummary() {
        val lines = synchronized(lock) {
            streams.keys.map { it.peer }.toSortedSet().map { peer ->
                val samples = rtts[peer]?.toList().orEmpty().takeLast(20)
                val median = samples.sorted().getOrNull(samples.size / 2)?.toString() ?: "—"
                val route = transports[peer].orEmpty().joinToString("+").ifEmpty { "routed" }
                val open = StreamTopic.entries.filter { streams.containsKey(Key(peer, it)) }.joinToString("+") { it.wire }
                val now = SystemClock.elapsedRealtime()
                // Longest gap between two messages (or since the last one) per stream in these 5 s: picks the silence limits.
                val gaps = StreamTopic.entries.filter { streams.containsKey(Key(peer, it)) }.joinToString(" ") { topic ->
                    val gap = maxOf(maxGapMs[Key(peer, topic)] ?: 0L, liveness.quietMs(peer, topic, now) ?: 0L)
                    "${if (topic == StreamTopic.CTRL) "ctrl" else "live"} $gap"
                }
                "stats ${names[peer] ?: shortKey(peer)} [${shortKey(peer)}] streams $open: rtt last ${samples.lastOrNull() ?: "—"} ms, median $median ms (n=${samples.size}), " +
                    "recv ctrl ${receivedPerSec[Key(peer, StreamTopic.CTRL)] ?: 0}/s live ${receivedPerSec[Key(peer, StreamTopic.LIVE)] ?: 0}/s, max gap ms $gaps, via $route"
            }
        }
        synchronized(lock) { maxGapMs.clear() }
        lines.forEach { Log.i(TAG, "hub(${role.name.lowercase()}): $it") }
    }

    private fun updatePresence(graph: DittoPresenceGraph) {
        val local = graph.localPeer
        val names = HashMap<String, String>()
        // The player's hero name from presence metadata (DittoService.setPlayer), else the device name.
        names[local.peerKey] = PlayerMetadata.name(local.peerMetadata) ?: local.deviceName
        graph.remotePeers.forEach { names[it.peerKey] = PlayerMetadata.name(it.peerMetadata) ?: it.deviceName }
        val codes = graph.remotePeers.mapNotNull { p ->
            if ("code" in p.peerMetadata.keys) p.peerMetadata["code"].stringOrNull?.let { p.peerKey to it } else null
        }.toMap()
        val direct = HashMap<String, MutableSet<String>>()
        for (c in local.connections) {
            val other = if (c.peer1 == local.peerKey) c.peer2 else c.peer1
            direct.getOrPut(other) { sortedSetOf() } += c.connectionType.name
        }
        val links = (listOf(local) + graph.remotePeers)
            .flatMap { it.connections }
            .distinctBy { it.id }
            .map { MeshLink(names[it.peer1] ?: it.peer1.take(8), names[it.peer2] ?: it.peer2.take(8), it.connectionType.name) }
            .sortedWith(compareBy({ it.a }, { it.b }, { it.type }))
        synchronized(lock) {
            this.names = names
            this.knownNames.putAll(names)
            this.codes = codes
            this.transports = direct.mapValues { it.value.toList() }
            this.mesh = links
        }
    }

    private fun publish() {
        val now = SystemClock.elapsedRealtime()
        val snapshot = synchronized(lock) {
            val keys = streams.keys.map { it.peer }.toSet() + lastSeen.filter { now - it.value < 30_000 }.keys
            val peers = keys.sorted().map { key ->
                val history = rtts[key]?.toList().orEmpty()
                val samples = history.takeLast(20)
                HubPeer(
                    peerKey = key,
                    deviceName = names[key] ?: knownNames[key] ?: key.take(8),
                    openTopics = StreamTopic.entries.filter { streams.containsKey(Key(key, it)) }.toSet(),
                    rttMs = samples.lastOrNull(),
                    rttMedianMs = samples.sorted().getOrNull(samples.size / 2),
                    rttHistory = history,
                    transports = transports[key].orEmpty(),
                    receivedPerSec = StreamTopic.entries.associateWith { receivedPerSec[Key(key, it)] ?: 0 },
                )
            }
            _state.value.copy(peers = peers, mesh = mesh, events = events.toList())
        }
        if (snapshot != _state.value) _state.value = snapshot
    }

    // ---- Helpers ----

    /** The peer's device code from its presence metadata (`code`), if it sent one. */
    fun deviceCode(peer: String): String? = synchronized(lock) { codes[peer] }

    fun shortName(peer: String): String = synchronized(lock) { names[peer] ?: knownNames[peer] } ?: shortKey(peer)

    /**
     * A peer key for the log: its first 17 characters, as Ditto logs it (`ditto.peer.key.prefix`). The first 8
     * (`pkAocCgk`) are the same for every peer, so they can't tell the iPad from a gone host.
     */
    private fun shortKey(key: String): String = key.take(17)

    private fun note(text: String) {
        Log.i(TAG, "hub(${role.name.lowercase()}): $text")
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        synchronized(lock) {
            events.addLast("$stamp $text")
            while (events.size > 12) events.removeFirst()
        }
    }

    companion object {
        const val TAG = "RuneRaid"
        /**
         * 4: themed runs (castle Wing values, castle monster and Blood Tithe wire ids old builds don't know).
         * 5: room results (RoomResults / ContinueRoom): an older phone never continues, so every room would wait out the timeout for it.
         * 6: the Greenmaw jungle (Normal): jungle Wing values, jungle monster and Thunder Rush wire ids old builds don't know.
         * 7: Ditto Office (hidden run): the Office Cubes Wing, Adam Fish (362) and his moves 708–711 (a new heal kind), which an
         *    older phone can't name, warn about or draw; PhaseChange.special_run.
         * 8: the Arena's kill order: ArenaCast.hlc and ArenaKo.hlc (a phone without them can't settle a double knockout the
         *    same way as its opponent) and Pong.responder_time_ms (the clock offset behind the stamps).
         * 9: the Arena's agreed start: ArenaStart (one start and one time-out for both heroes); an older phone would
         *    never send or understand it. Arena phones also write `protocol` in their `arenaMatches` players entry.
         * 10: PvP Tournament matches (Tourney* messages 50–58).
         * 11: PvP Tournament watching (TOURNEY_ROLE_SPECTATOR, TourneyHello.watch, TourneyWelcome.full).
         * 12: PvP Tournament 2v2 (TourneySeat.team, TourneyWelcome.team, TourneyOutcome.winner_team, TourneyHeroState.guarded, TourneyAssist, TourneyHit.aimed_slot).
         */
        const val PROTOCOL_VERSION = 12
        private const val SILENCE_LIMIT_MS = 3_000L
        /**
         * One stream quiet while its peer still talks on the other topic ([StreamLiveness]). 5 s = 4 lost Pings in a
         * row; the longest gap measured on any stream in a Bluetooth-only Normal raid was 1.1 s (2026-11-20).
         */
        private const val STREAM_SILENCE_LIMIT_MS = 5_000L

        /**
         * Test runs (`--es dropLive <s>:close|abandon|dup`, player only), once per launch, `<s>` seconds after rr_live
         * connects; rr_ctrl is never touched. `close` closes this phone's rr_live (a clean close the host sees);
         * `abandon` makes the phone forget its rr_live without closing it (it ignores what arrives and reconnects),
         * leaving the host a half-open stream, like a close the host never hears about; `dup` opens a second rr_live
         * to the same host while the first is open, logs the result and closes it; `orphan` closes the phone's rr_live
         * and gives the next 3 rr_live connects a 25 ms handshake timeout (the phone gives up after the host may have
         * opened: the half-open end of SF-017). Same as Swift `RR_DROP_LIVE`.
         */
        @Volatile var testDrop: Pair<Double, String>? = null
            private set
        private val testDropLock = Any()
        private var testDropDone = false

        fun setTestDrop(spec: String?) {
            val parts = spec?.split(":") ?: run { testDrop = null; return }
            val seconds = parts.getOrNull(0)?.toDoubleOrNull()
            val mode = parts.getOrNull(1)
            testDrop = if (parts.size == 2 && seconds != null && mode != null && mode in setOf("close", "abandon", "dup", "orphan")) seconds to mode else null
            synchronized(testDropLock) { testDropDone = false }
        }

        /** Monotonic milliseconds truncated to 32 bits (Ping/Pong client_time_ms). */
        fun nowMs32(): Int = SystemClock.elapsedRealtime().toInt()

        /** This device's monotonic clock in ms (Pong.responder_time_ms, [clockOffsetMs]). */
        fun monotonicMs(): Long = SystemClock.elapsedRealtime()
    }
}
