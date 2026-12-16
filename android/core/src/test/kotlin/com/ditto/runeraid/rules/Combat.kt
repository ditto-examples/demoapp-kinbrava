package com.ditto.runeraid.rules

/** Something one player set up on a monster at a time (freeze, ice, poison, mark), for combos. */
@kotlinx.serialization.Serializable
data class Setup(val by: String, val atMs: Long)

/** Poison on a monster: [perTick] damage every tick until [untilMs]. */
@kotlinx.serialization.Serializable
data class Poison(val perTick: Int, val nextTickMs: Long, val untilMs: Long, val by: String, val atMs: Long) {
    /** Ticks still to land at or after [nowMs]. */
    fun ticksLeft(nowMs: Long, tickMs: Long): Int =
        if (nextTickMs > untilMs) 0 else ((untilMs - maxOf(nextTickMs, nowMs)) / tickMs + 1).toInt().coerceAtLeast(0)
}

/** A monster on the host, as plain values. Every change returns a new copy. */
@kotlinx.serialization.Serializable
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



/** One cast landing on a monster, in host arrival order. */
@kotlinx.serialization.Serializable
data class Hit(val playerId: String, val cardId: String, val atMs: Long)

@kotlinx.serialization.Serializable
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
    fun resolveHit(monster: MonsterState, hit: Hit, balance: Balance, damagePct: Int = 100): HitResult =
        rule("sampleHit", "balance" to balance.nativeValue, "monster" arg monster, "hit" arg hit, "damagePct" arg damagePct)
    fun tickPoison(monster: MonsterState, nowMs: Long, balance: Balance): Pair<Int, MonsterState> {
        val hit = rule<HitResult>("tickPoison", "balance" to balance.nativeValue, "monster" arg monster, "nowMs" arg nowMs)
        return hit.damage to hit.monster
    }
    fun canAttack(monster: MonsterState, nowMs: Long) = monster.alive && !monster.isFrozen(nowMs)
    fun attackDamage(def: MonsterDef, profile: DifficultyProfile, enraged: Boolean): Int =
        rule("attackDamage", "actor" arg def, "profile" arg profile, "enraged" arg enraged)
    fun nextAttackDelayMs(bracket: BracketBalance, rng: SeededRng) = rng.nextLongInRange(bracket.attackEveryMinMs, bracket.attackEveryMaxMs)
}
