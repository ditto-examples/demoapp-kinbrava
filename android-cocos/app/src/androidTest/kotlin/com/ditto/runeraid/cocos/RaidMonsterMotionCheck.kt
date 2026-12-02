package com.ditto.runeraid.cocos

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.accessibility.AccessibilityNodeInfo
import com.ditto.runeraid.net.MonsterAnimation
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

    private val balance = Balance.default
    private val boss = balance.monster("adam_fish")
    private val animation = activity.assets.open("animations/monster_${boss.wireId}.json").bufferedReader().use {
        requireNotNull(MonsterAnimation.parse(it.readText()))
    }

    fun verify() {
        output.mkdirs()
        val crop = locateBoss()
        File(output, "frames.csv").bufferedWriter().use { report ->
            report.appendLine("utc,elapsed_ms,condition,frame,changed_pixels,region_x,region_y,region_width,region_height")
            fun sample(condition: String, moves: Boolean, durationMs: Long, minimumChange: Int = 20) {
                SystemClock.sleep(200)
                val start = SystemClock.elapsedRealtime()
                var previous: IntArray? = null
                var frame = 0
                var maxChange = 0
                var movingFrames = 0
                do {
                    val now = SystemClock.elapsedRealtime()
                    val bitmap = pixels(crop, 192, (192 * crop.height() / crop.width()).coerceAtLeast(1))
                    val current = colors(bitmap)
                    val difference = previous?.let { prior -> current.indices.count { prior[it] != current[it] } } ?: 0
                    if (frame == 0 || difference > maxChange) {
                        val name = if (frame == 0) "initial" else "changed"
                        File(output, "$condition-$name.png").outputStream().use {
                            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                        }
                    }
                    bitmap.recycle()
                    report.appendLine("${Instant.now()},$now,$condition,$frame,$difference,${crop.left},${crop.top},${crop.width()},${crop.height()}")
                    maxChange = maxOf(maxChange, difference)
                    previous = current
                    frame++
                    // A sheet finishing its asynchronous load can change one frame by itself.
                    if (difference >= minimumChange) movingFrames++
                    if (moves && movingFrames >= 2) break
                    // The shortest half-blink in the sheet lasts 83 ms.
                    SystemClock.sleep(36)
                } while (SystemClock.elapsedRealtime() - start < durationMs)
                report.flush()
                if (moves) assertTrue("$condition had $movingFrames moving frames (peak $maxChange pixels)", movingFrames >= 2)
                else assertTrue("$condition boss changed by $maxChange pixels", maxChange == 0)
            }

            // Standard Game Mode uses reduced decorations while gameplay artwork stays animated.
            publish()
            sample("auto-idle-blink", true, animation.idle.cycleMs + 500L, minimumChange = 3)
            val chop = requireNotNull(balance.ability(708))
            for (clip in animation.clips) {
                val ability = requireNotNull(balance.ability(clip.ability))
                publish(ability.wireId)
                sample("auto-${ability.id}", true, ability.windupMs)
            }
            publish(chop.wireId, still = true)
            sample("explicit-still", false, 850)
            publish(chop.wireId, frozen = true, remainingMs = 1500)
            sample("frozen", false, 850)
            publish(chop.wireId, remainingMs = 1500)
            sample("thawed", true, 1500)
            publish(chop.wireId, reduced = false)
            sample("full", true, chop.windupMs)
            // The next orientation capture waits for a settled scene. Clear the flashing telegraph.
            publish(still = true)
        }
    }

    /** Exercise a recovery that gets interrupted in most automated live parties. */
    fun verifyRecoveryNumber() {
        output.mkdirs()
        val sprite = locateBoss()
        publish(still = true, hpPercent = 40)
        val region = monsterBounds(boss.name)
        // Let the preceding HP change expire before sampling the 16% heal.
        SystemClock.sleep(1_250)
        val width = minOf(480, region.width())
        val height = (width * region.height() / region.width()).coerceAtLeast(1)
        val baseline = pixels(region, width, height)
        val before = colors(baseline)
        baseline.recycle()
        publish(hpPercent = 56)
        val until = SystemClock.elapsedRealtime() + 1_150
        var firstY: Int? = null
        var rose = false
        do {
            val image = pixels(region, width, height)
            val rgb = colors(image)
            val ink = Rect()
            for (i in rgb.indices) {
                if (rgb[i] == before[i]) continue
                val r = (rgb[i] ushr 16) and 255
                val g = (rgb[i] ushr 8) and 255
                val b = rgb[i] and 255
                if (g > 150 && g - r > 65 && g - b > 45) {
                    val x = i % width
                    val y = i / width
                    ink.union(x, y, x + 1, y + 1)
                }
            }
            if (ink.width() > 3 && ink.height() > 2) {
                val bounds = Rect(region.left + ink.left * region.width() / width,
                    region.top + ink.top * region.height() / height,
                    region.left + (ink.right * region.width() + width - 1) / width,
                    region.top + (ink.bottom * region.height() + height - 1) / height)
                assertTrue("Heal $bounds overlaps Adam $sprite", !Rect.intersects(bounds, sprite))
                if (firstY == null) firstY = bounds.centerY()
                if (!rose && firstY - bounds.centerY() > 2 * surface.resources.displayMetrics.density) {
                    rose = true
                    File(output, "boss-recovery-plus-16-percent.png").outputStream().use {
                        check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
            }
            image.recycle()
            SystemClock.sleep(18)
        } while (SystemClock.elapsedRealtime() < until)
        assertTrue("A rising 16% heal should appear clear of Adam", rose)
    }

    private fun publish(ability: Int = 0, reduced: Boolean = true, still: Boolean = false,
                        frozen: Boolean = false, remainingMs: Int? = null, hideArt: Boolean = false,
                        hpPercent: Int = raid.monsters.single().hpPercent) {
        val now = SystemClock.elapsedRealtime()
        val windup = balance.ability(ability)?.windupMs?.toInt() ?: 0
        val monster = raid.monsters.single().copy(wireId = boss.wireId, hpPercent = hpPercent, ability = ability, abilityWindupMs = windup,
            abilityMs = remainingMs ?: windup, frozen = frozen, marked = false, glow = null)
        val state = fight.copy(roomWing = "office_cubes", roomKind = "boss",
            raid = raid.copy(monsters = listOf(monster), receivedAtMs = now))
        val json = JSONObject(CocosRaidScreen.build(state, peer, balance, null, now, reduced, stillMonsterArt = still))
        if (hideArt) {
            val groups = json.getJSONArray("groups")
            val monsters = (0 until groups.length()).map(groups::getJSONObject).single { it.getString("id") == "monsters" }
            monsters.getJSONArray("cells").getJSONObject(0).put("image", "").put("artId", 0).put("text", "Empty office")
        }
        instrumentation.runOnMainSync { CocosReplayBridge.publishPage(json.toString()) }
    }

    /** Wait for this fixture's native monster control, then map its screen bounds into the GL surface. */
    private fun monsterBounds(label: String): Rect {
        val rect = instrumentation.raidControlBounds(label)
        val origin = IntArray(2)
        surface.getLocationOnScreen(origin)
        rect.offset(-origin[0], -origin[1])
        check(rect.intersect(0, 0, surface.width, surface.height))
        return rect
    }

    /** Locate the actual sprite against its empty backdrop; timers, cards and the monster HUD cannot enter the crop. */
    private fun locateBoss(): Rect {
        publish(still = true, hideArt = true)
        val tile = monsterBounds("Empty office")
        val region = Rect(tile)
        // RaidPage's monster heading is at most 38% of the tile, or 36 scaled dp, plus its four-dp health bar.
        val metrics = surface.resources.displayMetrics
        val header = minOf(36f * metrics.scaledDensity, region.height() * .38f) + 5 * metrics.density
        region.top += kotlin.math.ceil(header.toDouble()).toInt()
        val w = 240
        val h = (w * region.height() / region.width()).coerceAtLeast(1)
        val backdrop = pixels(region, w, h)
        val plain = colors(backdrop)
        backdrop.recycle()

        publish(still = true)
        check(monsterBounds(boss.name) == tile) { "Monster bounds changed while revealing the idle sprite" }
        val deadline = SystemClock.elapsedRealtime() + 8_000
        do {
            val office = pixels(region, w, h)
            val data = colors(office)
            val bounds = Rect()
            var changed = 0
            for (i in data.indices) if (plain[i] != data[i]) {
                val x = i % w
                val y = i / w
                bounds.union(x, y, x + 1, y + 1)
                changed++
            }
            if (changed > 50 && bounds.height() > 5 && bounds.width() >= 2) {
                File(output, "locator.png").outputStream().use { office.compress(Bitmap.CompressFormat.PNG, 100, it) }
                office.recycle()
                return Rect(region.left + bounds.left * region.width() / w, region.top + bounds.top * region.height() / h,
                    region.left + (bounds.right * region.width() + w - 1) / w,
                    region.top + (bounds.bottom * region.height() + h - 1) / h)
            }
            office.recycle()
            SystemClock.sleep(50)
        } while (SystemClock.elapsedRealtime() < deadline)
        error("Office boss art never appeared inside its native monster control")
    }

    private fun colors(bitmap: Bitmap) = IntArray(bitmap.width * bitmap.height).also {
        bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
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


/** On-screen bounds from the same native hit targets used by TalkBack. */
internal fun Instrumentation.raidControlBounds(label: String, matches: (String) -> Boolean = { true }): Rect {
    fun find(node: AccessibilityNodeInfo?): Rect? {
        if (node == null) return null
        val description = node.contentDescription?.toString().orEmpty()
        if (node.isVisibleToUser && description.startsWith(label, ignoreCase = true) && matches(description))
            return Rect().also(node::getBoundsInScreen)
        for (i in 0 until node.childCount) find(node.getChild(i))?.let { return it }
        return null
    }
    val deadline = SystemClock.elapsedRealtime() + 8_000
    do {
        find(uiAutomation.rootInActiveWindow)?.takeUnless { it.isEmpty }?.let { return it }
        SystemClock.sleep(50)
    } while (SystemClock.elapsedRealtime() < deadline)
    error("Missing native Raid control for $label")
}
