package com.ditto.runeraid.bot

import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.Difficulty
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SimHostTest {
    private val b = Balance.default
    private val four = listOf("warrior", "mage", "cleric", "rogue").map { it to BotSkill.GOOD }

    /**
     * A Good party of four can win Easy: the boss falls, after every room, and they counter telegraphs.
     * Today's numbers win only some seeds; Task 6 tunes balance.json to the gates (Good ≥ 90 % on
     * Easy), then [aGoodPartyOfFourWinsEasyMostly] turns on.
     */
    @Test fun aGoodPartyOfFourWinsEasy() {
        val results = (1L..5L).map { SimHost(b, Difficulty.EASY, four, seed = it).run() }
        assertTrue(results.any { it.victory }, "victories: ${results.map { it.victory }}")
        results.filter { it.victory }.forEach { assertEquals(b.difficulties.getValue(Difficulty.EASY).rooms.size + 1, it.roomsCleared) }
        assertTrue(results.sumOf { it.telegraphs } > 0, "no telegraphs seen")
        assertTrue(results.sumOf { it.countered } > 0, "nothing countered")
    }

    @Test fun aGoodPartyOfFourWinsEasyMostly() {
        val results = (1L..10L).map { SimHost(b, Difficulty.EASY, four, seed = it).run() }
        assertTrue(results.count { it.victory } >= 8, "victories: ${results.map { it.victory }}")
    }

    /** Themed runs: the simulator plays the host's draw (same seed, same monsters), never a monster twice, and says which wing. */
    @Test fun theSameSeedDrawsTheSameRunWithNoRepeats() {
        for (d in Difficulty.entries) {
            val a = SimHost(b, d, four, seed = 11).run()
            val again = SimHost(b, d, four, seed = 11).run()
            assertEquals(a.roomMonsters, again.roomMonsters, "$d")
            assertTrue(a.roomMonsters.isNotEmpty())
            val all = a.roomMonsters.flatten()
            assertEquals(all.size, all.toSet().size, "$d repeats a monster: ${a.roomMonsters}")
            val group = b.difficulties.getValue(d).group
            assertTrue(all.all { w -> b.monsters.first { it.wireId == w }.group == group }, "$d")
        }
        val easy = SimHost(b, Difficulty.EASY, four, seed = 11).run()
        assertEquals(listOf(com.ditto.runeraid.proto.Wing.WING_CASTLE_GREAT_HALL, com.ditto.runeraid.proto.Wing.WING_CASTLE_CHAPEL_CRYPT,
            com.ditto.runeraid.proto.Wing.WING_CASTLE_THRONE_ROOM).take(easy.roomMonsters.size), easy.roomWings)
        val normal = SimHost(b, Difficulty.NORMAL, four, seed = 11).run()
        assertEquals(listOf(com.ditto.runeraid.proto.Wing.WING_JUNGLE_TRAIL, com.ditto.runeraid.proto.Wing.WING_JUNGLE_RUIN_CROSSING,
            com.ditto.runeraid.proto.Wing.WING_JUNGLE_TEMPLE_COURTYARD, com.ditto.runeraid.proto.Wing.WING_JUNGLE_BOSS_CRATER)
            .take(normal.roomMonsters.size), normal.roomWings)
    }

    @Test fun runsEndWithVictoryOrDefeat() {
        val setups = listOf(
            Difficulty.HARD to listOf("mage" to BotSkill.MASHER),
            Difficulty.NORMAL to four,
            Difficulty.EASY to listOf("warrior" to BotSkill.CASUAL, "cleric" to BotSkill.CASUAL),
        )
        for ((d, party) in setups) {
            val r = SimHost(b, d, party, seed = 7).run()
            assertTrue(!r.timedOut, "$d $party timed out after ${r.runMs} ms")
            assertTrue(r.runMs < SimHost.MAX_RUN_MS)
            assertTrue(r.countered + r.fizzled <= r.telegraphs, "$r")
        }
    }

    @Test fun aRunEndsWithinItsTimeCap() {
        val r = SimHost(b, Difficulty.HARD, four, seed = 7).run(maxMs = 20_000)
        assertTrue(r.runMs <= 20_000, "ran ${r.runMs} ms")
        assertTrue(!r.victory && r.timedOut)
    }

    @Test fun sameSeedSameResult() {
        val a = SimHost(b, Difficulty.NORMAL, four, seed = 11).run()
        val c = SimHost(b, Difficulty.NORMAL, four, seed = 11).run()
        assertEquals(a, c)
    }

    /** Room results: the bots read, tap CONTINUE, and the next room starts before the timeout (once all four have). */
    @Test fun botsContinueFromTheResultsAfterReadingThem() {
        val slowest = BotSkill.GOOD.def(b).readMaxMs
        for (seed in 1L..5L) {
            val r = SimHost(b, Difficulty.EASY, four, seed = seed).run()
            assertTrue(r.resultsMs.isNotEmpty(), "seed $seed: no results screen")
            assertEquals(r.roomsCleared - (if (r.victory) 1 else 0), r.resultsMs.size, "seed $seed: one per cleared room but the boss's")
            r.resultsMs.forEach { ms ->
                assertTrue(ms >= BotSkill.GOOD.def(b).readMinMs, "seed $seed: the next room came before anyone read the results ($ms ms)")
                assertTrue(ms <= slowest + 500, "seed $seed: the results waited $ms ms (bots didn't continue?)")
            }
        }
    }
}
