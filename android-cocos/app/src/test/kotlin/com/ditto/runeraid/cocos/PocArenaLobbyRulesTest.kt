package com.ditto.runeraid.cocos

import com.ditto.runeraid.rules.Balance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class PocArenaLobbyRulesTest {
    private val nowMs = 1_700_000_000_000L
    private val version = Balance.default.version

    @Test
    fun filtersExpiredFullOwnNonLobbyAndMarksRulesMismatchUnjoinable() {
        val docs = listOf(
            matchDoc("ZZ99", "lobby", nowMs - 1_000L, version, players = mapOf("p2" to player("Bram", "warrior", 2))),
            matchDoc("AA11", "lobby", nowMs - 2_000L, version + 1, players = mapOf("p3" to player("Kael", "mage", 6))),
            matchDoc("BB22", "lobby", nowMs - 2_000L, version, players = mapOf("me" to player("Aria", "rogue", 3))),
            matchDoc(
                "CC33",
                "lobby",
                nowMs - 2_000L,
                version,
                players = mapOf(
                    "p4" to player("Vex", "mage", 5),
                    "p5" to player("Sera", "cleric", 4),
                ),
            ),
            matchDoc(
                "DD44",
                "lobby",
                nowMs - PocArenaLobbyRules.LOBBY_TTL_MS - 1L,
                version,
                players = mapOf("p6" to player("Old", "warrior", 1)),
            ),
            matchDoc("EE55", "cancelled", nowMs - 1_000L, version, players = mapOf("p7" to player("Gone", "mage", 1))),
        )

        val matches = PocArenaLobbyRules.findOpenMatches(docs, "me", version, nowMs)

        assertEquals(listOf("AA11", "ZZ99"), matches.map { it.matchId })
        assertFalse(matches[0].joinable)
        assertEquals(version + 1, matches[0].rules)
        assertTrue(matches[1].joinable)
        assertEquals("Bram", matches[1].creatorName)
        assertEquals("warrior", matches[1].creatorClass)
        assertEquals(2, matches[1].creatorPortrait)

        val picked = PocArenaLobbyRules.pickFirstJoinable(docs, "me", version, nowMs)
        assertEquals("ZZ99", picked?.matchId)
    }

    @Test
    fun pickFirstJoinableReturnsNullWhenOnlyMismatchedRulesExist() {
        val docs = listOf(
            matchDoc("AA11", "lobby", nowMs - 500L, version + 2, players = mapOf("p3" to player("Kael", "mage", 6))),
        )

        assertNull(PocArenaLobbyRules.pickFirstJoinable(docs, "me", version, nowMs))
    }

    @Test
    fun transportSelectionParsesModes() {
        assertEquals(PocTransportSelection("all", lan = true, bluetoothLe = true, wifiAware = true), PocTransportSelection.fromArg(null))
        assertEquals(PocTransportSelection("all", lan = true, bluetoothLe = true, wifiAware = true), PocTransportSelection.fromArg("ALL"))
        assertEquals(PocTransportSelection("lan", lan = true, bluetoothLe = false, wifiAware = false), PocTransportSelection.fromArg("lan"))
        assertEquals(PocTransportSelection("ble", lan = false, bluetoothLe = true, wifiAware = false), PocTransportSelection.fromArg("ble"))
        assertEquals(PocTransportSelection("p2p", lan = false, bluetoothLe = false, wifiAware = true), PocTransportSelection.fromArg("p2p"))
        assertEquals(PocTransportSelection("tcp", lan = false, bluetoothLe = false, wifiAware = false), PocTransportSelection.fromArg("tcp"))
    }

    private fun player(name: String, heroClass: String, portraitId: Int) = buildJsonObject {
        put("name", name)
        put("heroClass", heroClass)
        put("portraitId", portraitId)
        put("peerKey", "pk-$name")
        put("team", 0)
    }

    private fun matchDoc(
        matchId: String,
        status: String,
        createdAt: Long,
        rules: Int,
        players: Map<String, JsonObject>,
    ) = buildJsonObject {
        put("_id", buildJsonObject {
            put("eventId", "dev")
            put("matchId", matchId)
        })
        put("format", "1v1")
        put("status", status)
        put("seed", 42)
        put("rules", rules)
        put("createdAt", createdAt)
        put("players", JsonObject(players))
    }
}
