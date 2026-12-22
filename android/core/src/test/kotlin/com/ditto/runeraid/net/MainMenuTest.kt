package com.ditto.runeraid.net

import com.ditto.runeraid.net.MainMenu.Screen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Main screen's buttons and which top screen shows. Swift twin: `MainMenuTests` in RRFormat (same vectors). */
class MainMenuTest {
    @Test fun buttonsInOrder() {
        assertEquals(listOf("TUTORIAL", "RAID W/HOST", "ARENA PVP", "TOURNAMENT", "LEADERBOARDS", "SETTINGS", "PRESENCE VIEWER"),
            MainMenu.Item.entries.map { it.title })
        assertEquals(listOf("menu_demo", "mode_raid", "mode_arena", "menu_tournament", "menu_leaderboards", "cog", "presence"),
            MainMenu.Item.entries.map { it.icon })
        assertEquals(emptyList<MainMenu.Item>(), MainMenu.Item.entries.filter { !it.opens })
    }

    @Test fun headers() {
        assertNull(Screen.MENU.header)
        assertEquals("RAID · WITH A HOST", Screen.RAID.header)
        assertEquals("ARENA PVP · NO HOST", Screen.ARENA.header)
        assertEquals("PVP TOURNAMENT · WITH A HOST", Screen.TOURNAMENT.header)
    }

    @Test fun theChoiceShowsWhenNothingIsOn() {
        Screen.entries.forEach { assertEquals(it, MainMenu.screen(it, atTable = false, inMatch = false)) }
    }

    @Test fun playInProgressAlwaysShows() {
        assertEquals(Screen.RAID, MainMenu.screen(Screen.MENU, atTable = true, inMatch = false))
        assertEquals(Screen.RAID, MainMenu.screen(Screen.ARENA, atTable = true, inMatch = false))
        assertEquals(Screen.ARENA, MainMenu.screen(Screen.MENU, atTable = false, inMatch = true))
        assertEquals(Screen.ARENA, MainMenu.screen(Screen.RAID, atTable = false, inMatch = true))
        assertEquals(Screen.ARENA, MainMenu.screen(Screen.RAID, atTable = true, inMatch = true)) // a match first
        assertEquals(Screen.RAID, MainMenu.screen(Screen.TOURNAMENT, atTable = true, inMatch = false))
        assertEquals(Screen.ARENA, MainMenu.screen(Screen.TOURNAMENT, atTable = false, inMatch = true))
    }

    @Test fun backOnlyFromAnIdleLobby() {
        assertFalse(MainMenu.canGoBack(Screen.MENU, seated = false, inMatch = false))
        assertTrue(MainMenu.canGoBack(Screen.RAID, seated = false, inMatch = false))
        assertFalse(MainMenu.canGoBack(Screen.RAID, seated = true, inMatch = false))
        assertTrue(MainMenu.canGoBack(Screen.ARENA, seated = false, inMatch = false))
        assertFalse(MainMenu.canGoBack(Screen.ARENA, seated = false, inMatch = true))
        // A registration is a document: leaving the lobby keeps it.
        assertTrue(MainMenu.canGoBack(Screen.TOURNAMENT, seated = false, inMatch = false))
        assertEquals("menu_tournament", MainMenu.Item.TOURNAMENT.icon)
        assertTrue(MainMenu.Item.TOURNAMENT.opens)
    }

    /**
     * Phase 4: no way back while my tournament match counts down or is live (a back gesture while dragging a card would
     * stop the match); while it is only called or ready, and after the result, back works. Swift twin, same vectors.
     */
    @Test fun noBackDuringMyTournamentDuel() {
        assertFalse(MainMenu.canGoBack(Screen.TOURNAMENT, seated = false, inMatch = false, inTourneyDuel = true))
        assertTrue(MainMenu.canGoBack(Screen.TOURNAMENT, seated = false, inMatch = false, inTourneyDuel = false))
        // Only the tournament screen reads it.
        assertTrue(MainMenu.canGoBack(Screen.ARENA, seated = false, inMatch = false, inTourneyDuel = true))
        assertTrue(MainMenu.canGoBack(Screen.RAID, seated = false, inMatch = false, inTourneyDuel = true))
    }
}
