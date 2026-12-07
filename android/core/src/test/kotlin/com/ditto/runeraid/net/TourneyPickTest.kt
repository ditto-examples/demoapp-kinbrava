package com.ditto.runeraid.net

import com.ditto.runeraid.tournament.TourneyEntryDoc
import com.ditto.runeraid.tournament.TourneyStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The phone lobby's selection and the `--es tourney register` target ([TourneyPick]), whether an entry already carries a
 * hero ([carries]), and the phone's own writes not yet read back ([PendingEntries]). Swift twin: `TourneyPickTests` and
 * `TourneyPendingTests` in RRFormat, same vectors.
 */
class TourneyPickTest {
    private val none = emptySet<String>()

    /** Every automatic entry write goes through [TourneyPick.writable]: only a tournament still in registration. Swift twin, same vectors. */
    @Test fun writableLeavesStartedTournamentsAlone() {
        val stages = mapOf("a" to TourneyStatus.REGISTRATION, "b" to TourneyStatus.RUNNING, "c" to TourneyStatus.DONE,
            "d" to TourneyStatus.CANCELLED)
        assertEquals(listOf("a"), TourneyPick.writable(listOf("a", "b", "c", "d", "unknown")) { stages[it] })
        assertEquals(listOf("a"), TourneyPick.writable(listOf("a")) { stages[it] })
        assertEquals(emptyList(), TourneyPick.writable(emptyList()) { stages[it] })
    }

    /** fix4 #3: a phone demoted to solo in "A" kept the full-team line in the next tournament "B". Swift twin, same vectors. */
    @Test fun aNoticeStaysWithTheTournamentItWasSaidUnder() {
        val line = "That team is already full. You're registered solo."
        // Still A, still listed: kept.
        assertEquals(line, TourneyPick.notice(line, shownFor = "A", selected = "A", listed = listOf("A")))
        // The host cancelled A (nothing listed, A stays selected for its closed line): the notice goes.
        assertNull(TourneyPick.notice(line, shownFor = "A", selected = "A", listed = emptyList()))
        // The host opened B: B is selected, the line was said under A, so it goes.
        assertNull(TourneyPick.notice(line, shownFor = "A", selected = "B", listed = listOf("B")))
        assertNull(TourneyPick.notice(line, shownFor = "A", selected = "B", listed = listOf("B", "A")))
        // A closed tournament's line said under the newest, now selected: kept.
        assertEquals("This tournament was cancelled.",
            TourneyPick.notice("This tournament was cancelled.", shownFor = "B", selected = "B", listed = listOf("B")))
        // Nothing to show, or nothing selected.
        assertNull(TourneyPick.notice(null, shownFor = "A", selected = "A", listed = listOf("A")))
        assertNull(TourneyPick.notice(line, shownFor = null, selected = null, listed = emptyList()))
    }

    @Test fun theNewestIsSelectedUntilThePlayerPicks() {
        assertEquals("B", TourneyPick.selected(picked = null, listed = listOf("B", "A"), done = none))
        assertEquals("A", TourneyPick.selected(picked = "A", listed = listOf("B", "A"), done = none))
        assertNull(TourneyPick.selected(picked = null, listed = emptyList(), done = none))
    }

    @Test fun aFinishedTournamentNeverKeepsAPhoneOffANewerOne() {
        assertEquals("New", TourneyPick.selected(null, listOf("New", "Old"), setOf("Old"), setOf("Old")))
        assertEquals("Old", TourneyPick.selected(null, listOf("New", "Old"), setOf("Old"), emptySet()))
        assertEquals("Old", TourneyPick.selected("Old", listOf("New", "Old"), setOf("Old"), setOf("Old")))
    }

    @Test fun aRegisteredPhoneStaysOnItsOwnTournamentWhenANewerOneOpens() {
        // "Old" is mine; "New" opened later on the mesh (another host): with nothing picked, mine stays selected.
        assertEquals("Old", TourneyPick.selected(picked = null, listed = listOf("New", "Old"), mine = setOf("Old"), done = none))
        // In two: the newest of mine.
        assertEquals("B", TourneyPick.selected(picked = null, listed = listOf("C", "B", "A"), mine = setOf("A", "B"), done = none))
        // A tap still wins; a pick that left the list falls back to mine, then the newest.
        assertEquals("New", TourneyPick.selected(picked = "New", listed = listOf("New", "Old"), mine = setOf("Old"), done = none))
        assertEquals("Old", TourneyPick.selected(picked = "Gone", listed = listOf("New", "Old"), mine = setOf("Old"), done = none))
        // Mine but no longer listed counts for nothing.
        assertEquals("New", TourneyPick.selected(picked = null, listed = listOf("New"), mine = setOf("Old"), done = none))
    }

    @Test fun aPickThatLeavesTheListMovesToTheNewest() {
        assertEquals("B", TourneyPick.selected(picked = "C", listed = listOf("B", "A"), done = none))
        // Nothing listed: the last pick stays, so its closed line ("This tournament was cancelled.") still shows.
        assertEquals("C", TourneyPick.selected(picked = "C", listed = emptyList(), done = none))
    }

    /**
     * D1 (Task 10): the running 2v2 "Can" was cancelled while this host's finished 1v1 "Old" stayed listed (24 h); the
     * phone jumped to Old's ladder without "This tournament was cancelled.". A selected tournament that leaves the lobby
     * closed stays selected, with its line, as under an empty lobby in phase 2. Swift twin, same vectors.
     */
    @Test fun aCancelledPickStaysSelectedWhileAnotherIsListed() {
        // The look that cancels it: kept, whatever else is listed.
        assertEquals("Can", TourneyPick.kept(picked = null, left = "Can", closed = setOf("Can"), before = listOf("Can", "Old"), listed = listOf("Old"), mineRunning = emptySet()))
        assertEquals("Can", TourneyPick.kept(picked = "Can", left = "Can", closed = setOf("Can"), before = listOf("Can", "Old"), listed = listOf("Old"), mineRunning = emptySet()))
        // Phase 2: nothing else listed.
        assertEquals("C", TourneyPick.kept(picked = null, left = "C", closed = setOf("C"), before = listOf("C"), listed = emptyList(), mineRunning = emptySet()))
        // Later looks with the same lobby: still kept, and selected over the finished one of mine.
        assertEquals("Can", TourneyPick.kept(picked = "Can", left = null, closed = setOf("Can"), before = listOf("Old"), listed = listOf("Old"), mineRunning = emptySet()))
        assertEquals("Can", TourneyPick.selected("Can", listOf("Old"), mine = setOf("Old"), done = setOf("Old"), closed = setOf("Can")))
        assertEquals("C", TourneyPick.selected("C", listOf("B", "A"), done = none, closed = setOf("C")))
    }

    /** A kept closed pick is let go once a tournament the lobby didn't list before appears (phase 2's rule). Swift twin, same vectors. */
    @Test fun aKeptClosedPickGoesWhenANewTournamentIsListed() {
        // The host opens a new registration: the newest is selected, never the finished one of mine.
        assertNull(TourneyPick.kept(picked = "Can", left = null, closed = setOf("Can"), before = listOf("Old"), listed = listOf("New", "Old"), mineRunning = emptySet()))
        assertEquals("New", TourneyPick.selected(null, listOf("New", "Old"), mine = setOf("Old"), done = setOf("Old"), closed = none))
        // Phase 2: under the empty lobby, the first tournament listed again.
        assertNull(TourneyPick.kept(picked = "C", left = null, closed = setOf("C"), before = emptyList(), listed = listOf("N"), mineRunning = emptySet()))
        // Cancelled and a new one listed in the same look: not kept (the line is said under the newest, as before).
        assertNull(TourneyPick.kept(picked = null, left = "Can", closed = setOf("Can"), before = listOf("Can"), listed = listOf("New"), mineRunning = emptySet()))
        // A tap on another card replaces it.
        assertEquals("Old", TourneyPick.kept(picked = "Old", left = null, closed = emptySet(), before = listOf("Old"), listed = listOf("Old"), mineRunning = emptySet()))
    }

    /**
     * D1 M2 (phase 4 Task 3): an entrant of the running "a" looked at another host's registration "b", which was
     * cancelled: the kept pick is let go, so the phone goes back to its own running tournament (a called match must be
     * on screen). A listed pick (a tap on another card) is never let go. Swift twin, same vectors.
     */
    @Test fun keptLetsGoForMyRunningTournament() {
        assertNull(TourneyPick.kept(picked = "b", left = "b", closed = setOf("b"), before = listOf("a", "b"), listed = listOf("a"), mineRunning = setOf("a")))
        assertNull(TourneyPick.kept(picked = "b", left = null, closed = setOf("b"), before = listOf("a"), listed = listOf("a"), mineRunning = setOf("a")))
        assertNull(TourneyPick.kept(picked = null, left = "b", closed = setOf("b"), before = listOf("a", "b"), listed = listOf("a"), mineRunning = setOf("a")))
        assertEquals("a", TourneyPick.selected(null, listOf("a"), mine = setOf("a"), done = none))
        assertEquals("c", TourneyPick.kept(picked = "c", left = null, closed = emptySet(), before = listOf("a", "c"), listed = listOf("a", "c"), mineRunning = setOf("a")))
    }

    /** Swift twin, same vectors. */
    @Test fun keptKeepsWhenMyRunningIsThePick() {
        assertEquals("b", TourneyPick.kept(picked = "b", left = "b", closed = setOf("b"), before = listOf("a", "b"), listed = listOf("a"), mineRunning = setOf("b")))
        assertEquals("b", TourneyPick.kept(picked = "b", left = null, closed = setOf("b"), before = listOf("a"), listed = listOf("a"), mineRunning = setOf("b")))
    }

    /**
     * Phase 4: after the D1 M2 release, my RUNNING tournament wins over a newer registration I am also in (a called
     * match must be on screen); a tapped card still wins. Swift twin, same vectors.
     */
    @Test fun selectedPrefersMyRunningOverANewerRegistration() {
        assertEquals("run", TourneyPick.selected(null, listOf("reg", "run"), mine = setOf("reg", "run"), done = none, running = setOf("run")))
        assertEquals("reg", TourneyPick.selected(null, listOf("reg", "run"), mine = setOf("reg", "run"), done = none))
        assertEquals("reg", TourneyPick.selected("reg", listOf("reg", "run"), mine = setOf("reg", "run"), done = none, running = setOf("run")))
        assertEquals("reg", TourneyPick.selected(null, listOf("reg", "run"), mine = setOf("reg"), done = none, running = setOf("run")))
    }

    /** Task 3 review minor 4: a DONE tournament of mine is not "running" (only listed, mine and running). Swift twin. */
    @Test fun aDoneTournamentOfMineStaysOutOfMineRunning() {
        val items = listOf(Triple("a", true, TourneyStatus.RUNNING), Triple("b", true, TourneyStatus.DONE),
            Triple("c", false, TourneyStatus.RUNNING), Triple("d", true, TourneyStatus.REGISTRATION),
            Triple("e", true, TourneyStatus.CANCELLED))
        assertEquals(setOf("a"), TourneyPick.mineRunning(items))
        assertTrue(TourneyPick.mineRunning(listOf(Triple("b", true, TourneyStatus.DONE))).isEmpty())
    }

    /** No running tournament of mine: as before (D1). Swift twin, same vectors. */
    @Test fun keptUnchangedWithNoRunning() {
        assertEquals("b", TourneyPick.kept(picked = "b", left = "b", closed = setOf("b"), before = listOf("a", "b"), listed = listOf("a"), mineRunning = emptySet()))
        assertEquals("b", TourneyPick.kept(picked = "b", left = null, closed = setOf("b"), before = listOf("a"), listed = listOf("a"), mineRunning = emptySet()))
        assertEquals("b", TourneyPick.kept(picked = null, left = "b", closed = setOf("b"), before = listOf("a", "b"), listed = listOf("a"), mineRunning = emptySet()))
        assertNull(TourneyPick.kept(picked = "b", left = null, closed = setOf("b"), before = listOf("a"), listed = listOf("n", "a"), mineRunning = emptySet()))
    }

    /** A pick that left without a closed line (its host gone) is not kept while another is listed. Swift twin, same vectors. */
    @Test fun aPickWhoseHostWentIsNotKept() {
        assertNull(TourneyPick.kept(picked = "A", left = "A", closed = emptySet(), before = listOf("A", "B"), listed = listOf("B"), mineRunning = emptySet()))
        assertNull(TourneyPick.kept(picked = null, left = "A", closed = emptySet(), before = listOf("A", "B"), listed = listOf("B"), mineRunning = emptySet()))
        // Under an empty lobby the pick stays as it was (phase 2), with no line.
        assertEquals("A", TourneyPick.kept(picked = "A", left = "A", closed = emptySet(), before = listOf("A"), listed = emptyList(), mineRunning = emptySet()))
        // Nothing picked, nothing left, a listed pick: unchanged.
        assertNull(TourneyPick.kept(picked = null, left = null, closed = emptySet(), before = listOf("B"), listed = listOf("B"), mineRunning = emptySet()))
        assertEquals("B", TourneyPick.kept(picked = "B", left = null, closed = emptySet(), before = emptyList(), listed = listOf("B"), mineRunning = emptySet()))
    }

    @Test fun aTournamentThatLeftIsNamedOnce() {
        assertEquals("C", TourneyPick.left(previous = "C", before = listOf("C", "B"), listed = listOf("B")))
        assertNull(TourneyPick.left(previous = "B", before = listOf("C", "B"), listed = listOf("B")))
        assertNull(TourneyPick.left(previous = null, before = emptyList(), listed = emptyList()))
        assertEquals("C", TourneyPick.left(previous = "C", before = listOf("C"), listed = emptyList()))
    }

    @Test fun aCarriedClosedPickDoesNotAnnounceItselfAgain() {
        // "C" was cancelled and left the lobby earlier; it stayed picked under the empty lobby. A new tournament "N"
        // appears: "C" was not in the lobby before this look, so nothing is said about it under N's card.
        assertNull(TourneyPick.left(previous = "C", before = emptyList(), listed = listOf("N")))
        assertNull(TourneyPick.left(previous = "C", before = emptyList(), listed = emptyList()))
    }

    @Test fun theLaunchSwitchTakesTheNewestJoinable() {
        assertEquals("old", TourneyPick.launchTarget(listOf("new" to false, "old" to true)))
        assertEquals("new", TourneyPick.launchTarget(listOf("new" to true, "old" to true)))
        assertNull(TourneyPick.launchTarget(listOf("new" to false)))
        assertNull(TourneyPick.launchTarget(emptyList()))
    }

    @Test fun anEntryCarriesAHeroWhenEveryHeroFieldMatches() {
        val e = entry(name = "Vex").copy(heroId = "h1")
        assertTrue(e.carries(heroId = "h1", name = "Vex", heroClass = "mage", portraitId = 4))
        assertFalse(e.carries(heroId = "h2", name = "Vex", heroClass = "mage", portraitId = 4))
        assertFalse(e.carries(heroId = "h1", name = "Mara", heroClass = "mage", portraitId = 4))   // renamed in the spellbook
        assertFalse(e.carries(heroId = "h1", name = "Vex", heroClass = "cleric", portraitId = 4))
        assertFalse(e.carries(heroId = "h1", name = "Vex", heroClass = "mage", portraitId = 5))
    }

    // ---- PendingEntries (Swift TourneyPendingTests) ----

    @Test fun aWriteNotYetReadBackIsTheBaseForTheNext() {
        val p = PendingEntries()
        val registered = entry()
        p.wrote(registered)
        assertTrue(p.inFlight("T"))
        // The hero changes before the REGISTER comes back: the next write builds on it, so the place is kept.
        assertEquals(registered, p.previous("T", readBack = null))
        assertNull(p.previous("U", readBack = null))
    }

    @Test fun readingBackTheSameEntrySettlesIt() {
        val p = PendingEntries()
        val registered = entry()
        p.wrote(registered)
        p.readBack("T", entry(name = "Old"))     // an older document: still waiting
        assertTrue(p.inFlight("T"))
        p.readBack("T", registered)
        assertFalse(p.inFlight("T"))
        assertEquals(entry(name = "Read"), p.previous("T", readBack = entry(name = "Read")))
    }

    @Test fun aDroppedWriteClearsOnlyItself() {
        val p = PendingEntries()
        val first = entry(name = "Vex")
        val second = entry(name = "Mara")
        p.wrote(first)
        p.wrote(second)
        p.dropped(first)                         // the older write's failure doesn't clear the newer one
        assertEquals(second, p.previous("T", readBack = null))
        p.dropped(second)
        assertFalse(p.inFlight("T"))
    }

    @Test fun aPendingEntryDecidesWhetherItIsLive() {
        val p = PendingEntries()
        assertTrue(p.isLive("T", readBackLive = true))
        assertFalse(p.isLive("T", readBackLive = false))
        p.wrote(entry())
        assertTrue(p.isLive("T", readBackLive = false))      // REGISTER not back yet
        p.wrote(entry(withdrawn = true))
        assertFalse(p.isLive("T", readBackLive = true))      // WITHDRAW not back yet
        assertEquals(listOf("T"), p.ids)
    }

    /** F6: a demoted entry clears its code, unless a write for it is still in flight (then the next look does). Same vectors as Swift. */
    @Test fun demotedEntriesClearTheirCode() {
        val demoted = setOf("A", "C")
        assertEquals(listOf("A"), TourneyPick.codesToClear(listOf("A", "B", "C"), { it == "C" }, demoted::contains))
        assertEquals(listOf("A", "C"), TourneyPick.codesToClear(listOf("A", "B", "C"), { false }, demoted::contains))
        assertEquals(emptyList(), TourneyPick.codesToClear(emptyList(), { false }, { true }))
    }

    private fun entry(t: String = "T", name: String = "Vex", at: Long = 1, withdrawn: Boolean = false) = TourneyEntryDoc(
        tournamentId = t, playerId = "p", heroId = "h", name = name, heroClass = "mage", portraitId = 4,
        peerKey = "pk", deviceCode = "ABCD", registeredAtMs = at, withdrawn = withdrawn, rules = 7, protocol = 9,
        teamCode = "", teamAtMs = at, bot = false,
    )
}

/** fix5 N3: a tournament's entry writes run in the order they were asked for, whatever each one takes. Swift twin: `TourneyWriteChainTests`. */
class WriteChainTest {
    @Test fun aSlowEarlierWriteIsNeverOvertaken() = kotlinx.coroutines.runBlocking {
        val chain = WriteChain()
        val order = java.util.Collections.synchronizedList(mutableListOf<String>())
        val jobs = listOf(
            chain.run(this, "T", kotlinx.coroutines.Dispatchers.Default) { kotlinx.coroutines.delay(150); order += "register" },  // retried
            chain.run(this, "T", kotlinx.coroutines.Dispatchers.Default) { order += "withdraw" },
            chain.run(this, "U", kotlinx.coroutines.Dispatchers.Default) { order += "other tournament" },                         // not held up
        )
        jobs.forEach { it.join() }
        assertEquals(listOf("other tournament", "register", "withdraw"), order.toList())
    }
}

