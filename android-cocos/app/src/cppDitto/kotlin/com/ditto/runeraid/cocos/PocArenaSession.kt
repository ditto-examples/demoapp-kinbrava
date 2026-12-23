package com.ditto.runeraid.cocos

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.ditto.runeraid.proto.ArenaAim
import com.ditto.runeraid.proto.ArenaCast
import com.ditto.runeraid.proto.ArenaFormat
import com.ditto.runeraid.proto.ArenaHello
import com.ditto.runeraid.proto.ArenaHit
import com.ditto.runeraid.proto.ArenaKo
import com.ditto.runeraid.proto.ArenaNote
import com.ditto.runeraid.proto.ArenaState
import com.ditto.runeraid.proto.Envelope
import com.ditto.runeraid.proto.HeroClass
import com.ditto.runeraid.proto.HlcStamp
import com.ditto.runeraid.proto.Ping
import com.ditto.runeraid.proto.Pong
import com.ditto.runeraid.replay.ArenaReplay
import com.ditto.runeraid.replay.ArenaReplayEvent
import com.ditto.runeraid.replay.ArenaReplaySide
import com.ditto.runeraid.rules.ArenaBot
import com.ditto.runeraid.rules.ArenaEnd
import com.ditto.runeraid.rules.ArenaEndRules
import com.ditto.runeraid.rules.ArenaHero
import com.ditto.runeraid.rules.ArenaHeroView
import com.ditto.runeraid.rules.ArenaHitOutcome
import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.rules.ArenaRules
import com.ditto.runeraid.rules.ArenaWitness
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.CastStatus
import com.ditto.runeraid.rules.ClockOffset
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.rules.EndTracker
import com.ditto.runeraid.rules.EndVerdict
import com.ditto.runeraid.rules.Hlc
import com.ditto.runeraid.rules.HlcClock
import com.ditto.runeraid.rules.NumberText
import com.ditto.runeraid.stats.ArenaRecord
import com.ditto.runeraid.stats.ArenaSide
import com.ditto.runeraid.stats.RecordDocs
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okio.ByteString.Companion.toByteString
import kotlin.math.ceil

/**
 * One C++↔Kotlin/C++ Arena match session. [PocArenaSmoke] owns the single native Ditto instance,
 * binds, and subscriptions; this serial session owns one match's lobby/document flow, protocol-8
 * state machine, per-(peer, topic) state machines, native combat/witness/end rules, and
 * Cocos live snapshots.
 */
class PocArenaSession(
    private val context: Context,
    private val dqlIo: ExecutorService,
    private val action: PocMatchAction,
    private val localPeerKey: String,
    private val identity: PocArenaIdentity,
    val matchGeneration: Long,
    private val minStreamGeneration: Long,
    private val liveMode: Boolean,
    private val useBridge: Boolean,
    private val stageOverride: String?,
    private val testSuddenS: Int,
    private val testDelayMs: Long,
    private val recoveryFault: PocRecoveryFault? = null,
    private val dqlFault: PocDqlFault? = null,
    private val rttLog: PocRttLog? = null,
    private val floodTest: String? = null,
    private val streamRaceTest: String? = null,
    private val cancelConnectMs: Long = 0L,
) {
    private enum class Phase { WAITING, CONNECTING, COUNTDOWN, LIVE, FINISHED, FAILED }

    private sealed interface Event {
        val matchGeneration: Long
        val streamGeneration: Long
        val peer: String
        val topic: PocStreamTopic

        data class Open(
            override val matchGeneration: Long,
            override val streamGeneration: Long,
            override val peer: String,
            override val topic: PocStreamTopic,
        ) : Event

        data class Closed(
            override val matchGeneration: Long,
            override val streamGeneration: Long,
            override val peer: String,
            override val topic: PocStreamTopic,
            val status: Int,
        ) : Event

        data class Message(
            override val matchGeneration: Long,
            override val streamGeneration: Long,
            override val peer: String,
            override val topic: PocStreamTopic,
            val bytes: ByteArray,
            val receivedNs: Long = 0L,
        ) : Event
    }

    private data class Opponent(
        val playerId: String,
        val peerKey: String,
        val name: String,
        val classId: String,
        val portraitId: Int,
    )

    private data class DocEnd(
        val dead: Boolean,
        val stamp: Hlc?,
        val hpPerMille: Int,
        val atMs: Long,
        val logSeq: Int,
        val seenMs: Long,
    )

    private data class DocumentSnapshot(val matchGeneration: Long, val document: JsonObject)

    private val balance = Balance.default
    private val localName = if (liveMode) identity.heroName else PocArenaSmoke.LOCAL_NAME
    private val localClassId = if (liveMode) identity.classId else ArenaReplay.LOCAL_CLASS_ID
    private val localPortraitId = if (liveMode) identity.portraitId else ArenaReplay.LOCAL_PORTRAIT_ID
    private val localEventName = if (liveMode) identity.eventName else PocArenaSmoke.EVENT_NAME
    private val effectiveBotMode = if (liveMode) identity.botMode else true
    private val localMaxHp = ArenaRules.arenaHp(balance, localClassId)
    private val replay = if (liveMode) emptyList() else ArenaReplay.events.filter { it.side == ArenaReplaySide.LOCAL }

    private val session = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "poc-arena-session")
    }
    private val connectIo = ScheduledThreadPoolExecutor(2) { runnable ->
        Thread(runnable, "poc-arena-connect-io")
    }

    private val control = ArrayBlockingQueue<Event>(1024)
    private val live = AtomicReference<Event.Message?>(null)
    private val document = AtomicReference<DocumentSnapshot?>(null)
    private val drainScheduled = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val pollInFlight = AtomicBoolean(false)
    private val recordsPass = AtomicBoolean(false)

    private val dqlOpStartedMs = AtomicLong(0L)
    private val dqlOpLabel = AtomicReference<String?>(null)
    private val dqlTimedOut = AtomicBoolean(false)
    private var pingsDuringDql = 0
    private var pongsDuringDql = 0

    private var pollTask: ScheduledFuture<*>? = null
    private var tickTask: ScheduledFuture<*>? = null
    private var lingerTask: ScheduledFuture<*>? = null

    private var activeMatchId: String? = (action as? PocMatchAction.Create)?.matchId
    private var matchSeed: Int = when {
        !liveMode -> ArenaReplay.SEED
        action is PocMatchAction.Create -> (1..1_000_000).random()
        else -> 0
    }
    private var lastPlayerCount = -1

    private val sequencer = PocEnvelopeSequencer()
    private val streamGenerations = HashMap<PocStreamKey, Long>()
    private val maxSendSizes = HashMap<PocStreamKey, Int>()
    private val topicStates = PocTopicStateMachine()
    private val liveness = PocStreamLiveness()
    private val openCounts = HashMap<PocStreamKey, Int>()
    private var streamsStopped = false

    private var lastLivenessMs = 0L
    private var faultScheduled = false
    private var faultFired = false
    private var faultGeneration = 0L
    private var faultRecovered = false
    private var recoveryActiveStreams = -1
    private var reconnectAttempts = 0
    private var staleOpens = 0
    private var staleMessages = 0
    private var staleCloses = 0
    private var crossMatchStaleDropped = 0
    private var streamRaceFired = false
    private var floodScheduled = false

    @Volatile private var cachedPeerDevice = ""
    @Volatile private var cachedPeerTransports: List<String> = emptyList()
    @Volatile private var lastRouteRefreshMs = 0L

    private val liveReceivedCount = AtomicLong(0L)
    private var liveDrainedCount = 0L
    private val ctrlReceivedCount = AtomicLong(0L)
    private var activeInboundReceivedNs = 0L
    private val callbackToPublishSamplesNs = ArrayList<Long>(512)
    private val matchRttSamplesMs = ArrayList<Int>(128)
    private var callbackLatencyLogged = false

    private val streamGate = PocStreamGenerationGate<Event.Message>()
    private val earlyEvents = ArrayDeque<Event>()
    private var phase = Phase.WAITING
    private var opponent: Opponent? = null
    private var smallerKey = false
    private var ends = EndTracker(false)
    private var clock = HlcClock()
    private val clockOffset = ClockOffset()
    private var hero: ArenaHero? = null
    private var witness: ArenaWitness? = null
    private var arenaBot: ArenaBot? = null
    private var countdownUntilMs = 0L
    private var lastCountdownShown = -1
    private var liveSinceMs = 0L
    private var heroStartMs = 0L
    private var lastLiveElapsedMs = 0L
    private var replayIndex = 0
    private var nextCastId = 1
    private val pending = HashMap<Int, CardDef>()
    private val seenCasts = ArrayDeque<Int>()
    private var logSeq = 0
    private var endAtMs = 0L
    private var endLogSeq = 0
    private var endSentMs = 0L
    private var unconfirmed = false
    private var resultsWritten = false
    private var koBlow: Pair<Int, Boolean>? = null
    private var docEnd: DocEnd? = null
    private var lastPingMs = 0L
    private var lastHelloSentMs = 0L
    private var ctrlOpenedAtMs = 0L
    private var liveHelloReceived = false
    private var lastRttMs: Int? = null
    private var tickCount = 0
    private var lastAutoCastMs = 0L
    private var suddenDone = false
    private var nextDelayedDeliverMs = 0L
    private var noAnswerLogged = false

    private var opponentHp = 0
    private var opponentMaxHp = 1
    private var opponentGlow: Element? = null
    private var opponentKnockedOut = false
    private var opponentShielded = false
    private var incomingCardWireId = 0
    private var incomingAtMs = 0L
    private var opponentHeroId = ""
    private var opponentBot = false

    private var nextFeedbackSeq = 1L
    private var nextEventSeq = 1L
    private val eventBuffer = CocosEventBuffer()
    private var lastResultFeedback: CocosReplayFeedback? = null
    private var lastHitTakenFeedback: CocosReplayFeedback? = null
    private var errorText: String? = null

    @Volatile private var aimCard = 0
    @Volatile private var aimProgress = 0f
    @Volatile private var stopsToSend = 0

    @Volatile private var finishedResult: ArenaResult? = null
    @Volatile private var expectedRecord: ArenaRecord? = null

    init {
        if (!liveMode) ArenaReplay.validate(balance)
    }

    fun start() {
        runOnSession {
            if (closed.get()) return@runOnSession
            Log.i(
                TAG,
                "DITTO_CPP_ARENA session gen=$matchGeneration live=$liveMode action=$action " +
                    "peer=$localPeerKey player=${identity.playerId} hero=${identity.heroId} " +
                    "name=$localName class=$localClassId#$localPortraitId event=${localEventName ?: "<none>"} " +
                    "bot=$effectiveBotMode recovery=${recoveryFault?.mode?.scenario ?: "none"} " +
                    "dqlFault=${dqlFault?.let { "${it.afterMs}ms:${it.delayMs}ms" } ?: "none"}",
            )
            when (val act = action) {
                is PocMatchAction.Create -> submitToDqlIo("createMatch") {
                    createMatch(act.matchId)
                }
                is PocMatchAction.Join -> submitToDqlIo("joinMatch") {
                    tryJoinOpenMatch(act.targetMatchId)
                }
            }
            dqlFault?.let { fault ->
                session.schedule(
                    {
                        runOnSession {
                            if (closed.get() || phase == Phase.FAILED) return@runOnSession
                            Log.i(
                                TAG,
                                "DITTO_CPP_ARENA DQL_FAULT arming delayMs=${fault.delayMs} afterMs=${fault.afterMs} gen=$matchGeneration",
                            )
                            runCatching { NativeDitto.setTestDqlDelayMs(fault.delayMs) }
                                .onFailure { Log.w(TAG, "DITTO_CPP_ARENA DQL_FAULT arm failed: ${it.message}") }
                        }
                    },
                    fault.afterMs,
                    TimeUnit.MILLISECONDS,
                )
            }
            pollTask = session.scheduleWithFixedDelay(
                {
                    if (!closed.get() && pollInFlight.compareAndSet(false, true)) {
                        submitToDqlIo("poll") {
                            try {
                                pollStep()
                            } finally {
                                pollInFlight.set(false)
                            }
                        }
                    }
                },
                300,
                200,
                TimeUnit.MILLISECONDS,
            )
            tickTask = session.scheduleWithFixedDelay({ runOnSession(::tick) }, 66, 66, TimeUnit.MILLISECONDS)
            publishUi()
        }
    }

    fun stopMatch(cancelLobbyIfWaiting: Boolean) {
        if (closed.get()) return
        val latch = java.util.concurrent.CountDownLatch(1)
        val submitted = try {
            session.execute {
                try {
                    teardownOnSession(cancelLobbyIfWaiting)
                } finally {
                    latch.countDown()
                }
            }
            true
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            false
        }
        if (submitted) {
            runCatching { latch.await(250, TimeUnit.MILLISECONDS) }
        }
        closed.set(true)
        pollTask?.cancel(false)
        tickTask?.cancel(false)
        lingerTask?.cancel(false)
        session.shutdownNow()
        connectIo.shutdownNow()
        Log.i(TAG, "DITTO_CPP_ARENA session stopped gen=$matchGeneration match=${activeMatchId ?: "<none>"}")
    }

    fun requestLeave() {
        stopMatch(cancelLobbyIfWaiting = true)
    }

    fun onUiCast(cardId: String) {
        runOnSession {
            if (!liveMode || effectiveBotMode || phase != Phase.LIVE || ends.mine != null) return@runOnSession
            cast(cardId)
        }
    }

    fun onUiAim(cardId: String, progress: Float) {
        if (closed.get() || !liveMode || effectiveBotMode) return
        val wireId = balance.cards.firstOrNull { it.id == cardId }?.wireId ?: 0
        aimCard = wireId
        aimProgress = progress.coerceIn(0f, 1f)
    }

    fun onUiEndAim() {
        if (closed.get()) return
        aimCard = 0
        stopsToSend = 3
    }

    fun onStreamOpen(peer: String, topic: PocStreamTopic, streamGeneration: Long) {
        if (streamGeneration <= minStreamGeneration) {
            crossMatchStaleDropped++
            Log.i(TAG, "DITTO_CPP_ARENA STALE cross-match open ignored ${topic.wire} streamGen=$streamGeneration <= min=$minStreamGeneration")
            return
        }
        enqueue(Event.Open(matchGeneration, streamGeneration, peer, topic))
    }

    fun onStreamClosed(peer: String, topic: PocStreamTopic, streamGeneration: Long, status: Int) {
        if (streamGeneration <= minStreamGeneration) {
            crossMatchStaleDropped++
            Log.i(TAG, "DITTO_CPP_ARENA STALE cross-match close ignored ${topic.wire} streamGen=$streamGeneration <= min=$minStreamGeneration")
            return
        }
        enqueue(Event.Closed(matchGeneration, streamGeneration, peer, topic, status))
    }

    fun onStreamMessage(peer: String, topic: PocStreamTopic, streamGeneration: Long, bytes: ByteArray) {
        if (streamGeneration <= minStreamGeneration) {
            crossMatchStaleDropped++
            return
        }
        val receivedNs = SystemClock.elapsedRealtimeNanos()
        val message = Event.Message(matchGeneration, streamGeneration, peer, topic, bytes, receivedNs)
        if (topic == PocStreamTopic.LIVE) {
            liveReceivedCount.incrementAndGet()
            live.set(message)
            scheduleDrain()
        } else {
            ctrlReceivedCount.incrementAndGet()
            enqueue(message)
        }
    }

    private fun teardownOnSession(cancelLobbyIfWaiting: Boolean) {
        if (!closed.compareAndSet(false, true)) return
        logCallbackLatency("teardown")
        pollTask?.cancel(false)
        tickTask?.cancel(false)
        lingerTask?.cancel(false)
        val id = activeMatchId
        if (cancelLobbyIfWaiting && phase == Phase.WAITING && id != null) {
            submitCleanupToDqlIo {
                runCatching {
                    upsert("arenaMatches", buildJsonObject {
                        put("_id", matchIdJson(id))
                        put("status", "cancelled")
                    })
                    Log.i(TAG, "DITTO_CPP_ARENA cancelled lobby match=$id")
                }.onFailure { error ->
                    Log.w(TAG, "DITTO_CPP_ARENA cancel lobby match=$id failed: ${error.message}")
                }
            }
        } else if (liveMode && phase == Phase.LIVE && ends.mine != null && !resultsWritten) {
            val opp = opponent
            if (opp != null) finish(ArenaResult.DRAW, opp, confirmed = false, cleanupTeardown = true)
        }
        stopStreams()
    }

    private fun enqueue(event: Event) {
        if (closed.get()) return
        if (!control.offer(event)) {
            submitToSession { fail("reliable control queue overflow") }
            return
        }
        scheduleDrain()
    }

    private fun submitToSession(block: () -> Unit): Boolean {
        if (closed.get()) return false
        return try {
            session.execute {
                if (closed.get()) return@execute
                try {
                    block()
                } catch (error: Throwable) {
                    fail("session task failed: ${error.message}", error)
                }
            }
            true
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            false
        }
    }

    private fun submitToDqlIo(label: String, block: () -> Unit) {
        if (closed.get()) return
        try {
            dqlIo.execute {
                if (closed.get()) return@execute
                dqlOpLabel.set(label)
                dqlOpStartedMs.set(now())
                try {
                    block()
                } finally {
                    dqlOpStartedMs.set(0L)
                    dqlOpLabel.set(null)
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // PocArenaSmoke is closing.
        }
    }

    private fun submitCleanupToDqlIo(block: () -> Unit) {
        try {
            dqlIo.execute(block)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // PocArenaSmoke already closed.
        }
    }

    private fun scheduleDrain() {
        if (closed.get() || !drainScheduled.compareAndSet(false, true)) return
        val accepted = submitToSession {
            try {
                while (true) {
                    val event = control.poll() ?: break
                    if (event.matchGeneration == matchGeneration) handle(event)
                }
                live.getAndSet(null)?.let { event ->
                    if (event.matchGeneration == matchGeneration) {
                        liveDrainedCount++
                        handle(event)
                    }
                }
                document.getAndSet(null)?.let { snapshot ->
                    if (snapshot.matchGeneration == matchGeneration) handleDocument(snapshot.document)
                }
            } catch (error: Throwable) {
                fail("session callback failed: ${error.message}", error)
            } finally {
                drainScheduled.set(false)
                if (!closed.get() && (control.isNotEmpty() || live.get() != null || document.get() != null)) {
                    scheduleDrain()
                }
            }
        }
        if (!accepted) drainScheduled.set(false)
    }

    private fun runOnSession(block: () -> Unit) {
        submitToSession(block)
    }

    // ---- Discovery and documents (all blocking DQL runs only on dqlIo) ----

    private fun playerEntryJson() = buildJsonObject {
        put("name", localName)
        put("portraitId", localPortraitId)
        put("peerKey", localPeerKey)
        put("heroClass", localClassId)
        put("team", 0)
    }

    private fun createMatch(matchId: String) {
        try {
            val doc = buildJsonObject {
                put("_id", matchIdJson(matchId))
                put("format", "1v1")
                put("status", "lobby")
                put("seed", matchSeed)
                put("rules", balance.version)
                put("createdAt", System.currentTimeMillis())
                put("players", JsonObject(mapOf(identity.playerId to playerEntryJson())))
            }
            upsert("arenaMatches", doc)
            Log.i(TAG, "DITTO_CPP_ARENA lobby ready match=$matchId seed=$matchSeed rules=${balance.version}; waiting for opponent")
        } catch (error: Exception) {
            if (!closed.get()) {
                Log.e(TAG, "DITTO_CPP_ARENA FAIL create: ${error.message}", error)
                runOnSession { fail("create failed: ${error.message}", error) }
            }
        }
    }

    private fun tryJoinOpenMatch(targetMatchId: String?) {
        if (closed.get() || activeMatchId != null) return
        try {
            val docs = select(MATCH_SUBSCRIPTION_QUERY, buildJsonObject { put("eventId", EVENT_ID) })
            val openMatches = PocArenaLobbyRules.findOpenMatches(
                docs = docs,
                localPlayerId = identity.playerId,
                localBalanceVersion = balance.version,
                nowMs = System.currentTimeMillis(),
            )
            val chosen = if (targetMatchId != null) {
                val exact = openMatches.firstOrNull { it.matchId == targetMatchId }
                if (exact != null && !exact.joinable) {
                    runOnSession { fail("rules mismatch: document=${exact.rules} local=${balance.version}") }
                    return
                }
                exact
            } else {
                openMatches.firstOrNull { it.joinable }
            } ?: return

            val joinDoc = buildJsonObject {
                put("_id", matchIdJson(chosen.matchId))
                put("players", JsonObject(mapOf(identity.playerId to playerEntryJson())))
            }
            upsert("arenaMatches", joinDoc)
            val latestDoc = select(MATCH_QUERY, matchArguments(chosen.matchId)).firstOrNull()
            runOnSession {
                if (activeMatchId == null) {
                    activeMatchId = chosen.matchId
                    matchSeed = chosen.seed
                    Log.i(
                        TAG,
                        "DITTO_CPP_ARENA joined match=${chosen.matchId} creator=${chosen.creatorName} " +
                            "(${chosen.creatorClass}#${chosen.creatorPortrait}) seed=${chosen.seed}",
                    )
                }
            }
            if (latestDoc != null) {
                document.set(DocumentSnapshot(matchGeneration, latestDoc))
                scheduleDrain()
            }
        } catch (error: Exception) {
            if (!closed.get()) Log.w(TAG, "DITTO_CPP_ARENA join poll: ${error.message}")
        }
    }

    private fun pollStep() {
        if (closed.get()) return
        val id = activeMatchId
        if (id == null) {
            val joinAction = action as? PocMatchAction.Join ?: return
            tryJoinOpenMatch(joinAction.targetMatchId)
            return
        }
        try {
            val docs = select(MATCH_QUERY, matchArguments(id))
            val doc = docs.firstOrNull() ?: return
            val players = doc["players"] as? JsonObject
            val playerCount = players?.size ?: 0
            if (playerCount != lastPlayerCount) {
                lastPlayerCount = playerCount
                Log.i(TAG, "DITTO_CPP_ARENA document match=$id players=$playerCount status=${doc["status"]} keys=${players?.keys}")
            }
            document.set(DocumentSnapshot(matchGeneration, doc))
            scheduleDrain()
            opponent?.peerKey?.let { peerKey ->
                val t = now()
                if (t - lastRouteRefreshMs >= 2_000L) {
                    lastRouteRefreshMs = t
                    refreshPeerRoute(peerKey)
                }
            }
            if (!liveMode && finishedResult != null && !recordsPass.get()) verifyRecords(id)
        } catch (error: Exception) {
            if (!closed.get()) Log.w(TAG, "DITTO_CPP_ARENA document poll: ${error.message}")
        }
    }

    private fun handleDocument(doc: JsonObject) {
        val id = (doc["_id"] as? JsonObject)?.get("matchId")?.jsonPrimitive?.contentOrNull
            ?: activeMatchId
            ?: return
        val seed = doc["seed"]?.jsonPrimitive?.intOrNull ?: 0
        if (seed != 0 && matchSeed != seed) {
            matchSeed = seed
            if (opponent == null) publishUi()
        }
        val players = doc["players"] as? JsonObject ?: return
        val otherId = players.keys.filter { it != identity.playerId }.sorted().firstOrNull() ?: return
        val other = players[otherId] as? JsonObject ?: return
        val rules = doc["rules"]?.jsonPrimitive?.intOrNull
        if (!ArenaRules.joinable(rules, balance.version)) {
            fail("rules mismatch: document=$rules local=${balance.version}")
            return
        }
        val peer = other["peerKey"]?.jsonPrimitive?.content.orEmpty()
        if (peer.isEmpty()) return
        if (opponent == null) {
            val classId = other["heroClass"]?.jsonPrimitive?.content ?: "warrior"
            if (!liveMode && balance.classes.none { it.id == classId }) {
                fail("unknown opponent class $classId")
                return
            }
            val wasCreator = action is PocMatchAction.Create
            opponent = Opponent(
                playerId = otherId,
                peerKey = peer,
                name = other["name"]?.jsonPrimitive?.content ?: "?",
                classId = classId,
                portraitId = other["portraitId"]?.jsonPrimitive?.intOrNull ?: 1,
            )
            smallerKey = ArenaRules.iConnect(localPeerKey, peer)
            ends = EndTracker(smallerKey)
            phase = Phase.CONNECTING
            opponentMaxHp = ArenaRules.arenaHp(balance, classId)
            opponentHp = opponentMaxHp
            if (wasCreator) {
                writeMatch(buildJsonObject {
                    put("_id", matchIdJson(id))
                    put("status", "live")
                })
            }
            Log.i(
                TAG,
                "DITTO_CPP_ARENA peer found match=$id opponent=$otherId peer=$peer " +
                    "role=${if (smallerKey) "LOWER/connect" else "HIGHER/accept"}",
            )
            if (smallerKey) {
                PocStreamTopic.entries.forEach { topic -> connectTopic(peer, topic, attempt = 1, backoffMs = 250) }
            }
            submitToDqlIo("refreshPeerRoute") { refreshPeerRoute(peer) }
            val acceptedBeforeDiscovery = earlyEvents.toList()
            earlyEvents.clear()
            acceptedBeforeDiscovery.forEach(::handle)
            publishUi()
        }
        if (docEnd == null) {
            val end = (doc["ends"] as? JsonObject)?.get(otherId) as? JsonObject
            if (end != null) {
                val dead = end["dead"]?.jsonPrimitive?.booleanOrNull == true
                docEnd = DocEnd(
                    dead = dead,
                    stamp = if (dead) Hlc.fromWire(
                        end["ms"]?.jsonPrimitive?.longOrNull ?: 0,
                        end["counter"]?.jsonPrimitive?.intOrNull ?: 0,
                    ) else null,
                    hpPerMille = (end["hp"]?.jsonPrimitive?.intOrNull ?: 0).coerceIn(0, 1000),
                    atMs = end["at"]?.jsonPrimitive?.longOrNull ?: 0,
                    logSeq = end["seq"]?.jsonPrimitive?.intOrNull ?: 0,
                    seenMs = now(),
                )
                Log.i(TAG, "DITTO_CPP_ARENA document end seen for $otherId; fallback eligible after $DOC_END_AFTER_MS ms")
                resolve()
            }
        }
    }

    private fun writeMatch(doc: JsonObject, ignoreClosed: Boolean = false) {
        writeEssential("arenaMatches", doc, "match", ignoreClosed)
    }

    private fun writeEssential(collection: String, doc: JsonObject, label: String, ignoreClosed: Boolean = false) {
        if (ignoreClosed) {
            submitCleanupToDqlIo { writeEssentialSync(collection, doc, label, ignoreClosed = true) }
        } else {
            submitToDqlIo("write-$label") {
                writeEssentialSync(collection, doc, label)
            }
        }
    }

    private fun writeEssentialSync(
        collection: String,
        doc: JsonObject,
        label: String,
        ignoreClosed: Boolean = false,
    ): Boolean {
        var attempt = 0
        while (ignoreClosed || !closed.get()) {
            try {
                upsert(collection, doc)
                Log.i(TAG, "DITTO_CPP_ARENA $label written collection=$collection attempt=${attempt + 1} doc=$doc")
                return true
            } catch (error: Exception) {
                attempt++
                if (attempt >= WRITE_ATTEMPTS || (!ignoreClosed && closed.get()) || Thread.currentThread().isInterrupted) {
                    Log.e(TAG, "DITTO_CPP_ARENA $label write failed after $attempt attempts: ${error.message}", error)
                    if (!ignoreClosed && !closed.get()) runOnSession { fail("$label write failed after $attempt attempts: ${error.message}") }
                    return false
                }
                Log.w(TAG, "DITTO_CPP_ARENA $label write attempt $attempt failed: ${error.message}; retrying")
                try {
                    Thread.sleep(WRITE_RETRY_MS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }
        }
        return false
    }

    private fun upsert(collection: String, doc: JsonObject) {
        val arguments = buildJsonObject { put("document", doc) }
        val result = NativeDitto.execute(
            "INSERT INTO $collection DOCUMENTS (:document) ON ID CONFLICT DO UPDATE",
            arguments.toString(),
        )
        check(Json.parseToJsonElement(result) is JsonArray) { "Unexpected write result" }
    }

    private fun select(query: String, arguments: JsonObject): List<JsonObject> {
        val result = Json.parseToJsonElement(NativeDitto.execute(query, arguments.toString()))
        return (result as? JsonArray)?.map { it as? JsonObject ?: error("Non-object DQL item") }
            ?: error("DQL result was not an array")
    }

    // ---- Native stream lifecycle ----

    private fun connectTopic(
        peer: String,
        topic: PocStreamTopic,
        attempt: Int,
        backoffMs: Long,
        recovery: Boolean = false,
    ) {
        if (closed.get() || streamsStopped || phase == Phase.FINISHED || phase == Phase.FAILED) return
        val key = PocStreamKey(peer, topic)
        if (!topicStates.beginConnect(key)) {
            Log.i(TAG, "DITTO_CPP_ARENA duplicate connect suppressed ${topic.wire} state=${topicStates.state(key)} peer=$peer")
            return
        }
        if (recovery && attempt == 1) reconnectAttempts++
        val triggerSupersedeRace = !streamRaceFired &&
            streamRaceTest == "supersede" &&
            topic == PocStreamTopic.LIVE
        if (triggerSupersedeRace) {
            streamRaceFired = true
            runCatching { NativeDitto.setTestRegisterStreamDelayMs(450L) }
                .onSuccess {
                    Log.i(TAG, "DITTO_CPP_ARENA STREAM_RACE armed 450ms register delay on ${topic.wire}")
                }
            session.schedule(
                {
                    connectIo.execute {
                        if (closed.get()) return@execute
                        runCatching {
                            val racerMax = NativeDitto.connectStream(peer, topic.wire, topic.reliable)
                            Log.i(TAG, "DITTO_CPP_ARENA STREAM_RACE racing connect completed ${topic.wire} maxSendSize=$racerMax")
                        }.onFailure { error ->
                            Log.w(TAG, "DITTO_CPP_ARENA STREAM_RACE racing connect failed: ${error.message}")
                        }
                    }
                },
                50L,
                TimeUnit.MILLISECONDS,
            )
        }
        try {
            connectIo.execute {
                if (closed.get()) return@execute
                try {
                    Log.i(
                        TAG,
                        "DITTO_CPP_ARENA connect ${topic.wire} attempt=$attempt peer=$peer recovery=$recovery",
                    )
                    val maximum = NativeDitto.connectStream(peer, topic.wire, topic.reliable)
                    runOnSession {
                        maxSendSizes[key] = maximum.toInt().coerceAtLeast(0)
                        Log.i(TAG, "DITTO_CPP_ARENA connected ${topic.wire} maxSendSize=$maximum")
                    }
                } catch (error: Exception) {
                    if (closed.get()) return@execute
                    Log.w(TAG, "DITTO_CPP_ARENA connect ${topic.wire} failed; retry=${backoffMs} ms: ${error.message}")
                    runOnSession {
                        topicStates.connectFailed(key)
                        if (!closed.get() && !streamsStopped && phase != Phase.FINISHED && phase != Phase.FAILED) {
                            session.schedule(
                                { runOnSession { connectTopic(peer, topic, attempt + 1, minOf(backoffMs * 2, 4_000), recovery) } },
                                backoffMs,
                                TimeUnit.MILLISECONDS,
                            )
                        }
                    }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            topicStates.connectFailed(key)
        }
    }

    private fun handle(event: Event) {
        val opponent = opponent
        if (opponent == null) {
            if (earlyEvents.size >= 1024) {
                fail("native event queue overflow before peer discovery")
            } else {
                earlyEvents.addLast(event)
            }
            return
        }
        if (event.peer != opponent.peerKey) return
        val key = PocStreamKey(event.peer, event.topic)
        when (event) {
            is Event.Open -> {
                val current = streamGenerations[key]
                if (current != null && event.streamGeneration <= current) {
                    staleOpens++
                    Log.i(
                        TAG,
                        "DITTO_CPP_ARENA STALE open rejected ${event.topic.wire} generation=${event.streamGeneration} current=$current",
                    )
                    return
                }
                val released = streamGate.open(key, event.streamGeneration)
                if (released == null) {
                    staleOpens++
                    Log.i(
                        TAG,
                        "DITTO_CPP_ARENA STALE open rejected ${event.topic.wire} generation=${event.streamGeneration}",
                    )
                    return
                }
                if (streamsStopped || phase == Phase.FAILED) {
                    NativeDitto.dropStream(key.peer, key.topic.wire, event.streamGeneration, false)
                    streamGate.close(key, event.streamGeneration)
                    topicStates.closed(key, willReconnect = false)
                    return
                }
                streamGenerations[key] = event.streamGeneration
                topicStates.opened(key)
                openCounts[key] = (openCounts[key] ?: 0) + 1
                sequencer.opened(event.peer, event.topic)
                liveness.opened(key, accepted = !smallerKey, atMs = now())
                Log.i(
                    TAG,
                    "DITTO_CPP_ARENA open ${event.topic.wire} generation=${event.streamGeneration} " +
                        "opens=${openCounts[key]} active=${NativeDitto.activeStreamCount()}",
                )
                observeRecoveryOpen(key, event.streamGeneration)
                if (event.topic == PocStreamTopic.CTRL && ctrlOpenedAtMs == 0L) {
                    ctrlOpenedAtMs = now()
                }
                if (smallerKey) {
                    if (send(arenaHello(), event.topic) && event.topic == PocStreamTopic.CTRL) {
                        lastHelloSentMs = now()
                    }
                } else if (event.topic == PocStreamTopic.CTRL && phase == Phase.CONNECTING && liveHelloReceived) {
                    Log.i(TAG, "DITTO_CPP_ARENA completing handshake from buffered rr_live ArenaHello")
                    if (send(arenaHello(), PocStreamTopic.CTRL)) lastHelloSentMs = now()
                    beginCountdown()
                }
                released.forEach { deliverMessage(it) }
            }
            is Event.Closed -> {
                val currentGeneration = streamGenerations[key]
                val wasCurrent = currentGeneration == event.streamGeneration
                val accepted = streamGate.close(key, event.streamGeneration)
                if (!accepted) {
                    staleCloses++
                    Log.i(
                        TAG,
                        "DITTO_CPP_ARENA STALE close rejected ${event.topic.wire} generation=${event.streamGeneration} " +
                            "current=${streamGenerations[key]} status=${event.status}",
                    )
                    return
                }
                val retiredCurrent = currentGeneration != null && currentGeneration <= event.streamGeneration
                val willReconnect = retiredCurrent && !streamsStopped &&
                    phase != Phase.FINISHED && phase != Phase.FAILED && smallerKey
                if (retiredCurrent) {
                    streamGenerations.remove(key)
                    liveness.closed(key)
                    topicStates.closed(key, willReconnect = willReconnect)
                }
                Log.i(
                    TAG,
                    "DITTO_CPP_ARENA closed ${event.topic.wire} generation=${event.streamGeneration} " +
                        "status=${event.status} current=$wasCurrent retiredCurrent=$retiredCurrent reconnect=$willReconnect",
                )
                if (willReconnect) recoverClosedStream(key)
            }
            is Event.Message -> {
                val released = streamGate.message(key, event.streamGeneration, event)
                if (released.isEmpty()) {
                    if (streamGate.isStale(key, event.streamGeneration)) {
                        staleMessages++
                        Log.i(
                            TAG,
                            "DITTO_CPP_ARENA STALE message rejected ${event.topic.wire} generation=${event.streamGeneration} " +
                                "current=${streamGenerations[key]} bytes=${event.bytes.size}",
                        )
                    } else if (!streamGate.isOpen(key)) {
                        Log.i(
                            TAG,
                            "DITTO_CPP_ARENA buffered ${event.topic.wire} generation=${event.streamGeneration} until its open",
                        )
                    }
                    return
                }
                released.forEach { deliverMessage(it) }
            }
        }
    }

    private fun recoverClosedStream(key: PocStreamKey) {
        if (closed.get() || streamsStopped || phase == Phase.FINISHED || phase == Phase.FAILED) return
        if (smallerKey && topicStates.canConnect(key)) {
            connectTopic(key.peer, key.topic, attempt = 1, backoffMs = 250, recovery = true)
        }
    }

    private fun stopStreams() {
        streamsStopped = true
        runCatching { NativeDitto.cancelConnect("", "") }
        val open = streamGenerations.entries.toList()
        open.forEach { (key, generation) ->
            topicStates.beginClosing(key)
            runCatching { NativeDitto.dropStream(key.peer, key.topic.wire, generation, false) }
            streamGate.close(key, generation)
            liveness.closed(key)
            topicStates.closed(key, willReconnect = false)
        }
        streamGenerations.clear()
        if (open.isNotEmpty()) {
            Log.i(TAG, "DITTO_CPP_ARENA stopped ${open.size} streams for match=${activeMatchId ?: "<none>"}")
        }
    }

    private fun observeRecoveryOpen(key: PocStreamKey, generation: Long) {
        val fault = recoveryFault ?: return
        if (key.topic != PocStreamTopic.LIVE) return
        if (!faultScheduled) {
            faultScheduled = true
            session.schedule(
                { runOnSession { fireRecoveryFault(key, generation) } },
                fault.delayMs,
                TimeUnit.MILLISECONDS,
            )
            Log.i(
                TAG,
                "DITTO_CPP_ARENA RECOVERY armed scenario=${fault.mode.scenario} delayMs=${fault.delayMs} generation=$generation",
            )
        } else if (faultFired && !faultRecovered && generation > faultGeneration) {
            faultRecovered = true
            recoveryActiveStreams = NativeDitto.activeStreamCount()
            Log.i(
                TAG,
                "DITTO_CPP_ARENA RECOVERY reopened scenario=${fault.mode.scenario} oldGeneration=$faultGeneration " +
                    "newGeneration=$generation active=$recoveryActiveStreams reconnectAttempts=$reconnectAttempts",
            )
        }
    }

    private fun fireRecoveryFault(key: PocStreamKey, generation: Long) {
        val fault = recoveryFault ?: return
        if (faultFired || streamGenerations[key] != generation || phase == Phase.FINISHED || phase == Phase.FAILED) return
        faultFired = true
        faultGeneration = generation
        val abandon = fault.mode == PocRecoveryFault.Mode.ABANDON
        Log.i(
            TAG,
            "DITTO_CPP_ARENA RECOVERY fault scenario=${fault.mode.scenario} action=${fault.mode.wire} " +
                "topic=${key.topic.wire} generation=$generation",
        )
        if (!abandon) topicStates.beginClosing(key)
        if (!NativeDitto.dropStream(key.peer, key.topic.wire, generation, abandon)) {
            fail("recovery fault could not drop ${key.topic.wire} generation=$generation")
            return
        }
        if (abandon) {
            streamGate.close(key, generation)
            streamGenerations.remove(key)
            liveness.closed(key)
            topicStates.closed(key, willReconnect = smallerKey)
            recoverClosedStream(key)
        }
    }

    /** Decodes one inbound message and applies the protocol-8 sequence rules. */
    private fun deliverMessage(event: Event.Message) {
        val envelope = try {
            Envelope.ADAPTER.decode(event.bytes)
        } catch (_: Exception) {
            Log.w(TAG, "DITTO_CPP_ARENA undecodable ${event.bytes.size}-byte ${event.topic.wire} message")
            return
        }
        liveness.heard(PocStreamKey(event.peer, event.topic), ping = envelope.ping != null, atMs = now())
        if (!sequencer.fresh(event.peer, event.topic, envelope)) return
        if (testDelayMs > 0L && event.topic == PocStreamTopic.CTRL &&
            envelope.arena_hello == null && envelope.ping == null && envelope.pong == null
        ) {
            val due = maxOf(now() + testDelayMs, nextDelayedDeliverMs)
            nextDelayedDeliverMs = due
            val delay = (due - now()).coerceAtLeast(1L)
            session.schedule(
                {
                    runOnSession {
                        if (!closed.get() && phase != Phase.FAILED) {
                            activeInboundReceivedNs = event.receivedNs
                            try {
                                handleEnvelope(envelope, event.topic)
                            } finally {
                                activeInboundReceivedNs = 0L
                            }
                        }
                    }
                },
                delay,
                TimeUnit.MILLISECONDS,
            )
            return
        }
        activeInboundReceivedNs = event.receivedNs
        try {
            handleEnvelope(envelope, event.topic)
        } finally {
            activeInboundReceivedNs = 0L
        }
    }

    private fun send(envelope: Envelope, topic: PocStreamTopic): Boolean {
        if (streamsStopped || closed.get()) return false
        val opponent = opponent ?: return false
        val key = PocStreamKey(opponent.peerKey, topic)
        val generation = streamGenerations[key] ?: return false
        val bytes = Envelope.ADAPTER.encode(envelope.copy(seq = sequencer.next(opponent.peerKey, topic)))
        val maxSize = maxSendSizes[key] ?: 0
        if (maxSize > 0 && bytes.size > maxSize) {
            Log.w(TAG, "DITTO_CPP_ARENA send refused ${topic.wire} bytes=${bytes.size} > maxSendSize=$maxSize")
            return false
        }
        return try {
            val sent = NativeDitto.sendStream(opponent.peerKey, topic.wire, generation, bytes)
            if (!sent) Log.w(TAG, "DITTO_CPP_ARENA send rejected ${topic.wire} generation=$generation bytes=${bytes.size}")
            sent
        } catch (error: Exception) {
            Log.w(TAG, "DITTO_CPP_ARENA send failed ${topic.wire}: ${error.message}")
            false
        }
    }

    private fun arenaHello() = Envelope(
        arena_hello = ArenaHello(
            player_id = identity.playerId.chunked(2).map { it.toInt(16).toByte() }.toByteArray().toByteString(),
            hero_class = protoHeroClass(localClassId),
            team = 0,
            match_id = activeMatchId.orEmpty(),
            protocol_version = PROTOCOL_VERSION,
            portrait_id = localPortraitId,
            format = ArenaFormat.ARENA_FORMAT_1V1,
            hero_id = identity.heroId,
            bot_mode = effectiveBotMode,
        ),
    )

    // ---- Protocol 8 messages and shared rules ----

    private fun handleEnvelope(e: Envelope, topic: PocStreamTopic) {
        val opponent = opponent ?: return
        val id = activeMatchId ?: return
        e.ping?.let { ping ->
            send(Envelope(pong = Pong(client_time_ms = ping.client_time_ms, responder_time_ms = now())), topic)
            return
        }
        e.pong?.let { pong ->
            if (topic != PocStreamTopic.CTRL) return
            val rtt = (nowMs32() - pong.client_time_ms).coerceAtLeast(0)
            val previousRtt = lastRttMs
            lastRttMs = rtt
            matchRttSamplesMs.add(rtt)
            rttLog?.append(
                opponent.peerKey,
                cachedPeerDevice.ifEmpty { opponent.name },
                rtt,
                cachedPeerTransports,
            )
            if (dqlOpStartedMs.get() > 0L) pongsDuringDql++
            val before = clockOffset.offsetMs
            if (pong.responder_time_ms != 0L) clockOffset.add(now(), rtt, pong.responder_time_ms)
            val offset = clockOffset.offsetMs
            if (offset != null && before == null) {
                Log.i(TAG, "DITTO_CPP_ARENA match clock offset=$offset ms rtt=$rtt ms responder_time_ms=${pong.responder_time_ms}")
            }
            if (previousRtt != rtt && phase != Phase.LIVE) publishUi()
            return
        }
        e.arena_hello?.let { hello ->
            val playerId = hello.player_id.toByteArray().toHex()
            if (hello.match_id != id || hello.protocol_version != PROTOCOL_VERSION ||
                hello.format != ArenaFormat.ARENA_FORMAT_1V1 || playerId != opponent.playerId
            ) {
                Log.w(TAG, "DITTO_CPP_ARENA rejected ArenaHello protocol=${hello.protocol_version} player=$playerId match=${hello.match_id}")
                return
            }
            Log.i(TAG, "DITTO_CPP_ARENA ArenaHello received topic=${topic.wire} match=$id bot=${hello.bot_mode} phase=$phase")
            opponentHeroId = hello.hero_id.ifEmpty { opponent.playerId }
            opponentBot = hello.bot_mode
            if (topic == PocStreamTopic.CTRL) {
                if (!smallerKey && send(arenaHello(), PocStreamTopic.CTRL)) lastHelloSentMs = now()
                beginCountdown()
            } else if (topic == PocStreamTopic.LIVE && phase == Phase.CONNECTING) {
                liveHelloReceived = true
                if (streamGenerations.containsKey(PocStreamKey(opponent.peerKey, PocStreamTopic.CTRL))) {
                    if (!smallerKey && send(arenaHello(), PocStreamTopic.CTRL)) lastHelloSentMs = now()
                    beginCountdown()
                }
            }
            return
        }
        e.arena_state?.let { state ->
            opponentHp = state.hp
            opponentMaxHp = maxOf(1, state.max_hp)
            opponentGlow = elementOf(state.glow)
            opponentKnockedOut = state.knocked_out
            opponentShielded = state.shielded
            if (phase == Phase.CONNECTING) {
                Log.w(TAG, "DITTO_CPP_ARENA opponent already LIVE while CONNECTING; entering countdown")
                beginCountdown()
            } else if (phase == Phase.COUNTDOWN || phase == Phase.FINISHED) {
                publishUi()
            }
            return
        }
        e.arena_aim?.let { aim ->
            val changed = incomingCardWireId != aim.card_id
            incomingCardWireId = aim.card_id
            incomingAtMs = if (aim.card_id == 0) 0L else now()
            if (changed && phase == Phase.LIVE) publishUi()
            return
        }
        e.arena_cast?.let { cast ->
            val hero = hero ?: return
            if (cast.cast_id in seenCasts) return
            seenCasts.addLast(cast.cast_id)
            if (seenCasts.size > 64) seenCasts.removeFirst()
            val t = now()
            witness?.theyCast(cast.log_seq, cast.at_ms.toLong() and 0xFFFFFFFFL, cast.cast_id, cast.card_id, t)
            if (phase != Phase.LIVE || ends.mine != null) return
            val matchNow = matchNowMs()
            cast.hlc?.let {
                clock.merge(Hlc.fromWire(it.ms, it.counter).within(matchNow, ArenaEndRules.STAMP_WINDOW_MS), matchNow)
            }
            val hit = hero.receiveHit(cast.card_id, cast.multiplier, t)
            witness?.iAnswered(cast.cast_id, hit.damage, hit.weakness, hit.reflected, t)
            val entry = ++logSeq
            send(
                Envelope(arena_hit = ArenaHit(
                    cast_id = cast.cast_id,
                    hp_change = -hit.damage,
                    weakness = hit.weakness,
                    knocked_out = hit.knockedOut,
                    blocked = hit.blocked,
                    reflected = hit.reflected,
                    at_ms = (t - heroStartMs).toInt(),
                    log_seq = entry,
                )),
                PocStreamTopic.CTRL,
            )
            val card = balance.cardByWireId(cast.card_id)
            val cardName = card?.name ?: "a card"
            val elem = card?.element?.name?.lowercase()
            eventBuffer.add(
                t,
                CocosPresentationEvent(
                    seq = nextEventSeq++,
                    kind = CocosEventKind.CAST,
                    actor = CocosEventSide.OPPONENT,
                    target = CocosEventSide.LOCAL,
                    cardId = card?.id,
                    cardName = card?.name,
                    element = elem,
                ),
            )
            eventBuffer.add(
                t,
                CocosPresentationEvent(
                    seq = nextEventSeq++,
                    kind = if (hit.blocked) CocosEventKind.BLOCK else CocosEventKind.HIT,
                    actor = CocosEventSide.OPPONENT,
                    target = CocosEventSide.LOCAL,
                    cardId = card?.id,
                    cardName = card?.name,
                    element = elem,
                    amount = hit.damage,
                    weakness = hit.weakness,
                    siphon = false,
                    reflected = hit.reflected,
                    knockedOut = hit.knockedOut,
                    label = if (hit.blocked) "BLOCKED!" else null,
                ),
            )
            if (hit.knockedOut) {
                eventBuffer.add(
                    t,
                    CocosPresentationEvent(
                        seq = nextEventSeq++,
                        kind = CocosEventKind.KO,
                        actor = CocosEventSide.OPPONENT,
                        target = CocosEventSide.LOCAL,
                        cardId = card?.id,
                        cardName = card?.name,
                        element = elem,
                    ),
                )
            }
            val text = if (hit.blocked) {
                "Blocked ${opponent.name}'s $cardName!"
            } else {
                "${opponent.name} hit you with $cardName: ${NumberText.grouped(hit.damage)}" +
                    (if (hit.weakness) " · WEAKNESS" else "") +
                    (if (hit.reflected > 0) " · reflected ${hit.reflected}" else "")
            }
            lastHitTakenFeedback = CocosReplayFeedback(text, hit.blocked, hit.weakness, nextFeedbackSeq++, hitTaken = true)
            Log.i(TAG, "DITTO_CPP_ARENA hit taken cast=${cast.cast_id} card=${cast.card_id} damage=${hit.damage} hp=${hero.hp} log=$entry")
            if (hit.knockedOut) endMine(dead = true)
            publishUi()
            resolve()
            return
        }
        e.arena_hit?.let { msg ->
            val hero = hero ?: return
            val card = pending.remove(msg.cast_id)
            val t = now()
            val real = ArenaHitOutcome(-msg.hp_change, msg.weakness, msg.knocked_out, msg.blocked, msg.reflected)
            witness?.theyTook(msg.log_seq, msg.at_ms.toLong() and 0xFFFFFFFFL, msg.cast_id, real, t)
            hero.recordHit(card?.wireId ?: 0, real.damage, real.weakness, real.reflected, t)
            if (ends.mine == null) {
                send(
                    Envelope(arena_note = ArenaNote(
                        log_seq = ++logSeq,
                        at_ms = (t - heroStartMs).toInt(),
                        cast_id = msg.cast_id,
                    )),
                    PocStreamTopic.CTRL,
                )
            }
            if (real.knockedOut && real.damage > 0) koBlow = real.damage to real.weakness
            if (real.knockedOut) opponentKnockedOut = true
            val elem = card?.element?.name?.lowercase()
            eventBuffer.add(
                t,
                CocosPresentationEvent(
                    seq = nextEventSeq++,
                    kind = if (real.blocked) CocosEventKind.BLOCK else CocosEventKind.HIT,
                    actor = CocosEventSide.LOCAL,
                    target = CocosEventSide.OPPONENT,
                    cardId = card?.id,
                    cardName = card?.name,
                    element = elem,
                    amount = real.damage,
                    weakness = real.weakness,
                    siphon = card?.siphon == true && real.damage > 0,
                    reflected = real.reflected,
                    knockedOut = real.knockedOut,
                    label = if (real.blocked) "BLOCKED!" else null,
                ),
            )
            if (real.knockedOut) {
                eventBuffer.add(
                    t,
                    CocosPresentationEvent(
                        seq = nextEventSeq++,
                        kind = CocosEventKind.KO,
                        actor = CocosEventSide.LOCAL,
                        target = CocosEventSide.OPPONENT,
                        cardId = card?.id,
                        cardName = card?.name,
                        element = elem,
                    ),
                )
            }
            val text = if (real.blocked) {
                "${card?.name ?: "Cast"}: blocked!"
            } else {
                "${card?.name ?: "Cast"} ${NumberText.grouped(real.damage)}" +
                    (if (real.weakness) " · WEAKNESS ×3" else "") +
                    (if (real.reflected > 0) " · ${real.reflected} reflected back" else "") +
                    (if (real.knockedOut) " · KO!" else "")
            }
            lastResultFeedback = CocosReplayFeedback(text, !real.blocked, real.weakness, nextFeedbackSeq++, hitTaken = false)
            Log.i(TAG, "DITTO_CPP_ARENA hit answer cast=${msg.cast_id} damage=${real.damage} ko=${real.knockedOut} log=$logSeq")
            publishUi()
            resolve()
            return
        }
        e.arena_note?.let { note ->
            val at = note.at_ms.toLong() and 0xFFFFFFFFL
            if (note.card_id != 0) {
                val t = now()
                witness?.theyCast(note.log_seq, at, 0, note.card_id, t)
                balance.cardByWireId(note.card_id)?.let { card ->
                    val elem = card.element?.name?.lowercase()
                    val healPct = card.selfHealPct + card.soloHealPct + card.partyHealPct
                    when {
                        card.blockMs > 0 || card.dodgeMs > 0 || card.guardMs > 0 || card.tauntMs > 0 -> eventBuffer.add(
                            t,
                            CocosPresentationEvent(
                                seq = nextEventSeq++,
                                kind = CocosEventKind.SHIELD,
                                actor = CocosEventSide.OPPONENT,
                                target = CocosEventSide.OPPONENT,
                                cardId = card.id,
                                cardName = card.name,
                                element = elem,
                                label = card.name.uppercase(),
                            ),
                        )
                        healPct > 0 -> {
                            val oppMaxHp = ArenaRules.arenaHp(balance, opponent.classId)
                            val healed = maxOf(1, oppMaxHp * healPct / 100)
                            eventBuffer.add(
                                t,
                                CocosPresentationEvent(
                                    seq = nextEventSeq++,
                                    kind = CocosEventKind.HEAL,
                                    actor = CocosEventSide.OPPONENT,
                                    target = CocosEventSide.OPPONENT,
                                    cardId = card.id,
                                    cardName = card.name,
                                    element = elem,
                                    amount = healed,
                                    label = "+${NumberText.grouped(healed)}",
                                ),
                            )
                        }
                    }
                    if (phase == Phase.LIVE) publishUi()
                }
            } else {
                witness?.theyRecorded(note.log_seq, at, note.cast_id, now())
            }
            return
        }
        e.arena_ko?.let { msg ->
            val stamp = if (msg.standing) null else msg.hlc?.let {
                Hlc.fromWire(it.ms, it.counter).noLaterThan(matchNowMs(), ArenaEndRules.STAMP_WINDOW_MS)
            }
            theyEnded(
                dead = stamp != null,
                stamp = stamp,
                hpPerMille = msg.hp_per_mille.coerceIn(0, 1000),
                atMs = msg.at_ms.toLong() and 0xFFFFFFFFL,
                theirLogSeq = msg.log_seq,
                fromStream = true,
            )
        }
    }

    private fun beginCountdown() {
        if (phase != Phase.CONNECTING) return
        countdownUntilMs = now() + balance.arena.countdownMs
        lastCountdownShown = -1
        phase = Phase.COUNTDOWN
        Log.i(TAG, "DITTO_CPP_ARENA countdown=${balance.arena.countdownMs} ms match=${activeMatchId ?: "<none>"}")
        publishUi()
    }

    private fun beginLive() {
        if (phase != Phase.COUNTDOWN) return
        val opponent = opponent ?: return
        heroStartMs = now()
        liveSinceMs = heroStartMs
        lastLiveElapsedMs = 0L
        hero = ArenaHero(balance, localClassId, heroStartMs)
        witness = opponent.classId.takeIf { id -> balance.classes.any { it.id == id } }?.let { ArenaWitness(balance, it) }
        arenaBot = if (liveMode && effectiveBotMode) ArenaBot(balance) else null
        logSeq = 0
        replayIndex = 0
        lastAutoCastMs = 0L
        suddenDone = false
        nextEventSeq = 1L
        eventBuffer.clear()
        phase = Phase.LIVE
        Log.i(
            TAG,
            "DITTO_CPP_ARENA LIVE match=${activeMatchId ?: "<none>"} live=$liveMode class=$localClassId " +
                "bot=$effectiveBotMode seed=$matchSeed stage=${CocosArenaStage.pick(matchSeed, stageOverride).id}",
        )
        scheduleFloodTest()
        scheduleCancelConnectTest()
        publishUi()
    }

    private fun scheduleCancelConnectTest() {
        if (cancelConnectMs <= 0L) return
        val peer = opponent?.peerKey ?: return
        session.schedule(
            {
                if (closed.get()) return@schedule
                val startedAt = now()
                Log.i(TAG, "DITTO_CPP_ARENA CANCEL_CONNECT_TEST starting connect peer=$peer")
                connectIo.execute {
                    if (closed.get()) return@execute
                    try {
                        NativeDitto.connectStream(peer, PocStreamTopic.CTRL.wire, true)
                        Log.w(TAG, "DITTO_CPP_ARENA CANCEL_CONNECT_TEST unexpectedly connected")
                    } catch (error: Exception) {
                        val elapsed = now() - startedAt
                        Log.i(
                            TAG,
                            "DITTO_CPP_ARENA CANCEL_CONNECT_TEST unblocked elapsedMs=$elapsed error=${error.message}",
                        )
                    }
                }
                session.schedule(
                    {
                        if (closed.get()) return@schedule
                        val cancelled = runCatching {
                            NativeDitto.cancelConnect(peer, PocStreamTopic.CTRL.wire)
                        }.getOrDefault(0)
                        Log.i(
                            TAG,
                            "DITTO_CPP_ARENA CANCEL_CONNECT_TEST invoked cancelConnect cancelled=$cancelled afterMs=$cancelConnectMs",
                        )
                    },
                    cancelConnectMs,
                    TimeUnit.MILLISECONDS,
                )
            },
            2_500L,
            TimeUnit.MILLISECONDS,
        )
    }

    private fun tick() {
        if (closed.get() || phase == Phase.FAILED) return
        val t = now()

        val dqlStart = dqlOpStartedMs.get()
        if (dqlStart > 0L && !dqlTimedOut.get() && t - dqlStart >= DQL_OP_TIMEOUT_MS) {
            if (dqlTimedOut.compareAndSet(false, true)) {
                val elapsed = t - dqlStart
                val label = dqlOpLabel.get() ?: "dql"
                Log.e(
                    TAG,
                    "DITTO_CPP_ARENA DQL_TIMEOUT op=$label elapsedMs=$elapsed budgetMs=$DQL_OP_TIMEOUT_MS " +
                        "pingsDuringDql=$pingsDuringDql pongsDuringDql=$pongsDuringDql",
                )
                fail("DQL timeout after $elapsed ms on $label (pings=$pingsDuringDql pongs=$pongsDuringDql)")
                return
            }
        }

        val opponent = opponent ?: return
        if (phase == Phase.CONNECTING && !streamsStopped &&
            streamGenerations.containsKey(PocStreamKey(opponent.peerKey, PocStreamTopic.CTRL))
        ) {
            val waitBase = maxOf(lastHelloSentMs, ctrlOpenedAtMs)
            val interval = if (smallerKey || lastHelloSentMs > 0L) 1_000L else 750L
            if (waitBase > 0L && t - waitBase >= interval) {
                if (send(arenaHello(), PocStreamTopic.CTRL)) {
                    lastHelloSentMs = t
                    Log.i(
                        TAG,
                        "DITTO_CPP_ARENA ArenaHello retry on rr_ctrl role=${if (smallerKey) "LOWER/connect" else "HIGHER/accept"}",
                    )
                }
            }
        }

        if (phase == Phase.COUNTDOWN) {
            if (t >= countdownUntilMs) {
                beginLive()
            } else {
                val secs = ceil((countdownUntilMs - t).coerceAtLeast(0L) / 1000.0).toInt().coerceAtLeast(1)
                if (secs != lastCountdownShown) {
                    lastCountdownShown = secs
                    publishUi()
                }
            }
        }

        if (phase != Phase.FINISHED && !streamsStopped && t - lastLivenessMs >= 1_000) {
            lastLivenessMs = t
            val verdict = liveness.check(streamGenerations.keys.toList(), t)
            verdict.peers.forEach { peer ->
                Log.w(TAG, "DITTO_CPP_ARENA peer silent for ${PocStreamLiveness.PEER_SILENCE_MS / 1_000} s; closing its streams")
                PocStreamTopic.entries.forEach { topic -> closeQuietStream(PocStreamKey(peer, topic)) }
            }
            verdict.streams.forEach { key ->
                Log.w(
                    TAG,
                    "DITTO_CPP_ARENA ${key.topic.wire} silent for ${PocStreamLiveness.STREAM_SILENCE_MS / 1_000} s; closing half-open stream",
                )
                closeQuietStream(key)
            }
        }

        if (!streamsStopped && t - lastPingMs >= 1_000) {
            lastPingMs = t
            PocStreamTopic.entries.forEach { topic ->
                if (streamGenerations.containsKey(PocStreamKey(opponent.peerKey, topic))) {
                    if (send(Envelope(ping = Ping(client_time_ms = nowMs32())), topic) &&
                        topic == PocStreamTopic.CTRL && dqlOpStartedMs.get() > 0L
                    ) {
                        pingsDuringDql++
                    }
                }
            }
        }

        val hero = hero ?: return
        val mine = hero.view(t)
        tickCount++
        val sendState = tickCount % 3 != 0
        if (sendState && !streamsStopped) {
            send(
                Envelope(arena_state = ArenaState(
                    hp = mine.hp,
                    max_hp = mine.maxHp,
                    power_tenths = mine.powerMilli / 100,
                    glow = if (mine.glowing) protoElement(mine.weakness) else com.ditto.runeraid.proto.Element.ELEMENT_UNSPECIFIED,
                    knocked_out = mine.knockedOut,
                    shielded = mine.shielded,
                )),
                PocStreamTopic.LIVE,
            )
        }
        if (!streamsStopped && (aimCard != 0 || stopsToSend > 0)) {
            if (aimCard == 0) stopsToSend--
            send(Envelope(arena_aim = ArenaAim(card_id = aimCard, progress = aimProgress)), PocStreamTopic.LIVE)
        }

        if (phase == Phase.LIVE) {
            lastLiveElapsedMs = (t - liveSinceMs).coerceAtLeast(0L)
            if (testSuddenS > 0 && !suddenDone && ends.mine == null && t - liveSinceMs >= testSuddenS * 1000L) {
                suddenDone = true
                hero.testKnockOut(t)
                Log.i(TAG, "DITTO_CPP_ARENA test knockout after $testSuddenS s (arenaSudden)")
            }
            if (!liveMode) {
                val elapsed = t - heroStartMs
                while (replayIndex < replay.size && replay[replayIndex].atMs <= elapsed && ends.mine == null) {
                    when (val event = replay[replayIndex++]) {
                        is ArenaReplayEvent.Aim -> {
                            val card = balance.card(event.cardId)
                            send(Envelope(arena_aim = ArenaAim(card_id = card.wireId, progress = event.progress)), PocStreamTopic.LIVE)
                        }
                        is ArenaReplayEvent.Cast -> cast(event.cardId)
                    }
                }
            } else if (effectiveBotMode && ends.mine == null && !hero.knockedOut) {
                autoPlayTick(mine, t)
            }

            if (hero.knockedOut) endMine(dead = true)
            else if (t - liveSinceMs >= balance.arena.matchMs) endMine(dead = false)
            publishUi()
        }
        resolve()
    }

    private fun autoPlayTick(mine: ArenaHeroView, t: Long) {
        if (t - lastAutoCastMs < 1_500L) return
        val bot = arenaBot ?: ArenaBot(balance).also { arenaBot = it }
        val wireId = bot.pick(mine.hand, mine.powerMilli, mine.hpPerMille, mine.shielded, opponentGlow) ?: return
        val pick = balance.cardByWireId(wireId) ?: return
        lastAutoCastMs = t
        aimCard = pick.wireId
        aimProgress = 1f
        cast(pick.id)
        aimCard = 0
        stopsToSend = 3
    }

    private fun closeQuietStream(key: PocStreamKey) {
        val generation = streamGenerations[key] ?: return
        topicStates.beginClosing(key)
        if (!NativeDitto.dropStream(key.peer, key.topic.wire, generation, false)) {
            Log.i(TAG, "DITTO_CPP_ARENA quiet ${key.topic.wire} generation=$generation already left native active set")
        }
    }

    private fun cast(cardId: String) {
        val hero = hero ?: return
        if (phase != Phase.LIVE || ends.mine != null) return
        val card = balance.cards.firstOrNull { it.id == cardId } ?: return
        val t = now()
        when (hero.prepareCast(card.wireId, t)) {
            CastStatus.OK -> if (!hero.sendsToOpponent(card.wireId)) {
                val entry = ++logSeq
                send(
                    Envelope(arena_note = ArenaNote(log_seq = entry, at_ms = (t - heroStartMs).toInt(), card_id = card.wireId)),
                    PocStreamTopic.CTRL,
                )
                lastResultFeedback = CocosReplayFeedback("${card.name}!", true, false, nextFeedbackSeq++, hitTaken = false)
                val elem = card.element?.name?.lowercase()
                val healPct = card.selfHealPct + card.soloHealPct + card.partyHealPct
                when {
                    card.blockMs > 0 || card.dodgeMs > 0 || card.guardMs > 0 || card.tauntMs > 0 -> eventBuffer.add(
                        t,
                        CocosPresentationEvent(
                            seq = nextEventSeq++,
                            kind = CocosEventKind.SHIELD,
                            actor = CocosEventSide.LOCAL,
                            target = CocosEventSide.LOCAL,
                            cardId = card.id,
                            cardName = card.name,
                            element = elem,
                            label = card.name.uppercase(),
                        ),
                    )
                    healPct > 0 -> {
                        val healed = maxOf(1, hero.view(t).maxHp * healPct / 100)
                        eventBuffer.add(
                            t,
                            CocosPresentationEvent(
                                seq = nextEventSeq++,
                                kind = CocosEventKind.HEAL,
                                actor = CocosEventSide.LOCAL,
                                target = CocosEventSide.LOCAL,
                                cardId = card.id,
                                cardName = card.name,
                                element = elem,
                                amount = healed,
                                label = "+${NumberText.grouped(healed)}",
                            ),
                        )
                    }
                    else -> eventBuffer.add(
                        t,
                        CocosPresentationEvent(
                            seq = nextEventSeq++,
                            kind = CocosEventKind.CAST,
                            actor = CocosEventSide.LOCAL,
                            target = CocosEventSide.LOCAL,
                            cardId = card.id,
                            cardName = card.name,
                            element = elem,
                            label = "${card.name}!",
                        ),
                    )
                }
                Log.i(TAG, "DITTO_CPP_ARENA self cast=$cardId log=$entry")
            } else {
                val id = nextCastId++
                val stamp = clock.tick(matchNowMs())
                witness?.iCast(id, card.wireId, 1f, t)
                val entry = ++logSeq
                val sent = send(
                    Envelope(arena_cast = ArenaCast(
                        cast_id = id,
                        card_id = card.wireId,
                        multiplier = 1f,
                        hlc = HlcStamp(ms = stamp.ms, counter = stamp.counter),
                        at_ms = (t - heroStartMs).toInt(),
                        log_seq = entry,
                    )),
                    PocStreamTopic.CTRL,
                )
                if (sent) {
                    pending[id] = card
                    eventBuffer.add(
                        t,
                        CocosPresentationEvent(
                            seq = nextEventSeq++,
                            kind = CocosEventKind.CAST,
                            actor = CocosEventSide.LOCAL,
                            target = CocosEventSide.OPPONENT,
                            cardId = card.id,
                            cardName = card.name,
                            element = card.element?.name?.lowercase(),
                        ),
                    )
                }
                Log.i(TAG, "DITTO_CPP_ARENA cast id=$id card=$cardId hlc=$stamp log=$entry sent=$sent")
            }
            CastStatus.NO_POWER -> {
                if (liveMode) {
                    lastResultFeedback = CocosReplayFeedback(
                        "${card.name}: not enough power",
                        false,
                        false,
                        nextFeedbackSeq++,
                        hitTaken = false,
                    )
                    eventBuffer.add(
                        t,
                        CocosPresentationEvent(
                            seq = nextEventSeq++,
                            kind = CocosEventKind.FAIL,
                            actor = CocosEventSide.LOCAL,
                            target = CocosEventSide.LOCAL,
                            cardId = card.id,
                            cardName = card.name,
                            label = "NO POWER",
                        ),
                    )
                } else {
                    Log.w(TAG, "DITTO_CPP_ARENA replay cast $cardId skipped: no power")
                }
            }
            else -> Log.w(TAG, "DITTO_CPP_ARENA cast $cardId skipped: invalid")
        }
        if (!liveMode) send(Envelope(arena_aim = ArenaAim(card_id = 0, progress = 0f)), PocStreamTopic.LIVE)
        publishUi()
    }

    // ---- Two-ended result, witness and records ----

    private fun endMine(dead: Boolean) {
        if (ends.mine != null) return
        val hero = hero ?: return
        val id = activeMatchId ?: return
        val t = now()
        val end = if (dead) ArenaEnd(clock.tick(matchNowMs()), 0) else ArenaEnd(null, hero.view(t).hpPerMille)
        if (!ends.iEnded(end, t)) return
        endAtMs = t - heroStartMs
        endLogSeq = logSeq
        writeMatch(buildJsonObject {
            put("_id", matchIdJson(id))
            put("ends", JsonObject(mapOf(identity.playerId to buildJsonObject {
                put("dead", dead)
                put("ms", end.death?.ms ?: 0)
                put("counter", end.death?.counter ?: 0)
                put("hp", end.hpPerMille)
                put("at", endAtMs)
                put("seq", endLogSeq)
            })))
        })
        Log.i(TAG, "DITTO_CPP_ARENA my end=$end at=$endAtMs log=$endLogSeq")
        sendEnd()
    }

    private fun sendEnd() {
        val opponent = opponent ?: return
        val end = ends.mine ?: return
        endSentMs = now()
        send(
            Envelope(arena_ko = ArenaKo(
                knocked_out_by = opponent.playerId.encodeToByteArray().toByteString(),
                hlc = end.death?.let { HlcStamp(ms = it.ms, counter = it.counter) },
                standing = end.death == null,
                hp_per_mille = end.hpPerMille,
                at_ms = endAtMs.toInt(),
                log_seq = endLogSeq,
            )),
            PocStreamTopic.CTRL,
        )
    }

    private fun theyEnded(dead: Boolean, stamp: Hlc?, hpPerMille: Int, atMs: Long, theirLogSeq: Int, fromStream: Boolean) {
        if (ends.theirs != null) {
            if (fromStream && phase == Phase.FINISHED) sendEnd()
            return
        }
        val t = now()
        val isDead = dead && stamp != null
        val claimed = ArenaEnd(if (isDead) stamp else null, if (isDead) 0 else hpPerMille)
        val replayed = witness?.theirEnd(
            isDead,
            stamp?.ms ?: 0,
            stamp?.counter ?: 0,
            hpPerMille,
            atMs,
            theirLogSeq,
            t,
            matchNowMs() - t,
            smallerKey || clockOffset.offsetMs != null,
        )
        if (replayed != null && replayed != claimed) {
            Log.w(TAG, "DITTO_CPP_ARENA witness end claim=$claimed replay=$replayed (report remains authoritative)")
        }
        ends.theyEnded(claimed)
        Log.i(TAG, "DITTO_CPP_ARENA their end=$claimed source=${if (fromStream) "ArenaKo" else "document"}")
        resolve()
    }

    private fun resolve() {
        if (phase == Phase.FAILED) return
        val hero = hero ?: return
        val opponent = opponent ?: return
        if (phase != Phase.LIVE && !(phase == Phase.FINISHED && unconfirmed)) return
        docEnd?.let { end ->
            if (ends.theirs == null && now() - end.seenMs >= DOC_END_AFTER_MS) {
                docEnd = null
                theyEnded(end.dead, end.stamp, end.hpPerMille, end.atMs, end.logSeq, fromStream = false)
                return
            }
        }
        if (phase == Phase.LIVE) {
            if (hero.knockedOut) endMine(dead = true)
            else if (ends.theirs != null) endMine(dead = false)
        }
        when (val verdict = ends.verdict(now())) {
            EndVerdict.Waiting -> if (ends.mine != null && now() - endSentMs >= ArenaEndRules.RESEND_MS) sendEnd()
            EndVerdict.NoAnswer -> if (liveMode) {
                if (phase == Phase.LIVE) {
                    unconfirmed = true
                    Log.w(
                        TAG,
                        "DITTO_CPP_ARENA no end from ${opponent.name} after ${ArenaEndRules.GIVE_UP_MS} ms; showing unconfirmed result",
                    )
                    lastResultFeedback = CocosReplayFeedback(
                        "No result: lost the connection to ${opponent.name}",
                        false,
                        false,
                        nextFeedbackSeq++,
                        hitTaken = false,
                    )
                    finish(ArenaResult.DRAW, opponent, confirmed = false)
                }
            } else if (!noAnswerLogged) {
                noAnswerLogged = true
                Log.w(TAG, "DITTO_CPP_ARENA waiting for the other end after ${ArenaEndRules.GIVE_UP_MS} ms; no result written")
            }
            is EndVerdict.Decided -> {
                if (phase == Phase.FINISHED && !unconfirmed) return
                val result = verdict.result
                val theyAreDown = ends.theirs?.death != null && result == ArenaResult.WIN
                if (ends.doubleKnockout) {
                    if (result == ArenaResult.WIN) {
                        hero.voidKnockout()
                        lastResultFeedback = CocosReplayFeedback(
                            "Double knockout: ${opponent.name} went down first",
                            true,
                            false,
                            nextFeedbackSeq++,
                            hitTaken = false,
                        )
                    } else {
                        koBlow?.let { hero.voidBlow(it.first, it.second) }
                        lastHitTakenFeedback = CocosReplayFeedback(
                            "Double knockout: you went down first",
                            false,
                            false,
                            nextFeedbackSeq++,
                            hitTaken = false,
                        )
                    }
                }
                if (theyAreDown) opponentKnockedOut = true
                unconfirmed = false
                Log.i(TAG, "DITTO_CPP_ARENA decided by ArenaEndRules mine=${ends.mine} theirs=${ends.theirs} result=${result.name}")
                finish(result, opponent, confirmed = true)
            }
        }
    }

    private fun finish(
        result: ArenaResult,
        opponent: Opponent,
        confirmed: Boolean,
        cleanupTeardown: Boolean = false,
    ) {
        val hero = hero ?: return
        val id = activeMatchId ?: return
        val first = phase == Phase.LIVE
        if (!first && phase != Phase.FINISHED) return
        phase = Phase.FINISHED
        finishedResult = if (confirmed) result else null
        val mine = hero.view(now())
        if (first && liveMode && !cleanupTeardown) {
            lingerTask?.cancel(false)
            lingerTask = session.schedule(
                {
                    runOnSession {
                        if (!closed.get() && phase == Phase.FINISHED) stopStreams()
                    }
                },
                FINISH_LINGER_MS,
                TimeUnit.MILLISECONDS,
            )
        }
        if (!resultsWritten || confirmed) {
            resultsWritten = true
            writeMatch(
                buildJsonObject {
                    put("_id", matchIdJson(id))
                    put("status", "done")
                    put("results", JsonObject(mapOf(identity.playerId to buildJsonObject {
                        put("placed", if (result == ArenaResult.WIN) 1 else 2)
                        put("kos", if (result == ArenaResult.WIN && ends.theirs?.death != null) 1 else 0)
                        put("damage", hero.damageDealt)
                        put("weaknessHits", hero.weaknessHits)
                        put("confirmed", confirmed)
                        put("verified", witness?.verified == true)
                        put("dispute", witness?.dispute)
                    })))
                },
                ignoreClosed = cleanupTeardown,
            )
            val damageDealt = hero.damageDealt
            val weaknessHits = hero.weaknessHits
            val verified = witness?.verified == true
            val dispute = witness?.dispute
            val hasBots = effectiveBotMode || opponentBot
            val opHeroId = opponentHeroId.ifEmpty { opponent.playerId }
            val playedAtMs = System.currentTimeMillis()
            val meSide = ArenaSide(
                heroId = identity.heroId,
                deviceCode = identity.deviceCode,
                characterName = localName,
                classId = localClassId,
                portraitId = localPortraitId,
            )
            val saveRecordTask = {
                val opponentDeviceCode = runCatching {
                    PocPeerMetadata.deviceCodeForPeer(NativeDitto.presencePeersJson(), opponent.peerKey)
                }.getOrDefault("")
                val record = ArenaRecord(
                    matchId = id,
                    playedAtMs = playedAtMs,
                    eventName = localEventName,
                    me = meSide,
                    opponent = ArenaSide(opHeroId, opponentDeviceCode, opponent.name, opponent.classId, opponent.portraitId),
                    outcome = result,
                    hpLeft = mine.hp,
                    damageDealt = damageDealt,
                    hasBots = hasBots,
                    codeHash = null,
                )
                if (!liveMode) expectedRecord = record
                val recordDoc = Json.parseToJsonElement(RecordDocs.arenaWriteJson(record)).jsonObject
                if (writeEssentialSync(RecordDocs.ARENA_RESULTS, recordDoc, "record", ignoreClosed = cleanupTeardown)) {
                    Log.i(
                        TAG,
                        "DITTO_CPP_ARENA record saved id=$id/${record.me.heroId} outcome=${result.name} " +
                            "confirmed=$confirmed hasBots=$hasBots event=${localEventName ?: "<none>"} codeHash=null",
                    )
                    logLeaderboard(localEventName)
                }
            }
            if (cleanupTeardown) submitCleanupToDqlIo(saveRecordTask)
            else submitToDqlIo("saveRecordAndLeaderboard", saveRecordTask)
            Log.i(
                TAG,
                "DITTO_CPP_ARENA FINISH match=$id result=${result.name} confirmed=$confirmed hp=${mine.hp} " +
                    "damage=$damageDealt weakness=$weaknessHits replayVerified=$verified dispute=$dispute log=$logSeq",
            )
            logCallbackLatency("finish")
        }
        if (!cleanupTeardown) publishUi()
    }

    private fun refreshPeerRoute(peerKey: String) {
        runCatching {
            val (device, transports) = PocPeerMetadata.peerRouteForPeer(NativeDitto.presencePeersJson(), peerKey)
            cachedPeerDevice = device
            cachedPeerTransports = transports
        }
    }

    private fun scheduleFloodTest() {
        val spec = floodTest ?: return
        if (floodScheduled) return
        floodScheduled = true
        val parts = spec.split(":")
        val op = parts.getOrNull(0) ?: return
        val value = parts.getOrNull(1)?.toIntOrNull() ?: return
        when (op) {
            "send_ctrl" -> {
                val count = value.coerceIn(1, 5_000)
                session.schedule(
                    {
                        runOnSession {
                            if (closed.get() || phase != Phase.LIVE) return@runOnSession
                            var sent = 0
                            for (i in 1..count) {
                                val ok = send(
                                    Envelope(
                                        arena_note = ArenaNote(
                                            log_seq = ++logSeq,
                                            at_ms = (now() - heroStartMs).toInt(),
                                            cast_id = 0,
                                        ),
                                    ),
                                    PocStreamTopic.CTRL,
                                )
                                if (ok) sent++ else break
                            }
                            Log.i(TAG, "DITTO_CPP_ARENA FLOOD_TEST send_ctrl sent=$sent requested=$count")
                        }
                    },
                    500L,
                    TimeUnit.MILLISECONDS,
                )
            }
            "send_live" -> {
                val count = value.coerceIn(1, 5_000)
                session.schedule(
                    {
                        runOnSession {
                            if (closed.get() || phase != Phase.LIVE) return@runOnSession
                            val h = hero ?: return@runOnSession
                            val view = h.view(now())
                            var sent = 0
                            for (i in 1..count) {
                                val ok = send(
                                    Envelope(
                                        arena_state = ArenaState(
                                            hp = view.hp,
                                            max_hp = view.maxHp,
                                            power_tenths = view.powerMilli / 100,
                                            glow = if (view.glowing) protoElement(view.weakness) else com.ditto.runeraid.proto.Element.ELEMENT_UNSPECIFIED,
                                            knocked_out = view.knockedOut,
                                            shielded = view.shielded,
                                        ),
                                    ),
                                    PocStreamTopic.LIVE,
                                )
                                if (ok) sent++ else break
                            }
                            Log.i(TAG, "DITTO_CPP_ARENA FLOOD_TEST send_live sent=$sent requested=$count")
                        }
                    },
                    500L,
                    TimeUnit.MILLISECONDS,
                )
            }
            "stall_session" -> {
                val stallMs = value.coerceIn(50, 2_000).toLong()
                session.schedule(
                    {
                        runOnSession {
                            if (closed.get() || phase != Phase.LIVE) return@runOnSession
                            Log.i(TAG, "DITTO_CPP_ARENA FLOOD_TEST stalling poc-arena-session for ${stallMs}ms")
                            Thread.sleep(stallMs)
                            Log.i(
                                TAG,
                                "DITTO_CPP_ARENA FLOOD_TEST stall complete liveReceived=${liveReceivedCount.get()} " +
                                    "liveDrained=$liveDrainedCount ctrlReceived=${ctrlReceivedCount.get()}",
                            )
                        }
                    },
                    350L,
                    TimeUnit.MILLISECONDS,
                )
            }
        }
    }

    private fun logCallbackLatency(reason: String) {
        if (callbackLatencyLogged) return
        callbackLatencyLogged = true
        val summary = PocLatencySummary.fromNanos(callbackToPublishSamplesNs)
        val liveRx = liveReceivedCount.get()
        val ctrlRx = ctrlReceivedCount.get()
        val conflated = (liveRx - liveDrainedCount).coerceAtLeast(0L)
        if (summary != null) {
            Log.i(
                TAG,
                "DITTO_CPP_ARENA CALLBACK_TO_PUBLISH reason=$reason count=${summary.count} " +
                    "p50_ms=${"%.2f".format(summary.p50Ms)} p95_ms=${"%.2f".format(summary.p95Ms)} " +
                    "p99_ms=${"%.2f".format(summary.p99Ms)} max_ms=${"%.2f".format(summary.maxMs)} " +
                    "liveRx=$liveRx liveDrained=$liveDrainedCount liveConflated=$conflated ctrlRx=$ctrlRx",
            )
        } else {
            Log.i(
                TAG,
                "DITTO_CPP_ARENA CALLBACK_TO_PUBLISH reason=$reason count=0 " +
                    "liveRx=$liveRx liveDrained=$liveDrainedCount liveConflated=$conflated ctrlRx=$ctrlRx",
            )
        }
        val rttSummary = PocLatencySummary.fromMillis(matchRttSamplesMs)
        if (rttSummary != null) {
            val route = cachedPeerTransports.joinToString("+").ifEmpty { "routed" }
            val peerName = cachedPeerDevice.ifEmpty { opponent?.name ?: "<none>" }
            Log.i(
                TAG,
                "DITTO_CPP_ARENA RTT_SUMMARY reason=$reason match=${activeMatchId ?: "<none>"} " +
                    "peer=$peerName transports=$route count=${rttSummary.count} " +
                    "p50_ms=${"%.1f".format(rttSummary.p50Ms)} p95_ms=${"%.1f".format(rttSummary.p95Ms)} " +
                    "p99_ms=${"%.1f".format(rttSummary.p99Ms)} max_ms=${"%.1f".format(rttSummary.maxMs)}",
            )
        }
    }

    private fun logLeaderboard(eventName: String?) {
        runCatching {
            val arenaResultsJson = NativeDitto.execute("SELECT * FROM ${RecordDocs.ARENA_RESULTS}", "")
            val runsJson = NativeDitto.execute("SELECT * FROM ${RecordDocs.RUNS}", "")
            val board = PocArenaLeaderboard.rankFromJsonArrays(arenaResultsJson, runsJson, eventName)
            val summary = board.take(5).joinToString(", ") {
                "#${it.rank} ${it.name}(${it.wins}W/${it.matches}M/${it.winPercent}%)"
            }.ifEmpty { "<empty>" }
            Log.i(
                TAG,
                "DITTO_CPP_ARENA LEADERBOARD event=${eventName ?: "<all>"} entries=${board.size} top=[$summary]",
            )
        }.onFailure { error ->
            Log.w(TAG, "DITTO_CPP_ARENA LEADERBOARD failed: ${error.message}")
        }
    }

    private fun verifyRecords(id: String) {
        val expected = expectedRecord ?: return
        val opponent = opponent ?: return
        val opponentId = opponentHeroId.ifEmpty { return }
        val records = select(RESULTS_QUERY, buildJsonObject { put("matchId", id) })
            .mapNotNull { RecordDocs.arenaFromJson(it.toString()) }
            .filter { it.matchId == id }
        if (records.size != 2 || !PocArenaChecks.exactlyOneRecordPerHero(records)) return
        val mine = records.firstOrNull { it.me.heroId == identity.heroId } ?: return
        val theirs = records.firstOrNull { it.me.heroId == opponentId } ?: return
        check(PocArenaChecks.isConsistentPair(mine, theirs)) { "The two records are not one consistent pair" }
        check(mine == expected) { "C++ record changed after its write" }
        val match = select(MATCH_QUERY, matchArguments(id)).singleOrNull() ?: return
        val results = match["results"] as? JsonObject ?: return
        if (results.size != 2 || results.keys != setOf(identity.playerId, opponent.playerId)) return
        val myPlayerResult = results[identity.playerId] as? JsonObject ?: return
        val theirPlayerResult = results[opponent.playerId] as? JsonObject ?: return
        if (myPlayerResult["confirmed"]?.jsonPrimitive?.booleanOrNull != true ||
            theirPlayerResult["confirmed"]?.jsonPrimitive?.booleanOrNull != true
        ) return
        val claims = select(CLAIMS_QUERY, buildJsonObject { put("matchId", id) })
        check(claims.isEmpty()) { "The recovery POC created a claim" }
        if (!recoverySatisfied()) return
        if (recordsPass.compareAndSet(false, true)) {
            Log.i(
                TAG,
                "DITTO_CPP_ARENA RECORDS PASS match=$id records=2 exactlyOnePerHero=true " +
                    "outcomes=${mine.outcome.name}/${theirs.outcome.name} complementary=true confirmedEnds=true noClaims=true",
            )
            recoveryFault?.let { fault ->
                Log.i(
                    TAG,
                    "DITTO_CPP_ARENA RECOVERY PASS match=$id scenario=${fault.mode.scenario} " +
                        "role=${if (smallerKey) "LOWER/connect" else "HIGHER/accept"} reopened=true " +
                        "activeAtReopen=$recoveryActiveStreams reconnectAttempts=$reconnectAttempts " +
                        "ctrlOpens=${openCounts[PocStreamKey(opponent.peerKey, PocStreamTopic.CTRL)]} " +
                        "liveOpens=${openCounts[PocStreamKey(opponent.peerKey, PocStreamTopic.LIVE)]} " +
                        "staleOpens=$staleOpens staleMessages=$staleMessages staleCloses=$staleCloses " +
                        "duplicateRecords=false duplicateClaims=false",
                )
            }
        }
    }

    private fun recoverySatisfied(): Boolean {
        val fault = recoveryFault ?: return true
        val peer = opponent?.peerKey ?: return false
        if (!faultFired || !faultRecovered || recoveryActiveStreams != 2) return false
        if (openCounts[PocStreamKey(peer, PocStreamTopic.CTRL)] != 1 ||
            openCounts[PocStreamKey(peer, PocStreamTopic.LIVE)] != 2
        ) return false
        if (fault.mode == PocRecoveryFault.Mode.ABANDON && (staleMessages == 0 || staleCloses == 0)) return false
        return true
    }

    private fun fail(message: String, error: Throwable? = null) {
        if (phase == Phase.FAILED) return
        phase = Phase.FAILED
        errorText = message
        Log.e(TAG, "DITTO_CPP_ARENA FAIL match=${activeMatchId ?: "<none>"}: $message", error)
        logCallbackLatency("fail")
        stopStreams()
        publishUi()
    }

    // ---- Cocos UI snapshot publishing ----

    private fun publishUi() {
        if (!useBridge || closed.get()) return
        val t = now()
        val opp = opponent
        val localView = hero?.view(t) ?: ArenaHeroView(
            hp = localMaxHp,
            maxHp = localMaxHp,
            powerMilli = 0,
            hand = emptyList(),
            weakness = Element.PHYSICAL,
            glowing = false,
            knockedOut = false,
        )
        val oppView = if (opp != null) {
            ArenaHeroView(
                hp = opponentHp,
                maxHp = maxOf(1, opponentMaxHp),
                powerMilli = 0,
                hand = emptyList(),
                weakness = opponentGlow ?: Element.PHYSICAL,
                glowing = opponentGlow != null,
                knockedOut = opponentKnockedOut,
                shielded = opponentShielded,
            )
        } else {
            ArenaHeroView(
                hp = 1,
                maxHp = 1,
                powerMilli = 0,
                hand = emptyList(),
                weakness = Element.PHYSICAL,
                glowing = false,
                knockedOut = false,
            )
        }
        val uiPhase: CocosReplayPhase
        val countdownSeconds: Int
        val elapsedMs: Long
        var result: ArenaResult? = null
        var resultFeedback = lastResultFeedback
        var header = lastRttMs?.let { "ARENA PVP · $it ms" } ?: "ARENA PVP · NO HOST"

        when (phase) {
            Phase.WAITING -> {
                uiPhase = CocosReplayPhase.WAITING
                countdownSeconds = 0
                elapsedMs = 0L
            }
            Phase.CONNECTING -> {
                uiPhase = CocosReplayPhase.CONNECTING
                countdownSeconds = 0
                elapsedMs = 0L
            }
            Phase.COUNTDOWN -> {
                uiPhase = CocosReplayPhase.COUNTDOWN
                countdownSeconds = ceil((countdownUntilMs - t).coerceAtLeast(0L) / 1000.0).toInt().coerceAtLeast(1)
                elapsedMs = 0L
            }
            Phase.LIVE -> {
                uiPhase = CocosReplayPhase.LIVE
                countdownSeconds = 0
                elapsedMs = (t - liveSinceMs).coerceAtLeast(0L)
            }
            Phase.FINISHED -> {
                uiPhase = CocosReplayPhase.FINISHED
                countdownSeconds = 0
                elapsedMs = lastLiveElapsedMs.coerceIn(0L, balance.arena.matchMs)
                result = finishedResult ?: ArenaResult.DRAW
            }
            Phase.FAILED -> {
                uiPhase = CocosReplayPhase.FINISHED
                countdownSeconds = 0
                elapsedMs = lastLiveElapsedMs.coerceIn(0L, balance.arena.matchMs)
                result = ArenaResult.DRAW
                header = "ARENA PVP · ERROR"
                resultFeedback = CocosReplayFeedback(
                    errorText ?: "Match failed",
                    good = false,
                    combo = false,
                    seq = nextFeedbackSeq,
                    hitTaken = false,
                )
            }
        }

        val incomingCard = incomingCardWireId.takeIf { it != 0 }?.let { balance.cardByWireId(it)?.id }
        val incomingVisible = opp != null && incomingCardWireId != 0 && t - incomingAtMs <= 500L
        val state = CocosReplayState(
            phase = uiPhase,
            elapsedMs = elapsedMs,
            countdownSeconds = countdownSeconds,
            local = localView,
            opponent = oppView,
            incomingCard = incomingCard,
            incomingAtMs = incomingAtMs,
            incomingVisible = incomingVisible,
            lastResult = resultFeedback,
            lastHitTaken = lastHitTakenFeedback,
            result = result,
            id = activeMatchId ?: "live",
            matchId = activeMatchId,
            stage = CocosArenaStage.pick(matchSeed, stageOverride),
            localSide = CocosArenaSideConfig(localName, localClassId, localPortraitId),
            opponentSide = if (opp != null) {
                CocosArenaSideConfig(opp.name, opp.classId, opp.portraitId)
            } else {
                CocosArenaSideConfig("?", "warrior", 1)
            },
            header = header,
            interactive = uiPhase == CocosReplayPhase.LIVE && !effectiveBotMode && ends.mine == null,
            events = eventBuffer.snapshot(t),
        )
        CocosReplayBridge.publishLiveState(state)
        val receivedNs = activeInboundReceivedNs
        if (receivedNs > 0L && callbackToPublishSamplesNs.size < 4_096) {
            callbackToPublishSamplesNs.add((SystemClock.elapsedRealtimeNanos() - receivedNs).coerceAtLeast(0L))
        }
    }

    // ---- Helpers ----

    private fun matchIdJson(id: String) = buildJsonObject {
        put("eventId", EVENT_ID)
        put("matchId", id)
    }

    private fun matchArguments(id: String) = buildJsonObject {
        put("eventId", EVENT_ID)
        put("matchId", id)
    }

    private fun protoHeroClass(classId: String): HeroClass = when (classId) {
        "mage" -> HeroClass.HERO_CLASS_MAGE
        "cleric" -> HeroClass.HERO_CLASS_CLERIC
        "rogue" -> HeroClass.HERO_CLASS_ROGUE
        "druid" -> HeroClass.HERO_CLASS_DRUID
        "warlock" -> HeroClass.HERO_CLASS_WARLOCK
        "ranger" -> HeroClass.HERO_CLASS_RANGER
        "monk" -> HeroClass.HERO_CLASS_MONK
        else -> HeroClass.HERO_CLASS_WARRIOR
    }

    private fun elementOf(e: com.ditto.runeraid.proto.Element): Element? = when (e) {
        com.ditto.runeraid.proto.Element.ELEMENT_PHYSICAL -> Element.PHYSICAL
        com.ditto.runeraid.proto.Element.ELEMENT_FIRE -> Element.FIRE
        com.ditto.runeraid.proto.Element.ELEMENT_ICE -> Element.ICE
        com.ditto.runeraid.proto.Element.ELEMENT_HOLY -> Element.HOLY
        com.ditto.runeraid.proto.Element.ELEMENT_POISON -> Element.POISON
        com.ditto.runeraid.proto.Element.ELEMENT_NATURE -> Element.NATURE
        com.ditto.runeraid.proto.Element.ELEMENT_SHADOW -> Element.SHADOW
        else -> null
    }

    private fun protoElement(element: Element): com.ditto.runeraid.proto.Element = when (element) {
        Element.PHYSICAL -> com.ditto.runeraid.proto.Element.ELEMENT_PHYSICAL
        Element.FIRE -> com.ditto.runeraid.proto.Element.ELEMENT_FIRE
        Element.ICE -> com.ditto.runeraid.proto.Element.ELEMENT_ICE
        Element.HOLY -> com.ditto.runeraid.proto.Element.ELEMENT_HOLY
        Element.POISON -> com.ditto.runeraid.proto.Element.ELEMENT_POISON
        Element.NATURE -> com.ditto.runeraid.proto.Element.ELEMENT_NATURE
        Element.SHADOW -> com.ditto.runeraid.proto.Element.ELEMENT_SHADOW
    }

    private fun now() = SystemClock.elapsedRealtime()
    private fun nowMs32() = now().toInt()
    private fun matchNowMs(): Long {
        val mine = now()
        if (smallerKey) return mine
        val offset = clockOffset.offsetMs ?: return clock.last.ms
        return mine + offset
    }

    companion object {
        private const val TAG = "RuneRaid"
        private const val EVENT_ID = "dev"
        private const val PROTOCOL_VERSION = 8
        private const val DOC_END_AFTER_MS = 1_500L
        private const val FINISH_LINGER_MS = 5_000L
        private const val WRITE_ATTEMPTS = 3
        private const val WRITE_RETRY_MS = 400L
        private const val DQL_OP_TIMEOUT_MS = 5_000L
        private const val MATCH_SUBSCRIPTION_QUERY = "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId"
        private const val MATCH_QUERY =
            "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId AND _id.matchId = :matchId"
        private const val RESULTS_QUERY = "SELECT * FROM arenaResults WHERE _id.matchId = :matchId"
        private const val CLAIMS_QUERY = "SELECT * FROM claims WHERE recordId = :matchId"
    }
}
