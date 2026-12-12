package com.ditto.runeraid.tournament

import kotlinx.serialization.Serializable
import com.ditto.runeraid.rules.Balance

/**
 * The frozen bracket START writes: who plays (by player id), the teams (1v1: one per player), the matches, the champion
 * once known. [format] and [seed] are the tournament's ([Match] plays both formats, phase 7, and derives each match's stage
 * from the seed).
 */
@Serializable
data class TourneyBracket(
    val entrants: Map<String, FrozenEntrant>, val teams: Map<String, FrozenTeam>,
    val matches: List<BracketMatch>, val champion: String?,
    val format: TourneyFormat, val seed: Long,
)

@Serializable
enum class Side { A, B }

/** One match on a ladder. [a] / [b] are team names or "Winner of x / y" / "To be decided"; [next] is the match to play now; [mine] is on my path. */
@Serializable
data class LadderMatch(
    val id: String, val a: String, val b: String, val winner: Side?, val next: Boolean, val mine: Boolean,
    /** The match is live (its fight is on). */
    val live: Boolean = false,
    /** "UP" while the match is called, "LIVE" while it is live, else null ([next] is then the match after it). */
    val tag: String? = null,
    /**
     * The done match's line (phase 6, Decision 7): "{a} beat {b} by forfeit" ([PhoneText.beatByForfeit], winner first)
     * when it ended by [MatchEnd.FORFEIT]; null otherwise (the winner mark says who won).
     */
    val line: String? = null,
    /**
     * The player ids of side A's / side B's members (one in 1v1, two in 2v2), in team order; empty while that side is
     * still undecided. The booth looks each side's portraits up by them (plan 2026-12-04 Task 7).
     */
    val sideA: List<String> = emptyList(),
    val sideB: List<String> = emptyList(),
)

/** One round's matches. [title] is "ROUND n", the last round "FINAL". */
@Serializable
data class LadderRound(val title: String, val matches: List<LadderMatch>)

/** What the host's ladder shows. [championName] is null until the final is played (screens show `championTbd`). */
@Serializable
data class HostLadder(val title: String, val nextLine: String?, val championName: String?, val rounds: List<LadderRound>)

@Serializable
enum class LadderState { IN, OUT, CHAMPION, NOT_IN, OVER }

/**
 * What a phone's ladder shows; [path] is my matches (played and still to come) in play order. [up]: my match is called
 * or live (YOU'RE UP). [nowLine]: "Now playing: Vex against Mara" while someone else's match is live.
 */
@Serializable
data class PhoneLadder(
    val state: LadderState, val line: String, val partnerLine: String?, val nextLine: String?,
    val championLine: String?, val path: List<LadderMatch>, val rounds: List<LadderRound>,
    val up: PhoneUp?, val nowLine: String?,
    /** WATCH shows (phase 5, Decision 2): a match is called or live, mine is not, and [Match.canWatch]. */
    val canWatch: Boolean = false,
) {
    companion object {
        /**
         * The line a phone shows on its ladder when the booth changed its own last result (phase 6, Decision 7), from the
         * bracket it saw [before] and the one it sees [now]: my last match is the latest `done` match of mine in [before].
         * - it is `done` in [now] with another winner: "The booth changed your last result: {a} beat {b}." (the new
         *   winner first);
         * - it is no longer `done` (PLAY AGAIN): "The booth will replay your last match.";
         * - otherwise, with no [before], or when [playerId] is in no team: null. A match that just finished is not a
         *   change (it was not `done` before).
         */
        fun correctionLine(before: TourneyBracket?, now: TourneyBracket, playerId: String, text: PhoneText): String? =
            tournamentRule("correctionLine", "before" field before, "b" field now, "player" field playerId, "text" field text)
    }
}

/** My match is called ([live] false: "…is next. Stay close to the booth.") or live ("…is on."). */
@Serializable
data class PhoneUp(val matchId: String, val live: Boolean, val line: String)

/**
 * The matches a test result changed (the played match and the one it fed) and the champion when the final was played.
 * [reopen] (phase 6, Decision 4): PLAY AGAIN on the final; the writer (Swift `Tourney.resultDocument`) writes
 * `champion: null` and `status: "running"` (shared vector `V_RESULT_REOPEN_WRITE`), and [champion] is then null.
 */
@Serializable
data class LadderChange(val matches: List<BracketMatch>, val champion: String?, val reopen: Boolean = false)

/**
 * What a relaunched host shows for a running tournament before RESUME (phase 6, Decision 6): [title] "A TOURNAMENT IS
 * RUNNING", [line] "1V1 · 8 players · round 2 of 3", [next] "Next: Vex against Mara" or "Vex against Mara was playing
 * and will start again." (null when no match can be named).
 */
@Serializable
data class ResumeCard(val title: String, val line: String, val next: String?)

/** Tournament ladder rules (START, the bracket read back, ladder lines). Later tasks add to this object. */
object Ladder {
    private val matchIdForm = Regex("^r([1-9][0-9]*)m(0|[1-9][0-9]*)$")

    /**
     * A match's 1-based place in its round, from its id ("r1m0" → 1, "r2m1" → 2), for the booth's "MATCH {n}"
     * ([HostText.matchTitle]); null for an id not in that form.
     */
    fun matchNumber(matchId: String): Int? =
        matchIdForm.matchEntire(matchId)?.groupValues?.get(2)?.toIntOrNull()?.plus(1)

    /** A booth estimate (walk on, pick, change over), not a game number, so it is not in balance.json. */
    const val CHANGEOVER_MS = 40_000L

    /** START is offered only while registration is open and the counted entrants are exactly a bracket size. */
    fun canStart(v: RegistrationView): Boolean =
        v.tournament.status == TourneyStatus.REGISTRATION && Bracket.fill(v.accepted.size, v.tournament.format).full

    /** "16 players · 15 matches · about 55 minutes"; null unless [players] is a bracket size of [format]. */
    fun estimate(players: Int, format: TourneyFormat, balance: Balance): String? =
        tournamentRule("estimate", "count" field players, "format" field format, "balance" to tournamentBalance(balance))

    /**
     * Freezes the counted entrants into a bracket, or null unless [canStart] (the count may have changed since START
     * was shown). The waiting list is never frozen. 2v2 keeps the prebuilt teams and pairs [RegistrationView.toPair]
     * (fewest same-class teams); the draw is by [seedFor]. Never throws.
     */
    fun freeze(v: RegistrationView, balance: Balance): TourneyBracket? =
        tournamentRule("freeze", "view" field v, "balance" to tournamentBalance(balance))

    /**
     * The bracket read back from a running or finished document, or null unless it is whole: a power-of-two number of
     * teams (2..32) with `teams - 1` matches, every named team / winner a team, every team member an entrant, every
     * round-1 match with both teams, one final. Never throws; a phone shows "started" with no ladder for null.
     */
    fun bracketOf(t: TourneyDoc): TourneyBracket? =
        tournamentRule("bracket", "t" field t)

    /** [text]: the phone words the bracket's lines use (final review M12: never the global ones behind the caller's back). */
    fun host(t: TourneyDoc, text: PhoneText = Registration.phoneText): HostLadder? =
        tournamentRule("ladder", "t" field t, "text" field text)

    /**
     * The champions screen's line, "{team} beat {other} in the final" ([HostText.championsLine]), the final's winner
     * first; null until the tournament is done. Teams are named as [host] names them (hero names in 1v1).
     */
    fun championsLine(t: TourneyDoc, text: HostText = Registration.hostText): String? =
        tournamentRule("championsLine", "t" field t, "text" field text)

    fun phone(t: TourneyDoc, myPlayerId: String, text: PhoneText = Registration.phoneText): PhoneLadder? =
        tournamentRule("ladder", "t" field t, "player" field myPlayerId, "text" field text)

    /**
     * The host's entrant rows of a running or finished tournament, from the frozen bracket only (never the live entries:
     * a late REGISTER, a withdrawal or a hero change after START doesn't change them). In bracket order: round 1's
     * matches by index, side A's members then side B's. Frozen name, class, portrait and bot tag; in 2v2 the team line is
     * the drawn or prebuilt team ("Team: Vex & Mara"), in 1v1 "". Never over the limit (the waiting list isn't frozen).
     * Empty unless [bracketOf] reads a whole bracket. Never throws.
     */
    fun hostRows(t: TourneyDoc, balance: Balance): List<HostRow> =
        tournamentRule("hostRows", "t" field t, "balance" to tournamentBalance(balance))

    /** "Started · round 1 of 3", "Started · the final", "Over · Champion: Vex"; "Started" / "Over" when no bracket can be read. */
    fun lobbyLine(t: TourneyDoc): String? =
        tournamentRule("lobbyLine", "t" field t)

    /**
     * Records up to [count] results (all when negative) in play order as [MatchEnd.TEST]: the team with a person beats a
     * team of bots (the reverse with [botsWin]); otherwise a seeded coin per match ([seedFor] "test:<id>"). Null when
     * nothing was recorded (no whole running bracket, nothing left to play, count 0).
     */
    fun testAdvance(t: TourneyDoc, count: Int, botsWin: Boolean): LadderChange? =
        tournamentRule("testAdvance", "t" field t, "count" field count, "botsWin" field botsWin)

    /**
     * The RESUME card (phase 6, Decision 6) of a running tournament; null once it has a champion (in the document or in
     * its matches). The round is the called or live match's, else [Bracket.next]'s, else the last round. [ResumeCard.next]
     * names the called match ("Next: …"), a live one as interrupted (a relaunch starts it again), else [Bracket.next].
     */
    fun resumeCard(t: TourneyBracket, text: HostText): ResumeCard? =
        tournamentRule("resumeCard", "b" field t, "text" field text)

    /**
     * One seed per use, derived from the tournament seed: [use] is "pair", "draw", "test:<matchId>", "arena:<matchId>" ([Match.stageSeed]).
     * Result is in 1..2^62; FNV-1a over the UTF-8 bytes written out, so no platform hashCode.
     */
    fun seedFor(seed: Long, use: String): Long =
        tournamentRule("seedFor", "seed" field seed, "use" field use)

}
