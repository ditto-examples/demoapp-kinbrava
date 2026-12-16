package com.ditto.runeraid.replay

import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.rules.Balance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArenaReplayTest {
    private val balance = Balance.default

    @Test
    fun fixedScriptIsHeldAffordableAndMatchesTheGoldenHpTrace() {
        val engine = ArenaReplayEngine(balance, 10_000)
        val expected = listOf(
            500L to (250 to 276),
            1_000L to (208 to 276),
            2_000L to (208 to 272),
            2_500L to (208 to 268), // Poison ticks before the blocked Frost Lance.
            3_000L to (245 to 268),
            4_000L to (245 to 234),
            4_500L to (231 to 234),
            6_000L to (231 to 226),
            6_500L to (219 to 226),
            8_000L to (219 to 204),
            8_500L to (177 to 204),
            10_500L to (165 to 200),
            11_000L to (165 to 170),
            12_500L to (151 to 170),
            13_000L to (151 to 162),
            14_500L to (143 to 158),
            15_000L to (143 to 140),
            16_500L to (101 to 136),
            18_000L to (101 to 106),
            18_500L to (89 to 106),
            20_000L to (89 to 98),
            20_500L to (75 to 98),
            22_000L to (75 to 76),
            22_500L to (67 to 76),
            24_500L to (25 to 72),
            25_000L to (25 to 42),
            26_500L to (13 to 42),
            27_000L to (13 to 34),
            28_500L to (0 to 30),
        )
        val casts = ArenaReplay.events.filterIsInstance<ArenaReplayEvent.Cast>()
        assertEquals(expected.map { it.first }, casts.map { it.atMs })
        for ((event, wanted) in casts.zip(expected)) {
            val frame = engine.advanceTo(event.atMs)
            assertEquals(wanted.second, frame.local.hp to frame.opponent.hp, "${event.side} ${event.cardId} at ${event.atMs}")
        }
    }

    @Test
    fun openingExercisesEveryRequiredCombatAndPresentationCase() {
        val engine = ArenaReplayEngine(balance, 0)
        val frames = ArenaReplay.events.map { engine.advanceTo(it.atMs) }
        val applied = frames.flatMap { it.applied }
        val casts = applied.filter { it.event is ArenaReplayEvent.Cast }

        assertTrue(casts.any { it.hit?.weakness == true })
        assertTrue(casts.any { it.hit?.blocked == true })
        assertTrue(casts.any { it.event.let { e -> e is ArenaReplayEvent.Cast && e.cardId == "bandage" } })
        assertTrue(frames.any { it.opponent.poisoned })
        assertTrue(frames.any { it.local.shielded })
        assertTrue(ArenaReplay.events.filterIsInstance<ArenaReplayEvent.Aim>().any {
            it.side == ArenaReplaySide.OPPONENT && it.atMs in ArenaReplay.DENSE_START_MS..ArenaReplay.DENSE_END_MS
        })
        assertEquals(ArenaReplay.FINISH_MS, frames.last().elapsedMs)
        assertEquals(ArenaResult.LOSE, frames.last().result)
    }

    @Test
    fun finalTotalsIncludePoisonAndReportedOverkill() {
        val frame = ArenaReplayEngine(balance, 0).advanceTo(ArenaReplay.FINISH_MS)
        assertEquals(ArenaResult.LOSE, frame.result)
        assertEquals(0, frame.local.hp)
        assertEquals(250, frame.local.maxHp)
        assertEquals(30, frame.opponent.hp)
        assertEquals(300, frame.opponent.maxHp)
        assertEquals(218, frame.localDamageDealt) // Direct damage; 52 more came from poison.
        assertEquals(5, frame.localWeaknessHits)
        assertEquals(288, frame.opponentDamageDealt) // Includes the final 14 into 13 HP.
        assertEquals(4, frame.opponentWeaknessHits)
    }

    @Test
    fun twoExecutionsAndDifferentAdvanceSchedulesAgree() {
        fun run(): List<ArenaReplayFrame> {
            val engine = ArenaReplayEngine(balance, 123_000)
            return (0..ArenaReplay.FINISH_MS step 33).map { engine.advanceTo(it) } +
                engine.advanceTo(ArenaReplay.FINISH_MS)
        }
        assertEquals(run(), run())

        val oneShot = ArenaReplayEngine(balance, 0).advanceTo(ArenaReplay.FINISH_MS)
        val stepped = run().last()
        assertEquals(oneShot.copy(applied = emptyList()), stepped.copy(applied = emptyList()))
    }

    @Test
    fun knockoutFreezesTheReplayAndRejectsNothingAfterIt() {
        val engine = ArenaReplayEngine(balance, 0)
        val finished = engine.advanceTo(ArenaReplay.FINISH_MS)
        val later = engine.advanceTo(60_000)
        assertTrue(later.applied.isEmpty())
        assertEquals(finished.copy(applied = emptyList()), later)
        assertEquals(0, later.local.hp)
        assertEquals(30, later.opponent.hp)
    }

    @Test
    fun replayFailsLoudlyAgainstAnotherBalanceGeneration() {
        val changed = balance.copy(version = balance.version + 1)
        assertFailsWith<IllegalArgumentException> { ArenaReplayEngine(changed, 0) }
    }

    @Test
    fun countdownAndDenseWindowMetadataAreFixed() {
        assertEquals(3_000, balance.arena.countdownMs)
        assertEquals(250, ArenaReplay.events.first().atMs)
        assertEquals(ArenaReplay.FINISH_MS, ArenaReplay.events.last().atMs)
        assertFalse(ArenaReplay.events.any { it.atMs < 0 })
        assertNull(ArenaReplayEngine(balance, 0).advanceTo(0).result)
    }
}
