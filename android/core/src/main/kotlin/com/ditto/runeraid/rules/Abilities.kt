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
    fun counters(def: AbilityDef): String = rule("abilityCounters", "ability" arg def)
}
object AbilityCounts {
    fun beatStartsMs(def: AbilityDef, windupMs: Long): List<Long> =
        rule("beatStarts", "ability" arg def, "windupMs" arg windupMs)
    fun beatAt(def: AbilityDef, windupMs: Long, msLeft: Long): Int =
        rule("beatAt", "ability" arg def, "windupMs" arg windupMs, "msLeft" arg msLeft)
}
