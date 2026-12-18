package com.ditto.runeraid.net

import com.ditto.runeraid.rules.NativeHandles
import com.ditto.runeraid.sound.NativeSfx

/**
 * A tournament phone's result sting (game sound plan 3): once per match of a tournament (keyed by tournament and match
 * id: every bracket names its matches r1m0, r1m1…), won → `sting.victory`, lost → `sting.defeat`;
 * a later booth correction of the same match plays nothing. The rule is the shared cpp/sfx `ResultStings`; this owns one
 * native `rrsfx_stings`, freed when this is collected. Swift twin: RRFormat's `TourneyResultSting`.
 */
class TourneyResultSting {
    private val handle = NativeSfx.stingsNew()
    init {
        val h = handle
        if (h != 0L) NativeHandles.own(this) { NativeSfx.stingsFree(h) }
    }

    @Synchronized
    fun next(tournamentId: String, matchId: String, won: Boolean): String? = NativeSfx.stingsNext(handle, tournamentId, matchId, won)
}
