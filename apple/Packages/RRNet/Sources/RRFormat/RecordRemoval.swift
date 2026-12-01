import Foundation

/// The DQL for the host's "remove bot-only records" (`StatsSync.removeRecords`). Which ids to remove is NOT decided
/// here: that is the shared Kotlin rule `BotOnlyRules.find` (shared/…/stats/BotOnlyRecords.kt), called by the host app.
/// This holds the ids the user confirmed, turns them into statements and reads back what was removed, so the pure
/// part can be tested without Ditto.
///
/// One fixed `DELETE FROM <collection> WHERE _id IN :ids` per collection, the ids bound as ONE array argument of whole
/// `_id` objects (write-dql skill: always bind values; `DELETE` is the mesh-wide tombstone, `EVICT` is local only).
/// No id value is ever part of the statement text. `claims` is never touched.
// SKILL-FINDING SF-023: write-dql shows `_id IN (…)` only with literal scalar ids (and calls `IN` "for scalar lists"); binding an array of composite (object) `_id`s to `IN :ids` was verified on 5.2.0 (idScan, key order irrelevant, empty array deletes nothing).
extension Stats {
    /// A `runs` document's `_id`.
    public struct RunID: Hashable, Sendable {
        public let hostCode: String
        public let runId: String
        public init(hostCode: String, runId: String) { self.hostCode = hostCode; self.runId = runId }
    }

    /// An `arenaResults` document's `_id` (one phone's record of a match).
    public struct ArenaResultID: Hashable, Sendable {
        public let matchId: String
        public let heroId: String
        public init(matchId: String, heroId: String) { self.matchId = matchId; self.heroId = heroId }
    }

    /// One delete: run `query` with the argument `ids` (an array of `_id` objects).
    public struct RemovalStatement: Equatable, Sendable {
        public let collection: String
        public let query: String
        public let ids: [[String: String]]
        public init(collection: String, query: String, ids: [[String: String]]) {
            self.collection = collection; self.query = query; self.ids = ids
        }
    }

    /// The exact records to remove: the set the user is shown and confirms is the set deleted. Duplicates and ids with
    /// an empty part are dropped (a real record never has one), keeping the given order.
    public struct RemovalSet: Equatable, Sendable {
        public let runs: [RunID]
        public let arenaResults: [ArenaResultID]

        public init(runs: [RunID], arenaResults: [ArenaResultID]) {
            var seenRuns = Set<RunID>()
            self.runs = runs.filter { !$0.hostCode.isEmpty && !$0.runId.isEmpty && seenRuns.insert($0).inserted }
            var seenArena = Set<ArenaResultID>()
            self.arenaResults = arenaResults.filter { !$0.matchId.isEmpty && !$0.heroId.isEmpty && seenArena.insert($0).inserted }
        }

        public var isEmpty: Bool { runs.isEmpty && arenaResults.isEmpty }
        /// Raids: one `runs` document each.
        public var raids: Int { runs.count }
        /// Arena matches, not records: distinct match ids.
        public var arenaMatches: Int { Set(arenaResults.map(\.matchId)).count }

        /// The deletes: one per collection that has ids, none when the set is empty.
        public var statements: [RemovalStatement] {
            let runIds = runs.map { ["hostCode": $0.hostCode, "runId": $0.runId] }
            let arenaIds = arenaResults.map { ["matchId": $0.matchId, "heroId": $0.heroId] }
            var out: [RemovalStatement] = []
            for (collection, ids) in [(Collections.runs, runIds), (Collections.arenaResults, arenaIds)] where !ids.isEmpty {
                out.append(RemovalStatement(collection: collection, query: "DELETE FROM \(collection) WHERE _id IN :ids", ids: ids))
            }
            return out
        }
    }

    /// What a removal did. `runs` / `arenaResults` are the removed ids Ditto reported that could be read back;
    /// `rawRuns` / `rawArenaResults` are how many documents Ditto said it removed. `failure` is set when a delete threw
    /// (an earlier delete in the same removal may still have removed records: they are in the ids and counts).
    public struct RemovalReport: Equatable, Sendable {
        public var runs: [RunID] = []
        public var arenaResults: [ArenaResultID] = []
        public var rawRuns = 0
        public var rawArenaResults = 0
        public var failure: String?

        public init(runs: [RunID] = [], arenaResults: [ArenaResultID] = [], rawRuns: Int = 0, rawArenaResults: Int = 0,
                    failure: String? = nil) {
            self.runs = runs; self.arenaResults = arenaResults; self.rawRuns = rawRuns; self.rawArenaResults = rawArenaResults
            self.failure = failure
        }

        /// True when Ditto reported a removed id this code could not read (then the counts come from Ditto's count).
        public var idsUnreadable: Bool { rawRuns != runs.count || rawArenaResults != arenaResults.count }
        /// Raids removed.
        public var raids: Int { rawRuns == runs.count ? runs.count : rawRuns }
        /// Arena matches removed: distinct match ids; if ids could not be read, Ditto's document count over the two
        /// records of a bot-only match, rounded up.
        public var arenaMatches: Int {
            rawArenaResults == arenaResults.count ? Set(arenaResults.map(\.matchId)).count : (rawArenaResults + 1) / 2
        }

        /// Reads the ids of one collection's `mutatedDocumentIDs()` values (each the `_id` object) into the report.
        public mutating func record(collection: String, mutatedIDs: [Any?]) {
            let fields = mutatedIDs.compactMap(Self.idFields)
            if collection == Collections.runs {
                runs = fields.compactMap { f in f["hostCode"].flatMap { h in f["runId"].map { RunID(hostCode: h, runId: $0) } } }
                rawRuns = mutatedIDs.count
            } else if collection == Collections.arenaResults {
                arenaResults = fields.compactMap { f in f["matchId"].flatMap { m in f["heroId"].map { ArenaResultID(matchId: m, heroId: $0) } } }
                rawArenaResults = mutatedIDs.count
            }
        }

        /// The string fields of an object `_id` (`DittoDocumentID.value`, a `[String: Any?]` on 5.2.0).
        static func idFields(_ value: Any?) -> [String: String]? {
            guard let some = value else { return nil }
            if let d = some as? [String: Any?] { return d.compactMapValues { $0 as? String } }
            if let d = some as? [String: Any] { return d.compactMapValues { $0 as? String } }
            return nil
        }
    }
}
