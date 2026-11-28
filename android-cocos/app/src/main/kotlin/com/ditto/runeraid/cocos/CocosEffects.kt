package com.ditto.runeraid.cocos

/**
 * Presentation effects gating for the Cocos shell, mirroring [android/app/.../Effects.kt] without
 * coupling `main` or `cppDitto` to `:android:net`.
 *
 * Full effects run only when `--es effects full` is passed or when `--es effects auto` (the
 * default) runs in Android Game Mode PERFORMANCE (`GameManager.GAME_MODE_PERFORMANCE`, API 31+).
 * Every other mode (standard, battery, unsupported, Android < 12) gets reduced effects: no
 * decorative motion, while every number, text, countdown, warning, and target indicator remains.
 */
enum class CocosEffectsChoice {
    AUTO,
    FULL,
    REDUCED,
    ;

    companion object {
        @JvmStatic
        fun fromArg(arg: String?): CocosEffectsChoice? =
            entries.firstOrNull { it.name.equals(arg?.trim(), ignoreCase = true) }
    }
}

enum class CocosGameMode {
    UNSUPPORTED,
    STANDARD,
    PERFORMANCE,
    BATTERY,
    ;

    companion object {
        /** Matches `GameManager.GAME_MODE_*`: CUSTOM (4) counts as STANDARD per Android GameManager docs. */
        @JvmStatic
        fun fromGameManager(value: Int): CocosGameMode = when (value) {
            1, 4 -> STANDARD
            2 -> PERFORMANCE
            3 -> BATTERY
            else -> UNSUPPORTED
        }
    }
}

object CocosEffects {
    @JvmStatic
    fun isReduced(mode: CocosGameMode, choice: CocosEffectsChoice): Boolean = when (choice) {
        CocosEffectsChoice.FULL -> false
        CocosEffectsChoice.REDUCED -> true
        CocosEffectsChoice.AUTO -> mode != CocosGameMode.PERFORMANCE
    }
}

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
