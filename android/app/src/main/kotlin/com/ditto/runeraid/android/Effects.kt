package com.ditto.runeraid.android

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.ditto.runeraid.net.EffectsChoice

// The effects level (docs/superpowers/specs/2026-11-22-android-fight-performance-design.md, "Decided 1";
// docs/guide/06): full effects only in Game Mode PERFORMANCE. Every other mode (standard, battery, unsupported,
// Android < 12) gets reduced effects: no decorative motion, but every number, text, countdown and warning still shows.
// System Configuration's Effects choice (saved) and the `--es effects` launch switch win over Auto. Android only.

/** This app's Game Mode, as [GameModeMonitor] reads it ([android.app.GameManager.getGameMode], API 31+). */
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

/** The effects level for Game Mode [mode] and the saved (or switched) [choice]. Pure. */
fun effectsLevel(mode: GameModeKind, choice: EffectsChoice): EffectsLevel = when (choice) {
    EffectsChoice.FULL -> EffectsLevel.FULL
    EffectsChoice.REDUCED -> EffectsLevel.REDUCED
    EffectsChoice.AUTO -> if (mode == GameModeKind.PERFORMANCE) EffectsLevel.FULL else EffectsLevel.REDUCED
}

/**
 * The effects level, provided at the root (MainActivity's Content). Static: it changes rarely (a Game Mode change on
 * resume, the System Configuration choice), and then everything below recomposes once.
 */
val LocalEffects = staticCompositionLocalOf { EffectsLevel.FULL }

/** The current Game Mode, provided at the root next to [LocalEffects] (System Configuration's GAME MODE row). */
val LocalGameMode = staticCompositionLocalOf { GameModeKind.UNSUPPORTED }

/** True when decorative motion is off ([LocalEffects] is REDUCED). */
val reducedEffects: Boolean
    @Composable @ReadOnlyComposable get() = LocalEffects.current == EffectsLevel.REDUCED

/**
 * An HP bar's animation: today's spring (the default of `animateFloatAsState`) with full effects; a jump with reduced
 * effects.
 */
@Composable
@ReadOnlyComposable
fun hpBarSpec(): AnimationSpec<Float> = if (reducedEffects) snap() else spring()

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

/**
 * While [active] and in the composition, the app tells the platform it's loading ([GameModeMonitor.setLoading],
 * `GameManager.setGameState`, API 33+). Balanced: leaving the composition ends it.
 */
@Composable
fun MarkLoading(active: Boolean) {
    val monitor = (LocalContext.current.applicationContext as? RuneRaidApp)?.gameMode ?: return
    DisposableEffect(active, monitor) {
        if (active) monitor.setLoading(true)
        onDispose { if (active) monitor.setLoading(false) }
    }
}
