package com.ditto.runeraid.net

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.ditto.runeraid.cocos.NativeDitto
import com.ditto.runeraid.proto.ArenaAim
import com.ditto.runeraid.proto.ArenaCast
import com.ditto.runeraid.proto.ArenaFormat
import com.ditto.runeraid.proto.ArenaHello
import com.ditto.runeraid.proto.ArenaHit
import com.ditto.runeraid.proto.ArenaKo
import com.ditto.runeraid.proto.ArenaNote
import com.ditto.runeraid.proto.ArenaState
import com.ditto.runeraid.proto.Envelope
import com.ditto.runeraid.proto.HlcStamp
import com.ditto.runeraid.rules.ArenaEnd
import com.ditto.runeraid.rules.ArenaEndRules
import com.ditto.runeraid.rules.ArenaHero
import com.ditto.runeraid.rules.ArenaHeroView
import com.ditto.runeraid.rules.ArenaHitOutcome
import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.rules.ArenaRules
import com.ditto.runeraid.rules.ArenaWitness
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.CastStatus
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.rules.EndTracker
import com.ditto.runeraid.rules.EndVerdict
import com.ditto.runeraid.rules.Hlc
import com.ditto.runeraid.rules.HlcClock
import com.ditto.runeraid.rules.NumberText
import com.ditto.runeraid.stats.ArenaRecord
import com.ditto.runeraid.stats.ArenaSide
import com.ditto.runeraid.stats.ClaimCode
import com.ditto.runeraid.stats.RecordDocs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject

/**
 * 1v1 Arena, no host (C++ Ditto): exact behavioral twin of `android/net`'s `ArenaClient` and
 * `apple/Packages/RRNet/Sources/RRNet/ArenaClient.swift`.
 */
class ArenaClient(
    private val context: Context,
    private val scope: CoroutineScope,
    private val table: TableClient,
) {
    typealias Phase = ArenaPhase
    typealias LobbyMatch = ArenaLobbyMatch
    typealias Opponent = ArenaOpponent
    typealias UiState = ArenaUiState
    typealias Teammate = ArenaTeammate

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    val balance: Balance = Balance.default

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
    val playerNameState: StateFlow<String?> = _playerName.asStateFlow()
    /** The selected hero's name (CharacterRoster), shown to opponents in the lobby. */
    var playerName: String?
        get() = _playerName.value
        set(value) { _playerName.value = value }

    /** The order of this client's feedbacks (the last hit on me, my last cast result): `CastFeedback.seq`. */
    private val nextFeedbackSeq = java.util.concurrent.atomic.AtomicLong(1)
    private var ditto: NativeDittoHandle? = null
    private var subscriptionId: Long? = null
    private var lobbyObserverId: Long? = null
    private var matchObserverId: Long? = null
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
    @Volatile var autoPlay = false

    /**
     * The `--es arenaStage <id>` test switch: the arena every match shows for this launch (`ArenaStage.pick`; an unknown id
     * is ignored and the seed picks). Read once at launch, never saved. Swift twin: `RR_ARENA_STAGE`.
     */
    @Volatile var stageOverride: String? = null

    /**
     * Test switches for this launch, never saved (Swift twins `RR_ARENA_SUDDEN`, `RR_ARENA_DELAY`).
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

    private fun matchNowMs(): Long {
        val mine = StreamHub.monotonicMs()
        if (smallerKey) return mine
        val offset = _state.value.opponent?.peerKey?.let { hub?.clockOffsetMs(it) } ?: return synchronized(this) { clock.last.ms }
        return mine + offset
    }

    private val _online = MutableStateFlow(false)
    val online: StateFlow<Boolean> = _online.asStateFlow()

    private val _dittoFailed = MutableStateFlow(false)
    val dittoFailedState: StateFlow<Boolean> = _dittoFailed.asStateFlow()

    /** Called by the app when Ditto's start ended in an error (no Ditto to attach). */
    fun dittoFailed() { if (ditto == null) _dittoFailed.value = true }

    fun attach(ditto: NativeDittoHandle) {
        if (this.ditto != null) return
        this.ditto = ditto
        _online.value = true
        try {
            subscriptionId = NativeDitto.registerSubscription(
                "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId",
                mapToJsonObject(mapOf("eventId" to EVENT_ID)).toString(),
            )
            lobbyObserverId = NativeDitto.registerObserver(
                "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId AND status = 'lobby'",
                mapToJsonObject(mapOf("eventId" to EVENT_ID)).toString(),
            ) { _, jsonArray ->
                try {
                    val arr = JSONArray(jsonArray)
                    val cutoff = System.currentTimeMillis() - 10 * 60 * 1000
                    val me = playerId
                    val matches = (0 until arr.length()).mapNotNull { idx ->
                        val v = arr.optJSONObject(idx) ?: return@mapNotNull null
                        val players = v.optJSONObject("players") ?: return@mapNotNull null
                        if (players.length() != 1 || players.has(me) || v.optLong("createdAt") < cutoff) return@mapNotNull null
                        val creator = players.getJSONObject(players.keys().next())
                        val rules = (v.opt("rules") as? Number)?.toInt()
                        LobbyMatch(
                            v.getJSONObject("_id").getString("matchId"),
                            creator.optString("name", "?"),
                            creator.optString("heroClass", "?"),
                            creator.optInt("portraitId", 1),
                            rules,
                            ArenaRules.joinable(rules, balance.version),
                        )
                    }.sortedBy { it.matchId }
                    _state.update { it.copy(openMatches = matches) }
                } catch (t: Throwable) {
                    Log.e(StreamHub.TAG, "arena lobby observer failed", t)
                }
            }
        } catch (t: Throwable) {
            _state.update { it.copy(error = "Arena lobby failed: ${t.message}") }
        }
    }

    // ---- Lobby ----

    private fun entry(peerKey: String) = mapOf(
        "name" to (playerName ?: ditto?.localDeviceName ?: "?"),
        "portraitId" to portraitId,
        "peerKey" to peerKey,
        "heroClass" to classId,
        "team" to 0,
    )

    fun create() {
        val ditto = ditto ?: return
        if (_state.value.phase != ArenaPhase.Lobby) return
        val id = (1..4).map { "ACDEFHJKMNPRTUVWXY".random() }.joinToString("")
        write(
            mapOf(
                "_id" to mapOf("eventId" to EVENT_ID, "matchId" to id),
                "format" to "1v1",
                "status" to "lobby",
                "seed" to (1..1_000_000).random(),
                "rules" to balance.version,
                "createdAt" to System.currentTimeMillis(),
                "players" to mapOf(playerId to entry(ditto.localPeerKey)),
            ),
        )
        enterMatch(id)
        _state.update { it.copy(phase = ArenaPhase.Waiting(id)) }
    }

    fun join(match: LobbyMatch) {
        val ditto = ditto ?: return
        if (_state.value.phase != ArenaPhase.Lobby || !match.joinable) return
        write(
            mapOf(
                "_id" to mapOf("eventId" to EVENT_ID, "matchId" to match.matchId),
                "players" to mapOf(playerId to entry(ditto.localPeerKey)),
            ),
        )
        enterMatch(match.matchId)
        _state.update { it.copy(phase = ArenaPhase.Connecting(match.matchId)) }
    }

    /** The deterministic replay's ticker: [startReplay] starts it, [leave] stops it. */
    private val replayRunner = ArenaReplayRunner(scope, _state, ::now, balance, log = { Log.i(StreamHub.TAG, it) })

    /** The look-only mock's ticker: [startMock] starts it, [leave] stops it. */
    private val mockRunner = ArenaMockRunner(scope, _state, ::now) { balance.arena.matchMs }

    /** True while the look-only mock runs ([startMock] until [leave]): no Ditto, no streams, no records. */
    val mock: Boolean get() = mockRunner.running

    fun startReplay(id: String) {
        if (id != com.ditto.runeraid.replay.ArenaReplay.ID || _state.value.phase != ArenaPhase.Lobby) return
        replayRunner.start()
    }

    fun startMock(kind: String) {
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
        replayRunner.stop()
        mockRunner.stop()
        lingerJob?.cancel(); lingerJob = null
        matchObserverId?.let { NativeDitto.cancelObserver(it) }
        matchObserverId = null
        stopStreams()
        val phase = _state.value.phase
        if (phase == ArenaPhase.Live && ends.mine != null) finish(ArenaResult.DRAW, confirmed = false)
        if (phase is ArenaPhase.Waiting) write(mapOf("_id" to mapOf("eventId" to EVENT_ID, "matchId" to phase.matchId), "status" to "cancelled"))
        hero = null; bot = null; matchId = null; resultsWritten = false; pending.clear(); seenCasts.clear()
        clock = HlcClock(); ends = EndTracker(true); endSentMs = 0L; unconfirmed = false; koBlow = null
        witness = null; heroStartMs = 0L; logSeq = 0; endAtMs = 0L; endLogSeq = 0; docEnd = null; suddenDone = false
        opponentHeroId = ""; opponentBot = false; lastClaim = null
        _state.update { UiState(openMatches = it.openMatches) }
    }

    /** The match loop (state and aim sends), the message collector and the stream hub. The result screen keeps its last state. */
    @Synchronized
    private fun stopStreams() {
        jobs.forEach { it.cancel() }; jobs.clear()
        if (hub != null) Log.i(StreamHub.TAG, "arena: streams stopped")
        hub?.close(); hub = null
    }

    private fun write(doc: Map<String, Any?>) {
        if (ditto == null) return
        val argsJson = mapToJsonObject(mapOf("doc" to doc)).toString()
        scope.launch(Dispatchers.IO) {
            try {
                NativeDitto.execute("INSERT INTO arenaMatches DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE", argsJson)
            } catch (t: Throwable) {
                _state.update { it.copy(error = "Arena write failed: ${t.message}") }
            }
        }
    }

    private fun enterMatch(id: String) {
        if (ditto == null) return
        matchId = id
        matchObserverId?.let { NativeDitto.cancelObserver(it) }
        matchObserverId = NativeDitto.registerObserver(
            "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId AND _id.matchId = :matchId",
            mapToJsonObject(mapOf("eventId" to EVENT_ID, "matchId" to id)).toString(),
        ) { _, jsonArray ->
            try {
                val arr = JSONArray(jsonArray)
                val v = arr.optJSONObject(0) ?: return@registerObserver
                val seed = v.optInt("seed", 0)
                if (_state.value.seed != seed && matchId == id) _state.update { it.copy(seed = seed) }
                val players = v.optJSONObject("players") ?: return@registerObserver
                val other = players.keys().asSequence().filter { it != playerId }.sorted().firstOrNull() ?: return@registerObserver
                val p = players.getJSONObject(other)
                val peer = p.optString("peerKey").ifEmpty { return@registerObserver }
                val heroClass = p.optString("heroClass", "warrior")
                val hp = arenaHp(heroClass)
                found(Opponent(other, peer, p.optString("name", "?"), heroClass, p.optInt("portraitId", 1), hp = hp, maxHp = hp))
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

    private fun arenaHp(classId: String): Int = ArenaRules.arenaHp(balance, classId)

    @Synchronized
    private fun found(opponent: Opponent) {
        val ditto = ditto ?: return
        val id = matchId ?: return
        if (_state.value.opponent != null) return
        val wasWaiting = _state.value.phase is ArenaPhase.Waiting
        _state.update { it.copy(opponent = opponent, phase = ArenaPhase.Connecting(id)) }
        if (wasWaiting) write(mapOf("_id" to mapOf("eventId" to EVENT_ID, "matchId" to id), "status" to "live"))
        smallerKey = ArenaRules.iConnect(ditto.localPeerKey, opponent.peerKey)
        ends = EndTracker(smallerKey)

        val hub = StreamHub(ditto, HubRole.ARENA, context.filesDir, scope)
        hub.helloProvider = { arenaHello() }
        this.hub = hub
        val lateMs = testDelayMs
        jobs += scope.launch {
            if (lateMs <= 0) { hub.messages.collect { handle(it) }; return@launch }
            val late = Channel<Pair<Long, HubMessage>>(Channel.UNLIMITED)
            launch { for ((due, m) in late) { (due - now()).let { if (it > 0) delay(it) }; handle(m) } }
            hub.messages.collect { m ->
                if (m.topic == StreamTopic.CTRL && m.envelope.arena_hello == null) late.send(now() + lateMs to m) else handle(m)
            }
        }
        try { hub.bind() } catch (t: Throwable) { _state.update { it.copy(error = "Bind failed: ${t.message}") } }
        if (smallerKey) {
            hub.connect(opponent.peerKey)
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

    @Synchronized
    private fun beginCountdown() {
        if (_state.value.phase !is ArenaPhase.Connecting) return
        val countdown = balance.arena.countdownMs
        _state.update { it.copy(phase = ArenaPhase.Countdown(now() + countdown)) }
        jobs += scope.launch {
            delay(countdown)
            synchronized(this@ArenaClient) {
                heroStartMs = now()
                hero = ArenaHero(balance, classId, heroStartMs)
                logSeq = 0
                witness = _state.value.opponent?.classId?.takeIf { id -> balance.classes.any { it.id == id } }?.let { ArenaWitness(balance, it) }
            }
            _state.update { it.copy(phase = ArenaPhase.Live, liveSinceMs = now()) }
            var n = 0
            while (isActive) {
                delay(66)
                n++
                tickLive(sendState = n % 3 != 0)
            }
        }
    }

    private fun tickLive(sendState: Boolean) {
        val hub = hub ?: return
        val hero = hero ?: return
        val opponent = _state.value.opponent ?: return
        val mine = hero.view(now())
        _state.update { it.copy(me = mine) }
        if (sendState) {
            hub.send(
                Envelope(
                    arena_state = ArenaState(
                        hp = mine.hp,
                        max_hp = mine.maxHp,
                        power_tenths = mine.powerMilli / 100,
                        glow = if (mine.glowing) protoElement(mine.weakness) else com.ditto.runeraid.proto.Element.ELEMENT_UNSPECIFIED,
                        knocked_out = mine.knockedOut,
                        shielded = mine.shielded, effects = mine.effects,
                    ),
                ),
                opponent.peerKey,
                StreamTopic.LIVE,
            )
        }
        if (aimCard != 0 || stopsToSend > 0) {
            if (aimCard == 0) stopsToSend--
            hub.send(Envelope(arena_aim = ArenaAim(card_id = aimCard, progress = aimProgress)), opponent.peerKey, StreamTopic.LIVE)
        }
        if (_state.value.phase == ArenaPhase.Live) {
            val timeUp = now() - (_state.value.liveSinceMs ?: now()) >= balance.arena.matchMs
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
            resolve()
        }
    }

    @Synchronized
    private fun endMine(dead: Boolean) {
        if (ends.mine != null) return
        val hero = hero ?: return
        val id = matchId ?: return
        val t = now()
        val end = if (dead) ArenaEnd(clock.tick(matchNowMs()), 0) else ArenaEnd(null, hero.view(t).hpPerMille)
        if (!ends.iEnded(end, t)) return
        endAtMs = t - heroStartMs; endLogSeq = logSeq
        write(
            mapOf(
                "_id" to mapOf("eventId" to EVENT_ID, "matchId" to id),
                "ends" to mapOf(
                    playerId to mapOf(
                        "dead" to dead,
                        "ms" to (end.death?.ms ?: 0L),
                        "counter" to (end.death?.counter ?: 0),
                        "hp" to end.hpPerMille,
                        "at" to endAtMs,
                        "seq" to endLogSeq,
                    ),
                ),
            ),
        )
        sendEnd()
    }

    @Synchronized
    private fun sendEnd() {
        val opponent = _state.value.opponent ?: return
        val end = ends.mine ?: return
        endSentMs = now()
        hub?.send(
            Envelope(
                arena_ko = ArenaKo(
                    knocked_out_by = opponent.playerId.encodeToByteArray().toByteString(),
                    hlc = end.death?.let { HlcStamp(ms = it.ms, counter = it.counter) },
                    standing = end.death == null,
                    hp_per_mille = end.hpPerMille,
                    at_ms = endAtMs.toInt(),
                    log_seq = endLogSeq,
                ),
            ),
            opponent.peerKey,
            StreamTopic.CTRL,
        )
    }

    @Synchronized
    private fun theyEnded(dead: Boolean, stamp: Hlc?, hpPerMille: Int, atMs: Long, theirLogSeq: Int, fromStream: Boolean) {
        if (ends.theirs != null) {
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

    private val dispute: String? get() = witness?.dispute

    @Synchronized
    private fun resolve() {
        val hero = hero ?: return
        val opponent = _state.value.opponent ?: return
        val phase = _state.value.phase
        if (phase != ArenaPhase.Live && !(phase is ArenaPhase.Finished && unconfirmed)) return
        docEnd?.let { d ->
            if (ends.theirs == null && (hub == null || now() - d.seenMs >= DOC_END_AFTER_MS)) {
                docEnd = null
                theyEnded(d.dead, d.stamp, d.hp, d.atMs, d.logSeq, fromStream = false)
                return
            }
        }
        if (phase == ArenaPhase.Live) {
            if (hero.knockedOut) endMine(dead = true) else if (ends.theirs != null) endMine(dead = false)
        }
        when (val verdict = ends.verdict(now())) {
            EndVerdict.Waiting -> if (ends.mine != null && now() - endSentMs >= ArenaEndRules.RESEND_MS) sendEnd()
            EndVerdict.NoAnswer -> if (phase == ArenaPhase.Live) {
                unconfirmed = true
                Log.i(StreamHub.TAG, "arena $matchId: no end from ${opponent.name} after ${ArenaEndRules.GIVE_UP_MS} ms; mine ${ends.mine}")
                _state.update { it.copy(lastResult = TableClient.CastFeedback(0, "No result: lost the connection to ${opponent.name}", false, false, seq = nextFeedbackSeq.getAndIncrement())) }
                finish(ArenaResult.DRAW, confirmed = false)
            }
            is EndVerdict.Decided -> {
                val result = verdict.result
                val theyAreDown = ends.theirs?.death != null && result == ArenaResult.WIN
                Log.i(StreamHub.TAG, "arena $matchId ends: mine ${ends.mine}, theirs ${ends.theirs} → ${result.name.lowercase()}")
                if (ends.doubleKnockout) {
                    if (result == ArenaResult.WIN) {
                        hero.voidKnockout()
                        _state.update { it.copy(lastResult = TableClient.CastFeedback(0, "Double knockout: ${opponent.name} went down first", true, false, seq = nextFeedbackSeq.getAndIncrement())) }
                    } else {
                        koBlow?.let { hero.voidBlow(it.first, it.second) }
                        _state.update { it.copy(lastHitTaken = TableClient.CastFeedback(0, "Double knockout: you went down first", false, false, seq = nextFeedbackSeq.getAndIncrement())) }
                    }
                }
                _state.update { it.copy(opponent = it.opponent?.copy(knockedOut = theyAreDown)) }
                dispute?.let { why -> Log.w(StreamHub.TAG, "arena $matchId DISPUTED: ${opponent.name}'s phone: $why") }
                unconfirmed = false
                finish(result, confirmed = true)
            }
        }
    }

    @Synchronized
    private fun finish(result: ArenaResult, confirmed: Boolean) {
        val hero = hero ?: return
        val opponent = _state.value.opponent ?: return
        val id = matchId ?: return
        val first = _state.value.phase == ArenaPhase.Live
        if (!first && _state.value.phase !is ArenaPhase.Finished) return
        val mine = hero.view(now())
        _state.update { it.copy(phase = ArenaPhase.Finished(result), me = mine) }
        if (first) {
            lingerJob?.cancel()
            val finishedHub = hub
            lingerJob = scope.launch {
                delay(FINISH_LINGER_MS)
                synchronized(this@ArenaClient) {
                    if (matchId == id && hub === finishedHub && _state.value.phase is ArenaPhase.Finished) stopStreams()
                }
            }
        }
        if (!resultsWritten || confirmed) {
            resultsWritten = true
            write(
                mapOf(
                    "_id" to mapOf("eventId" to EVENT_ID, "matchId" to id),
                    "status" to "done",
                    "results" to mapOf(
                        playerId to mapOf(
                            "placed" to if (result == ArenaResult.WIN) 1 else 2,
                            "kos" to if (result == ArenaResult.WIN && ends.theirs?.death != null) 1 else 0,
                            "damage" to hero.damageDealt,
                            "weaknessHits" to hero.weaknessHits,
                            "confirmed" to confirmed,
                            "verified" to (witness?.verified == true),
                            "dispute" to dispute,
                        ),
                    ),
                ),
            )
            Log.i(
                StreamHub.TAG,
                "arena $id finished: ${result.name.lowercase()}${if (confirmed) "" else " (no result)"}, dealt ${hero.damageDealt}, weakness hits ${hero.weaknessHits}, " +
                    "match clock ${if (smallerKey) "mine" else "offset ${hub?.clockOffsetMs(opponent.peerKey)} ms"}, last stamp ${clock.last}, " +
                    "replay ${if (witness?.verified == true) "verified" else "not verified"}${dispute?.let { ", DISPUTE: $it" } ?: ""}, my log $logSeq entries",
            )
            saveRecord(id, result, mine.hp, hero.damageDealt, opponent, withClaim = confirmed)
        }
    }

    private fun saveRecord(matchId: String, result: ArenaResult, hpLeft: Int, damage: Int, opponent: Opponent, withClaim: Boolean) {
        val ditto = ditto ?: return
        val now = System.currentTimeMillis()
        val event = table.settings.effective.value.event.eventName
        val me = ArenaSide(table.heroId.ifEmpty { playerId }, table.deviceCode, playerName ?: "?", classId, portraitId)
        val them = ArenaSide(
            opponentHeroId.ifEmpty { opponent.playerId },
            hub?.deviceCode(opponent.peerKey) ?: "",
            opponent.name,
            opponent.classId,
            opponent.portraitId,
        )
        val bots = autoPlay || opponentBot
        val claim = if (autoPlay || !withClaim) null else ClaimBook(PrefsStore(context.getSharedPreferences("runeraid", Context.MODE_PRIVATE)))
            .addArena(matchId, me.heroId, me.characterName, classId, portraitId, event, result.name.lowercase(), hpLeft, damage, opponent.name, now)
        lastClaim = claim
        _state.update { it.copy(claim = claim) }
        scope.launch(Dispatchers.Default) {
            val start = System.nanoTime()
            val hash = claim?.let { ClaimCode.digestOf(it.code) }
            if (claim != null && hash != null) ClaimHashes.put(claim.code, hash)
            if (claim != null) Log.i(StreamHub.TAG, "stats: claim code hashed in ${"%.1f".format((System.nanoTime() - start) / 1_000_000.0)} ms")
            val record = ArenaRecord(matchId, now, event, me, them, result, hpLeft, damage, bots, hash)
            StatsSync.write(
                ditto,
                RecordDocs.ARENA_RESULTS,
                RecordDocs.arenaWriteDocument(record),
                "$matchId/${me.heroId} (${result.name.lowercase()}${if (bots) ", bots" else ""}${if (hash == null) ", no code" else ""})",
            )
        }
    }

    private fun handle(message: HubMessage) {
        val hub = hub ?: return
        val opponent = _state.value.opponent ?: return
        if (message.peerKey != opponent.peerKey) return
        val e = message.envelope
        e.arena_hello?.let { hello ->
            if (hello.match_id != matchId || hello.protocol_version != StreamHub.PROTOCOL_VERSION) return
            if (hello.hero_id.isNotEmpty()) opponentHeroId = hello.hero_id
            opponentBot = hello.bot_mode
            val ditto = ditto ?: return
            if (message.topic == StreamTopic.CTRL && !ArenaRules.iConnect(ditto.localPeerKey, opponent.peerKey)) {
                hub.send(arenaHello(), opponent.peerKey, StreamTopic.CTRL)
            }
            if (message.topic == StreamTopic.CTRL) beginCountdown()
        }
        e.arena_state?.let { s ->
            _state.update {
                it.copy(
                    opponent = it.opponent?.copy(
                        hp = s.hp,
                        maxHp = maxOf(1, s.max_hp),
                        glow = TableClient.elementOf(s.glow),
                        knockedOut = s.knocked_out,
                        shielded = s.shielded,
                    ),
                )
            }
        }
        e.arena_aim?.let { a ->
            _state.update { it.copy(opponent = it.opponent?.copy(incomingCard = a.card_id, incomingAtMs = if (a.card_id == 0) 0 else now())) }
        }
        e.arena_cast?.let { cast ->
            val hero = hero ?: return
            synchronized(seenCasts) {
                if (cast.cast_id in seenCasts) return
                seenCasts.addLast(cast.cast_id)
                if (seenCasts.size > 64) seenCasts.removeFirst()
            }
            val hit = synchronized(this) {
                val t = now()
                witness?.theyCast(cast.log_seq, cast.at_ms.toLong() and 0xFFFFFFFFL, cast.cast_id, cast.card_id, t)
                if (_state.value.phase != ArenaPhase.Live || ends.mine != null) return
                val matchNow = matchNowMs()
                cast.hlc?.let { clock.merge(Hlc.fromWire(it.ms, it.counter).within(matchNow, ArenaEndRules.STAMP_WINDOW_MS), matchNow) }
                val hit = hero.receiveHit(cast.card_id, cast.multiplier, t)
                witness?.iAnswered(cast.cast_id, hit.damage, hit.weakness, hit.reflected, t)
                hub.send(
                    Envelope(
                        arena_hit = ArenaHit(
                            cast_id = cast.cast_id,
                            hp_change = -hit.damage,
                            weakness = hit.weakness,
                            knocked_out = hit.knockedOut,
                            blocked = hit.blocked,
                            reflected = hit.reflected,
                            at_ms = (t - heroStartMs).toInt(),
                            log_seq = ++logSeq,
                        ),
                    ),
                    opponent.peerKey,
                    StreamTopic.CTRL,
                )
                if (hit.knockedOut) endMine(dead = true)
                hit
            }
            val name = balance.cardByWireId(cast.card_id)?.name ?: "a card"
            val text = if (hit.blocked) "Blocked ${opponent.name}'s $name!"
            else "${opponent.name} hit you with $name: ${NumberText.grouped(hit.damage)}" + (if (hit.weakness) " · WEAKNESS" else "") +
                (if (hit.reflected > 0) " · reflected ${hit.reflected}" else "")
            _state.update { it.copy(lastHitTaken = TableClient.CastFeedback(cast.cast_id, text, hit.blocked, hit.weakness, seq = nextFeedbackSeq.getAndIncrement())) }
            if (hit.knockedOut) resolve()
        }
        e.arena_hit?.let { msg ->
            val hero = hero ?: return
            val card = pending.remove(msg.cast_id)
            val hit = synchronized(this) {
                val t = now()
                val real = ArenaHitOutcome(-msg.hp_change, msg.weakness, msg.knocked_out, msg.blocked, msg.reflected)
                witness?.theyTook(msg.log_seq, msg.at_ms.toLong() and 0xFFFFFFFFL, msg.cast_id, real, t)
                hero.recordHit(card?.wireId ?: 0, real.damage, real.weakness, real.reflected, t)
                if (ends.mine == null) {
                    hub.send(Envelope(arena_note = ArenaNote(log_seq = ++logSeq, at_ms = (t - heroStartMs).toInt(), cast_id = msg.cast_id)), opponent.peerKey, StreamTopic.CTRL)
                }
                if (real.knockedOut && real.damage > 0) koBlow = real.damage to real.weakness
                real
            }
            val text = if (hit.blocked) "${card?.name ?: "Cast"}: blocked!"
            else "${card?.name ?: "Cast"} ${NumberText.grouped(hit.damage)}" + (if (hit.weakness) " · WEAKNESS ×3" else "") +
                (if (hit.reflected > 0) " · ${hit.reflected} reflected back" else "") + (if (hit.knockedOut) " · KO!" else "")
            _state.update { it.copy(me = hero.view(now()), lastResult = TableClient.CastFeedback(msg.cast_id, text, !hit.blocked, hit.weakness, seq = nextFeedbackSeq.getAndIncrement())) }
            if (hit.knockedOut) _state.update { it.copy(opponent = it.opponent?.copy(knockedOut = true)) }
            if (hero.knockedOut) resolve()
        }
        e.arena_note?.let { note ->
            synchronized(this) {
                val at = note.at_ms.toLong() and 0xFFFFFFFFL
                if (note.card_id != 0) witness?.theyCast(note.log_seq, at, 0, note.card_id, now())
                else witness?.theyRecorded(note.log_seq, at, note.cast_id, now())
            }
        }
        e.arena_ko?.let { msg ->
            val stamp = if (msg.standing) null else msg.hlc?.let { Hlc.fromWire(it.ms, it.counter).noLaterThan(matchNowMs(), ArenaEndRules.STAMP_WINDOW_MS) }
            theyEnded(stamp != null, stamp, msg.hp_per_mille.coerceIn(0, 1000), msg.at_ms.toLong() and 0xFFFFFFFFL, msg.log_seq, fromStream = true)
        }
    }

    // ---- Casting and aiming ----

    fun cast(card: CardDef) {
        val hub = hub ?: return
        val hero = hero ?: return
        val opponent = _state.value.opponent ?: return
        synchronized(this) {
            if (_state.value.phase != ArenaPhase.Live || ends.mine != null) return
            val t = now()
            when (hero.prepareCast(card.wireId, t)) {
                CastStatus.OK -> if (!hero.sendsToOpponent(card.wireId)) {
                    hub.send(Envelope(arena_note = ArenaNote(log_seq = ++logSeq, at_ms = (t - heroStartMs).toInt(), card_id = card.wireId)), opponent.peerKey, StreamTopic.CTRL)
                    _state.update { it.copy(me = hero.view(now()), lastResult = TableClient.CastFeedback(0, "${card.name}!", true, false, seq = nextFeedbackSeq.getAndIncrement())) }
                } else {
                    val id = synchronized(pending) { nextCastId++ }
                    val stamp = clock.tick(matchNowMs())
                    witness?.iCast(id, card.wireId, 1f, t)
                    val sent = hub.send(
                        Envelope(
                            arena_cast = ArenaCast(
                                cast_id = id,
                                card_id = card.wireId,
                                multiplier = 1f,
                                hlc = HlcStamp(ms = stamp.ms, counter = stamp.counter),
                                at_ms = (t - heroStartMs).toInt(),
                                log_seq = ++logSeq,
                            ),
                        ),
                        opponent.peerKey,
                        StreamTopic.CTRL,
                    )
                    if (sent) pending[id] = card
                    _state.update { it.copy(me = hero.view(now())) }
                }
                CastStatus.NO_POWER -> _state.update { it.copy(lastResult = TableClient.CastFeedback(0, "${card.name}: not enough power", false, false, seq = nextFeedbackSeq.getAndIncrement())) }
                else -> {}
            }
        }
    }

    fun aim(card: Int, progress: Float) {
        aimCard = card
        aimProgress = progress.coerceIn(0f, 1f)
    }

    fun endAim() {
        aimCard = 0
        stopsToSend = 3
    }

    fun incomingWarning(): CardDef? {
        val o = _state.value.opponent ?: return null
        if (o.incomingCard == 0 || now() - o.incomingAtMs > 500) return null
        return balance.cardByWireId(o.incomingCard)
    }

    fun secondsLeft(): Int {
        val since = _state.value.liveSinceMs ?: return 0
        return maxOf(0, ((balance.arena.matchMs - (now() - since)) / 1000.0).let { kotlin.math.ceil(it).toInt() })
    }

    private var bot: com.ditto.runeraid.rules.ArenaBot? = null

    private fun autoPlayTick(mine: ArenaHeroView, opponent: Opponent) {
        if (!autoPlay || now() - lastAutoCastMs < 1_500) return
        val bot = bot ?: com.ditto.runeraid.rules.ArenaBot(balance).also { bot = it }
        val wireId = bot.pick(mine.hand, mine.powerMilli, mine.hpPerMille, mine.shielded, opponent.glow) ?: return
        val pick = balance.cardByWireId(wireId) ?: return
        lastAutoCastMs = now()
        aim(pick.wireId, 1f)
        cast(pick)
        endAim()
    }

    companion object {
        const val EVENT_ID = TableClient.EVENT_ID
        const val FINISH_LINGER_MS = 5_000L
        const val DOC_END_AFTER_MS = 1_500L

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
