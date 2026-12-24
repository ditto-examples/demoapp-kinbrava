package com.ditto.runeraid.bot

import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.Difficulty
import com.ditto.runeraid.rules.SeededRng
import java.io.File
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The balance simulator: `./gradlew :android:core:simulate` plays [RUNS] headless runs per setup (party of
 * 1–4, mixed classes) × difficulty × skill, each the difficulty's whole run (its rooms, then the
 * boss) until the boss falls, the party wipes, or [SimHost.MAX_RUN_MS]. It writes a Markdown report
 * (the path is the first argument, default docs/balance-sim.md) with a PASS/FAIL table for the
 * challenge-engine gates (docs/superpowers/specs/2026-11-18-challenge-engine-design.md).
 */
private const val RUNS = 200
private val CLASSES = Balance.default.classes.map { it.id }

/** [dittoOffice]: the hidden Ditto Office run (Adam Fish alone, fixed numbers; [difficulty] is only the table's vote). */
internal data class Setup(
    val partySize: Int, val difficulty: Difficulty, val skill: BotSkill, val dittoOffice: Boolean = false,
    /** Ditto Office: the chance (%) the table notices the recovery and goes for the Interrupt (100 = bots always do). */
    val recoveryNoticedPct: Int = 100,
)
internal data class Row(val setup: Setup, val results: List<SimResult>) {
    val victoryPct get() = results.count { it.victory } * 100.0 / results.size
    /** Median length of the runs won (seconds); null when none was. */
    val runSec: Double? get() = results.filter { it.victory }.map { it.runMs / 1000.0 }.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
    val rooms get() = results.map { it.roomsCleared }.average()
    /** Median length (seconds) of room [index] (0-based; the last is the boss) over the runs won; null when none was. */
    fun roomSec(index: Int): Double? = median(results.filter { it.victory }.mapNotNull { it.roomMs.getOrNull(index)?.div(1000.0) })
    val counterPct get() = results.sumOf { it.telegraphs }.let { n -> if (n == 0) 0.0 else results.sumOf { it.countered } * 100.0 / n }
    val fizzlePct get() = results.sumOf { it.telegraphs }.let { n -> if (n == 0) 0.0 else results.sumOf { it.fizzled } * 100.0 / n }
    val timeouts get() = results.count { it.timedOut }
    val falls get() = results.map { it.falls }.average()
    val deaths get() = results.map { it.deaths }.average()
    val saves get() = results.map { it.saves }.average()
    /** Of the runs where the recovery came up: the share it healed / was interrupted. */
    val recoveredPct get() = results.sumOf { it.recoveries }.let { n -> if (n == 0) 0.0 else results.sumOf { it.recovered } * 100.0 / n }
    val recoveryInterruptedPct get() = results.sumOf { it.recoveries }.let { n -> if (n == 0) 0.0 else results.sumOf { it.recoveriesInterrupted } * 100.0 / n }
    /** Share of runs in which the recovery came up at all (Adam fell under 25 % alive). */
    val recoveryRunPct get() = results.count { it.recoveries > 0 } * 100.0 / results.size
}

/**
 * One gate: [skill]'s victory % (or the run time) for [parties] (parties 2–4 unless set). [dittoOffice]: judged on the
 * Ditto Office run instead of [difficulty]'s.
 */
internal class Gate(
    val difficulty: Difficulty, val label: String, val check: (Row) -> Pair<String, Boolean>, val skill: BotSkill,
    val dittoOffice: Boolean = false, val parties: IntRange = GATED_PARTIES, val recoveryNoticedPct: Int = 100,
    /** Judged over all of [parties]' rows at once (one value), instead of [check] per party. */
    val across: ((List<Row>) -> Pair<String, Boolean>)? = null,
) {
    val name: String get() = if (dittoOffice) "ditto office" else difficulty.name.lowercase()
    fun setup(size: Int) = Setup(size, difficulty, skill, dittoOffice, recoveryNoticedPct)
}

/** One gate judged over its parties: a value per party (in [Gate.parties] order) and whether each passes. */
internal class GateResult(val gate: Gate, val checks: List<Pair<String, Boolean>>) {
    val pass: Boolean get() = checks.all { it.second }
    override fun toString() = "${gate.name} ${gate.label}: " +
        checks.joinToString(" / ") { (v, p) -> if (p) v else "*$v*" } + if (pass) " PASS" else " FAIL"
}

internal val GATED_PARTIES = 2..4

private fun victoryAtLeast(pct: Int) = { r: Row -> f(r.victoryPct, 0) + " %" to (r.victoryPct >= pct) }
private fun victoryAtMost(pct: Int) = { r: Row -> f(r.victoryPct, 0) + " %" to (r.victoryPct <= pct) }
private fun victoryWithin(min: Int, max: Int) = { r: Row -> f(r.victoryPct, 0) + " %" to (r.victoryPct >= min && r.victoryPct <= max) }
/** Victory % strictly rises with the party size (rows in party order). */
private val victoryRisesWithParty = { rows: List<Row> ->
    rows.joinToString(" < ") { f(it.victoryPct, 0) + " %" } to rows.zipWithNext().all { (a, b) -> b.victoryPct > a.victoryPct }
}
/** Victory % never falls by more than [tolerance] points as the party grows (rows in party order). */
private fun victoryNeverDropsWithParty(tolerance: Int) = { rows: List<Row> ->
    rows.joinToString(" ≤ ") { f(it.victoryPct, 0) + " %" } to rows.zipWithNext().all { (a, b) -> b.victoryPct >= a.victoryPct - tolerance }
}
/** Ditto Office's per-skill "more heroes never hurt" gate allows this much sampling noise (200-run samples). */
private const val NOISE_POINTS = 3
private fun runWithin(minSec: Int, maxSec: Int) = { r: Row ->
    val s = r.runSec
    (s?.let { f(it, 0) + " s" } ?: "no win") to (s != null && s >= minSec && s <= maxSec)
}

/** The slice-1 gates (run time: the median won run of the difficulty's top gated skill). */
internal val GATES = listOf(
    Gate(Difficulty.EASY, "run ≤ 180 s", runWithin(0, 180), BotSkill.GOOD),
    Gate(Difficulty.EASY, "Good ≥ 90 %", victoryAtLeast(90), BotSkill.GOOD),
    Gate(Difficulty.EASY, "Masher ≤ 50 %", victoryAtMost(50), BotSkill.MASHER),
    Gate(Difficulty.NORMAL, "run 240–360 s", runWithin(240, 360), BotSkill.GOOD),
    Gate(Difficulty.NORMAL, "Good ≥ 85 %", victoryAtLeast(85), BotSkill.GOOD),
    Gate(Difficulty.NORMAL, "Masher ≤ 25 %", victoryAtMost(25), BotSkill.MASHER),
    Gate(Difficulty.HARD, "run 420–480 s", runWithin(420, 480), BotSkill.EXPERT),
    Gate(Difficulty.HARD, "Expert ≥ 80 %", victoryAtLeast(80), BotSkill.EXPERT),
    Gate(Difficulty.HARD, "Good ≥ 60 %", victoryAtLeast(60), BotSkill.GOOD),
    Gate(Difficulty.HARD, "Masher ≤ 5 %", victoryAtMost(5), BotSkill.MASHER),
    // Hard but not impossible: an Expert team of three beats Adam about half the time.
    Gate(Difficulty.NORMAL, "Expert ×3 40–60 %", victoryWithin(40, 60), BotSkill.EXPERT, dittoOffice = true, parties = 3..3),
    // Humans miss the recovery's Interrupt: with it interrupted only about half the time, three Experts still win sometimes.
    Gate(Difficulty.NORMAL, "Expert ×3, recovery noticed 50 %: ≥ 20 %", victoryAtLeast(20), BotSkill.EXPERT, dittoOffice = true,
        parties = 3..3, recoveryNoticedPct = 50),
    // He's the CEO: it takes several people to beat him. Solo is rare, and every extra hero helps.
    Gate(Difficulty.NORMAL, "Expert solo 10–20 %", victoryWithin(10, 20), BotSkill.EXPERT, dittoOffice = true, parties = 1..1),
    // A full table (common at a demo) still finds him hard: an Expert team of four wins 60–90 %.
    Gate(Difficulty.NORMAL, "Expert ×4 60–90 %", victoryWithin(60, 90), BotSkill.EXPERT, dittoOffice = true, parties = 4..4),
    Gate(Difficulty.NORMAL, "Expert 1 < 2 < 3 < 4", { r -> "" to true }, BotSkill.EXPERT, dittoOffice = true, parties = 1..4,
        across = victoryRisesWithParty),
    // It takes a team to beat the CEO: at every skill, one more hero never makes the table worse off (noise: 3 points).
    *listOf(BotSkill.CASUAL, BotSkill.GOOD, BotSkill.EXPERT).map { skill ->
        Gate(Difficulty.NORMAL, "${skill.name.lowercase().replaceFirstChar { it.uppercase() }} 1 ≤ 2 ≤ 3 ≤ 4 (±3)", { _ -> "" to true },
            skill, dittoOffice = true, parties = 1..4, across = victoryNeverDropsWithParty(NOISE_POINTS))
    }.toTypedArray(),
)

/** Every party draws distinct classes from the full roster using its run seed. */
private fun party(size: Int, skill: BotSkill, seed: Long): List<Pair<String, BotSkill>> {
    if (size >= CLASSES.size) return CLASSES.map { it to skill }
    val rng = SeededRng(seed)
    val pool = CLASSES.toMutableList()
    return List(size) { pool.removeAt(rng.nextInt(pool.size)) to skill }
}

/** Plays [runs] seeded runs of every setup, in parallel. Same balance, runs and [seedOffset] → same rows. */
internal fun simulate(balance: Balance, setups: List<Setup>, runs: Int, seedOffset: Long = 0): List<Row> {
    val pool = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors())
    try {
        // A long Hard run should not leave all other workers idle. Submit small
        // batches, then collect in setup and seed order so reports stay reproducible.
        val batches = setups.map { s ->
            (1..runs).chunked(8).map { group ->
                pool.submit<List<SimResult>> {
                    group.map { run ->
                        val seed = run * 7919L + s.partySize * 104729L + seedOffset
                        SimHost(balance, s.difficulty, party(s.partySize, s.skill, seed), seed,
                            dittoOffice = s.dittoOffice, recoveryNoticedPct = s.recoveryNoticedPct).run()
                    }
                }
            }
        }
        return setups.zip(batches) { setup, jobs -> Row(setup, jobs.flatMap { it.get() }) }
    } finally {
        pool.shutdown()
    }
}

/** The setups the gates read: parties 2–4 × every difficulty × the gated skills (the difficulties' runs). */
internal val GATED_SETUPS: List<Setup> = GATED_PARTIES.flatMap { size ->
    Difficulty.entries.flatMap { d -> GATES.filter { !it.dittoOffice }.map { it.skill }.distinct().map { Setup(size, d, it) } }
}.distinct()

/** The Ditto Office setups the gates read. */
internal val OFFICE_GATED_SETUPS: List<Setup> = GATES.filter { it.dittoOffice }.flatMap { g -> g.parties.map { g.setup(it) } }.distinct()

/** The Ditto Office rows the report shows: parties 1–4 × every skill (the table's vote doesn't matter; Normal). */
internal val OFFICE_SETUPS: List<Setup> = (1..4).flatMap { size ->
    BotSkill.entries.map { Setup(size, Difficulty.NORMAL, it, dittoOffice = true) } +
        listOf(BotSkill.GOOD, BotSkill.EXPERT).map { Setup(size, Difficulty.NORMAL, it, dittoOffice = true, recoveryNoticedPct = 50) }
}

/** Judges every gate on [rows] (which must hold every [GATED_SETUPS] and [OFFICE_GATED_SETUPS] setup). */
internal fun evaluateGates(rows: List<Row>): List<GateResult> = GATES.map { g ->
    val gated = g.parties.map { size -> rows.first { it.setup == g.setup(size) } }
    GateResult(g, g.across?.let { listOf(it(gated)) } ?: gated.map(g.check))
}

/**
 * Args: the report path (default docs/balance-sim.md); `--balance <json>` simulates another balance file and
 * `--runs <n>` plays n runs per setup instead of [RUNS], `--seed-offset <n>` plays other seeds (all for tuning).
 */
fun main(args: Array<String>) {
    fun option(name: String) = args.indexOf(name).takeIf { it >= 0 }?.let { requireNotNull(args.getOrNull(it + 1)) { "$name needs a value" } }
    val balanceArg = option("--balance")
    val runsArg = option("--runs")
    val seedArg = option("--seed-offset")
    val out = File(args.firstOrNull { !it.startsWith("--") && it != balanceArg && it != runsArg && it != seedArg } ?: "docs/balance-sim.md")
    val balance = balanceArg?.let { Balance.parse(File(it).readText()) } ?: Balance.default
    val runs = runsArg?.toInt() ?: RUNS
    val setups = (1..4).flatMap { size -> Difficulty.entries.flatMap { d -> BotSkill.entries.map { Setup(size, d, it) } } } + OFFICE_SETUPS
    val started = System.currentTimeMillis()
    val rows = simulate(balance, setups, runs, seedArg?.toLong() ?: 0)
    println("simulated ${setups.size * runs} runs in ${(System.currentTimeMillis() - started) / 1000} s")
    val report = report(rows, balance, runs)
    out.writeText(report)
    println(report.substringAfter("## Gates").substringBefore("\n## ").let { "## Gates$it" })
    println("wrote ${out.path}")
}

private fun median(xs: List<Double>): Double? = xs.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }

private fun f(x: Double, digits: Int = 1) = String.format(Locale.ROOT, "%.${digits}f", x)

private fun report(rows: List<Row>, balance: Balance, runs: Int): String = buildString {
    fun row(size: Int, d: Difficulty, skill: BotSkill) = rows.first { it.setup == Setup(size, d, skill) }
    appendLine("# Balance simulator report")
    appendLine()
    appendLine("Generated by `./gradlew :android:core:simulate` on ${LocalDate.now()} (balance version ${balance.version}). Do not edit by hand.")
    appendLine()
    appendLine("Each row: $runs headless runs of bots (the shared `BotBrain`) against the real `RaidRoom`, through the same")
    appendLine("envelopes a host sends phones, 20 Hz, 20–80 ms network delay each way. A run is the difficulty's rooms")
    appendLine("then the boss: a **victory** when the boss falls, a defeat when no hero is left up, a timeout after")
    appendLine("${SimHost.MAX_RUN_MS / 60_000} minutes. Parties draw different classes from the full roster each run.")
    appendLine("MASHER plays the first affordable card at the first monster and ignores telegraphs (the baseline).")
    appendLine()
    appendLine("## Gates")
    appendLine()
    appendLine("Parties of ${GATED_PARTIES.first}–${GATED_PARTIES.last} (solo is reported below, not gated, except for Ditto Office). Run time = the median won run of Good")
    appendLine("(Expert on Hard). Ditto Office (Adam Fish, fixed numbers) has its own gates on Expert parties; \"recovery noticed")
    appendLine("50 %\": a human-like table that goes for the recovery's Interrupt only half the time.")
    appendLine()
    val columns = 1..4
    appendLine("| Difficulty | Gate | " + columns.joinToString(" | ") { "Party $it" } + " | Result |")
    appendLine("| --- | --- | " + columns.joinToString(" | ") { "---:" } + " | --- |")
    var passed = 0
    for (r in evaluateGates(rows)) {
        val g = r.gate
        if (r.pass) passed++
        // A gate across parties shows its one value under its largest party.
        val cells = columns.map { size ->
            if (g.across != null) r.checks.single().takeIf { size == g.parties.last } else g.parties.indexOf(size).takeIf { it >= 0 }?.let { r.checks[it] }
        }
        appendLine("| ${g.name} | ${g.label} | " + cells.joinToString(" | ") { c -> c?.let { (v, p) -> if (p) v else "**$v**" } ?: "–" } +
            " | ${if (r.pass) "PASS" else "FAIL"} |")
    }
    appendLine()
    appendLine("$passed of ${GATES.size} gates pass.")
    appendLine()
    for (size in 1..4) {
        appendLine("## Party of $size")
        appendLine()
        appendLine("| Difficulty | Skill | Victory % | Run s (median win) | Rooms cleared | Counter % | Fizzle % | Timeouts | Falls | Deaths | Saves |")
        appendLine("| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |")
        rows.filter { it.setup.partySize == size && !it.setup.dittoOffice }.forEach { r ->
            appendLine("| ${r.setup.difficulty.name.lowercase()} | ${r.setup.skill.name.lowercase()} | ${f(r.victoryPct, 0)} | ${r.runSec?.let { f(it, 0) } ?: "–"} | " +
                "${f(r.rooms)} | ${f(r.counterPct, 0)} | ${f(r.fizzlePct, 0)} | ${r.timeouts} | ${f(r.falls)} | ${f(r.deaths)} | ${f(r.saves)} |")
        }
        appendLine()
    }
    appendLine("## Room lengths (median won run, seconds)")
    appendLine()
    appendLine("Each room from its start to its last kill, over the won runs of the run-time skill (Good; Expert on Hard).")
    appendLine("The last room is the boss.")
    appendLine()
    val maxRooms = balance.difficulties.values.maxOf { it.rooms.size + 1 }
    appendLine("| Difficulty | Party | " + (1..maxRooms).joinToString(" | ") { "Room $it" } + " |")
    appendLine("| --- | ---: | " + (1..maxRooms).joinToString(" | ") { "---:" } + " |")
    for (d in Difficulty.entries) for (size in GATED_PARTIES) {
        val r = row(size, d, if (d == Difficulty.HARD) BotSkill.EXPERT else BotSkill.GOOD)
        val n = balance.difficulties.getValue(d).rooms.size + 1
        appendLine("| ${d.name.lowercase()} | $size | " + (0 until maxRooms).joinToString(" | ") { i ->
            if (i >= n) "" else r.roomSec(i)?.let { f(it, 0) } ?: "–"
        } + " |")
    }
    appendLine()
    appendLine("## Quiet between telegraphs (seconds)")
    appendLine()
    appendLine("From a telegraph landing or being interrupted to the next one starting in the same room, over every run of")
    appendLine("the run-time skill (Good; Expert on Hard): min / median. The rules hold at least `minQuietMs`")
    appendLine("(" + Difficulty.entries.joinToString(", ") { "${it.name.lowercase()} ${f(balance.difficulties.getValue(it).minQuietMs / 1000.0)} s" } + ").")
    appendLine()
    appendLine("| Difficulty | " + (1..4).joinToString(" | ") { "Party $it" } + " |")
    appendLine("| --- | " + (1..4).joinToString(" | ") { "---:" } + " |")
    for (d in Difficulty.entries) {
        appendLine("| ${d.name.lowercase()} | " + (1..4).joinToString(" | ") { size ->
            val gaps = row(size, d, if (d == Difficulty.HARD) BotSkill.EXPERT else BotSkill.GOOD).results.flatMap { it.quietGaps }.map { it / 1000.0 }
            if (gaps.isEmpty()) "–" else "${f(gaps.min())} / ${f(median(gaps)!!)}"
        } + " |")
    }
    appendLine()
    appendLine("## Counter rate per ability (parties 2–4)")
    appendLine()
    appendLine("Share of resolved telegraphs that were interrupted or had every hit blocked, dodged or guarded (a fizzled")
    appendLine("charge, one whose hero was already down or gone, is not a counter).")
    appendLine()
    // The difficulties' abilities (Adam's have their own section).
    val normalGroups = balance.difficulties.values.map { it.group }.toSet()
    val abilities = balance.abilities.filter { a -> balance.monsters.any { m -> m.group in normalGroups && (a.id in m.abilities || a.id == m.signature) } }
    appendLine("| Difficulty | Skill | " + abilities.joinToString(" | ") { it.name } + " |")
    appendLine("| --- | --- | " + abilities.joinToString(" | ") { "---:" } + " |")
    for (d in Difficulty.entries) for (skill in BotSkill.entries) {
        val results = GATED_PARTIES.flatMap { row(it, d, skill).results }
        appendLine("| ${d.name.lowercase()} | ${skill.name.lowercase()} | " + abilities.joinToString(" | ") { a ->
            val n = results.sumOf { it.byAbility[a.wireId]?.first ?: 0 }
            val c = results.sumOf { it.byAbility[a.wireId]?.second ?: 0 }
            if (n == 0) "–" else "${f(c * 100.0 / n, 0)} ($n)"
        } + " |")
    }
    appendLine()
    appendLine("## Damage taken and defeats (parties 2–4)")
    appendLine()
    appendLine("Average damage the heroes took per run, by source (before it was capped at 0 HP), and the share of runs")
    appendLine("lost in each room (the last is the boss).")
    appendLine()
    appendLine("| Difficulty | Skill | Attacks | " + abilities.joinToString(" | ") { it.name } + " | Lost in room 1…n |")
    appendLine("| --- | --- | ---: | " + abilities.joinToString(" | ") { "---:" } + " | --- |")
    for (d in Difficulty.entries) for (skill in BotSkill.entries) {
        val results = GATED_PARTIES.flatMap { row(it, d, skill).results }
        val n = balance.difficulties.getValue(d).rooms.size + 1
        val lost = (0 until n).map { i -> results.count { !it.victory && it.roomsCleared == i } * 100.0 / results.size }
        appendLine("| ${d.name.lowercase()} | ${skill.name.lowercase()} | ${f(results.map { it.damageTaken[0] ?: 0 }.average(), 0)} | " +
            abilities.joinToString(" | ") { a -> f(results.map { it.damageTaken[a.wireId] ?: 0 }.average(), 0) } +
            " | " + lost.joinToString(" / ") { f(it, 0) } + " % |")
    }
    appendLine()
    officeReport(rows, balance)
    appendLine("Per-run averages: falls = knockdowns (0 HP), deaths = heroes who died for the raid, saves = heroes brought")
    appendLine("back up (Revive, a heal, a potion, a treasure room's party heal). Counter % and Fizzle % are shares of the")
    appendLine("telegraphs that resolved (one cancelled by killing its monster isn't counted).")
}

/** Ditto Office: Adam Fish alone in the Office Cubes, every party size and skill, his moves and his recovery. */
private fun StringBuilder.officeReport(rows: List<Row>, balance: Balance) {
    val office = rows.filter { it.setup.dittoOffice }
    if (office.isEmpty()) return
    val adam = balance.monster(balance.specialRuns.getValue(com.ditto.runeraid.rules.RaidRoom.DITTO_OFFICE).boss)
    val moves = (adam.abilities + listOfNotNull(adam.recovery)).map { id -> balance.abilities.first { it.id == id } }
    appendLine("## Ditto Office (Adam Fish)")
    appendLine()
    appendLine("The hidden one-room run: ${adam.name} alone, the same numbers whatever the table's difficulty. Recovery: share of")
    appendLine("runs in which Executive Recovery came up (he fell under 25 % alive), and of those, the share it healed him or was")
    appendLine("interrupted.")
    appendLine()
    appendLine("| Party | Skill | Victory % | Run s (median win) | Counter % | Timeouts | Falls | Deaths | Saves | Recovery up % | Healed % | Interrupted % |")
    appendLine("| ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |")
    office.sortedWith(compareBy({ -it.setup.recoveryNoticedPct }, { it.setup.partySize }, { it.setup.skill.ordinal })).forEach { r ->
        val noticed = if (r.setup.recoveryNoticedPct < 100) " (recovery noticed ${r.setup.recoveryNoticedPct} %)" else ""
        appendLine("| ${r.setup.partySize} | ${r.setup.skill.name.lowercase()}$noticed | ${f(r.victoryPct, 0)} | ${r.runSec?.let { f(it, 0) } ?: "–"} | " +
            "${f(r.counterPct, 0)} | ${r.timeouts} | ${f(r.falls)} | ${f(r.deaths)} | ${f(r.saves)} | ${f(r.recoveryRunPct, 0)} | " +
            "${f(r.recoveredPct, 0)} | ${f(r.recoveryInterruptedPct, 0)} |")
    }
    appendLine()
    appendLine("Counter rate and damage taken per move (parties 2–4; counter = interrupted, or every hit blocked, dodged or guarded):")
    appendLine()
    appendLine("| Skill | Attacks dmg | " + moves.joinToString(" | ") { "${it.name} counter" } + " | " + moves.filter { it.damage > 0 }.joinToString(" | ") { "${it.name} dmg" } + " |")
    appendLine("| --- | ---: | " + moves.joinToString(" | ") { "---:" } + " | " + moves.filter { it.damage > 0 }.joinToString(" | ") { "---:" } + " |")
    for (skill in BotSkill.entries) {
        val results = office.filter { it.setup.skill == skill && it.setup.recoveryNoticedPct == 100 && it.setup.partySize in GATED_PARTIES }.flatMap { it.results }
        appendLine("| ${skill.name.lowercase()} | ${f(results.map { it.damageTaken[0] ?: 0 }.average(), 0)} | " + moves.joinToString(" | ") { a ->
            val n = results.sumOf { it.byAbility[a.wireId]?.first ?: 0 }
            val c = results.sumOf { it.byAbility[a.wireId]?.second ?: 0 }
            if (n == 0) "–" else "${f(c * 100.0 / n, 0)} ($n)"
        } + " | " + moves.filter { it.damage > 0 }.joinToString(" | ") { a -> f(results.map { it.damageTaken[a.wireId] ?: 0 }.average(), 0) } + " |")
    }
    appendLine()
}
