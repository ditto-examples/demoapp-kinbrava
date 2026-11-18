package com.ditto.runeraid.net

import android.content.Context
import android.util.Log
import com.ditto.kotlin.Ditto
import com.ditto.kotlin.DittoStoreObserver
import com.ditto.kotlin.DittoSyncSubscription
import android.os.SystemClock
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
import com.ditto.runeraid.proto.RoomKind
import com.ditto.runeraid.proto.State
import com.ditto.runeraid.proto.Target
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.CardTarget
import com.ditto.runeraid.rules.Element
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
        val pendingCatch: PendingCatch? = null,
        val lastHurt: HurtFeedback? = null,
    ) {
        val mySlot: Int? get() = (phase as? Phase.Connected)?.slot
        val me: HeroView? get() = raid?.heroes?.firstOrNull { it.slot == mySlot }
        val teammates: List<HeroView> get() = raid?.heroes?.filter { it.slot != mySlot }.orEmpty()
    }

    data class MonsterView(
        val index: Int,
        val wireId: Int,
        val hpPercent: Int,
        /** Glowing weakness, null while dark. */
        val glow: Element?,
        val frozen: Boolean,
        val poisoned: Boolean,
        val marked: Boolean,
    ) {
        val alive: Boolean get() = hpPercent > 0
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
    ) {
        val down: Boolean get() = downMs > 0
        val hpFraction: Float get() = if (maxHp == 0) 0f else hp.toFloat() / maxHp
    }

    data class LootView(val lootId: Int, val itemId: Int, val name: String)

    /** What the phone shows of the room, from the host's State (10 Hz, rr_live). */
    data class RaidView(
        val monsters: List<MonsterView>,
        val heroes: List<HeroView>,
        val loot: List<LootView>,
        val score: Int,
        val powerTenths: Int,
        val hand: List<Int>,
        val receivedAtMs: Long,
    ) {
        /** The first living monster (what a card with no target hits). */
        val monster: MonsterView? get() = monsters.firstOrNull { it.alive } ?: monsters.firstOrNull()
        val frozen: Boolean get() = monster?.frozen ?: false
        val cleared: Boolean get() = monsters.isNotEmpty() && monsters.none { it.alive }
    }

    /** A heal to catch on this phone: tap or swipe up inside the window. */
    data class PendingCatch(val catchId: Int, val fromSlot: Int, val windowMs: Int, val receivedAtMs: Long)

    data class HurtFeedback(val id: Int, val text: String, val protected: Boolean, val knockedDown: Boolean)

    data class CastFeedback(val id: Int, val text: String, val good: Boolean, val combo: Boolean)

    private val prefs = context.getSharedPreferences("runeraid", Context.MODE_PRIVATE)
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
    private val pendingCasts = java.util.concurrent.ConcurrentHashMap<Int, CardDef>()
    @Volatile private var aimCard = 1
    /** Debug: plays by itself (Mage freezes, Warrior shatters), for test runs. */
    @Volatile var autoPlay = false
    private var lastAutoCastMs = 0L
    val state: StateFlow<UiState> = _state.asStateFlow()

    @Volatile var hub: StreamHub? = null
        private set

    private var ditto: Ditto? = null
    private var subscription: DittoSyncSubscription? = null
    private var observer: DittoStoreObserver? = null
    private var aimJob: Job? = null
    private val playerId: ByteArray = prefs.getString("playerId", null)?.let { hex ->
        ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    } ?: Random.nextBytes(16).also { id ->
        prefs.edit().putString("playerId", id.joinToString("") { "%02x".format(it) }).apply()
    }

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
                val welcome = e.welcome
                if (welcome != null) _state.update { it.copy(phase = Phase.Connected(welcome.slot)) }
                e.state?.let { onState(it) }
                e.cast_result?.let { onCastResult(it) }
                e.hurt?.let { onHurt(it) }
                e.catch_prompt?.let { onCatchPrompt(it) }
                e.healed?.let { onHealed(it) }
                e.item_awarded?.let { onItemAwarded(it) }
                e.phase?.let { p ->
                    val kind = when (p.room_kind) {
                        RoomKind.ROOM_KIND_ELITE -> "elite"
                        RoomKind.ROOM_KIND_TREASURE -> "treasure"
                        else -> "normal"
                    }
                    _state.update { it.copy(roomIndex = p.room_index, roomKind = kind) }
                }
                val set = message.envelope.set_transports
                if (set != null && message.peerKey == _state.value.hostPeerKey) {
                    val mode = TransportMode.fromProto(set.mode) ?: return@collect
                    _state.update { it.copy(transportsSetByHost = mode != TransportMode.ALL) }
                    hostLostSinceMs = null
                    dittoService.setTransports(mode)
                }
            }
        }
        scope.launch {
            while (isActive) {
                delay(1_000)
                checkHostReachable()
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
        if (_state.value.code.length == 4) join()
    }

    private fun hello(): Envelope {
        val s = _state.value
        return Envelope(
            hello = Hello(
                player_id = playerId.toByteString(),
                hero_class = heroClassOf(s.classId),
                protocol_version = StreamHub.PROTOCOL_VERSION,
                portrait_id = s.portraitId,
            ),
        )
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
    fun cast(card: CardDef, monster: Int? = null, heroSlot: Int? = null) {
        val hub = hub ?: return
        val host = _state.value.hostPeerKey ?: return
        val castId = synchronized(pendingCasts) { nextCastId++ }
        val target = when {
            card.isAttack -> monster?.let { Target(monster_index = it) }
            else -> heroSlot?.let { Target(hero_slot = it) }
        }
        val envelope = Envelope(cast = Cast(cast_id = castId, card_id = card.wireId, target = target))
        if (hub.send(envelope, host, StreamTopic.CTRL)) pendingCasts[castId] = card
    }

    /** Answer the heal catch: [accuracy] 0..1 (1 = perfect timing). */
    fun answerCatch(success: Boolean, accuracy: Float) {
        val hub = hub ?: return
        val host = _state.value.hostPeerKey ?: return
        val pending = _state.value.pendingCatch ?: return
        hub.send(Envelope(catch_result = CatchResult(catch_id = pending.catchId, success = success, accuracy = accuracy.coerceIn(0f, 1f))), host, StreamTopic.CTRL)
        _state.update { it.copy(pendingCatch = null) }
    }

    /** Tap a potion in a Treasure room; the host gives it to the first tap it receives. */
    fun claimLoot(lootId: Int) {
        val hub = hub ?: return
        val host = _state.value.hostPeerKey ?: return
        hub.send(Envelope(item_claim = ItemClaim(item_id = lootId, tap_time_ms = System.currentTimeMillis())), host, StreamTopic.CTRL)
    }

    /** Power right now: last State plus the refill since (the host's number wins on the next State). */
    fun predictedPower(nowMs: Long = SystemClock.elapsedRealtime()): Double {
        val raid = _state.value.raid ?: return 0.0
        val elapsed = (nowMs - raid.receivedAtMs).coerceAtLeast(0) / 1000.0
        return minOf(balance.power.max.toDouble(), raid.powerTenths / 10.0 + elapsed * balance.power.refillPerSecond)
    }

    private fun onState(state: State) {
        val view = RaidView(
            monsters = state.monsters.mapIndexed { i, m ->
                MonsterView(i, m.id, m.hp_pct, elementOf(m.glow), m.frozen, m.poisoned, m.marked)
            },
            heroes = state.heroes.map { h ->
                HeroView(h.slot, classIdOf(h.hero_class), h.portrait_id, h.hp, h.max_hp, h.down_ms, h.shielded, h.guarded, h.taunting, h.name)
            },
            loot = state.loot.filter { !it.claimed }.map { l ->
                LootView(l.loot_id, l.item_id, balance.loot.firstOrNull { it.wireId == l.item_id }?.name ?: "Potion")
            },
            score = state.score,
            powerTenths = state.your_power_tenths,
            hand = state.hand,
            receivedAtMs = SystemClock.elapsedRealtime(),
        )
        _state.update { it.copy(raid = view) }
        autoPlayTick(view)
    }

    private var nextFeedbackId = 1_000_000

    private fun onHurt(hurt: Hurt) {
        val me = _state.value.mySlot
        val guarded = hurt.guard_slot > 0
        val text = when {
            hurt.dodged -> "Dodged!"
            hurt.blocked -> "Blocked!"
            guarded && hurt.guard_slot - 1 == me -> "You took a hit for a teammate: -${hurt.damage}"
            guarded -> "P${hurt.guard_slot} took the hit for you"
            hurt.knocked_down -> "Knocked down!"
            else -> "Hit! -${hurt.damage}"
        }
        val protected = hurt.dodged || hurt.blocked || (guarded && hurt.guard_slot - 1 != me)
        _state.update { it.copy(lastHurt = HurtFeedback(nextFeedbackId++, text, protected, hurt.knocked_down)) }
        buzz(if (hurt.knocked_down) 120 else 50)
    }

    private fun onCatchPrompt(prompt: CatchPrompt) {
        _state.update { it.copy(pendingCatch = PendingCatch(prompt.catch_id, prompt.from_slot, prompt.window_ms, SystemClock.elapsedRealtime())) }
        buzz(40)
    }

    private fun onHealed(healed: Healed) {
        val quality = when (healed.quality) {
            CatchQuality.CATCH_QUALITY_PERFECT -> " · PERFECT"
            CatchQuality.CATCH_QUALITY_MISSED -> " · missed"
            else -> ""
        }
        val text = if (healed.to_slot == _state.value.mySlot) "Healed +${healed.amount}$quality"
        else "Your heal on P${healed.to_slot + 1}: +${healed.amount}$quality"
        _state.update { it.copy(lastResult = CastFeedback(nextFeedbackId++, text, true, false)) }
    }

    private fun onItemAwarded(award: ItemAwarded) {
        val mine = award.player_id.toByteArray().contentEquals(playerId)
        val name = balance.loot.firstOrNull { it.wireId == award.item_type }?.name ?: "the potion"
        val text = if (mine) "You got $name! +50" else "Someone else grabbed $name"
        _state.update { it.copy(lastResult = CastFeedback(nextFeedbackId++, text, mine, false)) }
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
        val card = pendingCasts.remove(result.cast_id)
        val name = card?.name ?: "Cast"
        val text = when (result.outcome) {
            CastOutcome.CAST_OUTCOME_OK -> if (card != null && !card.isAttack) "$name!" else {
                val combos = result.combos.mapNotNull { comboTitle(it) }.joinToString(" ")
                "$name ${result.damage}" + (if (result.weakness) " · WEAKNESS ×3" else "") +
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
        _state.update { it.copy(lastResult = CastFeedback(result.cast_id, text, result.outcome == CastOutcome.CAST_OUTCOME_OK, result.combo)) }
    }

    private fun autoPlayTick(raid: RaidView) {
        if (!autoPlay || raid.monsters.isEmpty()) return
        val s = _state.value
        if (s.pendingCatch != null) { answerCatch(true, Random.nextFloat() * 0.5f + 0.5f); return }
        raid.loot.firstOrNull()?.let { if (Random.nextBoolean()) claimLoot(it.lootId) }
        val me = s.me ?: return
        if (me.down || raid.cleared) return
        val power = predictedPower()
        val hand = raid.hand.mapNotNull { balance.cardByWireId(it) }.filter { it.cost <= power }
        if (hand.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        val since = now - lastAutoCastMs
        if (since < 800) return
        val mates = s.teammates
        val hurt = mates.filter { !it.down }.minByOrNull { it.hpFraction }
        val living = raid.monsters.filter { it.alive }
        val pick: Triple<CardDef, Int?, Int?>? = when {
            mates.any { it.down } && hand.any { it.revive } -> Triple(hand.first { it.revive }, null, mates.first { it.down }.slot)
            hurt != null && hurt.hpFraction < 0.6f && hand.any { it.healCatch } -> Triple(hand.first { it.healCatch }, null, hurt.slot)
            raid.frozen && hand.any { it.isAttack && it.element == Element.PHYSICAL } ->
                Triple(hand.filter { it.isAttack && it.element == Element.PHYSICAL }.maxBy { it.damage }, raid.monster?.index, null)
            hand.any { c -> c.isAttack && c.element != null && living.any { it.glow == c.element } } -> {
                val c = hand.first { c -> c.isAttack && c.element != null && living.any { it.glow == c.element } }
                Triple(c, living.first { it.glow == c.element }.index, null)
            }
            me.hpFraction < 0.5f && hand.any { it.target == CardTarget.CASTER || it.target == CardTarget.ALLY_OR_SELF } ->
                Triple(hand.first { it.target == CardTarget.CASTER || it.target == CardTarget.ALLY_OR_SELF }, null, null)
            since > 3_000 && hand.any { it.target == CardTarget.ALLY && !it.revive } && mates.any { !it.down } ->
                Triple(hand.first { it.target == CardTarget.ALLY && !it.revive }, null, mates.first { !it.down }.slot)
            since > 2_500 && hand.any { it.isAttack } -> Triple(hand.filter { it.isAttack }.minBy { it.cost }, living.randomOrNull()?.index, null)
            else -> null
        }
        if (pick != null) {
            lastAutoCastMs = now
            cast(pick.first, pick.second, pick.third)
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

    fun join() {
        val ditto = ditto ?: return
        val code = _state.value.code
        if (code.length != 4) return
        prefs.edit().putString("lastJoinCode", code).apply()
        observer?.close()
        _state.update { it.copy(phase = Phase.LookingUp(code)) }
        try {
            observer = ditto.store.registerObserver(
                "SELECT * FROM tables WHERE _id.eventId = :eventId AND joinCode = :code AND status = 'open'",
                mapOf("eventId" to EVENT_ID, "code" to code),
            ) { result ->
                // Extract plain data inside the handler; the result closes when it returns (kotlin-sdk skill).
                try {
                    val best = result.items
                        .map { JSONObject(it.jsonString()) }
                        .filter { it.optString("hostPeerKey").isNotEmpty() }
                        .maxByOrNull { it.optString("updatedAt") }
                        ?.optString("hostPeerKey")
                    if (best != null) found(best, code)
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
        hub?.disconnect()
        _state.update {
            it.copy(hostPeerKey = null, phase = Phase.Idle, raid = null, roomIndex = null, lastResult = null,
                lastHurt = null, pendingCatch = null, transportsSetByHost = false)
        }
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

    private fun startAimLoop() {
        if (aimJob != null) return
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

        fun elementOf(e: com.ditto.runeraid.proto.Element): Element? = when (e) {
            com.ditto.runeraid.proto.Element.ELEMENT_PHYSICAL -> Element.PHYSICAL
            com.ditto.runeraid.proto.Element.ELEMENT_FIRE -> Element.FIRE
            com.ditto.runeraid.proto.Element.ELEMENT_ICE -> Element.ICE
            com.ditto.runeraid.proto.Element.ELEMENT_HOLY -> Element.HOLY
            com.ditto.runeraid.proto.Element.ELEMENT_POISON -> Element.POISON
            else -> null
        }
        private const val REVERT_AFTER_MS = 8_000L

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
