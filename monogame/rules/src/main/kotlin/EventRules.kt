package com.ditto.runeraid.desktop

import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.stats.*
import com.ditto.runeraid.tournament.*
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser

// One local request per line. Only the game's existing documents and envelopes travel over Ditto.
internal object EventRules {
    private val json = GsonBuilder().serializeNulls().create()
    private const val protocol = 13
    private val balance = Balance.default
    // The event worker processes requests sequentially. Only the current code's digest is reusable.
    private var lastCodeHash: Pair<String, String>? = null
    private fun JsonObject.string(key: String) = get(key)?.takeUnless { it.isJsonNull }?.asString.orEmpty()
    private fun JsonObject.docs(key: String) = getAsJsonArray(key)?.map { it.toString() }.orEmpty()

    fun serve() {
        System.`in`.bufferedReader().forEachLine { line ->
            val result = runCatching { apply(JsonParser.parseString(line).asJsonObject) }
            println(json.toJson(result.fold({ mapOf("value" to it) }, { mapOf("error" to (it.message ?: "Invalid request")) })))
        }
    }

    private fun apply(q: JsonObject): Any? {
        val action = q.string("action")
        if ((action != "lookup" && action != "claim") || q.string("method") != "code") lastCodeHash = null
        val now = System.currentTimeMillis()
        if (action == "code") {
            val code = ClaimCode.generate()
            return mapOf("code" to code, "hash" to ClaimCode.digestOf(code))
        }
        if(action=="arenaRecord") {
            val record=json.fromJson(q["record"],ArenaRecord::class.java)
            return RecordDocs.arenaWriteDocument(record)
        }
        if (action in listOf("rank", "lookup", "claim")) return records(q, action, now)
        val tournaments = q.docs("tournaments").mapNotNull(TourneyDocs::tournamentFromJson)
        val entries = q.docs("entries").mapNotNull(TourneyDocs::entryFromJson)
        if(action.startsWith("booth/")) return BoothRules.apply(q,tournaments,entries,now)
        val player = q.string("player")
        if (action == "followHero") {
            val hero = json.fromJson(q.getAsJsonObject("hero"), EntryHero::class.java)
            val own = entries.filter { it.playerId == player && !it.withdrawn }.associateBy { it.tournamentId }
            return tournaments.mapNotNull { t ->
                val entry = own[t.tournamentId] ?: return@mapNotNull null
                if (t.status != TourneyStatus.REGISTRATION || t.rules != balance.version || t.protocol != protocol ||
                    entry.rules != t.rules || entry.protocol != t.protocol) return@mapNotNull null
                if (entry.heroId == hero.heroId && entry.name == hero.name && entry.heroClass == hero.heroClass &&
                    entry.portraitId == hero.portraitId) return@mapNotNull null
                val view = Registration.view(t, entries)
                if ((view.accepted + view.overLimit).none { it.playerId == player }) return@mapNotNull null
                val update = Registration.nextEntry(entry, t.tournamentId, player, hero, null, false, balance.version,
                    protocol, now, view, false)
                // Update only the hero columns. A late rename must preserve a team change or withdrawal.
                TourneyDocs.entryWriteDocument(update).filterKeys { it in setOf("_id", "heroId", "name", "heroClass", "portraitId") }
            }
        }
        if (action == "withdrawAll") {
            val open = tournaments.filter { it.status == TourneyStatus.REGISTRATION }.map { it.tournamentId }.toSet()
            return entries.filter { it.playerId == player && !it.withdrawn && it.tournamentId in open }
                .map { TourneyDocs.entryWriteDocument(it.copy(withdrawn = true)) }
        }
        val peers = q.getAsJsonArray("peers").map { it.asString }.toSet()
        val lobby = Registration.lobby(tournaments, entries, player, balance.version, protocol, peers, now)
        val t = tournaments.firstOrNull { it.tournamentId == q.string("id") }
        if (t == null) return mapOf("lobby" to lobby)
        val view = Registration.view(t, entries)
        val mine = Registration.status(view, entries, player, balance.version, protocol)
        if (action == "view") {
            val bracket = Ladder.bracketOf(t)
            val current = bracket?.let(Match::current)
            val seats = if (bracket != null && current != null) Match.seats(bracket, current.id) else null
            return mapOf("lobby" to lobby, "board" to Registration.board(view, balance), "mine" to mine,
                "verdicts" to bracket?.matches?.associate { it.id to mapOf("status" to it.status.wire, "winner" to Match.winnerTeam(bracket,it.id)) },
                "ladder" to Ladder.phone(t, player), "seats" to seats, "host" to t.hostPeerKey,
                "status" to t.status.wire, "format" to TourneyDocs.formatWire(t.format))
        }
        require(t.status == TourneyStatus.REGISTRATION && t.rules == balance.version && t.protocol == protocol)
        val raw = q.string("team")
        val code = when (action) {
            "join" -> {
                require(mine.canPickTeam)
                val check = Registration.joinCheck(view, raw, player)
                require(check == JoinCheck.OK) { Registration.joinLine(check).orEmpty() }
                Registration.typedCode(raw)
            }
            "create" -> { require(mine.canCreateTeam); Registration.newTeamCode(view, entries, now) }
            "solo" -> { require(mine.canPlaySolo || mine.canLeaveTeam); "" }
            "register" -> { require(mine.canRegister && t.format == TourneyFormat.ONE_V_ONE); "" }
            "withdraw" -> { require(mine.canWithdraw); "" }
            else -> error("Unknown registration action")
        }
        val hero = json.fromJson(q.getAsJsonObject("hero"), EntryHero::class.java)
        val previous = entries.firstOrNull { it.playerId == player && it.tournamentId == t.tournamentId }
        val updated = Registration.nextEntry(previous, t.tournamentId, player, hero, code,
            action == "withdraw", balance.version, protocol, now, view, action == "create")
        return TourneyDocs.entryWriteDocument(updated)
    }

    private fun lookupHash(input: String): String {
        val body = ClaimCode.body(input)
        if (body == null) {
            lastCodeHash = null
            throw IllegalArgumentException("Enter a valid prize code")
        }
        lastCodeHash?.let { (previous, hash) -> if (previous == body) return hash }
        val hash = requireNotNull(ClaimCode.digestOf(body))
        lastCodeHash = body to hash
        return hash
    }

    private fun records(q: JsonObject, action: String, now: Long): Any {
        val runs = RecordDocs.runsFromJson(q.docs("runs"))
        val arena = RecordDocs.arenaResultsFromJson(q.docs("arena"))
        if (action == "rank") return Leaderboard.build(runs, arena, q.string("event").ifBlank { null })
        val claims = RecordDocs.claimsFromJson(q.docs("claims"))
        val hits = if (q.string("method") == "code") {
            val hash = lookupHash(q.string("query"))
            RecordLookup.byCodeHash(hash, runs, arena)
        } else RecordLookup.byName(q.string("query"), q.get("from")?.asLong ?: 0, now, runs, arena)
        if (action == "claim") {
            val hit = hits.firstOrNull { it.recordId == q.string("record") && it.codeHash == q.string("hash") }
            require(hit?.codeHash != null) { "No matching claim" }
            val hash = requireNotNull(hit.codeHash)
            require(Claims.status(hash, claims).state == ClaimState.UNCLAIMED) { "Already claimed" }
            return RecordDocs.claimDocument(ClaimRecord(hash, hit.kind, hit.recordId, q.string("hostCode"), now))
        }
        return hits.map { hit -> mapOf("record" to hit.recordId, "hash" to hit.codeHash,
            "name" to (hit.row?.characterName ?: hit.arena?.me?.characterName ?: ""), "kind" to hit.kind.name,
            "state" to hit.codeHash?.let { Claims.status(it, claims).state.name }) }
    }
}
