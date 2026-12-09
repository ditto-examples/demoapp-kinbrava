package com.ditto.runeraid.desktop

import com.ditto.runeraid.proto.*
import com.ditto.runeraid.rules.ArenaRoomEvent
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.tournament.MatchRun
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

// Stdio is private to the launched game process. Each line carries one existing protobuf Envelope.
internal fun emit(message: Envelope) {
    println(Base64.getEncoder().encodeToString(Envelope.ADAPTER.encode(message)))
}

private class Duel(private val classes: List<String>, val bots: Set<Int>, val match: String = "local") {
    private val run = MatchRun(Balance.default, classes, bots, 0)
    private var finished = false

    fun update(now: Long, messages: List<Envelope>) {
        if (finished) return
        for (e in messages) e.tourney_cast?.let { c ->
            val status = run.cast(e.slot, c.card_id, c.target_slot, now)
            emit(Envelope(slot = e.slot, tourney_cast_result = TourneyCastResult(cast_id = c.cast_id,
                status = TourneyCastStatus.valueOf("TOURNEY_CAST_" + status.name))))
        }
        run.tick(now)
        run.drainEvents().forEach { ev ->
            when (ev) {
                is ArenaRoomEvent.Hit -> emit(Envelope(tourney_hit = TourneyHit(caster_slot = ev.casterSlot,
                    target_slot = ev.targetSlot, card_id = ev.cardWireId, damage = ev.damage, weakness = ev.weakness,
                    blocked = ev.blocked, reflected = ev.reflected != 0, knocked_out = ev.knockedOut,
                    aimed_slot = ev.aimedSlot.takeIf { it != ev.targetSlot })))
                is ArenaRoomEvent.Assist -> emit(Envelope(tourney_assist = TourneyAssist(caster_slot = ev.casterSlot,
                    target_slot = ev.targetSlot, card_id = ev.cardWireId, healed = ev.healed, power = ev.power,
                    revived = ev.revived, shielded = ev.shielded, guarded = ev.guarded)))
                is ArenaRoomEvent.Poison -> emit(Envelope(tourney_hit = TourneyHit(target_slot = ev.slot, damage = ev.damage, poison = true)))
                else -> Unit
            }
        }
        for (seat in (if (match=="local") listOf(0) else classes.indices.toList())) {
        val view = run.view(seat, now)
        val heroes = view.heroes.mapIndexed { slot, h -> TourneyHeroState(slot = slot, hp = h.hp, max_hp = h.maxHp,
            weakness = h.weakness.name.lowercase(), glowing = h.glowing, knocked_out = h.knockedOut,
            shielded = h.shielded, reflecting = h.reflecting, poisoned = h.poisoned, marked = h.marked, guarded = h.guarded) }
        emit(Envelope(slot=seat,tourney_state = TourneyState(match_id = match, ms_left = view.remainingMs.toInt(),
            heroes = heroes, hand = view.heroes[seat].hand, power_milli = view.heroes[seat].powerMilli)))
        }
        run.result?.let { r ->
            val winner = r.winnerTeam ?: -1
            emit(Envelope(tourney_match = TourneyMatch(match_id = match, phase = TourneyPhase.TOURNEY_PHASE_FINISHED,
                outcome = TourneyOutcome(winner_slot = if (classes.size == 2) winner else 0,
                    winner_team = if (classes.size == 4) winner else 0, end = TourneyEnd.valueOf("TOURNEY_END_" + r.how.name),
                    hp_per_mille = r.hpPerMille, damage_dealt = r.damageDealt))))
            finished = true
        }
    }
}

fun main(args: Array<String>) {
    if (args.contentEquals(arrayOf("events"))) { EventRules.serve(); return }
    val classes = args.drop(1)
    require(classes.size in 1..4)
    val bots = (1 until classes.size).toSet()
    val inbox = LinkedBlockingQueue<Envelope>(256)
    val reading = thread(isDaemon = true, name = "game-input") {
        System.`in`.bufferedReader().useLines { lines -> lines.forEach {
            inbox.put(Envelope.ADAPTER.decode(Base64.getDecoder().decode(it)))
        } }
    }
    val update = when (args.first()) {
        "player-bot" -> DesktopBot(classes.single())::update
        "arena" -> PeerArena(args[1],args[2],args[3],args[4].toBoolean())::update
        "booth" -> Duel(classes, System.getenv("RR_BOT_SEATS").orEmpty().split(",").mapNotNull(String::toIntOrNull).toSet(),System.getenv("RR_MATCH_ID"))::update
        "duel" -> Duel(classes, bots)::update
        "raid", "table" -> DesktopRaid(classes, args.first() == "table")::update
        else -> error("Unknown game mode")
    }
    val start = System.nanoTime()
    val messages = mutableListOf<Envelope>()
    while (reading.isAlive) {
        inbox.drainTo(messages)
        update(if (args.first() == "arena") System.nanoTime() / 1_000_000 else (System.nanoTime() - start) / 1_000_000, messages)
        messages.clear()
        Thread.sleep(50)
    }
}
