package com.ditto.runeraid.net

import com.ditto.runeraid.tournament.WatchHit

// Watching a PvP Tournament match (phase 5): what a spectator phone shows of the match being played. Plain values, no
// rules: the hit lines are the shared [com.ditto.runeraid.tournament.Watch.hitLine], the names come from the match's seats.
// Swift twin: RRFormat `TourneyWatch.swift` (the host's booth feed and the phone's share the shape).

/** Where the watched match is. Swift twin: `TourneyWatchPhase`. */
sealed class TourneyWatchPhase {
    /** No match is on (between matches). */
    data object Waiting : TourneyWatchPhase()
    /** The match is called; START MATCH not pressed yet. */
    data object Called : TourneyWatchPhase()
    data object Countdown : TourneyWatchPhase()
    data object Live : TourneyWatchPhase()
    /** Over with a winner (slot 0 = side A, 1 = side B). */
    data class Finished(val winnerSlot: Int) : TourneyWatchPhase()
    /** Over with no winner: it is played again from the start. */
    data object Replay : TourneyWatchPhase()
}

/**
 * One hit as `TourneyHit` carries it (the shared [WatchHit]), numbered: [seq] increases with every hit, so a view can tell
 * a new one from the last it showed. Swift twin: `TourneyWatchHit` (the same fields, flat).
 */
data class TourneyWatchHit(val seq: Int, val hit: WatchHit)

/**
 * The watched match now. [msLeft]: the countdown left while counting down, else the match time left (0 once over).
 * [heroes] per slot, with no hand and no power (empty before play begins). [hits]: newest first, at most [MAX_HITS].
 * Swift twin: `TourneyWatchFeed`.
 */
data class TourneyWatchFeed(
    val matchId: String,
    val phase: TourneyWatchPhase,
    val msLeft: Long,
    val heroes: Map<Int, TourneyHeroSnapshot>,
    val hits: List<TourneyWatchHit>,
    /** Phase 6: the `Finished` match was won by a staff FORFEIT (the phone says "{name} wins by forfeit"). */
    val forfeit: Boolean = false,
) {
    companion object {
        /** The hits a feed keeps. */
        const val MAX_HITS = 6
    }
}
