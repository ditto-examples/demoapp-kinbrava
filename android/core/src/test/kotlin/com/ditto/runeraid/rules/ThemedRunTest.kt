package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Themed runs (docs/superpowers/specs/2026-11-19-themed-runs-design.md): each difficulty draws its rooms'
 * monsters from its own group, at random from the run's seeded RNG, never the same monster twice in a run
 * and never one that looks like the run's boss. Easy is the Morrowgrave castle, Normal the Greenmaw jungle.
 */
class ThemedRunTest {
    private val b = Balance.default
    /** Monsters that never hurt anyone, so a walk through the run is only the draw. */
    private val harmless = b.copy(monsters = b.monsters.map { it.copy(damage = 0) })
    private val classes = listOf("warrior", "mage", "cleric", "rogue")

    /** The art a monster is drawn with: its placeholder's, or its own. */
    private fun artOf(m: MonsterDef) = m.art ?: m.id

    /** One room as the phones see it: background wing, kind and the monsters' ids. */
    private data class SeenRoom(val wing: String, val kind: RoomKind, val monsters: List<String>)

    /** Walks [difficulty]'s whole run with [players] heroes on [seed], clearing each room at once. */
    private fun walk(difficulty: Difficulty, players: Int, seed: Long, balance: Balance = harmless): List<SeenRoom> {
        val r = RaidRoom(balance, seed)
        r.difficulty = difficulty
        classes.take(players).forEachIndexed { i, c -> r.addPlayer("p$i", c, 0) }
        r.startRoom(0)
        val seen = mutableListOf<SeenRoom>()
        var now = 0L
        while (true) {
            val v = r.view(now)
            seen += SeenRoom(v.wing, v.kind, v.monsters.map { m -> balance.monsters.first { it.wireId == m.wireId }.id })
            if (v.kind == RoomKind.BOSS) return seen
            now += 1_000
            r.clearRoomForTest(now)
            now += balance.raid.resultsTimeoutMs
            assertTrue(r.tick(now), "the next room starts")
        }
    }

    private val seeds = 1L..60L

    @Test
    fun noMonsterAppearsTwiceInARun() {
        for (d in Difficulty.entries) for (players in 1..4) for (seed in seeds) {
            val all = walk(d, players, seed).flatMap { it.monsters }
            assertEquals(all.size, all.toSet().size, "$d, $players players, seed $seed: $all")
        }
    }

    @Test
    fun everyMonsterComesFromTheDifficultysGroup() {
        for (d in Difficulty.entries) {
            val group = b.difficulties.getValue(d).group
            for (players in 1..4) for (seed in seeds) {
                walk(d, players, seed).flatMap { it.monsters }.forEach {
                    assertEquals(group, b.monster(it).group, "$d, $players players, seed $seed: $it")
                }
            }
        }
    }

    @Test
    fun noMonsterLooksLikeTheRunsBoss() {
        for (d in Difficulty.entries) {
            val boss = b.monster(b.difficulties.getValue(d).boss)
            for (players in 1..4) for (seed in seeds) {
                val run = walk(d, players, seed)
                val bossRoom = run.last()
                assertEquals(boss.id, bossRoom.monsters.first(), "$d: the boss leads its room")
                val others = run.flatMap { it.monsters } - boss.id
                others.forEach { assertNotEquals(artOf(boss), artOf(b.monster(it)), "$d, seed $seed: $it looks like ${boss.id}") }
            }
        }
    }

    @Test
    fun eachRoomHasItsKindsMonsters() {
        for (d in Difficulty.entries) for (players in 1..4) for (seed in 1L..10L) {
            val bracket = b.scaling.bracket(players)
            walk(d, players, seed).forEach { room ->
                val tiers = room.monsters.map { b.monster(it).tier }
                assertTrue(room.monsters.size in bracket.monstersMin..bracket.monstersMax, "$d $room")
                when (room.kind) {
                    RoomKind.BOSS -> assertEquals(listOf(MonsterTier.BOSS) + List(tiers.size - 1) { MonsterTier.GRUNT }, tiers, "$d $room")
                    RoomKind.ELITE -> assertEquals(listOf(MonsterTier.ELITE) + List(tiers.size - 1) { MonsterTier.GRUNT }, tiers, "$d $room")
                    else -> assertTrue(tiers.all { it == MonsterTier.GRUNT }, "$d $room")
                }
            }
        }
    }

    @Test
    fun easyIsTheMorrowgraveCastle() {
        val run = walk(Difficulty.EASY, 4, 1)
        assertEquals(
            listOf("castle_great_hall" to RoomKind.NORMAL, "castle_chapel_crypt" to RoomKind.ELITE, "castle_throne_room" to RoomKind.BOSS),
            run.map { it.wing to it.kind },
        )
        assertEquals("castle_vampire_knight", run[1].monsters.first())
        assertEquals("castle_count", run[2].monsters.first())
        val count = b.monster("castle_count")
        assertEquals("Count Vharos", count.name)
        assertEquals(MonsterTier.BOSS, count.tier)
        assertNull(count.art, "Count Vharos has his own art")
        assertEquals("castle", b.difficulties.getValue(Difficulty.EASY).group)
        // The lobby shows the run's first room.
        assertEquals("castle_great_hall", RaidRoom(b, 1).apply { difficulty = Difficulty.EASY }.wing)
    }

    @Test
    fun theCastleGroupIsTheApprovedSet() {
        val castle = b.monsters.filter { it.group == "castle" }
        assertEquals(
            setOf("castle_vampire_spawn", "castle_werewolf", "castle_skeleton", "castle_ghoul", "castle_ghost", "castle_zombie", "castle_bats"),
            castle.filter { it.tier == MonsterTier.GRUNT }.map { it.id }.toSet(),
        )
        assertEquals(listOf("castle_vampire_knight"), castle.filter { it.tier == MonsterTier.ELITE }.map { it.id })
        assertEquals(listOf("castle_count"), castle.filter { it.tier == MonsterTier.BOSS }.map { it.id })
        assertEquals("Wailing Bride", b.monster("castle_ghost").name)
        // Every castle monster has its own art and its own weaknesses (castle rooms are only backgrounds).
        castle.forEach {
            assertNull(it.art, it.id)
            assertTrue(b.weaknessesOf(it.id).isNotEmpty(), it.id)
        }
        // The weakness game still matters: not every castle monster is weak to the same thing.
        assertTrue(castle.map { b.weaknessesOf(it.id) }.toSet().size >= 4)
        // Elites and the boss carry pool abilities; the Count has a signature that isn't lethal on Easy.
        assertTrue(b.monster("castle_vampire_knight").abilities.isNotEmpty())
        val count = b.monster("castle_count")
        assertTrue(count.abilities.isNotEmpty())
        val sig = b.abilities.first { it.id == count.signature }
        assertTrue(sig.signature)
        assertTrue(sig.id !in setOf("bone_storm", "glacial_crush", "molten_charge"), "his own signature")
    }

    @Test
    fun dungeonMonstersKeepTheirWeaknesses() {
        // Before themed runs a monster's weaknesses came from its home wing; they must not change.
        val before = mapOf(
            "crypt" to listOf(Element.HOLY, Element.FIRE),
            "fungal_cavern" to listOf(Element.FIRE, Element.ICE),
            "frozen_library" to listOf(Element.FIRE, Element.HOLY),
            "lava_forge" to listOf(Element.ICE, Element.POISON),
        )
        val dungeon = b.monsters.filter { it.group == "dungeon" }
        assertEquals(19, dungeon.size)
        dungeon.forEach { assertEquals(before.getValue(it.wing!!), b.weaknessesOf(it.id).take(2), it.id) }
    }

    @Test
    fun theIronTyrantHasHisOwnArtSoHardCanDrawTheForgeWarden() {
        assertNull(b.monster("iron_tyrant").art, "the Iron Tyrant has his own art (art/dungeon_extra_monsters)")
        assertEquals("lava_throne", b.difficulties.getValue(Difficulty.HARD).bossWing)
        val drawn = (1..4).flatMap { players -> seeds.flatMap { seed -> walk(Difficulty.HARD, players, seed).flatMap { it.monsters } } }.toSet()
        assertTrue("forge_warden" in drawn, "Hard draws the Forge Warden again")
    }

    @Test
    fun hardKeepsItsRoomsAndBoss() {
        assertEquals(
            listOf(
                "fungal_cavern" to RoomKind.NORMAL, "crypt" to RoomKind.TREASURE, "frozen_library" to RoomKind.ELITE,
                "lava_forge" to RoomKind.ELITE, "lava_throne" to RoomKind.BOSS,
            ),
            walk(Difficulty.HARD, 2, 1).map { it.wing to it.kind },
        )
        assertEquals("iron_tyrant", walk(Difficulty.HARD, 2, 1).last().monsters.first())
        assertEquals("dungeon", b.difficulties.getValue(Difficulty.HARD).group)
    }

    @Test
    fun normalIsTheGreenmawJungle() {
        val jungle = listOf(
            "jungle_trail" to RoomKind.NORMAL, "jungle_ruin_crossing" to RoomKind.TREASURE,
            "jungle_temple_courtyard" to RoomKind.ELITE, "jungle_boss_crater" to RoomKind.BOSS,
        )
        for (players in 1..4) for (seed in seeds) {
            val run = walk(Difficulty.NORMAL, players, seed)
            assertEquals(jungle, run.map { it.wing to it.kind }, "$players players, seed $seed")
            assertEquals("jungle_thunderjaw", run.last().monsters.first())
            assertTrue(run[2].monsters.first() in setOf("jungle_trihorn", "jungle_clubtail"), "the elite room leads with a jungle elite: ${run[2]}")
            run.flatMap { it.monsters }.forEach { assertEquals("jungle", b.monster(it).group, "$players players, seed $seed: $it") }
        }
        assertEquals("jungle", b.difficulties.getValue(Difficulty.NORMAL).group)
        assertEquals(listOf("Overgrown Trail", "Ruin Crossing", "Temple Courtyard", "Thunderjaw's Crater"), jungle.map { b.wing(it.first).name })
        val gorrax = b.monster("jungle_thunderjaw")
        assertEquals("Gorrax the Thunderjaw", gorrax.name)
        assertEquals(MonsterTier.BOSS, gorrax.tier)
        assertNull(gorrax.art, "Gorrax has his own art")
        // Both elites turn up over the seeds, and so does every grunt.
        val drawn = (1..4).flatMap { players -> seeds.flatMap { seed -> walk(Difficulty.NORMAL, players, seed).flatMap { it.monsters } } }.toSet()
        assertEquals(b.monsters.filter { it.group == "jungle" }.map { it.id }.toSet(), drawn)
        // The lobby shows the run's first room.
        assertEquals("jungle_trail", RaidRoom(b, 1).apply { difficulty = Difficulty.NORMAL }.wing)
    }

    @Test
    fun theJungleGroupIsTheApprovedSet() {
        val jungle = b.monsters.filter { it.group == "jungle" }
        assertEquals(
            setOf("jungle_raptor", "jungle_jaguar", "jungle_constrictor", "jungle_crocodile", "jungle_frog", "jungle_pterosaur", "jungle_spider", "jungle_ape"),
            jungle.filter { it.tier == MonsterTier.GRUNT }.map { it.id }.toSet(),
        )
        assertEquals(setOf("jungle_trihorn", "jungle_clubtail"), jungle.filter { it.tier == MonsterTier.ELITE }.map { it.id }.toSet())
        assertEquals(listOf("jungle_thunderjaw"), jungle.filter { it.tier == MonsterTier.BOSS }.map { it.id })
        jungle.forEach {
            assertNull(it.art, it.id)
            assertNull(it.wing, "${it.id}: jungle rooms are only backgrounds")
            assertTrue(b.weaknessesOf(it.id).isNotEmpty(), it.id)
        }
        assertTrue(jungle.map { b.weaknessesOf(it.id) }.toSet().size >= 5, "jungle weaknesses vary")
        jungle.filter { it.tier != MonsterTier.GRUNT }.forEach { assertTrue(it.abilities.isNotEmpty(), "${it.id} carries pool abilities") }
        jungle.filter { it.tier == MonsterTier.GRUNT }.forEach { assertTrue(it.abilities.isEmpty(), "${it.id}: grunts have none") }
        val sig = b.abilities.first { it.id == b.monster("jungle_thunderjaw").signature }
        assertTrue(sig.signature)
        assertTrue(sig.id !in setOf("bone_storm", "glacial_crush", "molten_charge", "blood_tithe"), "his own signature")
        assertTrue(!b.difficulties.getValue(Difficulty.NORMAL).lethalSignature, "not lethal on Normal")
    }

    @Test
    fun theSameSeedPlaysTheSameRunAndOtherSeedsDiffer() {
        for (d in Difficulty.entries) for (players in 1..4) {
            assertEquals(walk(d, players, 7), walk(d, players, 7), "$d $players")
        }
        for (d in Difficulty.entries) {
            val runs = seeds.map { walk(d, 4, it).map { r -> r.monsters } }.toSet()
            assertTrue(runs.size > 10, "$d: only ${runs.size} different runs in ${seeds.count()} seeds")
        }
    }

    @Test
    fun aResetDrawsANewRun() {
        val r = RaidRoom(harmless, 5)
        r.difficulty = Difficulty.EASY
        classes.forEachIndexed { i, c -> r.addPlayer("p$i", c, 0) }
        val runs = (0 until 8).map { n ->
            r.startRoom(n * 10_000L)
            val first = r.view(n * 10_000L).monsters.map { it.wireId }
            r.reset(n * 10_000L + 5_000)
            first
        }
        assertTrue(runs.toSet().size > 1, "every run after a reset drew the same first room: $runs")
    }

    @Test
    fun theShippedGroupsAreBigEnoughForTheLargestParty() {
        // Validation counts what the largest bracket needs; a group one grunt short fails to parse.
        val castleGrunts = b.monsters.filter { it.group == "castle" && it.tier == MonsterTier.GRUNT }
        val maxCount = b.scaling.brackets.maxOf { it.monstersMax }
        val easy = b.difficulties.getValue(Difficulty.EASY)
        val needed = easy.rooms.sumOf { if (it.kind == RoomKind.ELITE) maxCount - 1 else maxCount } + (maxCount - 1)
        assertTrue(castleGrunts.size >= needed)
        val short = b.copy(monsters = b.monsters - castleGrunts.drop(needed - 1).toSet())
        assertFailsWith<IllegalArgumentException> { short.validate() }
        // The jungle (Normal: normal, treasure, elite room, boss room) holds enough for a party of 4 too.
        val normal = b.difficulties.getValue(Difficulty.NORMAL)
        val jungleGrunts = b.monsters.count { it.group == "jungle" && it.tier == MonsterTier.GRUNT }
        val jungleNeeded = normal.rooms.sumOf { if (it.kind == RoomKind.ELITE) maxCount - 1 else maxCount } + (maxCount - 1)
        assertTrue(jungleGrunts >= jungleNeeded, "jungle grunts $jungleGrunts, needed $jungleNeeded")
        assertTrue(b.monsters.count { it.group == "jungle" && it.tier == MonsterTier.ELITE } >= normal.rooms.count { it.kind == RoomKind.ELITE })
        // And an elite room needs an elite that doesn't look like the boss.
        val noElite = b.copy(monsters = b.monsters.filter { it.id != "castle_vampire_knight" })
        assertFailsWith<IllegalArgumentException> { noElite.validate() }
    }
}
