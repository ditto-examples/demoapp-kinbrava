package com.ditto.runeraid.net

/**
 * The call alert (phase 5, Decision 9): when YOU'RE UP appears for a match, the phone vibrates once and plays the
 * notification sound ([TournamentClient], through the app's `onCallAlert`), never twice for the same match: a REPLAY calls
 * the same match again and is not alerted. The key is the caller's (the tournament and match ids together, so a new
 * tournament's "r1m0" alerts again). Swift twin: RRFormat `Tourney.CallAlert`.
 */
object TourneyCallAlert {
    /** True only for a non-null [upMatchId] different from [lastAlerted]. */
    fun shouldAlert(lastAlerted: String?, upMatchId: String?): Boolean = upMatchId != null && upMatchId != lastAlerted
}
