@_spi(PreviewDataStreams) import DittoSwift
import Foundation
import RRFormat

/// Event stats records over Ditto (docs/superpowers/specs/2026-11-20-settings-events-stats-design.md, project 2):
/// `runs` (written by the Raid host at each run's end), `arenaResults` (each phone, per Arena match) and `claims`
/// (hosts, Task 3). Shapes and ids: `Stats.RunRecord` / `Stats.ArenaRecord` / `Stats.ClaimRecord` (RRFormat), twins of
/// the shared `RecordDocs` (Swift `Stats.*`, Kotlin android/core).
///
/// Subscriptions (sync-subscriptions skill): every device, host and phone, registers the same three whole-collection
/// `SELECT *` queries at start and keeps them, so any peer can relay any record ("same subscription shape on every
/// peer", flood-fill) and the leaderboard can show all time. The event filter is a local query on the record's
/// `eventName` label, never a subscription; discovery (`_id.eventId` on `tables` / `arenaMatches`) is unchanged.
/// A small local observer per collection keeps counts for the diagnostics and logs each change (test runs check
/// that a record reached every device from the `stats:` log lines).
public final class StatsSync: @unchecked Sendable {
    private let ditto: Ditto
    private var subscriptions: [DittoSyncSubscription] = []
    private var observers: [DittoStoreObserver] = []
    private let lock = NSLock()
    private var counts: [String: Int] = [:]

    public static let collections = [Stats.Collections.runs, Stats.Collections.arenaResults, Stats.Collections.claims]

    /// One serial queue for all three stats observers (`deliverOn:`): extraction and parsing run here, never on the main
    /// thread (swift-sdk skill, concurrency rule 3). The latest documents of each collection live here too, so every
    /// snapshot is whole and the version only goes up.
    // SKILL-FINDING SF-018: swift-sdk's `deliverOn:` table has no 5.2.0 row; verified honoured on 5.2.0 (update() logs "[on main]" if not).
    private let queue = DispatchQueue(label: "runeraid.stats-sync", qos: .userInitiated)
    private var snapshot = StatsData()
    private var continuation: AsyncStream<StatsData>.Continuation?
    private var consumer: Task<Void, Never>?

    init(ditto: Ditto, status: DittoStatus) {
        self.ditto = ditto
        // One long-lived main-actor consumer applies the parsed snapshots in order (swift-sdk skill, rule 4): a Task per
        // delivery has no ordering guarantee. Only the newest snapshot matters, so a burst coalesces.
        let (stream, continuation) = AsyncStream<StatsData>.makeStream(bufferingPolicy: .bufferingNewest(1))
        self.continuation = continuation
        consumer = Task { @MainActor [weak status] in
            for await data in stream { status?.statsData = data }
        }
        for collection in Self.collections {
            do {
                subscriptions.append(try ditto.sync.registerSubscription(query: "SELECT * FROM \(collection)"))
                // The newest record's id with the count, so a log shows which record arrived.
                let time = collection == Stats.Collections.runs ? "endedAtMs" : (collection == Stats.Collections.arenaResults ? "playedAtMs" : "claimedAtMs")
                // Every document as JSON for the screens (StatsData: leaderboard, claims, MY CODES), extracted inside the
                // handler (swift-sdk skill: items are only valid there), on `queue`.
                observers.append(try ditto.store.registerObserver(query: "SELECT * FROM \(collection)", deliverOn: queue) { @Sendable [weak self] result in
                    var newest: (Int64, String)?
                    var json: [String] = []
                    json.reserveCapacity(result.items.count)
                    for item in result.items {
                        let v = item.value
                        json.append(String(decoding: item.jsonData(), as: UTF8.self))
                        let at = ((v[time] ?? nil) as? NSNumber)?.int64Value ?? 0
                        if newest == nil || at > newest!.0 {
                            let id = ((v["_id"] ?? nil) as? [String: Any?]).map { $0.sorted { $0.key < $1.key }.map { "\($0.key)=\($0.value ?? "")" }.joined(separator: ",") } ?? "?"
                            newest = (at, id)
                        }
                    }
                    let n = result.items.count
                    self?.update(collection, count: n, newest: newest?.1, status: status)
                    self?.publish(collection, docs: json, status: status)
                })
            } catch {
                AppLog.log("stats: \(collection) subscription failed: \(error)", level: .error)
            }
        }
    }

    deinit {
        continuation?.finish()
        consumer?.cancel()
    }

    /// Runs on `queue`: merges one collection into the snapshot, lets the app's rules parse it (off main), then hands it
    /// to the main-actor consumer.
    private func publish(_ collection: String, docs: [String], status: DittoStatus) {
        switch collection {
        case Stats.Collections.runs: snapshot.runs = docs
        case Stats.Collections.arenaResults: snapshot.arena = docs
        default: snapshot.claims = docs
        }
        snapshot.version += 1
        let data = snapshot
        // `statsRules` is main-actor state; read it through a locked mirror set by the app (nil until it is set: the
        // views then parse on first use).
        status.rulesBox.rules?.prepare(data)
        continuation?.yield(data)
    }

    private func update(_ collection: String, count: Int, newest: String?, status: DittoStatus) {
        let changed: Bool = lock.withLock {
            guard counts[collection] != count else { return false }
            counts[collection] = count
            return true
        }
        guard changed else { return }
        // "on main" would mean the SDK ignored `deliverOn:` (the work would be back on the main thread).
        AppLog.log("stats: \(collection) \(count) document(s)\(newest.map { ", newest {\($0)}" } ?? "")\(Thread.isMainThread ? " [on main]" : "")")
        Task { @MainActor in status.statsCounts[collection] = count }
    }

    /// What a write does when the document is already there (write-dql skill: `INSERT … ON ID CONFLICT`).
    public enum Conflict: Sendable {
        /// `DO UPDATE`: a final record (one writer per document), so a re-send replaces it.
        case update
        /// `DO NOTHING`: a partial record (the host leaving mid-run) never replaces anything, so a late retry can't
        /// overwrite the final record.
        case keepExisting

        var dql: String { self == .update ? "DO UPDATE" : "DO NOTHING" }
    }

    /// Writes one record document with `INSERT INTO <collection> DOCUMENTS (:doc) ON ID CONFLICT <conflict>`. Pass the
    /// record's `writeDocument` (every optional field present, null when none), so a DO UPDATE merge never keeps a field
    /// of an older write. Never blocks gameplay: failures are logged and retried a few times. `completion` runs when the
    /// write is done or given up (the host's background task).
    public static func write(_ document: [String: Any?], into collection: String, ditto: Ditto, label: String,
                             onConflict conflict: Conflict = .update, completion: (@Sendable () -> Void)? = nil) {
        let box = DocBox(document)
        Task.detached {
            defer { completion?() }
            for attempt in 1...3 {
                do {
                    try await ditto.store.execute(query: "INSERT INTO \(collection) DOCUMENTS (:doc) ON ID CONFLICT \(conflict.dql)",
                                                  arguments: ["doc": box.doc])
                    AppLog.log("stats: wrote \(collection) \(label)")
                    return
                } catch {
                    AppLog.log("stats: writing \(collection) \(label) failed (attempt \(attempt)): \(error)", level: .error)
                    try? await Task.sleep(nanoseconds: UInt64(attempt) * 1_000_000_000)
                }
            }
        }
    }

    /// Marks a claim code claimed by this host: one `claims` document per (code hash, host), written with
    /// `ON ID CONFLICT DO NOTHING` (write-dql skill), so this host's first mark (and time) stays, and two hosts that
    /// claimed offline show up as two documents ("claimed twice") once they sync.
    public static func markClaimed(_ claim: Stats.ClaimRecord, ditto: Ditto, completion: (@Sendable (Bool) -> Void)? = nil) {
        let box = DocBox(claim.document.mapValues { Optional($0) })
        Task.detached {
            do {
                try await ditto.store.execute(query: "INSERT INTO \(Stats.Collections.claims) DOCUMENTS (:doc) ON ID CONFLICT DO NOTHING",
                                              arguments: ["doc": box.doc])
                AppLog.log("stats: wrote claims \(claim.kind.rawValue) \(claim.recordId) (hash \(claim.codeHash.prefix(8)))")
                completion?(true)
            } catch {
                AppLog.log("stats: writing claims \(claim.recordId) failed: \(error)", level: .error)
                completion?(false)
            }
        }
    }

    /// The same write, waited for up to `timeout` (the host app quitting mid-run). Returns true if it was written.
    public static func writeAndWait(_ document: [String: Any?], into collection: String, ditto: Ditto, label: String,
                                    onConflict conflict: Conflict = .update, timeout: TimeInterval = 1.5) -> Bool {
        let box = DocBox(document)
        let done = DispatchSemaphore(value: 0)
        let result = ResultBox()
        Task.detached {
            do {
                try await ditto.store.execute(query: "INSERT INTO \(collection) DOCUMENTS (:doc) ON ID CONFLICT \(conflict.dql)",
                                              arguments: ["doc": box.doc])
                result.set(true)
                AppLog.log("stats: wrote \(collection) \(label)")
            } catch {
                AppLog.log("stats: writing \(collection) \(label) failed: \(error)", level: .error)
            }
            done.signal()
        }
        _ = done.wait(timeout: .now() + timeout)
        return result.get()
    }

    /// Removes exactly the records in `set` from the whole mesh (host only: "remove bot-only records"). The set must be
    /// the one the user confirmed, built only from the shared rule `BotOnlyRules.find` (the host app's
    /// `BotRecordsCleanup`); nothing else may call this. It is `public` only because the host app is a separate Xcode
    /// target outside this package (`package` access can't reach it).
    ///
    /// DQL `DELETE` writes a tombstone that syncs to every device (write-dql skill: `EVICT` would be local only) and
    /// cannot be undone. A device offline longer than the tombstone's life can bring a record back; running it again
    /// removes that copy. It deletes by `_id`, so it removes whatever that document holds NOW, not what the rule saw.
    /// That is acceptable here: `runs` and `arenaResults` are write-once per id (one writer each, rewritten only with
    /// the same record, e.g. a run's final record over its partial one) and the rule keeps any record with a prize code. `claims` is never touched. An empty set
    /// runs no statement.
    ///
    /// Never throws: a failed delete is in the report's `failure`, with whatever an earlier delete already removed.
    public func removeRecords(_ set: Stats.RemovalSet) async -> Stats.RemovalReport {
        var report = Stats.RemovalReport()
        for statement in set.statements {
            do {
                let result = try await ditto.store.execute(query: statement.query, arguments: ["ids": statement.ids])
                // Each mutated id is the `_id` object, e.g. ["hostCode": "LABX", "runId": "r1"] (checked on 5.2.0).
                report.record(collection: statement.collection, mutatedIDs: result.mutatedDocumentIDs().map(\.value))
            } catch {
                AppLog.log("stats: removing \(statement.collection) failed: \(error)", level: .error)
                report.failure = "\(statement.collection): \(error.localizedDescription)"
                break
            }
        }
        if report.idsUnreadable {
            AppLog.log("stats: removal: Ditto reported \(report.rawRuns) runs and \(report.rawArenaResults) arenaResults removed, "
                + "but only \(report.runs.count) and \(report.arenaResults.count) ids could be read; counting Ditto's numbers", level: .error)
        }
        AppLog.log("stats: removed bot-only records: \(report.raids) of \(set.raids) raids "
            + "[\(report.runs.map { "\($0.hostCode)/\($0.runId)" }.joined(separator: ", "))], "
            + "\(report.arenaMatches) of \(set.arenaMatches) Arena matches (\(report.rawArenaResults) of \(set.arenaResults.count) arenaResults) "
            + "[\(report.arenaResults.map { "\($0.matchId)/\($0.heroId)" }.joined(separator: ", "))]"
            + (report.failure.map { "; failed: \($0)" } ?? ""))
        return report
    }

    private final class DocBox: @unchecked Sendable {
        let doc: [String: Any?]
        init(_ doc: [String: Any?]) { self.doc = doc }
    }

    private final class ResultBox: @unchecked Sendable {
        private let lock = NSLock()
        private var ok = false
        func set(_ v: Bool) { lock.withLock { ok = v } }
        func get() -> Bool { lock.withLock { ok } }
    }
}
