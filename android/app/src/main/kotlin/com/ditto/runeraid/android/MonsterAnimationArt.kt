package com.ditto.runeraid.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.Canvas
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
 * The monster's current frame, drawn by index from its clip's sheet on one Canvas. A frame clock ([withFrameNanos]) moves
 * the pose; only a changed pose invalidates the drawing (the state is read in the draw phase), so the raid screen around
 * it doesn't recompose. Nothing is allocated per frame. Until the sheets are decoded the static sprite ([fallback], the
 * same idle frame) shows. The clip follows the State: a telegraph's clip seeks to the wind-up's progress, so a phone that
 * joins or reconnects mid-move lands on it. [beatStartsMs]: shared `AbilityCounts.beatStartsMs` (Always Rock's count).
 */
@Composable
fun AnimatedMonsterArt(
    m: TableClient.MonsterView,
    receivedAtMs: Long,
    animation: MonsterAnimation,
    wireId: Int,
    fallback: ImageBitmap?,
    alpha: Float,
    colorFilter: ColorFilter?,
    beatStartsMs: (ability: Int, windupMs: Long) -> List<Long>,
    modifier: Modifier,
) {
    var loaded by remember(wireId) { mutableStateOf<MonsterAnimations.Loaded?>(null) }
    LaunchedEffect(wireId) { MonsterAnimations.hold(wireId) { loaded = it } }
    val animator = remember(animation) { MonsterAnimator(animation) }
    val latest by rememberUpdatedState(m)
    val latestAt by rememberUpdatedState(receivedAtMs)
    val latestBeats by rememberUpdatedState(beatStartsMs)
    val pose = remember(animator) { mutableIntStateOf(animator.frameAt(SystemClock.elapsedRealtime())) }
    LaunchedEffect(animator) {
        var beatsFor = 0
        var beatsWindup = -1
        var beats: List<Long> = emptyList()
        while (true) {
            withFrameNanos { }
            val now = latest
            val ability = if (now.alive) now.ability else 0
            if (ability != beatsFor || now.abilityWindupMs != beatsWindup) {
                beatsFor = ability
                beatsWindup = now.abilityWindupMs
                beats = if (ability == 0) emptyList() else latestBeats(ability, now.abilityWindupMs.toLong())
            }
            animator.observe(ability, now.abilityMs, now.abilityWindupMs, now.frozen, beats, latestAt)
            val f = animator.frameAt(SystemClock.elapsedRealtime())
            if (f != pose.intValue) pose.intValue = f
        }
    }
    // Its own layer: a new frame re-records only this drawing, not the raid screen around it.
    Canvas(modifier.graphicsLayer()) {
        val side = min(size.width, size.height)
        val left = (size.width - side) / 2f
        val top = (size.height - side) / 2f
        val l = loaded
        if (l == null) {
            fallback?.let {
                drawImage(it, srcOffset = IntOffset.Zero, srcSize = IntSize(it.width, it.height),
                    dstOffset = IntOffset(left.roundToInt(), top.roundToInt()), dstSize = IntSize(side.roundToInt(), side.roundToInt()),
                    alpha = alpha, colorFilter = colorFilter, filterQuality = FilterQuality.None)
            }
            return@Canvas
        }
        val f = pose.intValue
        val clip = MonsterAnimator.clipOf(f)
        val cell = MonsterAnimator.cellOf(f)
        val a = l.animation
        val image: ImageBitmap
        val columns: Int
        val crop: MonsterAnimation.Rect
        if (clip >= 0 && clip < l.clips.size) {
            val c = a.clips[clip]
            image = l.clips[clip]; columns = c.columns; crop = c.crop
        } else {
            image = l.idle; columns = a.idle.columns; crop = a.idle.crop
        }
        val k = side / a.canvas
        drawImage(image,
            srcOffset = IntOffset((cell % columns) * crop.w, (cell / columns) * crop.h), srcSize = IntSize(crop.w, crop.h),
            dstOffset = IntOffset((left + crop.x * k).roundToInt(), (top + crop.y * k).roundToInt()),
            dstSize = IntSize((crop.w * k).roundToInt(), (crop.h * k).roundToInt()),
            alpha = alpha, colorFilter = colorFilter, filterQuality = FilterQuality.None)
    }
}
