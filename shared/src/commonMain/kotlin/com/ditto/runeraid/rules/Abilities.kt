package com.ditto.runeraid.rules

/**
 * A telegraphed monster ability winding up (docs/superpowers/specs/2026-11-18-challenge-engine-design.md,
 * "Abilities"). [targetId] is the hero a charge is aimed at (null = everyone: a slam). [landsAtMs]
 * moves later while the monster is frozen (the wind-up doesn't run).
 */
@kotlinx.serialization.Serializable
data class Telegraph(
    val monsterIndex: Int,
    val abilityWireId: Int,
    val targetId: String?,
    val startMs: Long,
    val landsAtMs: Long,
) {
    fun msLeft(nowMs: Long): Long = (landsAtMs - nowMs).coerceAtLeast(0)
}

/** Text the phones show for an ability. */
object AbilityText {
    /** The counters an ability accepts, as the targeted phone's warning lists them. */
    fun counters(def: AbilityDef): String = when (def.kind) {
        AbilityKind.CHARGE -> "SHIELD · DODGE · GUARD · TAUNT · FREEZE · INTERRUPT"
        AbilityKind.SLAM -> "SHIELD · DODGE · FREEZE · INTERRUPT"
        AbilityKind.HEAL -> "INTERRUPT · FREEZE"
    }
}

/**
 * A counted wind-up (an ability with `counts`: Always Rock's three-count), from what phones already get: the
 * telegraph's full wind-up (`MonsterState.ability_windup_ms`, phase two included) and the ms left (`ability_ms`).
 */
object AbilityCounts {
    /** When each beat starts, in ms from the wind-up's start (equal beats; empty for an ability without a count). */
    fun beatStartsMs(def: AbilityDef, windupMs: Long): List<Long> =
        if (def.counts <= 0 || windupMs <= 0) emptyList() else List(def.counts) { i -> windupMs * i / def.counts }

    /** The beat showing now, 1..counts (the last one holds until it lands); 0 for an ability without a count. */
    fun beatAt(def: AbilityDef, windupMs: Long, msLeft: Long): Int {
        val starts = beatStartsMs(def, windupMs)
        if (starts.isEmpty()) return 0
        val elapsed = (windupMs - msLeft).coerceIn(0, windupMs)
        return starts.count { it <= elapsed }
    }
}

/**
 * One monster's ability timer on the host (0 = no abilities, never fires). [uses] drives the boss's alternation (or
 * cycle). [recoveryUsed]: its once-per-fight recovery has started (it is spent even if interrupted). [phaseTwo]: the
 * recovery has resolved (landed or was interrupted): quicker gaps and tells from now on.
 */
internal class AbilityClock(var nextAtMs: Long, var uses: Int = 0) {
    var recoveryUsed = false
    var phaseTwo = false
}

/** The room's one active telegraph, and how far the freeze pause has been counted. */
internal class ActiveTelegraph(var telegraph: Telegraph, var countedToMs: Long)

/** Scheduling and damage for telegraphed abilities; [RaidRoom] owns the state and lands the hits. */
internal object Abilities {
    fun byId(balance: Balance, id: String): AbilityDef =
        balance.abilities.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Unknown ability: $id")

    fun hasAbilities(def: MonsterDef): Boolean = def.abilities.isNotEmpty() || def.signature != null

    /** Time between one monster's abilities: the difficulty's interval × the party size's %. */
    fun intervalMs(profile: DifficultyProfile, bracket: BracketBalance): Long =
        profile.abilityEveryMs * bracket.abilityEveryPct / 100

    /** A boss alternates its signature (first) with a pool roll; everyone else rolls the pool. */
    fun pick(def: MonsterDef, uses: Int, balance: Balance, rng: SeededRng): AbilityDef? {
        // A cycling monster (Adam Fish) uses its list in order: learnable, and no roll.
        if (def.cycleAbilities) return byId(balance, def.abilities[uses % def.abilities.size])
        val signature = def.signature
        if (signature != null && (uses % 2 == 0 || def.abilities.isEmpty())) return byId(balance, signature)
        if (def.abilities.isEmpty()) return null
        return byId(balance, def.abilities[rng.nextInt(def.abilities.size)])
    }

    /**
     * How long [ability] winds up: its own `windupMs`, else the profile's, × [pct] % (phase two), never under
     * [minWindupMs] (`raid.minWindupMs`, the shortest readable warning).
     */
    fun windupMs(ability: AbilityDef, profile: DifficultyProfile, minWindupMs: Long, pct: Int = 100): Long {
        val base = if (ability.windupMs > 0) ability.windupMs else profile.windupMs
        return maxOf(minWindupMs, base * pct / 100)
    }

    /**
     * HP a recovery sets its monster to: [AbilityDef.healToPct] of [maxHp], rounded down, at least 1, never less than
     * [hp] (it heals to the target, it never lowers HP).
     */
    fun recoveredHp(ability: AbilityDef, hp: Int, maxHp: Int): Int =
        maxOf(hp, maxOf(1, (maxHp.toLong() * ability.healToPct / 100).toInt()))

    /** Below the recovery's threshold: alive and under [AbilityDef.belowPct] of max HP (exactly 25 % doesn't count). */
    fun belowRecovery(ability: AbilityDef, hp: Int, maxHp: Int): Boolean =
        hp > 0 && hp.toLong() * 100 < maxHp.toLong() * ability.belowPct

    /**
     * Damage before counters: × the difficulty's damage %, × the enrage % once enraged. A signature on
     * a lethal difficulty is at least the hero's max HP (only a counter saves them).
     */
    fun damage(ability: AbilityDef, profile: DifficultyProfile, enraged: Boolean, targetMaxHp: Int): Int {
        if (ability.kind == AbilityKind.HEAL) return 0
        val enragePct = if (enraged) profile.enrageDamagePct else 100
        val base = (ability.damage.toLong() * profile.damagePct * enragePct / 10_000).toInt()
        return if (ability.signature && profile.lethalSignature) maxOf(base, targetMaxHp) else base
    }

    /**
     * The freeze time inside [fromMs]..[nowMs] (the wind-up pauses for it). A freeze that ended early
     * (Shatter) counts only up to the last tick that saw it.
     */
    fun frozenWithin(m: MonsterState, fromMs: Long, nowMs: Long): Long {
        if (m.frozenUntilMs <= fromMs || nowMs <= fromMs) return 0
        val start = maxOf(fromMs, m.frozenAtMs)
        val end = minOf(nowMs, m.frozenUntilMs)
        return (end - start).coerceAtLeast(0)
    }
}
