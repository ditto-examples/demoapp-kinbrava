package com.ditto.runeraid.net

import android.content.Context
import android.util.Log
import com.ditto.kotlin.Ditto
import com.ditto.kotlin.DittoStoreObserver
import com.ditto.kotlin.DittoSyncSubscription
import android.os.SystemClock
import com.ditto.runeraid.bot.BotGesture
import com.ditto.runeraid.bot.BotPlayer
import com.ditto.runeraid.bot.BotSkill
import com.ditto.runeraid.proto.Aim
import com.ditto.runeraid.proto.Cast
import com.ditto.runeraid.proto.CastOutcome
import com.ditto.runeraid.proto.CastResult
import com.ditto.runeraid.proto.CatchPrompt
import com.ditto.runeraid.proto.CatchQuality
import com.ditto.runeraid.proto.CatchResult
import com.ditto.runeraid.proto.Combo
import com.ditto.runeraid.proto.Healed
import com.ditto.runeraid.proto.Hurt
import com.ditto.runeraid.proto.ItemAwarded
import com.ditto.runeraid.proto.ItemClaim
import com.ditto.runeraid.proto.ContinueRoom
import com.ditto.runeraid.proto.RoomResults
import com.ditto.runeraid.proto.RoomKind
import com.ditto.runeraid.proto.JoinRefusal
import com.ditto.runeraid.proto.Phase as ProtoPhase
import com.ditto.runeraid.proto.RaidOutcome
import com.ditto.runeraid.rules.Difficulty
import com.ditto.runeraid.rules.HeroLife
import com.ditto.runeraid.proto.State
import com.ditto.runeraid.proto.Target
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.CardTarget
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.rules.NumberText
import com.ditto.runeraid.proto.Envelope
import com.ditto.runeraid.proto.Hello
import com.ditto.runeraid.proto.HeroClass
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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Player side of a Raid table: find the host by join code in `tables`, connect, send Hello and Aim.
 * The Kotlin twin of apple/Packages/RRNet/Sources/RRNet/TableClient.swift.
 */
class TableClient(
    private val context: Context,
    private val scope: CoroutineScope,
    private val dittoService: DittoService,
) {

    sealed interface Phase {
        data object Idle : Phase
        data class LookingUp(val code: String) : Phase
        data class Connecting(val host: String) : Phase
        data class Connected(val slot: Int) : Phase
    }

    data class UiState(
        val code: String = "",
        val phase: Phase = Phase.Idle,
        val hostPeerKey: String? = null,
        val error: String? = null,
        /** True while the transports were set by the host (not by this phone's own picker). */
        val transportsSetByHost: Boolean = false,
        val classId: String = "warrior",
        val portraitId: Int = 1,
        val raid: RaidView? = null,
        val lastResult: CastFeedback? = null,
        val roomIndex: Int? = null,
        val roomKind: String = "normal",
        /**
         * The room's wing (balance id, PhaseChange.wing): the monster panel shows that room's background, the same art the
         * host draws. Keeps the last known wing ([RoomBackdrop]); "" before the first. A late joiner gets it from the phase
         * the host sends on join.
         */
        val roomWing: String = "",
        val pendingCatch: PendingCatch? = null,
        val lastHurt: HurtFeedback? = null,
        /** Recent pops (the last 2 s); each party card and monster shows its own. */
        val pops: List<Pop> = emptyList(),
        /** The raid's difficulty (from the host's PhaseChange). */
        val difficulty: Difficulty? = null,
        /** The host fixed the difficulty (System Configuration): votes don't count (PhaseChange.difficulty_set_by_host). */
        val difficultySetByHost: Boolean = false,
        /** A hidden run chosen for the next run or this one ("ditto_office"; PhaseChange.special_run), "" for a normal run. */
        val specialRun: String = "",
        /** The table's event name and label, from the host's `tables` document (empty when the host has no event). */
        val hostEvent: TableEvent = TableEvent(),
        /** Rooms in the run, the boss room included (PhaseChange.room_count; 0 = unknown). */
        val roomCount: Int = 0,
        /** The last telegraph the host warned this phone about (Targeted). */
        val lastTargeted: TargetedAlert? = null,
        /** An Interrupt was sent and the host hasn't settled it yet: the button stays off ([InterruptGate]). */
        val interruptPending: Boolean = false,
        /** Set when the raid is over (lost, or ended by the host) until the host goes back to the lobby. */
        val results: RaidResults? = null,
        /** Bot mode: this phone plays by itself (the shared BotPlayer); null = off. */
        val bot: BotSettings? = null,
        /** The bot's recent moves as finger gestures, for the touch dot and the card lift. */
        val botGestures: List<BotGesture> = emptyList(),
        /** The room results the host sent (RoomResults), until the next room starts; after the boss, into VICTORY. */
        val roomResults: RoomResultsBoard? = null,
        /** Between rooms (results up, not the boss room's): cards, belt potions and Interrupt are off; a Treasure room's loot is claimable then. */
        val betweenRooms: Boolean = false,
        /** The CONTINUE button is live ([ContinueGate]). */
        val canContinue: Boolean = false,
        /** This phone continued: "Waiting for others…". */
        val continueWaiting: Boolean = false,
        /** The power the next room started with (balance `raid.betweenRoomPower`, up to the max) and when, for "+6". */
        val powerRefill: Pair<Int, Long>? = null,
        /**
         * This phone's prize code for the run that just ended (its row kept on this phone), until the lobby; null for a
         * run played as a bot or one this phone didn't see start. The results screen shows it once a record holds it.
         */
        val runClaim: com.ditto.runeraid.stats.LocalClaim? = null,
    ) {
        val botActive: Boolean get() = bot != null
        /** "Table 4 · DevCon" for the lobby (null when the host shares neither). */
        val tableEventText: String? get() = TableEventLabel.text(hostEvent.tableLabel, hostEvent.eventName)
        /** Seated in a raid in progress (a room has started; the results aren't up). */
        val inRaid: Boolean get() = mySlot != null && results == null && (roomIndex != null || raid?.monsters?.isNotEmpty() == true)
        val mySlot: Int? get() = (phase as? Phase.Connected)?.slot
        /** Your hero: the raid view's own (computed once per view) unless the seat changed since that State. */
        val me: HeroView? get() = raid?.let { r -> if (r.mySlot == mySlot) r.me else r.heroes.firstOrNull { it.slot == mySlot } }
        /** The other heroes: the raid view's list (one instance per view, reused while unchanged) unless the seat changed. */
        val teammates: List<HeroView> get() = raid?.let { r -> if (r.mySlot == mySlot) r.teammates else r.heroes.filter { it.slot != mySlot } }.orEmpty()
    }

    /**
     * A number or word shown on one party card or monster for a moment, so you can see a cast land:
     * a heal (+21), a hit (-18), a support card's name, a failed cast, or just a flash. Twin of RRNet's `Pop`.
     */
    data class Pop(
        val id: Int, val target: PopTarget, val text: String, val kind: PopKind, val atMs: Long,
        /** Damage on a hero: the monster that dealt it (its outline color), null otherwise. */
        val source: Int? = null,
    )

    /**
     * How a raid ended. [victory]: the boss fell. [defeat]: no connected hero was left up. Neither: the
     * host ended it. [roomCount]: rooms in the run, the boss room included (0 = unknown).
     */
    data class RaidResults(val defeat: Boolean, val roomsCleared: Int, val score: Int, val victory: Boolean = false, val roomCount: Int = 0) {
        /** VICTORY, DEFEAT or RAID OVER. */
        val title: String get() = if (victory) "VICTORY" else if (defeat) "DEFEAT" else "RAID OVER"
    }

    /**
     * A telegraph on this phone, from the host's Targeted (it buzzes; the countdown comes from the State). [damage]: the hit
     * uncountered. [ability]: the telegraph it belongs to, bound from the next State (0 = not seen yet).
     */
    data class TargetedAlert(val id: Int, val monsterIndex: Int, val damage: Int, val ability: Int = 0)
    sealed interface PopTarget {
        data class Hero(val slot: Int) : PopTarget
        data class Monster(val index: Int) : PopTarget
    }
    enum class PopKind { HEAL, DAMAGE, INFO, FLASH }

    data class MonsterView(
        val index: Int,
        val wireId: Int,
        val hpPercent: Int,
        /** Glowing weakness, null while dark. */
        val glow: Element?,
        val frozen: Boolean,
        val poisoned: Boolean,
        val marked: Boolean,
        /** The telegraphed ability it's winding up (wire id; 0 = none). */
        val ability: Int = 0,
        /** Ms until it lands when the State arrived (the rules' countdown: freeze pauses included). */
        val abilityMs: Int = 0,
        /** The whole wind-up (the sweep's full length). */
        val abilityWindupMs: Int = 0,
        /** The hero a charge is aimed at (slot); null = every hero (a slam). */
        val abilityTarget: Int? = null,
        /** The run's boss. */
        val boss: Boolean = false,
    ) {
        val alive: Boolean get() = hpPercent > 0
        /** Winding up an ability right now. */
        val telegraphing: Boolean get() = ability != 0 && alive
    }

    data class HeroView(
        val slot: Int,
        val classId: String,
        val portraitId: Int,
        val hp: Int,
        val maxHp: Int,
        val downMs: Int,
        val shielded: Boolean,
        val guarded: Boolean,
        val taunting: Boolean,
        /** Hero name (from the player's presence metadata, via the host); empty if not known yet. */
        val name: String = "",
        val life: HeroLife = HeroLife.UP,
        /** The full revive window (for the red sweep); [downMs] is what's left. */
        val reviveWindowMs: Int = 0,
        /** The phone is gone: protection bubble (no hits, clock paused). */
        val away: Boolean = false,
        /** While away: ms left in the bubble (0 = the card reads AWAY). */
        val shieldMs: Int = 0,
        /** The monster that hit this hero last (null = none yet), for the damage number's color. */
        val hitBy: Int? = null,
        /** This player's difficulty vote in the lobby (null = none yet). */
        val vote: Difficulty? = null,
        /** A host bot (no phone): shown with a BOT tag. */
        val bot: Boolean = false,
    ) {
        /** Can't act: unconscious or dead. */
        val down: Boolean get() = life != HeroLife.UP
        val hpFraction: Float get() = if (maxHp == 0) 0f else hp.toFloat() / maxHp
    }

    /** A potion in the State's loot. [claimed] / [takenBySlot]: who took it (null while on the floor, or the taker's seat is gone). */
    data class LootView(val lootId: Int, val itemId: Int, val name: String, val claimed: Boolean = false, val takenBySlot: Int? = null)

    /** What the phone shows of the room, from the host's State (10 Hz, rr_live). */
    data class RaidView(
        val monsters: List<MonsterView>,
        val heroes: List<HeroView>,
        /** The potions nobody took yet (what a claim, or a bot, can still take). */
        val loot: List<LootView>,
        val score: Int,
        val powerTenths: Int,
        val hand: List<Int>,
        val receivedAtMs: Long,
        /** Your belt potions (loot wire ids). */
        val belt: List<Int> = emptyList(),
        /** The room clock when the State arrived (ms before the monsters enrage). */
        val roomMsLeft: Int = 0,
        /** The room clock ran out: the monsters hit harder and faster until the room is cleared. */
        val enraged: Boolean = false,
        /** Your Interrupt for the run is unused. */
        val interruptReady: Boolean = false,
        /** Every potion on a Treasure room's results, taken ones included (the TREASURE row labels each with its taker). */
        val treasure: List<LootView> = emptyList(),
        /** The seat [me] and [teammates] were worked out for (the phone's slot when the State arrived). */
        val mySlot: Int? = null,
        /**
         * Every hero but yours. Derived from [heroes] and [mySlot]: leave it to the default (or to [RaidStateMerger], which
         * reuses the previous list while it is unchanged); a `copy` that changes [heroes] or [mySlot] must not pass it.
         */
        val teammates: List<HeroView> = heroes.filter { it.slot != mySlot },
    ) {
        /** Your hero (one of [heroes], so it is reused whenever that hero is). */
        val me: HeroView? = heroes.firstOrNull { it.slot == mySlot }

        /** The monster winding up an ability (the room has at most one telegraph at a time). */
        val telegraph: MonsterView? get() = monsters.firstOrNull { it.telegraphing }

        /** Ms until [m]'s ability lands at [nowMs]: the State's countdown, run on locally (not while it's frozen). */
        fun abilityMsLeft(m: MonsterView, nowMs: Long): Int {
            val elapsed = if (m.frozen) 0L else (nowMs - receivedAtMs).coerceAtLeast(0)
            return (m.abilityMs - elapsed).coerceAtLeast(0).toInt()
        }

        /** The room clock at [nowMs] (stopped once the room is cleared or the monsters enrage). */
        fun roomMsLeftAt(nowMs: Long): Int =
            if (cleared || enraged) roomMsLeft else (roomMsLeft - (nowMs - receivedAtMs).coerceAtLeast(0)).coerceAtLeast(0).toInt()

        /** The first living monster (what a card with no target hits). */
        val monster: MonsterView? get() = monsters.firstOrNull { it.alive } ?: monsters.firstOrNull()
        val frozen: Boolean get() = monster?.frozen ?: false
        val cleared: Boolean get() = monsters.isNotEmpty() && monsters.none { it.alive }
    }

    /** A heal to catch on this phone: tap or swipe up inside the window. */
    data class PendingCatch(val catchId: Int, val fromSlot: Int, val windowMs: Int, val receivedAtMs: Long)

    /** [seq]: the client's feedback order, shared with [CastFeedback] (see [FeedbackLine]). */
    data class HurtFeedback(val id: Int, val text: String, val protected: Boolean, val knockedDown: Boolean, val seq: Long = 0)

    data class CastFeedback(val id: Int, val text: String, val good: Boolean, val combo: Boolean, val seq: Long = 0)

    /** Bot mode settings (remembered until turned off). [joinCode] null = the nearest table. */
    data class BotSettings(val skill: BotSkill, val classId: String, val joinCode: String?)

    private val prefs = context.getSharedPreferences("runeraid", Context.MODE_PRIVATE)
    private val store = PrefsStore(prefs)
    private val botMode = BotModeStore(store)
    /**
     * This phone's System Configuration (event, effects); `--es event Name` and `--es effects …` win for this launch
     * ([launchEvent], [launchEffects]).
     */
    val settings = PhoneSettingsStore(store)

    /** Debug launch extra `--es event Name`: event mode for this launch only (not saved). */
    fun launchEvent(name: String) {
        settings.launchOverride { it.copy(event = it.event.copy(enabled = true, name = name)) }
    }

    /** Debug launch extra `--es effects auto|full|reduced`: the effects choice for this launch only (not saved). */
    fun launchEffects(choice: EffectsChoice) { settings.launchOverride { it.copy(effects = choice) } }

    /** Event mode and name from the System Configuration screen (saved). */
    fun setEvent(event: EventSettings) {
        if (event != settings.effective.value.event) settings.update { it.copy(event = event) }
    }

    /** The effects choice from the System Configuration screen (saved, applied at once). */
    fun setEffects(choice: EffectsChoice) = settings.setEffects(choice)

    /** The event this phone is playing in: the host's at a table that has one, else this phone's own. */
    val eventName: String?
        get() = _state.value.let { s -> s.hostEvent.eventName?.takeIf { s.hostPeerKey != null } } ?: settings.effective.value.event.eventName
    private val _state = MutableStateFlow(
        UiState(
            code = prefs.getString("lastJoinCode", "") ?: "",
            classId = prefs.getString("classId", "warrior") ?: "warrior",
            portraitId = prefs.getInt("portraitId", 1),
        ),
    )
    val balance: Balance = Balance.default
    /** Starts at a random value so a restarted app never reuses a recent cast id (the host dedupes by id). */
    private var nextCastId = Random.nextInt(1, 0x3FFF_FFFF)
    /** A cast in flight: a card, or a belt potion ([item], with [card] null). */
    private data class PendingCast(val card: CardDef?, val item: Int?, val monster: Int?, val heroSlot: Int?, val interrupt: Boolean = false)
    private val pendingCasts = java.util.concurrent.ConcurrentHashMap<Int, PendingCast>()
    private var nextPopId = 1
    /** The State → UiState step (structural sharing, HP pops); only the message collector calls it. */
    private val merger = RaidStateMerger(balance) { nextPopId++ }
    @Volatile private var aimCard = 1
    val state: StateFlow<UiState> = _state.asStateFlow()

    @Volatile var hub: StreamHub? = null
        private set

    private var ditto: Ditto? = null
    private var subscription: DittoSyncSubscription? = null
    private var observer: DittoStoreObserver? = null
    private var aimJob: Job? = null
    @Volatile private var playerId: ByteArray = loadPlayerId()

    private fun loadPlayerId(): ByteArray = prefs.getString(PlayerReset.PLAYER_ID_KEY, null)?.let { hex ->
        ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    } ?: Random.nextBytes(16).also { id ->
        prefs.edit().putString(PlayerReset.PLAYER_ID_KEY, id.joinToString("") { "%02x".format(it) }).apply()
    }

    /**
     * CLEAR PLAYERS FROM DEVICE (after [CharacterRoster.removeAll] wrote a fresh id): use the new player id from
     * now on (Hello, Arena) and forget the join code, so the next person can't walk back into the old seat.
     * Call it after [leave].
     */
    fun resetPlayer() {
        playerId = loadPlayerId()
        setCode("")
    }

    /** This install's device code (presence metadata `code`; the stats records' device code). */
    val deviceCode: String get() = dittoService.deviceCode

    /** This install's player id as hex (Hello / ArenaHello player_id, the arenaMatches map key). */
    val playerIdHex: String get() = playerId.joinToString("") { "%02x".format(it) }

    // Aim state, sent at 15 Hz while dragging.
    @Volatile private var aimPoint: Pair<Float, Float>? = null
    @Volatile private var stopsToSend = 0
    /** Debug: moves the dot in a circle, for latency runs without a finger on the screen. */
    @Volatile var autoAim = false

    fun attach(ditto: Ditto) {
        if (this.ditto != null) return
        this.ditto = ditto
        val hub = StreamHub(ditto, HubRole.PLAYER, context.filesDir, scope)
        hub.helloProvider = { hello() }
        this.hub = hub
        scope.launch {
            hub.messages.collect { message ->
                val e = message.envelope
                // Bot mode: the bot reads the same host messages the screen does (after the screen).
                val fromHost = message.peerKey == _state.value.hostPeerKey
                val welcome = e.welcome
                if (welcome != null) {
                    _state.update { it.copy(phase = Phase.Connected(welcome.slot)) }
                    // A new session: the host's replayed results say whether it has our CONTINUE.
                    synchronized(continueGate) { continueGate.onWelcome() }
                    syncContinue()
                }
                e.room_results?.let { onRoomResults(it) }
                // No seat (no Welcome yet, or a fan-out test host, RR_FANOUT): the State is another seat's, not ours.
                e.state?.let { if (_state.value.phase is Phase.Connected) onState(it) }
                e.cast_result?.let { onCastResult(it) }
                e.hurt?.let { onHurt(it) }
                e.catch_prompt?.let { onCatchPrompt(it) }
                e.healed?.let { onHealed(it) }
                e.item_awarded?.let { onItemAwarded(it) }
                e.targeted?.let { t ->
                    // A telegraph on you (a slam: everyone): buzz now; the warning and its countdown follow the State.
                    _state.update { it.copy(lastTargeted = TargetedAlert(nextFeedbackId++, t.monster_index, t.damage)) }
                    buzzWarning()
                }
                e.phase?.let { p ->
                    val kind = when (p.room_kind) {
                        RoomKind.ROOM_KIND_ELITE -> "elite"
                        RoomKind.ROOM_KIND_TREASURE -> "treasure"
                        RoomKind.ROOM_KIND_BOSS -> "boss"
                        else -> "normal"
                    }
                    val difficulty = difficultyOf(p.difficulty)
                    if (p.room_count > 0) _state.update { it.copy(roomCount = p.room_count) }
                    _state.update {
                        it.copy(difficultySetByHost = p.difficulty_set_by_host, specialRun = p.special_run,
                            roomWing = RoomBackdrop.wing(it.roomWing, RoomBackdrop.wingId(p.wing)))
                    }
                    when (p.phase) {
                        // Back in the lobby for a new raid: the battle screen goes, the lobby shows.
                        ProtoPhase.PHASE_LOBBY -> {
                            runNoted = false
                            myRunStats = null
                            if (helloStale) { helloStale = false; resendHello() }
                            synchronized(interruptGate) { interruptGate.reset() }
                            synchronized(continueGate) { continueGate.reset() }
                            merger.reset()
                            _state.update {
                                it.copy(raid = null, roomIndex = null, results = null, lastResult = null, lastHurt = null,
                                    lastTargeted = null, interruptPending = false, pops = emptyList(), difficulty = difficulty,
                                    roomResults = null, powerRefill = null, runClaim = null)
                            }
                            syncContinue()
                        }
                        // VICTORY: the boss fell. ENDED: the host stopped the raid. Anything else is a defeat.
                        ProtoPhase.PHASE_RESULTS -> { noteRunFinished(p); _state.update {
                            val victory = p.outcome == RaidOutcome.RAID_OUTCOME_VICTORY
                            // A defeat or End raid: nothing to continue any more.
                            if (!victory) synchronized(continueGate) { continueGate.reset() }
                            it.copy(results = RaidResults(p.outcome != RaidOutcome.RAID_OUTCOME_ENDED && !victory, p.rooms_cleared, p.score,
                                victory = victory, roomCount = it.roomCount),
                                pendingCatch = null, difficulty = difficulty,
                                // VICTORY keeps the boss room's results (the run's totals); a defeat or End raid has none.
                                roomResults = if (victory) it.roomResults else null)
                        }.also { syncContinue() } }
                        else -> {
                            noteRunStarted(p.run_id)
                            val (wasBetween, open) = synchronized(continueGate) {
                                val was = continueGate.betweenRooms
                                continueGate.onRoomStarted(p.room_index)
                                was to continueGate.open
                            }
                            _state.update {
                                // A new room starts with an empty feedback line (no hit or cast carried over from the last room).
                                val keep = FeedbackLine.keepAcross(it.roomIndex, p.room_index)
                                // The next room: everyone gets `betweenRoomPower` on top of the power held at the clear.
                                val refill = if (wasBetween && !open) PowerRefill.amount(heldPowerTenths, balance.power.max, balance.raid.betweenRoomPower) else 0
                                it.copy(roomIndex = p.room_index, roomKind = kind, results = null, difficulty = difficulty,
                                    lastHurt = if (keep) it.lastHurt else null, lastResult = if (keep) it.lastResult else null,
                                    roomResults = if (open) it.roomResults else null,
                                    powerRefill = if (refill > 0) refill to SystemClock.elapsedRealtime() else it.powerRefill)
                            }
                            syncContinue()
                        }
                    }
                }
                e.join_refused?.let { refused ->
                    val host = _state.value.hostPeerKey
                    host?.let { refusedBy[it] = SystemClock.elapsedRealtime() }
                    // Only a tournament holds bot mode off that host for a minute; a launch pause (STARTING) opens in seconds.
                    if (refused.reason == JoinRefusal.JOIN_REFUSAL_TOURNAMENT && host != null) tournamentRefusedBy[host] = SystemClock.elapsedRealtime()
                    if (_state.value.bot?.joinCode != null) {
                        // A join code: the tables it can join are that code's (the list goes with leave()).
                        val reachable = try {
                            ditto?.presence?.graph?.remotePeers?.map { it.peerKey }?.toSet().orEmpty()
                        } catch (t: Throwable) { emptySet() }
                        botHosts = TableChoice.codeBotHosts(tableCandidates?.second?.map { it.candidate } ?: emptyList(), reachable, host)
                    }
                    leave()
                    val reason = when (refused.reason) {
                        JoinRefusal.JOIN_REFUSAL_TABLE_FULL -> "This table is full."
                        JoinRefusal.JOIN_REFUSAL_TOURNAMENT -> "This table is running a PvP tournament. The Raid is paused until it ends."
                        JoinRefusal.JOIN_REFUSAL_STARTING -> "This table is starting up. Try again in a moment."
                        else -> "This raid has already started. Wait for the next one."
                    }
                    _state.update { it.copy(error = reason) }
                }
                val set = message.envelope.set_transports
                if (set != null && message.peerKey == _state.value.hostPeerKey) {
                    val mode = TransportMode.fromProto(set.mode) ?: return@collect
                    _state.update { it.copy(transportsSetByHost = mode != TransportMode.ALL) }
                    hostLostSinceMs = null
                    dittoService.setTransports(mode)
                }
                if (fromHost) bot?.let { b -> val bytes = Envelope.ADAPTER.encode(e); synchronized(b) { b.onMessage(bytes, SystemClock.elapsedRealtime()) } }
            }
        }
        scope.launch {
            while (isActive) {
                delay(1_000)
                checkHostReachable()
                repickTable()
            }
        }
        try {
            // Subscribe to the whole event (sync-subscriptions skill: SELECT *, one collection,
            // stable query); pick the table by join code with a local observer instead.
            subscription = ditto.sync.registerSubscription(
                "SELECT * FROM tables WHERE _id.eventId = :eventId",
                mapOf("eventId" to EVENT_ID),
            )
        } catch (t: Throwable) {
            _state.update { it.copy(error = "Subscription failed: ${t.message}") }
        }
        // A launch switch's bot (`autoPlay`, not saved) wins over the saved one for this launch.
        val saved = launchBot ?: botMode.load()
        if (saved != null) startBot(saved.skill, saved.classId, saved.joinCode, remember = launchBot == null)
        else {
            // The claim code's hash for Hello, worked out once off the main thread (50,000 SHA-256 rounds). Not in bot
            // mode: bots get no code.
            if (bot == null) currentCodeHash() // starts hashing off the main thread
            // Only a join asked for before Ditto started (the `--es joinCode` switch). A remembered code just fills the
            // CODE field: every launch opens on the Main screen (MainMenu), and the player taps RAID, then JOIN.
            if (joinWhenReady && _state.value.code.length == 4) join()
        }
        joinWhenReady = false
    }

    private fun hello(): Envelope {
        val s = _state.value
        val botOn = bot != null
        return Envelope(
            hello = Hello(
                player_id = playerId.toByteString(),
                hero_class = heroClassOf(s.classId),
                protocol_version = StreamHub.PROTOCOL_VERSION,
                portrait_id = s.portraitId,
                hero_id = heroId,
                // Bots get no code (bot mode included): their rows are saved but never ranked.
                code_hash = if (botOn) "" else currentCodeHash(),
                bot_mode = botOn,
            ),
        )
    }

    // ---- Event stats (spec project 2): this phone's claim code for the run stays here; only its hash goes in Hello ----

    /** The selected hero (`HeroCharacter.id` and name), set by the app: Hello carries the id for the host's run record. */
    @Volatile var heroId: String = ""
        private set
    @Volatile var heroName: String = ""
        private set

    fun setHero(id: String, name: String) {
        heroName = name
        if (id == heroId) return
        heroId = id
        resendHello()
    }

    private val claimBook = ClaimBook(store)
    @Volatile private var hashCache: Pair<String, String>? = null
    /** The run whose start this phone has noted (claim code saved with the row), until the lobby. */
    @Volatile private var runNoted = false
    /** A fresh code was made at the results: say Hello again in the lobby so the host has the new hash. */
    @Volatile private var helloStale = false
    /** This phone's run totals from the latest room results (its local copy of the row). */
    @Volatile private var myRunStats: com.ditto.runeraid.proto.HeroStats? = null

    /** The code being hashed on [kotlinx.coroutines.Dispatchers.Default] right now. */
    @Volatile private var hashing: String? = null

    /**
     * The hash Hello carries ("" in bot mode, or while it is being worked out): a tournament match's `TourneyHello.code_hash`
     * ([TourneyMatchClient.codeHash], logged only by the host). Swift twin: `TableClient.claimCodeHash()`.
     */
    fun claimCodeHash(): String = if (bot != null) "" else currentCodeHash()

    /**
     * The hash of the claim code for this (or the next) run, or "" while it's being worked out. The code is made and kept
     * on this phone ([ClaimBook]). Hashing (50,000 rounds of SHA-256) runs once per code on Dispatchers.Default, never on
     * the caller's thread (main or the hub's); when it's done, Hello is sent again with it (the host keeps the latest
     * hash, and a Hello without one never clears it: RRFormat's `RunSeatState`). Never blocks.
     */
    private fun currentCodeHash(): String {
        val code = synchronized(claimBook) { claimBook.nextCode }
        hashCache?.takeIf { it.first == code }?.let { return it.second }
        val start = synchronized(this) { if (hashing == code) false else { hashing = code; true } }
        if (start) scope.launch(kotlinx.coroutines.Dispatchers.Default) {
            val t0 = System.nanoTime()
            val hash = com.ditto.runeraid.stats.ClaimCode.digestOf(code) ?: ""
            val main = android.os.Looper.myLooper() == android.os.Looper.getMainLooper()
            Log.i(StreamHub.TAG, "stats: claim code hashed in ${"%.1f".format((System.nanoTime() - t0) / 1_000_000.0)} ms (main thread: $main)")
            synchronized(this@TableClient) { if (hashing == code) hashing = null }
            if (hash.isNotEmpty()) ClaimHashes.put(code, hash) // the results screen and MY CODES reuse it
            if (code == synchronized(claimBook) { claimBook.nextCode } && bot == null) {
                hashCache = code to hash
                resendHello()
            }
        }
        return ""
    }

    /**
     * The run started (first room phase): the claim code is committed to this run and saved on this phone with its row,
     * so a player who leaves early still has it. A bot uses the code up without saving it (bots get no code). A fresh
     * code (the old one belongs to another run) means a new Hello.
     */
    private fun noteRunStarted(runId: String) {
        if (runNoted) return
        runNoted = true
        val s = _state.value
        val (before, entry, after) = synchronized(claimBook) {
            val before = claimBook.nextCode
            val entry = claimBook.startRun(runId, bot == null, s.hostPeerKey?.let { hub?.deviceCode(it) } ?: "", heroId, heroName,
                s.classId, s.portraitId, eventName, s.hostEvent.tableLabel, System.currentTimeMillis())
            Triple(before, entry, claimBook.nextCode)
        }
        if (entry != null) Log.i(StreamHub.TAG, "stats: run ${runId.ifEmpty { "(no id)" }} started, claim code kept on this phone")
        if (after != before) resendHello()
    }

    /**
     * The run's results: this phone's copy of its row gets them, and the next run gets a fresh code (also after a run
     * played as a bot, so its code is never reused).
     */
    private fun noteRunFinished(p: com.ditto.runeraid.proto.PhaseChange) {
        val outcome = when (p.outcome) {
            RaidOutcome.RAID_OUTCOME_VICTORY -> "won"
            RaidOutcome.RAID_OUTCOME_ENDED -> "ended"
            else -> "lost"
        }
        val stats = myRunStats
        val (before, done, after) = synchronized(claimBook) {
            val before = claimBook.nextCode
            val done = claimBook.finishRun(p.run_id, outcome, p.score, stats?.damage, stats?.healing, stats?.saves)
            Triple(before, done, claimBook.nextCode)
        }
        if (done != null) _state.update { it.copy(runClaim = done) }
        if (done != null) Log.i(StreamHub.TAG, "stats: run ${p.run_id.ifEmpty { "(no id)" }} $outcome, score ${p.score}; claim code kept on this phone")
        if (after == before) return
        helloStale = true // the next run's hash goes to the host once it's back in the lobby
        if (bot == null) currentCodeHash() // starts hashing the new code off the main thread
    }

    /** Class and portrait, picked before joining (remembered). Changing them at the table re-sends Hello. */
    fun setClass(classId: String) {
        prefs.edit().putString("classId", classId).apply()
        _state.update { it.copy(classId = classId) }
        resendHello()
    }

    fun setPortrait(id: Int) {
        prefs.edit().putInt("portraitId", id).apply()
        _state.update { it.copy(portraitId = id) }
        resendHello()
    }

    private fun resendHello() {
        val host = _state.value.hostPeerKey ?: return
        hub?.send(hello(), host, StreamTopic.CTRL)
    }

    // ---- Casting ----

    /**
     * Cast a card (Cast on rr_ctrl; the host answers with CastResult). Attacks go at [monster]
     * (null = the first living one); teammate cards at [heroSlot] (null = yourself).
     */
    fun cast(card: CardDef, monster: Int? = null, heroSlot: Int? = null, castId: Int? = null) {
        val hub = hub ?: return
        val host = _state.value.hostPeerKey ?: return
        if (_state.value.betweenRooms) return // the host refuses every action between rooms
        val castId = castId ?: synchronized(pendingCasts) { nextCastId++ }
        val target = when {
            card.isAttack -> monster?.let { Target(monster_index = it) }
            else -> heroSlot?.let { Target(hero_slot = it) }
        }
        val envelope = Envelope(cast = Cast(cast_id = castId, card_id = card.wireId, target = target))
        if (hub.send(envelope, host, StreamTopic.CTRL)) pendingCasts[castId] = PendingCast(card, null, monster, heroSlot)
    }

    /**
     * Spend the run's Interrupt on [monster]'s telegraph: a Cast with the reserved Interrupt wire id
     * (balance `raid.interruptWireId`). The host refuses it with no telegraph up, a second time, or while you're down.
     */
    fun interrupt(monster: Int, castId: Int? = null) {
        val hub = hub ?: return
        val host = _state.value.hostPeerKey ?: return
        if (_state.value.betweenRooms) return
        val castId = castId ?: synchronized(pendingCasts) { nextCastId++ }
        // A double tap sends one Cast: the second would be refused and overwrite "INTERRUPTED!".
        synchronized(interruptGate) { if (!interruptGate.trySend(castId, SystemClock.elapsedRealtime())) return }
        val envelope = Envelope(cast = Cast(cast_id = castId, card_id = balance.raid.interruptWireId, target = Target(monster_index = monster)))
        if (hub.send(envelope, host, StreamTopic.CTRL)) pendingCasts[castId] = PendingCast(null, null, monster, null, interrupt = true)
        else synchronized(interruptGate) { interruptGate.reset() }
        syncInterruptPending()
    }

    private val interruptGate = InterruptGate()

    private fun syncInterruptPending() {
        val pending = synchronized(interruptGate) { interruptGate.pending }
        if (_state.value.interruptPending != pending) _state.update { it.copy(interruptPending = pending) }
    }

    /** Your difficulty pick in the lobby; the host applies the majority (a tie goes to the easier). */
    fun voteDifficulty(difficulty: Difficulty) {
        val hub = hub ?: return
        val host = _state.value.hostPeerKey ?: return
        val proto = when (difficulty) {
            Difficulty.EASY -> com.ditto.runeraid.proto.Difficulty.DIFFICULTY_EASY
            Difficulty.NORMAL -> com.ditto.runeraid.proto.Difficulty.DIFFICULTY_NORMAL
            Difficulty.HARD -> com.ditto.runeraid.proto.Difficulty.DIFFICULTY_HARD
        }
        hub.send(Envelope(difficulty_vote = com.ditto.runeraid.proto.DifficultyVote(difficulty = proto)), host, StreamTopic.CTRL)
    }

    private fun difficultyOf(d: com.ditto.runeraid.proto.Difficulty): Difficulty? = RaidStateMerger.difficultyOf(d)

    /**
     * Use a belt potion on [heroSlot] (null = yourself). It travels as a Cast with the potion's loot
     * wire id; the host answers with CastResult like a card.
     */
    fun useItem(itemWireId: Int, heroSlot: Int?, castId: Int? = null) {
        val hub = hub ?: return
        val host = _state.value.hostPeerKey ?: return
        if (_state.value.betweenRooms) return
        val castId = castId ?: synchronized(pendingCasts) { nextCastId++ }
        val target = heroSlot?.takeIf { it != _state.value.mySlot }?.let { Target(hero_slot = it) }
        val envelope = Envelope(cast = Cast(cast_id = castId, card_id = itemWireId, target = target))
        if (hub.send(envelope, host, StreamTopic.CTRL)) pendingCasts[castId] = PendingCast(null, itemWireId, null, heroSlot)
    }

    /** Answer the heal catch: [accuracy] 0..1 (1 = perfect timing). */
    fun answerCatch(success: Boolean, accuracy: Float) {
        val hub = hub ?: return
        val host = _state.value.hostPeerKey ?: return
        val pending = _state.value.pendingCatch ?: return
        hub.send(Envelope(catch_result = CatchResult(catch_id = pending.catchId, success = success, accuracy = accuracy.coerceIn(0f, 1f))), host, StreamTopic.CTRL)
        _state.update { it.copy(pendingCatch = null) }
    }

    /**
     * Tap a potion on a Treasure room's results (the TREASURE row; bots use the same path); the host gives it to the
     * first tap it receives. Loot exists only between rooms, so this is the one action allowed there.
     */
    fun claimLoot(lootId: Int) {
        val hub = hub ?: return
        val host = _state.value.hostPeerKey ?: return
        hub.send(Envelope(item_claim = ItemClaim(item_id = lootId, tap_time_ms = System.currentTimeMillis())), host, StreamTopic.CTRL)
    }

    /** CONTINUE on the room results (a bot's tap names its [roomIndex]): one ContinueRoom per room, on rr_ctrl. */
    fun continueRoom(roomIndex: Int? = null) {
        val hub = hub ?: return
        val host = _state.value.hostPeerKey ?: return
        val room = synchronized(continueGate) { continueGate.trySend(roomIndex) } ?: return
        if (!hub.send(Envelope(continue_room = ContinueRoom(room_index = room)), host, StreamTopic.CTRL)) {
            synchronized(continueGate) { continueGate.onWelcome() } // not sent: the button comes back
        }
        syncContinue()
    }

    private val continueGate = ContinueGate()
    /** Your power (tenths) when the results opened: the host holds it there until the next room. */
    @Volatile private var heldPowerTenths = 0

    private fun syncContinue() {
        val (between, can, waiting) = synchronized(continueGate) { Triple(continueGate.betweenRooms, continueGate.canContinue, continueGate.waiting) }
        _state.update { it.copy(betweenRooms = between, canContinue = can, continueWaiting = waiting) }
    }

    private fun onRoomResults(r: RoomResults) {
        val mine = r.heroes.firstOrNull { it.slot == _state.value.mySlot }?.continued ?: false
        r.heroes.firstOrNull { it.slot == _state.value.mySlot }?.run?.let { myRunStats = it }
        val accepted = synchronized(continueGate) { continueGate.onResults(r.room_index, r.last_room, mine) }
        if (!accepted) return
        if (_state.value.roomResults == null) {
            // The room is over: a card in mid-drag goes back, the aim stops.
            if (aimPoint != null) endAim()
            heldPowerTenths = _state.value.raid?.powerTenths ?: 0
        }
        _state.update { it.copy(roomResults = RoomResultsBoard.of(r, balance, SystemClock.elapsedRealtime())) }
        syncContinue()
    }

    /** Power right now: last State plus the refill since (the host's number wins on the next State). Between rooms
     * the host holds power still, so the bar does too. */
    fun predictedPower(nowMs: Long = SystemClock.elapsedRealtime()): Double {
        val raid = _state.value.raid ?: return 0.0
        if (_state.value.betweenRooms) return minOf(balance.power.max.toDouble(), raid.powerTenths / 10.0)
        val elapsed = (nowMs - raid.receivedAtMs).coerceAtLeast(0) / 1000.0
        return minOf(balance.power.max.toDouble(), raid.powerTenths / 10.0 + elapsed * balance.power.refillPerSecond)
    }

    private fun onState(state: State) {
        val now = SystemClock.elapsedRealtime()
        synchronized(interruptGate) { interruptGate.onState(state.interrupt_ready, now) }
        val view = merger.onState(_state, state, now) { synchronized(interruptGate) { interruptGate.pending } }
        // Between rooms every State carries the power the host holds (after the finisher's cost), for the "+N".
        if (_state.value.betweenRooms) heldPowerTenths = view.powerTenths
    }

    private fun pop(target: PopTarget, text: String, kind: PopKind, source: Int? = null) {
        val now = SystemClock.elapsedRealtime()
        val p = Pop(nextPopId++, target, text, kind, now, source)
        _state.update { s -> s.copy(pops = RaidStateMerger.prunePops(s.pops, now) + p) }
    }

    /**
     * Your cast, on its target: the damage on the monster (an area attack's total on the first one it
     * hit), a support card's name on the teammate, or why it failed.
     */
    private fun popCast(pending: PendingCast, result: CastResult) {
        val firstAlive = _state.value.raid?.monsters?.firstOrNull { it.alive }?.index ?: 0
        val ok = result.outcome == CastOutcome.CAST_OUTCOME_OK
        if (pending.interrupt) {
            pop(PopTarget.Monster(pending.monster ?: firstAlive), if (ok) "INTERRUPTED" else "CAN'T", PopKind.INFO)
            return
        }
        val card = pending.card ?: run {
            // A belt potion: its name on the hero; the "+N" follows from the HP change.
            val name = balance.loot.firstOrNull { it.wireId == pending.item }?.name?.uppercase() ?: "POTION"
            pop(PopTarget.Hero(pending.heroSlot ?: _state.value.mySlot ?: 0), if (ok) name else "CAN'T", PopKind.INFO)
            return
        }
        val target: PopTarget = if (card.isAttack) PopTarget.Monster(pending.monster ?: firstAlive)
        else PopTarget.Hero(pending.heroSlot ?: _state.value.mySlot ?: 0)
        when {
            ok && card.isAttack -> pop(if (card.targetsAll) PopTarget.Monster(firstAlive) else target,
                "-${NumberText.grouped(result.damage)}" + (if (card.targetsAll) " ALL" else "") + (if (result.weakness) " ×3" else ""), PopKind.DAMAGE)
            ok -> pop(target, card.name.uppercase(), PopKind.INFO)
            result.outcome == CastOutcome.CAST_OUTCOME_NO_POWER -> pop(target, "NO POWER", PopKind.INFO)
            else -> pop(target, "CAN'T", PopKind.INFO)
        }
    }

    private var nextFeedbackId = 1_000_000
    /** Orders hits and cast results for the single feedback line ([FeedbackLine]). */
    private var nextFeedbackSeq = 1L

    private fun onHurt(hurt: Hurt) {
        val me = _state.value.mySlot
        val guarded = hurt.guard_slot > 0
        // The host also sends a Hurt to the guard (Guard Ally): then it's the teammate's hit, taken for them.
        val iGuarded = guarded && hurt.guard_slot - 1 == me
        val ability = if (hurt.ability == 0) null else balance.ability(hurt.ability)?.name?.uppercase()
        val text = when {
            hurt.dodged -> ability?.let { "Dodged $it!" } ?: "Dodged!"
            hurt.blocked -> ability?.let { "Blocked $it!" } ?: "Blocked!"
            iGuarded -> "You took ${ability ?: "a hit"} for a teammate: -${NumberText.grouped(hurt.damage)}"
            guarded -> "${playerName(hurt.guard_slot - 1)} took ${ability ?: "the hit"} for you"
            ability != null -> if (hurt.knocked_down) "$ability knocked you down!" else "$ability! -${NumberText.grouped(hurt.damage)}"
            hurt.knocked_down -> "Knocked down!"
            else -> "Hit! -${NumberText.grouped(hurt.damage)}"
        }
        val protected = hurt.dodged || hurt.blocked || (guarded && !iGuarded)
        _state.update { it.copy(lastHurt = HurtFeedback(nextFeedbackId++, text, protected, hurt.knocked_down, seq = nextFeedbackSeq++)) }
        // An ability that landed on you buzzes harder (not one a guard took for you, nor one you took as the guard).
        val abilityHitMe = ability != null && !guarded && !hurt.dodged && !hurt.blocked
        buzz(if (hurt.knocked_down || abilityHitMe) 120 else 50)
    }

    /** A telegraph warning: a warning-pattern buzz (two short pulses). */
    private fun buzzWarning() {
        try {
            val vibrator = context.getSystemService(android.os.Vibrator::class.java) ?: return
            vibrator.vibrate(android.os.VibrationEffect.createWaveform(longArrayOf(0, 70, 60, 70), -1))
        } catch (_: Throwable) {
            // No vibrator or no permission: the warning on screen is enough.
        }
    }

    private fun onCatchPrompt(prompt: CatchPrompt) {
        _state.update { it.copy(pendingCatch = PendingCatch(prompt.catch_id, prompt.from_slot, prompt.window_ms, SystemClock.elapsedRealtime())) }
        buzz(40)
    }

    private fun onHealed(healed: Healed) {
        val quality = when (healed.quality) {
            CatchQuality.CATCH_QUALITY_PERFECT -> HealLine.Quality.PERFECT
            CatchQuality.CATCH_QUALITY_MISSED -> HealLine.Quality.MISSED
            CatchQuality.CATCH_QUALITY_CAUGHT -> HealLine.Quality.CAUGHT
            else -> HealLine.Quality.NONE
        }
        // A heal that restored nothing (Holy Nova or a caught heal on a hero at full HP) has no line (HealLine).
        val text = HealLine.text(healed.amount, onYou = healed.to_slot == _state.value.mySlot,
            targetName = playerName(healed.to_slot), quality = quality) ?: return
        _state.update { it.copy(lastResult = CastFeedback(nextFeedbackId++, text, true, false, seq = nextFeedbackSeq++)) }
    }

    /** A seat's hero name, else its class name ([PlayerLabel]); never "P<n>". */
    fun playerName(slot: Int): String {
        val hero = _state.value.raid?.heroes?.firstOrNull { it.slot == slot }
        return PlayerLabel.name(hero?.name, hero?.let { className(it.classId) })
    }

    /** A class's player-facing name (catalog name, else the id capitalised): party frames, results rows, messages. */
    fun className(classId: String): String = className(balance, classId)

    private fun onItemAwarded(award: ItemAwarded) {
        val mine = award.player_id.toByteArray().contentEquals(playerId)
        val name = balance.loot.firstOrNull { it.wireId == award.item_type }?.name ?: "the potion"
        val text = if (mine) "You got $name! +50" else "Someone else grabbed $name"
        _state.update { it.copy(lastResult = CastFeedback(nextFeedbackId++, text, mine, false, seq = nextFeedbackSeq++)) }
    }

    private fun buzz(ms: Long) {
        try {
            val vibrator = context.getSystemService(android.os.Vibrator::class.java) ?: return
            vibrator.vibrate(android.os.VibrationEffect.createOneShot(ms, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Throwable) {
            // No vibrator or no permission: the screen feedback is enough.
        }
    }

    private fun onCastResult(result: CastResult) {
        synchronized(interruptGate) { interruptGate.onCastResult(result.cast_id, result.outcome == CastOutcome.CAST_OUTCOME_OK) }
        syncInterruptPending()
        val pending = pendingCasts.remove(result.cast_id)
        pending?.let { popCast(it, result) }
        val card = pending?.card
        val name = card?.name ?: pending?.item?.let { id -> balance.loot.firstOrNull { it.wireId == id }?.name }
            ?: if (pending?.interrupt == true) "Interrupt" else "Cast"
        val text = if (pending?.interrupt == true) when (result.outcome) {
            CastOutcome.CAST_OUTCOME_OK -> "INTERRUPTED! The ability is cancelled"
            CastOutcome.CAST_OUTCOME_NO_TARGET -> "Interrupt: nothing to stop"
            CastOutcome.CAST_OUTCOME_KNOCKED_DOWN -> "You're knocked down"
            else -> "Interrupt already used this run"
        } else when (result.outcome) {
            CastOutcome.CAST_OUTCOME_OK -> if (card != null && !card.isAttack) "$name!" else {
                val combos = result.combos.mapNotNull { comboTitle(it) }.joinToString(" ")
                "$name ${NumberText.grouped(result.damage)}" + (if (result.weakness) " · WEAKNESS ×3" else "") +
                    (if (combos.isNotEmpty()) " · $combos" else "") +
                    (if (result.kills > 1) " · ${result.kills} KILLS" else if (result.kill) " · KILL" else "")
            }
            CastOutcome.CAST_OUTCOME_NO_POWER -> "$name: not enough power"
            CastOutcome.CAST_OUTCOME_KNOCKED_DOWN -> "You're knocked down"
            CastOutcome.CAST_OUTCOME_NO_TARGET -> when {
                card?.revive == true -> "$name: nobody is knocked down"
                card?.target == CardTarget.ALLY -> "$name: pick a teammate"
                else -> "$name: no target"
            }
            else -> "$name: can't play that now"
        }
        _state.update { it.copy(lastResult = CastFeedback(result.cast_id, text, result.outcome == CastOutcome.CAST_OUTCOME_OK, result.combo, seq = nextFeedbackSeq++)) }
    }

    // ---- Bot mode (docs/superpowers/specs/2026-11-18-demo-bots-design.md) ----

    @Volatile private var bot: BotPlayer? = null
    /** Bot mode from a launch switch (`autoPlay`): this launch only, never saved; [attach] resumes it instead of the saved one. */
    @Volatile private var launchBot: BotSettings? = null
    private var botJob: Job? = null
    private var lastJoinTryMs = 0L
    /** Hosts that turned this phone away (raid in progress), and when: "nearest" tries others first. */
    private val refusedBy = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /**
     * Each host's last `JOIN_REFUSAL_TOURNAMENT` (elapsedRealtime): bot mode leaves that host alone for a minute, and
     * waits only while every table it could join is held ([TableChoice.botJoinDue], fix6). Cleared when bot mode starts.
     */
    private val tournamentRefusedBy = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** The hosts of the open tables bot mode saw last ([joinNearest]'s list, or the join code's tables). */
    @Volatile private var botHosts: Set<String> = emptySet()

    /**
     * Bot mode on: this phone plays by itself with the shared [BotPlayer]. It joins [joinCode] (null =
     * the nearest table) and, if turned away (raid in progress), tries again every few seconds until
     * the table is back in its lobby. Remembered until [stopBot]; [remember] false (the `autoPlay` launch extra)
     * is for this launch only and leaves the saved choice alone.
     */
    fun startBot(skill: BotSkill, requestedClass: String, joinCode: String? = null, remember: Boolean = true) {
        // Turned on mid-raid: the host keeps this seat's hero, so the bot plays that class.
        val s0 = _state.value
        val classId = s0.me?.classId?.takeIf { s0.inRaid } ?: requestedClass
        if (remember) { botMode.save(BotSettings(skill, classId, joinCode)); launchBot = null } else launchBot = BotSettings(skill, classId, joinCode)
        if (_state.value.classId != classId) setClass(classId)
        val b = BotPlayer(balance, skill, classId, Random.nextLong())
        // Already seated (bot mode turned on at the table): the bot plays from the next State.
        (_state.value.phase as? Phase.Connected)?.let { b.seated(it.slot) }
        bot = b
        _state.update { it.copy(bot = BotSettings(skill, classId, joinCode), error = null) }
        resendHello() // bot mode: no claim code, the row counts as a bot
        botJob?.cancel()
        lastJoinTryMs = 0L
        tournamentRefusedBy.clear() // a refusal seen before bot mode (a person's join) doesn't hold it off
        botHosts = emptySet()
        botJob = scope.launch {
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                val current = bot ?: break
                val (outputs, gestures) = synchronized(current) { current.tick(now) to current.gestures }
                outputs.forEach { route(it.bytes) }
                if (gestures != _state.value.botGestures) _state.update { it.copy(botGestures = gestures) }
                // A nearest-table bot keeps its 6 s cadence: joinNearest re-reads the tables and leaves held tournament hosts
                // out itself, so a Raid table that appears during a hold is joined at once (hw7, twin of Swift). Only a code bot waits.
                val holdHosts = if (joinCode == null) emptySet() else botHosts
                if (_state.value.phase == Phase.Idle && TableChoice.botJoinDue(now, lastJoinTryMs, holdHosts, HashMap(tournamentRefusedBy))) {
                    lastJoinTryMs = now
                    if (joinCode != null) { setCode(joinCode); join() } else joinNearest()
                }
                delay(BOT_TICK_MS)
            }
        }
    }

    /** Bot mode off: back to a phone a person plays (still at the table). */
    fun stopBot() {
        botMode.clear()
        launchBot = null
        botJob?.cancel()
        botJob = null
        bot = null
        endAim()
        _state.update { it.copy(bot = null, botGestures = emptyList()) }
        resendHello()
    }

    /** One envelope from the bot, sent through this client's own calls so the screen reacts as to a finger. */
    private fun route(bytes: ByteArray) {
        val e = try { Envelope.ADAPTER.decode(bytes) } catch (_: Exception) { return }
        e.aim?.let { a -> if (a.card_id == 0) { if (aimPoint != null) endAim() } else aim(a.x, a.y, a.card_id) }
        e.cast?.let { c ->
            val target = c.target
            val card = balance.cardByWireId(c.card_id)
            if (c.card_id == balance.raid.interruptWireId) interrupt(target?.monster_index ?: 0, castId = c.cast_id)
            else if (card != null) cast(card, monster = target?.monster_index, heroSlot = target?.hero_slot, castId = c.cast_id)
            else if (balance.loot.any { it.wireId == c.card_id }) useItem(c.card_id, target?.hero_slot, castId = c.cast_id)
        }
        e.catch_result?.let { answerCatch(it.success, it.accuracy) }
        e.continue_room?.let { continueRoom(it.room_index) }
        e.item_claim?.let { claimLoot(it.item_id) }
    }

    /**
     * The nearest open table: one whose host this phone is connected to directly (else any host it can
     * reach), the most recently updated. Joins it by its code.
     */
    private fun joinNearest() {
        val ditto = ditto ?: return
        scope.launch {
            try {
                val graph = ditto.presence.graph
                val local = graph.localPeer.peerKey
                val direct = (listOf(graph.localPeer) + graph.remotePeers).flatMap { p -> p.connections }
                    .flatMap { c -> when (local) { c.peer1 -> listOf(c.peer2); c.peer2 -> listOf(c.peer1); else -> emptyList() } }.toSet()
                val reachable = graph.remotePeers.map { it.peerKey }.toSet()
                val tables = ditto.store.execute(
                    "SELECT * FROM tables WHERE _id.eventId = :eventId AND status = 'open'", mapOf("eventId" to EVENT_ID),
                ) { result -> result.items.map { JSONObject(it.jsonString()) } }
                // A table in its lobby first: skip hosts that turned us away in the last 30 s (raid in
                // progress) while there's another; then direct links, then the newest. A host running a PvP tournament
                // that refused us is left out for a minute (fix6, [TableChoice.tournamentHeld]).
                val now = SystemClock.elapsedRealtime()
                fun refused(host: String) = refusedBy[host]?.let { now - it < 30_000 } ?: false
                val listed = tables.filter { it.optString("hostPeerKey") in reachable && it.optString("joinCode").length == 4 }
                botHosts = listed.map { it.optString("hostPeerKey") }.toSet()
                val held = TableChoice.tournamentHeld(HashMap(tournamentRefusedBy), now)
                val best = listed
                    .filter { it.optString("hostPeerKey") !in held }
                    .sortedWith(compareBy<JSONObject> { refused(it.optString("hostPeerKey")) }
                        .thenByDescending { it.optString("hostPeerKey") in direct }.thenByDescending { it.optString("updatedAt") })
                    .firstOrNull() ?: return@launch
                if (_state.value.phase != Phase.Idle) return@launch
                setCode(best.optString("joinCode"))
                join()
            } catch (t: Throwable) {
                Log.w(StreamHub.TAG, "bot: no nearest table yet (${t.message})")
            }
        }
    }

    /** This phone's own transport picker. */
    /** The player's own choice from the network sheet: saved, and applied to Ditto now. */
    fun setLocalTransports(set: TransportSet) {
        _state.update { it.copy(transportsSetByHost = false) }
        dittoService.saveTransports(set)
        dittoService.setTransports(set)
    }

    fun setLocalTransports(mode: TransportMode) {
        _state.update { it.copy(transportsSetByHost = false) }
        dittoService.setTransports(mode)
    }

    @Volatile private var hostLostSinceMs: Long? = null

    /**
     * Safety net for the demo: a table switch to a mode this phone can't use (P2P Wi-Fi on
     * Android with an Apple host) must not strand it. Back to ALL after 8 s without the host.
     */
    private fun checkHostReachable() {
        val s = _state.value
        val host = s.hostPeerKey
        val hub = hub
        if (!s.transportsSetByHost || host == null || hub == null) { hostLostSinceMs = null; return }
        val reachable = hub.state.value.peers.any { it.peerKey == host && StreamTopic.CTRL in it.openTopics }
        if (reachable) { hostLostSinceMs = null; return }
        val now = android.os.SystemClock.elapsedRealtime()
        val since = hostLostSinceMs ?: now.also { hostLostSinceMs = it }
        if (now - since >= REVERT_AFTER_MS && dittoService.status.value.transportSet != dittoService.savedTransports()) {
            Log.i(StreamHub.TAG, "host unreachable for ${REVERT_AFTER_MS / 1000} s after a table switch; transports back to this phone's own setting")
            _state.update { it.copy(transportsSetByHost = false) }
            hostLostSinceMs = null
            dittoService.setTransports(dittoService.savedTransports()) // back to the player's own choice
        }
    }

    fun setCode(raw: String) {
        val cleaned = raw.uppercase().filter { it in 'A'..'Z' }.take(4)
        _state.update { it.copy(code = cleaned) }
    }

    /** [join] was called before Ditto started (a launch switch): join as soon as it has. */
    private var joinWhenReady = false

    fun join() {
        val ditto = ditto ?: run { joinWhenReady = true; return }
        val code = _state.value.code
        if (code.length != 4) return
        prefs.edit().putString("lastJoinCode", code).apply()
        observer?.close()
        tableCandidates = null
        _state.update { it.copy(phase = Phase.LookingUp(code)) }
        try {
            observer = ditto.store.registerObserver(
                "SELECT * FROM tables WHERE _id.eventId = :eventId AND joinCode = :code AND status = 'open'",
                mapOf("eventId" to EVENT_ID, "code" to code),
            ) { result ->
                // Extract plain data inside the handler; the result closes when it returns (kotlin-sdk skill).
                try {
                    val docs = result.items
                        .map { JSONObject(it.jsonString()) }
                        .filter { it.optString("hostPeerKey").isNotEmpty() }
                    // Each table with its event name and table label (System Configuration; "" = none).
                    val options = docs.map {
                        TableOption(TableChoice.Candidate(it.optString("hostPeerKey"), it.optString("updatedAt")),
                            TableEvent.of(it.optString("eventName"), it.optString("tableLabel")))
                    }
                    if (code == _state.value.code) tableCandidates = code to options
                    applyChoice(code, options)
                } catch (t: Throwable) {
                    Log.e(StreamHub.TAG, "tables observer failed", t)
                }
            }
        } catch (t: Throwable) {
            _state.update { it.copy(error = "Lookup failed: ${t.message}") }
        }
    }

    /** Leave the table (lobby "Leave" button): close the streams and start fresh. */
    fun leave() {
        observer?.close()
        observer = null
        tableCandidates = null
        // Left mid-run: that run keeps its code; the next one gets a fresh code.
        synchronized(claimBook) { claimBook.leftRun() }
        runNoted = false
        myRunStats = null
        hub?.disconnect()
        _state.update {
            it.copy(hostPeerKey = null, phase = Phase.Idle, raid = null, roomIndex = null, lastResult = null,
                lastHurt = null, pendingCatch = null, transportsSetByHost = false, pops = emptyList(), results = null, difficulty = null,
                difficultySetByHost = false, specialRun = "", roomWing = "", hostEvent = TableEvent(), lastTargeted = null, interruptPending = false, roomResults = null, powerRefill = null,
                runClaim = null)
        }
        synchronized(interruptGate) { interruptGate.reset() }
        synchronized(continueGate) { continueGate.reset() }
        syncContinue()
        merger.reset()
    }

    /** One open table with the code being joined: the document's host and date, and its event name and label. */
    private data class TableOption(val candidate: TableChoice.Candidate, val event: TableEvent)

    /** The open tables with the code being joined, from the join observer (code, tables), for [repickTable]. */
    @Volatile private var tableCandidates: Pair<String, List<TableOption>>? = null
    @Volatile private var lastChoiceNote: String? = null
    /**
     * The current host's `rr_ctrl` as [TableChoice.pick] needs it: whether it was open at the last choice, and when it
     * last closed (null: never open, i.e. still joining). Reset when the host changes.
     */
    private data class CtrlTrack(val host: String, val wasOpen: Boolean, val closedAtMs: Long?)
    private var ctrlTrack: CtrlTrack? = null
    /** The observer (Ditto's thread) and the watchdog both choose; one at a time, so a switch can't run twice. */
    private val choiceLock = Any()

    /** Choose among [options] and act on it: the chosen table's event name and label, then [found]. */
    private fun applyChoice(code: String, options: List<TableOption>) = synchronized(choiceLock) {
        val best = chooseHost(code, options.map { it.candidate }) ?: return@synchronized
        // The chosen host's event name and table label follow its document (also when the watchdog switches host).
        val event = options.firstOrNull { it.candidate.host == best }?.event
        if (event != null && code == _state.value.code && event != _state.value.hostEvent) _state.update { it.copy(hostEvent = event) }
        found(best, code)
    }

    /**
     * The host to join among the open tables with [code]: the current host while its `rr_ctrl` is open or closed for
     * under [TableChoice.HOLD_MS], then one in presence
     * ([TableChoice]). A `tables` document outlives its host app, so the newest one can name a host that's gone,
     * and a connect to it fails with `Rejected(InvalidTarget)` for good. Call under [choiceLock].
     */
    // SKILL-FINDING SF-019: the data-streams skill doesn't list Rejected(InvalidTarget) (no route to that peer key); check presence before trusting a table's host.
    private fun chooseHost(code: String, candidates: List<TableChoice.Candidate>): String? {
        val reachable = try {
            ditto?.presence?.graph?.remotePeers?.map { it.peerKey }?.toSet().orEmpty()
        } catch (t: Throwable) { emptySet() }
        val s = _state.value
        val current = s.hostPeerKey.takeIf { s.code == code }
        val now = SystemClock.elapsedRealtime()
        val ctrlOpen = current != null && hub?.state?.value?.peers?.any { it.peerKey == current && StreamTopic.CTRL in it.openTopics } == true
        // rr_ctrl decides, not presence (it lags a quit host by many seconds) and not the phase (rereview N1).
        val track = ctrlTrack?.takeIf { it.host == current } ?: current?.let { CtrlTrack(it, wasOpen = false, closedAtMs = null) }
        ctrlTrack = when {
            track == null -> null
            ctrlOpen -> track.copy(wasOpen = true, closedAtMs = null)
            track.wasOpen -> track.copy(wasOpen = false, closedAtMs = now) // it just closed: the hold window starts now
            else -> track
        }
        val closedAt = ctrlTrack?.closedAtMs
        val best = TableChoice.pick(candidates, reachable, current, ctrlOpen = ctrlOpen, ctrlClosedAtMs = closedAt, nowMs = now)
        // One line per change: which host, and the other tables with this code (diagnostics for a stale table).
        val label = { key: String ->
            val short = key.take(17)
            val name = hub?.shortName(key) ?: short
            if (name == short) short else "$name [$short]"
        }
        val kept = if (best != null && best == current && candidates.none { it.host == current }) "; → ${label(best)} kept (no document for this code)" else ""
        val note = "table $code: ${candidates.size} open document(s); " + candidates.sortedByDescending { it.updatedAt }.joinToString("; ") { c ->
            "${if (c.host == best) "→ " else ""}${label(c.host)} ${if (c.host in reachable) "in presence" else "not in presence"}, updated ${c.updatedAt}"
        } + kept + if (best == current && !ctrlOpen && closedAt != null) " (current host: rr_ctrl closed; kept ${TableChoice.HOLD_MS / 1000} s from the close, then while no other host is in presence)" else ""
        if (note != lastChoiceNote) { lastChoiceNote = note; Log.i(StreamHub.TAG, note) }
        return best
    }

    /** Every second: the presence-based choice again, so a phone aimed at a gone host moves when the real one shows up. */
    private fun repickTable() {
        val (code, options) = tableCandidates ?: return
        if (code != _state.value.code || options.isEmpty()) return
        applyChoice(code, options)
    }

    private fun found(host: String, code: String) {
        val current = _state.value
        if (code != current.code || host == current.hostPeerKey) return
        _state.update { it.copy(hostPeerKey = host, phase = Phase.Connecting(host)) }
        hub?.connect(host)
        startAimLoop()
    }

    fun aim(x: Float, y: Float, card: Int = 1) {
        aimCard = card
        aimPoint = x.coerceIn(0f, 1f) to y.coerceIn(0f, 1f)
    }

    fun endAim() {
        aimPoint = null
        stopsToSend = 3 // rr_live is unreliable: repeat the "stopped" frame
    }

    private fun startAimLoop() = synchronized(choiceLock) {
        if (aimJob != null) return@synchronized
        aimJob = scope.launch {
            var angle = 0.0
            while (isActive) {
                delay(66) // ~15 Hz
                if (autoAim) {
                    angle += 0.12
                    aim((0.5 + 0.3 * cos(angle)).toFloat(), (0.5 + 0.3 * sin(angle)).toFloat())
                }
                sendAimTick()
            }
        }
    }

    private fun sendAimTick() {
        val hub = hub ?: return
        val host = _state.value.hostPeerKey ?: return
        val point = aimPoint
        val aim = when {
            point != null -> Aim(card_id = aimCard, x = point.first, y = point.second)
            stopsToSend > 0 -> { stopsToSend--; Aim(card_id = 0) }
            else -> return
        }
        hub.send(Envelope(aim = aim), host, StreamTopic.LIVE)
    }

    companion object {
        const val EVENT_ID = "dev"

        /** A class's player-facing name: the one fallback for player labels ([PlayerLabel.classTitle]). */
        fun className(balance: Balance, classId: String): String =
            PlayerLabel.classTitle(classId, balance.classes.firstOrNull { it.id == classId }?.name)

        fun elementOf(e: com.ditto.runeraid.proto.Element): Element? = when (e) {
            com.ditto.runeraid.proto.Element.ELEMENT_PHYSICAL -> Element.PHYSICAL
            com.ditto.runeraid.proto.Element.ELEMENT_FIRE -> Element.FIRE
            com.ditto.runeraid.proto.Element.ELEMENT_ICE -> Element.ICE
            com.ditto.runeraid.proto.Element.ELEMENT_HOLY -> Element.HOLY
            com.ditto.runeraid.proto.Element.ELEMENT_POISON -> Element.POISON
            else -> null
        }
        private const val REVERT_AFTER_MS = 8_000L
        private const val BOT_TICK_MS = 33L

        fun heroClassOf(classId: String): HeroClass = when (classId) {
            "mage" -> HeroClass.HERO_CLASS_MAGE
            "cleric" -> HeroClass.HERO_CLASS_CLERIC
            "rogue" -> HeroClass.HERO_CLASS_ROGUE
            else -> HeroClass.HERO_CLASS_WARRIOR
        }

        fun classIdOf(c: HeroClass): String = when (c) {
            HeroClass.HERO_CLASS_MAGE -> "mage"
            HeroClass.HERO_CLASS_CLERIC -> "cleric"
            HeroClass.HERO_CLASS_ROGUE -> "rogue"
            else -> "warrior"
        }

        fun comboTitle(c: Combo): String? = when (c) {
            Combo.COMBO_SHATTER -> "SHATTER!"
            Combo.COMBO_STEAM_BURST -> "STEAM BURST!"
            Combo.COMBO_TOXIC_FLARE -> "TOXIC FLARE!"
            Combo.COMBO_JUDGMENT -> "JUDGMENT!"
            else -> null
        }
    }
}
