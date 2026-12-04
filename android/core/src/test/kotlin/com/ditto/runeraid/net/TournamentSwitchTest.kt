package com.ditto.runeraid.net

import com.ditto.runeraid.net.TournamentSwitch.Phone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** `--es tourney register|create|solo|join:CODE` on a phone. Swift twin: `TourneySwitchTests` (phone), same vectors. */
class TournamentSwitchTest {
    @Test fun phoneReadsTheFourActionsAndUpperCasesAJoinCode() {
        assertEquals(Phone.Register, TournamentSwitch.phone("register"))
        assertEquals(Phone.Create, TournamentSwitch.phone("create"))
        assertEquals(Phone.Solo, TournamentSwitch.phone("solo"))
        assertEquals(Phone.Join("KHAT"), TournamentSwitch.phone("join:khat"))
        assertEquals(Phone.Join("KHAT"), TournamentSwitch.phone("join:KhAt"))
        // The code itself is checked by the shared rule (Registration.joinCheck), not here.
        assertEquals(Phone.Join("AB CD"), TournamentSwitch.phone("join:ab cd"))
    }

    @Test fun phoneTrimsUnicodeSpacesButNotNewlines() {
        // Swift's CharacterSet.whitespaces: tab and every Unicode space separator (NBSP, em space), never a newline.
        assertEquals(Phone.Join("KHAT"), TournamentSwitch.phone("join:\u00A0\tkhat\u2003"))
        assertEquals(Phone.Join("KHAT\n"), TournamentSwitch.phone("join:khat\n"))
        assertNull(TournamentSwitch.phone("join:\u00A0"))
    }

    @Test fun phoneRejectsAnEmptyCodeAndUnknownWords() {
        assertNull(TournamentSwitch.phone("join:"))
        assertNull(TournamentSwitch.phone("join:   "))
        assertNull(TournamentSwitch.phone("join"))
        assertNull(TournamentSwitch.phone("1v1"))
        assertNull(TournamentSwitch.phone("Register"))
        assertNull(TournamentSwitch.phone(""))
        assertNull(TournamentSwitch.phone(null))
    }
}
