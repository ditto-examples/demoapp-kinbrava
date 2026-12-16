package com.ditto.runeraid.cocos

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.ditto.runeraid.replay.ArenaReplay
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.stats.RecordDocs
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class PocLiveArenaConfig(
    val tcpConnect: String? = null,
    val listenTcp: Boolean = false,
    val profile: String? = null,
    val transports: String? = null,
    val heroName: String? = null,
    val classId: String? = null,
    val portraitId: Int? = null,
    val eventName: String? = null,
    val eventOverrideSet: Boolean = false,
    val autoPlay: Boolean? = null,
    val persistIdentity: Boolean = false,
    val stageOverride: String? = null,
    val testSuddenS: Int = 0,
    val testDelayMs: Long = 0L,
    val recovery: String? = null,
    val dqlDelay: String? = null,
    val floodTest: String? = null,
    val streamRaceTest: String? = null,
    val cancelConnectMs: Long = 0L,
    val useBridge: Boolean = true,
)

sealed interface PocMatchAction {
    data class Create(val matchId: String) : PocMatchAction
    data class Join(val targetMatchId: String? = null) : PocMatchAction
}

/**
 * The launcher for C++↔Kotlin/C++ Arena matches and opt-in fault injection.
 *
 * C++ owns only the single Ditto instance, DQL transport, presence, and raw stream bytes; every rule —
 * lobby matching, shared hero/bot/witness, HLC end rules, leaderboard ranking, and Cocos snapshots —
 * lives in [PocArenaSession] and the shared C++ rules.
 */
object PocArenaSmoke {
    private const val TAG = "RuneRaid"

    /** The isolated event of the Task 3/4 scripted smoke. Nothing here is claimable. */
    const val EVENT_NAME = "C++ Arena Smoke 🧪"

    /** The name the Task 3/4 scripted smoke shows in the Arena. */
    const val LOCAL_NAME = ArenaReplay.LOCAL_NAME

    private const val MATCH_ID_ALPHABET = "ACDEFHJKMNPRTUVWXY"
    private const val MATCH_SUBSCRIPTION_QUERY = "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId"

    private val lock = Any()
    private val nextMatchGeneration = AtomicLong(1L)
    private val highestSeenGeneration = AtomicLong(0L)

    @Volatile
    private var session: PocArenaSession? = null
    @Volatile
    private var liveDriver: CocosArenaDriver? = null
    @Volatile
    private var dqlIo: ExecutorService? = null
    @Volatile
    private var rttLog: PocRttLog? = null
    @Volatile
    private var nativeOpened = false
    @Volatile
    private var openProfile: String? = null
    @Volatile
    private var localPeerKey: String = ""

    /**
     * Task 3/4 scripted smoke launcher: `create` or `create:<4–16 character alphanumeric id>` over TCP.
     */
    @JvmStatic
    fun start(
        activity: Activity,
        mode: String,
        tcpServer: String?,
        profile: String?,
        recovery: String?,
        dqlDelay: String? = null,
    ) {
        val matchId = when {
            mode == "create" -> freshMatchId()
            mode.startsWith("create:") -> mode.removePrefix("create:")
            else -> null
        }
        if (matchId == null || !matchId.matches(Regex("[A-Z0-9]{4,16}"))) {
            Log.e(TAG, "DITTO_CPP_ARENA FAIL mode=$mode: expected create or create:<4–16 character alphanumeric id>")
            return
        }
        val profileName = profile?.takeIf { it.matches(Regex("[a-z0-9-]{1,24}")) } ?: "default"
        val recoveryFault = try {
            PocRecoveryFault.parse(recovery)
        } catch (error: IllegalArgumentException) {
            Log.e(TAG, "DITTO_CPP_ARENA FAIL recovery=$recovery: ${error.message}")
            return
        }
        val dqlFault = try {
            PocDqlFault.parse(dqlDelay)
        } catch (error: IllegalArgumentException) {
            Log.e(TAG, "DITTO_CPP_ARENA FAIL dqlDelay=$dqlDelay: ${error.message}")
            return
        }
        val appContext = activity.applicationContext
        val identity = PocArenaIdentity.load(appContext)
        launchSession(
            appContext = appContext,
            action = PocMatchAction.Create(matchId),
            profileName = profileName,
            tcpConnect = tcpServer,
            listenTcp = tcpServer.isNullOrEmpty(),
            transports = PocTransportSelection.fromArg("tcp"),
            identity = identity,
            liveMode = false,
            useBridge = false,
            stageOverride = null,
            testSuddenS = 0,
            testDelayMs = 0L,
            recoveryFault = recoveryFault,
            dqlFault = dqlFault,
        )
    }

    /**
     * Stage 3/4 live Arena launcher: supports `create`, `create:<id>`, `join`, and `join:<id>`,
     * persisted identity/event/bot overrides, real P2P transports, touch casting/aiming, and Cocos rendering.
     */
    @JvmStatic
    fun startLive(activity: Activity, mode: String, config: PocLiveArenaConfig) {
        val action = parseAction(mode)
        if (action == null) {
            Log.e(TAG, "DITTO_CPP_ARENA FAIL mode=$mode: expected create|create:<id>|join|join:<id>")
            return
        }
        val profileName = config.profile?.takeIf { it.matches(Regex("[a-z0-9-]{1,24}")) } ?: "live"
        val recoveryFault = try {
            PocRecoveryFault.parse(config.recovery)
        } catch (error: IllegalArgumentException) {
            Log.e(TAG, "DITTO_CPP_ARENA FAIL recovery=${config.recovery}: ${error.message}")
            return
        }
        val dqlFault = try {
            PocDqlFault.parse(config.dqlDelay)
        } catch (error: IllegalArgumentException) {
            Log.e(TAG, "DITTO_CPP_ARENA FAIL dqlDelay=${config.dqlDelay}: ${error.message}")
            return
        }
        val appContext = activity.applicationContext
        val balance = Balance.default
        val baseIdentity = PocArenaIdentity.load(appContext, balance)
        val overridden = baseIdentity.withOverrides(
            heroName = config.heroName,
            classId = config.classId,
            portraitId = config.portraitId,
            eventName = config.eventName,
            eventOverrideSet = config.eventOverrideSet,
            botMode = config.autoPlay,
            balance = balance,
        )
        val identity = if (config.persistIdentity) {
            PocArenaIdentity.save(appContext, overridden, balance)
        } else {
            overridden
        }
        val transports = PocTransportSelection.fromArg(config.transports)
        logMissingTransportPermissions(appContext, transports)
        launchSession(
            appContext = appContext,
            action = action,
            profileName = profileName,
            tcpConnect = config.tcpConnect,
            listenTcp = config.listenTcp,
            transports = transports,
            identity = identity,
            liveMode = true,
            useBridge = config.useBridge,
            stageOverride = config.stageOverride,
            testSuddenS = config.testSuddenS,
            testDelayMs = config.testDelayMs,
            recoveryFault = recoveryFault,
            dqlFault = dqlFault,
            floodTest = config.floodTest,
            streamRaceTest = config.streamRaceTest,
            cancelConnectMs = config.cancelConnectMs,
        )
    }

    private fun launchSession(
        appContext: Context,
        action: PocMatchAction,
        profileName: String,
        tcpConnect: String?,
        listenTcp: Boolean,
        transports: PocTransportSelection,
        identity: PocArenaIdentity,
        liveMode: Boolean,
        useBridge: Boolean,
        stageOverride: String?,
        testSuddenS: Int,
        testDelayMs: Long,
        recoveryFault: PocRecoveryFault?,
        dqlFault: PocDqlFault?,
        floodTest: String? = null,
        streamRaceTest: String? = null,
        cancelConnectMs: Long = 0L,
    ) {
        synchronized(lock) {
            session?.let { previous ->
                Log.i(TAG, "DITTO_CPP_ARENA replacing active session matchGeneration=${previous.matchGeneration}")
                liveDriver?.let { CocosReplayBridge.stopLive(it) }
                liveDriver = null
                previous.stopMatch(cancelLobbyIfWaiting = true)
                session = null
            }

            val peerMetadata = if (liveMode) {
                PocPeerMetadata.encode(
                    name = identity.heroName,
                    classId = identity.classId,
                    portraitId = identity.portraitId,
                    deviceCode = identity.deviceCode,
                    at = PocPeerMetadata.PLACE_ARENA,
                )
            } else {
                ""
            }

            var openedNow = false
            try {
                if (!nativeOpened) {
                    NativeDitto.setStreamListener(object : NativeDitto.StreamListener {
                        override fun onStreamOpen(peer: String, topic: String, generation: Long) =
                            this@PocArenaSmoke.onStreamOpen(peer, topic, generation)

                        override fun onStreamMessage(peer: String, topic: String, generation: Long, payload: ByteArray) =
                            this@PocArenaSmoke.onStreamMessage(peer, topic, generation, payload)

                        override fun onStreamClosed(peer: String, topic: String, generation: Long, status: Int) =
                            this@PocArenaSmoke.onStreamClosed(peer, topic, generation, status)
                    })
                    NativeDitto.open(
                        "${appContext.filesDir.absolutePath}/ditto-cpp-poc-$profileName",
                        BuildConfig.DITTO_DATABASE_ID,
                        BuildConfig.DITTO_OFFLINE_LICENSE,
                        tcpConnect.orEmpty(),
                        listenTcp,
                        true,
                        true,
                        transports.lan,
                        transports.bluetoothLe,
                        transports.wifiAware,
                        peerMetadata,
                        appContext,
                    )
                    openedNow = true
                    localPeerKey = NativeDitto.localPeerKey()
                    val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
                        Thread(runnable, "poc-arena-dql-io")
                    }
                    dqlIo = ioExecutor
                    PocStreamTopic.entries.forEach { NativeDitto.bindStream(it.wire, it.reliable) }
                    ioExecutor.execute {
                        registerSubscriptions()
                    }
                    nativeOpened = true
                    openProfile = profileName
                    val log = PocRttLog.create(
                        appContext.filesDir,
                        "arena",
                        NativeDitto.localDeviceName(),
                        mirrorDir = appContext.getExternalFilesDir(null),
                    )
                    rttLog = log
                    Log.i(
                        TAG,
                        "DITTO_CPP_ARENA opened SDK=${NativeDitto.version()} profile=$profileName peer=$localPeerKey " +
                            "transports=${transports.label} tcp=${tcpConnect ?: (if (listenTcp) "listen:4040" else "none")} " +
                            "rttLog=${log?.mirrorPath ?: log?.path ?: "(none)"}",
                    )
                } else {
                    if (openProfile != profileName) {
                        Log.w(TAG, "DITTO_CPP_ARENA keeping open profile=$openProfile (requested $profileName)")
                    }
                    if (liveMode) {
                        NativeDitto.setPeerMetadata(peerMetadata)
                        NativeDitto.setTransports(
                            transports.lan,
                            transports.bluetoothLe,
                            transports.wifiAware,
                            tcpConnect.orEmpty(),
                            listenTcp,
                        )
                    }
                }

                val ioExecutor = checkNotNull(dqlIo) { "DQL executor unavailable" }
                val matchGen = nextMatchGeneration.getAndIncrement()
                val minStreamGen = highestSeenGeneration.get()
                val started = PocArenaSession(
                    context = appContext,
                    dqlIo = ioExecutor,
                    action = action,
                    localPeerKey = localPeerKey,
                    identity = identity,
                    matchGeneration = matchGen,
                    minStreamGeneration = minStreamGen,
                    liveMode = liveMode,
                    useBridge = useBridge,
                    stageOverride = stageOverride,
                    testSuddenS = testSuddenS,
                    testDelayMs = testDelayMs,
                    recoveryFault = recoveryFault,
                    dqlFault = dqlFault,
                    rttLog = rttLog,
                    floodTest = floodTest,
                    streamRaceTest = streamRaceTest,
                    cancelConnectMs = cancelConnectMs,
                )
                session = started
                if (useBridge) {
                    val driver = object : CocosArenaDriver {
                        override fun cast(cardId: String) = started.onUiCast(cardId)
                        override fun aim(cardId: String, progress: Float) = started.onUiAim(cardId, progress)
                        override fun endAim() = started.onUiEndAim()
                        override fun leave() = started.requestLeave()
                    }
                    liveDriver = driver
                    CocosReplayBridge.startLive(driver)
                }
                started.start()
                Log.i(
                    TAG,
                    "DITTO_CPP_ARENA start live=$liveMode action=$action gen=$matchGen minStreamGen=$minStreamGen " +
                        "peer=$localPeerKey hero=${identity.heroName} (${identity.classId}#${identity.portraitId}) " +
                        "playerId=${identity.playerId} heroId=${identity.heroId} code=${identity.deviceCode} " +
                        "event=${identity.eventName ?: "<none>"} bot=${identity.botMode} " +
                        "recovery=${recoveryFault?.let { "${it.delayMs}ms:${it.mode.wire}" } ?: "none"} " +
                        "dqlDelay=${dqlFault?.let { "${it.afterMs}ms->${it.delayMs}ms" } ?: "none"}",
                )
            } catch (error: Exception) {
                Log.e(TAG, "DITTO_CPP_ARENA FAIL mode=open: ${error.message}", error)
                if (openedNow) {
                    dqlIo?.shutdownNow()
                    dqlIo = null
                    nativeOpened = false
                    openProfile = null
                    localPeerKey = ""
                    runCatching { NativeDitto.close() }
                        .onFailure { Log.e(TAG, "DITTO_CPP_ARENA FAIL native close after failed start: ${it.message}") }
                }
            }
        }
    }

    @JvmStatic
    fun close() {
        val runningSession: PocArenaSession?
        val ioExecutor: ExecutorService?
        val wasOpen: Boolean
        synchronized(lock) {
            liveDriver?.let { CocosReplayBridge.stopLive(it) }
            liveDriver = null
            runningSession = session
            session = null
            ioExecutor = dqlIo
            dqlIo = null
            rttLog?.close()
            rttLog = null
            wasOpen = nativeOpened
            nativeOpened = false
            openProfile = null
            localPeerKey = ""
        }
        runningSession?.stopMatch(cancelLobbyIfWaiting = true)
        if (ioExecutor != null) {
            ioExecutor.shutdown()
            // Allow normal in-flight cancel/record writes a brief window before interrupting any fault sleep.
            runCatching { ioExecutor.awaitTermination(250, TimeUnit.MILLISECONDS) }
            ioExecutor.shutdownNow()
        }
        if (wasOpen) {
            runCatching { NativeDitto.close() }
                .onFailure { Log.e(TAG, "DITTO_CPP_ARENA FAIL native close: ${it.message}", it) }
            Log.i(TAG, "DITTO_CPP_ARENA closed native Ditto")
        }
    }

    private fun registerSubscriptions() {
        val expected = linkedSetOf(
            MATCH_SUBSCRIPTION_QUERY,
            "SELECT * FROM ${RecordDocs.RUNS}",
            "SELECT * FROM ${RecordDocs.ARENA_RESULTS}",
            "SELECT * FROM ${RecordDocs.CLAIMS}",
        )
        NativeDitto.registerSubscription(
            MATCH_SUBSCRIPTION_QUERY,
            buildJsonObject { put("eventId", "dev") }.toString(),
        )
        expected.drop(1).forEach { NativeDitto.registerSubscription(it, "") }
        check(NativeDitto.subscriptionQueries().toSet() == expected) { "Subscription mismatch" }
        Log.i(TAG, "DITTO_CPP_ARENA subscriptions=4 (arenaMatches, runs, arenaResults, claims)")
    }

    private fun parseAction(mode: String): PocMatchAction? = when {
        mode == "create" -> PocMatchAction.Create(freshMatchId())
        mode.startsWith("create:") -> {
            val id = mode.removePrefix("create:")
            id.takeIf { it.matches(Regex("[A-Z0-9]{4,16}")) }?.let { PocMatchAction.Create(it) }
        }
        mode == "join" -> PocMatchAction.Join(null)
        mode.startsWith("join:") -> {
            val id = mode.removePrefix("join:")
            id.takeIf { it.matches(Regex("[A-Z0-9]{4,16}")) }?.let { PocMatchAction.Join(it) }
        }
        else -> null
    }

    private fun logMissingTransportPermissions(context: Context, transports: PocTransportSelection) {
        val needed = buildList {
            if (transports.bluetoothLe) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    add(Manifest.permission.BLUETOOTH_ADVERTISE)
                    add(Manifest.permission.BLUETOOTH_CONNECT)
                    add(Manifest.permission.BLUETOOTH_SCAN)
                } else {
                    add(Manifest.permission.ACCESS_FINE_LOCATION)
                }
            }
            if (transports.wifiAware && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
        }
        val missing = needed.filter {
            context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            Log.w(TAG, "DITTO_CPP_ARENA missing runtime permissions for ${transports.label}: $missing")
        }
    }

    /** A fresh four-character match id, in the same style as the unchanged Kotlin `create()`. */
    private fun freshMatchId(): String = (1..4).map { MATCH_ID_ALPHABET.random() }.joinToString("")

    // ---- Native stream callbacks: the session owns the bytes; these only hand them over ----

    @JvmStatic
    fun onStreamOpen(peer: String, topic: String, generation: Long) {
        highestSeenGeneration.accumulateAndGet(generation, ::maxOf)
        val topicValue = PocStreamTopic.entries.firstOrNull { it.wire == topic } ?: return
        session?.onStreamOpen(peer, topicValue, generation)
    }

    @JvmStatic
    fun onStreamMessage(peer: String, topic: String, generation: Long, payload: ByteArray) {
        highestSeenGeneration.accumulateAndGet(generation, ::maxOf)
        val topicValue = PocStreamTopic.entries.firstOrNull { it.wire == topic } ?: return
        session?.onStreamMessage(peer, topicValue, generation, payload)
    }

    @JvmStatic
    fun onStreamClosed(peer: String, topic: String, generation: Long, status: Int) {
        highestSeenGeneration.accumulateAndGet(generation, ::maxOf)
        val topicValue = PocStreamTopic.entries.firstOrNull { it.wire == topic } ?: return
        session?.onStreamClosed(peer, topicValue, generation, status)
    }
}
