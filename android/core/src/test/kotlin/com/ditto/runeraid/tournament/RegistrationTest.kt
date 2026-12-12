package com.ditto.runeraid.tournament

import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.SeededRng
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RegistrationTest {
    private val names = mapOf(
        "a" to "Aldo", "b" to "Bree", "c" to "Cara", "d" to "Dax", "h" to "Hale",
        "p" to "Pell", "q" to "Quin", "s" to "Sora", "me" to "Vex",
    )

    private fun t(
        id: String = "T", host: String = "pk", format: TourneyFormat = TourneyFormat.ONE_V_ONE,
        status: TourneyStatus = TourneyStatus.REGISTRATION, rules: Int? = 7, protocol: Int? = 9,
        removed: Map<String, Long> = emptyMap(), createdAt: Long = 0,
        eventName: String = "", tableLabel: String = "", hostName: String = "Booth iPad",
    ) = TourneyDoc(
        tournamentId = id, hostPeerKey = host, hostName = hostName, format = format, status = status,
        rules = rules, protocol = protocol, eventName = eventName, tableLabel = tableLabel, seed = 42,
        removed = removed, createdAtMs = createdAt, updatedAtMs = createdAt,
    )

    private fun e(
        id: String, cls: String, at: Long, code: String = "", teamAt: Long = at, withdrawn: Boolean = false,
        rules: Int? = 7, protocol: Int? = 9, creator: Boolean = false,
    ) = TourneyEntryDoc(
        tournamentId = "T", playerId = id, heroId = "hero-$id", name = names[id] ?: id.uppercase(), heroClass = cls,
        portraitId = 3, peerKey = "peer-$id", deviceCode = "DEV-$id", registeredAtMs = at, withdrawn = withdrawn,
        rules = rules, protocol = protocol, teamCode = code, teamAtMs = teamAt, bot = false, teamCreator = creator,
    )

    private fun hero(name: String) = EntryHero("hero-$name", name, "mage", 5, "peer-me", "DEV-me")

    /** 2 complete teams (a+b on MNPR, c+d on XYCD), "h" a Mage alone on KHAT, "s" a solo Cleric. */
    private fun sixEntries2v2() = listOf(
        e("a", "warrior", 1, code = "MNPR"), e("b", "rogue", 2, code = "MNPR"),
        e("c", "mage", 3, code = "XYCD"), e("d", "cleric", 4, code = "XYCD"),
        e("h", "mage", 5, code = "KHAT"), e("s", "cleric", 6),
    )

    private val twoVTwo = t(format = TourneyFormat.TWO_V_TWO)

    // ---- the brief's tests ----

    @Test fun oneEntryPerDeviceWhateverItDoes() {                       // Review Focus 1
        val r1 = Registration.nextEntry(null, "T", "p1", hero("Vex"), "", false, 7, 9, 1_000)
        val r2 = Registration.nextEntry(r1, "T", "p1", hero("Mara"), "", false, 7, 9, 5_000)   // hero change
        assertEquals(1_000, r2.registeredAtMs); assertEquals("Mara", r2.name)
        val w = Registration.nextEntry(r2, "T", "p1", hero("Mara"), "KHAT", true, 7, 9, 6_000)
        assertTrue(w.withdrawn); assertEquals("", w.teamCode)
        assertEquals(9_000, Registration.nextEntry(w, "T", "p1", hero("Mara"), "", false, 7, 9, 9_000).registeredAtMs)
        assertEquals(1, Registration.view(t(), listOf(r2)).accepted.size)
    }

    @Test fun theCountLeavesOutWithdrawnRemovedAndOtherVersions() {
        val v = Registration.view(t(removed = mapOf("p3" to 1L)), listOf(e("p1", "mage", 1), e("p2", "mage", 2, withdrawn = true),
            e("p3", "mage", 3), e("p4", "mage", 4, rules = 6), e("p5", "mage", 5, protocol = null), e("p6", "mage", 6).copy(tournamentId = "other")))
        assertEquals(listOf("p1"), v.accepted.map { it.playerId })
    }

    @Test fun theThirtyThirdIsNotCounted() {                            // Review Focus 3
        val entries = (1..34).map { e("p" + it.toString().padStart(2, '0'), "mage", at = if (it == 34) 32 else it.toLong()) }
        val v = Registration.view(t(), entries)                        // p34 ties p32 on time and sorts after it by id
        assertEquals(32, v.accepted.size); assertEquals(listOf("p34", "p33"), v.overLimit.map { it.playerId })
        assertEquals(EntryState.FULL, Registration.status(v, entries, "p33", 7, 9).state)
        val outsider = Registration.status(v, entries, "newcomer", 7, 9)
        assertEquals("This tournament is full.", outsider.line); assertFalse(outsider.canRegister)
    }

    @Test fun aRemovedPhoneStaysOut() {                                 // Review Focus 5
        val t = t(removed = mapOf("p1" to 50L))
        val again = Registration.nextEntry(e("p1", "mage", 10, withdrawn = true), "T", "p1", hero("Vex"), "", false, 7, 9, 100)
        val s = Registration.status(Registration.view(t, listOf(again)), listOf(again), "p1", 7, 9)
        assertEquals(EntryState.REMOVED, s.state); assertFalse(s.canRegister)
        assertEquals("The organiser removed your entry. Ask at the booth.", s.line)
        assertTrue(Registration.view(t, listOf(again)).accepted.isEmpty())
    }

    @Test fun theLobbyHidesWhatCantBeEntered() {                        // Review Focus 2
        val now = 100_000_000L
        val open = t(id = "A", host = "pkA", createdAt = now - 1_000)
        val gone = t(id = "B", host = "pkB", createdAt = now - 1_000)
        val old = t(id = "C", host = "pkA", createdAt = now - Registration.MAX_AGE_MS - 1)
        val cancelled = t(id = "D", host = "pkD", createdAt = now, status = TourneyStatus.CANCELLED)
        val newer = t(id = "E", host = "pkE", createdAt = now, rules = 8)
        val items = Registration.lobby(listOf(open, gone, old, cancelled, newer), emptyList(), "me", 7, 9, setOf("pkA", "pkE"), now)
        assertEquals(listOf("E", "A"), items.map { it.tournamentId })
        assertEquals(listOf(false, true), items.map { it.joinable }); assertEquals("Needs update", items[0].line)
        val mineInGone = Registration.lobby(listOf(gone), listOf(e("me", "mage", 1).copy(tournamentId = "B")), "me", 7, 9, emptySet(), now)
        assertEquals(listOf("B"), mineInGone.map { it.tournamentId })
    }

    @Test fun teamCodesTypedByPeople() {                                 // Review Focus 4
        val entries = listOf(e("c", "mage", 1, code = "KHAT", teamAt = 1))
        val v = Registration.view(twoVTwo, entries)
        assertEquals(JoinCheck.OK, Registration.joinCheck(v, " khat ", "p"))
        assertEquals(JoinCheck.BAD_CODE, Registration.joinCheck(v, "KHA", "p")); assertEquals("A team code is 4 letters.", Registration.joinLine(JoinCheck.BAD_CODE))
        assertEquals(JoinCheck.NO_SUCH_TEAM, Registration.joinCheck(v, "XYCD", "p"))
        // four letters, one outside the code alphabet (B, G, I, L, O, Q, S, Z): no team can have it
        assertEquals(JoinCheck.NO_SUCH_TEAM, Registration.joinCheck(v, "KHAB", "p")); assertEquals("No team with that code.", Registration.joinLine(JoinCheck.NO_SUCH_TEAM))
        assertEquals(JoinCheck.NO_SUCH_TEAM, Registration.joinCheck(v, " qzsl ", "p"))
        // the wrong length or a character that is no letter is still "4 letters"
        assertEquals(JoinCheck.BAD_CODE, Registration.joinCheck(v, "KHABX", "p"))
        assertEquals(JoinCheck.BAD_CODE, Registration.joinCheck(v, "KH4T", "p"))
        assertEquals(JoinCheck.BAD_CODE, Registration.joinCheck(v, "", "p"))
        assertEquals(JoinCheck.OWN_TEAM, Registration.joinCheck(v, "KHAT", "c"))
        val full = entries + e("p", "rogue", 2, code = "KHAT", teamAt = 2)
        assertEquals(JoinCheck.TEAM_FULL, Registration.joinCheck(Registration.view(twoVTwo, full), "KHAT", "q"))
    }

    /**
     * Review Focus 4, restated in fix6: a third taker only exists after a race the phones couldn't see, and the race is
     * settled by the creator and then the place in line (the order the host counts in), not by who took the code first.
     * s registered first (solo) and took the code last: s keeps the place, p (later in line) is demoted. Only this order
     * keeps a counted taker ahead of one on the waiting list wherever a phone's 32 cut falls (fix6 A).
     */
    @Test fun aRaceForACodeIsSettledByThePlaceInLine() {
        val es = listOf(e("c", "mage", 2, code = "KHAT", teamAt = 2, creator = true), e("p", "rogue", 5, code = "KHAT", teamAt = 5),
            e("s", "cleric", 1, code = "KHAT", teamAt = 9))
        val v = Registration.view(twoVTwo, es)
        assertEquals(listOf("c", "s"), v.teams.single().members.sorted()); assertEquals(listOf("p"), v.demoted)
        val p = Registration.status(v, es, "p", 7, 9)
        assertEquals(TeamState.DEMOTED, p.teamState); assertEquals("That team is already full. You're registered solo.", p.teamLine)
        assertEquals("Team: Cara & Sora", Registration.status(v, es, "s", 7, 9).teamLine)       // creator first on both phones
    }

    @Test fun whenTheCreatorLeavesThePartnerWaits() {
        val es = listOf(e("c", "mage", 1, code = "KHAT", withdrawn = true), e("p", "rogue", 2, code = "KHAT"))
        val s = Registration.status(Registration.view(twoVTwo, es), es, "p", 7, 9)
        assertEquals(TeamState.WAITING_FOR_PARTNER, s.teamState); assertEquals("Waiting for your partner · code KHAT", s.teamLine)
        assertEquals("KHAT", s.teamCode); assertTrue(s.canLeaveTeam)
    }

    @Test fun theHostBoardSaysWhatItHas() {
        val b = Registration.board(Registration.view(twoVTwo, sixEntries2v2()), Balance.default)
        assertEquals("PVP TOURNAMENT · 2V2 · REGISTRATION OPEN", b.title)
        // Owner decision 2026-11-27: the count line carries the fill (the brief's "6 registered" predates it).
        assertEquals("6 registered · 2 more players fill a bracket of 4 teams, or remove 2 to play a bracket of 2 teams", b.countLine)
        assertEquals("2 teams ready · 2 solo players (paired at the start)", b.teamsLine)
        assertEquals("Solos: 1 Mage · 1 Cleric", b.solosLine)
        assertEquals("Pick a hero, then CREATE A TEAM, JOIN A TEAM or PLAY SOLO", b.steps[2])
        assertEquals("Waiting for a partner · KHAT", b.rows.first { it.playerId == "h" }.teamLine)
    }

    @Test fun oneVOneIgnoresTeamCodesAndCountsWords() {
        val v = Registration.view(t(), listOf(e("p1", "mage", 1, code = "KHAT")))
        assertTrue(v.teams.isEmpty() && v.toPair.isEmpty())
        assertEquals("1 registered · 1 more fills a bracket of 2", Registration.board(v, Balance.default).countLine)
        assertEquals("No one registered yet", Registration.board(Registration.view(t(), emptyList()), Balance.default).countLine)
        assertEquals(TeamState.NONE, Registration.status(v, v.accepted, "p1", 7, 9).teamState)
    }

    @Test fun aNewTeamCodeIsFreeInThisTournament() {
        // The code seed 7 would make first is already on a live entry: the rule must pick another.
        // (The spec is silent on withdrawn entries' codes, so only a live entry's code is asserted here.)
        val first = Teams.makeCode(SeededRng(7), emptySet())
        val es = listOf(e("a", "mage", 1, code = first))
        val code = Registration.newTeamCode(Registration.view(twoVTwo, es), es, 7)
        assertTrue(code != first); assertEquals(code, Teams.normalizeCode(code))
        assertEquals(first, Registration.newTeamCode(Registration.view(twoVTwo, emptyList()), emptyList(), 7))
    }

    @Test fun newTeamCodesAreDistinctAndNeverAnyCodeTheTournamentCarried() {
        val twoVTwo = t(format = TourneyFormat.TWO_V_TWO)
        // Make the seed's first two codes already taken (one by a live entry, one by a withdrawn one).
        val rng = SeededRng(11)
        val firstTwo = listOf(Teams.makeCode(rng, emptySet()), Teams.makeCode(rng, emptySet()))
        val es = listOf(e("a", "mage", 1, code = firstTwo[0]), e("b", "rogue", 2, code = firstTwo[1].lowercase(), withdrawn = true))
        val v = Registration.view(twoVTwo, es)
        val codes = Registration.newTeamCodes(v, es, 12, 11)
        assertEquals(12, codes.size)
        assertEquals(12, codes.toSet().size)
        assertTrue(codes.none { it in firstTwo })
        assertTrue(codes.all { it == Teams.normalizeCode(it) })
        // One code is exactly what newTeamCode gives for the same seed; none asked, none given.
        assertEquals(listOf(Registration.newTeamCode(v, es, 11)), Registration.newTeamCodes(v, es, 1, 11))
        assertEquals(emptyList(), Registration.newTeamCodes(v, es, 0, 11))
        assertEquals(emptyList(), Registration.newTeamCodes(v, es, -3, 11))
    }

    // ---- the fill line (owner decision 2026-11-27) ----

    @Test fun theFillLineOneVOne() {
        val f = TourneyFormat.ONE_V_ONE
        assertEquals("No one registered yet", Registration.fillLine(0, f))
        assertEquals("1 registered · 1 more fills a bracket of 2", Registration.fillLine(1, f))
        assertEquals("2 registered · bracket of 2 ready", Registration.fillLine(2, f))
        assertEquals("3 registered · 1 more fills a bracket of 4", Registration.fillLine(3, f))
        assertEquals("5 registered · 3 more fill a bracket of 8", Registration.fillLine(5, f))
        assertEquals("8 registered · bracket of 8 ready", Registration.fillLine(8, f))
        assertEquals("17 registered · 15 more fill a bracket of 32", Registration.fillLine(17, f))
        assertEquals("32 registered · bracket of 32 ready · tournament full", Registration.fillLine(32, f))
        assertEquals("32 registered · bracket of 32 ready · tournament full", Registration.fillLine(40, f))   // the count is capped
        assertEquals("No one registered yet", Registration.fillLine(-3, f))
    }

    @Test fun theFillLineTwoVTwoCountsPlayersAndNamesTeams() {
        val f = TourneyFormat.TWO_V_TWO
        assertEquals("No one registered yet", Registration.fillLine(0, f))
        assertEquals("1 registered · 3 more players fill a bracket of 2 teams", Registration.fillLine(1, f))
        assertEquals("3 registered · 1 more player fills a bracket of 2 teams", Registration.fillLine(3, f))
        assertEquals("4 registered · bracket of 2 teams ready", Registration.fillLine(4, f))
        assertEquals("5 registered · 3 more players fill a bracket of 4 teams", Registration.fillLine(5, f))
        assertEquals("7 registered · 1 more player fills a bracket of 4 teams", Registration.fillLine(7, f))
        assertEquals("8 registered · bracket of 4 teams ready", Registration.fillLine(8, f))
        assertEquals("32 registered · bracket of 16 teams ready · tournament full", Registration.fillLine(32, f))
    }

    @Test fun theFillLineIsOnTheBoardTheLobbyAndThePhone() {
        val es = (1..5).map { e("p$it", "mage", it.toLong()) }
        val v = Registration.view(t(id = "T", host = "pkA"), es)
        assertEquals("5 registered · 3 more fill a bracket of 8, or remove 1 to play a bracket of 4", Registration.board(v, Balance.default).countLine)
        val lobby = Registration.lobby(listOf(v.tournament), es, "me", 7, 9, setOf("pkA"), 0)
        assertEquals("5 registered · 3 more fill a bracket of 8", lobby.single().line)
        // Review round 1: the fill is on the card and the host only; the phone's own line carries no count.
        assertEquals("Pick a hero and press REGISTER.", Registration.status(v, es, "me", 7, 9).line)
        assertEquals("You're in.", Registration.status(v, es, "p1", 7, 9).line)
        val v2 = Registration.view(twoVTwo, sixEntries2v2())
        assertEquals("Pick a hero, then make a team, join one or play solo.", Registration.status(v2, sixEntries2v2(), "me", 7, 9).line)
    }

    @Test fun pastThirtyTwoTheBoardSaysFullAndMarksTheRest() {
        val entries = (1..34).map { e("p" + it.toString().padStart(2, '0'), "mage", it.toLong()) }
        val b = Registration.board(Registration.view(t(), entries), Balance.default)
        assertEquals("32 registered · bracket of 32 ready · tournament full", b.countLine)
        assertEquals(34, b.rows.size)
        assertEquals(listOf("p33", "p34"), b.rows.filter { it.overLimit }.map { it.playerId })
        assertEquals("Over the limit of 32", b.rows.last().teamLine)
        assertEquals("", b.rows.first().teamLine)
    }

    // ---- more of the copy ----

    @Test fun theLobbyCardSaysWhereAndWhat() {
        val now = 10_000L
        fun one(t: TourneyDoc) = Registration.lobby(listOf(t), emptyList(), "me", 7, 9, setOf("pk"), now).single()
        val both = one(t(tableLabel = "Table 4", eventName = "DevCon"))
        assertEquals("PVP TOURNAMENT · 1V1", both.title); assertEquals("Table 4 · DevCon", both.place)
        assertEquals("No one registered yet", both.line); assertFalse(both.mine); assertEquals(TourneyFormat.ONE_V_ONE, both.format)
        assertEquals("DevCon", one(t(eventName = "DevCon")).place)
        assertEquals("Table 4", one(t(tableLabel = "Table 4")).place)
        assertEquals("Booth iPad", one(t()).place)
        assertEquals("PVP TOURNAMENT · 2V2", one(twoVTwo).title)
        assertEquals("Needs update", one(t(protocol = null)).line)          // a document from an older build
        assertFalse(one(t(rules = null)).joinable)
    }

    @Test fun aHostRunsOneRegistrationAtATime() {
        val now = 1_000L
        val older = t(id = "A", host = "pk", createdAt = 5); val newer = t(id = "B", host = "pk", createdAt = 9)
        val one = { l: List<TourneyDoc> -> Registration.lobby(l, emptyList(), "me", 7, 9, setOf("pk", "pk2"), now).map { it.tournamentId } }
        assertEquals(listOf("B"), one(listOf(older, newer)))
        assertEquals(listOf("B"), one(listOf(newer, older)))
        // a tie on createdAt keeps one document, the same whatever the order
        val x = t(id = "X", host = "pk", createdAt = 7); val y = t(id = "Y", host = "pk", createdAt = 7)
        assertEquals(one(listOf(x, y)), one(listOf(y, x))); assertEquals(1, one(listOf(x, y)).size)
        // two hosts: both listed
        assertEquals(listOf("C", "B"), one(listOf(older, newer, t(id = "C", host = "pk2", createdAt = 10))).filter { it != "A" })
        assertEquals(setOf("B", "C"), one(listOf(older, newer, t(id = "C", host = "pk2", createdAt = 10))).toSet())
        // the older one stays when this phone is in it
        val mineOlder = Registration.lobby(listOf(older, newer), listOf(e("me", "mage", 1).copy(tournamentId = "A")), "me", 7, 9, setOf("pk"), now)
        assertEquals(listOf("B", "A"), mineOlder.map { it.tournamentId })
    }

    @Test fun aNewerCancelledDocumentSupersedesAnOlderRegistration() {
        val stale = t(id = "A", host = "pk", createdAt = 5)
        val cancelled = t(id = "B", host = "pk", createdAt = 9, status = TourneyStatus.CANCELLED)
        assertTrue(Registration.lobby(listOf(stale, cancelled), emptyList(), "me", 7, 9, setOf("pk"), 10).isEmpty())
        val mine = Registration.lobby(listOf(stale, cancelled), listOf(e("me", "mage", 1).copy(tournamentId = "A")), "me", 7, 9, setOf("pk"), 10)
        assertEquals(listOf("A"), mine.map { it.tournamentId })
    }

    @Test fun myRunningTournamentStaysWhenTheHostOpensANewRegistration() {
        val running = t(id = "R", host = "pk", createdAt = 5, status = TourneyStatus.RUNNING).copy(entrants = mapOf("me" to FrozenEntrant("me", "h", "Me", "mage", 1, "D", false)))
        val fresh = t(id = "N", host = "pk", createdAt = 9)
        val items = Registration.lobby(listOf(running, fresh), emptyList(), "me", 7, 9, setOf("pk"), 10)
        assertEquals(listOf("N", "R"), items.map { it.tournamentId })
        assertEquals(listOf(true, false), items.map { it.joinable }); assertEquals(listOf(false, true), items.map { it.mine })
    }

    @Test fun theLobbyIsNewestFirstAndMarksMine() {
        val a = t(id = "A", createdAt = 5); val b = t(id = "B", createdAt = 9)
        val items = Registration.lobby(listOf(a, b), listOf(e("me", "mage", 1).copy(tournamentId = "A")), "me", 7, 9, setOf("pk"), 10)
        assertEquals(listOf("B", "A"), items.map { it.tournamentId })
        assertEquals(listOf(false, true), items.map { it.mine })
        assertEquals(listOf(9L, 5L), items.map { it.createdAtMs })
        // a withdrawn entry in a gone host's tournament doesn't keep it on the list
        val gone = Registration.lobby(listOf(a), listOf(e("me", "mage", 1, withdrawn = true).copy(tournamentId = "A")), "me", 7, 9, emptySet(), 10)
        assertTrue(gone.isEmpty())
    }

    @Test fun closedAndNeedsUpdateLines() {
        val es = listOf(e("p1", "mage", 1))
        fun s(t: TourneyDoc, me: String = "p1", rules: Int = 7) = Registration.status(Registration.view(t, es), es, me, rules, 9)
        assertEquals("This tournament was cancelled.", s(t(status = TourneyStatus.CANCELLED)).line)
        assertEquals("This tournament has started.", s(t(status = TourneyStatus.RUNNING)).line)
        assertEquals("This tournament is over.", s(t(status = TourneyStatus.DONE)).line)
        val closed = s(t(status = TourneyStatus.CANCELLED))
        assertEquals(EntryState.CLOSED, closed.state); assertFalse(closed.canRegister || closed.canWithdraw || closed.canLeaveTeam)
        val old = s(t(), me = "p9", rules = 6)    // no entry here (an entry still counted can withdraw: fix5 N1)
        assertEquals(EntryState.NEEDS_UPDATE, old.state); assertEquals("Update Rune Raid on this phone and the host to enter this tournament.", old.line)
        assertFalse(old.canRegister); assertFalse(old.canWithdraw)
        val registered = s(t())
        assertEquals(EntryState.REGISTERED, registered.state); assertTrue(registered.canWithdraw); assertFalse(registered.canRegister)
        assertFalse(registered.canLeaveTeam); assertNull(registered.teamLine)
        val newcomer = s(t(), me = "p9")
        assertEquals(EntryState.NOT_REGISTERED, newcomer.state); assertTrue(newcomer.canRegister); assertFalse(newcomer.canWithdraw)
        assertEquals("Pick a hero and press REGISTER.", newcomer.line)
    }

    @Test fun phoneTeamLines() {
        val es = sixEntries2v2()
        val v = Registration.view(twoVTwo, es)
        val team = Registration.status(v, es, "d", 7, 9)
        assertEquals(TeamState.TEAM, team.teamState); assertEquals("Team: Cara & Dax", team.teamLine)
        assertEquals("XYCD", team.teamCode); assertTrue(team.canLeaveTeam)
        val solo = Registration.status(v, es, "s", 7, 9)
        assertEquals(TeamState.SOLO, solo.teamState); assertEquals("Solo: we'll pair you with another class if we can.", solo.teamLine)
        assertEquals("", solo.teamCode); assertFalse(solo.canLeaveTeam); assertTrue(solo.canWithdraw)
        assertEquals("Give this code to your partner", Registration.GIVE_CODE)
        assertEquals(TeamState.NONE, Registration.status(v, es, "me", 7, 9).teamState)
    }

    @Test fun hostRowsInArrivalOrderWithTeamsInCodeOrder() {
        // p took the code first, c registered earlier: in line c is first, so the team is "Cara & Pell" everywhere (fix6).
        val es = listOf(e("c", "mage", 1, code = "KHAT", teamAt = 8), e("p", "rogue", 2, code = "KHAT", teamAt = 3),
            e("s", "cleric", 3, code = "KHAT", teamAt = 9), e("q", "warrior", 4), e("h", "mage", 5, withdrawn = true))
        val t = twoVTwo.copy(removed = mapOf("q" to 1L))
        val v = Registration.view(t, es)
        val b = Registration.board(v, Balance.default)
        assertEquals(listOf("c", "p", "s"), b.rows.map { it.playerId })      // removed and withdrawn are not listed
        assertEquals(listOf("Team: Cara & Pell", "Team: Cara & Pell", "Solo (team was full)"), b.rows.map { it.teamLine })
        assertEquals("Team: Cara & Pell", Registration.status(v, es, "c", 7, 9).teamLine)
        assertEquals("1 team ready · 1 solo player (paired at the start)", b.teamsLine)
        assertEquals("Solos: 1 Cleric", b.solosLine)
        val row = b.rows.first()
        assertEquals(HostRow("c", "Cara", "mage", 3, false, "Team: Cara & Pell", false, "Mage",
            teamId = row.teamId, teamName = "Cara & Pell"), row)
        // Booth tiles (plan 2026-12-04 Task 6): both members carry the same team, the demoted third none.
        assertEquals(listOf("Cara & Pell", "Cara & Pell", ""), b.rows.map { it.teamName })
        assertTrue(b.rows[0].teamId.isNotEmpty())
        assertEquals(b.rows[0].teamId, b.rows[1].teamId)
        assertEquals("", b.rows[2].teamId)
    }

    @Test fun hostBoardOneVOneAndEmptyTwoVTwo() {
        val b = Registration.board(Registration.view(t(), emptyList()), Balance.default)
        assertEquals("PVP TOURNAMENT · 1V1 · REGISTRATION OPEN", b.title)
        assertEquals(listOf("Open Rune Raid on your phone", "Press TOURNAMENT", "Pick a hero and press REGISTER"), b.steps)
        assertNull(b.teamsLine); assertNull(b.solosLine); assertTrue(b.rows.isEmpty())
        val empty2 = Registration.board(Registration.view(twoVTwo, emptyList()), Balance.default)
        assertNull(empty2.teamsLine); assertNull(empty2.solosLine)
        val teamsOnly = Registration.board(Registration.view(twoVTwo, sixEntries2v2().take(4)), Balance.default)
        assertEquals("2 teams ready", teamsOnly.teamsLine); assertNull(teamsOnly.solosLine)
        val solosOnly = Registration.board(Registration.view(twoVTwo, listOf(e("a", "warrior", 1), e("b", "warrior", 2), e("c", "mage", 3),
            e("d", "necromancer", 4))), Balance.default)
        assertEquals("4 solo players (paired at the start)", solosOnly.teamsLine)
        assertEquals("Solos: 2 Warrior · 1 Mage · 1 Hero", solosOnly.solosLine)   // an unknown class counts as "Hero", last
        assertEquals("PVP TOURNAMENT · 1V1 · CANCELLED",
            Registration.board(Registration.view(t(status = TourneyStatus.CANCELLED), emptyList()), Balance.default).title)
    }

    @Test fun joinLines() {
        assertEquals("No team with that code.", Registration.joinLine(JoinCheck.NO_SUCH_TEAM))
        assertEquals("That team is already full.", Registration.joinLine(JoinCheck.TEAM_FULL))
        assertNull(Registration.joinLine(JoinCheck.OK)); assertNull(Registration.joinLine(JoinCheck.OWN_TEAM))
        // a withdrawn creator's code is no team to join
        val es = listOf(e("c", "mage", 1, code = "KHAT", withdrawn = true))
        assertEquals(JoinCheck.NO_SUCH_TEAM, Registration.joinCheck(Registration.view(twoVTwo, es), "KHAT", "p"))
    }

    @Test fun nextEntryKeepsTheTeamTimeOnlyForTheSameCode() {
        val r1 = Registration.nextEntry(null, "T", "p1", hero("Vex"), " khat", false, 7, 9, 1_000)
        assertEquals("KHAT", r1.teamCode); assertEquals(1_000, r1.teamAtMs); assertFalse(r1.bot)
        assertEquals("T", r1.tournamentId); assertEquals("p1", r1.playerId); assertEquals("hero-Vex", r1.heroId)
        assertEquals("mage", r1.heroClass); assertEquals(5, r1.portraitId); assertEquals("peer-me", r1.peerKey)
        assertEquals("DEV-me", r1.deviceCode); assertEquals(7, r1.rules); assertEquals(9, r1.protocol)
        val heroChange = Registration.nextEntry(r1, "T", "p1", hero("Mara"), "KHAT", false, 7, 9, 2_000)
        assertEquals(1_000, heroChange.teamAtMs)
        val newCode = Registration.nextEntry(heroChange, "T", "p1", hero("Mara"), "XYCD", false, 7, 9, 3_000)
        assertEquals(3_000, newCode.teamAtMs); assertEquals(1_000, newCode.registeredAtMs)
        val bad = Registration.nextEntry(newCode, "T", "p1", hero("Mara"), "KH", false, 7, 9, 4_000)
        assertEquals("", bad.teamCode)
        // after a withdrawal the same code is a new join (teamAt anew), not the old place
        val w = Registration.nextEntry(r1, "T", "p1", hero("Vex"), "KHAT", true, 7, 9, 5_000)
        val back = Registration.nextEntry(w, "T", "p1", hero("Vex"), "KHAT", false, 7, 9, 6_000)
        assertEquals(6_000, back.teamAtMs); assertEquals(6_000, back.registeredAtMs)
        // a previous entry from another tournament is no previous entry
        assertEquals(7_000, Registration.nextEntry(r1, "U", "p1", hero("Vex"), "", false, 7, 9, 7_000).registeredAtMs)
    }

    @Test fun nothingThrowsOnOddInput() {
        val odd = t(rules = null, protocol = null, format = TourneyFormat.TWO_V_TWO)
        val es = listOf(e("a", "", -5, code = "??"), e("a", "mage", Long.MIN_VALUE), e("b", "mage", Long.MAX_VALUE, rules = null))
        val v = Registration.view(odd, es)
        assertTrue(v.accepted.isEmpty())                                   // a tournament without versions matches nothing
        Registration.board(v, Balance.default)
        Registration.status(v, es, "a", 7, 9)
        Registration.joinCheck(v, "", "a")
        Registration.newTeamCode(v, emptyList(), 0)
        Registration.lobby(emptyList(), es, "", 0, 0, emptySet(), 0)
        // duplicate documents for one device count once
        val dup = Registration.view(t(), listOf(e("a", "mage", 1), e("a", "mage", 1)))
        assertEquals(1, dup.accepted.size)
    }

    @Test fun aDuplicateDocumentPicksTheSameWinnerInAnyOrder() {
        val withdrawn = e("a", "mage", 9, withdrawn = true)
        val live = e("a", "rogue", 1)
        val later = e("a", "cleric", 5)
        for (order in listOf(listOf(withdrawn, live, later), listOf(later, live, withdrawn))) {
            val v = Registration.view(t(), order)
            assertEquals(listOf("cleric"), v.accepted.map { it.heroClass })   // live beats withdrawn, then the later registeredAt
        }
        for (order in listOf(listOf(withdrawn, live), listOf(live, withdrawn))) {
            assertEquals(listOf("rogue"), Registration.view(t(), order).accepted.map { it.heroClass })
        }
    }

    // ---- review round 1: the waiting list past 32 ----

    private fun thirtyFour() = (1..34).map { e("p" + it.toString().padStart(2, '0'), "mage", it.toLong()) }

    @Test fun anOverLimitPhoneIsOnAWaitingListAndCanLeave() {
        val es = (1..33).map { e("p" + it.toString().padStart(2, '0'), "mage", it.toLong()) }
        val s = Registration.status(Registration.view(t(), es), es, "p33", 7, 9)
        assertEquals(EntryState.FULL, s.state); assertTrue(s.canWithdraw); assertFalse(s.canRegister)
        assertEquals("This tournament is full. You're next in line if a place opens.", s.line)
        val outsider = Registration.status(Registration.view(t(), es), es, "newcomer", 7, 9)
        assertEquals("This tournament is full.", outsider.line); assertFalse(outsider.canWithdraw); assertFalse(outsider.canRegister)
    }

    @Test fun theWaitingListSaysWhereYouAre() {
        val es = thirtyFour()
        val v = Registration.view(t(), es)
        assertEquals("This tournament is full. You're number 1 in line if places open.", Registration.status(v, es, "p33", 7, 9).line)
        assertEquals("This tournament is full. You're number 2 in line if places open.", Registration.status(v, es, "p34", 7, 9).line)
    }

    @Test fun aWithdrawalAheadPromotesTheFirstInLine() {
        val es = thirtyFour().map { if (it.playerId == "p05") it.copy(withdrawn = true) else it }
        val v = Registration.view(t(), es)
        val promoted = Registration.status(v, es, "p33", 7, 9)
        assertEquals(EntryState.REGISTERED, promoted.state); assertEquals("You're in.", promoted.line); assertTrue(promoted.canWithdraw)
        assertEquals("This tournament is full. You're next in line if a place opens.", Registration.status(v, es, "p34", 7, 9).line)
    }

    // ---- review round 1: a hero without a name ----

    @Test fun aHeroWithoutANameIsNamedByItsClass() {
        val es = listOf(e("c", "mage", 1, code = "KHAT").copy(name = ""), e("p", "rogue", 2, code = "KHAT"),
            e("s", "", 3).copy(name = " "), e("q", "necromancer", 4).copy(name = ""))
        val v = Registration.view(twoVTwo, es)
        val b = Registration.board(v, Balance.default)
        assertEquals(listOf("Mage", "Pell", "Hero", "Hero"), b.rows.map { it.name })
        assertEquals("Team: Mage & Pell", b.rows.first().teamLine)
        assertEquals("Team: Mage & Pell", Registration.status(v, es, "p", 7, 9).teamLine)
        assertEquals("Solos: 2 Hero", b.solosLine)
    }

    // ---- Task 6: the host's screen lines ----

    @Test fun everyLaunchStateButReadyHasAHostLine() {
        assertNull(Registration.hostLaunchLine(HostLaunchState.READY))
        assertEquals("Finishing the last registration…", Registration.hostLaunchLine(HostLaunchState.WAITING_FOR_DOCUMENTS))
        assertEquals("Finishing the last registration…", Registration.hostLaunchLine(HostLaunchState.CANCELLING_SAVED))
        assertEquals("Waiting for the Raid table to empty to resume the open registration.",
            Registration.hostLaunchLine(HostLaunchState.HELD_RAID_TABLE_IN_USE))
        val relaunch = "Could not close the last registration yet. Trying again; relaunch the host if this stays."
        assertEquals(relaunch, Registration.hostLaunchLine(HostLaunchState.HELD_CANCEL_FAILED))
        assertEquals(relaunch, Registration.hostLaunchLine(HostLaunchState.HELD_NO_SYNC))
        HostLaunchState.entries.filter { it != HostLaunchState.READY }.forEach { assertTrue(Registration.hostLaunchLine(it)!!.isNotBlank()) }
    }

    @Test fun theModeSwitchSaysWhyItIsLocked() {
        val ready = HostLaunchState.READY
        assertNull(Registration.modeLockLine(registrationOpen = false, raidTableInUse = false, inRaid = true, launch = ready))
        assertNull(Registration.modeLockLine(registrationOpen = false, raidTableInUse = true, inRaid = false, launch = ready),
            "going back to RAID never needs the Raid table idle")
        assertEquals("Finish or leave the raid first",
            Registration.modeLockLine(registrationOpen = false, raidTableInUse = true, inRaid = true, launch = ready))
        assertEquals("Cancel the registration first",
            Registration.modeLockLine(registrationOpen = true, raidTableInUse = true, inRaid = false, launch = ready))
        // An unresolved saved registration wins: its line says what is happening.
        assertEquals("Waiting for the Raid table to empty to resume the open registration.",
            Registration.modeLockLine(registrationOpen = false, raidTableInUse = true, inRaid = true, launch = HostLaunchState.HELD_RAID_TABLE_IN_USE))
        assertEquals("Finishing the last registration…",
            Registration.modeLockLine(registrationOpen = false, raidTableInUse = false, inRaid = true, launch = HostLaunchState.WAITING_FOR_DOCUMENTS))
    }

    @Test fun aRunningTournamentLocksTheModeSwitch() {
        val ready = HostLaunchState.READY
        assertEquals("Cancel the tournament first",
            Registration.modeLockLine(registrationOpen = false, raidTableInUse = false, inRaid = false, launch = ready, tournamentRunning = true))
        // Before an open registration (a running tournament is the open one; the running line names what to cancel).
        assertEquals("Cancel the tournament first",
            Registration.modeLockLine(registrationOpen = true, raidTableInUse = true, inRaid = false, launch = ready, tournamentRunning = true))
        // After the launch line: an unresolved saved registration still says what is happening.
        assertEquals("Finishing the last registration…",
            Registration.modeLockLine(registrationOpen = false, raidTableInUse = false, inRaid = false,
                launch = HostLaunchState.WAITING_FOR_DOCUMENTS, tournamentRunning = true))
        // Default: not running, as before.
        assertEquals("Cancel the registration first",
            Registration.modeLockLine(registrationOpen = true, raidTableInUse = false, inRaid = false, launch = ready))
    }

    /** Task 3 carry-over: a running (or finished) tournament's board never offers START nor says "Fill the bracket to start". */
    @Test fun aStartedBoardOffersNoStart() {
        val es = (1..8).map { e("p$it", "mage", it.toLong()) }
        for (status in listOf(TourneyStatus.RUNNING, TourneyStatus.DONE, TourneyStatus.CANCELLED)) {
            val b = Registration.board(Registration.view(t(status = status), es), Balance.default)
            assertFalse(b.canStart, "$status"); assertNull(b.startLine, "$status")
        }
        assertTrue(Registration.board(Registration.view(t(), es), Balance.default).canStart)
    }

    @Test fun aHostRowNamesItsClassNeverAnId() {
        val es = listOf(e("c", "mage", 1), e("p", "necromancer", 2), e("s", "", 3))
        val b = Registration.board(Registration.view(t(), es), Balance.default)
        assertEquals(listOf("Mage", "Hero", "Hero"), b.rows.map { it.className })
    }

    @Test fun theRemoveQuestionNamesTheHero() {
        assertEquals("Remove Vex from the tournament?", Registration.removeTitle("Vex"))
        assertEquals("Remove Vex from the tournament?", Registration.removeTitle("  Vex "))
        assertEquals("Remove this player from the tournament?", Registration.removeTitle(" "))
    }

    @Test fun hostTextHasTheBoothPingWords() {
        val x = Registration.hostText
        assertEquals("not linked", x.pingNotLinked)
        assertEquals("Bluetooth only: no ping", x.pingBluetooth)
        assertEquals("no ping (busy)", x.pingBusy)
        assertEquals("BOT", x.pingBot)
        assertEquals("Ping, round trip to this iPad, last 60 s", x.pingLegend)
        assertEquals("WATCHING ({n} of {cap})", x.watchingStrip)
        assertEquals("WAITING FOR A PARTNER", x.waitingForPartner)
        assertEquals("CHAMPIONS", x.championsTitle)
        assertEquals("CHAMPION", x.championTitle, "one champion (1v1) is not plural")
        assertEquals("{team} beat {other} in the final", x.championsLine)
    }

    @Test fun watchingStripFillsCountAndCap() {
        assertEquals("MATCH {n}", Registration.hostText.matchTitle)
        assertEquals("WIN", Registration.hostText.bracketWin)
        assertEquals("WATCHING (2 of 4)", Registration.watchingStripLine(2, 4))
        assertEquals("WATCHING (0 of 0)", Registration.watchingStripLine(0, 0))
    }

    @Test fun theHostScreenWords() {
        val x = Registration.hostText
        assertEquals("RAID", x.modeRaid); assertEquals("PVP TOURNAMENT", x.modeTournament)
        assertEquals("1V1", x.oneVOne); assertEquals("2V2", x.twoVTwo)
        assertEquals("OPEN REGISTRATION", x.open); assertEquals("REMOVE", x.remove); assertEquals("CANCEL TOURNAMENT", x.cancel)
        assertEquals("This entry can't come back into this tournament. This can't be undone.", x.removeMessage)
        assertEquals("Cancel this tournament?", x.cancelTitle)
        assertEquals("Every phone sees it was cancelled. Entries are kept for 24 hours, then removed.", x.cancelMessage)
        assertEquals("PVP TOURNAMENT", x.idleTitle); assertEquals("Pick 1V1 or 2V2, then OPEN REGISTRATION", x.idleLine)
        assertEquals("Could not cancel the tournament. Press CANCEL TOURNAMENT again.", x.cancelFailed)
        assertEquals("BOT", x.bot)
        listOf(x.removeConfirm, x.removeKeep, x.cancelConfirm, x.cancelKeep, x.opening, x.cancelling, x.format, x.entrants)
            .forEach { assertTrue(it.isNotBlank()) }
    }

    // ---- the phone's screen (Task 7) ----

    @Test fun thePhoneScreenWords() {
        val x = Registration.phoneText
        assertEquals("REGISTER", x.registerTitle); assertEquals("WITHDRAW", x.withdrawTitle)
        assertEquals("No tournament open right now. Ask at the booth.", x.empty)
        assertEquals("Pick or make a hero first.", x.noHero)
        assertEquals("TOURNAMENTS", x.heading)
        assertEquals("Could not save your entry. Try again.", x.writeFailed)
    }

    @Test fun theLadderHeadings() {
        val x = Registration.phoneText
        assertEquals("LADDER", x.ladder); assertEquals("YOUR PATH", x.yourPath)
        assertEquals("ALL MATCHES", x.allMatches); assertEquals("Up next", x.upNext); assertEquals("against", x.against); assertEquals("won", x.won)
    }

    @Test fun withoutAHeroThePhoneCantRegister() {
        val open = Registration.status(Registration.view(t(), emptyList()), emptyList(), "me", 7, 9)
        val none = Registration.withHero(open, hasHero = false)
        assertEquals("Pick or make a hero first.", none.line); assertFalse(none.canRegister)
        assertEquals(EntryState.NOT_REGISTERED, none.state)
        assertEquals(open, Registration.withHero(open, hasHero = true))
        // Every other state keeps its own line: being in, removed or closed doesn't depend on the shelf.
        val es = listOf(e("me", "mage", 1))
        val inIt = Registration.status(Registration.view(t(), es), es, "me", 7, 9)
        assertEquals(inIt, Registration.withHero(inIt, hasHero = false))
        val removed = Registration.status(Registration.view(t(removed = mapOf("me" to 1L)), es), es, "me", 7, 9)
        assertEquals(removed, Registration.withHero(removed, hasHero = false))
        val full = Registration.status(Registration.view(t(), (1..32).map { e("p$it", "mage", it.toLong()) }), emptyList(), "me", 7, 9)
        assertEquals(full, Registration.withHero(full, hasHero = false))
    }

    // ---- 2v2 on the phones (Task 9) ----

    @Test fun theTeamButtonsWords() {
        val x = Registration.phoneText
        assertEquals("CREATE A TEAM", x.createTeamTitle); assertEquals("JOIN A TEAM", x.joinTeamTitle)
        assertEquals("PLAY SOLO", x.playSoloTitle); assertEquals("LEAVE TEAM", x.leaveTeamTitle)
        assertEquals("TEAM CODE", x.codeLabel); assertEquals("Team code", x.codeAccessibility)
        assertEquals(Registration.GIVE_CODE, x.giveCode)
    }

    /**
     * JOIN / PLAY SOLO: before registering, and while solo, waiting or demoted (a switch rewrites the code); never in a team.
     * CREATE the same, but not while waiting: a new code would replace the one the creator already gave out.
     */
    @Test fun whoMayPickATeam() {
        val es = sixEntries2v2() + e("x", "rogue", 7, code = "MNPR", teamAt = 9)  // x took a full team's code: demoted
        val v = Registration.view(twoVTwo, es)
        fun s(me: String) = Registration.status(v, es, me, 7, 9)
        val newcomer = s("me")
        assertTrue(newcomer.canPickTeam); assertTrue(newcomer.canPlaySolo); assertTrue(newcomer.canRegister); assertTrue(newcomer.canCreateTeam)
        val waiting = s("h")
        assertEquals(TeamState.WAITING_FOR_PARTNER, waiting.teamState); assertTrue(waiting.canPickTeam); assertTrue(waiting.canPlaySolo)
        assertFalse(waiting.canCreateTeam, "a waiting creator keeps the code it gave out"); assertTrue(waiting.canLeaveTeam)
        assertEquals("KHAT", waiting.teamCode)
        val solo = s("s")
        assertTrue(solo.canPickTeam); assertFalse(solo.canPlaySolo, "already solo"); assertTrue(solo.canCreateTeam)
        val demoted = s("x")
        assertEquals(TeamState.DEMOTED, demoted.teamState); assertTrue(demoted.canPickTeam); assertTrue(demoted.canPlaySolo)
        assertTrue(demoted.canCreateTeam); assertFalse(demoted.canLeaveTeam)
        val team = s("a")
        assertFalse(team.canPickTeam); assertFalse(team.canPlaySolo); assertFalse(team.canCreateTeam)
        assertTrue(team.canLeaveTeam); assertTrue(team.canWithdraw)
        // without a hero a newcomer can't pick; a registered phone keeps its choices (its entry carries its hero)
        val noHero = Registration.withHero(newcomer, hasHero = false)
        assertFalse(noHero.canPickTeam); assertFalse(noHero.canPlaySolo); assertFalse(noHero.canCreateTeam)
        assertEquals(waiting, Registration.withHero(waiting, hasHero = false))
    }

    @Test fun oneVOneAndClosedNeverOfferTeams() {
        val es = listOf(e("a", "mage", 1))
        for (st in listOf(
            Registration.status(Registration.view(t(), es), es, "a", 7, 9),
            Registration.status(Registration.view(t(), es), es, "me", 7, 9),
            Registration.status(Registration.view(twoVTwo.copy(status = TourneyStatus.CANCELLED), es), es, "me", 7, 9),
            Registration.status(Registration.view(twoVTwo.copy(removed = mapOf("me" to 1L)), es), es, "me", 7, 9),
            Registration.status(Registration.view(twoVTwo.copy(rules = 8), es), es, "me", 7, 9),
        )) { assertFalse(st.canPickTeam); assertFalse(st.canPlaySolo); assertFalse(st.canCreateTeam) }
        // a full 2v2 tournament: an outsider and a phone on the waiting list pick nothing
        val full = (1..33).map { e("p" + it.toString().padStart(2, '0'), "mage", it.toLong()) }
        val v = Registration.view(twoVTwo, full)
        assertFalse(Registration.status(v, full, "newcomer", 7, 9).canPickTeam)
        assertFalse(Registration.status(v, full, "p33", 7, 9).canPickTeam)
        assertFalse(Registration.status(v, full, "newcomer", 7, 9).canCreateTeam)
        assertFalse(Registration.status(v, full, "p33", 7, 9).canCreateTeam)
    }

    /** The host removes one member of a complete team: the other waits for a partner again, with the same code. */
    @Test fun aRemovedMemberOfAFullTeamLeavesThePartnerWaiting() {
        val es = sixEntries2v2()
        val v = Registration.view(twoVTwo.copy(removed = mapOf("b" to 50L)), es)
        assertEquals(listOf(listOf("c", "d")), v.teams.map { it.members.sorted() })
        val a = Registration.status(v, es, "a", 7, 9)
        assertEquals(TeamState.WAITING_FOR_PARTNER, a.teamState); assertEquals("Waiting for your partner · code MNPR", a.teamLine)
        assertEquals("MNPR", a.teamCode); assertFalse(a.canCreateTeam); assertTrue(a.canLeaveTeam)
        assertEquals(EntryState.REMOVED, Registration.status(v, es, "b", 7, 9).state)
        assertEquals("Waiting for a partner · MNPR", Registration.board(v, Balance.default).rows.first { it.playerId == "a" }.teamLine)
        // the removed member's code no longer fills the team: a third phone may join it
        assertEquals(JoinCheck.OK, Registration.joinCheck(v, "MNPR", "q"))
    }

    /**
     * A code carried only by an entry over the 32 limit still counts (the waiting list is live): JOIN says OK, and the
     * joiner waits for a partner until the creator gets a place.
     */
    @Test fun aCodeHeldOnlyOverTheLimitCanBeJoined() {
        val es = (1..32).map { e("p" + it.toString().padStart(2, '0'), "mage", it.toLong()) } + e("w", "rogue", 40, code = "KHAT")
        val v = Registration.view(twoVTwo, es)
        assertEquals(listOf("w"), v.overLimit.map { it.playerId })
        assertEquals(JoinCheck.OK, Registration.joinCheck(v, "KHAT", "q"))
        assertEquals(EntryState.FULL, Registration.status(v, es, "w", 7, 9).state)
        assertEquals(JoinCheck.OWN_TEAM, Registration.joinCheck(v, "KHAT", "w"))
    }

    /** The 32 limit falls between two who took one code: no team; the counted one waits, the other is on the waiting list. */
    @Test fun aTeamSplitByTheLimit() {
        val es = (1..31).map { e("p" + it.toString().padStart(2, '0'), "mage", it.toLong()) } +
            e("c", "cleric", 32, code = "KHAT") + e("w", "rogue", 33, code = "KHAT")
        val v = Registration.view(twoVTwo, es)
        assertEquals(32, v.accepted.size); assertEquals(listOf("w"), v.overLimit.map { it.playerId })
        assertTrue(v.teams.isEmpty()); assertTrue(v.demoted.isEmpty())
        val c = Registration.status(v, es, "c", 7, 9)
        assertEquals(TeamState.PARTNER_ON_WAITING_LIST, c.teamState); assertEquals("KHAT", c.teamCode)
        assertEquals("Your partner is on the waiting list · code KHAT", c.teamLine)
        assertTrue(c.canLeaveTeam); assertFalse(c.canCreateTeam)
        // the code is not offered to anyone else: joinCheck and the status agree
        assertEquals(JoinCheck.TEAM_FULL, Registration.joinCheck(v, "KHAT", "q"))
        assertEquals(EntryState.FULL, Registration.status(v, es, "w", 7, 9).state)
        val rows = Registration.board(v, Balance.default).rows
        assertEquals("Partner on the waiting list · KHAT", rows.first { it.playerId == "c" }.teamLine)
        assertTrue(rows.first { it.playerId == "w" }.overLimit)
        // a place opens (one of the first 31 withdraws): the two are a team
        val opened = es.map { if (it.playerId == "p01") it.copy(withdrawn = true) else it }
        val after = Registration.view(twoVTwo, opened)
        assertEquals(listOf(listOf("c", "w")), after.teams.map { it.members.sorted() })
    }

    /** The code field: upper-cases as typed, keeps letters only, at most 4 ("kh at" reads KHAT, as the Raid CODE field). */
    @Test fun theCodeFieldAsTyped() {
        assertEquals("KHAT", Registration.typedCode("kh at"))
        assertEquals("KHAT", Registration.typedCode(" khat "))
        assertEquals("KHAT", Registration.typedCode("khatx"))
        assertEquals("KH", Registration.typedCode("k-h1"))
        assertEquals("", Registration.typedCode(""))
        assertEquals("ABCD", Registration.typedCode("abcd"))       // B is a letter outside the alphabet: no team has it
        assertEquals(JoinCheck.NO_SUCH_TEAM, Registration.joinCheck(Registration.view(twoVTwo, emptyList()), Registration.typedCode("abcd"), "p"))
    }

    /** A hero change passes no code (null): the entry keeps its team. After a withdrawal there is nothing to keep. */
    @Test fun aNullCodeKeepsTheTeam() {
        val inTeam = Registration.nextEntry(null, "T", "p1", hero("Vex"), "khat", false, 7, 9, 1_000)
        val heroChange = Registration.nextEntry(inTeam, "T", "p1", hero("Mara"), null, false, 7, 9, 2_000)
        assertEquals("KHAT", heroChange.teamCode); assertEquals(1_000, heroChange.teamAtMs); assertEquals("Mara", heroChange.name)
        assertEquals("", Registration.nextEntry(null, "T", "p1", hero("Vex"), null, false, 7, 9, 3_000).teamCode)
        val w = Registration.nextEntry(inTeam, "T", "p1", hero("Vex"), null, true, 7, 9, 4_000)
        assertEquals("", w.teamCode)
        assertEquals("", Registration.nextEntry(w, "T", "p1", hero("Vex"), null, false, 7, 9, 5_000).teamCode)
        // another tournament's entry is no previous entry: nothing to keep
        assertEquals("", Registration.nextEntry(inTeam, "U", "p1", hero("Vex"), null, false, 7, 9, 6_000).teamCode)
    }

    /** A code is free again once no entry carries it (a withdrawal or LEAVE TEAM clears it). */
    @Test fun aClearedCodeCanBeIssuedAgain() {
        val x = Registration.newTeamCode(Registration.view(twoVTwo, emptyList()), emptyList(), 7)
        val carrying = listOf(e("a", "mage", 1, code = x))
        assertTrue(Registration.newTeamCode(Registration.view(twoVTwo, carrying), carrying, 7) != x)
        // the creator withdrew: nextEntry cleared the code, so the same seed issues it again
        val gone = listOf(Registration.nextEntry(carrying[0], "T", "a", hero("Aldo"), x, true, 7, 9, 2))
        assertEquals(x, Registration.newTeamCode(Registration.view(twoVTwo, gone), gone, 7))
        val left = listOf(Registration.nextEntry(carrying[0], "T", "a", hero("Aldo"), "", false, 7, 9, 2))
        assertEquals(x, Registration.newTeamCode(Registration.view(twoVTwo, left), left, 7))
    }

    /** The walk of Task 9, entry by entry: create, join typed loosely, a third phone, solo, leave. */
    @Test fun aTeamMadeAndLeftOnThePhones() {
        val creator = Registration.nextEntry(null, "T", "c", hero("Cara"), "KHAT", false, 7, 9, 10)
        var es = listOf(creator)
        var v = Registration.view(twoVTwo, es)
        assertEquals("Waiting for your partner · code KHAT", Registration.status(v, es, "c", 7, 9).teamLine)
        assertEquals(JoinCheck.OK, Registration.joinCheck(v, Registration.typedCode("kh at"), "p"))
        val partner = Registration.nextEntry(null, "T", "p", hero("Pell"), Registration.typedCode("kh at"), false, 7, 9, 20)
        es = listOf(creator, partner)
        v = Registration.view(twoVTwo, es)
        assertEquals("Team: Cara & Pell", Registration.status(v, es, "c", 7, 9).teamLine)
        assertEquals("Team: Cara & Pell", Registration.status(v, es, "p", 7, 9).teamLine)
        assertEquals(JoinCheck.TEAM_FULL, Registration.joinCheck(v, "KHAT", "q"))
        val solo = Registration.nextEntry(null, "T", "q", hero("Quin"), "", false, 7, 9, 30)
        es = es + solo
        v = Registration.view(twoVTwo, es)
        val b = Registration.board(v, Balance.default)
        assertEquals("1 team ready · 1 solo player (paired at the start)", b.teamsLine); assertEquals("Solos: 1 Mage", b.solosLine)
        // the partner leaves the team: still registered (same place in line), solo; the creator waits again
        val left = Registration.nextEntry(partner, "T", "p", hero("Pell"), "", false, 7, 9, 40)
        assertEquals(20, left.registeredAtMs); assertFalse(left.withdrawn)
        es = listOf(creator, left, solo)
        v = Registration.view(twoVTwo, es)
        assertEquals(TeamState.SOLO, Registration.status(v, es, "p", 7, 9).teamState)
        assertEquals("Waiting for your partner · code KHAT", Registration.status(v, es, "c", 7, 9).teamLine)
        assertEquals("Waiting for a partner · KHAT", Registration.board(v, Balance.default).rows.first { it.playerId == "c" }.teamLine)
        assertEquals(3, v.accepted.size)
    }

    // ---- adversarial review fixes (F2, F3, F4, F5, F6, F7) ----

    /** F7: whenever a counted creator is told its partner waits, joinCheck refuses the code, and the other way round. */
    @Test fun joinCheckAndTheStatusAgreeAcrossTheLimit() {
        val head = (1..31).map { e("p" + it.toString().padStart(2, '0'), "mage", it.toLong()) }
        // a counted creator alone: WAITING_FOR_PARTNER, and the code is joinable
        val alone = head + e("c", "cleric", 32, code = "KHAT", creator = true)
        val v1 = Registration.view(twoVTwo, alone)
        assertEquals(TeamState.WAITING_FOR_PARTNER, Registration.status(v1, alone, "c", 7, 9).teamState)
        assertEquals(JoinCheck.OK, Registration.joinCheck(v1, "KHAT", "q"))
        // its partner over the limit: PARTNER_ON_WAITING_LIST, the code is full for everyone else
        val split = alone + e("w", "rogue", 33, code = "KHAT")
        val v2 = Registration.view(twoVTwo, split)
        assertEquals(TeamState.PARTNER_ON_WAITING_LIST, Registration.status(v2, split, "c", 7, 9).teamState)
        assertEquals(JoinCheck.TEAM_FULL, Registration.joinCheck(v2, "KHAT", "q"))
        // a counted pair is a team (not affected by a third carrier over the limit)
        val pair = head.drop(1) + e("c", "cleric", 32, code = "KHAT", creator = true) + e("b", "rogue", 32, code = "KHAT") +
            e("w", "rogue", 40, code = "KHAT")
        val v3 = Registration.view(twoVTwo, pair)
        assertEquals(TeamState.TEAM, Registration.status(v3, pair, "c", 7, 9).teamState)
        assertEquals(JoinCheck.TEAM_FULL, Registration.joinCheck(v3, "KHAT", "q"))
    }

    /** F5: the creator keeps its team even when two joiners' clocks put them earlier. */
    @Test fun theCreatorAlwaysKeepsItsTeam() {
        val es = listOf(
            e("c", "mage", 100, code = "KHAT", teamAt = 120, creator = true),
            e("p", "rogue", 30, code = "KHAT", teamAt = 30), e("s", "cleric", 35, code = "KHAT", teamAt = 35),
        )
        val v = Registration.view(twoVTwo, es)
        assertEquals(listOf(listOf("c", "p")), v.teams.map { it.members.sorted() }); assertEquals(listOf("s"), v.demoted)
        assertEquals(TeamState.TEAM, Registration.status(v, es, "c", 7, 9).teamState)
        assertEquals("Team: Cara & Pell", Registration.status(v, es, "p", 7, 9).teamLine)   // the creator named first
        assertEquals(TeamState.DEMOTED, Registration.status(v, es, "s", 7, 9).teamState)
        // without the flag (an older build's entries) the order by time is kept
        val old = es.map { it.copy(teamCreator = false) }
        assertEquals(listOf(listOf("p", "s")), Registration.view(twoVTwo, old).teams.map { it.members.sorted() })
    }

    /** F5: CREATE A TEAM writes the flag; a hero change keeps it; another code, solo or a withdrawal drop it. */
    @Test fun nextEntryCarriesTheCreatorFlag() {
        val created = Registration.nextEntry(null, "T", "c", hero("Cara"), "KHAT", false, 7, 9, 10, createsTeam = true)
        assertTrue(created.teamCreator)
        assertTrue(Registration.nextEntry(created, "T", "c", hero("Mara"), null, false, 7, 9, 20).teamCreator)
        assertFalse(Registration.nextEntry(created, "T", "c", hero("Cara"), "XYCD", false, 7, 9, 30).teamCreator)
        assertFalse(Registration.nextEntry(created, "T", "c", hero("Cara"), "", false, 7, 9, 30).teamCreator)
        assertFalse(Registration.nextEntry(created, "T", "c", hero("Cara"), "KHAT", true, 7, 9, 30).teamCreator)
        assertFalse(Registration.nextEntry(null, "T", "p", hero("Pell"), "KHAT", false, 7, 9, 10).teamCreator)   // a join
        assertFalse(Registration.nextEntry(null, "T", "p", hero("Pell"), "", false, 7, 9, 10, createsTeam = true).teamCreator)
    }

    /** F4: a phone whose clock is behind never stamps below the tournament's createdAt, nor before what it sees. */
    @Test fun nextEntryClampsASlowClock() {
        val tt = t(format = TourneyFormat.TWO_V_TWO, createdAt = 1_000_000)
        val es = listOf(e("a", "mage", 1_000_500, code = "KHAT", teamAt = 1_000_600, creator = true), e("b", "rogue", 1_000_700))
        val v = Registration.view(tt, es)
        // a day behind: registeredAt after everyone this phone sees, so it can't jump the line
        val late = Registration.nextEntry(null, "T", "me", hero("Vex"), "", false, 7, 9, 10, view = v)
        assertEquals(1_000_701, late.registeredAtMs)
        assertTrue(late.registeredAtMs >= tt.createdAtMs)
        // joining a code: teamAt after the code's carriers
        val join = Registration.nextEntry(null, "T", "me", hero("Vex"), "KHAT", false, 7, 9, 10, view = v)
        assertEquals(1_000_601, join.teamAtMs)
        // nobody registered yet: createdAt is the floor
        val first = Registration.nextEntry(null, "T", "me", hero("Vex"), "", false, 7, 9, 10, view = Registration.view(tt, emptyList()))
        assertEquals(1_000_000, first.registeredAtMs); assertEquals(1_000_000, first.teamAtMs)
        // a good clock is kept as it is
        assertEquals(2_000_000, Registration.nextEntry(null, "T", "me", hero("Vex"), "", false, 7, 9, 2_000_000, view = v).registeredAtMs)
        // a kept time below createdAt (an older build) is raised to it; one above it is kept
        val old = e("me", "mage", 5, code = "KHAT", teamAt = 6)
        val heroChange = Registration.nextEntry(old, "T", "me", hero("Vex"), null, false, 7, 9, 3_000_000, view = v)
        assertEquals(1_000_000, heroChange.registeredAtMs); assertEquals(1_000_000, heroChange.teamAtMs)
        val kept = Registration.nextEntry(late, "T", "me", hero("Mara"), null, false, 7, 9, 3_000_000, view = v)
        assertEquals(late.registeredAtMs, kept.registeredAtMs)
        // my own entry and another tournament's view are no floor
        val mine = Registration.view(tt, es + late)
        assertEquals(1_000_701, Registration.nextEntry(null, "T", "me", hero("Vex"), "", false, 7, 9, 10, view = mine).registeredAtMs)
        assertEquals(10, Registration.nextEntry(null, "U", "me", hero("Vex"), "", false, 7, 9, 10, view = v).registeredAtMs)
    }

    /** F6: once the demoted phone clears its code, it is a plain solo and retyping the code says the team is full. */
    @Test fun aDemotedEntryThatClearsItsCodeIsSolo() {
        val es = listOf(e("c", "mage", 1, code = "KHAT", creator = true), e("p", "rogue", 2, code = "KHAT"), e("s", "cleric", 3, code = "KHAT"))
        val v = Registration.view(twoVTwo, es)
        val demoted = Registration.status(v, es, "s", 7, 9)
        assertEquals(TeamState.DEMOTED, demoted.teamState); assertEquals(Registration.DEMOTED_LINE, demoted.teamLine)
        val cleared = Registration.nextEntry(es[2], "T", "s", hero("Sora"), "", false, 7, 9, 10, view = v)
        assertEquals("", cleared.teamCode); assertEquals(3, cleared.registeredAtMs)   // same place in line
        val after = listOf(es[0], es[1], cleared)
        val v2 = Registration.view(twoVTwo, after)
        assertEquals(TeamState.SOLO, Registration.status(v2, after, "s", 7, 9).teamState)
        assertEquals(JoinCheck.TEAM_FULL, Registration.joinCheck(v2, "KHAT", "s"))
        // the partner leaves: the demoted phone is no longer pulled into the team
        val left = listOf(es[0], Registration.nextEntry(es[1], "T", "p", hero("Pell"), "", false, 7, 9, 20), cleared)
        val v3 = Registration.view(twoVTwo, left)
        assertTrue(v3.teams.isEmpty())
        assertEquals(TeamState.WAITING_FOR_PARTNER, Registration.status(v3, left, "c", 7, 9).teamState)
        assertEquals(TeamState.SOLO, Registration.status(v3, left, "s", 7, 9).teamState)
    }

    /** F2 / F3: OPEN REGISTRATION is greyed by the Raid table with the mode switch's line; the JOIN CODE gives way. */
    @Test fun openIsLockedByTheRaidTable() {
        assertEquals("Finish or leave the raid first", Registration.openLockLine(raidTableInUse = true))
        assertNull(Registration.openLockLine(raidTableInUse = false))
        assertEquals(Registration.modeLockLine(false, true, true, HostLaunchState.READY), Registration.openLockLine(true))
        assertEquals("Raid is paused during the tournament", Registration.hostText.raidPaused)
    }

    // ---- fix5 ----

    /** N1: a phone updated after it registered is still counted by the host, so it can withdraw (and only then). */
    @Test fun anUpdatedPhoneCanWithdrawTheEntryTheHostStillCounts() {
        val es = listOf(e("me", "mage", 1), e("p", "rogue", 2))
        val v = Registration.view(t(), es)
        assertEquals(2, v.accepted.size)                                    // the host counts it (old versions match)
        val s = Registration.status(v, es, "me", 8, 9)                      // this phone now plays rules 8
        assertEquals(EntryState.NEEDS_UPDATE, s.state); assertTrue(s.canWithdraw); assertFalse(s.canRegister)
        assertEquals("This phone and the host run different versions of Rune Raid. Update both to play, or WITHDRAW to free your place.", s.line)
        // its withdrawal is written with this phone's versions: the host stops counting it
        val w = Registration.nextEntry(es[0], "T", "me", hero("Vex"), "", true, 8, 9, 10, view = v)
        val after = listOf(w, es[1])
        assertEquals(listOf("p"), Registration.view(t(), after).accepted.map { it.playerId })
        val gone = Registration.status(Registration.view(t(), after), after, "me", 8, 9)
        assertEquals(EntryState.NEEDS_UPDATE, gone.state); assertFalse(gone.canWithdraw)
        // a phone with no entry there still only reads "update"
        val outsider = Registration.status(v, es, "q", 8, 9)
        assertFalse(outsider.canWithdraw); assertEquals("Update Rune Raid on this phone and the host to enter this tournament.", outsider.line)
    }

    /** N4: OPEN REGISTRATION says why it is greyed while Ditto isn't running; a failed OPEN has its own line. */
    @Test fun openSaysWhenSyncIsNotRunning() {
        assertEquals("Waiting for sync to start. Relaunch the host if this stays.", Registration.openLockLine(false, syncRunning = false))
        assertEquals("Finish or leave the raid first", Registration.openLockLine(true, syncRunning = false))   // the table first
        assertNull(Registration.openLockLine(false, syncRunning = true))
        assertEquals("Could not open the registration. Press OPEN REGISTRATION again.", Registration.hostText.openFailed)
    }

    /** N5: REMOVE is keyed by player id, and its question promises only that (CLEAR PLAYERS gives the phone a new id). */
    @Test fun theRemoveQuestionPromisesWhatTheRuleDoes() {
        val t = t(removed = mapOf("p1" to 50L))
        val fresh = listOf(e("p1", "mage", 10), e("p2", "mage", 60))       // p2: the same phone after CLEAR PLAYERS
        assertEquals(EntryState.REMOVED, Registration.status(Registration.view(t, fresh), fresh, "p1", 7, 9).state)
        assertEquals(listOf("p2"), Registration.view(t, fresh).accepted.map { it.playerId })
        assertEquals("This entry can't come back into this tournament. This can't be undone.", Registration.hostText.removeMessage)
        assertFalse("register again" in Registration.hostText.removeMessage)
    }

    /** 31 counted fillers registered first, then the entries of a test; f01 withdraws to open a place. */
    private fun fillers(n: Int = 31) = (1..n).map { e("f" + it.toString().padStart(2, '0'), "mage", it.toLong()) }

    /**
     * M1 (restated in fix6): a phone that misses some entries puts the 32 cut elsewhere, but it picks the same team as the
     * host. A (creator), then C (#32, took KHAT at 60), then B (#33, waiting list, took KHAT at 55): C is A's partner (it
     * is ahead in line), so the counted team stands; B is demoted on every device, with or without the two missing fillers.
     */
    @Test fun aPartialViewPicksTheHostsTeam() {
        val a = e("a", "warrior", 0, code = "KHAT", teamAt = 0, creator = true)
        val c = e("c", "cleric", 40, code = "KHAT", teamAt = 60)
        val b = e("b", "rogue", 50, code = "KHAT", teamAt = 55)
        val full = listOf(a) + fillers(30) + c + b
        val vFull = Registration.view(twoVTwo, full)
        assertEquals(listOf("b"), vFull.overLimit.map { it.playerId })
        val partial = full.filter { it.playerId != "f01" && it.playerId != "f02" }
        val vPart = Registration.view(twoVTwo, partial)
        assertTrue(vPart.overLimit.isEmpty())                              // here B looks counted
        for ((v, es) in listOf(vFull to full, vPart to partial)) {
            assertEquals(TeamState.DEMOTED, Registration.status(v, es, "b", 7, 9).teamState)
            assertEquals(listOf("b"), v.demoted)
            assertEquals(listOf(listOf("a", "c")), v.teams.map { it.members.sorted() })
            assertEquals("Team: Aldo & Cara", Registration.status(v, es, "a", 7, 9).teamLine)
        }
        assertEquals(EntryState.FULL, Registration.status(vFull, full, "b", 7, 9).state)
    }

    /**
     * M2: a team shown on screen never breaks when a place opens. A (creator) and C counted, B on the waiting list with
     * the same code taken earlier (fix6: the place in line decides): A & C are the team, B is demoted; when f01 withdraws
     * B moves up and A & C stay the team.
     */
    @Test fun aPlaceOpeningNeverBreaksAShownTeam() {
        val a = e("a", "warrior", 0, code = "KHAT", teamAt = 0, creator = true)
        val c = e("c", "cleric", 40, code = "KHAT", teamAt = 200)
        val b = e("b", "rogue", 50, code = "KHAT", teamAt = 150)           // took the code earlier, from the waiting list
        val es = listOf(a) + fillers(30) + c + b
        val before = Registration.view(twoVTwo, es)
        assertEquals(listOf("b"), before.overLimit.map { it.playerId })
        val opened = es.map { if (it.playerId == "f01") it.copy(withdrawn = true) else it }
        val after = Registration.view(twoVTwo, opened)
        assertTrue(after.overLimit.isEmpty())
        // the code's team is A & C in both looks (C is ahead in line): the waiting-list entry never takes it
        assertEquals(listOf(listOf("a", "c")), before.teams.map { it.members.sorted() })
        assertEquals(TeamState.TEAM, Registration.status(before, es, "a", 7, 9).teamState)
        assertEquals(TeamState.DEMOTED, Registration.status(before, es, "b", 7, 9).teamState)
        assertEquals(listOf(listOf("a", "c")), after.teams.map { it.members.sorted() })
        assertEquals(TeamState.DEMOTED, Registration.status(after, opened, "b", 7, 9).teamState)
        // and a team of two counted entries keeps its members when a later taker moves up from the waiting list
        val late = e("w", "rogue", 50, code = "KHAT", teamAt = 300)
        val es2 = listOf(a) + fillers(30) + c + late
        val shown = Registration.view(twoVTwo, es2)
        assertEquals(listOf(listOf("a", "c")), shown.teams.map { it.members.sorted() })
        val es2Opened = es2.map { if (it.playerId == "f01") it.copy(withdrawn = true) else it }
        val stays = Registration.view(twoVTwo, es2Opened)
        assertEquals(listOf(listOf("a", "c")), stays.teams.map { it.members.sorted() }); assertEquals(listOf("w"), stays.demoted)
    }

    // ---- fix6 ----

    /**
     * P1: J1 (registered solo early, counted) and W (the 33rd, waiting list) join creator C's code in the same second, W's
     * clock a little earlier. The counted taker wins: C & J1 are the team, W is demoted (it clears its code), J1 is never
     * told the team is full.
     */
    @Test fun aCountedTakerIsAheadOfTheWaitingList() {
        val c = e("c", "cleric", 5, code = "KHAT", teamAt = 5, creator = true)
        val j1 = e("p", "rogue", 1, code = "KHAT", teamAt = 1_001)
        val w = e("w", "rogue", 1_000, code = "KHAT", teamAt = 1_000)
        val x = e("q", "mage", 999)
        val es = fillers(29).map { it.copy(registeredAtMs = it.registeredAtMs + 10) } + c + j1 + x + w
        val v = Registration.view(twoVTwo, es)
        assertEquals(listOf("w"), v.overLimit.map { it.playerId })
        assertEquals(listOf(listOf("c", "p")), v.teams.map { it.members.sorted() }); assertEquals(listOf("w"), v.demoted)
        assertEquals("Team: Cara & Pell", Registration.status(v, es, "p", 7, 9).teamLine)
        val ws = Registration.status(v, es, "w", 7, 9)
        assertEquals(EntryState.FULL, ws.state); assertEquals(TeamState.DEMOTED, ws.teamState)
        assertEquals(Registration.DEMOTED_LINE, ws.teamLine); assertEquals("", ws.teamCode); assertFalse(ws.canLeaveTeam)
        assertTrue(ws.canWithdraw)
    }

    /**
     * P2: a third taker on the waiting list is DEMOTED too, so it clears its code (the clients' `leaveFullTeams` reads
     * the status) and never becomes J1's partner when C leaves.
     */
    @Test fun aWaitingListThirdTakerIsDemotedAndClears() {
        val c = e("c", "cleric", 30, code = "KHAT", creator = true)
        val j1 = e("p", "rogue", 31, code = "KHAT")
        val w = e("w", "rogue", 40, code = "KHAT", teamAt = 35)
        val es = fillers(30) + c + j1 + w
        val v = Registration.view(twoVTwo, es)
        assertEquals(TeamState.TEAM, Registration.status(v, es, "p", 7, 9).teamState)
        assertEquals(TeamState.DEMOTED, Registration.status(v, es, "w", 7, 9).teamState); assertEquals(listOf("w"), v.demoted)
        // W clears its code (keeping its place in line); then C leaves: J1 waits alone, W is not pulled in
        val cleared = Registration.nextEntry(w, "T", "w", hero("Wren"), "", false, 7, 9, 50, view = v)
        assertEquals(40, cleared.registeredAtMs)
        val left = fillers(30) + Registration.nextEntry(c, "T", "c", hero("Cara"), "", false, 7, 9, 60) + j1 + cleared
        val v2 = Registration.view(twoVTwo, left)
        assertEquals(TeamState.WAITING_FOR_PARTNER, Registration.status(v2, left, "p", 7, 9).teamState)
        assertEquals(TeamState.NONE, Registration.status(v2, left, "w", 7, 9).teamState)
    }

    /**
     * Q1 / R3: an entry on the waiting list keeps its team next to the FULL line: a creator alone shows its code (and can
     * be joined by a registered player), a member of a split team shows its team; both can LEAVE TEAM.
     */
    @Test fun aWaitingListEntryShowsItsTeam() {
        val alone = fillers(32) + e("a", "warrior", 40, code = "KHAT", creator = true)
        val v1 = Registration.view(twoVTwo, alone)
        val a = Registration.status(v1, alone, "a", 7, 9)
        assertEquals(EntryState.FULL, a.state); assertEquals("This tournament is full. You're next in line if a place opens.", a.line)
        assertEquals(TeamState.WAITING_FOR_PARTNER, a.teamState); assertEquals("KHAT", a.teamCode); assertTrue(a.canLeaveTeam)
        assertEquals("Waiting for your partner · code KHAT · ${Registration.FULL_WAITING}", a.teamLine)
        assertFalse(a.canPickTeam); assertFalse(a.canCreateTeam); assertTrue(a.canWithdraw)
        assertEquals(JoinCheck.OK, Registration.joinCheck(v1, "KHAT", "f05"))
        // a counted solo joins it: the counted one waits for its partner on the list, the listed one shows the team
        val joined = alone.map { if (it.playerId == "f05") it.copy(teamCode = "KHAT", teamAtMs = 50) else it }
        val v2 = Registration.view(twoVTwo, joined)
        val j = Registration.status(v2, joined, "f05", 7, 9)
        assertEquals(TeamState.PARTNER_ON_WAITING_LIST, j.teamState); assertEquals("Your partner is on the waiting list · code KHAT", j.teamLine)
        val a2 = Registration.status(v2, joined, "a", 7, 9)
        assertEquals(EntryState.FULL, a2.state); assertEquals(TeamState.TEAM, a2.teamState)
        assertEquals("Team: Aldo & F05", a2.teamLine); assertEquals("KHAT", a2.teamCode); assertTrue(a2.canLeaveTeam)
        // with no code it reads only the FULL line, as before
        val solo = fillers(32) + e("s", "cleric", 40)
        val s = Registration.status(Registration.view(twoVTwo, solo), solo, "s", 7, 9)
        assertEquals(TeamState.NONE, s.teamState); assertNull(s.teamLine); assertFalse(s.canLeaveTeam)
        // 1v1 keeps no team on the waiting list
        val one = fillers(32) + e("a", "warrior", 40, code = "KHAT")
        assertNull(Registration.status(Registration.view(t(), one), one, "a", 7, 9).teamLine)
    }

    /** Q2: once 32 are counted, a waiting creator is told only a registered player can still join it. */
    @Test fun aWaitingCodeSaysWhenOnlyARegisteredPlayerCanJoin() {
        val es = fillers(31) + e("c", "cleric", 40, code = "KHAT", creator = true)
        val c = Registration.status(Registration.view(twoVTwo, es), es, "c", 7, 9)
        assertEquals(TeamState.WAITING_FOR_PARTNER, c.teamState)
        assertEquals("Waiting for your partner · code KHAT · The tournament is full: only a player already in the 32 can join you", c.teamLine)
        val roomy = fillers(30) + e("c", "cleric", 40, code = "KHAT", creator = true)
        assertEquals("Waiting for your partner · code KHAT", Registration.status(Registration.view(twoVTwo, roomy), roomy, "c", 7, 9).teamLine)
        // a phone with no entry can't take the code then: it reads the FULL line
        assertEquals(EntryState.FULL, Registration.status(Registration.view(twoVTwo, es), es, "q", 7, 9).state)
    }

    /** P5 / R2: the host's launch words: the seats-paused line, and a held cancel that is tried again. */
    @Test fun theLaunchPauseWords() {
        assertEquals("Raid opens once the last registration is closed", Registration.hostText.raidStarting)
        assertEquals("Could not close the last registration yet. Trying again; relaunch the host if this stays.",
            Registration.hostLaunchLine(HostLaunchState.HELD_CANCEL_FAILED))
        assertEquals(Registration.hostLaunchLine(HostLaunchState.HELD_CANCEL_FAILED), Registration.hostLaunchLine(HostLaunchState.HELD_NO_SYNC))
    }

    /** fix6b (review 6): a waiting-list 2v2 row on the host says what its phone says about its team. */
    @Test fun aWaitingListHostRowNamesItsTeam() {
        val es = fillers(31) + e("c", "cleric", 32, code = "KHAT", creator = true) + e("w", "rogue", 40, code = "KHAT") +
            e("x", "mage", 41, code = "KHAT") + e("y", "warrior", 42, code = "XYCD") + e("z", "mage", 43)
        val rows = Registration.board(Registration.view(twoVTwo, es), Balance.default).rows.associateBy { it.playerId }
        assertEquals("Partner on the waiting list · KHAT", rows.getValue("c").teamLine)
        assertEquals("Over the limit of 32 · Team: Cara & W", rows.getValue("w").teamLine)
        assertEquals("Over the limit of 32 · Solo (team was full)", rows.getValue("x").teamLine)
        assertEquals("Over the limit of 32 · Waiting for a partner · XYCD", rows.getValue("y").teamLine)
        assertEquals("Over the limit of 32", rows.getValue("z").teamLine)
        // 1v1 keeps the bare line
        val one = fillers(32) + e("y", "warrior", 42, code = "XYCD")
        assertEquals("Over the limit of 32", Registration.board(Registration.view(t(), one), Balance.default).rows.last().teamLine)
        // the waiting list's demoted id is not in toPair (demoted is not a subset of accepted)
        val v = Registration.view(twoVTwo, es)
        assertTrue("x" in v.demoted); assertFalse(v.toPair.any { it.playerId == "x" })
    }

    @Test fun theHostNamesTheSmallerBracket() {
        val es = (1..10).map { e("p" + it.toString().padStart(2, '0'), "mage", it.toLong()) }
        val v = Registration.view(t(), es)
        assertEquals("10 registered · 6 more fill a bracket of 16, or remove 2 to play a bracket of 8", Registration.board(v, Balance.default).countLine)
        assertEquals("10 registered · 6 more fill a bracket of 16",
            Registration.lobby(listOf(v.tournament), es, "me", 7, 9, setOf("pk"), 0).single().line)
        val e8 = es.take(8)
        assertEquals("8 registered · bracket of 8 ready", Registration.board(Registration.view(t(), e8), Balance.default).countLine)
        val b = Registration.board(Registration.view(t(), e8), Balance.default)
        assertTrue(b.canStart); assertEquals("8 players · 7 matches · about 25 minutes", b.startLine)
        val b7 = Registration.board(Registration.view(t(), es.take(7)), Balance.default)
        assertFalse(b7.canStart); assertEquals("Fill the bracket to start", b7.startLine)
        assertNull(Registration.board(Registration.view(t(), emptyList()), Balance.default).startLine)
        val two = Registration.board(Registration.view(twoVTwo, (1..10).map { e("q$it", "mage", it.toLong()) }), Balance.default)
        assertEquals("10 registered · 6 more players fill a bracket of 8 teams, or remove 2 to play a bracket of 4 teams", two.countLine)
    }

    @Test fun theStartWordsAreTheBriefs() {
        val h = Registration.hostText
        assertEquals("START TOURNAMENT", h.start); assertEquals("Start the tournament?", h.startTitle)
        assertEquals("Registration closes and the bracket is drawn. Nobody can join, leave or change hero after this.", h.startMessage)
        assertEquals("Start", h.startConfirm); assertEquals("Not yet", h.startKeep)
        assertEquals("Starting the tournament…", h.starting)
        assertEquals("Could not start the tournament. Press START TOURNAMENT again.", h.startFailed)
        assertEquals("Fill the bracket to start", h.startLocked); assertEquals("The bracket is no longer full.", h.notFullAnyMore)
        assertEquals("LADDER", h.ladder); assertEquals("CHAMPION", h.champion); assertEquals("To be decided", h.championTbd)
        assertEquals("Every phone sees it was cancelled. The bracket is kept for 24 hours, then removed.", h.cancelRunningMessage)
        assertEquals("NEW TOURNAMENT", h.newTournament)
    }

    /** Phase 7, Decision 11: 2v2 matches play, so the lock's words are gone from the host's screens. */
    @Test fun the2v2LockIsGone() {
        val all = Registration.hostText.toString() + Registration.phoneText.toString()
        assertFalse("aren't playable yet" in all)
        assertFalse("come in a later build" in all)
    }
}
