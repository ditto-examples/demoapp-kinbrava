package com.ditto.runeraid.net

import com.ditto.runeraid.net.TableClient.CastFeedback
import com.ditto.runeraid.net.TableClient.HurtFeedback

/**
 * The squeezed layout's single feedback line (short one-column screens, elite and boss rooms): whichever came
 * last, the hit on you or your cast result, compared by the client's feedback sequence (`seq`). Both are
 * cleared when the room changes. Twin of RRFormat's `FeedbackLine` (FeedbackLine.swift).
 */
object FeedbackLine {
    sealed interface Line {
        data class Hurt(val feedback: HurtFeedback) : Line
        data class Cast(val feedback: CastFeedback) : Line
    }

    fun latest(hurt: HurtFeedback?, result: CastFeedback?): Line? = when {
        hurt != null && (result == null || hurt.seq > result.seq) -> Line.Hurt(hurt)
        result != null -> Line.Cast(result)
        else -> null
    }

    /** A PhaseChange for [room]: the last hit and cast result stay only if it's the same room. */
    fun keepAcross(previousRoom: Int?, room: Int): Boolean = previousRoom == room
}
