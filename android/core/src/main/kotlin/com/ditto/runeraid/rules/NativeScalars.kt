package com.ditto.runeraid.rules

internal object NativeScalars {
    init { NativeHandles.load() }
    external fun range(state: LongArray, from: Long, to: Long): Long
    external fun unit(state: LongArray): Double
    external fun available(anchored: Int, at: Long, maxPoints: Int, refill: Int, now: Long): Int
    external fun spend(available: Int, cost: Int): Int
    external fun gain(available: Int, maxPoints: Int, points: Int): Int
}
