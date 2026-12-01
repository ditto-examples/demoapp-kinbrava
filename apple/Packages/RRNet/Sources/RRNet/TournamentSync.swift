@_spi(PreviewDataStreams) import DittoSwift
import Foundation
import RRFormat

/// Every PvP Tournament document on this device, as JSON (one string per document), live from `TournamentSync`;
/// `version` goes up on every change. The Apple apps parse it through their RRShared adapters (the shared Kotlin
/// `TourneyDocs` readers), which skip, and log once by `_id`, a document that isn't a valid tournament or entry.
/// Kotlin twin: android/net `TourneyRecords` (parsed).
public struct TourneyData: Equatable, Sendable {
    public var tournaments: [String]
    public var entries: [String]
    public var version: Int

    public init(tournaments: [String] = [], entries: [String] = [], version: Int = 0) {
        self.tournaments = tournaments; self.entries = entries; self.version = version
    }
}

/// The PvP Tournament's two collections over Ditto, on every device from start: `tournaments` (the host writes) and
/// `tournamentEntries` (each phone writes its own). Shapes: RRFormat `Tourney.*` (twins of the shared Kotlin
/// `TourneyDocs`); statements: `Tourney.Queries`, where the reasoning behind each one is written down. Twin of
/// android/net `TournamentSync.kt`; the two behave the same.
///
/// - Subscriptions: the same two queries on every device, host and phone, so any peer relays any tournament
///   (sync-subscriptions best-practices "Design for flood-fill"), each cut at `since` = launch − 24 h, fixed for the
///   process (best-practices "Keep subscriptions stable"). They are registered once here and kept.
/// - Once at start, a local `EVICT` of everything older than the same cutoff (logged with the count). Because the
///   subscriptions exclude those documents too, an evicted one is never synced back (checked on 5.2.0).
/// - One local observer per collection with the subscription's query, delivered on a private serial queue, and one
///   main-actor consumer that publishes `DittoStatus.tourneyData` in order (the `StatsSync` pattern).
public final class TournamentSync: @unchecked Sendable {
    private let ditto: Ditto
    private var subscriptions: [DittoSyncSubscription] = []
    private var observers: [DittoStoreObserver] = []
    /// The age cutoff of this process (epoch ms).
    public let sinceMs: Int64
    private var counts: [String: Int] = [:]

    // SKILL-FINDING SF-018: swift-sdk's `deliverOn:` table has no 5.2.0 row; verified honoured on 5.2.0 (update() logs "[on main]" if not).
    private let queue = DispatchQueue(label: "runeraid.tourney-sync", qos: .userInitiated)
    /// Only touched on `queue`.
    private var snapshot = TourneyData()
    private var continuation: AsyncStream<TourneyData>.Continuation?
    private var consumer: Task<Void, Never>?

    init(ditto: Ditto, status: DittoStatus, nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) {
        self.ditto = ditto
        sinceMs = Tourney.Queries.since(nowMs: nowMs)
        // One long-lived main-actor consumer applies the snapshots in order (swift-sdk skill, concurrency rule 4); only
        // the newest matters, so a burst coalesces.
        let (stream, continuation) = AsyncStream<TourneyData>.makeStream(bufferingPolicy: .bufferingNewest(1))
        self.continuation = continuation
        consumer = Task { @MainActor [weak status] in
            for await data in stream { status?.tourneyData = data }
        }
        for statement in Tourney.Queries.subscriptions(sinceMs: sinceMs) {
            let collection = statement.collection
            do {
                subscriptions.append(try ditto.sync.registerSubscription(query: statement.query, arguments: statement.dittoArguments))
                // Extract every document as JSON inside the handler (swift-sdk skill: items are only valid there), on `queue`.
                observers.append(try ditto.store.registerObserver(query: statement.query, arguments: statement.dittoArguments,
                                                                  deliverOn: queue) { @Sendable [weak self] result in
                    var json: [String] = []
                    json.reserveCapacity(result.items.count)
                    for item in result.items {
                        json.append(String(decoding: item.jsonData(), as: UTF8.self))
                        item.dematerialize()
                    }
                    self?.update(collection, count: json.count, status: status)
                    self?.publish(collection, docs: json)
                })
            } catch {
                AppLog.log("tourney: \(collection) subscription failed: \(error)", level: .error)
            }
        }
        let since = sinceMs
        Task.detached { await Self.evictOld(ditto: ditto, sinceMs: since) }
    }

    deinit {
        continuation?.finish()
        consumer?.cancel()
    }

    /// The launch's local clean-up (`Tourney.Queries.evictions`): documents older than the cutoff leave this device's
    /// store. Never blocks start; a failure is logged and the documents simply stay (no screen shows them: the observers
    /// use the cutoff too).
    private static func evictOld(ditto: Ditto, sinceMs: Int64) async {
        for statement in Tourney.Queries.evictions(sinceMs: sinceMs) {
            do {
                let result = try await ditto.store.execute(query: statement.query, arguments: statement.dittoArguments)
                AppLog.log("tourney: evicted \(result.mutatedDocumentIDs().count) \(statement.collection) document(s) older than 24 h")
            } catch {
                AppLog.log("tourney: evicting \(statement.collection) failed: \(error)", level: .error)
            }
        }
    }

    /// Runs on `queue`.
    private func publish(_ collection: String, docs: [String]) {
        if collection == Tourney.Collections.tournaments { snapshot.tournaments = docs } else { snapshot.entries = docs }
        snapshot.version += 1
        continuation?.yield(snapshot)
    }

    /// Runs on `queue`.
    private func update(_ collection: String, count: Int, status: DittoStatus) {
        guard counts[collection] != count else { return }
        counts[collection] = count
        // "on main" would mean the SDK ignored `deliverOn:`.
        AppLog.log("tourney: \(collection) \(count) document(s)\(Thread.isMainThread ? " [on main]" : "")")
        Task { @MainActor in status.tourneyCounts[collection] = count }
    }

    /// Writes one tournament document with `INSERT INTO <collection> DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE`
    /// (`Tourney.Queries.write`). Pass a `Tourney.TournamentDoc.writeDocument` / `EntryDoc.writeDocument` (full), or
    /// `Tourney.statusDocument` / `Tourney.removalDocument` (partial: DO UPDATE keeps every key they leave out). A
    /// relaunch's full rewrite is built from the document read back from `tourneyData`, so it keeps `createdAt`, `seed`
    /// and `status`. Never blocks: tried up to 3 times, logged `tourney: wrote <collection> <label>`; `completion` gets
    /// whether it was written.
    public static func write(_ doc: [String: Any?], into collection: String, ditto: Ditto, label: String,
                             completion: (@Sendable (Bool) -> Void)? = nil) {
        let box = DocBox(doc)
        Task.detached {
            for attempt in 1...3 {
                do {
                    try await ditto.store.execute(query: Tourney.Queries.write(into: collection), arguments: ["doc": box.doc])
                    AppLog.log("tourney: wrote \(collection) \(label)")
                    completion?(true)
                    return
                } catch {
                    AppLog.log("tourney: writing \(collection) \(label) failed (attempt \(attempt)): \(error)", level: .error)
                    if attempt < 3 { try? await Task.sleep(nanoseconds: UInt64(attempt) * 1_000_000_000) }
                }
            }
            completion?(false)
        }
    }

    /// `write(_:into:ditto:label:completion:)`, awaited: true when it was written.
    public static func writeAndWait(_ doc: [String: Any?], into collection: String, ditto: Ditto, label: String) async -> Bool {
        await withCheckedContinuation { (done: CheckedContinuation<Bool, Never>) in
            write(doc, into: collection, ditto: ditto, label: label) { done.resume(returning: $0) }
        }
    }

    private final class DocBox: @unchecked Sendable {
        let doc: [String: Any?]
        init(_ doc: [String: Any?]) { self.doc = doc }
    }
}
