package com.ditto.runeraid.bot

import com.ditto.runeraid.proto.Aim
import com.ditto.runeraid.proto.Cast
import com.ditto.runeraid.proto.CatchResult
import com.ditto.runeraid.proto.ContinueRoom
import com.ditto.runeraid.proto.Envelope
import com.ditto.runeraid.proto.ItemClaim
import com.ditto.runeraid.proto.Phase
import com.ditto.runeraid.proto.State
import com.ditto.runeraid.proto.Target
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.rules.HeroLife

/** Which stream topic an output goes on: rr_ctrl (reliable) or rr_live (Aim). */
enum class BotTopic { CTRL, LIVE }

/** One envelope the bot sends to the host, as the bytes a phone would send. */
class BotOutput(val topic: BotTopic, val bytes: ByteArray)

/**
 * One move as a finger would make it, for the bot phone's screen (the touch dot, the card lift).
 * Times are the bot's clock: the finger lands on the item at [startMs], the drag starts at [pressMs]
 * (the card lifts) and it lets go at [releaseMs] (the cast goes out). LOOT, CATCH and INTERRUPT are taps
 * ([pressMs] = [startMs]), and so is CONTINUE_ROOM (the results screen's CONTINUE; [wireId] = the room index).
 * [targetMonster] / [targetHero]: where the finger is going.
 */
data class BotGesture(
    val id: Int,
    val kind: Kind,
    /** A card's or potion's wire id; the loot id for LOOT; the catch id for CATCH. */
    val wireId: Int,
    val targetMonster: Int?,
    val targetHero: Int?,
    val startMs: Long,
    val pressMs: Long,
    val releaseMs: Long,
    val wobbleSeed: Int,
    /** CATCH: whether the tap lands in the gold zone (lower skills miss sometimes). */
    val hit: Boolean = true,
) {
    /** INTERRUPT: a tap on the phone's Interrupt button ([wireId] = `raid.interruptWireId`, [targetMonster] = the telegraphing monster). */
    enum class Kind { CARD, POTION, LOOT, CATCH, INTERRUPT, CONTINUE_ROOM }
}

/**
 * A bot player over raw envelopes (docs/superpowers/specs/2026-11-18-demo-bots-design.md): feed it
 * every envelope the host sends this seat ([onMessage]) and call [tick] often (20 Hz or more); send
 * what [tick] returns to the host on the given topic. It keeps its own picture of the room from
 * Welcome, PhaseChange, State, CastResult and CatchPrompt, decides with [BotBrain] after a
 * human-like reaction time, drags a card (Aim on rr_live) before casting, and has one move in
 * flight at a time. It plays only when seated (Welcome), in a room (PhaseChange ROOM), and up. On a
 * room's results (RoomResults) it takes Treasure potions (bot levels with `grabsLoot`, while its belt has room),
 * then taps CONTINUE after a reading time (`bots.skills.*.readMinMs..readMaxMs`), down or not, once per room.
 */
class BotPlayer(private val balance: Balance, val skill: BotSkill, val classId: String, seed: Long) {
    private val brain = BotBrain(balance, skill, classId, seed)

    /** Simulator only: see [BotBrain.ignoreRecovery]. */
    var ignoreRecovery: Boolean
        get() = brain.ignoreRecovery
        set(value) { brain.ignoreRecovery = value }
    private val bots = requireNotNull(balance.bots) { "balance.json has no bots block" }

    private var slot: Int? = null
    private var refused = false
    private var phase: Phase = Phase.PHASE_UNSPECIFIED
    private var state: State? = null
    private var stateAtMs = 0L
    private var catchId: Int? = null
    private var catchDeadlineMs = 0L
    /** This raid's difficulty (from PhaseChange; null until one is known, cleared after the raid). */
    private var difficulty: com.ditto.runeraid.rules.Difficulty? = null

    /** The move being acted out (reaction, drag), and when its last Aim went out. */
    private var plan: Planned? = null
    private var lastAimMs = -1_000_000L
    private var stopsToSend = 0
    /** One cast in flight: no new move until its CastResult (then a fresh State) or the timeout. */
    private var inFlightId: Int? = null
    private var inFlightAtMs = 0L
    /** After a cast: wait for a State with a tick of at least this (one the host built after applying it). */
    private var needFreshState = false
    private var freshTick = 0
    /** The newest State tick seen. */
    private var lastTick = 0

    private var nextCastId = 1 + brain.nextInt(0x3FFF_0000)
    private var nextGestureId = 1
    private var seq = 0
    private val recent = ArrayDeque<BotGesture>()

    /** Room results: the CONTINUE tap planned for room [continueRoom] (null = none), and the last room continued. */
    private var continueTap: BotGesture? = null
    private var continueRoom = -1
    private var continuedRoom = -1
    /** Between rooms: the room whose results are up (null = a room is being fought). Nothing but CONTINUE, a heal catch and Treasure potions then. */
    private var resultsRoom: Int? = null
    /** The room the last PhaseChange ROOM started: results for an earlier room are stale (they can arrive late). */
    private var roomPhaseIndex = 0

    /** [counter]: answers a telegraph (nothing else cuts in on it). */
    private class Planned(val move: BotMove, val gesture: BotGesture, val counter: Boolean = false)

    /** Recent gestures (the last few seconds), oldest first, for the screen. */
    val gestures: List<BotGesture> get() = recent.toList()

    /** Seated at [slot] (when the bot starts on a phone that is already at a table). */
    fun seated(slot: Int) {
        this.slot = slot
        refused = false
    }

    /** Back to nothing: not seated, no room, no move. */
    fun reset() {
        slot = null
        refused = false
        phase = Phase.PHASE_UNSPECIFIED
        clearRaid()
    }

    /**
     * The States in flight may predate the cast (State goes on rr_live, CastResult on rr_ctrl), so
     * wait for one two ticks newer than any seen now before deciding again.
     */
    private fun waitForFreshState() {
        needFreshState = true
        freshTick = lastTick + 2
    }

    private fun clearRaid() {
        brain.newRaid()
        resultsRoom = null
        roomPhaseIndex = 0
        continueTap = null
        continueRoom = -1
        continuedRoom = -1
        difficulty = null
        state = null
        lastTick = 0
        catchId = null
        if (plan != null) stopsToSend = 3
        plan = null
        inFlightId = null
        needFreshState = false
        recent.clear()
    }

    fun onMessage(bytes: ByteArray, nowMs: Long) {
        val e = try { Envelope.ADAPTER.decode(bytes) } catch (_: Exception) { return }
        e.welcome?.let {
            seated(it.slot)
            // A new session (the host may have restarted): its State ticks start over.
            lastTick = 0
            needFreshState = false
        }
        e.join_refused?.let { reset(); refused = true }
        e.phase?.let { p ->
            phase = p.phase
            // A new room: the last one's results are gone (a CONTINUE not sent yet would be late).
            if (p.phase == Phase.PHASE_ROOM && p.room_index > continueRoom) continueTap = null
            if (p.phase == Phase.PHASE_ROOM) {
                roomPhaseIndex = p.room_index
                if (resultsRoom?.let { p.room_index > it } == true) resultsRoom = null
            }
            if (p.phase == Phase.PHASE_LOBBY || p.phase == Phase.PHASE_RESULTS) clearRaid()
            else difficultyOf(p.difficulty)?.let { difficulty = it }
        }
        e.state?.let {
            // A State older than the newest one (rr_live is unordered) changes nothing.
            if (state != null && it.tick < lastTick) return@let
            state = it
            stateAtMs = nowMs
            lastTick = it.tick
            if (needFreshState && it.tick >= freshTick) needFreshState = false
        }
        e.cast_result?.let { r ->
            if (r.cast_id == inFlightId) {
                inFlightId = null
                waitForFreshState()
            }
        }
        e.room_results?.let { r -> onResults(r, nowMs) }
        e.catch_prompt?.let {
            catchId = it.catch_id
            catchDeadlineMs = nowMs + it.window_ms
        }
    }

    /** Plans one CONTINUE per room's results (none for the boss room's: VICTORY follows). */
    private fun onResults(r: com.ditto.runeraid.proto.RoomResults, nowMs: Long) {
        val my = slot ?: return
        if (r.room_index < roomPhaseIndex) return // that room's results are over: the next room has started
        if (r.last_room) { continueTap = null; return }
        // The host refuses every action between rooms: stop playing until the next room starts.
        if (resultsRoom == null || r.room_index > resultsRoom!!) resultsRoom = r.room_index
        if (r.heroes.firstOrNull { it.slot == my }?.continued == true) {
            // The host has it (perhaps from before a rejoin): nothing to send.
            continuedRoom = maxOf(continuedRoom, r.room_index)
            if (continueRoom == r.room_index) continueTap = null
            return
        }
        // Already sent (the host hadn't counted it yet when this went out), or already planned.
        if (r.room_index <= continuedRoom) return
        if (continueTap != null && continueRoom == r.room_index) return
        val at = nowMs + brain.readMs()
        val g = BotGesture(nextGestureId++, BotGesture.Kind.CONTINUE_ROOM, r.room_index, null, null, at, at, at + TAP_MS, brain.nextInt(1 shl 20))
        continueTap = g
        continueRoom = r.room_index
        recent.addLast(g)
        while (recent.size > 8) recent.removeFirst()
    }

    private val playing: Boolean
        get() = slot != null && !refused && phase != Phase.PHASE_LOBBY && phase != Phase.PHASE_RESULTS && state != null

    fun tick(nowMs: Long): List<BotOutput> {
        val out = mutableListOf<BotOutput>()
        recent.removeAll { it.releaseMs < nowMs - 4000 }
        if (stopsToSend > 0) { stopsToSend--; out += live(Envelope(aim = Aim(card_id = 0))) }
        continueTap?.let { g ->
            // Treasure first: CONTINUE waits while this bot still means to take a potion (or one is on its way),
            // but never past TREASURE_HOLD_MS after its reading time.
            val grabbing = playing && !treasureGivenUp(nowMs) &&
                (plan?.move is BotMove.Grab || needFreshState || view(nowMs)?.let { brain.wantsLoot(it) } == true)
            if (nowMs >= g.releaseMs && slot != null && !refused && !grabbing) {
                out += ctrl(Envelope(continue_room = ContinueRoom(room_index = g.wireId)))
                continuedRoom = maxOf(continuedRoom, g.wireId)
                continueTap = null
            }
        }
        if (!playing) { plan = null; return out }
        val view = view(nowMs) ?: return out
        val me = view.heroes.firstOrNull { it.slot == view.mySlot }
        if (me == null || me.life != HeroLife.UP) {
            if (plan != null) { cancelPlan(); out += live(Envelope(aim = Aim(card_id = 0))) }
            return out
        }
        // A heal to catch comes first: it interrupts a move not yet cast and doesn't wait for one in flight.
        val catching = view.catchId != null
        if (catching && plan != null && plan!!.move !is BotMove.Catch) {
            if (nowMs >= plan!!.gesture.pressMs) out += live(Envelope(aim = Aim(card_id = 0)))
            cancelPlan()
        }
        // Between rooms only a heal catch in flight is answered and Treasure potions taken; everything else waits for
        // the next room.
        val betweenRooms = resultsRoom != null
        if (betweenRooms && !catching) {
            plan?.let { p ->
                if (p.move is BotMove.Grab && !treasureGivenUp(nowMs)) return out + act(p, nowMs)
                if (nowMs >= p.gesture.pressMs) out += live(Envelope(aim = Aim(card_id = 0)))
                cancelPlan()
            }
            if (needFreshState || treasureGivenUp(nowMs)) return out
            val grab = brain.resultsMove(view)
            if (grab != BotMove.Wait) plan = plan(grab, view, nowMs)
            return out
        }
        // A telegraph cuts in on a move not yet made (the finger lifts off the card).
        plan?.let { p ->
            if (!p.counter && p.move !is BotMove.Catch && !catching) {
                val c = brain.counter(view)
                if (c != null) {
                    if (nowMs >= p.gesture.pressMs) out += live(Envelope(aim = Aim(card_id = 0)))
                    cancelPlan()
                    // Wait: the brain is saving power for the counter, so the card isn't played.
                    if (c != BotMove.Wait) plan = plan(c, view, nowMs, counter = true)
                }
            }
        }
        plan?.let { return out + act(it, nowMs) }

        if (inFlightId != null && nowMs - inFlightAtMs >= bots.inFlightTimeoutMs) { inFlightId = null; waitForFreshState() }
        if (!catching && (inFlightId != null || needFreshState)) return out
        val move = brain.decide(view)
        if (betweenRooms && move !is BotMove.Catch) return out
        if (move != BotMove.Wait) plan = plan(move, view, nowMs, counter = brain.lastWasCounter)
        return out
    }

    /**
     * The results' grabbing time is over: [TREASURE_HOLD_MS] past the planned CONTINUE (or CONTINUE already went).
     * No more grabs this results screen, and CONTINUE no longer waits for them.
     */
    private fun treasureGivenUp(nowMs: Long): Boolean {
        val r = resultsRoom ?: return false
        if (continuedRoom >= r) return true
        val g = continueTap?.takeIf { continueRoom == r } ?: return false
        return nowMs >= g.releaseMs + TREASURE_HOLD_MS
    }

    private fun cancelPlan() {
        plan?.let { p -> recent.removeAll { it.id == p.gesture.id } }
        plan = null
    }

    /** Lays out the finger's timeline for [move]: a reaction, then a press and a drag (or a tap). */
    private fun plan(move: BotMove, view: BotView, nowMs: Long, counter: Boolean = false): Planned {
        val start = nowMs + brain.reactionMs()
        val wobble = brain.nextInt(1 shl 20)
        val g = when (move) {
            is BotMove.CastCard -> {
                val card = balance.cardByWireId(move.cardWireId)
                val monster = move.monster ?: if (card?.isAttack == true) view.monsters.firstOrNull { it.alive }?.index else null
                val hero = move.heroSlot ?: if (card?.isAttack == true) null else view.mySlot
                val press = start + PRESS_MS
                BotGesture(nextGestureId++, BotGesture.Kind.CARD, move.cardWireId, monster, hero, start, press, press + brain.dragMs(), wobble)
            }
            is BotMove.UseItem -> {
                val press = start + PRESS_MS
                BotGesture(nextGestureId++, BotGesture.Kind.POTION, move.itemWireId, null, move.heroSlot ?: view.mySlot, start, press, press + brain.dragMs(), wobble)
            }
            is BotMove.Grab -> BotGesture(nextGestureId++, BotGesture.Kind.LOOT, move.lootId, null, null, start, start, start + TAP_MS, wobble)
            is BotMove.Catch -> {
                // Reaction, but always inside the window.
                val at = minOf(start, view.catchDeadlineMs - 2 * TAP_MS).coerceAtLeast(nowMs)
                BotGesture(nextGestureId++, BotGesture.Kind.CATCH, view.catchId ?: 0, null, view.mySlot, at, at, at + TAP_MS, wobble, hit = move.success)
            }
            is BotMove.Interrupt -> BotGesture(nextGestureId++, BotGesture.Kind.INTERRUPT, balance.raid.interruptWireId, move.monster, null,
                start, start, start + TAP_MS, wobble)
            BotMove.Wait -> error("no plan for Wait")
        }
        recent.addLast(g)
        while (recent.size > 8) recent.removeFirst()
        return Planned(move, g, counter)
    }

    /** What the planned move sends at [nowMs]: Aim frames during the drag, then the move itself. */
    private fun act(p: Planned, nowMs: Long): List<BotOutput> {
        val g = p.gesture
        val out = mutableListOf<BotOutput>()
        val dragging = g.kind == BotGesture.Kind.CARD || g.kind == BotGesture.Kind.POTION
        if (nowMs < g.releaseMs) {
            if (dragging && nowMs >= g.pressMs && nowMs - lastAimMs >= bots.aimEveryMs) {
                lastAimMs = nowMs
                val (x, y) = aimPoint(g, nowMs)
                out += live(Envelope(aim = Aim(card_id = g.wireId, x = x, y = y)))
            }
            return out
        }
        plan = null
        when (val m = p.move) {
            is BotMove.CastCard -> {
                val target = when {
                    m.monster != null -> Target(monster_index = m.monster)
                    m.heroSlot != null -> Target(hero_slot = m.heroSlot)
                    else -> null
                }
                out += live(Envelope(aim = Aim(card_id = 0)))
                stopsToSend = 2
                out += sendCast(Cast(cast_id = nextCastId++, card_id = m.cardWireId, target = target), nowMs)
            }
            is BotMove.UseItem -> {
                out += live(Envelope(aim = Aim(card_id = 0)))
                stopsToSend = 2
                val target = m.heroSlot?.takeIf { it != slot }?.let { Target(hero_slot = it) }
                out += sendCast(Cast(cast_id = nextCastId++, card_id = m.itemWireId, target = target), nowMs)
            }
            is BotMove.Interrupt -> {
                out += sendCast(Cast(cast_id = nextCastId++, card_id = balance.raid.interruptWireId, target = Target(monster_index = m.monster)), nowMs)
            }
            is BotMove.Grab -> {
                out += ctrl(Envelope(item_claim = ItemClaim(item_id = m.lootId, tap_time_ms = nowMs)))
                // The States in flight still show the potion on the floor: don't tap it again.
                waitForFreshState()
            }
            is BotMove.Catch -> {
                val id = catchId
                if (id != null && nowMs < catchDeadlineMs) {
                    out += ctrl(Envelope(catch_result = CatchResult(catch_id = id, success = m.success, accuracy = m.accuracy)))
                }
                catchId = null
            }
            BotMove.Wait -> {}
        }
        return out
    }

    private fun sendCast(cast: Cast, nowMs: Long): BotOutput {
        inFlightId = cast.cast_id
        inFlightAtMs = nowMs
        return ctrl(Envelope(cast = cast))
    }

    /**
     * The drag point as a phone would report it (Aim.x, Aim.y in 0..1 of the phone's screen): from
     * the card in the hand (bottom) up to the monster row (top) or the party strip (middle), with a
     * slight wobble.
     */
    private fun aimPoint(g: BotGesture, nowMs: Long): Pair<Float, Float> {
        val s = state
        val handIndex = s?.hand?.indexOf(g.wireId)?.takeIf { it >= 0 } ?: 0
        val fromX = (handIndex + 0.5f) / maxOf(1, s?.hand?.size ?: 4)
        val fromY = 0.9f
        val (toX, toY) = when {
            g.targetMonster != null -> (g.targetMonster + 0.5f) / maxOf(1, s?.monsters?.size ?: 1) to 0.25f
            g.targetHero != null -> (g.targetHero + 0.5f) / maxOf(1, s?.heroes?.size ?: 1) to 0.55f
            else -> 0.5f to 0.3f
        }
        val t = ((nowMs - g.pressMs).toFloat() / maxOf(1L, g.releaseMs - g.pressMs)).coerceIn(0f, 1f)
        val wob = wobble(g.wobbleSeed, t)
        return (fromX + (toX - fromX) * t + wob).coerceIn(0f, 1f) to (fromY + (toY - fromY) * t).coerceIn(0f, 1f)
    }

    private fun view(nowMs: Long): BotView? {
        val s = state ?: return null
        val my = slot ?: return null
        val elapsed = (nowMs - stateAtMs).coerceAtLeast(0)
        val power = minOf(balance.power.max * 1000, s.your_power_tenths * 100 + (elapsed * balance.power.refillPerSecond).toInt())
        return BotView(
            nowMs = nowMs,
            mySlot = my,
            monsters = s.monsters.mapIndexed { i, m ->
                val winding = m.ability != 0
                BotMonster(i, alive = m.hp_pct > 0, hpPct = m.hp_pct, glow = elementOf(m.glow), frozen = m.frozen, poisoned = m.poisoned, marked = m.marked,
                    abilityWireId = m.ability.takeIf { winding },
                    // The countdown as of now (it doesn't run while the monster is frozen).
                    abilityMsLeft = if (!winding) 0 else (m.ability_ms - if (m.frozen) 0 else elapsed).coerceAtLeast(0),
                    abilityTarget = if (!winding) null else m.ability_target - 1,
                    boss = m.boss,
                    abilityDamage = if (!winding) 0 else expectedDamage(m.ability, s.enraged, s.heroes, m.ability_target - 1, runProfile(s)),
                    wireId = m.id)
            },
            heroes = s.heroes.map { h ->
                BotHero(h.slot, h.hp, h.max_hp, lifeOf(h.life), h.away, shielded = h.shielded, taunting = h.taunting, guarded = h.guarded)
            },
            hand = s.hand,
            powerMilli = power,
            belt = s.belt,
            loot = s.loot.filter { !it.claimed }.map { it.loot_id },
            catchId = catchId?.takeIf { nowMs < catchDeadlineMs },
            catchDeadlineMs = catchDeadlineMs,
            interruptReady = s.interrupt_ready,
            lethalSignatures = runProfile(s)?.lethalSignature == true,
        )
    }

    /**
     * The run's numbers: a hidden run's (Ditto Office) when its boss is in the room (PhaseChange carries only the
     * table's difficulty), else the difficulty's; null while the difficulty is unknown.
     */
    private fun runProfile(s: com.ditto.runeraid.proto.State): com.ditto.runeraid.rules.DifficultyProfile? =
        s.monsters.firstNotNullOfOrNull { balance.specialRunForBoss(it.id) } ?: difficulty?.let { balance.difficulties[it] }

    /**
     * What [abilityWireId] would deal its target uncountered, as the host computes it: the ability's damage
     * × the difficulty's damage % (× enrage), and a lethal signature at least the target's max HP. For a
     * slam (target -1), this hero's own. 0 while the difficulty is unknown.
     */
    private fun expectedDamage(abilityWireId: Int, enraged: Boolean, heroes: List<com.ditto.runeraid.proto.HeroState>, targetSlot: Int,
                               profile: com.ditto.runeraid.rules.DifficultyProfile?): Int {
        val ability = balance.ability(abilityWireId) ?: return 0
        if (profile == null) return 0
        val target = heroes.firstOrNull { it.slot == (if (targetSlot < 0) slot else targetSlot) }
        return com.ditto.runeraid.rules.Abilities.damage(ability, profile, enraged, target?.max_hp ?: 0)
    }

    private fun live(e: Envelope) = BotOutput(BotTopic.LIVE, Envelope.ADAPTER.encode(e.copy(seq = ++seq, slot = slot ?: 0)))
    private fun ctrl(e: Envelope) = BotOutput(BotTopic.CTRL, Envelope.ADAPTER.encode(e.copy(seq = ++seq, slot = slot ?: 0)))

    companion object {
        /** From the finger landing on a card to the card lifting. */
        const val PRESS_MS = 90L
        /** A tap (loot, catch). */
        const val TAP_MS = 90L
        /**
         * Treasure on the results screen: CONTINUE waits for the bot's grabs at most this long after its reading time,
         * then goes anyway (a grab the host refused for a reason the bot can't see, or States that never confirm it,
         * must not hold a bot table on the results screen).
         */
        const val TREASURE_HOLD_MS = 8_000L

        /** A small sideways wobble along the drag (0 at both ends), in screen fractions. */
        fun wobble(seed: Int, t: Float): Float {
            val phase = (seed % 628) / 100f
            return (kotlin.math.sin(t * 9.4f + phase) * 0.02f * kotlin.math.sin(t * kotlin.math.PI.toFloat()))
        }

        private fun elementOf(e: com.ditto.runeraid.proto.Element): Element? = when (e) {
            com.ditto.runeraid.proto.Element.ELEMENT_PHYSICAL -> Element.PHYSICAL
            com.ditto.runeraid.proto.Element.ELEMENT_FIRE -> Element.FIRE
            com.ditto.runeraid.proto.Element.ELEMENT_ICE -> Element.ICE
            com.ditto.runeraid.proto.Element.ELEMENT_HOLY -> Element.HOLY
            com.ditto.runeraid.proto.Element.ELEMENT_POISON -> Element.POISON
            else -> null
        }

        private fun difficultyOf(d: com.ditto.runeraid.proto.Difficulty): com.ditto.runeraid.rules.Difficulty? = when (d) {
            com.ditto.runeraid.proto.Difficulty.DIFFICULTY_EASY -> com.ditto.runeraid.rules.Difficulty.EASY
            com.ditto.runeraid.proto.Difficulty.DIFFICULTY_NORMAL -> com.ditto.runeraid.rules.Difficulty.NORMAL
            com.ditto.runeraid.proto.Difficulty.DIFFICULTY_HARD -> com.ditto.runeraid.rules.Difficulty.HARD
            else -> null
        }

        private fun lifeOf(l: com.ditto.runeraid.proto.HeroLife): HeroLife = when (l) {
            com.ditto.runeraid.proto.HeroLife.HERO_LIFE_UNCONSCIOUS -> HeroLife.UNCONSCIOUS
            com.ditto.runeraid.proto.HeroLife.HERO_LIFE_DEAD -> HeroLife.DEAD
            else -> HeroLife.UP
        }
    }
}
