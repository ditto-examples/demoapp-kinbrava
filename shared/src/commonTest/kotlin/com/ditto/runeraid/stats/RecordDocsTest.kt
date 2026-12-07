package com.ditto.runeraid.stats

import com.ditto.runeraid.rules.ArenaResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Ditto document shapes of `runs`, `arenaResults` and `claims`. The three JSON vectors below are the
 * cross-platform contract: RRNet's Swift twin (`Sources/RRFormat/StatsRecords.swift`) must produce and read
 * the same documents (`StatsRecordsTests.swift` holds the same strings). Change both together.
 */
class RecordDocsTest {
    companion object {
        const val CODE_HASH = "043bbb05e5b249499cfb0c28e0a9e35ce0b34daec8756630f10159ffa7f5409c"
        const val ARENA_HASH = "0126de20736977b9320d925ccf8e901a3d70941058f865b73187d065433897f7"

        const val RUN_JSON = """{"_id":{"hostCode":"ABCD","runId":"run-1"},"difficulty":"normal","endedAtMs":1763600300000,"eventName":"DevCon","hasBots":true,"outcome":"won","players":{"bot-2":{"characterName":"Bran","classId":"warrior","damage":800,"deviceCode":"ABCD","healing":0,"isBot":true,"portraitId":5,"saves":0,"seat":1},"hero-1":{"characterName":"Mira","classId":"cleric","codeHash":"$CODE_HASH","damage":120,"deviceCode":"PH01","healing":450,"isBot":false,"portraitId":3,"saves":1,"seat":0}},"roomsCleared":4,"score":1500,"startedAtMs":1763600000000,"tableLabel":"Table 1","team":["bot-2","hero-1"],"v":1}"""

        const val ARENA_JSON = """{"_id":{"heroId":"hero-1","matchId":"match-9"},"characterName":"Mira","classId":"cleric","codeHash":"$ARENA_HASH","damageDealt":340,"deviceCode":"PH01","hasBots":false,"hpLeft":120,"opponent":{"characterName":"Tess","classId":"rogue","deviceCode":"PH07","heroId":"hero-7","portraitId":8},"outcome":"win","playedAtMs":1763600400000,"portraitId":3,"v":1}"""

        const val CLAIM_JSON = """{"_id":{"codeHash":"$CODE_HASH","hostCode":"HQ12"},"claimedAtMs":1763600500000,"kind":"run","recordId":"run-1","v":1}"""
    }

    private val run = RunRecord.create(
        runId = "run-1", startedAtMs = 1_763_600_000_000, endedAtMs = 1_763_600_300_000,
        hostCode = "ABCD", tableLabel = "Table 1", eventName = "DevCon", difficulty = "normal",
        outcome = RunOutcome.WON, score = 1_500, roomsCleared = 4,
        players = listOf(
            RunPlayerRow("hero-1", "PH01", "Mira", "cleric", 3, false, 120, 450, 1, CODE_HASH),
            RunPlayerRow("bot-2", "ABCD", "Bran", "warrior", 5, true, 800, 0, 0, null),
        ),
    )

    private val arena = ArenaRecord(
        "match-9", 1_763_600_400_000, null,
        ArenaSide("hero-1", "PH01", "Mira", "cleric", 3), ArenaSide("hero-7", "PH07", "Tess", "rogue", 8),
        ArenaResult.WIN, 120, 340, false, ARENA_HASH,
    )

    private val claim = ClaimRecord(CODE_HASH, RecordKind.RUN, "run-1", "HQ12", 1_763_600_500_000)

    @Test
    fun createSortsTheTeamAndFlagsBots() {
        assertEquals(listOf("bot-2", "hero-1"), run.team)
        assertTrue(run.hasBots)
        assertFalse(RunRecord.create("r", 0, 1, "H", "T", null, "easy", RunOutcome.LOST, 0, 0, listOf(F.row("z"), F.row("y"))).hasBots)
    }

    @Test
    fun documentsMatchTheVectors() {
        assertEquals(RUN_JSON, RecordDocs.runToJson(run))
        assertEquals(ARENA_JSON, RecordDocs.arenaToJson(arena))
        assertEquals(CLAIM_JSON, RecordDocs.claimToJson(claim))
    }

    @Test
    fun arenaWriteJsonKeepsOptionalNullsForConflictUpdates() {
        val written = RecordDocs.arenaWriteJson(arena)
        assertEquals(
            // The write form also carries the optional `selfBot` (null here), so a conflict update clears an old value.
            ARENA_JSON.replace("\"deviceCode\":\"PH01\",", "\"deviceCode\":\"PH01\",\"eventName\":null,")
                .replace("\"portraitId\":3,\"v\":1}", "\"portraitId\":3,\"selfBot\":null,\"v\":1}"),
            written,
        )
        assertEquals(arena, RecordDocs.arenaFromJson(written))
    }

    @Test
    fun documentMapsCarryTheCompositeIdAndLeaveOutNones() {
        val doc = RecordDocs.runDocument(run)
        assertEquals(mapOf("hostCode" to "ABCD", "runId" to "run-1"), doc["_id"])
        @Suppress("UNCHECKED_CAST")
        val bot = (doc["players"] as Map<String, Map<String, Any?>>)["bot-2"]!!
        assertFalse("codeHash" in bot)
        assertFalse("eventName" in RecordDocs.arenaDocument(arena))
        assertEquals(1_763_600_300_000L, doc["endedAtMs"])
    }

    @Test
    fun selfBotRoundTripsAndAMissingFieldReadsAsNull() {
        assertEquals(null, arena.selfBot)
        assertFalse("selfBot" in RecordDocs.arenaDocument(arena))
        assertEquals(null, RecordDocs.arenaFromJson(ARENA_JSON)!!.selfBot)
        for (v in listOf(true, false)) {
            val r = arena.copy(selfBot = v)
            assertEquals(v, RecordDocs.arenaDocument(r)["selfBot"])
            assertEquals(r, RecordDocs.arenaFromJson(RecordDocs.arenaToJson(r)))
        }
        assertEquals(null, RecordDocs.arenaFromJson(ARENA_JSON.replace("{", "{\"selfBot\":null,"))!!.selfBot)
    }

    @Test
    fun documentsReadBack() {
        assertEquals(run, RecordDocs.runFromJson(RUN_JSON))
        assertEquals(arena, RecordDocs.arenaFromJson(ARENA_JSON))
        assertEquals(claim, RecordDocs.claimFromJson(CLAIM_JSON))
    }

    @Test
    fun readingToleratesFloatsExtraFieldsAndKeyOrder() {
        val json = """{"v":2,"extra":{"x":1},"recordId":"run-1","kind":"arena","claimedAtMs":1.7636005E12,"_id":{"hostCode":"HQ12","codeHash":"h"}}"""
        assertEquals(ClaimRecord("h", RecordKind.ARENA, "run-1", "HQ12", 1_763_600_500_000), RecordDocs.claimFromJson(json))
    }

    @Test
    fun brokenDocumentsAreSkipped() {
        assertNull(RecordDocs.runFromJson("not json"))
        assertNull(RecordDocs.runFromJson("""{"_id":"flat"}"""))
        assertNull(RecordDocs.runFromJson(RUN_JSON.replace("\"won\"", "\"exploded\"")))
        assertNull(RecordDocs.arenaFromJson(ARENA_JSON.replace("\"opponent\"", "\"rival\"")))
        assertNull(RecordDocs.claimFromJson("""{"_id":{"codeHash":"h"},"kind":"run","recordId":"r","claimedAtMs":1}"""))
        assertEquals(listOf(run), RecordDocs.runsFromJson(listOf("junk", RUN_JSON)))
    }

    @Test
    fun theTeamIsAlwaysWorkedOutFromThePlayers() {
        // A synced document whose stored team disagrees with its seats (a buggy or future writer): the stored
        // team is ignored and the team comes from the players.
        val wrong = RUN_JSON.replace("\"team\":[\"bot-2\",\"hero-1\"]", "\"team\":[\"ghost\",\"hero-1\"]")
        assertEquals(listOf("bot-2", "hero-1"), RecordDocs.runFromJson(wrong)!!.team)
        val missing = RUN_JSON.replace(",\"team\":[\"bot-2\",\"hero-1\"]", "")
        assertEquals(listOf("bot-2", "hero-1"), RecordDocs.runFromJson(missing)!!.team)
        // hasBots also follows the seats.
        assertTrue(RecordDocs.runFromJson(RUN_JSON.replace("\"hasBots\":true", "\"hasBots\":false"))!!.hasBots)
    }

    @Test
    fun theCollectionNamesAreFixed() {
        assertEquals("runs", RecordDocs.RUNS)
        assertEquals("arenaResults", RecordDocs.ARENA_RESULTS)
        assertEquals("claims", RecordDocs.CLAIMS)
    }
}
