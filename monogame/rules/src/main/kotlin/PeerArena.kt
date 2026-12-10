package com.ditto.runeraid.desktop

import com.ditto.runeraid.proto.*
import com.ditto.runeraid.rules.ArenaEnd
import com.ditto.runeraid.rules.ArenaEndRules
import com.ditto.runeraid.rules.ArenaHero
import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.rules.ArenaStartFlow
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CastStatus
import com.ditto.runeraid.rules.ClockOffset
import com.ditto.runeraid.rules.EndTracker
import com.ditto.runeraid.rules.EndVerdict
import com.ditto.runeraid.rules.Hlc
import com.ditto.runeraid.rules.HlcClock

/** Each peer owns its hero. The opponent resolves a hit and sends back its result. */
internal class PeerArena(
    private val match: String, private val cls: String, other: String, private val owner: Boolean,
    private val emit: (Envelope) -> Unit = ::emit,
) {
    private val b = Balance.default
    private val flow = ArenaStartFlow(owner, b.arena.countdownMs)
    private val witness=com.ditto.runeraid.rules.ArenaWitness(b,other)
    private val offset = ClockOffset()
    private val clock = HlcClock()
    private val ends = EndTracker(owner)
    private var start = 0L
    private var hero: ArenaHero? = null
    private var remote = ArenaState(hp = b.heroClass(other).arenaHp, max_hp = b.heroClass(other).arenaHp)
    private var log = 0
    private var lastSnapshot = -100L
    private var lastPing = -1_000L
    private var lastEnd = -1_000L
    private var reported = false
    private var reportedNoAnswer = false
    private val casts = mutableMapOf<Int, Int>()
    private val received = mutableSetOf<Int>()
    private var knockoutBlow: ArenaHit? = null
    private var endMessage: Envelope? = null
    private fun matchClock(now: Long) = now + if (owner) 0L else offset.offsetMs ?: 0L

    fun update(now: Long, messages: List<Envelope>) {
        if (now - lastPing >= 500) {
            emit(Envelope(ping = Ping(client_time_ms = now.toInt())))
            lastPing = now
        }
        for (e in messages) {
            e.pong?.let { offset.add(now, now.toInt() - it.client_time_ms, it.responder_time_ms) }
            e.ping?.let { emit(Envelope(pong = Pong(client_time_ms = it.client_time_ms, responder_time_ms = now))) }
            e.arena_hello?.takeIf { it.match_id == match && it.protocol_version == 13 }?.let {
                if (flow.targetLocalMs == null && !flow.started)
                    flow.beginCountdown(now)?.let { at -> emit(Envelope(arena_start = ArenaStart(start_match_ms = at))) }
            }
            e.arena_start?.let { flow.onStart(it.start_match_ms, offset.offsetMs, now) }
            e.arena_state?.let { remote = it }
            if (hero == null) continue
            val h = requireNotNull(hero)
            val at = (now - start).toInt()
            e.tourney_cast?.let { c ->
                if (ends.mine != null) return@let
                val status = h.prepareCast(c.card_id, now)
                if (status == CastStatus.OK) {
                    if (h.sendsToOpponent(c.card_id)) {
                        val stamp = clock.tick(matchClock(now))
                        casts[c.cast_id.toInt()] = c.card_id
                        witness.iCast(c.cast_id.toInt(),c.card_id,1f,now)
                        emit(Envelope(arena_cast = ArenaCast(cast_id = c.cast_id.toInt(), card_id = c.card_id,
                            multiplier = 1f, hlc = HlcStamp(ms = stamp.ms,counter = stamp.counter), at_ms = at, log_seq = ++log)))
                    } else emit(Envelope(arena_note = ArenaNote(log_seq = ++log, at_ms = at, card_id = c.card_id)))
                }
                emit(Envelope(tourney_cast_result = TourneyCastResult(cast_id = c.cast_id,status = TourneyCastStatus.valueOf("TOURNEY_CAST_" + status.name))))
            }
            e.arena_cast?.let { c ->
                if (ends.mine != null || !received.add(c.cast_id)) return@let
                c.hlc?.let { clock.merge(Hlc(it.ms,it.counter).within(matchClock(now),ArenaEndRules.STAMP_WINDOW_MS), matchClock(now)) }
                witness.theyCast(c.log_seq,c.at_ms.toLong() and 0xffffffffL,c.cast_id,c.card_id,now)
                val hit = h.receiveHit(c.card_id,c.multiplier,now)
                witness.iAnswered(c.cast_id,hit.damage,hit.weakness,hit.reflected,now)
                emit(Envelope(arena_hit = ArenaHit(cast_id = c.cast_id, hp_change = -hit.damage, weakness = hit.weakness,
                    knocked_out = hit.knockedOut, blocked = hit.blocked, reflected = hit.reflected, at_ms = at, log_seq = ++log)))
                emit(Envelope(tourney_hit = TourneyHit(caster_slot = 1,target_slot = 0,card_id = c.card_id,
                    damage = hit.damage,weakness = hit.weakness,blocked = hit.blocked,knocked_out = hit.knockedOut)))
            }
            e.arena_hit?.let { hit ->
                val card = casts.remove(hit.cast_id) ?: return@let
                witness.theyTook(hit.log_seq,hit.at_ms.toLong() and 0xffffffffL,hit.cast_id,com.ditto.runeraid.rules.ArenaHitOutcome(-hit.hp_change,hit.weakness,hit.knocked_out,hit.blocked,hit.reflected),now)
                h.recordHit(card,-hit.hp_change,hit.weakness,hit.reflected,now)
                if (hit.knocked_out && hit.hp_change < 0) knockoutBlow = hit
                if (ends.mine == null) emit(Envelope(arena_note = ArenaNote(log_seq = ++log,at_ms = at,cast_id = hit.cast_id)))
                emit(Envelope(tourney_hit = TourneyHit(caster_slot = 0,target_slot = 1,card_id = card,
                    damage = -hit.hp_change,weakness = hit.weakness,blocked = hit.blocked,knocked_out = hit.knocked_out)))
            }
            e.arena_note?.let { note->
                val atMs=note.at_ms.toLong() and 0xffffffffL
                if(note.card_id!=0) witness.theyCast(note.log_seq,atMs,0,note.card_id,now)
                else witness.theyRecorded(note.log_seq,atMs,note.cast_id,now)
            }
            e.arena_ko?.let { ko ->
                if (ends.theirs != null) return@let
                val matchNow = matchClock(now)
                val death = if (ko.standing) null else ko.hlc?.let {
                    Hlc.fromWire(it.ms, it.counter).noLaterThan(matchNow, ArenaEndRules.STAMP_WINDOW_MS)
                }
                val hp = if (death == null) ko.hp_per_mille.coerceIn(0, 1000) else 0
                witness.theirEnd(death != null, death?.ms ?: 0L, death?.counter ?: 0,
                    hp, ko.at_ms.toLong() and 0xffffffffL, ko.log_seq, now,
                    matchNow - now, owner || offset.offsetMs != null)
                witness.dispute?.let { System.err.println("Arena $match disputed: $it") }
                ends.theyEnded(ArenaEnd(death, hp))
            }
        }
        if (hero == null && flow.targetLocalMs != null) flow.tick(now,offset.offsetMs)?.let {
            start=it; hero=ArenaHero(b,cls,it)
        }
        val h=hero ?: return
        if (ends.mine == null) h.tick(now)
        if (ends.mine==null && (h.knockedOut || now-start>=b.arena.matchMs || ends.theirs!=null)) {
            val death=if(h.knockedOut) clock.tick(matchClock(now)) else null
            val finalHp = h.view(now).hpPerMille
            ends.iEnded(ArenaEnd(death,finalHp),now)
            endMessage=Envelope(arena_ko=ArenaKo(standing=death==null,hp_per_mille=finalHp,at_ms=(now-start).toInt(),
                log_seq=log,hlc=death?.let { HlcStamp(ms=it.ms,counter=it.counter) }))
        }
        if(now-lastEnd>=ArenaEndRules.RESEND_MS) endMessage?.let { emit(it); lastEnd=now }
        val verdict = ends.verdict(now)
        val decision = (verdict as? EndVerdict.Decided)?.takeUnless { reported }
        if (decision != null && ends.doubleKnockout) {
            when (decision.result) {
                ArenaResult.WIN -> h.voidKnockout()
                ArenaResult.LOSE -> knockoutBlow?.let { h.voidBlow(-it.hp_change, it.weakness) }
                ArenaResult.DRAW -> Unit
            }
        }
        val v = h.view(now)
        if (decision != null || now - lastSnapshot >= 100) {
            val glow=if(v.glowing) Element.valueOf("ELEMENT_"+v.weakness.name) else Element.ELEMENT_UNSPECIFIED
            emit(Envelope(arena_state=ArenaState(hp=v.hp,max_hp=v.maxHp,power_tenths=v.powerMilli/100,glow=glow,
                knocked_out=v.knockedOut,shielded=v.shielded)))
            emit(Envelope(tourney_state=TourneyState(match_id=match,ms_left=(b.arena.matchMs-(now-start)).coerceAtLeast(0).toInt(),
                heroes=listOf(TourneyHeroState(slot=0,hp=v.hp,max_hp=v.maxHp,glowing=v.glowing,weakness=v.weakness.name.lowercase(),knocked_out=v.knockedOut,shielded=v.shielded),
                    TourneyHeroState(slot=1,hp=remote.hp,max_hp=remote.max_hp,
                        glowing=remote.glow!=Element.ELEMENT_UNSPECIFIED,
                        weakness=remote.glow.takeUnless { it == Element.ELEMENT_UNSPECIFIED }?.name?.removePrefix("ELEMENT_")?.lowercase().orEmpty(),
                        knocked_out=remote.knocked_out,shielded=remote.shielded)),
                hand=v.hand,power_milli=v.powerMilli)))
            lastSnapshot=now
        }
        if (verdict == EndVerdict.NoAnswer && !reportedNoAnswer) {
            // Private UI projection. A missing Outcome signals an unconfirmed end and earns no prize.
            emit(Envelope(tourney_match = TourneyMatch(match_id = match, phase = TourneyPhase.TOURNEY_PHASE_FINISHED)))
            reportedNoAnswer = true
        }
        if (decision != null) {
            val winner=when(decision.result){ArenaResult.WIN->0;ArenaResult.LOSE->1;ArenaResult.DRAW->-1}
            emit(Envelope(tourney_match=TourneyMatch(match_id=match,phase=TourneyPhase.TOURNEY_PHASE_FINISHED,
                outcome=TourneyOutcome(winner_slot=winner,damage_dealt=listOf(h.damageDealt,0),hp_per_mille=listOf(v.hpPerMille,remote.hp*1000/remote.max_hp.coerceAtLeast(1))))))
            reported=true
        }
    }
}
