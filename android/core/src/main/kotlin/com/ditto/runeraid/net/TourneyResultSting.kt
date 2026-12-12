package com.ditto.runeraid.net

/**
 * A tournament phone's result sting (game sound plan 3): once per match of a tournament (keyed by tournament and match
 * id: every bracket names its matches r1m0, r1m1…), won → `sting.victory`, lost → `sting.defeat`;
 * a later booth correction of the same match plays nothing. Twin of RRFormat's `TourneyResultSting`.
 */
class TourneyResultSting {
    private val played = mutableSetOf<String>()

    fun next(tournamentId: String, matchId: String, won: Boolean): String? {
        if (!played.add("$tournamentId/$matchId")) return null
        return if (won) "sting.victory" else "sting.defeat"
    }
}
