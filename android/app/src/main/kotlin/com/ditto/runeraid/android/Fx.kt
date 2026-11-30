package com.ditto.runeraid.android

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.DpSize
import com.ditto.runeraid.net.FxEffect
import com.ditto.runeraid.net.FxTimeline
import com.ditto.runeraid.net.fxShows
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

// The pattern for new effects on Android (docs/superpowers/specs/2026-11-22-android-fight-performance-design.md,
// "Decided 6"; docs/guide/06, "Adding an effect on Android"):
// - an [FxState] holds the effects (an [FxTimeline]) and a frame clock that runs only while one of them is alive;
// - [FxLayer] gives each effect its own small layer and animates it only through `graphicsLayer` properties
//   (ModulateAlpha: no offscreen buffer), so a frame changes layer properties and records nothing;
// - [FxCanvas] is a small, sized canvas in its own layer, for real particles that must be drawn each frame;
// - with reduced effects ([LocalEffects]) both show nothing, and run no clock, unless the effect carries information.
// Never a full-screen effects canvas. PopLayer already follows this pattern and stays as it is. Android only.

/**
 * One layer's effects: add them here ([add]) from an event, and draw them with [FxLayer] or [FxCanvas]. Main thread
 * only. Make one per layer with [rememberFx], and draw it with **one** composable: each [FxLayer] / [FxCanvas] runs
 * its own frame clock for the state it draws, so two of them on one state would write its clock twice a frame.
 */
class FxState<E : FxEffect>(
    /** Uptime ms; a test passes its own. */
    private val clock: () -> Long = { SystemClock.uptimeMillis() },
) {
    internal val timeline = FxTimeline<E>()

    /**
     * The effects level of the composable that draws this state (it sets it after each composition). With reduced
     * effects, decorative effects are never kept: nothing would draw or prune them.
     */
    internal var reduced = false
        set(value) {
            if (field == value) return
            field = value
            if (value && timeline.removeIf { !fxShows(it, true) }) publish()
        }

    /** What's composed: replaced on add, remove and when one ends, so composition changes only then. */
    internal var entries by mutableStateOf<List<FxTimeline.Entry<E>>>(emptyList())
        private set

    /** The clock the layers read in draw (uptime ms), written once a frame while an effect is alive. */
    internal val now = mutableLongStateOf(clock())

    /** Adds [effect], starting at [atMs] (now by default; uptime ms). */
    fun add(effect: E, atMs: Long = clock()) {
        // An effect this level won't show is dropped here: no clock would ever prune it, and adding it would
        // recompose the layer for nothing.
        if (!fxShows(effect, reduced)) return
        val t = clock()
        // Drop the ended ones first, so the list stays bounded even while no FxLayer/FxCanvas (and so no clock) runs.
        timeline.prune(t)
        // The new effect's first frame draws at its start, not at the clock's last (possibly old) write.
        now.longValue = t
        timeline.add(effect, atMs)
        publish()
    }

    /** Removes [effect] (a loop, or an effect cut short). */
    fun remove(effect: E) {
        if (timeline.remove(effect)) publish()
    }

    fun clear() {
        if (timeline.size == 0) return
        timeline.clear()
        publish()
    }

    internal fun publish() {
        entries = timeline.entries
    }
}

/** A new [FxState], kept across recompositions. */
@Composable
fun <E : FxEffect> rememberFx(): FxState<E> = remember { FxState() }

/**
 * The frame clock of [fx]: writes [FxState.now] once a frame while a shown effect is alive or scheduled, then stops.
 * It restarts when an effect is added, and drops the ended ones (one recomposition per end).
 */
@Composable
private fun <E : FxEffect> FxClock(fx: FxState<E>, reduced: Boolean) {
    SideEffect { fx.reduced = reduced }
    LaunchedEffect(fx, reduced) {
        snapshotFlow { fx.entries }.collectLatest { entries ->
            if (entries.none { fxShows(it.effect, reduced) }) return@collectLatest
            // Nothing alive yet (every effect starts later): sleep until the first one starts.
            val first = entries.filter { fxShows(it.effect, reduced) }.minOf { it.atMs }
            val wait = first - SystemClock.uptimeMillis()
            if (wait > 0) delay(wait)
            while (true) {
                val t = withFrameMillis { SystemClock.uptimeMillis().also { fx.now.longValue = it } }
                // One ended: publish the rest; collectLatest starts again with them (or stops when none is left).
                if (fx.timeline.prune(t)) {
                    fx.publish()
                    break
                }
            }
        }
    }
}

/**
 * Each effect of [fx] in its own small layer, animated only through layer properties. [content] draws one effect and
 * must put `layer` on its root (after its position, e.g. `Modifier.align(…).then(layer).size(…)`); the content
 * itself is static. [transform] sets the layer's properties for the effect at `progress` (alpha, scale, rotation,
 * translation); it runs in the draw phase on every frame, so it must not allocate. The effect is hidden before it
 * starts. Reduced effects: only effects that carry information show.
 */
@Composable
fun <E : FxEffect> FxLayer(
    fx: FxState<E>,
    modifier: Modifier = Modifier,
    transform: GraphicsLayerScope.(effect: E, progress: Float) -> Unit,
    content: @Composable BoxScope.(effect: E, layer: Modifier) -> Unit,
) {
    val reduced = reducedEffects
    FxClock(fx, reduced)
    val entries = fx.entries
    Box(modifier) {
        for (entry in entries) {
            if (!fxShows(entry.effect, reduced)) continue
            key(entry.id) {
                val layer = Modifier.graphicsLayer {
                    // ModulateAlpha: the alpha goes on each drawing, with no offscreen buffer (no saveLayer).
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    val p = fx.timeline.progress(entry, fx.now.longValue)
                    if (p == null) alpha = 0f else transform(entry.effect, p)
                }
                content(entry.effect, layer)
            }
        }
    }
}

/**
 * Real particles: a canvas of [size] in its own layer that draws every alive effect of [fx] at its progress, each
 * frame while one is alive. Keep it small (the particles' area, never the screen) and the drawing cheap: a few
 * primitives per effect, no allocation. Reduced effects: only effects that carry information are drawn.
 */
@Composable
fun <E : FxEffect> FxCanvas(
    fx: FxState<E>,
    size: DpSize,
    modifier: Modifier = Modifier,
    draw: DrawScope.(effect: E, progress: Float) -> Unit,
) {
    val reduced = reducedEffects
    FxClock(fx, reduced)
    // Its own layer, so a frame re-records only this small canvas.
    Spacer(modifier.size(size).graphicsLayer().drawBehind {
        val now = fx.now.longValue
        // The published snapshot (replaced only on add / end), walked by index: nothing is allocated per frame.
        val entries = fx.entries
        for (i in entries.indices) {
            val entry = entries[i]
            if (!fxShows(entry.effect, reduced)) continue
            val p = fx.timeline.progress(entry, now) ?: continue
            draw(entry.effect, p)
        }
    })
}
