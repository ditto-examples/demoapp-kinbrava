package com.ditto.runeraid.cocos

import com.ditto.runeraid.rules.ArenaRules
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

data class PocLobbyMatch(
    val matchId: String,
    val creatorName: String,
    val creatorClass: String,
    val creatorPortrait: Int,
    val seed: Int,
    val rules: Int?,
    val joinable: Boolean,
)

/**
 * Pure lobby matching and filtering rules for the C++ Ditto Arena coordinator, mirroring
 * [com.ditto.runeraid.net.ArenaClient]'s `arenaMatches` lobby observer.
 */
object PocArenaLobbyRules {
    const val LOBBY_TTL_MS = 10L * 60L * 1000L

    fun findOpenMatches(
        docs: List<JsonObject>,
        localPlayerId: String,
        localBalanceVersion: Int,
        nowMs: Long,
    ): List<PocLobbyMatch> {
        val cutoff = nowMs - LOBBY_TTL_MS
        return docs.mapNotNull { doc ->
            val status = doc["status"]?.jsonPrimitive?.contentOrNull
            if (status != "lobby") return@mapNotNull null
            val createdAt = doc["createdAt"]?.jsonPrimitive?.longOrNull ?: 0L
            if (createdAt < cutoff) return@mapNotNull null
            val players = doc["players"] as? JsonObject ?: return@mapNotNull null
            if (players.size != 1 || players.containsKey(localPlayerId)) return@mapNotNull null
            val creatorKey = players.keys.firstOrNull() ?: return@mapNotNull null
            val creator = players[creatorKey] as? JsonObject ?: return@mapNotNull null
            val matchId = (doc["_id"] as? JsonObject)?.get("matchId")?.jsonPrimitive?.contentOrNull
                ?: return@mapNotNull null
            val rules = doc["rules"]?.jsonPrimitive?.intOrNull
            val seed = doc["seed"]?.jsonPrimitive?.intOrNull ?: 0
            PocLobbyMatch(
                matchId = matchId,
                creatorName = creator["name"]?.jsonPrimitive?.contentOrNull ?: "?",
                creatorClass = creator["heroClass"]?.jsonPrimitive?.contentOrNull ?: "?",
                creatorPortrait = creator["portraitId"]?.jsonPrimitive?.intOrNull ?: 1,
                seed = seed,
                rules = rules,
                joinable = ArenaRules.joinable(rules, localBalanceVersion),
            )
        }.sortedBy { it.matchId }
    }

    fun pickFirstJoinable(
        docs: List<JsonObject>,
        localPlayerId: String,
        localBalanceVersion: Int,
        nowMs: Long,
    ): PocLobbyMatch? = findOpenMatches(docs, localPlayerId, localBalanceVersion, nowMs)
        .firstOrNull { it.joinable }
}

data class PocTransportSelection(
    val label: String,
    val lan: Boolean,
    val bluetoothLe: Boolean,
    val wifiAware: Boolean,
) {
    companion object {
        val ALL = PocTransportSelection("all", lan = true, bluetoothLe = true, wifiAware = true)

        fun fromArg(arg: String?): PocTransportSelection = when (arg?.trim()?.lowercase()) {
            null, "", "all" -> ALL
            "lan", "wifi" -> PocTransportSelection("lan", lan = true, bluetoothLe = false, wifiAware = false)
            "ble", "bluetooth" -> PocTransportSelection("ble", lan = false, bluetoothLe = true, wifiAware = false)
            "p2p", "p2p_wifi", "wifi_aware", "aware" ->
                PocTransportSelection("p2p", lan = false, bluetoothLe = false, wifiAware = true)
            "none", "tcp" -> PocTransportSelection("tcp", lan = false, bluetoothLe = false, wifiAware = false)
            else -> ALL
        }
    }
}
