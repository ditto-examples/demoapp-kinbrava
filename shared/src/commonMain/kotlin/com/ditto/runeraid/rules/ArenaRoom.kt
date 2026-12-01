package com.ditto.runeraid.rules

/** What happened in an [ArenaRoom], in order ([ArenaRoom.drainEvents]). */
sealed class ArenaRoomEvent {
    data class SelfCast(val slot: Int, val cardWireId: Int) : ArenaRoomEvent()
    data class Hit(val casterSlot: Int, val targetSlot: Int, val cardWireId: Int, val damage: Int, val weakness: Boolean,
                   val blocked: Boolean, val reflected: Int, val knockedOut: Boolean) : ArenaRoomEvent()
    data class Poison(val slot: Int, val damage: Int) : ArenaRoomEvent()
    data class KnockedOut(val slot: Int, val atMs: Long) : ArenaRoomEvent()
    data class Finished(val result: ArenaRoomResult) : ArenaRoomEvent()
}

enum class ArenaRoomEnd { KNOCKOUT, TIME_HP, TIME_DAMAGE, REPLAY, FORFEIT }

/** winnerTeam null = no winner (REPLAY). Lists are per slot; damageDealt counts hits and the poison that slot applied. */
data class ArenaRoomResult(val winnerTeam: Int?, val how: ArenaRoomEnd, val hpPerMille: List<Int>, val damageDealt: List<Int>, val endedAtMs: Long)

/** heroes per slot. In view(slot) only that slot keeps hand and powerMilli; the others have hand = emptyList(), powerMilli = 0. */
data class ArenaRoomView(val heroes: List<ArenaHeroView>, val remainingMs: Long, val result: ArenaRoomResult?)

/**
 * The host-run PvP match (tournament): every [ArenaHero] on one clock, the host's, driven the way [RaidRoom]
 * drives a raid. A hit is the phones' three steps in one go: the caster's [ArenaHero.prepareCast], the target's
 * [ArenaHero.receiveHit] (multiplier 1), the caster's [ArenaHero.recordHit].
 *
 * Numbers: [fileBalance] with its `tournament` overrides applied ([Balance.forTournament]); the phones' Arena keeps today's.
 * classIds per slot; this phase requires exactly 2 (slot 0 = team 0, slot 1 = team 1). startMs: when the countdown ended.
 *
 * The end (spec "No draws"), checked in [tick] and after every cast: a team with every hero knocked out loses
 * (KNOCKOUT); at startMs + matchMs the higher team HP share wins (TIME_HP), then more damage dealt (TIME_DAMAGE; hits
 * plus poison ticks, each tick credited to the hero who applied that poison),
 * else REPLAY; [forfeit] gives the other team the win (FORFEIT). After the end nothing changes: casts are INVALID,
 * [tick] and [forfeit] do nothing, views show the end, and [ArenaRoomEvent.Finished] is emitted once.
 *
 * Time never goes back: every call's nowMs below the largest seen (at least startMs) counts as that largest.
 */
class ArenaRoom @Throws(IllegalArgumentException::class) constructor(fileBalance: Balance, classIds: List<String>, private val startMs: Long) {
    /** The tournament's numbers: balance.json `tournament` applied here, so no caller can forget it ([Balance.forTournament]). */
    private val balance: Balance = fileBalance.forTournament()

    init {
        require(classIds.size == 2) { "2v2 comes in phase 7" }
    }

    private val heroes: List<ArenaHero> = classIds.map { ArenaHero(balance, it, startMs) }
    private val koReported = BooleanArray(classIds.size)
    /** Per poisoned slot: who applied its current poison (-1 none). Poison is damage dealt (user decision 2026-11-26). */
    private val poisonedBy = IntArray(classIds.size) { -1 }
    /** Per slot: poison damage its poisons dealt, on top of [ArenaHero.damageDealt]. */
    private val poisonDealt = IntArray(classIds.size)
    private val events = mutableListOf<ArenaRoomEvent>()
    private val endMs = startMs + balance.arena.matchMs
    private var lastNowMs = startMs

    val slots: Int = heroes.size

    /** slot < slots / 2 -> team 0, else team 1 (ready for 2v2). */
    fun teamOf(slot: Int): Int = if (slot < slots / 2) 0 else 1

    var result: ArenaRoomResult? = null
        private set

    /**
     * A refused cast (INVALID, NO_TARGET, NO_POWER) changes nothing and emits no event: the target is checked
     * before [ArenaHero.prepareCast], which is the only step that spends power.
     */
    fun cast(slot: Int, cardWireId: Int, targetSlot: Int, nowMs: Long): CastStatus {
        tick(nowMs)
        if (result != null) return CastStatus.INVALID
        val now = lastNowMs
        if (slot !in 0 until slots) return CastStatus.INVALID
        val caster = heroes[slot]
        if (caster.sendsToOpponent(cardWireId)) {
            if (targetSlot !in 0 until slots || teamOf(targetSlot) == teamOf(slot) || heroes[targetSlot].knockedOut) {
                return CastStatus.NO_TARGET
            }
            val status = caster.prepareCast(cardWireId, now)
            if (status != CastStatus.OK) return status
            val out = heroes[targetSlot].receiveHit(cardWireId, 1f, now)
            // receiveHit poisons a target the hit didn't knock out (blocked hits don't poison): the new poison is mine.
            if (!out.blocked && !out.knockedOut && (balance.cardByWireId(cardWireId)?.poisonPerTick ?: 0) > 0) poisonedBy[targetSlot] = slot
            caster.recordHit(cardWireId, out.damage, out.weakness, out.reflected, now)
            events += ArenaRoomEvent.Hit(slot, targetSlot, cardWireId, out.damage, out.weakness, out.blocked, out.reflected, out.knockedOut)
            reportKnockout(targetSlot, now)
            reportKnockout(slot, now)
            // The target's team down wins it for the caster's, even if the reflected share downed the caster too:
            // the target went down first. Only the caster's team down (reflected share): the target's team wins.
            val targetTeam = teamOf(targetSlot)
            when {
                teamDown(targetTeam) -> finish(teamOf(slot), ArenaRoomEnd.KNOCKOUT, now)
                teamDown(teamOf(slot)) -> finish(targetTeam, ArenaRoomEnd.KNOCKOUT, now)
            }
            return status
        }
        val status = caster.prepareCast(cardWireId, now)
        if (status != CastStatus.OK) return status
        events += ArenaRoomEvent.SelfCast(slot, cardWireId)
        return status
    }

    /**
     * Lands due poison ticks on every hero, in slot order (no later than the time limit), then checks the end.
     * Two teams down in one tick: the events don't tell which went first, so the damage comparison decides.
     */
    fun tick(nowMs: Long) {
        val now = clamp(nowMs)
        if (result != null) return
        val at = minOf(now, endMs)
        for (slot in 0 until slots) {
            val dealt = heroes[slot].tick(at)
            if (dealt > 0) {
                events += ArenaRoomEvent.Poison(slot, dealt)
                poisonedBy[slot].takeIf { it >= 0 }?.let { poisonDealt[it] += dealt }
            }
            reportKnockout(slot, at)
        }
        val down = (0..1).filter { teamDown(it) }
        when {
            down.size == 2 -> finishOnDamage(at)
            down.size == 1 -> finish(1 - down[0], ArenaRoomEnd.KNOCKOUT, at)
            now >= endMs -> {
                val share0 = teamShare(0); val share1 = teamShare(1)
                if (share0 != share1) finish(if (share0 > share1) 0 else 1, ArenaRoomEnd.TIME_HP, endMs) else finishOnDamage(endMs)
            }
        }
    }

    /** After the end: the heroes as they were at [ArenaRoomResult.endedAtMs], with that time's remainingMs. */
    fun view(slot: Int, nowMs: Long): ArenaRoomView {
        tick(nowMs)
        val at = result?.endedAtMs ?: lastNowMs
        return ArenaRoomView(
            heroes = heroes.mapIndexed { i, h -> h.view(at).let { v -> if (i == slot) v else v.copy(hand = emptyList(), powerMilli = 0) } },
            remainingMs = remainingMs(at),
            result = result,
        )
    }

    /** No hands, no power. */
    fun spectatorView(nowMs: Long): ArenaRoomView = view(-1, nowMs)

    /** In order; empties the list. */
    fun drainEvents(): List<ArenaRoomEvent> {
        val out = events.toList()
        events.clear()
        return out
    }

    /** Host FORFEIT: the other team wins, how = FORFEIT. */
    fun forfeit(team: Int, nowMs: Long) {
        tick(nowMs)                       // due poison or the time limit may end the match first
        if (result != null || team !in 0..1) return
        finish(1 - team, ArenaRoomEnd.FORFEIT, lastNowMs)
    }

    private fun remainingMs(nowMs: Long): Long = (startMs + balance.arena.matchMs - nowMs).coerceAtLeast(0L)

    private fun clamp(nowMs: Long): Long {
        if (nowMs > lastNowMs) lastNowMs = nowMs
        return lastNowMs
    }

    private fun teamSlots(team: Int): List<Int> = (0 until slots).filter { teamOf(it) == team }

    private fun teamDown(team: Int): Boolean = teamSlots(team).all { heroes[it].knockedOut }

    /** sum(hp) * 1000 / sum(maxHp). */
    private fun teamShare(team: Int): Int {
        val s = teamSlots(team)
        return s.sumOf { heroes[it].hp } * 1000 / s.sumOf { heroes[it].maxHp }
    }

    /** Hits plus the poison this slot applied ([ArenaRoomResult.damageDealt]). */
    private fun dealtBy(slot: Int): Int = heroes[slot].damageDealt + poisonDealt[slot]

    private fun teamDamage(team: Int): Int = teamSlots(team).sumOf { dealtBy(it) }

    /** More damage dealt wins (TIME_DAMAGE); still equal: REPLAY. */
    private fun finishOnDamage(atMs: Long) {
        val d0 = teamDamage(0); val d1 = teamDamage(1)
        if (d0 != d1) finish(if (d0 > d1) 0 else 1, ArenaRoomEnd.TIME_DAMAGE, atMs) else finish(null, ArenaRoomEnd.REPLAY, atMs)
    }

    private fun finish(winnerTeam: Int?, how: ArenaRoomEnd, atMs: Long) {
        if (result != null) return
        val r = ArenaRoomResult(
            winnerTeam, how,
            hpPerMille = heroes.map { it.hp * 1000 / it.maxHp },
            damageDealt = heroes.indices.map { dealtBy(it) },
            endedAtMs = atMs,
        )
        result = r
        events += ArenaRoomEvent.Finished(r)
    }

    private fun reportKnockout(slot: Int, nowMs: Long) {
        if (heroes[slot].knockedOut && !koReported[slot]) {
            koReported[slot] = true
            events += ArenaRoomEvent.KnockedOut(slot, nowMs)
        }
    }
}
