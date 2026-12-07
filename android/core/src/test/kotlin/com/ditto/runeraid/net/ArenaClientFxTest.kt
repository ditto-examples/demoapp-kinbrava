package com.ditto.runeraid.net

import com.ditto.runeraid.rules.ArenaHitOutcome
import com.ditto.runeraid.rules.Balance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Task 7: the Arena client's effect inputs ([ArenaFx], which `ArenaClient` appends to `UiState.fxInputs`): my slot is 0
 * and the opponent's 1, every input numbered, newest last, at most 32.
 */
class ArenaClientFxTest {
    private val balance = Balance.default
    private val firebolt = balance.card("firebolt")
    private val siphon = balance.card("siphon")

    @Test
    fun castHitAndNoPowerAppendFxInputs() {
        val fx = ArenaFx()
        var list = emptyList<DuelFxInput>()

        // My cast at the opponent: the bolt leaves now.
        list = fx.myCast(list, firebolt)
        // Their answer: my hit, with what it did.
        list = fx.myHit(list, siphon, ArenaHitOutcome(damage = 12, weakness = true, knockedOut = true, blocked = false, reflected = 3))
        // Their cast at me: the bolt and the hit at once.
        list = fx.theirCast(list, firebolt, ArenaHitOutcome(damage = 0, weakness = false, knockedOut = false, blocked = true, reflected = 0))
        // A card cast on myself (Second Wind heals 20 % of my max HP), and one I couldn't afford.
        list = fx.selfCast(list, balance.card("second_wind"), maxHp = 250)
        list = fx.noPower(list, firebolt)

        assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L), list.map { it.seq })
        assertEquals(
            listOf(DuelFxInput.Source.ARENA_CAST, DuelFxInput.Source.ARENA_HIT, DuelFxInput.Source.ARENA_CAST,
                DuelFxInput.Source.ARENA_HIT, DuelFxInput.Source.SELF_CAST, DuelFxInput.Source.NO_POWER),
            list.map { it.source },
        )
        assertEquals(DuelFxInput(1, DuelFxInput.Source.ARENA_CAST, 0, 1, cardId = firebolt.wireId, label = "Firebolt", element = "fire"), list[0])
        assertEquals(
            DuelFxInput(2, DuelFxInput.Source.ARENA_HIT, 0, 1, cardId = siphon.wireId, label = "Siphon", element = "physical",
                amount = 12, weakness = true, knockedOut = true, siphon = true, reflected = 3),
            list[1],
        )
        assertEquals(1 to 0, list[2].caster to list[2].target)
        assertEquals(1 to 0, list[3].caster to list[3].target)
        assertTrue(list[3].blocked)
        assertEquals(DuelFxInput.SelfEffect.HEAL, list[4].selfEffect)
        assertEquals(50, list[4].amount)
        assertEquals(0 to 0, list[4].caster to list[4].target)
        assertEquals(DuelFxInput(6, DuelFxInput.Source.NO_POWER, 0, 0, cardId = firebolt.wireId, label = "Firebolt", element = "fire"), list[5])

        // A report for a cast this phone no longer knows: no card, no name.
        val unknown = fx.myHit(list, null, ArenaHitOutcome(5, false, false, false, 0)).last()
        assertEquals("" to 0, unknown.label to unknown.cardId)
        assertEquals(false, unknown.siphon)

        // At most the newest 32.
        repeat(40) { list = fx.noPower(list, firebolt) }
        assertEquals(DuelFxInput.MAX, list.size)
        assertEquals(47L, list.last().seq) // seq 7 went to the unknown report above
    }
}

/**
 * Final review I1 (Swift twin `DuelFxInputTests.theirSelfCardAndKnockOutAppendFxInputs`): the opponent's self card (their
 * ArenaNote) is a self cast by slot 1 with the stats of the card on their max HP; a knockout no hit reported is a
 * KNOCK_OUT from the other hero.
 */
class ArenaClientTheirFxTest {
    private val balance = Balance.default

    @Test
    fun theirSelfCardAndKnockOutAppendFxInputs() {
        val fx = ArenaFx()
        var list = fx.theirSelfCast(emptyList(), balance.card("shield_wall"), maxHp = 300)
        list = fx.theirSelfCast(list, balance.card("second_wind"), maxHp = 250)
        list = fx.knockOut(list, ArenaFx.ME)
        list = fx.knockOut(list, ArenaFx.OPPONENT)
        assertEquals(listOf(1L, 2L, 3L, 4L), list.map { it.seq })
        assertEquals(DuelFxInput(1, DuelFxInput.Source.SELF_CAST, 1, 1, cardId = 104, label = "Shield Wall",
            selfEffect = DuelFxInput.SelfEffect.SHIELD), list[0])
        assertEquals(DuelFxInput(2, DuelFxInput.Source.SELF_CAST, 1, 1, cardId = 107, label = "Second Wind",
            amount = 50, selfEffect = DuelFxInput.SelfEffect.HEAL), list[1])
        assertEquals(DuelFxInput(3, DuelFxInput.Source.KNOCK_OUT, 1, 0), list[2])
        assertEquals(DuelFxInput(4, DuelFxInput.Source.KNOCK_OUT, 0, 1), list[3])
    }
}

/** Task 7 fix 1: a knockout the Arena's inputs reported is never drawn again from the state's later KO edge. */
class ArenaKoLatchTest {
    private val firebolt = Balance.default.card("firebolt")

    @Test
    fun anInputKoThenTheEdgeInALaterUpdateGivesOneKo() {
        val fx = ArenaFx()
        val latch = ArenaKoLatch()
        // Update 1: their hit knocks me out (the input's K.O.); my hero's state isn't knocked out yet.
        val inputs = fx.theirCast(emptyList(), firebolt, ArenaHitOutcome(40, weakness = false, knockedOut = true))
        latch.note(inputs)
        // Update 2: no new input; my state's knockout edge arrives. It draws nothing: the input already drew the K.O.
        latch.note(emptyList())
        assertEquals(false, latch.edgeDraws(ArenaFx.ME))
        // The opponent's knockout with no input (a reflected blow, a timeout) still draws from the edge.
        assertEquals(true, latch.edgeDraws(ArenaFx.OPPONENT))
        // My K.O. of them, reported by their phone: the same.
        latch.note(fx.myHit(inputs, firebolt, ArenaHitOutcome(30, weakness = false, knockedOut = true)))
        assertEquals(false, latch.edgeDraws(ArenaFx.OPPONENT))
        // A new match forgets it.
        latch.reset()
        assertEquals(true, latch.edgeDraws(ArenaFx.ME))
        assertEquals(true, latch.edgeDraws(ArenaFx.OPPONENT))
    }

    /**
     * Final review I1 (Swift twin `DuelFxInputTests.aKoEdgeNoInputReportedAddsOneKnockOut`): the state's knockout edge (was
     * not, now is) adds one KNOCK_OUT input unless an input already reported it; no edge, no input.
     */
    @Test
    fun aKoEdgeNoInputReportedAddsOneKnockOut() {
        val fx = ArenaFx()
        val latch = ArenaKoLatch()
        // My own reflected blow knocked me out: no input says so.
        val list = fx.myHit(emptyList(), firebolt, ArenaHitOutcome(10, weakness = false, knockedOut = false, reflected = 99))
        latch.note(list)
        val ko = latch.edge(list, fx, ArenaFx.ME, was = false, now = true)
        assertEquals(DuelFxInput(2, DuelFxInput.Source.KNOCK_OUT, 1, 0), ko?.last())
        assertEquals(null, latch.edge(list, fx, ArenaFx.ME, was = true, now = true)) // no edge
        assertEquals(null, latch.edge(list, fx, ArenaFx.ME, was = false, now = false)) // not knocked out
        // Their knockout, reported by my hit: the edge adds nothing.
        val reported = fx.myHit(list, firebolt, ArenaHitOutcome(30, weakness = false, knockedOut = true))
        latch.note(reported)
        assertEquals(null, latch.edge(reported, fx, ArenaFx.OPPONENT, was = false, now = true))
    }
}

/**
 * Final review I1: `ArenaClient` runs every state change through [withKnockOuts] (Swift twin: its `me` / `opponent`
 * observers): a knockout no input reported becomes one KNOCK_OUT input; one an input reported, none.
 */
class ArenaKnockOutEdgeTest {
    private val firebolt = Balance.default.card("firebolt")
    private val me = com.ditto.runeraid.rules.ArenaHeroView(100, 100, 0, emptyList(), com.ditto.runeraid.rules.Element.FIRE, false, false)
    private val opp = ArenaOpponent("p", "k", "Vex", "mage", 3, hp = 100, maxHp = 100)

    @Test
    fun stateKoEdgesAddOneKnockOutEach() {
        val fx = ArenaFx()
        val latch = ArenaKoLatch()
        val live = ArenaUiState(phase = ArenaPhase.Live, me = me, opponent = opp)
        // My own reflected blow knocks me out: no input says so, the edge adds the K.O.
        var next = live.copy(me = me.copy(hp = 0, knockedOut = true))
        next = latch.withKnockOuts(live, next, fx)
        assertEquals(listOf(DuelFxInput(1, DuelFxInput.Source.KNOCK_OUT, 1, 0)), next.fxInputs)
        // The same state again: no edge, nothing more.
        assertEquals(next, latch.withKnockOuts(next, next, fx))
        // Their knockout, reported by my hit in this very change: the input draws it, the edge adds nothing.
        val reported = next.copy(opponent = opp.copy(knockedOut = true),
            fxInputs = fx.myHit(next.fxInputs, firebolt, ArenaHitOutcome(30, weakness = false, knockedOut = true)))
        assertEquals(reported, latch.withKnockOuts(next, reported, fx))
    }
}
