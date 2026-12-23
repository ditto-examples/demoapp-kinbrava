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
    private val native = NativeRaidBot(balance.nativeJsonBytes, skill.ordinal, classId, seed, false, true)
    var ignoreRecovery = false
        set(value) {
            native.call(BotOp.IGNORE_RECOVERY, a = value.word())
            field = value
        }

    val gestures: List<BotGesture> get() {
        val data = native.call(BotOp.GESTURES)
        return List(data.size / 10) { i ->
            val j = i * 10
            BotGesture(data[j].toInt(), BotGesture.Kind.entries[data[j + 1].toInt()], data[j + 2].toInt(),
                data[j + 3].slotOrNull(), data[j + 4].slotOrNull(), data[j + 5], data[j + 6], data[j + 7],
                data[j + 8].toInt(), data[j + 9] != 0L)
        }
    }

    fun seated(slot: Int) { native.call(BotOp.SEATED, a = slot.toLong()) }
    fun reset() { native.call(BotOp.RESET_PLAYER) }

    fun onMessage(bytes: ByteArray, nowMs: Long) {
        val msg = try { Envelope.ADAPTER.decode(bytes) } catch (_: Exception) { return }
        msg.welcome?.let { native.call(BotOp.WELCOME, nowMs, it.slot.toLong()) }
        msg.join_refused?.let { native.call(BotOp.REFUSED, nowMs) }
        msg.phase?.let { native.call(BotOp.PHASE, nowMs, it.phase.value.toLong(), it.room_index.toLong(), it.difficulty.value.toLong()) }
        msg.state?.let { native.call(BotOp.STATE, nowMs, it.tick.toLong(), it.enraged.word(), fields = snapshot(it)) }
        msg.cast_result?.let { native.call(BotOp.ACK, nowMs, it.cast_id.toLong()) }
        msg.room_results?.let { room ->
            val ready = room.heroes.filter { it.continued }.map { it.slot.toLong() }.toLongArray()
            native.call(BotOp.RESULTS, nowMs, room.room_index.toLong(), room.last_room.word(), fields = ready)
        }
        msg.catch_prompt?.let { native.call(BotOp.CATCH, nowMs, it.catch_id.toLong(), it.window_ms.toLong()) }
    }

    private fun snapshot(state: State): LongArray = BotView(
        nowMs = 0, mySlot = -1, hand = state.hand, belt = state.belt, loot = state.loot.filter { !it.claimed }.map { it.loot_id },
        powerMilli = state.your_power_tenths * 100, catchId = null, catchDeadlineMs = 0, interruptReady = state.interrupt_ready,
        monsters = state.monsters.mapIndexed { i, m ->
            BotMonster(i, m.hp_pct > 0, m.hp_pct, elementOf(m.glow), m.frozen, m.poisoned, m.marked,
                m.ability, m.ability_ms.toLong(), m.ability_target - 1, m.boss, wireId = m.id, setups = m.setups)
        },
        heroes = state.heroes.map { h -> BotHero(h.slot, h.hp, h.max_hp, lifeOf(h.life), h.away, h.shielded, h.taunting, h.guarded, h.regen_ticks) },
    ).fields()

    fun tick(nowMs: Long): List<BotOutput> {
        val data = native.call(BotOp.TICK, nowMs)
        return List(data.size / 7) { index ->
            val i = index * 7
            val id = data[i + 3].toInt()
            val a = data[i + 4]
            val b = data[i + 5]
            val c = data[i + 6]
            val message = when (data[i].toInt()) {
                0 -> Envelope(aim = Aim(card_id = id, x = Float.fromBits(a.toInt()), y = Float.fromBits(b.toInt())))
                1 -> Envelope(cast = Cast(cast_id = id, card_id = a.toInt(), target = when {
                    b >= 0 -> Target(monster_index = b.toInt())
                    c >= 0 -> Target(hero_slot = c.toInt())
                    else -> null
                }))
                2 -> Envelope(item_claim = ItemClaim(item_id = id, tap_time_ms = a))
                3 -> Envelope(catch_result = CatchResult(catch_id = id, success = a != 0L, accuracy = Float.fromBits(b.toInt())))
                4 -> Envelope(continue_room = ContinueRoom(room_index = id))
                else -> error("Unknown Raid bot output")
            }.copy(seq = data[i + 1].toInt(), slot = data[i + 2].toInt())
            BotOutput(if (message.aim != null) BotTopic.LIVE else BotTopic.CTRL, Envelope.ADAPTER.encode(message))
        }
    }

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
        fun wobble(seed: Int, t: Float): Float = NativeRaidBots.wobble(seed, t)

        private fun elementOf(e: com.ditto.runeraid.proto.Element): Element? = when (e) {
            com.ditto.runeraid.proto.Element.ELEMENT_PHYSICAL -> Element.PHYSICAL
            com.ditto.runeraid.proto.Element.ELEMENT_FIRE -> Element.FIRE
            com.ditto.runeraid.proto.Element.ELEMENT_ICE -> Element.ICE
            com.ditto.runeraid.proto.Element.ELEMENT_HOLY -> Element.HOLY
            com.ditto.runeraid.proto.Element.ELEMENT_POISON -> Element.POISON
            com.ditto.runeraid.proto.Element.ELEMENT_NATURE -> Element.NATURE
            com.ditto.runeraid.proto.Element.ELEMENT_SHADOW -> Element.SHADOW
            else -> null
        }

        private fun lifeOf(l: com.ditto.runeraid.proto.HeroLife): HeroLife = when (l) {
            com.ditto.runeraid.proto.HeroLife.HERO_LIFE_UNCONSCIOUS -> HeroLife.UNCONSCIOUS
            com.ditto.runeraid.proto.HeroLife.HERO_LIFE_DEAD -> HeroLife.DEAD
            else -> HeroLife.UP
        }
    }
}
