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
import com.ditto.runeraid.proto.ArenaState
import com.ditto.runeraid.proto.Envelope
import com.ditto.runeraid.proto.HeroClass
import com.ditto.runeraid.rules.ArenaHero
import com.ditto.runeraid.rules.ArenaHeroView
import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.rules.ArenaRules
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.CastStatus
import com.ditto.runeraid.rules.Element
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
import kotlinx.coroutines.flow.asStateFlow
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
 * - ArenaState ~10 Hz both ways; ArenaCast → target applies (shared ArenaHero) → ArenaHit back.
 */
class ArenaClient(
    private val context: Context,
    private val scope: CoroutineScope,
    private val table: TableClient,
) {
    sealed interface Phase {
        data object Lobby : Phase
        data class Waiting(val matchId: String) : Phase
        data class Connecting(val matchId: String) : Phase
        data class Countdown(val untilMs: Long) : Phase
        data object Live : Phase
        data class Finished(val result: ArenaResult) : Phase
    }

    /**
     * An open match. [rules]: the document's `rules` (the creator's balance version; null when missing, an older build).
     * [joinable] is [ArenaRules.joinable] against this phone's balance: the lobby greys the others out as "needs update"
     * and [join] refuses them.
     */
    data class LobbyMatch(val matchId: String, val creatorName: String, val creatorClass: String, val creatorPortrait: Int,
                          val rules: Int? = null, val joinable: Boolean = true)

    data class Opponent(
        val playerId: String,
        val peerKey: String,
        val name: String,
        val classId: String,
        val portraitId: Int,
        val hp: Int = 0,
        val maxHp: Int = 1,
        val glow: Element? = null,
        val knockedOut: Boolean = false,
        val shielded: Boolean = false,
        val incomingCard: Int = 0,
        val incomingAtMs: Long = 0,
    )

    data class UiState(
        val phase: Phase = Phase.Lobby,
        val openMatches: List<LobbyMatch> = emptyList(),
        val opponent: Opponent? = null,
        val me: ArenaHeroView? = null,
        val lastResult: TableClient.CastFeedback? = null,
        val lastHitTaken: TableClient.CastFeedback? = null,
        val liveSinceMs: Long? = null,
        val error: String? = null,
        /** This phone's prize code for the match just played (null for a bot); the result screen shows it once the record holds it. */
        val claim: com.ditto.runeraid.stats.LocalClaim? = null,
        /**
         * The match document's `seed` (1…1,000,000, written by [create]); both phones read the same one, so
         * `ArenaStage.forSeed` gives them the same arena. 0 until the document is read, when it has no seed (an older
         * client), and after [leave]. Swift twin: `ArenaClient.seed`.
         */
        val seed: Int = 0,
        /**
         * More opponents after [opponent], and your teammates (you are [me], always last in the party). Real matches are
         * 1v1 and leave both empty; only the `--es arenaMock 2v2` look-only mock fills them ([ArenaMock]).
         */
        val otherOpponents: List<Opponent> = emptyList(),
        val teammates: List<Teammate> = emptyList(),
    )

    /** A teammate in the party area (2v2; today only [ArenaMock]). */
    data class Teammate(val name: String, val classId: String, val portraitId: Int, val hp: Int, val maxHp: Int, val powerMilli: Int)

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
    @Volatile var autoPlay = false
    /**
     * The `--es arenaStage <id>` test switch: the arena every match shows for this launch (`ArenaStage.pick`; an unknown id
     * is ignored and the seed picks). Read once at launch, never saved. Swift twin: `RR_ARENA_STAGE`.
     */
    @Volatile var stageOverride: String? = null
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
                        LobbyMatch(
                            v.getJSONObject("_id").getString("matchId"),
                            creator.optString("name", "?"), creator.optString("heroClass", "?"), creator.optInt("portraitId", 1),
                            rules, ArenaRules.joinable(rules, balance.version),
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
        "name" to (playerName ?: ditto?.presence?.graph?.localPeer?.deviceName ?: "?"),
        "portraitId" to portraitId, "peerKey" to peerKey, "heroClass" to classId, "team" to 0,
    )

    fun create() {
        val ditto = ditto ?: return
        if (_state.value.phase != Phase.Lobby) return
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
        _state.update { it.copy(phase = Phase.Waiting(id)) }
    }

    fun join(match: LobbyMatch) {
        val ditto = ditto ?: return
        if (_state.value.phase != Phase.Lobby || !match.joinable) return // "needs update": a different rules version
        // Upsert only my own key: `players` is a MAP, so the creator's key survives the merge.
        write(
            mapOf(
                "_id" to mapOf("eventId" to EVENT_ID, "matchId" to match.matchId),
                "players" to mapOf(playerId to entry(ditto.presence.graph.localPeer.peerKey)),
            ),
        )
        enterMatch(match.matchId)
        _state.update { it.copy(phase = Phase.Connecting(match.matchId)) }
    }

    /** The look-only mock's ticker: [startMock] starts it, [leave] stops it. */
    private val mockRunner = ArenaMockRunner(scope, _state, ::now) { balance.arena.matchMs }

    /** True while the look-only mock runs ([startMock] until [leave]): no Ditto, no streams, no records. */
    val mock: Boolean get() = mockRunner.running

    /**
     * The `--es arenaMock 2v2` test switch (for one launch, never saved): the duel screen at once with static mock state
     * ([ArenaMock.state2v2]), for looking at only. No networking: casts and aims go nowhere. The power and HP tick
     * slowly so it looks alive, until [leave] stops the ticker ([ArenaMockRunner]).
     */
    fun startMock(kind: String) {
        // Never over a real match: a second `--es arenaMock 2v2` intent mid-match does nothing (Swift: `phase == .lobby`).
        if (kind != "2v2" || _state.value.phase != Phase.Lobby) return
        mockRunner.start(ArenaMock.state2v2(now(), table.state.value.classId, balance))
    }

    /** Debug/test runs: "create" or "join" (the first open match). */
    fun autoStart(mode: String) {
        when (mode) {
            "create" -> scope.launch { while (ditto == null) delay(200); create() }
            "join" -> scope.launch {
                while (_state.value.phase == Phase.Lobby) {
                    _state.value.openMatches.firstOrNull { it.joinable }?.let { join(it); return@launch }
                    delay(500)
                }
            }
        }
    }

    @Synchronized
    fun leave() {
        // The mock's ticker first: a real match later in this process must never get mock ticks.
        mockRunner.stop()
        lingerJob?.cancel(); lingerJob = null
        matchObserver?.close(); matchObserver = null
        stopStreams()
        val phase = _state.value.phase
        if (phase is Phase.Waiting) write(mapOf("_id" to mapOf("eventId" to EVENT_ID, "matchId" to phase.matchId), "status" to "cancelled"))
        hero = null; bot = null; matchId = null; resultsWritten = false; pending.clear(); seenCasts.clear()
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
        val ditto = ditto ?: return
        scope.launch {
            try {
                ditto.store.execute("INSERT INTO arenaMatches DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE", mapOf("doc" to doc))
            } catch (t: Throwable) {
                _state.update { it.copy(error = "Arena write failed: ${t.message}") }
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
                if (_state.value.seed != seed && matchId == id) _state.update { it.copy(seed = seed) }
                val players = v.optJSONObject("players") ?: return@registerObserver
                val other = players.keys().asSequence().filter { it != playerId }.sorted().firstOrNull() ?: return@registerObserver
                val p = players.getJSONObject(other)
                val peer = p.optString("peerKey").ifEmpty { return@registerObserver }
                val heroClass = p.optString("heroClass", "warrior")
                // Until their first ArenaState: full HP of their class's PvP HP, so the card never shows "0 / 1 HP".
                val hp = arenaHp(heroClass)
                found(Opponent(other, peer, p.optString("name", "?"), heroClass, p.optInt("portraitId", 1), hp = hp, maxHp = hp))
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

    @Synchronized
    private fun found(opponent: Opponent) {
        val ditto = ditto ?: return
        val id = matchId ?: return
        if (_state.value.opponent != null) return
        val wasWaiting = _state.value.phase is Phase.Waiting
        _state.update { it.copy(opponent = opponent, phase = Phase.Connecting(id)) }
        if (wasWaiting) write(mapOf("_id" to mapOf("eventId" to EVENT_ID, "matchId" to id), "status" to "live"))

        val hub = StreamHub(ditto, HubRole.ARENA, context.filesDir, scope)
        hub.helloProvider = { arenaHello() }
        this.hub = hub
        jobs += scope.launch { hub.messages.collect { handle(it) } }
        try { hub.bind() } catch (t: Throwable) { _state.update { it.copy(error = "Bind failed: ${t.message}") } }
        if (ArenaRules.iConnect(ditto.presence.graph.localPeer.peerKey, opponent.peerKey)) {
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

    @Synchronized
    private fun beginCountdown() {
        if (_state.value.phase !is Phase.Connecting) return
        val countdown = balance.arena.countdownMs
        _state.update { it.copy(phase = Phase.Countdown(now() + countdown)) }
        jobs += scope.launch {
            delay(countdown)
            hero = ArenaHero(balance, classId, now())
            _state.update { it.copy(phase = Phase.Live, liveSinceMs = now()) }
            var n = 0
            while (isActive) {
                delay(66) // ~15 Hz aim; state on 2 of 3 ticks (~10 Hz)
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
                        hp = mine.hp, max_hp = mine.maxHp, power_tenths = mine.powerMilli / 100,
                        glow = if (mine.glowing) protoElement(mine.weakness) else com.ditto.runeraid.proto.Element.ELEMENT_UNSPECIFIED,
                        knocked_out = mine.knockedOut,
                        shielded = mine.shielded,
                    ),
                ),
                opponent.peerKey, StreamTopic.LIVE,
            )
        }
        if (aimCard != 0 || stopsToSend > 0) {
            if (aimCard == 0) stopsToSend--
            hub.send(Envelope(arena_aim = ArenaAim(card_id = aimCard, progress = aimProgress)), opponent.peerKey, StreamTopic.LIVE)
        }
        if (_state.value.phase == Phase.Live) {
            val timeUp = now() - (_state.value.liveSinceMs ?: now()) >= balance.arena.matchMs
            if (mine.knockedOut || opponent.knockedOut || timeUp) finish()
            autoPlayTick(mine, opponent)
        }
    }

    @Synchronized
    private fun finish() {
        val hero = hero ?: return
        val opponent = _state.value.opponent ?: return
        val id = matchId ?: return
        if (_state.value.phase != Phase.Live) return
        val mine = hero.view(now())
        val result = ArenaRules.result(mine.hpPerMille, mine.knockedOut, opponent.hp * 1000 / maxOf(1, opponent.maxHp), opponent.knockedOut)
        _state.update { it.copy(phase = Phase.Finished(result), me = mine) }
        // The streams stop shortly after the result, not at "Back to the lobby" (FINISH_LINGER_MS says why the pause).
        lingerJob?.cancel()
        val finishedHub = hub
        lingerJob = scope.launch {
            delay(FINISH_LINGER_MS)
            // Under the same lock as leave/found/finish, and only for this match's hub: a newer match (leave, then
            // create or join within the pause) keeps its own.
            synchronized(this@ArenaClient) {
                if (matchId == id && hub === finishedHub && _state.value.phase is Phase.Finished) stopStreams()
            }
        }
        if (!resultsWritten) {
            resultsWritten = true
            // My own key in `results` only (conflict-free map merge).
            write(
                mapOf(
                    "_id" to mapOf("eventId" to EVENT_ID, "matchId" to id), "status" to "done",
                    "results" to mapOf(
                        playerId to mapOf(
                            "placed" to if (result == ArenaResult.WIN) 1 else 2, "kos" to if (opponent.knockedOut) 1 else 0,
                            "damage" to hero.damageDealt, "weaknessHits" to hero.weaknessHits,
                        ),
                    ),
                ),
            )
            Log.i(StreamHub.TAG, "arena $id finished: ${result.name.lowercase()}, dealt ${hero.damageDealt}, weakness hits ${hero.weaknessHits}")
            saveRecord(id, result, mine.hp, hero.damageDealt, opponent)
        }
    }

    /**
     * This phone's `arenaResults` record (one per match per side; the leaderboard joins the pair by match id) and its
     * claim code: a fresh code per match, kept on this phone ([ClaimBook]); only its hash goes in the record. A bot
     * (autoPlay) gets no code. Hashing and the write run off the main thread and never hold up the result screen.
     */
    private fun saveRecord(matchId: String, result: ArenaResult, hpLeft: Int, damage: Int, opponent: Opponent) {
        val ditto = ditto ?: return
        val now = System.currentTimeMillis()
        val event = table.settings.effective.value.event.eventName // in the Arena each phone uses its own event
        val me = ArenaSide(table.heroId.ifEmpty { playerId }, table.deviceCode, playerName ?: "?", classId, portraitId)
        val them = ArenaSide(opponentHeroId.ifEmpty { opponent.playerId }, hub?.deviceCode(opponent.peerKey) ?: "", opponent.name,
            opponent.classId, opponent.portraitId)
        val bots = autoPlay || opponentBot
        val claim = if (autoPlay) null else ClaimBook(PrefsStore(context.getSharedPreferences("runeraid", Context.MODE_PRIVATE)))
            .addArena(matchId, me.heroId, me.characterName, classId, portraitId, event, result.name.lowercase(), hpLeft, damage, opponent.name, now)
        lastClaim = claim
        _state.update { it.copy(claim = claim) }
        scope.launch(kotlinx.coroutines.Dispatchers.Default) {
            val start = System.nanoTime()
            val hash = claim?.let { ClaimCode.digestOf(it.code) }
            if (claim != null && hash != null) ClaimHashes.put(claim.code, hash) // the result screen and MY CODES reuse it
            if (claim != null) Log.i(StreamHub.TAG, "stats: claim code hashed in ${"%.1f".format((System.nanoTime() - start) / 1_000_000.0)} ms")
            val record = ArenaRecord(matchId, now, event, me, them, result, hpLeft, damage, bots, hash)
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
            if (hello.match_id != matchId || hello.protocol_version != StreamHub.PROTOCOL_VERSION) return
            if (hello.hero_id.isNotEmpty()) opponentHeroId = hello.hero_id
            opponentBot = hello.bot_mode
            val ditto = ditto ?: return
            // Accepting side answers on rr_ctrl so both know the pair is up.
            if (message.topic == StreamTopic.CTRL && !ArenaRules.iConnect(ditto.presence.graph.localPeer.peerKey, opponent.peerKey)) {
                hub.send(arenaHello(), opponent.peerKey, StreamTopic.CTRL)
            }
            if (message.topic == StreamTopic.CTRL) beginCountdown()
        }
        e.arena_state?.let { s ->
            _state.update {
                it.copy(opponent = it.opponent?.copy(hp = s.hp, maxHp = maxOf(1, s.max_hp), glow = TableClient.elementOf(s.glow), knockedOut = s.knocked_out, shielded = s.shielded))
            }
        }
        e.arena_aim?.let { a ->
            _state.update { it.copy(opponent = it.opponent?.copy(incomingCard = a.card_id, incomingAtMs = if (a.card_id == 0) 0 else now())) }
        }
        e.arena_cast?.let { cast ->
            val hero = hero ?: return
            if (_state.value.phase != Phase.Live) return
            synchronized(seenCasts) {
                if (cast.cast_id in seenCasts) return // reliable isn't once-only
                seenCasts.addLast(cast.cast_id)
                if (seenCasts.size > 64) seenCasts.removeFirst()
            }
            val hit = hero.receiveHit(cast.card_id, cast.multiplier, now())
            hub.send(
                Envelope(
                    arena_hit = ArenaHit(
                        cast_id = cast.cast_id, hp_change = -hit.damage, weakness = hit.weakness, knocked_out = hit.knockedOut,
                        blocked = hit.blocked, reflected = hit.reflected,
                    ),
                ),
                opponent.peerKey, StreamTopic.CTRL,
            )
            val name = balance.cardByWireId(cast.card_id)?.name ?: "a card"
            val text = if (hit.blocked) "Blocked ${opponent.name}'s $name!"
            else "${opponent.name} hit you with $name: ${NumberText.grouped(hit.damage)}" + (if (hit.weakness) " · WEAKNESS" else "") +
                (if (hit.reflected > 0) " · reflected ${hit.reflected}" else "")
            _state.update { it.copy(lastHitTaken = TableClient.CastFeedback(cast.cast_id, text, hit.blocked, hit.weakness, seq = nextFeedbackSeq.getAndIncrement())) }
            if (hit.knockedOut) {
                hub.send(Envelope(arena_ko = ArenaKo(knocked_out_by = opponent.playerId.encodeToByteArray().toByteString())), opponent.peerKey, StreamTopic.CTRL)
                finish()
            }
        }
        e.arena_hit?.let { hit ->
            val hero = hero ?: return
            val card = pending.remove(hit.cast_id)
            val damage = -hit.hp_change
            hero.recordHit(card?.wireId ?: 0, damage, hit.weakness, hit.reflected, now())
            val text = if (hit.blocked) "${card?.name ?: "Cast"}: blocked!"
            else "${card?.name ?: "Cast"} ${NumberText.grouped(damage)}" + (if (hit.weakness) " · WEAKNESS ×3" else "") +
                (if (hit.reflected > 0) " · ${hit.reflected} reflected back" else "") + (if (hit.knocked_out) " · KO!" else "")
            _state.update { it.copy(me = hero.view(now()), lastResult = TableClient.CastFeedback(hit.cast_id, text, !hit.blocked, hit.weakness, seq = nextFeedbackSeq.getAndIncrement())) }
            if (hit.knocked_out) {
                _state.update { it.copy(opponent = it.opponent?.copy(knockedOut = true)) }
                finish()
            }
        }
        e.arena_ko?.let {
            // Sent by the phone that was knocked out.
            _state.update { it.copy(opponent = it.opponent?.copy(knockedOut = true)) }
            finish()
        }
    }

    // ---- Casting and aiming ----

    fun cast(card: CardDef) {
        val hub = hub ?: return
        val hero = hero ?: return
        val opponent = _state.value.opponent ?: return
        if (_state.value.phase != Phase.Live) return
        when (hero.prepareCast(card.wireId, now())) {
            CastStatus.OK -> if (!hero.sendsToOpponent(card.wireId)) {
                // Shields, dodges, taunts and heals land on me; nothing to send.
                _state.update { it.copy(me = hero.view(now()), lastResult = TableClient.CastFeedback(0, "${card.name}!", true, false, seq = nextFeedbackSeq.getAndIncrement())) }
            } else {
                val id = synchronized(pending) { nextCastId++ }
                if (hub.send(Envelope(arena_cast = ArenaCast(cast_id = id, card_id = card.wireId, multiplier = 1f)), opponent.peerKey, StreamTopic.CTRL)) pending[id] = card
                _state.update { it.copy(me = hero.view(now())) }
            }
            CastStatus.NO_POWER -> _state.update { it.copy(lastResult = TableClient.CastFeedback(0, "${card.name}: not enough power", false, false, seq = nextFeedbackSeq.getAndIncrement())) }
            else -> {}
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

    /** The auto-play bot's choice (shared [com.ditto.runeraid.rules.ArenaBot], the same as Swift's and ArenaSim's). */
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

        /**
         * How long the streams stay up after this phone's result: each phone ends the match on its own clock (a time-out
         * can come a few hundred ms apart) and learns of a knockout from the other's messages, so for a moment the other
         * phone may still be live and need my last ArenaState, an ArenaHit for a card already in flight, or my ArenaKo.
         * Nothing after that needs the connection: the result screen, the record and the prize code are local, and there's
         * no rematch. Swift twin: `ArenaClient.finishLingerMs`.
         */
        const val FINISH_LINGER_MS = 5_000L

        fun protoElement(e: Element): com.ditto.runeraid.proto.Element = when (e) {
            Element.PHYSICAL -> com.ditto.runeraid.proto.Element.ELEMENT_PHYSICAL
            Element.FIRE -> com.ditto.runeraid.proto.Element.ELEMENT_FIRE
            Element.ICE -> com.ditto.runeraid.proto.Element.ELEMENT_ICE
            Element.HOLY -> com.ditto.runeraid.proto.Element.ELEMENT_HOLY
            Element.POISON -> com.ditto.runeraid.proto.Element.ELEMENT_POISON
        }
    }
}
