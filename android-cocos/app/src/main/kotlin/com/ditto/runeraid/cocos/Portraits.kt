package com.ditto.runeraid.cocos

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.ditto.runeraid.net.CardKind
import com.ditto.runeraid.net.frameArt
import org.json.JSONObject
import java.util.Locale

/**
 * Compose-free portrait, 9-slice panel, card, monster, icon, and branding asset catalog.
 * Reads metadata from `assets/portraits/portraits.json` and `assets/ui/ui.json` (installed by
 * `tools/art/install_art.py`); C++ Cocos2d-x `TextureCache` owns the decoded GL textures.
 */
object Portraits {
    private const val TAG = "RuneRaid"

    private data class Entry(val id: Int, val name: String)

    /** 9-slice border widths in image pixels: left, top, right, bottom (art/ui/ui.json). */
    data class NineSlice(val left: Int, val top: Int, val right: Int, val bottom: Int)

    @Volatile private var entries: List<Entry> = emptyList()
    @Volatile private var slices: Map<String, NineSlice> = emptyMap()
    private lateinit var appContext: Context

    fun init(context: Context) {
        appContext = context.applicationContext
        entries = try {
            val json = JSONObject(appContext.assets.open("portraits/portraits.json").bufferedReader().use { it.readText() })
            val list = json.getJSONArray("portraits")
            List(list.length()) { i ->
                list.getJSONObject(i).let { Entry(it.getInt("id"), it.getString("name")) }
            }.sortedBy { it.id }
        } catch (_: Throwable) {
            emptyList()
        }
        slices = loadSlices()
    }

    private fun loadSlices(): Map<String, NineSlice> {
        if (!::appContext.isInitialized) return emptyMap()
        return try {
            val list = JSONObject(appContext.assets.open("ui/ui.json").bufferedReader().use { it.readText() }).getJSONArray("ui")
            (0 until list.length()).associate { i ->
                val o = list.getJSONObject(i)
                val s = o.getJSONObject("nineSlice")
                o.getString("id") to NineSlice(
                    s.getInt("left"),
                    s.getInt("top"),
                    s.getInt("right"),
                    s.getInt("bottom"),
                )
            }
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    val ids: List<Int> get() = entries.map { it.id }.ifEmpty { listOf(1, 2, 3, 4) }

    fun name(id: Int): String = entries.firstOrNull { it.id == id }?.name ?: "Hero $id"

    fun nineSlice(id: String): NineSlice? {
        if (slices.isEmpty() && ::appContext.isInitialized) {
            slices = loadSlices()
        }
        return slices[id]
    }

    fun portraitPath(id: Int): String = "portraits/portrait_%02d.png".format(Locale.US, id)

    fun cardPath(cardId: String): String? = if (cardId.isEmpty()) null else "cards/card_$cardId.png"

    fun monsterPath(wireId: Int): String = "monsters/monster_$wireId.png"

    fun iconPath(id: String): String = "icons/$id.png"

    fun brandingPath(id: String): String = "branding/$id.png"

    fun panelPath(id: String): String = "ui/$id.png"

    fun hasAsset(path: String): Boolean {
        if (!::appContext.isInitialized) return false
        return try {
            appContext.assets.open(path).close()
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Catalogs and verifies the fight screen's card pictures and frames off the main thread, and
     * records their paths for Cocos `TextureCache` preloading once the GL surface is ready.
     */
    fun preloadFightArt(cardIds: List<String>): List<String> {
        val started = SystemClock.elapsedRealtime()
        val paths = ArrayList<String>(5 + CardKind.entries.size + cardIds.size)
        for (id in listOf("message_frame", "you_card_frame", "button_frame", "hero_card_frame") +
            CardKind.entries.map { it.frameArt }) {
            val p = panelPath(id)
            if (hasAsset(p)) paths += p
        }
        for (cardId in cardIds) {
            val p = cardPath(cardId) ?: continue
            if (hasAsset(p)) paths += p
        }
        Log.i(TAG, "fight art: ${cardIds.size} cards + frames cataloged in ${SystemClock.elapsedRealtime() - started} ms")
        return paths
    }
}
