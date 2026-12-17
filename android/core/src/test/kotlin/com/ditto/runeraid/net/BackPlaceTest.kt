package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The standard back button's words (2026-12-17): "‹ MENU" and "Back to the menu"; never CLOSE. Swift `BackPlaceTests`. */
class BackPlaceTest {
    @Test fun wordsAndLabels() {
        assertEquals("MENU", BackPlace.MENU.title)
        assertEquals("Back to the menu", BackPlace.MENU.spoken)
        assertEquals("Back to the raid", BackPlace.RAID.spoken)
        assertEquals("TOURNAMENT", BackPlace.TOURNAMENT.title)
        assertEquals("Back to the lobby", BackPlace.LOBBY.spoken)
        assertEquals("Back to the settings", BackPlace.SETTINGS.spoken)
        assertTrue(BackPlace.entries.all { it.title != "CLOSE" && it.spoken.startsWith("Back to the ") })
    }

    @Test fun thePhoneNamesWhereItReturns() {
        assertEquals(BackPlace.MENU, BackPlace.phone(menu = true, inRoom = false))
        assertEquals(BackPlace.LOBBY, BackPlace.phone(menu = false, inRoom = false))
        assertEquals(BackPlace.GAME, BackPlace.phone(menu = false, inRoom = true))
    }
}
