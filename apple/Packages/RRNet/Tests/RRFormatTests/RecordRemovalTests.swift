import Testing
import RRFormat

/// The ids-to-DQL step of the host's "remove bot-only records" (StatsSync.removeRecords) and the read-back of what was
/// removed. Which ids is the shared Kotlin rule `BotOnlyRules` (shared/…/stats/BotOnlyRecords.kt); not tested here.
struct RecordRemovalTests {
    static let runsQuery = "DELETE FROM runs WHERE _id IN :ids"
    static let arenaQuery = "DELETE FROM arenaResults WHERE _id IN :ids"

    @Test func runsAndArenaResultsGiveOneDeleteEachWithTheIdsAsAnArgument() {
        let set = Stats.RemovalSet(
            runs: [Stats.RunID(hostCode: "LABX", runId: "run-1")],
            arenaResults: [Stats.ArenaResultID(matchId: "m-1", heroId: "h-1"), Stats.ArenaResultID(matchId: "m-1", heroId: "h-2")])
        #expect(set.statements == [
            Stats.RemovalStatement(collection: "runs", query: Self.runsQuery, ids: [["hostCode": "LABX", "runId": "run-1"]]),
            Stats.RemovalStatement(collection: "arenaResults", query: Self.arenaQuery,
                                   ids: [["matchId": "m-1", "heroId": "h-1"], ["matchId": "m-1", "heroId": "h-2"]]),
        ])
    }

    @Test func noIdsGiveNoStatement() {
        let set = Stats.RemovalSet(runs: [], arenaResults: [])
        #expect(set.isEmpty && set.statements.isEmpty && set.raids == 0 && set.arenaMatches == 0)
    }

    @Test func onlyTheCollectionWithIdsGetsAStatement() {
        #expect(Stats.RemovalSet(runs: [Stats.RunID(hostCode: "LABX", runId: "r")], arenaResults: []).statements.map(\.collection) == ["runs"])
        #expect(Stats.RemovalSet(runs: [], arenaResults: [Stats.ArenaResultID(matchId: "m", heroId: "h")]).statements.map(\.collection)
            == ["arenaResults"])
    }

    @Test func idValuesNeverAppearInTheStatementText() {
        let set = Stats.RemovalSet(runs: [Stats.RunID(hostCode: "LABX", runId: "x' OR true --")],
                                   arenaResults: [Stats.ArenaResultID(matchId: "MATCHVAL", heroId: "HEROVAL")])
        for st in set.statements {
            #expect(!st.query.contains("LABX") && !st.query.contains("OR true") && !st.query.contains("VAL"))
        }
    }

    @Test func claimsAreNeverDeleted() {
        let set = Stats.RemovalSet(runs: [Stats.RunID(hostCode: "A", runId: "b")], arenaResults: [Stats.ArenaResultID(matchId: "c", heroId: "d")])
        #expect(!set.statements.contains { $0.collection == Stats.Collections.claims || $0.query.contains("claims") })
    }

    @Test func duplicateAndHalfEmptyIdsAreDropped() {
        let set = Stats.RemovalSet(
            runs: [Stats.RunID(hostCode: "A", runId: "1"), Stats.RunID(hostCode: "A", runId: "1"), Stats.RunID(hostCode: "", runId: "2"),
                   Stats.RunID(hostCode: "A", runId: "")],
            arenaResults: [Stats.ArenaResultID(matchId: "", heroId: "h")])
        #expect(set.statements == [Stats.RemovalStatement(collection: "runs", query: Self.runsQuery, ids: [["hostCode": "A", "runId": "1"]])])
    }

    /// The confirmed set is what gets deleted: the counts shown come from the same value whose statements run.
    @Test func theCountsShownAreTheIdsDeleted() {
        let set = Stats.RemovalSet(
            runs: [Stats.RunID(hostCode: "A", runId: "1"), Stats.RunID(hostCode: "A", runId: "2")],
            arenaResults: [Stats.ArenaResultID(matchId: "m1", heroId: "h1"), Stats.ArenaResultID(matchId: "m1", heroId: "h2"),
                           Stats.ArenaResultID(matchId: "m2", heroId: "h1"), Stats.ArenaResultID(matchId: "m2", heroId: "h3")])
        #expect(set.raids == 2 && set.arenaMatches == 2)
        #expect(set.statements.map(\.ids.count) == [set.runs.count, set.arenaResults.count])
    }

    @Test func aReportReadsTheRemovedIdsBack() {
        var r = Stats.RemovalReport()
        r.record(collection: "runs", mutatedIDs: [["hostCode": "A", "runId": "1"] as [String: Any?]])
        r.record(collection: "arenaResults", mutatedIDs: [["matchId": "m1", "heroId": "h1"] as [String: Any?],
                                                          ["matchId": "m1", "heroId": "h2"] as [String: Any?]])
        #expect(r.runs == [Stats.RunID(hostCode: "A", runId: "1")] && r.raids == 1 && r.arenaMatches == 1)
        #expect(!r.idsUnreadable && r.failure == nil)
    }

    @Test func anUnreadableIdStillCountsWhatDittoRemoved() {
        var r = Stats.RemovalReport()
        r.record(collection: "runs", mutatedIDs: ["not-an-object", ["hostCode": "A", "runId": "1"] as [String: Any?]])
        r.record(collection: "arenaResults", mutatedIDs: [42, 43, 44, 45])
        #expect(r.idsUnreadable)
        #expect(r.raids == 2 && r.arenaMatches == 2)
    }

    @Test func aFailureAfterTheRunsKeepsWhatWasRemoved() {
        var r = Stats.RemovalReport()
        r.record(collection: "runs", mutatedIDs: [["hostCode": "A", "runId": "1"] as [String: Any?]])
        r.failure = "arenaResults: boom"
        #expect(r.raids == 1 && r.arenaMatches == 0 && r.failure != nil)
    }
}
