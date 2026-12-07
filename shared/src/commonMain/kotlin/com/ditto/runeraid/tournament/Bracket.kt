package com.ditto.runeraid.tournament

import com.ditto.runeraid.rules.SeededRng

enum class TourneyFormat(val teamSize: Int, val minPlayers: Int) { ONE_V_ONE(1, 2), TWO_V_TWO(2, 4) }

/** All sizes are in players. */
data class BracketFill(
    val registered: Int,
    val full: Boolean,        // registered is exactly a bracket size
    val nextSize: Int,        // the bracket to fill: smallest size >= registered (capped at 32)
    val missing: Int,         // nextSize - registered, 0 when full or over 32
    val smallerSize: Int?,    // largest size < registered, null if none
    val over: Int,            // registered - smallerSize, 0 when smallerSize is null
    val atCapacity: Boolean,  // registered >= 32: phones show "This tournament is full"
)

enum class MatchStatus(val wire: String) {
    PENDING("pending"), CALLED("called"), LIVE("live"), DONE("done");
    companion object { fun fromWire(w: String?): MatchStatus? = entries.firstOrNull { it.wire == w } }
}

/** How a match ended. TEST is a host test result (never from a played match; phase 8 records skip it). */
enum class MatchEnd(val wire: String) {
    PLAYED("played"), FORFEIT("forfeit"), TEST("test");
    companion object { fun fromWire(w: String?): MatchEnd? = entries.firstOrNull { it.wire == w } }
}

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
    fun fill(registered: Int, format: TourneyFormat): BracketFill {
        val n = maxOf(registered, 0)
        val sizes = sizes(format)
        val next = sizes.firstOrNull { it >= n } ?: MAX_PLAYERS
        val smaller = sizes.lastOrNull { it < n }
        return BracketFill(
            registered = n,
            full = n in sizes,
            nextSize = next,
            missing = maxOf(next - n, 0),
            smallerSize = smaller,
            over = if (smaller == null) 0 else n - smaller,
            atCapacity = n >= MAX_PLAYERS,
        )
    }

    fun matchCount(teams: Int): Int = teams - 1

    /**
     * Every round's matches; round 1 teams come from a seeded Fisher-Yates shuffle of the ids sorted
     * (natural String order), neighbours paired, so the order the ids arrive in never changes the bracket.
     */
    @Throws(IllegalArgumentException::class)
    fun draw(teamIds: List<String>, seed: Long): List<BracketMatch> {
        val n = teamIds.size
        require(n in 2..MAX_PLAYERS && (n and (n - 1)) == 0) { "A bracket needs 2, 4, 8, 16 or 32 teams, not $n" }
        require(teamIds.toSet().size == n) { "Team ids must be distinct" }
        val order = teamIds.sorted().toMutableList()
        val rng = SeededRng(seed)
        for (i in n - 1 downTo 1) {
            val j = rng.nextInt(i + 1)
            val t = order[i]; order[i] = order[j]; order[j] = t
        }
        val rounds = countRounds(n)
        val out = ArrayList<BracketMatch>()
        var matchesInRound = n / 2
        for (round in 1..rounds) {
            for (index in 0 until matchesInRound) {
                out += BracketMatch(
                    id = matchId(round, index), round = round, index = index,
                    teamA = if (round == 1) order[index * 2] else null,
                    teamB = if (round == 1) order[index * 2 + 1] else null,
                    feedsMatch = if (round == rounds) null else matchId(round + 1, index / 2),
                )
            }
            matchesInRound /= 2
        }
        return out
    }

    /** The next match to play: not DONE, both teams known; lowest round, then lowest index. */
    fun next(matches: List<BracketMatch>): BracketMatch? =
        matches.filter { it.ready() }.minWithOrNull(compareBy({ it.round }, { it.index }))

    /** Records a result. Any refused call (unknown match, already done, teams not known, winner not in it) returns [matches] unchanged. */
    fun advance(matches: List<BracketMatch>, matchId: String, winner: String, how: MatchEnd): List<BracketMatch> {
        val m = matches.firstOrNull { it.id == matchId } ?: return matches
        if (!m.ready() || (winner != m.teamA && winner != m.teamB)) return matches
        return matches.map {
            when (it.id) {
                m.id -> it.copy(status = MatchStatus.DONE, winner = winner, how = how)
                m.feedsMatch -> if (m.index % 2 == 0) it.copy(teamA = winner) else it.copy(teamB = winner)
                else -> it
            }
        }
    }

    fun champion(matches: List<BracketMatch>): String? =
        matches.firstOrNull { it.feedsMatch == null && it.status == MatchStatus.DONE }?.winner

    /** Matches not yet done (ready or still waiting for a feeder) ordered before this team's next one; null if the team is out or is the champion. */
    fun matchesBefore(matches: List<BracketMatch>, teamId: String): Int? {
        val order = compareBy<BracketMatch>({ it.round }, { it.index })
        val mine = matches.filter { it.status != MatchStatus.DONE && (it.teamA == teamId || it.teamB == teamId) }
            .minWithOrNull(order) ?: return null
        return matches.count { it.status != MatchStatus.DONE && order.compare(it, mine) < 0 }
    }

    private fun BracketMatch.ready() = status != MatchStatus.DONE && teamA != null && teamB != null
    private fun matchId(round: Int, index: Int) = "r${round}m$index"
    private fun countRounds(teams: Int): Int { var r = 0; var t = teams; while (t > 1) { t /= 2; r++ }; return r }
}
