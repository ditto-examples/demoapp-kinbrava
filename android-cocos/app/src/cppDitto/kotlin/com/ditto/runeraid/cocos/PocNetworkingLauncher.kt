package com.ditto.runeraid.cocos

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.ditto.runeraid.net.ArenaClient
import com.ditto.runeraid.net.ArenaPhase
import com.ditto.runeraid.net.CharacterRoster
import com.ditto.runeraid.net.DittoService
import com.ditto.runeraid.net.DittoSettings
import com.ditto.runeraid.net.EffectsChoice
import com.ditto.runeraid.net.HubState
import com.ditto.runeraid.net.StreamHub
import com.ditto.runeraid.net.TableClient
import com.ditto.runeraid.net.TransportMode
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
 * Arm C (C++ Ditto) launch mode dispatch and process-wide runtime.
 * Mirrors [kotlinDitto]'s `PocNetworkingLauncher` and [com.ditto.runeraid.android.RuneRaidApp]
 * so DittoService/TableClient/ArenaClient/StatsSync/MeshPresence match across both flavors.
 */
object PocNetworkingLauncher {
    private const val TAG = "RuneRaid"
    private const val DITTO_SMOKE_EXTRA = "dittoCppSmoke"
    private const val DITTO_DOCUMENT_EXTRA = "dittoCppDocuments"
    private const val DITTO_ARENA_EXTRA = "dittoCppArena"
    private const val ARENA_EXTRA = "arena"
    private const val DITTO_TCP_SERVER_EXTRA = "dittoCppTcpServer"
    private const val TCP_CONNECT_EXTRA = "tcpConnect"
    private const val TCP_LISTEN_EXTRA = "tcpListen"
    private const val DITTO_PROFILE_EXTRA = "dittoCppProfile"
    private const val DITTO_RECOVERY_EXTRA = "dittoCppRecovery"
    private const val DQL_DELAY_EXTRA = "dqlDelay"
    private const val TRANSPORTS_EXTRA = "transports"

    private class CppDittoRuntime(context: Context, initialPortraitId: Int?) {
        val appScope = CoroutineScope(SupervisorJob())
        val dittoService: DittoService
        val tableClient: TableClient
        val arenaClient: ArenaClient
        val roster: CharacterRoster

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
            initialPortraitId?.let { tableClient.setPortrait(it) }
            arenaClient = ArenaClient(context, appScope, tableClient)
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
            appScope.launch {
                dittoService.status.first { it.started }
                dittoService.ditto?.let {
                    tableClient.attach(it)
                    arenaClient.attach(it)
                    Log.i(
                        TAG,
                        "DITTO_CPP_ARENA attached sdk=${dittoService.status.value.sdkVersion} peer=${dittoService.status.value.localPeerKey}",
                    )
                }
            }
            appScope.launch {
                dittoService.status.first { !it.started && it.error != null }
                if (dittoService.ditto == null) {
                    arenaClient.dittoFailed()
                    Log.w(TAG, "DITTO_CPP_ARENA failed error=${dittoService.status.value.error}")
                }
            }
        }
    }

    @Volatile
    private var runtime: CppDittoRuntime? = null
    @Volatile
    private var pendingInitialPortraitId: Int? = null
    @Volatile
    private var liveJob: Job? = null
    @Volatile
    private var liveDriver: CocosArenaDriver? = null

    private fun ensureRuntime(context: Context): CppDittoRuntime =
        runtime ?: synchronized(this) {
            runtime ?: CppDittoRuntime(context.applicationContext, pendingInitialPortraitId).also { runtime = it }
        }

    @JvmStatic
    private external fun nativeStartDittoSmoke(
        mode: String,
        persistenceDirectory: String,
        databaseId: String,
        offlineLicense: String,
        tcpServer: String?,
        context: Context,
    )

    private fun hasExclusiveSmokeMode(intent: Intent): Boolean {
        val smoke = intent.getStringExtra(DITTO_SMOKE_EXTRA)
        val docs = intent.getStringExtra(DITTO_DOCUMENT_EXTRA)
        val cppArena = intent.getStringExtra(DITTO_ARENA_EXTRA)
        val count = listOfNotNull(smoke, docs, cppArena).size
        require(count <= 1) { "Choose only one native Ditto smoke mode" }
        return count == 1
    }

    @JvmStatic
    fun hasExclusiveLaunchMode(intent: Intent): Boolean {
        val smoke = hasExclusiveSmokeMode(intent)
        val liveArena = intent.getStringExtra(ARENA_EXTRA)
        require(!(smoke && liveArena != null)) { "Choose only one native Ditto smoke or replay mode" }
        return smoke || liveArena != null
    }

    @JvmStatic
    fun isLiveArenaMode(intent: Intent): Boolean = intent.getStringExtra(ARENA_EXTRA) != null

    @JvmStatic
    fun setInitialPortrait(portraitId: Int) {
        pendingInitialPortraitId = portraitId
        runtime?.tableClient?.setPortrait(portraitId)
    }

    @JvmStatic
    fun onAppCreate(app: RuneRaidApp) {
        // Cocos has its own JNI_OnLoad and runeraid_cocos links libditto.so, so load it at app start.
        System.loadLibrary("ditto")
    }

    @JvmStatic
    fun missingPermissions(context: Context): List<String> {
        val fromAar = runCatching {
            val perms = com.ditto.internal.transports.DittoSyncPermissions(context)
            perms.missingPermissions(perms.requiredPermissions()).toList()
        }.getOrElse { emptyList() }
        val fromNative = runCatching { NativeDitto.missingPermissions().toList() }.getOrElse { emptyList() }
        return (fromAar + fromNative).distinct()
    }

    @JvmStatic
    fun onPermissionsResult(context: Context) {
        runtime?.dittoService?.refreshPermissions()
        runCatching { NativeDitto.refreshPermissions() }
    }

    @JvmStatic
    fun onBeforeSuperCreate(intent: Intent) {
        hasExclusiveLaunchMode(intent)
        System.loadLibrary("ditto")
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @JvmStatic
    fun onCreate(activity: Activity, intent: Intent) {
        val smokeMode = intent.getStringExtra(DITTO_SMOKE_EXTRA)
        val documentMode = intent.getStringExtra(DITTO_DOCUMENT_EXTRA)
        val cppArenaMode = intent.getStringExtra(DITTO_ARENA_EXTRA)
        val tcpServer = intent.getStringExtra(DITTO_TCP_SERVER_EXTRA)
        when {
            smokeMode != null -> {
                nativeStartDittoSmoke(
                    smokeMode,
                    activity.filesDir.absolutePath,
                    BuildConfig.DITTO_DATABASE_ID,
                    BuildConfig.DITTO_OFFLINE_LICENSE,
                    tcpServer,
                    activity.applicationContext,
                )
                return
            }
            documentMode != null -> {
                PocDocumentSmoke.start(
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
                return
            }
            cppArenaMode != null -> {
                PocArenaSmoke.start(
                    activity = activity,
                    mode = cppArenaMode,
                    tcpServer = tcpServer,
                    profile = intent.getStringExtra(DITTO_PROFILE_EXTRA),
                    recovery = intent.getStringExtra(DITTO_RECOVERY_EXTRA),
                    dqlDelay = intent.getStringExtra(DQL_DELAY_EXTRA),
                )
                return
            }
        }

        val rt = ensureRuntime(activity)
        val extras = LaunchExtras.fromIntent(intent)
        extras.portraitId?.let { rt.tableClient.setPortrait(it) }
        extras.classId?.let { rt.tableClient.setClass(it) }
        extras.hero?.let { rt.roster.announce(it, extras.classId, extras.portraitId ?: 1) }
        if (extras.hasEvent) {
            rt.tableClient.launchEvent(extras.event.orEmpty())
        }
        EffectsChoice.fromArg(extras.effects)?.let { rt.tableClient.launchEffects(it) }
        if (extras.hasAutoPlay && extras.autoPlay) rt.arenaClient.autoPlay = true
        extras.arenaStage?.let { rt.arenaClient.stageOverride = it }
        if (extras.arenaSuddenS > 0) rt.arenaClient.testSuddenS = extras.arenaSuddenS
        if (extras.arenaDelayMs > 0L) rt.arenaClient.testDelayMs = extras.arenaDelayMs
        extras.dropLive?.let { StreamHub.setTestDrop(it) }
        extras.tcpConnect?.let { addr ->
            rt.appScope.launch {
                rt.dittoService.status.first { it.started }
                rt.dittoService.connectTcp(addr)
            }
        }
        TransportMode.fromArg(extras.transports)?.let { transportMode ->
            rt.appScope.launch {
                rt.dittoService.status.first { it.started }
                rt.dittoService.setTransports(transportMode)
            }
        }
        val launch = LaunchExtras.fromIntent(intent)
        val context = activity.applicationContext
        CocosReplayBridge.openNavigation(rt.appScope, launch, rt.tableClient, rt.arenaClient, rt.dittoService, rt.roster) { start ->
            bindArena(context, rt, start)
        }
        launch.arena?.let { mode -> bindArena(context, rt) { rt.arenaClient.autoStart(mode) } }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun bindArena(context: Context, rt: CppDittoRuntime, start: () -> Unit) {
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
        val eventTracker = CppEventTracker(rt.arenaClient.balance)
        val externalDir = context.getExternalFilesDir(null)
        liveJob = rt.appScope.launch(Dispatchers.Main) {
            val hubStateFlow = rt.arenaClient.hubState.flatMapLatest { hub ->
                hub?.state ?: flowOf(null)
            }
            combine(
                rt.arenaClient.state,
                rt.tableClient.state,
                rt.arenaClient.playerNameState,
                hubStateFlow,
            ) { ui, table, playerName, hubState ->
                Triple(ui, table, playerName to hubState)
            }.collectLatest { (ui, table, extrasPair) ->
                val (playerName, hubState) = extrasPair
                when (val p = ui.phase) {
                    is ArenaPhase.Waiting -> currentMatchId = p.matchId
                    is ArenaPhase.Connecting -> currentMatchId = p.matchId
                    ArenaPhase.Lobby -> currentMatchId = null
                    is ArenaPhase.Countdown, ArenaPhase.Live -> Unit
                    is ArenaPhase.Finished -> {
                        val finishedId = currentMatchId ?: "<none>"
                        if (rttLoggedForMatch != finishedId) {
                            rttLoggedForMatch = finishedId
                            logCppRttSummary(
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
                    val events = eventTracker.update(ui, nowMs)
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
                        events = events,
                        nowMs = nowMs,
                    )
                    if (state.phase == CocosReplayPhase.LIVE) {
                        lastLiveElapsedMs = state.elapsedMs
                    } else if (state.phase == CocosReplayPhase.WAITING) {
                        lastLiveElapsedMs = 0L
                    }
                    CocosReplayBridge.publishLiveState(state)
                }
                publishOnce()
                if (ui.phase is ArenaPhase.Countdown) {
                    while (isActive) {
                        delay(100)
                        publishOnce()
                    }
                }
            }
        }
        start()
    }

    private fun logCppRttSummary(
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
            "DITTO_CPP_ARENA RTT_SUMMARY reason=finish match=$matchId peer=$peerName transports=$route " +
                "count=${summary.count} p50_ms=${"%.1f".format(summary.p50Ms)} " +
                "p95_ms=${"%.1f".format(summary.p95Ms)} p99_ms=${"%.1f".format(summary.p99Ms)} " +
                "max_ms=${"%.1f".format(summary.maxMs)} csv=${csvPath ?: "(none)"}",
        )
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
        if (intent.getStringExtra(DITTO_ARENA_EXTRA) != null) {
            PocArenaSmoke.close()
        }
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
        val oppView = if (opp != null) {
            val oppMax = maxOf(1, opp.maxHp)
            ArenaHeroView(
                hp = opp.hp,
                maxHp = oppMax,
                powerMilli = 0,
                hand = emptyList(),
                weakness = opp.glow ?: Element.PHYSICAL,
                glowing = opp.glow != null,
                shielded = opp.shielded,
                knockedOut = opp.knockedOut,
            )
        } else {
            ArenaHeroView(
                hp = 1,
                maxHp = 1,
                powerMilli = 0,
                hand = emptyList(),
                weakness = Element.PHYSICAL,
                glowing = false,
                knockedOut = false,
            )
        }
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
        )
    }

    private class CppEventTracker(private val balance: Balance) {
        private val buffer = CocosEventBuffer()
        private var nextSeq = 1L
        private var lastResultSeq = 0L
        private var lastHitSeq = 0L
        private var wasOppShielded = false
        private var wasOppKo = false
        private var wasLocalKo = false
        private var lastOppHp: Int? = null
        private var activePhase: ArenaPhase? = null

        fun update(ui: ArenaClient.UiState, nowMs: Long): List<CocosPresentationEvent> {
            val phase = ui.phase
            if (phase is ArenaPhase.Waiting || phase is ArenaPhase.Connecting || phase is ArenaPhase.Lobby) {
                if (activePhase !is ArenaPhase.Waiting && activePhase !is ArenaPhase.Connecting) {
                    buffer.clear()
                    nextSeq = 1L
                    lastResultSeq = ui.lastResult?.seq ?: 0L
                    lastHitSeq = ui.lastHitTaken?.seq ?: 0L
                    wasOppShielded = false
                    wasOppKo = false
                    wasLocalKo = false
                    lastOppHp = null
                }
            }
            activePhase = phase

            val localKo = ui.me?.knockedOut == true
            val opp = ui.opponent
            val oppKo = opp?.knockedOut == true
            var emittedLocalKo = false
            var emittedOppKo = false

            ui.lastResult?.let { fb ->
                if (fb.seq != 0L && fb.seq != lastResultSeq) {
                    lastResultSeq = fb.seq
                    val text = fb.text
                    when {
                        text.endsWith(": not enough power") -> emit(
                            nowMs,
                            CocosEventKind.FAIL,
                            CocosEventSide.LOCAL,
                            CocosEventSide.LOCAL,
                            label = "NO POWER",
                        )
                        text.endsWith(": blocked!") -> {
                            val card = balance.cards.firstOrNull { text.startsWith("${it.name}: blocked!") }
                            val elem = card?.element?.name?.lowercase()
                            emit(nowMs, CocosEventKind.CAST, CocosEventSide.LOCAL, CocosEventSide.OPPONENT, card?.id, card?.name, elem)
                            emit(nowMs, CocosEventKind.BLOCK, CocosEventSide.LOCAL, CocosEventSide.OPPONENT, card?.id, card?.name, elem, label = "BLOCKED!")
                        }
                        text.endsWith("!") && !text.contains(" · ") -> {
                            val card = balance.cards.firstOrNull { text == "${it.name}!" }
                            val elem = card?.element?.name?.lowercase()
                            val healPct = if (card != null) card.selfHealPct + card.soloHealPct + card.partyHealPct else 0
                            when {
                                card != null && (card.blockMs > 0 || card.dodgeMs > 0 || card.guardMs > 0 || card.tauntMs > 0) -> emit(
                                    nowMs, CocosEventKind.SHIELD, CocosEventSide.LOCAL, CocosEventSide.LOCAL,
                                    card.id, card.name, elem, label = card.name.uppercase(),
                                )
                                healPct > 0 -> {
                                    val healed = maxOf(1, (ui.me?.maxHp ?: 250) * healPct / 100)
                                    emit(
                                        nowMs, CocosEventKind.HEAL, CocosEventSide.LOCAL, CocosEventSide.LOCAL,
                                        card?.id, card?.name, elem, amount = healed, label = "+$healed",
                                    )
                                }
                                else -> emit(
                                    nowMs, CocosEventKind.CAST, CocosEventSide.LOCAL, CocosEventSide.LOCAL,
                                    card?.id, card?.name, elem, label = text,
                                )
                            }
                        }
                        fb.id != 0 -> {
                            val card = balance.cards.firstOrNull { text.startsWith("${it.name} ") }
                            val elem = card?.element?.name?.lowercase()
                            val ko = text.contains(" · KO!")
                            val dmg = Regex("""^\D+\s+([\d,]+)""").find(text)?.groupValues?.getOrNull(1)
                                ?.replace(",", "")?.toIntOrNull() ?: 0
                            emit(nowMs, CocosEventKind.CAST, CocosEventSide.LOCAL, CocosEventSide.OPPONENT, card?.id, card?.name, elem)
                            emit(
                                nowMs, CocosEventKind.HIT, CocosEventSide.LOCAL, CocosEventSide.OPPONENT,
                                card?.id, card?.name, elem, amount = dmg, weakness = fb.combo,
                                siphon = card?.siphon == true && dmg > 0, knockedOut = ko,
                            )
                            if (ko) {
                                emittedOppKo = true
                                emit(nowMs, CocosEventKind.KO, CocosEventSide.LOCAL, CocosEventSide.OPPONENT, card?.id, card?.name, elem)
                            }
                        }
                    }
                }
            }

            ui.lastHitTaken?.let { fb ->
                if (fb.seq != 0L && fb.seq != lastHitSeq) {
                    lastHitSeq = fb.seq
                    val text = fb.text
                    when {
                        text.startsWith("Blocked ") -> {
                            val card = balance.cards.firstOrNull { text.endsWith("'s ${it.name}!") }
                            val elem = card?.element?.name?.lowercase()
                            emit(nowMs, CocosEventKind.CAST, CocosEventSide.OPPONENT, CocosEventSide.LOCAL, card?.id, card?.name, elem)
                            emit(nowMs, CocosEventKind.BLOCK, CocosEventSide.OPPONENT, CocosEventSide.LOCAL, card?.id, card?.name, elem, label = "BLOCKED!")
                        }
                        text.contains(" hit you with ") -> {
                            val card = balance.cards.firstOrNull { text.contains(" with ${it.name}:") }
                            val elem = card?.element?.name?.lowercase()
                            val dmg = Regex(""":\s+([\d,]+)""").find(text)?.groupValues?.getOrNull(1)
                                ?.replace(",", "")?.toIntOrNull() ?: 0
                            emit(nowMs, CocosEventKind.CAST, CocosEventSide.OPPONENT, CocosEventSide.LOCAL, card?.id, card?.name, elem)
                            emit(
                                nowMs, CocosEventKind.HIT, CocosEventSide.OPPONENT, CocosEventSide.LOCAL,
                                card?.id, card?.name, elem, amount = dmg, weakness = fb.combo, knockedOut = localKo,
                            )
                            if (localKo && !wasLocalKo) {
                                emittedLocalKo = true
                                emit(nowMs, CocosEventKind.KO, CocosEventSide.OPPONENT, CocosEventSide.LOCAL, card?.id, card?.name, elem)
                            }
                        }
                    }
                }
            }

            if (opp != null) {
                if (opp.shielded && !wasOppShielded) {
                    emit(nowMs, CocosEventKind.SHIELD, CocosEventSide.OPPONENT, CocosEventSide.OPPONENT, label = "SHIELD")
                }
                val prevHp = lastOppHp
                if (phase is ArenaPhase.Live && prevHp != null && opp.hp > prevHp) {
                    val delta = opp.hp - prevHp
                    emit(nowMs, CocosEventKind.HEAL, CocosEventSide.OPPONENT, CocosEventSide.OPPONENT, amount = delta, label = "+$delta")
                }
                lastOppHp = opp.hp
                wasOppShielded = opp.shielded
            } else {
                lastOppHp = null
                wasOppShielded = false
            }

            if (localKo && !wasLocalKo && !emittedLocalKo) {
                emit(nowMs, CocosEventKind.KO, CocosEventSide.OPPONENT, CocosEventSide.LOCAL)
            }
            if (oppKo && !wasOppKo && !emittedOppKo) {
                emit(nowMs, CocosEventKind.KO, CocosEventSide.LOCAL, CocosEventSide.OPPONENT)
            }
            wasLocalKo = localKo
            wasOppKo = oppKo
            return buffer.snapshot(nowMs)
        }

        private fun emit(
            nowMs: Long,
            kind: CocosEventKind,
            actor: CocosEventSide,
            target: CocosEventSide,
            cardId: String? = null,
            cardName: String? = null,
            element: String? = null,
            amount: Int = 0,
            weakness: Boolean = false,
            siphon: Boolean = false,
            knockedOut: Boolean = false,
            label: String? = null,
        ) {
            buffer.add(
                nowMs,
                CocosPresentationEvent(
                    seq = nextSeq++,
                    kind = kind,
                    actor = actor,
                    target = target,
                    cardId = cardId,
                    cardName = cardName,
                    element = element,
                    amount = amount,
                    weakness = weakness,
                    siphon = siphon,
                    knockedOut = knockedOut,
                    label = label,
                ),
            )
        }
    }
}
