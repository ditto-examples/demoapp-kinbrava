package com.ditto.runeraid.bot

import com.ditto.runeraid.rules.ArenaBot
import com.ditto.runeraid.rules.ArenaHero
import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.rules.ArenaRoom
import com.ditto.runeraid.rules.ArenaRoomEnd
import com.ditto.runeraid.rules.ArenaRoomResult
import com.ditto.runeraid.rules.ArenaRules
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.CardTarget
import com.ditto.runeraid.rules.CastStatus
import com.ditto.runeraid.rules.SeededRng
import com.ditto.runeraid.rules.TournamentBalance
import java.io.File
import java.util.Locale

/**
 * Headless 1v1 Arena: two shared [ArenaHero]s on one simulated clock (100 ms steps), each side played by the
 * clients' auto-play policy, the shared [ArenaBot] (`ArenaClient.autoPlayTick` on both platforms): at most one cast
 * every 1.5 s; below 50 % HP and not shielded, the first affordable non-attack in hand; else an affordable attack of
 * the opponent's glowing weakness; else, at 6+ power, an attack held for [ArenaBot.STALE_AFTER_CASTS] of its casts;
 * else, at 6+ power, the biggest affordable attack. Casts follow the clients' call order: `prepareCast` on the caster, then
 * (attacks only) `receiveHit` on the target and `recordHit` back on the caster, with no network delay. Siphon,
 * poison, marks and shields are the shared rules' own. `./gradlew :android:core:simulateArena` writes docs/arena-sim.md.
 *
 * [playRoom] plays the same duel through the host-run tournament engine, [ArenaRoom]: the same step, the same
 * bot and bot timing, but both heroes on the host's one clock (no start offset), the cast and the hit applied
 * together by the room, and the room's end rules (no draws: HP share, then damage dealt, else a replay). The room plays
 * balance.json's `tournament` overrides ([Balance.forTournament]; the file's section is empty since 2026-11-26, so
 * today's Arena numbers); [withoutTournament] gives it today's numbers whatever the section holds.
 *
 * The balance gates use the reaction model ([REACTION_MS], [reactionTable], [reactionRoomTable]); the defaults above
 * (instant bots on a fixed beat) are kept unchanged for the report's history tables.
 */
object ArenaSim {
    const val STEP_MS = 100L
    const val CAST_EVERY_MS = 1_500L
    /** Each phone starts its hero when its own countdown ends; the two clocks differ by up to this much (history: `startGapMs = null`). */
    const val MAX_START_OFFSET_MS = 500
    val CLASSES = Balance.default.classes.map { it.id }
    /** Human-like bot timing: each cast gap is 1.5 s ± 500 ms around the bot's own tempo, which is 1.2–1.8 s per match (drawn once). */
    const val HUMAN_CAST_SPREAD_MS = 500
    const val HUMAN_TEMPO_SPREAD_MS = 300
    /**
     * The reaction model the balance gates use (owner's decision 2026-11-26): [HUMAN_CAST_SPREAD_MS] /
     * [HUMAN_TEMPO_SPREAD_MS] timing, and each time a bot becomes able to cast it waits a fresh delay drawn from
     * [REACTION_MS] ([Reaction]), on [REACTION_STEP_MS] steps; phone-to-phone heroes start a seeded 0..[REACTION_START_GAP_MS]
     * ms apart (the synced start's residual). Instant bots cast on the very millisecond their power fills, which in exact
     * phase is the millisecond the opponent's weakness glow opens; people can't, and the delay removes it.
     */
    val REACTION_MS = 150..450
    const val REACTION_STEP_MS = 10
    const val REACTION_START_GAP_MS = 30
    /** History: the old engine check's bot timing (±1000 ms, no tempo; the "history" engine tables of the report). */
    const val ENGINE_CHECK_CAST_SPREAD_MS = 1000
    const val ENGINE_CHECK_TEMPO_SPREAD_MS = 0
    /** History: bot timings of the report's instant-bot Tournament robustness table: cast spread to tempo spread (ms). */
    val ROBUSTNESS_TIMINGS = listOf(0 to 0, 250 to 0, 500 to 0, 750 to 0, 0 to 300, 250 to 300, 500 to 300, 750 to 300)
    /** Win rates the Arena and the host-run room aim for: every class's overall rate in this band. */
    val IN_RANGE = 0.40..0.60
    /** Everything from this heading on is hand-written and kept across reruns. */
    const val NOTES_HEADING = "## Tuning notes (hand-written)"

    /** [winnerSide]: 0 = a, 1 = b, null = draw. [lengthMs] from the first hero's start to the end. */
    data class Duel(
        val winnerSide: Int?, val lengthMs: Long, val knockout: Boolean,
        /** Per side: damage dealt, HP left (per mille) and cards played (card id → count). */
        val dealt: List<Int> = listOf(0, 0), val hpPerMille: List<Int> = listOf(0, 0), val casts: List<Map<String, Int>> = listOf(emptyMap(), emptyMap()),
    )

    /** [balance] with no `tournament` overrides: a host-run room then plays today's Arena numbers (the engine check). */
    fun withoutTournament(balance: Balance): Balance = balance.copy(tournament = TournamentBalance())

    fun timeLimitMs(balance: Balance): Long = balance.arena.matchMs.takeIf { it > 0 } ?: 180_000L

    /** The winning class id, or null for a draw. */
    fun duel(balance: Balance, a: String, b: String, seed: Long): String? =
        when (play(balance, a, b, seed).winnerSide) { 0 -> a; 1 -> b; else -> null }

    /**
     * [trace]: one line per card played (`--trace a,b,seed`). Keep this loop in step with [playRoomDuel]'s.
     * [startGapMs]: null = each hero starts at its own seeded 0 until [MAX_START_OFFSET_MS] ms (the unsynced start,
     * history). A value g = the synced start: one hero (a seeded side) starts at 0, the other a seeded uniform 0..g ms
     * later (0 = exactly together). Its draws come from their own rng ([startsOf]), so the main stream, which picks
     * who acts first in each step, is then the one [playRoomDuel] draws from: at g = 0 the two play the same duel.
     * [stepMs]: the loop's step (default [STEP_MS]; finer steps are a diagnostic). The rules work from the time passed
     * in, cast timing is in ms, and the per-step coin flip only orders two bots that act in the same step.
     * [reactionMs]: the diagnostic reaction delay ([Reaction]); null = cast the moment the bot is able (today).
     */
    fun play(balance: Balance, a: String, b: String, seed: Long, trace: StringBuilder? = null,
             staleAfter: Int = ArenaBot.STALE_AFTER_CASTS, castSpreadMs: Int = 0, tempoSpreadMs: Int = 0,
             startGapMs: Int? = null, stepMs: Int = STEP_MS.toInt(), reactionMs: IntRange? = null): Duel {
        require(stepMs > 0) { "stepMs must be > 0: $stepMs" }
        val step = stepMs.toLong()
        val rng = SeededRng(seed)
        val timing = CastTiming(seed, castSpreadMs, tempoSpreadMs)
        val reaction = Reaction(reactionMs, timing)
        val starts = if (startGapMs == null) longArrayOf(rng.nextInt(MAX_START_OFFSET_MS).toLong(), rng.nextInt(MAX_START_OFFSET_MS).toLong())
                     else startsOf(seed, startGapMs)
        val classes = arrayOf(a, b)
        val heroes = arrayOfNulls<ArenaHero>(2)
        val lastCast = longArrayOf(Long.MIN_VALUE / 2, Long.MIN_VALUE / 2)
        val bots = arrayOf(ArenaBot(balance, staleAfter), ArenaBot(balance, staleAfter))
        val casts = listOf(mutableMapOf<String, Int>(), mutableMapOf())
        val endMs = minOf(starts[0], starts[1]) + timeLimitMs(balance)
        var t = 0L
        while (true) {
            for (i in 0..1) if (heroes[i] == null && t >= starts[i]) heroes[i] = ArenaHero(balance, classes[i], starts[i], "$seed/$i")
            val h0 = heroes[0]; val h1 = heroes[1]
            if (h0 != null && h1 != null) {
                h0.tick(t); h1.tick(t) // poison lands on each phone's own tick
                if (h0.knockedOut || h1.knockedOut || t >= endMs) return result(h0, h1, t, t - minOf(starts[0], starts[1]), casts)
                // Who acts first in a step is random, so neither side owns the tie.
                val first = rng.nextInt(2)
                for (i in listOf(first, 1 - first)) {
                    val me = heroes[i]!!; val them = heroes[1 - i]!!
                    if (me.knockedOut || them.knockedOut) break
                    if (t - lastCast[i] < timing.gapMs[i]) continue
                    val pick = pick(balance, bots[i], me, them, t)
                    if (!reaction.castNow(i, t, pick != null) || pick == null) continue
                    lastCast[i] = t; timing.next(i)
                    val hp = them.hp
                    if (cast(me, them, pick, t)) casts[i].merge(pick.id, 1, Int::plus)
                    trace?.appendLine("${t}ms ${classes[i]} ${pick.id}: ${hp - them.hp} to ${classes[1 - i]} · hp ${h0.hp}/${h1.hp}")
                    // A confirmed knockout ends play at the cast. Advancing the clock here
                    // could award a surviving Druid another heal or a poisoned hero another tick.
                    if (me.knockedOut || them.knockedOut) {
                        val end = result(h0, h1, t, t - minOf(starts[0], starts[1]), casts)
                        // The hit lands before its reflection. In a double KO the defender fell first.
                        return if (me.knockedOut && them.knockedOut) end.copy(winnerSide = i) else end
                    }
                }
            }
            t = if (t < endMs) minOf(t + step, endMs) else t + step // the last step lands exactly on endMs
        }
    }

    /** The winning class id through the host-run [ArenaRoom], or null on a replay. */
    fun playRoom(balance: Balance, a: String, b: String, seed: Long, castSpreadMs: Int = 0, tempoSpreadMs: Int = 0,
                 stepMs: Int = STEP_MS.toInt(), reactionMs: IntRange? = null): String? =
        when (playRoomDuel(balance, a, b, seed, castSpreadMs = castSpreadMs, tempoSpreadMs = tempoSpreadMs, stepMs = stepMs,
            reactionMs = reactionMs).winnerSide) { 0 -> a; 1 -> b; else -> null }

    /**
     * Keep this loop in step with [play]'s (step, cadence, order, bot inputs).
     * [play] through [ArenaRoom]: same [STEP_MS] steps, same [CAST_EVERY_MS] bot timing, same random order of the
     * two sides in a step, and the bot fed the same view fields (its own hand, power, HP, shield; the opponent's
     * glowing weakness). Both heroes start at 0 (one host clock); the room applies cast and hit at once.
     */
    fun playRoomDuel(balance: Balance, a: String, b: String, seed: Long, staleAfter: Int = ArenaBot.STALE_AFTER_CASTS,
                     castSpreadMs: Int = 0, tempoSpreadMs: Int = 0, stepMs: Int = STEP_MS.toInt(), reactionMs: IntRange? = null): Duel {
        require(stepMs > 0) { "stepMs must be > 0: $stepMs" }
        val step = stepMs.toLong()
        val rng = SeededRng(seed)
        val timing = CastTiming(seed, castSpreadMs, tempoSpreadMs)
        val reaction = Reaction(reactionMs, timing)
        val room = ArenaRoom(balance, listOf(a, b), 0L, emptySet(), seed)
        val numbers = balance.forTournament()               // what the room plays: the bot reads cards from the same numbers
        val lastCast = longArrayOf(Long.MIN_VALUE / 2, Long.MIN_VALUE / 2)
        val bots = arrayOf(ArenaBot(numbers, staleAfter), ArenaBot(numbers, staleAfter))
        val casts = listOf(mutableMapOf<String, Int>(), mutableMapOf())
        val endMs = timeLimitMs(numbers)
        var t = 0L
        while (true) {
            room.tick(t)
            room.result?.let { return roomResult(it, casts) }
            val first = rng.nextInt(2)
            for (i in listOf(first, 1 - first)) {
                if (t - lastCast[i] < timing.gapMs[i]) continue
                val view = room.botView(i, t)
                val mine = view.heroes[i]
                val theirs = view.heroes[1 - i]
                val glow = if (theirs.glowing) theirs.weakness else null
                val pick = bots[i].pick(mine.hand, mine.powerMilli, mine.hpPerMille, mine.shielded, glow)
                    ?.let { numbers.cardByWireId(it) }
                if (!reaction.castNow(i, t, pick != null) || pick == null) continue
                lastCast[i] = t; timing.next(i)
                if (room.cast(i, pick.wireId, 1 - i, t) == CastStatus.OK) casts[i].merge(pick.id, 1, Int::plus)
                // Only a tick or a cast can end the room.
                room.result?.let { return roomResult(it, casts) }
            }
            t = if (t < endMs) minOf(t + step, endMs) else t + step // the last step lands exactly on endMs
        }
    }

    /** The synced start's two start times: a seeded side at 0, the other 0..[gapMs] ms later; its own rng from the seed. */
    private fun startsOf(seed: Long, gapMs: Int): LongArray {
        require(gapMs >= 0) { "startGapMs must be >= 0: $gapMs" }
        val rng = SeededRng(seed xor 0x57A2_76A9L)
        val late = rng.nextInt(2)
        val gap = rng.nextInt(gapMs + 1).toLong()
        return LongArray(2) { if (it == late) gap else 0L }
    }

    /**
     * Each bot's wait before its next cast (experiments only; 0/0 = the fixed [CAST_EVERY_MS] beat). [tempoSpreadMs]:
     * each bot's mean cadence drawn once per match from [CAST_EVERY_MS] ± that; [castSpreadMs]: every gap is that mean
     * ± a uniform draw. Its own rng from the match seed, so the main stream (and every 0/0 number) is unchanged.
     */
    private class CastTiming(seed: Long, private val spreadMs: Int, tempoMs: Int, heroes: Int = 2) {
        private val rng = SeededRng(seed xor 0x5EED_CA57L)
        private val meanMs = LongArray(heroes) { if (tempoMs > 0) CAST_EVERY_MS + rng.nextInt(2 * tempoMs + 1) - tempoMs else CAST_EVERY_MS }
        val gapMs = LongArray(heroes) { meanMs[it] }
        fun next(i: Int) { if (spreadMs > 0) gapMs[i] = meanMs[i] + rng.nextInt(2 * spreadMs + 1) - spreadMs }
        /** A reaction delay ([Reaction]); drawn only when one is set, so 0/0 and every default number are unchanged. */
        fun draw(range: IntRange): Int = range.first + rng.nextInt(range.last - range.first + 1)
    }

    /**
     * Diagnostic bot option (off by default): a human-like reaction delay. Each time a bot becomes able to cast (its
     * cast timer allows and it has a pick), it waits a fresh delay drawn from [range] (from [CastTiming]'s rng), then
     * casts whatever it would pick at that moment; if it has no pick then, the wait is dropped and starts again the next
     * time it is able. null: cast at once (today's bots).
     */
    private class Reaction(private val range: IntRange?, private val timing: CastTiming, heroes: Int = 2) {
        private val dueMs = arrayOfNulls<Long>(heroes)
        init { require(range == null || (range.first >= 0 && !range.isEmpty())) { "bad reactionMs: $range" } }
        fun castNow(i: Int, nowMs: Long, able: Boolean): Boolean {
            if (range == null) return able
            if (!able) { dueMs[i] = null; return false }
            val due = dueMs[i] ?: (nowMs + timing.draw(range)).also { dueMs[i] = it }
            if (nowMs < due) return false
            dueMs[i] = null
            return true
        }
    }

    private fun roomResult(r: ArenaRoomResult, casts: List<Map<String, Int>>) =
        Duel(r.winnerTeam, r.endedAtMs, r.how == ArenaRoomEnd.KNOCKOUT, r.damageDealt, r.hpPerMille, casts)

    /** `ArenaClient.autoPlayTick`: the shared [ArenaBot]. The opponent's glow is what its ArenaState shows. */
    private fun pick(balance: Balance, bot: ArenaBot, me: ArenaHero, them: ArenaHero, nowMs: Long): CardDef? {
        val mine = me.view(nowMs, includeEffects = false)
        val theirs = them.view(nowMs, includeEffects = false)
        val glow = if (theirs.glowing) theirs.weakness else null
        val available = mine.hand.filter(me::acceptsRegen)
        return bot.pick(available, mine.powerMilli, mine.hpPerMille, mine.shielded, glow)?.let { balance.cardByWireId(it) }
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
        val av = a.view(nowMs, includeEffects = false)
        val bv = b.view(nowMs, includeEffects = false)
        val r = ArenaRules.result(av.hpPerMille, av.knockedOut, bv.hpPerMille, bv.knockedOut)
        val side = when (r) { ArenaResult.WIN -> 0; ArenaResult.LOSE -> 1; ArenaResult.DRAW -> null }
        return Duel(side, lengthMs, av.knockedOut || bv.knockedOut, listOf(a.damageDealt, b.damageDealt), listOf(av.hpPerMille, bv.hpPerMille), casts)
    }

    // ---- 2v2 (plan phase 7, Decision 6) ----

    /** One 2v2 match: the room's result, cards played per slot, and per slot how many hand slots held a dead card per decision. */
    class TeamMatch(val result: ArenaRoomResult, val casts: List<Map<String, Int>>, val deadSlots: List<Double>)

    /**
     * A host-run 2v2 match through [ArenaRoom]: [teamA] in slots 0–1, [teamB] in slots 2–3, each hero played by the shared
     * [ArenaBot] room-view policy ([ArenaBot.pick] (view, slot), cast at [ArenaBot.target]), as `MatchRun`'s host bots do,
     * under the reaction model ([HUMAN_CAST_SPREAD_MS], [HUMAN_TEMPO_SPREAD_MS], [REACTION_MS], [REACTION_STEP_MS] steps).
     * The room applies balance.json `tournament` and `twoVTwo` itself; the bots read the same numbers.
     */
    fun playTeams(teamA: List<String>, teamB: List<String>, seed: Long, balance: Balance = Balance.default): ArenaRoomResult =
        playTeamMatch(balance, teamA, teamB, seed).result

    private external fun runTeam(room: com.ditto.runeraid.rules.NativeArenaRoom,
        bots: Array<com.ditto.runeraid.rules.NativeArenaBot>, seed: Long, step: Int, beat: Int,
        spread: Int, tempo: Int, low: Int, high: Int): IntArray

    internal fun batchMatch(balance: Balance, a: List<String>, b: List<String>, seed: Long): TeamMatch {
        val room = ArenaRoom(balance, a + b, 0L, emptySet(), seed)
        val bots = Array(4) { ArenaBot(room.numbers).native }
        val data = runTeam(room.native, bots, seed, REACTION_STEP_MS, CAST_EVERY_MS.toInt(),
            HUMAN_CAST_SPREAD_MS, HUMAN_TEMPO_SPREAD_MS, REACTION_MS.first, REACTION_MS.last)
        val casts = List(4) { mutableMapOf<String, Int>() }
        for (index in 8 until data.size step 2) {
            val card = requireNotNull(room.numbers.cardByWireId(data[index + 1]))
            casts[data[index]].merge(card.id, 1, Int::plus)
        }
        return TeamMatch(requireNotNull(room.result), casts, List(4) { i ->
            data[i * 2 + 1].toDouble() / data[i * 2].coerceAtLeast(1)
        })
    }

    fun playTeamMatch(balance: Balance, teamA: List<String>, teamB: List<String>, seed: Long, reactionMs: IntRange? = REACTION_MS,
                      castSpreadMs: Int = HUMAN_CAST_SPREAD_MS, tempoSpreadMs: Int = HUMAN_TEMPO_SPREAD_MS,
                      stepMs: Int = REACTION_STEP_MS): TeamMatch {
        require(teamA.size == 2 && teamB.size == 2) { "a 2v2 match has two heroes a side: $teamA, $teamB" }
        val step = stepMs.toLong()
        val rng = SeededRng(seed)
        val timing = CastTiming(seed, castSpreadMs, tempoSpreadMs, heroes = 4)
        val reaction = Reaction(reactionMs, timing, heroes = 4)
        val room = ArenaRoom(balance, teamA + teamB, 0L, emptySet(), seed)
        val numbers = balance.forTwoVTwo()                 // what the room plays: the bots read cards from the same numbers
        val lastCast = LongArray(4) { Long.MIN_VALUE / 2 }
        val bots = Array(4) { ArenaBot(numbers) }
        val casts = List(4) { mutableMapOf<String, Int>() }
        val dead = DoubleArray(4); val samples = IntArray(4)
        val endMs = timeLimitMs(numbers)
        val order = intArrayOf(0, 1, 2, 3)
        var t = 0L
        while (true) {
            room.tick(t)
            room.result?.let { return TeamMatch(it, casts, List(4) { i -> if (samples[i] == 0) 0.0 else dead[i] / samples[i] }) }
            for (k in 3 downTo 1) { val j = rng.nextInt(k + 1); val x = order[k]; order[k] = order[j]; order[j] = x }
            for (i in order) {
                if (t - lastCast[i] < timing.gapMs[i]) continue
                val view = room.botView(i, t)
                val me = view.heroes[i]
                if (me.knockedOut) continue
                dead[i] += deadCards(numbers, view, i).toDouble(); samples[i]++
                val pick = bots[i].pick(view, i)
                val target = pick?.let { bots[i].target(view, i, it) }
                val card = if (target != null) numbers.cardByWireId(pick) else null
                if (!reaction.castNow(i, t, card != null) || card == null) continue
                lastCast[i] = t; timing.next(i)
                // pick and target are this step's (a reaction delay re-picks at the step it ends).
                if (room.cast(i, card.wireId, target!!, t) == CastStatus.OK) casts[i].merge(card.id, 1, Int::plus)
                // Only a tick or a cast can end the room.
                room.result?.let { return TeamMatch(it, casts, List(4) { i -> if (samples[i] == 0) 0.0 else dead[i] / samples[i] }) }
            }
            t = if (t < endMs) minOf(t + step, endMs) else t + step
        }
    }

    /**
     * Hand slots holding a card that can't be cast now at all: Revive while the partner stands, or another partner-only
     * (`ally`) card while the partner is knocked out. They wait in the hand (the 2v2 hand holds 4).
     */
    private fun deadCards(numbers: Balance, view: com.ditto.runeraid.rules.ArenaRoomView, slot: Int): Int {
        val partnerDown = view.heroes[slot xor 1].knockedOut
        return view.heroes[slot].hand.count { w ->
            val c = numbers.cardByWireId(w) ?: return@count false
            c.target == CardTarget.ALLY && c.revive != partnerDown
        }
    }

    /** A team: two class ids in seat order. A composition: the same two, sorted ("cleric+mage"). */
    fun composition(team: List<String>): String = team.sorted().joinToString("+")

    /** Every team in seat order: each class pair both ways, and the same-class teams (64). */
    val TEAMS: List<List<String>> = CLASSES.flatMap { a -> CLASSES.map { b -> listOf(a, b) } }
    /** The 36 compositions, in [CLASSES] order. */
    val COMPOSITIONS: List<String> = CLASSES.flatMapIndexed { i, a -> CLASSES.drop(i).map { b -> composition(listOf(a, b)) } }
    /** The 2v2 gate's limit for any team composition against the field. */
    const val COMPOSITION_MAX = 0.70

    class TeamTable(
        /** Per class: its team's score (replays ½) over its seats in matches where the other team has no hero of that class. */
        val classRate: Map<String, Double>,
        /** Per composition: its score against every other composition (both sides, every seat order). */
        val compositionRate: Map<String, Double>,
        /** [matrix][a][b]: composition a's score against composition b. */
        val matrix: Map<String, Map<String, Double>>,
        val medianSec: Double, val koPct: Double, val replayPct: Double,
        /** Per class (every seat): mean damage dealt, cards played per match, dead hand slots per decision. */
        val dealt: Map<String, Double>, val castsPerMatch: Map<String, Map<String, Double>>, val deadSlots: Map<String, Double>,
        val matches: Int,
    )

    /** Every team in [TEAMS] against every team, [matchesPerMatchup] matches each (64 × 64 matchups), seeded from [seedOffset]. */
    fun teamTable(balance: Balance, matchesPerMatchup: Int, seedOffset: Long = 0): TeamTable {
        val n = TEAMS.size
        val classScore = CLASSES.associateWith { 0.0 }.toMutableMap(); val classGames = CLASSES.associateWith { 0 }.toMutableMap()
        val compScore = mutableMapOf<String, Double>(); val compGames = mutableMapOf<String, Int>()
        val pairScore = mutableMapOf<Pair<String, String>, Double>(); val pairGames = mutableMapOf<Pair<String, String>, Int>()
        val dealt = CLASSES.associateWith { 0.0 }.toMutableMap(); val seats = CLASSES.associateWith { 0 }.toMutableMap()
        val dead = CLASSES.associateWith { 0.0 }.toMutableMap()
        val casts = CLASSES.associateWith { mutableMapOf<String, Int>() }
        val lengths = mutableListOf<Long>(); var kos = 0; var replays = 0; var all = 0
        // Bound retained match histories as the ordered team grid grows.
        for (first in 0 until n * n step 128) {
            val played: List<List<TeamMatch>> = java.util.stream.IntStream.range(first, minOf(first + 128, n * n)).parallel().mapToObj { p ->
                List(matchesPerMatchup) { m -> batchMatch(balance, TEAMS[p / n], TEAMS[p % n], seedOffset + p * 1_000_000L + m) }
            }.collect(java.util.stream.Collectors.toList())
            for (i in played.indices) {
                val p = first + i
                val a = TEAMS[p / n]; val b = TEAMS[p % n]
                val ca = composition(a); val cb = composition(b)
                for (m in played[i]) {
                    val r = m.result
                    all++; lengths += r.endedAtMs
                    if (r.how == ArenaRoomEnd.KNOCKOUT) kos++
                    if (r.winnerTeam == null) replays++
                    val scores = listOf(teamScore(r, 0), teamScore(r, 1))
                    val lineup = a + b
                    for (slot in 0..3) {
                        val c = lineup[slot]; val team = slot / 2
                        val others = if (team == 0) b else a
                        if (c !in others) { classScore[c] = classScore.getValue(c) + scores[team]; classGames[c] = classGames.getValue(c) + 1 }
                        dealt[c] = dealt.getValue(c) + r.damageDealt[slot]; seats[c] = seats.getValue(c) + 1
                        dead[c] = dead.getValue(c) + m.deadSlots[slot]
                        m.casts[slot].forEach { (card, k) -> casts.getValue(c).merge(card, k, Int::plus) }
                    }
                    pairScore.merge(ca to cb, scores[0], Double::plus); pairGames.merge(ca to cb, 1, Int::plus)
                    pairScore.merge(cb to ca, scores[1], Double::plus); pairGames.merge(cb to ca, 1, Int::plus)
                    if (ca != cb) {
                        compScore.merge(ca, scores[0], Double::plus); compGames.merge(ca, 1, Int::plus)
                        compScore.merge(cb, scores[1], Double::plus); compGames.merge(cb, 1, Int::plus)
                    }
                }
            }
        }
        lengths.sort()
        return TeamTable(
            classRate = CLASSES.associateWith { classScore.getValue(it) / classGames.getValue(it) },
            compositionRate = COMPOSITIONS.associateWith { compScore.getValue(it) / compGames.getValue(it) },
            matrix = COMPOSITIONS.associateWith { x -> COMPOSITIONS.associateWith { y -> pairScore.getValue(x to y) / pairGames.getValue(x to y) } },
            medianSec = lengths[lengths.size / 2] / 1000.0, koPct = kos * 100.0 / all, replayPct = replays * 100.0 / all,
            dealt = CLASSES.associateWith { dealt.getValue(it) / seats.getValue(it) },
            castsPerMatch = CLASSES.associateWith { c -> casts.getValue(c).mapValues { it.value.toDouble() / seats.getValue(c) } },
            deadSlots = CLASSES.associateWith { dead.getValue(it) / seats.getValue(it) },
            matches = all,
        )
    }

    private fun teamScore(r: ArenaRoomResult, team: Int) = when (r.winnerTeam) { team -> 1.0; null -> 0.5; else -> 0.0 }

    /** The composition with the highest rate against the field, and that rate. */
    fun bestComposition(t: TeamTable): Pair<String, Double> = t.compositionRate.maxBy { it.value }.toPair()

    /** "Cleric & Mage" for "cleric+mage". */
    fun compositionName(balance: Balance, comp: String): String = comp.split("+").joinToString(" & ") { balance.heroClass(it).name }

    /** The `twoVTwo` section as lines (on top of `tournament`): "Warrior Arena HP 420 → 400", "Revive HP 25 %". */
    fun twoVTwoOverrides(balance: Balance): List<String> {
        val before = balance.forTournament()
        val after = balance.forTwoVTwo()
        val out = mutableListOf<String>()
        fun line(what: String, a: Any, b: Any) { if (a != b) out += "$what $a → $b" }
        line("Arena matchMs", before.arena.matchMs, after.arena.matchMs)
        line("Arena glowMs", before.arena.glowMs, after.arena.glowMs)
        line("Arena darkMs", before.arena.darkMs, after.arena.darkMs)
        for (c in before.classes) line("${c.name} Arena HP", c.arenaHp, after.heroClass(c.id).arenaHp)
        for (c in before.cards) {
            val n = after.card(c.id)
            line("${c.name} cost", c.cost, n.cost); line("${c.name} damage", c.damage, n.damage)
            line("${c.name} blockMs", c.blockMs, n.blockMs); line("${c.name} dodgeMs", c.dodgeMs, n.dodgeMs)
            line("${c.name} guardMs", c.guardMs, n.guardMs); line("${c.name} powerGift", c.powerGift, n.powerGift)
            line("${c.name} poisonPerTick", c.poisonPerTick, n.poisonPerTick); line("${c.name} poisonMs", c.poisonMs, n.poisonMs)
            line("${c.name} markPct", c.markPct, n.markPct); line("${c.name} partyHealPct", c.partyHealPct, n.partyHealPct)
            line("${c.name} soloHealPct", c.soloHealPct, n.soloHealPct); line("${c.name} selfHealPct", c.selfHealPct, n.selfHealPct)
        }
        out += "Revive HP ${balance.twoVTwo.arenaReviveHpPct} %"
        return out
    }

    /** Score of a duel for side 0 (a win 1, a draw ½). */
    private fun score(d: Duel, side: Int) = when (d.winnerSide) { side -> 1.0; null -> 0.5; else -> 0.0 }

    /** [matrix][a][b]: a's score against b (draws ½), [matchesPerPair] duels per ordered pair. */
    class Table(val matrix: Map<String, Map<String, Double>>, val overall: Map<String, Double>, val medianSec: Double,
                val drawPct: Double, val koPct: Double,
                /** Per class over its non-mirror duels: mean damage dealt, mean HP left (per mille), cards played per duel. */
                val dealt: Map<String, Double>, val hpLeft: Map<String, Double>, val castsPerDuel: Map<String, Map<String, Double>>)

    /** [startGapMs]: as in [play] (null = the unsynced 0–499 ms start). */
    fun fullTable(balance: Balance, matchesPerPair: Int, seedOffset: Long = 0, staleAfter: Int = ArenaBot.STALE_AFTER_CASTS,
                  castSpreadMs: Int = 0, tempoSpreadMs: Int = 0, startGapMs: Int? = null, stepMs: Int = STEP_MS.toInt(),
                  reactionMs: IntRange? = null): Table =
        tableOf(matchesPerPair, seedOffset) { a, b, seed ->
            play(balance, a, b, seed, staleAfter = staleAfter, castSpreadMs = castSpreadMs, tempoSpreadMs = tempoSpreadMs,
                startGapMs = startGapMs, stepMs = stepMs, reactionMs = reactionMs)
        }

    /** [fullTable] for host-run duels ([playRoomDuel]); a replay counts as half a win, like a draw. */
    fun roomFullTable(balance: Balance, matchesPerPair: Int, seedOffset: Long = 0, staleAfter: Int = ArenaBot.STALE_AFTER_CASTS,
                      castSpreadMs: Int = 0, tempoSpreadMs: Int = 0, stepMs: Int = STEP_MS.toInt(), reactionMs: IntRange? = null): Table =
        tableOf(matchesPerPair, seedOffset) { a, b, seed -> playRoomDuel(balance, a, b, seed, staleAfter, castSpreadMs, tempoSpreadMs, stepMs, reactionMs) }

    private fun tableOf(matchesPerPair: Int, seedOffset: Long, duel: (String, String, Long) -> Duel): Table {
        // Every duel is seeded and independent, so the ordered pairs play in parallel; the sums below then run in the
        // same order as one loop would, so every number is the same as a sequential run.
        val n = CLASSES.size
        val played: List<List<Duel>> = java.util.stream.IntStream.range(0, n * n).parallel().mapToObj { p ->
            List(matchesPerPair) { m -> duel(CLASSES[p / n], CLASSES[p % n], seedOffset + p * 1_000_000L + m) }
        }.collect(java.util.stream.Collectors.toList())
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
                    val d = played[ia * n + ib][m]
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
    fun table(balance: Balance, matchesPerPair: Int, startGapMs: Int? = null): Map<String, Double> =
        fullTable(balance, matchesPerPair, startGapMs = startGapMs).overall

    /** [table] for host-run duels through [ArenaRoom] (replays ½). */
    fun roomTable(balance: Balance, matchesPerPair: Int): Map<String, Double> = roomFullTable(balance, matchesPerPair).overall

    /** Phone-to-phone under the reaction model ([REACTION_MS]): the balance gate's setting, seeded 0..[REACTION_START_GAP_MS] ms start gap. */
    fun reactionTable(balance: Balance, matchesPerPair: Int, seedOffset: Long = 0, staleAfter: Int = ArenaBot.STALE_AFTER_CASTS): Table =
        fullTable(balance, matchesPerPair, seedOffset, staleAfter, HUMAN_CAST_SPREAD_MS, HUMAN_TEMPO_SPREAD_MS,
            startGapMs = REACTION_START_GAP_MS, stepMs = REACTION_STEP_MS, reactionMs = REACTION_MS)

    /** Host-run duels under the reaction model; the room applies [balance]'s `tournament` section itself (what a tournament really plays). */
    fun reactionRoomTable(balance: Balance, matchesPerPair: Int, seedOffset: Long = 0, staleAfter: Int = ArenaBot.STALE_AFTER_CASTS): Table =
        roomFullTable(balance, matchesPerPair, seedOffset, staleAfter, HUMAN_CAST_SPREAD_MS, HUMAN_TEMPO_SPREAD_MS,
            stepMs = REACTION_STEP_MS, reactionMs = REACTION_MS)

    /**
     * The engine-agreement pair: phone-to-phone and host-run under the reaction model on the same numbers by construction
     * ([withoutTournament] on both sides, whatever [balance]'s `tournament` section holds), so the two rates differ only
     * by the engine. The per-engine gates ([reactionTable], [reactionRoomTable]) keep what each mode really plays.
     */
    fun agreementTables(balance: Balance, matchesPerPair: Int, seedOffset: Long = 0, staleAfter: Int = ArenaBot.STALE_AFTER_CASTS): Pair<Table, Table> {
        val same = withoutTournament(balance)
        return reactionTable(same, matchesPerPair, seedOffset, staleAfter) to reactionRoomTable(same, matchesPerPair, seedOffset, staleAfter)
    }

    /** Everything `simulateArena` writes: the reaction-model tables (gated) and the instant-bot history. */
    class Report(
        /** [reactionTable] and [reactionRoomTable]. */
        val phone: Table, val room: Table,
        /** History: the simulator's defaults (fixed 1.5 s beat, the unsynced 0–499 ms start, instant bots). */
        val fixedBeat: Table,
        /** History: [ROBUSTNESS_TIMINGS] in order, host-run, instant bots. */
        val robustness: List<Table>,
        /** [agreementTables]: the same numbers on both engines (the gated pair itself when the section is empty). */
        val agreePhone: Table, val agreeRoom: Table,
        /** History: phone-to-phone and host-run at [ENGINE_CHECK_CAST_SPREAD_MS] / [ENGINE_CHECK_TEMPO_SPREAD_MS], no section. */
        val enginePhone: Table, val engineRoom: Table,
        /** [teamTable] at [TEAM_REPORT_MATCHES] per matchup: host-run 2v2 under the reaction model. */
        val teams: TeamTable,
    )

    /** 2v2 matches per matchup in the report (64 × 64 matchups). */
    const val TEAM_REPORT_MATCHES = 100

    fun fullReport(balance: Balance, matchesPerPair: Int, seedOffset: Long = 0, staleAfter: Int = ArenaBot.STALE_AFTER_CASTS): Report {
        val same = withoutTournament(balance)
        val phone = reactionTable(balance, matchesPerPair, seedOffset, staleAfter)
        val room = reactionRoomTable(balance, matchesPerPair, seedOffset, staleAfter)
        val (agreePhone, agreeRoom) = if (balance.tournament.isEmpty) phone to room else agreementTables(balance, matchesPerPair, seedOffset, staleAfter)
        return Report(
            phone = phone,
            room = room,
            agreePhone = agreePhone, agreeRoom = agreeRoom,
            fixedBeat = fullTable(balance, matchesPerPair, seedOffset, staleAfter),
            robustness = ROBUSTNESS_TIMINGS.map { (c, t) -> roomFullTable(balance, matchesPerPair, seedOffset, staleAfter, c, t) },
            enginePhone = fullTable(same, matchesPerPair, seedOffset, staleAfter, ENGINE_CHECK_CAST_SPREAD_MS, ENGINE_CHECK_TEMPO_SPREAD_MS),
            engineRoom = roomFullTable(same, matchesPerPair, seedOffset, staleAfter, ENGINE_CHECK_CAST_SPREAD_MS, ENGINE_CHECK_TEMPO_SPREAD_MS),
            teams = teamTable(balance, TEAM_REPORT_MATCHES, seedOffset),
        )
    }

    /** "fixed 1.5 s", "±500 ms", "±500 ms + tempo 1.2–1.8 s". */
    fun timingLabel(castSpreadMs: Int, tempoSpreadMs: Int): String {
        val cast = if (castSpreadMs == 0) (if (tempoSpreadMs == 0) "fixed 1.5 s" else "no cast spread") else "±$castSpreadMs ms"
        val tempo = if (tempoSpreadMs == 0) "" else String.format(Locale.ROOT, " + tempo %.1f–%.1f s",
            (CAST_EVERY_MS - tempoSpreadMs) / 1000.0, (CAST_EVERY_MS + tempoSpreadMs) / 1000.0)
        return cast + tempo
    }

    /** Class averages can hide a one-sided matchup. Check both seat orders on each engine. */
    val TRACKED_PAIRS = listOf(
        "warlock" to "monk", "druid" to "ranger", "mage" to "warrior", "cleric" to "druid",
        "mage" to "cleric", "cleric" to "ranger", "monk" to "mage", "warrior" to "warlock",
        "druid" to "rogue", "druid" to "warlock",
    )
    val PAIR_RANGE = 0.35..0.65

    fun pairRate(t: Table, a: String, b: String): Double {
        val first = t.matrix.getValue(a).getValue(b)
        val second = 1.0 - t.matrix.getValue(b).getValue(a)
        return (first + second) / 2
    }

    private fun StringBuilder.trackedPairs(balance: Balance, table: Table) {
        for ((a, b) in TRACKED_PAIRS) {
            val label = "${balance.heroClass(a).name} against ${balance.heroClass(b).name}"
            appendLine("$label across both seat orders: ${f(pairRate(table, a, b))} " +
                "(test range ${f(PAIR_RANGE.start)}–${f(PAIR_RANGE.endInclusive)}).")
        }
    }

    /** The highest win rate of any class pair (not mirrors), as "Warrior over Rogue" to its rate. */
    fun worstPair(balance: Balance, t: Table): Pair<String, Double> {
        var best = "" to -1.0
        for (a in CLASSES) for (b in CLASSES) if (a != b) {
            val r = t.matrix.getValue(a).getValue(b)
            if (r > best.second) best = "${balance.heroClass(a).name} over ${balance.heroClass(b).name}" to r
        }
        return best
    }

    /** The `tournament` section as lines: "Warrior Arena HP 420 → 400", "Cleave damage 12 → 14". */
    fun tournamentOverrides(balance: Balance): List<String> {
        val t = balance.tournament
        val after = balance.forTournament()
        val out = mutableListOf<String>()
        fun line(what: String, before: Any, now: Any) { if (before != now) out += "$what $before → $now" }
        line("Arena matchMs", balance.arena.matchMs, after.arena.matchMs)
        line("Arena countdownMs", balance.arena.countdownMs, after.arena.countdownMs)
        line("Arena glowMs", balance.arena.glowMs, after.arena.glowMs)
        line("Arena darkMs", balance.arena.darkMs, after.arena.darkMs)
        for (c in balance.classes) if (c.id in t.classes) line("${c.name} Arena HP", c.arenaHp, after.heroClass(c.id).arenaHp)
        for (c in balance.cards) if (c.id in t.cards) {
            val n = after.card(c.id)
            line("${c.name} cost", c.cost, n.cost); line("${c.name} damage", c.damage, n.damage)
            line("${c.name} blockMs", c.blockMs, n.blockMs); line("${c.name} dodgeMs", c.dodgeMs, n.dodgeMs)
            line("${c.name} tauntMs", c.tauntMs, n.tauntMs); line("${c.name} poisonPerTick", c.poisonPerTick, n.poisonPerTick)
            line("${c.name} poisonMs", c.poisonMs, n.poisonMs); line("${c.name} markPct", c.markPct, n.markPct)
            line("${c.name} partyHealPct", c.partyHealPct, n.partyHealPct); line("${c.name} soloHealPct", c.soloHealPct, n.soloHealPct)
            line("${c.name} selfHealPct", c.selfHealPct, n.selfHealPct)
        }
        return out
    }

    private fun f(x: Double, d: Int = 2) = String.format(Locale.ROOT, "%.${d}f", x)

    private fun StringBuilder.matrixTable(balance: Balance, t: Table) {
        appendLine("| | " + CLASSES.joinToString(" | ") { balance.heroClass(it).name } + " |")
        appendLine("| --- | " + CLASSES.joinToString(" | ") { "---:" } + " |")
        for (a in CLASSES) appendLine("| ${balance.heroClass(a).name} | " + CLASSES.joinToString(" | ") { b -> f(t.matrix.getValue(a).getValue(b)) } + " |")
    }

    private fun StringBuilder.perClassTable(numbers: Balance, t: Table) {
        appendLine("| Class | HP | Damage dealt | HP left % | Cards played (per match) |")
        appendLine("| --- | ---: | ---: | ---: | --- |")
        for (c in CLASSES) {
            val played = numbers.heroClass(c).arenaDeck.joinToString(", ") { id -> "${numbers.card(id).name} ${f(t.castsPerDuel.getValue(c)[id] ?: 0.0, 1)}" }
            appendLine("| ${numbers.heroClass(c).name} | ${numbers.heroClass(c).arenaHp} | ${f(t.dealt.getValue(c), 0)} | ${f(t.hpLeft.getValue(c) / 10, 0)} | $played |")
        }
    }

    private fun StringBuilder.overallTable(balance: Balance, t: Table) {
        appendLine("| Class | Win rate | In range |")
        appendLine("| --- | ---: | --- |")
        for (c in CLASSES) { val r = t.overall.getValue(c); appendLine("| ${balance.heroClass(c).name} | ${f(r)} | ${if (r in IN_RANGE) "yes" else "**no**"} |") }
    }

    private fun StringBuilder.engineTable(balance: Balance, phone: Table, room: Table) {
        appendLine("| Class | Phone-to-phone | Host-run | Difference | Within 0.05 |")
        appendLine("| --- | ---: | ---: | ---: | --- |")
        for (c in CLASSES) {
            val p = phone.overall.getValue(c); val r = room.overall.getValue(c)
            appendLine("| ${balance.heroClass(c).name} | ${f(p)} | ${f(r)} | ${String.format(Locale.ROOT, "%+.2f", r - p)} | ${if (kotlin.math.abs(r - p) <= 0.05) "yes" else "**no**"} |")
        }
    }

    private fun StringBuilder.twoVTwoSection(balance: Balance, t: TeamTable) {
        val numbers = balance.forTwoVTwo()
        appendLine("## 2v2")
        appendLine()
        appendLine("Host-run 2v2 tournament matches through `ArenaRoom` with four heroes (plan phase 7): slots 0–1 against 2–3, each hero")
        appendLine("played by the shared `ArenaBot` room-view policy (`pick(view, slot)`, cast at `ArenaBot.target`, as `MatchRun`'s host")
        appendLine("bots), under the reaction model above. Every team (each class pair in both seat orders, and the eight same-class teams:")
        appendLine("64) plays every team, $TEAM_REPORT_MATCHES matches per matchup (${t.matches} matches). Each class plays its `arena2v2Deck`; the room applies")
        appendLine("balance.json `tournament`, then `twoVTwo`:")
        appendLine()
        twoVTwoOverrides(balance).forEach { appendLine("- $it") }
        appendLine()
        appendLine("`ArenaSimTest.twoVTwoKeepsEveryClassInRange` gates every class at 0.40–0.60 and `noTeamCompositionDominates` every")
        appendLine("composition at ${f(COMPOSITION_MAX)} or less, on seed offset 1.7e10 (not the 1v1 gates' or this report's; one of the tuning seed sets).")
        appendLine()
        appendLine("### Overall per class")
        appendLine()
        appendLine("A class's rate counts its seats in matches where the other team has no hero of its class (a replay counts half).")
        appendLine()
        appendLine("| Class | Win rate | In range |")
        appendLine("| --- | ---: | --- |")
        for (c in CLASSES) { val r = t.classRate.getValue(c); appendLine("| ${balance.heroClass(c).name} | ${f(r)} | ${if (r in IN_RANGE) "yes" else "**no**"} |") }
        appendLine()
        appendLine("### Team compositions against the field")
        appendLine()
        appendLine("| Composition | Win rate | At most ${f(COMPOSITION_MAX)} |")
        appendLine("| --- | ---: | --- |")
        for (c in COMPOSITIONS.sortedByDescending { t.compositionRate.getValue(it) }) {
            val r = t.compositionRate.getValue(c)
            appendLine("| ${compositionName(balance, c)} | ${f(r)} | ${if (r <= COMPOSITION_MAX) "yes" else "**no**"} |")
        }
        appendLine()
        val clerics = t.compositionRate.getValue(composition(listOf("cleric", "cleric")))
        appendLine("Double Cleric against the field: ${f(clerics)} (test range ${f(PAIR_RANGE.start)}–${f(PAIR_RANGE.endInclusive)}).")
        appendLine()
        val (best, rate) = bestComposition(t)
        appendLine("Best composition: ${compositionName(balance, best)} ${f(rate)}. Median match length: ${f(t.medianSec, 1)} s. Knockouts: ${f(t.koPct, 1)} %.")
        appendLine("Replays: ${f(t.replayPct, 1)} %.")
        appendLine()
        appendLine("### Composition against composition (row against column)")
        appendLine()
        appendLine("| | " + COMPOSITIONS.joinToString(" | ") { compositionName(balance, it) } + " |")
        appendLine("| --- | " + COMPOSITIONS.joinToString(" | ") { "---:" } + " |")
        for (a in COMPOSITIONS) appendLine("| ${compositionName(balance, a)} | " + COMPOSITIONS.joinToString(" | ") { b -> f(t.matrix.getValue(a).getValue(b)) } + " |")
        appendLine()
        appendLine("### Per class (every seat, means per match; damage dealt includes poison)")
        appendLine()
        appendLine("Dead cards: hand slots (of ${numbers.raid.handSize}) holding a card that can't be cast at all then (Revive while the partner stands; Guard")
        appendLine("Ally or Mana Gift while the partner is down), averaged over the hero's decision points.")
        appendLine()
        appendLine("| Class | HP | Damage dealt | Dead cards | Cards played (per match) |")
        appendLine("| --- | ---: | ---: | ---: | --- |")
        for (c in CLASSES) {
            val cls = numbers.heroClass(c)
            val played = cls.arena2v2Deck.joinToString(", ") { id -> "${numbers.card(id).name} ${f(t.castsPerMatch.getValue(c)[id] ?: 0.0, 1)}" }
            appendLine("| ${cls.name} | ${cls.arenaHp} | ${f(t.dealt.getValue(c), 0)} | ${f(t.deadSlots.getValue(c))} | $played |")
        }
        appendLine()
    }

    fun report(balance: Balance, matchesPerPair: Int, r: Report): String = buildString {
        fun name(id: String) = balance.heroClass(id).name
        val numbers = balance.forTournament()
        val overrides = tournamentOverrides(balance)
        val spread = timingLabel(HUMAN_CAST_SPREAD_MS, HUMAN_TEMPO_SPREAD_MS)
        appendLine("# Arena simulator report")
        appendLine()
        appendLine("Generated by `./gradlew :android:core:simulateArena` (balance version ${balance.version}). Do not edit by hand, except below")
        appendLine("\"$NOTES_HEADING\", which the simulator keeps when it rewrites this file.")
        appendLine()
        appendLine("Bot against bot in the 1v1 Arena: two shared `ArenaHero`s on one simulated clock, each playing the shared `ArenaBot`")
        appendLine("policy of both clients' auto-play (defend under 50 % HP when not shielded; else the opponent's glowing weakness; else,")
        appendLine("a follow-up on the previous target or, at 6+ power, a stale attack or one scored for damage and affordable combos). No network delay. A match")
        appendLine("ends at a knockout or after ${timeLimitMs(balance) / 1000} s. $matchesPerPair matches per ordered pair. Win rates count a draw or a replay as half a win.")
        appendLine()
        appendLine("**The reaction model** (the balance gates' bots since 2026-11-26): each bot's cast gap is 1.5 s ± ${HUMAN_CAST_SPREAD_MS} ms around its own")
        appendLine("tempo of ${(CAST_EVERY_MS - HUMAN_TEMPO_SPREAD_MS) / 1000.0}–${(CAST_EVERY_MS + HUMAN_TEMPO_SPREAD_MS) / 1000.0} s (drawn once per match), and each time it becomes able to cast it first waits a fresh ${REACTION_MS.first}–${REACTION_MS.last} ms, then casts what it would pick then")
        appendLine("(${REACTION_STEP_MS} ms steps). Bots without the delay cast on the very millisecond their power fills, which in exact phase is")
        appendLine("the millisecond the opponent's weakness glow opens: a ×3 hit no person lands (the 2026-11-26 note).")
        appendLine()
        appendLine("## Phone-to-phone Arena (reaction model)")
        appendLine()
        appendLine("Each phone runs its own hero; the two heroes start a seeded 0–$REACTION_START_GAP_MS ms apart (the synced start's residual), and a")
        appendLine("time-out goes to the higher HP share (equal: a draw). `ArenaSimTest.phoneArenaUnderTheReactionModelKeepsEveryClassInRange`")
        appendLine("gates this on its own seeds: every class 0.40–0.60.")
        appendLine()
        appendLine("### Win rate (row against column)")
        appendLine()
        matrixTable(balance, r.phone)
        appendLine()
        appendLine("### Overall (non-mirror matches, both seats)")
        appendLine()
        overallTable(balance, r.phone)
        appendLine()
        trackedPairs(balance, r.phone)
        val (pp, ppr) = worstPair(balance, r.phone)
        appendLine("Most one-sided pair: $pp ${f(ppr)}. Median match length: ${f(r.phone.medianSec, 1)} s.")
        appendLine("Knockouts: ${f(r.phone.koPct, 1)} %. Draws: ${f(r.phone.drawPct, 1)} %.")
        appendLine()
        appendLine("### Per class (non-mirror matches, means per match)")
        appendLine()
        perClassTable(balance, r.phone)
        appendLine()
        appendLine("## Host-run duels (reaction model)")
        appendLine()
        appendLine("The same bots through the tournament's host-run `ArenaRoom`: both heroes on the host's one clock (no start gap), cast")
        appendLine("and hit applied together, and the room's end rules (no draws: higher HP share at the time limit, then more damage")
        appendLine("dealt, poison included, else a replay). The room plays balance.json `tournament`, overrides of today's Arena numbers")
        appendLine("for host-run matches only" + if (overrides.isEmpty()) ". The section is empty: today's numbers, the same as the phones." else ":")
        if (overrides.isNotEmpty()) { appendLine(); overrides.forEach { appendLine("- $it") } }
        appendLine("`ArenaSimTest.hostRunDuelsUnderTheReactionModelKeepEveryClassInRange` gates this on its own seeds: every class 0.40–0.60.")
        appendLine()
        appendLine("### Win rate (row against column)")
        appendLine()
        matrixTable(balance, r.room)
        appendLine()
        appendLine("### Overall (non-mirror matches, both seats)")
        appendLine()
        overallTable(balance, r.room)
        appendLine()
        trackedPairs(balance, r.room)
        val (rp, rpr) = worstPair(balance, r.room)
        appendLine("Most one-sided pair: $rp ${f(rpr)}. Median match length: ${f(r.room.medianSec, 1)} s.")
        appendLine("Knockouts: ${f(r.room.koPct, 1)} %. Replays: ${f(r.room.drawPct, 1)} %.")
        appendLine()
        appendLine("### Per class (non-mirror matches, means per match; damage dealt includes poison)")
        appendLine()
        perClassTable(numbers, r.room)
        appendLine()
        appendLine("### The two engines under the reaction model")
        appendLine()
        appendLine("The same numbers (today's Arena numbers, no tournament section), bots and seeds on both engines. `ArenaSimTest.theTwoEnginesAgreeUnderTheReactionModel` checks every")
        appendLine("class within 0.05.")
        appendLine()
        engineTable(balance, r.agreePhone, r.agreeRoom)
        appendLine()
        twoVTwoSection(balance, r.teams)
        appendLine("## History: instant bots (not gated since 2026-11-26)")
        appendLine()
        appendLine("The tables the Arena and the Tournament were tuned and gated on until 2026-11-26. Their bots cast the moment they are")
        appendLine("able (no reaction delay), on ${STEP_MS} ms steps; with that, the results depend on the start gap and on the engine (the")
        appendLine("2026-11-26 note). Kept for comparison; superseded by the reaction-model tables above.")
        appendLine()
        appendLine("### Fixed 1.5 s beat, each hero starting 0–${MAX_START_OFFSET_MS} ms apart (the Arena's table until 2026-11-26)")
        appendLine()
        appendLine("Phone-to-phone, the simulator's defaults: one cast per 1.5 s at most, each hero starting 0–${MAX_START_OFFSET_MS} ms apart (seeded),")
        appendLine("higher HP % wins at the time limit.")
        appendLine()
        appendLine("#### Win rate (row against column)")
        appendLine()
        matrixTable(balance, r.fixedBeat)
        appendLine()
        appendLine("#### Overall (non-mirror matches, both seats)")
        appendLine()
        overallTable(balance, r.fixedBeat)
        appendLine()
        appendLine("Median match length: ${f(r.fixedBeat.medianSec, 1)} s. Knockouts: ${f(r.fixedBeat.koPct, 1)} %. Draws: ${f(r.fixedBeat.drawPct, 1)} %.")
        appendLine()
        appendLine("#### Per class (non-mirror matches, means per match)")
        appendLine()
        perClassTable(balance, r.fixedBeat)
        appendLine()
        appendLine("### Host-run at other bot timings (instant bots)")
        appendLine()
        if (overrides.isEmpty()) {
            appendLine("The room with balance.json `tournament` applied: empty, so today's numbers. Until 2026-11-26 this table had the six")
            appendLine("tournament overrides (the 2026-11-26 Tournament note), and its ±500 ms + tempo row was the Tournament gate.")
        } else appendLine("The room with balance.json `tournament` applied.")
        appendLine()
        appendLine("| Bot timing | " + CLASSES.joinToString(" | ") { name(it) } + " | All in range | Most one-sided pair |")
        appendLine("| --- | " + CLASSES.joinToString(" | ") { "---:" } + " | --- | --- |")
        ROBUSTNESS_TIMINGS.forEachIndexed { i, (c, tm) ->
            val t = r.robustness[i]
            val (p, pr) = worstPair(balance, t)
            appendLine("| ${timingLabel(c, tm)} | " + CLASSES.joinToString(" | ") { f(t.overall.getValue(it)) } +
                " | ${if (CLASSES.all { t.overall.getValue(it) in IN_RANGE }) "yes" else "**no**"} | $p ${f(pr)} |")
        }
        appendLine()
        appendLine("### Engine check at ${timingLabel(ENGINE_CHECK_CAST_SPREAD_MS, ENGINE_CHECK_TEMPO_SPREAD_MS)} (instant bots; the engine test until 2026-11-26)")
        appendLine()
        appendLine("Today's numbers on both engines, the same wide timing. Instant bots agree only when the timing noise is this large (at")
        appendLine("±500 ms the instant bots can disagree). See the reaction-model comparison above for the current gate.")
        appendLine()
        engineTable(balance, r.enginePhone, r.engineRoom)
    }
}

/**
 * Args: the report path (default docs/arena-sim.md); `--balance <json>`, `--matches <n>` (default 500), `--seed-offset <n>`,
 * `--trace a,b,seed`, `--stale <n>`; `--teams <n>` prints the 2v2 table at n matches per matchup and writes nothing; `--tune castSpread,tempoSpread` prints the host-run (Tournament) table at that bot
 * timing and writes nothing.
 */
object ArenaSimMain {
    @JvmStatic fun main(args: Array<String>) {
        fun option(name: String) = args.indexOf(name).takeIf { it >= 0 }?.let { requireNotNull(args.getOrNull(it + 1)) { "$name needs a value" } }
        val values = listOf("--balance", "--matches", "--seed-offset", "--trace", "--stale", "--tune", "--teams").mapNotNull { option(it) }.toSet()
        val balance = option("--balance")?.let { Balance.parse(File(it).readText()) } ?: Balance.default
        val matches = option("--matches")?.toInt() ?: 500
        val out = File(args.firstOrNull { !it.startsWith("--") && it !in values } ?: "docs/arena-sim.md")
        option("--trace")?.let { spec ->
            val (a, b, seed) = spec.split(",")
            val sb = StringBuilder()
            println(ArenaSim.play(balance, a, b, seed.toLong(), sb)); print(sb); return
        }
        val seedOffset = option("--seed-offset")?.toLong() ?: 0
        val stale = option("--stale")?.toInt() ?: ArenaBot.STALE_AFTER_CASTS
        option("--teams")?.let { spec ->
            // Tuning aid, writes nothing: the 2v2 table for --balance at <n> matches per matchup (64 × 64 matchups).
            val t0 = System.currentTimeMillis()
            val t = ArenaSim.teamTable(balance, spec.toInt(), seedOffset)
            println("2v2, ${t.matches} matches, ${(System.currentTimeMillis() - t0) / 1000} s: " +
                ArenaSim.CLASSES.joinToString(" ") { "$it %.3f".format(Locale.ROOT, t.classRate.getValue(it)) })
            for (c in ArenaSim.COMPOSITIONS) println("  $c %.3f".format(Locale.ROOT, t.compositionRate.getValue(c)))
            println("  median %.1f s, KO %.1f %%, replays %.1f %%".format(Locale.ROOT, t.medianSec, t.koPct, t.replayPct))
            for (c in ArenaSim.CLASSES) println("  $c dealt %.0f dead %.2f ".format(Locale.ROOT, t.dealt.getValue(c), t.deadSlots.getValue(c)) +
                t.castsPerMatch.getValue(c).entries.sortedBy { it.key }.joinToString(" ") { "${it.key} %.1f".format(Locale.ROOT, it.value) })
            return
        }
        option("--tune")?.let { spec ->
            // Tuning aid, writes nothing: the host-run table at "castSpread,tempoSpread" (ms) for --balance, with its tournament numbers.
            val (c, tm) = spec.split(",").map { it.toInt() }
            val t = ArenaSim.roomFullTable(balance, matches, seedOffset, stale, c, tm)
            println("${ArenaSim.timingLabel(c, tm)}: " + ArenaSim.CLASSES.joinToString(" ") { "$it %.3f".format(Locale.ROOT, t.overall.getValue(it)) } +
                " | worst ${ArenaSim.worstPair(balance, t)}")
            for (a in ArenaSim.CLASSES) println("  $a " + ArenaSim.CLASSES.joinToString(" ") { "%.2f".format(Locale.ROOT, t.matrix.getValue(a).getValue(it)) })
            return
        }
        val report = ArenaSim.report(balance, matches, ArenaSim.fullReport(balance, matches, seedOffset, stale))
        val marker = "\n" + ArenaSim.NOTES_HEADING + "\n"
        val notes = out.takeIf { it.exists() }?.readText()?.substringAfter(marker, "")?.takeIf { it.isNotBlank() }
        out.writeText(if (notes == null) report else report + marker + notes)
        println(report)
        println("wrote ${out.path}")
    }
}
