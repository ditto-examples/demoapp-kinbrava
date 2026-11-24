package com.ditto.runeraid.android

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The effects timeline (FxTimeline.kt): what's alive at a time, and how far along it is. */
class FxTimelineTest {
    private data class Spark(val name: String, override val durationMs: Long, override val loops: Boolean = false,
                             override val carriesInfo: Boolean = false) : FxEffect

    @Test
    fun reducedEffectsShowOnlyEffectsThatCarryInformation() {
        assertTrue(fxShows(Spark("deco", 100), reduced = false))
        assertFalse(fxShows(Spark("deco", 100), reduced = true))
        assertTrue(fxShows(Spark("info", 100, carriesInfo = true), reduced = true))
    }

    @Test
    fun progressRunsFromZeroToOneThenTheEffectIsGone() {
        val t = FxTimeline<Spark>()
        val a = Spark("a", 400)
        t.add(a, atMs = 1_000)
        assertEquals(listOf(FxTimeline.Active(a, 0f)), t.active(1_000))
        assertEquals(listOf(FxTimeline.Active(a, 0.5f)), t.active(1_200))
        assertEquals(0.9975f, t.active(1_399).single().progress, 1e-6f)
        assertEquals(emptyList(), t.active(1_400))
        assertEquals(emptyList(), t.active(5_000))
    }

    @Test
    fun anEffectAddedForLaterIsNotActiveYet() {
        val t = FxTimeline<Spark>()
        t.add(Spark("a", 100), atMs = 500)
        assertEquals(emptyList(), t.active(499))
        assertFalse(t.isEmpty(499), "scheduled, so the clock keeps running")
        assertEquals(1, t.active(500).size)
    }

    @Test
    fun activeKeepsTheOrderTheEffectsWereAddedIn() {
        val t = FxTimeline<Spark>()
        val a = Spark("a", 1_000); val b = Spark("b", 100); val c = Spark("c", 1_000)
        t.add(a, 0); t.add(b, 0); t.add(c, 50)
        assertEquals(listOf(a, b, c), t.active(60).map { it.effect })
        assertEquals(listOf(a, c), t.active(150).map { it.effect })
    }

    @Test
    fun pruneDropsOnlyExpiredEffectsAndKeepsTheOrder() {
        val t = FxTimeline<Spark>()
        val a = Spark("a", 1_000); val b = Spark("b", 100); val c = Spark("c", 1_000); val d = Spark("d", 200)
        t.add(a, 0); t.add(b, 0); t.add(c, 0); t.add(d, 0)
        assertTrue(t.prune(150), "b expired")
        assertEquals(listOf(a, c, d), t.entries.map { it.effect })
        assertFalse(t.prune(150), "nothing more to drop")
        assertTrue(t.prune(200))
        assertEquals(listOf(a, c), t.entries.map { it.effect })
    }

    @Test
    fun isEmptyOnceEveryEffectHasExpired() {
        val t = FxTimeline<Spark>()
        assertTrue(t.isEmpty(0))
        t.add(Spark("a", 100), 0); t.add(Spark("b", 300), 100)
        assertFalse(t.isEmpty(0))
        assertFalse(t.isEmpty(399))
        assertTrue(t.isEmpty(400))
        t.prune(400)
        assertEquals(emptyList(), t.entries)
    }

    @Test
    fun aLoopingEffectWrapsAndNeverExpiresUntilRemoved() {
        val t = FxTimeline<Spark>()
        val s = Spark("s", 1_000, loops = true)
        t.add(s, 0)
        assertEquals(0.25f, t.active(2_250).single().progress, 1e-6f)
        assertEquals(0f, t.active(3_000).single().progress, 1e-6f)
        assertFalse(t.prune(1_000_000))
        assertFalse(t.isEmpty(1_000_000))
        t.remove(s)
        assertTrue(t.isEmpty(1_000_000))
    }

    @Test
    fun aZeroLengthEffectIsNeverActive() {
        val t = FxTimeline<Spark>()
        t.add(Spark("z", 0), 0)
        assertEquals(emptyList(), t.active(0))
        assertTrue(t.isEmpty(0))
    }
}
