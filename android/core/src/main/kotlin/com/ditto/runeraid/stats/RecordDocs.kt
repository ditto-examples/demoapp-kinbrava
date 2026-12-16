package com.ditto.runeraid.stats

import com.ditto.runeraid.docs.DocJson
import kotlinx.serialization.json.*

/**
 * Ditto document shapes of the stats records (data-modeling skill: one document per run / match / claim,
 * scope in a composite `_id`, no shared counters, keyed maps instead of arrays where entries are per entity).
 *
 * - `runs`: `_id {hostCode, runId}`; `players` is a map keyed by hero id, each row with its `seat`;
 *   `team` is the sorted hero-id array (written once by the host, so a register is fine).
 * - `arenaResults`: `_id {matchId, heroId}` (the writer's hero); `opponent` is an object.
 * - `claims`: `_id {codeHash, hostCode}`.
 *
 * Every document has `v` = [VERSION]. Times are epoch ms numbers. A field with no value (no event, a bot's
 * code hash) is left out rather than written as null. Write `runs` and `arenaResults` with
 * `INSERT INTO <collection> DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE` (single writer) and `claims` with
 * `ON ID CONFLICT DO NOTHING` (a second MARK CLAIMED on the same host must not move the first mark), using
 * the map from [runDocument] etc.; readers derive `team` and `hasBots` from `players` (the stored values are
 * written for queries and tools, not trusted). Every seat needs a unique, non-empty hero id (bots included):
 * `players` is keyed by it, so a repeated id would drop a seat;
 * read with `item.jsonString()` and [runFromJson] etc. The Swift twin is RRNet's `StatsRecords.swift`;
 * both are tested against the same JSON vectors (`RecordDocsTest`, `StatsRecordsTests.swift`).
 */
object RecordDocs {
    const val RUNS = "runs"
    const val ARENA_RESULTS = "arenaResults"
    const val CLAIMS = "claims"
    const val VERSION = 1

    private inline fun <reified T> write(kind: String, record: T, merge: Boolean = false): Map<String, Any?> =
        DocJson.document(RecordRules.request("writeDocument") {
            put("kind", kind); put("record", Json.encodeToJsonElement(record)); put("merge", merge)
        }.jsonObject)

    fun runDocument(r: RunRecord): Map<String, Any?> = write("run", r)
    fun arenaDocument(r: ArenaRecord): Map<String, Any?> = write("arena", r)
    fun claimDocument(c: ClaimRecord): Map<String, Any?> = write("claim", c)
    fun runWriteDocument(r: RunRecord): Map<String, Any?> = write("run", r, true)
    fun arenaWriteDocument(r: ArenaRecord): Map<String, Any?> = write("arena", r, true)

    /** The document as compact JSON with keys sorted at every level (the test vectors' form). */
    fun runToJson(r: RunRecord): String = DocJson.toJson(runDocument(r)).toString()
    fun arenaToJson(r: ArenaRecord): String = DocJson.toJson(arenaDocument(r)).toString()
    fun arenaWriteJson(r: ArenaRecord): String = DocJson.toJson(arenaWriteDocument(r)).toString()
    fun claimToJson(c: ClaimRecord): String = DocJson.toJson(claimDocument(c)).toString()

    // ---- Reading (null for a document that isn't a valid record) ----

    private inline fun <reified T> read(kind: String, text: String): T? = DocJson.parse(text)?.let { raw ->
        Json.decodeFromJsonElement(RecordRules.request("readDocument") { put("kind", kind); put("raw", raw) })
    }
    fun runFromJson(json: String): RunRecord? = read("run", json)
    fun arenaFromJson(json: String): ArenaRecord? = read("arena", json)
    fun claimFromJson(json: String): ClaimRecord? = read("claim", json)

    fun runsFromJson(json: List<String>): List<RunRecord> = json.mapNotNull(::runFromJson)
    fun arenaResultsFromJson(json: List<String>): List<ArenaRecord> = json.mapNotNull(::arenaFromJson)
    fun claimsFromJson(json: List<String>): List<ClaimRecord> = json.mapNotNull(::claimFromJson)

}
