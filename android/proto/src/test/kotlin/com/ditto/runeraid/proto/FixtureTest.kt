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

    /** Protocol 12 (PvP Tournament 2v2): the new fields survive, and the 1v1 fixtures keep them at their defaults. */
    @Test
    fun twoVTwoFieldsSurvive() {
        val seats = assertNotNull(decode("TourneySeat_Team").tourney_match).seats
        assertEquals(listOf(0, 1, 2, 3), seats.map { it.slot })
        assertEquals(listOf(0, 0, 1, 1), seats.map { it.team })
        assertEquals(1, assertNotNull(decode("TourneyWelcome_Team").tourney_welcome).team)
        val outcome = assertNotNull(assertNotNull(decode("TourneyOutcome_WinnerTeam").tourney_match).outcome)
        assertEquals(1, outcome.winner_team)
        assertEquals(4, outcome.hp_per_mille.size)
        val heroes = assertNotNull(decode("TourneyHeroState_Guarded").tourney_state).heroes
        assertEquals(listOf(false, true, false, false), heroes.map { it.guarded })
        val a = assertNotNull(decode("TourneyAssist").tourney_assist)
        assertEquals(listOf(2, 3, 316, 14, 3), listOf(a.caster_slot, a.target_slot, a.card_id, a.healed, a.power))
        assertEquals(listOf(true, true, true), listOf(a.revived, a.shielded, a.guarded))
        val guarded = assertNotNull(decode("TourneyHit_Guarded").tourney_hit)
        assertEquals(2, guarded.target_slot); assertEquals(3, guarded.aimed_slot)
        // 1v1 is unchanged: the new fields stay at their defaults (aimed_slot unset)
        assertEquals(listOf(0, 0), assertNotNull(decode("TourneyMatch_Finished").tourney_match).seats.map { it.team })
        assertEquals(0, assertNotNull(decode("TourneyMatch_Finished").tourney_match).outcome!!.winner_team)
        assertEquals(0, assertNotNull(decode("TourneyWelcome_Fighter").tourney_welcome).team)
        assertNull(assertNotNull(decode("TourneyHit").tourney_hit).aimed_slot)
        assertEquals(listOf(1012), assertNotNull(decode("TourneyState_Fighter").tourney_state).blocked_cards)
        assertTrue(assertNotNull(decode("TourneyState_Spectator").tourney_state).blocked_cards.isEmpty())
        assertTrue(assertNotNull(decode("TourneyState_Fighter").tourney_state).heroes.none { it.guarded })
    }

    /** Protocol 13 (booth ping): a phone that only keeps a link open to the iPad gets role LINKED and no match. */
    @Test
    fun linkedWelcomeSurvives() {
        val w = assertNotNull(decode("TourneyWelcome_Linked").tourney_welcome)
        assertEquals(TourneyRole.TOURNEY_ROLE_LINKED, w.role)
        assertEquals("", w.match_id)
        assertEquals(false, w.full)
    }
}
