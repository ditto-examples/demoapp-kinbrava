package com.ditto.runeraid.rules

/**
 * A power bar as a value at an anchor time plus a refill rate, so it never needs ticking.
 * Stored in thousandths of a point so every platform computes the same value.
 */
data class PowerBar(
    val milliAtAnchor: Int,
    val anchorMs: Long,
    val balance: PowerBalance,
) {
    fun milliAt(nowMs: Long): Int = NativeScalars.available(milliAtAnchor, anchorMs, balance.max,
        balance.refillPerSecond, nowMs)

    /** Whole points available to spend (what the bar shows as full segments). */
    fun at(nowMs: Long): Int = milliAt(nowMs) / 1000

    fun canAfford(cost: Int, nowMs: Long): Boolean = NativeScalars.spend(milliAt(nowMs), cost) >= 0

    /** Returns the bar after paying [cost], or null if there isn't enough power. */
    fun spend(cost: Int, nowMs: Long): PowerBar? {
        require(cost >= 0) { "negative cost: $cost" }
        val remaining = NativeScalars.spend(milliAt(nowMs), cost)
        return if (remaining < 0) null else PowerBar(remaining, nowMs, balance)
    }

    /** Adds [points] (Mana Gift, later), capped at max. */
    fun gain(points: Int, nowMs: Long): PowerBar =
        PowerBar(NativeScalars.gain(milliAt(nowMs), balance.max, points), nowMs, balance)

    companion object {
        fun start(nowMs: Long, balance: PowerBalance): PowerBar = PowerBar(balance.start * 1000, nowMs, balance)
    }
}
