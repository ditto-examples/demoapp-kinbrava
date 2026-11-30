package com.ditto.runeraid.android

import android.app.GameManager
import android.app.GameState
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import com.ditto.runeraid.net.GameModeKind
import com.ditto.runeraid.net.LoadingCount
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * This app's Game Mode (https://developer.android.com/games/optimize/adpf/gamemode/gamemode-api). The manifest declares
 * the app a game (`android:appCategory="game"`) and its `android.game_mode_config` supports the performance and battery
 * modes, so the platform reports the mode the player picked in Game Booster (Samsung), Game Dashboard (Pixel) or
 * `adb shell cmd game mode performance|standard|battery com.ditto.runeraid`.
 *
 * [refresh] reads `GameManager.getGameMode()` (API 31+; the docs: call it every time the app resumes, MainActivity.onResume, and on window focus for in-game overlays);
 * below API 31 the mode is UNSUPPORTED. [setLoading] tells the platform when art loads (`GameManager.setGameState`,
 * API 33+; nothing below). Lives in [RuneRaidApp]; main thread only.
 */
class GameModeMonitor(context: Context) {
    private val manager: GameManager? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) context.getSystemService(GameManager::class.java) else null

    private val _mode = MutableStateFlow(read())
    val mode: StateFlow<GameModeKind> = _mode.asStateFlow()

    private val loads = LoadingCount { loading -> sendGameState(loading) }

    init {
        Log.i(TAG, "game mode: ${_mode.value} (API ${Build.VERSION.SDK_INT})")
    }

    /** Reads the mode again (on every resume and window focus gain); a change is logged and reaches [mode]'s collectors. */
    fun refresh() {
        val now = read()
        if (now != _mode.value) {
            Log.i(TAG, "game mode: ${_mode.value} -> $now")
            _mode.value = now
        }
    }

    /** A load starts ([loading] true) or ends (false); counted, so overlapping loads end once ([LoadingCount]). */
    fun setLoading(loading: Boolean) {
        if (loading) loads.begin() else loads.end()
    }

    private fun read(): GameModeKind {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return GameModeKind.UNSUPPORTED
        return GameModeKind.fromGameManager(manager?.gameMode ?: GameManager.GAME_MODE_UNSUPPORTED)
    }

    private fun sendGameState(loading: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        setGameState33(loading)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun setGameState33(loading: Boolean) {
        val m = manager ?: return
        // A raid is live play the player can step away from (bot mode, watching after a fall): interruptible.
        runCatching { m.setGameState(GameState(loading, GameState.MODE_GAMEPLAY_INTERRUPTIBLE)) }
            .onSuccess { Log.i(TAG, "game state: loading=$loading") }
            .onFailure { Log.w(TAG, "game state: $it") }
    }

    private companion object {
        const val TAG = "RuneRaid"
    }
}
