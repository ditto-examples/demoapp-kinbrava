package com.ditto.runeraid.net

import android.util.Log
import com.ditto.runeraid.cocos.NativeDitto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal data class ParsedPresencePeer(
    val peerKey: String,
    val deviceName: String?,
    val osRaw: String?,
    val sdkVersion: String?,
    val isConnectedToDittoServer: Boolean?,
    val isCompatible: Boolean?,
    val metadata: JSONObject,
    val identityServiceMetadata: JSONObject,
    val connections: List<ParsedPresenceConnection>,
)

internal data class ParsedPresenceConnection(
    val id: String,
    val peer1: String,
    val peer2: String,
    val connectionTypeRaw: String,
) {
    val connectionTypeName: String
        get() = when (connectionTypeRaw.trim().lowercase()) {
            "bluetooth" -> "Bluetooth"
            "accesspoint", "lan" -> "AccessPoint"
            "p2pwifi", "p2p_wifi" -> "P2PWiFi"
            "websocket" -> "WebSocket"
            "multicast" -> "Multicast"
            else -> connectionTypeRaw.ifBlank { "Unknown" }
        }

    val linkType: LinkType
        get() = when (connectionTypeRaw.trim().lowercase()) {
            "bluetooth" -> LinkType.BLUETOOTH
            "accesspoint", "lan" -> LinkType.LAN
            "p2pwifi", "p2p_wifi" -> LinkType.P2P_WIFI
            "websocket" -> LinkType.WEBSOCKET
            "multicast" -> LinkType.MULTICAST
            else -> LinkType.UNKNOWN
        }
}

internal data class ParsedPresenceGraph(
    val localPeer: ParsedPresencePeer,
    val remotePeers: List<ParsedPresencePeer>,
)

internal object PresenceGraphJson {
    fun parse(raw: String): ParsedPresenceGraph {
        val root = JSONObject(raw)
        val local = parsePeer(root.getJSONObject("localPeer"))
        val remoteArr = root.optJSONArray("remotePeers") ?: JSONArray()
        val remote = ArrayList<ParsedPresencePeer>(remoteArr.length())
        for (i in 0 until remoteArr.length()) {
            val obj = remoteArr.optJSONObject(i) ?: continue
            remote += parsePeer(obj)
        }
        return ParsedPresenceGraph(local, remote)
    }

    private fun parsePeer(obj: JSONObject): ParsedPresencePeer {
        val connArr = obj.optJSONArray("connections") ?: JSONArray()
        val connections = ArrayList<ParsedPresenceConnection>(connArr.length())
        for (i in 0 until connArr.length()) {
            val c = connArr.optJSONObject(i) ?: continue
            connections += ParsedPresenceConnection(
                id = c.optString("id"),
                peer1 = c.optString("peer1"),
                peer2 = c.optString("peer2"),
                connectionTypeRaw = c.optString("connectionType"),
            )
        }
        return ParsedPresencePeer(
            peerKey = obj.optString("peerKey"),
            deviceName = obj.optString("deviceName").takeIf { it.isNotEmpty() },
            osRaw = if (obj.isNull("os")) null else obj.optString("os").takeIf { it.isNotEmpty() },
            sdkVersion = if (obj.isNull("dittoSdkVersion")) null else obj.optString("dittoSdkVersion").takeIf { it.isNotEmpty() },
            isConnectedToDittoServer = if (obj.has("isConnectedToDittoServer") && !obj.isNull("isConnectedToDittoServer")) {
                obj.optBoolean("isConnectedToDittoServer")
            } else null,
            isCompatible = if (obj.has("isCompatible") && !obj.isNull("isCompatible")) {
                obj.optBoolean("isCompatible")
            } else null,
            metadata = obj.optJSONObject("metadata") ?: JSONObject(),
            identityServiceMetadata = obj.optJSONObject("identityServiceMetadata") ?: JSONObject(),
            connections = connections,
        )
    }
}

/**
 * Builds [MeshSnapshot]s from native presence observer callbacks joined with `system:data_sync_info`.
 * Throttled: at most one snapshot per [MIN_INTERVAL_MS]; presence emissions in between are conflated.
 */
class MeshPresence(
    @Suppress("unused") private val ditto: NativeDittoHandle,
    private val scope: CoroutineScope,
) {

    fun snapshots(): Flow<MeshSnapshot> = flow {
        val updates = callbackFlow {
            val listener = NativeDitto.PresenceListener { json -> trySend(json) }
            NativeDitto.addPresenceListener(listener)
            runCatching { NativeDitto.presenceGraphJson() }.getOrNull()?.let { trySend(it) }
            awaitClose { NativeDitto.removePresenceListener(listener) }
        }.conflate()

        updates.collect { json ->
            val graph = runCatching { PresenceGraphJson.parse(json) }.getOrNull() ?: return@collect
            emit(build(graph, syncInfoBestEffort()))
            delay(MIN_INTERVAL_MS)
        }
    }.flowOn(Dispatchers.Default)

    @Volatile private var inFlight: Deferred<Map<String, MeshSyncRow>>? = null
    @Volatile private var lastRows: Map<String, MeshSyncRow> = emptyMap()

    private suspend fun syncInfoBestEffort(): Map<String, MeshSyncRow> {
        val job = inFlight?.takeIf { it.isActive } ?: scope.async(Dispatchers.IO) { querySyncInfo() }.also { inFlight = it }
        val fresh = withTimeoutOrNull(SYNC_INFO_TIMEOUT_MS) { runCatching { job.await() }.getOrNull() }
        if (fresh != null) lastRows = fresh
        return fresh ?: lastRows
    }

    private suspend fun querySyncInfo(): Map<String, MeshSyncRow> = try {
        val raw = withContext(Dispatchers.IO) { NativeDitto.execute("SELECT * FROM system:data_sync_info", "") }
        val arr = JSONArray(raw)
        val docs = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { docs += it.toString() }
        }
        MeshSnapshotBuilder.parseSyncInfoJson(docs)
    } catch (t: Throwable) {
        Log.w(DittoService.TAG, "system:data_sync_info query failed", t)
        emptyMap()
    }

    private fun build(graph: ParsedPresenceGraph, sync: Map<String, MeshSyncRow>): MeshSnapshot =
        MeshSnapshotBuilder.build(graph.localPeer.toRaw(), graph.remotePeers.map { it.toRaw() }, sync)

    private fun ParsedPresencePeer.toRaw(): MeshRawPeer = MeshRawPeer(
        peerKey = peerKey,
        deviceName = deviceName,
        os = PeerPlatform.fromRaw(osRaw),
        sdkVersion = sdkVersion,
        isConnectedToDittoServer = isConnectedToDittoServer,
        isCompatible = isCompatible,
        peerMetadataKeyCount = metadata.length(),
        identityMetadataKeyCount = identityServiceMetadata.length(),
        game = runCatching { gameTagFrom(metadata) }.getOrDefault(GameTag()),
        connections = connections.map { MeshRawConnection(it.peer1, it.peer2, it.linkType) },
    )

    companion object {
        const val MIN_INTERVAL_MS = MeshSnapshotBuilder.MIN_INTERVAL_MS
        const val SYNC_INFO_TIMEOUT_MS = MeshSnapshotBuilder.SYNC_INFO_TIMEOUT_MS

        fun gameTagFrom(m: JSONObject): GameTag {
            fun str(key: String): String? =
                if (m.has(key) && !m.isNull(key)) m.optString(key).takeIf { it.isNotBlank() } else null
            fun int(key: String): Int? =
                if (m.has(key) && !m.isNull(key)) (m.opt(key) as? Number)?.toInt() else null
            return GameTag(str("name"), str("class"), int("portrait"), str("code"), str("at"), str("role"), str("table"))
        }
    }
}
