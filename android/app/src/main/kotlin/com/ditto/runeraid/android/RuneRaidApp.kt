package com.ditto.runeraid.android

import android.app.Application
import com.ditto.runeraid.net.DittoService
import com.ditto.runeraid.net.DittoSettings
import com.ditto.runeraid.net.ArenaClient
import com.ditto.runeraid.net.TableClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class RuneRaidApp : Application() {
    /** App-wide scope; Ditto lives as long as the process. */
    val appScope = CoroutineScope(SupervisorJob())

    lateinit var dittoService: DittoService
        private set
    lateinit var tableClient: TableClient
        private set
    lateinit var arenaClient: ArenaClient
    /** The PvP Tournament lobby and this phone's entries (phase 2: registration). */
    lateinit var tournamentClient: com.ditto.runeraid.net.TournamentClient
        private set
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
        // Phase 4: the match client's hello carries the claim code hash, as the Raid's Hello (logged only by the host).
        val matchClient = com.ditto.runeraid.net.TourneyMatchClient(appScope, filesDir).also { it.codeHash = { tableClient.claimCodeHash() } }
        tournamentClient = com.ditto.runeraid.net.TournamentClient(appScope, tableClient, matchClient)
        // Phase 5, the call alert (Decision 9): YOU'RE UP for a new match vibrates once and plays the notification sound.
        tournamentClient.onCallAlert = { playCallAlert() }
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
            r.onClear = {
                // CLEAR PLAYERS: the old id's tournament entries are withdrawn before the new id (already saved by
                // PlayerReset) is used anywhere (TableClient.resetPlayer follows in MainActivity.clearPlayers).
                getSharedPreferences("runeraid", MODE_PRIVATE).getString(com.ditto.runeraid.net.PlayerReset.PLAYER_ID_KEY, null)
                    ?.let { tournamentClient.clearPlayer(it) }
                dittoService.clearPlayer(); arenaClient.playerName = null; tableClient.setHero("", "")
            }
            r.announce()
        }
        // A live tournament entry follows the selected hero (picked, edited, or none left after a delete or CLEAR
        // PLAYERS): the selection itself, not onSelect, which never reports "none" (as iOS's onChange(of: roster.selected)).
        appScope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
            roster.state.map { it.selected }.distinctUntilChanged().collect { tournamentClient.heroChanged(it) }
        }
        appScope.launch {
            dittoService.status.first { it.started }
            dittoService.ditto?.let { d ->
                tableClient.attach(d); arenaClient.attach(d)
                dittoService.tournaments?.let { tournamentClient.attach(d, it) }
            }
        }
        // Ditto's start failed: the Arena lobby says so (with or without an error text), as iOS does.
        appScope.launch {
            dittoService.status.first { !it.started && it.error != null }
            if (dittoService.ditto == null) {
                arenaClient.dittoFailed()
                tournamentClient.attach(null, null) // the lobby's heading and empty line, as on iOS
            }
        }
    }

    /**
     * The tournament call alert (phase 5, Decision 9): one 300 ms buzz and the system notification sound. The app holds
     * VIBRATE; a phone with no vibrator or no notification sound just skips that part. Swift twin: `CallAlert.play()`.
     */
    private fun playCallAlert() {
        runCatching {
            val vibrator = if (android.os.Build.VERSION.SDK_INT >= 31) {
                getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION") getSystemService(android.os.Vibrator::class.java)
            }
            vibrator?.vibrate(android.os.VibrationEffect.createOneShot(300, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
        }.onFailure { android.util.Log.w("RuneRaid", "call alert: no vibration (${it.message})") }
        runCatching {
            val uri = android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)
            android.media.RingtoneManager.getRingtone(this, uri)?.play()
        }.onFailure { android.util.Log.w("RuneRaid", "call alert: no sound (${it.message})") }
    }
}
