package com.ditto.runeraid.net

import com.ditto.runeraid.replay.ArenaReplay
import com.ditto.runeraid.rules.ArenaResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Android adapter for the fixed Stage 0 replay: normal Arena state, fixed identity, no production side effects. */
class ArenaReplayRunnerTest {
    private fun fixture(scope: CoroutineScope, initialMs: Long = 10_000): Pair<ArenaReplayRunner, MutableStateFlow<ArenaClient.UiState>> {
        val state = MutableStateFlow(ArenaClient.UiState())
        return ArenaReplayRunner(scope, state, { initialMs }, log = {}) to state
    }

    @Test
    fun countdownUsesTheFixedIdentityWithoutCreatingAClaim() = runBlocking {
        val (runner, state) = fixture(this)
        runner.start()

        val countdown = assertIs<ArenaClient.Phase.Countdown>(state.value.phase)
        assertEquals(13_000, countdown.untilMs)
        assertEquals(ArenaReplay.SEED, state.value.seed)
        assertEquals("Rook", state.value.localName)
        assertEquals("rogue", state.value.localClassId)
        assertEquals(2, state.value.localPortraitId)
        assertEquals("Vex", state.value.opponent?.name)
        assertEquals(300, state.value.opponent?.hp)
        assertNull(state.value.me)
        assertNull(state.value.claim)
        runner.stop()
    }

    @Test
    fun everyScriptedEventDrivesTheOrdinaryArenaStateToTheGoldenResult() = runBlocking {
        val (runner, state) = fixture(this)
        runner.start()
        runner.beginLive(10_000)

        for (event in ArenaReplay.events) runner.tickOnce(10_000 + event.atMs)

        assertEquals(ArenaClient.Phase.Finished(ArenaResult.LOSE), state.value.phase)
        assertEquals(0, state.value.me?.hp)
        assertEquals(250, state.value.me?.maxHp)
        assertEquals(30, state.value.opponent?.hp)
        assertEquals(300, state.value.opponent?.maxHp)
        assertEquals(10_000, state.value.liveSinceMs)
        assertNull(state.value.claim)
        assertFalse(runner.running)
        assertTrue(state.value.lastHitTaken?.text?.contains("Firebolt") == true)
        runner.stop()
    }

    @Test
    fun anOpponentAimWarnsAndItsCastClearsTheWarning() = runBlocking {
        val (runner, state) = fixture(this)
        runner.start()
        runner.beginLive(10_000)

        runner.tickOnce(10_750)
        assertEquals(runnerBalanceCard("firebolt"), state.value.opponent?.incomingCard)
        assertEquals(10_750, state.value.opponent?.incomingAtMs)
        runner.tickOnce(11_000)
        assertEquals(0, state.value.opponent?.incomingCard)
        assertEquals(0, state.value.opponent?.incomingAtMs)
        runner.stop()
    }

    @Test
    fun stopFreezesTheVisibleStateAndRejectsLaterTicks() = runBlocking {
        val (runner, state) = fixture(this)
        runner.start()
        runner.beginLive(10_000)
        runner.tickOnce(10_500)
        val before = state.value

        runner.stop()
        runner.tickOnce(20_000)

        assertEquals(before, state.value)
        assertFalse(runner.running)
    }

    @Test
    fun aSecondReplayStartReplacesTheFirstCountdown() = runBlocking {
        val (runner, state) = fixture(this)
        runner.start()
        runner.beginLive(10_000)
        runner.tickOnce(10_500)
        runner.start()

        assertIs<ArenaClient.Phase.Countdown>(state.value.phase)
        assertNull(state.value.me)
        assertNull(state.value.lastResult)
        assertNull(state.value.lastHitTaken)
        assertEquals(300, state.value.opponent?.hp)
        runner.stop()
    }

    private fun runnerBalanceCard(id: String): Int = com.ditto.runeraid.rules.Balance.default.card(id).wireId
}
