import Testing
import RRFormat

/// The words of System Configuration's REMOVE BOT-ONLY RECORDS row, dialog and result.
struct BotRecordsTextTests {
    @Test func countsUseSingularAndPlural() {
        #expect(BotRecordsText.counts(raids: 5, arenaMatches: 2) == "5 raids and 2 Arena matches")
        #expect(BotRecordsText.counts(raids: 1, arenaMatches: 1) == "1 raid and 1 Arena match")
        #expect(BotRecordsText.counts(raids: 5, arenaMatches: 0) == "5 raids")
        #expect(BotRecordsText.counts(raids: 0, arenaMatches: 3) == "3 Arena matches")
        #expect(BotRecordsText.counts(raids: 0, arenaMatches: 0) == nil)
    }

    @Test func rowDetailSaysNotReadyNoneOrTheCounts() {
        #expect(BotRecordsText.rowDetail(raids: nil, arenaMatches: nil) == "Not ready yet")
        #expect(BotRecordsText.rowDetail(raids: 0, arenaMatches: 0) == "No bot-only records")
        #expect(BotRecordsText.rowDetail(raids: 5, arenaMatches: 2) == "5 raids and 2 Arena matches played only by bots")
        #expect(BotRecordsText.rowDetail(raids: 5, arenaMatches: 0) == "5 raids played only by bots")
        #expect(BotRecordsText.rowDetail(raids: 0, arenaMatches: 1) == "1 Arena match played only by bots")
    }

    @Test func confirmMessageHasTheCountsAndTheTwoLimits() {
        let m = BotRecordsText.confirmMessage(raids: 1, arenaMatches: 2)
        #expect(m.hasPrefix("This removes 1 raid and 2 Arena matches played only by bots from every device."))
        #expect(m.contains("Devices that are offline get this when they next sync."))
        #expect(m.contains("A device that was offline for more than 7 days can bring a record back; run this again if one returns."))
    }

    @Test func resultAfterARemoval() {
        let report = Stats.RemovalReport(
            runs: (1...5).map { Stats.RunID(hostCode: "LABX", runId: "r\($0)") },
            arenaResults: [Stats.ArenaResultID(matchId: "m1", heroId: "a"), Stats.ArenaResultID(matchId: "m1", heroId: "b"),
                           Stats.ArenaResultID(matchId: "m2", heroId: "a"), Stats.ArenaResultID(matchId: "m2", heroId: "b")],
            rawRuns: 5, rawArenaResults: 4)
        #expect(BotRecordsText.result(report) == "Removed 5 raids and 2 Arena matches.")
    }

    @Test func resultWhenNothingWasLeft() {
        #expect(BotRecordsText.result(Stats.RemovalReport()) == "Nothing was removed.")
    }

    @Test func resultWithAFailureSaysWhatWasRemoved() {
        let some = Stats.RemovalReport(runs: [Stats.RunID(hostCode: "LABX", runId: "r1")], rawRuns: 1, failure: "arenaResults: boom")
        #expect(BotRecordsText.result(some) == "Removed 1 raid. Some records could not be removed. Run it again.")
        let none = Stats.RemovalReport(failure: "Ditto isn't running yet")
        #expect(BotRecordsText.result(none) == "Nothing was removed. Some records could not be removed. Run it again.")
    }

    @Test func resultSaysAboutWhenTheArenaIdsCouldNotBeRead() {
        let report = Stats.RemovalReport(rawRuns: 0, rawArenaResults: 4)
        #expect(report.idsUnreadable)
        #expect(BotRecordsText.result(report) == "Removed about 2 Arena matches.")
        let one = Stats.RemovalReport(rawArenaResults: 2)
        #expect(BotRecordsText.result(one) == "Removed about 1 Arena match.")
    }

    @Test func onlyAnUnreadableArenaIdSaysAbout() {
        // Run ids unreadable (Ditto said 2 runs, 1 id read), Arena ids readable: the Arena count is exact.
        let report = Stats.RemovalReport(
            runs: [Stats.RunID(hostCode: "LABX", runId: "r1")],
            arenaResults: [Stats.ArenaResultID(matchId: "m1", heroId: "a"), Stats.ArenaResultID(matchId: "m1", heroId: "b")],
            rawRuns: 2, rawArenaResults: 2)
        #expect(report.idsUnreadable)
        #expect(BotRecordsText.result(report) == "Removed 2 raids and 1 Arena match.")
    }

    @Test func theDryRunLinesNameTheRecord() {
        let raid = BotRecordsText.raidLine(hostCode: "LABX", runId: "run-1", startedAtMs: 0, eventName: "LabTest",
                                           tableLabel: "Table 4", difficulty: "easy",
                                           players: [(name: "Gorin", isBot: true), (name: "Vex", isBot: true)])
        #expect(raid == "raid LABX/run-1 started 1970-01-01T00:00:00Z event LabTest table Table 4 easy; players: Gorin (bot), Vex (bot)")
        let noEvent = BotRecordsText.raidLine(hostCode: "H", runId: "r", startedAtMs: 1000, eventName: nil, tableLabel: "",
                                              difficulty: "hard", players: [])
        #expect(noEvent == "raid H/r started 1970-01-01T00:00:01Z event (none) table (none) hard; players: (none)")
        let arena = BotRecordsText.arenaLine(matchId: "m1", heroNames: ["Gorin", "Vex"], playedAtMs: 0, eventName: nil)
        #expect(arena == "arena m1 played 1970-01-01T00:00:00Z event (none); heroes: Gorin, Vex")
    }

    @Test func anUnknownSwitchValueIsNamedAndNothingIsRemoved() {
        #expect(BotRecordsText.unknownSwitch("LIST") == "RR_REMOVE_BOT_RECORDS value \"LIST\" is not understood (use 1 or list); nothing was removed")
        #expect(BotRecordsText.unknownSwitch("").contains("\"\""))
    }

    @Test func theDryRunCountsLine() {
        #expect(BotRecordsText.dryRunCounts(raids: 5, arenaMatches: 2) == "would remove 5 raids and 2 Arena matches (nothing removed)")
        #expect(BotRecordsText.dryRunCounts(raids: 0, arenaMatches: 0) == "would remove nothing: no bot-only records")
    }
}
