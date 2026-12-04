package com.ditto.runeraid.tournament

import com.ditto.runeraid.rules.ArenaBot
import com.ditto.runeraid.rules.ArenaRoom
import com.ditto.runeraid.rules.ArenaRoomEvent
import com.ditto.runeraid.rules.ArenaRoomResult
import com.ditto.runeraid.rules.ArenaRoomView
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CastStatus

/**
 * One host-run tournament match (phase 4 1v1, phase 7 2v2): an [ArenaRoom] plus the bots the host plays for bot entrants
 * (plan Decision 4). [classIds] per slot (2: slot 0 = side A; 4: slots 0–1 side A, 2–3 side B); [botSlots] the slots the
 * host plays; [startMs] is when play begins, after the countdown (the caller holds the countdown and calls nothing here
 * before it ends).
 *
 * A bot picks with the shared [ArenaBot] (one per bot slot, the phones' auto-play policy, on the room's own numbers,
 * [ArenaRoom.numbers]: `tournament`, and `twoVTwo` with four heroes, so it never picks a card the room would refuse) from its own [view] and casts
 * at [ArenaBot.target] (in 1v1 the same cast as before: an attack at the opponent), at most once every [BOT_CAST_MS] (the phones'
 * auto-play cadence, `ArenaClient.autoPlayTick`). Bots move in [tick], before the room's own tick. A cast from a phone
 * for a bot slot is refused (INVALID), so nobody can play a bot's hero; so is any cast before [startMs].
 */
class MatchRun @Throws(IllegalArgumentException::class) constructor(
    balance: Balance, classIds: List<String>, private val botSlots: Set<Int>, private val startMs: Long,
) {
    private val room = ArenaRoom(balance, classIds, startMs)
    private val bots: Map<Int, ArenaBot> = botSlots.filter { it in 0 until room.slots }.associateWith { ArenaBot(room.numbers) }
    /** Per bot slot: when it last picked a card (null: not yet, so it may cast at once). */
    private val lastBotCastMs = mutableMapOf<Int, Long>()

    val result: ArenaRoomResult? get() = room.result

    /**
     * A phone's cast for its seat; INVALID for a bot slot (the host plays bots) and before [startMs] (the countdown:
     * [ArenaRoom] would count it at its start, plan Review Focus 1), changing nothing.
     */
    fun cast(slot: Int, cardWireId: Int, targetSlot: Int, nowMs: Long): CastStatus {
        if (slot in botSlots || nowMs < startMs) return CastStatus.INVALID
        return room.cast(slot, cardWireId, targetSlot, nowMs)
    }

    /** Drives the bots (each at most every [BOT_CAST_MS], none before [startMs]), then [ArenaRoom.tick]. */
    fun tick(nowMs: Long) {
        if (room.result == null && nowMs >= startMs) {
            for ((slot, bot) in bots) {
                if (room.result != null) break
                val last = lastBotCastMs[slot]
                if (last != null && nowMs - last < BOT_CAST_MS) continue
                val v = room.view(slot, nowMs)
                if (v.heroes[slot].knockedOut) continue
                val card = bot.pick(v, slot) ?: continue
                val target = bot.target(v, slot, card) ?: continue
                lastBotCastMs[slot] = nowMs
                room.cast(slot, card, target, nowMs)
            }
        }
        room.tick(nowMs)
    }

    /**
     * Host FORFEIT of a live match (phase 6 Task 2): seat [slot] forfeits, the other side wins with FORFEIT and play stops
     * at once ([ArenaRoom.forfeit]; nothing changes once the match is over).
     */
    fun forfeit(slot: Int, nowMs: Long) {
        if (slot !in 0 until room.slots) return
        room.forfeit(room.teamOf(slot), nowMs)
    }

    /**
     * Phase 7 Task 4: host FORFEIT of a live match by [team] (0 = side A, 1 = side B; in 2v2 the whole team, never one
     * player): the other team wins with FORFEIT ([ArenaRoom.forfeit]). Nothing changes for a bad team or once it is over.
     */
    fun forfeitTeam(team: Int, nowMs: Long) {
        if (team !in 0..1) return
        room.forfeit(team, nowMs)
    }

    /** [team]'s HP share in per-mille, as TIME_HP compares it ([ArenaRoom.teamShare]); the host's live line shows it. */
    fun teamShare(team: Int): Int = room.teamShare(team)

    /** That slot's view: its own hand and power, the other heroes without ([ArenaRoom.view]). */
    fun view(slot: Int, nowMs: Long): ArenaRoomView = room.view(slot, nowMs)

    /** No hands, no power (the booth screen). */
    fun spectatorView(nowMs: Long): ArenaRoomView = room.spectatorView(nowMs)

    /** In order; empties the list (bots' casts included). */
    fun drainEvents(): List<ArenaRoomEvent> = room.drainEvents()

    companion object {
        /** One bot cast at most this often: the phones' auto-play cadence (plan Decision 4). */
        const val BOT_CAST_MS = 1_500L
    }
}
