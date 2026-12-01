package com.ditto.runeraid.tournament

import com.ditto.runeraid.rules.ArenaRoomEnd
import com.ditto.runeraid.rules.ArenaRoomResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MatchTest {
    private val text = Registration.hostText

    private fun bracket(t: TourneyDoc) = Ladder.bracketOf(t)!!

    /** [t] with its next match called. */
    private fun called(t: TourneyDoc): TourneyDoc = t.applied(Match.call(bracket(t))!!)

    private fun liveDoc(t: TourneyDoc): TourneyDoc {
        val c = called(t)
        val id = c.matches.first { it.status == MatchStatus.CALLED }.id
        return c.applied(Match.goLive(bracket(c), id)!!)
    }

    @Test fun seatsPutSideAInSlotZero() {
        val t = running1v1(4, bots = setOf("p02"), names = mapOf("p01" to "Vex"))
        val m = t.matches.first { it.id == "r1m0" }
        val seats = Match.seats(bracket(t), "r1m0")!!
        assertEquals(listOf(0, 1), seats.map { it.slot })
        assertEquals(listOf(m.teamA, m.teamB), seats.map { it.playerId })
        seats.forEach { s ->
            val e = t.entrants.getValue(s.playerId)
            assertEquals(MatchSeat(s.slot, e.playerId, e.name, e.heroClass, e.portraitId.toString(), e.bot), s)
        }
    }

    @Test fun seatsAreNullForAnUnknownSideOr2v2() {
        val t = running1v1(4)
        assertNull(Match.seats(bracket(t), "r2m0"))          // the final: both sides still to be decided
        assertNull(Match.seats(bracket(t), "nope"))
        val two = running2v2(8)
        assertNull(Match.seats(bracket(two), "r1m0"))
    }

    @Test fun callPicksBracketNextAndOnlyOne() {
        val t = running1v1(4)
        val c = Match.call(bracket(t))!!
        assertEquals(listOf(Bracket.next(t.matches)!!.copy(status = MatchStatus.CALLED)), c.matches)
        assertNull(c.champion)
        val after = t.applied(c)
        assertEquals(1, after.matches.count { it.status == MatchStatus.CALLED })
        assertNull(Match.call(bracket(after)))                                    // one is called already
        assertNull(Match.call(bracket(liveDoc(t))))                              // one is live
        assertNull(Match.call(bracket(running2v2(8))))                           // 2v2 plays later
    }

    @Test fun goLiveNeedsCalled() {
        val t = running1v1(4)
        assertNull(Match.goLive(bracket(t), "r1m0"))                             // pending
        val c = called(t)
        val id = c.matches.first { it.status == MatchStatus.CALLED }.id
        val g = Match.goLive(bracket(c), id)!!
        assertEquals(listOf(MatchStatus.LIVE), g.matches.map { it.status })
        assertNull(Match.goLive(bracket(c.applied(g)), id))                      // live already
        assertNull(Match.goLive(bracket(c), "nope"))
    }

    @Test fun playedAdvancesTheWinnerAndCrownsOnTheFinal() {
        var t = running1v1(2)
        assertNull(Match.played(bracket(t), "r1m0", 0))                          // not live
        t = liveDoc(t)
        assertNull(Match.played(bracket(t), "r1m0", 2))                          // no such slot
        val b = t.playerIn("r1m0", Side.B)
        val p = Match.played(bracket(t), "r1m0", 1)!!
        assertEquals(b, p.champion)
        val m = p.matches.single()
        assertEquals(MatchStatus.DONE, m.status); assertEquals(b, m.winner); assertEquals(MatchEnd.PLAYED, m.how)

        var four = liveDoc(running1v1(4))
        val id = four.matches.first { it.status == MatchStatus.LIVE }.id
        val a = four.playerIn(id, Side.A)
        val q = Match.played(bracket(four), id, 0)!!
        assertNull(q.champion)
        assertEquals(2, q.matches.size)                                         // the played match and the one it fed
        four = four.applied(q)
        assertEquals(a, four.matches.first { it.id == "r2m0" }.teamA)
    }

    /** Phase 5 fix round 1 (Task 8 Bug 3): a phone reads its played match's result from the document. */
    @Test fun winnerSlotIsTheDoneMatchsWinningSide() {
        var t = liveDoc(running1v1(4))
        val id = t.matches.first { it.status == MatchStatus.LIVE }.id
        assertNull(Match.winnerSlot(bracket(t), id))                             // live: no result yet
        assertNull(Match.winnerSlot(bracket(called(running1v1(4))), "r1m0"))    // called
        assertNull(Match.winnerSlot(bracket(t), "nope"))
        t = t.applied(Match.played(bracket(t), id, 1)!!)
        assertEquals(1, Match.winnerSlot(bracket(t), id))
        var u = liveDoc(running1v1(4))
        val uid = u.matches.first { it.status == MatchStatus.LIVE }.id
        u = u.applied(Match.played(bracket(u), uid, 0)!!)
        assertEquals(0, Match.winnerSlot(bracket(u), uid))
        assertNull(Match.winnerSlot(bracket(u), "r2m0"))                         // the final: still pending
        assertNull(Match.winnerSlot(bracket(running2v2(8)), "r1m0"))             // 2v2 plays later
    }

    @Test fun replayGoesBackToCalledAndDoesNotAdvance() {                      // Review Focus 4
        val t = liveDoc(running1v1(4))
        val id = t.matches.first { it.status == MatchStatus.LIVE }.id
        val r = Match.replay(bracket(t), id)!!
        assertEquals(listOf(t.matches.first { it.id == id }.copy(status = MatchStatus.CALLED)), r.matches)
        assertNull(r.champion)
        val after = t.applied(r)
        assertTrue(after.matches.none { it.status == MatchStatus.DONE })
        assertEquals(t.matches.map { it.teamA to it.teamB }, after.matches.map { it.teamA to it.teamB })
        assertNull(Match.replay(bracket(after), id))                             // called, not live
    }

    @Test fun relaunchResetsALiveMatchToCalled() {                              // Review Focus 3
        val t = running1v1(4)
        assertNull(Match.relaunch(bracket(t)))                                   // nothing live
        assertNull(Match.relaunch(bracket(called(t))))                           // called stays called
        val live = liveDoc(t)
        val r = Match.relaunch(bracket(live))!!
        assertEquals(listOf(MatchStatus.CALLED), r.matches.map { it.status })
        val after = live.applied(r)
        assertEquals(called(t).matches, after.matches)                           // the bracket is unchanged
    }

    @Test fun roleIsFighterOnlyInACalledOrLiveMatch() {                         // Review Focus 2
        var t = running1v1(4)
        val first = Bracket.next(t.matches)!!
        val a = first.teamA!!; val b = first.teamB!!
        assertEquals(MatchRole.None, Match.role(bracket(t), a))                  // pending
        t = called(t)
        assertEquals(MatchRole.Fighter(first.id, 0), Match.role(bracket(t), a))
        assertEquals(MatchRole.Fighter(first.id, 1), Match.role(bracket(t), b))
        val other = t.matches.first { it.round == 1 && it.id != first.id }.teamA!!
        assertEquals(MatchRole.None, Match.role(bracket(t), other))               // in a pending match
        assertEquals(MatchRole.None, Match.role(bracket(t), "stranger"))
        t = t.applied(Match.goLive(bracket(t), first.id)!!)
        assertEquals(MatchRole.Fighter(first.id, 1), Match.role(bracket(t), b))
        t = t.applied(Match.played(bracket(t), first.id, 0)!!)
        assertEquals(MatchRole.None, Match.role(bracket(t), b))                  // done, and out
        assertEquals(MatchRole.None, Match.role(bracket(t), a))                  // done; the final is pending
    }

    @Test fun currentIsTheCalledOrLiveMatch() {
        var t = running1v1(4)
        val first = Bracket.next(t.matches)!!
        assertEquals(null, Match.current(bracket(t)))                           // nothing called yet
        t = called(t)
        assertEquals(first.id, Match.current(bracket(t))?.id)
        assertEquals(MatchStatus.CALLED, Match.current(bracket(t))?.status)
        t = t.applied(Match.goLive(bracket(t), first.id)!!)
        assertEquals(MatchStatus.LIVE, Match.current(bracket(t))?.status)
        t = t.applied(Match.played(bracket(t), first.id, 0)!!)
        assertEquals(null, Match.current(bracket(t)))                           // done; the next is pending
    }

    @Test fun stageSeedIsStable() {
        val b = bracket(running1v1(4))
        assertEquals(Match.stageSeed(b, "r1m0"), Match.stageSeed(b, "r1m0"))
        assertTrue(Match.stageSeed(b, "r1m0") >= 0)
        assertTrue(Match.stageSeed(b, "r1m0") != Match.stageSeed(b, "r1m1"))
        assertEquals(((Ladder.seedFor(42, "arena:r1m0")) and 0x7fffffff).toInt(), Match.stageSeed(b, "r1m0"))
        assertEquals(STAGE_SEED_R1M0, Match.stageSeed(b, "r1m0"))
    }

    @Test fun hostPanelOffersNextMatchWhenNothingIsCalled() {
        val t = running1v1(4)
        val p = Match.host(bracket(t), seatStates(bracket(t), emptySet()), null, text)!!
        assertEquals(HostMatchButton.NEXT_MATCH, p.button)
        assertNull(p.title); assertEquals(emptyList(), p.seatLines); assertNull(p.statusLine)
        assertEquals("NEXT MATCH", text.nextMatch)
    }

    @Test fun startMatchIsWaitingUntilEveryPersonIsReady() {
        var t = called(running1v1(4))
        val m = t.matches.first { it.status == MatchStatus.CALLED }
        val a = m.teamA!!; val b = m.teamB!!
        assertEquals(HostMatchButton.START_MATCH_WAITING, Match.host(bracket(t), seatStates(bracket(t), emptySet()), null, text)!!.button)
        assertEquals(HostMatchButton.START_MATCH_WAITING, Match.host(bracket(t), seatStates(bracket(t), setOf(a)), null, text)!!.button)
        assertEquals(HostMatchButton.START_MATCH, Match.host(bracket(t), seatStates(bracket(t), setOf(a, b)), null, text)!!.button)
        // a bot is always ready
        t = called(running1v1(4, bots = setOf(b)))
        assertEquals(HostMatchButton.START_MATCH, Match.host(bracket(t), seatStates(bracket(t), setOf(a)), null, text)!!.button)
        val bots = called(running1v1(4, bots = setOf(a, b)))
        assertEquals(HostMatchButton.START_MATCH, Match.host(bracket(bots), seatStates(bracket(bots), emptySet()), null, text)!!.button)
        // once live there is no button
        liveDoc(running1v1(4)).let { l -> assertNull(Match.host(bracket(l), seatStates(bracket(l), setOf(a, b)), null, text)!!.button) }
    }

    @Test fun hostLinesUseHeroNames() {
        val base = running1v1(4)
        val first = Bracket.next(base.matches)!!
        val a = first.teamA!!; val b = first.teamB!!
        val names = mapOf(a to "Vex", b to "Mara")
        val t = called(running1v1(4, bots = setOf(b), names = names))
        val p = Match.host(bracket(t), seatStates(bracket(t), setOf(a)), null, text)!!
        assertEquals("NOW: Vex against Mara", p.title)
        assertEquals(listOf("Vex · ready", "Mara · bot"), p.seatLines)
        assertEquals(listOf("Vex · not here yet", "Mara · bot"), Match.host(bracket(t), seatStates(bracket(t), emptySet()), null, text)!!.seatLines)
        val replay = ArenaRoomResult(null, ArenaRoomEnd.REPLAY, listOf(500, 500), listOf(10, 10), 0)
        assertEquals("A tie. The match will be replayed.", Match.host(bracket(t), seatStates(bracket(t), setOf(a)), MatchLive(0, listOf(500, 500), false, replay), text)!!.statusLine)

        val live = t.applied(Match.goLive(bracket(t), first.id)!!)
        fun line(l: MatchLive) = Match.host(bracket(live), seatStates(bracket(live), setOf(a)), l, text)!!.statusLine
        assertEquals("NOW: Vex against Mara", Match.host(bracket(live), seatStates(bracket(live), setOf(a)), null, text)!!.title)
        assertEquals("Starting in 3", line(MatchLive(2_400, listOf(1000, 1000), true, null)))
        assertEquals("Vex 73% · Mara 100% · 2:05 left", line(MatchLive(125_000, listOf(734, 1000), false, null)))
        assertEquals("Vex 0% · Mara 41% · 0:09 left", line(MatchLive(8_200, listOf(0, 412), false, null)))
        val won = ArenaRoomResult(1, ArenaRoomEnd.KNOCKOUT, listOf(0, 412), listOf(300, 200), 10)
        assertEquals("Mara wins", line(MatchLive(0, listOf(0, 412), false, won)))
        assertEquals("A tie. The match will be replayed.", line(MatchLive(0, listOf(500, 500), false, replay)))
        assertTrue(listOfNotNull(p.title, p.statusLine).plus(p.seatLines).none { Regex("P\\d").containsMatchIn(it) })

        // 2v2: no match play yet
        val two = Match.host(bracket(running2v2(8)), seatStates(bracket(running2v2(8)), emptySet()), null, text)!!
        assertNull(two.button); assertEquals("2v2 matches come in a later build", two.statusLine)
        // after a result the next match is offered; once the final is played there is no panel
        val after = live.applied(Match.played(bracket(live), first.id, 0)!!)
        assertEquals(HostMatchButton.NEXT_MATCH, Match.host(bracket(after), seatStates(bracket(after), emptySet()), null, text)!!.button)
        val final = liveDoc(running1v1(2))
        val over = final.applied(Match.played(bracket(final), "r1m0", 0)!!)
        assertNull(Match.host(bracket(over), seatStates(bracket(over), emptySet()), null, text))
    }

    @Test fun aFinishedTournamentShowsNoPanelInEitherFormat() {
        val two = running2v2(4)
        val done = two.applied(Ladder.testAdvance(two, -1, botsWin = false)!!)
        assertEquals(TourneyStatus.DONE, done.status)
        assertNull(Match.host(bracket(done), seatStates(bracket(done), emptySet()), null, text))
        assertEquals("2v2 matches come in a later build", Match.host(bracket(two), seatStates(bracket(two), emptySet()), null, text)!!.statusLine)
    }

    @Test fun theResultLineStaysUntilNextMatchIsPressed() {
        val live = liveDoc(running1v1(4, names = mapOf("p01" to "Vex", "p02" to "Mara")))
        val first = live.matches.first { it.status == MatchStatus.LIVE }
        val won = ArenaRoomResult(1, ArenaRoomEnd.KNOCKOUT, listOf(0, 412), listOf(300, 200), 10)
        val after = live.applied(Match.played(bracket(live), first.id, 1)!!)
        val kept = Match.host(bracket(after), seatStates(bracket(after), emptySet()), MatchLive(0, listOf(0, 412), false, won), text, first.id)!!
        assertEquals(HostMatchButton.NEXT_MATCH, kept.button)
        assertEquals("${Match.seats(bracket(after), first.id)!![1].name} wins", kept.statusLine)
        // pressed: no outcome kept, no line
        assertNull(Match.host(bracket(after), seatStates(bracket(after), emptySet()), null, text, first.id)!!.statusLine)
        assertNull(Match.host(bracket(after), seatStates(bracket(after), emptySet()), MatchLive(0, listOf(0, 412), false, won), text)!!.statusLine)
    }

    @Test fun theMatchWordsAreExact() {
        val h = Registration.hostText
        assertEquals("NOW: {a} against {b}", h.now); assertEquals("{name} · ready", h.seatReady)
        assertEquals("{name} · not here yet", h.seatWaiting); assertEquals("{name} · bot", h.seatBot)
        assertEquals("NEXT MATCH", h.nextMatch); assertEquals("START MATCH", h.startMatch)
        assertEquals("Starting in {n}", h.startingIn); assertEquals("{a} {pa}% · {b} {pb}% · {m}:{ss} left", h.liveLine)
        assertEquals("{name} wins", h.wins); assertEquals("A tie. The match will be replayed.", h.replayLine)
        assertEquals("2v2 matches come in a later build", h.twoVTwoLater)
        val p = Registration.phoneText
        assertEquals("YOU'RE UP", p.youreUp)
        assertEquals("Your match against {name} is next. Stay close to the booth.", p.upCalled)
        assertEquals("Your match against {name} is on.", p.upLive)
        assertEquals("Connecting to the host…", p.connecting); assertEquals("Ready. The host starts the match.", p.readyWait)
        assertEquals("Starting in {n}", p.startingIn); assertEquals("You won!", p.youWon); assertEquals("You lost.", p.youLost)
        assertEquals("A tie. The match will be replayed.", p.replayed); assertEquals("Now playing: {a} against {b}", p.nowPlaying)
    }

    private companion object {
        /** Pinned so a change to the seed derivation (Decision 8) shows up here: both phones must draw the same stage. */
        const val STAGE_SEED_R1M0 = 1299403663          // tournament seed 42 (the fixture), match r1m0
    }

    // ---- watching (phase 5) ----

    @Test fun canWatchAKnockedOutEntrant() {
        val t = running1v1(4)
        val c = called(t)
        val m = c.matches.first { it.status == MatchStatus.CALLED }
        val b = bracket(c)
        val other = c.matches.first { it.round == 1 && it.id != m.id }
        assertTrue(Match.canWatch(b, other.teamA!!))
        // played: the loser is out of the tournament but may still watch the next match
        val live = c.applied(Match.goLive(b, m.id)!!)
        val done = live.applied(Match.played(bracket(live), m.id, 0)!!)
        assertTrue(Match.canWatch(bracket(done), m.teamB!!))
    }

    @Test fun cannotWatchMyOwnCalledMatch() {
        val c = called(running1v1(4))
        val m = c.matches.first { it.status == MatchStatus.CALLED }
        assertFalse(Match.canWatch(bracket(c), m.teamA!!))
        assertFalse(Match.canWatch(bracket(c), m.teamB!!))
        assertTrue(Match.canWatch(bracket(running1v1(4)), m.teamA!!))   // nothing called: not seated
    }

    @Test fun botsAndStrangersCannotWatch() {
        val c = called(running1v1(4, bots = setOf("p03")))
        val b = bracket(c)
        assertFalse(Match.canWatch(b, "p03"))
        assertFalse(Match.canWatch(b, "stranger"))
        assertFalse(Match.canWatch(bracket(running2v2(8)), "p01"))
    }

    @Test fun seatsCarryThePortrait() {
        val t = running1v1(4)
        Match.seats(bracket(t), "r1m0")!!.forEach { assertEquals("3", it.portraitId) }
    }

    // ---- phase 6: FORFEIT, RESTART MATCH, CHANGE RESULT, the no-show clock ----

    /** [t] with its next match called, started and won by [winnerSlot]. */
    private fun playNext(t: TourneyDoc, winnerSlot: Int): TourneyDoc {
        val l = liveDoc(t)
        val id = Match.current(bracket(l))!!.id
        return l.applied(Match.played(bracket(l), id, winnerSlot)!!)
    }

    /** A tournament of [players] whose first match (side A "Mara", side B "Vex") is called; returns it and both ids. */
    private fun calledMaraVex(players: Int = 4): Triple<TourneyDoc, String, String> {
        val first = Bracket.next(running1v1(players).matches)!!
        val a = first.teamA!!; val b = first.teamB!!
        return Triple(called(running1v1(players, names = mapOf(a to "Mara", b to "Vex"))), a, b)
    }

    private fun goLive(c: TourneyDoc): TourneyDoc = c.applied(Match.goLive(bracket(c), Match.current(bracket(c))!!.id)!!)

    private fun seat(id: String, ready: Boolean = false, connected: Boolean = true, left: Long? = null, waited: Long? = null) =
        SeatState(id, ready, connected, left, waited)

    @Test fun forfeitOfACalledMatchAdvancesTheOtherSide() {
        val c = called(running1v1(4))
        val m = Match.current(bracket(c))!!
        val f = Match.forfeit(bracket(c), m.id, 0)!!
        assertNull(f.champion); assertFalse(f.reopen)
        assertEquals(2, f.matches.size)                                         // the match and the one it feeds
        val after = c.applied(f)
        val done = after.matches.first { it.id == m.id }
        assertEquals(MatchStatus.DONE, done.status); assertEquals(m.teamB, done.winner); assertEquals(MatchEnd.FORFEIT, done.how)
        val fed = after.matches.first { it.id == m.feedsMatch }
        assertEquals(m.teamB, if (m.index % 2 == 0) fed.teamA else fed.teamB)
    }

    @Test fun forfeitOfALiveMatchAdvancesTheOtherSide() {
        val l = liveDoc(running1v1(4))
        val m = Match.current(bracket(l))!!
        val after = l.applied(Match.forfeit(bracket(l), m.id, 1)!!)
        val done = after.matches.first { it.id == m.id }
        assertEquals(MatchStatus.DONE, done.status); assertEquals(m.teamA, done.winner); assertEquals(MatchEnd.FORFEIT, done.how)
        assertNull(Match.forfeit(bracket(l), m.id, 2))                         // no such slot
        assertNull(Match.forfeit(bracket(l), "nope", 0))
    }

    @Test fun forfeitOfTheFinalNamesTheChampion() {
        val c = called(running1v1(2))
        val f = Match.forfeit(bracket(c), "r1m0", 0)!!
        assertEquals(c.playerIn("r1m0", Side.B), f.champion)
        assertEquals(TourneyStatus.DONE, c.applied(f).status)
        assertEquals(MatchEnd.FORFEIT, f.matches.single().how)
    }

    @Test fun forfeitOfAPendingOrDoneMatchIsNull() {
        val t = running1v1(4)
        assertNull(Match.forfeit(bracket(t), "r1m0", 0))                       // pending
        val p = playNext(t, 0)
        val doneId = p.matches.first { it.status == MatchStatus.DONE }.id
        assertNull(Match.forfeit(bracket(p), doneId, 0))                       // done
        assertNull(Match.forfeit(bracket(p), "r2m0", 0))                       // pending, a side still unknown
    }

    @Test fun forfeitIn2v2IsNull() {
        val two = running2v2(8).let { d -> d.copy(matches = d.matches.map { if (it.id == "r1m0") it.copy(status = MatchStatus.CALLED) else it }) }
        assertNull(Match.forfeit(bracket(two), "r1m0", 0))
        assertNull(Match.restart(bracket(two), "r1m0"))
    }

    @Test fun restartSendsALiveMatchBackToCalled() {
        val l = liveDoc(running1v1(4))
        val m = Match.current(bracket(l))!!
        val r = Match.restart(bracket(l), m.id)!!
        assertEquals(listOf(m.copy(status = MatchStatus.CALLED)), r.matches); assertNull(r.champion); assertFalse(r.reopen)
        assertEquals(called(running1v1(4)).matches, l.applied(r).matches)    // nothing advanced
    }

    @Test fun restartOfACalledMatchIsNull() {
        val c = called(running1v1(4))
        assertNull(Match.restart(bracket(c), Match.current(bracket(c))!!.id))
        assertNull(Match.restart(bracket(running1v1(4)), "r1m0"))              // pending
        assertNull(Match.restart(bracket(c), "nope"))
    }

    @Test fun correctToTheOtherWinnerSwapsTheFedSide() {
        val t = playNext(running1v1(4), 0)                                      // r1m0: side A won
        val m = t.matches.first { it.id == "r1m0" }
        assertTrue(Match.correctable(bracket(t), "r1m0"))
        val c = Match.correct(bracket(t), "r1m0", 1)!!
        assertNull(c.champion); assertFalse(c.reopen); assertEquals(2, c.matches.size)
        val after = t.applied(c)
        val fixed = after.matches.first { it.id == "r1m0" }
        assertEquals(MatchStatus.DONE, fixed.status); assertEquals(m.teamB, fixed.winner); assertEquals(MatchEnd.PLAYED, fixed.how)
        assertEquals(m.teamB, after.matches.first { it.id == "r2m0" }.teamA)
        // a forfeit corrected by staff is written as played
        val f = called(running1v1(4)).let { it.applied(Match.forfeit(bracket(it), "r1m0", 0)!!) }
        assertEquals(MatchEnd.PLAYED, Match.correct(bracket(f), "r1m0", 0)!!.matches.first { it.id == "r1m0" }.how)
    }

    @Test fun correctingAMatchWhoseFedMatchIsCalledUncallsIt() {
        val t = called(playNext(playNext(running1v1(4), 0), 0))                // the final is called
        assertEquals(MatchStatus.CALLED, t.matches.first { it.id == "r2m0" }.status)
        val m = t.matches.first { it.id == "r1m1" }
        assertTrue(Match.correctable(bracket(t), "r1m1"))
        val after = t.applied(Match.correct(bracket(t), "r1m1", 1)!!)
        val final = after.matches.first { it.id == "r2m0" }
        assertEquals(MatchStatus.PENDING, final.status); assertEquals(m.teamB, final.teamB)
        assertNull(Match.current(bracket(after)))                               // staff press NEXT MATCH again
        // PLAY AGAIN uncalls it too, and takes the old winner out of it
        val again = t.applied(Match.correct(bracket(t), "r1m1", null)!!)
        assertEquals(MatchStatus.PENDING, again.matches.first { it.id == "r2m0" }.status)
        assertNull(again.matches.first { it.id == "r2m0" }.teamB)
    }

    @Test fun correctingAMatchWhoseFedMatchStartedIsNull() {
        val live = liveDoc(playNext(playNext(running1v1(4), 0), 0))            // the final is live
        assertFalse(Match.correctable(bracket(live), "r1m0"))
        assertNull(Match.correct(bracket(live), "r1m0", 1)); assertNull(Match.correct(bracket(live), "r1m0", null))
        val done = live.applied(Match.played(bracket(live), "r2m0", 0)!!)    // the final is done
        assertFalse(Match.correctable(bracket(done), "r1m0"))
        assertNull(Match.correct(bracket(done), "r1m0", 1))
        assertTrue(Match.correctable(bracket(done), "r2m0"))                    // the final itself still can be
        assertFalse(Match.correctable(bracket(running2v2(4).let { it.applied(Ladder.testAdvance(it, 1, false)!!) }), "r1m0")) // 2v2
    }

    @Test fun playAgainSetsPendingAndClearsTheFedSide() {
        val t = playNext(running1v1(4), 0)
        val m = t.matches.first { it.id == "r1m0" }
        val c = Match.correct(bracket(t), "r1m0", null)!!
        assertNull(c.champion); assertFalse(c.reopen)
        val after = t.applied(c)
        assertEquals(m.copy(status = MatchStatus.PENDING, winner = null, how = null), after.matches.first { it.id == "r1m0" })
        assertNull(after.matches.first { it.id == "r2m0" }.teamA)
    }

    @Test fun playAgainIsCalledFirstByNext() {
        val t = playNext(playNext(running1v1(4), 0), 1)                        // both round-1 matches done
        val after = t.applied(Match.correct(bracket(t), "r1m0", null)!!)
        assertEquals(listOf("r1m0"), Match.call(bracket(after))!!.matches.map { it.id })
    }

    @Test fun correctTheFinalChangesTheChampion() {
        val t = playNext(running1v1(2), 0)
        assertEquals(TourneyStatus.DONE, t.status)
        val b = t.playerIn("r1m0", Side.B)
        val c = Match.correct(bracket(t), "r1m0", 1)!!
        assertEquals(b, c.champion); assertFalse(c.reopen)
        val after = t.applied(c)
        assertEquals(TourneyStatus.DONE, after.status); assertEquals(b, after.champion)
        assertEquals(b, Bracket.champion(after.matches))
    }

    @Test fun playAgainOnTheFinalReopensTheTournament() {
        val t = playNext(running1v1(2), 0)
        val c = Match.correct(bracket(t), "r1m0", null)!!
        assertTrue(c.reopen); assertNull(c.champion)
        val after = t.applied(c)
        assertEquals(TourneyStatus.RUNNING, after.status); assertNull(after.champion)
        assertEquals(MatchStatus.PENDING, after.matches.single().status)
        assertEquals(HostMatchButton.NEXT_MATCH, Match.host(bracket(after), emptyList(), null, text)!!.button)
    }

    @Test fun correctingToTheSameWinnerIsNull() {
        val t = playNext(running1v1(4), 0)
        assertNull(Match.correct(bracket(t), "r1m0", 0))                       // side A already won
        assertNull(Match.correct(bracket(t), "r1m0", 2))                       // no such slot
        assertNull(Match.correct(bracket(t), "r1m1", 0))                       // not done
        assertNull(Match.correct(bracket(t), "nope", null))
        assertFalse(Match.correctable(bracket(t), "r1m1"))
    }

    @Test fun panelOffersForfeitForBothSeatsFromTheCall() {
        val (c, a, b) = calledMaraVex()
        val p = Match.host(bracket(c), seatStates(bracket(c), emptySet()), null, text)!!
        assertEquals(listOf(
            ForfeitOffer(0, "FORFEIT Mara", "Mara forfeits?", "Vex goes through to the next round.", false),
            ForfeitOffer(1, "FORFEIT Vex", "Vex forfeits?", "Mara goes through to the next round.", false),
        ), p.forfeit)
        assertFalse(p.restart); assertFalse(p.locked)
        val l = goLive(c)
        assertEquals(2, Match.host(bracket(l), seatStates(bracket(l), setOf(a, b)), null, text)!!.forfeit.size)  // live too
        assertEquals(emptyList(), Match.host(bracket(running1v1(4)), emptyList(), null, text)!!.forfeit)         // nothing called
    }

    @Test fun panelCountsTheNoShowClockDown() {
        val (c, a, b) = calledMaraVex()
        val p = Match.host(bracket(c), listOf(seat(a, left = 42_000, waited = 18_000), seat(b, ready = true)), null, text)!!
        assertEquals(listOf("Mara: not here yet · 0:42", "Vex · ready"), p.seatLines)
        assertEquals(listOf(false, false), p.forfeit.map { it.highlighted })
        // rounds up, as the live clock does
        assertEquals("Mara: not here yet · 0:42", Match.host(bracket(c), listOf(seat(a, left = 41_001), seat(b)), null, text)!!.seatLines[0])
        assertEquals("Mara: not here yet · 1:00", Match.host(bracket(c), listOf(seat(a, left = Match.NO_SHOW_MS), seat(b)), null, text)!!.seatLines[0])
        assertEquals(60_000L, Match.NO_SHOW_MS)
        // no clock (a seat the engine has no clock for): the plain waiting line
        assertEquals("Mara · not here yet", Match.host(bracket(c), listOf(seat(a), seat(b)), null, text)!!.seatLines[0])
    }

    @Test fun panelHighlightsForfeitWhenTheClockRunsOut() {
        val (c, a, b) = calledMaraVex()
        val p = Match.host(bracket(c), listOf(seat(a, left = 0, waited = 60_000), seat(b, ready = true)), null, text)!!
        assertEquals("Mara: not here yet · 1:00 waited", p.seatLines[0])
        assertEquals(listOf(true, false), p.forfeit.map { it.highlighted })
        assertEquals("Vex goes through to the next round.", p.forfeit[0].message)
        // the final: the other side wins the tournament
        val (f, fa, fb) = calledMaraVex(players = 2)
        val q = Match.host(bracket(f), listOf(seat(fa, left = 0, waited = 61_500), seat(fb, ready = true)), null, text)!!
        assertEquals("Mara: not here yet · 1:02 waited", q.seatLines[0])
        assertEquals("Vex wins the tournament.", q.forfeit[0].message)
        assertEquals("Mara wins the tournament.", q.forfeit[1].message)
        // a ready seat is never highlighted, whatever its clock says
        assertFalse(Match.host(bracket(c), listOf(seat(a, ready = true, left = 0, waited = 60_000), seat(b)), null, text)!!.forfeit[0].highlighted)
    }

    @Test fun panelShowsConnectionLost() {
        val (c, a, b) = calledMaraVex()
        val l = goLive(c)
        val p = Match.host(bracket(l), listOf(seat(a, ready = true, connected = false), seat(b, ready = true)), null, text)!!
        assertEquals(listOf("Mara: connection lost", "Vex · ready"), p.seatLines)
        assertEquals("Mara: connection lost",
            Match.host(bracket(c), listOf(seat(a, connected = false, left = 30_000, waited = 30_000), seat(b)), null, text)!!.seatLines[0])
    }

    @Test fun panelOffersRestartWhileLiveOrCountdown() {
        val (c, a, b) = calledMaraVex()
        assertFalse(Match.host(bracket(c), seatStates(bracket(c), setOf(a, b)), null, text)!!.restart)
        val l = goLive(c)
        val seats = seatStates(bracket(l), setOf(a, b))
        assertTrue(Match.host(bracket(l), seats, MatchLive(2_400, listOf(1000, 1000), true, null), text)!!.restart)
        assertTrue(Match.host(bracket(l), seats, MatchLive(60_000, listOf(800, 900), false, null), text)!!.restart)
        assertTrue(Match.host(bracket(l), seats, null, text)!!.restart)
    }

    @Test fun panelShowsTheRestartedLineUntilStart() {
        val (c, a, b) = calledMaraVex()
        val s = seatStates(bracket(c), setOf(a, b))
        val p = Match.host(bracket(c), s, null, text, restarted = true)!!
        assertEquals("This match starts again from the beginning.", p.statusLine)
        assertEquals(HostMatchButton.START_MATCH, p.button)
        assertNull(Match.host(bracket(c), s, null, text)!!.statusLine)
        val l = goLive(c)                                                       // START MATCH pressed: the live lines
        assertEquals("Starting in 3", Match.host(bracket(l), s, MatchLive(2_400, listOf(1000, 1000), true, null), text, restarted = true)!!.statusLine)
    }

    @Test fun panelLocksWhileSaving() {
        val (c, a, b) = calledMaraVex()
        val s = seatStates(bracket(c), setOf(a, b))
        val p = Match.host(bracket(c), s, null, text, saving = SavingState.SAVING)!!
        assertEquals("Saving the result…", p.statusLine); assertTrue(p.locked)
        val still = Match.host(bracket(c), s, null, text, saving = SavingState.STILL_SAVING)!!
        assertEquals("Still saving. Keep the iPad on; the result is kept.", still.statusLine); assertTrue(still.locked)
        assertFalse(Match.host(bracket(c), s, null, text)!!.locked)
        val n = Match.host(bracket(running1v1(4)), emptyList(), null, text, saving = SavingState.SAVING)!!
        assertEquals(HostMatchButton.NEXT_MATCH, n.button); assertTrue(n.locked); assertEquals("Saving the result…", n.statusLine)
        val l = goLive(c)
        val won = ArenaRoomResult(1, ArenaRoomEnd.KNOCKOUT, listOf(0, 412), listOf(300, 200), 10)
        assertEquals("Saving the result…", Match.host(bracket(l), s, MatchLive(0, listOf(0, 412), false, won), text, saving = SavingState.SAVING)!!.statusLine)
    }

    @Test fun panelOffersChangeResultForTheMatchJustPlayed() {
        val t = playNext(running1v1(4), 0)
        assertEquals("r1m0", Match.host(bracket(t), emptyList(), null, text, "r1m0")!!.changeResult)
        assertNull(Match.host(bracket(t), emptyList(), null, text)!!.changeResult)            // no match just played
        val c = called(t)                                                                      // NEXT MATCH: r1m1 called
        assertEquals("r1m0", Match.host(bracket(c), seatStates(bracket(c), emptySet()), null, text, "r1m0")!!.changeResult)
        val l = liveDoc(playNext(t, 0))                                                        // the final it fed is live
        assertNull(Match.host(bracket(l), seatStates(bracket(l), emptySet()), null, text, "r1m1")!!.changeResult)
        assertNull(Match.host(bracket(l), seatStates(bracket(l), emptySet()), null, text, "r1m0")!!.changeResult)
    }

    @Test fun forfeitResultLine() {
        val (c, a, b) = calledMaraVex()
        val l = goLive(c)
        val id = Match.current(bracket(l))!!.id
        val f = ArenaRoomResult(1, ArenaRoomEnd.FORFEIT, listOf(1000, 1000), listOf(0, 0), 5)
        val s = seatStates(bracket(l), setOf(a, b))
        assertEquals("Vex wins by forfeit", Match.host(bracket(l), s, MatchLive(0, listOf(1000, 1000), false, f), text)!!.statusLine)
        val done = l.applied(Match.forfeit(bracket(l), id, 0)!!)
        val kept = Match.host(bracket(done), emptyList(), MatchLive(0, listOf(1000, 1000), false, f), text, id)!!
        assertEquals(HostMatchButton.NEXT_MATCH, kept.button); assertEquals("Vex wins by forfeit", kept.statusLine)
        assertEquals(id, kept.changeResult)
    }

    @Test fun correctionSheetOptions() {
        val (c, _, _) = calledMaraVex()
        val l = goLive(c)
        val id = Match.current(bracket(l))!!.id
        val t = l.applied(Match.played(bracket(l), id, 0)!!)
        val s = Match.correctionSheet(bracket(t), id, text)!!
        assertEquals("Change Mara against Vex", s.title)
        assertEquals(listOf(
            CorrectionOption(0, "Mara WINS", "Change the result?", "Mara goes through instead.", current = true),
            CorrectionOption(1, "Vex WINS", "Change the result?", "Vex goes through instead.", current = false),
            CorrectionOption(null, "PLAY AGAIN", "Change the result?", "The match is played again.", current = false),
        ), s.options)
        assertNull(Match.correctionSheet(bracket(l), id, text))                // live: nothing to correct
        assertNull(Match.correctionSheet(bracket(t), "nope", text))
    }

    /** Final review M10 (controller ruling): on the final the confirmation says who wins the tournament instead. */
    @Test fun theFinalsCorrectionSaysWhoWinsTheTournament() {
        assertEquals("{name} wins the tournament instead.", text.changeConfirmFinalWins)
        val t = playNext(playNext(playNext(running1v1(4), 0), 0), 1)             // the final: side B won
        val final = t.matches.first { it.feedsMatch == null }
        val seats = Match.seats(bracket(t), final.id)!!
        val s = Match.correctionSheet(bracket(t), final.id, text)!!
        assertEquals(listOf("${seats[0].name} wins the tournament instead.", "${seats[1].name} wins the tournament instead.",
            "The match is played again."), s.options.map { it.confirmMessage })
        // any other match still says "goes through instead"
        val r1 = t.matches.first { it.id == "r1m0" }
        assertTrue(Match.correctionSheet(bracket(t.copy(matches = t.matches.map {
            if (it.id == final.id) it.copy(status = MatchStatus.PENDING, winner = null, how = null) else it
        }, champion = null, status = TourneyStatus.RUNNING)), r1.id, text)!!.options.first().confirmMessage.endsWith("goes through instead."))
    }

    /** Task 1 review ruling 1: the option of the current winner is marked (the screen greys it); choosing it changes nothing. */
    @Test fun theCurrentWinnersOptionIsMarked() {
        val t = playNext(running1v1(4), 1)                                      // r1m0: side B won
        val s = Match.correctionSheet(bracket(t), "r1m0", text)!!
        assertEquals(listOf(false, true, false), s.options.map { it.current })
        assertNull(Match.correct(bracket(t), "r1m0", 1))
    }

    /** Task 1 review ruling 2: START MATCH needs every person ready and connected. */
    @Test fun startMatchNeedsEveryPersonReadyAndConnected() {
        val (c, a, b) = calledMaraVex()
        val dropped = Match.host(bracket(c), listOf(seat(a, ready = true, connected = false), seat(b, ready = true)), null, text)!!
        assertEquals(HostMatchButton.START_MATCH_WAITING, dropped.button)
        val back = Match.host(bracket(c), listOf(seat(a, ready = true), seat(b, ready = true)), null, text)!!
        assertEquals(HostMatchButton.START_MATCH, back.button)
    }

    /**
     * Phase 6 Task 2 (Decision 2): a staff FORFEIT confirmed while the automatic result was being written overwrites it
     * with `how: forfeit`, through the correction rule; the same winner changes only `how`, and the fed match keeps its side.
     */
    @Test fun aStaffForfeitOverwritesAWrittenResult() {
        val t = playNext(running1v1(4), 1)                                      // r1m0: side B won (played)
        val m = t.matches.first { it.id == "r1m0" }
        val other = Match.correct(bracket(t), "r1m0", 0, MatchEnd.FORFEIT)!!
        val fixed = other.matches.first { it.id == "r1m0" }
        assertEquals(m.teamA, fixed.winner); assertEquals(MatchEnd.FORFEIT, fixed.how)
        assertEquals(m.teamA, t.applied(other).matches.first { it.id == "r2m0" }.teamA)
        val same = Match.correct(bracket(t), "r1m0", 1, MatchEnd.FORFEIT)!!
        assertEquals(listOf("r1m0"), same.matches.map { it.id })
        assertEquals(MatchEnd.FORFEIT, same.matches.single().how); assertEquals(m.teamB, same.matches.single().winner)
        // once written as a forfeit, the same forfeit again changes nothing
        assertNull(Match.correct(bracket(t.applied(same)), "r1m0", 1, MatchEnd.FORFEIT))
    }

    /**
     * Fix round 1, Critical 1: in the final B knocked A out and staff confirm "A forfeits" as that result lands. The overwrite
     * keeps B as winner and changes only `how`; it still names the champion, so the host's finished-tournament write
     * guard takes it (a change of the final always carries the champion).
     */
    @Test fun aStaffForfeitOverTheFinalsOwnResultKeepsTheChampion() {
        val t = playNext(playNext(playNext(running1v1(4), 0), 0), 1)             // r1m0, r1m1, then the final: side B won
        val final = t.matches.first { it.feedsMatch == null }
        assertEquals(MatchStatus.DONE, final.status)
        val c = Match.correct(bracket(t), final.id, 1, MatchEnd.FORFEIT)!!
        assertEquals(final.teamB, c.champion)
        assertEquals(MatchEnd.FORFEIT, c.matches.single().how)
        assertFalse(c.reopen)
    }

    @Test fun thePhase6WordsAreExact() {
        val h = Registration.hostText
        assertEquals("{name}: not here yet · {m}:{ss}", h.seatNoShow)
        assertEquals("{name}: not here yet · {m}:{ss} waited", h.seatWaited)
        assertEquals("{name}: connection lost", h.seatLost)
        assertEquals("FORFEIT {name}", h.forfeitButton); assertEquals("{name} forfeits?", h.forfeitTitle)
        assertEquals("{other} goes through to the next round.", h.forfeitMessage)
        assertEquals("{other} wins the tournament.", h.forfeitFinalMessage)
        assertEquals("FORFEIT", h.forfeitConfirm); assertEquals("KEEP WAITING", h.forfeitKeep)
        assertEquals("RESTART MATCH", h.restart); assertEquals("Restart this match?", h.restartTitle)
        assertEquals("Both heroes start again at full health.", h.restartMessage)
        assertEquals("RESTART", h.restartConfirm); assertEquals("KEEP PLAYING", h.restartKeep)
        assertEquals("This match starts again from the beginning.", h.restartedLine)
        assertEquals("Saving the result…", h.saving)
        assertEquals("Still saving. Keep the iPad on; the result is kept.", h.stillSaving)
        assertEquals("{name} wins by forfeit", h.winsByForfeit)
        assertEquals("CHANGE RESULT", h.changeResult); assertEquals("Change {a} against {b}", h.changeTitle)
        assertEquals("{name} WINS", h.changeWins); assertEquals("PLAY AGAIN", h.changeAgain)
        assertEquals("Change the result?", h.changeConfirmTitle)
        assertEquals("{name} goes through instead.", h.changeConfirmWins); assertEquals("The match is played again.", h.changeConfirmAgain)
        assertEquals("CHANGE", h.changeConfirm); assertEquals("KEEP RESULT", h.changeKeep)
        assertEquals("A TOURNAMENT IS RUNNING", h.resumeTitle)
        assertEquals("{format} · {n} players · round {r} of {rounds}", h.resumeLine)
        assertEquals("Next: {a} against {b}", h.resumeNext)
        assertEquals("{a} against {b} was playing and will start again.", h.resumeInterrupted)
        assertEquals("RESUME", h.resume); assertEquals("Resuming…", h.resuming)
        val p = Registration.phoneText
        assertEquals("You win: {name} forfeited.", p.youWonForfeit)
        assertEquals("This match went to {name} by forfeit.", p.youLostForfeit)
        assertEquals("{a} beat {b} by forfeit", p.beatByForfeit)
        assertEquals("The booth changed your last result: {a} beat {b}.", p.resultChanged)
        assertEquals("The booth will replay your last match.", p.resultReplay)
    }
}
