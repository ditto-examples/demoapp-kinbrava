package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BalanceTest {
    private val b = Balance.default

    @Test
    fun embeddedBalanceMatchesTheDesign() {
        assertEquals(listOf("warrior", "mage", "cleric", "rogue"), b.classes.map { it.id })
        assertTrue(b.classes.all { it.deck.size == 6 })
        assertEquals(24, b.cards.count { !it.arenaOnly })
        assertEquals(3, b.cards.count { it.arenaOnly })
        assertEquals(null, b.heroClass("cleric").arenaCard)
        assertEquals(4, b.raid.handSize)
        assertEquals(4, b.wings.size)
        b.wings.forEach { w ->
            assertEquals(3, b.monsters.count { it.wing == w.id && it.tier == MonsterTier.GRUNT })
            assertEquals(1, b.monsters.count { it.wing == w.id && it.tier == MonsterTier.ELITE })
        }
        assertEquals(2000, b.weakness.glowMs)
        assertEquals(1500, b.weakness.darkMs)
        assertEquals(1000, b.combo.windowMs)
        assertEquals(1, b.power.refillPerSecond)
        assertEquals(10, b.power.max)
        assertEquals(5, b.power.start)
    }

    @Test
    fun everyDeckCardExists() {
        b.classes.flatMap { it.deck }.forEach { b.card(it) }
    }

    @Test
    fun cardEffectsMatchDesign() {
        assertEquals(2000, b.card("frost_lance").freezeMs)
        assertEquals(Element.ICE, b.card("frost_lance").element)
        assertTrue(b.card("shatter_strike").shatters)
        assertEquals(Element.PHYSICAL, b.card("cleave").element)
    }

    private val minimal = """
        {"version":1,"power":{"max":10,"start":5,"refillPerSecond":1},
         "weakness":{"glowMs":2000,"darkMs":1500,"multiplier":3},
         "combo":{"windowMs":1000,"shatterMultiplier":2,"steamBurstDamage":25,"judgmentPct":100},
         "effects":{"guardDamagePct":50,"reflectPct":50,"backstabWindowMs":3000,"poisonTickMs":1000},
         "heal":{"windowMs":1500,"graceMs":1000,"perfectAccuracy":0.8,"perfectPct":45,"catchPct":30,"missPct":15},
         "raid":{"handSize":4,"nextRoomDelayMs":3000,"knockdownMs":8000,"returnHpPct":25,"reviveHpPct":25,
                 "startWing":"x","roomCycle":["normal"]},
         "treasure":{"hpPct":60,"partyHealPct":30,"lootMin":1,"lootMax":2},
         "arena":{"matchMs":180000,"countdownMs":3000,"glowMs":2000,"darkMs":2000},
         "scaling":{"hpBase":0.6,"hpPerPlayer":0.4,"brackets":[{"players":1,"monstersMin":1,"monstersMax":1,
                    "attackEveryMinMs":1,"attackEveryMaxMs":2,"bossTelegraphEveryMs":7000}]},
         "scoring":{"monsterKill":100,"eliteKill":300,"weaknessHit":25,"combo":150,"cleanRoom":200,"loot":50,"eliteRoomPct":150},
         "classes":[{"id":"w","name":"W","raidHp":1,"arenaHp":1,"powerName":"A","arenaWeaknesses":["fire"],"deck":["DECK"]}],
         "cards":[{"id":"c","wireId":1,"name":"C","cost":2,"element":"physical","damage":1}],
         "wings":[{"id":"x","name":"X","weaknesses":["fire"]}],
         "monsters":[{"id":"m","wireId":2,"name":"M","wing":"x","tier":"grunt","hp":1,"damage":1}]}
    """

    @Test
    fun parsesAMinimalFile() {
        assertEquals("c", Balance.parse(minimal.replace("DECK", "c")).cards.single().id)
    }

    @Test
    fun rejectsADeckWithAMissingCard() {
        assertFailsWith<IllegalArgumentException> { Balance.parse(minimal.replace("DECK", "nope")) }
    }

    @Test
    fun rejectsUnknownKeysSoTyposDontPassSilently() {
        assertFailsWith<IllegalArgumentException> {
            Balance.parse(minimal.replace("DECK", "c").replace("\"damage\":1}", "\"damge\":1}"))
        }
    }

    @Test
    fun rejectsUnknownElements() {
        assertFailsWith<IllegalArgumentException> {
            Balance.parse(minimal.replace("DECK", "c").replace("\"physical\"", "\"lightning\""))
        }
    }

    @Test
    fun rejectsDuplicateWireIds() {
        assertFailsWith<IllegalArgumentException> {
            Balance.parse(minimal.replace("DECK", "c").replace("\"wireId\":2", "\"wireId\":1"))
        }
    }

    @Test
    fun wireIdsLookUpCards() {
        assertEquals("frost_lance", b.cardByWireId(202)?.id)
        assertEquals(null, b.cardByWireId(999))
    }

    @Test
    fun lookupOfAnUnknownIdFails() {
        assertFailsWith<IllegalArgumentException> { b.card("nope") }
    }
}
