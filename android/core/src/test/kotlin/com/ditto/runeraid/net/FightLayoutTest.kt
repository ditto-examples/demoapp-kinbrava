package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Card kind from element, the fight screen's section order, and the "you" drop rule. Swift twin: `FightLayoutTests` in RRFormat (same vectors). */
class FightLayoutTest {
    @Test
    fun everyBalanceElementMapsToItsKind() {
        assertEquals(CardKind.Steel, cardKindOf("physical"))
        assertEquals(CardKind.Fire, cardKindOf("fire"))
        assertEquals(CardKind.Ice, cardKindOf("ice"))
        assertEquals(CardKind.Gold, cardKindOf("holy"))
        assertEquals(CardKind.Poison, cardKindOf("poison"))
        assertEquals(CardKind.Support, cardKindOf(null))
    }

    @Test
    fun unknownElementIsSupport() {
        assertEquals(CardKind.Support, cardKindOf("shadow"))
        assertEquals(CardKind.Support, cardKindOf(""))
    }

    @Test
    fun portraitOrder() {
        assertEquals(
            listOf(FightSection.Header, FightSection.Message, FightSection.Monsters, FightSection.Party, FightSection.Cards, FightSection.Belt, FightSection.You),
            FightSection.portrait,
        )
    }

    @Test
    fun wideColumns() {
        assertEquals(listOf(FightSection.Monsters), FightSection.wideLeft)
        assertEquals(
            listOf(FightSection.Message, FightSection.Party, FightSection.Cards, FightSection.Belt, FightSection.You),
            FightSection.wideRight,
        )
    }

    @Test
    fun canDropOnYouRule() {
        assertTrue(canDropOnYou("self"))
        assertTrue(canDropOnYou("allyOrSelf"))
        assertFalse(canDropOnYou("ally"))
        assertFalse(canDropOnYou(null))
    }
}
