package com.ditto.runeraid.rules

/**
 * Deterministic RNG (SplitMix64). Same seed → same sequence on every platform, so all
 * phones in a match can roll the same drops without sending them (docs/02-technical-architecture.md).
 * Don't swap in kotlin.random: its algorithm isn't part of our contract.
 */
class SeededRng(seed: Long) {
    private var state: Long = seed

    fun nextLong(): Long {
        state += GOLDEN_GAMMA
        var z = state
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L // 0xBF58476D1CE4E5B9
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L // 0x94D049BB133111EB
        return z xor (z ushr 31)
    }

    /** Uniform in 0 until [bound], without modulo bias. */
    fun nextInt(bound: Int): Int {
        require(bound > 0) { "bound must be positive: $bound" }
        val b = bound.toLong()
        val limit = ULong.MAX_VALUE - (ULong.MAX_VALUE % b.toULong()) // largest multiple of bound
        while (true) {
            val r = nextLong().toULong()
            if (r < limit) return (r % b.toULong()).toInt()
        }
    }

    /** Uniform in [from]..[to] inclusive. */
    fun nextLongInRange(from: Long, to: Long): Long {
        require(to >= from) { "empty range $from..$to" }
        val span = (to - from + 1).toULong()
        if (span == 0uL) return nextLong() // full 64-bit range
        val limit = ULong.MAX_VALUE - (ULong.MAX_VALUE % span)
        while (true) {
            val r = nextLong().toULong()
            if (r < limit) return from + (r % span).toLong()
        }
    }

    /** Uniform in [0, 1) with 53 bits of precision. */
    fun nextDouble(): Double = (nextLong() ushr 11) * (1.0 / (1L shl 53))

    private companion object {
        const val GOLDEN_GAMMA = -0x61c8864680b583ebL // 0x9E3779B97F4A7C15
    }
}
