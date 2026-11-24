package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The Arena auto-play bot's pick (shared by both clients and ArenaSim). */
class ArenaBotTest {
    private val b = Balance.default
    private fun w(id: String) = b.card(id).wireId
    private val warrior = listOf("cleave", "shatter_strike", "flame_brand", "shield_bash").map(::w)

    @Test fun waitsBelowBigPowerWithNothingToAimAt() {
        assertNull(ArenaBot(b).pick(warrior, 5_000, 1000, false, null))
    }

    @Test fun defendFirstThenWeaknessThenBiggest() {
        val hand = listOf("cleave", "shield_wall", "flame_brand", "shield_bash").map(::w)
        assertEquals(w("shield_wall"), ArenaBot(b).pick(hand, 10_000, 400, shielded = false, opponentGlow = Element.FIRE))
        assertEquals(w("flame_brand"), ArenaBot(b).pick(hand, 10_000, 400, shielded = true, opponentGlow = Element.FIRE))
        assertEquals(w("flame_brand"), ArenaBot(b).pick(hand, 6_000, 1000, false, null)) // biggest: 20 dmg
    }

    @Test fun aCardHeldForStaleAfterCastsIsPlayedInsteadOfTheBiggest() {
        val bot = ArenaBot(b, staleAfter = 2)
        var hand = warrior
        assertEquals(w("flame_brand"), bot.pick(hand, 10_000, 1000, false, null))
        // Each cast replaces a card; Shield Bash stays in the hand.
        hand = listOf("cleave", "shatter_strike", "shield_wall", "shield_bash").map(::w)
        assertEquals(w("shatter_strike"), bot.pick(hand, 10_000, 1000, false, null)) // nothing held 2 casts yet
        assertEquals(1, bot.heldCasts(w("shield_bash"))) // counted when the bot sees the new hand
        assertEquals(0, bot.heldCasts(w("shield_wall")))
        hand = listOf("second_wind", "shield_wall", "cleave", "shield_bash").map(::w)
        // Cleave and Shield Bash have both sat through 2 casts: the first of the longest held (hand order) goes, not
        // the biggest (none bigger in hand here than Cleave, so check with a big card back in hand below).
        assertEquals(w("cleave"), bot.pick(hand, 10_000, 1000, false, null))
        assertEquals(2, bot.heldCasts(w("shield_bash")))
        hand = listOf("second_wind", "shield_wall", "flame_brand", "shield_bash").map(::w)
        assertEquals(w("shield_bash"), bot.pick(hand, 10_000, 1000, false, null)) // stale beats the biggest (Flame Brand)
        assertEquals(3, bot.heldCasts(w("shield_bash")))
        // The weakness still comes first, and the stale card waits for 6+ power.
        assertEquals(w("flame_brand"), bot.pick(hand, 10_000, 1000, false, Element.FIRE))
        assertNull(bot.pick(hand, 5_000, 1000, false, null))
    }

    @Test fun theSameHandDoesNotAge() {
        val bot = ArenaBot(b, staleAfter = 1)
        repeat(5) { bot.pick(warrior, 2_000, 1000, false, null) }
        assertEquals(0, bot.heldCasts(w("shield_bash")))
    }

    @Test fun glowByName() {
        val hand = listOf("cleave", "flame_brand").map(::w)
        assertEquals(w("flame_brand"), ArenaBot(b).pickByGlowName(hand, 4_000, 1000, false, "FIRE"))
        assertNull(ArenaBot(b).pickByGlowName(hand, 4_000, 1000, false, null))
    }
}
