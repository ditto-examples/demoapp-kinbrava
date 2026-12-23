package com.ditto.runeraid.net

import com.ditto.runeraid.rules.ArenaHeroView
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.Element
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
    val opponent: ArenaOpponent? = null,
    val lastHitTaken: CastFeedback? = null,
    val lastResult: CastFeedback? = null,
    /** When the match clock reaches 0:00; null shows "0:00". */
    val liveEndsAtMs: Long? = null,
    val stage: ArenaStage? = null,
    /** Your teammates and more opponents (only the look-only 2v2 mock; a 2v2 tournament match uses [teams]). */
    val teammates: List<ArenaTeammate> = emptyList(),
    val otherOpponents: List<ArenaOpponent> = emptyList(),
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
    /**
     * Phase 7 (Task 6): a 2v2 tournament match, fighting or watching: the four heroes, the team names and every aim. Null in
     * 1v1 (the Arena and a 1v1 match), which keep their screen exactly as before.
     */
    val teams: DuelTeams? = null,
    /**
     * Task 7: the slots of [me] and [opponent] on the match's wire (the effects name heroes by slot). Fighting: mine and
     * the opponent's; watching: side A's hero (0) and side B's (1). Null: the Arena's 0 and 1.
     */
    val mySlot: Int? = null,
    val opponentSlot: Int? = null,
    /**
     * Final review M3: the newest seq of the effects' hits ([DuelSource.fxHits]), so a hit that changes nothing else on
     * screen (a 2v2 hit between two other heroes) still makes a new value and wakes the renderer. 0: none (the Arena).
     */
    val fxRevision: Long = 0,
)

/** Phase 7: one hero of a 2v2 match as the duel screen draws it ([name]: the hero name, fallback the class's; never a slot). Swift twin: `DuelHero`. */
data class DuelHero(
    val slot: Int, val name: String, val classId: String, val portraitId: Int, val hp: Int, val maxHp: Int,
    /**
     * Only my own hero's power is on the wire: true for me (the gauge reads [DuelUi.me]'s power where it draws; fix round 1:
     * no power in here, so [DuelUi.teams] doesn't change with every State's power tick).
     */
    val hasPower: Boolean,
    val weakness: Element, val glowing: Boolean, val knockedOut: Boolean, val shielded: Boolean, val reflecting: Boolean,
    val poisoned: Boolean, val marked: Boolean,
    /** A partner's Guard Ally is up for this hero. */
    val guarded: Boolean,
    /** This phone's hero (fighting only). */
    val isMe: Boolean,
    val effects: String = "",
)

/** Phase 7: one hero's aim ([caster] dragging [card] at [target], [progress] 0…1). Swift twin: `DuelAim`. */
data class DuelAim(val caster: Int, val target: Int, val card: Int, val progress: Float)

/**
 * Phase 7: a 2v2 match on the duel screen (Decision 9). Fighting: [opponents] are the other team in slot order (top) and
 * [party] my partner then me. Watching: [opponents] are side B and [party] side A in slot order (no "me"). The team names
 * ("Vex & Mara", shared `TeamName.of`) caption each pair. Swift twin: `DuelTeams`.
 */
data class DuelTeams(
    val opponents: List<DuelHero>, val party: List<DuelHero>, val opponentTeam: String, val partyTeam: String, val aims: List<DuelAim>,
) {
    val all: List<DuelHero> get() = opponents + party
    fun hero(slot: Int): DuelHero? = all.firstOrNull { it.slot == slot }
}

/**
 * INCOMING!'s freshness, one rule for every duel screen: an opponent's aimed card shows for [FRESH_MS] after its aim
 * arrived ([DuelSource.incomingWarning] in the match and Arena clients; the Cocos duel adapter, which also redraws when it
 * goes stale).
 */
object IncomingWarning {
    const val FRESH_MS = 500L

    /** [card] (0: none) aimed at me at [atMs] still shows at [nowMs]. */
    fun fresh(card: Int, atMs: Long, nowMs: Long): Boolean = card != 0 && nowMs - atMs <= FRESH_MS

    /** Ms from [nowMs] until a fresh warning stops showing; null when it isn't showing. */
    fun staleInMs(card: Int, atMs: Long, nowMs: Long): Long? =
        if (!fresh(card, atMs, nowMs)) null else atMs + FRESH_MS + 1 - nowMs
}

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
    /** Phase 7: the card may be dropped on the hero in [slot] (the core's `canTarget`, Decision 9). The Arena: never (1v1). */
    fun canTarget(cardWireId: Int, slot: Int): Boolean = false
    /** Phase 7: a card dropped on (or cast from TalkBack on) the hero in [slot]; a slot [canTarget] refuses shows "not now". */
    fun castAt(cardWireId: Int, slot: Int) = cast(cardWireId)
    /** Phase 7: a card dragged over the hero in [slot] (null: over no hero, where a tap would send it); [progress] 0…1. */
    fun aimAt(cardWireId: Int, slot: Int?, progress: Float) = aim(cardWireId, progress)
    /**
     * Task 6b round 2: this source refills my gauge between its updates ([powerMilliAt]); the duel screen then runs a clock
     * for the gauge while I fight a live duel. False for the Arena, whose own hero updates the power ~15 times a second.
     */
    val refillsPowerLocally: Boolean get() = false
    /** Task 6b round 2: my power at [nowMs] (elapsedRealtime) for the gauge, or null to show [DuelUi.me]'s. */
    fun powerMilliAt(nowMs: Long): Int? = null
    /**
     * Task 7: the match's hits and partner cards for the effects (the match client core's `fxHits`, fighting and watching;
     * newest last). A copy: read it once per screen state. The Arena: none (its client sends [DuelFxInput]s itself).
     */
    val fxHits: List<TourneyWatchHit> get() = emptyList()
    /**
     * Task 7 fix 1: the match client core's last feedback on my own cast (`lastResult`, numbered in the same order as
     * [fxHits]); a NO_POWER refusal is the effects' NO POWER. The Arena: none (its client sends NO_POWER inputs itself).
     */
    val castFeedback: TourneyClientFeedback? get() = null
}
