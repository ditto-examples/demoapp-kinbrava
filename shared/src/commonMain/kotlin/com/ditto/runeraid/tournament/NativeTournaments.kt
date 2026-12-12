package com.ditto.runeraid.tournament

import com.ditto.runeraid.rules.Balance
import kotlinx.serialization.json.*

internal expect object NativeTournaments {
    fun query(request: ByteArray): ByteArray
}

private val tournamentJson = Json { encodeDefaults = true }

internal inline infix fun <reified T> String.field(value: T): Pair<String, JsonElement> =
    this to tournamentJson.encodeToJsonElement(value)

internal inline fun <reified T> tournamentRule(op: String, vararg args: Pair<String, JsonElement>): T {
    val request = buildJsonObject {
        put("op", op)
        args.forEach { (key, value) -> put(key, value) }
    }
    val result = tournamentJson.parseToJsonElement(
        NativeTournaments.query(request.toString().encodeToByteArray()).decodeToString()
    ).jsonObject
    val value = result["value"] ?: throw IllegalArgumentException(result.getValue("error").jsonPrimitive.content)
    return tournamentJson.decodeFromJsonElement(value)
}

internal fun tournamentBalance(balance: Balance): JsonObject = buildJsonObject {
    putJsonArray("classes") {
        balance.classes.forEach { c -> addJsonObject { put("id", c.id); put("name", c.name) } }
    }
    putJsonObject("arena") {
        put("matchMs", balance.arena.matchMs)
        put("countdownMs", balance.arena.countdownMs)
    }
}
