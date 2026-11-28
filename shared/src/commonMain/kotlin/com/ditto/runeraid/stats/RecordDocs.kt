package com.ditto.runeraid.stats

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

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

    // ---- Writing ----

    fun runDocument(r: RunRecord): Map<String, Any?> = compact(
        "_id" to mapOf("hostCode" to r.hostCode, "runId" to r.runId),
        "v" to VERSION,
        "startedAtMs" to r.startedAtMs,
        "endedAtMs" to r.endedAtMs,
        "tableLabel" to r.tableLabel,
        "eventName" to r.eventName,
        "difficulty" to r.difficulty,
        "outcome" to r.outcome.wire,
        "score" to r.score,
        "roomsCleared" to r.roomsCleared,
        "hasBots" to r.hasBots,
        "team" to r.team,
        "players" to r.players.withIndex().associate { (seat, p) ->
            p.heroId to compact(
                "seat" to seat,
                "deviceCode" to p.deviceCode,
                "characterName" to p.characterName,
                "classId" to p.classId,
                "portraitId" to p.portraitId,
                "isBot" to p.isBot,
                "damage" to p.damage,
                "healing" to p.healing,
                "saves" to p.saves,
                "codeHash" to p.codeHash,
            )
        },
    )

    fun arenaDocument(r: ArenaRecord): Map<String, Any?> = compact(
        "_id" to mapOf("matchId" to r.matchId, "heroId" to r.me.heroId),
        "v" to VERSION,
        "playedAtMs" to r.playedAtMs,
        "eventName" to r.eventName,
        "deviceCode" to r.me.deviceCode,
        "characterName" to r.me.characterName,
        "classId" to r.me.classId,
        "portraitId" to r.me.portraitId,
        "opponent" to mapOf(
            "heroId" to r.opponent.heroId,
            "deviceCode" to r.opponent.deviceCode,
            "characterName" to r.opponent.characterName,
            "classId" to r.opponent.classId,
            "portraitId" to r.opponent.portraitId,
        ),
        "outcome" to r.outcome.wire,
        "hpLeft" to r.hpLeft,
        "damageDealt" to r.damageDealt,
        "hasBots" to r.hasBots,
        "codeHash" to r.codeHash,
    )

    fun claimDocument(c: ClaimRecord): Map<String, Any?> = mapOf(
        "_id" to mapOf("codeHash" to c.codeHash, "hostCode" to c.hostCode),
        "v" to VERSION,
        "kind" to c.kind.wire,
        "recordId" to c.recordId,
        "claimedAtMs" to c.claimedAtMs,
    )

    /**
     * The documents as they are written to Ditto: every optional field present, as null when it has no value (a run's
     * `eventName` and each row's `codeHash`; an Arena record's `eventName` and `codeHash`). A write with
     * `ON ID CONFLICT DO UPDATE` merges objects key by key and keeps keys the new document leaves out (data-modeling
     * skill: "a MAP overwrite keeps omitted keys"), so leaving a field out could keep an older write's value. Readers
     * treat null as no value. [runDocument] / [arenaDocument] stay the compact form of the test vectors.
     */
    fun runWriteDocument(r: RunRecord): Map<String, Any?> {
        val doc = runDocument(r).toMutableMap()
        doc["eventName"] = r.eventName
        @Suppress("UNCHECKED_CAST")
        val players = doc["players"] as Map<String, Map<String, Any?>>
        doc["players"] = players.mapValues { (heroId, row) -> row + ("codeHash" to r.players.firstOrNull { it.heroId == heroId }?.codeHash) }
        return doc
    }

    fun arenaWriteDocument(r: ArenaRecord): Map<String, Any?> =
        arenaDocument(r) + mapOf("eventName" to r.eventName, "codeHash" to r.codeHash)

    /** The document as compact JSON with keys sorted at every level (the test vectors' form). */
    fun runToJson(r: RunRecord): String = toJson(runDocument(r)).toString()
    fun arenaToJson(r: ArenaRecord): String = toJson(arenaDocument(r)).toString()
    fun arenaWriteJson(r: ArenaRecord): String = toJson(arenaWriteDocument(r)).toString()
    fun claimToJson(c: ClaimRecord): String = toJson(claimDocument(c)).toString()

    // ---- Reading (null for a document that isn't a valid record) ----

    fun runFromJson(json: String): RunRecord? = parse(json)?.let(::run)
    fun arenaFromJson(json: String): ArenaRecord? = parse(json)?.let(::arena)
    fun claimFromJson(json: String): ClaimRecord? = parse(json)?.let(::claim)

    fun runsFromJson(json: List<String>): List<RunRecord> = json.mapNotNull(::runFromJson)
    fun arenaResultsFromJson(json: List<String>): List<ArenaRecord> = json.mapNotNull(::arenaFromJson)
    fun claimsFromJson(json: List<String>): List<ClaimRecord> = json.mapNotNull(::claimFromJson)

    private fun run(o: JsonObject): RunRecord? {
        val id = o["_id"] as? JsonObject ?: return null
        val players = (o["players"] as? JsonObject ?: return null).map { (heroId, v) ->
            val p = v as? JsonObject ?: return null
            (p.int("seat") ?: return null) to RunPlayerRow(
                heroId = heroId,
                deviceCode = p.str("deviceCode") ?: return null,
                characterName = p.str("characterName") ?: return null,
                classId = p.str("classId") ?: return null,
                portraitId = p.int("portraitId") ?: return null,
                isBot = p.bool("isBot") ?: return null,
                damage = p.int("damage") ?: return null,
                healing = p.int("healing") ?: return null,
                saves = p.int("saves") ?: return null,
                codeHash = p.str("codeHash"),
            )
        }.sortedBy { it.first }.map { it.second }
        // team and hasBots are worked out from the seats, never trusted from the document: a synced document
        // whose stored team disagrees with its players (a buggy or future writer) must not mislabel or break a
        // board. A stored hasBots = true still counts (it can only keep a run off the boards).
        val record = RunRecord.create(
            runId = id.str("runId") ?: return null,
            startedAtMs = o.long("startedAtMs") ?: return null,
            endedAtMs = o.long("endedAtMs") ?: return null,
            hostCode = id.str("hostCode") ?: return null,
            tableLabel = o.str("tableLabel") ?: return null,
            eventName = o.str("eventName"),
            difficulty = o.str("difficulty") ?: return null,
            outcome = o.str("outcome")?.let(RunOutcome::fromWire) ?: return null,
            score = o.int("score") ?: return null,
            roomsCleared = o.int("roomsCleared") ?: return null,
            players = players,
        )
        return if (o.bool("hasBots") == true) record.copy(hasBots = true) else record
    }

    private fun side(o: JsonObject, heroId: String?): ArenaSide? = ArenaSide(
        heroId = heroId ?: o.str("heroId") ?: return null,
        deviceCode = o.str("deviceCode") ?: return null,
        characterName = o.str("characterName") ?: return null,
        classId = o.str("classId") ?: return null,
        portraitId = o.int("portraitId") ?: return null,
    )

    private fun arena(o: JsonObject): ArenaRecord? {
        val id = o["_id"] as? JsonObject ?: return null
        return ArenaRecord(
            matchId = id.str("matchId") ?: return null,
            playedAtMs = o.long("playedAtMs") ?: return null,
            eventName = o.str("eventName"),
            me = side(o, id.str("heroId") ?: return null) ?: return null,
            opponent = side(o["opponent"] as? JsonObject ?: return null, null) ?: return null,
            outcome = o.str("outcome")?.let(::arenaResultFromWire) ?: return null,
            hpLeft = o.int("hpLeft") ?: return null,
            damageDealt = o.int("damageDealt") ?: return null,
            hasBots = o.bool("hasBots") ?: return null,
            codeHash = o.str("codeHash"),
        )
    }

    private fun claim(o: JsonObject): ClaimRecord? {
        val id = o["_id"] as? JsonObject ?: return null
        return ClaimRecord(
            codeHash = id.str("codeHash") ?: return null,
            kind = o.str("kind")?.let(RecordKind::fromWire) ?: return null,
            recordId = o.str("recordId") ?: return null,
            hostCode = id.str("hostCode") ?: return null,
            claimedAtMs = o.long("claimedAtMs") ?: return null,
        )
    }

    // ---- Helpers ----

    private fun compact(vararg pairs: Pair<String, Any?>): Map<String, Any?> = pairs.filter { it.second != null }.toMap()

    private fun parse(json: String): JsonObject? = try {
        Json.parseToJsonElement(json) as? JsonObject
    } catch (_: Exception) {
        null
    }

    private fun JsonObject.prim(key: String): JsonPrimitive? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }
    private fun JsonObject.str(key: String): String? = prim(key)?.takeIf { it.isString }?.content
    private fun JsonObject.bool(key: String): Boolean? = prim(key)?.takeIf { !it.isString }?.booleanOrNull
    private fun JsonObject.long(key: String): Long? = prim(key)?.takeIf { !it.isString }?.let { p ->
        p.longOrNull ?: p.doubleOrNull?.takeIf { it.isFinite() && it == kotlin.math.floor(it) }?.toLong()
    }
    private fun JsonObject.int(key: String): Int? = long(key)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

    private fun toJson(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is String -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Map<*, *> -> JsonObject(v.entries.sortedBy { it.key as String }.associate { (k, x) -> k as String to toJson(x) })
        is List<*> -> JsonArray(v.map(::toJson))
        else -> error("Not a document value: $v")
    }
}
