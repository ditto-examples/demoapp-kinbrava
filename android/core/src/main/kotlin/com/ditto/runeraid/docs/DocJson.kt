package com.ditto.runeraid.docs

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * The tolerant JSON helpers every synced-document reader uses (`stats/RecordDocs`, `tournament/TourneyDocs`): a number
 * reads as a long or a whole double (Ditto and JSON tools may hand back `3.0`), a Bool is never a 0/1 number and a
 * number never a Bool (the Swift twins' `Doc` helpers match), JSON null reads as missing, and unknown keys are ignored.
 * [toJson] writes a document map as JSON with keys sorted at every level (the test vectors' form). Common Kotlin only.
 */
internal object DocJson {
    fun parse(json: String): JsonObject? = try {
        Json.parseToJsonElement(json) as? JsonObject
    } catch (_: Exception) {
        null
    }

    fun JsonObject.prim(key: String): JsonPrimitive? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }
    fun JsonObject.str(key: String): String? = prim(key)?.takeIf { it.isString }?.content
    fun JsonObject.bool(key: String): Boolean? = prim(key)?.takeIf { !it.isString }?.booleanOrNull
    fun JsonObject.long(key: String): Long? = prim(key)?.let(::longOf)
    fun JsonObject.int(key: String): Int? = long(key)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

    /** A whole number, from a long or a finite whole double; null for a string, a Bool or a fraction. */
    fun longOf(p: JsonPrimitive): Long? = p.takeIf { !it.isString && it !is JsonNull }?.let {
        it.longOrNull ?: it.doubleOrNull?.takeIf { d -> d.isFinite() && d == kotlin.math.floor(d) }?.toLong()
    }

    // Convert a native document to the JVM scalar types accepted by Ditto.
    fun document(o: JsonObject): Map<String, Any?> = o.mapValues { (key, value) -> documentValue(value, key) }
    private fun documentValue(element: JsonElement, key: String): Any? = when (element) {
        JsonNull -> null
        is JsonObject -> document(element)
        is JsonArray -> element.map { documentValue(it, key) }
        is JsonPrimitive -> when {
            element.isString -> element.content
            element.booleanOrNull != null -> element.booleanOrNull
            key.endsWith("AtMs") || key == "registeredAt" || key == "teamAt" -> element.longOrNull
            else -> element.longOrNull?.let { if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else it }
        }
    }

    fun toJson(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is String -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Map<*, *> -> JsonObject(v.entries.sortedBy { it.key as String }.associate { (k, x) -> k as String to toJson(x) })
        is List<*> -> JsonArray(v.map(::toJson))
        else -> error("Not a document value: $v")
    }
}
