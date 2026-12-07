package com.ditto.runeraid.tournament

import com.ditto.runeraid.docs.DocJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The `tournaments` and `tournamentEntries` documents. The JSON vectors are the same as `TourneyDocsTests`
 * (apple/Packages/RRNet/Tests/RRFormatTests/TourneyDocsTests.swift); change both together.
 */
class TourneyDocsTest {
    companion object {
        // same vectors as `TourneyDocsTest` / `TourneyDocsTests`
        const val V_TOURNAMENT = """{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"createdAt":1700000000000,"eventName":"DevCon","format":"1v1","hostName":"Booth iPad","hostPeerKey":"pkHost01","protocol":9,"removed":{"p9":1700000000500},"rules":7,"seed":123456789,"status":"registration","tableLabel":"Table 4","updatedAt":1700000000500,"v":1}"""
        // The host's full registration write: V_TOURNAMENT without `removed` (only a removal document writes that map).
        const val V_TOURNAMENT_WRITE = """{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"createdAt":1700000000000,"eventName":"DevCon","format":"1v1","hostName":"Booth iPad","hostPeerKey":"pkHost01","protocol":9,"rules":7,"seed":123456789,"status":"registration","tableLabel":"Table 4","updatedAt":1700000000500,"v":1}"""
        const val V_ENTRY = """{"_id":{"playerId":"a1b2c3d4","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"bot":false,"deviceCode":"PH01","heroClass":"mage","heroId":"hero-1","name":"Vex","peerKey":"pkPhone01","portraitId":3,"protocol":9,"registeredAt":1700000001000,"rules":7,"teamAt":1700000002000,"teamCode":"KHAT","teamCreator":true,"v":1,"withdrawn":false}"""
        const val V_ENTRY_BOT = """{"_id":{"playerId":"bot-ABCD-1","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"bot":true,"deviceCode":"ABCD","heroClass":"warrior","heroId":"bot-ABCD-1","name":"Bot Bran","peerKey":"","portraitId":5,"protocol":9,"registeredAt":1700000001001,"rules":7,"teamAt":1700000001001,"teamCode":"","teamCreator":false,"v":1,"withdrawn":false}"""
        // same vectors as `TourneyDocsTests` (phase 3: the frozen bracket; the Swift twin writes the first five)
        const val V_START_1V1_WRITE = """{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"entrants":{"p1":{"bot":false,"deviceCode":"PH01","heroClass":"mage","heroId":"hero-p1","name":"Vex","portraitId":3},"p2":{"bot":false,"deviceCode":"PH02","heroClass":"warrior","heroId":"hero-p2","name":"Mara","portraitId":5},"p3":{"bot":false,"deviceCode":"PH03","heroClass":"cleric","heroId":"hero-p3","name":"Bran","portraitId":1},"p4":{"bot":true,"deviceCode":"PH04","heroClass":"rogue","heroId":"hero-p4","name":"Ione","portraitId":2}},"matches":{"r1m0":{"feedsMatch":"r2m0","index":0,"round":1,"status":"pending","teamA":"p1","teamB":"p2"},"r1m1":{"feedsMatch":"r2m0","index":1,"round":1,"status":"pending","teamA":"p3","teamB":"p4"},"r2m0":{"index":0,"round":2,"status":"pending"}},"startedAt":1700000100000,"status":"running","updatedAt":1700000100000}"""
        const val V_START_2V2_WRITE = """{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"entrants":{"p1":{"bot":false,"deviceCode":"PH01","heroClass":"mage","heroId":"hero-p1","name":"Vex","portraitId":3},"p2":{"bot":false,"deviceCode":"PH02","heroClass":"warrior","heroId":"hero-p2","name":"Mara","portraitId":5},"p3":{"bot":false,"deviceCode":"PH03","heroClass":"cleric","heroId":"hero-p3","name":"Bran","portraitId":1},"p4":{"bot":true,"deviceCode":"PH04","heroClass":"rogue","heroId":"hero-p4","name":"Ione","portraitId":2},"p5":{"bot":false,"deviceCode":"PH05","heroClass":"warrior","heroId":"hero-p5","name":"Kell","portraitId":4},"p6":{"bot":false,"deviceCode":"PH06","heroClass":"mage","heroId":"hero-p6","name":"Sora","portraitId":6},"p7":{"bot":false,"deviceCode":"PH07","heroClass":"cleric","heroId":"hero-p7","name":"Tamsin","portraitId":7},"p8":{"bot":false,"deviceCode":"PH08","heroClass":"rogue","heroId":"hero-p8","name":"Odo","portraitId":8}},"matches":{"r1m0":{"feedsMatch":"r2m0","index":0,"round":1,"status":"pending","teamA":"p1+p2","teamB":"p3+p4"},"r1m1":{"feedsMatch":"r2m0","index":1,"round":1,"status":"pending","teamA":"p5+p6","teamB":"p7+p8"},"r2m0":{"index":0,"round":2,"status":"pending"}},"startedAt":1700000100000,"status":"running","teams":{"p1+p2":{"members":["p1","p2"],"name":"Vex & Mara"},"p3+p4":{"members":["p3","p4"],"name":"Bran & Ione"},"p5+p6":{"members":["p5","p6"],"name":"Kell & Sora"},"p7+p8":{"members":["p7","p8"],"name":"Tamsin & Odo"}},"updatedAt":1700000100000}"""
        const val V_RESULT_WRITE = """{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"matches":{"r1m0":{"feedsMatch":"r2m0","how":"test","index":0,"round":1,"status":"done","teamA":"p1","teamB":"p2","winner":"p1"},"r2m0":{"feedsMatch":null,"how":null,"index":0,"round":2,"status":"pending","teamA":"p1","teamB":null,"winner":null}},"updatedAt":1700000200000}"""
        const val V_RESULT_FINAL_WRITE = """{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"champion":"p1","matches":{"r2m0":{"feedsMatch":null,"how":"test","index":0,"round":2,"status":"done","teamA":"p1","teamB":"p3","winner":"p1"}},"status":"done","updatedAt":1700000300000}"""
        // Phase 6: PLAY AGAIN on the final of V_RESULT_FINAL_WRITE (`LadderChange.reopen`): the final back to pending, `champion`
        // written as null, `status` back to "running". The Swift writer (`Tourney.resultDocument`) produces it from Task 2.
        const val V_RESULT_REOPEN_WRITE = """{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"champion":null,"matches":{"r2m0":{"feedsMatch":null,"how":null,"index":0,"round":2,"status":"pending","teamA":"p1","teamB":"p3","winner":null}},"status":"running","updatedAt":1700000500000}"""
        const val V_HOST_WRITE = """{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"hostName":"Booth iPad","hostPeerKey":"pkHost01","updatedAt":1700000400000}"""
        const val V_TOURNAMENT_RUNNING_1V1 = """{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"createdAt":1700000000000,"entrants":{"p1":{"bot":false,"deviceCode":"PH01","heroClass":"mage","heroId":"hero-p1","name":"Vex","portraitId":3},"p2":{"bot":false,"deviceCode":"PH02","heroClass":"warrior","heroId":"hero-p2","name":"Mara","portraitId":5},"p3":{"bot":false,"deviceCode":"PH03","heroClass":"cleric","heroId":"hero-p3","name":"Bran","portraitId":1},"p4":{"bot":true,"deviceCode":"PH04","heroClass":"rogue","heroId":"hero-p4","name":"Ione","portraitId":2}},"eventName":"DevCon","format":"1v1","hostName":"Booth iPad","hostPeerKey":"pkHost01","matches":{"r1m0":{"feedsMatch":"r2m0","how":"test","index":0,"round":1,"status":"done","teamA":"p1","teamB":"p2","winner":"p1"},"r1m1":{"feedsMatch":"r2m0","index":1,"round":1,"status":"pending","teamA":"p3","teamB":"p4"},"r2m0":{"feedsMatch":null,"how":null,"index":0,"round":2,"status":"pending","teamA":"p1","teamB":null,"winner":null}},"protocol":9,"removed":{"p9":1700000000500},"rules":7,"seed":123456789,"startedAt":1700000100000,"status":"running","tableLabel":"Table 4","updatedAt":1700000200000,"v":1}"""
        const val TID = "3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"
    }

    private fun jsonOf(doc: Map<String, Any?>): String = DocJson.toJson(doc).toString()

    @Test fun aTournamentReadsBack() {
        val t = TourneyDocs.tournamentFromJson(V_TOURNAMENT)!!
        assertEquals(TourneyFormat.ONE_V_ONE, t.format); assertEquals(TourneyStatus.REGISTRATION, t.status)
        assertEquals(7, t.rules); assertEquals(9, t.protocol); assertEquals(mapOf("p9" to 1_700_000_000_500L), t.removed)
        assertEquals(
            TourneyDoc(
                tournamentId = TID, hostPeerKey = "pkHost01", hostName = "Booth iPad",
                format = TourneyFormat.ONE_V_ONE, status = TourneyStatus.REGISTRATION, rules = 7, protocol = 9,
                eventName = "DevCon", tableLabel = "Table 4", seed = 123_456_789L,
                removed = mapOf("p9" to 1_700_000_000_500L), createdAtMs = 1_700_000_000_000L, updatedAtMs = 1_700_000_000_500L,
            ),
            t,
        )
    }

    @Test fun aTournamentWithoutRemovalsReadsAnEmptyMap() {
        assertEquals(V_TOURNAMENT_WRITE, V_TOURNAMENT.replace(""""removed":{"p9":1700000000500},""", ""))
        val t = TourneyDocs.tournamentFromJson(V_TOURNAMENT_WRITE)!!
        assertEquals(emptyMap(), t.removed)
        assertEquals(TourneyDocs.tournamentFromJson(V_TOURNAMENT)!!.copy(removed = emptyMap()), t)
    }

    @Test fun missingVersionsReadAsNull() {
        val t = TourneyDocs.tournamentFromJson(V_TOURNAMENT.replace(""""protocol":9,""", "").replace(""""rules":7,""", ""))!!
        assertNull(t.rules); assertNull(t.protocol)
        val nulls = TourneyDocs.tournamentFromJson(V_TOURNAMENT.replace(""""protocol":9""", """"protocol":null"""))!!
        assertNull(nulls.protocol)
        val e = TourneyDocs.entryFromJson(V_ENTRY.replace(""""protocol":9,""", "").replace(""""rules":7,""", ""))!!
        assertNull(e.rules); assertNull(e.protocol)
    }

    @Test fun brokenDocumentsAreSkipped() {
        assertNull(TourneyDocs.tournamentFromJson(V_TOURNAMENT.replace(""""_id":{"eventId":"dev","tournamentId":"$TID"},""", "")))
        assertNull(TourneyDocs.tournamentFromJson(V_TOURNAMENT.replace(""""format":"1v1"""", """"format":"3v3"""")))
        assertNull(TourneyDocs.tournamentFromJson(V_TOURNAMENT.replace(""""status":"registration"""", """"status":"paused"""")))
        assertNull(TourneyDocs.tournamentFromJson("not json"))
        assertNull(TourneyDocs.tournamentFromJson("""{"_id":"flat"}"""))
        assertNull(TourneyDocs.entryFromJson(V_ENTRY.replace(""""playerId":"a1b2c3d4",""", "")))
        assertNull(TourneyDocs.entryFromJson(V_ENTRY.replace(""","tournamentId":"$TID"""", "")))
        assertNull(TourneyDocs.entryFromJson("not json"))
        assertNull(TourneyDocs.entryFromJson("[]"))
    }

    @Test fun anEntryRoundTripsThroughItsWriteDocument() {
        val e = TourneyDocs.entryFromJson(V_ENTRY)!!
        assertEquals(e, TourneyDocs.entryFromJson(jsonOf(TourneyDocs.entryWriteDocument(e))))
        assertEquals(setOf("_id", "v", "heroId", "name", "heroClass", "portraitId", "peerKey", "deviceCode", "registeredAt",
            "withdrawn", "rules", "protocol", "teamCode", "teamAt", "bot", "teamCreator"), TourneyDocs.entryWriteDocument(e).keys)
        // The write document is the vector, key for key (the Swift twin checks the same).
        assertEquals(V_ENTRY, jsonOf(TourneyDocs.entryWriteDocument(e)))
        val bot = TourneyDocs.entryFromJson(V_ENTRY_BOT)!!
        assertEquals(true, bot.bot); assertEquals("", bot.teamCode); assertEquals("", bot.peerKey)
        assertEquals(V_ENTRY_BOT, jsonOf(TourneyDocs.entryWriteDocument(bot)))
    }

    @Test fun anEntryReadsEveryField() {
        assertEquals(
            TourneyEntryDoc(
                tournamentId = TID, playerId = "a1b2c3d4", heroId = "hero-1", name = "Vex", heroClass = "mage", portraitId = 3,
                peerKey = "pkPhone01", deviceCode = "PH01", registeredAtMs = 1_700_000_001_000L, withdrawn = false,
                rules = 7, protocol = 9, teamCode = "KHAT", teamAtMs = 1_700_000_002_000L, bot = false, teamCreator = true,
            ),
            TourneyDocs.entryFromJson(V_ENTRY),
        )
    }

    @Test fun aWriteDocumentKeepsMissingVersionsAsNull() {
        // DO UPDATE merges per key and keeps keys a document leaves out, so a null must be written, not left out.
        val e = TourneyDocs.entryFromJson(V_ENTRY)!!.copy(rules = null, protocol = null)
        val w = TourneyDocs.entryWriteDocument(e)
        assertEquals(true, "rules" in w && "protocol" in w); assertNull(w["rules"]); assertNull(w["protocol"])
        assertEquals(e, TourneyDocs.entryFromJson(jsonOf(w)))
    }

    @Test fun anOldEntryWithoutTheNewFieldsReadsSafely() {
        val old = V_ENTRY.replace(""""bot":false,""", "").replace(""""teamAt":1700000002000,""", "").replace(""","withdrawn":false""", "")
            .replace(""""teamCreator":true,""", "")
        val e = TourneyDocs.entryFromJson(old)!!
        assertEquals(e.registeredAtMs, e.teamAtMs); assertFalse(e.bot); assertFalse(e.withdrawn); assertFalse(e.teamCreator)
        val noTeam = TourneyDocs.entryFromJson(V_ENTRY.replace(""""teamCode":"KHAT",""", ""))!!
        assertEquals("", noTeam.teamCode)
    }

    @Test fun anEntryWithoutPeerKeyOrDeviceCodeStillReads() {
        // Neither is needed to place an entry in line; they read as "".
        val e = TourneyDocs.entryFromJson(V_ENTRY.replace(""""peerKey":"pkPhone01",""", "").replace(""""deviceCode":"PH01",""", ""))!!
        assertEquals("", e.peerKey); assertEquals("", e.deviceCode); assertEquals("a1b2c3d4", e.playerId)
    }

    @Test fun aSkippedDocumentNamesItsIdForTheLog() {
        val broken = V_ENTRY.replace(""""registeredAt":1700000001000,""", "")
        assertNull(TourneyDocs.entryFromJson(broken))
        assertEquals("""{"playerId":"a1b2c3d4","tournamentId":"$TID"}""", TourneyDocs.idForLog(broken))
        assertEquals("(no _id)", TourneyDocs.idForLog("""{"v":1}"""))
        assertEquals("(not JSON)", TourneyDocs.idForLog("not json"))
        assertEquals("\"flat\"", TourneyDocs.idForLog("""{"_id":"flat"}"""))
    }

    @Test fun floatsAndExtraFieldsAreTolerated() {
        val e = TourneyDocs.entryFromJson(V_ENTRY.replace(""""portraitId":3""", """"portraitId":3.0,"x":{"y":1}"""))
        assertNotNull(e); assertEquals(3, e.portraitId)
        val t = TourneyDocs.tournamentFromJson(V_TOURNAMENT.replace(""""seed":123456789""", """"seed":1.23456789E8,"x":"y""""))
        assertNotNull(t); assertEquals(123_456_789L, t.seed)
        // A broken removal entry is dropped, the rest of the document still reads.
        val r = TourneyDocs.tournamentFromJson(V_TOURNAMENT.replace(""""removed":{"p9":1700000000500}""", """"removed":{"p9":1700000000500,"p2":"soon"}"""))
        assertEquals(mapOf("p9" to 1_700_000_000_500L), r?.removed)
    }

    @Test fun numbersAreNotBooleans() {
        assertNull(TourneyDocs.entryFromJson(V_ENTRY.replace(""""portraitId":3""", """"portraitId":true""")))
        // A 0/1 where a Bool belongs reads as missing: the default, never true.
        assertEquals(false, TourneyDocs.entryFromJson(V_ENTRY_BOT.replace(""""bot":true""", """"bot":1"""))?.bot)
        assertEquals(false, TourneyDocs.entryFromJson(V_ENTRY.replace(""""teamCreator":true""", """"teamCreator":1"""))?.teamCreator)
    }

    @Test fun formatWordsAreFixed() {
        assertEquals("1v1", TourneyDocs.formatWire(TourneyFormat.ONE_V_ONE))
        assertEquals("2v2", TourneyDocs.formatWire(TourneyFormat.TWO_V_TWO))
        assertEquals(TourneyFormat.TWO_V_TWO, TourneyDocs.formatOf("2v2"))
        assertNull(TourneyDocs.formatOf("2V2")); assertNull(TourneyDocs.formatOf(null))
        assertEquals(listOf("registration", "running", "done", "cancelled"), TourneyStatus.entries.map { it.wire })
        assertEquals("tournaments", TourneyDocs.TOURNAMENTS); assertEquals("tournamentEntries", TourneyDocs.ENTRIES)
        assertEquals("dev", TourneyDocs.EVENT_ID); assertEquals(1, TourneyDocs.VERSION)
    }

    @Test fun aRunningTournamentReadsItsBracket() {
        val t = TourneyDocs.tournamentFromJson(V_TOURNAMENT_RUNNING_1V1)!!
        assertEquals(TourneyStatus.RUNNING, t.status); assertEquals(4, t.entrants.size); assertEquals(1_700_000_100_000L, t.startedAtMs)
        assertEquals(listOf("r1m0", "r1m1", "r2m0"), t.matches.map { it.id })
        val r1 = t.matches[0]; assertEquals(MatchStatus.DONE, r1.status); assertEquals(MatchEnd.TEST, r1.how)
        assertEquals(r1.winner, t.matches[2].teamA); assertNull(t.matches[2].teamB)
        assertEquals(t.entrants.keys, t.teams.keys)                       // 1v1: derived team of one
        assertEquals(t.entrants["p1"]!!.name, t.teams["p1"]!!.name)
        assertEquals(FrozenTeam("p1", listOf("p1"), "Vex"), t.teams["p1"])
        assertEquals(FrozenEntrant("p4", "hero-p4", "Ione", "rogue", 2, "PH04", true), t.entrants["p4"])
        assertEquals("r2m0", r1.feedsMatch); assertNull(t.matches[2].feedsMatch); assertNull(t.matches[1].winner); assertNull(t.matches[1].how)
        assertNull(t.champion)
        assertEquals(mapOf("p9" to 1_700_000_000_500L), t.removed)        // registration fields still read
    }

    @Test fun aTwoVTwoBracketKeepsItsTeams() {
        val t = TourneyDocs.tournamentFromJson(mergeStart(V_TOURNAMENT.replace("\"1v1\"", "\"2v2\""), V_START_2V2_WRITE))!!
        assertEquals(8, t.entrants.size); assertEquals(setOf("p1+p2", "p3+p4", "p5+p6", "p7+p8"), t.teams.keys)
        assertEquals(FrozenTeam("p1+p2", listOf("p1", "p2"), "Vex & Mara"), t.teams["p1+p2"])
        assertEquals(true, t.teams.values.all { tm -> tm.members.all { it in t.entrants } })
        assertEquals("p1+p2", t.matches[0].teamA)
    }

    @Test fun aRegistrationDocumentHasNoBracket() {
        val t = TourneyDocs.tournamentFromJson(V_TOURNAMENT)!!
        assertEquals(emptyMap(), t.entrants); assertEquals(emptyMap(), t.teams); assertEquals(emptyList(), t.matches)
        assertNull(t.champion); assertNull(t.startedAtMs)
    }

    @Test fun aFinishedDocumentReadsItsChampion() {
        val t = TourneyDocs.tournamentFromJson(mergeStart(V_TOURNAMENT_RUNNING_1V1, V_RESULT_FINAL_WRITE))!!
        assertEquals(TourneyStatus.DONE, t.status); assertEquals("p1", t.champion)
        assertEquals(MatchStatus.DONE, t.matches[2].status); assertEquals("p3", t.matches[2].teamB)
    }

    /** Phase 6, Decision 4: PLAY AGAIN on the final reopens the tournament; the Kotlin reader reads the reopen write back. */
    @Test fun aReopeningChangeWritesRunningAndNoChampion() {
        val done = mergeStart(V_TOURNAMENT_RUNNING_1V1, V_RESULT_FINAL_WRITE)
        val doneDoc = TourneyDocs.tournamentFromJson(done)!!
        assertEquals(TourneyStatus.DONE, doneDoc.status); assertEquals("p1", doneDoc.champion)
        val t = TourneyDocs.tournamentFromJson(mergeStart(done, V_RESULT_REOPEN_WRITE))!!
        assertEquals(TourneyStatus.RUNNING, t.status); assertNull(t.champion)
        val final = t.matches.first { it.id == "r2m0" }
        assertEquals(MatchStatus.PENDING, final.status); assertNull(final.winner); assertNull(final.how)
        assertEquals("p1", final.teamA); assertEquals("p3", final.teamB)
        val b = Ladder.bracketOf(t)!!
        assertNull(b.champion); assertNull(Bracket.champion(b.matches))
        // The vector is exactly what the shared rule's PLAY AGAIN on the final changes.
        val c = Match.correct(Ladder.bracketOf(doneDoc)!!, "r2m0", null)!!
        assertEquals(true, c.reopen); assertNull(c.champion)
        assertEquals(listOf(final), c.matches)
    }

    @Test fun aRunningDocumentWithABrokenBracketHasNoBracket() {
        // matches as an array: no matches, no throw
        val real = DocJson.parse(V_TOURNAMENT_RUNNING_1V1)!!.toMutableMap()
        real["matches"] = kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("x")))
        val a = TourneyDocs.tournamentFromJson(kotlinx.serialization.json.JsonObject(real).toString())!!
        assertEquals(TourneyStatus.RUNNING, a.status); assertEquals(emptyList(), a.matches)
        // an entrant without a name is dropped, the rest stay
        val noName = TourneyDocs.tournamentFromJson(V_TOURNAMENT_RUNNING_1V1.replace(""""name":"Vex",""", ""))!!
        assertEquals(setOf("p2", "p3", "p4"), noName.entrants.keys); assertEquals(noName.entrants.keys, noName.teams.keys)
        // a match with status "paused" is dropped
        val paused = TourneyDocs.tournamentFromJson(V_TOURNAMENT_RUNNING_1V1.replace(""""status":"pending","teamA":"p3"""", """"status":"paused","teamA":"p3""""))!!
        assertEquals(listOf("r1m0", "r2m0"), paused.matches.map { it.id })
        // a match without round or index is dropped
        val noRound = TourneyDocs.tournamentFromJson(V_TOURNAMENT_RUNNING_1V1.replace("""{"feedsMatch":"r2m0","index":1,"round":1,""", """{"feedsMatch":"r2m0","index":1,"""))!!
        assertEquals(listOf("r1m0", "r2m0"), noRound.matches.map { it.id })
        // a 2v2 team naming "ghost" is dropped
        val ghost = TourneyDocs.tournamentFromJson(
            mergeStart(V_TOURNAMENT.replace("\"1v1\"", "\"2v2\""), V_START_2V2_WRITE).replace(""""members":["p1","p2"]""", """"members":["p1","ghost"]"""))!!
        assertEquals(setOf("p3+p4", "p5+p6", "p7+p8"), ghost.teams.keys)
        // entrants / teams / matches as the wrong JSON type
        for (key in listOf("entrants", "teams", "matches")) {
            val o = DocJson.parse(mergeStart(V_TOURNAMENT.replace("\"1v1\"", "\"2v2\""), V_START_2V2_WRITE))!!.toMutableMap()
            o[key] = kotlinx.serialization.json.JsonPrimitive(7)
            assertNotNull(TourneyDocs.tournamentFromJson(kotlinx.serialization.json.JsonObject(o).toString()))
        }
    }

    /** `base` with every top-level key of `patch` laid over it, `matches` merged per match and per field (the DO UPDATE merge). */
    private fun mergeStart(base: String, patch: String): String {
        fun merge(a: kotlinx.serialization.json.JsonObject, b: kotlinx.serialization.json.JsonObject): kotlinx.serialization.json.JsonObject =
            kotlinx.serialization.json.JsonObject(a + b.mapValues { (k, v) ->
                val old = a[k]
                if (old is kotlinx.serialization.json.JsonObject && v is kotlinx.serialization.json.JsonObject) merge(old, v) else v
            })
        return merge(DocJson.parse(base)!!, DocJson.parse(patch)!!).toString()
    }
}
