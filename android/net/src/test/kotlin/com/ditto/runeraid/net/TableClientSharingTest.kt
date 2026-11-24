package com.ditto.runeraid.net

import com.ditto.runeraid.net.TableClient.Pop
import com.ditto.runeraid.net.TableClient.PopKind
import com.ditto.runeraid.net.TableClient.PopTarget
import com.ditto.runeraid.net.TableClient.UiState
import com.ditto.runeraid.proto.HeroClass
import com.ditto.runeraid.proto.HeroState
import com.ditto.runeraid.proto.LootDrop
import com.ditto.runeraid.proto.MonsterState
import com.ditto.runeraid.proto.State
import com.ditto.runeraid.rules.Balance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * TableClient's State step ([RaidStateMerger]) reuses unchanged data, so the fight's composables can skip on `===`
 * (review R1#5/#30, R3-S5/M3). Android only; iOS has its own TableClient.
 */
class TableClientSharingTest {
    private var popId = 1
    private val merger = RaidStateMerger(Balance.default) { popId++ }
    private val flow = MutableStateFlow(UiState(phase = TableClient.Phase.Connected(0)))

    private fun state(monsterHp: List<Int> = listOf(100, 80), heroHp: List<Int> = listOf(50, 60, 70), claimed: Boolean = false) = State(
        monsters = monsterHp.mapIndexed { i, hp -> MonsterState(id = i + 1, hp_pct = hp) },
        heroes = heroHp.mapIndexed { slot, hp ->
            HeroState(slot = slot, hero_class = HeroClass.HERO_CLASS_MAGE, portrait_id = 1, hp = hp, max_hp = 100, name = "Hero$slot")
        },
        loot = listOf(LootDrop(loot_id = 7, item_id = 1, claimed = claimed)),
        hand = listOf(1, 2, 3, 4),
        belt = listOf(5),
        your_power_tenths = 30,
    )

    private fun apply(s: State, now: Long) = merger.onState(flow, s, now) { false }

    @Test
    fun identicalStatesReuseEveryInstance() {
        apply(state(), 1_000)
        val a = flow.value
        apply(state(), 1_100)
        val b = flow.value
        val ra = a.raid!!; val rb = b.raid!!
        assertNotSame(ra, rb) // receivedAtMs moved on
        assertEquals(1_100, rb.receivedAtMs)
        assertSame(ra.monsters, rb.monsters)
        assertSame(ra.heroes, rb.heroes)
        ra.monsters.indices.forEach { assertSame(ra.monsters[it], rb.monsters[it]) }
        ra.heroes.indices.forEach { assertSame(ra.heroes[it], rb.heroes[it]) }
        assertSame(ra.loot, rb.loot)
        assertSame(ra.treasure, rb.treasure)
        assertSame(ra.hand, rb.hand)
        assertSame(ra.belt, rb.belt)
        assertSame(a.teammates, b.teammates)
        assertSame(a.me, b.me)
        assertSame(a.pops, b.pops)
    }

    @Test
    fun teammatesAndMeAreComputedOncePerView() {
        apply(state(), 1_000)
        val s = flow.value
        assertSame(s.teammates, s.teammates)
        assertEquals(listOf(1, 2), s.teammates.map { it.slot })
        assertEquals(0, s.me?.slot)
        assertSame(s.raid!!.heroes[0], s.me)
        assertSame(s.raid!!.heroes[1], s.teammates[0])
    }

    @Test
    fun aSeatChangeRecomputesTeammates() {
        apply(state(), 1_000)
        flow.value = flow.value.copy(phase = TableClient.Phase.Connected(2))
        val s = flow.value
        assertEquals(listOf(0, 1), s.teammates.map { it.slot })
        assertEquals(2, s.me?.slot)
        apply(state(), 1_100)
        assertEquals(listOf(0, 1), flow.value.teammates.map { it.slot })
    }

    @Test
    fun oneMonsterHpChangeRenewsOnlyThatMonster() {
        apply(state(), 1_000)
        val a = flow.value.raid!!
        apply(state(monsterHp = listOf(100, 60)), 1_100)
        val b = flow.value.raid!!
        assertNotSame(a.monsters, b.monsters)
        assertSame(a.monsters[0], b.monsters[0])
        assertNotSame(a.monsters[1], b.monsters[1])
        assertEquals(60, b.monsters[1].hpPercent)
        assertSame(a.heroes, b.heroes)
        a.heroes.indices.forEach { assertSame(a.heroes[it], b.heroes[it]) }
        assertSame(a.loot, b.loot)
        assertSame(flow.value.teammates, flow.value.teammates)
    }

    @Test
    fun oneHeroHpChangeRenewsHeroesAndTeammates() {
        apply(state(), 1_000)
        val a = flow.value
        apply(state(heroHp = listOf(50, 40, 70)), 1_100)
        val b = flow.value
        assertSame(a.raid!!.monsters, b.raid!!.monsters)
        assertNotSame(a.raid!!.heroes, b.raid!!.heroes)
        assertSame(a.raid!!.heroes[0], b.raid!!.heroes[0])
        assertNotSame(a.raid!!.heroes[1], b.raid!!.heroes[1])
        assertSame(a.raid!!.heroes[2], b.raid!!.heroes[2])
        assertNotSame(a.teammates, b.teammates)
        assertEquals(40, b.teammates[0].hp)
        assertSame(a.me, b.me)
    }

    @Test
    fun claimedLootRenewsLootOnly() {
        apply(state(), 1_000)
        val a = flow.value.raid!!
        apply(state(claimed = true), 1_100)
        val b = flow.value.raid!!
        assertTrue(b.loot.isEmpty())
        assertNotSame(a.treasure, b.treasure)
        assertTrue(b.treasure[0].claimed)
        assertSame(a.monsters, b.monsters)
    }

    @Test
    fun expiredPopsArePrunedOnEveryState() {
        apply(state(), 1_000)
        apply(state(monsterHp = listOf(90, 80)), 1_100) // a flash at 1 100
        assertEquals(1, flow.value.pops.size)
        apply(state(monsterHp = listOf(90, 80)), 3_000) // 1 900 ms old: kept
        assertEquals(1, flow.value.pops.size)
        apply(state(monsterHp = listOf(90, 80)), 3_200) // 2 100 ms old: gone, with no new pop
        assertEquals(emptyList<Pop>(), flow.value.pops)
    }

    @Test
    fun oneStateIsOneEmissionCarryingRaidAndPops() = runBlocking {
        apply(state(), 1_000)
        val seen = mutableListOf<UiState>()
        // Unconfined runs the collector inline on every value set, so StateFlow conflation can't hide a second emission.
        val job = launch(Dispatchers.Unconfined) { flow.collect { seen += it } }
        seen.clear() // the current value
        // A hero hit, a heal and a monster hit in one State: three pops.
        apply(state(monsterHp = listOf(90, 80), heroHp = listOf(30, 60, 90)), 1_100)
        // The interrupt flag changes on this State too: still the same single emission.
        merger.onState(flow, state(monsterHp = listOf(80, 80), heroHp = listOf(30, 60, 90)), 1_200) { true }
        job.cancel()
        assertEquals(2, seen.size, "one emission per State")
        val first = seen[0]
        assertEquals(90, first.raid!!.monsters[0].hpPercent)
        assertEquals(
            listOf(PopTarget.Hero(0) to PopKind.DAMAGE, PopTarget.Hero(2) to PopKind.HEAL, PopTarget.Monster(0) to PopKind.FLASH),
            first.pops.map { it.target to it.kind },
        )
        assertEquals(listOf("-20", "+20", ""), first.pops.map { it.text })
        assertTrue(seen[1].interruptPending)
        assertEquals(4, seen[1].pops.size)
    }

    @Test
    fun popsArriveExactlyOnce() {
        apply(state(), 1_000)
        apply(state(monsterHp = listOf(90, 80)), 1_100)
        val ids = flow.value.pops.map { it.id }
        apply(state(monsterHp = listOf(90, 80)), 1_200)
        apply(state(monsterHp = listOf(90, 80)), 1_300)
        assertEquals(ids, flow.value.pops.map { it.id })
        assertEquals(1, flow.value.pops.size)
    }

    @Test
    fun interruptPendingIsReadInsideTheUpdate() {
        // An Interrupt sent from the UI while this State's view was being built: the gate already says pending.
        var gatePending = false
        apply(state(), 1_000)
        gatePending = true
        merger.onState(flow, state(), 1_100) { gatePending }
        assertTrue(flow.value.interruptPending)
    }

    @Test
    fun theFreshViewBuildsNoTeammates() {
        assertTrue(merger.view(state(), 1_000).teammates.isEmpty())
        apply(state(), 1_100)
        assertEquals(listOf(1, 2), flow.value.raid!!.teammates.map { it.slot })
    }
}
