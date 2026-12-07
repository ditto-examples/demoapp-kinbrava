package com.ditto.runeraid.net

import com.ditto.runeraid.tournament.LobbyItem
import com.ditto.runeraid.tournament.PhoneLadder
import com.ditto.runeraid.tournament.PhoneStatus
import com.ditto.runeraid.tournament.PhoneUp
import com.ditto.runeraid.tournament.TourneyStatus

/**
 * What the Tournament screen shows ([TournamentClient.state], android/net; `TournamentClient.UiState` is this type). Here
 * in android/core so the Cocos player's pages (both flavors) can read it without the Ditto shells.
 * online: Ditto has started and the client is attached (the lobby's words show from then on). writing: a write for the
 * selected tournament has not come back yet (REGISTER / WITHDRAW wait).
 */
data class TournamentUiState(
    val lobby: List<LobbyItem> = emptyList(),
    val selectedId: String? = null,
    val status: PhoneStatus? = null,
    val notice: String? = null,
    val online: Boolean = false,
    val writing: Boolean = false,
    /**
     * The selected tournament's ladder once it has started (`Ladder.phone`); null while it is a registration, or when
     * the bracket can't be read whole. While it is set the screen shows the ladder and no registration button.
     */
    val ladder: PhoneLadder? = null,
    /**
     * Phase 5: watching the selected tournament's matches (WATCH), until STOP WATCHING, Back, leaving the screen, my own
     * match being called (then the ladder: one tap to watch again, Decision 2), or the tournament being over.
     */
    val watching: Boolean = false,
    /**
     * Phase 6 (Decision 7): the booth changed my last match in the selected tournament ("The booth changed your last
     * result: {a} beat {b}." / "The booth will replay your last match.", [PhoneLadder.correctionLine]), said once and
     * kept until my next match is up or another tournament shows.
     */
    val correction: String? = null,
) {
    /** The selected tournament's card. */
    val selected: LobbyItem? get() = lobby.firstOrNull { it.tournamentId == selectedId }

    /** Phase 4: this phone's match in the selected tournament is called or live ([PhoneLadder.up]); null otherwise. */
    val up: PhoneUp? get() = ladder?.up

    /** Phase 4: another match of the selected tournament is live ([PhoneLadder.nowLine], "Now playing: …"); null otherwise. */
    val nowLine: String? get() = ladder?.nowLine

    /** The selected tournament has started or is over (its card says so), whether or not its bracket could be read. */
    val started: Boolean get() = selected?.let { it.stage != TourneyStatus.REGISTRATION } ?: false
}
