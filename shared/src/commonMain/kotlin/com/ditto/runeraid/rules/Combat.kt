package com.ditto.runeraid.rules

/** Something one player set up on a monster at a time (freeze, ice, poison, mark), for combos. */
data class Setup(val by: String, val atMs: Long)

/** Poison on a monster: [perTick] damage every tick until [untilMs]. */
data class Poison(val perTick: Int, val nextTickMs: Long, val untilMs: Long, val by: String, val atMs: Long) {
    /** Ticks still to land at or after [nowMs]. */
    fun ticksLeft(nowMs: Long, tickMs: Long): Int =
        if (nextTickMs > untilMs) 0 else ((untilMs - maxOf(nextTickMs, nowMs)) / tickMs + 1).toInt().coerceAtLeast(0)
}

/** A monster on the host, as plain values. Every change returns a new copy. */
data class MonsterState(
    val defId: String,
    val maxHp: Int,
    val hp: Int,
    /** Host time the weakness cycle started (spawn time plus any offset). */
    val weaknessCycleStartMs: Long,
    /** Frozen while host time < this (0 = never frozen). */
    val frozenUntilMs: Long = 0,
    /** Player whose hit froze it, and when; used to judge the Shatter combo. */
    val frozenBy: String? = null,
    val frozenAtMs: Long = 0,
    /** Last Ice hit, for Steam Burst. */
    val lastIce: Setup? = null,
    val poison: Poison? = null,
    /** Radiant Mark: the next hit does +[markPct] %. */
    val markPct: Int = 0,
    val mark: Setup? = null,
    /** Who this monster last attacked and when (Backstab). */
    val lastAttack: Setup? = null,
    /** Raid: when this monster attacks next (0 = not scheduled). */
    val nextAttackAtMs: Long = 0,
) {
    val alive: Boolean get() = hp > 0
    fun isFrozen(nowMs: Long): Boolean = nowMs < frozenUntilMs
    fun isPoisoned(nowMs: Long): Boolean = poison != null && nowMs <= poison.untilMs
    val marked: Boolean get() = markPct > 0

    companion object {
        /** Spawns [def] scaled for [players], with its weakness cycle starting at [nowMs] + [cycleOffsetMs]. */
        fun spawn(def: MonsterDef, players: Int, nowMs: Long, balance: Balance, cycleOffsetMs: Long = 0, hpPct: Int = 100): MonsterState {
            val hp = maxOf(1, Scaling.monsterHp(def.hp, players, balance.scaling) * hpPct / 100)
            return MonsterState(def.id, hp, hp, nowMs + cycleOffsetMs)
        }
    }
}

@kotlinx.serialization.Serializable
enum class Combo { SHATTER, STEAM_BURST, TOXIC_FLARE, JUDGMENT }

/** One cast landing on a monster, in host arrival order. */
data class Hit(val playerId: String, val cardId: String, val atMs: Long)

data class HitResult(
    val damage: Int,
    val weaknessHit: Boolean,
    /** True when this hit ended a freeze (Shatter combo or Shatter Strike). */
    val shattered: Boolean,
    /** Cross-player combos this hit completed (these score). */
    val combos: List<Combo>,
    val froze: Boolean,
    val poisoned: Boolean,
    val marked: Boolean,
    val backstab: Boolean,
    val killed: Boolean,
    val monster: MonsterState,
) {
    /** The first combo, for callers that show one. */
    val combo: Combo? get() = combos.firstOrNull()
}

/**
 * Damage, weakness, freeze, poison, marks and the four cross-player combos. The host calls
 * this for every Cast in the order the casts arrive; phones never compute damage
 * (docs/02-technical-architecture.md). A combo needs the setup by a *different* player within
 * combo.windowMs (docs/01-game-design.md, "Cross-player combos").
 *
 * Damage = card damage × [damagePct] (the Raid difficulty's player damage) × weakness (glowing
 * element, or Exploit) or else resistance (`weakness.resistPct`) × shatter × backstab × (1 + mark %),
 * plus Toxic Flare's remaining poison. A damaging hit always does at least 1. Steam Burst's splash is
 * dealt by the room.
 *
 * - Shatter: Physical hit on a frozen monster. ×2, ends the freeze. Shatter Strike shatters
 *   any freeze (same player or late) but only scores as a combo when the combo rule holds.
 * - Steam Burst: Fire hit after another player's Ice hit.
 * - Toxic Flare: Fire hit after another player's poison: every poison tick left lands now.
 * - Judgment: any hit after another player's Radiant Mark: the mark's bonus becomes judgmentPct.
 */
object Combat {
    fun resolveHit(monster: MonsterState, hit: Hit, balance: Balance, damagePct: Int = 100): HitResult {
        val card = balance.card(hit.cardId)
        if (!monster.alive) return HitResult(0, false, false, emptyList(), false, false, false, false, false, monster)
        val now = hit.atMs
        val window = balance.combo.windowMs
        fun byOther(s: Setup?) = s != null && s.by != hit.playerId && now - s.atMs <= window
        val combos = mutableListOf<Combo>()

        val weaknessHit = card.alwaysWeakness || (card.element != null &&
            Weakness.isWeaknessHit(card.element, now, monster.weaknessCycleStartMs, balance.weaknessesOf(monster.defId), balance.weakness))

        val frozen = monster.isFrozen(now)
        val physical = card.element == Element.PHYSICAL
        val shatterCombo = frozen && physical && monster.frozenBy != null &&
            byOther(Setup(monster.frozenBy, monster.frozenAtMs))
        val shattered = frozen && physical && (shatterCombo || card.shatters)
        if (shatterCombo) combos += Combo.SHATTER

        val fire = card.element == Element.FIRE
        if (fire && byOther(monster.lastIce)) combos += Combo.STEAM_BURST
        val poison = monster.poison
        val toxicFlare = fire && poison != null && monster.isPoisoned(now) && byOther(Setup(poison.by, poison.atMs))
        if (toxicFlare) combos += Combo.TOXIC_FLARE
        val judgment = monster.marked && byOther(monster.mark)
        if (judgment) combos += Combo.JUDGMENT

        val backstab = card.backstab && monster.lastAttack != null && monster.lastAttack.by != hit.playerId &&
            now - monster.lastAttack.atMs <= balance.effects.backstabWindowMs

        // Every multiplier first, one division at the end (no early rounding). A hit that misses the
        // weakness is resisted.
        var num = card.damage.toLong() * damagePct *
            (if (weaknessHit) balance.weakness.multiplier * 100L else balance.weakness.resistPct.toLong())
        var den = 100L * 100
        if (shattered) num *= balance.combo.shatterMultiplier
        if (backstab) num *= 2
        if (monster.marked && card.damage > 0) {
            val pct = if (judgment) balance.combo.judgmentPct else monster.markPct
            num *= 100 + pct
            den *= 100
        }
        var damage = num / den
        if (card.damage > 0) damage = maxOf(1L, damage)
        if (toxicFlare) damage += poison!!.perTick.toLong() * poison.ticksLeft(now, balance.effects.poisonTickMs)

        val hp = (monster.hp - damage).coerceAtLeast(0).toInt()
        var next = monster.copy(hp = hp)
        if (shattered) next = next.copy(frozenUntilMs = 0, frozenBy = null, frozenAtMs = 0)
        if (toxicFlare) next = next.copy(poison = null)
        // A damaging hit uses up the mark (Radiant Mark's own hit sets a new one below).
        if (monster.marked && card.damage > 0) next = next.copy(markPct = 0, mark = null)

        val alive = hp > 0
        val froze = card.freezeMs > 0 && alive
        if (froze) {
            // A new freeze extends (never shortens) the current one and resets the combo setup.
            next = next.copy(frozenUntilMs = maxOf(next.frozenUntilMs, now + card.freezeMs), frozenBy = hit.playerId, frozenAtMs = now)
        }
        if (card.element == Element.ICE && alive) next = next.copy(lastIce = Setup(hit.playerId, now))
        val poisoned = card.poisonPerTick > 0 && alive
        if (poisoned) {
            val tick = balance.effects.poisonTickMs
            next = next.copy(poison = Poison(card.poisonPerTick, now + tick, now + card.poisonMs, hit.playerId, now))
        }
        val marked = card.markPct > 0 && alive
        if (marked) next = next.copy(markPct = card.markPct, mark = Setup(hit.playerId, now))

        return HitResult(
            damage = damage.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            weaknessHit = weaknessHit,
            shattered = shattered,
            combos = combos,
            froze = froze,
            poisoned = poisoned,
            marked = marked,
            backstab = backstab,
            killed = monster.hp > 0 && hp == 0,
            monster = next,
        )
    }

    /** Lands every poison tick due by [nowMs]. Returns the damage dealt and the new state. */
    fun tickPoison(monster: MonsterState, nowMs: Long, balance: Balance): Pair<Int, MonsterState> {
        val p = monster.poison ?: return 0 to monster
        if (!monster.alive) return 0 to monster.copy(poison = null)
        val tick = balance.effects.poisonTickMs
        var at = p.nextTickMs
        var dealt = 0
        var hp = monster.hp
        while (at <= nowMs && at <= p.untilMs && hp > 0) {
            val d = minOf(hp, p.perTick)
            hp -= d
            dealt += d
            at += tick
        }
        val done = at > p.untilMs || hp == 0
        return dealt to monster.copy(hp = hp, poison = if (done) null else p.copy(nextTickMs = at))
    }

    /** Raid: a frozen monster doesn't attack. */
    fun canAttack(monster: MonsterState, nowMs: Long): Boolean = monster.alive && !monster.isFrozen(nowMs)

    /** A monster's ordinary (unwarned) attack: × the difficulty's damage %, and × the enrage % once enraged. */
    fun attackDamage(def: MonsterDef, profile: DifficultyProfile, enraged: Boolean): Int {
        val enragePct = if (enraged) profile.enrageDamagePct else 100
        return (def.damage.toLong() * profile.damagePct * enragePct / 10_000).toInt()
    }

    /** Delay until a monster's next attack, rolled from the party's bracket. */
    fun nextAttackDelayMs(bracket: BracketBalance, rng: SeededRng): Long =
        rng.nextLongInRange(bracket.attackEveryMinMs, bracket.attackEveryMaxMs)
}
