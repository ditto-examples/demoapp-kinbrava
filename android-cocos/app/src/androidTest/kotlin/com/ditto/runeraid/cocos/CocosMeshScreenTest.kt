package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.CLOUD_NODE_KEY
import com.ditto.runeraid.net.GameTag
import com.ditto.runeraid.net.LinkType
import com.ditto.runeraid.net.MeshEdgeInfo
import com.ditto.runeraid.net.MeshPeerInfo
import com.ditto.runeraid.net.MeshSnapshot
import com.ditto.runeraid.net.PeerPlatform
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CocosMeshScreenTest {
    @Test
    fun searchFocusAndDetailsFollowVisiblePeers() {
        val screen = CocosMeshScreen()
        val local = MeshPeerInfo("local", "Tablet", PeerPlatform.ANDROID, "5.2.0", true, true,
            1, 0, GameTag(code = "MINE"))
        val host = local.copy(peerKey = "host", deviceName = "iPad", os = PeerPlatform.IOS,
            game = GameTag(role = "host", table = "LABX"), isDirect = true, syncedUpToLocalCommitId = 42)
        val hero = local.copy(peerKey = "hero", game = GameTag(name = "Hazel", at = "raid", portraitId = 2))
        val isolated = local.copy(peerKey = "isolated", deviceName = "Offline")
        val snapshot = MeshSnapshot(local, listOf(host, hero, isolated), listOf(
            MeshEdgeInfo("local", "host", LinkType.LAN), MeshEdgeInfo("host", "local", LinkType.BLUETOOTH),
            MeshEdgeInfo("host", "hero", LinkType.P2P_WIFI)))
        screen.receive(snapshot)
        fun page() = JSONObject(screen.page("MINE", false))
        fun objects(name: String) = page().getJSONArray(name).let { a -> (0 until a.length()).map(a::getJSONObject) }
        fun nodes() = objects("nodes").associateBy { it.getString("key") }

        assertEquals(setOf("local", "host", "hero", CLOUD_NODE_KEY), nodes().keys)
        assertEquals(3, page().getInt("count"))
        assertEquals("hero", nodes().getValue("hero").getString("kind"))
        assertEquals("host", nodes().getValue("host").getString("kind"))
        val parallel = objects("edges").filter { it.getString("from") == "host" && it.getString("to") == "local" }
        for (field in listOf("color", "dash", "bend")) assertEquals(2, parallel.map { it.get(field).toString() }.distinct().size)
        assertTrue(objects("edges").single { it.getString("from") == "hero" }.getBoolean("arc"))

        screen.act("query/offline")
        assertTrue(objects("results").isEmpty())
        screen.act("query/laBx")
        assertEquals("host", objects("results").single().getString("key"))
        screen.act("submit")
        assertEquals("host", page().getString("focus"))
        assertEquals(0.0, nodes().getValue("host").getDouble("x"), 0.001)
        assertFalse(nodes().getValue(CLOUD_NODE_KEY).getBoolean("active"))
        screen.act("tap/host")
        assertTrue(page().getJSONObject("detail").getJSONArray("rows").toString().contains("Hosting table LABX"))
        assertTrue(screen.back()) // dismiss card, then clear search, then exit focus
        assertFalse(page().has("detail"))
        assertTrue(screen.back())
        assertEquals("host", page().getString("focus"))
        assertTrue(screen.back())
        assertFalse(screen.back())

        screen.receive(snapshot.copy(peers = listOf(host, hero.copy(game = GameTag(code = "HX42", at = "menu")))))
        assertEquals("device", nodes().getValue("hero").getString("kind"))
        screen.act("tap/hero")
        screen.act("tap/hero")
        screen.receive(snapshot.copy(edges = snapshot.edges.take(2)))
        assertEquals("", page().getString("focus"))
        assertFalse(page().has("detail"))
        assertFalse(nodes().containsKey("hero"))
    }
}
