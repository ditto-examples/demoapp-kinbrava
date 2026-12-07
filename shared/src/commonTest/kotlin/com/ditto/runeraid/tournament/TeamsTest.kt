package com.ditto.runeraid.tournament

import com.ditto.runeraid.rules.SeededRng
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class TeamsTest {
    private fun e(id: String, cls: String, code: String = "", at: Long = 0, creator: Boolean = false) = TourneyEntry(id, cls, code, at, creator)

    @Test fun codesAreFourLettersOfTheJoinAlphabet() {
        val code = Teams.makeCode(SeededRng(1), emptySet())
        assertEquals(4, code.length); assertTrue(code.all { it in Teams.CODE_ALPHABET })
        val taken = setOf(code)
        assertNotEquals(code, Teams.makeCode(SeededRng(1), taken))
    }
    @Test fun typedCodesAreNormalised() {                        // Review Focus 2
        assertEquals("KHAT", Teams.normalizeCode(" khat "))
        assertEquals("", Teams.normalizeCode("KHA")); assertEquals("", Teams.normalizeCode("KHAB"))   // B is not in the alphabet
        val (teams, rest) = Teams.prebuilt(listOf(e("p1", "mage", "KHAT", 10), e("p2", "mage", " khat", 20)))
        assertEquals(listOf(TourneyTeam("p1+p2", listOf("p1", "p2"), true)), teams); assertTrue(rest.isEmpty())
    }
    @Test fun aCodeTakesTheTwoEarliest() {                       // Review Focus 2
        val entries = listOf(e("p3", "rogue", "KHAT", 30), e("p1", "mage", "KHAT", 10), e("p2", "cleric", "KHAT", 20), e("p4", "warrior"))
        val d = Teams.draw(entries, TourneyFormat.TWO_V_TWO, 5)
        assertEquals(listOf("p3"), d.demoted)
        assertTrue(TourneyTeam("p1+p2", listOf("p1", "p2"), true) in d.teams)
        assertTrue(TourneyTeam("p3+p4", listOf("p3", "p4"), false) in d.teams)
        val tie = listOf(e("b", "mage", "KHAT", 10), e("c", "mage", "KHAT", 10), e("a", "mage", "KHAT", 10), e("d", "mage"))
        assertEquals(listOf("c"), Teams.draw(tie, TourneyFormat.TWO_V_TWO, 5).demoted)   // same time: by playerId
    }
    @Test fun aHalfTeamIsPairedAsASolo() {
        val d = Teams.draw(listOf(e("p1", "mage", "KHAT"), e("p2", "warrior"), e("p3", "mage", "XYCD"), e("p4", "cleric", "XYCD")), TourneyFormat.TWO_V_TWO, 9)
        assertEquals(setOf("p1+p2", "p3+p4"), d.teams.map { it.id }.toSet()); assertTrue(d.demoted.isEmpty())
    }
    @Test fun solosMixClassesWheneverPossible() {
        val classes = listOf("warrior", "mage", "cleric", "rogue")
        for (n in 2..32 step 2) for (seed in 1L..40L) {
            val rng = SeededRng(seed * 1000 + n)
            val solos = (0 until n).map { e("p$it", classes[rng.nextInt(if (seed % 3 == 0L) 2 else 4)]) }
            val teams = Teams.pairSolos(solos, seed)
            assertEquals(solos.map { it.playerId }.sorted(), teams.flatMap { it.members }.sorted())     // everyone once
            val byId = solos.associateBy { it.playerId }
            val same = teams.count { t -> byId[t.members[0]]!!.classId == byId[t.members[1]]!!.classId }
            assertEquals(Teams.fewestSameClass(solos.map { it.classId }), same, "n=$n seed=$seed")
        }
    }
    @Test fun fiveWarriorsAndAMage() {
        val solos = (1..5).map { e("w$it", "warrior") } + e("m", "mage")
        val teams = Teams.pairSolos(solos, 3)
        assertEquals(1, teams.count { "m" in it.members }); assertEquals(2, Teams.fewestSameClass(solos.map { it.classId }))   // 1 mixed team, 2 warrior teams
    }
    @Test fun theSeedFixesTheDraw() {
        val solos = (1..8).map { e("p$it", if (it % 2 == 0) "mage" else "warrior") }
        assertEquals(Teams.pairSolos(solos, 11), Teams.pairSolos(solos.reversed(), 11))   // input order doesn't matter
        assertTrue((1L..20L).map { Teams.pairSolos(solos, it) }.toSet().size > 1)
    }
    @Test fun prebuiltTeamsMayShareAClass() {
        val d = Teams.draw(listOf(e("p1", "mage", "KHAT"), e("p2", "mage", "KHAT"), e("p3", "mage"), e("p4", "warrior")), TourneyFormat.TWO_V_TWO, 1)
        assertTrue(TourneyTeam("p1+p2", listOf("p1", "p2"), true) in d.teams)
    }
    @Test fun oneVOneIgnoresCodes() {
        val d = Teams.draw(listOf(e("p1", "mage", "KHAT"), e("p2", "mage", "KHAT")), TourneyFormat.ONE_V_ONE, 1)
        assertEquals(listOf(TourneyTeam("p1", listOf("p1"), false), TourneyTeam("p2", listOf("p2"), false)), d.teams.sortedBy { it.id })
    }
    @Test fun drawNeedsAFullBracket() {
        assertFailsWith<IllegalArgumentException> { Teams.draw((1..6).map { e("p$it", "mage") }, TourneyFormat.TWO_V_TWO, 1) }
        assertFailsWith<IllegalArgumentException> { Teams.pairSolos((1..3).map { e("p$it", "mage") }, 1) }
    }

    @Test fun makeCodeEndsWhenOnlyOneCodeIsFree() {
        val all = buildSet { for (a in Teams.CODE_ALPHABET) for (b in Teams.CODE_ALPHABET) for (c in Teams.CODE_ALPHABET) for (d in Teams.CODE_ALPHABET) add("$a$b$c$d") }
        assertEquals(104_976, all.size)
        assertEquals("YYYY", Teams.makeCode(SeededRng(5), all - "YYYY"))
    }

    /** F5: the code's creator is always in its team, ahead of earlier takers; without a creator the order is by time. */
    @Test fun theCreatorIsTakenFirst() {
        val entries = listOf(e("j1", "rogue", "KHAT", 30), e("j2", "cleric", "KHAT", 35), e("c", "mage", "KHAT", 120, creator = true), e("x", "warrior"))
        val d = Teams.draw(entries, TourneyFormat.TWO_V_TWO, 5)
        assertTrue(TourneyTeam("c+j1", listOf("c", "j1"), true) in d.teams); assertEquals(listOf("j2"), d.demoted)
        val (teams, _) = Teams.prebuilt(entries.map { it.copy(creator = false) })
        assertEquals(listOf("j1+j2"), teams.map { it.id })
    }
}
