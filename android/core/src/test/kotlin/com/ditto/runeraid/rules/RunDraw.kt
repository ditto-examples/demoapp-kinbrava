package com.ditto.runeraid.rules

internal object RunDraw {
    @kotlinx.serialization.Serializable
    data class Pool(val grunts: List<MonsterDef>, val elites: List<MonsterDef>)
    fun pool(balance: Balance, profile: DifficultyProfile): Pool =
        rule("runPool", "balance" to balance.nativeValue, "profile" arg profile)
}
