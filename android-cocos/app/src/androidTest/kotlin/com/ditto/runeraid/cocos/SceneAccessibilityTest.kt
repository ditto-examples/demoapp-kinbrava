package com.ditto.runeraid.cocos

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.ditto.runeraid.replay.ArenaReplayEngine
import com.ditto.runeraid.rules.Balance
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class SceneAccessibilityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation

    private fun waitFor(description: String, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (predicate(node) && node.isVisibleToUser) return node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { find(it) }?.let { return it }
            }
            return null
        }
        val start = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - start < 10_000) {
            automation.rootInActiveWindow?.let(::find)?.let { return it }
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

            assertTrue(waitFor("Raid back button") { it.contentDescription == "Back" }
                .performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue(waitFor("restored menu") { it.contentDescription == "RAID W/HOST" }.isClickable)
        } finally {
            instrumentation.runOnMainSync { activity?.finish() }
            automation.serviceInfo = automation.serviceInfo.apply { flags = initialFlags }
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
                CocosReplayBridge.closeNavigation()
                CocosReplayBridge.startLive(driver)
                CocosReplayBridge.publishLiveState(fight)
            }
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
        } finally {
            instrumentation.runOnMainSync {
                CocosReplayBridge.stopLive(driver)
                activity.finish()
            }
            automation.serviceInfo = automation.serviceInfo.apply { flags = initialFlags }
        }
    }
}
