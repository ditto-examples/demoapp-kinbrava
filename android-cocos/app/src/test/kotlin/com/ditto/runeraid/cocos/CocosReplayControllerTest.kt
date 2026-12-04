package com.ditto.runeraid.cocos

import com.ditto.runeraid.replay.ArenaReplay
import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.rules.Balance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CocosReplayControllerTest {
    private class FakeScheduler : CocosReplayScheduler {
        var pending: Runnable? = null
        var delayMs: Long? = null

        override fun postDelayed(delayMs: Long, runnable: Runnable) {
            pending = runnable
            this.delayMs = delayMs
        }

        override fun cancel(runnable: Runnable) {
            if (pending === runnable) pending = null
        }

        fun runPending() {
            val runnable = pending ?: error("No pending replay callback")
            pending = null
            runnable.run()
        }
    }

    private class Fixture(initialMs: Long = 10_000) {
        var nowMs = initialMs
        val scheduler = FakeScheduler()
        val snapshots = mutableListOf<CocosReplaySnapshot>()
        val controller = CocosReplayController(
            scheduler = scheduler,
            now = { nowMs },
            balance = Balance.default,
            initialViewport = CocosReplayViewport.fromPixels(390, 844, 1f, 1f),
            onSnapshot = snapshots::add,
        )
        val latest: CocosReplaySnapshot get() = snapshots.last()

        fun start() {
            assertTrue(controller.start(ArenaReplay.ID))
        }

        fun beginLive() {
            controller.beginLive(nowMs)
        }

        fun tick(elapsedMs: Long) {
            nowMs = 10_000 + elapsedMs
            controller.tickOnce(nowMs)
        }
    }

    @Test
    fun countdownUsesCeilingSecondsThenStartsSixtySixMsTicks() {
        val f = Fixture()
        f.start()

        assertEquals(CocosReplayPhase.COUNTDOWN, f.latest.phase)
        assertEquals(3, f.latest.countdownSeconds)
        assertEquals(listOf("Lava Bridge — 3"), f.latest.message)
        assertEquals("0:00", f.latest.clock)
        assertEquals(250, f.latest.local.hp)
        assertEquals(300, f.latest.opponent.hp)
        assertTrue(f.latest.hand.isEmpty())
        assertEquals("Lava Bridge", f.latest.stageName)
        assertEquals("backgrounds/background_arena_lava_bridge.png", f.latest.stageAsset)
        assertEquals(1_000L, f.scheduler.delayMs)

        val firstRevision = f.latest.revision
        assertFalse(f.controller.start(ArenaReplay.ID))
        assertEquals(firstRevision, f.latest.revision)

        f.nowMs = 11_000
        f.scheduler.runPending()
        assertEquals(2, f.latest.countdownSeconds)
        assertEquals(listOf("Lava Bridge — 2"), f.latest.message)
        assertEquals(1_000L, f.scheduler.delayMs)

        f.nowMs = 12_000
        f.scheduler.runPending()
        assertEquals(1, f.latest.countdownSeconds)
        assertEquals(listOf("Lava Bridge — 1"), f.latest.message)

        f.nowMs = 13_000
        f.scheduler.runPending()
        assertEquals(CocosReplayPhase.LIVE, f.latest.phase)
        assertEquals(0, f.latest.countdownSeconds)
        assertEquals(0, f.latest.elapsedMs)
        assertEquals("3:00", f.latest.clock)
        assertEquals(listOf("Drag a card onto Vex"), f.latest.message)
        assertEquals(4, f.latest.hand.size)
        assertEquals(CocosReplayController.TICK_MS, f.scheduler.delayMs)
    }

    @Test
    fun everyScriptedEventReachesTheGoldenDefeatAndResultDetail() {
        val f = Fixture()
        f.start()
        f.beginLive()
        for (event in ArenaReplay.events) f.tick(event.atMs)

        val result = f.latest
        assertEquals(CocosReplayPhase.FINISHED, result.phase)
        assertEquals(ArenaReplay.FINISH_MS, result.elapsedMs)
        assertEquals(ArenaResult.LOSE.name, result.result)
        assertEquals("You 0/250 HP · Vex 30/300 HP", result.resultDetail)
        assertEquals(listOf("DEFEAT", "You 0/250 HP · Vex 30/300 HP"), result.message)
        assertEquals("FF7A45", result.messageAccent)
        assertEquals(0, result.local.hp)
        assertEquals(250, result.local.maxHp)
        assertEquals(30, result.opponent.hp)
        assertEquals(300, result.opponent.maxHp)
        assertTrue(result.opponent.incomingCard == null)
        assertFalse(result.opponent.incomingVisible)
        assertFalse(f.controller.isRunning)
        assertTrue(f.controller.isSessionActive)
        assertNull(f.scheduler.pending)

        val revision = result.revision
        assertFalse(f.controller.start(ArenaReplay.ID))
        f.controller.tickOnce(99_000)
        assertEquals(revision, f.latest.revision)
        assertEquals(result, f.latest)
    }

    @Test
    fun opponentAimCastAndFeedbackMatchTheProductionRunner() {
        val f = Fixture()
        f.start()
        f.beginLive()

        f.tick(250) // Local aim is deliberately not shown on the opponent.
        assertNull(f.latest.opponent.incomingCard)
        f.tick(500)
        assertEquals("Poison Dagger 24 · WEAKNESS ×3", f.latest.message[0])
        assertEquals("Drag a card onto Vex", f.latest.message[1])

        f.tick(750)
        assertEquals("firebolt", f.latest.opponent.incomingCard)
        assertEquals("fire", f.latest.opponent.incomingElement)
        assertEquals("INCOMING! Firebolt (Fire)", f.latest.opponent.incomingText)
        assertTrue(f.latest.opponent.incomingVisible)
        f.tick(1_000)
        assertNull(f.latest.opponent.incomingCard)
        assertNull(f.latest.opponent.incomingElement)
        assertFalse(f.latest.opponent.incomingVisible)
        assertEquals("Vex hit you with Firebolt: 42 · WEAKNESS", f.latest.message[0])

        f.tick(2_000)
        assertEquals("Shadowstep!", f.latest.message[0])
        assertTrue(f.latest.local.chips.any { it.text == "SHIELD UP" })
        f.tick(2_500)
        assertEquals("Blocked Vex's Frost Lance!", f.latest.message[0])

        f.controller.setSelected(true)
        assertEquals("Now tap your opponent", f.latest.message[1])
        f.controller.setSelected(false)
        assertEquals("Drag a card onto Vex", f.latest.message[1])
    }

    @Test
    fun stopFreezesTheSnapshotAndOnlyAnExplicitLaterStartReplacesIt() {
        val f = Fixture()
        f.start()
        f.beginLive()
        f.tick(500)
        val frozen = f.latest

        f.controller.stop()
        assertNull(f.scheduler.pending)
        f.controller.tickOnce(20_000)
        assertEquals(frozen, f.latest)
        assertFalse(f.controller.isSessionActive)

        assertTrue(f.controller.start(ArenaReplay.ID))
        assertEquals(CocosReplayPhase.COUNTDOWN, f.latest.phase)
        assertEquals(0, f.latest.elapsedMs)
        assertTrue(f.latest.revision > frozen.revision)
    }

    @Test
    fun unknownReplayIdFailsWithoutCreatingState() {
        val f = Fixture()
        assertFailsWith<IllegalArgumentException> { f.controller.start("unknown") }
        assertTrue(f.snapshots.isEmpty())
    }
}
