package com.ditto.runeraid.net

import android.util.Log
import com.ditto.kotlin.Ditto
import com.ditto.kotlin.DittoConnectionType
import com.ditto.kotlin.DittoPeer
import com.ditto.kotlin.DittoPeerOs
import com.ditto.kotlin.DittoPresenceGraph
import com.ditto.kotlin.serialization.DittoJsonSerializable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Builds [MeshSnapshot]s from `ditto.presence.observe()` (kotlin-sdk skill, presence.md "Observing
 * the graph") joined with `system:data_sync_info` (sync.md CAP-14). Port of Ditto Edge Studio's
 * Android SystemRepositoryImpl.updatePresence, minus its transport-config filtering.
 *
 * Throttled: at most one snapshot per [MIN_INTERVAL_MS]; presence emissions in between are
 * conflated to the latest, so a busy mesh can't flood the graph with layout passes.
 */
class MeshPresence(private val ditto: Ditto, private val scope: CoroutineScope) {

    fun snapshots(): Flow<MeshSnapshot> = flow {
        ditto.presence.observe()
            // SKILL-FINDING SF-014: a second concurrent collector of presence.observe() gets no
            // initial graph (7-14 s+ until the next mesh change), despite the KDoc; seed it.
            .onStart { emit(ditto.presence.graph) }
            .conflate()
            .collect { graph ->
                emit(build(graph, syncInfoBestEffort()))
                delay(MIN_INTERVAL_MS)
            }
    }.flowOn(Dispatchers.Default)

    @Volatile private var inFlight: Deferred<Map<String, MeshSyncRow>>? = null
    @Volatile private var lastRows: Map<String, MeshSyncRow> = emptyMap()

    /**
     * `store.execute` can't be cancelled mid-query (Edge Studio found an abandoned one keeps its
     * read transaction open), so it runs detached on [scope] and is only *awaited* with a timeout;
     * a slow query falls back to the last good rows instead of stalling the presence pipeline.
     */
    private suspend fun syncInfoBestEffort(): Map<String, MeshSyncRow> {
        val job = inFlight?.takeIf { it.isActive } ?: scope.async(Dispatchers.IO) { querySyncInfo() }.also { inFlight = it }
        val fresh = withTimeoutOrNull(SYNC_INFO_TIMEOUT_MS) { runCatching { job.await() }.getOrNull() }
        if (fresh != null) lastRows = fresh
        return fresh ?: lastRows
    }

    private suspend fun querySyncInfo(): Map<String, MeshSyncRow> = try {
        // Handler form + typed accessors (kotlin-sdk skill sync.md, "system:data_sync_info").
        ditto.store.execute("SELECT * FROM system:data_sync_info") { result ->
            result.items.mapNotNull { item ->
                runCatching {
                    val v = item.value
                    val id = v["_id"].stringOrNull ?: return@runCatching null
                    val docs = v["documents"].dictionaryOrNull
                    val last = docs?.get("last_update_received_time")?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
                    id to MeshSyncRow(
                        status = docs?.get("sync_session_status")?.stringOrNull,
                        commitId = docs?.get("synced_up_to_local_commit_id")?.longOrNull,
                        lastUpdateMs = MeshSnapshotBuilder.normalizeTimestampMs(last),
                    )
                }.getOrNull()
            }.toMap()
        }
    } catch (t: Throwable) {
        Log.w(DittoService.TAG, "system:data_sync_info query failed", t)
        emptyMap()
    }

    private fun build(graph: DittoPresenceGraph, sync: Map<String, MeshSyncRow>): MeshSnapshot =
        MeshSnapshotBuilder.build(graph.localPeer.toRaw(), graph.remotePeers.map { it.toRaw() }, sync)

    private fun DittoPeer.toRaw(): MeshRawPeer = MeshRawPeer(
        peerKey = peerKey,
        deviceName = deviceName,
        os = os.toPlatform(),
        sdkVersion = dittoSdkVersion,
        isConnectedToDittoServer = isConnectedToDittoServer,
        isCompatible = isCompatible,
        // An empty ObjectValue is not "null" (isNull is false), so count keys instead.
        peerMetadataKeyCount = runCatching { peerMetadata.keys.size }.getOrDefault(0),
        identityMetadataKeyCount = runCatching { identityServiceMetadata.keys.size }.getOrDefault(0),
        game = runCatching { gameTagFrom(peerMetadata) }.getOrDefault(GameTag()),
        connections = connections.map { MeshRawConnection(it.peer1, it.peer2, it.connectionType.toLinkType()) },
    )

    companion object {
        const val MIN_INTERVAL_MS = MeshSnapshotBuilder.MIN_INTERVAL_MS
        const val SYNC_INFO_TIMEOUT_MS = MeshSnapshotBuilder.SYNC_INFO_TIMEOUT_MS

        fun gameTagFrom(m: DittoJsonSerializable.ObjectValue): GameTag {
            fun str(key: String): String? =
                if (key in m.keys) runCatching { m[key].stringOrNull }.getOrNull()?.takeIf { it.isNotBlank() } else null
            fun int(key: String): Int? = if (key in m.keys) runCatching {
                val v = m[key]
                v.intOrNull ?: v.longOrNull?.toInt() ?: v.doubleOrNull?.toInt()
            }.getOrNull() else null
            return GameTag(str("name"), str("class"), int("portrait"), str("code"), str("at"), str("role"), str("table"))
        }
    }
}

private fun DittoConnectionType.toLinkType(): LinkType = when (this) {
    DittoConnectionType.Bluetooth -> LinkType.BLUETOOTH
    DittoConnectionType.AccessPoint -> LinkType.LAN
    DittoConnectionType.P2PWiFi -> LinkType.P2P_WIFI
    DittoConnectionType.WebSocket -> LinkType.WEBSOCKET
    DittoConnectionType.Multicast -> LinkType.MULTICAST
}

// kotlin-sdk skill presence.md: naming the deprecated Tvos case warns, so suppress it here.
@Suppress("DEPRECATION")
private fun DittoPeerOs?.toPlatform(): PeerPlatform = when (this) {
    DittoPeerOs.Ios, DittoPeerOs.Tvos -> PeerPlatform.IOS
    DittoPeerOs.Android -> PeerPlatform.ANDROID
    DittoPeerOs.MacOS -> PeerPlatform.MACOS
    DittoPeerOs.Linux -> PeerPlatform.LINUX
    DittoPeerOs.Windows -> PeerPlatform.WINDOWS
    DittoPeerOs.Generic, null -> PeerPlatform.UNKNOWN
}
