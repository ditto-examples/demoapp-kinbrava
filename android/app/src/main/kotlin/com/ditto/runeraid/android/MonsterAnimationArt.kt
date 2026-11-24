package com.ditto.runeraid.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.ditto.runeraid.net.MonsterAnimation
import com.ditto.runeraid.net.MonsterAnimator
import com.ditto.runeraid.net.SharedDecodes
import com.ditto.runeraid.net.StreamHub
import com.ditto.runeraid.net.TableClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Animated monsters (Adam Fish) on the phone: the description and sheets from assets/animations (tools/art/install_art.py).
 * Each sheet is decoded once, off the main thread, and shared while any tile shows the monster; a few seconds after the
 * last one goes (a fold/unfold recreates it at once) the bitmaps are recycled. Frames are cropped to the figure, so the
 * four clips and the idle hold about 13 MB. Twin of `MonsterAnimations` in apple/Packages/RRNet (MonsterAnimationArt.swift).
 */
object MonsterAnimations {
    class Loaded(val animation: MonsterAnimation, val idle: ImageBitmap, val clips: List<ImageBitmap>) {
        internal val bitmaps: List<Bitmap> = (listOf(idle) + clips).map { it.asAndroidBitmap() }
    }

    private lateinit var appContext: Context
    private val descriptions = HashMap<Int, MonsterAnimation?>()
    private val main = Handler(Looper.getMainLooper())
    /** How long decoded sheets outlive their last tile (a fold, a recomposition, the next room's tile). */
    private const val RELEASE_AFTER_MS = 5_000L

    fun init(context: Context) { appContext = context.applicationContext }

    /** The monster's description, or null when it has none (read once per wire id). */
    @Synchronized
    fun description(wireId: Int): MonsterAnimation? {
        if (descriptions.containsKey(wireId)) return descriptions[wireId]
        val parsed = if (!::appContext.isInitialized) null else try {
            appContext.assets.open("animations/monster_$wireId.json").bufferedReader().use { MonsterAnimation.parse(it.readText()) }
        } catch (_: java.io.IOException) {
            null
        }
        descriptions[wireId] = parsed
        return parsed
    }

    /** Decoded sheets by wire id, shared while any tile holds them (SharedDecodes: the lifecycle, unit tested). */
    private val shared = SharedDecodes<Loaded>(
        recycle = { l ->
            l.bitmaps.forEach { it.recycle() }
            Log.i(StreamHub.TAG, "animation ${l.animation.monster}: sheets released")
        },
        schedule = { task -> main.postDelayed(task, RELEASE_AFTER_MS) },
    )

    /**
     * Holds the monster's sheets while the caller's coroutine (a tile's effect) lives: decoded once on an IO thread unless
     * another tile has them, [onLoaded] when they're in, released (and recycled [RELEASE_AFTER_MS] after the last tile)
     * when it ends, even if it ends during the first decode.
     */
    suspend fun hold(wireId: Int, onLoaded: (Loaded?) -> Unit) {
        val animation = description(wireId) ?: return onLoaded(null)
        shared.hold(wireId, decode = { withContext(Dispatchers.IO) { decode(animation) } }, onLoaded = onLoaded)
    }

    private fun decode(a: MonsterAnimation): Loaded? {
        val made = mutableListOf<Bitmap>()
        return try {
        // HARDWARE bitmaps live in GPU memory: uploaded once here, off the main thread, so neither the first draw of a
        // clip nor the app heap pays for them. ARGB_8888 if the device can't make one.
        fun sheet(name: String): ImageBitmap {
            fun load(config: Bitmap.Config) = appContext.assets.open("animations/$name").use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inPreferredConfig = config; inScaled = false })
            }
            val bitmap = load(Bitmap.Config.HARDWARE) ?: load(Bitmap.Config.ARGB_8888)!!.also { it.prepareToDraw() }
            made += bitmap
            return bitmap.asImageBitmap()
        }
        val started = SystemClock.elapsedRealtime()
        Loaded(a, sheet(a.idle.sheet), a.clips.map { sheet(it.sheet) }).also { l ->
            val bytes = l.bitmaps.sumOf { it.allocationByteCount.toLong() }
            Log.i(StreamHub.TAG, "animation ${a.monster}: ${l.bitmaps.size} sheets decoded in ${SystemClock.elapsedRealtime() - started} ms, ${bytes / 1024} KB")
        }
    } catch (t: Throwable) {
        // A sheet missing or unreadable: the ones already decoded go back now.
        made.forEach { it.recycle() }
        Log.e(StreamHub.TAG, "animation ${a.monster}: sheets missing or unreadable: $t")
        null
    }
    }
}

/**
 * The monster's current frame. The clip's whole sheet is drawn once in its own layer, inside a window the size of one
 * cell that clips it; each pose moves the sheet layer (`graphicsLayer { translationX/Y }`) so the window shows that cell.
 * A pose change is then a property change only (nothing is re-recorded); a new clip (twice a move) swaps the sheet.
 * The pose follows the States: each State (its ability, countdown, freeze and arrival time) restarts the pose loop, which
 * sleeps exactly until the pose next changes ([MonsterAnimator.msUntilNextChange]: 3.25 s through the idle's open-eyes
 * cell, a wind-up's frame, forever while frozen), then waits for a frame. Nothing is allocated per pose. The State is read
 * in the loop only, so a State never recomposes the art. A telegraph's clip seeks to the wind-up's progress, so a phone that
 * joins or reconnects mid-move lands on it. Until the sheets are decoded the static sprite ([fallback], the same idle
 * frame) shows. [beatStartsMs]: shared `AbilityCounts.beatStartsMs` (Always Rock's count).
 * Reduced effects ([LocalEffects]): only the idle still (its first cell) is drawn and no pose loop runs at all.
 */
@Composable
fun AnimatedMonsterArt(
    m: TableClient.MonsterView,
    /** [m] as the latest State has it (null: use [m]); read only in the loop, so a State never recomposes the art. */
    live: () -> TableClient.MonsterView?,
    /** When the latest State arrived (elapsedRealtime), the clip clock; read only in the loop. */
    receivedAtMs: () -> Long,
    animation: MonsterAnimation,
    wireId: Int,
    fallback: ImageBitmap?,
    alpha: Float,
    colorFilter: ColorFilter?,
    beatStartsMs: (ability: Int, windupMs: Long) -> List<Long>,
    modifier: Modifier,
) {
    var loaded by remember(wireId) { mutableStateOf<MonsterAnimations.Loaded?>(null) }
    // Until the sheets are in (or known missing), the platform hears the app is loading (GameModeMonitor.setLoading).
    var arrived by remember(wireId) { mutableStateOf(false) }
    LaunchedEffect(wireId) { MonsterAnimations.hold(wireId) { loaded = it; arrived = true } }
    MarkLoading(!arrived)
    val reduced = reducedEffects
    val animator = remember(animation) { MonsterAnimator(animation) }
    val latest by rememberUpdatedState(m)
    val latestLive by rememberUpdatedState(live)
    val latestAt by rememberUpdatedState(receivedAtMs)
    val latestBeats by rememberUpdatedState(beatStartsMs)
    val pose = remember(animator) { mutableIntStateOf(animator.frameAt(SystemClock.elapsedRealtime())) }
    LaunchedEffect(animator, reduced) {
        if (reduced) return@LaunchedEffect
        var beatsFor = 0
        var beatsWindup = -1
        var beats: List<Long> = emptyList()
        // One observation per State: the ability, its countdown, the freeze and the State's arrival, read together from
        // the same State (snapshotFlow: a new value only when one of them changes).
        snapshotFlow {
            val now = latestLive() ?: latest
            PoseObservation(if (now.alive) now.ability else 0, now.abilityMs, now.abilityWindupMs, now.frozen, latestAt())
        }.collectLatest { o ->
            if (o.ability != beatsFor || o.windupMs != beatsWindup) {
                beatsFor = o.ability
                beatsWindup = o.windupMs
                beats = if (o.ability == 0) emptyList() else latestBeats(o.ability, o.windupMs.toLong())
            }
            animator.observe(o.ability, o.msLeft, o.windupMs, o.frozen, beats, o.atMs)
            // The pose loop: show the pose, sleep until it changes, then wait for the frame that shows the next one.
            while (true) {
                val now = SystemClock.elapsedRealtime()
                val f = animator.frameAt(now)
                if (f != pose.intValue) pose.intValue = f
                val wait = animator.msUntilNextChange(now)
                if (wait == Long.MAX_VALUE) awaitCancellation()
                delay(wait)
                withFrameNanos { }
            }
        }
    }
    val l = loaded
    if (l == null) {
        Canvas(modifier) {
            val side = min(size.width, size.height)
            val left = (size.width - side) / 2f
            val top = (size.height - side) / 2f
            fallback?.let {
                drawImage(it, srcOffset = IntOffset.Zero, srcSize = IntSize(it.width, it.height),
                    dstOffset = IntOffset(left.roundToInt(), top.roundToInt()), dstSize = IntSize(side.roundToInt(), side.roundToInt()),
                    alpha = alpha, colorFilter = colorFilter, filterQuality = FilterQuality.None)
            }
        }
        return
    }
    val a = l.animation
    // The clip (which sheet) is read here: it changes twice a move. The cell is read only in the sheet layer's block.
    val clip by remember(pose, reduced) { derivedStateOf { if (reduced) -1 else MonsterAnimator.clipOf(pose.intValue) } }
    val c = if (clip >= 0 && clip < l.clips.size) a.clips[clip] else null
    val image = if (c != null) l.clips[clip] else l.idle
    val columns = c?.columns ?: a.idle.columns
    val crop = c?.crop ?: a.idle.crop
    val still = a.idle.cells.firstOrNull() ?: 0
    // The sheet's whole cells (every sheet is a whole number of crops).
    val sheetCols = (image.width / crop.w).coerceAtLeast(1)
    val sheetRows = (image.height / crop.h).coerceAtLeast(1)
    Layout(
        modifier = modifier,
        content = {
            // The window: one cell, at the crop's place in the square frame; it clips the sheet.
            Box(Modifier.clipToBounds()) {
                Spacer(
                    Modifier
                        .layout { measurable, cc ->
                            // Every cell of the sheet exactly as large as the window, so each pose is a whole-pixel move.
                            val p = measurable.measure(Constraints.fixed(sheetCols * cc.maxWidth, sheetRows * cc.maxHeight))
                            layout(cc.maxWidth, cc.maxHeight) { p.place(0, 0) }
                        }
                        .graphicsLayer {
                            val cell = if (reduced) still else MonsterAnimator.cellOf(pose.intValue)
                            val dw = size.width / sheetCols
                            val dh = size.height / sheetRows
                            translationX = -(cell % columns) * dw
                            translationY = -(cell / columns) * dh
                        }
                        .drawBehind {
                            // The same pixels as drawing the one cell into the window: each crop.w × crop.h cell maps to
                            // exactly one window, nearest-neighbour.
                            drawImage(image, srcOffset = IntOffset.Zero, srcSize = IntSize(sheetCols * crop.w, sheetRows * crop.h),
                                dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                                alpha = alpha, colorFilter = colorFilter, filterQuality = FilterQuality.None)
                        },
                )
            }
        },
    ) { measurables, cs ->
        val w = if (cs.hasBoundedWidth) cs.maxWidth else cs.minWidth
        val h = if (cs.hasBoundedHeight) cs.maxHeight else cs.minHeight
        // As the single drawing was: the square frame centred, the crop at its place, rounded to whole pixels.
        val side = min(w, h).toFloat()
        val left = (w - side) / 2f
        val top = (h - side) / 2f
        val k = side / a.canvas
        val dw = (crop.w * k).roundToInt().coerceAtLeast(1)
        val dh = (crop.h * k).roundToInt().coerceAtLeast(1)
        val window = measurables[0].measure(Constraints.fixed(dw, dh))
        layout(w, h) { window.place((left + crop.x * k).roundToInt(), (top + crop.y * k).roundToInt()) }
    }
}

/** What one State tells the pose loop ([AnimatedMonsterArt]). */
private data class PoseObservation(val ability: Int, val msLeft: Int, val windupMs: Int, val frozen: Boolean, val atMs: Long)
