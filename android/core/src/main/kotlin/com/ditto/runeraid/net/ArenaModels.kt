package com.ditto.runeraid.net

import com.ditto.runeraid.proto.Element as ProtoElement
import com.ditto.runeraid.rules.ArenaHeroView
import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.rules.ArenaRules
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.stats.LocalClaim

sealed interface ArenaPhase {
    data object Lobby : ArenaPhase
    data class Waiting(val matchId: String) : ArenaPhase
    data class Connecting(val matchId: String) : ArenaPhase
    data class Countdown(val untilMs: Long) : ArenaPhase
    data object Live : ArenaPhase
    data class Finished(val result: ArenaResult) : ArenaPhase
}

/**
 * An open match. [rules]: the document's `rules` (the creator's balance version; null when missing, an older build).
 * [joinable] is [ArenaRules.joinable] against this phone's balance: the lobby greys the others out as "needs update"
 * and joins refuse them.
 */
data class ArenaLobbyMatch(
    val matchId: String,
    val creatorName: String,
    val creatorClass: String,
    val creatorPortrait: Int,
    val rules: Int? = null,
    val joinable: Boolean = true,
)

data class ArenaOpponent(
    val playerId: String,
    val peerKey: String,
    val name: String,
    val classId: String,
    val portraitId: Int,
    val hp: Int = 0,
    val maxHp: Int = 1,
    val glow: Element? = null,
    val knockedOut: Boolean = false,
    val shielded: Boolean = false,
    val incomingCard: Int = 0,
    val incomingAtMs: Long = 0,
    val effects: String = "",
)

/** A teammate in the party area (2v2; today only [ArenaMock]). */
data class ArenaTeammate(
    val name: String,
    val classId: String,
    val portraitId: Int,
    val hp: Int,
    val maxHp: Int,
    val powerMilli: Int,
)

data class ArenaUiState(
    val phase: ArenaPhase = ArenaPhase.Lobby,
    val openMatches: List<ArenaLobbyMatch> = emptyList(),
    val opponent: ArenaOpponent? = null,
    val me: ArenaHeroView? = null,
    val lastResult: CastFeedback? = null,
    val lastHitTaken: CastFeedback? = null,
    val liveSinceMs: Long? = null,
    val error: String? = null,
    /** This phone's prize code for the match just played (null for a bot); the result screen shows it once the record holds it. */
    val claim: LocalClaim? = null,
    /**
     * The match document's `seed` (1…1,000,000, written by create); both phones read the same one, so
     * `ArenaStage.forSeed` gives them the same arena. 0 until the document is read, when it has no seed (an older
     * client), and after leave. Swift twin: `ArenaClient.seed`.
     */
    val seed: Int = 0,
    /**
     * More opponents after [opponent], and your teammates (you are [me], always last in the party). Real matches are
     * 1v1 and leave both empty; only the `--es arenaMock 2v2` look-only mock fills them ([ArenaMock]).
     */
    val otherOpponents: List<ArenaOpponent> = emptyList(),
    val teammates: List<ArenaTeammate> = emptyList(),
    /** Fixed launch-local identity for replay; null in real matches and the look-only mock. Never persisted. */
    val localName: String? = null,
    val localClassId: String? = null,
    val localPortraitId: Int? = null,
    /**
     * Task 7: the effects' raw inputs ([ArenaFx]: my casts, incoming casts, my hits as reported, NO_POWER), my slot 0 and
     * the opponent's 1, newest last, at most [DuelFxInput.MAX]. Cleared with a new match.
     */
    val fxInputs: List<DuelFxInput> = emptyList(),
)

object ArenaProtocol {
    const val EVENT_ID = TableProtocol.EVENT_ID
    const val FINISH_LINGER_MS = 5_000L
    const val DOC_END_AFTER_MS = 1_500L

    fun arenaHp(balance: Balance, classId: String): Int = ArenaRules.arenaHp(balance, classId)

    fun protoElement(e: Element): ProtoElement = when (e) {
        Element.PHYSICAL -> ProtoElement.ELEMENT_PHYSICAL
        Element.FIRE -> ProtoElement.ELEMENT_FIRE
        Element.ICE -> ProtoElement.ELEMENT_ICE
        Element.HOLY -> ProtoElement.ELEMENT_HOLY
        Element.POISON -> ProtoElement.ELEMENT_POISON
        Element.NATURE -> ProtoElement.ELEMENT_NATURE
        Element.SHADOW -> ProtoElement.ELEMENT_SHADOW
    }
}
