package com.ditto.runeraid.tournament

import kotlinx.serialization.Serializable
import com.ditto.runeraid.rules.SeededRng

/**
 * One registered device. registeredAtMs is its place in line for a code (the registration view passes the entry's
 * `registeredAt`, the order the host counts in, fix6, so a counted taker is always ahead of one on the waiting list).
 * teamCode "" = solo. creator: this entry made the code (CREATE A TEAM): it always keeps its team.
 */
@Serializable
data class TourneyEntry(
    val playerId: String, val classId: String, val teamCode: String = "", val registeredAtMs: Long = 0,
    val creator: Boolean = false,
)

/** id: the member playerIds sorted and joined with "+" (1v1: the playerId). */
@Serializable
data class TourneyTeam(val id: String, val members: List<String>, val prebuilt: Boolean)

/** A team's name on every screen: its members' hero names in member order, "Vex & Mara" (1v1: the hero name). */
object TeamName {
    fun of(names: List<String>): String = names.joinToString(" & ")
}

@Serializable
data class TeamDraw(
    val teams: List<TourneyTeam>,
    val demoted: List<String>,   // playerIds that typed a code already taken by two earlier entries: paired as solos
)

object Teams {
    const val CODE_ALPHABET = "ACDEFHJKMNPRTUVWXY"
    const val CODE_LENGTH = 4

    /** Trim and upper-case; "" unless the result is exactly 4 letters of [CODE_ALPHABET]. */
    fun normalizeCode(typed: String): String =
        tournamentRule("normalizeCode", "code" field typed)

    /**
     * A random free code. Callers pass the codes of one tournament's entries (a few dozen at most), so a free
     * code is found almost at once; with every code taken this never returns.
     */
    fun makeCode(rng: SeededRng, taken: Set<String>): String {
        while (true) {
            val code = CharArray(CODE_LENGTH) { CODE_ALPHABET[rng.nextInt(CODE_ALPHABET.length)] }.concatToString()
            if (code !in taken) return code
        }
    }

    /** Registration view: complete prebuilt teams, and everyone still to be paired (solos, half teams, demoted). */
    fun prebuilt(entries: List<TourneyEntry>): Pair<List<TourneyTeam>, List<TourneyEntry>> {
        val (teams, rest, _) = split(entries)
        return teams to rest
    }

    /** Requires an even count. Mixes classes: fewest same-class teams possible. Input order doesn't matter. */
    @Throws(IllegalArgumentException::class)
    fun pairSolos(solos: List<TourneyEntry>, seed: Long): List<TourneyTeam> =
        tournamentRule("pairSolos", "entries" field solos, "seed" field seed)

    @Throws(IllegalArgumentException::class)
    fun draw(entries: List<TourneyEntry>, format: TourneyFormat, seed: Long): TeamDraw {
        require(Bracket.fill(entries.size, format).full) { "${entries.size} players do not fill a bracket" }
        if (format == TourneyFormat.ONE_V_ONE) {
            return TeamDraw(entries.sortedBy { it.playerId }.map { team(listOf(it.playerId), prebuilt = false) }, emptyList())
        }
        val (teams, rest, demoted) = split(entries)
        return TeamDraw(teams + pairSolos(rest, seed), demoted)
    }

    /** Fewest same-class teams any pairing of these classes can have. */
    fun fewestSameClass(classIds: List<String>): Int {
        val largest = classIds.groupingBy { it }.eachCount().values.maxOrNull() ?: 0
        return maxOf(0, (largest - (classIds.size - largest)) / 2)
    }

    /** Who holds a code first: its creator, then by [TourneyEntry.registeredAtMs], then by playerId. */
    val takeOrder: Comparator<TourneyEntry> = compareBy({ !it.creator }, { it.registeredAtMs }, { it.playerId })

    private fun team(members: List<String>, prebuilt: Boolean): TourneyTeam {
        val sorted = members.sorted()
        return TourneyTeam(sorted.joinToString("+"), sorted, prebuilt)
    }

    /**
     * Prebuilt teams, entries left to pair (by playerId), and the demoted playerIds (by playerId). A code's team is its
     * creator (if it is among them) and the earliest other taker: creators first, then by [TourneyEntry.registeredAtMs],
     * then by playerId, so a joiner whose clock runs behind can never push the creator out of the code it gave out.
     * Entries without the flag (older builds) keep the order by time.
     */
    private fun split(entries: List<TourneyEntry>): Triple<List<TourneyTeam>, List<TourneyEntry>, List<String>> =
        tournamentRule<TeamSplit>("split", "entries" field entries).let { Triple(it.teams, it.rest, it.demoted) }
}

@Serializable
private data class TeamSplit(val teams: List<TourneyTeam>, val rest: List<TourneyEntry>, val demoted: List<String>)
