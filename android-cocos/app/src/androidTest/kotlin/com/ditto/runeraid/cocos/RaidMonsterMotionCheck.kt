package com.ditto.runeraid.cocos

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import com.ditto.runeraid.net.HubPeer
import com.ditto.runeraid.net.TableUiState
import com.ditto.runeraid.rules.Balance
import org.json.JSONObject
import org.junit.Assert.assertTrue
import java.io.File
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Compare the actual boss pixels between GL frames. HUD timers and labels are outside the sampled rectangle. */
internal class RaidMonsterMotionCheck(
    private val activity: MainActivity,
    private val instrumentation: Instrumentation,
    private val fight: TableUiState,
    private val peer: HubPeer,
    private val output: File,
) {
    private val surface = activity.glSurfaceView
    private val handler = Handler(Looper.getMainLooper())
    private val raid = requireNotNull(fight.raid)

    fun verify() {
        output.mkdirs()
        val screen = Rect(0, 0, surface.width, surface.height)
        fun baseline(hideArt: Boolean): Bitmap {
            publish(reduced = true, frozen = false, hideArt = hideArt)
            SystemClock.sleep(400)
            return pixels(screen, 240, 240 * screen.height() / screen.width())
        }
        val plain = baseline(hideArt = true)
        val office = baseline(hideArt = false)
        File(output, "locator.png").outputStream().use { office.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val crop = monsterRegion(plain, office, screen)
        plain.recycle()
        office.recycle()
        val report = File(output, "frames.csv")
        report.writeText("utc,elapsed_ms,condition,frame,changed_pixels,region_x,region_y,region_width,region_height\n")
        for (condition in listOf("reduced", "full", "frozen", "thawed")) {
            val remainingMs = if (condition == "frozen" || condition == "thawed") 950 else 1800
            publish(reduced = condition == "reduced", frozen = condition == "frozen", remainingMs = remainingMs)
            SystemClock.sleep(200)
            var previous: IntArray? = null
            var maxChange = 0
            repeat(5) { index ->
                val now = SystemClock.elapsedRealtime()
                val bitmap = pixels(crop, 192, 192 * crop.height() / crop.width())
                val data = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(data, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                val difference = previous?.let { last -> data.indices.count { data[it] != last[it] } } ?: 0
                maxChange = maxOf(maxChange, difference)
                File(output, "$condition-$index.png").outputStream().use {
                    assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
                bitmap.recycle()
                report.appendText("${Instant.now()},$now,$condition,$index,$difference,${crop.left},${crop.top},${crop.width()},${crop.height()}\n")
                previous = data
                SystemClock.sleep(165)
            }
            if (condition == "reduced" || condition == "frozen") {
                assertTrue("$condition boss changed by $maxChange pixels", maxChange == 0)
            } else {
                assertTrue("$condition boss did not move ($maxChange changed pixels)", maxChange > 20)
            }
        }
    }

    private fun publish(reduced: Boolean, frozen: Boolean, hideArt: Boolean = false, remainingMs: Int = 1800) {
        val now = SystemClock.elapsedRealtime()
        val boss = raid.monsters.single().copy(wireId = 362, ability = 708, abilityWindupMs = 2000,
            abilityMs = remainingMs, frozen = frozen, marked = false, glow = null)
        val state = fight.copy(roomWing = "office_cubes", roomKind = "boss",
            raid = raid.copy(monsters = listOf(boss), receivedAtMs = now))
        val json = JSONObject(CocosRaidScreen.build(state, peer, Balance.default, null, now, reduced))
        if (hideArt) {
            val groups = json.getJSONArray("groups")
            val monsters = (0 until groups.length()).map(groups::getJSONObject).single { it.getString("id") == "monsters" }
            monsters.getJSONArray("cells").getJSONObject(0).put("image", "").put("artId", 0)
        }
        instrumentation.runOnMainSync { CocosReplayBridge.publishPage(json.toString()) }
    }

    /** Hide only the boss art for the location frame; the HUD and backdrop are identical in both captures. */
    private fun monsterRegion(plain: Bitmap, office: Bitmap, screen: Rect): Rect {
        var first = 0
        var last = 0
        var start = 0
        for (y in 0 until office.height) {
            val changed = (0 until office.width).count { x -> plain.getPixel(x, y) != office.getPixel(x, y) }
            if (changed < 3) start = y + 1
            else if (y - start > last - first) {
                first = start
                last = y
            }
        }
        check(last - first > 5) { "Could not locate the rendered boss" }
        val columns = (0 until office.width).filter { x ->
            (first..last).count { y -> plain.getPixel(x, y) != office.getPixel(x, y) } > 1
        }
        val left = columns.first() * screen.width() / office.width
        val right = (columns.last() + 1) * screen.width() / office.width
        val top = first * screen.height() / office.height
        val bottom = (last + 1) * screen.height() / office.height
        return Rect(left, top, right, bottom)
    }

    private fun pixels(region: Rect, width: Int, height: Int): Bitmap {
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val ready = CountDownLatch(1)
        var status = PixelCopy.ERROR_UNKNOWN
        PixelCopy.request(surface, region, result, { status = it; ready.countDown() }, handler)
        check(ready.await(2, TimeUnit.SECONDS) && status == PixelCopy.SUCCESS) { "GL capture failed ($status)" }
        return result
    }
}
