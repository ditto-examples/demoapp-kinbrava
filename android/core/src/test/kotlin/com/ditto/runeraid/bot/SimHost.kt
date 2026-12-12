package com.ditto.runeraid.bot

import com.ditto.runeraid.proto.CastResult
import com.ditto.runeraid.proto.CatchKind
import com.ditto.runeraid.proto.CatchPrompt
import com.ditto.runeraid.proto.Envelope
import com.ditto.runeraid.proto.Healed
import com.ditto.runeraid.proto.HeroClass
import com.ditto.runeraid.proto.HeroResult
import com.ditto.runeraid.proto.HeroState
import com.ditto.runeraid.proto.HeroStats
import com.ditto.runeraid.proto.Hurt
import com.ditto.runeraid.proto.ItemAwarded
import com.ditto.runeraid.proto.LootDrop
import com.ditto.runeraid.proto.MonsterState
import com.ditto.runeraid.proto.Phase
import com.ditto.runeraid.proto.PhaseChange
import com.ditto.runeraid.proto.RaidOutcome
import com.ditto.runeraid.proto.RoomResults
import com.ditto.runeraid.proto.State
import com.ditto.runeraid.proto.Targeted
import com.ditto.runeraid.proto.Welcome
import com.ditto.runeraid.rules.AbilityKind
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CastStatus
import com.ditto.runeraid.rules.Combo
import com.ditto.runeraid.rules.Difficulty
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.rules.HeroLife
import com.ditto.runeraid.rules.RaidEvent
import com.ditto.runeraid.rules.RaidRoom
import com.ditto.runeraid.rules.SeededRng
import okio.ByteString

/**
 * One headless run's outcome. [victory]: the boss fell. Otherwise the party wiped, or [timedOut] (the
 * time cap ran out first). [runMs]: how long the run took. [telegraphs]: abilities that resolved
 * (landed or were interrupted; one cancelled by killing its monster isn't counted); [countered]:
 * those interrupted, or with every hit blocked, dodged or guarded; [fizzled]: charges that hit nobody.
 */
data class SimResult(
    val victory: Boolean,
    val roomsCleared: Int,
    val runMs: Long,
    val falls: Int,
    val deaths: Int,
    val saves: Int,
    val telegraphs: Int = 0,
    val countered: Int = 0,
    /** Charges that fizzled (their target was down or gone when they landed); not counted as countered. */
    val fizzled: Int = 0,
    val timedOut: Boolean = false,
    /** Per ability wire id: (resolved, countered). */
    val byAbility: Map<Int, Pair<Int, Int>> = emptyMap(),
    /** How long each cleared room took, start to last kill (ms), in order. */
    val roomMs: List<Long> = emptyList(),
    /** HP the heroes lost, per source: an ability's wire id, or 0 for ordinary attacks. */
    val damageTaken: Map<Int, Int> = emptyMap(),
    /**
     * Each quiet gap (ms) in a room: from a telegraph landing or being interrupted to the next one starting.
     * A gap after a telegraph cancelled by its monster's death isn't measured.
     */
    val quietGaps: List<Long> = emptyList(),
    /** The monsters' wire ids in each room the run reached, in order (the run's draw). */
    val roomMonsters: List<List<Int>> = emptyList(),
    /** Each room's wing as PhaseChange sends it, in order. */
    val roomWings: List<com.ditto.runeraid.proto.Wing> = emptyList(),
    /** How long each room's results screen stayed up (clear to the next room's start), in order; none for the boss room. */
    val resultsMs: List<Long> = emptyList(),
    /** A boss's recovery (Adam's Executive Recovery): started / landed (healed him) / interrupted. */
    val recoveries: Int = 0,
    val recovered: Int = 0,
    val recoveriesInterrupted: Int = 0,
)

/**
 * A headless Raid table for the balance simulator: [RaidRoom] plus a small host that builds the
 * same envelopes `TableHost` sends (Welcome, PhaseChange, State every 100 ms, CastResult,
 * CatchPrompt, Targeted, Hurt, Healed, ItemAwarded, RoomResults) and feeds them to one [BotPlayer] per seat, with a
 * random 20–80 ms network delay each way. The bots' envelopes come back through the same handling a
 * phone's do (Cast, CatchResult, ItemClaim, ContinueRoom). 20 Hz, like the host. Between rooms the
 * results wait for every bot's CONTINUE (after its reading time) or the timeout, as at a real table.
 */
class SimHost(
    private val balance: Balance,
    private val difficulty: Difficulty,
    private val party: List<Pair<String, BotSkill>>,
    private val seed: Long,
    /** Play the hidden Ditto Office run (Adam Fish alone; the host's `requestDittoOffice`) instead of the difficulty's. */
    private val dittoOffice: Boolean = false,
    /**
     * A human-like table: the chance (%) that a boss's recovery is noticed at all. Rolled once per recovery for the
     * whole table; unnoticed, no bot interrupts or freezes it (100 = bots always see it).
     */
    private val recoveryNoticedPct: Int = 100,
) {
    /** Only rolled when a recovery comes up, so runs without one are unchanged. */
    private val noticeRng = SeededRng(seed xor 0x0FF1CE)
    private class Msg(val atMs: Long, val slot: Int, val bytes: ByteArray)

    private val rng = SeededRng(seed xor 0x5EED)
    private val room = RaidRoom(balance, seed)
    private val bots = party.mapIndexed { i, (cls, skill) -> BotPlayer(balance, skill, cls, seed * 31 + i) }
    private val ids = party.indices.map { "bot-$it" }
    private val toBots = mutableListOf<Msg>()
    private val toHost = mutableListOf<Msg>()

    private var falls = 0
    private var deaths = 0
    private var saves = 0
    private var cleared = 0
    private var roomStartMs = 0L
    private val roomMonsters = mutableListOf<List<Int>>()
    private val roomWings = mutableListOf<com.ditto.runeraid.proto.Wing>()
    private fun roomStarted(now: Long) {
        roomMonsters += room.view(now).monsters.map { it.wireId }
        roomWings += wire.phase().phase!!.wing
    }
    private val roomMs = mutableListOf<Long>()
    private val resultsMs = mutableListOf<Long>()
    private var clearedAtMs = 0L
    private val damageTaken = sortedMapOf<Int, Int>()
    private val wire = RaidWire(room, balance, ids, ::send, ::events)
    private var telegraphs = 0
    private var recoveries = 0
    private var recovered = 0
    private var recoveriesInterrupted = 0
    private var countered = 0
    private var fizzled = 0
    private val byAbility = sortedMapOf<Int, Pair<Int, Int>>()
    private val quietGaps = mutableListOf<Long>()
    /** When the room's last telegraph landed or was interrupted (null: none yet this room, or one is up). */
    private var lastTelegraphEndMs: Long? = null
    private fun resolved(wire: Int, wasCountered: Boolean) {
        telegraphs++
        if (wasCountered) countered++
        val (n, c) = byAbility[wire] ?: (0 to 0)
        byAbility[wire] = (n + 1) to (c + if (wasCountered) 1 else 0)
    }

    private fun delay() = 20 + rng.nextInt(61).toLong()
    private fun send(slot: Int, e: Envelope, now: Long) { toBots += Msg(now + delay(), slot, Envelope.ADAPTER.encode(e.copy(slot = slot))) }
    private fun sendAll(e: Envelope, now: Long) = party.indices.forEach { send(it, e, now) }

    /** Plays the difficulty's whole run: to victory (the boss falls), a wipe, or [maxMs]. */
    fun run(maxMs: Long = MAX_RUN_MS): SimResult {
        party.forEachIndexed { i, (cls, _) -> require(room.addPlayer(ids[i], cls, 0)) { "unknown class $cls" } }
        room.difficulty = difficulty
        if (dittoOffice) require(room.requestDittoOffice()) { "no Ditto Office in this balance" }
        party.indices.forEach { send(it, Envelope(welcome = Welcome(slot = it, player_count = party.size)), 0) }
        room.startRoom(0)
        roomStarted(0)
        sendAll(wire.phase(), 0)
        var now = 0L
        var step = 0
        while (now <= maxMs) {
            // Phones → host.
            deliver(toHost, now) { m -> wire.handle(m.slot, m.bytes, now) }
            val newRoom = room.tick(now)
            events(now)
            if (newRoom) { resultsMs += now - clearedAtMs; roomStartMs = now; lastTelegraphEndMs = null; roomStarted(now); sendAll(wire.phase(), now) }
            if (room.lost || room.won) {
                sendAll(Envelope(phase = PhaseChange(phase = Phase.PHASE_RESULTS, difficulty = RaidWire.difficultyOf(difficulty),
                    outcome = if (room.won) RaidOutcome.RAID_OUTCOME_VICTORY else RaidOutcome.RAID_OUTCOME_DEFEAT,
                    rooms_cleared = cleared, score = room.score, room_count = room.roomCount)), now)
                return result(room.won, now)
            }
            if (step % 2 == 0) wire.sendStates(now)
            // Host → phones, then each bot's turn.
            deliver(toBots, now) { m -> bots[m.slot].onMessage(m.bytes, now) }
            bots.forEachIndexed { i, bot -> bot.tick(now).forEach { toHost += Msg(now + delay(), i, it.bytes) } }
            now += 50
            step++
        }
        return result(false, maxMs, timedOut = true)
    }

    private fun result(victory: Boolean, ms: Long, timedOut: Boolean = false) =
        SimResult(victory, cleared, ms, falls, deaths, saves, telegraphs, countered, fizzled, timedOut, byAbility.toMap(), roomMs.toList(),
            damageTaken.toMap(), quietGaps.toList(), roomMonsters.toList(), roomWings.toList(), resultsMs.toList(),
            recoveries, recovered, recoveriesInterrupted)

    private inline fun deliver(queue: MutableList<Msg>, now: Long, f: (Msg) -> Unit) {
        val due = queue.filter { it.atMs <= now }.sortedBy { it.atMs }
        queue.removeAll(due)
        due.forEach(f)
    }

    private fun slotOf(id: String?) = ids.indexOf(id).takeIf { it >= 0 }

    private fun events(now: Long) {
        for (ev in room.drainEvents()) when (ev) {
            is RaidEvent.MonsterAttack -> hurt(ev, now, ability = 0)
            is RaidEvent.AbilityTelegraph -> {
                if (balance.ability(ev.telegraph.abilityWireId)?.kind == AbilityKind.HEAL) {
                    recoveries++
                    val missed = recoveryNoticedPct < 100 && noticeRng.nextInt(100) >= recoveryNoticedPct
                    bots.forEach { it.ignoreRecovery = missed }
                }
                lastTelegraphEndMs?.let { quietGaps += now - it }
                lastTelegraphEndMs = null
                wire.targeted(ev, now)
            }
            // Each hero an ability reached gets a Hurt with the ability's id.
            is RaidEvent.AbilityLanded -> {
                // No hits: the charge fizzled (its hero was down or gone), not a counter. A recovery has none anyway.
                val heal = balance.ability(ev.abilityWireId)?.kind == AbilityKind.HEAL
                if (ev.hits.isEmpty() && !heal) fizzled++
                resolved(ev.abilityWireId, ev.hits.isNotEmpty() && ev.hits.all { it.blocked || it.dodged || it.guardId != null })
                lastTelegraphEndMs = now
                ev.hits.forEach { hurt(it, now, ability = ev.abilityWireId) }
            }
            is RaidEvent.AbilityInterrupted -> {
                if (balance.ability(ev.abilityWireId)?.kind == AbilityKind.HEAL) recoveriesInterrupted++
                resolved(ev.abilityWireId, true); lastTelegraphEndMs = now
            }
            is RaidEvent.MonsterRecovered -> recovered++
            is RaidEvent.CatchPrompt -> slotOf(ev.toId)?.let { s ->
                send(s, Envelope(catch_prompt = CatchPrompt(catch_id = ev.catchId, kind = CatchKind.CATCH_KIND_HEAL,
                    from_slot = slotOf(ev.fromId) ?: 0, window_ms = ev.windowMs.toInt())), now)
            }
            is RaidEvent.Healed -> {
                val to = slotOf(ev.toId) ?: continue
                val e = Envelope(healed = Healed(from_slot = slotOf(ev.fromId) ?: to, to_slot = to, amount = ev.amount))
                setOfNotNull(slotOf(ev.fromId), to).forEach { send(it, e, now) }
            }
            is RaidEvent.LootClaimed -> sendAll(Envelope(item_awarded = ItemAwarded(item_id = ev.lootId,
                player_id = ByteString.of(*ev.playerId.encodeToByteArray()), item_type = ev.itemWireId)), now)
            is RaidEvent.HeroDown -> falls++
            is RaidEvent.HeroDied -> deaths++
            is RaidEvent.HeroUp -> saves++
            is RaidEvent.RoomCleared -> { cleared++; roomMs += now - roomStartMs; clearedAtMs = now }
            is RaidEvent.ResultsUpdated -> room.results(now)?.let { sendAll(Envelope(room_results = wire.roomResults(it)), now) }
            else -> {}
        }
    }

    private fun hurt(ev: RaidEvent.MonsterAttack, now: Long, ability: Int) = slotOf(ev.targetId)?.let { s ->
        if (ev.damage > 0) damageTaken[ability] = (damageTaken[ability] ?: 0) + ev.damage
        send(s, Envelope(hurt = Hurt(monster_index = ev.monsterIndex, damage = ev.damage, blocked = ev.blocked, dodged = ev.dodged,
            guard_slot = slotOf(ev.guardId)?.plus(1) ?: 0, knocked_down = ev.knockedDown, ability = ability)), now)
    }

    companion object {
        /** A run's time cap (well past Hard's target length). */
        const val MAX_RUN_MS = 900_000L

    }
}
