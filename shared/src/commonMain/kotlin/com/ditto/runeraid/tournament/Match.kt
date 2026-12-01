package com.ditto.runeraid.tournament

import com.ditto.runeraid.rules.ArenaRoomEnd
import com.ditto.runeraid.rules.ArenaRoomResult

/**
 * One seat of a 1v1 match: slot 0 = side A (teamA), slot 1 = side B. [name] is the frozen hero name; [portraitId] the
 * frozen entrant's portrait id as text ("" when none).
 */
data class MatchSeat(val slot: Int, val playerId: String, val name: String, val heroClass: String, val portraitId: String, val bot: Boolean)

/** What a player is in the tournament's match play right now. */
sealed class MatchRole {
    /** Seated in the match that is `called` or `live`. */
    data class Fighter(val matchId: String, val slot: Int) : MatchRole()
    object None : MatchRole()
}

/**
 * The host's match engine state the panel shows (nothing of it is in the document). [msLeft]: countdown left while
 * [countdown], else match time left; [hpPerMille] per slot; [outcome] once the match has ended.
 */
data class MatchLive(val msLeft: Long, val hpPerMille: List<Int>, val countdown: Boolean, val outcome: ArenaRoomResult?)

enum class HostMatchButton { NEXT_MATCH, START_MATCH, START_MATCH_WAITING }

/**
 * One seat of the called or live match as the host's engine sees it (phase 6, Decision 1): [ready] the phone is in and
 * ready (bots always are), [connected] false once its phone dropped, [noShowMsLeft] the no-show clock left (null: no
 * clock), [waitedMs] how long the seat has been waited for (null: no clock). The clock values come from the engine.
 */
data class SeatState(val playerId: String, val ready: Boolean, val connected: Boolean, val noShowMsLeft: Long?, val waitedMs: Long?)

/** A staff write the engine is still landing (Decision 3): [SAVING], then [STILL_SAVING] after 15 s. */
enum class SavingState { SAVING, STILL_SAVING }

/**
 * A FORFEIT button of the panel for seat [slot] (Decision 1): [label] "FORFEIT Mara", the confirmation's [title] "Mara
 * forfeits?" and [message] (the other side goes through, or wins the tournament on the final); [highlighted] once that
 * seat's no-show clock has run out (warn tint).
 */
data class ForfeitOffer(val slot: Int, val label: String, val title: String, val message: String, val highlighted: Boolean)

/**
 * One choice of the CHANGE RESULT sheet: [winnerSlot] 0 / 1, or null for PLAY AGAIN; its confirmation's words. [current]:
 * the match's winner now (the screen greys it out; [Match.correct] changes nothing for it).
 */
data class CorrectionOption(
    val winnerSlot: Int?, val label: String, val confirmTitle: String, val confirmMessage: String, val current: Boolean = false,
)

/** The CHANGE RESULT sheet (Decision 4): [title] "Change Vex against Mara", the options "Vex WINS", "Mara WINS", "PLAY AGAIN". */
data class CorrectionSheet(val title: String, val options: List<CorrectionOption>)

/**
 * The host's match panel. [title] "NOW: Vex against Mara"; [button] null = none; START_MATCH_WAITING is shown greyed.
 * Phase 6: [forfeit] a FORFEIT per seat while a match is called or live; [restart] RESTART MATCH while it is live (the
 * countdown too); [changeResult] the match id CHANGE RESULT is offered for (the match just played, while
 * [Match.correctable]); [locked] while a staff write is saving: every match button is greyed (CANCEL stays).
 */
data class HostMatchPanel(
    val title: String?, val seatLines: List<String>, val button: HostMatchButton?, val statusLine: String?,
    val forfeit: List<ForfeitOffer> = emptyList(), val restart: Boolean = false,
    val changeResult: String? = null, val locked: Boolean = false,
)

/**
 * Tournament match play (phase 4, 1v1 only; 2v2 is phase 7): who sits where, calling a match, going live, the result,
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

    /** Both seats of [matchId]; null unless the match exists, both sides are known and the format is 1v1. */
    fun seats(t: TourneyBracket, matchId: String): List<MatchSeat>? {
        if (t.format != TourneyFormat.ONE_V_ONE) return null
        val m = t.matches.firstOrNull { it.id == matchId } ?: return null
        return listOf(m.teamA, m.teamB).mapIndexed { slot, team ->
            val member = t.teams[team ?: return null]?.members?.singleOrNull() ?: return null
            val e = t.entrants[member] ?: return null
            MatchSeat(slot, e.playerId, e.name, e.heroClass, e.portraitId.toString(), e.bot)
        }
    }

    /** The seed the host picks the match's stage with (`ArenaStage.forSeed`), plan Decision 8. Never negative. */
    fun stageSeed(t: TourneyBracket, matchId: String): Int =
        (Ladder.seedFor(t.seed, "arena:$matchId") and 0x7fffffff).toInt()

    /** [MatchRole.Fighter] only when [playerId] is seated in the `called` or `live` match. */
    fun role(t: TourneyBracket, playerId: String): MatchRole {
        val m = current(t) ?: return MatchRole.None
        val seat = seats(t, m.id)?.firstOrNull { it.playerId == playerId } ?: return MatchRole.None
        return MatchRole.Fighter(m.id, seat.slot)
    }

    /**
     * Who may watch (phase 5, Decision 1): a frozen, non-bot entrant of a running 1v1 tournament who is not seated in the
     * called or live match. Knocked out or not.
     */
    fun canWatch(t: TourneyBracket, playerId: String): Boolean {
        if (t.format != TourneyFormat.ONE_V_ONE) return false
        val e = t.entrants[playerId] ?: return false
        return !e.bot && role(t, playerId) == MatchRole.None
    }

    /** NEXT MATCH: [Bracket.next] becomes `called`. Null when one is already called or live, none is left, or 2v2. */
    fun call(t: TourneyBracket): LadderChange? {
        if (t.format != TourneyFormat.ONE_V_ONE || current(t) != null) return null
        val next = Bracket.next(t.matches) ?: return null
        if (seats(t, next.id) == null) return null
        return LadderChange(listOf(next.copy(status = MatchStatus.CALLED)), null)
    }

    /** START MATCH: `called` → `live`. */
    fun goLive(t: TourneyBracket, matchId: String): LadderChange? = move(t, matchId, MatchStatus.CALLED, MatchStatus.LIVE)

    /** REPLAY (a tie): `live` → `called`; nothing advances. */
    fun replay(t: TourneyBracket, matchId: String): LadderChange? = move(t, matchId, MatchStatus.LIVE, MatchStatus.CALLED)

    /**
     * The result of a `live` match: [winnerSlot] 0 = side A, 1 = side B, recorded with [MatchEnd.PLAYED] by
     * [Bracket.advance]; the changed matches (this one and the one it fed) and the champion on the final.
     */
    fun played(t: TourneyBracket, matchId: String, winnerSlot: Int): LadderChange? {
        val m = t.matches.firstOrNull { it.id == matchId } ?: return null
        if (m.status != MatchStatus.LIVE) return null
        val winner = when (winnerSlot) { 0 -> m.teamA; 1 -> m.teamB; else -> null } ?: return null
        val after = Bracket.advance(t.matches, matchId, winner, MatchEnd.PLAYED)
        if (after == t.matches) return null
        val before = t.matches.associateBy { it.id }
        val champion = if (t.champion == null) Bracket.champion(after) else null
        return LadderChange(after.filter { before[it.id] != it }, champion)
    }

    /**
     * The side that won [matchId] once it is `done` (0 = side A, 1 = side B), as the phones read it from the document
     * (Task 8 Bug 3: the `played` write can reach a fighter before the stream's FINISHED, or FINISHED never comes); null
     * while the match is not done, has no winner, is unknown, or the format is not 1v1.
     */
    fun winnerSlot(t: TourneyBracket, matchId: String): Int? {
        if (t.format != TourneyFormat.ONE_V_ONE) return null
        val m = t.matches.firstOrNull { it.id == matchId } ?: return null
        if (m.status != MatchStatus.DONE) return null
        return when (m.winner ?: return null) { m.teamA -> 0; m.teamB -> 1; else -> null }
    }

    /**
     * FORFEIT (phase 6, Decision 1): seat [loserSlot] of a `called` or `live` 1v1 match forfeits; the other side wins
     * with [MatchEnd.FORFEIT] and goes through (the champion on the final). Null for an unknown match, any other status,
     * a bad slot, or 2v2.
     */
    fun forfeit(t: TourneyBracket, matchId: String, loserSlot: Int): LadderChange? {
        if (t.format != TourneyFormat.ONE_V_ONE) return null
        val m = t.matches.firstOrNull { it.id == matchId } ?: return null
        if (m.status != MatchStatus.CALLED && m.status != MatchStatus.LIVE) return null
        val winner = when (loserSlot) { 0 -> m.teamB; 1 -> m.teamA; else -> null } ?: return null
        val after = Bracket.advance(t.matches, matchId, winner, MatchEnd.FORFEIT)
        if (after == t.matches) return null
        val before = t.matches.associateBy { it.id }
        val champion = if (t.champion == null) Bracket.champion(after) else null
        return LadderChange(after.filter { before[it.id] != it }, champion)
    }

    /** RESTART MATCH (phase 6, Decision 5): `live` → `called`, the same move as REPLAY; nothing advances. */
    fun restart(t: TourneyBracket, matchId: String): LadderChange? = move(t, matchId, MatchStatus.LIVE, MatchStatus.CALLED)

    /**
     * CHANGE RESULT is possible (phase 6, Decision 4): a `done` 1v1 match with a winner whose fed match is still
     * `pending` or `called` (not started); the final until NEW TOURNAMENT.
     */
    fun correctable(t: TourneyBracket, matchId: String): Boolean {
        if (t.format != TourneyFormat.ONE_V_ONE) return false
        val m = t.matches.firstOrNull { it.id == matchId } ?: return false
        if (m.status != MatchStatus.DONE || m.winner == null || m.teamA == null || m.teamB == null) return false
        val fedId = m.feedsMatch ?: return true
        val fed = t.matches.firstOrNull { it.id == fedId } ?: return false
        return fed.status == MatchStatus.PENDING || fed.status == MatchStatus.CALLED
    }

    /**
     * A staff correction of [matchId] (phase 6, Decision 4). [winnerSlot] 0 / 1: that side won, written as
     * [MatchEnd.PLAYED], and replaces the old winner in the fed match. Null (PLAY AGAIN): the match goes back to
     * `pending` with no winner and no `how`, and the old winner leaves the fed match ([Bracket.next] then calls it
     * first). A `called` fed match goes back to `pending` either way (its fighters may have changed). On the final a
     * winner rewrites the champion and PLAY AGAIN reopens the tournament ([LadderChange.reopen]). Null when not
     * [correctable], for a bad slot, or when the winner would not change.
     *
     * [how] (phase 6 Task 2): [MatchEnd.FORFEIT] is the host's staff FORFEIT confirmed while the automatic result was
     * being written (Decision 2: staff win, the written result is overwritten). It may keep the winner and change only
     * `how` (the fed match is then left as it is); it is null only when the match already says that winner by forfeit.
     */
    fun correct(t: TourneyBracket, matchId: String, winnerSlot: Int?, how: MatchEnd = MatchEnd.PLAYED): LadderChange? {
        if (!correctable(t, matchId)) return null
        val m = t.matches.first { it.id == matchId }
        val winner = when (winnerSlot) { null -> null; 0 -> m.teamA; 1 -> m.teamB; else -> return null }
        if (winner != null && winner == m.winner) {
            if (how == MatchEnd.PLAYED || how == m.how) return null
            // On the final the change still names the champion (fix round 1): every change of the final does.
            return LadderChange(listOf(m.copy(how = how)), if (m.feedsMatch == null) winner else null)
        }
        val fixed = if (winner == null) m.copy(status = MatchStatus.PENDING, winner = null, how = null)
        else m.copy(winner = winner, how = how)
        val fed = m.feedsMatch?.let { id -> t.matches.firstOrNull { it.id == id } }?.let { f ->
            val sided = if (m.index % 2 == 0) f.copy(teamA = winner) else f.copy(teamB = winner)
            if (sided.status == MatchStatus.CALLED) sided.copy(status = MatchStatus.PENDING) else sided
        }
        val changed = listOfNotNull(fixed, fed)
        return if (m.feedsMatch != null) LadderChange(changed, null)
        else if (winner == null) LadderChange(changed, null, reopen = true)
        else LadderChange(changed, winner)
    }

    /**
     * The CHANGE RESULT sheet for [matchId] (Decision 4): "Change a against b", then "a WINS", "b WINS" and "PLAY
     * AGAIN", each with its confirmation's words. Null unless [correctable].
     */
    fun correctionSheet(t: TourneyBracket, matchId: String, text: HostText): CorrectionSheet? {
        if (!correctable(t, matchId)) return null
        val seats = seats(t, matchId) ?: return null
        val title = text.changeTitle.replace("{a}", seats[0].name).replace("{b}", seats[1].name)
        val m = t.matches.first { it.id == matchId }
        val winner = if (m.winner == m.teamA) 0 else 1
        val wins = if (m.feedsMatch == null) text.changeConfirmFinalWins else text.changeConfirmWins
        val options = seats.map {
            CorrectionOption(it.slot, text.changeWins.replace("{name}", it.name), text.changeConfirmTitle,
                wins.replace("{name}", it.name), current = it.slot == winner)
        } + CorrectionOption(null, text.changeAgain, text.changeConfirmTitle, text.changeConfirmAgain)
        return CorrectionSheet(title, options)
    }

    /** On a host relaunch: every `live` match back to `called` (it starts again from the beginning). Null when none is live. */
    fun relaunch(t: TourneyBracket): LadderChange? {
        val live = t.matches.filter { it.status == MatchStatus.LIVE }
        if (live.isEmpty()) return null
        return LadderChange(live.map { it.copy(status = MatchStatus.CALLED) }, null)
    }

    /**
     * The host's match panel:
     * - nothing called or live and a match left: NEXT MATCH;
     * - a match called: "NOW: a against b", a line per seat, START MATCH once every person's [SeatState.ready] (bots
     *   always are), else START_MATCH_WAITING; the replay line when [live] carries a REPLAY outcome, or the restarted
     *   line when [restarted] (phase 6, until START MATCH);
     * - a match live: the same title and seat lines, no button; the status line from [live]: "Starting in n" in the
     *   countdown, the live line (HP percent, m:ss left), then "a wins", "a wins by forfeit" or the replay line;
     * - nothing called or live, but [lastMatchId]'s outcome in [live]: NEXT MATCH with that result line kept;
     * - 2v2: only [HostText.twoVTwoLater] (null once the tournament has a champion);
     * - null when nothing is left to play (the champion is known) or the bracket can't be played.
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
    ): HostMatchPanel? {
        // A finished tournament has no panel in either format: the screens show the champion.
        if (t.champion != null || Bracket.champion(t.matches) != null) return null
        if (t.format != TourneyFormat.ONE_V_ONE) return HostMatchPanel(null, emptyList(), null, text.twoVTwoLater)
        val savingLine = when (saving) { SavingState.SAVING -> text.saving; SavingState.STILL_SAVING -> text.stillSaving; null -> null }
        val locked = saving != null
        val change = lastMatchId?.takeIf { correctable(t, it) }
        val m = current(t)
        if (m == null) {
            val next = Bracket.next(t.matches) ?: return null
            if (seats(t, next.id) == null) return null
            // The match just played ([lastMatchId], its outcome in [live]): its result line stays until NEXT MATCH is
            // pressed, beside the button for the match after it.
            val last = lastMatchId?.let { id -> live?.outcome?.let { o -> seats(t, id)?.let { s -> resultLine(o, s, text) } } }
            return HostMatchPanel(null, emptyList(), HostMatchButton.NEXT_MATCH, savingLine ?: last, changeResult = change, locked = locked)
        }
        val matchSeats = seats(t, m.id) ?: return null
        val byId = seats.associateBy { it.playerId }
        fun state(s: MatchSeat) = byId[s.playerId] ?: SeatState(s.playerId, false, true, null, null)
        fun ready(s: MatchSeat) = s.bot || state(s).ready
        // Task 1 review ruling 2: START MATCH needs every person ready and still connected.
        fun inAndReady(s: MatchSeat) = s.bot || (state(s).ready && state(s).connected)
        fun clockOut(s: MatchSeat) = !ready(s) && (state(s).noShowMsLeft?.let { it <= 0L } == true)
        val title = text.now.replace("{a}", matchSeats[0].name).replace("{b}", matchSeats[1].name)
        val lines = matchSeats.map {
            val st = state(it)
            val left = st.noShowMsLeft
            when {
                it.bot -> text.seatBot
                !st.connected -> text.seatLost
                st.ready -> text.seatReady
                left != null && left > 0L -> clock(text.seatNoShow, left)
                left != null -> clock(text.seatWaited, st.waitedMs ?: NO_SHOW_MS)
                else -> text.seatWaiting
            }.replace("{name}", it.name)
        }
        val final = m.feedsMatch == null
        val forfeit = matchSeats.map { s ->
            val other = matchSeats[1 - s.slot].name
            ForfeitOffer(
                s.slot, text.forfeitButton.replace("{name}", s.name), text.forfeitTitle.replace("{name}", s.name),
                (if (final) text.forfeitFinalMessage else text.forfeitMessage).replace("{other}", other), clockOut(s),
            )
        }
        if (m.status == MatchStatus.CALLED) {
            val allReady = matchSeats.all { inAndReady(it) }
            val status = when {
                restarted -> text.restartedLine
                live?.outcome?.let { it.winnerTeam == null } == true -> text.replayLine
                else -> null
            }
            return HostMatchPanel(title, lines, if (allReady) HostMatchButton.START_MATCH else HostMatchButton.START_MATCH_WAITING,
                savingLine ?: status, forfeit, restart = false, changeResult = change, locked = locked)
        }
        val status = live?.let { l ->
            val outcome = l.outcome
            when {
                outcome != null -> resultLine(outcome, matchSeats, text)
                l.countdown -> text.startingIn.replace("{n}", secondsUp(l.msLeft).toString())
                else -> {
                    clock(text.liveLine, l.msLeft).replace("{a}", matchSeats[0].name).replace("{b}", matchSeats[1].name)
                        .replace("{pa}", percent(l.hpPerMille.getOrNull(0)).toString())
                        .replace("{pb}", percent(l.hpPerMille.getOrNull(1)).toString())
                }
            }
        }
        // Live (the countdown too): RESTART MATCH; CHANGE RESULT waits for the panel's next result (the bracket view still offers it).
        return HostMatchPanel(title, lines, null, savingLine ?: status, forfeit, restart = true, changeResult = null, locked = locked)
    }

    // ---- helpers ----

    /** "{name} wins", "{name} wins by forfeit", or the replay line for a tie. */
    private fun resultLine(outcome: ArenaRoomResult, seats: List<MatchSeat>, text: HostText): String =
        outcome.winnerTeam?.let { w ->
            seats.getOrNull(w)?.let {
                (if (outcome.how == ArenaRoomEnd.FORFEIT) text.winsByForfeit else text.wins).replace("{name}", it.name)
            }
        } ?: text.replayLine

    /** [template]'s {m}:{ss} filled with [ms] in whole seconds, rounded up (as the live clock). */
    private fun clock(template: String, ms: Long): String {
        val secs = secondsUp(ms)
        return template.replace("{m}", (secs / 60).toString()).replace("{ss}", (secs % 60).toString().padStart(2, '0'))
    }

    /**
     * The match that is called or live (at most one, by [call]); the lowest in play order if a document holds more. The
     * host's match engine serves this one (Swift `TourneyHostRules.activeMatch`).
     */
    fun current(t: TourneyBracket): BracketMatch? =
        t.matches.filter { it.status == MatchStatus.CALLED || it.status == MatchStatus.LIVE }
            .minWithOrNull(compareBy({ it.round }, { it.index }))

    private fun move(t: TourneyBracket, matchId: String, from: MatchStatus, to: MatchStatus): LadderChange? {
        if (t.format != TourneyFormat.ONE_V_ONE) return null
        val m = t.matches.firstOrNull { it.id == matchId } ?: return null
        if (m.status != from) return null
        return LadderChange(listOf(m.copy(status = to)), null)
    }

    /** Whole seconds, rounded up (a clock showing 0 means it has run out). */
    private fun secondsUp(ms: Long): Long = (maxOf(ms, 0L) + 999L) / 1000L

    /** HP per mille as whole percent, rounded down; 0..100. */
    private fun percent(perMille: Int?): Int = ((perMille ?: 0) / 10).coerceIn(0, 100)
}
