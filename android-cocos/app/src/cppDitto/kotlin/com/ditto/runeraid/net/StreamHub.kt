@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.ditto.runeraid.net

import android.os.SystemClock
import android.util.Log
import com.ditto.runeraid.cocos.NativeDitto
import com.ditto.runeraid.proto.Envelope
import com.ditto.runeraid.proto.Ping
import com.ditto.runeraid.proto.Pong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * C++ Ditto Data Streams hub: exact behavioral twin of `android/net`'s `StreamHub`,
 * scoped by a unique [hubId] on [NativeDitto].
 */
class StreamHub(
    private val ditto: NativeDittoHandle,
    val role: HubRole,
    rttLogDir: File,
    parentScope: CoroutineScope,
) {
    private data class Key(val peer: String, val topic: StreamTopic)
    private data class ActiveStream(val generation: Long, val maxSize: Long)
    private class Inbound(val peer: String, val topic: StreamTopic, val data: ByteArray)

    /** Player: the Hello sent first on each new stream. */
    @Volatile var helloProvider: ((StreamTopic) -> Envelope)? = null

    private val hubId = nextHubId.getAndIncrement()
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]) + Dispatchers.Default)
    private val lock = Any()

    // Guarded by `lock`.
    private val streams = HashMap<Key, ActiveStream>()
    private val outboundConnecting = HashSet<Key>()
    private val lastOpenedGeneration = HashMap<Key, Long>()
    private val sendSeq = HashMap<Key, Int>()
    private val lastSeq = HashMap<Key, Int>()
    private val received = HashMap<Key, Int>()
    private var receivedPerSec = HashMap<Key, Int>()
    private val lastSeen = HashMap<String, Long>()
    private val liveness = StreamLiveness<StreamTopic>(SILENCE_LIMIT_MS, STREAM_SILENCE_LIMIT_MS)
    private val maxGapMs = HashMap<Key, Long>()
    private val rtts = HashMap<String, ArrayDeque<Int>>()
    private val clockOffsets = HashMap<String, com.ditto.runeraid.rules.ClockOffset>()
    private var names = mapOf<String, String>()
    private var codes = mapOf<String, String>()
    private var transports = mapOf<String, List<String>>()
    private var mesh = listOf<MeshLink>()
    private val events = ArrayDeque<String>()
    private val connectJobs = HashMap<StreamTopic, Job>()
    private var connectTarget: String? = null
    private var closed = false
    private var secondsRunning = 0

    // Concurrent tracking across native stream threads and connect coroutines.
    private val closeWaiters = ConcurrentHashMap<Long, CompletableDeferred<Int>>()
    private val acceptedGenerations = ConcurrentHashMap.newKeySet<Long>()
    private val abandonedGenerations = ConcurrentHashMap.newKeySet<Long>()

    private val inbound = Channel<Inbound>(capacity = 1024, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val _messages = MutableSharedFlow<HubMessage>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val messages: SharedFlow<HubMessage> = _messages.asSharedFlow()

    private val localName = ditto.localDeviceName
    private val rttLog = RttLog.create(rttLogDir, role.name.lowercase(), localName)
    private val _state = MutableStateFlow(HubState(localName = localName, rttLogPath = rttLog?.path ?: "(not writable)"))
    val state: StateFlow<HubState> = _state.asStateFlow()

    private val streamListener = object : NativeDitto.StreamListener {
        override fun onStreamOpen(peer: String, topic: String, generation: Long) {
            val t = topicByWire(topic) ?: return
            val key = Key(peer, t)
            closeWaiters.putIfAbsent(generation, CompletableDeferred())
            var accepted = false
            var replaced = false
            synchronized(lock) {
                if (closed) {
                    NativeDitto.closeStream(peer, t.wire, generation)
                    return
                }
                accepted = !outboundConnecting.contains(key)
                if (accepted) acceptedGenerations.add(generation)
                val defaultLimit = if (t == StreamTopic.CTRL) 65_536L else 1_024L
                val old = streams.put(key, ActiveStream(generation, defaultLimit))
                lastOpenedGeneration[key] = generation
                replaced = old != null && old.generation != generation
                liveness.opened(peer, t, accepted, SystemClock.elapsedRealtime())
                lastSeq.remove(key)
                lastSeen[peer] = SystemClock.elapsedRealtime()
            }
            if (accepted) {
                note("accept ${t.wire} from ${shortName(peer)}: opened${if (replaced) ", closed the older one" else ""}")
            }
        }

        override fun onStreamMessage(peer: String, topic: String, generation: Long, payload: ByteArray) {
            val t = topicByWire(topic) ?: return
            if (generation in abandonedGenerations) return
            val key = Key(peer, t)
            val currentGen = synchronized(lock) {
                if (closed) return
                streams[key]?.generation
            }
            if (currentGen != null && generation < currentGen) return
            inbound.trySend(Inbound(peer, t, payload))
        }

        override fun onStreamClosed(peer: String, topic: String, generation: Long, status: Int) {
            abandonedGenerations.remove(generation)
            val t = topicByWire(topic) ?: return
            val waiter = closeWaiters[generation]
            waiter?.complete(status)
            val wasAccepted = acceptedGenerations.remove(generation)
            if (wasAccepted) {
                unregister(generation, peer, t)
                closeWaiters.remove(generation)
                note("${t.wire} from ${shortName(peer)} closed: ${statusText(status)}")
            }
        }
    }

    private val presenceListener = NativeDitto.PresenceListener { json ->
        scope.launch(Dispatchers.Default) {
            updatePresenceFromJson(json)
        }
    }

    init {
        NativeDitto.setStreamListener(hubId, streamListener)
        NativeDitto.addPresenceListener(presenceListener)
        runCatching { NativeDitto.presenceGraphJson() }.getOrNull()?.let { updatePresenceFromJson(it) }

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
    }

    // ---- Host ----

    /** Host: bind both topics. Throws if a topic is already bound. */
    fun bind() {
        for (topic in StreamTopic.entries) {
            NativeDitto.bindStream(hubId, topic.wire, topic.reliable)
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
        val key = Key(peer, topic)
        while (currentCoroutineContext().isActive) {
            attempt++
            try {
                note("connect ${topic.wire} to ${shortName(peer)}: attempt $attempt")
                val gate = TestGate()
                val timeoutMs = takeTestTimeout(topic) ?: 4_000L
                if (timeoutMs != 4_000L) note("TEST dropLive: connect ${topic.wire} with a $timeoutMs ms handshake timeout")

                synchronized(lock) {
                    if (closed) return
                    outboundConnecting.add(key)
                }
                val job = currentCoroutineContext()[Job]
                val cancelReg = job?.invokeOnCompletion { cause ->
                    if (cause is CancellationException) {
                        NativeDitto.cancelConnect(hubId, peer, topic.wire)
                    }
                }
                val maxSendSize = try {
                    withContext(Dispatchers.IO) {
                        NativeDitto.connectStream(hubId, peer, topic.wire, topic.reliable, timeoutMs)
                    }
                } finally {
                    cancelReg?.dispose()
                    synchronized(lock) { outboundConnecting.remove(key) }
                }

                val generation = synchronized(lock) {
                    val gen = lastOpenedGeneration[key]
                    if (gen != null) {
                        val active = streams[key]
                        if (active != null && active.generation == gen) {
                            streams[key] = active.copy(maxSize = maxSendSize)
                        }
                    }
                    gen
                }
                helloProvider?.invoke(topic)?.let { send(it, peer, topic) }
                note("connected ${topic.wire} to ${shortName(peer)} (attempt $attempt)")
                backoff = 250
                attempt = 0

                val drop = generation?.let { scheduleTestDrop(it, peer, topic, gate) }
                val status = generation?.let { closeWaiters[it]?.await() } ?: 2
                if (generation != null) closeWaiters.remove(generation)

                if (drop != null && !gate.fired.get()) {
                    drop.cancel()
                    synchronized(testDropLock) { testDropDone = false }
                }
                if (gate.abandoned.get()) {
                    note("abandoned ${topic.wire} to ${shortName(peer)} closed: ${statusText(status)}")
                    return
                }
                if (generation != null) unregister(generation, peer, topic)
                note("${topic.wire} to ${shortName(peer)} closed: ${statusText(status)}")
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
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
        val (stream, seq) = synchronized(lock) {
            val s = streams[key] ?: return false
            val next = (sendSeq[key] ?: 0) + 1
            sendSeq[key] = next
            s to next
        }
        return try {
            val bytes = Envelope.ADAPTER.encode(envelope.copy(seq = seq))
            if (bytes.size > stream.maxSize) {
                note("message of ${bytes.size} bytes exceeds maxSendSize ${stream.maxSize}")
                false
            } else {
                val ok = NativeDitto.sendStream(peer, topic.wire, stream.generation, bytes)
                if (!ok) {
                    note("message of ${bytes.size} bytes was not sent on ${topic.wire}")
                }
                ok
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
        val jobs = synchronized(lock) {
            closed = true
            connectJobs.values.toList().also {
                connectJobs.clear()
                streams.clear()
                outboundConnecting.clear()
            }
        }
        NativeDitto.removePresenceListener(presenceListener)
        jobs.forEach { it.cancel() }
        closeWaiters.values.forEach { it.complete(2) }
        closeWaiters.clear()
        NativeDitto.closeHub(hubId)
        inbound.close()
        scope.cancel()
    }

    // ---- Stream bookkeeping ----

    private fun unregister(generation: Long, peer: String, topic: StreamTopic) {
        val key = Key(peer, topic)
        synchronized(lock) {
            if (streams[key]?.generation == generation) {
                streams.remove(key)
                liveness.closed(peer, topic)
            }
        }
    }

    private fun closeStreams(why: String, match: (Key) -> Boolean) {
        val doomed = synchronized(lock) {
            val keys = streams.keys.filter(match)
            keys.mapNotNull { k ->
                streams.remove(k)?.let {
                    liveness.closed(k.peer, k.topic)
                    k to it.generation
                }
            }
        }
        for ((key, generation) in doomed) {
            note("closing ${key.topic.wire} with ${shortName(key.peer)}: $why")
            NativeDitto.closeStream(key.peer, key.topic.wire, generation)
        }
    }

    // ---- Test switch: drop one stream (--es dropLive <s>:close|abandon|dup|orphan) ----

    private class TestGate {
        val abandoned = AtomicBoolean(false)
        val fired = AtomicBoolean(false)
    }

    private var testShortConnects = 0

    private fun takeTestTimeout(topic: StreamTopic): Long? = synchronized(lock) {
        if (topic != StreamTopic.LIVE || testShortConnects <= 0) null else { testShortConnects--; 25L }
    }

    private fun scheduleTestDrop(generation: Long, peer: String, topic: StreamTopic, gate: TestGate): Job? {
        if (role != HubRole.PLAYER || topic != StreamTopic.LIVE) return null
        val drop = testDrop ?: return null
        synchronized(testDropLock) { if (testDropDone) return null; testDropDone = true }
        return scope.launch {
            delay((drop.first * 1000).toLong())
            gate.fired.set(true)
            when (drop.second) {
                "close" -> {
                    note("TEST dropLive: closing this phone's rr_live (rr_ctrl stays up)")
                    NativeDitto.closeStream(peer, topic.wire, generation)
                }
                "orphan" -> {
                    note("TEST dropLive: closing this phone's rr_live; the next rr_live connects time out after 25 ms")
                    synchronized(lock) { testShortConnects = 3 }
                    NativeDitto.closeStream(peer, topic.wire, generation)
                }
                "abandon" -> {
                    note("TEST dropLive: abandoning this phone's rr_live without closing it (rr_ctrl stays up)")
                    gate.abandoned.set(true)
                    abandonedGenerations.add(generation)
                    NativeDitto.dropStream(peer, topic.wire, generation, true)
                    unregister(generation, peer, topic)
                    synchronized(lock) {
                        if (!closed && connectTarget == peer) {
                            connectJobs[topic] = scope.launch { connectLoop(peer, topic) }
                        }
                    }
                }
                else -> {
                    note("TEST dropLive: second rr_live connect while the first is open")
                    try {
                        withContext(Dispatchers.IO) {
                            NativeDitto.connectStream(hubId, peer, topic.wire, topic.reliable, 4_000L)
                        }
                        note("TEST dropLive: second rr_live opened")
                        delay(2_000)
                        val extraGen = synchronized(lock) { lastOpenedGeneration[Key(peer, topic)] ?: 0L }
                        if (extraGen != 0L) NativeDitto.closeStream(peer, topic.wire, extraGen)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (e: Exception) {
                        note("TEST dropLive: second rr_live failed: ${e.message}")
                    }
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
            val now = SystemClock.elapsedRealtime()
            lastSeen[item.peer] = now
            liveness.quietMs(item.peer, item.topic, now)?.let { gap -> maxGapMs[key] = maxOf(maxGapMs[key] ?: 0L, gap) }
            liveness.heard(item.peer, item.topic, ping = envelope.ping != null, atMs = now)
            val last = lastSeq[key]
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
            ping != null -> send(Envelope(pong = Pong(client_time_ms = ping.client_time_ms, responder_time_ms = monotonicMs())), item.peer, item.topic)
            pong != null -> {
                if (item.topic != StreamTopic.CTRL) return
                val rtt = nowMs32() - pong.client_time_ms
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

    fun clockOffsetMs(peer: String): Long? = synchronized(lock) { clockOffsets[peer]?.offsetMs }

    // ---- Liveness, pings, metrics ----

    private fun everySecond() {
        val (open, verdict) = synchronized(lock) {
            receivedPerSec = HashMap(received)
            received.clear()
            val open = streams.keys.toList()
            open to liveness.check(open.map { StreamLiveness.Stream(it.peer, it.topic) }, SystemClock.elapsedRealtime())
        }
        for (peer in verdict.peers) {
            note("${shortName(peer)} silent for 3 s, closing its streams")
            closeStreams("peer silent for 3 s") { it.peer == peer }
        }
        for (quiet in verdict.streams) {
            note("${quiet.topic.wire} from ${shortName(quiet.peer)} silent for ${STREAM_SILENCE_LIMIT_MS / 1000} s while the peer is still up, closing it")
            closeStreams("stream silent for ${STREAM_SILENCE_LIMIT_MS / 1000} s") { it.peer == quiet.peer && it.topic == quiet.topic }
        }
        val ping = Envelope(ping = Ping(client_time_ms = nowMs32()))
        val closedSet = verdict.streams.map { Key(it.peer, it.topic) }.toSet()
        open.filter { it.peer !in verdict.peers && it !in closedSet }.forEach { send(ping, it.peer, it.topic) }

        secondsRunning++
        if (secondsRunning % 5 == 0) printSummary()
    }

    private fun printSummary() {
        val lines = synchronized(lock) {
            streams.keys.map { it.peer }.toSortedSet().map { peer ->
                val samples = rtts[peer]?.toList().orEmpty().takeLast(20)
                val median = samples.sorted().getOrNull(samples.size / 2)?.toString() ?: "—"
                val route = transports[peer].orEmpty().joinToString("+").ifEmpty { "routed" }
                val open = StreamTopic.entries.filter { streams.containsKey(Key(peer, it)) }.joinToString("+") { it.wire }
                val now = SystemClock.elapsedRealtime()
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

    private fun updatePresenceFromJson(json: String) {
        val graph = runCatching { PresenceGraphJson.parse(json) }.getOrNull() ?: return
        val local = graph.localPeer
        val names = HashMap<String, String>()
        names[local.peerKey] = PlayerMetadata.name(local.metadata) ?: local.deviceName ?: local.peerKey.take(8)
        graph.remotePeers.forEach { names[it.peerKey] = PlayerMetadata.name(it.metadata) ?: it.deviceName ?: it.peerKey.take(8) }
        val codes = graph.remotePeers.mapNotNull { p ->
            if (p.metadata.has("code") && !p.metadata.isNull("code")) {
                p.metadata.optString("code").takeIf { it.isNotEmpty() }?.let { p.peerKey to it }
            } else null
        }.toMap()
        val direct = HashMap<String, MutableSet<String>>()
        for (c in local.connections) {
            val other = if (c.peer1 == local.peerKey) c.peer2 else c.peer1
            direct.getOrPut(other) { sortedSetOf() } += c.connectionTypeName
        }
        val links = (listOf(local) + graph.remotePeers)
            .flatMap { it.connections }
            .distinctBy { it.id }
            .map { MeshLink(names[it.peer1] ?: it.peer1.take(8), names[it.peer2] ?: it.peer2.take(8), it.connectionTypeName) }
            .sortedWith(compareBy({ it.a }, { it.b }, { it.type }))
        synchronized(lock) {
            this.names = names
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

    fun deviceCode(peer: String): String? = synchronized(lock) { codes[peer] }

    fun shortName(peer: String): String = synchronized(lock) { names[peer] } ?: shortKey(peer)

    private fun shortKey(key: String): String = key.take(17)

    private fun note(text: String) {
        Log.i(TAG, "hub(${role.name.lowercase()}): $text")
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        synchronized(lock) {
            events.addLast("$stamp $text")
            while (events.size > 12) events.removeFirst()
        }
    }

    private fun topicByWire(wire: String): StreamTopic? = StreamTopic.entries.firstOrNull { it.wire == wire }

    private fun statusText(status: Int): String = when (status) {
        1 -> "ClosedByRemote"
        2 -> "ClosedByLocal"
        else -> "status $status"
    }

    companion object {
        const val TAG = "RuneRaid"
        const val PROTOCOL_VERSION = 8
        private const val SILENCE_LIMIT_MS = 3_000L
        private const val STREAM_SILENCE_LIMIT_MS = 5_000L
        private val nextHubId = AtomicLong(1L)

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

        fun nowMs32(): Int = SystemClock.elapsedRealtime().toInt()

        fun monotonicMs(): Long = SystemClock.elapsedRealtime()
    }
}
