package com.ditto.runeraid.stats

import com.ditto.runeraid.rules.ArenaResult

/** One team's best won run on one difficulty board. [names] are the heroes' latest names, in [heroIds] order. */
data class TeamRank(
    val rank: Int,
    val heroIds: List<String>,
    val names: List<String>,
    val score: Int,
    val runId: String,
    val playedAtMs: Long,
    val tableLabel: String,
    val hostCode: String,
    val difficulty: String,
    val eventName: String?,
)

/** The top teams of one difficulty, best first. */
data class DifficultyBoard(val difficulty: String, val teams: List<TeamRank>)

/** One hero's best single run for a number (damage or healing). */
data class PlayerRank(
    val rank: Int,
    val heroId: String,
    val deviceCode: String,
    /** The hero's latest name. */
    val name: String,
    /** Class and portrait in that run. */
    val classId: String,
    val portraitId: Int,
    val value: Int,
    val runId: String,
    val playedAtMs: Long,
    val tableLabel: String,
    val difficulty: String,
)

/** One hero on the Arena most-wins board. */
data class ArenaRank(
    val rank: Int,
    val heroId: String,
    val deviceCode: String,
    val name: String,
    /** Class and portrait in the hero's latest match. */
    val classId: String,
    val portraitId: Int,
    val wins: Int,
    val matches: Int,
    val draws: Int,
    /** Wins ÷ matches, rounded to a whole percent. */
    val winPercent: Int,
    /** When the hero got its last win (the tie-break: earliest to reach that many wins). */
    val reachedAtMs: Long,
    val lastPlayedAtMs: Long,
)

/** Ids of the Arena matches where any record says bots played (either phone's record is enough). The one rule for "a bot match". */
fun botMatchIds(records: List<ArenaRecord>): Set<String> = records.filter { it.hasBots }.map { it.matchId }.toSet()

/** True when any record of Arena match [matchId] says bots played ([botMatchIds]). */
fun arenaMatchHasBots(records: List<ArenaRecord>, matchId: String): Boolean = matchId in botMatchIds(records)

/**
 * True for the record a phone in bot mode wrote (its own player was a bot). Read from [ArenaRecord.selfBot]. A record
 * without that field (written by an older build) falls back to `hasBots && codeHash == null` (a bot never gets a code).
 * That fallback is wrong for one case: a human's record of a result that was not confirmed (no claim code is made) against
 * a bot, from an older build, is taken for a bot's, so lookup by name hides it and it names nobody.
 */
internal val ArenaRecord.isBotSide: Boolean get() = selfBot ?: (hasBots && codeHash == null)

/** Every board for one filter. */
data class LeaderboardView(
    val teams: List<DifficultyBoard>,
    val damage: List<PlayerRank>,
    val healing: List<PlayerRank>,
    val arena: List<ArenaRank>,
)

/**
 * Leaderboard rankings over synced records (pure functions; the screens only display the result).
 *
 * - Event filter: null or blank = all time; otherwise a record counts when its event label matches,
 *   ignoring case and surrounding spaces ([matchesEvent]).
 * - Records with bots are never ranked. Records synced twice count once (runs by host + run id; Arena by
 *   match id + hero, whichever phone wrote it).
 * - Names are each hero's latest name over every record passed in ([latestNames]), filter or not.
 * - Teams and names are keyed by hero id alone: hero ids are random UUIDs (`HeroCharacter.id`), unique across
 *   devices, so the device code adds nothing there; the player and Arena boards key by [heroKey] (id + device).
 * - Arena under an event filter: each phone labels its own record. A hero whose own record is filtered out is
 *   still credited from the opponent's record if that one carries the event (one phone in the event is enough).
 * - Bad synced data never throws: teams come from the seats, missing names fall back to the id.
 * - Full ties (same number at the same moment) fall back to ids so the order is stable.
 */
object Leaderboard {
    private val difficultyOrder = listOf("easy", "normal", "hard")

    fun build(runs: List<RunRecord>, arena: List<ArenaRecord>, eventName: String?): LeaderboardView = LeaderboardView(
        teams = topTeams(runs, eventName, arena),
        damage = topDamage(runs, eventName, arena),
        healing = topHealing(runs, eventName, arena),
        arena = arenaWins(arena, eventName, runs),
    )

    fun matchesEvent(recordEvent: String?, filter: String?): Boolean {
        val f = filter?.trim().orEmpty()
        if (f.isEmpty()) return true
        return recordEvent?.trim()?.equals(f, ignoreCase = true) == true
    }

    /** Hero id → the name in its most recent human record (runs by end time, Arena by play time, either side; bot rows skipped). */
    fun latestNames(runs: List<RunRecord>, arena: List<ArenaRecord>): Map<String, String> {
        // (time, own record first at equal times, name)
        val best = HashMap<String, Triple<Long, Int, String>>()
        fun offer(heroId: String, at: Long, priority: Int, name: String) {
            if (heroId.isEmpty()) return
            val cur = best[heroId]
            if (cur == null || at > cur.first || (at == cur.first && priority > cur.second)) best[heroId] = Triple(at, priority, name)
        }
        // Bot rows never name a hero. In an Arena record with bots, the bot's own record has no code (it names
        // nobody); a human's record has a code and its opponent is the bot (it names only its own side).
        runs.forEach { r -> r.players.filter { !it.isBot }.forEach { offer(it.heroId, r.endedAtMs, 1, it.characterName) } }
        arena.filter { !it.isBotSide }.forEach { r ->
            offer(r.me.heroId, r.playedAtMs, 1, r.me.characterName)
            if (!r.hasBots) offer(r.opponent.heroId, r.playedAtMs, 0, r.opponent.characterName)
        }
        return best.mapValues { it.value.third }
    }

    /** Per difficulty (easy, normal, hard, then any other alphabetically; only boards with a team): each team's best won run. */
    fun topTeams(runs: List<RunRecord>, eventName: String?, arena: List<ArenaRecord> = emptyList()): List<DifficultyBoard> {
        val names = latestNames(runs, arena)
        val best = HashMap<Pair<String, List<String>>, RunRecord>()
        ranked(runs, eventName).filter { it.outcome == RunOutcome.WON && it.players.isNotEmpty() }.forEach { r ->
            val key = r.difficulty to teamOf(r)
            val cur = best[key]
            if (cur == null || runOrder.compare(r, cur) < 0) best[key] = r
        }
        return best.values.groupBy { it.difficulty }
            .toList()
            .sortedWith(compareBy({ difficultyOrder.indexOf(it.first).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it.first }))
            .map { (difficulty, list) ->
                DifficultyBoard(difficulty, list.sortedWith(runOrder).mapIndexed { i, r ->
                    TeamRank(
                        rank = i + 1, heroIds = teamOf(r),
                        names = teamOf(r).map { id -> names[id] ?: r.players.firstOrNull { it.heroId == id }?.characterName ?: id },
                        score = r.score, runId = r.runId, playedAtMs = r.endedAtMs, tableLabel = r.tableLabel, hostCode = r.hostCode,
                        difficulty = r.difficulty, eventName = r.eventName,
                    )
                })
            }
    }

    /** Each hero's (hero id + device code) best single run for damage, any outcome. */
    fun topDamage(runs: List<RunRecord>, eventName: String?, arena: List<ArenaRecord> = emptyList()): List<PlayerRank> =
        topPlayers(runs, eventName, arena) { it.damage }

    /** Each hero's best single run for healing; heroes who never healed are left off. */
    fun topHealing(runs: List<RunRecord>, eventName: String?, arena: List<ArenaRecord> = emptyList()): List<PlayerRank> =
        topPlayers(runs, eventName, arena) { it.healing }

    /** Most wins; ties: fewer matches, then earliest to reach that many wins. Heroes with no win are left off. */
    fun arenaWins(arena: List<ArenaRecord>, eventName: String?, runs: List<RunRecord> = emptyList()): List<ArenaRank> {
        val names = latestNames(runs, arena)
        val botted = botMatchIds(arena)

        class Entry(val outcome: ArenaResult, val at: Long, val own: Boolean, val side: ArenaSide)
        // (match id, hero key) → the hero's result in that match; its own record wins over the opponent's view.
        val results = HashMap<Pair<String, String>, Entry>()
        fun offer(matchId: String, e: Entry) {
            if (e.side.heroId.isEmpty()) return
            val key = matchId to heroKey(e.side.heroId, e.side.deviceCode)
            val cur = results[key]
            if (cur == null || (e.own && !cur.own)) results[key] = e
        }
        arena.filter { it.matchId !in botted && matchesEvent(it.eventName, eventName) }.forEach { r ->
            offer(r.matchId, Entry(r.outcome, r.playedAtMs, true, r.me))
            offer(r.matchId, Entry(r.outcome.flipped(), r.playedAtMs, false, r.opponent))
        }

        class Tally(val heroId: String, val deviceCode: String, val entries: List<Entry>) {
            val wins = entries.count { it.outcome == ArenaResult.WIN }
            val reachedAt = entries.filter { it.outcome == ArenaResult.WIN }.maxOfOrNull { it.at } ?: Long.MAX_VALUE
            val latest = entries.maxWith(compareBy<Entry>({ it.at }, { if (it.own) 1 else 0 }))
        }
        val tallies = results.entries.groupBy({ it.key.second }, { it.value }).map { (_, entries) ->
            Tally(entries.first().side.heroId, entries.first().side.deviceCode, entries)
        }.filter { it.wins > 0 }
        return tallies.sortedWith(
            compareByDescending<Tally> { it.wins }.thenBy { it.entries.size }.thenBy { it.reachedAt }.thenBy { it.heroId }.thenBy { it.deviceCode },
        ).mapIndexed { i, t ->
            ArenaRank(
                rank = i + 1, heroId = t.heroId, deviceCode = t.deviceCode, name = names[t.heroId] ?: t.latest.side.characterName,
                classId = t.latest.side.classId, portraitId = t.latest.side.portraitId,
                wins = t.wins, matches = t.entries.size, draws = t.entries.count { it.outcome == ArenaResult.DRAW },
                winPercent = ((t.wins * 200 + t.entries.size) / (2 * t.entries.size)),
                reachedAtMs = t.reachedAt, lastPlayedAtMs = t.entries.maxOf { it.at },
            )
        }
    }

    /** The team its seats make up (never the stored [RunRecord.team], which a bad writer could get wrong). */
    private fun teamOf(r: RunRecord): List<String> = RunRecord.teamKey(r.players.map { it.heroId })

    /** A player's identity on the boards: hero id + device code. */
    fun heroKey(heroId: String, deviceCode: String): String = "$heroId@$deviceCode"

    // ---- Helpers ----

    /** Higher score first, then the earlier run, then the id. */
    private val runOrder = compareByDescending<RunRecord> { it.score }.thenBy { it.endedAtMs }.thenBy { it.hostCode }.thenBy { it.runId }

    /** Runs that may rank under [eventName]: no bots, one copy each. */
    private fun ranked(runs: List<RunRecord>, eventName: String?): List<RunRecord> =
        runs.filter { !it.hasBots && it.players.none { p -> p.isBot } && matchesEvent(it.eventName, eventName) }
            .distinctBy { it.hostCode to it.runId }

    private fun topPlayers(runs: List<RunRecord>, eventName: String?, arena: List<ArenaRecord>, value: (RunPlayerRow) -> Int): List<PlayerRank> {
        val names = latestNames(runs, arena)
        class Best(val run: RunRecord, val row: RunPlayerRow)
        val order = compareByDescending<Best> { value(it.row) }.thenBy { it.run.endedAtMs }.thenBy { it.row.heroId }
            .thenBy { it.row.deviceCode }.thenBy { it.run.runId }
        val best = HashMap<String, Best>()
        ranked(runs, eventName).forEach { r ->
            r.players.filter { value(it) > 0 }.forEach { p ->
                val key = heroKey(p.heroId, p.deviceCode)
                val b = Best(r, p)
                val cur = best[key]
                if (cur == null || order.compare(b, cur) < 0) best[key] = b
            }
        }
        return best.values.sortedWith(order).mapIndexed { i, b ->
            PlayerRank(
                rank = i + 1, heroId = b.row.heroId, deviceCode = b.row.deviceCode, name = names[b.row.heroId] ?: b.row.characterName,
                classId = b.row.classId, portraitId = b.row.portraitId, value = value(b.row), runId = b.run.runId,
                playedAtMs = b.run.endedAtMs, tableLabel = b.run.tableLabel, difficulty = b.run.difficulty,
            )
        }
    }
}
