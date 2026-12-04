package com.ditto.runeraid.cocos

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
 * This app's Game Mode (https://developer.android.com/games/optimize/adpf/gamemode/gamemode-api).
 * The manifest declares the app a game (`android:appCategory="game"`) and `android.game_mode_config`
 * supports performance and battery modes, so GameManager reports the player's choice.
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

    /** Reads the mode again (on every resume, window focus gain, and config change). */
    fun refresh(): GameModeKind {
        val now = read()
        if (now != _mode.value) {
            Log.i(TAG, "game mode: ${_mode.value} -> $now")
            _mode.value = now
        }
        return now
    }

    /** Announces whether art/content loading is active (`GameManager.setGameState`, API 33+). */
    fun setLoading(loading: Boolean) {
        if (loading) loads.begin() else loads.end()
    }

    /** Announces current gameplay interruptibility (`GameState.MODE_GAMEPLAY_INTERRUPTIBLE`, API 33+). */
    fun setGameplayState(loading: Boolean = loads.loading) {
        sendGameState(loading)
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
        runCatching { m.setGameState(GameState(loading, GameState.MODE_GAMEPLAY_INTERRUPTIBLE)) }
            .onSuccess { Log.i(TAG, "game state: loading=$loading") }
            .onFailure { Log.w(TAG, "game state: $it") }
    }

    private companion object {
        const val TAG = "RuneRaid"
    }
}
