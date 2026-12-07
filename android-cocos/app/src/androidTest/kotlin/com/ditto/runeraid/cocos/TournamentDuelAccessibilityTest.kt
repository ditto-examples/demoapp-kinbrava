package com.ditto.runeraid.cocos

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.ditto.runeraid.net.ArenaStage
import com.ditto.runeraid.net.DuelHero
import com.ditto.runeraid.net.DuelTeams
import com.ditto.runeraid.net.MainMenu
import com.ditto.runeraid.rules.ArenaHeroView
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.tournament.Registration
import com.ditto.runeraid.tournament.TeamDuel
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Task 7 (Decision 7) on a device, through TalkBack's tree (SceneAccessibility): each 2v2 hero offers one custom action per
 * card that may land on it ("Cast {card} on {name}", shared `TeamDuel.castOn`), which casts at that hero's slot; the
 * watched winner line and the booth's correction are polite live regions that announce once, while a hit line is not.
 */
class TournamentDuelAccessibilityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation
    private val two = Balance.default.forTwoVTwo()
    private val stage = ArenaStage.forOverride("lava_bridge")!!

    private fun find(node: AccessibilityNodeInfo, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (predicate(node) && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) node.getChild(i)?.let { find(it, predicate) }?.let { return it }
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

    private fun startActivity(): MainActivity = instrumentation.startActivitySync(
        Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("splash", false)) as MainActivity

    private fun hero(slot: Int, name: String, cls: String, portrait: Int, isMe: Boolean = false) = DuelHero(slot, name, cls,
        portrait, hp = 300, maxHp = 400, hasPower = isMe, weakness = Element.FIRE, glowing = false, knockedOut = false,
        shielded = false, reflecting = false, poisoned = false, marked = false, guarded = false, isMe = isMe)

    private val teams = DuelTeams(
        opponents = listOf(hero(2, "Tess", "rogue", 4), hero(3, "Gorin", "warrior", 6)),
        party = listOf(hero(1, "Mara", "cleric", 9), hero(0, "Vex", "mage", 7, isMe = true)),
        opponentTeam = "Tess & Gorin", partyTeam = "Vex & Mara", aims = emptyList(),
    )
    private val hand = listOf("cleave", "guard_ally", "shield_wall", "heal")

    private val allTargets = mapOf(
        2 to listOf("cleave"), 3 to listOf("cleave"), 1 to listOf("guard_ally", "heal"), 0 to listOf("shield_wall", "heal"),
    )

    private fun duel(spectating: Boolean = false, watchLine: String? = null, announce: String? = null,
                     hand: List<String> = this.hand, targets: Map<Int, List<String>> = allTargets) = CocosReplayState(
        phase = CocosReplayPhase.LIVE, elapsedMs = 0, countdownSeconds = 0,
        local = ArenaHeroView(300, 400, 10_000, if (spectating) emptyList() else hand.map { two.card(it).wireId },
            Element.FIRE, glowing = false, knockedOut = false),
        opponent = ArenaHeroView(300, 400, 0, emptyList(), Element.FIRE, glowing = false, knockedOut = false),
        id = "tournament", stage = CocosArenaStage(stage.id, stage.name),
        localSide = CocosArenaSideConfig("Vex", "mage", 7), opponentSide = CocosArenaSideConfig("Tess", "rogue", 4),
        header = MainMenu.Screen.TOURNAMENT.header.orEmpty(), interactive = !spectating, tournament = true,
        live = watchLine == null || announce == null, spectating = spectating, clockSeconds = 90,
        powerMilli = if (spectating) null else 10_000, watchLine = watchLine, teams = teams,
        targetCards = if (spectating) emptyMap() else targets,
        announce = announce,
    )

    private class Driver(override val balance: Balance) : CocosArenaDriver {
        val casts = LinkedBlockingQueue<Pair<String, Int>>()
        override val returnPage: String get() = TOURNAMENT_PAGE
        override fun cast(cardId: String) { casts.add(cardId to -1) }
        override fun castAt(cardId: String, slot: Int) { casts.add(cardId to slot) }
        override fun aim(cardId: String, progress: Float) {}
        override fun endAim() {}
        override fun leave() {}
    }

    private fun labels(node: AccessibilityNodeInfo) = node.actionList.filter { it.label != null }.map { it.label.toString() }

    @Test
    fun twoVTwoHeroesOfferACastActionPerPlayableCard() {
        val activity = startActivity()
        val driver = Driver(two)
        try {
            waitFor("player menu") { it.contentDescription == "RAID W/HOST" }
            instrumentation.runOnMainSync {
                CocosReplayBridge.closeNavigation()
                CocosReplayBridge.startLive(driver)
                CocosReplayBridge.publishLiveState(duel())
            }
            fun name(id: String) = two.card(id).name
            val tess = waitFor("Tess's card with its actions") {
                it.contentDescription?.startsWith("Tess") == true && labels(it).isNotEmpty()
            }
            assertEquals(listOf(TeamDuel.castOn(name("cleave"), "Tess")), labels(tess))
            val mara = waitFor("Mara's card with its actions") {
                it.contentDescription?.startsWith("Mara") == true && labels(it).isNotEmpty()
            }
            assertEquals(listOf(TeamDuel.castOn(name("guard_ally"), "Mara"), TeamDuel.castOn(name("heal"), "Mara")), labels(mara))
            val me = waitFor("my card with its actions") {
                it.contentDescription?.startsWith("Vex") == true && labels(it).isNotEmpty()
            }
            assertEquals(listOf(TeamDuel.castOn(name("shield_wall"), "Vex"), TeamDuel.castOn(name("heal"), "Vex")), labels(me))
            assertTrue("each hero card is read once, with its HP: ${tess.contentDescription}",
                tess.contentDescription.toString().matches(Regex("Tess, Rogue, 300 / 400 HP, .*")))

            // A custom action casts at that hero's slot, as a drop there does.
            val heal = mara.actionList.first { it.label?.toString() == TeamDuel.castOn(name("heal"), "Mara") }
            assertTrue(mara.performAction(heal.id))
            assertEquals("heal" to 1, driver.casts.poll(5, TimeUnit.SECONDS))
            val gorin = waitFor("Gorin's card") { it.contentDescription?.startsWith("Gorin") == true && labels(it).isNotEmpty() }
            assertTrue(gorin.performAction(gorin.actionList.first { it.label?.toString() == TeamDuel.castOn(name("cleave"), "Gorin") }.id))
            assertEquals("cleave" to 3, driver.casts.poll(5, TimeUnit.SECONDS))

            // Watching: no hand, so no actions on any hero.
            instrumentation.runOnMainSync { CocosReplayBridge.publishLiveState(duel(spectating = true, watchLine = "Tess casts Cleave")) }
            waitFor("watched hit line") { it.contentDescription == "Tess casts Cleave" }
            assertTrue(automation.rootInActiveWindow?.let { r -> find(r) { labels(it).any { l -> l.startsWith("Cast ") } } } == null)
        } finally {
            instrumentation.runOnMainSync {
                CocosReplayBridge.stopLive(driver)
                activity.finish()
            }
        }
    }

    /**
     * Fix round 1: a custom action casts the card it named. TalkBack holds the action list it read; the hand can change
     * before the person picks one (a cast, a draw, a knocked-out partner). The action must then cast that card or nothing,
     * never whatever card now sits in its position.
     */
    @Test
    fun aCustomActionCastsTheCardItNamedAfterTheHandChanges() {
        val activity = startActivity()
        val driver = Driver(two)
        fun name(id: String) = two.card(id).name
        fun mara() = waitFor("Mara's card with its actions") { it.contentDescription?.startsWith("Mara") == true && labels(it).isNotEmpty() }
        fun id(node: AccessibilityNodeInfo, card: String) =
            node.actionList.first { it.label?.toString() == TeamDuel.castOn(name(card), "Mara") }.id
        try {
            waitFor("player menu") { it.contentDescription == "RAID W/HOST" }
            instrumentation.runOnMainSync {
                CocosReplayBridge.closeNavigation()
                CocosReplayBridge.startLive(driver)
                CocosReplayBridge.publishLiveState(duel())
            }
            val read = mara()
            assertEquals(listOf(TeamDuel.castOn(name("guard_ally"), "Mara"), TeamDuel.castOn(name("heal"), "Mara")), labels(read))
            val guardAlly = id(read, "guard_ally")
            val heal = id(read, "heal")
            // Guard Ally leaves the hand (cast, say): Heal moves to the first position.
            instrumentation.runOnMainSync {
                CocosReplayBridge.publishLiveState(duel(hand = listOf("cleave", "shield_wall", "heal"),
                    targets = mapOf(2 to listOf("cleave"), 3 to listOf("cleave"), 1 to listOf("heal"), 0 to listOf("shield_wall", "heal"))))
            }
            val now = waitFor("Mara with Heal only") {
                it.contentDescription?.startsWith("Mara") == true && labels(it) == listOf(TeamDuel.castOn(name("heal"), "Mara"))
            }
            // The Guard Ally action TalkBack had read casts nothing (it is gone), never Heal.
            now.performAction(guardAlly)
            assertNull("a stale action cast another card", driver.casts.poll(1_500, TimeUnit.MILLISECONDS))
            // The hand comes back in another order: each action still casts its own card.
            instrumentation.runOnMainSync {
                CocosReplayBridge.publishLiveState(duel(hand = listOf("heal", "cleave", "shield_wall", "guard_ally"),
                    targets = mapOf(2 to listOf("cleave"), 3 to listOf("cleave"), 1 to listOf("heal", "guard_ally"), 0 to listOf("heal", "shield_wall"))))
            }
            val again = waitFor("Mara with Heal then Guard Ally") {
                it.contentDescription?.startsWith("Mara") == true &&
                    labels(it) == listOf(TeamDuel.castOn(name("heal"), "Mara"), TeamDuel.castOn(name("guard_ally"), "Mara"))
            }
            assertTrue(again.performAction(heal))
            assertEquals("heal" to 1, driver.casts.poll(5, TimeUnit.SECONDS))
            assertTrue(again.performAction(id(again, "guard_ally")))
            assertEquals("guard_ally" to 1, driver.casts.poll(5, TimeUnit.SECONDS))
        } finally {
            instrumentation.runOnMainSync {
                CocosReplayBridge.stopLive(driver)
                activity.finish()
            }
        }
    }

    @Test
    fun winnerLineAndCorrectionAreAnnouncedPolitely() {
        val events = CopyOnWriteArrayList<Pair<String, Int>>()
        automation.setOnAccessibilityEventListener { e ->
            if (e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
                val live = e.source?.liveRegion ?: View.ACCESSIBILITY_LIVE_REGION_NONE
                e.contentDescription?.toString()?.let { events += it to live }
            }
        }
        val activity = startActivity()
        val driver = Driver(two)
        try {
            waitFor("player menu") { it.contentDescription == "RAID W/HOST" }
            instrumentation.runOnMainSync {
                CocosReplayBridge.closeNavigation()
                CocosReplayBridge.startLive(driver)
                CocosReplayBridge.publishLiveState(duel(spectating = true, watchLine = "Tess casts Cleave"))
            }
            val hit = waitFor("watched hit line") { it.contentDescription == "Tess casts Cleave" }
            assertEquals("a hit line is not announced", View.ACCESSIBILITY_LIVE_REGION_NONE, hit.liveRegion)
            val winner = Registration.phoneText.teamWins.replace("{team}", "Vex & Mara")
            instrumentation.runOnMainSync {
                CocosReplayBridge.publishLiveState(duel(spectating = true, watchLine = winner, announce = winner))
            }
            val line = waitFor("winner line") { it.contentDescription == winner }
            assertEquals("the winner line is a polite live region", View.ACCESSIBILITY_LIVE_REGION_POLITE, line.liveRegion)
            waitUntil("the winner line's live-region event") { events.any { it == winner to View.ACCESSIBILITY_LIVE_REGION_POLITE } }
            // A later revision with the same winner line does not announce it again.
            val before = events.count { it.first == winner }
            instrumentation.runOnMainSync {
                CocosReplayBridge.publishLiveState(duel(spectating = true, watchLine = winner, announce = winner).copy(clockSeconds = 0))
            }
            SystemClock.sleep(1_000)
            assertEquals("announced once", before, events.count { it.first == winner })

            instrumentation.runOnMainSync { CocosReplayBridge.stopLive(driver) }
            val correction = Registration.phoneText.resultChanged.replace("{a}", "Tess").replace("{b}", "Vex")
            val blocks = JSONArray()
                .put(JSONObject().put("kind", "line").put("text", "Round 1").put("color", "muted").put("style", "caption"))
                .put(JSONObject().put("kind", "line").put("text", correction).put("color", "warn").put("style", "callout")
                    .put("announce", true))
            val page = JSONObject().put("page", TOURNAMENT_PAGE).put("title", MainMenu.Screen.TOURNAMENT.header)
                .put("rows", JSONArray()).put("device", "TEST").put("tournament", JSONObject().put("blocks", blocks))
            instrumentation.runOnMainSync { CocosReplayBridge.publishPage(page.toString()) }
            val booth = waitFor("booth correction") { it.contentDescription == correction }
            assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, booth.liveRegion)
            assertEquals(View.ACCESSIBILITY_LIVE_REGION_NONE,
                waitFor("plain line") { it.contentDescription == "Round 1" }.liveRegion)
            waitUntil("the correction's live-region event") { events.any { it == correction to View.ACCESSIBILITY_LIVE_REGION_POLITE } }
            assertFalse(events.any { it.first == "Round 1" && it.second != View.ACCESSIBILITY_LIVE_REGION_NONE })
            // Announced once: the page published again with the same correction adds no live-region event.
            val announced = events.count { it.first == correction }
            instrumentation.runOnMainSync { CocosReplayBridge.publishPage(page.toString()) }
            SystemClock.sleep(1_000)
            assertEquals(announced, events.count { it.first == correction })
        } finally {
            automation.setOnAccessibilityEventListener(null)
            instrumentation.runOnMainSync {
                CocosReplayBridge.stopLive(driver)
                activity.finish()
            }
        }
    }

    private fun waitUntil(description: String, check: () -> Boolean) {
        val start = SystemClock.elapsedRealtime()
        while (!check()) {
            if (SystemClock.elapsedRealtime() - start > 10_000) throw AssertionError("Timed out waiting for $description")
            SystemClock.sleep(100)
        }
    }
}
