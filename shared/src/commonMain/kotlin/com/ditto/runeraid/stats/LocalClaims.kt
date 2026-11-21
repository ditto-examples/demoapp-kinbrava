package com.ditto.runeraid.stats

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * One of this phone's own claim codes, kept on the phone only (never synced): the code itself (display form), which
 * record it belongs to, and the player's own row as the phone saw it, so a player who left early can still show it.
 * [kind]: [RecordKind] wire ("run" / "arena"). [recordId]: the run id (PhaseChange.run_id; empty from an older host)
 * or the Arena match id. [hostCode]: the Raid host's device code (empty for the Arena). The result fields stay null
 * until the phone sees the end (a player who left early keeps the code without them).
 * Android keeps the list in SharedPreferences (`ClaimCodeHistory`); the Swift twin is RRFormat's `LocalClaim`.
 */
@Serializable
data class LocalClaim(
    val code: String,
    val kind: String,
    val recordId: String = "",
    val hostCode: String = "",
    val heroId: String = "",
    val characterName: String = "",
    val classId: String = "",
    val portraitId: Int = 0,
    val eventName: String? = null,
    val tableLabel: String? = null,
    val atMs: Long = 0,
    /** Run: "won" / "lost" / "ended"; Arena: "win" / "lose" / "draw". */
    val outcome: String? = null,
    val score: Int? = null,
    val damage: Int? = null,
    val healing: Int? = null,
    val saves: Int? = null,
    val hpLeft: Int? = null,
    val opponentName: String? = null,
)

/** The phone's code list as one JSON string (newest last), tolerant of unknown fields and a broken value. */
object LocalClaims {
    /** The most codes a phone keeps (the oldest go first). */
    const val MAX = 100

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
    private val serializer = ListSerializer(LocalClaim.serializer())

    fun toJson(list: List<LocalClaim>): String = json.encodeToString(serializer, list.takeLast(MAX))

    /** The saved list; an empty or unreadable value is an empty list. */
    fun fromJson(s: String?): List<LocalClaim> =
        if (s.isNullOrBlank()) emptyList() else runCatching { json.decodeFromString(serializer, s) }.getOrDefault(emptyList())

    /**
     * The codes MY CODES shows: only those of the selected hero ([heroId], `HeroCharacter.id`), in [list]'s order. No
     * hero selected (null or blank) shows none, so a shared booth phone never hands the previous player's codes to the
     * next one. CLEAR PLAYERS still removes them all. Twin of RRFormat's `ClaimCodeHistory.forHero`.
     */
    fun forHero(list: List<LocalClaim>, heroId: String?): List<LocalClaim> =
        if (heroId.isNullOrBlank()) emptyList() else list.filter { it.heroId == heroId }

    /** [list] with [entry] added, or replacing the entry with the same code. */
    fun upsert(list: List<LocalClaim>, entry: LocalClaim): List<LocalClaim> {
        val i = list.indexOfFirst { it.code == entry.code }
        return (if (i < 0) list + entry else list.toMutableList().also { it[i] = entry }).takeLast(MAX)
    }
}
