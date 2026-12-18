package com.ditto.runeraid.net

import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PresenceGraphTest {
    private fun peer(
        key: String,
        code: String? = null,
        name: String? = null,
        classId: String? = null,
        portraitId: Int? = null,
        at: String? = null,
        role: String? = null,
        table: String? = null,
        isDirect: Boolean = true,
        isConnectedToServer: Boolean? = null,
    ) = MeshPeerInfo(
        peerKey = key,
        deviceName = "Device-$key",
        os = PeerPlatform.ANDROID,
        sdkVersion = "5.2.0",
        isConnectedToDittoServer = isConnectedToServer,
        isCompatible = true,
        peerMetadataKeyCount = 1,
        identityMetadataKeyCount = 0,
        game = GameTag(name = name, classId = classId, portraitId = portraitId, code = code, at = at, role = role, table = table),
        isDirect = isDirect,
    )

    @Test
    fun radialLayoutSeatsLocalAtOriginAndPacksExpandedRings() {
        // Ring 1 of the expanded layout seats 12, so 16 direct peers need a second ring.
        val peers = (1..16).map { "p$it" }
        val edges = peers.map { LayoutEdgeInput("local", it) }
        val compact = calculateRadialLayout("local", peers, edges, radiusScale = 1f)
        assertEquals(Point2D(0f, 0f), compact.positions["local"])
        assertEquals(16, compact.ringAssignments[1]?.size)

        val expanded = calculateRadialLayout("local", peers, edges, radiusScale = EXPANDED_RADIUS_SCALE)
        assertEquals(Point2D(0f, 0f), expanded.positions["local"])
        assertTrue((expanded.ringAssignments.keys.maxOrNull() ?: 0) >= 2, "16 peers should pack across multiple rings")
        for (p in peers) {
            val pos = assertNotNull(expanded.positions[p])
            assertTrue(hypot(pos.x.toDouble(), pos.y.toDouble()) >= BASE_RADIUS_DP)
        }
    }

    @Test
    fun radialLayoutPlacesDisconnectedPeersOnOuterRing() {
        val result = calculateRadialLayout(
            localPeerId = "local",
            peerIds = listOf("near", "orphan"),
            edges = listOf(LayoutEdgeInput("local", "near")),
        )
        assertEquals(listOf("near"), result.ringAssignments[1])
        assertEquals(listOf("orphan"), result.ringAssignments[2])
    }

    @Test
    fun graphModelAssignsLooksAddsCloudNodeAndArcsRemoteEdges() {
        val local = peer("local", code = "K7Q2", name = "Bryn", classId = "mage", portraitId = 2, at = PlayerMetadata.Place.LOBBY, isConnectedToServer = true)
        val host = peer("host", code = "H1A1", role = "host", table = "LABX")
        val menu = peer("menu", code = "M2B2", at = PlayerMetadata.Place.MENU)
        val snapshot = MeshSnapshot(
            local = local,
            peers = listOf(host, menu),
            edges = listOf(
                MeshEdgeInfo("local", "host", LinkType.LAN),
                MeshEdgeInfo("host", "menu", LinkType.BLUETOOTH),
                MeshEdgeInfo("host", "menu", LinkType.BLUETOOTH), // duplicate deduplicated
            ),
        )
        val model = snapshot.toGraphModel()
        assertEquals(4, model.nodes.size)
        val localNode = model.nodes.first { it.isLocal }
        assertTrue(localNode.look is NodeLook.Hero)
        assertNull(localNode.detail?.isCompatible)

        val hostNode = model.nodes.first { it.peerId == "host" }
        assertTrue(hostNode.look is NodeLook.Host)
        assertEquals("HOST · LABX", hostNode.displayName)

        val menuNode = model.nodes.first { it.peerId == "menu" }
        assertEquals(NodeLook.Device("#M2B2"), menuNode.look)

        val cloudNode = model.nodes.first { it.isCloud }
        assertEquals(CLOUD_NODE_KEY, cloudNode.peerId)

        assertEquals(3, model.edges.size)
        assertFalse(model.edges.first { it.fromPeerId == "local" && it.toPeerId == "host" }.arcOutward)
        assertTrue(model.edges.first { it.fromPeerId == "host" && it.toPeerId == "menu" }.arcOutward)
        assertTrue(model.edges.first { it.isCloud }.type == LinkType.WEBSOCKET)
    }

    @Test
    fun peerSearchAndFocusPlannerBehaveConsistently() {
        val snapshot = MeshSnapshot(
            local = peer("local", code = "ABCD", name = "MeHero", at = PlayerMetadata.Place.MENU),
            peers = listOf(
                peer("p1", code = "EFGH", name = "Kestrel", at = PlayerMetadata.Place.RAID),
                peer("p2", code = "IJKL", name = "Rook", at = PlayerMetadata.Place.ARENA),
            ),
            edges = listOf(MeshEdgeInfo("local", "p1", LinkType.LAN), MeshEdgeInfo("p1", "p2", LinkType.P2P_WIFI)),
        )
        val model = snapshot.toGraphModel()
        val candidates = PresencePeerSearch.candidates(model)
        assertTrue(candidates.last().isLocal)

        assertNull(PresencePeerSearch.matchIds(candidates, "   "))
        assertEquals(emptySet<String>(), PresencePeerSearch.matchIds(candidates, "no-such-peer"))
        assertEquals(setOf("p1"), PresencePeerSearch.matchIds(candidates, "#efgh"))
        assertEquals("0123456789abcdef…", PresencePeerSearch.truncatedKey("0123456789abcdef0123"))

        assertEquals(listOf("local", "p2"), PresenceFocusPlanner.neighbourKeys("p1", model.edges))
        assertEquals(setOf("p1", "p2"), PresenceFocusPlanner.litPeerIds("p1", setOf("p1", "p2"), setOf("p2")))
        assertEquals(setOf("p1"), PresenceFocusPlanner.litEdgeAnchors("p1", setOf("p2")))
        assertEquals(PresenceFocusPlanner.CONTEXT_LINE_ALPHA, PresenceFocusPlanner.dimmedEdgeAlpha("p1"))
        assertEquals(PresenceFocusPlanner.SEARCH_PEER_ALPHA, PresenceFocusPlanner.dimmedPeerAlpha(null))
    }

    @Test
    fun peerCardPlacementCentresAndHitTestsCorrectly() {
        val placement = centreDetailCard(280f, 400f, 1000f, 800f, 16f)
        assertEquals(360f, placement.x)
        assertEquals(200f, placement.y)
        assertTrue(cardContains(360f, 200f, placement, 280f, 400f))
        assertTrue(cardContains(640f, 600f, placement, 280f, 400f))
        assertFalse(cardContains(359f, 200f, placement, 280f, 400f))

        val clamped = centreDetailCard(900f, 900f, 500f, 600f, 16f)
        assertEquals(16f, clamped.x)
        assertEquals(16f, clamped.y)
    }

    @Test
    fun connectionStylesHaveDistinctDashesAndCloudOverride() {
        assertEquals(CLOUD_COLOR_ARGB, connectionColorArgb(LinkType.BLUETOOTH, isCloud = true))
        assertEquals(CONNECTION_COLOR_LAN, connectionColorArgb(LinkType.LAN, isCloud = false))
        assertTrue(dashIntervalsDp(LinkType.BLUETOOTH, isCloud = true).contentEquals(DashCloudDp))
        val patterns = listOf(
            dashIntervalsDp(LinkType.BLUETOOTH, false).toList(),
            dashIntervalsDp(LinkType.LAN, false).toList(),
            dashIntervalsDp(LinkType.P2P_WIFI, false).toList(),
            dashIntervalsDp(LinkType.WEBSOCKET, false).toList(),
            dashIntervalsDp(LinkType.MULTICAST, false).toList(),
            dashIntervalsDp(LinkType.BLUETOOTH, true).toList(),
        )
        assertEquals(patterns.size, patterns.distinct().size)
    }

    // The Apple viewer (MeshColors, MeshLayoutEngine in RRNet) is the reference look.
    @Test
    fun connectionStylesMatchTheAppleViewer() {
        val expected = mapOf(
            // Shapes, not just colours: dotted, solid, dashed, dash-dot, dash-dot-dot (0 = a round dot).
            LinkType.BLUETOOTH to (0xFF0A85FFL to listOf(0f, 6f)),
            LinkType.LAN to (0xFF33C759L to emptyList()),
            LinkType.P2P_WIFI to (0xFFC71A38L to listOf(10f, 7f)),
            LinkType.WEBSOCKET to (0xFFFF9400L to listOf(12f, 6f, 0f, 6f)),
            LinkType.MULTICAST to (0xFFFFD60AL to listOf(12f, 6f, 0f, 5f, 0f, 6f)),
        )
        for ((type, style) in expected) {
            assertEquals(style.first, connectionColorArgb(type, isCloud = false), "$type colour")
            assertEquals(style.second, dashIntervalsDp(type, isCloud = false).toList(), "$type dash")
        }
        assertEquals(0xFFB052DEL, connectionColorArgb(LinkType.WEBSOCKET, isCloud = true))
        assertEquals(listOf(20f, 8f), dashIntervalsDp(LinkType.WEBSOCKET, isCloud = true).toList())
        assertEquals(listOf(4f, 6f), dashIntervalsDp(LinkType.UNKNOWN, isCloud = false).toList())
    }

    @Test
    fun ringsAreSizedLikeTheAppleViewer() {
        val links = listOf(LayoutEdgeInput("me", "a"), LayoutEdgeInput("me", "b"), LayoutEdgeInput("a", "c"))
        val layout = calculateRadialLayout("me", listOf("a", "b", "c"), links, EXPANDED_RADIUS_SCALE)
        assertEquals(150f * EXPANDED_RADIUS_SCALE, layout.ringRadii.getValue(1), 0.01f)
        val compact = calculateRadialLayout("me", listOf("a", "b", "c"), links)
        assertEquals(270f, compact.ringRadii.getValue(2), 0.01f)
    }
}
