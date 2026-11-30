package com.ditto.runeraid.android

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.ditto.runeraid.net.TableClient
import com.ditto.runeraid.net.TablePhase
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.HeroLife
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Review Focus 1 (Task 5): a card dropped in the same frame as a State hits the current target. The fight's callbacks
 * are made once ([FightActions] on a [FightInputs] reader) and never rebuilt when a State arrives, so each test makes
 * them first, then changes the State (and, where the layout would, the frames) without making them again, then drops.
 */
class FightInputsTest {
    private val balance = Balance.default
    private fun card(id: String): CardDef = balance.cards.first { it.id == id }

    private data class Cast(val card: Int, val monster: Int?, val hero: Int?)

    private class Recorder : FightSink {
        val casts = mutableListOf<Cast>()
        val items = mutableListOf<Pair<Int, Int?>>()
        override fun cast(card: CardDef, monster: Int?, heroSlot: Int?) { casts += Cast(card.wireId, monster, heroSlot) }
        override fun useItem(itemWireId: Int, heroSlot: Int?) { items += itemWireId to heroSlot }
    }

    private fun monster(index: Int, hp: Int = 100) = TableClient.MonsterView(index, wireId = 1, hpPercent = hp, glow = null,
        frozen = false, poisoned = false, marked = false)

    private fun hero(slot: Int, life: HeroLife = HeroLife.UP) = TableClient.HeroView(slot, "cleric", 1, hp = 100, maxHp = 100,
        downMs = 0, shielded = false, guarded = false, taunting = false, name = "H$slot", life = life)

    private fun state(monsters: List<TableClient.MonsterView>, heroes: List<TableClient.HeroView>, belt: List<Int> = emptyList()) =
        TableClient.UiState(phase = TablePhase.Connected(0), raid = TableClient.RaidView(monsters, heroes, emptyList(),
            score = 0, powerTenths = 100, hand = emptyList(), receivedAtMs = 0, belt = belt, mySlot = 0))

    private class Setup(initial: TableClient.UiState, balance: Balance) {
        val state = mutableStateOf(initial)
        val inputs = FightInputs(state, mutableStateOf(null), mutableStateOf(null)) { balance.cardByWireId(it) }
        val frames = FightFrames()
        val sink = Recorder()
        val actions = FightActions(inputs, frames, sink, density = 1f)

        init {
            // Two monster columns side by side in a 300 px tall panel; party cards for slots 1 and 2; the You card.
            frames.monsterPanel.fixed = Rect(0f, 0f, 400f, 300f)
            frames.monsterRow.fixed = Rect(0f, 0f, 400f, 300f)
            frames.monsters.slot(0).fixed = Rect(0f, 0f, 190f, 300f)
            frames.monsters.slot(1).fixed = Rect(210f, 0f, 400f, 300f)
            frames.heroes.slot(1).fixed = Rect(0f, 400f, 190f, 500f)
            frames.heroes.slot(2).fixed = Rect(210f, 400f, 400f, 500f)
            frames.heroes.slot(0).fixed = Rect(0f, 600f, 400f, 700f)
        }
    }

    private val overMonster0 = Offset(50f, 150f)
    private val overParty1 = Offset(50f, 450f)

    @Test
    fun anAttackDroppedJustAfterItsMonsterDiedNeverHitsIt() {
        val s = Setup(state(listOf(monster(0), monster(1)), listOf(hero(0), hero(1), hero(2))), balance)
        val cleave = card("cleave")
        // Before: on monster 0's column it hits monster 0.
        s.actions.drop(cleave, overMonster0, draggedUp = false)
        assertEquals(listOf(Cast(cleave.wireId, 0, null)), s.sink.casts)
        s.sink.casts.clear()

        // A State arrives in the same frame: monster 0 is dead. Same callbacks, same finger.
        s.state.value = state(listOf(monster(0, hp = 0), monster(1)), listOf(hero(0), hero(1), hero(2)))
        // Let go on the dead monster's column: no living monster there, not flung up, so nothing is cast…
        s.actions.drop(cleave, overMonster0, draggedUp = false)
        assertTrue(s.sink.casts.isEmpty(), "a drop on a dead monster cast ${s.sink.casts}")
        assertTrue(!s.actions.dropTarget(cleave, overMonster0), "the dead monster's column is still a drop target")
        // …and flung up from there, it goes to the living one.
        s.actions.drop(cleave, overMonster0, draggedUp = true)
        assertEquals(listOf(Cast(cleave.wireId, 1, null)), s.sink.casts)
    }

    @Test
    fun aPickedAttackTappedOnAMonsterThatJustDiedIsKept() {
        val s = Setup(state(listOf(monster(0), monster(1)), listOf(hero(0), hero(1))), balance)
        s.actions.tapCard(card("cleave"))
        s.state.value = state(listOf(monster(0, hp = 0), monster(1)), listOf(hero(0), hero(1)))
        s.actions.tapMonster(0)
        s.actions.tapPanel(overMonster0)
        assertTrue(s.sink.casts.isEmpty(), "cast on a dead monster: ${s.sink.casts}")
        assertEquals(card("cleave").wireId, s.inputs.selected.value, "the pick was dropped")
        s.actions.tapMonster(1)
        assertEquals(listOf(Cast(card("cleave").wireId, 1, null)), s.sink.casts)
        assertNull(s.inputs.selected.value)
    }

    @Test
    fun aHealDroppedWhereATeammateJustMovedGoesOnTheTeammateNowThere() {
        val s = Setup(state(listOf(monster(0)), listOf(hero(0), hero(1), hero(2))), balance)
        val heal = card("heal")
        s.actions.drop(heal, overParty1, draggedUp = false)
        assertEquals(listOf(Cast(heal.wireId, null, 1)), s.sink.casts)
        s.sink.casts.clear()

        // A State in the same frame: slot 1 left and slot 2 now stands where slot 1 was (the party row re-placed its cards).
        s.state.value = state(listOf(monster(0)), listOf(hero(0), hero(2)))
        s.frames.heroes.slot(1).clear()
        s.frames.heroes.slot(2).fixed = Rect(0f, 400f, 190f, 500f)
        s.actions.drop(heal, overParty1, draggedUp = false)
        assertEquals(listOf(Cast(heal.wireId, null, 2)), s.sink.casts)
    }

    @Test
    fun anAllyCardLetGoUsesTheTeammatesOfTheLatestState() {
        val s = Setup(state(listOf(monster(0)), listOf(hero(0), hero(1), hero(2))), balance)
        val guard = card("guard_ally")
        // Two teammates up: flung up, it waits for a pick.
        s.actions.drop(guard, Offset(200f, 900f), draggedUp = true)
        assertTrue(s.sink.casts.isEmpty())
        assertEquals(guard.wireId, s.inputs.selected.value)
        s.inputs.selected.value = null

        // A State: slot 2 is knocked down, so only slot 1 can take it, and it goes straight there.
        s.state.value = state(listOf(monster(0)), listOf(hero(0), hero(1), hero(2, HeroLife.UNCONSCIOUS)))
        s.actions.drop(guard, Offset(200f, 900f), draggedUp = true)
        assertEquals(listOf(Cast(guard.wireId, null, 1)), s.sink.casts)

        // And with nobody left to guard, the Message card says why.
        s.sink.casts.clear()
        s.state.value = state(listOf(monster(0)), listOf(hero(0)))
        s.actions.drop(guard, Offset(200f, 900f), draggedUp = true)
        assertTrue(s.sink.casts.isEmpty())
        assertEquals("${guard.name}: no teammate to help", s.inputs.dropReason.value)
    }

    @Test
    fun aPickedPotionTappedOnAHeroUsesTheBeltOfTheLatestState() {
        val s = Setup(state(listOf(monster(0)), listOf(hero(0), hero(1)), belt = listOf(601, 602)), balance)
        s.actions.tapBelt(1)
        // A State: the first potion was used elsewhere, so slot 1 of the belt is now empty.
        s.state.value = state(listOf(monster(0)), listOf(hero(0), hero(1)), belt = listOf(602))
        s.actions.tapHero(1)
        assertTrue(s.sink.items.isEmpty(), "a potion from a stale belt was used: ${s.sink.items}")
        s.actions.tapBelt(0)
        s.actions.tapHero(1)
        assertEquals(listOf<Pair<Int, Int?>>(602 to 1), s.sink.items)
    }

    @Test
    fun aKnockedDownPlayersDropDoesNothing() {
        val s = Setup(state(listOf(monster(0)), listOf(hero(0), hero(1))), balance)
        s.state.value = state(listOf(monster(0)), listOf(hero(0, HeroLife.UNCONSCIOUS), hero(1)))
        s.actions.drop(card("cleave"), overMonster0, draggedUp = true)
        assertTrue(s.sink.casts.isEmpty())
    }
}
