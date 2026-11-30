package com.ditto.runeraid.android

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.ditto.runeraid.net.EffectsLevel
import com.ditto.runeraid.net.GameModeKind

// The effects level (docs/superpowers/specs/2026-11-22-android-fight-performance-design.md, "Decided 1";
// docs/guide/06): full effects only in Game Mode PERFORMANCE. Every other mode (standard, battery, unsupported,
// Android < 12) gets reduced effects: no decorative motion, but every number, text, countdown and warning still shows.
// System Configuration's Effects choice (saved) and the `--es effects` launch switch win over Auto. Android only.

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
