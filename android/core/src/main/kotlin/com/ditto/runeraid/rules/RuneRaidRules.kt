package com.ditto.runeraid.rules

object RuneRaidRules {
    const val VERSION = "0.2.0-full-combat"
    val balance get() = Balance.default
    fun banner(): String = rule("banner", "balance" to balance.nativeValue)
}
