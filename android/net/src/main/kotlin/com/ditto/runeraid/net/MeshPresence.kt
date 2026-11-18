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

/** A presence-graph connection's transport. */
enum class LinkType { BLUETOOTH, LAN, P2P_WIFI, WEBSOCKET, MULTICAST, UNKNOWN }

/** A peer's operating system, as the presence graph reports it (learned gradually). */
enum class PeerPlatform(val label: String) { IOS("iOS"), ANDROID("Android"), MACOS("macOS"), LINUX("Linux"), WINDOWS("Windows"), UNKNOWN("Unknown") }

/**
 * The Rune Raid fields read from a peer's presence metadata. Players publish
 * {name, class, portrait, code, at}; hosts (Apple only) publish {role: "host", code, table}.
 */
data class GameTag(
    val name: String? = null,
    val classId: String? = null,
    val portraitId: Int? = null,
    val code: String? = null,
    val at: String? = null,
    val role: String? = null,
    val table: String? = null,
) {
    val isHost: Boolean get() = role == "host"

    companion object {
        fun from(m: DittoJsonSerializable.ObjectValue): GameTag {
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

/** One peer in the mesh, flattened out of `DittoPeer` (+ `system:data_sync_info` for direct peers). */
data class MeshPeerInfo(
    val peerKey: String,
    val deviceName: String?,
    val os: PeerPlatform,
    val sdkVersion: String?,
    val isConnectedToDittoServer: Boolean?,
    val isCompatible: Boolean?,
    val peerMetadataKeyCount: Int,
    val identityMetadataKeyCount: Int,
    val game: GameTag,
    /** True when this device has a connection to the peer (so it has a data_sync_info row). */
    val isDirect: Boolean = false,
    val syncSessionStatus: String? = null,
    val syncedUpToLocalCommitId: Long? = null,
    /** Unix time of the last update received from the peer, in milliseconds. */
    val lastUpdateReceivedMs: Long? = null,
)

data class MeshEdgeInfo(val peer1: String, val peer2: String, val type: LinkType)

/** The full mesh: every peer the presence graph knows about and every connection between them. */
data class MeshSnapshot(
    val local: MeshPeerInfo,
    val peers: List<MeshPeerInfo>,
    val edges: List<MeshEdgeInfo>,
)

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

    private data class SyncRow(val status: String?, val commitId: Long?, val lastUpdateMs: Long?)

    @Volatile private var inFlight: Deferred<Map<String, SyncRow>>? = null
    @Volatile private var lastRows: Map<String, SyncRow> = emptyMap()

    /**
     * `store.execute` can't be cancelled mid-query (Edge Studio found an abandoned one keeps its
     * read transaction open), so it runs detached on [scope] and is only *awaited* with a timeout;
     * a slow query falls back to the last good rows instead of stalling the presence pipeline.
     */
    private suspend fun syncInfoBestEffort(): Map<String, SyncRow> {
        val job = inFlight?.takeIf { it.isActive } ?: scope.async(Dispatchers.IO) { querySyncInfo() }.also { inFlight = it }
        val fresh = withTimeoutOrNull(SYNC_INFO_TIMEOUT_MS) { runCatching { job.await() }.getOrNull() }
        if (fresh != null) lastRows = fresh
        return fresh ?: lastRows
    }

    private suspend fun querySyncInfo(): Map<String, SyncRow> = try {
        // Handler form + typed accessors (kotlin-sdk skill sync.md, "system:data_sync_info").
        ditto.store.execute("SELECT * FROM system:data_sync_info") { result ->
            result.items.mapNotNull { item ->
                runCatching {
                    val v = item.value
                    val id = v["_id"].stringOrNull ?: return@runCatching null
                    val docs = v["documents"].dictionaryOrNull
                    val last = docs?.get("last_update_received_time")?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
                    id to SyncRow(
                        status = docs?.get("sync_session_status")?.stringOrNull,
                        commitId = docs?.get("synced_up_to_local_commit_id")?.longOrNull,
                        // The skill documents a Unix timestamp (its example is in seconds); Edge Studio
                        // treats it as milliseconds. Accept both: anything below 1e12 is seconds.
                        lastUpdateMs = last?.let { if (it in 1 until 1_000_000_000_000L) it * 1000 else it },
                    )
                }.getOrNull()
            }.toMap()
        }
    } catch (t: Throwable) {
        Log.w(DittoService.TAG, "system:data_sync_info query failed", t)
        emptyMap()
    }

    private fun build(graph: DittoPresenceGraph, sync: Map<String, SyncRow>): MeshSnapshot {
        val localKey = graph.localPeer.peerKey
        // The same peer can be listed more than once; keep the most complete record.
        val remote = graph.remotePeers.groupBy { it.peerKey }
            .mapValues { (_, list) -> list.maxByOrNull { it.dittoSdkVersion != null } ?: list.first() }
            .values.filter { it.peerKey != localKey }

        // Every connection the SDK knows about, from the local peer too: it is authoritative for its
        // own links, and a link only one side advertises would otherwise vanish. Deduped by
        // (sorted pair, type).
        val seen = HashSet<String>()
        val edges = buildList {
            for (peer in listOf(graph.localPeer) + remote) {
                for (c in peer.connections) {
                    if (c.peer1.isBlank() || c.peer2.isBlank() || c.peer1 == c.peer2) continue
                    val (a, b) = listOf(c.peer1, c.peer2).sorted()
                    if (seen.add("${a}_${b}_${c.connectionType}")) add(MeshEdgeInfo(c.peer1, c.peer2, c.connectionType.toLinkType()))
                }
            }
        }
        val direct = edges.flatMap { e ->
            when (localKey) { e.peer1 -> listOf(e.peer2); e.peer2 -> listOf(e.peer1); else -> emptyList() }
        }.toSet()
        // Orphan filter (Edge Studio / VS Code extension): a peer in no edge is discovered but not
        // connected (e.g. right after a sync restart); drawing it would leave it floating.
        val inEdge = edges.flatMap { listOf(it.peer1, it.peer2) }.toSet()
        val peers = remote.filter { it.peerKey in inEdge }.map { p ->
            val row = if (p.peerKey in direct) sync[p.peerKey] else null
            p.toInfo().copy(
                isDirect = p.peerKey in direct,
                syncSessionStatus = row?.status,
                syncedUpToLocalCommitId = row?.commitId,
                lastUpdateReceivedMs = row?.lastUpdateMs,
            )
        }
        return MeshSnapshot(local = graph.localPeer.toInfo(), peers = peers, edges = edges)
    }

    private fun DittoPeer.toInfo(): MeshPeerInfo = MeshPeerInfo(
        peerKey = peerKey,
        deviceName = deviceName.takeIf { it.isNotBlank() },
        os = os.toPlatform(),
        sdkVersion = dittoSdkVersion?.takeIf { it.isNotBlank() },
        isConnectedToDittoServer = isConnectedToDittoServer,
        isCompatible = isCompatible,
        // An empty ObjectValue is not "null" (isNull is false), so count keys instead.
        peerMetadataKeyCount = runCatching { peerMetadata.keys.size }.getOrDefault(0),
        identityMetadataKeyCount = runCatching { identityServiceMetadata.keys.size }.getOrDefault(0),
        game = runCatching { GameTag.from(peerMetadata) }.getOrDefault(GameTag()),
    )

    companion object {
        const val MIN_INTERVAL_MS = 250L
        const val SYNC_INFO_TIMEOUT_MS = 2_000L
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
