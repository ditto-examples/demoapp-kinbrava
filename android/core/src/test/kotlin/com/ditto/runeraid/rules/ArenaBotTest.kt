package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Arena auto-play bot's pick (shared by both clients and ArenaSim). */
class ArenaBotTest {
    private val b = Balance.default
    private fun w(id: String) = b.card(id).wireId
    private val warrior = listOf("cleave", "shatter_strike", "flame_brand", "shield_bash").map(::w)

    @Test fun confirmedStarterLetsTheBotFinishBeforeSixPower() {
        val bot = ArenaBot(b)
        val pair = listOf("root_spike", "thorn_lash").map(::w)
        assertEquals(w("root_spike"), bot.pick(pair, 6000, 1000, false, null))
        assertNull(bot.pick(pair, 4000, 1000, false, null))
        assertEquals(w("thorn_lash"), bot.pick(listOf(w("thorn_lash"), w("briar_seed")), 4000, 1000, false, null))
    }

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

    // ---- 2v2 targets (plan Decision 7): slots 0–1 team 0, 2–3 team 1; I am slot 0, my partner slot 1 ----

    private fun hero(hp: Int = 300, max: Int = 300, weakness: Element = Element.ICE, glowing: Boolean = false, ko: Boolean = false,
                     power: Int = 0, hand: List<Int> = emptyList(), shielded: Boolean = false, guarded: Boolean = false) =
        ArenaHeroView(hp, max, power, hand, weakness, glowing, ko, shielded = shielded, guarded = guarded)

    private fun view(vararg heroes: ArenaHeroView) = ArenaRoomView(heroes.toList(), 100_000, null)

    @Test fun soloDefensesTargetSelfOnlyInSingles() {
        val bot = ArenaBot(b)
        for (name in listOf("soul_tether", "cover_trail", "catch_blow")) {
            val card = w(name)
            val me = hero(hp = 80, power = 3000, hand = listOf(card))
            val duel = view(hero(), me)
            assertEquals(card, bot.pick(duel, 1))
            assertEquals(1, bot.target(duel, 1, card))
            assertEquals(TapAim.PARTNER, bot.tapAim(card))
            assertEquals(0, bot.target(view(hero(hp = 50), me, hero(), hero()), 1, card))
        }
    }

    @Test fun coverTrailCanProtectAnExposedPartner() {
        val bot = ArenaBot(b)
        val card = w("cover_trail")
        val me = hero(power = 4_000, hand = listOf(card))
        val v = view(me, hero(hp = 200), hero(), hero())
        assertEquals(1, bot.target(v, 0, card))
        assertEquals(card, bot.pick(v, 0))
        assertNull(bot.target(view(me, hero(hp = 200, shielded = true), hero(), hero()), 0, card))
    }

    @Test fun impPactTradesOnlyWhenHealthyAndSavingPower() {
        val hand = listOf(w("imp_pact"))
        val bot = ArenaBot(b)
        assertEquals(hand.single(), bot.pick(hand, 4_000, 800, false, null))
        assertNull(bot.pick(hand, 4_000, 400, false, null))
        assertNull(bot.pick(hand, 10_000, 800, false, null))
    }

    @Test fun botTargetsTheGlowingWeakOpponent() {
        val v = view(hero(), hero(), hero(weakness = Element.FIRE, glowing = true), hero(hp = 100))
        assertEquals(2, ArenaBot(b).target(v, 0, w("firebolt")))
        assertEquals(3, ArenaBot(b).target(v, 0, w("cleave")))           // no glow for physical: the lower HP share
        // a glow of the card's element that isn't lit doesn't count
        assertEquals(3, ArenaBot(b).target(view(hero(), hero(), hero(weakness = Element.FIRE), hero(hp = 100)), 0, w("firebolt")))
        assertEquals(0, ArenaBot(b).target(v, 2, w("cleave")))           // team 1's view: team 0 are its opponents (a tie: slot 0)
    }

    @Test fun botTargetsTheLowerHpOpponent() {
        val v = view(hero(), hero(), hero(hp = 200, max = 420), hero(hp = 150, max = 250))   // 476 ‰ vs 600 ‰
        assertEquals(2, ArenaBot(b).target(v, 0, w("cleave")))
        assertEquals(2, ArenaBot(b).target(view(hero(), hero(), hero(), hero()), 0, w("cleave")))   // a tie: the lower slot
        assertEquals(0, ArenaBot(b).target(view(hero(hp = 10), hero(hp = 200), hero(), hero()), 2, w("cleave")))
    }

    @Test fun botNeverTargetsAKnockedOutOpponent() {
        val v = view(hero(), hero(), hero(hp = 300), hero(hp = 0, ko = true, weakness = Element.FIRE, glowing = true))
        assertEquals(2, ArenaBot(b).target(v, 0, w("firebolt")))
        assertNull(ArenaBot(b).target(view(hero(), hero(), hero(hp = 0, ko = true), hero(hp = 0, ko = true)), 0, w("cleave")))
    }

    @Test fun botRevivesAKnockedOutPartner() {
        val hand = listOf("smite", "revive", "heal", "holy_nova").map(::w)
        val v = view(hero(power = 10_000, hand = hand), hero(hp = 0, ko = true), hero(), hero())
        val bot = ArenaBot(b)
        assertEquals(w("revive"), bot.pick(v, 0))
        assertEquals(1, bot.target(v, 0, w("revive")))
        val standing = view(hero(power = 10_000, hand = hand), hero(), hero(), hero())
        assertNull(ArenaBot(b).target(standing, 0, w("revive")))
        assertTrue(ArenaBot(b).pick(standing, 0) != w("revive"))
    }

    @Test fun botHealsALowPartner() {
        val hand = listOf("smite", "heal", "radiant_mark", "judgment").map(::w)
        val low = view(hero(hp = 270, power = 10_000, hand = hand), hero(hp = 120), hero(), hero())   // 40 % and lower than me
        assertEquals(w("heal"), ArenaBot(b).pick(low, 0))
        assertEquals(1, ArenaBot(b).target(low, 0, w("heal")))
        // the partner over half, or I am lower: Heal is mine
        assertEquals(0, ArenaBot(b).target(view(hero(hp = 270), hero(hp = 180), hero(), hero()), 0, w("heal")))
        val bothLow = view(hero(hp = 90, power = 10_000, hand = hand), hero(hp = 120), hero(), hero())
        assertEquals(0, ArenaBot(b).target(bothLow, 0, w("heal")))
        assertEquals(w("heal"), ArenaBot(b).pick(bothLow, 0))            // defend first
    }

    @Test fun otherPartnerCards() {
        // Mana Gift: when the partner is under half power.
        assertEquals(1, ArenaBot(b).target(view(hero(), hero(power = 4_000), hero(), hero()), 0, w("mana_gift")))
        assertNull(ArenaBot(b).target(view(hero(), hero(power = 5_000), hero(), hero()), 0, w("mana_gift")))
        // Guard Ally / Divine Shield: when an opponent would aim at the partner (lower than me, or glowing), not already covered.
        assertEquals(1, ArenaBot(b).target(view(hero(), hero(hp = 200), hero(), hero()), 0, w("guard_ally")))
        assertNull(ArenaBot(b).target(view(hero(), hero(), hero(), hero()), 0, w("guard_ally")))
        assertNull(ArenaBot(b).target(view(hero(), hero(hp = 200, guarded = true), hero(), hero()), 0, w("guard_ally")))
        assertEquals(1, ArenaBot(b).target(view(hero(), hero(glowing = true), hero(), hero()), 0, w("divine_shield")))
        assertEquals(0, ArenaBot(b).target(view(hero(), hero(), hero(), hero()), 0, w("divine_shield")))   // its self form
        assertEquals(0, ArenaBot(b).target(view(hero(), hero(), hero(), hero()), 0, w("shield_wall")))
        // a knocked-out partner takes no partner card but Revive
        assertNull(ArenaBot(b).target(view(hero(), hero(hp = 0, ko = true), hero(), hero()), 0, w("guard_ally")))
        assertEquals(0, ArenaBot(b).target(view(hero(), hero(hp = 0, ko = true), hero(), hero()), 0, w("heal")))
    }

    @Test fun theViewPickIsTheOneVOnePickInA1v1Room() {
        // Same hands and states through both entry points, on two bots that see the same hand sequence.
        val hands = listOf(
            listOf("cleave", "shield_wall", "flame_brand", "shield_bash"), listOf("cleave", "shatter_strike", "flame_brand", "shield_bash"),
            listOf("second_wind", "shield_wall", "cleave", "shield_bash"), listOf("second_wind", "shield_wall", "flame_brand", "shield_bash"),
        ).map { it.map(::w) }
        val a = ArenaBot(b, staleAfter = 2); val c = ArenaBot(b, staleAfter = 2)
        for (hand in hands) for ((hp, glow) in listOf(1000 to null, 400 to Element.FIRE, 1000 to Element.ICE)) {
            val them = hero(weakness = glow ?: Element.ICE, glowing = glow != null)
            val v = view(hero(hp = hp * 300 / 1000, power = 10_000, hand = hand), them)
            assertEquals(a.pick(hand, 10_000, hp, false, glow), c.pick(v, 0))
        }
    }

    // ---- A phone's tap and auto-play in a host-run 2v2 match (plan phase 7, Decisions 7 and 9; Task 5) ----

    /** A card's aim: an attack at an opponent, an `ally` card at the partner (Revive: a knocked-out one), `allyOrSelf` at either, else me. */
    @Test fun tapAimSortsTheCards() {
        val bot = ArenaBot(b)
        assertEquals(TapAim.OPPONENT, bot.tapAim(w("cleave")))
        assertEquals(TapAim.OPPONENT, bot.tapAim(w("holy_nova")))
        assertEquals(TapAim.PARTNER, bot.tapAim(w("guard_ally")))
        assertEquals(TapAim.PARTNER, bot.tapAim(w("mana_gift")))
        assertEquals(TapAim.REVIVE, bot.tapAim(w("revive")))
        assertEquals(TapAim.ME, bot.tapAim(w("shield_wall")))
        assertEquals(TapAim.ME_OR_PARTNER, bot.tapAim(w("heal")))            // allyOrSelf: tapped, it is mine (Decision 2)
        assertEquals(TapAim.ME_OR_PARTNER, bot.tapAim(w("divine_shield")))
        assertNull(bot.tapAim(9_999))
    }

    private fun phone(hp: Int = 300, max: Int = 300, weakness: String = "ice", glowing: Boolean = false, ko: Boolean = false,
                      power: Int = 0, hand: List<Int> = emptyList(), guarded: Boolean = false) =
        PhoneHero(hp, max, power, hand, weakness, glowing, ko, shielded = false, guarded = guarded)

    /** The phone's copy of the heroes (no other hands, no partner power) reaches the same [ArenaBot.target]. */
    @Test fun phoneTargetIsTheRoomViewTarget() {
        val bot = ArenaBot(b)
        val heroes = listOf(phone(), phone(), phone(weakness = "fire", glowing = true), phone(hp = 100))
        assertEquals(2, bot.targetForPhone(heroes, 0, w("firebolt")))
        assertEquals(3, bot.targetForPhone(heroes, 0, w("cleave")))
        assertEquals(2, bot.targetForPhone(listOf(phone(), phone(), phone(), phone(hp = 0, ko = true)), 0, w("cleave")))
        assertNull(bot.targetForPhone(listOf(phone(), phone(), phone(hp = 0, ko = true), phone(hp = 0, ko = true)), 0, w("cleave")))
        assertEquals(1, bot.targetForPhone(listOf(phone(), phone(hp = 0, ko = true), phone(), phone()), 0, w("revive")))
        assertNull(bot.targetForPhone(listOf(phone(), phone(), phone()), 0, w("cleave")))   // not four heroes yet
    }

    /** Auto-play on a phone in 2v2 picks as the host's bots do from the same view. */
    @Test fun phonePickIsTheRoomViewPick() {
        val hand = listOf("smite", "revive", "heal", "holy_nova").map(::w)
        val heroes = listOf(phone(power = 10_000, hand = hand), phone(hp = 0, ko = true), phone(), phone())
        assertEquals(w("revive"), ArenaBot(b).pickForPhone(heroes, 0))
        assertNull(ArenaBot(b).pickForPhone(heroes.take(3), 0))
    }
}
