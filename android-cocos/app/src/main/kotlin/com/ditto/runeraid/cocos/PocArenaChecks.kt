package com.ditto.runeraid.cocos

import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.stats.ArenaRank
import com.ditto.runeraid.stats.ArenaRecord
import com.ditto.runeraid.stats.Leaderboard
import com.ditto.runeraid.stats.RecordDocs
import com.ditto.runeraid.stats.RunRecord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * The record invariants of a Task 3 match, as pure functions so they can be unit tested without a device.
 *
 * Both phones write one `arenaResults` document each. The pair must describe the same match from both
 * sides: one record per hero, complementary outcomes, each record naming the other as its opponent,
 * and no claim code (the POC event is isolated, so nothing it writes is claimable).
 */
object PocArenaChecks {
    /** The outcome the other phone must have recorded for the pair to be consistent. */
    fun complementary(outcome: ArenaResult): ArenaResult = when (outcome) {
        ArenaResult.WIN -> ArenaResult.LOSE
        ArenaResult.LOSE -> ArenaResult.WIN
        ArenaResult.DRAW -> ArenaResult.DRAW
    }

    /**
     * True when the two records are one consistent pair: exactly one per hero, each naming the other
     * hero as its opponent, complementary outcomes, matching bot state, and POC non-claimable codeHash.
     */
    fun isConsistentPair(
        mine: ArenaRecord,
        theirs: ArenaRecord,
        requireBothNonClaimable: Boolean = true,
    ): Boolean {
        if (mine.matchId != theirs.matchId) return false
        if (mine.me.heroId == theirs.me.heroId) return false
        if (mine.opponent.heroId != theirs.me.heroId) return false
        if (theirs.opponent.heroId != mine.me.heroId) return false
        if (mine.outcome != complementary(theirs.outcome)) return false
        if (mine.hasBots != theirs.hasBots) return false
        if (mine.codeHash != null) return false
        return !requireBothNonClaimable || theirs.codeHash == null
    }

    /**
     * True when the records of one match are exactly one per hero: no hero has written twice, and no
     * hero is missing.
     */
    fun exactlyOneRecordPerHero(records: List<ArenaRecord>): Boolean {
        if (records.isEmpty()) return false
        val counts = records.groupingBy { it.me.heroId }.eachCount()
        return counts.values.all { it == 1 }
    }
}

/**
 * Pure wrapper over shared [Leaderboard.arenaWins] so Stage 3 leaderboard computation runs off
 * the session executor from raw DQL JSON results without duplicating ranking rules.
 */
object PocArenaLeaderboard {
    fun rankFromJsonArrays(
        arenaResultsArrayJson: String,
        runsArrayJson: String = "[]",
        eventName: String? = null,
    ): List<ArenaRank> {
        val arenaRecords = parseArray(arenaResultsArrayJson).mapNotNull { RecordDocs.arenaFromJson(it.toString()) }
        val runRecords = parseArray(runsArrayJson).mapNotNull { RecordDocs.runFromJson(it.toString()) }
        return Leaderboard.arenaWins(arenaRecords, eventName, runRecords)
    }

    private fun parseArray(jsonText: String): List<JsonObject> {
        if (jsonText.isBlank()) return emptyList()
        val element = Json.parseToJsonElement(jsonText) as? JsonArray ?: return emptyList()
        return element.mapNotNull { it as? JsonObject }
    }
}

/** Presence peer metadata JSON matching Android/Swift `PlayerMetadata` keys (`name`, `class`, `portrait`, `code`, `at`). */
object PocPeerMetadata {
    const val PLACE_MENU = "menu"
    const val PLACE_ARENA = "arena"

    fun encode(
        name: String,
        classId: String,
        portraitId: Int,
        deviceCode: String,
        at: String = PLACE_ARENA,
    ): String = buildJsonObject {
        put("name", name)
        put("class", classId)
        put("portrait", portraitId)
        put("code", deviceCode)
        put("at", at)
    }.toString()

    fun deviceCodeForPeer(presencePeersJson: String, peerKey: String): String {
        if (presencePeersJson.isBlank() || peerKey.isBlank()) return ""
        val peers = runCatching { Json.parseToJsonElement(presencePeersJson) as? JsonArray }.getOrNull() ?: return ""
        val peer = peers.mapNotNull { it as? JsonObject }.firstOrNull {
            it["peerKey"]?.jsonPrimitive?.contentOrNull == peerKey
        } ?: return ""
        val metadata = peer["metadata"] as? JsonObject ?: return ""
        return metadata["code"]?.jsonPrimitive?.contentOrNull.orEmpty()
    }

    fun peerRouteForPeer(presencePeersJson: String, peerKey: String): Pair<String, List<String>> {
        if (presencePeersJson.isBlank() || peerKey.isBlank()) return peerKey.take(8) to emptyList()
        val peers = runCatching { Json.parseToJsonElement(presencePeersJson) as? JsonArray }.getOrNull()
            ?: return peerKey.take(8) to emptyList()
        val peer = peers.mapNotNull { it as? JsonObject }.firstOrNull {
            it["peerKey"]?.jsonPrimitive?.contentOrNull == peerKey
        } ?: return peerKey.take(8) to emptyList()
        val metadata = peer["metadata"] as? JsonObject
        val name = metadata?.get("name")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: peer["deviceName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: peerKey.take(8)
        val transports = (peer["transports"] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf { t -> t.isNotBlank() } }
            ?.sorted()
            ?: emptyList()
        return name to transports
    }
}

/** Simple p50/p95/p99/max summary for callback-to-render and session latency instrumentation. */
data class PocLatencySummary(
    val count: Int,
    val p50Ms: Double,
    val p95Ms: Double,
    val p99Ms: Double,
    val maxMs: Double,
) {
    companion object {
        fun fromNanos(samplesNs: List<Long>): PocLatencySummary? {
            if (samplesNs.isEmpty()) return null
            val sorted = samplesNs.sorted()
            fun pct(p: Double): Double {
                val idx = ((sorted.size - 1) * p).toInt().coerceIn(0, sorted.lastIndex)
                return sorted[idx] / 1_000_000.0
            }
            return PocLatencySummary(
                count = sorted.size,
                p50Ms = pct(0.50),
                p95Ms = pct(0.95),
                p99Ms = pct(0.99),
                maxMs = sorted.last() / 1_000_000.0,
            )
        }

        fun fromMillis(samplesMs: List<Int>): PocLatencySummary? {
            if (samplesMs.isEmpty()) return null
            val sorted = samplesMs.sorted()
            fun pct(p: Double): Double {
                val idx = ((sorted.size - 1) * p).toInt().coerceIn(0, sorted.lastIndex)
                return sorted[idx].toDouble()
            }
            return PocLatencySummary(
                count = sorted.size,
                p50Ms = pct(0.50),
                p95Ms = pct(0.95),
                p99Ms = pct(0.99),
                maxMs = sorted.last().toDouble(),
            )
        }
    }
}
