package com.ditto.runeraid.rules

import kotlin.math.roundToLong

/** Player-count scaling (docs/01-game-design.md, "Player-count scaling"). */
object Scaling {
    /** Monster HP × (hpBase + hpPerPlayer × players), rounded half up to a whole point. */
    fun monsterHp(baseHp: Int, players: Int, balance: ScalingBalance): Int {
        require(players >= 1) { "players must be at least 1: $players" }
        // Work in hundredths so 0.6 + 0.4 × n is exact (no 1.7999999 surprises).
        val hundredths = (balance.hpBase * 100).roundToLong() + (balance.hpPerPlayer * 100).roundToLong() * players
        return ((baseHp.toLong() * hundredths + 50) / 100).toInt()
    }
}
