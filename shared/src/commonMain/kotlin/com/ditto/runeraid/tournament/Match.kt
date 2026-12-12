package com.ditto.runeraid.tournament

import kotlinx.serialization.Serializable
import com.ditto.runeraid.rules.ArenaRoomResult

/**
 * One seat of a match. 1v1: slot 0 = side A (teamA), slot 1 = side B. 2v2 (phase 7, Decision 1): slots 0–1 are side A's
 * members in `TourneyTeam.members` order, slots 2–3 side B's. [team] is the side, 0 = A, 1 = B (in 1v1 the slot).
 * [name] is the frozen hero name; [portraitId] the frozen entrant's portrait id as text ("" when none).
 */
@Serializable
data class MatchSeat(
    val slot: Int, val playerId: String, val name: String, val heroClass: String, val portraitId: String, val bot: Boolean,
    val team: Int,
)

/** What a player is in the tournament's match play right now. */
sealed class MatchRole {
    /** Seated in the match that is `called` or `live`. */
    data class Fighter(val matchId: String, val slot: Int) : MatchRole()
    object None : MatchRole()
}

/**
 * The host's match engine state the panel shows (nothing of it is in the document). [msLeft]: countdown left while
 * [countdown], else match time left; [hpPerMille] per slot; [outcome] once the match has ended. [teamPerMille] (phase 7
 * Task 4): each team's HP share as the room computes it ([com.ditto.runeraid.rules.ArenaRoom.teamShare]: sum of HP over
 * sum of max HP, what TIME_HP compares), side A first; the live line shows it. Null: each side's line falls back to its
 * seats' per-slot shares (the slot's own in 1v1, where they are the same number; their mean in 2v2).
 */
@Serializable
data class MatchLive(
    val msLeft: Long, val hpPerMille: List<Int>, val countdown: Boolean, val outcome: ArenaRoomResult?,
    val teamPerMille: List<Int>? = null,
)

@Serializable
enum class HostMatchButton { NEXT_MATCH, START_MATCH, START_MATCH_WAITING }

/**
 * One seat of the called or live match as the host's engine sees it (phase 6, Decision 1): [ready] the phone is in and
 * ready (bots always are), [connected] false once its phone dropped, [noShowMsLeft] the no-show clock left (null: no
 * clock), [waitedMs] how long the seat has been waited for (null: no clock). The clock values come from the engine.
 */
@Serializable
data class SeatState(val playerId: String, val ready: Boolean, val connected: Boolean, val noShowMsLeft: Long?, val waitedMs: Long?)

/** A staff write the engine is still landing (Decision 3): [SAVING], then [STILL_SAVING] after 15 s. */
@Serializable
enum class SavingState { SAVING, STILL_SAVING }

/**
 * A FORFEIT button of the panel for [team] (0 = side A, 1 = side B; Decision 1, and per team in 2v2, phase 7 Decision
 * 10): [label] "FORFEIT Mara" / "FORFEIT Vex & Mara", the confirmation's [title] "Mara forfeits?" / "Vex & Mara
 * forfeit?" and [message] (the other side goes through, or wins the tournament on the final); [highlighted] once a
 * member's no-show clock has run out (warn tint).
 */
@Serializable
data class ForfeitOffer(val team: Int, val label: String, val title: String, val message: String, val highlighted: Boolean)

/**
 * One choice of the CHANGE RESULT sheet: [team] the winning side 0 / 1 (phase 7: a team, never a slot), or null for PLAY
 * AGAIN; its confirmation's words. [current]: the match's winner now (the screen greys it out; [Match.correct] changes
 * nothing for it).
 */
@Serializable
data class CorrectionOption(
    val team: Int?, val label: String, val confirmTitle: String, val confirmMessage: String, val current: Boolean = false,
)

/** The CHANGE RESULT sheet (Decision 4): [title] "Change Vex against Mara", the options "Vex WINS", "Mara WINS", "PLAY AGAIN". */
@Serializable
data class CorrectionSheet(val title: String, val options: List<CorrectionOption>)

/**
 * The host's match panel. [title] "NOW: Vex against Mara"; [button] null = none; START_MATCH_WAITING is shown greyed.
 * Phase 6: [forfeit] a FORFEIT per seat while a match is called or live; [restart] RESTART MATCH while it is live (the
 * countdown too); [changeResult] the match id CHANGE RESULT is offered for (the match just played, while
 * [Match.correctable]); [locked] while a staff write is saving: every match button is greyed (CANCEL stays).
 */
@Serializable
data class HostMatchPanel(
    val title: String?, val seatLines: List<String>, val button: HostMatchButton?, val statusLine: String?,
    val forfeit: List<ForfeitOffer> = emptyList(), val restart: Boolean = false,
    val changeResult: String? = null, val locked: Boolean = false,
)

/**
 * Tournament match play (phase 4, 1v1; phase 7, 2v2): who sits where, calling a match, going live, the result,
 * REPLAY, the host's relaunch, the stage seed, and the host's panel. Pure and total: nothing throws, every refused
 * change is null.
 *
 * A match goes `pending` → `called` ([call], NEXT MATCH, plan Decision 2) → `live` ([goLive], START MATCH, Decision 3)
 * → `done` ([played]). A REPLAY ([replay], Decision 5) and a host relaunch ([relaunch], Decision 6) send a live match
 * back to `called`. At most one match is ever called or live. Every change is a [LadderChange] (the changed matches,
 * the champion on the final), written with the same `Tourney.resultDocument` as a test result.
 */
object Match {
    /** The no-show hint clock per seat (phase 6, Decision 1): a hint only; FORFEIT is never automatic. */
    const val NO_SHOW_MS = 60_000L

    /**
     * Every seat of [matchId] in slot order: 2 in 1v1, 4 in 2v2 (side A's members, then side B's). Null unless the
     * match exists, both sides are known and each side has exactly the format's team size of known entrants.
     */
    fun seats(t: TourneyBracket, matchId: String): List<MatchSeat>? =
        tournamentRule("seats", "b" field t, "match" field matchId)

    /** The seed the host picks the match's stage with (`ArenaStage.forSeed`), plan Decision 8. Never negative. */
    fun stageSeed(t: TourneyBracket, matchId: String): Int =
        tournamentRule("stageSeed", "b" field t, "match" field matchId)

    /** [MatchRole.Fighter] only when [playerId] is seated in the `called` or `live` match. */
    fun role(t: TourneyBracket, playerId: String): MatchRole {
        val m = current(t) ?: return MatchRole.None
        val seat = seats(t, m.id)?.firstOrNull { it.playerId == playerId } ?: return MatchRole.None
        return MatchRole.Fighter(m.id, seat.slot)
    }

    /**
     * Who may watch (phase 5, Decision 1; 2v2 too, phase 7): a frozen, non-bot entrant of a running tournament who is not
     * seated in the called or live match. Knocked out or not.
     */
    fun canWatch(t: TourneyBracket, playerId: String): Boolean {
        val e = t.entrants[playerId] ?: return false
        return !e.bot && role(t, playerId) == MatchRole.None
    }

    /** NEXT MATCH: [Bracket.next] becomes `called`. Null when one is already called or live, none is left, or it can't be seated. */
    fun call(t: TourneyBracket): LadderChange? =
        tournamentRule("change", "b" field t, "cmd" field "next")

    /** START MATCH: `called` → `live`. */
    fun goLive(t: TourneyBracket, matchId: String): LadderChange? =
        tournamentRule("change", "b" field t, "cmd" field "live", "match" field matchId)

    /** REPLAY (a tie): `live` → `called`; nothing advances. */
    fun replay(t: TourneyBracket, matchId: String): LadderChange? =
        tournamentRule("change", "b" field t, "cmd" field "replay", "match" field matchId)

    /**
     * The result of a `live` match: [winnerTeam] 0 = side A, 1 = side B (in both formats: a team, never a slot; phase 7
     * Decision 1), recorded with [MatchEnd.PLAYED] by [Bracket.advance]; the changed matches (this one and the one it
     * fed) and the champion on the final.
     */
    fun played(t: TourneyBracket, matchId: String, winnerTeam: Int): LadderChange? =
        tournamentRule("change", "b" field t, "cmd" field "played", "match" field matchId, "side" field winnerTeam)

    /**
     * The team (side) that won [matchId] once it is `done` (0 = side A, 1 = side B; in 1v1 also the winner's slot), as
     * the phones read it from the document (Task 8 Bug 3: the `played` write can reach a fighter before the stream's
     * FINISHED, or FINISHED never comes); null while the match is not done, has no winner, or is unknown.
     */
    fun winnerTeam(t: TourneyBracket, matchId: String): Int? =
        tournamentRule("winnerTeam", "b" field t, "match" field matchId)

    /**
     * FORFEIT (phase 6, Decision 1): team [loserTeam] (0 = side A, 1 = side B; in 2v2 the whole team, never one player)
     * of a `called` or `live` match forfeits; the other side wins with [MatchEnd.FORFEIT] and goes through (the champion
     * on the final). Null for an unknown match, any other status, or a bad team.
     */
    fun forfeit(t: TourneyBracket, matchId: String, loserTeam: Int): LadderChange? =
        tournamentRule("change", "b" field t, "cmd" field "forfeit", "match" field matchId, "side" field loserTeam)

    /** RESTART MATCH (phase 6, Decision 5): `live` → `called`, the same move as REPLAY; nothing advances. */
    fun restart(t: TourneyBracket, matchId: String): LadderChange? =
        tournamentRule("change", "b" field t, "cmd" field "restart", "match" field matchId)

    /**
     * CHANGE RESULT is possible (phase 6, Decision 4): a `done` match with a winner whose fed match is still `pending`
     * or `called` (not started); the final until NEW TOURNAMENT.
     */
    fun correctable(t: TourneyBracket, matchId: String): Boolean =
        tournamentRule("correctable", "b" field t, "match" field matchId)

    /**
     * A staff correction of [matchId] (phase 6, Decision 4). [team] the winning side 0 / 1 (a team in both formats): that side won, written as
     * [MatchEnd.PLAYED], and replaces the old winner in the fed match. Null (PLAY AGAIN): the match goes back to
     * `pending` with no winner and no `how`, and the old winner leaves the fed match ([Bracket.next] then calls it
     * first). A `called` fed match goes back to `pending` either way (its fighters may have changed). On the final a
     * winner rewrites the champion and PLAY AGAIN reopens the tournament ([LadderChange.reopen]). Null when not
     * [correctable], for a bad team, or when the winner would not change.
     *
     * [how] (phase 6 Task 2): [MatchEnd.FORFEIT] is the host's staff FORFEIT confirmed while the automatic result was
     * being written (Decision 2: staff win, the written result is overwritten). It may keep the winner and change only
     * `how` (the fed match is then left as it is); it is null only when the match already says that winner by forfeit.
     */
    fun correct(t: TourneyBracket, matchId: String, team: Int?, how: MatchEnd = MatchEnd.PLAYED): LadderChange? =
        tournamentRule("change", "b" field t, "cmd" field "correct", "match" field matchId, "side" field team, "how" field how)

    /**
     * The CHANGE RESULT sheet for [matchId] (Decision 4): "Change a against b", then "a WINS", "b WINS" and "PLAY
     * AGAIN", each with its confirmation's words. In 2v2 a and b are team names, with the team words ("Vex & Mara WIN",
     * "Vex & Mara go through instead."). Null unless [correctable].
     */
    fun correctionSheet(t: TourneyBracket, matchId: String, text: HostText): CorrectionSheet? =
        tournamentRule("correctionSheet", "b" field t, "match" field matchId, "text" field text)

    /** On a host relaunch: every `live` match back to `called` (it starts again from the beginning). Null when none is live. */
    fun relaunch(t: TourneyBracket): LadderChange? =
        tournamentRule("change", "b" field t, "cmd" field "resume")

    /**
     * The host's match panel:
     * - nothing called or live and a match left: NEXT MATCH;
     * - a match called: "NOW: a against b", a line per seat, START MATCH once every person's [SeatState.ready] (bots
     *   always are), else START_MATCH_WAITING; the replay line when [live] carries a REPLAY outcome, or the restarted
     *   line when [restarted] (phase 6, until START MATCH);
     * - a match live: the same title and seat lines, no button; the status line from [live]: "Starting in n" in the
     *   countdown, the live line (HP percent, m:ss left), then "a wins", "a wins by forfeit" or the replay line;
     * - nothing called or live, but [lastMatchId]'s outcome in [live]: NEXT MATCH with that result line kept;
     * - null when nothing is left to play (the champion is known) or the bracket can't be played.
     *
     * 2v2 (phase 7, Decision 10): {a} / {b} are team names ("Vex & Mara"), a seat line per player (four), the live line's
     * team HP is the room's team share ([MatchLive.teamPerMille]), the result lines are the team words, and FORFEIT is per team,
     * highlighted once any member's no-show clock has run out.
     *
     * Seat lines (phase 6, Decision 1), in order: bot; "connection lost" when its phone dropped; ready; while its
     * no-show clock runs "not here yet · m:ss" (rounded up), once it has run out "not here yet · m:ss waited"
     * ([SeatState.waitedMs], else [NO_SHOW_MS]) with that seat's FORFEIT highlighted; with no clock "not here yet". A
     * seat with no [SeatState] reads as not ready, connected, no clock. Phase 6 also fills [HostMatchPanel.forfeit],
     * [HostMatchPanel.restart], [HostMatchPanel.changeResult] and, while [saving], the saving line and
     * [HostMatchPanel.locked].
     */
    fun host(
        t: TourneyBracket, seats: List<SeatState>, live: MatchLive?, text: HostText, lastMatchId: String? = null,
        restarted: Boolean = false, saving: SavingState? = null,
    ): HostMatchPanel? =
        tournamentRule("staffPanel", "b" field t, "seats" field seats, "live" field live, "text" field text, "lastMatchId" field lastMatchId, "restarted" field restarted, "saving" field saving)

    /**
     * The match that is called or live (at most one, by [call]); the lowest in play order if a document holds more. The
     * host's match engine serves this one (Swift `TourneyHostRules.activeMatch`).
     */
    fun current(t: TourneyBracket): BracketMatch? =
        tournamentRule("current", "b" field t)

}
