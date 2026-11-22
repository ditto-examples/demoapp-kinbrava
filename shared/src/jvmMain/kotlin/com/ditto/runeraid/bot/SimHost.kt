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
        roomWings += wingOf(room.wing)
    }
    private val roomMs = mutableListOf<Long>()
    private val resultsMs = mutableListOf<Long>()
    private var clearedAtMs = 0L
    private val damageTaken = sortedMapOf<Int, Int>()
    private var stateTick = 0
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
        sendAll(phase(), 0)
        var now = 0L
        var step = 0
        while (now <= maxMs) {
            // Phones → host.
            deliver(toHost, now) { m -> handle(m.slot, m.bytes, now) }
            val newRoom = room.tick(now)
            events(now)
            if (newRoom) { resultsMs += now - clearedAtMs; roomStartMs = now; lastTelegraphEndMs = null; roomStarted(now); sendAll(phase(), now) }
            if (room.lost || room.won) {
                sendAll(Envelope(phase = PhaseChange(phase = Phase.PHASE_RESULTS, difficulty = difficultyOf(difficulty),
                    outcome = if (room.won) RaidOutcome.RAID_OUTCOME_VICTORY else RaidOutcome.RAID_OUTCOME_DEFEAT,
                    rooms_cleared = cleared, score = room.score, room_count = room.roomCount)), now)
                return result(room.won, now)
            }
            if (step % 2 == 0) sendStates(now)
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

    private fun handle(slot: Int, bytes: ByteArray, now: Long) {
        val e = Envelope.ADAPTER.decode(bytes)
        val id = ids[slot]
        e.cast?.let { c ->
            val monster = c.target?.monster_index ?: -1
            val hero = c.target?.hero_slot?.let { ids.getOrNull(it) }
            val o = room.cast(id, c.card_id, now, monsterIndex = monster, targetPlayerId = hero)
            send(slot, Envelope(cast_result = CastResult(
                cast_id = c.cast_id, outcome = outcomeOf(o.status), damage = o.damage, weakness = o.weaknessHit, combo = o.combo,
                kill = o.killed, combos = o.combos.map(::comboOf), kills = o.kills, catch_id = o.catchId,
            )), now)
            events(now)
        }
        e.catch_result?.let { r ->
            room.catchResult(id, r.catch_id, r.success, r.accuracy, now)
            events(now)
        }
        e.item_claim?.let { claim ->
            room.claimLoot(id, claim.item_id, now)
            events(now)
        }
        e.continue_room?.let { c ->
            room.continueRoom(id, c.room_index, now)
            events(now)
        }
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
                targeted(ev, now)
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
            is RaidEvent.ResultsUpdated -> room.results(now)?.let { sendAll(Envelope(room_results = roomResults(it)), now) }
            else -> {}
        }
    }

    private fun hurt(ev: RaidEvent.MonsterAttack, now: Long, ability: Int) = slotOf(ev.targetId)?.let { s ->
        if (ev.damage > 0) damageTaken[ability] = (damageTaken[ability] ?: 0) + ev.damage
        send(s, Envelope(hurt = Hurt(monster_index = ev.monsterIndex, damage = ev.damage, blocked = ev.blocked, dodged = ev.dodged,
            guard_slot = slotOf(ev.guardId)?.plus(1) ?: 0, knocked_down = ev.knockedDown, ability = ability)), now)
    }

    /** A telegraph: the named hero's phone (a slam: every phone) gets Targeted, with the hit it would take uncountered. */
    private fun targeted(ev: RaidEvent.AbilityTelegraph, now: Long) {
        val t = ev.telegraph
        val ability = balance.ability(t.abilityWireId) ?: return
        val players = room.view(now).players
        val targets = if (ability.kind == AbilityKind.SLAM || t.targetId == null) players else players.filter { it.id == t.targetId }
        targets.forEach { p ->
            val s = slotOf(p.id) ?: return@forEach
            send(s, Envelope(targeted = Targeted(monster_index = t.monsterIndex, ms_until_hit = t.msLeft(now).toInt(),
                damage = room.abilityDamage(t.abilityWireId, p.maxHp))), now)
        }
    }

    /** The results as `TableHost` sends them: one row per seated hero, in slot order. */
    private fun roomResults(r: com.ditto.runeraid.rules.ResultsView): RoomResults {
        fun stats(s: com.ditto.runeraid.rules.RaidStats) = HeroStats(damage = s.damage, healing = s.healing, saves = s.saves)
        return RoomResults(
            room_index = r.roomIndex, wing = wingOf(r.wing), room_kind = roomKindOf(r.kind), room_count = r.roomCount,
            room_points = r.roomPoints, score = r.score, room_ms = r.roomMs.toInt(), run_ms = r.runMs.toInt(),
            combos = r.combos, run_combos = r.runCombos,
            heroes = r.heroes.mapNotNull { h ->
                val s = slotOf(h.id) ?: return@mapNotNull null
                HeroResult(slot = s, room = stats(h.room), run = stats(h.run), continued = h.continued, away = h.away)
            }.sortedBy { it.slot },
            ready = r.ready, needed = r.needed, ms_left = r.msLeft.toInt(), last_room = r.lastRoom,
        )
    }

    private fun phase(): Envelope = Envelope(phase = PhaseChange(
        phase = Phase.PHASE_ROOM, room_index = room.roomIndex, wing = wingOf(room.wing), difficulty = difficultyOf(difficulty),
        room_count = room.roomCount,
        room_kind = roomKindOf(room.kind),
        special_run = if (room.dittoOffice) com.ditto.runeraid.rules.RaidRoom.DITTO_OFFICE else "",
    ))

    private fun sendStates(now: Long) {
        val v = room.view(now)
        stateTick++
        val monsters = v.monsters.map { m ->
            val t = m.telegraph
            MonsterState(id = m.wireId, hp_pct = m.hpPercent, glow = if (m.glowing) elementOf(m.weakness) else com.ditto.runeraid.proto.Element.ELEMENT_UNSPECIFIED,
                frozen = m.frozen, poisoned = m.poisoned, marked = m.marked, boss = m.boss,
                ability = t?.abilityWireId ?: 0, ability_ms = t?.msLeft(now)?.toInt() ?: 0,
                ability_windup_ms = t?.let { (it.landsAtMs - it.startMs).toInt() } ?: 0,
                ability_target = t?.targetId?.let { slotOf(it)?.plus(1) } ?: 0)
        }
        val heroes = v.players.mapNotNull { p ->
            val s = slotOf(p.id) ?: return@mapNotNull null
            HeroState(slot = s, hero_class = classOf(p.classId), hp = maxOf(0, p.hp), max_hp = p.maxHp, down_ms = p.downMs.toInt(),
                shielded = p.blocking || p.dodging, guarded = p.guardedBy != null, taunting = p.taunting, life = lifeOf(p.life),
                revive_window_ms = p.reviveWindowMs.toInt(), away = p.away)
        }
        val loot = v.loot.map { LootDrop(loot_id = it.lootId, item_id = it.itemWireId, claimed = it.claimedBy != null,
            claimed_by = slotOf(it.claimedBy)?.plus(1) ?: 0) }
        v.players.forEach { p ->
            val s = slotOf(p.id) ?: return@forEach
            send(s, Envelope(state = State(tick = stateTick, monsters = monsters, heroes = heroes, your_power_tenths = p.powerMilli / 100,
                hand = p.hand, loot = loot, score = v.score, belt = p.belt, room_ms_left = v.roomMsLeft.toInt(), enraged = v.enraged,
                interrupt_ready = p.interruptReady)), now)
        }
    }

    companion object {
        /** A run's time cap (well past Hard's target length). */
        const val MAX_RUN_MS = 900_000L

        private fun wingOf(id: String) = when (id) {
            "crypt" -> com.ditto.runeraid.proto.Wing.WING_CRYPT
            "fungal_cavern" -> com.ditto.runeraid.proto.Wing.WING_FUNGAL_CAVERN
            "frozen_library" -> com.ditto.runeraid.proto.Wing.WING_FROZEN_LIBRARY
            "lava_forge" -> com.ditto.runeraid.proto.Wing.WING_LAVA_FORGE
            "lava_throne" -> com.ditto.runeraid.proto.Wing.WING_LAVA_THRONE
            "castle_great_hall" -> com.ditto.runeraid.proto.Wing.WING_CASTLE_GREAT_HALL
            "castle_chapel_crypt" -> com.ditto.runeraid.proto.Wing.WING_CASTLE_CHAPEL_CRYPT
            "castle_throne_room" -> com.ditto.runeraid.proto.Wing.WING_CASTLE_THRONE_ROOM
            "jungle_trail" -> com.ditto.runeraid.proto.Wing.WING_JUNGLE_TRAIL
            "jungle_ruin_crossing" -> com.ditto.runeraid.proto.Wing.WING_JUNGLE_RUIN_CROSSING
            "jungle_temple_courtyard" -> com.ditto.runeraid.proto.Wing.WING_JUNGLE_TEMPLE_COURTYARD
            "jungle_boss_crater" -> com.ditto.runeraid.proto.Wing.WING_JUNGLE_BOSS_CRATER
            "office_cubes" -> com.ditto.runeraid.proto.Wing.WING_OFFICE_CUBES
            else -> com.ditto.runeraid.proto.Wing.WING_UNSPECIFIED
        }
        private fun roomKindOf(k: com.ditto.runeraid.rules.RoomKind) = when (k) {
            com.ditto.runeraid.rules.RoomKind.BOSS -> com.ditto.runeraid.proto.RoomKind.ROOM_KIND_BOSS
            com.ditto.runeraid.rules.RoomKind.ELITE -> com.ditto.runeraid.proto.RoomKind.ROOM_KIND_ELITE
            com.ditto.runeraid.rules.RoomKind.TREASURE -> com.ditto.runeraid.proto.RoomKind.ROOM_KIND_TREASURE
            com.ditto.runeraid.rules.RoomKind.NORMAL -> com.ditto.runeraid.proto.RoomKind.ROOM_KIND_NORMAL
        }
        private fun difficultyOf(d: Difficulty) = when (d) {
            Difficulty.EASY -> com.ditto.runeraid.proto.Difficulty.DIFFICULTY_EASY
            Difficulty.NORMAL -> com.ditto.runeraid.proto.Difficulty.DIFFICULTY_NORMAL
            Difficulty.HARD -> com.ditto.runeraid.proto.Difficulty.DIFFICULTY_HARD
        }
        private fun outcomeOf(s: CastStatus) = when (s) {
            CastStatus.OK -> com.ditto.runeraid.proto.CastOutcome.CAST_OUTCOME_OK
            CastStatus.NO_POWER -> com.ditto.runeraid.proto.CastOutcome.CAST_OUTCOME_NO_POWER
            CastStatus.INVALID -> com.ditto.runeraid.proto.CastOutcome.CAST_OUTCOME_INVALID
            CastStatus.NO_TARGET -> com.ditto.runeraid.proto.CastOutcome.CAST_OUTCOME_NO_TARGET
            CastStatus.KNOCKED_DOWN -> com.ditto.runeraid.proto.CastOutcome.CAST_OUTCOME_KNOCKED_DOWN
        }
        private fun comboOf(c: Combo) = when (c) {
            Combo.SHATTER -> com.ditto.runeraid.proto.Combo.COMBO_SHATTER
            Combo.STEAM_BURST -> com.ditto.runeraid.proto.Combo.COMBO_STEAM_BURST
            Combo.TOXIC_FLARE -> com.ditto.runeraid.proto.Combo.COMBO_TOXIC_FLARE
            Combo.JUDGMENT -> com.ditto.runeraid.proto.Combo.COMBO_JUDGMENT
        }
        private fun elementOf(e: Element) = when (e) {
            Element.PHYSICAL -> com.ditto.runeraid.proto.Element.ELEMENT_PHYSICAL
            Element.FIRE -> com.ditto.runeraid.proto.Element.ELEMENT_FIRE
            Element.ICE -> com.ditto.runeraid.proto.Element.ELEMENT_ICE
            Element.HOLY -> com.ditto.runeraid.proto.Element.ELEMENT_HOLY
            Element.POISON -> com.ditto.runeraid.proto.Element.ELEMENT_POISON
        }
        private fun lifeOf(l: HeroLife) = when (l) {
            HeroLife.UP -> com.ditto.runeraid.proto.HeroLife.HERO_LIFE_UP
            HeroLife.UNCONSCIOUS -> com.ditto.runeraid.proto.HeroLife.HERO_LIFE_UNCONSCIOUS
            HeroLife.DEAD -> com.ditto.runeraid.proto.HeroLife.HERO_LIFE_DEAD
        }
        private fun classOf(id: String) = when (id) {
            "mage" -> HeroClass.HERO_CLASS_MAGE
            "cleric" -> HeroClass.HERO_CLASS_CLERIC
            "rogue" -> HeroClass.HERO_CLASS_ROGUE
            else -> HeroClass.HERO_CLASS_WARRIOR
        }
    }
}
