package com.ditto.runeraid.rules

/**
 * Deterministic RNG (SplitMix64). Same seed → same sequence on every platform, so all
 * phones in a match can roll the same drops without sending them (docs/02-technical-architecture.md).
 * Don't swap in kotlin.random: its algorithm isn't part of our contract.
 */
class SeededRng(seed: Long) {
    private val nativeState = longArrayOf(seed)
    internal var state: Long
        get() = nativeState[0]
        set(value) { nativeState[0] = value }

    fun nextLong(): Long = nextLongInRange(Long.MIN_VALUE, Long.MAX_VALUE)

    fun nextInt(bound: Int): Int {
        require(bound > 0) { "bound must be positive: $bound" }
        return NativeScalars.range(nativeState, 0L, bound.toLong() - 1).toInt()
    }

    fun nextLongInRange(from: Long, to: Long): Long {
        require(to >= from) { "empty range $from..$to" }
        return NativeScalars.range(nativeState, from, to)
    }

    fun nextDouble(): Double = NativeScalars.unit(nativeState)
}
