package com.ditto.runeraid.cocos

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.ditto.runeraid.replay.ArenaReplay
import com.ditto.runeraid.rules.Balance

internal interface CocosArenaDriver {
    fun cast(cardId: String)
    fun aim(cardId: String, progress: Float)
    fun endAim()
    fun leave()
}

/**
 * Java-friendly process singleton for MainActivity. The logical replay or live match snapshot lives here,
 * outside the C++ scene, so activity/EGL recreation only changes the render target.
 *
 * MainActivity integration: expose `public void nativeRenderReplay(String json)` (a native or ordinary method), call
 * `start(ArenaReplay.ID, this)` once for offline replay or `startLive(driver)` for live Arena, `attach(this)` after
 * recreation, `detach(this)` on destruction, and `stop()`/`stopLive(driver)` explicitly when finishing. Detaching
 * alone never stops the logical replay or live match.
 */
object CocosReplayBridge {
    private const val TAG = "RuneRaidCocos"
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val scheduler = object : CocosReplayScheduler {
        override fun postDelayed(delayMs: Long, runnable: Runnable) {
            mainHandler.postDelayed(runnable, delayMs)
        }

        override fun cancel(runnable: Runnable) {
            mainHandler.removeCallbacks(runnable)
        }
    }

    private var controller: CocosReplayController? = null
    private var liveDriver: CocosArenaDriver? = null
    private var liveState: CocosReplayState? = null
    private var liveRevision = 0L
    private var attached: MainActivity? = null
    private var latestJson: String? = null
    private var viewport = CocosReplayViewport.fromPixels(360, 640, 1f, 1f)
    private var selected = false
    private var effectsChoice = CocosEffectsChoice.AUTO
    private var gameMode = CocosGameMode.UNSUPPORTED
    private var loggedPhase: CocosReplayPhase? = null

    @JvmStatic
    @Synchronized
    fun isReducedEffects(): Boolean = CocosEffects.isReduced(gameMode, effectsChoice)

    @JvmStatic
    @Synchronized
    fun setEffectsChoice(arg: String?) {
        val next = CocosEffectsChoice.fromArg(arg) ?: CocosEffectsChoice.AUTO
        if (effectsChoice == next) return
        val wasReduced = isReducedEffects()
        effectsChoice = next
        val reduced = isReducedEffects()
        Log.i(TAG, "effects choice=$effectsChoice mode=$gameMode reduced=$reduced")
        if (wasReduced != reduced) {
            controller?.setReducedEffects(reduced)
            if (liveDriver != null) liveState?.let(::publishLiveState)
        }
    }

    @JvmStatic
    @Synchronized
    fun setGameMode(gameManagerMode: Int) {
        val next = CocosGameMode.fromGameManager(gameManagerMode)
        if (gameMode == next) return
        val wasReduced = isReducedEffects()
        gameMode = next
        val reduced = isReducedEffects()
        Log.i(TAG, "game mode=$gameMode choice=$effectsChoice reduced=$reduced")
        if (wasReduced != reduced) {
            controller?.setReducedEffects(reduced)
            if (liveDriver != null) liveState?.let(::publishLiveState)
        }
    }

    @JvmStatic
    fun supports(id: String?): Boolean = id == ArenaReplay.ID

    /** Returns true for a new replay, false when the active/finished replay was left untouched. */
    @JvmStatic
    @Synchronized
    fun start(id: String, activity: MainActivity): Boolean {
        require(id == ArenaReplay.ID) { "Unknown Cocos replay: $id" }
        require(liveDriver == null) { "Cannot start offline replay while live Arena is active" }
        attached = activity
        val current = controller
        if (current?.isSessionActive == true) {
            pushLatest()
            return false
        }
        val replay = CocosReplayController(
            scheduler = scheduler,
            now = SystemClock::elapsedRealtime,
            initialViewport = viewport,
            initialSelected = selected,
            initialReducedEffects = isReducedEffects(),
        ) { snapshot ->
            latestJson = CocosReplayJson.encode(snapshot)
            if (snapshot.phase != loggedPhase) {
                Log.i(TAG, "arena replay ${snapshot.id}: ${snapshot.phase} elapsed=${snapshot.elapsedMs} result=${snapshot.result}")
                loggedPhase = snapshot.phase
            }
            pushLatest()
        }
        controller = replay
        loggedPhase = null
        return replay.start(id)
    }

    @Synchronized
    internal fun startLive(driver: CocosArenaDriver) {
        controller?.stop()
        controller = null
        liveDriver = driver
        liveState = null
        liveRevision = 0L
        latestJson = null
        selected = false
        loggedPhase = null
    }

    @Synchronized
    internal fun publishLiveState(state: CocosReplayState) {
        if (liveDriver == null) return
        liveState = state
        if (state.phase != CocosReplayPhase.LIVE) selected = false
        val snapshot = CocosReplaySnapshotFactory.create(
            state = state,
            viewport = viewport,
            selected = selected,
            revision = ++liveRevision,
            balance = Balance.default,
            reducedEffects = isReducedEffects(),
        )
        latestJson = CocosReplayJson.encode(snapshot)
        if (snapshot.phase != loggedPhase) {
            Log.i(TAG, "arena live ${state.matchId ?: snapshot.id}: ${snapshot.phase} elapsed=${snapshot.elapsedMs} result=${snapshot.result}")
            loggedPhase = snapshot.phase
        }
        pushLatest()
    }

    @Synchronized
    internal fun stopLive(driver: CocosArenaDriver) {
        if (liveDriver !== driver) return
        liveDriver = null
        liveState = null
        liveRevision = 0L
        latestJson = null
        selected = false
        loggedPhase = null
    }

    /** Immediately sends the current revision to a new activity without advancing or restarting the replay. */
    @JvmStatic
    @Synchronized
    fun attach(activity: MainActivity) {
        attached = activity
        pushLatest()
    }

    /** Only the currently attached activity can detach itself. This deliberately does not stop the replay. */
    @JvmStatic
    @Synchronized
    fun detach(activity: MainActivity) {
        if (attached === activity) attached = null
    }

    /** Freezes the visible state; a later attach still receives it. */
    @JvmStatic
    @Synchronized
    fun stop() {
        controller?.stop()
    }

    /** Native result/cancel-button callback. UI teardown returns to the Android task without changing rules. */
    @JvmStatic
    fun leave() {
        mainHandler.post {
            val driver: CocosArenaDriver?
            val activity: MainActivity?
            synchronized(this) {
                driver = liveDriver
                activity = attached
                if (driver != null) {
                    liveDriver = null
                    liveState = null
                    liveRevision = 0L
                    latestJson = null
                    selected = false
                    loggedPhase = null
                } else {
                    stop()
                    controller = null
                    latestJson = null
                    selected = false
                    loggedPhase = null
                }
            }
            driver?.leave()
            activity?.nativeClearReplay()
            activity?.finish()
        }
    }

    @JvmStatic
    @Synchronized
    fun setViewport(widthPx: Int, heightPx: Int, density: Float, fontScale: Float) {
        // The Compose Arena decides "tablet" from the device's smallestScreenWidthDp, not from the window; use the same
        // value when the attached activity can tell us, so the two renderers agree on every device.
        val smallestWidthDp = attached?.resources?.configuration?.smallestScreenWidthDp
        val next = CocosReplayViewport.fromPixels(widthPx, heightPx, density, fontScale, smallestWidthDp)
        if (viewport == next) return
        viewport = next
        controller?.setViewport(next)
        if (liveDriver != null) liveState?.let(::publishLiveState)
    }

    @JvmStatic
    @Synchronized
    fun setSelected(value: Boolean) {
        if (selected == value) return
        selected = value
        controller?.setSelected(value)
        if (liveDriver != null) liveState?.let(::publishLiveState)
    }

    @JvmStatic
    fun cast(cardId: String) {
        val driver = synchronized(this) {
            selected = false
            liveDriver
        } ?: return
        driver.cast(cardId)
    }

    @JvmStatic
    fun aim(cardId: String, progress: Float) {
        val driver = synchronized(this) { liveDriver } ?: return
        driver.aim(cardId, progress)
    }

    @JvmStatic
    fun endAim() {
        val driver = synchronized(this) { liveDriver } ?: return
        driver.endAim()
    }

    private fun pushLatest() {
        val activity = attached ?: return
        val text = latestJson ?: return
        activity.nativeRenderReplay(text)
    }
}
