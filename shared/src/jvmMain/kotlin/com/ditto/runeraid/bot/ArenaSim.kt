package com.ditto.runeraid.bot

import com.ditto.runeraid.rules.ArenaBot
import com.ditto.runeraid.rules.ArenaHero
import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.rules.ArenaRules
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.CastStatus
import com.ditto.runeraid.rules.SeededRng
import java.io.File
import java.util.Locale

/**
 * Headless 1v1 Arena: two shared [ArenaHero]s on one simulated clock (100 ms steps), each side played by the
 * clients' auto-play policy, the shared [ArenaBot] (`ArenaClient.autoPlayTick` on both platforms): at most one cast
 * every 1.5 s; below 50 % HP and not shielded, the first affordable non-attack in hand; else an affordable attack of
 * the opponent's glowing weakness; else, at 6+ power, an attack held for [ArenaBot.STALE_AFTER_CASTS] of its casts;
 * else, at 6+ power, the biggest affordable attack. Casts follow the clients' call order: `prepareCast` on the caster, then
 * (attacks only) `receiveHit` on the target and `recordHit` back on the caster, with no network delay. Siphon,
 * poison, marks and shields are the shared rules' own. `./gradlew :shared:simulateArena` writes docs/arena-sim.md.
 */
object ArenaSim {
    const val STEP_MS = 100L
    const val CAST_EVERY_MS = 1_500L
    /** Each phone starts its hero when its own countdown ends; the two clocks differ by up to this much. */
    const val MAX_START_OFFSET_MS = 500
    val CLASSES = listOf("warrior", "mage", "cleric", "rogue")
    /** Everything from this heading on is hand-written and kept across reruns. */
    const val NOTES_HEADING = "## Tuning notes (hand-written)"

    /** [winnerSide]: 0 = a, 1 = b, null = draw. [lengthMs] from the first hero's start to the end. */
    data class Duel(
        val winnerSide: Int?, val lengthMs: Long, val knockout: Boolean,
        /** Per side: damage dealt, HP left (per mille) and cards played (card id → count). */
        val dealt: List<Int> = listOf(0, 0), val hpPerMille: List<Int> = listOf(0, 0), val casts: List<Map<String, Int>> = listOf(emptyMap(), emptyMap()),
    )

    fun timeLimitMs(balance: Balance): Long = balance.arena.matchMs.takeIf { it > 0 } ?: 180_000L

    /** The winning class id, or null for a draw. */
    fun duel(balance: Balance, a: String, b: String, seed: Long): String? =
        when (play(balance, a, b, seed).winnerSide) { 0 -> a; 1 -> b; else -> null }

    /** [trace]: one line per card played (`--trace a,b,seed`). */
    fun play(balance: Balance, a: String, b: String, seed: Long, trace: StringBuilder? = null,
             staleAfter: Int = ArenaBot.STALE_AFTER_CASTS): Duel {
        val rng = SeededRng(seed)
        val starts = longArrayOf(rng.nextInt(MAX_START_OFFSET_MS).toLong(), rng.nextInt(MAX_START_OFFSET_MS).toLong())
        val classes = arrayOf(a, b)
        val heroes = arrayOfNulls<ArenaHero>(2)
        val lastCast = longArrayOf(Long.MIN_VALUE / 2, Long.MIN_VALUE / 2)
        val bots = arrayOf(ArenaBot(balance, staleAfter), ArenaBot(balance, staleAfter))
        val casts = listOf(mutableMapOf<String, Int>(), mutableMapOf())
        val endMs = minOf(starts[0], starts[1]) + timeLimitMs(balance)
        var t = 0L
        while (true) {
            for (i in 0..1) if (heroes[i] == null && t >= starts[i]) heroes[i] = ArenaHero(balance, classes[i], starts[i])
            val h0 = heroes[0]; val h1 = heroes[1]
            if (h0 != null && h1 != null) {
                h0.tick(t); h1.tick(t) // poison lands on each phone's own tick
                if (h0.knockedOut || h1.knockedOut || t >= endMs) return result(h0, h1, t, t - minOf(starts[0], starts[1]), casts)
                // Who acts first in a step is random, so neither side owns the tie.
                val first = rng.nextInt(2)
                for (i in listOf(first, 1 - first)) {
                    val me = heroes[i]!!; val them = heroes[1 - i]!!
                    if (me.knockedOut || them.knockedOut) break
                    if (t - lastCast[i] < CAST_EVERY_MS) continue
                    val pick = pick(balance, bots[i], me, them, t) ?: continue
                    lastCast[i] = t
                    val hp = them.hp
                    if (cast(me, them, pick, t)) casts[i].merge(pick.id, 1, Int::plus)
                    trace?.appendLine("${t}ms ${classes[i]} ${pick.id}: ${hp - them.hp} to ${classes[1 - i]} · hp ${h0.hp}/${h1.hp}")
                }
            }
            t = if (t < endMs) minOf(t + STEP_MS, endMs) else t + STEP_MS // the last step lands exactly on endMs
        }
    }

    /** `ArenaClient.autoPlayTick`: the shared [ArenaBot]. The opponent's glow is what its ArenaState shows. */
    private fun pick(balance: Balance, bot: ArenaBot, me: ArenaHero, them: ArenaHero, nowMs: Long): CardDef? {
        val mine = me.view(nowMs)
        val theirs = them.view(nowMs)
        val glow = if (theirs.glowing) theirs.weakness else null
        return bot.pick(mine.hand, mine.powerMilli, mine.hpPerMille, mine.shielded, glow)?.let { balance.cardByWireId(it) }
    }

    /** `ArenaClient.cast` → the target's `ArenaCast` handler → the caster's `ArenaHit` handler. */
    private fun cast(me: ArenaHero, them: ArenaHero, card: CardDef, nowMs: Long): Boolean {
        if (me.prepareCast(card.wireId, nowMs) != CastStatus.OK) return false
        if (!me.sendsToOpponent(card.wireId)) return true
        val hit = them.receiveHit(card.wireId, 1f, nowMs)
        me.recordHit(card.wireId, hit.damage, hit.weakness, hit.reflected, nowMs)
        return true
    }

    private fun result(a: ArenaHero, b: ArenaHero, nowMs: Long, lengthMs: Long, casts: List<Map<String, Int>>): Duel {
        val av = a.view(nowMs)
        val bv = b.view(nowMs)
        val r = ArenaRules.result(av.hpPerMille, av.knockedOut, bv.hpPerMille, bv.knockedOut)
        val side = when (r) { ArenaResult.WIN -> 0; ArenaResult.LOSE -> 1; ArenaResult.DRAW -> null }
        return Duel(side, lengthMs, av.knockedOut || bv.knockedOut, listOf(a.damageDealt, b.damageDealt), listOf(av.hpPerMille, bv.hpPerMille), casts)
    }

    /** Score of a duel for side 0 (a win 1, a draw ½). */
    private fun score(d: Duel, side: Int) = when (d.winnerSide) { side -> 1.0; null -> 0.5; else -> 0.0 }

    /** [matrix][a][b]: a's score against b (draws ½), [matchesPerPair] duels per ordered pair. */
    class Table(val matrix: Map<String, Map<String, Double>>, val overall: Map<String, Double>, val medianSec: Double,
                val drawPct: Double, val koPct: Double,
                /** Per class over its non-mirror duels: mean damage dealt, mean HP left (per mille), cards played per duel. */
                val dealt: Map<String, Double>, val hpLeft: Map<String, Double>, val castsPerDuel: Map<String, Map<String, Double>>)

    fun fullTable(balance: Balance, matchesPerPair: Int, seedOffset: Long = 0, staleAfter: Int = ArenaBot.STALE_AFTER_CASTS): Table {
        val matrix = mutableMapOf<String, MutableMap<String, Double>>()
        val totals = CLASSES.associateWith { 0.0 }.toMutableMap()
        val games = CLASSES.associateWith { 0 }.toMutableMap()
        val lengths = mutableListOf<Long>()
        var draws = 0; var kos = 0; var all = 0
        val dealt = CLASSES.associateWith { 0.0 }.toMutableMap()
        val hpLeft = CLASSES.associateWith { 0.0 }.toMutableMap()
        val casts = CLASSES.associateWith { mutableMapOf<String, Int>() }
        CLASSES.forEachIndexed { ia, a ->
            CLASSES.forEachIndexed { ib, b ->
                var s = 0.0
                for (m in 0 until matchesPerPair) {
                    val d = play(balance, a, b, seedOffset + (ia * 4 + ib) * 1_000_000L + m, staleAfter = staleAfter)
                    s += score(d, 0)
                    lengths += d.lengthMs; all++
                    if (d.winnerSide == null) draws++
                    if (d.knockout) kos++
                    if (a != b) {
                        totals[a] = totals.getValue(a) + score(d, 0); games[a] = games.getValue(a) + 1
                        totals[b] = totals.getValue(b) + score(d, 1); games[b] = games.getValue(b) + 1
                        listOf(a, b).forEachIndexed { side, c ->
                            dealt[c] = dealt.getValue(c) + d.dealt[side]
                            hpLeft[c] = hpLeft.getValue(c) + d.hpPerMille[side]
                            d.casts[side].forEach { (card, n) -> casts.getValue(c).merge(card, n, Int::plus) }
                        }
                    }
                }
                matrix.getOrPut(a) { mutableMapOf() }[b] = s / matchesPerPair
            }
        }
        lengths.sort()
        return Table(matrix, CLASSES.associateWith { totals.getValue(it) / games.getValue(it) }, lengths[lengths.size / 2] / 1000.0,
            draws * 100.0 / all, kos * 100.0 / all,
            CLASSES.associateWith { dealt.getValue(it) / games.getValue(it) }, CLASSES.associateWith { hpLeft.getValue(it) / games.getValue(it) },
            CLASSES.associateWith { c -> casts.getValue(c).mapValues { it.value.toDouble() / games.getValue(c) } })
    }

    /** Each class's overall win rate over its non-mirror duels (both seats; draws ½). */
    fun table(balance: Balance, matchesPerPair: Int): Map<String, Double> = fullTable(balance, matchesPerPair).overall

    fun report(balance: Balance, matchesPerPair: Int, t: Table): String = buildString {
        fun f(x: Double, d: Int = 2) = String.format(Locale.ROOT, "%.${d}f", x)
        fun name(id: String) = balance.heroClass(id).name
        appendLine("# Arena simulator report")
        appendLine()
        appendLine("Generated by `./gradlew :shared:simulateArena` (balance version ${balance.version}). Do not edit by hand, except below")
        appendLine("\"$NOTES_HEADING\", which the simulator keeps when it rewrites this file.")
        appendLine()
        appendLine("Bot against bot in the 1v1 Arena: two shared `ArenaHero`s on one clock (${STEP_MS} ms steps), each playing the")
        appendLine("shared `ArenaBot` policy of both clients' auto-play (one cast per 1.5 s at most; defend under 50 % HP when not")
        appendLine("shielded; else the opponent's glowing weakness; else, at 6+ power, an attack held for ${ArenaBot.STALE_AFTER_CASTS} of its casts; else the")
        appendLine("biggest attack at 6+ power). No network delay; each hero starts")
        appendLine("0–${MAX_START_OFFSET_MS} ms apart (seeded). A match ends at a knockout or after ${timeLimitMs(balance) / 1000} s (higher HP % wins).")
        appendLine("$matchesPerPair matches per ordered pair. Win rates count a draw as half a win.")
        appendLine()
        appendLine("## Win rate (row against column)")
        appendLine()
        appendLine("| | " + CLASSES.joinToString(" | ") { name(it) } + " |")
        appendLine("| --- | " + CLASSES.joinToString(" | ") { "---:" } + " |")
        for (a in CLASSES) appendLine("| ${name(a)} | " + CLASSES.joinToString(" | ") { b -> f(t.matrix.getValue(a).getValue(b)) } + " |")
        appendLine()
        appendLine("## Overall (non-mirror matches, both seats)")
        appendLine()
        appendLine("Target: every class 0.40–0.60.")
        appendLine()
        appendLine("| Class | Win rate | In range |")
        appendLine("| --- | ---: | --- |")
        for (c in CLASSES) { val r = t.overall.getValue(c); appendLine("| ${name(c)} | ${f(r)} | ${if (r in 0.40..0.60) "yes" else "**no**"} |") }
        appendLine()
        appendLine("Median match length: ${f(t.medianSec, 1)} s. Knockouts: ${f(t.koPct, 1)} %. Draws: ${f(t.drawPct, 1)} %.")
        appendLine()
        appendLine("## Per class (non-mirror matches, means per match)")
        appendLine()
        appendLine("| Class | HP | Damage dealt | HP left % | Cards played (per match) |")
        appendLine("| --- | ---: | ---: | ---: | --- |")
        for (c in CLASSES) {
            val played = balance.heroClass(c).arenaDeck.joinToString(", ") { id -> "${balance.card(id).name} ${f(t.castsPerDuel.getValue(c)[id] ?: 0.0, 1)}" }
            appendLine("| ${name(c)} | ${balance.heroClass(c).arenaHp} | ${f(t.dealt.getValue(c), 0)} | ${f(t.hpLeft.getValue(c) / 10, 0)} | $played |")
        }
    }
}

/** Args: the report path (default docs/arena-sim.md); `--balance <json>`, `--matches <n>` (default 500), `--seed-offset <n>`. */
object ArenaSimMain {
    @JvmStatic fun main(args: Array<String>) {
        fun option(name: String) = args.indexOf(name).takeIf { it >= 0 }?.let { requireNotNull(args.getOrNull(it + 1)) { "$name needs a value" } }
        val values = listOf("--balance", "--matches", "--seed-offset", "--trace", "--stale").mapNotNull { option(it) }.toSet()
        val balance = option("--balance")?.let { Balance.parse(File(it).readText()) } ?: Balance.default
        val matches = option("--matches")?.toInt() ?: 500
        val out = File(args.firstOrNull { !it.startsWith("--") && it !in values } ?: "docs/arena-sim.md")
        option("--trace")?.let { spec ->
            val (a, b, seed) = spec.split(",")
            val sb = StringBuilder()
            println(ArenaSim.play(balance, a, b, seed.toLong(), sb)); print(sb); return
        }
        val table = ArenaSim.fullTable(balance, matches, option("--seed-offset")?.toLong() ?: 0,
            option("--stale")?.toInt() ?: ArenaBot.STALE_AFTER_CASTS)
        val report = ArenaSim.report(balance, matches, table)
        val marker = "\n" + ArenaSim.NOTES_HEADING + "\n"
        val notes = out.takeIf { it.exists() }?.readText()?.substringAfter(marker, "")?.takeIf { it.isNotBlank() }
        out.writeText(if (notes == null) report else report + marker + notes)
        println(report)
        println("wrote ${out.path}")
    }
}
