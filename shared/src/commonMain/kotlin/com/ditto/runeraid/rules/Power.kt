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
    private val maxMilli get() = balance.max * 1000

    /** Exact value in thousandths of a point. */
    fun milliAt(nowMs: Long): Int {
        val elapsed = (nowMs - anchorMs).coerceAtLeast(0)
        val gained = elapsed * balance.refillPerSecond // ms × points/s = thousandths of a point
        return (milliAtAnchor + gained).coerceAtMost(maxMilli.toLong()).toInt()
    }

    /** Whole points available to spend (what the bar shows as full segments). */
    fun at(nowMs: Long): Int = milliAt(nowMs) / 1000

    fun canAfford(cost: Int, nowMs: Long): Boolean = milliAt(nowMs) >= cost * 1000

    /** Returns the bar after paying [cost], or null if there isn't enough power. */
    fun spend(cost: Int, nowMs: Long): PowerBar? {
        require(cost >= 0) { "negative cost: $cost" }
        val now = milliAt(nowMs)
        if (now < cost * 1000) return null
        return PowerBar(now - cost * 1000, nowMs, balance)
    }

    /** Adds [points] (Mana Gift, later), capped at max. */
    fun gain(points: Int, nowMs: Long): PowerBar =
        PowerBar((milliAt(nowMs) + points * 1000).coerceIn(0, maxMilli), nowMs, balance)

    companion object {
        fun start(nowMs: Long, balance: PowerBalance): PowerBar = PowerBar(balance.start * 1000, nowMs, balance)
    }
}
