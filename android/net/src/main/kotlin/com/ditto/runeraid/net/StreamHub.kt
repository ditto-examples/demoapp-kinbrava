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
// - Ping every 1 s on rr_ctrl; a peer silent for 3 s has its streams closed.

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
    private val maxSize = HashMap<Key, Long>()
    private val sendSeq = HashMap<Key, Int>()
    private val lastSeq = HashMap<Key, Int>()
    private val received = HashMap<Key, Int>()
    private var receivedPerSec = HashMap<Key, Int>()
    private val lastSeen = HashMap<String, Long>()
    private val rtts = HashMap<String, ArrayDeque<Int>>()
    private var names = mapOf<String, String>()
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
                    val stream = candidate.open { msg -> inbound.trySend(Inbound(peer, topic, msg.payload())) }
                    register(stream, peer, topic)
                    scope.launch {
                        runCatching { stream.waitUntilClosed() }
                        unregister(stream, peer, topic)
                        note("${topic.wire} from ${shortName(peer)} closed")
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
        closeStreams { it.peer != peerKey }
    }

    fun disconnect() {
        val old = synchronized(lock) {
            connectTarget = null
            connectJobs.values.toList().also { connectJobs.clear() }
        }
        old.forEach { it.cancel() }
        closeStreams { true }
    }

    private suspend fun connectLoop(peer: String, topic: StreamTopic) {
        var backoff = 250L
        while (currentCoroutineContext().isActive) {
            try {
                // Launched from our own coroutine, never from a presence callback (data-streams skill).
                val stream = ditto.dataStreams.connect(
                    peer = peer,
                    topic = topic.wire,
                    reliability = topic.reliability,
                    timeoutMs = 4_000,
                ) { candidate ->
                    candidate.open { msg -> inbound.trySend(Inbound(peer, topic, msg.payload())) }
                }
                register(stream, peer, topic)
                helloProvider?.invoke(topic)?.let { send(it, peer, topic) }
                note("connected ${topic.wire} to ${shortName(peer)}")
                backoff = 250
                runCatching { stream.waitUntilClosed() }
                unregister(stream, peer, topic)
                note("${topic.wire} to ${shortName(peer)} closed")
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive() // a cancellation can arrive wrapped (kotlin-sdk skill)
                note("connect ${topic.wire} failed (retry in $backoff ms): ${e.message}")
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
            Triple(connectJobs.values.toList(), acceptors.toList(), streams.values.toList()).also {
                connectJobs.clear(); acceptors.clear(); streams.clear()
            }
        }
        // Order (kotlin-sdk data-streams.md, "Closing"): cancel jobs → streams → acceptors.
        jobs.forEach { it.cancel() }
        open.forEach { it.close() }
        accs.forEach { it.close() }
        inbound.close()
        scope.cancel()
    }

    // ---- Stream bookkeeping ----

    private fun register(stream: DittoStream, peer: String, topic: StreamTopic) {
        val key = Key(peer, topic)
        val limit = runCatching { stream.maxSendSize() }.getOrDefault(1024L)
        val previous = synchronized(lock) {
            if (closed) return stream.close()
            val old = streams.put(key, stream)
            maxSize[key] = limit
            lastSeq.remove(key) // a new stream may come from a restarted app with seq starting at 1
            lastSeen[peer] = SystemClock.elapsedRealtime()
            old
        }
        if (previous != null && previous !== stream) previous.close()
    }

    private fun unregister(stream: DittoStream, peer: String, topic: StreamTopic) {
        val key = Key(peer, topic)
        synchronized(lock) { if (streams[key] === stream) streams.remove(key) }
    }

    private fun closeStreams(match: (Key) -> Boolean) {
        val doomed = synchronized(lock) {
            val keys = streams.keys.filter(match)
            keys.mapNotNull { streams.remove(it) }
        }
        doomed.forEach { it.close() }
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
            ping != null -> send(Envelope(pong = Pong(client_time_ms = ping.client_time_ms)), item.peer, StreamTopic.CTRL)
            pong != null -> {
                val rtt = nowMs32() - pong.client_time_ms // Int wrap = uint32 difference
                val route = synchronized(lock) {
                    val q = rtts.getOrPut(item.peer) { ArrayDeque() }
                    q.addLast(rtt)
                    if (q.size > 60) q.removeFirst()
                    transports[item.peer].orEmpty()
                }
                rttLog?.append(item.peer, shortName(item.peer), rtt, route)
            }
            else -> _messages.tryEmit(HubMessage(item.peer, item.topic, envelope))
        }
    }

    // ---- Liveness, pings, metrics ----

    private fun everySecond() {
        val now = SystemClock.elapsedRealtime()
        val (ctrlPeers, silent) = synchronized(lock) {
            receivedPerSec = HashMap(received)
            received.clear()
            val connected = streams.keys.map { it.peer }.toSet()
            val silent = connected.filter { now - (lastSeen[it] ?: now) > SILENCE_LIMIT_MS }
            streams.keys.filter { it.topic == StreamTopic.CTRL }.map { it.peer } to silent
        }
        for (peer in silent) {
            note("${shortName(peer)} silent for 3 s, closing its streams")
            closeStreams { it.peer == peer } // a player's connect loop then reconnects
        }
        val ping = Envelope(ping = Ping(client_time_ms = nowMs32()))
        ctrlPeers.filter { it !in silent }.forEach { send(ping, it, StreamTopic.CTRL) }

        secondsRunning++
        if (secondsRunning % 5 == 0) printSummary()
    }

    /** One line per peer every 5 s, for logcat. */
    private fun printSummary() {
        val lines = synchronized(lock) {
            streams.keys.map { it.peer }.toSortedSet().map { peer ->
                val samples = rtts[peer]?.toList().orEmpty().takeLast(20)
                val median = samples.sorted().getOrNull(samples.size / 2)?.toString() ?: "—"
                val route = transports[peer].orEmpty().joinToString("+").ifEmpty { "routed" }
                "stats ${names[peer] ?: peer.take(8)}: rtt last ${samples.lastOrNull() ?: "—"} ms, median $median ms (n=${samples.size}), " +
                    "recv ctrl ${receivedPerSec[Key(peer, StreamTopic.CTRL)] ?: 0}/s live ${receivedPerSec[Key(peer, StreamTopic.LIVE)] ?: 0}/s, via $route"
            }
        }
        lines.forEach { Log.i(TAG, "hub(${role.name.lowercase()}): $it") }
    }

    private fun updatePresence(graph: DittoPresenceGraph) {
        val local = graph.localPeer
        val names = HashMap<String, String>()
        // The player's hero name from presence metadata (DittoService.setPlayer), else the device name.
        names[local.peerKey] = PlayerMetadata.name(local.peerMetadata) ?: local.deviceName
        graph.remotePeers.forEach { names[it.peerKey] = PlayerMetadata.name(it.peerMetadata) ?: it.deviceName }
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
                    deviceName = names[key] ?: key.take(8),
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

    fun shortName(peer: String): String = synchronized(lock) { names[peer] } ?: peer.take(8)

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
        const val PROTOCOL_VERSION = 1
        private const val SILENCE_LIMIT_MS = 3_000L

        /** Monotonic milliseconds truncated to 32 bits (Ping/Pong client_time_ms). */
        fun nowMs32(): Int = SystemClock.elapsedRealtime().toInt()
    }
}
