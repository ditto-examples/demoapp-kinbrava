package com.ditto.runeraid.rules

object Scaling {
    fun monsterHp(baseHp: Int, players: Int, balance: ScalingBalance): Int =
        rule("monsterHp", "baseHp" arg baseHp, "players" arg players, "scaling" arg balance)
}
