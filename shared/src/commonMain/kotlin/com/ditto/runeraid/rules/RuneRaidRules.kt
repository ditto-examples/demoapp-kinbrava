package com.ditto.runeraid.rules

/**
 * Entry point of the shared rules engine, used by Android and by Swift (RRShared framework).
 * The rules themselves live in Balance, Weakness, Power, Combat, Scaling and SeededRng.
 */
object RuneRaidRules {
    const val VERSION: String = "0.2.0-full-combat"

    val balance: Balance get() = Balance.default

    /**
     * One-line banner the apps print at launch to prove the bridge works. It runs a real
     * sequence through the engine: a Mage's Frost Lance during the Ice glow, then a
     * Warrior's Cleave 0.5 s later (Shatter combo).
     */
    fun banner(): String {
        val b = balance
        val toad = b.monster("spore_toad")
        // Fire glows 0–2 s, Ice glows 3.5–5.5 s from the cycle start.
        var m = MonsterState.spawn(toad, players = 2, nowMs = 0, balance = b)
        val lance = Combat.resolveHit(m, Hit("mage", "frost_lance", atMs = 4_000), b)
        m = lance.monster
        val cleave = Combat.resolveHit(m, Hit("warrior", "cleave", atMs = 4_500), b)
        return "Rune Raid rules $VERSION, balance v${b.version}: ${toad.name} ${m.maxHp} HP; " +
            "Frost Lance ${lance.damage}${if (lance.weaknessHit) " (weakness)" else ""}, " +
            "Cleave ${cleave.damage}${cleave.combo?.let { " (${it.name.lowercase()})" } ?: ""}, " +
            "${cleave.monster.hp} HP left"
    }
}
