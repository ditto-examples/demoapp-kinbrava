package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.BackPlace
import com.ditto.runeraid.net.StatsRecords
import com.ditto.runeraid.net.TournamentUiState
import com.ditto.runeraid.net.TourneyMatchStep
import com.ditto.runeraid.net.TourneyMatchView
import org.json.JSONObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The standard back button (2026-12-17): every page leaves with "‹ <where it goes>", never a CLOSE. */
class CocosBackTest {
    private fun JSONObject.word() = getString("word")
    private fun JSONObject.shown() = getBoolean("shown")

    @Test fun classGuideReturnsToTheTutorialBeforeTheMainMenu() {
        val guide = CocosBack.Returns(backToTutorial = true)
        assertEquals("TUTORIAL", CocosBack.target("TUTORIAL", guide))
        val back = CocosBack.forPage("TUTORIAL", guide)
        assertEquals("TUTORIAL", back.word())
        assertEquals("Back to the tutorial", back.getString("spoken"))
        assertEquals("MENU", CocosBack.target("TUTORIAL", CocosBack.Returns()))
    }

    @Test fun theWordNamesWhereBackGoes() {
        assertEquals(BackPlace.MENU, CocosBack.place("MENU"))
        assertEquals(BackPlace.SETTINGS, CocosBack.place("SETTINGS"))
        assertEquals(BackPlace.LOBBY, CocosBack.place("RAID"))
        assertEquals(BackPlace.GAME, CocosBack.place("RAID", raidInRoom = true))
        assertEquals(BackPlace.LOBBY, CocosBack.place("ARENA"))
        assertEquals(BackPlace.GAME, CocosBack.place("ARENA", overMatch = true))
        assertEquals(BackPlace.LOBBY, CocosBack.place(TOURNAMENT_PAGE))
        assertEquals(BackPlace.GAME, CocosBack.place(TOURNAMENT_PAGE, overMatch = true))
        val json = CocosBack.json(BackPlace.SETTINGS)
        assertEquals("SETTINGS", json.word())
        assertEquals("Back to the settings", json.getString("spoken"))
        assertTrue(json.shown())
        assertEquals("Stop watching, back to the tournament", CocosBack.watchingSpoken("Stop watching"))
    }

    /** PlayerNavigation's `backJson` for each page it draws a back button on (`CocosBack.forPage`). */
    @Test fun everyPageNamesItsReturnAndHidesABlockedBack() {
        val fromMenu = CocosBack.Returns()
        // The lobbies and the rows page go back to the Main screen.
        for (page in listOf("RAID", "ARENA")) {
            val back = CocosBack.forPage(page, fromMenu)
            assertEquals("MENU", back.word(), page)
            assertEquals("Back to the menu", back.getString("spoken"))
            assertTrue(back.shown(), page)
        }
        // The Raid page while the table is connected ("Reconnecting…"): Back is blocked, so no button (LEAVE is the way).
        assertFalse(CocosBack.forPage("RAID", fromMenu, raidConnected = true).shown())
        assertTrue(CocosBack.blocked("RAID", raidConnected = true))
        assertFalse(CocosBack.blocked("ARENA", raidConnected = true))
        assertFalse(CocosBack.blocked("SETTINGS", raidConnected = true))
        // The spellbook goes back to its lobby, or the Main screen after CLEAR PLAYERS.
        assertEquals("LOBBY", CocosBack.forPage("HERO", CocosBack.Returns(lobby = "ARENA")).word())
        assertEquals("MENU", CocosBack.forPage("HERO", CocosBack.Returns(lobby = "MENU")).word())
        // SETTINGS: the menu, a lobby, the Raid room, or the match under it.
        assertEquals("MENU", CocosBack.forPage("SETTINGS", fromMenu).word())
        assertEquals("LOBBY", CocosBack.forPage("SETTINGS", CocosBack.Returns(overlay = "ARENA")).word())
        assertEquals("GAME", CocosBack.forPage("SETTINGS", CocosBack.Returns(overlay = "ARENA"), overMatch = true).word())
        assertEquals("GAME", CocosBack.forPage("SETTINGS", CocosBack.Returns(overlay = TOURNAMENT_PAGE), overMatch = true).word())
        assertEquals("LOBBY", CocosBack.forPage("SETTINGS", CocosBack.Returns(overlay = "RAID"), raidConnected = true).word())
        assertEquals("GAME", CocosBack.forPage("SETTINGS", CocosBack.Returns(overlay = "RAID"), raidConnected = true,
            raidInRoom = true).word())
        assertTrue(CocosBack.forPage("SETTINGS", CocosBack.Returns(overlay = "RAID"), raidConnected = true).shown())
        // MY CODES and LEADERBOARD: the menu, or SETTINGS when opened from it.
        for (page in listOf("CODES", "LEADERBOARDS")) {
            assertEquals("MENU", CocosBack.forPage(page, fromMenu).word())
            assertEquals("SETTINGS", CocosBack.forPage(page, CocosBack.Returns(board = "SETTINGS")).word())
        }
        // The mesh graph: the menu, SETTINGS, or the Raid page it was opened from.
        assertEquals("MENU", CocosBack.forPage("PRESENCE", fromMenu).word())
        assertEquals("SETTINGS", CocosBack.forPage("PRESENCE", CocosBack.Returns(presence = "SETTINGS")).word())
        assertEquals("GAME", CocosBack.forPage("PRESENCE", CocosBack.Returns(presence = "RAID"), raidConnected = true,
            raidInRoom = true).word())
        // overMatch only matters under SETTINGS.
        assertEquals("LOBBY", CocosBack.forPage("HERO", CocosBack.Returns(lobby = "ARENA"), overMatch = true).word())
        // Back and the button agree: target is the one rule (PlayerNavigation.back uses it).
        assertEquals("SETTINGS", CocosBack.target("CODES", CocosBack.Returns(board = "SETTINGS")))
        assertEquals("MENU", CocosBack.target(TOURNAMENT_PAGE, CocosBack.Returns(board = "SETTINGS")))
    }

    @Test fun theMeshPageCarriesItsBackButton() {
        val page = JSONObject(CocosMeshScreen().page("1234", reduced = false, back = CocosBack.json(BackPlace.SETTINGS)))
        assertEquals("SETTINGS", page.getJSONObject("back").word())
        assertEquals("MENU", JSONObject(CocosMeshScreen().page("1234", reduced = false)).getJSONObject("back").word())
    }

    private val dismissWords = Regex("\"(CLOSE|Close|DONE|Done|×)[\" ]|\"× ")

    /**
     * No page JSON the Kotlin builders make, and no C++ page, offers CLOSE, Close, DONE or a bare × to leave a screen.
     * SETTINGS' JSON needs the running app (PlayerNavigation.settingsPage), so its builder's source is read instead.
     * The one allowed "Close" is the mesh graph's peer card ×, which closes a card inside the screen.
     */
    @Test fun noPageReadsClose() {
        val watching = TourneyMatchView(running = true, step = TourneyMatchStep.WatchFull, watching = true)
        val pages = listOf(
            CocosMeshScreen().page("1234", reduced = false),
            leaderboardPage(StatsRecords(), "EXPO", allTime = false),
            myCodesPage(null, emptyList(), StatsRecords(), null),
            CocosTournamentScreen.page(TournamentUiState(online = true), true, "").toString(),
            CocosTournamentScreen.page(TournamentUiState(online = true), true, "", match = watching).toString(),
        )
        for (page in pages) assertFalse(dismissWords.containsMatchIn(page), page)
        val kotlin = File("src/main/kotlin/com/ditto/runeraid/cocos").listFiles { f -> f.extension == "kt" }!!
        val cpp = File("src/main/cpp").listFiles { f -> f.extension == "cpp" || f.extension == "h" }!!
        assertTrue(kotlin.any { it.name == "PlayerNavigation.kt" } && cpp.any { it.name == "PlayerPage.cpp" })
        for (file in kotlin + cpp) {
            val text = file.readText().replace("\"Close peer details\"", "")
            assertFalse(dismissWords.containsMatchIn(text), "${file.name} has a dismiss word: " +
                dismissWords.find(text)?.value)
            for (old in listOf("×  CLOSE", "CLOSE THE BOOK", "‹  BACK", "\"Close mesh graph\""))
                assertFalse(old in text, "${file.name} still has $old")
        }
    }

    /** The system Back plays `ui.back` only when it went somewhere; a blocked Back is swallowed silently (Swift blocks it). */
    @Test fun aBlockedSystemBackIsSilent() {
        val leave = CocosTournamentBack.Nav.LEAVE
        assertEquals(CocosBack.Press.NONE, CocosBack.press("MENU", leave, raidConnected = false))
        assertEquals(CocosBack.Press.BLOCKED, CocosBack.press(TOURNAMENT_PAGE, CocosTournamentBack.Nav.STAY, false))
        assertEquals(CocosBack.Press.BLOCKED, CocosBack.press("RAID", leave, raidConnected = true))
        assertEquals(CocosBack.Press.MOVED, CocosBack.press(TOURNAMENT_PAGE, CocosTournamentBack.Nav.PUBLISH_AND_STAY, false))
        assertEquals(CocosBack.Press.MOVED, CocosBack.press("RAID", leave, raidConnected = false))
        assertEquals(CocosBack.Press.MOVED, CocosBack.press("SETTINGS", leave, raidConnected = true))

        val cues = mutableListOf<String>()
        assertTrue(CocosBack.systemBack(CocosBack.Press.BLOCKED) { cues += it }) // consumed: the activity stays
        assertEquals(emptyList(), cues)
        assertFalse(CocosBack.systemBack(CocosBack.Press.NONE) { cues += it }) // the system's own Back
        assertEquals(emptyList(), cues)
        assertTrue(CocosBack.systemBack(CocosBack.Press.MOVED) { cues += it })
        assertEquals(listOf("ui.back"), cues)
    }
}
