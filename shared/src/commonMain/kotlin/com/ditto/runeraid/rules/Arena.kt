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
class ArenaHero(private val balance: Balance, val classId: String, startMs: Long, deck: List<String>) {
    constructor(balance: Balance, classId: String, startMs: Long) : this(balance, classId, startMs, deck(balance, classId))

    private val cls = balance.heroClass(classId)
    val maxHp: Int get() = cls.arenaHp
    internal val native = NativeArenaHero(
        longArrayOf(cls.arenaHp.toLong(), balance.raid.handSize.toLong(), balance.power.max.toLong(),
            balance.power.start.toLong(), balance.power.refillPerSecond.toLong(), balance.weakness.multiplier.toLong(),
            balance.effects.reflectPct.toLong(), balance.arena.glowMs, balance.arena.darkMs, balance.effects.poisonTickMs),
        balance.cards.flatMap { c -> listOf(
            c.wireId.toLong(), c.cost.toLong(), c.damage.toLong(), (c.element?.ordinal ?: -1).toLong(),
            c.isAttack.bit().toLong(), c.alwaysWeakness.bit().toLong(), c.markPct.toLong(), c.poisonPerTick.toLong(),
            c.selfHealPct.toLong(), c.soloHealPct.toLong(), c.partyHealPct.toLong(), c.siphon.bit().toLong(),
            c.blockMs, c.dodgeMs, c.tauntMs, c.poisonMs
        ) }.toLongArray(),
        deck.map { balance.card(it).wireId }.toIntArray(), cls.arenaWeaknesses.map { it.ordinal }.toIntArray(), startMs)

    val hp: Int get() = native.hp()
    val damageDealt: Int get() = native.damage()
    val weaknessHits: Int get() = native.weaknessHits()
    val knockedOut: Boolean get() = hp <= 0
    fun sendsToOpponent(cardWireId: Int) = native.attack(cardWireId) != 0
    fun prepareCast(cardWireId: Int, nowMs: Long) = CastStatus.entries[native.cast(cardWireId, nowMs, 0)]
    internal fun pay(cardWireId: Int, nowMs: Long) = CastStatus.entries[native.cast(cardWireId, nowMs, 1)]
    fun receiveHit(cardWireId: Int, multiplier: Float, nowMs: Long) = land(cardWireId, multiplier, nowMs, -1)
    internal fun receiveGuardedHit(cardWireId: Int, weak: Boolean, multiplier: Float, nowMs: Long) =
        land(cardWireId, multiplier, nowMs, weak.bit())
    private fun land(id: Int, multiplier: Float, now: Long, weak: Int): ArenaHitOutcome {
        val h = native.land(id, multiplier, now, weak)
        return ArenaHitOutcome(h[0], h[1] != 0, h[2] != 0, h[3] != 0, h[4])
    }
    internal fun defended(nowMs: Long) = native.snapshot(nowMs)[5] != 0
    internal fun weakTo(cardWireId: Int, nowMs: Long) = native.weakTo(cardWireId, nowMs) != 0
    fun recordHit(cardWireId: Int, damage: Int, weakness: Boolean, reflected: Int, nowMs: Long) =
        native.record(cardWireId, damage, weakness.bit(), reflected, nowMs)
    fun voidKnockout() = native.voidKnockout()
    fun voidBlow(damage: Int, weakness: Boolean) = native.voidBlow(damage, weakness.bit())
    fun testKnockOut(nowMs: Long) = native.knockout(nowMs)
    internal fun healBy(pct: Int, nowMs: Long) = native.heal(pct, nowMs)
    internal fun shieldBy(blockMs: Long, nowMs: Long) = native.shield(blockMs, nowMs)
    internal fun giftPower(points: Int, nowMs: Long) = native.gift(points, nowMs)
    internal fun revive(pct: Int, nowMs: Long) = native.revive(pct, nowMs)
    fun tick(nowMs: Long) = native.tick(nowMs)
    fun view(nowMs: Long): ArenaHeroView {
        val v = native.snapshot(nowMs)
        return ArenaHeroView(v[0], v[1], v[2], native.hand().asList(), Element.entries[v[3]],
            v[4] != 0, v[0] == 0, v[5] != 0, v[6] != 0, v[7] != 0, v[8] != 0)
    }
    companion object {
        fun deck(balance: Balance, classId: String): List<String> = balance.heroClass(classId).arenaDeck
    }
}

private fun Boolean.bit() = if (this) 1 else 0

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

@kotlinx.serialization.Serializable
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
