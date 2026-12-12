package com.ditto.runeraid.stats

import kotlinx.serialization.json.*

internal expect object NativeRecords {
    fun query(request: ByteArray): ByteArray
}

internal object RecordRules {
    private fun request(action: String, runs: List<RunRecord> = emptyList(), arena: List<ArenaRecord> = emptyList(),
                        claims: List<ClaimRecord> = emptyList(), query: String = "", event: String = "",
                        extra: JsonObjectBuilder.() -> Unit = {}): JsonElement {
        val input = buildJsonObject {
            put("action", action)
            put("typed", true)
            put("runs", Json.encodeToJsonElement(runs))
            put("arena", Json.encodeToJsonElement(arena))
            put("claims", Json.encodeToJsonElement(claims))
            put("event", event.trim())
            put("query", query)
            putJsonObject("fold") {
                fun add(value: String?) {
                    if (value != null && value.any { it.code > 127 }) {
                        put(value, value.map { it.uppercaseChar().lowercaseChar() }.joinToString(""))
                    }
                }
                add(query)
                add(event.trim())
                for (r in runs) { add(r.eventName); r.players.forEach { add(it.characterName) } }
                for (r in arena) { add(r.eventName); add(r.me.characterName); add(r.opponent.characterName) }
            }
            extra()
        }
        val reply = Json.parseToJsonElement(NativeRecords.query(input.toString().encodeToByteArray()).decodeToString()).jsonObject
        return reply["value"] ?: error(reply.getValue("error").jsonPrimitive.content)
    }
    fun rank(runs: List<RunRecord>, arena: List<ArenaRecord>, event: String?): LeaderboardView =
        Json.decodeFromJsonElement(request("rank", runs, arena, event = event.orEmpty()))
    fun names(runs: List<RunRecord>, arena: List<ArenaRecord>): Map<String, String> =
        Json.decodeFromJsonElement(request("names", runs, arena))
    fun status(hash: String, claims: List<ClaimRecord>): ClaimStatus {
        val reply = request("status", claims = claims) { put("hash", hash) }.jsonObject
        return ClaimStatus(ClaimState.valueOf(reply.getValue("state").jsonPrimitive.content),
            reply.getValue("indices").jsonArray.map { claims[it.jsonPrimitive.int] })
    }
    fun lookup(runs: List<RunRecord>, arena: List<ArenaRecord>, method: String, text: String,
               from: Long, to: Long): List<LookupHit> =
        request("lookup", runs, arena, query = text) {
            put("method", method); put("from", from); put("now", to)
            if (method == "code") put("lookupHash", text)
        }.jsonArray.map {
            val hit = it.jsonObject
            val index = hit.getValue("index").jsonPrimitive.int
            val row = hit.getValue("row").jsonPrimitive.int
            if (row >= 0) {
                val run = runs[index]
                val player = run.players[row]
                LookupHit(RecordKind.RUN, run.runId, run.endedAtMs, player.codeHash, run, player, null)
            } else {
                val match = arena[index]
                LookupHit(RecordKind.ARENA, match.matchId, match.playedAtMs, match.codeHash, null, null, match)
            }
        }
}
