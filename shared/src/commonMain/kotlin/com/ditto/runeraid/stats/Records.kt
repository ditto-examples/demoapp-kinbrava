package com.ditto.runeraid.stats

import com.ditto.runeraid.rules.ArenaResult

/*
 * Event stats records: one Ditto document per run (`runs`, written by the host), per phone per Arena match
 * (`arenaResults`, written by each phone) and per host per claim (`claims`). Each is written once by one
 * device, so plain fields are safe; nothing is a shared counter. Shapes and ids: [RecordDocs].
 *
 * A player is a hero: its local id (`HeroCharacter.id`) plus the device code. A team is the set of hero ids
 * in a run. No personal data: character names are game names, device codes are the per-install codes.
 * Times are epoch milliseconds (wall clock of the writing device).
 */

/** How a run ended. [ENDED]: the host pressed End raid (or the table broke up) before a win or a loss. */
@kotlinx.serialization.Serializable
enum class RunOutcome(val wire: String) {
    WON("won"), LOST("lost"), ENDED("ended");

    companion object {
        fun fromWire(s: String): RunOutcome? = entries.firstOrNull { it.wire == s }
    }
}

/** Which kind of record a claim code belongs to. */
@kotlinx.serialization.Serializable
enum class RecordKind(val wire: String) {
    RUN("run"), ARENA("arena");

    companion object {
        fun fromWire(s: String): RecordKind? = entries.firstOrNull { it.wire == s }
    }
}

/** The Arena outcome as stored ("win" / "lose" / "draw"), from the writing phone's side. */
internal val ArenaResult.wire: String get() = name.lowercase()

internal fun arenaResultFromWire(s: String): ArenaResult? = ArenaResult.entries.firstOrNull { it.wire == s }

internal fun ArenaResult.flipped(): ArenaResult = when (this) {
    ArenaResult.WIN -> ArenaResult.LOSE
    ArenaResult.LOSE -> ArenaResult.WIN
    ArenaResult.DRAW -> ArenaResult.DRAW
}

/**
 * One seat in a run: the hero, the run totals from the results counting (`RaidStats.run`), and the player's
 * claim-code hash ([ClaimCode.digestOf]; null for bots, which get no code, or a phone that never sent one).
 */
@kotlinx.serialization.Serializable
data class RunPlayerRow(
    val heroId: String,
    val deviceCode: String,
    val characterName: String,
    val classId: String,
    val portraitId: Int,
    val isBot: Boolean,
    val damage: Int,
    val healing: Int,
    val saves: Int,
    val codeHash: String?,
)

/** One run at one table, written by the host when the run ends. [players] keep seat order. */
@kotlinx.serialization.Serializable
data class RunRecord(
    val runId: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val hostCode: String,
    val tableLabel: String,
    /** The host's event label, or null for no event. A label only: discovery isn't split by it. */
    val eventName: String?,
    /** Difficulty id: "easy", "normal" or "hard" (`Difficulty` serial names), or a hidden run's id ("ditto_office", `RaidRoom.runLabel`). */
    val difficulty: String,
    val outcome: RunOutcome,
    val score: Int,
    val roomsCleared: Int,
    /** Any bot seat: saved, never ranked. */
    val hasBots: Boolean,
    /** Sorted hero ids of every seat: the team's identity. */
    val team: List<String>,
    val players: List<RunPlayerRow>,
) {
    companion object {
        /** A record with [team] and [hasBots] worked out from [players]. */
        fun create(
            runId: String,
            startedAtMs: Long,
            endedAtMs: Long,
            hostCode: String,
            tableLabel: String,
            eventName: String?,
            difficulty: String,
            outcome: RunOutcome,
            score: Int,
            roomsCleared: Int,
            players: List<RunPlayerRow>,
        ) = RunRecord(
            runId, startedAtMs, endedAtMs, hostCode, tableLabel, eventName, difficulty, outcome, score, roomsCleared,
            hasBots = players.any { it.isBot }, team = teamKey(players.map { it.heroId }), players = players,
        )

        /** A team's identity: its hero ids, sorted (seat order and repeats don't matter). */
        fun teamKey(heroIds: List<String>): List<String> = heroIds.distinct().sorted()
    }
}

/** One side of an Arena match. */
@kotlinx.serialization.Serializable
data class ArenaSide(
    val heroId: String,
    val deviceCode: String,
    val characterName: String,
    val classId: String,
    val portraitId: Int,
)

/**
 * One phone's record of an Arena match ([me] is the writer). Both phones write one; the pair shares
 * [matchId], and the leaderboard counts the match once.
 */
@kotlinx.serialization.Serializable
data class ArenaRecord(
    val matchId: String,
    val playedAtMs: Long,
    val eventName: String?,
    val me: ArenaSide,
    val opponent: ArenaSide,
    /** From [me]'s side. */
    val outcome: ArenaResult,
    val hpLeft: Int,
    val damageDealt: Int,
    /** Either side was a bot: saved, never ranked. */
    val hasBots: Boolean,
    /** [me]'s claim-code hash (null for a bot). */
    val codeHash: String?,
    /**
     * This record's own player ([me]) played by itself (autoplay): true for a bot's record, false for a human's, null when
     * the writing build did not know the field (older builds). Readers use [isBotSide].
     */
    val selfBot: Boolean? = null,
)

/**
 * A host marked a code claimed. One document per (code hash, host): two hosts claiming the same code
 * offline make two documents, and both see "claimed twice" once they sync.
 */
@kotlinx.serialization.Serializable
data class ClaimRecord(
    val codeHash: String,
    val kind: RecordKind,
    /** The run's [RunRecord.runId] or the match's [ArenaRecord.matchId]. */
    val recordId: String,
    /** The claiming host's device code. */
    val hostCode: String,
    val claimedAtMs: Long,
)

/**
 * How a run record's difficulty ([RunRecord.difficulty]) reads on the boards and in lookups: "HARD" or
 * "DITTO OFFICE" ([title]), "Hard" or "Ditto Office" ([word]). A hidden run's id ("ditto_office") reads as words.
 * Swift twin: `Stats.RunLabel` in RRFormat (same vectors).
 */
object RunLabel {
    fun title(difficulty: String): String = difficulty.replace('_', ' ').uppercase()

    fun word(difficulty: String): String =
        difficulty.split('_').filter { it.isNotEmpty() }.joinToString(" ") { w -> w.lowercase().replaceFirstChar { it.uppercase() } }

    /**
     * The last word of a phone's room header ("BOSS · ROOM 1/1 · DITTO OFFICE"): a hidden run ([specialRun], e.g.
     * "ditto_office") has its own numbers, so it names the run in place of the table's difficulty title.
     */
    fun header(specialRun: String, difficultyTitle: String?): String? =
        if (specialRun.isNotEmpty()) title(specialRun) else difficultyTitle
}
