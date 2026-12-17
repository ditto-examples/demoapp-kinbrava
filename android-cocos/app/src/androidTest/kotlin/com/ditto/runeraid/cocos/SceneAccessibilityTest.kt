package com.ditto.runeraid.cocos

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.ditto.runeraid.replay.ArenaReplayEngine
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.Element
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject

class SceneAccessibilityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation

    private fun find(node: AccessibilityNodeInfo, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (predicate(node) && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { find(it, predicate) }?.let { return it }
        }
        return null
    }

    private fun waitFor(description: String, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val start = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - start < 10_000) {
            automation.rootInActiveWindow?.let { find(it, predicate) }?.let { return it }
            SystemClock.sleep(100)
        }
        throw AssertionError("Timed out waiting for $description")
    }

    @Test
    fun serviceCanFocusNavigateAndEditHostCode() {
        val context = instrumentation.targetContext
        val initialFlags = automation.serviceInfo.flags
        var activity: MainActivity? = null
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = initialFlags or AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE
            }
            activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra("splash", false)) as MainActivity
            val raid = waitFor("Raid menu button") { it.contentDescription == "RAID W/HOST" }
            assertEquals("android.widget.Button", raid.className)
            val bounds = Rect().also(raid::getBoundsInScreen)
            assertTrue("Raid button has a physical hit area", bounds.width() > 0 && bounds.height() > 0)
            assertTrue(raid.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS))
            assertTrue(raid.refresh() && raid.isAccessibilityFocused)
            assertTrue(raid.performAction(AccessibilityNodeInfo.ACTION_CLICK))

            val code = waitFor("host code") { it.contentDescription?.startsWith("Host code") == true }
            assertTrue(code.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val input = waitFor("editable Android dialog") { it.isEditable }
            assertTrue(input.isEnabled)
            assertTrue(waitFor("cancel dialog") { it.text?.toString().equals("Cancel", ignoreCase = true) }
                .performAction(AccessibilityNodeInfo.ACTION_CLICK))

            assertTrue(waitFor("Raid back button") { it.contentDescription == "Back to the menu" }
                .performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue(waitFor("restored menu") { it.contentDescription == "RAID W/HOST" }.isClickable)
        } finally {
            instrumentation.runOnMainSync { activity?.finish() }
            automation.serviceInfo = automation.serviceInfo.apply { flags = initialFlags }
        }
    }

    @Test
    fun fiveBrandTapsOpenSettingsAndBackReturnsToEachLobby() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("splash", false)) as MainActivity
        fun click(title: String) {
            assertTrue(waitFor(title) { it.contentDescription == title }
                .performAction(AccessibilityNodeInfo.ACTION_CLICK))
        }
        try {
            for (mode in listOf("RAID W/HOST", "ARENA PVP")) {
                click(mode)
                repeat(4) { click("Kinbrava Mesh") }
                SystemClock.sleep(3_100)
                // Expired touches do not count. One new tap still leaves the lobby visible.
                click("Kinbrava Mesh")
                repeat(4) { click("Kinbrava Mesh") }
                waitFor("settings") { it.contentDescription == "SYSTEM CONFIGURATION" }
                instrumentation.runOnMainSync { assertTrue(CocosReplayBridge.handleBackPressed()) }
                val header = if (mode == "ARENA PVP") "ARENA PVP · NO HOST" else "RAID · WITH A HOST"
                waitFor("restored lobby") { it.contentDescription == header }
                click("Back to the menu")
                waitFor("main menu") { it.contentDescription == "RAID W/HOST" }
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun settingsHeaderFitsBothLabelsOnTheSwiftUIBaseline() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("config", true).putExtra("splash", false)) as MainActivity
        try {
            val heading = "SYSTEM CONFIGURATION"
            waitFor("settings title") { it.contentDescription == heading }
            SystemClock.sleep(550)
            fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)
            val title = bounds(waitFor(heading) { it.contentDescription == heading })
            val version = bounds(waitFor("SDK version") { it.contentDescription?.startsWith("Ditto ") == true })
            val image = requireNotNull(automation.takeScreenshot())
            fun ink(rect: Rect, matches: (Int) -> Boolean): Rect {
                val found = Rect()
                for (y in rect.top until rect.bottom) for (x in rect.left until rect.right) {
                    if (matches(image.getPixel(x, y))) found.union(x, y, x + 1, y + 1)
                }
                return found
            }
            try {
                val titleInk = ink(title) { Color.red(it) > 190 && Color.green(it) > 145 && Color.blue(it) < 135 }
                val versionInk = ink(version) { Color.red(it) > 130 && Color.blue(it) > Color.red(it) }
                assertFalse("Title has no gold lettering", titleInk.isEmpty)
                assertFalse("SDK version has no visible lettering", versionInk.isEmpty)
                val dp = activity.resources.displayMetrics.density
                val scale = activity.resources.configuration.fontScale
                val stacked = version.top >= title.bottom
                val available = if (stacked) title.width().toFloat() else versionInk.right - title.left - versionInk.width() - 8 * dp
                // The physical SwiftUI title has 245.7 pt of ink in a roughly 248 pt line at default size.
                val expected = 245.7f * minOf(scale * dp, available / 248f)
                assertEquals("Title ink width", expected, titleInk.width().toFloat(), 2.5f * dp)
                if (!stacked) {
                    assertTrue("Title overlaps version", titleInk.right <= versionInk.left)
                    // Measured on "Ditto" (the first quarter): a preview SDK's "-preview" has a descender below the
                    // baseline that the title's capitals do not.
                    val dittoInk = ink(Rect(version.left, version.top, version.left + version.width() / 4, version.bottom)) {
                        Color.red(it) > 130 && Color.blue(it) > Color.red(it)
                    }
                    assertTrue("Both labels share the first baseline",
                        kotlin.math.abs(titleInk.bottom - dittoInk.bottom) <= 1.5f * dp * scale)
                }
            } finally {
                image.recycle()
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun settingsPanTracksTheFingerCancelsAndDismissesToMenu() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("config", true).putExtra("splash", false)) as MainActivity
        fun header() = waitFor("settings header") { it.contentDescription == "SYSTEM CONFIGURATION" }
        fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)
        try {
            header()
            SystemClock.sleep(550)
            val rest = bounds(header())
            assertNull(find(requireNotNull(automation.rootInActiveWindow)) { it.contentDescription == "RAID W/HOST" })
            val origin = IntArray(2)
            instrumentation.runOnMainSync { activity.window.decorView.getLocationOnScreen(origin) }
            fun pan(distance: Float, cancel: Boolean, fromScreen: Rect? = null) {
                val x = (fromScreen?.centerX() ?: (rest.centerX() - origin[0])).toFloat()
                val y = (fromScreen?.centerY() ?: (rest.centerY() - origin[1])).toFloat()
                val down = SystemClock.uptimeMillis()
                fun send(action: Int, dy: Float) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y + dy, 0)
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    try {
                        if (fromScreen != null) assertTrue(automation.injectInputEvent(event, true))
                        else instrumentation.runOnMainSync { activity.dispatchTouchEvent(event) }
                    } finally { event.recycle() }
                }
                send(MotionEvent.ACTION_DOWN, 0f)
                for (step in 1..12) {
                    SystemClock.sleep(20)
                    send(MotionEvent.ACTION_MOVE, distance * step / 12)
                }
                waitFor("sheet following the held finger") {
                    it.contentDescription == "SYSTEM CONFIGURATION" && bounds(it).top > rest.top + distance * .7f
                }
                send(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, distance)
            }
            val short = 30 * activity.resources.displayMetrics.density
            pan(short, cancel = false)
            waitFor("short pull restored header") { it.contentDescription == "SYSTEM CONFIGURATION" && bounds(it) == rest }
            val long = bounds(waitFor("settings viewport") { it.contentDescription == "Scroll vertically" }).height() * .55f
            pan(long, cancel = true)
            waitFor("cancel restored header") { it.contentDescription == "SYSTEM CONFIGURATION" && bounds(it) == rest }
            // Route the last drag through the OS. A grabber in the system gesture inset loses the swipe.
            val handle = find(requireNotNull(automation.rootInActiveWindow)) {
                it.contentDescription == "Dismiss System Configuration"
            }
            pan(long, cancel = false, fromScreen = handle?.let(::bounds) ?: rest)
            waitFor("menu after sheet dismissal") { it.contentDescription == "RAID W/HOST" }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun heroShelfKeepsItsScrollWhenMatchesChange() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("splash", false)) as MainActivity
        try {
            waitFor("native menu") { it.contentDescription == "RAID W/HOST" }
            val heroes = JSONArray()
            for (i in 1..20) heroes.put(JSONObject().put("id", "hero-$i").put("name", "Hero $i")
                .put("class", "Mage").put("selected", i == 1).put("face", "portraits/portrait_01.png")
                .put("icon", "icons/class_mage.png").put("rim", 0x66A6F2))
            val matches = JSONArray()
            val lobby = JSONObject().put("heroes", heroes).put("matches", matches)
                .put("message", JSONArray().put("OPEN MATCHES NEARBY")).put("offline", "").put("error", "")
                .put("hasHero", true).put("online", true)
            val page = JSONObject().put("page", "ARENA").put("title", "ARENA PVP · NO HOST").put("arenaLobby", lobby)
            instrumentation.runOnMainSync {
                CocosReplayBridge.closeNavigation()
                CocosReplayBridge.publishPage(page.toString())
            }
            waitFor("selected hero") { it.contentDescription == "Hero 1, Mage" && it.isSelected }
            val strip = waitFor("scrollable hero shelf") { it.contentDescription == "Scroll horizontally" }
            val beforeScroll = requireNotNull(automation.rootInActiveWindow)
            val name = (1..20).map { "Hero $it, Mage" }.first { hero ->
                find(beforeScroll) { it.contentDescription == hero } == null
            }
            assertTrue(strip.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
            // A newly exposed card cannot carry bounds cached before the scroll.
            val visible = waitFor("a newly visible hero") { it.contentDescription == name && it.isLongClickable }
            val savedBounds = Rect().also(visible::getBoundsInScreen)
            for (i in 1..20) matches.put(JSONObject().put("id", "match-$i").put("name", "Rook").put("detail", "Rogue · match $i")
                .put("face", "portraits/portrait_02.png").put("joinable", false))
            // A visible title change lets the test distinguish the new scene from the previous AX snapshot.
            page.put("title", "REFRESHED ARENA")
            instrumentation.runOnMainSync { CocosReplayBridge.publishPage(page.toString()) }
            waitFor("refreshed scene") { it.contentDescription == "REFRESHED ARENA" }
            val stillVisible = waitFor("browsed hero") { it.contentDescription == name }
            assertEquals(savedBounds, Rect().also(stillVisible::getBoundsInScreen))

            // A drag starting on either kind of button must move the page and cancel the tap.
            val density = activity.resources.displayMetrics.density
            val distance = (120 * density).toInt()
            val create = "CREATE A 1V1 MATCH"
            fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)
            val createTop = bounds(waitFor("create match button") { it.contentDescription == create }).top
            val card = waitFor("fully visible hero") {
                it.isLongClickable && it.contentDescription?.startsWith("Hero ") == true && bounds(it).width() > 125 * density
            }.contentDescription.toString()
            for (target in listOf(card, create)) {
                val box = bounds(waitFor("swipe start on $target") { it.contentDescription == target })
                val x = box.centerX()
                val y = box.centerY()
                val origin = IntArray(2)
                instrumentation.runOnMainSync { activity.window.decorView.getLocationOnScreen(origin) }
                val start = SystemClock.uptimeMillis()
                fun touch(action: Int, atY: Float) {
                    val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, (x - origin[0]).toFloat(), atY - origin[1], 0)
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    try {
                        instrumentation.runOnMainSync { activity.dispatchTouchEvent(event) }
                    } finally {
                        event.recycle()
                    }
                }
                touch(MotionEvent.ACTION_DOWN, y.toFloat())
                for (step in 1..12) {
                    SystemClock.sleep(24)
                    touch(MotionEvent.ACTION_MOVE, y - distance * step / 12f)
                }
                touch(MotionEvent.ACTION_UP, (y - distance).toFloat())
                val scrolled = waitFor("page moved from $target") {
                    it.contentDescription == "Scroll vertically" &&
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD in it.actionList
                }
                assertTrue(scrolled.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD))
                waitFor("page restored to top") { it.contentDescription == create && bounds(it).top == createTop }
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun accessibleArenaAttackReachesTheMatchDriver() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("splash", false).putExtra("effects", "full")) as MainActivity
        val casts = LinkedBlockingQueue<String>()
        val driver = object : CocosArenaDriver {
            override fun cast(cardId: String) { casts.add(cardId) }
            override fun aim(cardId: String, progress: Float) {}
            override fun endAim() {}
            override fun leave() {}
        }
        val initialFlags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = initialFlags or AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE
            }
            waitFor("player menu before starting the fixture") { it.contentDescription == "RAID W/HOST" }
            val frame = ArenaReplayEngine(Balance.default, 10_000).advanceTo(0)
            val fight = CocosReplayState(CocosReplayPhase.LIVE, 0, 0,
                frame.local.copy(powerMilli = 10_000), frame.opponent, interactive = true)
            instrumentation.runOnMainSync {
                CocosReplayBridge.startLive(driver)
                CocosReplayBridge.publishLiveState(fight.copy(phase = CocosReplayPhase.WAITING))
            }
            waitFor("waiting match") { it.contentDescription == "Cancel" }
            repeat(5) {
                assertTrue(waitFor("match logo") { it.contentDescription == "Kinbrava Mesh" }
                    .performAction(AccessibilityNodeInfo.ACTION_CLICK))
            }
            waitFor("match settings") { it.contentDescription == "SYSTEM CONFIGURATION" }
            // On a wide tablet the centered 580dp sheet leaves the board visible on both sides.
            val config = activity.resources.configuration
            val checkBackdrop = config.smallestScreenWidthDp >= 600 && config.screenWidthDp >= 800
            fun sampleBoard(): List<Int> {
                val image = requireNotNull(automation.takeScreenshot())
                try {
                    return buildList {
                        for (row in 1..18) for (column in 1..8) {
                            val x = column * image.width / 100
                            val y = row * image.height / 20
                            add(image.getPixel(x, y))
                            add(image.getPixel(image.width - 1 - x, y))
                        }
                    }
                } finally {
                    image.recycle()
                }
            }
            val waitingBoard = if (checkBackdrop) {
                SystemClock.sleep(500) // Let the sheet presentation finish before sampling.
                sampleBoard()
            } else emptyList()
            instrumentation.runOnMainSync { CocosReplayBridge.publishLiveState(fight) }
            if (checkBackdrop) {
                val deadline = SystemClock.elapsedRealtime() + 5000
                var changed: Int
                do {
                    SystemClock.sleep(100)
                    val liveBoard = sampleBoard()
                    changed = waitingBoard.indices.count { waitingBoard[it] != liveBoard[it] }
                } while (changed < waitingBoard.size / 10 && SystemClock.elapsedRealtime() < deadline)
                assertTrue("Arena must redraw behind the open settings sheet", changed >= waitingBoard.size / 10)
            }
            waitFor("settings stays open after combat starts") { it.contentDescription == "SYSTEM CONFIGURATION" }
            instrumentation.runOnMainSync { assertTrue(CocosReplayBridge.handleBackPressed()) }
            // The opponent joined under the overlay. Back must reveal the live hand and keep the driver.
            fun backstab(node: AccessibilityNodeInfo) =
                node.isClickable && node.contentDescription?.startsWith("Backstab, cost ") == true
            fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)
            val attack = waitFor("Arena attack", ::backstab)
            val resting = bounds(attack)
            assertTrue(attack.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val density = activity.resources.displayMetrics.density
            fun raised(node: AccessibilityNodeInfo): Boolean {
                if (!backstab(node) || !node.isSelected || !node.isEnabled) return false
                val box = bounds(node)
                // SwiftUI scales around the bottom edge, which also rises 14 points.
                return kotlin.math.abs(box.width() - resting.width() * 1.06f) <= 2 &&
                    kotlin.math.abs(resting.bottom - box.bottom - 14 * density) <= 2
            }
            waitFor("settled Arena attack", ::raised)
            instrumentation.runOnMainSync { CocosReplayBridge.publishLiveState(fight.copy(elapsedMs = 50)) }
            waitFor("selected card after a fresh match snapshot", ::raised)
            val opponent = waitFor("Arena opponent target") { it.contentDescription?.startsWith("Cast on ") == true }
            assertTrue(opponent.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertEquals("backstab", casts.poll(5, TimeUnit.SECONDS))
            waitFor("card returned to its original position after the cast") {
                backstab(it) && !it.isSelected && bounds(it) == resting
            }

            val support = Balance.default.card("shadowstep")
            instrumentation.runOnMainSync {
                CocosReplayBridge.publishLiveState(fight.copy(local = frame.local.copy(
                    hand = listOf(support.wireId), powerMilli = 0)))
            }
            val card = waitFor("support card without power") {
                it.contentDescription?.startsWith("Shadowstep,") == true &&
                    it.contentDescription?.contains("not enough power") == true
            }
            assertTrue(card.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            waitFor("selected support card") { it.isSelected && it.contentDescription?.startsWith("Shadowstep,") == true }
            assertTrue("Tapping a card cast it before choosing a target", casts.isEmpty())
            assertTrue(waitFor("target for selected support card") {
                it.contentDescription?.startsWith("Cast on ") == true
            }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertEquals("shadowstep", casts.poll(5, TimeUnit.SECONDS))

            // Compare the same physical card across live states. A banner-only tint cannot
            // desaturate pixels in the artwork, and changing power must not erase its hint.
            val fireball = Balance.default.card("fireball")
            fun publish(power: Int, weakness: Boolean) {
                val shown = fight.copy(local = fight.local.copy(hand = listOf(fireball.wireId), powerMilli = power),
                    opponent = fight.opponent.copy(weakness = Element.FIRE, glowing = weakness))
                instrumentation.runOnMainSync { CocosReplayBridge.publishLiveState(shown) }
            }
            fun sample(): Pair<Double, Int> {
                val rect = bounds(waitFor("Fireball artwork") { it.contentDescription?.startsWith("Fireball,") == true })
                val image = requireNotNull(automation.takeScreenshot())
                try {
                    val chroma = ArrayList<Int>()
                    for (y in 2..4) for (x in 2..8) {
                        val c = image.getPixel(rect.left + x * rect.width() / 10, rect.top + y * rect.height() / 10)
                        val r = Color.red(c)
                        val g = Color.green(c)
                        val b = Color.blue(c)
                        chroma.add(maxOf(r, g, b) - minOf(r, g, b))
                    }
                    val edge = image.getPixel(rect.right + (2 * density).toInt(), rect.centerY())
                    return chroma.average() to Color.red(edge)
                } finally {
                    image.recycle()
                }
            }
            fun awaitSample(label: String, check: (Pair<Double, Int>) -> Boolean): Pair<Double, Int> {
                val end = SystemClock.elapsedRealtime() + 3_000
                do {
                    val sample = sample()
                    if (check(sample)) return sample
                    SystemClock.sleep(50)
                } while (SystemClock.elapsedRealtime() < end)
                error("Unexpected Arena artwork or shadow for $label: ${sample()}")
            }
            val cost = fireball.cost * 1000
            publish(cost, false)
            val (fullChroma, restRed) = awaitSample("affordable") { it.first > 20 }
            assertNull("Cached artwork exposed a separate card title to TalkBack",
                find(requireNotNull(automation.rootInActiveWindow)) { it.contentDescription == fireball.name })
            publish(cost - 2, true)
            awaitSample("below cost with matching weakness") { (chroma, edgeRed) ->
                chroma < fullChroma * .5 && edgeRed > restRed + 8
            }
            publish(cost, false)
            awaitSample("refilled with weakness gone") { (chroma, edgeRed) ->
                kotlin.math.abs(chroma - fullChroma) < 3 && kotlin.math.abs(edgeRed - restRed) < 3
            }
        } finally {
            instrumentation.runOnMainSync {
                CocosReplayBridge.stopLive(driver)
                activity.finish()
            }
            automation.serviceInfo = automation.serviceInfo.apply { flags = initialFlags }
        }
    }
}
