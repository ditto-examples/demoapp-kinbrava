package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BalanceTest {
    private val b = Balance.default

    @Test
    fun embeddedBalanceMatchesTheDesign() {
        assertEquals(listOf("warrior", "mage", "cleric", "rogue", "druid", "warlock", "ranger", "monk"), b.classes.map { it.id })
        assertTrue(b.classes.all { it.deck.size == 12 })
        assertEquals(96, b.cards.count { !it.arenaOnly })
        assertEquals(7, b.cards.count { it.arenaOnly })
        assertEquals(listOf("smite", "radiant_mark", "holy_nova", "judgment", "heal", "divine_shield"), b.heroClass("cleric").arenaDeck.take(6))
        assertEquals(4, b.raid.handSize)
        assertEquals(13, b.wings.size) // 4 dungeon wings, Hard's boss room (lava_throne), the castle's 3 rooms, the jungle's 4 + Ditto Office Cubes
        b.wings.filter { w -> w.weaknesses.isNotEmpty() }.also { assertEquals(4, it.size) }.forEach { w ->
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
    fun weightedDecksMustSupportTheOpeningAndEveryRefill() {
        val deck = b.heroClass("druid").deck
        fun heavyAfter(n: Int) = deck.drop(n).associateWith { CardOverride(cost = 4) }
        for (n in 2..3) {
            val cards = heavyAfter(n)
            // Two quick attacks are enough for the first two slots. With only
            // three non-heavy cards the opener works but the first refill can fail.
            val altered = b.copy(cards = b.cards.map { if (it.id in cards) it.copy(cost = 4) else it })
            for (candidate in listOf(altered, b.copy(tournament = b.tournament.copy(cards = cards)),
                b.copy(twoVTwo = b.twoVTwo.copy(cards = cards)))) {
                val error = assertFailsWith<IllegalArgumentException> { candidate.validate() }
                assertTrue(error.message.orEmpty().contains("four cards below 4 power"))
            }
        }
        b.copy(twoVTwo = b.twoVTwo.copy(cards = heavyAfter(4))).validate()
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
         "weakness":{"glowMs":2000,"darkMs":1500,"multiplier":3,"resistPct":50},
         "combo":{"windowMs":1000,"shatterMultiplier":2,"steamBurstDamage":25,"judgmentPct":100},
         "effects":{"guardDamagePct":50,"reflectPct":50,"backstabWindowMs":3000,"poisonTickMs":1000},
         "heal":{"windowMs":1500,"graceMs":1000,"perfectAccuracy":0.8,"perfectPct":45,"catchPct":30,"missPct":15},
         "raid":{"handSize":4,"resultsTimeoutMs":10000,"betweenRoomPower":5,"reviveHpPct":25,"reviveWindowMs":{"easy":30000,"normal":20000,"hard":12000},"beltSlots":2,"awayShieldMs":60000,"interruptWireId":900,"interruptsPerRun":1},
         "treasure":{"hpPct":60,"partyHealPct":30,"lootMin":1,"lootMax":2},
         "arena":{"matchMs":180000,"countdownMs":3000,"glowMs":2000,"darkMs":2000},
         "scaling":{"hpBase":0.6,"hpPerPlayer":0.4,"brackets":[{"players":1,"monstersMin":1,"monstersMax":1,
                    "attackEveryMinMs":1,"attackEveryMaxMs":2,"abilityEveryPct":160}]},
         "scoring":{"monsterKill":100,"eliteKill":300,"weaknessHit":25,"combo":150,"cleanRoom":200,"loot":50,"eliteRoomPct":150,"bossKill":1000,"bossKillPerSecond":10,"bossKillFloor":200,"fullClear":500},
         "classes":[{"id":"w","name":"W","raidHp":1,"arenaHp":1,"powerName":"A","arenaWeaknesses":["fire"],"deck":["DECK"],"arenaDeck":["c","c","c","c","c"]}],
         "cards":[{"id":"c","wireId":1,"name":"C","cost":2,"element":"physical","damage":1}],
         "wings":[{"id":"x","name":"X","weaknesses":["fire"]}],
         "monsters":[{"id":"m","wireId":2,"name":"M","group":"g","wing":"x","tier":"grunt","hp":1,"damage":1}]}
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

    @Test
    fun everyDifficultyHasAProfileWithRoomsGroupAndBoss() {
        val expected = mapOf(Difficulty.EASY to 2, Difficulty.NORMAL to 3, Difficulty.HARD to 4)
        expected.forEach { (d, n) ->
            val p = b.difficulties.getValue(d)
            assertEquals(n, p.rooms.size, "rooms for $d")
            val boss = b.monster(p.boss)
            assertTrue(boss.tier == MonsterTier.BOSS && boss.group == p.group, "boss for $d")
            assertTrue(p.rooms.none { it.kind == RoomKind.BOSS }, "boss room is implicit for $d")
        }
    }

    @Test
    fun abilityReferencesResolve() {
        b.monsters.forEach { m ->
            m.abilities.forEach { assertTrue(b.abilities.any { a -> a.id == it }, "${m.id} ability $it") }
            m.signature?.let { assertTrue(b.abilities.any { a -> a.id == it && a.signature }, "${m.id} signature $it") }
        }
        val ids = b.cards.map { it.wireId } + b.monsters.map { it.wireId } + b.loot.map { it.wireId } +
            b.abilities.map { it.wireId } + b.raid.interruptWireId
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(b.abilities[0], b.ability(b.abilities[0].wireId))
        assertEquals(null, b.ability(1))
        assertEquals(setOf("charge", "slam"), b.monster("bone_knight").abilities.toSet())
        // The difficulties' bosses (Adam Fish, Ditto Office's hidden boss, has his own moves: DittoOfficeTest).
        val normalGroups = b.difficulties.values.map { it.group }.toSet()
        b.monsters.filter { it.tier == MonsterTier.BOSS && it.group in normalGroups }.forEach {
            assertEquals(setOf("charge", "slam"), it.abilities.toSet(), "${it.id} abilities")
            assertTrue(it.signature != null)
            // The Lich Queen and the Glacial Scholar still borrow an elite's art; the Iron Tyrant, Count Vharos and Gorrax have their own.
            assertEquals(it.id in setOf("lich_queen", "glacial_scholar"), it.art != null, "${it.id} art")
        }
    }

    @Test
    fun onlyHardIsLethal() {
        assertEquals(listOf(Difficulty.HARD), b.difficulties.filter { it.value.lethalSignature }.keys.toList())
    }

    @Test
    fun interruptWireIdIsNotACard() {
        assertEquals(900, b.raid.interruptWireId)
        assertEquals(null, b.cardByWireId(b.raid.interruptWireId))
    }

    @Test
    fun rejectsAProfileRoomWithAnUnknownWing() {
        val json = withExtras("""{"easy":{"rooms":[{"wing":"nowhere","kind":"normal"}],${profileTail()}}}""")
        assertFailsWith<IllegalArgumentException> { Balance.parse(json) }
    }

    @Test
    fun rejectsAMonsterAbilityThatDoesNotExist() {
        val json = withExtras("""{"easy":{"rooms":[{"wing":"x","kind":"normal"}],${profileTail()}}}""")
            .replace("\"tier\":\"boss\"", "\"tier\":\"boss\",\"abilities\":[\"nope\"]")
        assertFailsWith<IllegalArgumentException> { Balance.parse(json) }
    }

    @Test
    fun rejectsAListedBossRoomAndABossThatIsNotOne() {
        val listed = withExtras("""{"easy":{"rooms":[{"wing":"x","kind":"boss"}],${profileTail()}}}""")
        assertFailsWith<IllegalArgumentException> { Balance.parse(listed) }
        val noBoss = withExtras("""{"easy":{"rooms":[{"wing":"x","kind":"normal"}],${profileTail()}}}""")
            .replace("\"tier\":\"boss\"", "\"tier\":\"elite\"")
        assertFailsWith<IllegalArgumentException> { Balance.parse(noBoss) }
    }

    @Test
    fun parsesMinimalWithDifficulties() {
        val json = withExtras("""{"easy":{"rooms":[{"wing":"x","kind":"normal"}],${profileTail()}}}""")
        assertEquals(1, Balance.parse(json).difficulties.getValue(Difficulty.EASY).rooms.size)
    }

    private fun profileTail() = """"group":"g","boss":"b","hpPct":100,"damagePct":100,"playerDamagePct":100,"abilityEveryMs":1000,"firstAbilityMs":1000,
        "windupMs":1000,"minQuietMs":1000,"roomClockMs":1000,"bossClockMs":1000,"enrageDamagePct":200,"enrageAttackPct":50,"lethalSignature":false"""

    private fun withExtras(difficulties: String): String = minimal.replace("DECK", "c")
        .replace("\"hp\":1,\"damage\":1}]", "\"hp\":1,\"damage\":1},{\"id\":\"b\",\"wireId\":3,\"name\":\"B\",\"group\":\"g\",\"wing\":\"x\",\"tier\":\"boss\",\"hp\":1,\"damage\":1}]")
        .replace("\"classes\"", "\"difficulties\":$difficulties,\"abilities\":[{\"id\":\"charge\",\"wireId\":701,\"name\":\"Charge\",\"kind\":\"charge\",\"damage\":1}],\"classes\"")

    @Test
    fun theHealTextComesFromTheBalance() {
        // The Heal card face and the catch overlay read balance.heal, so a retune can't leave them stale.
        val heal = Balance.default.heal
        val card = Balance.default.cards.first { it.healCatch }
        assertTrue("heal ${heal.missPct}–${heal.perfectPct}%" in CardText.summary(card, heal), CardText.summary(card, heal))
        assertEquals("TAP OR SWIPE UP · MISS ${heal.missPct}% · CATCH ${heal.catchPct}% · PERFECT ${heal.perfectPct}%", CardText.healCatch(heal))
    }

    // ---- 2v2 (phase 7) ----

    @Test
    fun oneVOneDecksKeepOriginalCards() {
        assertEquals(listOf("cleave", "shatter_strike", "flame_brand", "shield_bash", "shield_wall", "second_wind"), b.heroClass("warrior").arenaDeck.take(6))
        assertEquals(listOf("firebolt", "frost_lance", "scorch", "siphon", "mana_shield"), b.heroClass("mage").arenaDeck.take(5))
        assertEquals(listOf("smite", "radiant_mark", "holy_nova", "judgment", "heal", "divine_shield"), b.heroClass("cleric").arenaDeck.take(6))
        assertEquals(listOf("backstab", "poison_dagger", "exploit", "venom_cloud", "shadowstep", "bandage"), b.heroClass("rogue").arenaDeck.take(6))
        assertEquals(17, b.version)
    }

    @Test
    fun twoVTwoDecksHaveEightAttacks() {
        assertEquals(listOf("cleave", "shatter_strike", "flame_brand", "shield_bash", "shield_wall", "guard_ally"), b.heroClass("warrior").arena2v2Deck.take(6))
        assertEquals(listOf("firebolt", "frost_lance", "scorch", "siphon", "mana_gift"), b.heroClass("mage").arena2v2Deck.take(5))
        assertEquals(listOf("smite", "radiant_mark", "holy_nova", "judgment", "heal", "divine_shield", "revive"), b.heroClass("cleric").arena2v2Deck.take(7))
        assertEquals(listOf("backstab", "poison_dagger", "exploit", "venom_cloud", "shadowstep", "bandage"), b.heroClass("rogue").arena2v2Deck.take(6))
        b.classes.forEach { c ->
            // the same 8 attacks as the 1v1 deck
            assertEquals(c.arenaDeck.filter { b.card(it).isAttack }, c.arena2v2Deck.filter { b.card(it).isAttack }, c.id)
        }
        // A 2v2 deck may hold ally cards; it still needs exactly the 1v1 attack count.
        val threeAttacks = b.copy(classes = b.classes.map { if (it.id == "warrior") it.copy(arena2v2Deck = it.arena2v2Deck - "cleave" + "taunt") else it })
        assertTrue(assertFailsWith<IllegalArgumentException> { threeAttacks.validate() }.message!!.contains("arena2v2Deck"))
        val unknown = b.copy(classes = b.classes.map { if (it.id == "mage") it.copy(arena2v2Deck = it.arena2v2Deck + "nope") else it })
        assertFailsWith<IllegalArgumentException> { unknown.validate() }
        val raidOnlyOtherClass = b.copy(classes = b.classes.map { if (it.id == "mage") it.copy(arena2v2Deck = it.arena2v2Deck + "revive") else it })
        assertFailsWith<IllegalArgumentException> { raidOnlyOtherClass.validate() }
    }

    @Test
    fun twoVTwoNumbersApplyOnlyWithFourHeroes() {
        assertEquals(20, b.twoVTwo.arenaReviveHpPct)
        // The file's tuned 2v2 overrides (phase 7 Task 2, docs/arena-sim.md "2v2"): present, valid, and applied only with four heroes.
        assertFalse(b.twoVTwo.isEmpty)
        b.validate()
        assertTrue(b.forTwoVTwo() != b.forTournament())
        val fileFour = ArenaRoom(b, listOf("warrior", "mage", "cleric", "rogue"), 0)
        val fileTwo = ArenaRoom(b, listOf("warrior", "mage"), 0)
        assertEquals(b.forTwoVTwo(), fileFour.numbers); assertEquals(b.forTournament(), fileTwo.numbers)
        assertEquals(b.forTwoVTwo().heroClass("warrior").arenaHp, fileFour.spectatorView(0).heroes[0].maxHp)
        assertEquals(b.forTournament().heroClass("warrior").arenaHp, fileTwo.spectatorView(0).heroes[0].maxHp)
        val bal = b.copy(twoVTwo = TwoVTwoBalance(classes = mapOf("warrior" to ClassOverride(arenaHp = 500)),
            cards = mapOf("cleave" to CardOverride(damage = 20)), arenaReviveHpPct = 25)).validate()
        assertEquals(500, bal.forTwoVTwo().heroClass("warrior").arenaHp)
        assertEquals(bal.forTwoVTwo(), bal.forTwoVTwo().forTwoVTwo())   // applying it twice changes nothing
        val soloHp = b.heroClass("warrior").arenaHp
        assertEquals(soloHp, bal.forTournament().heroClass("warrior").arenaHp)
        assertEquals(500, ArenaRoom(bal, listOf("warrior", "mage", "cleric", "rogue"), 0).spectatorView(0).heroes[0].maxHp)
        assertEquals(soloHp, ArenaRoom(bal, listOf("warrior", "mage"), 0).spectatorView(0).heroes[0].maxHp)
        assertEquals(soloHp, ArenaHero(bal, "warrior", 0).maxHp)          // the phones' Arena never reads it
        val four = ArenaRoom(bal.copy(effects = scriptedHands.effects), listOf("warrior", "mage", "cleric", "rogue"), 0)
        four.cast(0, bal.card("cleave").wireId, 2, 0)
        assertEquals(20, four.drainEvents().filterIsInstance<ArenaRoomEvent.Hit>().single().damage)
        // unknown ids and a bad revive share are refused
        assertFailsWith<IllegalArgumentException> { b.copy(twoVTwo = TwoVTwoBalance(classes = mapOf("paladin" to ClassOverride(arenaHp = 1)))).validate() }
        assertFailsWith<IllegalArgumentException> { b.copy(twoVTwo = TwoVTwoBalance(cards = mapOf("fireball" to CardOverride(damage = 1)))).validate() }
        assertFailsWith<IllegalArgumentException> { b.copy(twoVTwo = TwoVTwoBalance(arenaReviveHpPct = 0)).validate() }
        assertFailsWith<IllegalArgumentException> { b.copy(twoVTwo = TwoVTwoBalance(arenaReviveHpPct = 101)).validate() }
    }
}
