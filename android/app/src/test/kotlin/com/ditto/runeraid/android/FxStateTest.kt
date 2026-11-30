package com.ditto.runeraid.android

import com.ditto.runeraid.net.FxEffect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame

/** The effects state (Fx.kt): what's kept and published when nothing draws or prunes it. */
class FxStateTest {
    private data class Spark(override val durationMs: Long, override val carriesInfo: Boolean = false,
                             override val loops: Boolean = false) : FxEffect

    private var clock = 0L
    private fun state() = FxState<Spark>(clock = { clock })

    @Test
    fun reducedEffectsDropDecorativeEffectsAtAddSoNothingGrows() {
        val fx = state()
        fx.reduced = true
        val published = fx.entries
        repeat(10_000) { clock += 10; fx.add(Spark(400)) }
        assertEquals(0, fx.timeline.size)
        assertSame(published, fx.entries, "nothing published, so no recomposition")
        fx.add(Spark(400, carriesInfo = true))
        assertEquals(1, fx.timeline.size, "an effect that carries information still shows")
    }

    @Test
    fun switchingToReducedDropsLiveDecorativeEffectsIncludingLoops() {
        val fx = state()
        fx.add(Spark(400)); fx.add(Spark(1_000, loops = true)); fx.add(Spark(400, carriesInfo = true))
        fx.reduced = true
        assertEquals(listOf(true), fx.entries.map { it.effect.carriesInfo })
    }

    @Test
    fun addPrunesEndedEffectsWhenNoClockRuns() {
        // Full effects, but no FxLayer/FxCanvas composed: no clock prunes, so add() must.
        val fx = state()
        repeat(10_000) { clock += 100; fx.add(Spark(400)) }
        assertEquals(4, fx.timeline.size, "only the effects still alive (400 ms / 100 ms apart)")
        assertEquals(4, fx.entries.size)
    }

    @Test
    fun sameEffectAtTheSameTimeGetsDistinctIds() {
        val fx = state()
        val s = Spark(400)
        fx.add(s, atMs = 0); fx.add(s, atMs = 0)
        val (a, b) = fx.entries
        assertEquals(a.effect, b.effect); assertEquals(a.atMs, b.atMs)
        assertNotEquals(a.id, b.id)
    }
}
