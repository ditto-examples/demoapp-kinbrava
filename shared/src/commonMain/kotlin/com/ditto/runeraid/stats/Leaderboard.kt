package com.ditto.runeraid.stats

import com.ditto.runeraid.rules.ArenaResult

/** One team's best won run on one difficulty board. [names] are the heroes' latest names, in [heroIds] order. */
@kotlinx.serialization.Serializable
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
@kotlinx.serialization.Serializable
data class DifficultyBoard(val difficulty: String, val teams: List<TeamRank>)

/** One hero's best single run for a number (damage or healing). */
@kotlinx.serialization.Serializable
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
@kotlinx.serialization.Serializable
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
@kotlinx.serialization.Serializable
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
    fun build(runs: List<RunRecord>, arena: List<ArenaRecord>, eventName: String?): LeaderboardView =
        RecordRules.rank(runs, arena, eventName)

    fun matchesEvent(recordEvent: String?, filter: String?): Boolean =
        filter.isNullOrBlank() || recordEvent?.trim()?.equals(filter.trim(), ignoreCase = true) == true

    fun latestNames(runs: List<RunRecord>, arena: List<ArenaRecord>): Map<String, String> = RecordRules.names(runs, arena)

    fun topTeams(runs: List<RunRecord>, eventName: String?, arena: List<ArenaRecord> = emptyList()): List<DifficultyBoard> =
        build(runs, arena, eventName).teams

    fun topDamage(runs: List<RunRecord>, eventName: String?, arena: List<ArenaRecord> = emptyList()): List<PlayerRank> =
        build(runs, arena, eventName).damage

    fun topHealing(runs: List<RunRecord>, eventName: String?, arena: List<ArenaRecord> = emptyList()): List<PlayerRank> =
        build(runs, arena, eventName).healing

    fun arenaWins(arena: List<ArenaRecord>, eventName: String?, runs: List<RunRecord> = emptyList()): List<ArenaRank> =
        build(runs, arena, eventName).arena

    fun heroKey(heroId: String, deviceCode: String): String = "$heroId@$deviceCode"
}
