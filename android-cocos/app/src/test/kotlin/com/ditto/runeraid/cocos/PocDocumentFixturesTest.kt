package com.ditto.runeraid.cocos

import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.stats.RecordDocs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class PocDocumentFixturesTest {
    @Test
    fun matchUpsertsMergeBothPlayerKeys() {
        val peer = "pk-cpp-test"
        val writes = PocDocumentFixtures.matchWrites(peer)
        val firstPlayers = writes[0].getValue("players").jsonObject
        val secondPlayers = writes[1].getValue("players").jsonObject
        val merged = JsonObject(
            writes[0] + writes[1] + ("players" to JsonObject(firstPlayers + secondPlayers)),
        )

        assertEquals(PocDocumentFixtures.expectedMatch(peer), merged)
        assertEquals(2, merged.getValue("players").jsonObject.size)
    }

    @Test
    fun sharedRulesBuildExactlyOneNonClaimableResultPerHero() {
        val records = PocDocumentFixtures.records()
        assertEquals(2, records.map { it.me.heroId }.distinct().size)
        assertEquals(listOf(ArenaResult.WIN, ArenaResult.LOSE), records.map { it.outcome })

        records.forEach { record ->
            val json = RecordDocs.arenaWriteJson(record)
            val document = Json.parseToJsonElement(json).jsonObject
            assertIs<JsonNull>(document.getValue("codeHash"))
            assertEquals(PocDocumentFixtures.EVENT_NAME, document.getValue("eventName").jsonPrimitive.content)
            assertEquals(record, RecordDocs.arenaFromJson(json))
            assertTrue(record.codeHash == null && !record.hasBots)
        }
    }

    @Test
    fun relayFixturesRoundTripThroughRecordDocs() {
        val run = PocDocumentFixtures.relayRunRecord()
        val arena = PocDocumentFixtures.relayArenaRecord()
        val claim = PocDocumentFixtures.relayClaimRecord()
        assertEquals(run, RecordDocs.runFromJson(RecordDocs.runToJson(run)))
        assertEquals(arena, RecordDocs.arenaFromJson(RecordDocs.arenaWriteJson(arena)))
        assertEquals(claim, RecordDocs.claimFromJson(RecordDocs.claimToJson(claim)))
    }
}
