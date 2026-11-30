package com.ditto.runeraid.cocos

/**
 * Bounded, time-windowed presentation event ring shared by offline replay and live Arena drivers.
 * Consumers deduplicate strictly by monotonic [CocosPresentationEvent.seq], so brief overlaps
 * across snapshots ensure no cast/hit/KO FX are lost if an intermediate snapshot is superseded.
 */
internal class CocosEventBuffer(
    private val maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
    private val maxCount: Int = DEFAULT_MAX_COUNT,
) {
    private val entries = ArrayDeque<Pair<Long, CocosPresentationEvent>>()

    fun add(nowMs: Long, event: CocosPresentationEvent) {
        prune(nowMs)
        entries.addLast(nowMs to event)
        while (entries.size > maxCount) {
            entries.removeFirst()
        }
    }

    fun snapshot(nowMs: Long): List<CocosPresentationEvent> {
        prune(nowMs)
        return entries.map { it.second }
    }

    fun clear() {
        entries.clear()
    }

    private fun prune(nowMs: Long) {
        while (entries.isNotEmpty() && nowMs - entries.first().first > maxAgeMs) {
            entries.removeFirst()
        }
    }

    companion object {
        const val DEFAULT_MAX_AGE_MS = 2_500L
        const val DEFAULT_MAX_COUNT = 16
    }
}
