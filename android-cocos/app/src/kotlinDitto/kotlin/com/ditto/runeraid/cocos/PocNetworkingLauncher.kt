package com.ditto.runeraid.cocos

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.ditto.runeraid.net.ArenaClient
import com.ditto.runeraid.net.DuelFxInput
import com.ditto.runeraid.net.ArenaPhase
import com.ditto.runeraid.net.ClaimHashes
import com.ditto.runeraid.net.StatsModels
import com.ditto.runeraid.net.StatsRecords
import com.ditto.runeraid.net.CharacterRoster
import com.ditto.runeraid.net.DittoService
import com.ditto.runeraid.net.DittoSettings
import com.ditto.runeraid.net.EffectsChoice
import com.ditto.runeraid.net.HubState
import com.ditto.runeraid.net.StreamHub
import com.ditto.runeraid.net.TableClient
import com.ditto.runeraid.net.TournamentClient
import com.ditto.runeraid.net.TourneyMatchClient
import com.ditto.runeraid.net.TourneyMatchStep
import com.ditto.runeraid.net.TourneyResultSting
import com.ditto.runeraid.net.TransportMode
import com.ditto.runeraid.net.TransportSet
import com.ditto.runeraid.rules.ArenaHeroView
import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.rules.ArenaRules
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.Element
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

/**
 * Arm B (Kotlin Ditto/StreamHub) launch mode dispatch. Contains no C++ Ditto JNI or libraries.
 * Mirrors [com.ditto.runeraid.android.RuneRaidApp] so process-wide DittoService/TableClient/ArenaClient
 * behavior matches Arm A while Cocos drives rendering.
 */
object PocNetworkingLauncher {
    private const val TAG = "RuneRaid"
    private const val DITTO_SMOKE_EXTRA = "dittoCppSmoke"
    private const val DITTO_DOCUMENT_EXTRA = "dittoCppDocuments"
    private const val DITTO_ARENA_EXTRA = "dittoCppArena"
    private const val ARENA_EXTRA = "arena"

    private class KotlinDittoRuntime(context: Context) {
        val appScope = CoroutineScope(SupervisorJob())
        val dittoService: DittoService
        val tableClient: TableClient
        val arenaClient: ArenaClient
        val roster: CharacterRoster
        /** The PvP Tournament: this phone's match and its registration (the Compose app's wiring, ported). */
        val matchClient: TourneyMatchClient
        val tournamentClient: TournamentClient
        val tournament: CocosTournament

        init {
            val useServer = BuildConfig.DITTO_USE_SERVER || BuildConfig.DITTO_OFFLINE_LICENSE.isBlank()
            val settings = DittoSettings(
                databaseId = BuildConfig.DITTO_DATABASE_ID,
                connectUrl = if (useServer) BuildConfig.DITTO_CONNECT_URL else "",
                developmentToken = BuildConfig.DITTO_DEVELOPMENT_TOKEN,
                offlineLicense = BuildConfig.DITTO_OFFLINE_LICENSE,
            )
            dittoService = DittoService(context, appScope, settings).also { it.start() }
            tableClient = TableClient(context, appScope, dittoService)
            arenaClient = ArenaClient(context, appScope, tableClient)
            // The match's hello carries the claim code hash, as the Raid's Hello (logged only by the host).
            matchClient = TourneyMatchClient(appScope, context.filesDir).also { it.codeHash = { tableClient.claimCodeHash() } }
            tournamentClient = TournamentClient(appScope, tableClient, matchClient)
            tournament = KotlinDittoTournament(tournamentClient)
            roster = CharacterRoster(context).also { r ->
                r.onSelect = { hero ->
                    tableClient.setClass(hero.classId)
                    tableClient.setPortrait(hero.portraitId)
                    arenaClient.playerName = hero.name
                    tableClient.setHero(hero.id, hero.name)
                    dittoService.setPlayer(hero.name, hero.classId, hero.portraitId)
                }
                r.onClear = {
                    dittoService.clearPlayer()
                    arenaClient.playerName = null
                    tableClient.setHero("", "")
                }
                r.announce()
            }
            // A live tournament entry follows the selected hero (picked, edited, or none left after a delete or CLEAR
            // PLAYERS): the selection itself, not onSelect, which never reports "none".
            appScope.launch(Dispatchers.Main.immediate) {
                roster.state.map { it.selected }.distinctUntilChanged().collect { tournamentClient.heroChanged(it) }
            }
            // Game sound: my tournament match's result sting, once per match id (a booth correction plays nothing). The
            // Arena's comes from the duel scene; a watched match plays none.
            appScope.launch(Dispatchers.Main.immediate) {
                val sting = TourneyResultSting()
                tournamentClient.matchClient.view.collect { v ->
                    val step = v.step
                    val id = tournamentClient.matchClient.matchId
                    val tid = tournamentClient.matchClient.tournamentId
                    if (step is TourneyMatchStep.Finished && !v.watching && id != null && tid != null)
                        sting.next(tid, id, step.won)?.let { CocosSound.cue(it) }
                }
            }
            // Game sound: the SOUND settings in effect (saved, or this launch's switches) go to the native player.
            appScope.launch(Dispatchers.Main.immediate) {
                tableClient.settings.effective.map { it.sound }.distinctUntilChanged().collect { CocosSound.settings(it) }
            }
            appScope.launch {
                dittoService.status.first { it.started }
                dittoService.ditto?.let {
                    tableClient.attach(it)
                    arenaClient.attach(it)
                    dittoService.tournaments?.let { sync -> tournamentClient.attach(it, sync) }
                    Log.i(TAG, "DITTO_KOTLIN_ARENA attached sdk=${dittoService.status.value.sdkVersion} peer=${dittoService.status.value.localPeerKey}")
                }
            }
            appScope.launch {
                dittoService.status.first { !it.started && it.error != null }
                if (dittoService.ditto == null) {
                    arenaClient.dittoFailed()
                    tournamentClient.attach(null, null) // the lobby's heading and empty line, as on iOS
                    Log.w(TAG, "DITTO_KOTLIN_ARENA failed error=${dittoService.status.value.error}")
                }
            }
        }
    }

    @Volatile
    private var runtime: KotlinDittoRuntime? = null
    @Volatile
    private var liveJob: Job? = null
    @Volatile
    private var liveDriver: CocosArenaDriver? = null

    private fun ensureRuntime(context: Context): KotlinDittoRuntime =
        runtime ?: synchronized(this) {
            runtime ?: KotlinDittoRuntime(context.applicationContext).also { runtime = it }
        }

    @JvmStatic
    fun setInitialPortrait(portraitId: Int) {
        runtime?.tableClient?.setPortrait(portraitId)
    }

    @JvmStatic
    fun onAppCreate(app: RuneRaidApp) {
        ensureRuntime(app)
    }

    @JvmStatic
    fun missingPermissions(context: Context): List<String> =
        com.ditto.kotlin.transports.DittoSyncPermissions(context).missingPermissions().toList()

    @JvmStatic
    fun onPermissionsResult(context: Context) {
        runtime?.dittoService?.refreshPermissions()
    }

    @JvmStatic
    fun hasExclusiveLaunchMode(intent: Intent): Boolean {
        val hasCppExtra = intent.getStringExtra(DITTO_SMOKE_EXTRA) != null ||
            intent.getStringExtra(DITTO_DOCUMENT_EXTRA) != null ||
            intent.getStringExtra(DITTO_ARENA_EXTRA) != null
        require(!hasCppExtra) { "C++ Ditto modes require the cppDitto flavor" }
        return isLiveArenaMode(intent)
    }

    @JvmStatic
    fun isLiveArenaMode(intent: Intent): Boolean = intent.getStringExtra(ARENA_EXTRA) != null || intent.getStringExtra("arenaMock") == "2v2"

    @JvmStatic
    fun onBeforeSuperCreate(intent: Intent) {
        hasExclusiveLaunchMode(intent)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @JvmStatic
    fun onCreate(activity: Activity, intent: Intent) {
        val rt = ensureRuntime(activity)
        val portraitArg = intent.getIntExtra("portraitId", -1).takeIf { it in 1..24 }
            ?: intent.getStringExtra("portraitId")?.toIntOrNull()?.takeIf { it in 1..24 }
        portraitArg?.let { rt.tableClient.setPortrait(it) }
        intent.getStringExtra("classId")?.let { rt.tableClient.setClass(it) }
        intent.getStringExtra("hero")?.let {
            rt.roster.announce(it, intent.getStringExtra("classId"), portraitArg ?: 1)
        }
        intent.getStringExtra("event")?.let { rt.tableClient.launchEvent(it) }
        EffectsChoice.fromArg(intent.getStringExtra("effects"))?.let { rt.tableClient.launchEffects(it) }
        // Game sound switches (`--es sound off|on`, `--ei music 0-100`, `--ei sfx 0-100`, `--ez soundLog true`): this launch only.
        val launchExtras = LaunchExtras.fromIntent(intent)
        if (launchExtras.soundLog) CocosSound.log(true)
        rt.tableClient.launchSound(launchExtras.sound, launchExtras.music, launchExtras.sfx) { Log.i("RRSound", it) }
        if (intent.getBooleanExtra("autoPlay", false)) rt.arenaClient.autoPlay = true
        intent.getStringExtra("arenaStage")?.let { rt.arenaClient.stageOverride = it }
        intent.getStringExtra("arenaSudden")?.toIntOrNull()?.let { rt.arenaClient.testSuddenS = it }
        intent.getStringExtra("arenaDelay")?.toLongOrNull()?.let { rt.arenaClient.testDelayMs = it }
        intent.getStringExtra("dropLive")?.let { StreamHub.setTestDrop(it) }
        // The first launch hands its network switches to DittoService before Ditto opens (DittoService.start waits up to
        // LAUNCH_WAIT_MS for them), so they apply before sync starts. Later (a new intent, Ditto already open): applied
        // once it has started.
        val tcpAddress = intent.getStringExtra("tcpConnect")
        val transportMode = TransportMode.fromArg(intent.getStringExtra("transports"))
        val beforeStart = rt.dittoService.setLaunchNetwork(
            DittoService.LaunchNetwork(transportMode?.let { TransportSet.of(it) }, tcpAddress))
        if (!beforeStart && (transportMode != null || tcpAddress != null)) {
            rt.appScope.launch {
                rt.dittoService.status.first { it.started }
                transportMode?.let { rt.dittoService.setTransports(it) }
                tcpAddress?.let { rt.dittoService.connectTcp(it) }
            }
        }
        val launch = LaunchExtras.fromIntent(intent)
        val context = activity.applicationContext
        CocosReplayBridge.openNavigation(rt.appScope, launch, rt.tableClient, rt.arenaClient, rt.dittoService, rt.roster,
            rt.tournament) { start ->
            bindArena(context, rt, start)
        }
        if (launch.arenaMock == "2v2") {
            if (rt.arenaClient.state.value.phase == ArenaPhase.Lobby)
                bindArena(context, rt) { rt.arenaClient.startMock("2v2") }
        } else launch.arena?.let { mode -> bindArena(context, rt) { rt.arenaClient.autoStart(mode) } }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun bindArena(context: Context, rt: KotlinDittoRuntime, start: () -> Unit) {
        liveJob?.cancel()
        if (rt.arenaClient.state.value.phase != ArenaPhase.Lobby) {
            rt.arenaClient.leave()
        }
        val driver = object : CocosArenaDriver {
            override fun cast(cardId: String) {
                rt.arenaClient.balance.cards.firstOrNull { it.id == cardId }?.let(rt.arenaClient::cast)
            }

            override fun aim(cardId: String, progress: Float) {
                rt.arenaClient.balance.cards.firstOrNull { it.id == cardId }?.let { card ->
                    rt.arenaClient.aim(card.wireId, progress)
                }
            }

            override fun endAim() {
                rt.arenaClient.endAim()
            }

            override fun leave() {
                liveJob?.cancel()
                liveJob = null
                liveDriver = null
                rt.arenaClient.leave()
            }
        }
        liveDriver = driver
        CocosReplayBridge.startLive(driver)
        var currentMatchId: String? = null
        var lastLiveElapsedMs = 0L
        var rttLoggedForMatch: String? = null
        val fxTracker = KotlinFxTracker()
        val externalDir = context.getExternalFilesDir(null)
        liveJob = rt.appScope.launch(Dispatchers.Main) {
            val hubStateFlow = rt.arenaClient.hubState.flatMapLatest { hub ->
                hub?.state ?: flowOf(null)
            }
            val prizeRows = rt.arenaClient.state.map { state -> state.claim.takeIf { state.phase is ArenaPhase.Finished } }
                .distinctUntilChanged().flatMapLatest { claim ->
                    if (claim == null) flowOf(null) else {
                        val hash = ClaimHashes.hash(claim.code)
                        val records = rt.dittoService.stats?.data ?: flowOf(StatsRecords())
                        records.map { StatsModels.codeRow(claim, hash, it) }
                    }
                }.onStart { emit(null) }
            combine(
                rt.arenaClient.state,
                rt.tableClient.state,
                rt.arenaClient.playerNameState,
                hubStateFlow,
                prizeRows,
            ) { ui, table, playerName, hubState, row ->
                val prize = ui.claim?.takeIf { ui.phase is ArenaPhase.Finished }?.let { claim ->
                    if (row?.claim == claim) CocosArenaPrize.from(row) else CocosArenaPrize()
                }
                ArenaInputs(ui, table, playerName, hubState, prize)
            }.collectLatest { (ui, table, playerName, hubState, prize) ->
                when (val p = ui.phase) {
                    is ArenaPhase.Waiting -> currentMatchId = p.matchId
                    is ArenaPhase.Connecting -> currentMatchId = p.matchId
                    ArenaPhase.Lobby -> currentMatchId = null
                    is ArenaPhase.Countdown, ArenaPhase.Live -> Unit
                    is ArenaPhase.Finished -> {
                        val finishedId = currentMatchId ?: "<none>"
                        if (rttLoggedForMatch != finishedId) {
                            rttLoggedForMatch = finishedId
                            logKotlinRttSummary(
                                matchId = finishedId,
                                localDevice = hubState?.localName?.ifBlank { "android" } ?: "android",
                                hubState = hubState,
                                externalDir = externalDir,
                            )
                        }
                    }
                }
                fun publishOnce() {
                    val nowMs = SystemClock.elapsedRealtime()
                    val fxInputs = fxTracker.update(ui, nowMs)
                    val state = toCocosState(
                        ui = ui,
                        table = table,
                        playerName = playerName,
                        selectedHeroName = rt.roster.state.value.selected?.name,
                        hubState = hubState,
                        matchId = currentMatchId,
                        autoPlay = rt.arenaClient.autoPlay,
                        stageOverride = rt.arenaClient.stageOverride,
                        balance = rt.arenaClient.balance,
                        lastLiveElapsedMs = lastLiveElapsedMs,
                        events = emptyList(),
                        fxInputs = fxInputs,
                        nowMs = nowMs,
                    )
                    if (state.phase == CocosReplayPhase.LIVE) {
                        lastLiveElapsedMs = state.elapsedMs
                    } else if (state.phase == CocosReplayPhase.WAITING) {
                        lastLiveElapsedMs = 0L
                    }
                    CocosReplayBridge.publishLiveState(state.copy(prize = prize))
                }
                publishOnce()
                if (ui.phase is ArenaPhase.Countdown) {
                    while (isActive) {
                        delay(100)
                        publishOnce()
                    }
                } else if (ui.phase == ArenaPhase.Live) {
                    val warning = ui.opponent?.takeIf { it.incomingCard != 0 }
                    if (warning != null) {
                        val remaining = warning.incomingAtMs + 501 - SystemClock.elapsedRealtime()
                        if (remaining > 0) {
                            delay(remaining)
                            publishOnce()
                        }
                    }
                }
            }
        }
        start()
    }

    private data class ArenaInputs(val ui: ArenaClient.UiState, val table: TableClient.UiState,
                                  val playerName: String?, val hubState: HubState?, val prize: CocosArenaPrize?)

    private fun logKotlinRttSummary(
        matchId: String,
        localDevice: String,
        hubState: HubState?,
        externalDir: File?,
    ) {
        val peer = hubState?.peers?.firstOrNull { it.rttHistory.isNotEmpty() } ?: return
        val summary = PocLatencySummary.fromMillis(peer.rttHistory) ?: return
        val route = peer.transports.sorted().joinToString("+").ifEmpty { "routed" }
        val peerName = peer.deviceName.replace(",", " ")
        val localClean = localDevice.replace(",", " ")
        val csvPath = externalDir?.let { base ->
            runCatching {
                val latency = File(base, "latency").apply { mkdirs() }
                val stamp = SimpleDateFormat("yyyy-MM-dd'T'HHmmss", Locale.US).format(Date())
                val file = File(latency, "rtt-arena-${localClean.replace(" ", "_")}-$stamp.csv")
                val nowMs = System.currentTimeMillis()
                buildString {
                    append("wall_time_ms,role,local_device,peer_key,peer_device,rtt_ms,transports\n")
                    peer.rttHistory.forEachIndexed { idx, rtt ->
                        append("${nowMs - (peer.rttHistory.size - 1 - idx) * 1000L},arena,$localClean,${peer.peerKey},$peerName,$rtt,$route\n")
                    }
                }.also { file.writeText(it) }
                file.absolutePath
            }.getOrNull()
        }
        Log.i(
            TAG,
            "DITTO_KOTLIN_ARENA RTT_SUMMARY reason=finish match=$matchId peer=$peerName transports=$route " +
                "count=${summary.count} p50_ms=${"%.1f".format(summary.p50Ms)} " +
                "p95_ms=${"%.1f".format(summary.p95Ms)} p99_ms=${"%.1f".format(summary.p99Ms)} " +
                "max_ms=${"%.1f".format(summary.maxMs)} csv=${csvPath ?: "(none)"}",
        )
    }

    @JvmStatic
    fun onNewIntent(activity: Activity, intent: Intent) {
        if (isLiveArenaMode(intent)) {
            onCreate(activity, intent)
        }
    }

    @JvmStatic
    fun onFinish(intent: Intent) {
        if (liveDriver != null) {
            liveJob?.cancel()
            liveJob = null
            liveDriver?.let { CocosReplayBridge.stopLive(it) }
            liveDriver = null
            runtime?.arenaClient?.leave()
        }
    }

    private fun toCocosState(
        ui: ArenaClient.UiState,
        table: TableClient.UiState,
        playerName: String?,
        selectedHeroName: String?,
        hubState: HubState?,
        matchId: String?,
        autoPlay: Boolean,
        stageOverride: String?,
        balance: Balance,
        lastLiveElapsedMs: Long,
        events: List<CocosPresentationEvent>,
        fxInputs: List<DuelFxInput>,
        nowMs: Long,
    ): CocosReplayState {
        val localClassId = ui.localClassId ?: table.classId
        val localPortraitId = ui.localPortraitId ?: table.portraitId
        val localName = ui.localName ?: playerName ?: selectedHeroName ?: "?"
        val maxHp = ArenaRules.arenaHp(balance, localClassId)
        val localView = ui.me ?: ArenaHeroView(
            hp = maxHp,
            maxHp = maxHp,
            powerMilli = 0,
            hand = emptyList(),
            weakness = Element.PHYSICAL,
            glowing = false,
            knockedOut = false,
        )
        val opp = ui.opponent
        val oppView = opp?.asHeroView() ?: ArenaHeroView(1, 1, 0, emptyList(), Element.PHYSICAL, false, false)
        val phase: CocosReplayPhase
        val countdownSeconds: Int
        val elapsedMs: Long
        var result: ArenaResult? = null
        when (val p = ui.phase) {
            ArenaPhase.Lobby, is ArenaPhase.Waiting -> {
                phase = CocosReplayPhase.WAITING
                countdownSeconds = 0
                elapsedMs = 0L
            }
            is ArenaPhase.Connecting -> {
                phase = CocosReplayPhase.CONNECTING
                countdownSeconds = 0
                elapsedMs = 0L
            }
            is ArenaPhase.Countdown -> {
                phase = CocosReplayPhase.COUNTDOWN
                countdownSeconds = ceil((p.untilMs - nowMs).coerceAtLeast(0L) / 1000.0).toInt().coerceAtLeast(1)
                elapsedMs = 0L
            }
            ArenaPhase.Live -> {
                phase = CocosReplayPhase.LIVE
                countdownSeconds = 0
                elapsedMs = ui.liveSinceMs?.let { (nowMs - it).coerceAtLeast(0L) } ?: 0L
            }
            is ArenaPhase.Finished -> {
                phase = CocosReplayPhase.FINISHED
                countdownSeconds = 0
                elapsedMs = lastLiveElapsedMs.coerceIn(0L, balance.arena.matchMs)
                result = p.result
            }
        }
        val rttMs = opp?.peerKey?.let { key ->
            hubState?.peers?.firstOrNull { it.peerKey == key }?.rttMs
        }
        val incomingCard = opp?.incomingCard?.takeIf { it != 0 }?.let { balance.cardByWireId(it)?.id }
        val incomingVisible = opp != null && opp.incomingCard != 0 && nowMs - opp.incomingAtMs <= 500L
        return CocosReplayState(
            phase = phase,
            elapsedMs = elapsedMs,
            countdownSeconds = countdownSeconds,
            local = localView,
            opponent = oppView,
            otherOpponents = ui.otherOpponents,
            teammates = ui.teammates,
            incomingCard = incomingCard,
            incomingAtMs = opp?.incomingAtMs ?: 0L,
            incomingVisible = incomingVisible,
            lastResult = ui.lastResult?.let {
                CocosReplayFeedback(it.text, it.good, it.combo, it.seq, hitTaken = false)
            },
            lastHitTaken = ui.lastHitTaken?.let {
                CocosReplayFeedback(it.text, it.good, it.combo, it.seq, hitTaken = true)
            },
            result = result,
            id = matchId ?: "live",
            matchId = matchId,
            stage = CocosArenaStage.pick(ui.seed, stageOverride),
            localSide = CocosArenaSideConfig(localName, localClassId, localPortraitId),
            opponentSide = if (opp != null) {
                CocosArenaSideConfig(opp.name, opp.classId, opp.portraitId)
            } else {
                CocosArenaSideConfig("?", "warrior", 1)
            },
            header = rttMs?.let { "ARENA PVP · $it ms" } ?: "ARENA PVP · NO HOST",
            interactive = phase == CocosReplayPhase.LIVE && !autoPlay,
            events = events,
            // Task 7: the Arena client's effect inputs (me slot 0, the opponent 1, the state's defaults).
            fxInputs = fxInputs,
        )
    }

    /**
     * The Arena's effects: every one comes from the client's own effect inputs ([ArenaClient.UiState.fxInputs]: casts, hits,
     * blocks, NO POWER, both players' self cards from their ArenaNote, and the knockouts no hit reported, which the client
     * adds once through ArenaKoLatch), passed through; those first seen more than [CocosEventBuffer.DEFAULT_MAX_AGE_MS] ago
     * drop, as the side-based events always did. Final review I1: no state edge here any more (the Swift client does the same).
     */
    private class KotlinFxTracker {
        private var activePhase: ArenaPhase? = null
        /** The inputs' seqs with when each was first seen (oldest first). */
        private val fxSeen = ArrayDeque<Pair<Long, Long>>()
        private var lastFxSeq = 0L

        fun update(ui: ArenaClient.UiState, nowMs: Long): List<DuelFxInput> {
            val phase = ui.phase
            if (phase is ArenaPhase.Waiting || phase is ArenaPhase.Connecting || phase is ArenaPhase.Lobby) {
                if (activePhase !is ArenaPhase.Waiting && activePhase !is ArenaPhase.Connecting) {
                    fxSeen.clear()
                    lastFxSeq = 0L
                }
            }
            activePhase = phase
            val fresh = ui.fxInputs.filter { it.seq > lastFxSeq }
            for (input in fresh) fxSeen.addLast(input.seq to nowMs)
            fresh.maxOfOrNull { it.seq }?.let { lastFxSeq = it }
            while (fxSeen.isNotEmpty() && (nowMs - fxSeen.first().second > CocosEventBuffer.DEFAULT_MAX_AGE_MS ||
                    fxSeen.size > DuelFxInput.MAX)) fxSeen.removeFirst()
            val kept = fxSeen.mapTo(HashSet()) { it.first }
            return ui.fxInputs.filter { it.seq in kept }
        }
    }
}
