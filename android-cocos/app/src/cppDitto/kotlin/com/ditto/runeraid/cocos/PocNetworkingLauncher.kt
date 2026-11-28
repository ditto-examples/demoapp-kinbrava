package com.ditto.runeraid.cocos

import android.app.Activity
import android.content.Context
import android.content.Intent

/** Arm C (C++ Ditto) launch mode dispatch. Isolated from kotlinDitto so both SDKs never coexist. */
object PocNetworkingLauncher {
    private const val DITTO_SMOKE_EXTRA = "dittoCppSmoke"
    private const val DITTO_DOCUMENT_EXTRA = "dittoCppDocuments"
    private const val DITTO_ARENA_EXTRA = "dittoCppArena"
    private const val ARENA_EXTRA = "arena"
    private const val DITTO_TCP_SERVER_EXTRA = "dittoCppTcpServer"
    private const val TCP_CONNECT_EXTRA = "tcpConnect"
    private const val TCP_LISTEN_EXTRA = "tcpListen"
    private const val DITTO_PROFILE_EXTRA = "dittoCppProfile"
    private const val DITTO_RECOVERY_EXTRA = "dittoCppRecovery"
    private const val DROP_LIVE_EXTRA = "dropLive"
    private const val DQL_DELAY_EXTRA = "dqlDelay"
    private const val TRANSPORTS_EXTRA = "transports"
    private const val HERO_EXTRA = "hero"
    private const val CLASS_ID_EXTRA = "classId"
    private const val PORTRAIT_ID_EXTRA = "portraitId"
    private const val EVENT_EXTRA = "event"
    private const val AUTO_PLAY_EXTRA = "autoPlay"
    private const val PERSIST_EXTRA = "persist"
    private const val ARENA_STAGE_EXTRA = "arenaStage"
    private const val ARENA_SUDDEN_EXTRA = "arenaSudden"
    private const val ARENA_DELAY_EXTRA = "arenaDelay"
    private const val FLOOD_TEST_EXTRA = "floodTest"
    private const val STREAM_RACE_TEST_EXTRA = "streamRaceTest"
    private const val CANCEL_CONNECT_TEST_EXTRA = "cancelConnectTest"

    @JvmStatic
    private external fun nativeStartDittoSmoke(
        mode: String,
        persistenceDirectory: String,
        databaseId: String,
        offlineLicense: String,
        tcpServer: String?,
        context: Context,
    )

    @JvmStatic
    fun hasExclusiveLaunchMode(intent: Intent): Boolean {
        val smoke = intent.getStringExtra(DITTO_SMOKE_EXTRA)
        val docs = intent.getStringExtra(DITTO_DOCUMENT_EXTRA)
        val cppArena = intent.getStringExtra(DITTO_ARENA_EXTRA)
        val liveArena = intent.getStringExtra(ARENA_EXTRA)
        val count = listOfNotNull(smoke, docs, cppArena, liveArena).size
        require(count <= 1) { "Choose only one native Ditto smoke or replay mode" }
        return count == 1
    }

    @JvmStatic
    fun isLiveArenaMode(intent: Intent): Boolean = intent.getStringExtra(ARENA_EXTRA) != null

    @JvmStatic
    fun onBeforeSuperCreate(intent: Intent) {
        if (hasExclusiveLaunchMode(intent)) {
            // Cocos has its own JNI_OnLoad, so the VM cannot discover Ditto's through the
            // dependent library. Load it explicitly only for the opt-in native Ditto modes.
            System.loadLibrary("ditto")
        }
    }

    @JvmStatic
    fun onCreate(activity: Activity, intent: Intent) {
        val smokeMode = intent.getStringExtra(DITTO_SMOKE_EXTRA)
        val documentMode = intent.getStringExtra(DITTO_DOCUMENT_EXTRA)
        val cppArenaMode = intent.getStringExtra(DITTO_ARENA_EXTRA)
        val liveArenaMode = intent.getStringExtra(ARENA_EXTRA)
        val tcpServer = intent.getStringExtra(DITTO_TCP_SERVER_EXTRA)
        when {
            smokeMode != null -> nativeStartDittoSmoke(
                smokeMode,
                activity.filesDir.absolutePath,
                BuildConfig.DITTO_DATABASE_ID,
                BuildConfig.DITTO_OFFLINE_LICENSE,
                tcpServer,
                activity.applicationContext,
            )
            documentMode != null -> PocDocumentSmoke.start(
                activity = activity,
                mode = documentMode,
                tcpServer = intent.getStringExtra(TCP_CONNECT_EXTRA) ?: tcpServer,
                listenTcpOverride = if (intent.hasExtra(TCP_LISTEN_EXTRA)) {
                    intent.getBooleanExtra(TCP_LISTEN_EXTRA, false)
                } else {
                    null
                },
                transportsArg = intent.getStringExtra(TRANSPORTS_EXTRA),
                profile = intent.getStringExtra(DITTO_PROFILE_EXTRA),
            )
            cppArenaMode != null -> PocArenaSmoke.start(
                activity = activity,
                mode = cppArenaMode,
                tcpServer = tcpServer,
                profile = intent.getStringExtra(DITTO_PROFILE_EXTRA),
                recovery = intent.getStringExtra(DITTO_RECOVERY_EXTRA),
                dqlDelay = intent.getStringExtra(DQL_DELAY_EXTRA),
            )
            liveArenaMode != null -> {
                val portraitArg = intent.getIntExtra(PORTRAIT_ID_EXTRA, -1).takeIf { it in 1..24 }
                    ?: intent.getStringExtra(PORTRAIT_ID_EXTRA)?.toIntOrNull()?.takeIf { it in 1..24 }
                val suddenS = intent.getIntExtra(ARENA_SUDDEN_EXTRA, 0).takeIf { it > 0 }
                    ?: intent.getStringExtra(ARENA_SUDDEN_EXTRA)?.toIntOrNull()?.takeIf { it > 0 }
                    ?: 0
                val delayMs = intent.getLongExtra(ARENA_DELAY_EXTRA, 0L).takeIf { it > 0L }
                    ?: intent.getStringExtra(ARENA_DELAY_EXTRA)?.toLongOrNull()?.takeIf { it > 0L }
                    ?: 0L
                val cancelConnectMs = intent.getLongExtra(CANCEL_CONNECT_TEST_EXTRA, 0L).takeIf { it > 0L }
                    ?: intent.getStringExtra(CANCEL_CONNECT_TEST_EXTRA)?.toLongOrNull()?.takeIf { it > 0L }
                    ?: 0L
                val autoPlay = if (intent.hasExtra(AUTO_PLAY_EXTRA)) {
                    intent.getBooleanExtra(AUTO_PLAY_EXTRA, false)
                } else {
                    null
                }
                val config = PocLiveArenaConfig(
                    tcpConnect = intent.getStringExtra(TCP_CONNECT_EXTRA) ?: tcpServer,
                    listenTcp = intent.getBooleanExtra(TCP_LISTEN_EXTRA, false),
                    profile = intent.getStringExtra(DITTO_PROFILE_EXTRA),
                    transports = intent.getStringExtra(TRANSPORTS_EXTRA),
                    heroName = intent.getStringExtra(HERO_EXTRA),
                    classId = intent.getStringExtra(CLASS_ID_EXTRA),
                    portraitId = portraitArg,
                    eventName = intent.getStringExtra(EVENT_EXTRA),
                    eventOverrideSet = intent.hasExtra(EVENT_EXTRA),
                    autoPlay = autoPlay,
                    persistIdentity = intent.getBooleanExtra(PERSIST_EXTRA, false),
                    stageOverride = intent.getStringExtra(ARENA_STAGE_EXTRA),
                    testSuddenS = suddenS,
                    testDelayMs = delayMs,
                    recovery = intent.getStringExtra(DROP_LIVE_EXTRA) ?: intent.getStringExtra(DITTO_RECOVERY_EXTRA),
                    dqlDelay = intent.getStringExtra(DQL_DELAY_EXTRA),
                    floodTest = intent.getStringExtra(FLOOD_TEST_EXTRA),
                    streamRaceTest = intent.getStringExtra(STREAM_RACE_TEST_EXTRA),
                    cancelConnectMs = cancelConnectMs,
                )
                PocArenaSmoke.startLive(activity, liveArenaMode, config)
            }
        }
    }

    @JvmStatic
    fun onNewIntent(activity: Activity, intent: Intent) {
        if (hasExclusiveLaunchMode(intent)) {
            System.loadLibrary("ditto")
            onCreate(activity, intent)
        }
    }

    @JvmStatic
    fun onFinish(intent: Intent) {
        if (intent.getStringExtra(DITTO_DOCUMENT_EXTRA) != null) PocDocumentSmoke.close()
        if (intent.getStringExtra(DITTO_ARENA_EXTRA) != null || intent.getStringExtra(ARENA_EXTRA) != null) {
            PocArenaSmoke.close()
        }
    }
}
