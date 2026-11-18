package com.ditto.runeraid.android

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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

    /** Menu icon (art/icons, 128×128), or null if it isn't installed. */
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
