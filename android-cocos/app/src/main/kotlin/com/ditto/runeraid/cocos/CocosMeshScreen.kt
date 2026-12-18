package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.*
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

/** The graph model, search and radial layout are also used by the Compose player. */
internal class CocosMeshScreen {
    private var model = PresenceGraphModel(emptyList(), emptyList(), null)
    private var query = ""
    private var focus: String? = null
    private var detail: String? = null
    private var reset = 0
    private var controls = true
    private var effects = true
    private val legend = JSONArray().apply {
        fun sample(label: String, type: LinkType, cloud: Boolean = false) {
            put(JSONObject().put("name", label).put("color", connectionColorArgb(type, cloud))
                .put("dash", JSONArray(dashIntervalsDp(type, cloud).toList())))
        }
        sample("Bluetooth", LinkType.BLUETOOTH)
        sample("LAN", LinkType.LAN)
        sample("P2P Wi-Fi", LinkType.P2P_WIFI)
        sample("WebSocket", LinkType.WEBSOCKET)
        sample("Multicast", LinkType.MULTICAST)
        sample("Cloud", LinkType.WEBSOCKET, true)
    }
    private var topology: LayoutInputs? = null
    private var positions = emptyMap<String, Point2D>()
    private val matches get() = PresencePeerSearch.matches(PresencePeerSearch.candidates(model), query)

    fun receive(snapshot: MeshSnapshot) {
        val graph = snapshot.toGraphModel()
        val connected = graph.edges.flatMap { listOf(it.fromPeerId, it.toPeerId) }.toSet()
        model = graph.copy(nodes = graph.nodes.filter { it.isLocal || it.peerId in connected })
        val keys = model.nodes.map { it.peerId }.toSet()
        if (focus !in keys) focus = null
        if (detail !in keys) detail = null
    }

    fun back(): Boolean {
        when {
            detail != null -> detail = null
            query.isNotEmpty() -> query = ""
            focus != null -> focus = null
            else -> return false
        }
        return true
    }

    fun act(id: String) {
        when {
            id.startsWith("query/") -> query = id.substringAfter('/')
            id == "clear" -> query = ""
            id == "submit" -> matches.firstOrNull { !it.isLocal }?.let { choose(it.key) }
            id.startsWith("pick/") -> choose(id.substringAfter('/'))
            id.startsWith("tap/") -> {
                val key = id.substringAfter('/')
                if (model.nodes.none { it.peerId == key }) return
                if (focus != null || key == model.localPeerId) detail = key.takeUnless { it == detail } else choose(key)
            }
            id == "dismiss" -> detail = null
            id == "refocus" -> detail?.let(::choose)
            id == "unfocus" || id == "empty" -> { detail = null; focus = null }
            id == "controls" -> controls = !controls
            id == "effects" -> effects = !effects
            id == "reset" -> reset++
        }
    }

    private fun choose(key: String) {
        if (model.nodes.none { it.peerId == key }) return
        if (key == model.localPeerId) detail = key.takeUnless { it == detail }
        else {
            detail = null
            focus = key.takeUnless { it == focus }
        }
    }

    private data class LayoutInputs(val local: String?, val widths: Map<String, Float>,
                                    val links: List<LayoutEdgeInput>, val focus: String?)

    /** The page's JSON; [back] is its back button (`CocosBack.json`, where PlayerNavigation's Back goes). */
    fun page(device: String, reduced: Boolean, back: JSONObject = CocosBack.json(BackPlace.MENU)): String {
        val edges = model.edges
        val nodes = model.nodes
        val widths = nodes.associate { it.peerId to (it.displayName.length * 8f + 30).coerceAtLeast(76f) }
        val layout = LayoutInputs(model.localPeerId, widths, edges.map { LayoutEdgeInput(it.fromPeerId, it.toPeerId) }, focus)
        val chosen = focus
        val neighbours = chosen?.let { PresenceFocusPlanner.neighbourKeys(it, edges).toSet() + it }.orEmpty()
        if (layout != topology) {
            topology = layout
            positions = model.localPeerId?.let { local ->
                val full = calculateRadialLayout(local, widths.keys, layout.links, EXPANDED_RADIUS_SCALE, widths).positions
                if (chosen == null) full else full + calculateRadialLayout(chosen, neighbours,
                    layout.links.filter { it.fromPeerId == chosen || it.toPeerId == chosen }, peerFootprints = widths).positions
            }.orEmpty()
        }
        val hits = matches
        val searchIds = if (query.isBlank()) null else hits.map { it.key }.toSet()
        val lit = PresenceFocusPlanner.litPeerIds(chosen, neighbours, searchIds)
        val anchors = PresenceFocusPlanner.litEdgeAnchors(chosen, searchIds)
        val vertices = JSONArray()
        for (node in nodes) {
            val at = positions[node.peerId] ?: continue
            val look = node.look
            val label = when (look) {
                is NodeLook.Hero -> look.name
                is NodeLook.Device -> look.label
                is NodeLook.Host -> look.label
                NodeLook.Cloud -> CLOUD_NODE_DISPLAY_NAME
            }
            vertices.put(JSONObject().put("key", node.peerId).put("label", label).put("local", node.isLocal)
                .put("kind", when (look) { is NodeLook.Hero -> "hero"; is NodeLook.Host -> "host"; NodeLook.Cloud -> "cloud"; else -> "device" })
                .put("art", if (look is NodeLook.Hero) CocosArenaAssets.portrait(look.portraitId) else "")
                .put("frame", if (look is NodeLook.Hero) CocosArenaAssets.portraitColor(look.portraitId) else "")
                .put("x", at.x.toDouble()).put("y", at.y.toDouble())
                .put("active", chosen == null || node.peerId in neighbours)
                .put("alpha", if (lit == null || node.peerId in lit) 1.0 else PresenceFocusPlanner.dimmedPeerAlpha(chosen).toDouble()))
        }
        val links = JSONArray()
        for (group in edges.groupBy { it.pairKey }.values) for ((i, edge) in group.sortedBy { it.type }.withIndex()) {
            val litLine = anchors == null || edge.fromPeerId in anchors || edge.toPeerId in anchors
            links.put(JSONObject().put("id", edge.edgeId).put("from", minOf(edge.fromPeerId, edge.toPeerId)).put("to", maxOf(edge.fromPeerId, edge.toPeerId))
                .put("offset", parallelOffset(i, group.size)).put("arc", edge.arcOutward).put("cloud", edge.isCloud)
                .put("color", connectionColorArgb(edge.type, edge.isCloud)).put("dash", JSONArray(dashIntervalsDp(edge.type, edge.isCloud).toList()))
                .put("alpha", if (litLine) 1.0 else PresenceFocusPlanner.dimmedEdgeAlpha(chosen).toDouble()))
        }
        val results = JSONArray()
        if (query.isNotBlank()) for (match in hits)
            results.put(JSONObject().put("key", match.key).put("name", match.name)
                .put("local", match.isLocal).put("shortKey", PresencePeerSearch.truncatedKey(match.key)))
        return JSONObject().put("page", "PRESENCE").put("device", device).put("count", nodes.count { !it.isCloud })
            .put("legend", legend).put("query", query).put("resultsOpen", query.isNotBlank()).put("results", results)
            .put("focus", chosen.orEmpty()).put("focusName", model.nodes.find { it.peerId == chosen }?.displayName.orEmpty())
            .put("nodes", vertices).put("edges", links).put("controls", controls).put("effects", effects)
            .put("reduced", reduced).put("reset", reset).put("back", back).apply {
                model.nodes.find { it.peerId == detail }?.let { put("detail", card(it)) }
            }.toString()
    }

    companion object {
        /** Sideways shift of both ends of the i-th of `count` links between one pair (Swift `updateLines`). */
        fun parallelOffset(i: Int, count: Int): Double = when {
            count == 2 -> if (i == 0) 10.0 else -10.0
            count > 2 -> 10.0 - 20.0 / (count - 1) * i
            else -> 0.0
        }
    }

    private fun card(node: PeerNode): JSONObject {
        val rows = JSONArray()
        fun row(key: String, value: String?) { rows.put(JSONArray(listOf(key, value ?: "—"))) }
        val d = node.detail
        if (d != null) {
            row("Device code", d.deviceCode?.let { "#$it" } ?: "none")
            row("Hero", d.heroName?.let { listOfNotNull(it, d.classId?.replaceFirstChar { c -> c.uppercase() }).joinToString(" · ") } ?: "not chosen")
            row("Where", if (d.isHost) "Hosting table ${d.table ?: "?"}" else when (d.place) {
                "menu" -> "Main menu"
                "lobby" -> "Raid lobby"
                "raid" -> "In a raid"
                "arena" -> "In the arena"
                else -> null
            })
            row("Device", d.deviceName ?: "not reported")
        }
        row("Peer key", node.peerId)
        row("OS", d?.os?.label ?: "not yet known")
        row("Ditto SDK", d?.dittoSdkVersion ?: "not yet known")
        row("Cloud link", d?.isConnectedToDittoServer?.let { if (it) "Connected" else "None" })
        row("Compatible", d?.isCompatible?.let { if (it) "Yes" else "No" } ?: "not yet known")
        row("Peer metadata", d?.let { "${it.peerMetadataKeyCount} keys" })
        row("Identity metadata", d?.let { "${it.identityServiceMetadataKeyCount} keys" })
        if (node.isCloud || d?.isDirectlyConnected == true) {
            d?.syncSessionStatus?.let { row("Sync session", it) }
            row("Synced to commit", d?.syncedUpToLocalCommitId?.toString() ?: "nothing yet")
            row("Last update", d?.lastUpdateReceivedMs?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: "never")
        } else row("Sync", if (node.isLocal) "This device" else "No sync session: not directly connected")
        return JSONObject().put("title", node.displayName).put("rows", rows).put("key", node.peerId)
            .put("subtitle", if (node.isLocal) "this device" else if (d?.isHost == true) "table host" else "")
            .put("refocus", !node.isLocal && focus != node.peerId)
    }
}
