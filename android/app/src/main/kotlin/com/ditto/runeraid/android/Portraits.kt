package com.ditto.runeraid.android

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.ditto.runeraid.net.frameArt
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * The portrait gallery (art/portraits, made with PixelLab), installed into assets/portraits by
 * tools/art/install_art.py. Any portrait with any class; ids start at 1. The Kotlin twin of
 * `Portraits` in apple/Packages/RRNet/Sources/RRNet/RaidModel.swift.
 */
object Portraits {
    private data class Entry(val id: Int, val name: String)

    @Volatile private var entries: List<Entry> = emptyList()
    private val images = ConcurrentHashMap<Int, ImageBitmap>()
    private lateinit var appContext: Context

    fun init(context: Context) {
        appContext = context.applicationContext
        entries = try {
            val json = JSONObject(appContext.assets.open("portraits/portraits.json").bufferedReader().readText())
            val list = json.getJSONArray("portraits")
            List(list.length()) { i -> list.getJSONObject(i).let { Entry(it.getInt("id"), it.getString("name")) } }.sortedBy { it.id }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    val ids: List<Int> get() = entries.map { it.id }.ifEmpty { listOf(1, 2, 3, 4) }

    fun name(id: Int): String = entries.firstOrNull { it.id == id }?.name ?: "Hero $id"

    /** 9-slice border widths in image pixels: left, top, right, bottom (art/ui/ui.json). */
    data class NineSlice(val left: Int, val top: Int, val right: Int, val bottom: Int)

    @Volatile private var slices: Map<String, NineSlice> = emptyMap()

    /** A UI panel (art/ui) and its 9-slice borders, or null if it isn't installed. */
    fun panel(id: String): Pair<ImageBitmap, NineSlice>? {
        if (slices.isEmpty() && ::appContext.isInitialized) {
            slices = try {
                val list = JSONObject(appContext.assets.open("ui/ui.json").bufferedReader().readText()).getJSONArray("ui")
                (0 until list.length()).associate { i ->
                    val o = list.getJSONObject(i); val s = o.getJSONObject("nineSlice")
                    o.getString("id") to NineSlice(s.getInt("left"), s.getInt("top"), s.getInt("right"), s.getInt("bottom"))
                }
            } catch (_: Throwable) {
                emptyMap()
            }
        }
        val slice = slices[id] ?: return null
        val image = load("ui/$id.png", 200_000 + id.hashCode()) ?: return null
        return image to slice
    }

    /** A card's picture (art/cards, `card_<balance id>.png`), or null if it isn't installed. */
    fun card(cardId: String): ImageBitmap? = if (cardId.isEmpty()) null else load("cards/card_$cardId.png", 400_000 + cardId.hashCode())

    /** The card's picture if it's already decoded, else null (never decodes: safe on the main thread). */
    fun cardIfLoaded(cardId: String): ImageBitmap? = if (cardId.isEmpty()) null else images[400_000 + cardId.hashCode()]

    /**
     * Decodes the fight screen's card pictures and frames once, off the main thread (the app calls it at start on an IO
     * thread), so the first hand drawn never decodes on the main thread. They stay cached for the process, as every
     * panel and portrait does (about 4 MB).
     */
    fun preloadFightArt(cardIds: List<String>) {
        val started = android.os.SystemClock.elapsedRealtime()
        for (id in listOf("message_frame", "you_card_frame", "button_frame", "hero_card_frame") +
            com.ditto.runeraid.net.CardKind.entries.map { it.frameArt }) panel(id)?.first?.prepareToDraw()
        cardIds.forEach { card(it)?.prepareToDraw() }
        android.util.Log.i("RuneRaid", "fight art: ${cardIds.size} cards + frames decoded in ${android.os.SystemClock.elapsedRealtime() - started} ms")
    }
    /** Menu icon (art/icons, 128×128), or null if it isn't installed. */
    fun branding(id: String): ImageBitmap? = load("branding/$id.png", 700_000 + id.hashCode())

    fun icon(id: String): ImageBitmap? = load("icons/$id.png", 300_000 + id.hashCode())

    /** Monster sprite (256×256, transparent) by monster wire id, or null if it isn't installed. */
    fun monster(wireId: Int): ImageBitmap? = load("monsters/monster_$wireId.png", 100_000 + wireId)

    private fun load(path: String, key: Int): ImageBitmap? {
        images[key]?.let { return it }
        if (!::appContext.isInitialized) return null
        return try {
            appContext.assets.open(path).use { BitmapFactory.decodeStream(it) }?.asImageBitmap()?.also { images[key] = it }
        } catch (_: Throwable) {
            null
        }
    }

    /** The 320×320 portrait, or null if it isn't installed. */
    fun image(id: Int): ImageBitmap? {
        images[id]?.let { return it }
        if (!::appContext.isInitialized) return null
        return try {
            appContext.assets.open("portraits/portrait_%02d.png".format(id)).use { BitmapFactory.decodeStream(it) }
                ?.asImageBitmap()?.also { images[id] = it }
        } catch (_: Throwable) {
            null
        }
    }
}
