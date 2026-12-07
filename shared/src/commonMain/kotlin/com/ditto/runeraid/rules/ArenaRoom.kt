package com.ditto.runeraid.rules

/** What happened in an [ArenaRoom], in order ([ArenaRoom.drainEvents]). */
sealed class ArenaRoomEvent {
    data class SelfCast(val slot: Int, val cardWireId: Int) : ArenaRoomEvent()
    /**
     * [targetSlot] is the hero who took the hit (lost HP), [aimedSlot] the hero the caster aimed at: they differ only for
     * a guarded hit, where the target is the guard (Guard Ally) and the aimed hero its partner.
     */
    data class Hit(val casterSlot: Int, val targetSlot: Int, val aimedSlot: Int, val cardWireId: Int, val damage: Int, val weakness: Boolean,
                   val blocked: Boolean, val reflected: Int, val knockedOut: Boolean) : ArenaRoomEvent()
    /**
     * 2v2: a partner card landed on [targetSlot] (the caster's partner): [healed] HP gained (Heal, Revive, Holy Nova's
     * party heal), [power] whole points gained after the bar's cap (Mana Gift; rounded to the nearest point), [revived], [shielded] (Divine Shield), [guarded] (Guard Ally).
     */
    data class Assist(val casterSlot: Int, val targetSlot: Int, val cardWireId: Int, val healed: Int, val power: Int,
                      val revived: Boolean, val shielded: Boolean, val guarded: Boolean) : ArenaRoomEvent()
    data class Poison(val slot: Int, val damage: Int) : ArenaRoomEvent()
    data class KnockedOut(val slot: Int, val atMs: Long) : ArenaRoomEvent()
    data class Finished(val result: ArenaRoomResult) : ArenaRoomEvent()
}

enum class ArenaRoomEnd { KNOCKOUT, TIME_HP, TIME_DAMAGE, REPLAY, FORFEIT }

/** winnerTeam null = no winner (REPLAY). Lists are per slot; damageDealt counts hits and the poison that slot applied. */
data class ArenaRoomResult(val winnerTeam: Int?, val how: ArenaRoomEnd, val hpPerMille: List<Int>, val damageDealt: List<Int>, val endedAtMs: Long)

/**
 * heroes per slot. In view(slot) only that slot keeps its hand; it and its 2v2 partner keep powerMilli (Mana Gift reads
 * it); the others have hand = emptyList(), powerMilli = 0.
 */
data class ArenaRoomView(val heroes: List<ArenaHeroView>, val remainingMs: Long, val result: ArenaRoomResult?)

/**
 * The host-run PvP match (tournament): every [ArenaHero] on one clock, the host's, driven the way [RaidRoom]
 * drives a raid. A hit is the phones' three steps in one go: the caster's [ArenaHero.prepareCast], the target's
 * [ArenaHero.receiveHit] (multiplier 1), the caster's [ArenaHero.recordHit].
 *
 * classIds per slot, 2 (1v1: slot 0 = team 0, slot 1 = team 1) or 4 (2v2: slots 0–1 team 0, slots 2–3 team 1; the
 * partner is the other slot of my team, [partnerOf]). startMs: when the countdown ended.
 *
 * Numbers: 1v1 plays [fileBalance] with its `tournament` overrides ([Balance.forTournament]) and each class's `arenaDeck`;
 * 2v2 adds the `twoVTwo` overrides ([Balance.forTwoVTwo]) and deals each class's `arena2v2Deck`. The phones' Arena keeps today's.
 *
 * Targets (plan phase 7, Decisions 2–3): an attack needs a standing opponent; an "all" card (`targetsAll`: Holy Nova,
 * Venom Cloud) hits every standing opponent, the named one first, and Holy Nova's party heal heals my partner too.
 * Partner cards in 2v2 land at once on the partner: an `ally` card only there; an `allyOrSelf` card there when the
 * target is the partner, else on me (its self form, as every non-attack in 1v1). Heal heals `soloHealPct`, Divine Shield
 * blocks the next hit within `blockMs`, Mana Gift gives `powerGift` (capped), Guard Ally takes the partner's next hit
 * within `guardMs` at `guardDamagePct` with the partner's weakness (the partner's own block or dodge comes first; a
 * knocked-out guard takes nothing), Revive brings a knocked-out partner back at `twoVTwo.arenaReviveHpPct`. A partner
 * card at a knocked-out partner (but Revive), Revive at a standing one, an `ally` card in 1v1, and in 2v2 any non-attack at
 * an opponent's slot are NO_TARGET. An "all" card skips a hero an earlier strike of the same cast knocked out (a guard
 * that took the named target's hit). A Revive also ends any guard the revived hero had placed before going down.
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
    init {
        require(classIds.size == 2 || classIds.size == 4) { "A match has 2 or 4 heroes, not ${classIds.size}" }
    }

    /**
     * The tournament's numbers: balance.json `tournament` applied here, so no caller can forget it ([Balance.forTournament]),
     * and with four heroes `twoVTwo` on top ([Balance.forTwoVTwo]). Public as [numbers], so the host's bots (`MatchRun`) read the
     * card costs this room charges.
     */
    private val balance: Balance = if (classIds.size == 4) fileBalance.forTwoVTwo() else fileBalance.forTournament()

    /** The numbers this room plays: the file's with `tournament` (and, with four heroes, `twoVTwo`) applied. */
    val numbers: Balance get() = balance

    private val heroes: List<ArenaHero> = classIds.map {
        if (classIds.size == 4) ArenaHero(balance, it, startMs, balance.heroClass(it).let { c -> c.arena2v2Deck.ifEmpty { c.arenaDeck } })
        else ArenaHero(balance, it, startMs)
    }
    /** Per slot: the partner guarding it (-1 none) and until when ([ArenaRoomEvent.Assist] guarded). */
    private val guardBy = IntArray(classIds.size) { -1 }
    private val guardUntilMs = LongArray(classIds.size)
    private val koReported = BooleanArray(classIds.size)
    /** Per poisoned slot: who applied its current poison (-1 none). Poison is damage dealt (user decision 2026-11-26). */
    private val poisonedBy = IntArray(classIds.size) { -1 }
    /** Per slot: poison damage its poisons dealt, on top of [ArenaHero.damageDealt]. */
    private val poisonDealt = IntArray(classIds.size)
    private val events = mutableListOf<ArenaRoomEvent>()
    private val endMs = startMs + balance.arena.matchMs
    private var lastNowMs = startMs

    val slots: Int = heroes.size

    /** slot < slots / 2 -> team 0, else team 1. */
    fun teamOf(slot: Int): Int = if (slot < slots / 2) 0 else 1

    /** 2v2: the other slot of my team (0 <-> 1, 2 <-> 3); null in 1v1 or for a slot not in the match. */
    fun partnerOf(slot: Int): Int? = if (slots == 4 && slot in 0 until slots) slot xor 1 else null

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
            if (!standingOpponent(slot, targetSlot)) return CastStatus.NO_TARGET
            val status = caster.prepareCast(cardWireId, now)
            if (status != CastStatus.OK) return status
            val card = balance.cardByWireId(cardWireId)!!
            // Holy Nova: prepareCast healed me; my partner too.
            partnerOf(slot)?.let { p ->
                if (card.partyHealPct > 0) {
                    val healed = heroes[p].healBy(card.partyHealPct, now)
                    if (healed > 0) events += ArenaRoomEvent.Assist(slot, p, cardWireId, healed, 0, revived = false, shielded = false, guarded = false)
                }
            }
            val targets = if (card.targetsAll) listOf(targetSlot) + (0 until slots).filter { it != targetSlot && standingOpponent(slot, it) } else listOf(targetSlot)
            // Each target still standing when its strike comes: a guard knocked out by an earlier strike of this cast gets no second one.
            // The loop goes on even if a reflected share knocked the caster out mid-cast (intended: the end check below decides).
            for (t in targets) if (!heroes[t].knockedOut) strike(slot, t, cardWireId, now)
            // The target's team down wins it for the caster's, even if the reflected share downed the caster too:
            // the target went down first. Only the caster's team down (reflected share): the target's team wins.
            val targetTeam = teamOf(targetSlot)
            when {
                teamDown(targetTeam) -> finish(teamOf(slot), ArenaRoomEnd.KNOCKOUT, now)
                teamDown(teamOf(slot)) -> finish(targetTeam, ArenaRoomEnd.KNOCKOUT, now)
            }
            return status
        }
        val card = balance.cardByWireId(cardWireId) ?: return CastStatus.INVALID
        // 2v2: no non-attack lands on (or is cast at) an opponent. 1v1 keeps its self form whatever the target.
        if (slots == 4 && targetSlot in 0 until slots && teamOf(targetSlot) != teamOf(slot)) return CastStatus.NO_TARGET
        val partner = partnerOf(slot)
        val onPartner = when (card.target) {
            CardTarget.ALLY -> if (partner == null || targetSlot != partner) return CastStatus.NO_TARGET else true
            CardTarget.ALLY_OR_SELF -> partner != null && targetSlot == partner
            else -> false
        }
        if (onPartner) return castOnPartner(slot, partner!!, card, now)
        val status = caster.prepareCast(cardWireId, now)
        if (status != CastStatus.OK) return status
        events += ArenaRoomEvent.SelfCast(slot, cardWireId)
        return status
    }

    /** A standing hero of the other team. */
    private fun standingOpponent(slot: Int, target: Int): Boolean =
        target in 0 until slots && teamOf(target) != teamOf(slot) && !heroes[target].knockedOut

    /**
     * One attack of [slot]'s landing on [target]: on the target, or, when a standing partner guards it and its own block
     * or dodge is down, on the guard at `guardDamagePct` with the target's weakness (the guard is used up).
     */
    private fun strike(slot: Int, target: Int, cardWireId: Int, now: Long) {
        val guard = guardBy[target].takeIf { it >= 0 && guardUntilMs[target] > now && !heroes[it].knockedOut }
        val hurt: Int
        val out: ArenaHitOutcome
        if (guard != null && !heroes[target].defended(now)) {
            val weak = heroes[target].weakTo(cardWireId, now)
            guardBy[target] = -1; guardUntilMs[target] = 0
            out = heroes[guard].receiveGuardedHit(cardWireId, weak, balance.effects.guardDamagePct / 100f, now)
            hurt = guard
        } else {
            out = heroes[target].receiveHit(cardWireId, 1f, now)
            hurt = target
        }
        // receiveHit poisons a target the hit didn't knock out (blocked hits don't poison): the new poison is mine.
        if (!out.blocked && !out.knockedOut && (balance.cardByWireId(cardWireId)?.poisonPerTick ?: 0) > 0) poisonedBy[hurt] = slot
        heroes[slot].recordHit(cardWireId, out.damage, out.weakness, out.reflected, now)
        events += ArenaRoomEvent.Hit(slot, hurt, target, cardWireId, out.damage, out.weakness, out.blocked, out.reflected, out.knockedOut)
        reportKnockout(hurt, now)
        reportKnockout(slot, now)
    }

    /** 2v2: [card] lands on [partner] (checked before anything is paid; see the class comment). */
    private fun castOnPartner(slot: Int, partner: Int, card: CardDef, now: Long): CastStatus {
        val mate = heroes[partner]
        mate.tick(now)
        if (card.revive != mate.knockedOut) return CastStatus.NO_TARGET
        val status = heroes[slot].pay(card.wireId, now)
        if (status != CastStatus.OK) return status
        var healed = 0
        var gained = 0
        if (card.revive) {
            healed = mate.revive(balance.twoVTwo.arenaReviveHpPct, now)
            koReported[partner] = false; poisonedBy[partner] = -1
            guardBy[partner] = -1; guardUntilMs[partner] = 0
            // Nor does a guard it placed before going down come back with it.
            for (i in 0 until slots) if (guardBy[i] == partner) { guardBy[i] = -1; guardUntilMs[i] = 0 }
        } else {
            if (card.soloHealPct > 0) healed = mate.healBy(card.soloHealPct, now)
            if (card.blockMs > 0) mate.shieldBy(card.blockMs, now)
            if (card.powerGift > 0) gained = mate.giftPower(card.powerGift, now)
            if (card.guardMs > 0) { guardBy[partner] = slot; guardUntilMs[partner] = now + card.guardMs }
        }
        events += ArenaRoomEvent.Assist(slot, partner, card.wireId, healed, gained, revived = card.revive,
            shielded = card.blockMs > 0, guarded = card.guardMs > 0)
        return status
    }

    /** A partner's guard is up for [slot] (both standing, within its guardMs). */
    private fun guarded(slot: Int, at: Long): Boolean {
        val g = guardBy[slot]
        return g >= 0 && guardUntilMs[slot] > at && !heroes[g].knockedOut && !heroes[slot].knockedOut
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
            heroes = heroes.mapIndexed { i, h ->
                h.view(at).let { v ->
                    when (i) {
                        slot -> v
                        partnerOf(slot) -> v.copy(hand = emptyList())
                        else -> v.copy(hand = emptyList(), powerMilli = 0)
                    }.let { if (guarded(i, at)) it.copy(guarded = true) else it }
                }
            },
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

    /**
     * [team]'s HP share in per-mille: sum(hp) * 1000 / sum(maxHp), what TIME_HP compares. Phase 7 Task 4: public, so the
     * host's live line shows this same share (not the mean of the heroes' shares); 0 for a team not in the match.
     */
    fun teamShare(team: Int): Int {
        val s = teamSlots(team)
        val max = s.sumOf { heroes[it].maxHp }
        return if (max <= 0) 0 else s.sumOf { heroes[it].hp } * 1000 / max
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
