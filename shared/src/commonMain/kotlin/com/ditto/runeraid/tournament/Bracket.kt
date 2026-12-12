package com.ditto.runeraid.tournament

import kotlinx.serialization.Serializable

@Serializable
enum class TourneyFormat(val teamSize: Int, val minPlayers: Int) { ONE_V_ONE(1, 2), TWO_V_TWO(2, 4) }

/** All sizes are in players. */
@Serializable
data class BracketFill(
    val registered: Int,
    val full: Boolean,        // registered is exactly a bracket size
    val nextSize: Int,        // the bracket to fill: smallest size >= registered (capped at 32)
    val missing: Int,         // nextSize - registered, 0 when full or over 32
    val smallerSize: Int?,    // largest size < registered, null if none
    val over: Int,            // registered - smallerSize, 0 when smallerSize is null
    val atCapacity: Boolean,  // registered >= 32: phones show "This tournament is full"
)

@Serializable
enum class MatchStatus(val wire: String) {
    PENDING("pending"), CALLED("called"), LIVE("live"), DONE("done");
    companion object { fun fromWire(w: String?): MatchStatus? = entries.firstOrNull { it.wire == w } }
}

/** How a match ended. TEST is a host test result (never from a played match; phase 8 records skip it). */
@Serializable
enum class MatchEnd(val wire: String) {
    PLAYED("played"), FORFEIT("forfeit"), TEST("test");
    companion object { fun fromWire(w: String?): MatchEnd? = entries.firstOrNull { it.wire == w } }
}

@Serializable
data class BracketMatch(
    val id: String,           // "r<round>m<index>", round from 1, index from 0: "r1m0"
    val round: Int, val index: Int,
    val teamA: String?, val teamB: String?,   // null until the feeding match is done
    val status: MatchStatus = MatchStatus.PENDING,
    val winner: String? = null, val how: MatchEnd? = null,
    val feedsMatch: String?,  // null for the final; winner of index i feeds index i/2, as teamA when i is even
)

object Bracket {
    const val MAX_PLAYERS = 32

    /** Bracket sizes in players: 1v1 2,4,8,16,32; 2v2 4,8,16,32. */
    fun sizes(format: TourneyFormat): List<Int> =
        generateSequence(2) { it * 2 }.takeWhile { it <= MAX_PLAYERS }.filter { it >= format.minPlayers }.toList()

    /** Never throws; a negative count counts as 0 and nextSize never exceeds 32. */
    fun fill(registered: Int, format: TourneyFormat): BracketFill =
        tournamentRule("fill", "count" field registered, "format" field format)

    fun matchCount(teams: Int): Int = teams - 1

    /**
     * Every round's matches; round 1 teams come from a seeded Fisher-Yates shuffle of the ids sorted
     * (natural String order), neighbours paired, so the order the ids arrive in never changes the bracket.
     */
    @Throws(IllegalArgumentException::class)
    fun draw(teamIds: List<String>, seed: Long): List<BracketMatch> =
        tournamentRule("draw", "teams" field teamIds, "seed" field seed)

    /** The next match to play: not DONE, both teams known; lowest round, then lowest index. */
    fun next(matches: List<BracketMatch>): BracketMatch? =
        tournamentRule("next", "matches" field matches)

    /** Records a result. Any refused call (unknown match, already done, teams not known, winner not in it) returns [matches] unchanged. */
    fun advance(matches: List<BracketMatch>, matchId: String, winner: String, how: MatchEnd): List<BracketMatch> =
        tournamentRule("advance", "matches" field matches, "match" field matchId, "winner" field winner, "how" field how)

    fun champion(matches: List<BracketMatch>): String? =
        tournamentRule("champion", "matches" field matches)

    /** Matches not yet done (ready or still waiting for a feeder) ordered before this team's next one; null if the team is out or is the champion. */
    fun matchesBefore(matches: List<BracketMatch>, teamId: String): Int? =
        tournamentRule("before", "matches" field matches, "team" field teamId)

}
