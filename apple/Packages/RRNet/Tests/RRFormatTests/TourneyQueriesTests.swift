import Foundation
import Testing
import RRFormat

/// The DQL `TournamentSync` runs: the same strings and arguments as the Kotlin twin's `TourneyQueriesTest`
/// (android/core). Change both together.
struct TourneyQueriesTests {
    static let now: Int64 = 1_700_086_400_000
    static let since: Int64 = 1_700_000_000_000

    @Test func theCutoffIsTwentyFourHoursBeforeLaunch() {
        #expect(Tourney.Queries.maxAgeMs == 86_400_000)
        #expect(Tourney.Queries.since(nowMs: Self.now) == Self.since)
    }

    @Test func subscriptionsCarryTheEventAndTheAgeCutoffAsArguments() {
        let subs = Tourney.Queries.subscriptions(sinceMs: Self.since)
        #expect(subs.map(\.collection) == ["tournaments", "tournamentEntries"])
        #expect(subs[0].query == "SELECT * FROM tournaments WHERE _id.eventId = :eventId AND createdAt >= :since")
        #expect(subs[0].arguments == ["eventId": .string("dev"), "since": .int(Self.since)])
        #expect(subs[1].query == "SELECT * FROM tournamentEntries WHERE registeredAt >= :since")
        #expect(subs[1].arguments == ["since": .int(Self.since)])
        // Values are never built into the string.
        for s in subs { #expect(!s.query.contains("\(Self.since)") && !s.query.contains("'dev'")) }
    }

    @Test func evictionsRemoveExactlyWhatTheSubscriptionsLeaveOutByAge() {
        let ev = Tourney.Queries.evictions(sinceMs: Self.since)
        #expect(ev.map(\.collection) == ["tournaments", "tournamentEntries"])
        #expect(ev[0].query == "EVICT FROM tournaments WHERE createdAt < :since")
        #expect(ev[1].query == "EVICT FROM tournamentEntries WHERE registeredAt < :since")
        #expect(ev.allSatisfy { $0.arguments == ["since": .int(Self.since)] })
    }

    @Test func writesUpsertWithTheDocumentAsAnArgument() {
        #expect(Tourney.Queries.write(into: "tournaments") == "INSERT INTO tournaments DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE")
        #expect(Tourney.Queries.write(into: "tournamentEntries") == "INSERT INTO tournamentEntries DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE")
    }

    @Test func dittoArgumentsKeepTheTypes() {
        let args = Tourney.Queries.subscriptions(sinceMs: Self.since)[0].dittoArguments
        #expect((args["since"] ?? nil) as? Int64 == Self.since)
        #expect((args["eventId"] ?? nil) as? String == "dev")
    }
}
