import Testing
import RRFormat

/// The phone lobby's selection and the `RR_TOURNEY=register` target (`Tourney.Pick`), and whether an entry already
/// carries a hero (`Tourney.EntryDoc.carries`).
struct TourneyPickTests {
    /// Kotlin twin `TourneyPickTest.writableLeavesStartedTournamentsAlone`, same vectors.
    @Test func writableLeavesStartedTournamentsAlone() {
        let stages: [String: Tourney.Status] = ["a": .registration, "b": .running, "c": .done, "d": .cancelled]
        #expect(Tourney.Pick.writable(["a", "b", "c", "d", "unknown"], stage: { stages[$0] }) == ["a"])
        #expect(Tourney.Pick.writable(["a"], stage: { stages[$0] }) == ["a"])
        #expect(Tourney.Pick.writable([], stage: { stages[$0] }) == [])
    }

    @Test func theNewestIsSelectedUntilThePlayerPicks() {
        #expect(Tourney.Pick.selected(picked: nil, listed: ["B", "A"], done: []) == "B")
        #expect(Tourney.Pick.selected(picked: "A", listed: ["B", "A"], done: []) == "A")
        #expect(Tourney.Pick.selected(picked: nil, listed: [], done: []) == nil)
    }

    @Test func aFinishedTournamentNeverKeepsAPhoneOffANewerOne() {
        // "Old" is over and mine; "New" is a registration: the newest wins. A running one of mine still keeps the phone.
        #expect(Tourney.Pick.selected(picked: nil, listed: ["New", "Old"], mine: ["Old"], done: ["Old"]) == "New")
        #expect(Tourney.Pick.selected(picked: nil, listed: ["New", "Old"], mine: ["Old"], done: []) == "Old")
        // A tap on the finished one still wins.
        #expect(Tourney.Pick.selected(picked: "Old", listed: ["New", "Old"], mine: ["Old"], done: ["Old"]) == "Old")
    }

    @Test func aRegisteredPhoneStaysOnItsOwnTournamentWhenANewerOneOpens() {
        // "Old" is mine; "New" opened later on the mesh (another host): with nothing picked, mine stays selected.
        #expect(Tourney.Pick.selected(picked: nil, listed: ["New", "Old"], mine: ["Old"], done: []) == "Old")
        // In two: the newest of mine.
        #expect(Tourney.Pick.selected(picked: nil, listed: ["C", "B", "A"], mine: ["A", "B"], done: []) == "B")
        // A tap still wins; a pick that left the list falls back to mine, then the newest.
        #expect(Tourney.Pick.selected(picked: "New", listed: ["New", "Old"], mine: ["Old"], done: []) == "New")
        #expect(Tourney.Pick.selected(picked: "Gone", listed: ["New", "Old"], mine: ["Old"], done: []) == "Old")
        // Mine but no longer listed counts for nothing.
        #expect(Tourney.Pick.selected(picked: nil, listed: ["New"], mine: ["Old"], done: []) == "New")
    }

    @Test func aPickThatLeavesTheListMovesToTheNewest() {
        #expect(Tourney.Pick.selected(picked: "C", listed: ["B", "A"], done: []) == "B")
        // Nothing listed: the last pick stays, so its closed line ("This tournament was cancelled.") still shows.
        #expect(Tourney.Pick.selected(picked: "C", listed: [], done: []) == "C")
    }

    /// D1 (Task 10): the running 2v2 "Can" was cancelled while this host's finished 1v1 "Old" stayed listed (24 h); the
    /// phone jumped to Old's ladder without "This tournament was cancelled.". Kotlin twin
    /// `TourneyPickTest.aCancelledPickStaysSelectedWhileAnotherIsListed`, same vectors.
    @Test func aCancelledPickStaysSelectedWhileAnotherIsListed() {
        #expect(Tourney.Pick.kept(picked: nil, left: "Can", closed: ["Can"], before: ["Can", "Old"], listed: ["Old"], mineRunning: []) == "Can")
        #expect(Tourney.Pick.kept(picked: "Can", left: "Can", closed: ["Can"], before: ["Can", "Old"], listed: ["Old"], mineRunning: []) == "Can")
        #expect(Tourney.Pick.kept(picked: nil, left: "C", closed: ["C"], before: ["C"], listed: [], mineRunning: []) == "C")
        #expect(Tourney.Pick.kept(picked: "Can", left: nil, closed: ["Can"], before: ["Old"], listed: ["Old"], mineRunning: []) == "Can")
        #expect(Tourney.Pick.selected(picked: "Can", listed: ["Old"], mine: ["Old"], done: ["Old"], closed: ["Can"]) == "Can")
        #expect(Tourney.Pick.selected(picked: "C", listed: ["B", "A"], done: [], closed: ["C"]) == "C")
    }

    /// Kotlin twin `aKeptClosedPickGoesWhenANewTournamentIsListed`, same vectors.
    @Test func aKeptClosedPickGoesWhenANewTournamentIsListed() {
        #expect(Tourney.Pick.kept(picked: "Can", left: nil, closed: ["Can"], before: ["Old"], listed: ["New", "Old"], mineRunning: []) == nil)
        #expect(Tourney.Pick.selected(picked: nil, listed: ["New", "Old"], mine: ["Old"], done: ["Old"], closed: []) == "New")
        #expect(Tourney.Pick.kept(picked: "C", left: nil, closed: ["C"], before: [], listed: ["N"], mineRunning: []) == nil)
        #expect(Tourney.Pick.kept(picked: nil, left: "Can", closed: ["Can"], before: ["Can"], listed: ["New"], mineRunning: []) == nil)
        #expect(Tourney.Pick.kept(picked: "Old", left: nil, closed: [], before: ["Old"], listed: ["Old"], mineRunning: []) == "Old")
    }

    /// Kotlin twin `aPickWhoseHostWentIsNotKept`, same vectors.
    @Test func aPickWhoseHostWentIsNotKept() {
        #expect(Tourney.Pick.kept(picked: "A", left: "A", closed: [], before: ["A", "B"], listed: ["B"], mineRunning: []) == nil)
        #expect(Tourney.Pick.kept(picked: nil, left: "A", closed: [], before: ["A", "B"], listed: ["B"], mineRunning: []) == nil)
        #expect(Tourney.Pick.kept(picked: "A", left: "A", closed: [], before: ["A"], listed: [], mineRunning: []) == "A")
        #expect(Tourney.Pick.kept(picked: nil, left: nil, closed: [], before: ["B"], listed: ["B"], mineRunning: []) == nil)
        #expect(Tourney.Pick.kept(picked: "B", left: nil, closed: [], before: [], listed: ["B"], mineRunning: []) == "B")
    }

    /// D1 M2 (phase 4 Task 3): an entrant of the running "a" looked at another host's registration "b", which was
    /// cancelled: the kept pick is let go, so the phone goes back to its own running tournament (a called match must be
    /// on screen). A listed pick (a tap on another card) is never let go. Kotlin twin, same vectors.
    @Test func keptLetsGoForMyRunningTournament() {
        #expect(Tourney.Pick.kept(picked: "b", left: "b", closed: ["b"], before: ["a", "b"], listed: ["a"], mineRunning: ["a"]) == nil)
        #expect(Tourney.Pick.kept(picked: "b", left: nil, closed: ["b"], before: ["a"], listed: ["a"], mineRunning: ["a"]) == nil)
        #expect(Tourney.Pick.kept(picked: nil, left: "b", closed: ["b"], before: ["a", "b"], listed: ["a"], mineRunning: ["a"]) == nil)
        #expect(Tourney.Pick.selected(picked: nil, listed: ["a"], mine: ["a"], done: []) == "a")
        #expect(Tourney.Pick.kept(picked: "c", left: nil, closed: [], before: ["a", "c"], listed: ["a", "c"], mineRunning: ["a"]) == "c")
    }

    /// Kotlin twin, same vectors.
    @Test func keptKeepsWhenMyRunningIsThePick() {
        #expect(Tourney.Pick.kept(picked: "b", left: "b", closed: ["b"], before: ["a", "b"], listed: ["a"], mineRunning: ["b"]) == "b")
        #expect(Tourney.Pick.kept(picked: "b", left: nil, closed: ["b"], before: ["a"], listed: ["a"], mineRunning: ["b"]) == "b")
    }

    /// Phase 4: after the D1 M2 release, my RUNNING tournament wins over a newer registration I am also in (a called
    /// match must be on screen); a tapped card still wins. Kotlin twin, same vectors.
    @Test func selectedPrefersMyRunningOverANewerRegistration() {
        #expect(Tourney.Pick.selected(picked: nil, listed: ["reg", "run"], mine: ["reg", "run"], done: [], running: ["run"]) == "run")
        #expect(Tourney.Pick.selected(picked: nil, listed: ["reg", "run"], mine: ["reg", "run"], done: []) == "reg")
        #expect(Tourney.Pick.selected(picked: "reg", listed: ["reg", "run"], mine: ["reg", "run"], done: [], running: ["run"]) == "reg")
        // Running but not mine: no preference.
        #expect(Tourney.Pick.selected(picked: nil, listed: ["reg", "run"], mine: ["reg"], done: [], running: ["run"]) == "reg")
    }

    /// Task 3 review minor 4: a DONE tournament of mine is not "running" (only listed, mine and running). Kotlin twin.
    @Test func aDoneTournamentOfMineStaysOutOfMineRunning() {
        let items: [(id: String, mine: Bool, stage: Tourney.Status)] =
            [("a", true, .running), ("b", true, .done), ("c", false, .running), ("d", true, .registration), ("e", true, .cancelled)]
        #expect(Tourney.Pick.mineRunning(items) == ["a"])
        #expect(Tourney.Pick.mineRunning([("b", true, .done)]).isEmpty)
    }

    /// No running tournament of mine: as before (D1). Kotlin twin, same vectors.
    @Test func keptUnchangedWithNoRunning() {
        #expect(Tourney.Pick.kept(picked: "b", left: "b", closed: ["b"], before: ["a", "b"], listed: ["a"], mineRunning: []) == "b")
        #expect(Tourney.Pick.kept(picked: "b", left: nil, closed: ["b"], before: ["a"], listed: ["a"], mineRunning: []) == "b")
        #expect(Tourney.Pick.kept(picked: nil, left: "b", closed: ["b"], before: ["a", "b"], listed: ["a"], mineRunning: []) == "b")
        #expect(Tourney.Pick.kept(picked: "b", left: nil, closed: ["b"], before: ["a"], listed: ["n", "a"], mineRunning: []) == nil)
    }

    @Test func aTournamentThatLeftIsNamedOnce() {
        #expect(Tourney.Pick.left(previous: "C", before: ["C", "B"], listed: ["B"]) == "C")
        #expect(Tourney.Pick.left(previous: "B", before: ["C", "B"], listed: ["B"]) == nil)
        #expect(Tourney.Pick.left(previous: nil, before: [], listed: []) == nil)
        #expect(Tourney.Pick.left(previous: "C", before: ["C"], listed: []) == "C")
    }

    @Test func aCarriedClosedPickDoesNotAnnounceItselfAgain() {
        // "C" was cancelled and left the lobby earlier; it stayed picked under the empty lobby. A new tournament "N"
        // appears: "C" was not in the lobby before this look, so nothing is said about it under N's card.
        #expect(Tourney.Pick.left(previous: "C", before: [], listed: ["N"]) == nil)
        #expect(Tourney.Pick.left(previous: "C", before: [], listed: []) == nil)
    }

    /// fix4 #3: a phone demoted to solo in "A" kept the full-team line in the next tournament "B".
    @Test func aNoticeStaysWithTheTournamentItWasSaidUnder() {
        let line = "That team is already full. You're registered solo."
        // Still A, still listed: kept.
        #expect(Tourney.Pick.notice(line, shownFor: "A", selected: "A", listed: ["A"]) == line)
        // The host cancelled A (nothing listed, A stays selected for its closed line): the notice goes.
        #expect(Tourney.Pick.notice(line, shownFor: "A", selected: "A", listed: []) == nil)
        // The host opened B: B is selected, the line was said under A, so it goes.
        #expect(Tourney.Pick.notice(line, shownFor: "A", selected: "B", listed: ["B"]) == nil)
        #expect(Tourney.Pick.notice(line, shownFor: "A", selected: "B", listed: ["B", "A"]) == nil)
        // A closed tournament's line said under the newest, now selected: kept.
        #expect(Tourney.Pick.notice("This tournament was cancelled.", shownFor: "B", selected: "B", listed: ["B"])
            == "This tournament was cancelled.")
        // Nothing to show, or nothing selected.
        #expect(Tourney.Pick.notice(nil, shownFor: "A", selected: "A", listed: ["A"]) == nil)
        #expect(Tourney.Pick.notice(line, shownFor: nil, selected: nil, listed: []) == nil)
    }

    @Test func theLaunchSwitchTakesTheNewestJoinable() {
        #expect(Tourney.Pick.launchTarget([("new", false), ("old", true)]) == "old")
        #expect(Tourney.Pick.launchTarget([("new", true), ("old", true)]) == "new")
        #expect(Tourney.Pick.launchTarget([("new", false)]) == nil)
        #expect(Tourney.Pick.launchTarget([]) == nil)
    }

    @Test func anEntryCarriesAHeroWhenEveryHeroFieldMatches() {
        let e = Tourney.EntryDoc(tournamentId: "T", playerId: "p", heroId: "h1", name: "Vex", heroClass: "mage", portraitId: 4,
                                 peerKey: "pk", deviceCode: "ABCD", registeredAtMs: 1, withdrawn: false, rules: 7, protocol: 9,
                                 teamCode: "", teamAtMs: 1, bot: false)
        #expect(e.carries(heroID: "h1", name: "Vex", heroClass: "mage", portraitID: 4))
        #expect(!e.carries(heroID: "h2", name: "Vex", heroClass: "mage", portraitID: 4))
        #expect(!e.carries(heroID: "h1", name: "Mara", heroClass: "mage", portraitID: 4))   // renamed in the spellbook
        #expect(!e.carries(heroID: "h1", name: "Vex", heroClass: "cleric", portraitID: 4))
        #expect(!e.carries(heroID: "h1", name: "Vex", heroClass: "mage", portraitID: 5))
    }
}

/// The phone's own entry writes not yet read back (`Tourney.PendingEntries`): the base for the next write, and which
/// tournaments have a write in flight.
struct TourneyPendingTests {
    private func entry(_ t: String = "T", name: String = "Vex", at: Int64 = 1, withdrawn: Bool = false) -> Tourney.EntryDoc {
        Tourney.EntryDoc(tournamentId: t, playerId: "p", heroId: "h", name: name, heroClass: "mage", portraitId: 4,
                         peerKey: "pk", deviceCode: "ABCD", registeredAtMs: at, withdrawn: withdrawn, rules: 7, protocol: 9,
                         teamCode: "", teamAtMs: at, bot: false)
    }

    @Test func aWriteNotYetReadBackIsTheBaseForTheNext() {
        var p = Tourney.PendingEntries()
        let registered = entry()
        p.wrote(registered)
        #expect(p.inFlight("T"))
        // The hero changes before the REGISTER comes back: the next write builds on it, so the place is kept.
        #expect(p.previous("T", readBack: nil) == registered)
        #expect(p.previous("U", readBack: nil) == nil)
    }

    @Test func readingBackTheSameEntrySettlesIt() {
        var p = Tourney.PendingEntries()
        let registered = entry()
        p.wrote(registered)
        p.readBack("T", entry(name: "Old"))     // an older document: still waiting
        #expect(p.inFlight("T"))
        p.readBack("T", registered)
        #expect(!p.inFlight("T"))
        #expect(p.previous("T", readBack: entry(name: "Read")) == entry(name: "Read"))
    }

    @Test func aDroppedWriteClearsOnlyItself() {
        var p = Tourney.PendingEntries()
        let first = entry(name: "Vex"), second = entry(name: "Mara")
        p.wrote(first)
        p.wrote(second)
        p.dropped(first)                         // the older write's failure doesn't clear the newer one
        #expect(p.previous("T", readBack: nil) == second)
        p.dropped(second)
        #expect(!p.inFlight("T"))
    }

    /// F6: a demoted entry clears its code, unless a write for it is still in flight (then the next look does).
    @Test func demotedEntriesClearTheirCode() {
        let demoted: Set<String> = ["A", "C"]
        #expect(Tourney.Pick.codesToClear(live: ["A", "B", "C"], inFlight: { $0 == "C" }, demoted: demoted.contains) == ["A"])
        #expect(Tourney.Pick.codesToClear(live: ["A", "B", "C"], inFlight: { _ in false }, demoted: demoted.contains) == ["A", "C"])
        #expect(Tourney.Pick.codesToClear(live: [], inFlight: { _ in false }, demoted: { _ in true }).isEmpty)
    }

    @Test func aPendingEntryDecidesWhetherItIsLive() {
        var p = Tourney.PendingEntries()
        #expect(p.isLive("T", readBackLive: true))
        #expect(!p.isLive("T", readBackLive: false))
        p.wrote(entry())
        #expect(p.isLive("T", readBackLive: false))      // REGISTER not back yet
        p.wrote(entry(withdrawn: true))
        #expect(!p.isLive("T", readBackLive: true))      // WITHDRAW not back yet
        #expect(p.ids == ["T"])
    }
}

/// fix5 N3: a tournament's entry writes run in the order they were asked for, whatever each one takes.
@MainActor
struct TourneyWriteChainTests {
    @Test func aSlowEarlierWriteIsNeverOvertaken() async {
        let chain = Tourney.WriteChain()
        var order: [String] = []
        var finished = 0
        await withCheckedContinuation { (done: CheckedContinuation<Void, Never>) in
            func end() { finished += 1; if finished == 3 { done.resume() } }
            chain.run("T") { try? await Task.sleep(nanoseconds: 150_000_000); order.append("register"); end() } // retried
            chain.run("T") { order.append("withdraw"); end() }
            chain.run("U") { order.append("other tournament"); end() }                                   // not held up
        }
        #expect(order == ["other tournament", "register", "withdraw"])
    }
}
