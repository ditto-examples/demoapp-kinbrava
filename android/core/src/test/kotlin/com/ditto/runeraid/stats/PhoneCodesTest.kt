package com.ditto.runeraid.stats

import com.ditto.runeraid.rules.ArenaResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhoneCodesTest {
    private val humans = F.run("r1", listOf(F.row("a"), F.row("b")))
    private val withBot = F.run("r2", listOf(F.row("a", codeHash = "hash-a2"), F.row("bot", bot = true)))
    private val arena = listOf(F.arena("m1", F.side("a"), F.side("c"), ArenaResult.WIN))

    @Test
    fun aCodeInTheHostsRecordIsRegisteredAndRanked() {
        val s = PhoneCodes.status("r1", "hash-a", listOf(humans), emptyList(), emptyList())
        assertTrue(s.registered)
        assertTrue(s.ranked)
        assertEquals("r1", s.hit!!.recordId)
        assertEquals(ClaimState.UNCLAIMED, s.claim.state)
    }

    @Test
    fun noHashYetOrNoRecordMeansNotRegistered() {
        assertFalse(PhoneCodes.status("r1", null, listOf(humans), emptyList(), emptyList()).registered)
        assertFalse(PhoneCodes.status("r1", "", listOf(humans), emptyList(), emptyList()).registered)
        assertFalse(PhoneCodes.status("r1", "hash-zz", listOf(humans), emptyList(), emptyList()).registered)
        val none = PhoneCodes.status("r9", "hash-a", emptyList(), emptyList(), emptyList())
        assertFalse(none.registered)
        assertNull(none.hit)
    }

    @Test
    fun theHashMustBeInTheRunThePhoneSavedItWith() {
        assertFalse(PhoneCodes.status("r-other", "hash-a", listOf(humans), emptyList(), emptyList()).registered)
        // An older host sent no run id: any record with the hash counts.
        assertTrue(PhoneCodes.status("", "hash-a", listOf(humans), emptyList(), emptyList()).registered)
    }

    @Test
    fun aHumanInARunWithABotIsRegisteredButNotRanked() {
        val s = PhoneCodes.status("r2", "hash-a2", listOf(withBot), emptyList(), emptyList())
        assertTrue(s.registered)
        assertFalse(s.ranked)
    }

    @Test
    fun arenaRecordsAndClaims() {
        val claims = listOf(ClaimRecord("hash-a-m1", RecordKind.ARENA, "m1", "HOST", 50))
        val s = PhoneCodes.status("m1", "hash-a-m1", emptyList(), arena, claims)
        assertTrue(s.registered)
        assertTrue(s.ranked)
        assertEquals(ClaimState.CLAIMED, s.claim.state)
        val bots = PhoneCodes.status("m2", "hash-a-m2", emptyList(), listOf(F.arena("m2", F.side("a"), F.side("c"), ArenaResult.WIN, bots = true)), emptyList())
        assertTrue(bots.registered)
        assertFalse(bots.ranked)
    }

    @Test
    fun myCodesRankingMatchesTheLeaderboard() {
        val mine = F.arena("m3", F.side("a"), F.side("c"), ArenaResult.WIN)
        val theirs = F.arena("m3", F.side("c"), F.side("a"), ArenaResult.LOSE, bots = true)
        val records = listOf(mine, theirs)
        assertTrue(Leaderboard.build(emptyList(), records, null).arena.isEmpty())
        val s = PhoneCodes.status("m3", "hash-a-m3", emptyList(), records, emptyList())
        assertTrue(s.registered)
        assertFalse(s.ranked)
    }
}
