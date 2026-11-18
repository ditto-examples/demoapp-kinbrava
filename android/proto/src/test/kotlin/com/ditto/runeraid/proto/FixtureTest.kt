package com.ditto.runeraid.proto

import com.google.gson.GsonBuilder
import com.squareup.wire.WireField
import com.squareup.wire.WireTypeAdapterFactory
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Checks the Wire-generated Kotlin code against proto/fixtures, which tools/fixturegen
 * writes with the Swift code. Passing means both platforms agree on the bytes:
 * Kotlin decodes what Swift wrote (decode test) and writes exactly what Swift wrote
 * (re-encode test), so Swift can read Kotlin's output too.
 */
class FixtureTest {
    private val dir = File(
        System.getProperty("runeraid.fixtures") ?: error("runeraid.fixtures not set (run through Gradle)"),
    )
    private val names: List<String> =
        dir.listFiles { f -> f.name.endsWith(".bin") }.orEmpty().map { it.name.removeSuffix(".bin") }.sorted()
    private val gson = GsonBuilder().registerTypeAdapterFactory(WireTypeAdapterFactory()).create()

    private fun bytes(name: String) = File(dir, "$name.bin").readBytes()
    private fun decode(name: String) = Envelope.ADAPTER.decode(bytes(name))

    /** Runs [check] for every fixture and reports all failures at once, not just the first. */
    private fun forEachFixture(check: (String) -> Unit) {
        assertTrue(names.isNotEmpty(), "no fixtures in $dir")
        val failures = names.mapNotNull { name ->
            runCatching { check(name) }.exceptionOrNull()?.let { "$name: ${it.message}" }
        }
        if (failures.isNotEmpty()) fail("${failures.size} of ${names.size} fixtures failed:\n" + failures.joinToString("\n"))
    }

    @Test
    fun decodesToExpectedValues() = forEachFixture { name ->
        val fromBinary = decode(name)
        val fromJson = gson.fromJson(File(dir, "$name.expected.json").readText(), Envelope::class.java)
        assertEquals(fromJson, fromBinary, "binary and expected JSON disagree")
        assertEquals(0, fromBinary.unknownFields.size, "unknown fields: schema out of date?")
    }

    @Test
    fun reencodesToSameBytes() = forEachFixture { name ->
        val original = bytes(name)
        val reencoded = decode(name).encode()
        assertTrue(original.contentEquals(reencoded), "Kotlin re-encoding differs from Swift's bytes")
    }

    /** Every Envelope body (oneof "body") needs at least one fixture. Catches new messages without one. */
    @Test
    fun everyBodyHasAFixture() {
        val bodyFields = Envelope::class.java.declaredFields.filter {
            it.getAnnotation(WireField::class.java)?.oneofName == "body"
        }.onEach { it.isAccessible = true }
        assertTrue(bodyFields.isNotEmpty(), "no oneof \"body\" fields found on Envelope")
        val envelopes = names.map(::decode)
        val missing = bodyFields.filter { field -> envelopes.none { field.get(it) != null } }.map { it.name }
        assertTrue(missing.isEmpty(), "no fixture for Envelope body: $missing (add one in tools/fixturegen)")
        envelopes.zip(names).forEach { (e, name) ->
            assertEquals(1, bodyFields.count { it.get(e) != null }, "$name: expected exactly one body")
        }
    }

    /** uint32 is a signed Int in Kotlin: 4294967295 must arrive as -1 and encode back unchanged. */
    @Test
    fun unsignedMaxSurvives() {
        val ping = decode("Ping")
        assertEquals(UInt.MAX_VALUE, ping.seq.toUInt())
    }

    /** proto3 optional: "hovering door 0" and "not hovering" must stay different. */
    @Test
    fun optionalPresenceSurvives() {
        assertEquals(0, assertNotNull(decode("DoorHover_Zero").door_hover).door_index)
        assertNull(assertNotNull(decode("DoorHover_Unset").door_hover).door_index)
    }
}
