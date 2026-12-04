package com.ditto.runeraid.net

import android.util.Log
import com.ditto.runeraid.cocos.NativeDitto
import com.ditto.runeraid.stats.RecordDocs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Event stats records over C++ Ditto:
 * `runs` (the Raid host, at each run's end), `arenaResults` (each phone, per Arena match) and `claims` (hosts).
 * Every device registers the same three whole-collection `SELECT *` queries at start and keeps them.
 */
class StatsSync(@Suppress("unused") ditto: NativeDittoHandle) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val subscriptions = mutableListOf<Long>()
    private val observers = mutableListOf<Long>()
    private val counts = HashMap<String, Int>()
    private val _data = MutableStateFlow(StatsRecords())

    /** Every record on this device, live: the leaderboard, prize codes and MY CODES read it. */
    val data: StateFlow<StatsRecords> = _data.asStateFlow()

    init {
        for (collection in COLLECTIONS) {
            try {
                subscriptions += NativeDitto.registerSubscription("SELECT * FROM $collection", "")
                val time = when (collection) {
                    RecordDocs.RUNS -> "endedAtMs"
                    RecordDocs.ARENA_RESULTS -> "playedAtMs"
                    else -> "claimedAtMs"
                }
                val queue = Channel<String>(Channel.UNLIMITED)
                scope.launch {
                    for (jsonArray in queue) {
                        val arr = runCatching { JSONArray(jsonArray) }.getOrNull() ?: continue
                        var newest: Pair<Long, String>? = null
                        val docs = ArrayList<String>(arr.length())
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            docs += obj.toString()
                            val at = obj.optLong(time, 0)
                            if (newest == null || at > newest.first) {
                                val id = obj.optJSONObject("_id")?.let { o ->
                                    o.keys().asSequence().sorted().joinToString(",") { "$it=${o.opt(it)}" }
                                } ?: "?"
                                newest = at to id
                            }
                        }
                        update(collection, docs.size, newest?.second)
                        publish(collection, docs)
                    }
                }
                observers += NativeDitto.registerObserver("SELECT * FROM $collection", "") { _, jsonArray ->
                    queue.trySend(jsonArray)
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

        suspend fun write(
            @Suppress("unused") ditto: NativeDittoHandle,
            collection: String,
            doc: Map<String, Any?>,
            label: String,
            keepExisting: Boolean = false,
        ) {
            val conflict = if (keepExisting) "DO NOTHING" else "DO UPDATE"
            val argsJson = mapToJsonObject(mapOf("doc" to doc)).toString()
            val query = "INSERT INTO $collection DOCUMENTS (:doc) ON ID CONFLICT $conflict"
            for (attempt in 1..3) {
                try {
                    withContext(Dispatchers.IO) {
                        NativeDitto.execute(query, argsJson)
                    }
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
