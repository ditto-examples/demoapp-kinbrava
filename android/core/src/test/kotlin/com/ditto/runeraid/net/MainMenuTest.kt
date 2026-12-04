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
        assertEquals(listOf("DEMO", "RAID W/HOST", "ARENA PVP", "LEADERBOARDS", "SETTINGS", "PRESENCE VIEWER"),
            MainMenu.Item.entries.map { it.title })
        assertEquals(listOf("menu_demo", "mode_raid", "mode_arena", "menu_leaderboards", "cog", "presence"),
            MainMenu.Item.entries.map { it.icon })
        assertEquals(listOf(MainMenu.Item.DEMO), MainMenu.Item.entries.filter { !it.opens })
    }

    @Test fun headers() {
        assertNull(Screen.MENU.header)
        assertEquals("RAID · WITH A HOST", Screen.RAID.header)
        assertEquals("ARENA PVP · NO HOST", Screen.ARENA.header)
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
    }

    @Test fun backOnlyFromAnIdleLobby() {
        assertFalse(MainMenu.canGoBack(Screen.MENU, seated = false, inMatch = false))
        assertTrue(MainMenu.canGoBack(Screen.RAID, seated = false, inMatch = false))
        assertFalse(MainMenu.canGoBack(Screen.RAID, seated = true, inMatch = false))
        assertTrue(MainMenu.canGoBack(Screen.ARENA, seated = false, inMatch = false))
        assertFalse(MainMenu.canGoBack(Screen.ARENA, seated = false, inMatch = true))
    }
}
