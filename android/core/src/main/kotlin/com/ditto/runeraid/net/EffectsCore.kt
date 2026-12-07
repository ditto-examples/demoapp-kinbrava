package com.ditto.runeraid.net

/** This app's Game Mode (`android.app.GameManager.getGameMode`, API 31+). */
enum class GameModeKind {
    UNSUPPORTED, STANDARD, PERFORMANCE, BATTERY;

    companion object {
        /**
         * A `GameManager.GAME_MODE_*` value. CUSTOM (4, API 34) is the platform's own user config, which apps aren't
         * expected to optimize for (GameManager reference), so it counts as STANDARD.
         */
        fun fromGameManager(value: Int): GameModeKind = when (value) {
            1, 4 -> STANDARD
            2 -> PERFORMANCE
            3 -> BATTERY
            else -> UNSUPPORTED
        }
    }
}

/** How much decorative motion the screens show. */
enum class EffectsLevel { FULL, REDUCED }

/**
 * The effects level for Game Mode [mode] and the saved (or switched) [choice]. [animationsOff] (the system's "Remove
 * animations": `Settings.Global.ANIMATOR_DURATION_SCALE` 0) always reduces, whatever the pick, as Reduce Motion does on
 * Apple (`EffectsChoice.reduced` in RRFormat). Pure.
 */
fun effectsLevel(mode: GameModeKind, choice: EffectsChoice, animationsOff: Boolean = false): EffectsLevel = if (animationsOff) EffectsLevel.REDUCED else when (choice) {
    EffectsChoice.FULL -> EffectsLevel.FULL
    EffectsChoice.REDUCED -> EffectsLevel.REDUCED
    EffectsChoice.AUTO -> if (mode == GameModeKind.PERFORMANCE) EffectsLevel.FULL else EffectsLevel.REDUCED
}

/**
 * Overlapping loads (a monster's sheets, the room's backdrop, the results screen) counted, so the platform hears only the
 * edges: [onChange] true when the first starts, false when the last ends. Main thread only.
 */
class LoadingCount(private val onChange: (Boolean) -> Unit) {
    private var count = 0
    val loading: Boolean get() = count > 0

    fun begin() {
        if (count++ == 0) onChange(true)
    }

    fun end() {
        if (count == 0) return
        if (--count == 0) onChange(false)
    }
}
