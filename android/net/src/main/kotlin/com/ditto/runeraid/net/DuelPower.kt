package com.ditto.runeraid.net

import com.ditto.runeraid.rules.PowerBalance
import com.ditto.runeraid.rules.PowerBar

/**
 * Task 6b round 2: a host-run tournament duel's power gauge between the host's States, so it fills smoothly as the Arena's
 * and the Raid's do: the last State's power plus the refill since that State arrived, never above the max. The host's
 * next State is the truth and replaces it. The shared [PowerBar] rule (the one `ArenaHero` and the host's `ArenaRoom` refill
 * with), anchored at the State. Swift twin: RRFormat `DuelPower` (same vectors in both tests).
 */
object DuelPower {
    /** Thousandths of a point at [nowMs]: [stateMilli] (arrived at [stateAtMs]) + [refillPerSecond] per second, capped at [maxPower]. */
    fun milliAt(stateMilli: Int, stateAtMs: Long, nowMs: Long, refillPerSecond: Int, maxPower: Int): Int =
        PowerBar(stateMilli, stateAtMs, PowerBalance(max = maxPower, start = 0, refillPerSecond = refillPerSecond)).milliAt(nowMs)
}
