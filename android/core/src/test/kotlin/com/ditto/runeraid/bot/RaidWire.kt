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

/** The JVM hosts project the authoritative RaidRoom into the same per-seat stream messages. */
class RaidWire(
    private val room: RaidRoom,
    private val balance: Balance,
    private val ids: List<String>,
    private val send: (Int, Envelope, Long) -> Unit,
    private val events: (Long) -> Unit,
) {
    private var stateTick = 0

    fun handle(slot: Int, bytes: ByteArray, now: Long) {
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

    /** A telegraph: the named hero's phone (a slam: every phone) gets Targeted, with the hit it would take uncountered. */
    fun targeted(ev: RaidEvent.AbilityTelegraph, now: Long) {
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
    fun roomResults(r: com.ditto.runeraid.rules.ResultsView): RoomResults {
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

    fun phase(): Envelope = Envelope(phase = PhaseChange(
        phase = Phase.PHASE_ROOM, room_index = room.roomIndex, wing = wingOf(room.wing), difficulty = difficultyOf(room.difficulty),
        room_count = room.roomCount,
        room_kind = roomKindOf(room.kind),
        special_run = if (room.dittoOffice) com.ditto.runeraid.rules.RaidRoom.DITTO_OFFICE else "",
    ))

    fun sendStates(now: Long) {
        val v = room.view(now)
        stateTick++
        val monsters = v.monsters.map { m ->
            val t = m.telegraph
            MonsterState(id = m.wireId, hp_pct = m.hpPercent, glow = if (m.glowing) elementOf(m.weakness) else com.ditto.runeraid.proto.Element.ELEMENT_UNSPECIFIED,
                frozen = m.frozen, poisoned = m.poisoned, marked = m.marked, setups = m.setups, boss = m.boss,
                ability = t?.abilityWireId ?: 0, ability_ms = t?.msLeft(now)?.toInt() ?: 0,
                ability_windup_ms = t?.let { (it.landsAtMs - it.startMs).toInt() } ?: 0,
                ability_target = t?.targetId?.let { slotOf(it)?.plus(1) } ?: 0)
        }
        val heroes = v.players.mapNotNull { p ->
            val s = slotOf(p.id) ?: return@mapNotNull null
            HeroState(slot = s, hero_class = classOf(p.classId), hp = maxOf(0, p.hp), max_hp = p.maxHp, down_ms = p.downMs.toInt(),
                shielded = p.blocking || p.dodging, guarded = p.guardedBy != null, taunting = p.taunting, life = lifeOf(p.life),
                revive_window_ms = p.reviveWindowMs.toInt(), away = p.away, regen_ticks = p.regenTicks)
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
        fun difficultyOf(d: Difficulty) = when (d) {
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
            Element.NATURE -> com.ditto.runeraid.proto.Element.ELEMENT_NATURE
            Element.SHADOW -> com.ditto.runeraid.proto.Element.ELEMENT_SHADOW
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
            "druid" -> HeroClass.HERO_CLASS_DRUID
            "warlock" -> HeroClass.HERO_CLASS_WARLOCK
            "ranger" -> HeroClass.HERO_CLASS_RANGER
            "monk" -> HeroClass.HERO_CLASS_MONK
            else -> HeroClass.HERO_CLASS_WARRIOR
        }
    }
}
