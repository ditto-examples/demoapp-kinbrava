package com.ditto.runeraid.stats

import com.ditto.runeraid.rules.RaidRoom

/**
 * One seat as the host knows it when a run ends: the rules' player id (the [RaidRoom] key) plus what the phone sent
 * in Hello and presence. [heroId]: the phone's `HeroCharacter.id` (empty from an older phone: the player id is used);
 * a host bot's is its own stable id. [isBot]: a host bot, or a phone in bot mode. [codeHash]: the phone's claim-code
 * hash for the run (null or empty = none; always dropped for a bot).
 */
data class RunSeat(
    val playerId: String,
    val heroId: String,
    val deviceCode: String,
    val characterName: String,
    val portraitId: Int,
    val isBot: Boolean,
    val codeHash: String?,
)

/** Builds the host's `runs` record from the rules at the end of a run (victory, defeat or End raid). */
object RunRecords {
    /**
     * The record for [room]'s run, or null before it started. Rows follow [seats] (seat order); a seat the room doesn't
     * know is left out. The outcome is the room's (won, lost, else ended), and so are the score, rooms cleared,
     * difficulty, classes and each hero's run totals. Every row gets a unique, non-empty hero id: a missing or repeated
     * one falls back to the player id.
     */
    fun fromRoom(
        room: RaidRoom,
        nowMs: Long,
        runId: String,
        startedAtMs: Long,
        endedAtMs: Long,
        hostCode: String,
        tableLabel: String,
        eventName: String?,
        seats: List<RunSeat>,
    ): RunRecord? {
        if (!room.started) return null
        val view = room.view(nowMs)
        val classes = view.players.associate { it.id to it.classId }
        val totals = room.runStats()
        val used = mutableSetOf<String>()
        val rows = seats.mapNotNull { s ->
            val classId = classes[s.playerId] ?: return@mapNotNull null
            val stats = totals[s.playerId]
            val heroId = s.heroId.takeIf { it.isNotBlank() && it !in used } ?: s.playerId
            used += heroId
            RunPlayerRow(
                heroId = heroId,
                deviceCode = s.deviceCode,
                characterName = s.characterName,
                classId = classId,
                portraitId = s.portraitId,
                isBot = s.isBot,
                damage = stats?.damage ?: 0,
                healing = stats?.healing ?: 0,
                saves = stats?.saves ?: 0,
                codeHash = if (s.isBot) null else s.codeHash?.takeIf { it.isNotBlank() },
            )
        }
        val outcome = when {
            room.won -> RunOutcome.WON
            room.lost -> RunOutcome.LOST
            else -> RunOutcome.ENDED
        }
        return RunRecord.create(
            runId = runId, startedAtMs = startedAtMs, endedAtMs = endedAtMs, hostCode = hostCode, tableLabel = tableLabel,
            eventName = eventName?.takeIf { it.isNotBlank() }, difficulty = room.difficulty.name.lowercase(), outcome = outcome,
            score = room.score, roomsCleared = room.roomsCleared, players = rows,
        )
    }
}
