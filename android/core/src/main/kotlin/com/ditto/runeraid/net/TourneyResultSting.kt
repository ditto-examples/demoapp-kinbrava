package com.ditto.runeraid.net

/**
 * A tournament phone's result sting (game sound plan 3): once per match id, won → `sting.victory`, lost → `sting.defeat`;
 * a later booth correction of the same match plays nothing. Twin of RRFormat's `TourneyResultSting`.
 */
class TourneyResultSting {
    private val played = mutableSetOf<String>()

    fun next(matchId: String, won: Boolean): String? {
        if (!played.add(matchId)) return null
        return if (won) "sting.victory" else "sting.defeat"
    }
}
