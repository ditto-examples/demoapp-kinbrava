import Foundation

// The DQL statements `TournamentSync` (RRNet) runs on every device, built by pure functions so both platforms test the
// exact strings and arguments. Kotlin twin: android/core/…/TourneyQueries.kt (`TourneyQueriesTest`). Change both together.
//
// Why each statement looks the way it does (Ditto skills under test, getditto/agent-skills@75f83fe, SDK 5.2.0):
// - Subscriptions carry an age cutoff `>= :since`, with `since` = this launch's time − 24 h, fixed for the process.
//   An `EVICT` is local only and a peer that still holds the document re-syncs it if it still matches a subscription
//   (write-dql SKILL.md line 115 "EVICT is local-only and reversible"; sync-subscriptions how-subscriptions-work.md
//   lines 117–118 "other peers will re-sync it if it still matches"; swift-sdk store.md line 218 "Cancel or narrow
//   any subscription that still matches the documents before evicting them"). With the cutoff in the subscription an
//   evicted old document stays gone: checked on 5.2.0 with a peer that kept it and even updated it afterwards.
// - The cutoff is fixed at launch, not re-registered as time passes: every registration or argument change makes the
//   mesh re-evaluate what it owes the device, "don't change subscriptions more often than roughly every fifteen
//   minutes" (sync-subscriptions best-practices.md lines 17–19), and re-registering would never evict anything anyway.
//   A booth day is shorter than 24 h, so a document that ages past 24 h while the app runs just stays until the next
//   launch's EVICT; the shared lobby rule already hides a tournament older than 24 h by its own clock. `clock()` is
//   accepted in a 5.2.0 subscription, but no skill says when it is evaluated or by which peer (SF-024), so it is not used.
// - Values are bound as `:name` arguments, never built into the string (write-dql SKILL.md line 55).
// - Flood-fill: every device, host and phone, registers the same two queries (sync-subscriptions best-practices.md
//   lines 34–36), so any peer can relay any tournament document.

// SKILL-FINDING SF-024: no skill says how to cut a subscription by age so an EVICT stays gone; fixed launch-time `:since`, verified on 5.2.0.
extension Tourney {
    /// One DQL statement with its arguments.
    public struct Statement: Equatable, Sendable {
        public enum Arg: Equatable, Sendable {
            case string(String), int(Int64)
            public var value: Any? {
                switch self {
                case .string(let s): s
                case .int(let i): i
                }
            }
        }

        public let collection: String
        public let query: String
        public let arguments: [String: Arg]

        public init(collection: String, query: String, arguments: [String: Arg]) {
            self.collection = collection; self.query = query; self.arguments = arguments
        }

        /// The arguments as Ditto takes them (`execute(query:arguments:)`, `registerSubscription(query:arguments:)`).
        public var dittoArguments: [String: Any?] { arguments.mapValues(\.value) }
    }

    public enum Queries {
        /// How long a tournament or an entry stays on a device: 24 h (spec: "Old tournaments are evicted by age (call: 24 h)").
        public static let maxAgeMs: Int64 = 24 * 60 * 60 * 1000

        /// The process's age cutoff: everything created / registered before it is evicted and never synced again.
        public static func since(nowMs: Int64) -> Int64 { nowMs - maxAgeMs }

        /// The two subscriptions, in the order `[tournaments, tournamentEntries]`; each local observer uses the same
        /// query and arguments. Entries have no event in their `_id`, so they are cut by age only.
        public static func subscriptions(sinceMs: Int64, eventID: String = Collections.eventID) -> [Statement] {
            [
                Statement(collection: Collections.tournaments,
                          query: "SELECT * FROM \(Collections.tournaments) WHERE _id.eventId = :eventId AND createdAt >= :since",
                          arguments: ["eventId": .string(eventID), "since": .int(sinceMs)]),
                Statement(collection: Collections.entries,
                          query: "SELECT * FROM \(Collections.entries) WHERE registeredAt >= :since",
                          arguments: ["since": .int(sinceMs)]),
            ]
        }

        /// The launch's local clean-up, in the same order: exactly what the subscriptions leave out by age. Local only
        /// (never DELETE: other devices keep their copies until their own launch).
        public static func evictions(sinceMs: Int64) -> [Statement] {
            [
                Statement(collection: Collections.tournaments,
                          query: "EVICT FROM \(Collections.tournaments) WHERE createdAt < :since",
                          arguments: ["since": .int(sinceMs)]),
                Statement(collection: Collections.entries,
                          query: "EVICT FROM \(Collections.entries) WHERE registeredAt < :since",
                          arguments: ["since": .int(sinceMs)]),
            ]
        }

        /// Every tournament write: a full or partial document bound as `:doc`, merged into an existing one
        /// (write-dql statements.md §1.5: DO UPDATE "Merge inserted values into the existing document"; keys the
        /// document leaves out are kept, which is what lets `removalDocument` / `statusDocument` be partial).
        public static func write(into collection: String) -> String {
            "INSERT INTO \(collection) DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE"
        }
    }
}
