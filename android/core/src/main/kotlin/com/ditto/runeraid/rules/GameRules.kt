package com.ditto.runeraid.rules

import kotlinx.serialization.json.*

internal object GameRules {
    init { System.loadLibrary("rrrules") }
    val codec = Json {
        encodeDefaults = true
        explicitNulls = false
        ignoreUnknownKeys = true
    }
    private external fun query(request: ByteArray): ByteArray
    fun call(op: String, fields: Array<out Pair<String, JsonElement>>): JsonElement {
        val request = buildJsonObject {
            put("op", op)
            for ((key, value) in fields) put(key, value)
        }
        val result = codec.parseToJsonElement(query(request.toString().encodeToByteArray()).decodeToString()).jsonObject
        result["error"]?.let { throw IllegalArgumentException(it.jsonPrimitive.content) }
        return result.getValue("value")
    }
}
internal inline infix fun <reified T> String.arg(v: T) = this to GameRules.codec.encodeToJsonElement(v)
internal inline fun <reified T> rule(op: String, vararg fields: Pair<String, JsonElement>): T =
    GameRules.codec.decodeFromJsonElement(GameRules.call(op, fields))

/** A local page transition, shared with the Apple and desktop menus. */
fun Balance.tutorialPage(route: String): String =
    GameRules.call("tutorial", arrayOf("balance" to nativeValue, "route" arg route)).toString()
