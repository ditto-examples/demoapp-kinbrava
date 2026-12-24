package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeckExpansionTest {
    private val b = Balance.default
    private fun wire(id: String) = b.card(id).wireId

    @Test fun oldClientsNeedAnUpdateBeforeDueling() {
        val current = com.ditto.runeraid.net.StreamConstants.PROTOCOL_VERSION
        assertEquals(14, current)
        assertTrue(!ArenaRules.sameProtocol(13, current))
        assertTrue(!ArenaRules.joinable(8, b.version))
        assertTrue(!ArenaRules.joinable(13, b.version))
        assertTrue(!ArenaRules.joinable(14, b.version))
        assertTrue(!ArenaRules.joinable(15, b.version))
        assertTrue(!ArenaRules.joinable(16, b.version))
        assertTrue(!ArenaRules.joinable(17, b.version))
        assertTrue(ArenaRules.sameProtocol(current, current))
    }

    @Test fun areaCardsSayWhichTargetReceivesTheSetup() {
        for (id in listOf("spore_puff", "fell_sparks", "frost_net", "wide_swing", "coal_spray")) {
            val card = b.card(id)
            assertTrue("on main target" in CardText.summary(card, b.heal))
            assertTrue("on main target" in CardText.duelSummary(card, b.heal, solo = false))
            assertTrue("main target" !in CardText.duelSummary(card, b.heal, solo = true))
            assertEquals("the main target", CardText.targetHint(card))
        }
        assertEquals("all monsters", CardText.targetHint(b.card("crane_sweep")))
        assertEquals("9 to all · Set Kick", CardText.summary(b.card("crane_sweep"), b.heal))
    }

    @Test fun lateRepliesKeepCreditWithoutChangingStandingResultHp() {
        val hero = ArenaHero(b, "mage", 0)
        hero.receiveHit(wire("cleave"), 1f, 100)
        hero.recordHit(wire("cleave"), 7, false, 6, 200)
        val standing = hero.hp
        hero.seal(300)
        hero.recordHit(wire("cleave"), 7, true, 6, 400)
        assertEquals(standing, hero.hp)
        hero.recordHit(wire("siphon"), 10, false, 0, 500)
        assertEquals(standing, hero.hp)
        assertEquals(24, hero.damageDealt)
        assertEquals(1, hero.weaknessHits)
    }

    @Test fun revivalDealsAFreshWeightedHand() {
        val hero = ArenaHero(b, "mage", 0, "revive/1")
        val original = hero.view(0).hand
        repeat(10) { hero.receiveHit(wire("eldritch_blast"), 3f, 0) }
        assertTrue(hero.knockedOut)
        hero.revive(20, 100)
        val dealt = hero.view(100).hand
        assertTrue(dealt != original)
        assertEquals(4, dealt.toSet().size)
        assertTrue(dealt.any { id -> b.cards.any { it.wireId == id && it.isAttack && it.cost <= 2 } })
    }

    @Test fun everyModeHasTwelveCardsAndAnAffordableOpening() {
        assertEquals(103, b.cards.size)
        assertEquals(8, b.classes.size)
        for (c in b.classes) {
            fun attacks(deck: List<String>) = deck.filter { b.card(it).isAttack }.toSet()
            for (deck in listOf(c.deck, c.arenaDeck, c.arena2v2Deck)) {
                assertEquals(12, deck.size)
                assertEquals(12, deck.toSet().size)
                assertTrue(deck.count { b.card(it).cost <= 2 } > deck.count { b.card(it).cost >= 4 })
            }
            assertEquals(8, attacks(c.arenaDeck).size)
            assertEquals(attacks(c.arenaDeck), attacks(c.arena2v2Deck))
            repeat(24) { seed ->
                val peer = ArenaHero(b, c.id, 0, "$seed/0")
                val room = ArenaRoom(b, listOf(c.id, "warrior"), 0, emptySet(), seed.toLong())
                val hand = peer.view(0).hand
                assertEquals(hand, room.view(0, 0).heroes[0].hand)
                assertEquals(4, hand.distinct().size)
                val cards = hand.map { b.cardByWireId(it)!! }
                assertTrue(cards.count { it.cost <= 2 } >= 2)
                assertTrue(cards.count { it.cost >= 4 } <= 1)
                assertTrue(cards.any { it.isAttack && it.cost <= 2 })
                val attack = cards.first { it.isAttack && it.cost <= 2 }.wireId
                val before = peer.view(0)
                assertEquals(CastStatus.INVALID, peer.prepareCast(-1, 0))
                assertEquals(before, peer.view(0))
                assertEquals(CastStatus.OK, peer.prepareCast(attack, 0))
                assertEquals(CastStatus.OK, room.cast(0, attack, 1, 0))
                val next = peer.view(0).hand
                assertEquals(next, room.view(0, 0).heroes[0].hand)
                assertTrue(attack !in next)
            }
        }
    }

    @Test fun curseAndTrapAreSingleUseAndExpireAtTheBoundary() {
        val target = ArenaHero(b, "warrior", 0)
        fun hit(card: String, ms: Long) = target.receiveHit(wire(card), 1f, ms).damage
        assertEquals(3, hit("hex", 0))
        assertEquals("Curse 6s", target.view(0).effects)
        assertEquals(30, hit("eldritch_blast", 1000))
        assertEquals("", target.view(1000).effects)
        assertEquals(21, hit("eldritch_blast", 1200))
        hit("hex", 2000)
        assertEquals(10, hit("soul_needle", 8000))
        hit("snare_arrow", 9000)
        assertEquals(16, hit("cleave", 9100))
        hit("jab", 9500)
        assertEquals(8, hit("low_kick", 9600))
        assertEquals(15, hit("palm_strike", 9700))
    }

    @Test fun huntBonusesSurviveATrapAndRefreshWithoutStacking() {
        val target = ArenaHero(b, "warrior", 0)
        fun hit(card: String, ms: Long) = target.receiveHit(wire(card), 1f, ms).damage
        assertEquals(6, hit("hunters_mark", 0))
        assertEquals("Hunt +2 6s", target.view(0).effects)
        assertEquals(6, hit("snare_arrow", 1000))
        assertEquals(11, hit("quick_shot", 2000))
        assertEquals(8, hit("quick_shot", 3000))
        assertEquals(8, hit("hunters_mark", 4000))
        assertEquals(8, hit("quick_shot", 9999))
        assertEquals(6, hit("quick_shot", 10000))
        assertEquals("", target.view(10000).effects)
    }

    @Test fun aRangersMarkHelpsAlliesOnTheSameMonster() {
        fun allyHits(mark: Boolean): List<Int> {
            val room = RaidRoom(scriptedHands, seed = 1)
            room.addPlayer("r", "ranger", 0)
            room.addPlayer("w", "warrior", 0)
            room.startRoom(0)
            room.setMonsterHpForTest(0, 1000)
            if (mark) assertEquals(CastStatus.OK, room.cast("r", wire("hunters_mark"), 0).status)
            return listOf("cleave", "shatter_strike").mapIndexed { i, card ->
                val now = 100L + i
                val before = room.view(now).monsters.first().hp
                assertEquals(CastStatus.OK, room.cast("w", wire(card), now).status)
                before - room.view(now).monsters.first().hp
            }
        }
        assertEquals(allyHits(false).map { it + 2 }, allyHits(true))
    }

    @Test fun raidResolvesRegenBeforeALaterLethalHitEvenOnALatePoll() {
        fun hp(rainAt: Long, pollAtHeal: Boolean, castAtHit: Boolean = false): Int {
            val room = RaidRoom(b, seed = 5)
            room.addPlayer("a", "druid", 0)
            room.setHostDifficulty(Difficulty.NORMAL)
            room.startRoom(0)
            room.setHeroHpForTest("a", 16)
            assertEquals(CastStatus.OK, room.cast("a", wire("spring_rain"), rainAt).status)
            if (pollAtHeal) room.tick(rainAt + 1000)
            if (castAtHit) room.cast("a", -1, 28361)
            room.tick(28361)
            return room.view(28361).players.single().hp
        }
        assertEquals(5, hp(27300, true))
        assertEquals(5, hp(27300, false))
        // Damage takes priority on a tie, even when a command wakes the host.
        assertEquals(0, hp(27361, false))
        assertEquals(0, hp(27361, false, true))
    }

    @Test fun goingAwaySettlesTheDueTickAndPausesOnlyTheRemainingTime() {
        val room = RaidRoom(b, seed = 5)
        room.addPlayer("a", "druid", 0)
        room.addPlayer("b", "mage", 0)
        room.setHostDifficulty(Difficulty.NORMAL)
        room.startRoom(0)
        room.setHeroHpForTest("b", 100)
        assertEquals(CastStatus.OK, room.cast("a", wire("spring_rain"), 0, targetPlayerId = "b").status)
        room.setAway("b", true, 1010)
        fun hp(now: Long) = room.view(now).players.single { it.id == "b" }.hp
        assertEquals(106, hp(1010))
        room.setAway("b", false, 5010)
        room.tick(5999)
        assertEquals(106, hp(5999))
        room.tick(6000)
        assertEquals(112, hp(6000))
    }

    @Test fun spectatorAndPlayerSeeTheSameEffectsButOnlyThePlayerSeesTheirHand() {
        val room = ArenaRoom(b, listOf("warlock", "mage"), 0)
        val hex = wire("hex")
        assertTrue(hex in room.view(0, 0).heroes.first().hand)
        assertEquals(CastStatus.OK, room.cast(0, hex, 1, 0))
        assertEquals("Curse 6s", room.view(0, 0).heroes[1].effects)
        val watching = room.spectatorView(1000)
        assertEquals("Curse 5s", watching.heroes[1].effects)
        assertTrue(watching.heroes.all { it.hand.isEmpty() && it.powerMilli == 0 })
        assertEquals("", room.spectatorView(6000).heroes[1].effects)
    }

    @Test fun regenGrantedDuringAnAbsenceStartsOneSecondAfterReturn() {
        val room = RaidRoom(b, seed = 5)
        room.addPlayer("a", "druid", 0)
        room.addPlayer("b", "mage", 0)
        room.setHostDifficulty(Difficulty.NORMAL)
        room.startRoom(0)
        room.setHeroHpForTest("b", 100)
        room.setAway("b", true, 100)
        assertEquals(CastStatus.OK, room.cast("a", wire("spring_rain"), 5100, targetPlayerId = "b").status)
        room.setAway("b", false, 6100)
        room.tick(7099)
        assertEquals(100, room.view(7099).players.single { it.id == "b" }.hp)
        room.tick(7100)
        assertEquals(106, room.view(7100).players.single { it.id == "b" }.hp)
    }

    @Test fun oneHitReflectExpiresEvenWhenAWardAbsorbsEverything() {
        val hero = ArenaHero(b, "warlock", 0, listOf("veil", "dark_mirror", "hex", "soul_needle"))
        assertEquals(CastStatus.OK, hero.prepareCast(wire("veil"), 0))
        assertEquals(CastStatus.OK, hero.prepareCast(wire("dark_mirror"), 10))
        val blocked = hero.receiveHit(wire("hex"), 1f, 100)
        assertEquals(0, blocked.damage)
        assertEquals(0, blocked.reflected)
        assertEquals(0, hero.receiveHit(wire("eldritch_blast"), 1f, 200).reflected)
    }

    @Test fun groveSongStopsAfterFiveSoloTicksAndThreeTeamTicks() {
        val spells = listOf("spring_rain", "grove_song", "root_spike", "wildwood")
        val song = wire("grove_song")
        val hero = ArenaHero(b, "druid", 0, spells)
        hero.receiveHit(wire("cleave"), 3f, 0)
        val start = hero.hp
        val tick = hero.maxHp * 2 / 100
        assertEquals(CastStatus.OK, hero.prepareCast(song, 0))
        assertEquals(start + 4 * tick, hero.view(4999).hp)
        assertEquals(start + 5 * tick, hero.view(5000).hp)
        assertEquals(start + 5 * tick, hero.view(6000).hp)

        val rules = scriptedHands.copy(classes = scriptedHands.classes.map {
            if (it.id == "druid") it.copy(arenaDeck = spells, arena2v2Deck = spells) else it
        })
        val room = ArenaRoom(rules, List(4) { "druid" }, 0)
        for (slot in 2..3) assertEquals(CastStatus.OK, room.cast(slot, wire("wildwood"), 0, 0))
        val allies = room.view(0, 0).heroes.take(2)
        assertEquals(CastStatus.OK, room.cast(0, song, 0, 0))
        for (second in 1..4) {
            val now = second * 1000L
            room.tick(now)
            val expected = allies.map { it.hp + minOf(second, 3) * (it.maxHp * 2 / 100) }
            assertEquals(expected, room.view(0, now).heroes.take(2).map { it.hp })
        }
    }

    @Test fun aLateArenaPollCannotAddHealingAfterTheDeadlineOrAnEarlyEnd() {
        val start = 4300L
        val limit = start + b.arena.matchMs
        fun wounded(rainAt: Long): ArenaHero {
            val h = ArenaHero(b, "druid", start, listOf("spring_rain", "grove_song", "root_spike", "wildwood"))
            h.receiveHit(wire("cleave"), 3f, rainAt)
            assertEquals(CastStatus.OK, h.prepareCast(wire("spring_rain"), rainAt))
            return h
        }
        val late = wounded(limit - 990)
        val before = late.hp
        assertEquals(before, late.view(limit + 20).hp)
        val exact = wounded(limit - 1000)
        assertEquals(before + exact.maxHp * 3 / 100, exact.view(limit + 5000).hp)
        val early = wounded(start + 100)
        early.seal(start + 900)
        assertEquals(before, early.view(start + 6000).hp)
    }

    @Test fun aCatchBetweenPollsOnlyGetsCreditAfterDueRain() {
        // Put both healing spells in hand, independent of the opening draw.
        val room = RaidRoom(b.copy(raid = b.raid.copy(handSize = 12)), seed = 5)
        room.addPlayer("a", "druid", 0)
        room.addPlayer("b", "mage", 0)
        room.addPlayer("c", "cleric", 0)
        room.setHostDifficulty(Difficulty.NORMAL)
        room.startRoom(0)
        room.setHeroHpForTest("b", 194)
        assertEquals(CastStatus.OK, room.cast("a", wire("spring_rain"), 0, targetPlayerId = "b").status)
        val prompt = room.cast("c", wire("heal"), 500, targetPlayerId = "b")
        assertEquals(CastStatus.OK, prompt.status)
        assertEquals(0, room.catchResult("b", prompt.catchId, true, 1f, 1010))
        val heals = room.drainEvents().filterIsInstance<RaidEvent.Healed>()
        assertEquals(listOf("a" to 6, "c" to 0), heals.map { it.fromId to it.amount })
    }

    @Test fun botsSkipWeakerRegenerationUnlessItCanHelpAPartner() {
        val spells = listOf("spring_rain", "grove_song", "root_spike", "wildwood", "briar_seed")
        val rules = scriptedHands.copy(classes = scriptedHands.classes.map {
            if (it.id == "druid") it.copy(arenaDeck = spells, arena2v2Deck = spells) else it
        })
        val rain = wire("spring_rain")
        val song = wire("grove_song")
        val hero = ArenaHero(rules, "druid", 0, spells)
        assertEquals(CastStatus.OK, hero.prepareCast(rain, 0))
        assertEquals("Stronger healing is active", hero.refusal(song, 100))
        assertTrue(!hero.acceptsRegen(song))
        val duel = ArenaRoom(rules, listOf("druid", "mage"), 0)
        assertEquals(CastStatus.OK, duel.cast(0, rain, 0, 0))
        assertTrue(song in duel.view(0, 0).heroes[0].hand)
        assertTrue(song !in duel.botView(0, 0).heroes[0].hand)
        assertTrue(song in duel.botView(0, 4000).heroes[0].hand)
        val team = ArenaRoom(rules, listOf("druid", "druid", "mage", "mage"), 0)
        assertEquals(CastStatus.OK, team.cast(0, rain, 0, 0))
        assertTrue(song in team.botView(0, 0).heroes[0].hand)
        assertEquals(CastStatus.OK, team.cast(1, rain, 1, 0))
        assertTrue(song !in team.botView(0, 0).heroes[0].hand)
    }

    @Test fun rainStartsLateAndRefreshKeepsTheNextTick() {
        val h = ArenaHero(b, "druid", 0, listOf("spring_rain", "grove_song", "root_spike", "wildwood"))
        h.receiveHit(wire("eldritch_blast"), 3f, 2400)
        val start = h.hp
        val amount = h.maxHp * 3 / 100
        assertEquals(CastStatus.OK, h.prepareCast(wire("spring_rain"), 2500))
        h.tick(3499)
        assertEquals(start, h.hp)
        h.tick(3500)
        assertEquals(start + amount, h.hp)
        assertEquals(CastStatus.OK, h.prepareCast(wire("spring_rain"), 3800))
        h.tick(4500)
        assertEquals(start + 2 * amount, h.hp)
        h.tick(10000)
        assertEquals(start + 5 * amount, h.hp)
        h.tick(10000)
        assertEquals(start + 5 * amount, h.hp)
    }

    @Test fun wardStopsOneHitAndPactCannotBePaidAtFullPower() {
        val h = ArenaHero(b, "warlock", 0, listOf("veil", "imp_pact", "hex", "soul_needle"))
        assertEquals(CastStatus.OK, h.prepareCast(wire("veil"), 0))
        assertEquals(2, h.receiveHit(wire("cleave"), 1f, 2300).damage)
        assertEquals(12, h.receiveHit(wire("cleave"), 1f, 2400).damage)
        val capped = h.view(10000)
        assertEquals(CastStatus.INVALID, h.prepareCast(wire("imp_pact"), 10000))
        assertEquals("Power is already full", h.refusal(wire("imp_pact"), 10000))
        assertTrue(h.acceptsRegen(wire("imp_pact"))) // still held for bot hand tracking
        assertEquals(capped, h.view(10000))
    }
}
