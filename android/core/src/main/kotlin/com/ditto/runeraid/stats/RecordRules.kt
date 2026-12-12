package com.ditto.runeraid.stats

import kotlinx.serialization.json.*

internal object RecordRules {
    internal fun request(action: String, runs: List<RunRecord> = emptyList(), arena: List<ArenaRecord> = emptyList(),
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
    fun matchesEvent(value: String?, filter: String?): Boolean =
        request("matchesEvent", query = value.orEmpty(), event = filter.orEmpty()) { put("value", value) }.jsonPrimitive.boolean
    fun names(runs: List<RunRecord>, arena: List<ArenaRecord>): Map<String, String> =
        Json.decodeFromJsonElement(request("names", runs, arena))
    fun status(hash: String, claims: List<ClaimRecord>): ClaimStatus {
        val reply = request("status", claims = claims) { put("hash", hash) }.jsonObject
        return claimStatus(reply, claims)
    }
    private fun claimStatus(reply: JsonObject, claims: List<ClaimRecord>) =
        ClaimStatus(ClaimState.valueOf(reply.getValue("state").jsonPrimitive.content),
            reply.getValue("indices").jsonArray.map { claims[it.jsonPrimitive.int] })
    fun lookup(runs: List<RunRecord>, arena: List<ArenaRecord>, method: String, text: String,
               from: Long, to: Long): List<LookupHit> =
        request("lookup", runs, arena, query = text) {
            put("method", method); put("from", from); put("now", to)
            if (method == "code") put("lookupHash", text)
        }.jsonArray.map { hit(it.jsonObject, runs, arena) }
    private fun hit(hit: JsonObject, runs: List<RunRecord>, arena: List<ArenaRecord>): LookupHit {
        val index = hit.getValue("index").jsonPrimitive.int
        val row = hit.getValue("row").jsonPrimitive.int
        return if (row >= 0) {
            val run = runs[index]
            val player = run.players[row]
            LookupHit(RecordKind.RUN, run.runId, run.endedAtMs, player.codeHash, run, player, null)
        } else {
            val match = arena[index]
            LookupHit(RecordKind.ARENA, match.matchId, match.playedAtMs, match.codeHash, null, null, match)
        }
    }
    fun codeStatus(record: String, hash: String?, runs: List<RunRecord>, arena: List<ArenaRecord>, claims: List<ClaimRecord>): CodeStatus {
        val reply = request("codeStatus", runs, arena, claims) {
            put("method", "code"); put("lookupHash", hash.orEmpty()); put("record", record)
        }.jsonObject
        return CodeStatus(reply.getValue("registered").jsonPrimitive.boolean,
            (reply["hit"] as? JsonObject)?.let { hit(it, runs, arena) },
            claimStatus(reply.getValue("claim").jsonObject, claims), reply.getValue("ranked").jsonPrimitive.boolean)
    }
    fun botOnly(runs: List<RunRecord>, arena: List<ArenaRecord>): BotOnlyRecords =
        Json.decodeFromJsonElement(request("botOnly", runs, arena))
    fun botMatchIds(arena: List<ArenaRecord>): Set<String> =
        Json.decodeFromJsonElement(request("botMatchIds", arena = arena))
    fun teamKey(ids: List<String>): List<String> = Json.decodeFromJsonElement(request("teamKey") {
        put("ids", Json.encodeToJsonElement(ids))
    })
    fun rowsHaveBots(rows: List<RunPlayerRow>): Boolean = request("rowsHaveBots") {
        put("players", Json.encodeToJsonElement(rows))
    }.jsonPrimitive.boolean
    fun label(style: String, id: String, fallback: String? = null): String? = request("runLabel") {
        put("style", style); put("id", id); put("fallback", fallback)
    }.jsonPrimitive.contentOrNull
    fun typing(upper: String): ClaimCode.Typing = Json.decodeFromJsonElement(request("claimTyping") { put("text", upper) })
    fun local(action: String, list: List<LocalClaim>, heroId: String? = null, entry: LocalClaim? = null): List<LocalClaim> =
        Json.decodeFromJsonElement(request(action) {
            put("list", Json.encodeToJsonElement(list))
            put("heroId", heroId)
            entry?.let { put("entry", Json.encodeToJsonElement(it)) }
        })
}
