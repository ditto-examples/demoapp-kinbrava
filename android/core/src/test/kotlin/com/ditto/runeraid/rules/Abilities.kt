package com.ditto.runeraid.rules

internal object Abilities {
    fun damage(ability: AbilityDef, profile: DifficultyProfile, enraged: Boolean, targetMaxHp: Int): Int =
        rule("abilityDamage", "actor" arg ability, "profile" arg profile, "enraged" arg enraged, "targetMaxHp" arg targetMaxHp)
    fun windupMs(ability: AbilityDef, profile: DifficultyProfile, minWindupMs: Long, pct: Int = 100): Long =
        rule("windup", "ability" arg ability, "profile" arg profile, "minWindupMs" arg minWindupMs, "pct" arg pct)
}
