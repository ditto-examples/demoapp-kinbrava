package com.ditto.runeraid.net

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.ditto.kotlin.Ditto
import com.ditto.kotlin.DittoStoreObserver
import com.ditto.kotlin.DittoSyncSubscription
import com.ditto.runeraid.proto.ArenaAim
import com.ditto.runeraid.proto.ArenaCast
import com.ditto.runeraid.proto.ArenaFormat
import com.ditto.runeraid.proto.ArenaHello
import com.ditto.runeraid.proto.ArenaHit
import com.ditto.runeraid.proto.ArenaKo
import com.ditto.runeraid.proto.ArenaNote
import com.ditto.runeraid.proto.ArenaStart
import com.ditto.runeraid.proto.ArenaState
import com.ditto.runeraid.proto.Envelope
import com.ditto.runeraid.proto.HlcStamp
import com.ditto.runeraid.proto.HeroClass
import com.ditto.runeraid.rules.ArenaHero
import com.ditto.runeraid.rules.ArenaHeroView
import com.ditto.runeraid.rules.ArenaHitOutcome
import com.ditto.runeraid.rules.ArenaWitness
import com.ditto.runeraid.rules.ArenaEnd
import com.ditto.runeraid.rules.ArenaEndRules
import com.ditto.runeraid.rules.EndTracker
import com.ditto.runeraid.rules.EndVerdict
import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.rules.ArenaRules
import com.ditto.runeraid.rules.ArenaStartFlow
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.CastStatus
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.rules.Hlc
import com.ditto.runeraid.rules.HlcClock
import com.ditto.runeraid.rules.NumberText
import com.ditto.runeraid.stats.ArenaRecord
import com.ditto.runeraid.stats.ArenaSide
import com.ditto.runeraid.stats.ClaimCode
import com.ditto.runeraid.stats.RecordDocs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okio.ByteString.Companion.toByteString
import org.json.JSONObject

/**
 * 1v1 Arena, no host (docs/07-prototype-plan.md, Phase 5). The Kotlin twin of
 * apple/Packages/RRNet/Sources/RRNet/ArenaClient.swift:
 * - Lobby in `arenaMatches` ({eventId, matchId} `_id`); `players` / `results` are maps keyed by
 *   playerId and each phone writes only its own key (Ditto data-modeling skill: per-key MAP merge).
 * - Both phones bind; the smaller peer key connects and sends ArenaHello first.
 * - One start for both heroes ([ArenaStartFlow]): on the Hello exchange both count down; the smaller peer key (the
 *   clock owner) names the start in ArenaStart and the other phone moves its countdown to that moment.
 * - ArenaState ~10 Hz both ways; ArenaCast → target applies (shared ArenaHero) → ArenaHit back.
 * - The result: each phone fixes how the match ended for its own hero once ([ArenaEnd]: knocked out at a hybrid
 *   logical clock stamp, or standing with an HP share) and sends it (ArenaKo, repeated; and `ends.<playerId>` in the
 *   match document, which survives a dropped stream). [resolve] shows a result only from both ends
 *   ([ArenaEndRules.result]), so two phones never show different results.
 * - The replay check: everything that changes my hero goes out as a numbered, timed log entry (ArenaCast, ArenaHit,
 *   ArenaNote), and an [ArenaWitness] replays the opponent's hero from theirs. It only watches: this phone uses what
 *   the other phone reports (so the two always show the same result), and a difference between the report and the
 *   rules is a dispute, written to the log and to `results` for whoever looks into a match.
 */
class ArenaClient(
    private val context: Context,
    private val scope: CoroutineScope,
    private val table: TableClient,
) : DuelSource {
    typealias Phase = ArenaPhase
    typealias LobbyMatch = ArenaLobbyMatch
    typealias Opponent = ArenaOpponent
    typealias UiState = ArenaUiState
    typealias Teammate = ArenaTeammate

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    override val balance: Balance = Balance.default

    /**
     * [DuelSource]: the duel screen's view of [state] ([duelOf]). The Arena screen derives it from its own reader of
     * [state] in composition (no hop); this flow is for any other reader. No behaviour of the Arena changes.
     */
    override val duel: StateFlow<DuelUi> by lazy {
        state.map(::duelOf).stateIn(scope, SharingStarted.WhileSubscribed(), duelOf(state.value))
    }

    /** The duel screen's fields from the Arena's [UiState] (the arena from the seed or `--es arenaStage`). */
    fun duelOf(s: UiState): DuelUi = DuelUi(
        live = s.phase == ArenaPhase.Live,
        countdownUntilMs = (s.phase as? ArenaPhase.Countdown)?.untilMs,
        countdownLine = null,
        me = s.me, opponent = s.opponent, lastHitTaken = s.lastHitTaken, lastResult = s.lastResult,
        liveEndsAtMs = s.liveSinceMs?.let { it + balance.arena.matchMs },
        stage = ArenaStage.pick(s.seed, stageOverride),
        teammates = s.teammates, otherOpponents = s.otherOpponents,
    )

    private val _hub = MutableStateFlow<StreamHub?>(null)
    /**
     * The match's hub as a flow: it's made just after the phase moves to Connecting ([found]), so a screen that reads it
     * once on the phase change would miss it; collecting this, the ping and the opponent card fill in when it appears.
     */
    val hubState: StateFlow<StreamHub?> = _hub.asStateFlow()
    var hub: StreamHub?
        get() = _hub.value
        private set(value) { _hub.value = value }
    private val _playerName = MutableStateFlow<String?>(null)
    /** The selected hero's name as a flow: the party card follows a rename mid-match. */
    override val playerNameState: StateFlow<String?> = _playerName.asStateFlow()
    /** The selected hero's name (CharacterRoster), shown to opponents in the lobby. */
    var playerName: String?
        get() = _playerName.value
        set(value) { _playerName.value = value }
    /** The order of this client's feedbacks (the last hit on me, my last cast result): `CastFeedback.seq`. */
    private val nextFeedbackSeq = java.util.concurrent.atomic.AtomicLong(1)
    /** Task 7: the effects' raw inputs ([UiState.fxInputs]), numbered in order; my slot 0, the opponent's 1. */
    private val fx = ArenaFx()
    /** Final review I1: the knockouts no input reported (my own reflected blow) drawn once, as KNOCK_OUT inputs. */
    private val koLatch = ArenaKoLatch()

    /**
     * Every change of this client's state ([withKnockOuts]): a knockout no input reported becomes one KNOCK_OUT input. Swift
     * twin: `ArenaClient`'s `me` and `opponent` observers.
     */
    private inline fun updateState(crossinline change: (UiState) -> UiState) =
        _state.update { old -> koLatch.withKnockOuts(old, change(old), fx) }
    private var ditto: Ditto? = null
    private var subscription: DittoSyncSubscription? = null
    private var lobbyObserver: DittoStoreObserver? = null
    private var matchObserver: DittoStoreObserver? = null
    private var jobs = mutableListOf<Job>()
    /** Stops the match's streams [FINISH_LINGER_MS] after the result ([finish]); [leave] cancels it. */
    private var lingerJob: Job? = null
    private var hero: ArenaHero? = null
    private var matchId: String? = null
    private var nextCastId = 1
    private val pending = java.util.concurrent.ConcurrentHashMap<Int, CardDef>()
    private val seenCasts = ArrayDeque<Int>()
    @Volatile private var aimCard = 0
    @Volatile private var aimProgress = 0f
    @Volatile private var stopsToSend = 0
    private var resultsWritten = false
    // The kill order (all under this client's lock). `clock` stamps my casts and hears the opponent's.
    private var clock = HlcClock()
    /** How the match ended for each hero, and the result ([resolve]); made in [found], once the peer keys are known. */
    private var ends = EndTracker(true)
    /** My clock when my end last went out: it is repeated every [ArenaEndRules.RESEND_MS] until I have theirs. */
    private var endSentMs = 0L
    /** "No result" is showing (their end never came): the real result replaces it when their end arrives. */
    private var unconfirmed = false
    /** My blow that knocked them out (damage, weakness): out of my totals again if their knockout is voided. */
    private var koBlow: Pair<Int, Boolean>? = null
    // The replay check (under this client's lock, like every change to my hero).
    /** Replays the opponent's hero from their log; null before the match is live or for a class this build doesn't know. */
    private var witness: ArenaWitness? = null
    /** My clock when my hero was made: log times (`at_ms`) count from it. */
    private var heroStartMs = 0L
    /** My log entries so far. */
    private var logSeq = 0
    /** My end's log position, as sent in ArenaKo and kept in the document. */
    private var endAtMs = 0L
    private var endLogSeq = 0
    /** Their end as the document has it, held back a moment: the stream's copy comes with the whole log before it. */
    private var docEnd: DocEnd? = null
    private class DocEnd(val dead: Boolean, val stamp: Hlc?, val hp: Int, val atMs: Long, val logSeq: Int, val seenMs: Long)
    /** My peer key is the smaller one: my monotonic clock is the match clock, and an exact tie of stamps is mine. */
    @Volatile private var smallerKey = true
    /** This match's start (the countdown, ArenaStart, the hero's start); made by the first [beginCountdown] or ArenaStart. */
    private var startFlow: ArenaStartFlow? = null
    /** The opponent's build speaks another protocol: the match stops in Connecting with [ArenaRules.UPDATE_BOTH_PHONES]. */
    private var protocolRefused = false
    @Volatile var autoPlay = false
    /**
     * The `--es arenaStage <id>` test switch: the arena every match shows for this launch (`ArenaStage.pick`; an unknown id
     * is ignored and the seed picks). Read once at launch, never saved. Swift twin: `RR_ARENA_STAGE`.
     */
    @Volatile var stageOverride: String? = null
    /**
     * Test switches for this launch, never saved (Swift twins `RR_ARENA_SUDDEN`, `RR_ARENA_DELAY`), to see a knockout
     * and a double knockout on real devices. `--es arenaSudden <s>`: my hero is knocked out that many seconds into the
     * match ([ArenaHero.testKnockOut]). `--es arenaDelay <ms>`: every Arena message on rr_ctrl except ArenaHello and
     * ArenaStart ([ArenaStartFlow.testDelayHoldsBack]) reaches this phone that much later (a slow link), so two
     * knockouts a moment apart cross in flight while the start stays in step.
     */
    @Volatile var testSuddenS = 0
    @Volatile var testDelayMs = 0L
    private var suddenDone = false
    private var lastAutoCastMs = 0L
    /** The opponent's hero id and bot mode, from their ArenaHello. */
    @Volatile private var opponentHeroId = ""
    @Volatile private var opponentBot = false
    /** This phone's claim code for the last match (shown by the result screen; the code never leaves the phone). */
    @Volatile var lastClaim: com.ditto.runeraid.stats.LocalClaim? = null
        private set

    private val playerId: String get() = table.playerIdHex
    private val classId: String get() = table.state.value.classId
    private val portraitId: Int get() = table.state.value.portraitId
    private fun now() = SystemClock.elapsedRealtime()

    /**
     * The match clock both phones stamp with: the monotonic clock of the phone with the smaller peer key. The other
     * phone adds its measured offset ([StreamHub.clockOffsetMs]). Until its first Pong it has no offset and follows
     * the stamps it hears instead (the time of its last stamp), so its stamps stay near the match clock and still
     * order cause before effect. Swift twin: `ArenaClient.matchNowMs`.
     */
    private fun matchNowMs(): Long {
        val mine = StreamHub.monotonicMs()
        if (smallerKey) return mine
        val offset = _state.value.opponent?.peerKey?.let { hub?.clockOffsetMs(it) } ?: return synchronized(this) { clock.last.ms }
        return mine + offset
    }

    private val _online = MutableStateFlow(false)
    /**
     * True once [attach] had a running Ditto: matches can be created and joined. When Ditto fails to start the app never
     * attaches, this stays false, and the lobby greys out CREATE and says why. Swift twin: `ArenaClient.online`.
     */
    val online: StateFlow<Boolean> = _online.asStateFlow()

    private val _dittoFailed = MutableStateFlow(false)
    /** Ditto finished starting without running ([dittoFailed]): the lobby then always says why CREATE is greyed out. */
    val dittoFailedState: StateFlow<Boolean> = _dittoFailed.asStateFlow()

    /** Called by the app when Ditto's start ended in an error (no Ditto to attach). */
    fun dittoFailed() { if (ditto == null) _dittoFailed.value = true }

    fun attach(ditto: Ditto) {
        if (this.ditto != null) return
        this.ditto = ditto
        _online.value = true
        try {
            subscription = ditto.sync.registerSubscription(
                "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId",
                mapOf("eventId" to EVENT_ID),
            )
            lobbyObserver = ditto.store.registerObserver(
                "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId AND status = 'lobby'",
                mapOf("eventId" to EVENT_ID),
            ) { result ->
                try {
                    val cutoff = System.currentTimeMillis() - 10 * 60 * 1000
                    val me = playerId
                    val matches = result.items.mapNotNull { item ->
                        val v = JSONObject(item.jsonString())
                        val players = v.optJSONObject("players") ?: return@mapNotNull null
                        if (players.length() != 1 || players.has(me) || v.optLong("createdAt") < cutoff) return@mapNotNull null
                        val creator = players.getJSONObject(players.keys().next())
                        val rules = (v.opt("rules") as? Number)?.toInt()
                        // A creator on another stream protocol (or before the `protocol` key: before 9) is "needs update" too.
                        val protocol = (creator.opt("protocol") as? Number)?.toInt()
                        LobbyMatch(
                            v.getJSONObject("_id").getString("matchId"),
                            creator.optString("name", "?"), creator.optString("heroClass", "?"), creator.optInt("portraitId", 1),
                            rules, ArenaRules.joinable(rules, balance.version) && ArenaRules.sameProtocol(protocol, StreamHub.PROTOCOL_VERSION),
                        )
                    }.sortedBy { it.matchId }
                    updateState { it.copy(openMatches = matches) }
                } catch (t: Throwable) {
                    Log.e(StreamHub.TAG, "arena lobby observer failed", t)
                }
            }
        } catch (t: Throwable) {
            updateState { it.copy(error = "Arena lobby failed: ${t.message}") }
        }
    }

    // ---- Lobby ----

    private fun entry(peerKey: String) = mapOf(
        "name" to (playerName ?: ditto?.presence?.graph?.localPeer?.deviceName ?: "?"),
        "portraitId" to portraitId, "peerKey" to peerKey, "heroClass" to classId, "team" to 0,
        // The stream protocol (from 9): the other phone refuses a duel on another one (ArenaRules.sameProtocol).
        "protocol" to StreamHub.PROTOCOL_VERSION,
    )

    fun create() {
        val ditto = ditto ?: return
        if (_state.value.phase != ArenaPhase.Lobby) return
        val id = (1..4).map { "ACDEFHJKMNPRTUVWXY".random() }.joinToString("")
        write(
            mapOf(
                "_id" to mapOf("eventId" to EVENT_ID, "matchId" to id),
                "format" to "1v1", "status" to "lobby", "seed" to (1..1_000_000).random(),
                // The rules (balance) version: another phone joins only with the same one (ArenaRules.joinable).
                "rules" to balance.version,
                "createdAt" to System.currentTimeMillis(),
                "players" to mapOf(playerId to entry(ditto.presence.graph.localPeer.peerKey)),
            ),
        )
        enterMatch(id)
        koLatch.reset()
        updateState { it.copy(phase = ArenaPhase.Waiting(id), fxInputs = emptyList()) }
    }

    fun join(match: LobbyMatch) {
        val ditto = ditto ?: return
        if (_state.value.phase != ArenaPhase.Lobby || !match.joinable) return // "needs update": a different rules version or stream protocol
        // Upsert only my own key: `players` is a MAP, so the creator's key survives the merge.
        write(
            mapOf(
                "_id" to mapOf("eventId" to EVENT_ID, "matchId" to match.matchId),
                "players" to mapOf(playerId to entry(ditto.presence.graph.localPeer.peerKey)),
            ),
        )
        enterMatch(match.matchId)
        koLatch.reset()
        updateState { it.copy(phase = ArenaPhase.Connecting(match.matchId), fxInputs = emptyList()) }
    }

    /** The deterministic replay's ticker: [startReplay] starts it, [leave] stops it. */
    private val replayRunner = ArenaReplayRunner(scope, _state, ::now, balance, log = { Log.i(StreamHub.TAG, it) })

    /** The look-only mock's ticker: [startMock] starts it, [leave] stops it. */
    private val mockRunner = ArenaMockRunner(scope, _state, ::now) { balance.arena.matchMs }

    /** True while the look-only mock runs ([startMock] until [leave]): no Ditto, no streams, no records. */
    val mock: Boolean get() = mockRunner.running

    /**
     * The `--es arenaReplay rogue_mage_v1` Stage 0 benchmark hook. Unknown ids and repeated intents during a match do
     * nothing. The replay uses shared rules and the normal Compose screen, but has no Arena streams, records or claims.
     * The app's process-wide DittoService still starts as usual; this is a render/UI baseline, not a network baseline.
     */
    fun startReplay(id: String) {
        if (id != com.ditto.runeraid.replay.ArenaReplay.ID || _state.value.phase != ArenaPhase.Lobby) return
        replayRunner.start()
    }

    /**
     * The `--es arenaMock 2v2` test switch (for one launch, never saved): the duel screen at once with static mock state
     * ([ArenaMock.state2v2]), for looking at only. No networking: casts and aims go nowhere. The power and HP tick
     * slowly so it looks alive, until [leave] stops the ticker ([ArenaMockRunner]).
     */
    fun startMock(kind: String) {
        // Never over a real match: a second `--es arenaMock 2v2` intent mid-match does nothing (Swift: `phase == .lobby`).
        if (kind != "2v2" || _state.value.phase != ArenaPhase.Lobby) return
        mockRunner.start(ArenaMock.state2v2(now(), table.state.value.classId, balance))
    }

    /** Debug/test runs: "create" or "join" (the first open match). */
    fun autoStart(mode: String) {
        when (mode) {
            "create" -> scope.launch { while (ditto == null) delay(200); create() }
            "join" -> scope.launch {
                while (_state.value.phase == ArenaPhase.Lobby) {
                    _state.value.openMatches.firstOrNull { it.joinable }?.let { join(it); return@launch }
                    delay(500)
                }
            }
        }
    }

    @Synchronized
    fun leave() {
        // Test tickers first: a real match later in this process must never get replay or mock updates.
        replayRunner.stop()
        mockRunner.stop()
        lingerJob?.cancel(); lingerJob = null
        matchObserver?.close(); matchObserver = null
        stopStreams()
        val phase = _state.value.phase
        // Leaving while still waiting for their end: this phone's record is "no result" (theirs may still be decided).
        if (phase == ArenaPhase.Live && ends.mine != null) finish(ArenaResult.DRAW, confirmed = false)
        if (phase is ArenaPhase.Waiting) write(mapOf("_id" to mapOf("eventId" to EVENT_ID, "matchId" to phase.matchId), "status" to "cancelled"))
        hero = null; bot = null; matchId = null; resultsWritten = false; pending.clear(); seenCasts.clear()
        clock = HlcClock(); ends = EndTracker(true); endSentMs = 0L; unconfirmed = false; koBlow = null
        witness = null; heroStartMs = 0L; logSeq = 0; endAtMs = 0L; endLogSeq = 0; docEnd = null; suddenDone = false
        opponentHeroId = ""; opponentBot = false; lastClaim = null; startFlow = null; protocolRefused = false
        koLatch.reset()
        updateState { UiState(openMatches = it.openMatches) }
    }

    /** The match loop (state and aim sends), the message collector and the stream hub. The result screen keeps its last state. */
    @Synchronized
    private fun stopStreams() {
        jobs.forEach { it.cancel() }; jobs.clear()
        if (hub != null) Log.i(StreamHub.TAG, "arena: streams stopped")
        hub?.close(); hub = null
    }

    private fun write(doc: Map<String, Any?>) {
        val ditto = ditto ?: return
        scope.launch {
            try {
                ditto.store.execute("INSERT INTO arenaMatches DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE", mapOf("doc" to doc))
            } catch (t: Throwable) {
                updateState { it.copy(error = "Arena write failed: ${t.message}") }
            }
        }
    }

    private fun enterMatch(id: String) {
        val ditto = ditto ?: return
        matchId = id
        matchObserver = ditto.store.registerObserver(
            "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId AND _id.matchId = :matchId",
            mapOf("eventId" to EVENT_ID, "matchId" to id),
        ) { result ->
            try {
                val v = result.items.firstOrNull()?.let { JSONObject(it.jsonString()) } ?: return@registerObserver
                val seed = v.optInt("seed", 0)
                if (_state.value.seed != seed && matchId == id) updateState { it.copy(seed = seed) }
                val players = v.optJSONObject("players") ?: return@registerObserver
                val other = players.keys().asSequence().filter { it != playerId }.sorted().firstOrNull() ?: return@registerObserver
                val p = players.getJSONObject(other)
                val peer = p.optString("peerKey").ifEmpty { return@registerObserver }
                val heroClass = p.optString("heroClass", "warrior")
                // Until their first ArenaState: full HP of their class's PvP HP, so the card never shows "0 / 1 HP".
                val hp = arenaHp(heroClass)
                val protocol = (p.opt("protocol") as? Number)?.toInt()
                found(Opponent(other, peer, p.optString("name", "?"), heroClass, p.optInt("portraitId", 1), hp = hp, maxHp = hp), protocol)
                // Their end, when the stream didn't bring it (dropped, or closed after the linger).
                v.optJSONObject("ends")?.optJSONObject(other)?.let { e ->
                    val dead = e.optBoolean("dead")
                    val stamp = if (dead) Hlc.fromWire(e.optLong("ms"), e.optInt("counter")) else null
                    synchronized(this) {
                        if (matchId == id && docEnd == null) {
                            docEnd = DocEnd(dead, stamp, e.optInt("hp").coerceIn(0, 1000), e.optLong("at"), e.optInt("seq"), now())
                        }
                    }
                    resolve()
                }
            } catch (t: Throwable) {
                Log.e(StreamHub.TAG, "arena match observer failed", t)
            }
        }
    }

    /**
     * A class's full PvP HP (balance `arenaHp`): the opponent card shows it until their first ArenaState arrives (during
     * the countdown). An unknown class (a newer build's) counts as the first class. Swift twin: `ArenaClient.arenaHp`.
     */
    private fun arenaHp(classId: String): Int = ArenaRules.arenaHp(balance, classId)

    /** [protocol]: the `protocol` in their players entry (null: a build from before protocol 9). */
    @Synchronized
    private fun found(opponent: Opponent, protocol: Int?) {
        val ditto = ditto ?: return
        val id = matchId ?: return
        if (_state.value.opponent != null) return
        val wasWaiting = _state.value.phase is ArenaPhase.Waiting
        updateState { it.copy(opponent = opponent, phase = ArenaPhase.Connecting(id)) }
        if (wasWaiting) write(mapOf("_id" to mapOf("eventId" to EVENT_ID, "matchId" to id), "status" to "live"))
        if (!ArenaRules.sameProtocol(protocol, StreamHub.PROTOCOL_VERSION)) {
            // Another build: no streams, no duel (an old phone would never send or understand ArenaStart).
            refuseProtocol(protocol?.toString() ?: "none (before 9)")
            return
        }
        smallerKey = ArenaRules.iConnect(ditto.presence.graph.localPeer.peerKey, opponent.peerKey)
        ends = EndTracker(smallerKey)

        val hub = StreamHub(ditto, HubRole.ARENA, context.filesDir, scope)
        hub.helloProvider = { arenaHello() }
        this.hub = hub
        val lateMs = testDelayMs
        jobs += scope.launch {
            if (lateMs <= 0) { hub.messages.collect { handle(it) }; return@launch }
            // `--es arenaDelay`: one queue and one reader, so the late messages keep their order.
            val late = kotlinx.coroutines.channels.Channel<Pair<Long, HubMessage>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
            launch { for ((due, m) in late) { (due - now()).let { if (it > 0) delay(it) }; handle(m) } }
            hub.messages.collect { m ->
                if (ArenaStartFlow.testDelayHoldsBack(m.topic == StreamTopic.CTRL, m.envelope.arena_hello != null, m.envelope.arena_start != null)) {
                    late.send(now() + lateMs to m)
                } else handle(m)
            }
        }
        try { hub.bind() } catch (t: Throwable) { updateState { it.copy(error = "Bind failed: ${t.message}") } }
        if (smallerKey) {
            hub.connect(opponent.peerKey) // smaller peer key connects and says hello first
        }
    }

    private fun arenaHello() = Envelope(
        arena_hello = ArenaHello(
            player_id = playerId.chunked(2).map { it.toInt(16).toByte() }.toByteArray().toByteString(),
            hero_class = TableClient.heroClassOf(classId),
            team = 0,
            match_id = matchId ?: "",
            protocol_version = StreamHub.PROTOCOL_VERSION,
            portrait_id = portraitId,
            format = ArenaFormat.ARENA_FORMAT_1V1,
            hero_id = table.heroId,
            bot_mode = autoPlay,
        ),
    )

    // ---- Match ----

    /** The opponent's clock offset from the hub (match = mine + offset), or null before the first Pong. */
    private fun offsetMs(): Long? = _state.value.opponent?.peerKey?.let { hub?.clockOffsetMs(it) }

    /**
     * The Hello exchange: both phones count down ([ArenaStartFlow]). The clock owner (smaller peer key) sends ArenaStart
     * once, its match clock now + `countdownMs`, and starts there; the other phone shows its own countdown until
     * ArenaStart moves it ([onArenaStart]). The loop asks the flow every 50 ms at most (each new offset sample is
     * seen within that), then makes the hero at the agreed moment: the hero's start, `liveSinceMs` and so the time
     * limit all come from it. A repeated Hello (a reconnect) does nothing: the phase is no longer Connecting.
     */
    @Synchronized
    private fun beginCountdown() {
        if (_state.value.phase !is ArenaPhase.Connecting || protocolRefused) return
        val hub = hub ?: return
        val opponent = _state.value.opponent ?: return
        val flow = startFlow ?: ArenaStartFlow(smallerKey, balance.arena.countdownMs).also { startFlow = it }
        flow.beginCountdown(now())?.let { agreed ->
            hub.send(Envelope(arena_start = ArenaStart(start_match_ms = agreed)), opponent.peerKey, StreamTopic.CTRL)
            Log.i(StreamHub.TAG, "arena $matchId: sent ArenaStart, agreed $agreed")
        }
        updateState { it.copy(phase = ArenaPhase.Countdown(flow.targetLocalMs ?: (now() + balance.arena.countdownMs))) }
        jobs += scope.launch {
            var heroStart: Long? = null
            while (isActive && heroStart == null) {
                val wait = synchronized(this@ArenaClient) {
                    heroStart = flow.tick(now(), offsetMs())
                    if (heroStart == null) retargetCountdown(flow)
                    ((flow.targetLocalMs ?: now()) - now()).coerceIn(1L, START_POLL_MS)
                }
                if (heroStart == null) delay(wait)
            }
            val start = heroStart ?: return@launch
            synchronized(this@ArenaClient) {
                // A cancel (leave) between the tick above and this lock: no hero for a match that is gone. leave() runs
                // under this lock, cancels this job and drops the flow, so both checks see it. Swift has no such window
                // (main actor, no suspension between the tick and the hero).
                if (!isActive || startFlow !== flow) return@launch
                heroStartMs = start
                hero = ArenaHero(balance, classId, heroStartMs, "$matchId/" + if (smallerKey) "0" else "1")
                logSeq = 0
                // An opponent class this build doesn't know can't be replayed: its claims are taken as they come.
                witness = _state.value.opponent?.classId?.takeIf { id -> balance.classes.any { it.id == id } }?.let { ArenaWitness(balance, it, "$matchId/" + if (smallerKey) "1" else "0") }
                Log.i(StreamHub.TAG, "arena $matchId: ${flow.logLine(start, offsetMs())}")
                // Under the same lock, so a leave() can't land between the hero and Live and be turned back to Live.
                updateState { it.copy(phase = ArenaPhase.Live, liveSinceMs = start) }
            }
            var n = 0
            while (isActive) {
                delay(66) // ~15 Hz aim; state on 2 of 3 ticks (~10 Hz)
                n++
                tickLive(sendState = n % 3 != 0)
            }
        }
    }

    /** The countdown on screen ends at the flow's start (it may jump by the small difference when ArenaStart lands). */
    @Synchronized
    private fun retargetCountdown(flow: ArenaStartFlow) {
        val target = flow.targetLocalMs ?: return
        // One atomic check-and-set on the state flow: a phase written since (Live, Finished, a leave) is never turned back
        // to Countdown, whichever lock wrote it.
        updateState { s ->
            val phase = s.phase
            if (phase is ArenaPhase.Countdown && phase.untilMs != target) s.copy(phase = ArenaPhase.Countdown(target)) else s
        }
    }

    /** ArenaStart from the clock owner: the agreed start, turned into this phone's clock by [ArenaStartFlow.onStart]. */
    @Synchronized
    private fun onArenaStart(msg: ArenaStart) {
        val phase = _state.value.phase
        if (phase !is ArenaPhase.Connecting && phase !is ArenaPhase.Countdown) {
            Log.i(StreamHub.TAG, "arena $matchId: ArenaStart ignored: the hero has started")
            return
        }
        val flow = startFlow ?: ArenaStartFlow(smallerKey, balance.arena.countdownMs).also { startFlow = it }
        val agreed = ArenaStartFlow.fromWire(msg.start_match_ms)
        val ignored = flow.onStart(agreed, offsetMs(), now())
        if (ignored != null) Log.i(StreamHub.TAG, "arena $matchId: ArenaStart $agreed ignored: $ignored")
        else Log.i(StreamHub.TAG, "arena $matchId: got ArenaStart, agreed $agreed${if (flow.waitingForOffset) ", waiting for a clock offset" else ""}")
        retargetCountdown(flow)
    }

    /**
     * The opponent's build speaks another protocol ([theirs]): say so once, and stay out of the duel. From [found] there
     * are no streams yet; from their `ArenaHello` the streams and Pings stop here (Swift twin: the same). The phase stays
     * Connecting, so the error line stays under the Message card and Cancel ([leave]) still works.
     */
    @Synchronized
    private fun refuseProtocol(theirs: String) {
        if (protocolRefused) return
        protocolRefused = true
        Log.w(StreamHub.TAG, "arena $matchId: opponent on protocol $theirs, mine ${StreamHub.PROTOCOL_VERSION}: no duel")
        updateState { it.copy(error = ArenaRules.UPDATE_BOTH_PHONES) }
        stopStreams()
    }

    private fun tickLive(sendState: Boolean) {
        val hub = hub ?: return
        val hero = hero ?: return
        val opponent = _state.value.opponent ?: return
        val mine = hero.view(now())
        updateState { it.copy(me = mine) }
        if (sendState) {
            hub.send(
                Envelope(
                    arena_state = ArenaState(
                        hp = mine.hp, max_hp = mine.maxHp, power_tenths = mine.powerMilli / 100,
                        glow = if (mine.glowing) protoElement(mine.weakness) else com.ditto.runeraid.proto.Element.ELEMENT_UNSPECIFIED,
                        knocked_out = mine.knockedOut,
                        shielded = mine.shielded, effects = mine.effects,
                    ),
                ),
                opponent.peerKey, StreamTopic.LIVE,
            )
        }
        if (aimCard != 0 || stopsToSend > 0) {
            if (aimCard == 0) stopsToSend--
            hub.send(Envelope(arena_aim = ArenaAim(card_id = aimCard, progress = aimProgress)), opponent.peerKey, StreamTopic.LIVE)
        }
        if (_state.value.phase == ArenaPhase.Live) {
            val timeUp = now() - (_state.value.liveSinceMs ?: now()) >= balance.arena.matchMs
            // My hero's match ends when it is knocked out or the clock runs out; the result needs their end too.
            val since = _state.value.liveSinceMs
            if (testSuddenS > 0 && since != null && now() - since >= testSuddenS * 1000L) synchronized(this) {
                if (!suddenDone && ends.mine == null) {
                    suddenDone = true
                    hero.testKnockOut(now())
                    Log.i(StreamHub.TAG, "arena $matchId: test knockout after $testSuddenS s (arenaSudden)")
                }
            }
            if (hero.knockedOut) endMine(dead = true) else if (timeUp) endMine(dead = false)
            resolve()
            if (synchronized(this) { ends.mine == null }) autoPlayTick(mine, opponent)
        } else {
            resolve() // "no result" showing: still listening for their end
        }
    }

    /**
     * The match is over for my hero: fix how ([ArenaEnd]), keep it in the match document and tell the opponent.
     * [dead]: knocked out, stamped now on my clock (the blow has landed; a cast's own stamp was heard first, so this
     * is later than it); else standing with my HP share. Once only: from here on nothing changes my hero.
     */
    @Synchronized
    private fun endMine(dead: Boolean) {
        if (ends.mine != null) return
        val hero = hero ?: return
        val id = matchId ?: return
        val t = now()
        hero.seal(t)
        val end = if (dead) ArenaEnd(clock.tick(matchNowMs()), 0) else ArenaEnd(null, hero.view(t).hpPerMille)
        if (!ends.iEnded(end, t)) return
        endAtMs = t - heroStartMs; endLogSeq = logSeq
        // My own key in `ends` only (a MAP keyed by player id: both phones' entries merge).
        write(
            mapOf(
                "_id" to mapOf("eventId" to EVENT_ID, "matchId" to id),
                "ends" to mapOf(playerId to mapOf("dead" to dead, "ms" to (end.death?.ms ?: 0L), "counter" to (end.death?.counter ?: 0), "hp" to end.hpPerMille,
                    "at" to endAtMs, "seq" to endLogSeq)),
            ),
        )
        sendEnd()
    }

    /** My end as ArenaKo. Sent again by [resolve] while I wait for theirs, and in answer to a repeat of theirs. */
    @Synchronized
    private fun sendEnd() {
        val opponent = _state.value.opponent ?: return
        val end = ends.mine ?: return
        endSentMs = now()
        hub?.send(
            Envelope(arena_ko = ArenaKo(
                knocked_out_by = opponent.playerId.encodeToByteArray().toByteString(),
                hlc = end.death?.let { HlcStamp(ms = it.ms, counter = it.counter) },
                standing = end.death == null, hp_per_mille = end.hpPerMille, at_ms = endAtMs.toInt(), log_seq = endLogSeq,
            )),
            opponent.peerKey, StreamTopic.CTRL,
        )
    }

    /**
     * Their end as their phone reports it, by the stream ([fromStream]) or the match document. The first one counts.
     * The replay checks it ([ArenaWitness.theirEnd]) and a difference is logged as a dispute, but this phone uses the
     * report: both phones then hold the same two ends, whatever the replay says.
     */
    @Synchronized
    private fun theyEnded(dead: Boolean, stamp: Hlc?, hpPerMille: Int, atMs: Long, theirLogSeq: Int, fromStream: Boolean) {
        if (ends.theirs != null) {
            // A repeat after my result: they are still waiting, so they missed my end.
            if (fromStream && _state.value.phase is ArenaPhase.Finished) sendEnd()
            return
        }
        val t = now()
        val isDead = dead && stamp != null
        val claimed = ArenaEnd(if (isDead) stamp else null, if (isDead) 0 else hpPerMille)
        val offsetKnown = smallerKey || _state.value.opponent?.peerKey?.let { hub?.clockOffsetMs(it) } != null
        val replayed = witness?.theirEnd(isDead, stamp?.ms ?: 0L, stamp?.counter ?: 0, hpPerMille, atMs, theirLogSeq, t, matchNowMs() - t, offsetKnown)
        if (replayed != null && replayed != claimed) Log.w(StreamHub.TAG, "arena $matchId: their end by the rules is $replayed, their phone says $claimed")
        ends.theyEnded(claimed)
        resolve()
    }

    /** The replay found something their phone reported that the rules don't give (null: nothing, or no replay). */
    private val dispute: String? get() = witness?.dispute

    /**
     * Show the result once both ends are known ([ArenaEndRules.result]); never before, so the two phones can't show
     * different ones. If both heroes were knocked out, the one knocked out first loses: the winner's own knockout
     * is undone ([ArenaHero.voidKnockout]) and the loser's last blow leaves its totals ([ArenaHero.voidBlow]). With
     * no end from them for [ArenaEndRules.GIVE_UP_MS] this phone shows "no result", and the real result as soon as
     * their end does arrive. Called on every message that can change the answer and on every tick.
     */
    @Synchronized
    private fun resolve() {
        val hero = hero ?: return
        val opponent = _state.value.opponent ?: return
        val phase = _state.value.phase
        if (phase != ArenaPhase.Live && !(phase is ArenaPhase.Finished && unconfirmed)) return
        // Their end from the document, when the stream hasn't brought it (with their whole log) after a moment.
        docEnd?.let { d ->
            if (ends.theirs == null && (hub == null || now() - d.seenMs >= DOC_END_AFTER_MS)) {
                docEnd = null
                theyEnded(d.dead, d.stamp, d.hp, d.atMs, d.logSeq, fromStream = false)
                return // theyEnded resolves
            }
        }
        if (phase == ArenaPhase.Live) {
            // Their end reached me while I was still playing: my hero's match ends here too.
            if (hero.knockedOut) endMine(dead = true) else if (ends.theirs != null) endMine(dead = false)
        }
        when (val verdict = ends.verdict(now())) {
            EndVerdict.Waiting -> if (ends.mine != null && now() - endSentMs >= ArenaEndRules.RESEND_MS) sendEnd()
            EndVerdict.NoAnswer -> if (phase == ArenaPhase.Live) {
                unconfirmed = true
                Log.i(StreamHub.TAG, "arena $matchId: no end from ${opponent.name} after ${ArenaEndRules.GIVE_UP_MS} ms; mine ${ends.mine}")
                updateState { it.copy(lastResult = TableClient.CastFeedback(0, "No result: lost the connection to ${opponent.name}", false, false, seq = nextFeedbackSeq.getAndIncrement())) }
                finish(ArenaResult.DRAW, confirmed = false)
            }
            is EndVerdict.Decided -> {
                val result = verdict.result
                val theyAreDown = ends.theirs?.death != null && result == ArenaResult.WIN
                Log.i(StreamHub.TAG, "arena $matchId ends: mine ${ends.mine}, theirs ${ends.theirs} → ${result.name.lowercase()}")
                if (ends.doubleKnockout) {
                    if (result == ArenaResult.WIN) {
                        hero.voidKnockout()
                        updateState { it.copy(lastResult = TableClient.CastFeedback(0, "Double knockout: ${opponent.name} went down first", true, false, seq = nextFeedbackSeq.getAndIncrement())) }
                    } else {
                        koBlow?.let { hero.voidBlow(it.first, it.second) }
                        updateState { it.copy(lastHitTaken = TableClient.CastFeedback(0, "Double knockout: you went down first", false, false, seq = nextFeedbackSeq.getAndIncrement())) }
                    }
                }
                updateState { it.copy(opponent = it.opponent?.copy(knockedOut = theyAreDown)) }
                // The replay only watches: a dispute is for the log and the `results` document, never for the screen.
                dispute?.let { why -> Log.w(StreamHub.TAG, "arena $matchId DISPUTED: ${opponent.name}'s phone: $why") }
                unconfirmed = false
                finish(result, confirmed = true)
            }
        }
    }

    /**
     * [confirmed]: [result] comes from both ends ([resolve]); false = the "no result" this phone shows when their end
     * never came (no prize code; replaced, record and all, if their end arrives later).
     */
    @Synchronized
    private fun finish(result: ArenaResult, confirmed: Boolean) {
        val hero = hero ?: return
        val opponent = _state.value.opponent ?: return
        val id = matchId ?: return
        val first = _state.value.phase == ArenaPhase.Live
        if (!first && _state.value.phase !is ArenaPhase.Finished) return
        val mine = hero.view(now())
        updateState { it.copy(phase = ArenaPhase.Finished(result), me = mine) }
        if (first) {
            // The streams stop shortly after the result, not at "Back to the lobby" (FINISH_LINGER_MS says why the pause).
            lingerJob?.cancel()
            val finishedHub = hub
            lingerJob = scope.launch {
                delay(FINISH_LINGER_MS)
                // Under the same lock as leave/found/finish, and only for this match's hub: a newer match (leave, then
                // create or join within the pause) keeps its own.
                synchronized(this@ArenaClient) {
                    if (matchId == id && hub === finishedHub && _state.value.phase is ArenaPhase.Finished) stopStreams()
                }
            }
        }
        if (!resultsWritten || confirmed) {
            resultsWritten = true
            // My own key in `results` only (conflict-free map merge).
            write(
                mapOf(
                    "_id" to mapOf("eventId" to EVENT_ID, "matchId" to id), "status" to "done",
                    "results" to mapOf(
                        playerId to mapOf(
                            "placed" to if (result == ArenaResult.WIN) 1 else 2,
                            "kos" to if (result == ArenaResult.WIN && ends.theirs?.death != null) 1 else 0,
                            "damage" to hero.damageDealt, "weaknessHits" to hero.weaknessHits, "confirmed" to confirmed,
                            // The replay check: did their whole log reach me, and what (if anything) didn't follow the rules.
                            "verified" to (witness?.verified == true), "dispute" to dispute,
                        ),
                    ),
                ),
            )
            Log.i(StreamHub.TAG, "arena $id finished: ${result.name.lowercase()}${if (confirmed) "" else " (no result)"}, dealt ${hero.damageDealt}, weakness hits ${hero.weaknessHits}, " +
                "match clock ${if (smallerKey) "mine" else "offset ${hub?.clockOffsetMs(opponent.peerKey)} ms"}, last stamp ${clock.last}, " +
                "replay ${if (witness?.verified == true) "verified" else "not verified"}${dispute?.let { ", DISPUTE: $it" } ?: ""}, my log $logSeq entries")
            saveRecord(id, result, mine.hp, hero.damageDealt, opponent, withClaim = confirmed)
        }
    }

    /**
     * This phone's `arenaResults` record (one per match per side; the leaderboard joins the pair by match id) and its
     * claim code: a fresh code per match, kept on this phone ([ClaimBook]); only its hash goes in the record. A bot
     * (autoPlay) gets no code. Hashing and the write run off the main thread and never hold up the result screen.
     */
    private fun saveRecord(matchId: String, result: ArenaResult, hpLeft: Int, damage: Int, opponent: Opponent, withClaim: Boolean) {
        val ditto = ditto ?: return
        val now = System.currentTimeMillis()
        val event = table.settings.effective.value.event.eventName // in the Arena each phone uses its own event
        val me = ArenaSide(table.heroId.ifEmpty { playerId }, table.deviceCode, playerName ?: "?", classId, portraitId)
        val them = ArenaSide(opponentHeroId.ifEmpty { opponent.playerId }, hub?.deviceCode(opponent.peerKey) ?: "", opponent.name,
            opponent.classId, opponent.portraitId)
        val bots = autoPlay || opponentBot
        val selfBot = autoPlay // read here, on the calling thread: the write below runs in a background coroutine
        val claim = if (autoPlay || !withClaim) null else ClaimBook(PrefsStore(context.getSharedPreferences("runeraid", Context.MODE_PRIVATE)))
            .addArena(matchId, me.heroId, me.characterName, classId, portraitId, event, result.name.lowercase(), hpLeft, damage, opponent.name, now)
        lastClaim = claim
        updateState { it.copy(claim = claim) }
        scope.launch(kotlinx.coroutines.Dispatchers.Default) {
            val start = System.nanoTime()
            val hash = claim?.let { ClaimCode.digestOf(it.code) }
            if (claim != null && hash != null) ClaimHashes.put(claim.code, hash) // the result screen and MY CODES reuse it
            if (claim != null) Log.i(StreamHub.TAG, "stats: claim code hashed in ${"%.1f".format((System.nanoTime() - start) / 1_000_000.0)} ms")
            val record = ArenaRecord(matchId, now, event, me, them, result, hpLeft, damage, bots, hash, selfBot = selfBot)
            StatsSync.write(ditto, RecordDocs.ARENA_RESULTS, RecordDocs.arenaWriteDocument(record),
                "$matchId/${me.heroId} (${result.name.lowercase()}${if (bots) ", bots" else ""}${if (hash == null) ", no code" else ""})")
        }
    }

    private fun handle(message: HubMessage) {
        val hub = hub ?: return
        val opponent = _state.value.opponent ?: return
        if (message.peerKey != opponent.peerKey) return
        val e = message.envelope
        e.arena_hello?.let { hello ->
            if (hello.match_id != matchId) return
            if (!ArenaRules.sameProtocol(hello.protocol_version, StreamHub.PROTOCOL_VERSION)) { refuseProtocol(hello.protocol_version.toString()); return }
            if (hello.hero_id.isNotEmpty()) opponentHeroId = hello.hero_id
            opponentBot = hello.bot_mode
            val ditto = ditto ?: return
            // Accepting side answers on rr_ctrl so both know the pair is up.
            if (message.topic == StreamTopic.CTRL && !ArenaRules.iConnect(ditto.presence.graph.localPeer.peerKey, opponent.peerKey)) {
                hub.send(arenaHello(), opponent.peerKey, StreamTopic.CTRL)
            }
            if (message.topic == StreamTopic.CTRL) beginCountdown()
        }
        e.arena_start?.let { onArenaStart(it) }
        e.arena_state?.let { s ->
            updateState {
                it.copy(opponent = it.opponent?.copy(hp = s.hp, maxHp = maxOf(1, s.max_hp), glow = TableClient.elementOf(s.glow), knockedOut = s.knocked_out, shielded = s.shielded, effects = s.effects.take(96)))
            }
        }
        e.arena_aim?.let { a ->
            updateState { it.copy(opponent = it.opponent?.copy(incomingCard = a.card_id, incomingAtMs = if (a.card_id == 0) 0 else now())) }
        }
        e.arena_cast?.let { cast ->
            val hero = hero ?: return
            synchronized(seenCasts) {
                if (cast.cast_id in seenCasts) return // reliable isn't once-only
                seenCasts.addLast(cast.cast_id)
                if (seenCasts.size > 64) seenCasts.removeFirst()
            }
            // One step under the client's lock (the order of my log is the order my hero changed): their log entry,
            // then hear the stamp (everything I stamp from here on is later), take the hit, answer, end if knocked out.
            val hit = synchronized(this) {
                val t = now()
                witness?.theyCast(cast.log_seq, cast.at_ms.toLong() and 0xFFFFFFFFL, cast.cast_id, cast.card_id, t)
                if (_state.value.phase != ArenaPhase.Live || ends.mine != null) return // my hero's match is over: nothing lands any more
                val matchNow = matchNowMs()
                cast.hlc?.let { clock.merge(Hlc.fromWire(it.ms, it.counter).within(matchNow, ArenaEndRules.STAMP_WINDOW_MS), matchNow) }
                val hit = hero.receiveHit(cast.card_id, cast.multiplier, t)
                witness?.iAnswered(cast.cast_id, hit.damage, hit.weakness, hit.reflected, t)
                hub.send(
                    Envelope(
                        arena_hit = ArenaHit(
                            cast_id = cast.cast_id, hp_change = -hit.damage, weakness = hit.weakness, knocked_out = hit.knockedOut,
                            blocked = hit.blocked, reflected = hit.reflected, at_ms = (t - heroStartMs).toInt(), log_seq = ++logSeq,
                        ),
                    ),
                    opponent.peerKey, StreamTopic.CTRL,
                )
                if (hit.knockedOut) endMine(dead = true)
                hit
            }
            val theirCard = balance.cardByWireId(cast.card_id)
            val name = theirCard?.name ?: "a card"
            val text = if (hit.blocked) "Blocked ${opponent.name}'s $name!"
            else "${opponent.name} hit you with $name: ${NumberText.grouped(hit.damage)}" + (if (hit.weakness) " · WEAKNESS" else "") +
                (if (hit.reflected > 0) " · reflected ${hit.reflected}" else "")
            updateState {
                it.copy(lastHitTaken = TableClient.CastFeedback(cast.cast_id, text, hit.blocked, hit.weakness, seq = nextFeedbackSeq.getAndIncrement()),
                    fxInputs = fx.theirCast(it.fxInputs, theirCard, hit))
            }
            if (hit.knockedOut) resolve()
        }
        e.arena_hit?.let { msg ->
            val hero = hero ?: return
            val card = pending.remove(msg.cast_id)
            // What my hit did, as their phone reports it (the replay checks the report and only notes a difference);
            // then count it, as one log entry.
            val hit = synchronized(this) {
                val t = now()
                val real = ArenaHitOutcome(-msg.hp_change, msg.weakness, msg.knocked_out, msg.blocked, msg.reflected)
                witness?.theyTook(msg.log_seq, msg.at_ms.toLong() and 0xFFFFFFFFL, msg.cast_id, real, t)
                hero.recordHit(card?.wireId ?: 0, real.damage, real.weakness, real.reflected, t)
                // After my end my log is closed: the blow still counts in my totals, but nothing changes my hero's end.
                if (ends.mine == null) {
                    hub.send(Envelope(arena_note = ArenaNote(log_seq = ++logSeq, at_ms = (t - heroStartMs).toInt(), cast_id = msg.cast_id)), opponent.peerKey, StreamTopic.CTRL)
                }
                if (real.knockedOut && real.damage > 0) koBlow = real.damage to real.weakness
                real
            }
            val text = if (hit.blocked) "${card?.name ?: "Cast"}: blocked!"
            else "${card?.name ?: "Cast"} ${NumberText.grouped(hit.damage)}" + (if (hit.weakness) " · WEAKNESS ×3" else "") +
                (if (hit.reflected > 0) " · ${hit.reflected} reflected back" else "") + (if (hit.knockedOut) " · KO!" else "")
            updateState {
                it.copy(me = hero.view(now()), lastResult = TableClient.CastFeedback(msg.cast_id, text, !hit.blocked, hit.weakness, seq = nextFeedbackSeq.getAndIncrement()),
                    fxInputs = fx.myHit(it.fxInputs, card, hit))
            }
            if (hit.knockedOut) updateState { it.copy(opponent = it.opponent?.copy(knockedOut = true)) }
            if (hero.knockedOut) resolve() // a reflected hit may have knocked me out
        }
        e.arena_note?.let { note ->
            // Their log: a card they cast on themselves, or the moment they counted my answer to their cast.
            synchronized(this) {
                val at = note.at_ms.toLong() and 0xFFFFFFFFL
                if (note.card_id != 0) witness?.theyCast(note.log_seq, at, 0, note.card_id, now())
                else witness?.theyRecorded(note.log_seq, at, note.cast_id, now())
            }
            // Final review I1: their self card (a shield, a heal) is an effect input, as mine is (Swift: the same).
            if (note.card_id != 0) balance.cardByWireId(note.card_id)?.let { card ->
                updateState { it.copy(fxInputs = fx.theirSelfCast(it.fxInputs, card, it.opponent?.maxHp ?: 1)) }
            }
        }
        e.arena_ko?.let { msg ->
            // How the match ended for their hero, as their phone claims it: knocked out at a stamp (never later than
            // now), or standing with an HP share.
            val stamp = if (msg.standing) null else msg.hlc?.let { Hlc.fromWire(it.ms, it.counter).noLaterThan(matchNowMs(), ArenaEndRules.STAMP_WINDOW_MS) }
            theyEnded(stamp != null, stamp, msg.hp_per_mille.coerceIn(0, 1000), msg.at_ms.toLong() and 0xFFFFFFFFL, msg.log_seq, fromStream = true)
        }
    }

    // ---- Casting and aiming ----

    fun cast(card: CardDef) {
        val hub = hub ?: return
        val hero = hero ?: return
        val opponent = _state.value.opponent ?: return
        // Under the client's lock: the order of my log is the order my hero changed.
        synchronized(this) {
            if (_state.value.phase != ArenaPhase.Live || ends.mine != null) return // my hero's match is over
            val t = now()
            when (hero.prepareCast(card.wireId, t)) {
                CastStatus.OK -> if (!hero.sendsToOpponent(card.wireId)) {
                    // Shields, dodges, taunts and heals land on me: a log entry, so the other phone can replay them.
                    hub.send(Envelope(arena_note = ArenaNote(log_seq = ++logSeq, at_ms = (t - heroStartMs).toInt(), card_id = card.wireId)), opponent.peerKey, StreamTopic.CTRL)
                    val mine = hero.view(now())
                    updateState {
                        it.copy(me = mine, lastResult = TableClient.CastFeedback(0, "${card.name}!", true, false, seq = nextFeedbackSeq.getAndIncrement()),
                            fxInputs = fx.selfCast(it.fxInputs, card, mine.maxHp))
                    }
                } else {
                    val id = synchronized(pending) { nextCastId++ }
                    val stamp = clock.tick(matchNowMs())
                    witness?.iCast(id, card.wireId, 1f, t)
                    val sent = hub.send(
                        Envelope(arena_cast = ArenaCast(
                            cast_id = id, card_id = card.wireId, multiplier = 1f, hlc = HlcStamp(ms = stamp.ms, counter = stamp.counter),
                            at_ms = (t - heroStartMs).toInt(), log_seq = ++logSeq,
                        )),
                        opponent.peerKey, StreamTopic.CTRL,
                    )
                    if (sent) pending[id] = card
                    updateState { it.copy(me = hero.view(now()), fxInputs = fx.myCast(it.fxInputs, card)) }
                }
                CastStatus.NO_POWER -> updateState {
                    it.copy(lastResult = TableClient.CastFeedback(0, "${card.name}: not enough power", false, false, seq = nextFeedbackSeq.getAndIncrement()),
                        fxInputs = fx.noPower(it.fxInputs, card))
                }
                else -> {
                    val reason = hero.refusal(card.wireId, t) ?: "Card unavailable"
                    updateState { it.copy(lastResult = TableClient.CastFeedback(0, "${card.name}: $reason",
                        false, false, seq = nextFeedbackSeq.getAndIncrement())) }
                }
            }
        }
    }

    /** [DuelSource]: the card by its wire id ([cast]). */
    override fun cast(cardWireId: Int) { balance.cardByWireId(cardWireId)?.let(::cast) }

    override fun aim(cardWireId: Int, progress: Float) {
        aimCard = cardWireId
        aimProgress = progress.coerceIn(0f, 1f)
    }

    override fun endAim() {
        aimCard = 0
        stopsToSend = 3
    }

    override fun incomingWarning(): CardDef? {
        val o = _state.value.opponent ?: return null
        if (!IncomingWarning.fresh(o.incomingCard, o.incomingAtMs, now())) return null
        return balance.cardByWireId(o.incomingCard)
    }

    fun secondsLeft(): Int {
        val since = _state.value.liveSinceMs ?: return 0
        return maxOf(0, ((balance.arena.matchMs - (now() - since)) / 1000.0).let { kotlin.math.ceil(it).toInt() })
    }

    /** The auto-play bot's choice (shared [com.ditto.runeraid.rules.ArenaBot], the same as Swift's and ArenaSim's). */
    private var bot: com.ditto.runeraid.rules.ArenaBot? = null

    private fun autoPlayTick(mine: ArenaHeroView, opponent: Opponent) {
        if (!autoPlay || now() - lastAutoCastMs < 1_500) return
        val bot = bot ?: com.ditto.runeraid.rules.ArenaBot(balance).also { bot = it }
        val active = hero ?: return
        val available = mine.hand.filter(active::acceptsRegen)
        val wireId = bot.pick(available, mine.powerMilli, mine.hpPerMille, mine.shielded, opponent.glow) ?: return
        val pick = balance.cardByWireId(wireId) ?: return
        lastAutoCastMs = now()
        aim(pick.wireId, 1f)
        cast(pick)
        endAim()
    }

    companion object {
        const val EVENT_ID = TableClient.EVENT_ID

        /**
         * How long the streams stay up after this phone's result: each phone ends the match on its own clock (since
         * protocol 9 both time out at the agreed moment, to within the clock-offset error) and learns of a knockout from the other's messages, so for a moment the other
         * phone may still be live and need my last ArenaState, an ArenaHit for a card already in flight, or my ArenaKo.
         * Nothing after that needs the connection: the result screen, the record and the prize code are local, and there's
         * no rematch. Swift twin: `ArenaClient.finishLingerMs`.
         */
        const val FINISH_LINGER_MS = 5_000L

        /** Their end from the document is used only after this long without the stream's copy (which has their whole log before it). */
        const val DOC_END_AFTER_MS = 1_500L

        /** The countdown loop asks [ArenaStartFlow.tick] at least this often (a new clock offset is seen within it). */
        const val START_POLL_MS = 50L

        fun protoElement(e: Element): com.ditto.runeraid.proto.Element = when (e) {
            Element.PHYSICAL -> com.ditto.runeraid.proto.Element.ELEMENT_PHYSICAL
            Element.FIRE -> com.ditto.runeraid.proto.Element.ELEMENT_FIRE
            Element.ICE -> com.ditto.runeraid.proto.Element.ELEMENT_ICE
            Element.HOLY -> com.ditto.runeraid.proto.Element.ELEMENT_HOLY
            Element.POISON -> com.ditto.runeraid.proto.Element.ELEMENT_POISON
            Element.NATURE -> com.ditto.runeraid.proto.Element.ELEMENT_NATURE
            Element.SHADOW -> com.ditto.runeraid.proto.Element.ELEMENT_SHADOW
        }
    }
}
