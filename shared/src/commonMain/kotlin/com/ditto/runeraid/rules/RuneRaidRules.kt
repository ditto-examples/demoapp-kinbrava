package com.ditto.runeraid.rules

/**
 * Entry point of the shared rules engine.
 *
 * Phase 0 only proves the module builds and is callable from Android and Swift.
 * Phase 2 adds Balance loading, damage, weakness windows, power bars, combos and scaling
 * (docs/07-prototype-plan.md).
 */
object RuneRaidRules {
    const val VERSION: String = "0.0.1-phase0"

    /** Weakness-window hits do ×3 damage (docs/01-game-design.md). */
    const val WEAKNESS_MULTIPLIER: Int = 3

    /** Damage for a hit; [weaknessHit] is true when the element matched the glowing weakness. */
    fun damage(base: Int, weaknessHit: Boolean): Int =
        if (weaknessHit) base * WEAKNESS_MULTIPLIER else base

    /** One-line banner the apps print at launch to prove the bridge works. */
    fun banner(): String = "Rune Raid rules $VERSION (12 dmg on weakness = ${damage(12, true)})"
}
