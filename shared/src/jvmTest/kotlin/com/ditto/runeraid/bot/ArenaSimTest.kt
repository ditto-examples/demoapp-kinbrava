package com.ditto.runeraid.bot

import com.ditto.runeraid.rules.Balance
import kotlin.test.Test
import kotlin.test.assertTrue

class ArenaSimTest {
    private val b = Balance.default
    private val classes = listOf("warrior", "mage", "cleric", "rogue")

    /** Same class on both sides: side A must not have a built-in edge (draws count half). */
    @Test fun mirrorMatchIsNearEven() {
        val score = (1L..200L).sumOf { seed ->
            when (ArenaSim.play(b, "warrior", "warrior", seed).winnerSide) { 0 -> 1.0; null -> 0.5; else -> 0.0 }
        } / 200
        assertTrue(score in 0.40..0.60, "side A won $score of warrior mirrors")
    }

    @Test fun duelAlwaysEnds() {
        val limit = ArenaSim.timeLimitMs(b)
        for (a in classes) for (c in classes) for (seed in 1L..20L) {
            val r = ArenaSim.play(b, a, c, seed)
            assertTrue(r.lengthMs in 0..limit, "$a vs $c seed $seed ran ${r.lengthMs} ms (limit $limit)")
            val w = ArenaSim.duel(b, a, c, seed)
            assertTrue(w == null || w == a || w == c, "$a vs $c seed $seed: winner $w")
        }
    }

    @Test fun tableHasEveryClass() {
        val t = ArenaSim.table(b, matchesPerPair = 10)
        assertTrue(t.keys == classes.toSet(), "classes: ${t.keys}")
        assertTrue(t.values.all { it in 0.0..1.0 }, "rates: $t")
    }
}
