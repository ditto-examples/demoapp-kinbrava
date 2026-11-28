package com.ditto.runeraid.cocos

import android.app.Activity
import android.util.Log
import com.ditto.runeraid.stats.ArenaRecord
import com.ditto.runeraid.stats.RecordDocs
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** Explicitly launched Task 2 document spike. No Arena streams, claims, or leaderboard UI. */
object PocDocumentSmoke {
    private const val TAG = "RuneRaidCocos"
    private const val MATCH_SUBSCRIPTION_QUERY =
        "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId"
    private const val MATCH_QUERY =
        "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId AND _id.matchId = :matchId"
    private const val RESULT_QUERY =
        "SELECT * FROM arenaResults WHERE eventName = :eventName"

    private val started = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "poc-dql-io")
    }

    @JvmStatic
    fun start(
        activity: Activity,
        mode: String,
        tcpServer: String?,
        listenTcpOverride: Boolean? = null,
        transportsArg: String? = null,
        profile: String? = null,
    ) {
        val valid = setOf("write", "verify", "offlineWrite", "relayWrite", "relayHold", "relayVerify")
        if (mode !in valid) {
            Log.e(TAG, "DITTO_CPP_DOCUMENT FAIL mode=$mode: expected one of $valid")
            return
        }
        if (!started.compareAndSet(false, true)) {
            Log.i(TAG, "DITTO_CPP_DOCUMENT ignored mode=$mode; already started")
            return
        }
        val profileName = profile?.takeIf { it.matches(Regex("[a-z0-9-]{1,24}")) }
        val directorySuffix = if (profileName != null) "ditto-cpp-poc-$profileName" else "ditto-cpp-poc"
        val transports = if (transportsArg != null) {
            PocTransportSelection.fromArg(transportsArg)
        } else {
            PocTransportSelection.fromArg("tcp")
        }
        val listenTcp = listenTcpOverride ?: (mode != "offlineWrite" && tcpServer.isNullOrEmpty())
        try {
            NativeDitto.open(
                "${activity.filesDir.absolutePath}/$directorySuffix",
                BuildConfig.DITTO_DATABASE_ID,
                BuildConfig.DITTO_OFFLINE_LICENSE,
                tcpServer.orEmpty(),
                listenTcp,
                true,
                true,
                transports.lan,
                transports.bluetoothLe,
                transports.wifiAware,
                PocPeerMetadata.encode("DocSmoke", "mage", 1, profileName ?: "DOC0", "menu"),
                activity.applicationContext,
            )
            val localPeerKey = NativeDitto.localPeerKey()
            Log.i(
                TAG,
                "DITTO_CPP_DOCUMENT opened SDK=${NativeDitto.version()} mode=$mode " +
                    "peer=$localPeerKey transports=${transports.label} listenTcp=$listenTcp " +
                    "tcpConnect=${tcpServer ?: "none"} profile=${profileName ?: "default"} " +
                    "thread=${Thread.currentThread().name}",
            )
            executor.execute {
                try {
                    run(mode, localPeerKey)
                } catch (error: Exception) {
                    Log.e(TAG, "DITTO_CPP_DOCUMENT FAIL mode=$mode: ${error.message}", error)
                }
            }
        } catch (error: Exception) {
            Log.e(TAG, "DITTO_CPP_DOCUMENT FAIL mode=open: ${error.message}", error)
        }
    }

    @JvmStatic
    fun close() {
        if (!started.get()) return
        executor.execute {
            NativeDitto.close()
            Log.i(TAG, "DITTO_CPP_DOCUMENT closed; subscriptions cancelled")
        }
    }

    private fun run(mode: String, localPeerKey: String) {
        registerSubscriptions()
        when (mode) {
            "write", "verify" -> {
                val expectedMatch = PocDocumentFixtures.expectedMatch(localPeerKey)
                val expectedRecords = PocDocumentFixtures.records()
                if (mode == "write") {
                    // Repeat every upsert: conflict updates must remain idempotent and produce one result per hero.
                    repeat(2) {
                        PocDocumentFixtures.matchWrites(localPeerKey).forEach { document ->
                            upsert("arenaMatches", document)
                        }
                        expectedRecords.forEach { record ->
                            val document = Json.parseToJsonElement(RecordDocs.arenaWriteJson(record)).jsonObject
                            upsert(RecordDocs.ARENA_RESULTS, document)
                        }
                    }
                    Log.i(TAG, "DITTO_CPP_DOCUMENT writes complete on ${Thread.currentThread().name}")
                }
                verifyMatch(expectedMatch)
                verifyRecords(expectedRecords)
                Log.i(
                    TAG,
                    "DITTO_CPP_DOCUMENT PASS mode=$mode subscriptions=4 matchPlayers=2 " +
                        "arenaResults=2 exactlyOnePerHero=true writes=${mode == "write"}",
                )
            }
            "offlineWrite", "relayWrite" -> {
                val runRecord = PocDocumentFixtures.relayRunRecord()
                val arenaRecord = PocDocumentFixtures.relayArenaRecord()
                val claimRecord = PocDocumentFixtures.relayClaimRecord()
                repeat(2) {
                    upsert(RecordDocs.RUNS, Json.parseToJsonElement(RecordDocs.runToJson(runRecord)).jsonObject)
                    upsert(RecordDocs.ARENA_RESULTS, Json.parseToJsonElement(RecordDocs.arenaWriteJson(arenaRecord)).jsonObject)
                    upsert(
                        RecordDocs.CLAIMS,
                        Json.parseToJsonElement(RecordDocs.claimToJson(claimRecord)).jsonObject,
                        keepExisting = true,
                    )
                }
                verifyRelayRecords(runRecord, arenaRecord, claimRecord)
                Log.i(
                    TAG,
                    "DITTO_CPP_DOCUMENT PASS mode=$mode subscriptions=4 runs=1 arenaResults=1 claims=1 " +
                        "peers=${NativeDitto.presencePeersJson()}",
                )
            }
            "relayHold" -> {
                Log.i(TAG, "DITTO_CPP_DOCUMENT RELAY_HOLD ready; peers=${NativeDitto.presencePeersJson()}")
                val deadline = System.currentTimeMillis() + 45_000L
                while (System.currentTimeMillis() < deadline && !Thread.currentThread().isInterrupted) {
                    Thread.sleep(2_000L)
                    val runCount = select("SELECT * FROM ${RecordDocs.RUNS}", buildJsonObject {}).size
                    val arenaCount = select("SELECT * FROM ${RecordDocs.ARENA_RESULTS}", buildJsonObject {}).size
                    val claimCount = select("SELECT * FROM ${RecordDocs.CLAIMS}", buildJsonObject {}).size
                    Log.i(
                        TAG,
                        "DITTO_CPP_DOCUMENT RELAY_HOLD runs=$runCount arenaResults=$arenaCount claims=$claimCount " +
                            "peers=${NativeDitto.presencePeersJson()}",
                    )
                }
            }
            "relayVerify" -> {
                val runRecord = PocDocumentFixtures.relayRunRecord()
                val arenaRecord = PocDocumentFixtures.relayArenaRecord()
                val claimRecord = PocDocumentFixtures.relayClaimRecord()
                val deadline = System.currentTimeMillis() + 25_000L
                var verified = false
                var lastError: Throwable? = null
                while (System.currentTimeMillis() < deadline) {
                    try {
                        verifyRelayRecords(runRecord, arenaRecord, claimRecord)
                        verified = true
                        break
                    } catch (error: Throwable) {
                        lastError = error
                        Thread.sleep(500L)
                    }
                }
                if (!verified) throw IllegalStateException("relayVerify failed: ${lastError?.message}", lastError)
                Log.i(
                    TAG,
                    "DITTO_CPP_DOCUMENT PASS mode=relayVerify subscriptions=4 runs=1 arenaResults=1 claims=1 " +
                        "peers=${NativeDitto.presencePeersJson()}",
                )
            }
        }
    }

    private fun registerSubscriptions() {
        val expected = linkedSetOf(
            MATCH_SUBSCRIPTION_QUERY,
            "SELECT * FROM ${RecordDocs.RUNS}",
            "SELECT * FROM ${RecordDocs.ARENA_RESULTS}",
            "SELECT * FROM ${RecordDocs.CLAIMS}",
        )
        NativeDitto.registerSubscription(MATCH_SUBSCRIPTION_QUERY, eventArguments().toString())
        expected.drop(1).forEach { query -> NativeDitto.registerSubscription(query, "") }
        val actual = NativeDitto.subscriptionQueries().toSet()
        check(actual == expected) { "Subscription mismatch: $actual" }
    }

    private fun upsert(collection: String, document: JsonObject, keepExisting: Boolean = false) {
        val conflict = if (keepExisting) "DO NOTHING" else "DO UPDATE"
        val arguments = buildJsonObject { put("document", document) }
        val result = NativeDitto.execute(
            "INSERT INTO $collection DOCUMENTS (:document) ON ID CONFLICT $conflict",
            arguments.toString(),
        )
        check(Json.parseToJsonElement(result) is JsonArray) { "Unexpected write result" }
    }

    private fun verifyRelayRecords(
        expectedRun: com.ditto.runeraid.stats.RunRecord,
        expectedArena: ArenaRecord,
        expectedClaim: com.ditto.runeraid.stats.ClaimRecord,
    ) {
        val runs = select(
            "SELECT * FROM ${RecordDocs.RUNS} WHERE eventName = :eventName",
            buildJsonObject { put("eventName", PocDocumentFixtures.RELAY_EVENT_NAME) },
        ).mapNotNull { RecordDocs.runFromJson(it.toString()) }
        check(runs == listOf(expectedRun)) { "Expected relay run $expectedRun, got $runs" }

        val arenas = select(
            RESULT_QUERY,
            buildJsonObject { put("eventName", PocDocumentFixtures.RELAY_EVENT_NAME) },
        ).mapNotNull { RecordDocs.arenaFromJson(it.toString()) }
        check(arenas == listOf(expectedArena)) { "Expected relay arena $expectedArena, got $arenas" }

        val claims = select(
            "SELECT * FROM ${RecordDocs.CLAIMS} WHERE recordId = :recordId",
            buildJsonObject { put("recordId", PocDocumentFixtures.RELAY_RUN_ID) },
        ).mapNotNull { RecordDocs.claimFromJson(it.toString()) }
        check(claims == listOf(expectedClaim)) { "Expected relay claim $expectedClaim, got $claims" }
    }

    private fun verifyMatch(expected: JsonObject) {
        val documents = select(MATCH_QUERY, matchArguments())
        check(documents.size == 1) { "Expected one arenaMatches document, got ${documents.size}" }
        check(documents.single() == expected) { "arenaMatches content or map merge mismatch" }
    }

    private fun verifyRecords(expected: List<ArenaRecord>) {
        val arguments = buildJsonObject { put("eventName", PocDocumentFixtures.EVENT_NAME) }
        val documents = select(RESULT_QUERY, arguments)
        check(documents.size == expected.size) {
            "Expected ${expected.size} arenaResults documents, got ${documents.size}"
        }
        val actual = documents.map { document ->
            requireNotNull(RecordDocs.arenaFromJson(document.toString())) { "Invalid arenaResults shape" }
        }
        check(actual.groupingBy { it.me.heroId }.eachCount().values.all { it == 1 }) {
            "Expected exactly one result per hero"
        }
        check(actual.toSet() == expected.toSet()) { "arenaResults content mismatch" }
    }

    private fun select(query: String, arguments: JsonObject): List<JsonObject> {
        val result = Json.parseToJsonElement(NativeDitto.execute(query, arguments.toString()))
        return (result as? JsonArray)?.map { it as? JsonObject ?: error("Non-object DQL item") }
            ?: error("DQL result was not an array")
    }

    private fun eventArguments(): JsonObject = buildJsonObject {
        put("eventId", PocDocumentFixtures.MATCH_EVENT_ID)
    }

    private fun matchArguments(): JsonObject = buildJsonObject {
        put("eventId", PocDocumentFixtures.MATCH_EVENT_ID)
        put("matchId", PocDocumentFixtures.MATCH_ID)
    }
}
