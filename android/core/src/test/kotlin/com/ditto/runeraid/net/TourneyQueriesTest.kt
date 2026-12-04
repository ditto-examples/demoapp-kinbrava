package com.ditto.runeraid.net

import com.ditto.runeraid.tournament.TourneyDocs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** The DQL [TournamentSync] runs: the same strings and arguments as RRFormat's `TourneyQueriesTests.swift`. Change both together. */
class TourneyQueriesTest {
    private val now = 1_700_086_400_000L
    private val since = 1_700_000_000_000L

    @Test fun theCutoffIsTwentyFourHoursBeforeLaunch() {
        assertEquals(86_400_000L, TourneyQueries.MAX_AGE_MS)
        assertEquals(since, TourneyQueries.since(now))
    }

    @Test fun subscriptionsCarryTheEventAndTheAgeCutoffAsArguments() {
        val subs = TourneyQueries.subscriptions(since)
        assertEquals(listOf("tournaments", "tournamentEntries"), subs.map { it.collection })
        assertEquals("SELECT * FROM tournaments WHERE _id.eventId = :eventId AND createdAt >= :since", subs[0].query)
        assertEquals(mapOf("eventId" to "dev", "since" to since), subs[0].arguments)
        assertEquals("SELECT * FROM tournamentEntries WHERE registeredAt >= :since", subs[1].query)
        assertEquals(mapOf("since" to since), subs[1].arguments)
        // Values are never built into the string.
        for (s in subs) assertFalse(s.query.contains("$since") || s.query.contains("'dev'"))
    }

    @Test fun evictionsRemoveExactlyWhatTheSubscriptionsLeaveOutByAge() {
        val ev = TourneyQueries.evictions(since)
        assertEquals(listOf("tournaments", "tournamentEntries"), ev.map { it.collection })
        assertEquals("EVICT FROM tournaments WHERE createdAt < :since", ev[0].query)
        assertEquals("EVICT FROM tournamentEntries WHERE registeredAt < :since", ev[1].query)
        for (s in ev) assertEquals(mapOf("since" to since), s.arguments)
    }

    @Test fun writesUpsertWithTheDocumentAsAnArgument() {
        assertEquals("INSERT INTO tournaments DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE", TourneyQueries.write("tournaments"))
        assertEquals("INSERT INTO tournamentEntries DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE", TourneyQueries.write("tournamentEntries"))
    }

    @Test fun parseAllKeepsTheGoodDocumentsAndNamesTheSkippedOnesById() {
        val good = """{"_id":{"tournamentId":"t1","playerId":"p1"},"v":1,"heroId":"h","name":"Vex","heroClass":"mage","portraitId":3,"registeredAt":1}"""
        val noName = """{"_id":{"tournamentId":"t1","playerId":"p2"},"v":1,"heroId":"h","heroClass":"mage","portraitId":3,"registeredAt":1}"""
        val (parsed, skipped) = TourneyQueries.parseAll(listOf(good, noName, "not json"), TourneyDocs::entryFromJson)
        assertEquals(listOf("p1"), parsed.map { it.playerId })
        assertEquals(listOf("""{"tournamentId":"t1","playerId":"p2"}""", "(not JSON)"), skipped)
    }
}
