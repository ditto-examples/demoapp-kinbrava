package com.ditto.runeraid.net

import android.util.Log
import com.ditto.kotlin.Ditto
import com.ditto.kotlin.DittoStoreObserver
import com.ditto.kotlin.DittoSyncSubscription
import com.ditto.runeraid.tournament.TourneyDoc
import com.ditto.runeraid.tournament.TourneyDocs
import com.ditto.runeraid.tournament.TourneyEntryDoc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Every PvP Tournament document on this device (newer than this launch − 24 h), parsed with the shared
 * [TourneyDocs] readers ([TournamentSync.data]); [version] goes up on every change. Twin of RRNet's `TourneyData`
 * (which keeps JSON for the Swift adapters).
 */
data class TourneyRecords(
    val tournaments: List<TourneyDoc> = emptyList(),
    val entries: List<TourneyEntryDoc> = emptyList(),
    val version: Int = 0,
)

/**
 * The PvP Tournament's two collections over Ditto, on every device from start: `tournaments` (the host writes) and
 * `tournamentEntries` (each phone writes its own). Shapes: the shared [TourneyDocs]; statements: [TourneyQueries],
 * where the reasoning behind each one is written down. Twin of RRNet's `TournamentSync.swift`; the two behave the same.
 *
 * - Subscriptions: the same two queries on every device, so any peer relays any tournament (sync-subscriptions
 *   best-practices "Design for flood-fill"), each cut at `since` = launch − 24 h, fixed for the process
 *   (best-practices "Keep subscriptions stable"). Registered once here and kept.
 * - Once at start, a local `EVICT` of everything older than the same cutoff (logged with the count). Because the
 *   subscriptions exclude those documents too, an evicted one is never synced back (checked on 5.2.0).
 * - One local observer per collection with the subscription's query. Its handler starts on the MAIN thread on Android
 *   (kotlin-sdk skill, Threads), so extraction and parsing hop to Dispatchers.Default inside it; delivery stays
 *   serialized (the handler is suspend and the next event waits for it), so [data] updates in order. A document a
 *   reader skips is logged once with its `_id`. Nothing in the handler can throw out of it (an escaping exception
 *   would close the observer, kotlin-sdk observers.md "Exceptions kill observers"), except a CancellationException,
 *   rethrown so a shutdown is not logged as a failed update.
 */
class TournamentSync(
    ditto: Ditto,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    nowMs: Long = System.currentTimeMillis(),
) {
    /** The age cutoff of this process (epoch ms). */
    val sinceMs: Long = TourneyQueries.since(nowMs)
    private val subscriptions = mutableListOf<DittoSyncSubscription>()
    private val observers = mutableListOf<DittoStoreObserver>()
    private val counts = HashMap<String, Int>()
    private val skipped = HashSet<String>()
    private val _data = MutableStateFlow(TourneyRecords())
    /** Every tournament document on this device, live: the host board, the phone lobby and registration read it. */
    val data: StateFlow<TourneyRecords> = _data.asStateFlow()

    init {
        for (statement in TourneyQueries.subscriptions(sinceMs)) {
            val collection = statement.collection
            try {
                subscriptions += ditto.sync.registerSubscription(statement.query, statement.arguments)
                observers += ditto.store.registerObserver(statement.query, statement.arguments) { result ->
                    try {
                        withContext(Dispatchers.Default) {
                            // Extract inside the handler (kotlin-sdk skill: items close when it returns).
                            val docs = result.items.map { it.jsonString() }
                            update(collection, docs.size)
                            publish(collection, docs)
                        }
                    } catch (c: CancellationException) {
                        throw c // shutdown: the observer's scope is going away, not a failed update (as `write`)
                    } catch (t: Throwable) {
                        Log.e(StreamHub.TAG, "tourney: $collection observer update failed", t)
                    }
                }
            } catch (t: Throwable) {
                Log.e(StreamHub.TAG, "tourney: $collection subscription failed", t)
            }
        }
        scope.launch { evictOld(ditto) }
    }

    /**
     * The launch's local clean-up ([TourneyQueries.evictions]): documents older than the cutoff leave this device's
     * store. Never blocks start; a failure is logged and the documents simply stay (no screen shows them: the
     * observers use the cutoff too).
     */
    private suspend fun evictOld(ditto: Ditto) {
        for (statement in TourneyQueries.evictions(sinceMs)) {
            try {
                val n = ditto.store.execute(statement.query, statement.arguments) { it.mutatedDocumentIds().size }
                Log.i(StreamHub.TAG, "tourney: evicted $n ${statement.collection} document(s) older than 24 h")
            } catch (t: Throwable) {
                Log.e(StreamHub.TAG, "tourney: evicting ${statement.collection} failed", t)
            }
        }
    }

    private fun publish(collection: String, docs: List<String>) {
        if (collection == TourneyDocs.TOURNAMENTS) {
            val (parsed, bad) = TourneyQueries.parseAll(docs, TourneyDocs::tournamentFromJson)
            logSkipped(collection, bad)
            _data.update { it.copy(tournaments = parsed, version = it.version + 1) }
        } else {
            val (parsed, bad) = TourneyQueries.parseAll(docs, TourneyDocs::entryFromJson)
            logSkipped(collection, bad)
            _data.update { it.copy(entries = parsed, version = it.version + 1) }
        }
    }

    private fun logSkipped(collection: String, ids: List<String>) {
        for (id in ids) {
            if (synchronized(skipped) { skipped.add("$collection $id") }) Log.w(StreamHub.TAG, "tourney: skipped $collection $id")
        }
    }

    private fun update(collection: String, count: Int) {
        synchronized(counts) {
            if (counts[collection] == count) return
            counts[collection] = count
        }
        Log.i(StreamHub.TAG, "tourney: $collection $count document(s)")
    }

    companion object {
        /**
         * Writes one tournament document with `INSERT INTO <collection> DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE`
         * ([TourneyQueries.write]). Pass [TourneyDocs.entryWriteDocument] or the host's full / status / removal document
         * (partial ones: DO UPDATE keeps every key they leave out). A relaunch's full rewrite is built from the document
         * read back from [data], so it keeps `createdAt`, `seed` and `status`. Tried up to 3 times, logged
         * `tourney: wrote <collection> <label>`. Returns whether it was written. Twin of RRNet's `TournamentSync.write`.
         */
        suspend fun write(ditto: Ditto, collection: String, doc: Map<String, Any?>, label: String): Boolean {
            for (attempt in 1..3) {
                try {
                    ditto.store.execute(TourneyQueries.write(collection), mapOf("doc" to doc))
                    Log.i(StreamHub.TAG, "tourney: wrote $collection $label")
                    return true
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t // the caller's scope is gone: not a failed write
                    Log.e(StreamHub.TAG, "tourney: writing $collection $label failed (attempt $attempt)", t)
                    if (attempt < 3) delay(attempt * 1_000L)
                }
            }
            return false
        }
    }
}
