package com.ditto.runeraid.net

import com.ditto.runeraid.net.TeamCodeKey.Action
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The TEAM CODE field's action key presses JOIN A TEAM exactly when the button is enabled, else closes the keyboard. */
class TeamCodeKeyTest {
    @Test fun joinsWhenTheButtonIsEnabled() {
        assertTrue(TeamCodeKey.canJoin(canPickTeam = true, hasHero = true, writing = false, typed = "KHAT"))
        assertEquals(Action.JOIN, TeamCodeKey.action(canPickTeam = true, hasHero = true, writing = false, typed = "KHAT"))
        // A short code still goes to the shared rule, which says "A team code is 4 letters." (as the button does).
        assertEquals(Action.JOIN, TeamCodeKey.action(canPickTeam = true, hasHero = true, writing = false, typed = "KH"))
    }

    @Test fun onlyClosesTheKeyboardOtherwise() {
        assertEquals(Action.CLOSE_KEYBOARD, TeamCodeKey.action(canPickTeam = true, hasHero = true, writing = false, typed = ""))
        assertEquals(Action.CLOSE_KEYBOARD, TeamCodeKey.action(canPickTeam = true, hasHero = true, writing = true, typed = "KHAT"))
        assertEquals(Action.CLOSE_KEYBOARD, TeamCodeKey.action(canPickTeam = true, hasHero = false, writing = false, typed = "KHAT"))
        assertEquals(Action.CLOSE_KEYBOARD, TeamCodeKey.action(canPickTeam = false, hasHero = true, writing = false, typed = "KHAT"))
        assertFalse(TeamCodeKey.canJoin(canPickTeam = false, hasHero = true, writing = false, typed = "KHAT"))
    }
}
