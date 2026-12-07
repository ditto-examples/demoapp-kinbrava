package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The call alert (phase 5, Decision 9): the phone buzzes and sounds once when YOU'RE UP appears for a new match, never
 * twice for the same one (a REPLAY calls the same match again). Swift twin: `TourneyCallTests`, the same four vectors.
 */
class TourneyCallTest {
    @Test fun alertsOnlyForANewMatch() {
        // Nothing is up: no alert.
        assertFalse(TourneyCallAlert.shouldAlert(lastAlerted = null, upMatchId = null))
        // The first call: alert.
        assertTrue(TourneyCallAlert.shouldAlert(lastAlerted = null, upMatchId = "r1m0"))
        // The same match again (a REPLAY, or the document read again): no alert.
        assertFalse(TourneyCallAlert.shouldAlert(lastAlerted = "r1m0", upMatchId = "r1m0"))
        // The next match: alert.
        assertTrue(TourneyCallAlert.shouldAlert(lastAlerted = "r1m0", upMatchId = "r2m0"))
    }
}
