package com.ditto.runeraid.rules

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * balance.json `tournament`: overrides of the PvP numbers for host-run matches only ([ArenaRoom]; user decision
 * 2026-11-26). Today's Arena on the phones ([ArenaHero] with [Balance.default]) and the Raid never see them. The file's
 * section is empty since the owner's 2026-11-26 amendment (both modes play today's numbers); these tests pin the
 * mechanism with test Balances, so later overrides still work.
 */
class TournamentBalanceTest {
    private val b = Balance.default
    private val none = b.copy(tournament = TournamentBalance())

    private fun withTournament(tournament: JsonElement): String {
        val root = Json.parseToJsonElement(EMBEDDED_BALANCE_JSON).jsonObject
        return JsonObject(root + ("tournament" to tournament)).toString()
    }

    @Test fun anEmptySectionIsTodaysArena() {
        assertTrue(TournamentBalance().isEmpty)
        assertEquals(none, none.forTournament())
        val parsed = Balance.parse(withTournament(JsonObject(emptyMap())))
        assertEquals(none, parsed); assertEquals(none, parsed.forTournament())
    }

    @Test fun theSectionIsOptionalInTheFile() {
        val root = Json.parseToJsonElement(EMBEDDED_BALANCE_JSON).jsonObject
        assertEquals(none, Balance.parse(JsonObject(root - "tournament").toString()))
    }

    @Test fun overridesChangeOnlyTheNamedNumbersAndClearTheSection() {
        val t = TournamentBalance(
            arena = ArenaOverride(matchMs = 120_000),
            classes = mapOf("warrior" to ClassOverride(arenaHp = 999)),
            cards = mapOf("cleave" to CardOverride(damage = 40, cost = 1), "bandage" to CardOverride(selfHealPct = 25)),
        )
        val tb = b.copy(tournament = t).validate().forTournament()
        assertTrue(tb.tournament.isEmpty)
        assertEquals(tb, tb.forTournament())                                   // applying twice is applying once
        assertEquals(999, tb.heroClass("warrior").arenaHp); assertEquals(b.heroClass("warrior").raidHp, tb.heroClass("warrior").raidHp)
        assertEquals(b.heroClass("mage"), tb.heroClass("mage"))
        assertEquals(b.card("cleave").copy(damage = 40, cost = 1), tb.card("cleave"))
        assertEquals(b.card("bandage").copy(selfHealPct = 25), tb.card("bandage"))
        assertEquals(b.arena.copy(matchMs = 120_000), tb.arena)
        assertEquals(b.cards.filter { it.id !in setOf("cleave", "bandage") }, tb.cards.filter { it.id !in setOf("cleave", "bandage") })
        assertEquals(none.copy(arena = tb.arena, classes = tb.classes, cards = tb.cards), tb)  // nothing else moved
    }

    @Test fun unknownIdsAreRejectedWithAClearMessage() {
        val cls = assertFailsWith<IllegalArgumentException> { b.copy(tournament = TournamentBalance(classes = mapOf("paladin" to ClassOverride(arenaHp = 300)))).validate() }
        assertTrue("tournament.classes names unknown class paladin" in cls.message!!, cls.message)
        val card = assertFailsWith<IllegalArgumentException> { b.copy(tournament = TournamentBalance(cards = mapOf("fireblast" to CardOverride(damage = 9)))).validate() }
        assertTrue("tournament.cards names unknown card fireblast" in card.message!!, card.message)
        // Fireball is a real card, but no class's arenaDeck holds it: a tournament number for it would do nothing.
        val raidOnly = assertFailsWith<IllegalArgumentException> { b.copy(tournament = TournamentBalance(cards = mapOf("fireball" to CardOverride(damage = 9)))).validate() }
        assertTrue("tournament.cards card fireball is in no class's arenaDeck" in raidOnly.message!!, raidOnly.message)
        assertFailsWith<IllegalArgumentException> { Balance.parse(withTournament(Json.parseToJsonElement("""{"classes":{"warrior":{"hp":300}}}"""))) }
        assertFailsWith<IllegalArgumentException> { Balance.parse(withTournament(Json.parseToJsonElement("""{"decks":{}}"""))) }
    }

    @Test fun theArenaRulesStillHoldAfterTheOverrides() {
        val tooDear = assertFailsWith<IllegalArgumentException> { b.copy(tournament = TournamentBalance(cards = mapOf("cleave" to CardOverride(cost = b.power.max + 1)))).validate() }
        assertTrue("tournament" in tooDear.message!!, tooDear.message)
        assertFailsWith<IllegalArgumentException> { b.copy(tournament = TournamentBalance(classes = mapOf("rogue" to ClassOverride(arenaHp = 0)))).validate() }
        assertFailsWith<IllegalArgumentException> { b.copy(tournament = TournamentBalance(cards = mapOf("poison_dagger" to CardOverride(poisonMs = 0)))).validate() }
        assertFailsWith<IllegalArgumentException> { b.copy(tournament = TournamentBalance(cards = mapOf("cleave" to CardOverride(damage = -1)))).validate() }
        assertFailsWith<IllegalArgumentException> { b.copy(tournament = TournamentBalance(arena = ArenaOverride(matchMs = 0))).validate() }
    }

    /**
     * Owner's decision 2026-11-26 (docs/superpowers/specs/2026-11-26-arena-synced-start-design.md, amendment): the
     * file's section is empty, so host-run matches play today's Arena numbers, the same as the phones.
     */
    @Test fun theFilesSectionIsEmptySoTheRoomPlaysTodaysArenaNumbers() {
        assertTrue(b.tournament.isEmpty, "balance.json's tournament section is empty: ${b.tournament}")
        assertEquals(b, b.forTournament())
        for (c in b.classes) {
            val room = ArenaRoom(b, listOf(c.id, c.id), 0)
            assertEquals(c.arenaHp, room.spectatorView(0).heroes[0].maxHp, c.id)
            assertEquals(c.arenaHp, ArenaHero(b, c.id, 0).maxHp, c.id)            // the phones' Arena: the same numbers
        }
        assertEquals(b.arena.matchMs, ArenaRoom(b, listOf("mage", "mage"), 0).spectatorView(0).remainingMs)
    }

    /** The mechanism stays for later overrides: a section's numbers reach only the host-run room, every class and the timings. */
    @Test fun aSectionsNumbersReachOnlyTheHostRunRoom() {
        val tb = b.copy(tournament = TournamentBalance(
            arena = ArenaOverride(matchMs = 120_000),
            classes = b.classes.associate { it.id to ClassOverride(arenaHp = it.arenaHp + 20) },
        )).validate()
        val t = tb.forTournament()
        for (c in tb.classes) {
            assertEquals(c.arenaHp + 20, t.heroClass(c.id).arenaHp, c.id)
            assertEquals(c.arenaHp + 20, ArenaRoom(tb, listOf(c.id, c.id), 0).spectatorView(0).heroes[0].maxHp, c.id)
            assertEquals(c.arenaHp, ArenaHero(tb, c.id, 0).maxHp, c.id)          // the phones' Arena: never the section
        }
        assertEquals(120_000L, ArenaRoom(tb, listOf("mage", "mage"), 0).spectatorView(0).remainingMs)
    }

    @Test fun aRoomAppliesTheOverridesItself() {
        val tb = b.copy(effects = scriptedHands.effects, tournament = TournamentBalance(
            classes = mapOf("mage" to ClassOverride(arenaHp = 500)),
            cards = mapOf("cleave" to CardOverride(damage = 40)),
        )).validate()
        val room = ArenaRoom(tb, listOf("warrior", "mage"), 0)               // the plain Balance: the room applies the section
        assertEquals(500, room.spectatorView(0).heroes[1].maxHp)
        assertEquals(CastStatus.OK, room.cast(0, b.card("cleave").wireId, 1, 2_100))   // the Mage's weakness glows poison, then dark
        assertEquals(40, room.drainEvents().filterIsInstance<ArenaRoomEvent.Hit>().single().damage)
        assertEquals(b.heroClass("mage").arenaHp, ArenaHero(tb, "mage", 0).maxHp)                        // the same Balance on a phone: unchanged
        assertNotEquals(tb.forTournament(), tb)
    }
}
