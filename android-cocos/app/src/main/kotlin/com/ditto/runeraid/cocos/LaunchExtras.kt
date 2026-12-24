package com.ditto.runeraid.cocos

import android.content.Intent

/**
 * Every launch extra supported by Rune Raid (test switches and POC diagnostics).
 * Launch switches apply for a single launch and are never persisted unless `persist` is explicitly requested.
 */
data class LaunchExtras(
    val classId: String? = null,
    val hero: String? = null,
    val portraitId: Int? = null,
    val joinCode: String? = null,
    val autoAim: Boolean = false,
    val autoPlay: Boolean = false,
    val hasAutoPlay: Boolean = false,
    val openConfig: Boolean = false,
    val showSplash: Boolean = true,
    val statsScreen: String? = null,
    val openMesh: Boolean = false,
    val event: String? = null,
    val hasEvent: Boolean = false,
    val effects: String? = null,
    /** Game sound for this launch: `--es sound off|on`, `--ei music 0-100`, `--ei sfx 0-100` (bad values logged, ignored). */
    val sound: String? = null,
    val music: Int? = null,
    val sfx: Int? = null,
    /** `--ez soundLog true`: log every sound command under the logcat tag RRSound. */
    val soundLog: Boolean = false,
    val arena: String? = null,
    val arenaStage: String? = null,
    val arenaSuddenS: Int = 0,
    val arenaDelayMs: Long = 0L,
    val arenaMock: String? = null,
    val arenaReplay: String? = null,
    val dropLive: String? = null,
    val tcpConnect: String? = null,
    val transports: String? = null,
    /** `--es tourney register|create|solo|join:CODE` (kotlinDitto: opens TOURNAMENT and acts there; this launch only). */
    val tourney: String? = null,
    /** `--ez tourneyWatch true` (kotlinDitto: press WATCH whenever the ladder offers it; this launch only). */
    val tourneyWatch: Boolean = false,
    // POC / fault-injection extras kept for Stage 1-4 test compatibility.
    val dittoCppSmoke: String? = null,
    val dittoCppDocuments: String? = null,
    val dittoCppArena: String? = null,
    val dittoCppTcpServer: String? = null,
    val tcpListen: Boolean = false,
    val hasTcpListen: Boolean = false,
    val dittoCppProfile: String? = null,
    val dittoCppRecovery: String? = null,
    val dqlDelay: String? = null,
    val persistIdentity: Boolean = false,
    val floodTest: String? = null,
    val streamRaceTest: String? = null,
    val cancelConnectMs: Long = 0L,
    val eglRecreate: Boolean = false,
) {
    val isEmpty: Boolean
        get() = this == LaunchExtras()

    companion object {
        @JvmStatic
        fun fromIntent(intent: Intent?): LaunchExtras {
            if (intent == null) return LaunchExtras()
            val portraitArg = intExtra(intent, "portraitId")?.takeIf { it in 1..28 }
            val suddenArg = intExtra(intent, "arenaSudden")?.takeIf { it > 0 } ?: 0
            val delayArg = longExtra(intent, "arenaDelay")?.takeIf { it > 0L } ?: 0L
            val cancelArg = longExtra(intent, "cancelConnectTest")?.takeIf { it > 0L } ?: 0L
            return LaunchExtras(
                classId = intent.getStringExtra("classId"),
                hero = intent.getStringExtra("hero"),
                portraitId = portraitArg,
                joinCode = intent.getStringExtra("joinCode"),
                autoAim = boolExtra(intent, "autoAim", false),
                autoPlay = boolExtra(intent, "autoPlay", false),
                hasAutoPlay = intent.hasExtra("autoPlay"),
                openConfig = boolExtra(intent, "config", false),
                showSplash = boolExtra(intent, "splash", true),
                statsScreen = intent.getStringExtra("stats"),
                openMesh = boolExtra(intent, "mesh", false),
                event = intent.getStringExtra("event"),
                hasEvent = intent.hasExtra("event"),
                effects = intent.getStringExtra("effects"),
                sound = intent.getStringExtra("sound"),
                music = intExtra(intent, "music"),
                sfx = intExtra(intent, "sfx"),
                soundLog = boolExtra(intent, "soundLog", false),
                arena = intent.getStringExtra("arena"),
                arenaStage = intent.getStringExtra("arenaStage"),
                arenaSuddenS = suddenArg,
                arenaDelayMs = delayArg,
                arenaMock = intent.getStringExtra("arenaMock"),
                arenaReplay = intent.getStringExtra("arenaReplay"),
                dropLive = intent.getStringExtra("dropLive"),
                tcpConnect = intent.getStringExtra("tcpConnect"),
                transports = intent.getStringExtra("transports"),
                tourney = intent.getStringExtra("tourney"),
                tourneyWatch = boolExtra(intent, "tourneyWatch", false),
                dittoCppSmoke = intent.getStringExtra("dittoCppSmoke"),
                dittoCppDocuments = intent.getStringExtra("dittoCppDocuments"),
                dittoCppArena = intent.getStringExtra("dittoCppArena"),
                dittoCppTcpServer = intent.getStringExtra("dittoCppTcpServer"),
                tcpListen = boolExtra(intent, "tcpListen", false),
                hasTcpListen = intent.hasExtra("tcpListen"),
                dittoCppProfile = intent.getStringExtra("dittoCppProfile"),
                dittoCppRecovery = intent.getStringExtra("dittoCppRecovery"),
                dqlDelay = intent.getStringExtra("dqlDelay"),
                persistIdentity = boolExtra(intent, "persist", false),
                floodTest = intent.getStringExtra("floodTest"),
                streamRaceTest = intent.getStringExtra("streamRaceTest"),
                cancelConnectMs = cancelArg,
                eglRecreate = boolExtra(intent, "cocosEglRecreate", false),
            )
        }

        private fun intExtra(intent: Intent, key: String): Int? =
            if (!intent.hasExtra(key)) null
            else intent.getIntExtra(key, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }
                ?: intent.getStringExtra(key)?.trim()?.toIntOrNull()

        private fun longExtra(intent: Intent, key: String): Long? =
            if (!intent.hasExtra(key)) null
            else intent.getLongExtra(key, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }
                ?: intent.getStringExtra(key)?.trim()?.toLongOrNull()

        private fun boolExtra(intent: Intent, key: String, default: Boolean): Boolean {
            if (!intent.hasExtra(key)) return default
            val raw = intent.extras?.get(key) ?: return default
            return when (raw) {
                is Boolean -> raw
                is Number -> raw.toInt() != 0
                is String -> when (raw.trim().lowercase()) {
                    "1", "true", "yes", "on" -> true
                    "0", "false", "no", "off" -> false
                    else -> default
                }
                else -> default
            }
        }
    }
}
