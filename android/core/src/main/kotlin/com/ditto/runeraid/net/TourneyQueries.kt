package com.ditto.runeraid.net

import com.ditto.runeraid.tournament.TourneyDocs

/** One DQL statement with its arguments (values are always bound, never built into [query]). */
data class TourneyStatement(val collection: String, val query: String, val arguments: Map<String, Any>)

/**
 * The DQL statements [TournamentSync] runs on every device, built by pure functions so both platforms test the exact
 * strings and arguments. Swift twin: RRFormat `Tourney.Queries` (`TourneyQueriesTests.swift`). Change both together.
 *
 * Why each statement looks the way it does (Ditto skills under test, getditto/agent-skills@75f83fe, SDK 5.2.0):
 * - Subscriptions carry an age cutoff `>= :since`, `since` = this launch's time − 24 h, fixed for the process. An
 *   `EVICT` is local only and a peer that still holds the document re-syncs it if it still matches a subscription
 *   (write-dql SKILL.md line 115 "EVICT is local-only and reversible"; sync-subscriptions how-subscriptions-work.md
 *   lines 117–118 "other peers will re-sync it if it still matches"). With the cutoff in the subscription an evicted
 *   old document stays gone: checked on 5.2.0 with a peer that kept it and even updated it afterwards.
 * - The cutoff is fixed at launch, not re-registered as time passes: "don't change subscriptions more often than
 *   roughly every fifteen minutes" (sync-subscriptions best-practices.md lines 17–19), and re-registering would never
 *   evict anything anyway. A booth day is shorter than 24 h, so a document that ages past 24 h while the app runs just
 *   stays until the next launch's EVICT; the shared lobby rule already hides a tournament older than 24 h by its own
 *   clock. `clock()` is accepted in a 5.2.0 subscription, but no skill says when or by which peer it is evaluated
 *   (SF-024), so it is not used.
 * - Values are bound as `:name` arguments (write-dql SKILL.md line 55).
 * - Flood-fill: every device registers the same two queries (sync-subscriptions best-practices.md lines 34–36).
 */
// SKILL-FINDING SF-024: no skill says how to cut a subscription by age so an EVICT stays gone; fixed launch-time `:since`, verified on 5.2.0.
object TourneyQueries {
    /** How long a tournament or an entry stays on a device: 24 h (spec: "Old tournaments are evicted by age (call: 24 h)"). */
    const val MAX_AGE_MS: Long = 24L * 60 * 60 * 1000

    /** The process's age cutoff: everything created / registered before it is evicted and never synced again. */
    fun since(nowMs: Long): Long = nowMs - MAX_AGE_MS

    /**
     * The two subscriptions, in the order `[tournaments, tournamentEntries]`; each local observer uses the same query and
     * arguments. Entries have no event in their `_id`, so they are cut by age only.
     */
    fun subscriptions(sinceMs: Long, eventId: String = TourneyDocs.EVENT_ID): List<TourneyStatement> = listOf(
        TourneyStatement(
            TourneyDocs.TOURNAMENTS,
            "SELECT * FROM ${TourneyDocs.TOURNAMENTS} WHERE _id.eventId = :eventId AND createdAt >= :since",
            mapOf("eventId" to eventId, "since" to sinceMs),
        ),
        TourneyStatement(
            TourneyDocs.ENTRIES,
            "SELECT * FROM ${TourneyDocs.ENTRIES} WHERE registeredAt >= :since",
            mapOf("since" to sinceMs),
        ),
    )

    /** The launch's local clean-up, in the same order: exactly what the subscriptions leave out by age. Local only. */
    fun evictions(sinceMs: Long): List<TourneyStatement> = listOf(
        TourneyStatement(TourneyDocs.TOURNAMENTS, "EVICT FROM ${TourneyDocs.TOURNAMENTS} WHERE createdAt < :since", mapOf("since" to sinceMs)),
        TourneyStatement(TourneyDocs.ENTRIES, "EVICT FROM ${TourneyDocs.ENTRIES} WHERE registeredAt < :since", mapOf("since" to sinceMs)),
    )

    /**
     * Every tournament write: a full or partial document bound as `:doc`, merged into an existing one (write-dql
     * statements.md §1.5: DO UPDATE "Merge inserted values into the existing document"; keys the document leaves out
     * are kept, which is what lets the status and removal documents be partial).
     */
    fun write(collection: String): String = "INSERT INTO $collection DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE"

    /**
     * Parses one collection's documents with [parse] (a `TourneyDocs` reader, which never throws). Returns the parsed
     * documents and, for each one that didn't parse, its `_id` for the log ([TourneyDocs.idForLog]).
     */
    fun <T> parseAll(docs: List<String>, parse: (String) -> T?): Pair<List<T>, List<String>> {
        val parsed = ArrayList<T>(docs.size)
        val skipped = ArrayList<String>()
        for (json in docs) parse(json)?.let { parsed += it } ?: run { skipped += TourneyDocs.idForLog(json) }
        return parsed to skipped
    }
}
