package com.ditto.runeraid.stats

import com.ditto.runeraid.rules.RaidRoom
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/**
 * One seat as the host knows it when a run ends: the rules' player id (the [RaidRoom] key) plus what the phone sent
 * in Hello and presence. [heroId]: the phone's `HeroCharacter.id` (empty from an older phone: the player id is used);
 * a host bot's is its own stable id. [isBot]: a host bot, or a phone in bot mode. [codeHash]: the phone's claim-code
 * hash for the run (null or empty = none; always dropped for a bot).
 */
@Serializable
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
        val value = room.record("runId" to runId, "hostCode" to hostCode, "tableLabel" to tableLabel,
            "startedAtMs" to startedAtMs, "endedAtMs" to endedAtMs, "eventName" to eventName,
            "nowMs" to nowMs, "seats" to Json.encodeToJsonElement(seats))
        return Json.decodeFromJsonElement(value)
    }
}
