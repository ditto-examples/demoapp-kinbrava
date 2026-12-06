package com.ditto.runeraid.net

import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.tournament.WatchAssist
import com.ditto.runeraid.tournament.WatchHit
import kotlin.test.Test
import kotlin.test.assertEquals

/** Task 7: the raw effect inputs the duel renderers turn into effects (cpp/fx `rrfx::Input`). */
class DuelFxInputTest {
    private val balance = Balance.default
    private val fireball = balance.card("fireball")
    private val names: (Int) -> String? = { balance.cardByWireId(it)?.name }
    private val elements: (Int) -> String? = { balance.cardByWireId(it)?.element?.name?.lowercase() }

    @Test
    fun ofTourneyHitCopiesEveryField() {
        val hit = TourneyWatchHit(
            7, WatchHit(caster = 2, target = 1, card = fireball.wireId, damage = 34, weakness = true, blocked = false,
                reflected = true, knockedOut = true, poison = false, selfCast = false, aimed = 0),
        )
        assertEquals(
            DuelFxInput(
                seq = 7, source = DuelFxInput.Source.TOURNEY_HIT, caster = 2, target = 1, aimed = 0, cardId = fireball.wireId,
                label = "Fireball", element = "fire", amount = 34, weakness = true, knockedOut = true, reflected = 1,
            ),
            DuelFxInput.of(hit, names, elements),
        )
        assertEquals(DuelFxInput.of(hit, names, elements), DuelFxInput.of(hit, balance))

        // No aimed slot on the wire: -1. Blocked and poison carry over; an unknown card has no name and no element.
        val plain = DuelFxInput.of(TourneyWatchHit(8, WatchHit(0, 1, 9_999, 5, weakness = false, blocked = true,
            reflected = false, knockedOut = false, poison = true, selfCast = false)), balance)
        assertEquals(-1, plain.aimed)
        assertEquals(true, plain.blocked)
        assertEquals(true, plain.poison)
        assertEquals("", plain.label)
        assertEquals("", plain.element)
        assertEquals(0, plain.reflected)

        // A card the caster cast on itself: the self cast (the module draws its name).
        val shield = balance.card("shield_wall")
        val self = DuelFxInput.of(TourneyWatchHit(9, WatchHit(3, 3, shield.wireId, 0, weakness = false, blocked = false,
            reflected = false, knockedOut = false, poison = false, selfCast = true)), balance)
        assertEquals(DuelFxInput.Source.SELF_CAST, self.source)
        assertEquals(DuelFxInput.SelfEffect.CAST, self.selfEffect)
        assertEquals(3, self.caster)
        assertEquals(3, self.target)
        assertEquals("Shield Wall", self.label)
    }

    @Test
    fun ofTourneyAssistCopiesItsFields() {
        val revive = balance.card("revive")
        val a = DuelFxInput.of(TourneyWatchHit.of(11, WatchAssist(caster = 1, target = 0, card = revive.wireId, healed = 60,
            power = 2, revived = true, shielded = false, guarded = true)), balance)
        assertEquals(
            DuelFxInput(
                seq = 11, source = DuelFxInput.Source.TOURNEY_ASSIST, caster = 1, target = 0, cardId = revive.wireId,
                label = "Revive", healed = 60, power = 2, revived = true, guarded = true,
            ),
            a,
        )
    }

    @Test
    fun selfCastPicksShieldHealOrCastFromTheCardsStats() {
        val shield = DuelFxInput.selfCast(1, 0, balance.card("shadowstep"), maxHp = 250)
        assertEquals(DuelFxInput.SelfEffect.SHIELD, shield.selfEffect)
        assertEquals(0, shield.amount)
        val heal = DuelFxInput.selfCast(2, 0, balance.card("second_wind"), maxHp = 250)
        assertEquals(DuelFxInput.SelfEffect.HEAL, heal.selfEffect)
        assertEquals(50, heal.amount) // 20 % of 250
        assertEquals(1, DuelFxInput.selfCast(3, 0, balance.card("bandage"), maxHp = 1).amount, "at least 1")
        val cast = DuelFxInput.selfCast(4, 0, balance.card("mana_gift"), maxHp = 250)
        assertEquals(DuelFxInput.SelfEffect.CAST, cast.selfEffect)
        assertEquals(DuelFxInput.Source.SELF_CAST, cast.source)
        assertEquals("Mana Gift", cast.label)
    }

    @Test
    fun appendKeepsTheNewest32() {
        var list = emptyList<DuelFxInput>()
        for (i in 1..40) list = DuelFxInput.append(list, listOf(DuelFxInput(i.toLong(), DuelFxInput.Source.NO_POWER, 0, 0)))
        assertEquals(32, list.size)
        assertEquals(9L, list.first().seq)
        assertEquals(40L, list.last().seq)
    }
}
