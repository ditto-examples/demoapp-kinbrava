package com.ditto.runeraid.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * An animated monster (Adam Fish): its clips and blinking idle, from `animations/monster_<wireId>.json`, written by
 * tools/art/install_art.py from the approved prepared art (art/hidden_boss_adam). A monster without one keeps its static
 * art. Each sheet holds one clip's frames cropped to [Clip.crop] (a rectangle of the [canvas]-square frame, so every frame
 * keeps its place), [Clip.columns] wide, row-major from the top left.
 *
 * Pure (no Android): parsing and the frame maths are unit tested. Swift twin: `MonsterAnimation` in RRFormat.
 * Presentation only: damage, healing and phase changes come from the host's rules; a clip only follows the State.
 */
class MonsterAnimation(
    val monster: Int,
    /** The square frame every crop is cut from (256). */
    val canvas: Int,
    /** The host's display size in scene units (220). */
    val displayUnits: Int,
    val idle: Idle,
    val clips: List<Clip>,
) {
    data class Rect(val x: Int, val y: Int, val w: Int, val h: Int)

    enum class Mode { WARP, LOOP }

    /** The idle: [frames] are (cell, ms) pairs, repeated (open 3250, half 83, closed 84, half 83). */
    class Idle(val sheet: String, val columns: Int, val crop: Rect, val cells: IntArray, val durationsMs: IntArray) {
        val cycleMs: Int = durationsMs.sum()

        /** The cell showing [nowMs] into the idle (any time base: it repeats). */
        fun cellAt(nowMs: Long): Int {
            if (cycleMs <= 0) return cells.firstOrNull() ?: 0
            var t = (nowMs % cycleMs).let { if (it < 0) it + cycleMs else it }
            for (i in cells.indices) {
                if (t < durationsMs[i]) return cells[i]
                t -= durationsMs[i]
            }
            return cells.last()
        }

        fun cell(index: Int) = Rect((index % columns) * crop.w, (index / columns) * crop.h, crop.w, crop.h)
    }

    /**
     * One move. While its ability winds up: [Mode.WARP] stretches frames [start]..[hit] over the wind-up (each count of a
     * counted ability starts on its [beats] frame), so the strike shows when the host lands it; [Mode.LOOP] plays
     * [start]..[hit] at [fps] and then repeats [loopFrom]..[hit]. Once it lands, [hit] to the last frame play at [fps].
     */
    class Clip(
        val id: String,
        /** The ability wire id that starts it. */
        val ability: Int,
        val sheet: String,
        val columns: Int,
        val frameCount: Int,
        val fps: Int,
        val crop: Rect,
        val mode: Mode,
        val start: Int,
        val hit: Int,
        val loopFrom: Int,
        val beats: List<Int>,
    ) {
        fun cell(frame: Int) = Rect((frame % columns) * crop.w, (frame / columns) * crop.h, crop.w, crop.h)

        /** The frame [elapsedMs] into a [windupMs] wind-up. [beatStartsMs]: shared `AbilityCounts.beatStartsMs`. */
        fun windupFrame(elapsedMs: Long, windupMs: Long, beatStartsMs: List<Long>): Int {
            val e = elapsedMs.coerceAtLeast(0)
            if (mode == Mode.LOOP) {
                val f = start + (e * fps / 1000).toInt()
                if (f <= hit) return f
                val len = hit - loopFrom + 1
                return if (len <= 0) hit else loopFrom + (f - loopFrom) % len
            }
            if (windupMs <= 0 || e >= windupMs) return hit
            // Piecewise linear through (0, start), each beat after the first, and (windup, hit).
            val useBeats = beats.size > 1 && beats.size == beatStartsMs.size
            var t0 = 0L
            var f0 = start
            if (useBeats) {
                for (i in 1 until beats.size) {
                    val t1 = beatStartsMs[i]
                    if (e < t1) return f0 + ((beats[i] - f0) * (e - t0) / (t1 - t0).coerceAtLeast(1)).toInt()
                    t0 = t1
                    f0 = beats[i]
                }
            }
            return f0 + ((hit - f0) * (e - t0) / (windupMs - t0).coerceAtLeast(1)).toInt()
        }

        /** The frame [msSinceLanding] after it landed, or -1 once the clip is over (back to the idle). */
        fun releaseFrame(msSinceLanding: Long): Int {
            val f = hit + (msSinceLanding.coerceAtLeast(0) * fps / 1000).toInt()
            return if (f >= frameCount) -1 else f
        }
    }

    fun clipFor(ability: Int): Clip? = if (ability == 0) null else clips.firstOrNull { it.ability == ability }
    fun clipIndex(ability: Int): Int = if (ability == 0) -1 else clips.indexOfFirst { it.ability == ability }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        private fun rect(a: JsonArray) = Rect(a[0].jsonPrimitive.int, a[1].jsonPrimitive.int, a[2].jsonPrimitive.int, a[3].jsonPrimitive.int)

        /** The description, or null when it is missing a part or unreadable (the monster then keeps its static art). */
        fun parse(text: String): MonsterAnimation? = try {
            val o = json.parseToJsonElement(text).jsonObject
            fun JsonObject.int(k: String) = getValue(k).jsonPrimitive.int
            fun JsonObject.str(k: String) = getValue(k).jsonPrimitive.content
            val i = o.getValue("idle").jsonObject
            val frames = i.getValue("frames").jsonArray.map { it.jsonArray }
            val idle = Idle(i.str("sheet"), i.int("columns"), rect(i.getValue("crop").jsonArray),
                frames.map { it[0].jsonPrimitive.int }.toIntArray(), frames.map { it[1].jsonPrimitive.int }.toIntArray())
            val clips = o.getValue("clips").jsonArray.map { e ->
                val c = e.jsonObject
                Clip(c.str("id"), c.int("ability"), c.str("sheet"), c.int("columns"), c.int("frameCount"), c.int("fps"),
                    rect(c.getValue("crop").jsonArray), if (c.str("mode") == "loop") Mode.LOOP else Mode.WARP,
                    c.int("start"), c.int("hit"), c.int("loopFrom"), c.getValue("beats").jsonArray.map { it.jsonPrimitive.int })
            }
            if (idle.cells.isEmpty() || idle.cycleMs <= 0) null
            else MonsterAnimation(o.int("monster"), o.int("canvas"), o.int("displayUnits"), idle, clips)
        } catch (_: Throwable) {
            null
        }
    }
}

/**
 * Plays one animated monster from the States the phone (or host) gets: the clip of the ability it winds up, seeked to
 * the wind-up's progress (a phone that joins or reconnects mid-move lands on the right frame; a freeze pauses it); once
 * the move lands the rest of the clip, then the idle. An interrupted move (or a monster that died) cuts back to the idle.
 * [observe] at State rate; [frameAt] every frame, which allocates nothing.
 */
class MonsterAnimator(val animation: MonsterAnimation) {
    private enum class Phase { IDLE, WINDUP, RELEASE }

    private var phase = Phase.IDLE
    private var clip = -1
    private var msLeftAt = 0L
    private var windupMs = 0L
    private var frozen = false
    private var observedAt = 0L
    private var releaseAt = 0L
    private var beats: List<Long> = emptyList()

    /**
     * One State: [ability] (0 = none), [msLeft] until it lands and the whole [windupMs], at [atMs] (the time the State
     * arrived, on the clock [frameAt] uses). [beatStartsMs]: `AbilityCounts.beatStartsMs` for a counted move.
     */
    fun observe(ability: Int, msLeft: Int, windupMs: Int, frozen: Boolean, beatStartsMs: List<Long>, atMs: Long) {
        val index = animation.clipIndex(ability)
        if (index >= 0) {
            phase = Phase.WINDUP
            clip = index
            msLeftAt = msLeft.toLong()
            this.windupMs = windupMs.toLong()
            this.frozen = frozen
            observedAt = atMs
            beats = beatStartsMs
            return
        }
        if (phase == Phase.WINDUP) {
            val predictedLeft = msLeftAt - (if (frozen || this.frozen) 0 else atMs - observedAt)
            if (predictedLeft > INTERRUPT_SLACK_MS) {
                phase = Phase.IDLE
                clip = -1
            } else {
                phase = Phase.RELEASE
                releaseAt = observedAt + msLeftAt
            }
        }
    }

    /** The pose at [nowMs]: the clip index (-1 = the idle) and cell, packed (see [clipOf], [cellOf]). */
    fun frameAt(nowMs: Long): Int {
        val f = peek(nowMs)
        // A finished release is forgotten (back to the idle).
        if (phase == Phase.RELEASE && clipOf(f) < 0) {
            phase = Phase.IDLE
            clip = -1
        }
        return f
    }

    /** [frameAt] without changing anything (Swift's `peek(at:)`). */
    private fun peek(nowMs: Long): Int {
        if (phase == Phase.WINDUP) {
            val c = animation.clips[clip]
            val left = (msLeftAt - (if (frozen) 0 else nowMs - observedAt)).coerceIn(0, msLeftAt.coerceAtLeast(0))
            val elapsed = (windupMs - left).coerceIn(0, windupMs.coerceAtLeast(0))
            return pack(clip, c.windupFrame(elapsed, windupMs, beats))
        }
        if (phase == Phase.RELEASE) {
            val f = animation.clips[clip].releaseFrame(nowMs - releaseAt)
            if (f >= 0) return pack(clip, f)
        }
        return pack(-1, animation.idle.cellAt(nowMs))
    }

    /**
     * How long after [nowMs] the pose ([frameAt]) first changes, in whole ms, without another State; [Long.MAX_VALUE]
     * when it never does (a frozen wind-up, or one that has reached its end and holds until the next State). The pose
     * loop sleeps this long between frames, so a 3.25 s idle cell asks for no frame at all in between. The idle and a
     * release are worked out from their cell durations and frame rate; a wind-up (piecewise, with beats) steps the same
     * maths [frameAt] uses over what is left of it. MonsterAnimationTest checks every case against [frameAt], ms by ms.
     */
    fun msUntilNextChange(nowMs: Long): Long {
        when (phase) {
            Phase.WINDUP -> {
                if (frozen) return Long.MAX_VALUE
                // After the wind-up's end the elapsed time stops: the pose holds until the next State.
                val horizon = (msLeftAt - (nowMs - observedAt)).coerceAtMost(msLeftAt)
                val f = peek(nowMs)
                var d = 1L
                while (d <= horizon) {
                    if (peek(nowMs + d) != f) return d
                    d++
                }
                return Long.MAX_VALUE
            }
            Phase.RELEASE -> {
                val c = animation.clips[clip]
                val since = nowMs - releaseAt
                if (c.releaseFrame(since) >= 0) {
                    // Frame k of the rest shows from ceil(k * 1000 / fps) ms after the landing; each differs from the last,
                    // and after the last frame comes the idle (another clip, so a change too).
                    val fps = c.fps.coerceAtLeast(1).toLong()
                    val k = since.coerceAtLeast(0) * fps / 1000
                    return ((k + 1) * 1000 + fps - 1) / fps - since
                }
                return idleMsUntilNextChange(nowMs)
            }
            Phase.IDLE -> return idleMsUntilNextChange(nowMs)
        }
    }

    /** [msUntilNextChange] in the idle: to the end of the current cell, past any following cells that look the same. */
    private fun idleMsUntilNextChange(nowMs: Long): Long {
        val idle = animation.idle
        val cycle = idle.cycleMs.toLong()
        if (cycle <= 0) return Long.MAX_VALUE
        val t = (nowMs % cycle).let { if (it < 0) it + cycle else it }
        var i = 0
        var end = 0L
        while (i < idle.cells.size) {
            end += idle.durationsMs[i]
            if (t < end) break
            i++
        }
        if (i >= idle.cells.size) return Long.MAX_VALUE
        val cell = idle.cells[i]
        // Walk on (around the cycle) until a different cell starts; at most one cycle.
        var d = end - t
        var j = i
        repeat(idle.cells.size) {
            j = (j + 1) % idle.cells.size
            if (idle.cells[j] != cell) return d
            d += idle.durationsMs[j]
        }
        return Long.MAX_VALUE
    }

    companion object {
        /** A move that ends more than this early was interrupted (State arrives at 10–15 Hz, so a landing is within ~100 ms). */
        const val INTERRUPT_SLACK_MS = 300L

        private fun pack(clip: Int, cell: Int) = ((clip + 1) shl 16) or (cell and 0xFFFF)
        fun clipOf(frame: Int): Int = (frame ushr 16) - 1
        fun cellOf(frame: Int): Int = frame and 0xFFFF
    }
}
