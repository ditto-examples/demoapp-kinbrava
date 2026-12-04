package com.ditto.runeraid.rules

/**
 * Arena (docs/01-game-design.md, "Arena mode"): no host; every phone is the authority for its
 * own hero. The attacker pays for a card ([prepareCast]); attack cards go to the opponent as
 * ArenaCast, everything else lands on the caster right away. The target applies an attack to
 * itself ([receiveHit]) using its own weakness glow and defenses at arrival, and replies with
 * ArenaHit, which the attacker records ([recordHit]). Time is each phone's own clock in ms.
 *
 * 1v1 deck: the class's `arenaDeck` from the balance, complete (every class has the same
 * number of attack cards). A host-run 2v2 match ([ArenaRoom]) passes the class's `arena2v2Deck` as [deck]; the partner
 * effects (`healBy`, `shieldBy`, `giftPower`, `revive`, `receiveGuardedHit`) are only ever called by that room, never by
 * the phones' 1v1 Arena, so [ArenaWitness]'s replay log needs no entry for them.
 */
class ArenaHero(private val balance: Balance, val classId: String, startMs: Long, private val deck: List<String>) {
    /** The 1v1 hero: the class's `arenaDeck` (the phones' Arena, 1v1 tournament matches). */
    constructor(balance: Balance, classId: String, startMs: Long) : this(balance, classId, startMs, deck(balance, classId))

    private val cls = balance.heroClass(classId)
    private val weaknessTiming = WeaknessBalance(balance.arena.glowMs, balance.arena.darkMs, balance.weakness.multiplier, balance.weakness.resistPct)
    private val cycleStartMs = startMs

    val maxHp: Int = cls.arenaHp
    var hp: Int = maxHp
        private set
    private var power = PowerBar.start(startMs, balance.power)
    private var hand = Hand.deal(deck, balance.raid.handSize)

    private var blockUntilMs = 0L
    private var dodgeUntilMs = 0L
    private var reflectUntilMs = 0L
    private var markPct = 0
    private var poison: Poison? = null
    /** My HP just before the damage that knocked me out ([voidKnockout]). */
    private var hpBeforeKo = 0
    /** Siphon healing that arrived while I was knocked out: mine again if the knockout is voided. */
    private var healWhileDown = 0

    // Running totals for the results map.
    var damageDealt: Int = 0
        private set
    var weaknessHits: Int = 0
        private set

    val knockedOut: Boolean get() = hp <= 0

    /** True if [cardWireId] is sent to the opponent (an attack); false if it lands on me. */
    fun sendsToOpponent(cardWireId: Int): Boolean = balance.cardByWireId(cardWireId)?.isAttack == true

    /**
     * Pay and cycle the hand. For an attack, OK means "send ArenaCast with multiplier 1.0".
     * Self cards (shields, dodges, taunt, heals) take effect here.
     */
    fun prepareCast(cardWireId: Int, nowMs: Long): CastStatus {
        val status = pay(cardWireId, nowMs)
        if (status != CastStatus.OK) return status
        val card = balance.cardByWireId(cardWireId)!!
        if (!card.isAttack) {
            if (card.blockMs > 0) blockUntilMs = nowMs + card.blockMs
            if (card.dodgeMs > 0) dodgeUntilMs = nowMs + card.dodgeMs
            if (card.tauntMs > 0) reflectUntilMs = nowMs + card.tauntMs
            heal(card.selfHealPct + card.soloHealPct)
        }
        heal(card.partyHealPct) // Holy Nova heals its caster's side
        return CastStatus.OK
    }

    /**
     * Pay for a card and cycle the hand, with no effect yet: [prepareCast]'s first step, and a 2v2 partner card's
     * (whose effect lands on the partner, [ArenaRoom]).
     */
    internal fun pay(cardWireId: Int, nowMs: Long): CastStatus {
        tick(nowMs)
        if (knockedOut) return CastStatus.INVALID
        val card = balance.cardByWireId(cardWireId) ?: return CastStatus.INVALID
        if (!hand.holds(card.id)) return CastStatus.INVALID
        power = power.spend(card.cost, nowMs) ?: return CastStatus.NO_POWER
        hand = hand.play(card.id)
        return CastStatus.OK
    }

    /** Target side: apply an incoming card. Returns what to send back in ArenaHit. */
    fun receiveHit(cardWireId: Int, multiplier: Float, nowMs: Long): ArenaHitOutcome = land(cardWireId, multiplier, nowMs, weakOverride = null)

    /** True if my own block or dodge would stop a hit now (it is still up). */
    internal fun defended(nowMs: Long): Boolean { tick(nowMs); return !knockedOut && (dodgeUntilMs > nowMs || blockUntilMs > nowMs) }

    /** True if [cardWireId] would be a weakness hit on me now (my glow, or an always-weak card). */
    internal fun weakTo(cardWireId: Int, nowMs: Long): Boolean {
        val card = balance.cardByWireId(cardWireId) ?: return false
        val w = Weakness.at(nowMs, cycleStartMs, cls.arenaWeaknesses, weaknessTiming)
        return card.alwaysWeakness || (w.glowing && w.element == card.element)
    }

    /**
     * 2v2 Guard Ally: I take a hit aimed at my partner, at [multiplier] (`guardDamagePct`), with the weakness the
     * partner would have taken it with ([weak]); my own block, dodge and mark still count.
     */
    internal fun receiveGuardedHit(cardWireId: Int, weak: Boolean, multiplier: Float, nowMs: Long): ArenaHitOutcome =
        land(cardWireId, multiplier, nowMs, weakOverride = weak)

    private fun land(cardWireId: Int, multiplier: Float, nowMs: Long, weakOverride: Boolean?): ArenaHitOutcome {
        tick(nowMs)
        val card = balance.cardByWireId(cardWireId)
        if (card == null || knockedOut || !card.isAttack) return ArenaHitOutcome(0, weakness = false, knockedOut = knockedOut)
        if (dodgeUntilMs > nowMs || blockUntilMs > nowMs) {
            if (dodgeUntilMs > nowMs) dodgeUntilMs = 0 else blockUntilMs = 0
            return ArenaHitOutcome(0, weakness = false, knockedOut = false, blocked = true)
        }
        val weak = weakOverride ?: weakTo(cardWireId, nowMs)
        var damage = card.damage * (if (weak) balance.weakness.multiplier else 1)
        if (markPct > 0 && card.damage > 0) { damage = damage * (100 + markPct) / 100; markPct = 0 }
        damage = (damage * multiplier.coerceIn(0f, 3f)).toInt()
        var reflected = 0
        if (reflectUntilMs > nowMs) {
            reflected = damage * balance.effects.reflectPct / 100
            damage -= reflected
            reflectUntilMs = 0
        }
        lose(damage)
        if (!knockedOut) {
            if (card.markPct > 0) markPct = card.markPct
            if (card.poisonPerTick > 0) {
                val tick = balance.effects.poisonTickMs
                poison = Poison(card.poisonPerTick, nowMs + tick, nowMs + card.poisonMs, "opponent", nowMs)
            }
        }
        return ArenaHitOutcome(damage, weak, knockedOut, blocked = false, reflected = reflected)
    }

    /**
     * Attacker side: record the target's ArenaHit. Siphon heals by the damage dealt; a Taunt's
     * reflected share hurts me.
     */
    fun recordHit(cardWireId: Int, damage: Int, weakness: Boolean, reflected: Int, nowMs: Long) {
        tick(nowMs)
        damageDealt += damage
        if (weakness) weaknessHits++
        val siphon = balance.cardByWireId(cardWireId)?.siphon == true
        if (knockedOut) {
            // My blow landed while I was down: if my knockout is voided ([voidKnockout]) its Siphon heal still counts.
            if (siphon) healWhileDown += damage
            return
        }
        if (siphon) hp = minOf(maxHp, hp + damage)
        if (reflected > 0) lose(reflected)
    }

    /**
     * My knockout never happened: the opponent was knocked out first ([ArenaEndRules]). Back to the HP from before
     * it, plus the Siphon healing of my blows that landed meanwhile.
     */
    fun voidKnockout() {
        if (knockedOut && hpBeforeKo > 0) hp = minOf(maxHp, hpBeforeKo + healWhileDown)
        healWhileDown = 0
    }

    /**
     * My blow that knocked the opponent out never happened: I was knocked out first, so their knockout is voided
     * on their phone. Take it out of my totals ([damageDealt], [weaknessHits]), so both records tell the same match.
     */
    fun voidBlow(damage: Int, weakness: Boolean) {
        damageDealt = (damageDealt - damage).coerceAtLeast(0)
        if (weakness && weaknessHits > 0) weaknessHits--
    }

    /**
     * Test runs only (`RR_ARENA_SUDDEN` / `--es arenaSudden`): knocked out now, as a last poison tick would do it,
     * so two phones can be made to go down within one link delay of each other. Never called in play.
     */
    fun testKnockOut(nowMs: Long) {
        tick(nowMs)
        lose(hp)
    }

    // ---- 2v2 partner effects, applied by another hero's card ([ArenaRoom] only) ----

    /** Heal me [pct] % of my max HP (at least 1); returns the HP gained (0 while knocked out). */
    internal fun healBy(pct: Int, nowMs: Long): Int {
        tick(nowMs)
        val before = hp
        heal(pct)
        return hp - before
    }

    /** Block my next hit within [blockMs] (Divine Shield on me from my partner). */
    internal fun shieldBy(blockMs: Long, nowMs: Long) {
        tick(nowMs)
        if (!knockedOut && blockMs > 0) blockUntilMs = nowMs + blockMs
    }

    /** Mana Gift: [points] more power, capped at the bar's max. Returns the whole points gained (nearest, after the cap). */
    internal fun giftPower(points: Int, nowMs: Long): Int {
        tick(nowMs)
        if (knockedOut) return 0
        val before = power.milliAt(nowMs)
        power = power.gain(points, nowMs)
        return (power.milliAt(nowMs) - before + 500) / 1000
    }

    /**
     * Revive: back up at [pct] % of max HP (at least 1), with an empty power bar refilling from now, a fresh hand (the
     * deck dealt again), and no poison, mark or defence left over. Returns the HP gained (0 if I wasn't knocked out).
     */
    internal fun revive(pct: Int, nowMs: Long): Int {
        if (!knockedOut) return 0
        hp = maxOf(1, maxHp * pct / 100).coerceAtMost(maxHp)
        power = PowerBar(0, nowMs, balance.power)
        hand = Hand.deal(deck, balance.raid.handSize)
        poison = null; markPct = 0
        blockUntilMs = 0; dodgeUntilMs = 0; reflectUntilMs = 0
        hpBeforeKo = 0; healWhileDown = 0
        return hp
    }

    private fun lose(damage: Int) {
        if (damage <= 0 || hp <= 0) return
        if (damage >= hp) hpBeforeKo = hp
        hp = (hp - damage).coerceAtLeast(0)
    }

    /** Lands poison ticks that are due. [view] calls it too; returns the damage taken. */
    fun tick(nowMs: Long): Int {
        val p = poison ?: return 0
        if (knockedOut) { poison = null; return 0 }
        var at = p.nextTickMs
        var dealt = 0
        while (at <= nowMs && at <= p.untilMs && hp > 0) {
            val d = minOf(hp, p.perTick)
            lose(d); dealt += d
            at += balance.effects.poisonTickMs
        }
        poison = if (at > p.untilMs || hp == 0) null else p.copy(nextTickMs = at)
        return dealt
    }

    fun view(nowMs: Long): ArenaHeroView {
        tick(nowMs)
        val w = Weakness.at(nowMs, cycleStartMs, cls.arenaWeaknesses, weaknessTiming)
        return ArenaHeroView(
            hp = hp,
            maxHp = maxHp,
            powerMilli = power.milliAt(nowMs),
            hand = hand.held.map { balance.card(it).wireId },
            weakness = w.element,
            glowing = w.glowing && !knockedOut,
            knockedOut = knockedOut,
            shielded = !knockedOut && (blockUntilMs > nowMs || dodgeUntilMs > nowMs),
            reflecting = !knockedOut && reflectUntilMs > nowMs,
            poisoned = poison != null,
            marked = markPct > 0,
        )
    }

    private fun heal(pct: Int) {
        if (pct <= 0 || knockedOut) return
        hp = minOf(maxHp, hp + maxOf(1, maxHp * pct / 100))
    }

    companion object {
        /** The 1v1 Arena deck for [classId]. */
        fun deck(balance: Balance, classId: String): List<String> {
            return balance.heroClass(classId).arenaDeck
        }
    }
}

data class ArenaHitOutcome(
    val damage: Int,
    val weakness: Boolean,
    val knockedOut: Boolean,
    /** A shield or dodge stopped it. */
    val blocked: Boolean = false,
    /** Taunt: damage sent back to the attacker. */
    val reflected: Int = 0,
)

data class ArenaHeroView(
    val hp: Int,
    val maxHp: Int,
    val powerMilli: Int,
    val hand: List<Int>,
    val weakness: Element,
    val glowing: Boolean,
    val knockedOut: Boolean,
    val shielded: Boolean = false,
    val reflecting: Boolean = false,
    val poisoned: Boolean = false,
    val marked: Boolean = false,
    /** 2v2: a partner's Guard Ally is up for this hero (set by [ArenaRoom]; always false in 1v1). */
    val guarded: Boolean = false,
) {
    /** 0–1000, so ties at time-out are rare. */
    val hpPerMille: Int get() = if (maxHp == 0) 0 else hp * 1000 / maxHp
}

enum class ArenaResult { WIN, LOSE, DRAW }

object ArenaRules {
    /**
     * Who won, from my side. KO decides; otherwise (time-out) the higher HP percentage wins
     * (docs/01-game-design.md, "Format").
     */
    fun result(myHpPerMille: Int, myKo: Boolean, theirHpPerMille: Int, theirKo: Boolean): ArenaResult = when {
        myKo && theirKo -> ArenaResult.DRAW
        theirKo -> ArenaResult.WIN
        myKo -> ArenaResult.LOSE
        myHpPerMille > theirHpPerMille -> ArenaResult.WIN
        myHpPerMille < theirHpPerMille -> ArenaResult.LOSE
        else -> ArenaResult.DRAW
    }

    /** Pair rule (docs/02, "Arena: full mesh"): the smaller peer key connects and says hello first. */
    fun iConnect(myPeerKey: String, theirPeerKey: String): Boolean = myPeerKey < theirPeerKey

    /**
     * Lobby rule: an open match can be joined only when its `arenaMatches` document's `rules` (the creator's balance
     * version, [Balance.version], written by `ArenaClient.create`) equals mine. A different or missing `rules` (an
     * older build) is shown greyed out as "needs update" and join refuses it, so two phones never duel with different
     * card numbers (a card id the other balance doesn't know would do 0 damage there). Raid is unaffected. Swift twin:
     * `ArenaLobbyRules.joinable` (RRFormat).
     */
    fun joinable(matchRules: Int?, myRules: Int): Boolean = matchRules != null && matchRules == myRules

    /**
     * Protocol rule (from protocol 9, the agreed start): two phones duel only on the same stream protocol
     * (`StreamHub.PROTOCOL_VERSION`). [theirs] is the `protocol` in their `arenaMatches` players entry, or their
     * `ArenaHello.protocol_version`; null = no `protocol` in the entry (a build from before 9, which never sends or
     * understands `ArenaStart`). The lobby greys such a match out as "needs update"; a duel that meets one stops in
     * "connecting" with [UPDATE_BOTH_PHONES]. Swift twin: `ArenaLobbyRules.sameProtocol` (RRFormat).
     */
    fun sameProtocol(theirs: Int?, mine: Int): Boolean = theirs != null && theirs == mine

    /** What a phone shows when its opponent's build speaks another protocol. Swift twin: `ArenaLobbyRules.updateBothPhones`. */
    const val UPDATE_BOTH_PHONES = "Update Rune Raid on both phones to play"

    /**
     * A class's full PvP HP (balance `arenaHp`): the opponent card shows it until their first ArenaState (the
     * countdown). An unknown class (a newer build's) counts as the first class. Swift twin: `ArenaClient.arenaHp`.
     */
    fun arenaHp(balance: Balance, classId: String): Int =
        (balance.classes.firstOrNull { it.id == classId } ?: balance.classes.first()).arenaHp
}
