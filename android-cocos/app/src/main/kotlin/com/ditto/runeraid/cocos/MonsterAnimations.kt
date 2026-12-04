package com.ditto.runeraid.cocos

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.ditto.runeraid.net.MonsterAnimation
import com.ditto.runeraid.net.SharedDecodes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Compose-free animated monster metadata and lifecycle (`assets/animations/monster_<wireId>.json`).
 * Keeps [SharedDecodes] hold/release semantics (`RELEASE_AFTER_MS = 5_000L`) and notifies
 * [GameModeMonitor.setLoading] while sheets are prepared, while Cocos `TextureCache` owns GL textures.
 */
object MonsterAnimations {
    private const val TAG = "RuneRaid"

    /** How long decoded sheets outlive their last tile (fold, rotation, or next room). */
    const val RELEASE_AFTER_MS = 5_000L

    data class Loaded(val animation: MonsterAnimation, val sheets: List<String>)

    private lateinit var appContext: Context
    private val descriptions = HashMap<Int, MonsterAnimation?>()
    private val main = Handler(Looper.getMainLooper())

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** The monster's animation description, or null when it only has static art (cached per wire id). */
    @Synchronized
    fun description(wireId: Int): MonsterAnimation? {
        if (descriptions.containsKey(wireId)) return descriptions[wireId]
        val parsed = if (!::appContext.isInitialized) null else try {
            appContext.assets.open("animations/monster_$wireId.json").bufferedReader().use {
                MonsterAnimation.parse(it.readText())
            }
        } catch (_: java.io.IOException) {
            null
        }
        descriptions[wireId] = parsed
        return parsed
    }

    private val shared = SharedDecodes<Loaded>(
        recycle = { loaded ->
            CocosReplayBridge.releaseTextures(loaded.sheets)
            Log.i(TAG, "animation ${loaded.animation.monster}: sheets released")
        },
        schedule = { task -> main.postDelayed(task, RELEASE_AFTER_MS) },
    )

    /**
     * Holds the monster's animation sheets while the caller's coroutine lives: prepares on IO once
     * per active monster, signals [GameModeMonitor.setLoading], and releases [RELEASE_AFTER_MS]
     * after the last holder stops.
     */
    suspend fun hold(wireId: Int, onLoaded: (Loaded?) -> Unit) {
        val animation = description(wireId) ?: return onLoaded(null)
        val app = if (::appContext.isInitialized) RuneRaidApp.from(appContext) else null
        app?.gameMode?.setLoading(true)
        var signaledDone = false
        try {
            shared.hold(
                key = wireId,
                decode = { withContext(Dispatchers.IO) { prepare(animation) } },
                onLoaded = { loaded ->
                    if (!signaledDone) {
                        signaledDone = true
                        app?.gameMode?.setLoading(false)
                    }
                    onLoaded(loaded)
                },
            )
        } finally {
            if (!signaledDone) {
                app?.gameMode?.setLoading(false)
            }
        }
    }

    private fun prepare(a: MonsterAnimation): Loaded? {
        if (!::appContext.isInitialized) return null
        val started = SystemClock.elapsedRealtime()
        return try {
            val sheets = buildList {
                val idlePath = "animations/${a.idle.sheet}"
                appContext.assets.open(idlePath).close()
                add(idlePath)
                a.clips.forEach { clip ->
                    val clipPath = "animations/${clip.sheet}"
                    appContext.assets.open(clipPath).close()
                    add(clipPath)
                }
            }
            Log.i(TAG, "animation ${a.monster}: ${sheets.size} sheets ready in ${SystemClock.elapsedRealtime() - started} ms")
            Loaded(a, sheets)
        } catch (t: Throwable) {
            Log.e(TAG, "animation ${a.monster}: sheets missing or unreadable: $t")
            null
        }
    }
}
