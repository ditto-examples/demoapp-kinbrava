package com.ditto.runeraid.cocos

import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.ditto.runeraid.net.MainMenu
import com.ditto.runeraid.net.TournamentUiState
import com.ditto.runeraid.tournament.EntryState
import com.ditto.runeraid.tournament.LobbyItem
import com.ditto.runeraid.tournament.PhoneStatus
import com.ditto.runeraid.tournament.Registration
import com.ditto.runeraid.tournament.TeamState
import com.ditto.runeraid.tournament.TourneyFormat
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Task 3 on a device: the Main screen's TOURNAMENT, the lobby's REGISTER, the TEAM CODE dialog (keys filtered by the
 * shared rule, Enter presses JOIN A TEAM once) and Back, through TalkBack's tree (SceneAccessibility). The lobby's blocks
 * are the pure builder's for a fake 1v1 and 2v2 state, so the run needs no host; taps are read where C++ reports them.
 */
class TournamentLobbyAccessibilityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation
    private val x = Registration.phoneText

    private fun find(node: AccessibilityNodeInfo, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (predicate(node) && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) node.getChild(i)?.let { find(it, predicate) }?.let { return it }
        return null
    }

    private fun waitFor(description: String, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val start = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - start < 10_000) {
            automation.windows.forEach { w -> w.root?.let { find(it, predicate) }?.let { return it } }
            automation.rootInActiveWindow?.let { find(it, predicate) }?.let { return it }
            SystemClock.sleep(100)
        }
        throw AssertionError("Timed out waiting for $description")
    }

    private fun waitUntil(description: String, check: () -> Boolean) {
        val start = SystemClock.elapsedRealtime()
        while (!check()) {
            if (SystemClock.elapsedRealtime() - start > 10_000) throw AssertionError("Timed out waiting for $description")
            SystemClock.sleep(100)
        }
    }

    private fun lobbyPage(format: TourneyFormat, status: PhoneStatus, typed: String = ""): String {
        val item = LobbyItem("t-test", format, "PVP TOURNAMENT", "Table 4 · Lab", "1 registered · 1 more fills a bracket of 2",
            joinable = true, mine = false, createdAtMs = 1)
        val state = TournamentUiState(lobby = listOf(item), selectedId = item.tournamentId, status = status, online = true)
        val blocks = CocosTournamentScreen.page(state, hasHero = true, typed = typed)
        return JSONObject().put("page", TOURNAMENT_PAGE).put("title", MainMenu.Screen.TOURNAMENT.header)
            .put("rows", JSONArray()).put("device", "TEST").put("tournament", JSONObject(blocks.toString())).toString()
    }

    /** The code dialog's text, read from a fresh tree each time (a held node's text went stale). */
    private fun fieldText(): String? = automation.rootInActiveWindow?.let { r -> find(r) { it.isEditable } }?.text?.toString()

    private fun show(json: String) = instrumentation.runOnMainSync { CocosReplayBridge.publishPage(json) }

    @Test
    fun menuTournamentRegisterTeamCodeDialogAndBack() {
        val context = instrumentation.targetContext
        val picks = CopyOnWriteArrayList<String>()
        // Every pick of the run (picks is cleared before Enter; this one never is).
        val everyPick = CopyOnWriteArrayList<String>()
        CocosReplayBridge.onPick = { picks += it; everyPick += it }
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("splash", false)) as MainActivity
        fun click(node: AccessibilityNodeInfo) = assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        try {
            click(waitFor("TOURNAMENT on the Main screen") { it.contentDescription == MainMenu.Item.TOURNAMENT.title })
            waitFor("the lobby header") { it.contentDescription == MainMenu.Screen.TOURNAMENT.header }
            // The real lobby once Ditto is up (its heading): from then on nothing republishes it while no host is near,
            // so the test's blocks stay on screen.
            waitFor("the real lobby online") { it.contentDescription == x.heading }
            SystemClock.sleep(1_000)

            // 1v1: REGISTER is a button and reaches the navigation with its key.
            show(lobbyPage(TourneyFormat.ONE_V_ONE, PhoneStatus(EntryState.NOT_REGISTERED, TeamState.NONE, "Not registered yet.",
                null, "", canRegister = true, canWithdraw = false, canLeaveTeam = false)))
            waitFor("the heading") { it.contentDescription == x.heading }
            waitFor("the card") { it.contentDescription?.startsWith("PVP TOURNAMENT, Table 4") == true && it.isSelected }
            val register = waitFor("REGISTER") { it.contentDescription == x.registerTitle }
            assertTrue(register.isEnabled)
            click(register)
            waitUntil("REGISTER picked") { "tourney/register" in picks }

            // 2v2: the TEAM CODE field opens the code dialog; "kh!a t" reads KHAT; Enter presses JOIN A TEAM once.
            show(lobbyPage(TourneyFormat.TWO_V_TWO, PhoneStatus(EntryState.NOT_REGISTERED, TeamState.NONE, "Not registered yet.",
                null, "", canRegister = false, canWithdraw = false, canLeaveTeam = false, canPickTeam = true, canPlaySolo = true,
                canCreateTeam = true)))
            waitFor("CREATE A TEAM") { it.contentDescription == x.createTeamTitle && it.isEnabled }
            waitFor("JOIN A TEAM, greyed until a code is typed") { it.contentDescription == x.joinTeamTitle && !it.isEnabled }
            click(waitFor("the TEAM CODE field") { it.contentDescription == x.codeAccessibility })
            val input = waitFor("the code dialog") { it.isEditable }
            // Keys sent before the dialog's window has input focus are all dropped (none land): type again then.
            for (attempt in 1..5) {
                instrumentation.waitForIdleSync()
                SystemClock.sleep(700)
                instrumentation.sendStringSync("kh!a t")
                SystemClock.sleep(500)
                if (!fieldText().isNullOrEmpty()) break
            }
            var seen: String? = null
            try {
                waitUntil("the filtered code") { seen = fieldText(); seen == "KHAT" }
            } catch (e: AssertionError) {
                automation.takeScreenshot()?.let { shot ->
                    java.io.File(instrumentation.targetContext.filesDir.apply { mkdirs() }, "team-code-failure.png").outputStream()
                        .use { shot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                }
                throw AssertionError("the code field shows \"$seen\", not KHAT", e)
            }
            picks.clear()
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
            waitUntil("JOIN A TEAM picked") { "tourney/join" in picks }
            SystemClock.sleep(500)
            assertEquals("JOIN A TEAM pressed once", 1, picks.count { it == "tourney/join" })
            waitUntil("the dialog closed") {
                automation.rootInActiveWindow?.let { r -> find(r) { it.text?.toString().equals("Cancel", ignoreCase = true) } } == null
            }

            // Back: the Main screen again.
            instrumentation.runOnMainSync { assertTrue(CocosReplayBridge.handleBackPressed()) }
            waitFor("the Main screen") { it.contentDescription == MainMenu.Item.TOURNAMENT.title }
            assertFalse("never went to the Arena's CREATE", "create" in everyPick)
        } finally {
            CocosReplayBridge.onPick = null
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
