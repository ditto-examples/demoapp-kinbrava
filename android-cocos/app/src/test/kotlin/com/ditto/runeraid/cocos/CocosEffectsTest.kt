package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.EffectsChoice
import com.ditto.runeraid.net.EffectsLevel
import com.ditto.runeraid.net.GameModeKind
import com.ditto.runeraid.net.effectsLevel
import com.ditto.runeraid.replay.ArenaReplay
import com.ditto.runeraid.rules.Balance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CocosEffectsTest {
    @Test
    fun effectsGatingMatchesAndroidGameModeRules() {
        assertEquals(EffectsChoice.AUTO, EffectsChoice.fromArg("auto"))
        assertEquals(EffectsChoice.FULL, EffectsChoice.fromArg("FULL"))
        assertEquals(EffectsChoice.REDUCED, EffectsChoice.fromArg("reduced"))
        assertEquals(null, EffectsChoice.fromArg("unknown"))

        assertEquals(GameModeKind.STANDARD, GameModeKind.fromGameManager(1))
        assertEquals(GameModeKind.PERFORMANCE, GameModeKind.fromGameManager(2))
        assertEquals(GameModeKind.BATTERY, GameModeKind.fromGameManager(3))
        assertEquals(GameModeKind.STANDARD, GameModeKind.fromGameManager(4))
        assertEquals(GameModeKind.UNSUPPORTED, GameModeKind.fromGameManager(0))

        assertEquals(EffectsLevel.FULL, effectsLevel(GameModeKind.PERFORMANCE, EffectsChoice.AUTO))
        assertEquals(EffectsLevel.REDUCED, effectsLevel(GameModeKind.STANDARD, EffectsChoice.AUTO))
        assertEquals(EffectsLevel.REDUCED, effectsLevel(GameModeKind.BATTERY, EffectsChoice.AUTO))
        assertEquals(EffectsLevel.REDUCED, effectsLevel(GameModeKind.UNSUPPORTED, EffectsChoice.AUTO))

        assertEquals(EffectsLevel.FULL, effectsLevel(GameModeKind.STANDARD, EffectsChoice.FULL))
        assertEquals(EffectsLevel.REDUCED, effectsLevel(GameModeKind.PERFORMANCE, EffectsChoice.REDUCED))
    }

    @Test
    fun eventBufferIsBoundedAndExpiresStaleEntries() {
        val buffer = CocosEventBuffer(maxAgeMs = 1_000L, maxCount = 3)
        fun ev(seq: Long) = CocosPresentationEvent(
            seq = seq,
            kind = CocosEventKind.HIT,
            actor = CocosEventSide.LOCAL,
            target = CocosEventSide.OPPONENT,
            amount = seq.toInt() * 10,
        )

        buffer.add(100L, ev(1))
        buffer.add(200L, ev(2))
        buffer.add(300L, ev(3))
        buffer.add(400L, ev(4))
        assertEquals(listOf(2L, 3L, 4L), buffer.snapshot(400L).map { it.seq })

        assertEquals(listOf(3L, 4L), buffer.snapshot(1_250L).map { it.seq })
        assertTrue(buffer.snapshot(2_000L).isEmpty())
    }

    @Test
    fun replayControllerEmitsMonotonicPresentationEventsAndPropagatesReducedEffects() {
        val scheduler = object : CocosReplayScheduler {
            override fun postDelayed(delayMs: Long, runnable: Runnable) = Unit
            override fun cancel(runnable: Runnable) = Unit
        }
        var nowMs = 10_000L
        val snapshots = mutableListOf<CocosReplaySnapshot>()
        val controller = CocosReplayController(
            scheduler = scheduler,
            now = { nowMs },
            balance = Balance.default,
            initialViewport = CocosReplayViewport.fromPixels(390, 844, 1f, 1f),
            initialReducedEffects = false,
            onSnapshot = snapshots::add,
        )
        assertTrue(controller.start(ArenaReplay.ID))
        assertFalse(snapshots.last().reducedEffects)

        controller.setReducedEffects(true)
        assertTrue(snapshots.last().reducedEffects)

        controller.beginLive(nowMs)
        val seenSeqs = mutableListOf<Long>()
        val seenKinds = mutableSetOf<CocosEventKind>()
        for (event in ArenaReplay.events) {
            nowMs = 10_000L + event.atMs
            controller.tickOnce(nowMs)
            for (ev in snapshots.last().events) {
                if (seenSeqs.isEmpty() || ev.seq > seenSeqs.last()) {
                    seenSeqs.add(ev.seq)
                    seenKinds.add(ev.kind)
                }
            }
        }
        assertTrue(seenSeqs.size >= 4)
        assertEquals(seenSeqs, seenSeqs.sorted())
        assertTrue(CocosEventKind.CAST in seenKinds)
        assertTrue(CocosEventKind.HIT in seenKinds)
        assertTrue(CocosEventKind.KO in seenKinds)
        controller.stop()
    }
}
