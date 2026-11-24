package com.ditto.runeraid.android

import android.app.Application
import com.ditto.runeraid.net.DittoService
import com.ditto.runeraid.net.DittoSettings
import com.ditto.runeraid.net.ArenaClient
import com.ditto.runeraid.net.TableClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class RuneRaidApp : Application() {
    /** App-wide scope; Ditto lives as long as the process. */
    val appScope = CoroutineScope(SupervisorJob())

    lateinit var dittoService: DittoService
        private set
    lateinit var tableClient: TableClient
        private set
    lateinit var arenaClient: ArenaClient
    lateinit var roster: com.ditto.runeraid.net.CharacterRoster
        private set
    /** This app's Game Mode (performance = full effects), read again on every resume (MainActivity.onResume). */
    lateinit var gameMode: GameModeMonitor
        private set
    /** The launch splash shows once per process (cold launch); folding or rotating doesn't show it again. */
    var splashShown = false

    override fun onCreate() {
        super.onCreate()
        gameMode = GameModeMonitor(this)
        Portraits.init(this)
        MonsterAnimations.init(this)
        // SKILL-FINDING SF-011: Data Streams fail in server mode (no NGN X.509 identity from our
        // Ditto server), so use small peers + the offline license whenever one is configured.
        // dittoUseServer=true in ditto.properties opts back into the server.
        val useServer = BuildConfig.DITTO_USE_SERVER || BuildConfig.DITTO_OFFLINE_LICENSE.isBlank()
        val settings = DittoSettings(
            databaseId = BuildConfig.DITTO_DATABASE_ID,
            connectUrl = if (useServer) BuildConfig.DITTO_CONNECT_URL else "",
            developmentToken = BuildConfig.DITTO_DEVELOPMENT_TOKEN,
            offlineLicense = BuildConfig.DITTO_OFFLINE_LICENSE,
        )
        dittoService = DittoService(this, appScope, settings).also { it.start() }
        tableClient = TableClient(this, appScope, dittoService)
        // First launch: a random portrait, so a table of new players doesn't all look the same.
        val saved = getSharedPreferences("runeraid", MODE_PRIVATE).getInt("portraitId", 0)
        if (saved !in Portraits.ids) tableClient.setPortrait(Portraits.ids.random())
        arenaClient = ArenaClient(this, appScope, tableClient)
        // The fight screen's card pictures and frames, decoded once off the main thread.
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) { Portraits.preloadFightArt(tableClient.balance.cards.map { it.id }) }
        // The selected hero drives the class, portrait, Arena name and Ditto presence metadata.
        roster = com.ditto.runeraid.net.CharacterRoster(this).also { r ->
            r.onSelect = { hero ->
                tableClient.setClass(hero.classId)
                tableClient.setPortrait(hero.portraitId)
                arenaClient.playerName = hero.name
                tableClient.setHero(hero.id, hero.name) // Hello: the host's run record keys the row by it (event stats)
                dittoService.setPlayer(hero.name, hero.classId, hero.portraitId)
            }
            r.onClear = { dittoService.clearPlayer(); arenaClient.playerName = null; tableClient.setHero("", "") }
            r.announce()
        }
        appScope.launch {
            dittoService.status.first { it.started }
            dittoService.ditto?.let { tableClient.attach(it); arenaClient.attach(it) }
        }
        // Ditto's start failed: the Arena lobby says so (with or without an error text), as iOS does.
        appScope.launch {
            dittoService.status.first { !it.started && it.error != null }
            if (dittoService.ditto == null) arenaClient.dittoFailed()
        }
    }
}
