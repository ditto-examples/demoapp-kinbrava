package com.ditto.runeraid.tournament

import com.ditto.runeraid.docs.DocJson
import com.ditto.runeraid.docs.DocJson.bool
import com.ditto.runeraid.docs.DocJson.int
import com.ditto.runeraid.docs.DocJson.long
import com.ditto.runeraid.docs.DocJson.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A tournament's `status` on the wire. Phase 2 writes only [REGISTRATION] and [CANCELLED]. */
enum class TourneyStatus(val wire: String) {
    REGISTRATION("registration"), RUNNING("running"), DONE("done"), CANCELLED("cancelled");

    companion object {
        fun fromWire(wire: String?): TourneyStatus? = entries.firstOrNull { it.wire == wire }
    }
}

/** One frozen entrant of a running tournament (`entrants[playerId]`). `name` is frozen already resolved (never blank). */
data class FrozenEntrant(
    val playerId: String, val heroId: String, val name: String, val heroClass: String,
    val portraitId: Int, val deviceCode: String, val bot: Boolean,
)

/** One frozen team (`teams[id]`). In 1v1 it is derived by the reader: id = playerId, one member, the entrant's name. */
data class FrozenTeam(val id: String, val members: List<String>, val name: String)

/**
 * One `tournaments` document: the registration fields and, once the host pressed START, the frozen bracket.
 *
 * Written only by the host that opened it (one writer per document), so every scalar is a plain REGISTER: no two
 * devices ever write the same field, and last-write-wins never has to pick between writers (data-modeling
 * `crdt-types.md` REGISTER: "a single-writer field"). The host writes the full registration document (every field
 * except `removed`) on OPEN REGISTRATION and on a relaunch that re-adopts it (`hostPeerKey` can change), then only
 * partial documents: `{_id, status, updatedAt}` on CANCEL and `{_id, removed: {playerId: atMs}, updatedAt}` on REMOVE.
 * **A relaunch's full rewrite must keep `createdAt`, `seed` and `status` from the existing document** (the host builds
 * it from the document it read, never from fresh values), or the place in time, the draw and a cancel would change.
 *
 * - `_id {eventId: "dev", tournamentId}`: composite object id (data-modeling best-practices "`_id` design"): the event
 *   is the scope every device subscribes by (`WHERE _id.eventId = :eventId`), the tournament id is a lowercase UUID
 *   so hosts never coordinate. Neither part is copied into the body.
 * - `removed` is a MAP keyed by player id (value: removal time, ms), not an array or a REGISTER object: each REMOVE's
 *   partial `INSERT … ON ID CONFLICT DO UPDATE` of `{removed: {p9: t}}` merges per key and keeps the other keys (skill:
 *   "a MAP overwrite keeps omitted keys"). Only the removal document writes `removed`; the full registration document
 *   leaves it out, so no rewrite can ever un-remove a player (SKILL-FINDING SF-026: the skills never say how an empty `{}` merges
 *   under DO UPDATE, so the design does not depend on it). A document without `removed` reads as no removals. There is no
 *   un-remove, so no key is ever `UNSET`.
 * - `rules` / `protocol`: null when missing (a document from a build before the field): such a tournament reads as
 *   "needs update", never as a match.
 * - `seed` is random in 1…2³¹−1 so every JSON number reader (Swift, Kotlin, Ditto tools) holds it exactly.
 * - Times are epoch ms (as `arenaMatches` and the stats records; the spec's ISO-8601 is overruled by the plan).
 * - Size: a registration document is well under 1 KB, fine over Bluetooth (data-modeling `performance.md`: keep
 *   documents in the single-digit-KB range on BLE). Entries live in their own collection, so the host's document
 *   does not grow with registrations; the frozen `entrants` / `matches` maps add at most 32 / 31 rows (the START
 *   document of 32 players measures under 12 KiB, test-pinned in `TourneyDocsTests`).
 *
 * The frozen bracket (phase 3), all written by the host only:
 * - **START writes** (one `INSERT … ON ID CONFLICT DO UPDATE`): `status: "running"`, `entrants`, `teams` (2v2 only),
 *   `matches` (round, index, status "pending", `feedsMatch`, and `teamA` / `teamB` only for round 1; nil fields are
 *   left out), `startedAt`, `updatedAt`. A relaunch that re-adopts a running tournament writes only `hostPeerKey`,
 *   `hostName`, `updatedAt`.
 * - **A result writes** (`INSERT … DO UPDATE` of a partial document): `matches` with only the changed matches (every
 *   field of each, nil as null), `updatedAt`, and on the final `champion` + `status: "done"`.
 * - `entrants`, `teams` and `matches` are MAPs keyed by player / team / match id, never arrays: an array is one
 *   last-write-wins register at every depth, so a result touching one match would rewrite all of them (data-modeling
 *   skill "Decisions that prevent data loss" 1 and 3). With keyed MAPs the per-key merge of DO UPDATE changes
 *   `matches.r1m0` and leaves every other match, entrant and team alone (SF-026 covers how the merge treats the maps;
 *   we only ever send non-empty ones). Ids are `r<round>m<index>`, so nothing about order is stored in the key order:
 *   the reader sorts matches by (round, index).
 * - A 1v1 document has no `teams` (a team is its player); the reader derives them. In 2v2 a team naming a member
 *   that is not an entrant is dropped.
 * - The reader is tolerant and never throws: an entrant without `name`, `heroClass` or `portraitId`, a match
 *   without `round` / `index` or with an unknown `status`, and a map of the wrong JSON type are dropped. Whether the
 *   rest is a usable bracket is `Ladder.bracketOf`'s call.
 */
data class TourneyDoc(
    val tournamentId: String, val hostPeerKey: String, val hostName: String,
    val format: TourneyFormat, val status: TourneyStatus,
    val rules: Int?, val protocol: Int?,          // null = missing: "needs update"
    val eventName: String, val tableLabel: String,
    val seed: Long,
    val removed: Map<String, Long>,               // playerId -> removedAt ms
    val createdAtMs: Long, val updatedAtMs: Long,
    // The frozen bracket: empty / null in a registration document.
    val entrants: Map<String, FrozenEntrant> = emptyMap(),
    val teams: Map<String, FrozenTeam> = emptyMap(),
    val matches: List<BracketMatch> = emptyList(),    // sorted by (round, index)
    val champion: String? = null,
    val startedAtMs: Long? = null,
)

/**
 * One `tournamentEntries` document. teamCode "" = solo (and always "" in 1v1). teamAtMs: when the current teamCode
 * was written.
 *
 * Written only by the phone whose `playerId` is in the `_id` (one writer per document; the test-only exception is a
 * `bot` entry, which the host writes for `RR_TOURNEY_BOTS` and nobody else touches), so every field is a plain
 * REGISTER and the phone always writes the full document with `INSERT … ON ID CONFLICT DO UPDATE`.
 *
 * - `_id {tournamentId, playerId}`: composite object id; "one hero per device" is a property of the data, since a
 *   second REGISTER updates the same document. Neither part is copied into the body.
 * - A withdrawal is the soft delete `withdrawn: true` (data-modeling best-practices "Soft delete"), never a DQL
 *   `DELETE`: a phone offline past the tombstone window could otherwise bring the entry back.
 * - Fields added after the spec (`protocol`, `teamAt`, `bot`, `teamCreator`) read with safe defaults when missing (skill:
 *   "add new fields with defaults; never change a field's type"): `teamAtMs` = `registeredAtMs`, `bot` = false,
 *   `withdrawn` = false, `teamCode` = "", `teamCreator` = false, `rules` / `protocol` = null ("needs update").
 * - `teamCreator`: this entry made its `teamCode` with CREATE A TEAM (kept while the code is kept, false with no code). The
 *   creator always keeps its team ([Teams] ranks it first), whatever the phones' clocks say; an entry from an older build
 *   reads false, so its code is taken by the place in line alone (`registeredAt`, fix6).
 * - `registeredAt` / `teamAt` are the phone's clock, never below the tournament's `createdAt` and never below what the
 *   phone already sees ([Registration.nextEntry]), so every device that holds the tournament also subscribes to the entry.
 */
data class TourneyEntryDoc(
    val tournamentId: String, val playerId: String,
    val heroId: String, val name: String, val heroClass: String, val portraitId: Int,
    val peerKey: String, val deviceCode: String,
    val registeredAtMs: Long, val withdrawn: Boolean,
    val rules: Int?, val protocol: Int?,
    val teamCode: String, val teamAtMs: Long,
    val bot: Boolean,
    val teamCreator: Boolean = false,
)

/**
 * The two tournament collections' names, wire words, readers and the entry's write document. The Swift twin is
 * RRFormat's `TourneyDocs.swift` (`Tourney.*`, write documents only); both are tested against the same JSON vectors
 * (`TourneyDocsTest`, `TourneyDocsTests.swift`). Change both together.
 *
 * Every document carries `v` = [VERSION]. Read with `item.jsonString()` and [tournamentFromJson] / [entryFromJson];
 * a reader never throws: a document that isn't a valid tournament or entry reads as null and is skipped. Callers log
 * each skipped document once with [idForLog], e.g. `tourney: skipped tournamentEntries {"playerId":…,"tournamentId":…}`.
 */
object TourneyDocs {
    const val TOURNAMENTS = "tournaments"
    const val ENTRIES = "tournamentEntries"
    const val EVENT_ID = "dev"
    const val VERSION = 1

    fun formatWire(f: TourneyFormat): String = when (f) {
        TourneyFormat.ONE_V_ONE -> "1v1"
        TourneyFormat.TWO_V_TWO -> "2v2"
    }

    /** Exact words only ("2V2" is not a format). */
    fun formatOf(wire: String?): TourneyFormat? = TourneyFormat.entries.firstOrNull { formatWire(it) == wire }

    /** Null: not JSON, no `_id.tournamentId`, an unknown format or status, or a missing host / seed / creation time. */
    fun tournamentFromJson(json: String): TourneyDoc? = DocJson.parse(json)?.let(::tournament)

    /**
     * Null: not JSON, no `_id.tournamentId` / `_id.playerId`, or a missing field every entry has had since `v` 1 and
     * that the rules need (hero id, name, class, portrait, registeredAt). `peerKey` and `deviceCode` default to "";
     * later fields default too (see [TourneyEntryDoc]).
     */
    fun entryFromJson(json: String): TourneyEntryDoc? = DocJson.parse(json)?.let(::entry)

    /** A skipped document's `_id` as compact JSON for a log line: "(no _id)" without one, "(not JSON)" for broken text. */
    fun idForLog(json: String): String {
        val o = DocJson.parse(json) ?: return "(not JSON)"
        return o["_id"]?.toString() ?: "(no _id)"
    }

    /**
     * Every field, for `INSERT INTO tournamentEntries DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE`. A null `rules` /
     * `protocol` is written as null, not left out: DO UPDATE keeps keys a document leaves out, so leaving one out
     * could keep an older write's value.
     */
    fun entryWriteDocument(e: TourneyEntryDoc): Map<String, Any?> = mapOf(
        "_id" to mapOf("tournamentId" to e.tournamentId, "playerId" to e.playerId),
        "v" to VERSION,
        "heroId" to e.heroId,
        "name" to e.name,
        "heroClass" to e.heroClass,
        "portraitId" to e.portraitId,
        "peerKey" to e.peerKey,
        "deviceCode" to e.deviceCode,
        "registeredAt" to e.registeredAtMs,
        "withdrawn" to e.withdrawn,
        "rules" to e.rules,
        "protocol" to e.protocol,
        "teamCode" to e.teamCode,
        "teamAt" to e.teamAtMs,
        "bot" to e.bot,
        "teamCreator" to e.teamCreator,
    )

    private fun tournament(o: JsonObject): TourneyDoc? {
        val id = o["_id"] as? JsonObject ?: return null
        val createdAt = o.long("createdAt") ?: return null
        val format = formatOf(o.str("format")) ?: return null
        val entrants = entrants(o["entrants"])
        return TourneyDoc(
            tournamentId = id.str("tournamentId") ?: return null,
            hostPeerKey = o.str("hostPeerKey") ?: return null,
            hostName = o.str("hostName") ?: return null,
            format = format,
            status = TourneyStatus.fromWire(o.str("status")) ?: return null,
            rules = o.int("rules"),
            protocol = o.int("protocol"),
            eventName = o.str("eventName") ?: "",
            tableLabel = o.str("tableLabel") ?: "",
            seed = o.long("seed") ?: return null,
            // Missing (the full registration document never writes it): no removals. A key whose value isn't a whole
            // number (a broken or future writer) is dropped, not the whole document.
            removed = (o["removed"] as? JsonObject).orEmpty()
                .mapNotNull { (k, v) -> (v as? JsonPrimitive)?.let(DocJson::longOf)?.let { k to it } }.toMap(),
            createdAtMs = createdAt,
            updatedAtMs = o.long("updatedAt") ?: createdAt,
            entrants = entrants,
            teams = if (format == TourneyFormat.ONE_V_ONE) entrants.mapValues { (k, e) -> FrozenTeam(k, listOf(k), e.name) }
            else teams(o["teams"], entrants),
            matches = matches(o["matches"]),
            champion = o.str("champion"),
            startedAtMs = o.long("startedAt"),
        )
    }

    private fun entrants(e: kotlinx.serialization.json.JsonElement?): Map<String, FrozenEntrant> =
        (e as? JsonObject).orEmpty().mapNotNull { (playerId, v) ->
            val x = v as? JsonObject ?: return@mapNotNull null
            playerId to FrozenEntrant(
                playerId = playerId, heroId = x.str("heroId") ?: "",
                name = x.str("name") ?: return@mapNotNull null,
                heroClass = x.str("heroClass") ?: return@mapNotNull null,
                portraitId = x.int("portraitId") ?: return@mapNotNull null,
                deviceCode = x.str("deviceCode") ?: "", bot = x.bool("bot") ?: false,
            )
        }.toMap()

    private fun teams(e: kotlinx.serialization.json.JsonElement?, entrants: Map<String, FrozenEntrant>): Map<String, FrozenTeam> =
        (e as? JsonObject).orEmpty().mapNotNull { (id, v) ->
            val x = v as? JsonObject ?: return@mapNotNull null
            val members = (x["members"] as? kotlinx.serialization.json.JsonArray)?.map {
                (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return@mapNotNull null
            } ?: return@mapNotNull null
            if (members.isEmpty() || members.any { it !in entrants }) return@mapNotNull null
            id to FrozenTeam(id, members, x.str("name") ?: members.joinToString(" & ") { entrants.getValue(it).name })
        }.toMap()

    private fun matches(e: kotlinx.serialization.json.JsonElement?): List<BracketMatch> =
        (e as? JsonObject).orEmpty().mapNotNull { (id, v) ->
            val x = v as? JsonObject ?: return@mapNotNull null
            BracketMatch(
                id = id, round = x.int("round") ?: return@mapNotNull null, index = x.int("index") ?: return@mapNotNull null,
                teamA = x.str("teamA"), teamB = x.str("teamB"),
                status = MatchStatus.fromWire(x.str("status")) ?: return@mapNotNull null,
                winner = x.str("winner"), how = MatchEnd.fromWire(x.str("how")), feedsMatch = x.str("feedsMatch"),
            )
        }.sortedWith(compareBy({ it.round }, { it.index }))

    private fun entry(o: JsonObject): TourneyEntryDoc? {
        val id = o["_id"] as? JsonObject ?: return null
        val registeredAt = o.long("registeredAt") ?: return null
        return TourneyEntryDoc(
            tournamentId = id.str("tournamentId") ?: return null,
            playerId = id.str("playerId") ?: return null,
            heroId = o.str("heroId") ?: return null,
            name = o.str("name") ?: return null,
            heroClass = o.str("heroClass") ?: return null,
            portraitId = o.int("portraitId") ?: return null,
            peerKey = o.str("peerKey") ?: "",
            deviceCode = o.str("deviceCode") ?: "",
            registeredAtMs = registeredAt,
            withdrawn = o.bool("withdrawn") ?: false,
            rules = o.int("rules"),
            protocol = o.int("protocol"),
            teamCode = o.str("teamCode") ?: "",
            teamAtMs = o.long("teamAt") ?: registeredAt,
            bot = o.bool("bot") ?: false,
            teamCreator = o.bool("teamCreator") ?: false,
        )
    }
}
