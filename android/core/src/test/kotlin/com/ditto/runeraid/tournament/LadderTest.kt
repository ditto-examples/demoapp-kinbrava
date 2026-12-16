package com.ditto.runeraid.tournament

import com.ditto.runeraid.rules.Balance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LadderTest {
    @Test fun eachUseGetsItsOwnSeed() {
        assertNotEquals(Ladder.seedFor(42, "pair"), Ladder.seedFor(42, "draw"))
        assertEquals(Ladder.seedFor(42, "draw"), Ladder.seedFor(42, "draw")); assertTrue(Ladder.seedFor(42, "draw") > 0)
        assertEquals(3312312867240960567L, Ladder.seedFor(42, "draw"))
    }

    @Test fun startOnlyOnAFullBracket() {
        assertFalse(Ladder.canStart(view1v1(7))); assertTrue(Ladder.canStart(view1v1(8)))
        assertFalse(Ladder.canStart(view1v1(8, status = TourneyStatus.RUNNING)))
        assertTrue(Ladder.canStart(view1v1(40)))                         // 32 counted, 8 on the waiting list
        assertFalse(Ladder.canStart(view2v2(2)))                         // 2v2 starts at 4 players
        assertTrue(Ladder.canStart(view2v2(4)))
    }

    @Test fun freezeRefusesWhatIsNotFull() {                             // Review Focus 2
        assertNull(Ladder.freeze(view1v1(7), Balance.default))
        assertNull(Ladder.freeze(view1v1(8, status = TourneyStatus.DONE), Balance.default))
    }

    @Test fun theWaitingListIsNotFrozen() {
        val v = view1v1(40)
        val b = Ladder.freeze(v, Balance.default)!!
        assertEquals(32, b.entrants.size); assertEquals(31, b.matches.size)
        assertTrue(b.entrants.keys.none { it in v.overLimit.map { e -> e.playerId } })
        assertEquals(32, b.teams.size); assertNull(b.champion)
        assertEquals("P01", b.entrants["p01"]!!.name)
    }

    @Test fun theSameRegistrationFreezesTheSameBracket() {
        val a = Ladder.freeze(view1v1(16), Balance.default)!!
        assertEquals(a, Ladder.freeze(view1v1(16), Balance.default))
        assertEquals(a, Ladder.freeze(view1v1(16, reversed = true), Balance.default))
    }

    @Test fun aBlankNameFreezesAsTheClassName() {
        val es = listOf(tourneyEntry("a", "mage", 1, name = " "), tourneyEntry("b", "warrior", 2))
        val b = Ladder.freeze(Registration.view(tourneyDoc(TourneyFormat.ONE_V_ONE, TourneyStatus.REGISTRATION), es), Balance.default)!!
        assertEquals(Balance.default.classes.first { it.id == "mage" }.name, b.entrants["a"]!!.name)
        assertEquals(b.entrants["a"]!!.name, b.teams["a"]!!.name)
    }

    @Test fun twoVTwoFreezeKeepsPrebuiltAndPairsTheRest() {              // Review Focus 3
        // 32 counted: prebuilt a+b (Mage+Mage, a made the code) and c+p, d a third holder of MNPR (demoted, code cleared),
        // one half team h on KHAT whose partner z is the 33rd (waiting list), and 26 solos (warrior x3, mage, cleric repeating).
        val classes = listOf("warrior", "warrior", "warrior", "mage", "cleric")
        val es = ArrayList<TourneyEntryDoc>()
        es += tourneyEntry("a", "mage", 1, code = "MNPR", creator = true, name = "Aldo"); es += tourneyEntry("b", "mage", 2, code = "MNPR", name = "Bree")
        es += tourneyEntry("p", "rogue", 3, code = "XYCD", name = "Pell"); es += tourneyEntry("c", "warrior", 4, code = "XYCD", creator = true, name = "Cara")
        es += tourneyEntry("h", "mage", 5, code = "KHAT", creator = true, name = "Hale")
        es += tourneyEntry("d", "warrior", 6, code = "MNPR", name = "Dax")
        for (i in 0 until 26) es += tourneyEntry("s" + i.toString().padStart(2, '0'), classes[i % classes.size], 10L + i)
        es += tourneyEntry("z", "mage", 100, code = "KHAT", name = "Zed")
        val v = Registration.view(tourneyDoc(TourneyFormat.TWO_V_TWO, TourneyStatus.REGISTRATION), es)
        assertEquals(32, v.accepted.size); assertEquals(1, v.overLimit.size); assertEquals(2, v.teams.size)
        assertTrue("h" in v.toPair.map { it.playerId })
        assertTrue("d" in v.demoted); assertTrue("d" in v.toPair.map { it.playerId })
        val b = Ladder.freeze(v, Balance.default)!!
        assertEquals(16, b.teams.size); assertEquals(32, b.teams.values.flatMap { it.members }.toSet().size)
        assertEquals(32, b.teams.values.flatMap { it.members }.size); assertFalse("z" in b.entrants)
        assertEquals(15, b.matches.size)
        assertTrue(v.teams.all { it.id in b.teams && b.teams.getValue(it.id).members.toSet() == it.members.toSet() })   // prebuilt untouched
        assertEquals(1, b.teams.values.count { "d" in it.members })                                        // the demoted one: once, drawn
        assertEquals(setOf("a", "b"), b.teams.values.first { "a" in it.members }.members.toSet())
        assertTrue("d" !in b.teams.values.first { "a" in it.members }.members)
        val drawn = b.teams.values.filter { it.id !in v.teams.map { t -> t.id } }
        fun sameClass(t: FrozenTeam) = t.members.map { b.entrants[it]!!.heroClass }.toSet().size == 1
        assertTrue(Teams.fewestSameClass(v.toPair.map { it.heroClass }) > 0)
        assertEquals(Teams.fewestSameClass(v.toPair.map { it.heroClass }), drawn.count { sameClass(it) })
        assertEquals("Cara & Pell", b.teams.values.first { "c" in it.members }.name)    // the creator first, as the registration says
        assertEquals("Aldo & Bree", b.teams.values.first { "a" in it.members }.name)
        assertEquals(v.accepted.size, b.entrants.size)
    }

    @Test fun aDrawnTeamIsNamedInPlaceInLine() {
        val es = listOf(tourneyEntry("a", "mage", 5, name = "Aldo"), tourneyEntry("b", "warrior", 2, name = "Bree"),
            tourneyEntry("c", "cleric", 3, name = "Cara"), tourneyEntry("d", "rogue", 4, name = "Dax"))
        val b = Ladder.freeze(Registration.view(tourneyDoc(TourneyFormat.TWO_V_TWO, TourneyStatus.REGISTRATION), es), Balance.default)!!
        for (t in b.teams.values) {
            val expected = t.members.map { b.entrants[it]!! }.sortedBy { listOf("b", "c", "d", "a").indexOf(it.playerId) }.joinToString(" & ") { it.name }
            assertEquals(expected, t.name)
        }
    }

    @Test fun theEstimateIsInBoothWords() {
        assertEquals("16 players · 15 matches · about 55 minutes", Ladder.estimate(16, TourneyFormat.ONE_V_ONE, Balance.default))
        assertEquals("2 players · 1 match · about 5 minutes", Ladder.estimate(2, TourneyFormat.ONE_V_ONE, Balance.default))
        assertEquals("8 players · 4 teams · 3 matches · about 10 minutes", Ladder.estimate(8, TourneyFormat.TWO_V_TWO, Balance.default))
        assertEquals("8 players · 7 matches · about 25 minutes", Ladder.estimate(8, TourneyFormat.ONE_V_ONE, Balance.default))
        assertNull(Ladder.estimate(7, TourneyFormat.ONE_V_ONE, Balance.default))
        assertNull(Ladder.estimate(2, TourneyFormat.TWO_V_TWO, Balance.default))
    }
}

class LadderBracketTest {
    private fun nameOf(t: TourneyDoc, id: String) = t.teams.getValue(id).name
    private fun opponent(t: TourneyDoc, me: String): String {
        val m = t.matches.first { it.status != MatchStatus.DONE && (it.teamA == me || it.teamB == me) }
        return nameOf(t, if (m.teamA == me) m.teamB!! else m.teamA!!)
    }

    @Test fun theLadderBeforeAnyMatch() {
        val t = running1v1(8)
        val h = Ladder.host(t)!!
        assertEquals("PVP TOURNAMENT · 1V1 · STARTED", h.title)
        assertEquals(listOf("ROUND 1", "ROUND 2", "FINAL"), h.rounds.map { it.title })
        assertEquals(listOf(4, 2, 1), h.rounds.map { it.matches.size })
        assertEquals("NEXT: ${h.rounds[0].matches[0].a} against ${h.rounds[0].matches[0].b}", h.nextLine)
        assertTrue(h.rounds[0].matches[0].next); assertFalse(h.rounds[0].matches[1].next)
        assertNull(h.championName)
        // round 1 has both teams, so its feeder slots name them; a later round has no teams yet
        assertEquals("Winner of ${h.rounds[0].matches[0].a} / ${h.rounds[0].matches[0].b}", h.rounds[1].matches[0].a)
        assertEquals("To be decided", h.rounds[2].matches[0].a)
        assertTrue(h.rounds.flatMap { it.matches }.none { it.mine })
    }

    @Test fun anUnknownSlotNamesItsFeedersWhenBothAreKnown() {
        var t = running1v1(4)
        val c = Ladder.testAdvance(t, 1, botsWin = false)!!
        t = t.applied(c)
        val fin = Ladder.host(t)!!.rounds[1].matches[0]
        assertEquals(nameOf(t, t.matches.first { it.id == "r1m0" }.winner!!), fin.a)
        assertTrue(fin.b.startsWith("Winner of "))
        val t2 = t.applied(Ladder.testAdvance(t, 1, botsWin = false)!!)
        val m0 = t2.matches.first { it.id == "r1m0" }; val m1 = t2.matches.first { it.id == "r1m1" }
        assertEquals(nameOf(t2, m0.winner!!), Ladder.host(t2)!!.rounds[1].matches[0].a)
        assertEquals(nameOf(t2, m1.winner!!), Ladder.host(t2)!!.rounds[1].matches[0].b)
        assertEquals(if (m0.winner == m0.teamA) Side.A else Side.B, Ladder.host(t2)!!.rounds[0].matches[0].winner)
        // a round-3 slot whose feeders have both got teams reads "Winner of a / b"
        val t8 = running1v1(8).applied(Ladder.testAdvance(running1v1(8), 4, botsWin = false)!!)
        val r2 = Ladder.host(t8)!!.rounds[1].matches[0]
        assertTrue(r2.a != "To be decided" && r2.b != "To be decided")
        val fin8 = Ladder.host(t8)!!.rounds[2].matches[0]
        assertTrue(fin8.a.startsWith("Winner of "))
        assertEquals("To be decided", Ladder.host(running1v1(16))!!.rounds[2].matches[0].a)
        val t8b = t8.applied(Ladder.testAdvance(t8, 1, botsWin = false)!!)
        val m = t8b.matches.first { it.id == "r2m0" }
        assertEquals(nameOf(t8b, m.winner!!), Ladder.host(t8b)!!.rounds[2].matches[0].a)
    }

    @Test fun myPathAndHowFarAway() {
        val t = running1v1(8); val me = t.playerIn("r1m3", Side.A)
        val p = Ladder.phone(t, me)!!
        assertEquals(LadderState.IN, p.state)
        assertEquals("Your next match: round 1 against ${opponent(t, me)}, 3 matches from now", p.line)
        assertEquals(listOf("r1m3", "r2m1", "r3m0"), p.path.map { it.id })
        assertTrue(p.path.all { it.mine })
        assertTrue(p.rounds.flatMap { it.matches }.filter { it.mine }.map { it.id } == listOf("r1m3", "r2m1", "r3m0"))
        assertNull(p.partnerLine)
        assertTrue(p.nextLine!!.startsWith("Next: "))
        assertNull(p.championLine)
    }

    @Test fun theLadderMovesWithResults() {
        var t = running1v1(4); val me = t.playerIn("r1m1", Side.A)
        assertEquals("Your next match: round 1 against ${opponent(t, me)}, 1 match from now", Ladder.phone(t, me)!!.line)
        t = t.applied(Ladder.testAdvance(t, 1, botsWin = false)!!)
        assertEquals("Your next match: round 1 against ${opponent(t, me)}, up next", Ladder.phone(t, me)!!.line)
        assertEquals("Started · round 1 of 2", Ladder.lobbyLine(t))
        t = t.applied(Ladder.testAdvance(t, 1, botsWin = false)!!)
        assertEquals("Started · the final", Ladder.lobbyLine(t))
        val line = Ladder.phone(t, t.matches.first { it.id == "r1m1" }.winner!!)!!     // the r1m1 winner is in the final
        assertEquals(LadderState.IN, line.state, line.line)
        assertTrue(line.line.startsWith("Your next match: the final against "), line.line)
    }

    @Test fun anOpponentStillToBeDecided() {
        val t = running1v1(8)
        // winner of r1m0 plays winner of r1m1 in r2m0: after r1m0 is played its winner waits for the other feeder's teams
        val t1 = t.applied(Ladder.testAdvance(t, 1, botsWin = false)!!)
        val w = t1.matches.first { it.id == "r1m0" }.winner!!
        assertEquals("Your next match: round 2 against the winner of ${nameOf(t1, t1.playerIn("r1m1", Side.A))} / ${nameOf(t1, t1.playerIn("r1m1", Side.B))}, 3 matches from now",
            Ladder.phone(t1, w)!!.line)
        // final: the finalist from the left half, right half still undecided
        var f = running1v1(8)
        f = f.applied(Ladder.testAdvance(f, 3, botsWin = false)!!)   // r1m0..2 played, r1m3 not
        val left = f.matches.first { it.id == "r2m0" }.let { it }
        val p = Ladder.phone(f, left.teamA!!)!!
        assertTrue(p.line.startsWith("Your next match: round 2 against "), p.line)
        f = f.applied(Ladder.testAdvance(f, 2, botsWin = false)!!)   // r1m3 and r2m0 played
        val fin = f.matches.first { it.id == "r2m0" }.winner!!
        assertTrue(Ladder.phone(f, fin)!!.line.startsWith("Your next match: the final against the winner of"), Ladder.phone(f, fin)!!.line)
        val g = running1v1(8).applied(Ladder.testAdvance(running1v1(8), 1, botsWin = false)!!)
        val w0 = g.matches.first { it.id == "r1m0" }.winner!!
        assertEquals(1, g.matches.count { it.status == MatchStatus.DONE })
        assertTrue(Ladder.phone(g, w0)!!.line.contains("against the winner of "))
        // a final whose other half has no teams at all
        val h = running1v1(4).applied(Ladder.testAdvance(running1v1(4), 1, botsWin = false)!!)
        val wh = h.matches.first { it.id == "r1m0" }.winner!!
        assertTrue(Ladder.phone(h, wh)!!.line.startsWith("Your next match: the final against the winner of "), Ladder.phone(h, wh)!!.line)
    }

    @Test fun outAndChampion() {
        val bots = (1..4).map { pid(it) }.toSet() - "p01"
        var t = running1v1(4, bots = bots)
        val lost = t.applied(Ladder.testAdvance(t, -1, botsWin = true)!!)
        assertEquals("You're out in round 1. Thanks for playing!", Ladder.phone(lost, "p01")!!.line)
        assertEquals(LadderState.OUT, Ladder.phone(lost, "p01")!!.state)
        val c = Ladder.testAdvance(t, -1, botsWin = false)!!
        assertEquals("p01", c.champion); assertEquals(3, c.matches.size)
        t = t.applied(c)
        val p = Ladder.phone(t, "p01")!!
        assertEquals(LadderState.CHAMPION, p.state); assertEquals("You're the champion!", p.line)
        assertEquals("Champion: P01", p.championLine); assertNull(p.nextLine)
        val h = Ladder.host(t)!!
        assertEquals("PVP TOURNAMENT · 1V1 · OVER", h.title); assertNull(h.nextLine); assertEquals("P01", h.championName)
        assertEquals("Over · Champion: P01", Ladder.lobbyLine(t))
        // a bot that lost in the final
        val other = Ladder.phone(t, "p02")!!
        assertEquals(LadderState.OUT, other.state)
        assertEquals("Champion: P01", other.championLine)
    }

    @Test fun outInTheFinalSaysSo() {
        val bots = (1..2).map { pid(it) }.toSet() - "p01"
        val t0 = running1v1(2, bots = bots)
        val t = t0.applied(Ladder.testAdvance(t0, 1, botsWin = true)!!)
        assertEquals("You're out in the final. Thanks for playing!", Ladder.phone(t, "p01")!!.line)
        assertEquals("Your next match: the final against P02, up next", Ladder.phone(t0, "p01")!!.line)
    }

    @Test fun eachSideCarriesItsMembersPlayerIdsAndUndecidedSidesNone() {
        // 1v1: one id per side, the frozen team's member; later rounds empty until a winner goes through.
        var t = running1v1(8)
        var h = Ladder.host(t)!!
        for (lm in h.rounds[0].matches) {
            val bm = t.matches.first { it.id == lm.id }
            assertEquals(t.teams.getValue(bm.teamA!!).members, lm.sideA)
            assertEquals(t.teams.getValue(bm.teamB!!).members, lm.sideB)
            assertEquals(1, lm.sideA.size); assertEquals(1, lm.sideB.size)
        }
        assertEquals(emptyList(), h.rounds[1].matches[0].sideA)
        assertEquals(emptyList(), h.rounds[2].matches[0].sideB)
        t = t.applied(Ladder.testAdvance(t, 1, botsWin = false)!!)
        h = Ladder.host(t)!!
        val w = t.matches.first { it.id == "r1m0" }.winner!!
        assertEquals(t.teams.getValue(w).members, h.rounds[1].matches[0].sideA)    // r1m0's winner goes to side A
        assertEquals(emptyList(), h.rounds[1].matches[0].sideB)                    // r1m1 not played yet
        // The phone's rounds carry the same ids.
        assertEquals(h.rounds.map { r -> r.matches.map { it.sideA to it.sideB } },
            Ladder.phone(t, "p01")!!.rounds.map { r -> r.matches.map { it.sideA to it.sideB } })
        // 2v2: both members of each team, in team order.
        var u = running2v2(8)
        val h2 = Ladder.host(u)!!
        for (lm in h2.rounds[0].matches) {
            val bm = u.matches.first { it.id == lm.id }
            assertEquals(t2members(u, bm.teamA!!), lm.sideA)
            assertEquals(t2members(u, bm.teamB!!), lm.sideB)
            assertEquals(2, lm.sideA.size)
        }
        assertEquals(emptyList(), h2.rounds.last().matches[0].sideA)
        u = u.applied(Ladder.testAdvance(u, -1, botsWin = false)!!)
        val fin = Ladder.host(u)!!.rounds.last().matches[0]
        val champ = Ladder.bracketOf(u)!!.champion!!
        assertEquals(t2members(u, champ), if (fin.winner == Side.A) fin.sideA else fin.sideB)
    }

    private fun t2members(t: TourneyDoc, team: String) = t.teams.getValue(team).members

    @Test fun twoVTwoSaysYourPartnerAndYourTeam() {
        val names = mapOf("p01" to "Vex", "p02" to "Gorin", "p03" to "Mara", "p04" to "Tess")
        val t = running2v2(8, names = names + mapOf("p05" to "Rue", "p06" to "Sol", "p07" to "Ula", "p08" to "Wim"))
        val p = Ladder.phone(t, "p01")!!
        assertEquals("Your partner: ${if (t.teams.values.first { "p01" in it.members }.members.first { it != "p01" } == "p02") "Gorin" else names.getValue(t.teams.values.first { "p01" in it.members }.members.first { it != "p01" })}", p.partnerLine)
        val bots = setOf("p02", "p03", "p04")
        val tb = running2v2(8, bots = bots + setOf("p05", "p06", "p07", "p08"), names = names)
        val mate = tb.teams.values.first { "p01" in it.members }.members.first { it != "p01" }
        val out = tb.applied(Ladder.testAdvance(tb, -1, botsWin = true)!!)
        assertEquals("Your team is out in round 1. Thanks for playing!", Ladder.phone(out, "p01")!!.line)
        assertEquals(Ladder.phone(out, mate)!!.line, Ladder.phone(out, "p01")!!.line)
        val champ = tb.applied(Ladder.testAdvance(tb, -1, botsWin = false)!!)
        assertEquals("Your team is the champion!", Ladder.phone(champ, "p01")!!.line)
        assertEquals("Your team is the champion!", Ladder.phone(champ, mate)!!.line)
    }

    @Test fun phoneUpWhenMyMatchIsCalled() {
        val names = mapOf("p01" to "Vex", "p02" to "Mara", "p03" to "Gorin", "p04" to "Tess")
        val t = running1v1(4, names = names)
        val m = Bracket.next(t.matches)!!
        val a = m.teamA!!; val b = m.teamB!!
        assertNull(Ladder.phone(t, a)!!.up)                                    // pending: not up yet
        val called = t.applied(Match.call(Ladder.bracketOf(t)!!)!!)
        assertEquals(PhoneUp(m.id, false, "Your match against ${names.getValue(b)} is next. Stay close to the booth."), Ladder.phone(called, a)!!.up)
        assertEquals(PhoneUp(m.id, false, "Your match against ${names.getValue(a)} is next. Stay close to the booth."), Ladder.phone(called, b)!!.up)
        val live = called.applied(Match.goLive(Ladder.bracketOf(called)!!, m.id)!!)
        assertEquals(PhoneUp(m.id, true, "Your match against ${names.getValue(b)} is on."), Ladder.phone(live, a)!!.up)
        assertNull(Ladder.phone(live, a)!!.nowLine)                            // my own match is the one on
        val other = t.matches.first { it.round == 1 && it.id != m.id }.teamA!!
        assertNull(Ladder.phone(live, other)!!.up)
        val done = live.applied(Match.played(Ladder.bracketOf(live)!!, m.id, 0)!!)
        assertNull(Ladder.phone(done, a)!!.up); assertNull(Ladder.phone(done, b)!!.up)
    }

    @Test fun nextLineNeverRepeatsTheCalledOrLiveMatch() {
        val t = running1v1(8)
        val first = Bracket.next(t.matches)!!
        val second = t.matches.first { it.id == "r1m1" }
        fun names(m: BracketMatch) = "${t.teams.getValue(m.teamA!!).name} against ${t.teams.getValue(m.teamB!!).name}"
        assertEquals("NEXT: ${names(first)}", Ladder.host(t)!!.nextLine)
        val called = t.applied(Match.call(Ladder.bracketOf(t)!!)!!)
        val live = called.applied(Match.goLive(Ladder.bracketOf(called)!!, first.id)!!)
        for (d in listOf(called, live)) {
            assertEquals("NEXT: ${names(second)}", Ladder.host(d)!!.nextLine)
            assertEquals("Next: ${names(second)}", Ladder.phone(d, "p05")!!.nextLine)
            val boxes = Ladder.host(d)!!.rounds.flatMap { it.matches }
            assertEquals(listOf("r1m1"), boxes.filter { it.next }.map { it.id })
        }
        val box = { d: TourneyDoc -> Ladder.host(d)!!.rounds[0].matches.first { it.id == first.id } }
        assertEquals("UP", box(called).tag); assertFalse(box(called).live)
        assertEquals("LIVE", box(live).tag); assertTrue(box(live).live)
        assertNull(Ladder.host(t)!!.rounds[0].matches[0].tag)
        // the final is live: no next match to name
        val two = running1v1(2)
        val c2 = two.applied(Match.call(Ladder.bracketOf(two)!!)!!)
        assertNull(Ladder.host(c2)!!.nextLine)
    }

    @Test fun nowPlayingWhenAnotherMatchIsLive() {
        val names = mapOf("p01" to "Vex", "p02" to "Mara", "p03" to "Gorin", "p04" to "Tess")
        val t = running1v1(4, names = names)
        val m = Bracket.next(t.matches)!!
        val other = t.matches.first { it.round == 1 && it.id != m.id }.teamA!!
        val called = t.applied(Match.call(Ladder.bracketOf(t)!!)!!)
        assertNull(Ladder.phone(called, other)!!.nowLine)                      // called is not playing yet
        val live = called.applied(Match.goLive(Ladder.bracketOf(called)!!, m.id)!!)
        val line = "Now playing: ${names.getValue(m.teamA!!)} against ${names.getValue(m.teamB!!)}"
        assertEquals(line, Ladder.phone(live, other)!!.nowLine)
        assertEquals(line, Ladder.phone(live, "late")!!.nowLine)              // not in the bracket: still told
        assertNull(Ladder.phone(t, other)!!.nowLine)
    }

    @Test fun aPhoneTheBracketLeftOutSeesTheLadderOnly() {          // Review Focus 1
        val p = Ladder.phone(running1v1(8), "late")!!
        assertEquals(LadderState.NOT_IN, p.state); assertEquals("This tournament has started. Follow the ladder below.", p.line)
        assertTrue(p.path.isEmpty()); assertEquals(3, p.rounds.size)
        assertNull(p.partnerLine)
        val done = running1v1(8).let { it.applied(Ladder.testAdvance(it, -1, botsWin = false)!!) }
        val o = Ladder.phone(done, "late")!!
        assertEquals(LadderState.OVER, o.state); assertEquals("This tournament is over.", o.line)
        assertNotNull(o.championLine)
    }

    @Test fun noLadderWithoutABracket() {                           // Review Focus 5
        assertNull(Ladder.phone(running1v1(8).copy(matches = emptyList()), "p01"))
        assertNull(Ladder.host(registration1v1(8)))
        assertNull(Ladder.bracketOf(registration1v1(8)))
        assertEquals("Started", Ladder.lobbyLine(running1v1(8).copy(entrants = emptyMap())))
        assertEquals("Started", Ladder.lobbyLine(running1v1(8).copy(matches = emptyList())))
        val t = running1v1(8)
        assertNull(Ladder.bracketOf(t.copy(matches = t.matches.drop(1))))                    // not teams - 1 matches
        assertNull(Ladder.bracketOf(t.copy(matches = t.matches.map { if (it.id == "r1m0") it.copy(teamA = "ghost") else it })))
        assertNull(Ladder.bracketOf(t.copy(matches = t.matches.map { if (it.id == "r1m0") it.copy(teamB = null) else it })))
        assertNull(Ladder.bracketOf(t.copy(matches = t.matches.map { if (it.id == "r1m0") it.copy(winner = "ghost") else it })))
        val six = t.copy(teams = t.teams.entries.take(6).associate { it.key to it.value })
        assertNull(Ladder.bracketOf(six))
        assertNull(Ladder.bracketOf(t.copy(teams = t.teams.mapValues { (_, v) -> v.copy(members = listOf("nobody")) })))
        assertNull(Ladder.bracketOf(t.copy(teams = emptyMap(), matches = emptyList())))
        assertNotNull(Ladder.bracketOf(t)); assertNull(Ladder.testAdvance(t.copy(matches = emptyList()), 1, false))
        assertNull(Ladder.host(t.copy(entrants = emptyMap())))
        assertNull(Ladder.phone(t.copy(entrants = emptyMap()), "p01"))
    }

    @Test fun aFeedLoopHasNoBracketAndNothingHangs() {
        val t = running1v1(4)
        fun looped(f: (BracketMatch) -> BracketMatch) = t.copy(matches = t.matches.map(f))
        val cycle = looped { if (it.id == "r1m0") it.copy(feedsMatch = "r1m1") else if (it.id == "r1m1") it.copy(feedsMatch = "r1m0") else it }
        val self = looped { if (it.id == "r1m0") it.copy(feedsMatch = "r1m0") else it }
        val sideways = looped { if (it.id == "r1m0") it.copy(feedsMatch = "r1m1") else it }
        for (bad in listOf(cycle, self, sideways)) {
            assertNull(Ladder.bracketOf(bad)); assertNull(Ladder.host(bad)); assertNull(Ladder.phone(bad, "p01"))
            assertEquals("Started", Ladder.lobbyLine(bad))
        }
        // a player in two teams, a team in two round-1 slots
        val dup = t.copy(teams = t.teams + ("p02" to t.teams.getValue("p02").copy(members = listOf("p01"))))
        assertNull(Ladder.bracketOf(dup))
        val twice = t.copy(matches = t.matches.map { if (it.id == "r1m1") it.copy(teamA = it.teamB) else it })
        assertNull(Ladder.bracketOf(twice))
    }

    @Test fun anOpponentStillToBeDecidedWhenTheOtherHalfHasNoTeams() {
        val t = running1v1(16)
        val t1 = t.applied(Ladder.testAdvance(t, 2, botsWin = false)!!)          // r1m0, r1m1 played: r2m0 has both teams
        val m = t1.matches.first { it.id == "r2m0" }
        val t2 = t1.copy(matches = Bracket.advance(t1.matches, "r2m0", m.teamA!!, MatchEnd.TEST))
        // r3m0 has one team; its other feeder r2m1 has no teams at all. Before it: r1m2..r1m7 and r2m1..r2m3 = 9
        assertEquals("Your next match: round 3 against an opponent still to be decided, 9 matches from now", Ladder.phone(t2, m.teamA!!)!!.line)
    }

    @Test fun noPlayerIdInAnyLine() {
        val t = running1v1(8, names = mapOf("p01" to "Vex"))
        val lines = Ladder.phone(t, "p01")!!.let { listOf(it.line, it.nextLine) + it.rounds.flatMap { r -> r.matches.flatMap { m -> listOf(m.a, m.b) } } } +
            Ladder.host(t)!!.let { listOf(it.title, it.nextLine) + it.rounds.flatMap { r -> r.matches.flatMap { m -> listOf(m.a, m.b) } } }
        assertTrue(lines.filterNotNull().none { Regex("\\bp\\d\\d\\b").containsMatchIn(it) }, lines.toString())
    }

    @Test fun testResultsPreferPeopleOverBots() {
        val t = running1v1(4, bots = setOf("p02", "p03", "p04"))
        val m = t.matches.first { it.id == "r1m0" }
        val mine = t.matches.first { it.round == 1 && (it.teamA == "p01" || it.teamB == "p01") }
        val c = Ladder.testAdvance(t, -1, botsWin = false)!!
        assertEquals("p01", c.champion)
        val cb = Ladder.testAdvance(t, -1, botsWin = true)!!
        val first = cb.matches.first { it.id == mine.id }
        assertTrue(first.winner != "p01")
        assertEquals(MatchEnd.TEST, first.how); assertEquals(MatchStatus.DONE, first.status)
        // bot vs bot: the same coin for the same seed, whatever botsWin says
        val bb = running1v1(2, bots = setOf("p01", "p02"))
        assertEquals(Ladder.testAdvance(bb, 1, false), Ladder.testAdvance(bb, 1, true))
        val coin = com.ditto.runeraid.rules.SeededRng(Ladder.seedFor(bb.seed, "test:r1m0")).nextInt(2)
        val mm = bb.matches.first()
        assertEquals(if (coin == 0) mm.teamA else mm.teamB, Ladder.testAdvance(bb, 1, false)!!.matches.first { it.id == "r1m0" }.winner)
        // 2v2: a team with a person beats a team of bots
        val tt = running2v2(8, bots = (2..8).map { pid(it) }.toSet())
        val c2 = Ladder.testAdvance(tt, -1, botsWin = false)!!
        assertTrue("p01" in tt.teams.getValue(c2.champion!!).members)
    }

    @Test fun testAdvanceCountsAndStops() {
        val t = running1v1(8)
        assertEquals(3, Ladder.testAdvance(t, 2, false)!!.matches.size)   // two played, one fed
        assertNull(Ladder.testAdvance(t, 2, false)!!.champion)
        assertEquals(7, Ladder.testAdvance(t, -1, false)!!.matches.size)
        assertNull(Ladder.testAdvance(t, 0, false))
        val done = t.applied(Ladder.testAdvance(t, -1, false)!!)
        assertNull(Ladder.testAdvance(done, -1, false))
        assertNull(Ladder.testAdvance(registration1v1(8), 1, false))
        // the matches that changed include the ones fed (teamA / teamB set)
        val c = Ladder.testAdvance(t, 1, false)!!
        assertEquals(setOf("r1m0", "r2m0"), c.matches.map { it.id }.toSet())
    }

    @Test fun theLobbyListsStartedTournaments() {
        val now = 100_000_000L
        val run = running1v1(4).copy(tournamentId = "R", hostPeerKey = "pkA", createdAtMs = now - 1_000)
        val runGone = run.copy(tournamentId = "G", hostPeerKey = "pkGone")
        val done = running1v1(4).let { it.applied(Ladder.testAdvance(it, -1, false)!!) }.copy(tournamentId = "D", hostPeerKey = "pkA", createdAtMs = now - 2_000)
        val old = run.copy(tournamentId = "O", createdAtMs = now - Registration.MAX_AGE_MS - 1)
        fun items(me: String, vararg ts: TourneyDoc) = Registration.lobby(ts.toList(), emptyList(), me, 7, 9, setOf("pkA"), now)
        val stranger = items("late", run, runGone, done, old)
        assertEquals(listOf("R"), stranger.map { it.tournamentId })
        assertEquals(TourneyStatus.RUNNING, stranger.single().stage); assertFalse(stranger.single().mine)
        assertEquals("Started · round 1 of 2", stranger.single().line)
        val mine = items("p01", run, runGone, done, old)
        assertEquals(listOf("R", "G", "D").sorted(), mine.map { it.tournamentId }.sorted())
        assertTrue(mine.all { it.mine })
        assertEquals(TourneyStatus.DONE, mine.first { it.tournamentId == "D" }.stage)
        assertEquals("Over · Champion: ${done.teams.getValue(done.champion!!).name}", mine.first { it.tournamentId == "D" }.line)
        val reg = tourneyDoc(TourneyFormat.ONE_V_ONE, TourneyStatus.REGISTRATION).copy(tournamentId = "N", hostPeerKey = "pkA", createdAtMs = now - 500)
        assertEquals(TourneyStatus.REGISTRATION, items("late", reg).single().stage)
        assertEquals("Started", items("p01", run.copy(matches = emptyList())).single().line)
    }

    // Final review #1: the running and finished host rows come from the frozen bracket, never the live entries.

    @Test fun theHostRowsAreTheFrozenBracket() {
        val t = running1v1(8, bots = setOf("p08"))
        val rows = Ladder.hostRows(t, Balance.default)
        assertEquals(8, rows.size); assertEquals(t.entrants.keys, rows.map { it.playerId }.toSet())
        // Bracket order: round 1 by index, side A then side B.
        val order = t.matches.filter { it.round == 1 }.sortedBy { it.index }.flatMap { listOf(it.teamA!!, it.teamB!!) }
        assertEquals(order, rows.map { it.playerId })
        val p08 = rows.first { it.playerId == "p08" }
        assertTrue(p08.bot); assertEquals("P08", p08.name); assertEquals("", p08.teamLine); assertFalse(p08.overLimit)
        assertEquals(Balance.default.classes.first { it.id == "mage" }.name, p08.className)
        assertEquals(3, p08.portraitId)
        // Finished: the same rows.
        val done = t.applied(Ladder.testAdvance(t, -1, botsWin = false)!!)
        assertEquals(rows, Ladder.hostRows(done, Balance.default))
    }

    @Test fun aLateEntryAWithdrawalOrAHeroChangeAfterStartLeaveTheRowsAlone() {   // Review Focus 1
        val t = running1v1(8)
        val rows = Ladder.hostRows(t, Balance.default)
        // What the live board would show after START: a 9th REGISTER, p02 withdrawn, p03 now plays "Zed" the warrior.
        val entries = (1..8).map { tourneyEntry(pid(it), "mage", it.toLong()) }.map {
            when (it.playerId) {
                "p02" -> it.copy(withdrawn = true)
                "p03" -> it.copy(name = "Zed", heroClass = "warrior", heroId = "hero-zed")
                else -> it
            }
        } + tourneyEntry("p09", "mage", 9)
        val live = Registration.board(Registration.view(t, entries), Balance.default).rows
        assertNotEquals(live.map { it.playerId to it.name }.toSet(), rows.map { it.playerId to it.name }.toSet())
        // The rule reads only the document, so the frozen rows are what START froze.
        assertTrue(rows.none { it.playerId == "p09" }); assertTrue(rows.any { it.playerId == "p02" })
        assertEquals("P03", rows.first { it.playerId == "p03" }.name)
        assertEquals(Balance.default.classes.first { it.id == "mage" }.name, rows.first { it.playerId == "p03" }.className)
    }

    @Test fun twoVTwoHostRowsShowTheDrawnTeam() {
        val names = mapOf("p01" to "Vex", "p02" to "Gorin", "p03" to "Mara", "p04" to "Tess")
        val t = running2v2(4, names = names)
        val rows = Ladder.hostRows(t, Balance.default)
        assertEquals(4, rows.size)
        for (r in rows) {
            val team = t.teams.values.first { r.playerId in it.members }
            assertEquals("Team: ${team.name}", r.teamLine)
            assertTrue(team.name.contains(" & "))
            // Booth tiles (plan 2026-12-04 Task 6): the frozen team's id and name.
            assertEquals(team.id, r.teamId)
            assertEquals(team.name, r.teamName)
        }
        assertTrue(Ladder.hostRows(running1v1(8), Balance.default).all { it.teamId == "" && it.teamName == "" })
        assertTrue(rows.none { it.teamLine.contains("paired at the start") || it.teamLine == "Solo" })
    }

    @Test fun matchNumberIsThePlaceInItsRound() {
        assertEquals(1, Ladder.matchNumber("r1m0"))
        assertEquals(2, Ladder.matchNumber("r2m1"))
        assertEquals(8, Ladder.matchNumber("r1m7"))
        for (bad in listOf("", "r1", "m0", "r0m0", "r1m", "x1m0", "r1m01", "r1m-1", "r1m0x")) assertNull(Ladder.matchNumber(bad), bad)
        // Every match id a bracket makes reads back as its index + 1.
        for (m in running1v1(16).matches) assertEquals(m.index + 1, Ladder.matchNumber(m.id))
    }

    @Test fun noHostRowsWithoutABracket() {
        assertEquals(emptyList(), Ladder.hostRows(registration1v1(8), Balance.default))
        assertEquals(emptyList(), Ladder.hostRows(running1v1(8).copy(matches = emptyList()), Balance.default))
    }

    // ---- phase 6 ----

    /** [players] solo entrants whose first match has side A "Vex" and side B "Mara"; returns it and both ids. */
    private fun vexMara(players: Int): Triple<TourneyDoc, String, String> {
        val first = Bracket.next(running1v1(players).matches)!!
        val a = first.teamA!!; val b = first.teamB!!
        return Triple(running1v1(players, names = mapOf(a to "Vex", b to "Mara")), a, b)
    }

    private fun callNext(t: TourneyDoc) = t.applied(Match.call(Ladder.bracketOf(t)!!)!!)
    private fun startCurrent(t: TourneyDoc) = t.applied(Match.goLive(Ladder.bracketOf(t)!!, Match.current(Ladder.bracketOf(t)!!)!!.id)!!)

    @Test fun resumeCardForARunningTournament() {
        val h = Registration.hostText
        val (t, _, _) = vexMara(8)
        val card = Ladder.resumeCard(Ladder.bracketOf(t)!!, h)!!
        assertEquals(ResumeCard("A TOURNAMENT IS RUNNING", "1V1 · 8 players · round 1 of 3", "Next: Vex against Mara"), card)
        val c = callNext(t)                                                       // called: still "Next"
        assertEquals("Next: Vex against Mara", Ladder.resumeCard(Ladder.bracketOf(c)!!, h)!!.next)
        val l = startCurrent(c)                                                   // live: interrupted, starts again
        assertEquals("Vex against Mara was playing and will start again.", Ladder.resumeCard(Ladder.bracketOf(l)!!, h)!!.next)
        // round 1 all played: round 2
        val r2 = t.applied(Ladder.testAdvance(t, 4, botsWin = false)!!)
        assertEquals("1V1 · 8 players · round 2 of 3", Ladder.resumeCard(Ladder.bracketOf(r2)!!, h)!!.line)
        assertEquals("2V2 · 8 players · round 1 of 2", Ladder.resumeCard(Ladder.bracketOf(running2v2(8))!!, h)!!.line)
    }

    @Test fun resumeCardIsNullUnlessRunning() {
        val t = running1v1(4)
        val done = t.applied(Ladder.testAdvance(t, -1, botsWin = false)!!)
        assertEquals(TourneyStatus.DONE, done.status)
        assertNull(Ladder.resumeCard(Ladder.bracketOf(done)!!, Registration.hostText))
        // a champion in the matches but not yet in the document reads as over too
        assertNull(Ladder.resumeCard(Ladder.bracketOf(done)!!.copy(champion = null), Registration.hostText))
    }

    @Test fun phoneLadderLineForAForfeit() {
        val (t, a, b) = vexMara(4)
        val c = callNext(t)
        val f = c.applied(Match.forfeit(Ladder.bracketOf(c)!!, "r1m0", 1)!!)    // Mara forfeits
        for (who in listOf(a, b, "p99")) {
            val m = Ladder.phone(f, who)!!.rounds.flatMap { it.matches }.first { it.id == "r1m0" }
            assertEquals("Vex beat Mara by forfeit", m.line)
            assertEquals(Side.A, m.winner)
        }
        assertEquals("Vex beat Mara by forfeit", Ladder.host(f)!!.rounds.flatMap { it.matches }.first { it.id == "r1m0" }.line)
        // a played match, and a match still to play, have no line
        val p = startCurrent(c).let { it.applied(Match.played(Ladder.bracketOf(it)!!, "r1m0", 0)!!) }
        assertNull(Ladder.phone(p, a)!!.rounds.flatMap { it.matches }.first { it.id == "r1m0" }.line)
        assertNull(Ladder.phone(f, a)!!.rounds.flatMap { it.matches }.first { it.id == "r1m1" }.line)
    }

    /** Final review M12: the bracket's forfeit line comes from the text the caller passes, not the global words. */
    @Test fun theForfeitLineUsesTheCallersText() {
        val (t, a, _) = vexMara(4)
        val c = callNext(t)
        val f = c.applied(Match.forfeit(Ladder.bracketOf(c)!!, "r1m0", 1)!!)
        val words = Registration.phoneText.copy(beatByForfeit = "{b} gave {a} the match")
        assertEquals("Mara gave Vex the match", Ladder.phone(f, a, words)!!.rounds.flatMap { it.matches }.first { it.id == "r1m0" }.line)
        assertEquals("Mara gave Vex the match", Ladder.host(f, words)!!.rounds.flatMap { it.matches }.first { it.id == "r1m0" }.line)
    }

    @Test fun correctionLineForMyLastMatch() {
        val x = Registration.phoneText
        val (t, vex, mara) = vexMara(4)
        val live = startCurrent(callNext(t))
        val before = live.applied(Match.played(Ladder.bracketOf(live)!!, "r1m0", 0)!!)    // Vex beat Mara
        val b = Ladder.bracketOf(before)!!
        // a normal result is not a change
        assertNull(PhoneLadder.correctionLine(Ladder.bracketOf(live)!!, b, mara, x))
        // the booth gives it to Mara: both fighters see the changed line
        val changed = Ladder.bracketOf(before.applied(Match.correct(b, "r1m0", 1)!!))!!
        assertEquals("The booth changed your last result: Mara beat Vex.", PhoneLadder.correctionLine(b, changed, mara, x))
        assertEquals("The booth changed your last result: Mara beat Vex.", PhoneLadder.correctionLine(b, changed, vex, x))
        // PLAY AGAIN
        val replay = Ladder.bracketOf(before.applied(Match.correct(b, "r1m0", null)!!))!!
        assertEquals("The booth will replay your last match.", PhoneLadder.correctionLine(b, replay, vex, x))
        // unchanged, nothing before, someone not in it
        assertNull(PhoneLadder.correctionLine(b, b, vex, x))
        assertNull(PhoneLadder.correctionLine(null, changed, vex, x))
        val other = before.matches.first { it.id == "r1m1" }.teamA!!
        assertNull(PhoneLadder.correctionLine(b, changed, other, x))
        assertNull(PhoneLadder.correctionLine(b, changed, "stranger", x))
    }

    @Test fun canWatchOnlyWhileAnotherMatchIsCalledOrLive() {
        val t = running1v1(4)
        val m = Bracket.next(t.matches)!!
        val other = t.matches.first { it.round == 1 && it.id != m.id }.teamA!!
        assertFalse(Ladder.phone(t, other)!!.canWatch)                          // nothing is on
        val called = t.applied(Match.call(Ladder.bracketOf(t)!!)!!)
        assertTrue(Ladder.phone(called, other)!!.canWatch)
        assertFalse(Ladder.phone(called, m.teamA!!)!!.canWatch)                 // mine is the one on
        val live = called.applied(Match.goLive(Ladder.bracketOf(called)!!, m.id)!!)
        assertTrue(Ladder.phone(live, other)!!.canWatch)
        assertFalse(Ladder.phone(live, m.teamB!!)!!.canWatch)
        assertFalse(Ladder.phone(live, "late")!!.canWatch)                      // a stranger isn't an entrant
    }

    /** Phase 7: a 2v2 entrant may watch another team's match; a member of the called team may not. */
    @Test fun canWatchA2v2Match() {
        val t = running2v2(8)
        val m = Bracket.next(t.matches)!!
        val mine = t.teams.getValue(m.teamA!!).members
        val other = t.teams.getValue(t.matches.first { it.round == 1 && it.id != m.id }.teamA!!).members
        val called = t.applied(Match.call(Ladder.bracketOf(t)!!)!!)
        other.forEach { assertTrue(Ladder.phone(called, it)!!.canWatch) }
        mine.forEach { assertFalse(Ladder.phone(called, it)!!.canWatch) }
        assertEquals(m.id, Ladder.phone(called, mine[1])!!.up?.matchId)          // both members are up
    }

    @Test fun championsLineNamesTheFinal() {
        val names = mapOf("p01" to "Kai", "p02" to "Vex")
        val run1 = running1v1(2, names = names)
        assertNull(Ladder.championsLine(run1))
        val done1 = run1.applied(Ladder.testAdvance(run1, -1, botsWin = false)!!)
        assertEquals(TourneyStatus.DONE, done1.status)
        assertEquals("Kai beat Vex in the final", Ladder.championsLine(done1))
        val names2 = mapOf("p01" to "Kai", "p02" to "Juno", "p03" to "Vex", "p04" to "Mara")
        val run2 = running2v2(4, names = names2)
        val done2 = run2.applied(Ladder.testAdvance(run2, -1, botsWin = false)!!)
        val final = done2.matches.single { it.feedsMatch == null }
        val win = done2.teams.getValue(final.winner!!).name
        val lose = done2.teams.getValue(if (final.winner == final.teamA) final.teamB!! else final.teamA!!).name
        assertEquals("$win beat $lose in the final", Ladder.championsLine(done2))
        assertTrue(win.contains(" & ") && lose.contains(" & "), win)
    }
}
