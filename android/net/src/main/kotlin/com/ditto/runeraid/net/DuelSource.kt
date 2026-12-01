package com.ditto.runeraid.net

import com.ditto.runeraid.rules.ArenaHeroView
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CardDef
import kotlinx.coroutines.flow.StateFlow

/**
 * What the duel screen (MainActivity's `ArenaDuel`) shows: the field types are the ones it read from
 * [ArenaClient.UiState] before, with the phase as [live] and [countdownUntilMs], and the match clock as its end time
 * [liveEndsAtMs] (the screen counts the whole seconds itself). Times are `SystemClock.elapsedRealtime()`.
 * Swift twin: the members of RRNet `DuelModel`.
 */
data class DuelUi(
    /** The duel is on (casts count); false during the countdown. */
    val live: Boolean = false,
    /** The countdown's end while counting down; null otherwise. */
    val countdownUntilMs: Long? = null,
    /**
     * The countdown's second line, "{n}" for the whole seconds left ("Starting in {n}"); null: the Arena's own
     * ("Lava Bridge — 3", one line).
     */
    val countdownLine: String? = null,
    val me: ArenaHeroView? = null,
    /** The opponent the hand is aimed at (a real 1v1's only one). */
    val opponent: ArenaClient.Opponent? = null,
    val lastHitTaken: TableClient.CastFeedback? = null,
    val lastResult: TableClient.CastFeedback? = null,
    /** When the match clock reaches 0:00; null shows "0:00". */
    val liveEndsAtMs: Long? = null,
    val stage: ArenaStage? = null,
    /** Your teammates and more opponents (only the look-only 2v2 mock today). */
    val teammates: List<ArenaClient.Teammate> = emptyList(),
    val otherOpponents: List<ArenaClient.Opponent> = emptyList(),
    /**
     * Phase 5: a watched tournament match, read-only: no hand, no drag, tap or aim; [me] is side A's hero (slot 0) and
     * [opponent] side B's. Always false for the Arena.
     */
    val spectating: Boolean = false,
    /** While [spectating]: the Message card's line (the newest neutral hit line, "{name} wins!" or the replay line). */
    val watchLine: String? = null,
    /** While [spectating]: [watchLine] is the winner line ("{name} wins!"); TalkBack announces only that one (polite). */
    val watchWinner: Boolean = false,
    /** While [spectating]: "Watching: {a} against {b}", in the hand's place. */
    val watchRow: String? = null,
    /** While [spectating]: the party card's hero (side A), in place of this phone's own hero. */
    val partyLook: DuelPartyLook? = null,
)

/** The watched party card's hero (phase 5): its frozen name, portrait and class. Swift twin: `DuelModel.partyLook`. */
data class DuelPartyLook(val name: String, val portraitId: Int, val classId: String)

/**
 * What drives the duel screen: the phones' Arena ([ArenaClient], no host) and a host-run tournament match
 * ([TourneyMatchClient], phase 4) both draw the same screen through it, so it looks the same. Swift twin: RRNet
 * `DuelModel`.
 */
interface DuelSource {
    val duel: StateFlow<DuelUi>
    /** My hero's name in my party card (follows a rename). */
    val playerNameState: StateFlow<String?>
    /** Cards, the power gauge's size and the heal numbers. */
    val balance: Balance
    /** The card the opponent is dragging at me, while fresh (INCOMING!). */
    fun incomingWarning(): CardDef?
    fun cast(cardWireId: Int)
    /** While a card is dragged at the opponent; [progress] 0…1. */
    fun aim(cardWireId: Int, progress: Float)
    fun endAim()
}
