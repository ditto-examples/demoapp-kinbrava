package com.ditto.runeraid.net

import android.util.Log
import com.ditto.kotlin.Ditto
import com.ditto.kotlin.DittoStoreObserver
import com.ditto.kotlin.DittoSyncSubscription
import com.ditto.runeraid.stats.ArenaRecord
import com.ditto.runeraid.stats.ClaimCode
import com.ditto.runeraid.stats.ClaimRecord
import com.ditto.runeraid.stats.RecordDocs
import com.ditto.runeraid.stats.RunRecord
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Every event stats record on this device, read from the synced documents ([StatsSync.data]); [version] goes up on
 * every change. The screens rank and look up with the shared rules (Leaderboard, RecordLookup, PhoneCodes).
 * Twin of RRNet's `StatsData` (which keeps JSON for the Swift adapters).
 */
data class StatsRecords(
    val runs: List<RunRecord> = emptyList(),
    val arena: List<ArenaRecord> = emptyList(),
    val claims: List<ClaimRecord> = emptyList(),
    val version: Int = 0,
)

/**
 * Claim-code hashes already worked out in this process (code → hash), so a results screen or MY CODES doesn't hash
 * the same code twice (50,000 SHA-256 rounds, ~150 ms on a phone). Twin of RRFormat's `ClaimHashes`.
 */
object ClaimHashes {
    private val hashes = ConcurrentHashMap<String, String>()
    fun get(code: String): String? = hashes[code]
    fun put(code: String, hash: String) { hashes[code] = hash }
    /** The hash of [code], worked out on Dispatchers.Default on first use; null for an invalid code. */
    suspend fun hash(code: String): String? = get(code) ?: withContext(Dispatchers.Default) {
        ClaimCode.digestOf(code)?.also { put(code, it) }
    }
}

/**
 * Event stats records over Ditto (docs/superpowers/specs/2026-11-20-settings-events-stats-design.md, project 2):
 * `runs` (the Raid host, at each run's end), `arenaResults` (each phone, per Arena match) and `claims` (hosts).
 * Shapes and ids: the shared Kotlin [RecordDocs]. Twin of RRNet's `StatsSync.swift`.
 *
 * Subscriptions (sync-subscriptions skill): every device registers the same three whole-collection `SELECT *` queries
 * at start and keeps them, so any peer can relay any record (same subscription shape on every peer) and the leaderboard
 * can show all time. The event filter is a local query on the record's `eventName` label, never a subscription;
 * discovery (`_id.eventId` on `tables` / `arenaMatches`) is unchanged. A small local observer per collection keeps
 * counts and logs each change (`stats:` log lines).
 */
class StatsSync(ditto: Ditto) {
    private val subscriptions = mutableListOf<DittoSyncSubscription>()
    private val observers = mutableListOf<DittoStoreObserver>()
    private val counts = HashMap<String, Int>()
    private val _data = MutableStateFlow(StatsRecords())
    /** Every record on this device, live: the leaderboard, prize codes and MY CODES read it. */
    val data: StateFlow<StatsRecords> = _data.asStateFlow()

    init {
        for (collection in COLLECTIONS) {
            try {
                subscriptions += ditto.sync.registerSubscription("SELECT * FROM $collection")
                val time = when (collection) {
                    RecordDocs.RUNS -> "endedAtMs"
                    RecordDocs.ARENA_RESULTS -> "playedAtMs"
                    else -> "claimedAtMs"
                }
                // This handler starts on the MAIN thread on Android (kotlin-sdk skill, Threads), so the extraction and the parse hop to
                // Dispatchers.Default inside it (delivery is serialized: the handler is suspend and the next event waits
                // for it), so updates stay in order and main only gets the result.
                observers += ditto.store.registerObserver("SELECT * FROM $collection") { result ->
                    withContext(Dispatchers.Default) {
                        // Extract inside the handler (kotlin-sdk skill: items close when it returns).
                        var newest: Pair<Long, String>? = null
                        val docs = ArrayList<String>(result.items.size)
                        for (item in result.items) {
                            val json = item.jsonString()
                            docs += json
                            val v = runCatching { JSONObject(json) }.getOrNull() ?: continue
                            val at = v.optLong(time, 0)
                            if (newest == null || at > newest.first) {
                                val id = v.optJSONObject("_id")?.let { o -> o.keys().asSequence().sorted().joinToString(",") { "$it=${o.opt(it)}" } } ?: "?"
                                newest = at to id
                            }
                        }
                        update(collection, result.items.size, newest?.second)
                        publish(collection, docs)
                    }
                }
            } catch (t: Throwable) {
                Log.e(StreamHub.TAG, "stats: $collection subscription failed", t)
            }
        }
    }

    private fun publish(collection: String, docs: List<String>) {
        when (collection) {
            RecordDocs.RUNS -> RecordDocs.runsFromJson(docs).let { r -> _data.update { it.copy(runs = r, version = it.version + 1) } }
            RecordDocs.ARENA_RESULTS -> RecordDocs.arenaResultsFromJson(docs).let { a -> _data.update { it.copy(arena = a, version = it.version + 1) } }
            else -> RecordDocs.claimsFromJson(docs).let { c -> _data.update { it.copy(claims = c, version = it.version + 1) } }
        }
    }

    private fun update(collection: String, count: Int, newest: String?) {
        synchronized(counts) {
            if (counts[collection] == count) return
            counts[collection] = count
        }
        Log.i(StreamHub.TAG, "stats: $collection $count document(s)${newest?.let { ", newest {$it}" } ?: ""}")
    }

    companion object {
        val COLLECTIONS = listOf(RecordDocs.RUNS, RecordDocs.ARENA_RESULTS, RecordDocs.CLAIMS)

        /**
         * Writes one record document with `INSERT INTO <collection> DOCUMENTS (:doc) ON ID CONFLICT <conflict>` (write-dql
         * skill). [keepExisting] false: `DO UPDATE`, a final record (one writer per document), so a re-send replaces it.
         * True: `DO NOTHING`, a partial record that must never replace anything (a late retry can't overwrite the final
         * one). Pass the write form ([RecordDocs.runWriteDocument] / [RecordDocs.arenaWriteDocument]: every optional
         * field present, null when none), so a DO UPDATE merge never keeps a field of an older write. Never blocks
         * gameplay: failures are logged and retried a few times. Twin of RRNet's `StatsSync.write`.
         */
        suspend fun write(ditto: Ditto, collection: String, doc: Map<String, Any?>, label: String, keepExisting: Boolean = false) {
            val conflict = if (keepExisting) "DO NOTHING" else "DO UPDATE"
            for (attempt in 1..3) {
                try {
                    ditto.store.execute("INSERT INTO $collection DOCUMENTS (:doc) ON ID CONFLICT $conflict", mapOf("doc" to doc))
                    Log.i(StreamHub.TAG, "stats: wrote $collection $label")
                    return
                } catch (t: Throwable) {
                    Log.e(StreamHub.TAG, "stats: writing $collection $label failed (attempt $attempt)", t)
                    delay(attempt * 1_000L)
                }
            }
        }
    }
}
