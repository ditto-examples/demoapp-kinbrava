package com.ditto.runeraid.stats

/** The `_id` of a `runs` document. */
@kotlinx.serialization.Serializable
data class RunId(val hostCode: String, val runId: String)

/** The `_id` of an `arenaResults` document: one phone's record of a match. */
@kotlinx.serialization.Serializable
data class ArenaResultId(val matchId: String, val heroId: String)

/**
 * The records played only by bots, safe to remove from the mesh. Ids come in a fixed sorted order. [arenaIds] holds
 * both records of every bot-only match.
 */
@kotlinx.serialization.Serializable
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
 *   fallback of the native Arena bot-side rule is deliberately not used here.
 */
fun botOnlyRecords(runs: List<RunRecord>, arena: List<ArenaRecord>): BotOnlyRecords =
    RecordRules.botOnly(runs, arena)
