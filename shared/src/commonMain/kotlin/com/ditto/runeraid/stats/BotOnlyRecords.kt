package com.ditto.runeraid.stats

/** The `_id` of a `runs` document. */
data class RunId(val hostCode: String, val runId: String)

/** The `_id` of an `arenaResults` document: one phone's record of a match. */
data class ArenaResultId(val matchId: String, val heroId: String)

/**
 * The records played only by bots, safe to remove from the mesh. Ids come in a fixed sorted order. [arenaIds] holds
 * both records of every bot-only match.
 */
data class BotOnlyRecords(val runIds: List<RunId>, val arenaIds: List<ArenaResultId>) {
    val raidCount: Int get() = runIds.size

    /** Matches, not records: each bot-only match has two ids in [arenaIds]. */
    val arenaMatchCount: Int get() = arenaIds.map { it.matchId }.distinct().size
}

/** Swift entry point: `BotOnlyRules.shared.find(runs:arena:)`. */
object BotOnlyRules {
    fun find(runs: List<RunRecord>, arena: List<ArenaRecord>): BotOnlyRecords = botOnlyRecords(runs, arena)
}

/**
 * Finds the records played only by bots. A wrong answer deletes a person's record, so every doubt keeps the record:
 * - A raid is bot-only when it has at least one player row and every row has `isBot` and no code. Records sharing
 *   an id are removed only when every one of them is bot-only. Empty ids are kept.
 * - A prize code (`codeHash`) always means a person: such a raid or match is kept whatever the bot flags say.
 * - An Arena match is bot-only only when it has exactly two records, from the two different heroes of the match
 *   (each one's opponent is the other), and EVERY record has `selfBot == true`. A record without `selfBot` (an older
 *   build), a match with one record synced, or a human on either side keeps the match. The `hasBots` / `codeHash`
 *   fallback of [isBotSide] is deliberately not used here.
 */
fun botOnlyRecords(runs: List<RunRecord>, arena: List<ArenaRecord>): BotOnlyRecords {
    val runIds = runs
        .groupBy { RunId(it.hostCode, it.runId) }
        .filter { (id, same) -> id.hostCode.isNotEmpty() && id.runId.isNotEmpty() && same.all { isBotOnlyRun(it) } }
        .keys
        .sortedWith(compareBy({ it.hostCode }, { it.runId }))
    val arenaIds = arena.groupBy { it.matchId }.values
        .filter { isBotOnlyMatch(it) }
        .flatMap { rs -> rs.map { ArenaResultId(it.matchId, it.me.heroId) } }
        .sortedWith(compareBy({ it.matchId }, { it.heroId }))
    return BotOnlyRecords(runIds, arenaIds)
}

/** At least one row, every row a bot, and no row with a prize code (a code means a person). */
private fun isBotOnlyRun(r: RunRecord): Boolean =
    r.players.isNotEmpty() && r.players.all { it.isBot && it.codeHash == null }

private fun isBotOnlyMatch(records: List<ArenaRecord>): Boolean {
    if (records.size != 2) return false
    if (records.any { it.matchId.isEmpty() || it.me.heroId.isEmpty() || it.codeHash != null }) return false
    val (p, q) = records
    if (p.me.heroId == q.me.heroId) return false
    if (p.opponent.heroId != q.me.heroId || q.opponent.heroId != p.me.heroId) return false
    return records.all { it.selfBot == true }
}
