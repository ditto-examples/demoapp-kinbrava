package com.ditto.runeraid.rules

/**
 * A telegraphed monster ability winding up (docs/superpowers/specs/2026-11-18-challenge-engine-design.md,
 * "Abilities"). [targetId] is the hero a charge is aimed at (null = everyone: a slam). [landsAtMs]
 * moves later while the monster is frozen (the wind-up doesn't run).
 */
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
    }
}

/** One monster's ability timer on the host (0 = no abilities, never fires). [uses] drives the boss's alternation. */
internal class AbilityClock(var nextAtMs: Long, var uses: Int = 0)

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
        val signature = def.signature
        if (signature != null && (uses % 2 == 0 || def.abilities.isEmpty())) return byId(balance, signature)
        if (def.abilities.isEmpty()) return null
        return byId(balance, def.abilities[rng.nextInt(def.abilities.size)])
    }

    /**
     * Damage before counters: × the difficulty's damage %, × the enrage % once enraged. A signature on
     * a lethal difficulty is at least the hero's max HP (only a counter saves them).
     */
    fun damage(ability: AbilityDef, profile: DifficultyProfile, enraged: Boolean, targetMaxHp: Int): Int {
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
