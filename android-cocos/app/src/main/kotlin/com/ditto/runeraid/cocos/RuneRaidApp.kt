package com.ditto.runeraid.cocos

import android.app.Application
import android.content.Context
import com.ditto.runeraid.rules.Balance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Application root for the Cocos2d-x Rune Raid client.
 * Owns process-wide scope, asset catalogs, Game Mode monitoring, and splash state across Activity/EGL recreation.
 */
class RuneRaidApp : Application() {
    /** App-wide scope; Ditto lives as long as the process. */
    val appScope = CoroutineScope(SupervisorJob())

    /** This app's Game Mode (performance = full effects), refreshed on resume/focus/config changes. */
    lateinit var gameMode: GameModeMonitor
        private set

    /** The launch splash shows once per process (cold launch); folding or rotating doesn't show it again. */
    @Volatile
    var splashShown: Boolean = false

    override fun onCreate() {
        super.onCreate()
        instance = this
        gameMode = GameModeMonitor(this)
        Portraits.init(this)
        MonsterAnimations.init(this)
        CocosReplayBridge.init(this)
        CocosReplayBridge.setGameMode(gameMode.mode.value)
        PocNetworkingLauncher.onAppCreate(this)
        // First launch: a random portrait, so a table of new players doesn't all look the same.
        val saved = getSharedPreferences(CocosPrefsStore.PREFS_NAME, MODE_PRIVATE).getInt("portraitId", 0)
        if (saved !in Portraits.ids) {
            PocNetworkingLauncher.setInitialPortrait(Portraits.ids.random())
        }
        // Catalog the fight screen's card pictures and frames once off the main thread.
        appScope.launch(Dispatchers.IO) {
            val paths = Portraits.preloadFightArt(Balance.default.cards.map { it.id })
            CocosReplayBridge.queuePreloadAssets(paths)
        }
    }

    companion object {
        @Volatile
        private var instance: RuneRaidApp? = null

        @JvmStatic
        fun from(context: Context): RuneRaidApp? =
            (context.applicationContext as? RuneRaidApp) ?: instance
    }
}
