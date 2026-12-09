package com.ditto.runeraid.desktop

import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.tournament.*
import com.google.gson.JsonObject
import java.util.UUID
import kotlin.random.Random

/** Project the shared bracket decisions into the partial Ditto documents used by the Swift booth. */
internal object BoothRules {
    fun apply(q: JsonObject, tournaments: List<TourneyDoc>, entries: List<TourneyEntryDoc>, now: Long): Map<String, Any?> {
        val cmd=q["action"].asString.removePrefix("booth/")
        val host=q["hero"].asJsonObject["peerKey"].asString
        val balance=Balance.default
        val owned = q["ownedTournament"]?.asString.orEmpty()
        val t = if (owned.isEmpty()) {
            tournaments.filter { it.hostPeerKey == host && it.status != TourneyStatus.CANCELLED }.maxByOrNull { it.createdAtMs }
        } else {
            tournaments.firstOrNull { it.tournamentId == owned && it.status != TourneyStatus.CANCELLED }
        }
        val id=t?.tournamentId
        fun doc(id: String, body: Map<String,Any?>) = body + mapOf("_id" to mapOf("eventId" to TourneyDocs.EVENT_ID,"tournamentId" to id),"updatedAt" to now)
        if(cmd=="open") {
            require(t==null || t.status==TourneyStatus.DONE)
            val format=requireNotNull(TourneyDocs.formatOf(q["format"].asString))
            return doc(UUID.randomUUID().toString(),mapOf("v" to TourneyDocs.VERSION,"format" to TourneyDocs.formatWire(format),
                "status" to "registration","rules" to balance.version,"protocol" to 13,"hostPeerKey" to host,
                "hostName" to q["hero"].asJsonObject["name"].asString,"tableLabel" to q["hero"].asJsonObject["tableLabel"]?.asString.orEmpty(), "eventName" to q["hero"].asJsonObject["eventName"]?.asString.orEmpty(), "seed" to Random.nextInt(1,Int.MAX_VALUE),"createdAt" to now))
        }
        if(t==null || id==null) { require(cmd=="view");return emptyMap() }
        val view=Registration.view(t,entries)
        val bracket=Ladder.bracketOf(t)
        val current=bracket?.let(Match::current)
        val compatible = t.rules == balance.version && t.protocol == 13
        val hostFields = mapOf("hostPeerKey" to host, "hostName" to q["hero"].asJsonObject["name"].asString)
        if(cmd=="view") return mapOf("id" to id, "hostPeerKey" to t.hostPeerKey, "compatible" to compatible,"status" to t.status.wire,"board" to Registration.board(view,balance),
            "ladder" to Ladder.host(t),"champion" to Ladder.championsLine(t),"current" to current?.id,"phase" to current?.status?.wire,
            "seats" to current?.let { Match.seats(bracket,it.id) },"stageSeed" to current?.let { Match.stageSeed(bracket,it.id) },
            "entrants" to (bracket?.entrants?.keys ?: view.accepted.map { it.playerId }),"format" to TourneyDocs.formatWire(t.format),
            "corrections" to bracket?.matches?.filter { Match.correctable(bracket,it.id) }?.associate { it.id to Match.correctionSheet(bracket,it.id,Registration.hostText) })
        require(q["id"]?.asString==id) { "The tournament changed" }
        if(cmd=="cancel") return doc(id,mapOf("status" to "cancelled"))
        require(compatible) { "This tournament requires a different game version" }
        if (cmd == "adoptRegistration") {
            require(t.status == TourneyStatus.REGISTRATION)
            return doc(id, hostFields)
        }
        if(cmd=="remove") {
            require(t.status==TourneyStatus.REGISTRATION)
            return doc(id,mapOf("removed" to mapOf(q["entrant"].asString to now)))
        }
        fun match(m: BracketMatch)=mapOf("round" to m.round,"index" to m.index,"teamA" to m.teamA,"teamB" to m.teamB,
            "winner" to m.winner,"status" to m.status.wire,"how" to m.how?.wire,"feedsMatch" to m.feedsMatch)
        if(cmd=="start") {
            val b=requireNotNull(Ladder.freeze(view,balance))
            val body=mutableMapOf<String,Any?>("status" to "running","startedAt" to now,
                "entrants" to b.entrants.mapValues { (_,e)->mapOf("heroId" to e.heroId,"name" to e.name,
                    "heroClass" to e.heroClass,"portraitId" to e.portraitId,"deviceCode" to e.deviceCode,"bot" to e.bot) },
                "matches" to b.matches.associate { it.id to match(it).filterValues { v->v!=null } })
            if(b.format==TourneyFormat.TWO_V_TWO) body["teams"]=b.teams.mapValues { (_,v)->mapOf("name" to v.name,"members" to v.members) }
            return doc(id,body)
        }
        requireNotNull(bracket)
        val mid=q["match"]?.asString.orEmpty()
        val side=q["side"]?.asInt ?: -1
        val change=when(cmd) {
            "resume"->Match.relaunch(bracket) ?: LadderChange(emptyList(),null)
            "next"->Match.call(bracket)
            "live"->Match.goLive(bracket,mid)
            "result"->if(side<0) Match.replay(bracket,mid) else Match.played(bracket,mid,side)
            "restart"->Match.restart(bracket,mid)
            "forfeit"->Match.forfeit(bracket,mid,side)
            "correct"->Match.correct(bracket,mid,side.takeIf { it>=0 })
            else->null
        } ?: error("The bracket changed. Check this match again.")
        val body=mutableMapOf<String,Any?>()
        if(cmd=="resume") body.putAll(hostFields)
        if(change.matches.isNotEmpty()) body["matches"]=change.matches.associate { it.id to match(it) }
        if(change.champion!=null) { body["champion"]=change.champion;body["status"]="done" }
        if(change.reopen) {body["champion"]=null;body["status"]="running"}
        return doc(id,body)
    }
}
