package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.BackPlace
import com.ditto.runeraid.net.StatsRecords
import org.json.JSONObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The standard back button (2026-12-17): every page leaves with "‹ <where it goes>", never a CLOSE. */
class CocosBackTest {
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
        assertEquals("SETTINGS", json.getString("word"))
        assertEquals("Back to the settings", json.getString("spoken"))
        assertEquals("Stop watching", CocosBack.json(BackPlace.TOURNAMENT, "Stop watching").getString("spoken"))
    }

    @Test fun theMeshPageCarriesItsBackButton() {
        val page = JSONObject(CocosMeshScreen().page("1234", reduced = false, back = CocosBack.json(BackPlace.SETTINGS)))
        assertEquals("SETTINGS", page.getJSONObject("back").getString("word"))
        assertEquals("MENU", JSONObject(CocosMeshScreen().page("1234", reduced = false)).getJSONObject("back").getString("word"))
    }

    /** No page JSON the Kotlin builders make (or C++ draws) offers CLOSE to leave a screen. */
    @Test fun noPageReadsClose() {
        val pages = listOf(
            CocosMeshScreen().page("1234", reduced = false),
            leaderboardPage(StatsRecords(), "EXPO", allTime = false),
            myCodesPage(null, emptyList(), StatsRecords(), null),
        )
        for (page in pages) assertFalse(Regex("\"CLOSE|× ").containsMatchIn(page), page)
        val sources = File("src/main/cpp").listFiles { f -> f.extension == "cpp" || f.extension == "h" }!!
        assertTrue(sources.isNotEmpty())
        for (file in sources) {
            val text = file.readText()
            for (old in listOf("\"CLOSE", "×  CLOSE", "CLOSE THE BOOK", "‹  BACK", "\"Close mesh graph\""))
                assertFalse(old in text, "${file.name} still has $old")
        }
    }
}
