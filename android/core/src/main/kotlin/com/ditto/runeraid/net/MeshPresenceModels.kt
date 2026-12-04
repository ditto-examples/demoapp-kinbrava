package com.ditto.runeraid.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** A presence-graph connection's transport. */
enum class LinkType { BLUETOOTH, LAN, P2P_WIFI, WEBSOCKET, MULTICAST, UNKNOWN }

/** A peer's operating system, as the presence graph reports it (learned gradually). */
enum class PeerPlatform(val label: String) {
    IOS("iOS"),
    ANDROID("Android"),
    MACOS("macOS"),
    LINUX("Linux"),
    WINDOWS("Windows"),
    UNKNOWN("Unknown"),
    ;

    companion object {
        fun fromRaw(raw: String?): PeerPlatform = when (raw?.trim()?.lowercase()) {
            "ios", "tvos", "ipados" -> IOS
            "android" -> ANDROID
            "macos", "osx" -> MACOS
            "linux" -> LINUX
            "windows" -> WINDOWS
            else -> UNKNOWN
        }
    }
}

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
        private val json = Json { ignoreUnknownKeys = true }

        fun fromJson(raw: String?): GameTag {
            if (raw.isNullOrBlank()) return GameTag()
            val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return GameTag()
            return fromJsonObject(obj)
        }

        fun fromJsonObject(obj: JsonObject): GameTag {
            fun str(key: String): String? =
                obj[key]?.jsonPrimitive?.let { if (it.isString) it.content else null }?.takeIf { it.isNotBlank() }
            fun int(key: String): Int? =
                obj[key]?.jsonPrimitive?.let { it.intOrNull ?: it.longOrNull?.toInt() ?: it.doubleOrNull?.toInt() }
            return GameTag(str("name"), str("class"), int("portrait"), str("code"), str("at"), str("role"), str("table"))
        }
    }
}

/** One peer in the mesh, flattened out of presence + `system:data_sync_info` for direct peers. */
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

data class MeshSyncRow(val status: String?, val commitId: Long?, val lastUpdateMs: Long?)

data class MeshRawConnection(val peer1: String, val peer2: String, val type: LinkType)

data class MeshRawPeer(
    val peerKey: String,
    val deviceName: String?,
    val os: PeerPlatform,
    val sdkVersion: String?,
    val isConnectedToDittoServer: Boolean?,
    val isCompatible: Boolean?,
    val peerMetadataKeyCount: Int,
    val identityMetadataKeyCount: Int,
    val game: GameTag,
    val connections: List<MeshRawConnection>,
)

object MeshSnapshotBuilder {
    const val MIN_INTERVAL_MS = 250L
    const val SYNC_INFO_TIMEOUT_MS = 2_000L

    private val json = Json { ignoreUnknownKeys = true }

    fun normalizeTimestampMs(raw: Long?): Long? =
        raw?.let { if (it in 1 until 1_000_000_000_000L) it * 1000L else it }

    fun parseSyncInfoJson(docs: List<String>): Map<String, MeshSyncRow> {
        val out = LinkedHashMap<String, MeshSyncRow>()
        for (doc in docs) {
            runCatching {
                val obj = json.parseToJsonElement(doc).jsonObject
                val id = obj["_id"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: return@runCatching
                val documents = obj["documents"] as? JsonObject
                val last = documents?.get("last_update_received_time")?.jsonPrimitive?.let {
                    it.longOrNull ?: it.doubleOrNull?.toLong()
                }
                out[id] = MeshSyncRow(
                    status = documents?.get("sync_session_status")?.jsonPrimitive?.let { if (it.isString) it.content else null },
                    commitId = documents?.get("synced_up_to_local_commit_id")?.jsonPrimitive?.longOrNull,
                    lastUpdateMs = normalizeTimestampMs(last),
                )
            }
        }
        return out
    }

    fun build(local: MeshRawPeer, remotePeers: List<MeshRawPeer>, sync: Map<String, MeshSyncRow>): MeshSnapshot {
        val localKey = local.peerKey
        val remote = remotePeers
            .groupBy { it.peerKey }
            .mapValues { (_, list) -> list.maxByOrNull { it.sdkVersion != null } ?: list.first() }
            .values
            .filter { it.peerKey != localKey }

        val seen = HashSet<String>()
        val edges = buildList {
            for (peer in listOf(local) + remote) {
                for (c in peer.connections) {
                    if (c.peer1.isBlank() || c.peer2.isBlank() || c.peer1 == c.peer2) continue
                    val (a, b) = listOf(c.peer1, c.peer2).sorted()
                    if (seen.add("${a}_${b}_${c.type}")) add(MeshEdgeInfo(c.peer1, c.peer2, c.type))
                }
            }
        }
        val direct = edges.flatMap { e ->
            when (localKey) {
                e.peer1 -> listOf(e.peer2)
                e.peer2 -> listOf(e.peer1)
                else -> emptyList()
            }
        }.toSet()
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
        return MeshSnapshot(local = local.toInfo(), peers = peers, edges = edges)
    }

    private fun MeshRawPeer.toInfo(): MeshPeerInfo = MeshPeerInfo(
        peerKey = peerKey,
        deviceName = deviceName?.takeIf { it.isNotBlank() },
        os = os,
        sdkVersion = sdkVersion?.takeIf { it.isNotBlank() },
        isConnectedToDittoServer = isConnectedToDittoServer,
        isCompatible = isCompatible,
        peerMetadataKeyCount = peerMetadataKeyCount,
        identityMetadataKeyCount = identityMetadataKeyCount,
        game = game,
    )
}
