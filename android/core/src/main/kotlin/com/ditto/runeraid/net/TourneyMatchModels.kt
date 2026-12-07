package com.ditto.runeraid.net

import com.ditto.runeraid.tournament.MatchSeat

// The pure models of the phone's tournament match client: no Ditto, no Android. The Ditto-bound shell is
// TourneyMatchClient (android/net), which exposes these as its nested `Step` and `View` type aliases.

/** What the match client needs of its called or live match: where the host is, and who sits where. Swift twin: `TourneyPhoneMatch`. */
data class TourneyPhoneMatch(
    /** The tournament document's `hostPeerKey` (a relaunched host rewrites it). */
    val hostPeerKey: String,
    /** Slot 0 = side A; names are the frozen hero names. */
    val seats: List<MatchSeat>,
    /** Each seat's portrait, by player id (frozen entrants). */
    val portraits: Map<String, Int>,
    /**
     * The team (side) that won once the match is `done` in the document (0 = side A), else null ([Match.winnerTeam]; Task 8
     * Bug 3: the phone shows it when the stream's FINISHED never came).
     */
    val winnerTeam: Int? = null,
    /** Phase 6: the document says the done match was won by a staff FORFEIT (`how: "forfeit"`). */
    val forfeit: Boolean = false,
) {
    /** The document's result ([TourneyResult]), null until the match is done. */
    val result: TourneyResult? get() = winnerTeam?.let { TourneyResult(it, forfeit) }
}

/** Where this phone's match stands, as its screen shows it. Swift twin: RRFormat `TourneyMatchStep`. */
sealed class TourneyMatchStep {
    /** Saying hello to the host, or told this phone has no seat yet (`TourneyWelcome { role: NONE }`). */
    data object Connecting : TourneyMatchStep()
    /** Seated and ready (sent automatically); the host starts the match. */
    data object Ready : TourneyMatchStep()
    data class Countdown(val secondsLeft: Int) : TourneyMatchStep()
    data object Live : TourneyMatchStep()
    /**
     * Phase 6: [forfeit] when a staff FORFEIT decided it (FINISHED `end: FORFEIT`, or the document's `how: "forfeit"`):
     * the screen says "You win: {name} forfeited." / "This match went to {name} by forfeit." (Decision 7).
     */
    data class Finished(val won: Boolean, val forfeit: Boolean = false) : TourneyMatchStep()
    /** A tie: the match is called again and this phone stays ready (the host never re-sends CALLED). */
    data object Replay : TourneyMatchStep()
    /** Phase 5: welcomed as a spectator; the core's `feed` is the match on screen (or the waiting line between matches). */
    data object Watching : TourneyMatchStep()
    /** Phase 5: the host's spectator places are taken (`TourneyWelcome { role: NONE, full: true }`); hello again every `WATCH_RETRY_MS`. */
    data object WatchFull : TourneyMatchStep()
    /**
     * Booth ping (Task 2): link mode, welcomed `LINKED`: the phone stays connected and quiet (the hub's 1 s Ping/Pong keeps
     * the stream alive). The phone's screens show nothing new for it.
     */
    data object Linked : TourneyMatchStep()
    /**
     * Booth ping: link mode, refused (`TourneyWelcome { role: NONE }`, full or not, asked or pushed): the shell closes the
     * hub and links again once `linkDue` (`LINK_RETRY_MS`).
     */
    data object LinkRefused : TourneyMatchStep()
}

/**
 * What the tournament screen shows of the match: [running] (started, not stopped), the [step], and phase 5's
 * [watching] (watch mode) with the watched feed's [watchPhase].
 */
data class TourneyMatchView(val running: Boolean = false, val step: TourneyMatchStep = TourneyMatchStep.Connecting, val watching: Boolean = false,
                val watchPhase: TourneyWatchPhase? = null,
                /**
                 * Phase 4 / 6: my match's result on the match card, "You won!" / "You lost.", or for a staff forfeit
                 * "You win: {name} forfeited." / "This match went to {name} by forfeit." with the opponent's hero name
                 * (Decision 7); null before.
                 */
                val resultLine: String? = null) {
    /** The countdown or the duel: the duel screen takes the tournament screen. */
    val onDuelScreen: Boolean get() = running && (step == TourneyMatchStep.Live || step is TourneyMatchStep.Countdown)

    /** Watching, the duel shows from the countdown to the end of the result (Decision 7); otherwise the watch card. */
    val watchShowsDuel: Boolean get() = watching && step == TourneyMatchStep.Watching && when (watchPhase) {
        TourneyWatchPhase.Countdown, TourneyWatchPhase.Live, is TourneyWatchPhase.Finished, TourneyWatchPhase.Replay -> true
        TourneyWatchPhase.Waiting, TourneyWatchPhase.Called, null -> false
    }
}
