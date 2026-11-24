package com.ditto.runeraid.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The `--es arenaMock 2v2` look-only state (ArenaMock): two opponents, a teammate, hero names only, lava_bridge. */
class ArenaMockTest {
    @Test fun twoOpponentsATeammateAndYou() {
        val s = ArenaMock.state2v2(1_000)
        assertEquals(ArenaClient.Phase.Live, s.phase)
        assertEquals(listOf("Vex", "Mara"), listOfNotNull(s.opponent).plus(s.otherOpponents).map { it.name })
        assertEquals(listOf("Gorin"), s.teammates.map { it.name })
        assertEquals(4, s.me?.hand?.size)
        assertEquals("lava_bridge", ArenaStage.pick(s.seed, null).id)
        assertEquals("lava_bridge", ArenaStage.pick(s.seed, "no_such_arena").id)
        assertEquals("frozen_lake", ArenaStage.pick(s.seed, "frozen_lake").id)
    }
    @Test fun yourHandIsYourClassesArenaDeck() {
        val b = com.ditto.runeraid.rules.Balance.default
        for (cls in b.classes) {
            val deck = com.ditto.runeraid.rules.ArenaHero.deck(b, cls.id).map { b.card(it).wireId }.toSet()
            val hand = ArenaMock.state2v2(0, cls.id).me!!.hand
            assertEquals(4, hand.size, cls.id); assertTrue(deck.containsAll(hand), "${cls.id}: $hand not in $deck")
        }
    }
    /** Final review: the mock's Warrior had 360 max HP while the Warrior's PvP HP is 420; every member reads `arenaHp`. */
    @Test fun membersHaveTheirClassesArenaHp() {
        val b = com.ditto.runeraid.rules.Balance.default
        val s = ArenaMock.state2v2(0)
        val opps = listOfNotNull(s.opponent) + s.otherOpponents
        for (o in opps) {
            assertEquals(b.heroClass(o.classId).arenaHp, o.maxHp, o.name); assertTrue(o.hp in 1..o.maxHp, o.name)
        }
        for (t in s.teammates) { assertEquals(b.heroClass(t.classId).arenaHp, t.maxHp, t.name); assertTrue(t.hp in 1..t.maxHp) }
        assertEquals(420, opps.first { it.name == "Mara" }.maxHp)
    }
    @Test fun namesPlayersByHeroNameNeverSlot() {
        val line = ArenaMock.state2v2(0).lastResult!!.text
        assertTrue(line.startsWith("Gorin hit Vex with "), line)
        assertFalse(Regex("\\bP\\d").containsMatchIn(line))
    }
    @Test fun ticksStayInRange() {
        var s = ArenaMock.state2v2(0)
        repeat(400) { s = ArenaMock.tick(s, it + 1) }
        val max = com.ditto.runeraid.rules.Balance.default.power.max * 1000
        assertTrue(s.me!!.powerMilli in 0..max); assertTrue(s.teammates.all { it.powerMilli in 0..max })
        assertTrue(s.opponent!!.hp in 1..s.opponent!!.maxHp)
    }

    /**
     * Review (round 4): the mock's ticker outlived the mock, so a real 1v1 later in the same process got ArenaMock.tick
     * every 100 ms (the clock never ran out, the opponent's HP drifted, power flickered). ArenaClient.leave() now stops
     * the runner first and then resets the state; after that, nothing the mock does may touch the state.
     */
    @Test fun leaveStopsAllMockUpdates() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val state = MutableStateFlow(ArenaClient.UiState())
            val runner = ArenaMockRunner(scope, state, now = { 1_000_000L }, matchMs = { 90_000L })
            runner.start(ArenaMock.state2v2(0))
            assertTrue(runner.running)
            val first = state.value.me!!.powerMilli
            withTimeout(2_000) { while (state.value.me?.powerMilli == first) delay(10) }   // it ticks
            // What ArenaClient.leave() does: stop the runner, then reset; then a real 1v1 goes live in the same process.
            runner.stop()
            state.value = ArenaClient.UiState()
            val real = ArenaClient.UiState(phase = ArenaClient.Phase.Live, liveSinceMs = 5_000,
                opponent = ArenaClient.Opponent("real", "", "Emu", "mage", 4, hp = 300, maxHp = 300),
                me = ArenaMock.state2v2(0).me!!.copy(powerMilli = 3_000))
            state.value = real
            delay(450)   // more than four tick periods
            assertFalse(runner.running)
            assertEquals(real, state.value)   // no clock restart, no HP drift, no power change
            // A tick that raced stop() is a no-op too.
            runner.tickOnce(30)
            assertEquals(real, state.value)
        } finally {
            scope.cancel()
        }
    }
}
