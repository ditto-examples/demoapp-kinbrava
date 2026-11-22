package com.ditto.runeraid.bot

import com.ditto.runeraid.rules.Balance
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The challenge-engine slice-1 gates (docs/superpowers/plans/2026-11-18-challenge-engine-slice1.md,
 * Global Constraints) on the shipped balance.json: [RUNS] seeded runs per party of 2–4 × difficulty ×
 * the gated skills (Masher, Good, Expert), plus [OFFICE_RUNS] Ditto Office runs of an Expert party of 3, judged by the
 * simulator's own gate table ([evaluateGates]).
 */
class BalanceGatesTest {
    @Test fun everyGatePasses() {
        // Other seeds than the report's (docs/balance-sim.md), so a pass here is a second sample, not a re-run.
        val rows = simulate(Balance.default, GATED_SETUPS, RUNS, seedOffset = SEED_OFFSET) +
            // Ditto Office is one room with two-sided bands: a bigger sample keeps its gates from flapping.
            simulate(Balance.default, OFFICE_GATED_SETUPS, OFFICE_RUNS, seedOffset = SEED_OFFSET)
        val results = evaluateGates(rows)
        val table = results.joinToString("\n")
        println(table)
        assertTrue(results.all { it.pass }, "gates failing (value per party 2 / 3 / 4, *failing*):\n$table")
    }

    private companion object {
        const val RUNS = 60
        const val OFFICE_RUNS = 200
        const val SEED_OFFSET = 1_000_003L
    }
}
