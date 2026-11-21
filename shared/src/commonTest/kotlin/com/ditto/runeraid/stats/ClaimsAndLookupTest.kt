package com.ditto.runeraid.stats

import com.ditto.runeraid.rules.ArenaResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClaimsTest {
    private fun claim(host: String, at: Long, codeHash: String = "h1") = ClaimRecord(codeHash, RecordKind.RUN, "r1", host, at)

    @Test
    fun noClaimMeansUnclaimed() {
        val s = Claims.status("h1", listOf(claim("HOST", 5, codeHash = "other")))
        assertEquals(ClaimState.UNCLAIMED, s.state)
        assertNull(s.firstClaim)
        assertEquals(emptyList(), s.claims)
    }

    @Test
    fun oneHostClaimingIsClaimedByThatHostAtThatTime() {
        val s = Claims.status("h1", listOf(claim("HOST", 5)))
        assertEquals(ClaimState.CLAIMED, s.state)
        assertEquals("HOST" to 5L, s.firstClaim!!.hostCode to s.firstClaim!!.claimedAtMs)
    }

    @Test
    fun theSameHostMarkingAgainIsStillOneClaim() {
        val s = Claims.status("h1", listOf(claim("HOST", 9), claim("HOST", 5)))
        assertEquals(ClaimState.CLAIMED, s.state)
        assertEquals(5L, s.firstClaim!!.claimedAtMs)
        assertEquals(1, s.claims.size)
    }

    @Test
    fun twoHostsClaimingOfflineShowClaimedTwice() {
        val s = Claims.status("h1", listOf(claim("BBBB", 9), claim("AAAA", 7)))
        assertEquals(ClaimState.CLAIMED_TWICE, s.state)
        assertEquals(listOf("AAAA", "BBBB"), s.claims.map { it.hostCode })
        assertEquals("AAAA", s.firstClaim!!.hostCode)
    }
}

class RecordLookupTest {
    private val runs = listOf(
        F.run("r1", listOf(F.row("a", name = "Mira", damage = 10), F.row("bot", name = "Mira Bot", bot = true)), endedAt = 100),
        F.run("r2", listOf(F.row("b", name = "Bran"), F.row("a", name = "Mirabel")), endedAt = 200),
    )
    private val arena = listOf(
        F.arena("m1", F.side("c", name = "Tess"), F.side("a", name = "Mirabel"), ArenaResult.WIN, at = 150),
        F.arena("m1", F.side("a", name = "Mirabel"), F.side("c", name = "Tess"), ArenaResult.LOSE, at = 150),
    )

    @Test
    fun aCodeHashFindsItsRunRow() {
        val hits = RecordLookup.byCodeHash("hash-b", runs, arena)
        val hit = hits.single()
        assertEquals(RecordKind.RUN, hit.kind)
        assertEquals("r2", hit.run!!.runId)
        assertEquals("Bran", hit.row!!.characterName)
        assertEquals(200L, hit.playedAtMs)
        assertNull(hit.arena)
    }

    @Test
    fun aCodeHashFindsItsArenaRecord() {
        val hit = RecordLookup.byCodeHash("hash-c-m1", runs, arena).single()
        assertEquals(RecordKind.ARENA, hit.kind)
        assertEquals("Tess", hit.arena!!.me.characterName)
        assertEquals("m1", hit.recordId)
    }

    @Test
    fun anUnknownCodeFindsNothing() {
        assertEquals(emptyList(), RecordLookup.byCodeHash("nope", runs, arena))
        // Bots have no code, so a missing hash never matches a bot row.
        assertEquals(emptyList(), RecordLookup.byCodeHash("", runs, arena))
    }

    @Test
    fun aCodeSyncedTwiceIsOneHit() {
        assertEquals(1, RecordLookup.byCodeHash("hash-b", runs + runs, arena).size)
    }

    @Test
    fun aNameSearchIsPartialAndIgnoresCaseNewestFirst() {
        val hits = RecordLookup.byName("mIrA", 0, 1_000, runs, arena)
        // r2 (Mirabel, 200), m1 (a's own Arena record, 150), r1 (Mira, 100); the bot row and Tess's record are left out.
        assertEquals(listOf("r2", "m1", "r1"), hits.map { it.recordId })
        assertTrue(hits.none { it.row?.isBot == true })
    }

    @Test
    fun aNameSearchKeepsToTheTimeWindow() {
        assertEquals(listOf("m1"), RecordLookup.byName("mira", 120, 180, runs, arena).map { it.recordId })
        assertEquals(listOf("r1"), RecordLookup.byName("mira", 100, 100, runs, arena).map { it.recordId })
    }

    @Test
    fun anOldNameFindsLaterRunsAndANewNameFindsOlderOnes() {
        // "Mirabel" is a's latest name, so the r1 row recorded as "Mira" is found by it too.
        assertEquals(listOf("r2", "m1", "r1"), RecordLookup.byName("mirabel", 0, 1_000, runs, arena).map { it.recordId })
    }

    @Test
    fun aBlankNameListsEveryHumanInTheWindow() {
        assertEquals(listOf("r2", "r2", "m1", "m1", "r1"), RecordLookup.byName("  ", 0, 1_000, runs, arena).map { it.recordId })
    }
}
