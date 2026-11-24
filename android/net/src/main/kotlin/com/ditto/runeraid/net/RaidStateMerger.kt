package com.ditto.runeraid.net

import com.ditto.runeraid.net.TableClient.HeroView
import com.ditto.runeraid.net.TableClient.LootView
import com.ditto.runeraid.net.TableClient.MonsterView
import com.ditto.runeraid.net.TableClient.Pop
import com.ditto.runeraid.net.TableClient.PopKind
import com.ditto.runeraid.net.TableClient.PopTarget
import com.ditto.runeraid.net.TableClient.RaidView
import com.ditto.runeraid.net.TableClient.UiState
import com.ditto.runeraid.proto.State
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.Difficulty
import com.ditto.runeraid.rules.HeroLife
import com.ditto.runeraid.rules.NumberText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * The State → [UiState] step of [TableClient] (its `onState`), kept free of Android and Ditto so it can be unit-tested.
 * Not thread-safe: call it from the one coroutine that reads the host's messages.
 */
class RaidStateMerger(private val balance: Balance, private val nextPopId: () -> Int) {
    private var lastHeroHp: Map<Int, Pair<Int, Int>> = emptyMap() // slot to (hp, maxHp)
    private var lastMonsterHp: Map<Int, Int> = emptyMap()

    /** A new raid (the lobby, or leaving): no HP to compare the next State with. */
    fun reset() {
        lastHeroHp = emptyMap()
        lastMonsterHp = emptyMap()
    }

    /**
     * Apply one State to [flow]; returns the raid view it produced. [interruptPending]: reads the [InterruptGate] now; it
     * is called inside the update, so an Interrupt sent from the UI while the view was being built is not overwritten.
     */
    fun onState(flow: MutableStateFlow<UiState>, state: State, nowMs: Long, interruptPending: () -> Boolean): RaidView {
        val view = view(state, nowMs)
        // Pop ids are taken once, outside the update (its block may run more than once).
        val newPops = popChanges(view)
        // One update per State: the raid, its pops and the interrupt flag land in the same frame.
        flow.update { s ->
            val raid = share(view, s.raid, s.mySlot)
            val kept = prunePops(s.pops, nowMs)
            s.copy(
                raid = raid,
                lastTargeted = bindAlert(s.lastTargeted, raid),
                pops = if (newPops.isEmpty()) kept else kept + newPops,
                interruptPending = interruptPending(),
            )
        }
        return view
    }

    /** The view of one State, all new instances. */
    fun view(state: State, nowMs: Long): RaidView = RaidView(
        monsters = state.monsters.mapIndexed { i, m ->
            MonsterView(i, m.id, m.hp_pct, TableClient.elementOf(m.glow), m.frozen, m.poisoned, m.marked,
                ability = m.ability, abilityMs = m.ability_ms, abilityWindupMs = m.ability_windup_ms,
                abilityTarget = if (m.ability_target > 0) m.ability_target - 1 else null, boss = m.boss)
        },
        heroes = state.heroes.map { h ->
            HeroView(h.slot, TableClient.classIdOf(h.hero_class), h.portrait_id, h.hp, h.max_hp, h.down_ms, h.shielded, h.guarded, h.taunting, h.name,
                life = when (h.life) {
                    com.ditto.runeraid.proto.HeroLife.HERO_LIFE_UNCONSCIOUS -> HeroLife.UNCONSCIOUS
                    com.ditto.runeraid.proto.HeroLife.HERO_LIFE_DEAD -> HeroLife.DEAD
                    else -> HeroLife.UP
                },
                reviveWindowMs = h.revive_window_ms, away = h.away, shieldMs = h.shield_ms,
                hitBy = if (h.hit_by > 0) h.hit_by - 1 else null,
                vote = difficultyOf(h.vote), bot = h.bot)
        },
        loot = state.loot.filter { !it.claimed }.map { l -> LootView(l.loot_id, l.item_id, lootName(l.item_id)) },
        score = state.score,
        powerTenths = state.your_power_tenths,
        hand = state.hand,
        receivedAtMs = nowMs,
        belt = state.belt,
        // [share] works out the real teammates for the phone's seat; don't build a throwaway list here.
        teammates = emptyList(),
        roomMsLeft = state.room_ms_left,
        enraged = state.enraged,
        interruptReady = state.interrupt_ready,
        treasure = state.loot.map { l ->
            LootView(l.loot_id, l.item_id, lootName(l.item_id),
                claimed = l.claimed, takenBySlot = if (l.claimed_by > 0) l.claimed_by - 1 else null)
        },
    )

    private fun lootName(itemId: Int): String = balance.loot.firstOrNull { it.wireId == itemId }?.name ?: "Potion"

    /**
     * Every hero's HP change (anyone's heal, a monster's hit) pops on their card; a monster losing HP
     * flashes (your own hits also get a number, from CastResult). Remembers this State's HP for the next one.
     */
    private fun popChanges(view: RaidView): List<Pop> {
        val now = view.receivedAtMs
        val out = ArrayList<Pop>()
        view.heroes.forEach { h ->
            val (hp, maxHp) = lastHeroHp[h.slot] ?: return@forEach
            if (maxHp != h.maxHp || hp == h.hp) return@forEach
            out += if (h.hp > hp) Pop(nextPopId(), PopTarget.Hero(h.slot), "+${NumberText.grouped(h.hp - hp)}", PopKind.HEAL, now)
            else Pop(nextPopId(), PopTarget.Hero(h.slot), "-${NumberText.grouped(hp - h.hp)}", PopKind.DAMAGE, now, source = h.hitBy)
        }
        lastHeroHp = view.heroes.associate { it.slot to (it.hp to it.maxHp) }
        view.monsters.forEach { m ->
            if ((lastMonsterHp[m.index] ?: 0) > m.hpPercent) out += Pop(nextPopId(), PopTarget.Monster(m.index), "", PopKind.FLASH, now)
        }
        lastMonsterHp = view.monsters.associate { it.index to it.hpPercent }
        return out
    }

    companion object {
        /** How long a pop stays in [UiState.pops]. */
        const val POP_LIFETIME_MS = 2000L

        /** [pops] without the ones older than [POP_LIFETIME_MS] at [nowMs]; the same list when none expired. */
        fun prunePops(pops: List<Pop>, nowMs: Long): List<Pop> =
            if (pops.all { nowMs - it.atMs <= POP_LIFETIME_MS }) pops else pops.filter { nowMs - it.atMs <= POP_LIFETIME_MS }

        /**
         * [fresh] with every part that equals [previous]'s replaced by [previous]'s instance: each unchanged monster, hero
         * and potion, and each whole list when nothing in it changed. A changed item is always the new one. [mySlot]: the
         * seat [RaidView.me] and [RaidView.teammates] are for.
         */
        fun share(fresh: RaidView, previous: RaidView?, mySlot: Int?): RaidView {
            val heroes = shareList(fresh.heroes, previous?.heroes)
            val teammates = when {
                previous == null -> heroes.filter { it.slot != mySlot }
                heroes === previous.heroes && previous.mySlot == mySlot -> previous.teammates
                else -> heroes.filter { it.slot != mySlot }.let { if (it == previous.teammates) previous.teammates else it }
            }
            return RaidView(
                monsters = shareList(fresh.monsters, previous?.monsters),
                heroes = heroes,
                loot = shareList(fresh.loot, previous?.loot),
                score = fresh.score,
                powerTenths = fresh.powerTenths,
                hand = shareList(fresh.hand, previous?.hand),
                receivedAtMs = fresh.receivedAtMs,
                belt = shareList(fresh.belt, previous?.belt),
                roomMsLeft = fresh.roomMsLeft,
                enraged = fresh.enraged,
                interruptReady = fresh.interruptReady,
                treasure = shareList(fresh.treasure, previous?.treasure),
                mySlot = mySlot,
                teammates = teammates,
            )
        }

        /** [fresh] with each item equal to [old]'s at the same index taken from [old]; [old] itself when all are equal. */
        @Suppress("UNCHECKED_CAST")
        fun <T> shareList(fresh: List<T>, old: List<T>?): List<T> {
            if (old == null) return fresh
            if (fresh.isEmpty()) return if (old.isEmpty()) old else fresh
            var same = fresh.size == old.size
            val out = ArrayList<T>(fresh.size)
            for (i in fresh.indices) {
                val x = fresh[i]
                val o = if (i < old.size) old[i] else null
                if (i < old.size && o == x) out.add(o as T) else { same = false; out.add(x) }
            }
            return if (same) old else out
        }

        /**
         * The warning's "Uncountered" figure belongs to one telegraph: bind it to the ability on the first
         * State that shows it (Targeted may arrive first), and drop it once that telegraph ends.
         */
        fun bindAlert(alert: TableClient.TargetedAlert?, view: RaidView): TableClient.TargetedAlert? = alert?.let { a ->
            val m = view.monsters.getOrNull(a.monsterIndex)
            when {
                a.ability == 0 -> if (m?.telegraphing == true) a.copy(ability = m.ability) else a
                m?.telegraphing == true && m.ability == a.ability -> a
                else -> null
            }
        }

        fun difficultyOf(d: com.ditto.runeraid.proto.Difficulty): Difficulty? = when (d) {
            com.ditto.runeraid.proto.Difficulty.DIFFICULTY_EASY -> Difficulty.EASY
            com.ditto.runeraid.proto.Difficulty.DIFFICULTY_NORMAL -> Difficulty.NORMAL
            com.ditto.runeraid.proto.Difficulty.DIFFICULTY_HARD -> Difficulty.HARD
            else -> null
        }
    }
}
