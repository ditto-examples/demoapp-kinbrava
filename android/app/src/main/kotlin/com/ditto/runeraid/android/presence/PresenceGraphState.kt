package com.ditto.runeraid.android.presence

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.Offset
import com.ditto.runeraid.net.LinkType
import com.ditto.runeraid.net.MeshPeerInfo
import com.ditto.runeraid.net.MeshSnapshot
import com.ditto.runeraid.net.PeerPlatform
import com.ditto.runeraid.net.PlayerMetadata

/**
 * Graph model for the presence screen. Ported from Ditto Edge Studio (Android)
 * `PresenceGraphState.kt`; this app always draws the full mesh (Edge Studio's
 * "Direct connected only" OFF), so the direct-only projection, tap-to-isolate selection and
 * its pulse are gone. Nodes are drawn from the Rune Raid presence metadata instead of the
 * device-name heuristic (see [NodeLook]).
 */

/** Synthetic key for the Ditto Cloud node (local peer is server-connected). */
const val CLOUD_NODE_KEY: String = "ditto-cloud-node"
const val CLOUD_NODE_DISPLAY_NAME: String = "Ditto Cloud"

/** How a node is drawn, decided by the peer's presence metadata. */
@Immutable
sealed interface NodeLook {
    /** A player at a table or in the Arena: hero portrait in a square frame, name under it. */
    data class Hero(val portraitId: Int, val name: String) : NodeLook

    /** A player on the menu (or a peer with no game metadata): an Edge-Studio-style pill. */
    data class Device(val label: String) : NodeLook

    /** A Raid host: a gold pill "HOST · <table>". */
    data class Host(val label: String) : NodeLook

    data object Cloud : NodeLook
}

@Immutable
data class PeerNode(
    val peerId: String,
    /** Title: hero name, or "#CODE" (banner, detail card, a11y). */
    val displayName: String,
    val look: NodeLook,
    val isLocal: Boolean,
    val isCloud: Boolean,
    /** Null only for the synthetic cloud node. */
    val detail: PeerDetail? = null,
)

/** Everything behind the detail card (Edge Studio `PeerDetail` + the game fields). */
@Immutable
data class PeerDetail(
    val peerKey: String,
    val deviceCode: String?,
    val deviceName: String?,
    val heroName: String?,
    val classId: String?,
    val portraitId: Int?,
    val place: String?,
    val isHost: Boolean,
    val table: String?,
    val os: PeerPlatform,
    val dittoSdkVersion: String?,
    val isConnectedToDittoServer: Boolean?,
    val isCompatible: Boolean?,
    val peerMetadataKeyCount: Int,
    val identityServiceMetadataKeyCount: Int,
    val isDirectlyConnected: Boolean,
    val syncSessionStatus: String?,
    val syncedUpToLocalCommitId: Long?,
    val lastUpdateReceivedMs: Long?,
)

/** One edge. [pairKey] groups parallel edges (same pair, several transports). */
@Immutable
data class PeerEdge(
    val edgeId: String,
    val pairKey: String,
    val fromPeerId: String,
    val toPeerId: String,
    val type: LinkType,
    val isCloud: Boolean,
    /** Remote↔remote edges bend outward around the cluster instead of cutting through it. */
    val arcOutward: Boolean,
)

/** Camera transform for pan/zoom (read inside drawBehind only). */
@Stable
data class Transform(val offset: Offset, val scale: Float) {
    companion object {
        val Identity: Transform = Transform(Offset.Zero, 1f)
        const val MIN_SCALE: Float = 0.1f
        const val MAX_SCALE: Float = 2.0f
    }
}

/** Pure focus-mode decisions (Edge Studio `PresenceFocusPlanner`, minus the Direct-mode selection). */
internal object PresenceFocusPlanner {
    const val FOCUS_ZOOM: Float = 1.25f
    const val CONTEXT_PEER_ALPHA: Float = 0.08f
    const val CONTEXT_LINE_ALPHA: Float = 0.04f
    const val SEARCH_PEER_ALPHA: Float = 0.35f
    const val SEARCH_LINE_ALPHA: Float = 0.2f

    /**
     * Peers at full opacity, or null when nothing dims. Focus wins over search. An EMPTY
     * [searchMatchIds] (query with no hits) dims everything; null (no query) dims nothing.
     */
    fun litPeerIds(focusedPeerId: String?, focusNeighbourhood: Set<String>, searchMatchIds: Set<String>?): Set<String>? =
        if (focusedPeerId != null) focusNeighbourhood else searchMatchIds

    /** The set an edge must touch to stay lit, or null when nothing dims. */
    fun litEdgeAnchors(focusedPeerId: String?, searchMatchIds: Set<String>?): Set<String>? =
        if (focusedPeerId != null) setOf(focusedPeerId) else searchMatchIds

    fun dimmedEdgeAlpha(focusedPeerId: String?): Float = if (focusedPeerId != null) CONTEXT_LINE_ALPHA else SEARCH_LINE_ALPHA
    fun dimmedPeerAlpha(focusedPeerId: String?): Float = if (focusedPeerId != null) CONTEXT_PEER_ALPHA else SEARCH_PEER_ALPHA

    /** Keys directly connected to [key] among [edges] — sorted, no self. */
    fun neighbourKeys(key: String, edges: List<PeerEdge>): List<String> {
        val neighbours = sortedSetOf<String>()
        for (edge in edges) {
            if (edge.fromPeerId == key && edge.toPeerId != key) neighbours += edge.toPeerId
            if (edge.toPeerId == key && edge.fromPeerId != key) neighbours += edge.fromPeerId
        }
        return neighbours.toList()
    }

    fun fitZoom(contentWidthPx: Float, contentHeightPx: Float, viewWidthPx: Float, viewHeightPx: Float): Float {
        if (contentWidthPx <= 0f || contentHeightPx <= 0f || viewWidthPx <= 0f || viewHeightPx <= 0f) return 1f
        return minOf(viewWidthPx / contentWidthPx, viewHeightPx / contentHeightPx)
    }

    /** Zoom at which the whole layout (outer ring + widest node + margin) fits the viewport. */
    @Suppress("LongParameterList")
    fun meshFitZoom(maxRingRadiusDp: Float, maxNodeWidthPx: Float, pxPerDp: Float, viewWidthPx: Float, viewHeightPx: Float, marginPx: Float): Float {
        if (maxRingRadiusDp <= 0f || pxPerDp <= 0f) return 1f
        val contentPx = (maxRingRadiusDp * 2f * pxPerDp) + maxNodeWidthPx + marginPx
        if (contentPx <= 0f) return 1f
        return fitZoom(contentPx, contentPx, viewWidthPx, viewHeightPx).coerceIn(Transform.MIN_SCALE, Transform.MAX_SCALE)
    }

    /** Focus zoom: at least [FOCUS_ZOOM], never past the fit for the whole neighbourhood. */
    fun focusScale(fitZoom: Float, currentZoom: Float): Float =
        minOf(maxOf(currentZoom, FOCUS_ZOOM), fitZoom).coerceIn(Transform.MIN_SCALE, Transform.MAX_SCALE)
}

@Immutable
data class PresenceGraphModel(
    val nodes: List<PeerNode>,
    val edges: List<PeerEdge>,
    val localPeerId: String?,
)

private val HeroPlaces = setOf(PlayerMetadata.Place.LOBBY, PlayerMetadata.Place.RAID, PlayerMetadata.Place.ARENA)

/** "#K7Q2", or null if the peer published no device code. */
internal fun codeLabel(code: String?): String? = code?.let { "#$it" }

private fun MeshPeerInfo.lookAndTitle(isLocal: Boolean): Pair<NodeLook, String> {
    val g = game
    val code = codeLabel(g.code)
    val fallback = deviceName ?: peerKey.take(8)
    return when {
        g.isHost -> {
            val label = "HOST · " + (g.table ?: code ?: fallback)
            NodeLook.Host(label) to label
        }
        g.at in HeroPlaces && g.name != null -> NodeLook.Hero(g.portraitId ?: 1, g.name!!) to g.name!!
        isLocal -> NodeLook.Device(if (code != null) "ME · $code" else "ME") to (code ?: fallback)
        else -> NodeLook.Device(code ?: fallback) to (code ?: fallback)
    }
}

private fun MeshPeerInfo.toDetail(isLocal: Boolean) = PeerDetail(
    peerKey = peerKey,
    deviceCode = game.code,
    deviceName = deviceName,
    heroName = game.name,
    classId = game.classId,
    portraitId = game.portraitId,
    place = game.at,
    isHost = game.isHost,
    table = game.table,
    os = if (isLocal && os == PeerPlatform.UNKNOWN) PeerPlatform.ANDROID else os,
    dittoSdkVersion = sdkVersion,
    isConnectedToDittoServer = isConnectedToDittoServer,
    // Compatibility is a statement about a REMOTE peer's protocol versus ours.
    isCompatible = if (isLocal) null else isCompatible,
    peerMetadataKeyCount = peerMetadataKeyCount,
    identityServiceMetadataKeyCount = identityMetadataKeyCount,
    isDirectlyConnected = !isLocal && isDirect,
    syncSessionStatus = syncSessionStatus,
    syncedUpToLocalCommitId = syncedUpToLocalCommitId,
    lastUpdateReceivedMs = lastUpdateReceivedMs,
)

private fun MeshPeerInfo.toNode(isLocal: Boolean): PeerNode {
    val (look, title) = lookAndTitle(isLocal)
    return PeerNode(peerKey, title, look, isLocal = isLocal, isCloud = false, detail = toDetail(isLocal))
}

/**
 * The full mesh (Edge Studio `buildFullMeshModel`): every peer and every connection, with
 * remote↔remote edges arcing outward, plus a synthetic cloud node when the local peer is
 * server-connected.
 */
fun MeshSnapshot.toGraphModel(): PresenceGraphModel {
    val localId = local.peerKey
    val nodes = mutableListOf(local.toNode(isLocal = true))
    for (peer in peers) if (peer.peerKey != localId) nodes += peer.toNode(isLocal = false)

    val edges = mutableListOf<PeerEdge>()
    val seen = mutableSetOf<String>()
    for (edge in this.edges) {
        val pairKey = listOf(edge.peer1, edge.peer2).sorted().joinToString("_")
        val edgeId = "${pairKey}_${edge.type}"
        if (!seen.add(edgeId)) continue
        edges += PeerEdge(
            edgeId = edgeId, pairKey = pairKey, fromPeerId = edge.peer1, toPeerId = edge.peer2, type = edge.type,
            isCloud = false, arcOutward = edge.peer1 != localId && edge.peer2 != localId,
        )
    }

    if (local.isConnectedToDittoServer == true) {
        nodes += PeerNode(CLOUD_NODE_KEY, CLOUD_NODE_DISPLAY_NAME, NodeLook.Cloud, isLocal = false, isCloud = true)
        edges += PeerEdge(
            edgeId = "cloud_$localId", pairKey = listOf(localId, CLOUD_NODE_KEY).sorted().joinToString("_"),
            fromPeerId = localId, toPeerId = CLOUD_NODE_KEY, type = LinkType.WEBSOCKET, isCloud = true, arcOutward = false,
        )
    }
    return PresenceGraphModel(nodes, edges, localId)
}
