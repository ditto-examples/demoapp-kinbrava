package com.ditto.runeraid.rules

import com.ditto.runeraid.stats.RunRecords
import com.ditto.runeraid.stats.RunSeat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Ditto Office, the hidden one-room level (docs/superpowers/specs/2026-11-20-ditto-office-adam-design.md): Adam Fish
 * alone in the Ditto Office Cubes, with fixed numbers (`balance.json` → `specialRuns.ditto_office`), Karate Chop,
 * Always Rock, Vulcan Salute and the once-per-fight Executive Recovery that heals him to 75 % and starts phase two.
 */
class DittoOfficeTest {
    private val b = scriptedHands
    private val office = b.specialRuns.getValue(RaidRoom.DITTO_OFFICE)
    private val adam = b.monster("adam_fish")
    private val chop = b.abilities.first { it.id == "karate_chop" }
    private val rock = b.abilities.first { it.id == "always_rock" }
    private val salute = b.abilities.first { it.id == "vulcan_salute" }
    private val recovery = b.abilities.first { it.id == "executive_recovery" }
    private val interrupt = b.raid.interruptWireId
    private fun wire(id: String) = b.card(id).wireId

    /** Adam never swings an ordinary attack, so only his telegraphed moves hurt. */
    private val calm = b.copy(monsters = b.monsters.map { if (it.id == "adam_fish") it.copy(damage = 0) else it },
        scaling = b.scaling.copy(brackets = b.scaling.brackets.map { it.copy(attackEveryMinMs = 10_000_000, attackEveryMaxMs = 10_000_000) }))

    /** Heroes that never fall. */
    private fun Balance.sturdy() = copy(classes = classes.map { it.copy(raidHp = 100_000) })

    private fun officeRoom(
        vararg players: Pair<String, String>,
        balance: Balance = calm,
        difficulty: Difficulty = Difficulty.NORMAL,
        seed: Long = 1,
    ): RaidRoom = RaidRoom(balance, seed).apply {
        this.difficulty = difficulty
        players.forEach { (id, cls) -> addPlayer(id, cls, 0) }
        assertTrue(requestDittoOffice())
        startRoom(0)
    }

    /** Ticks every [step] ms over [from]..[to] and returns each event with the time it happened. */
    private fun RaidRoom.run(from: Long, to: Long, step: Long = 50, until: (RaidRoom) -> Boolean = { false }): List<Pair<Long, RaidEvent>> {
        val out = mutableListOf<Pair<Long, RaidEvent>>()
        var t = from
        while (t <= to) {
            tick(t)
            drainEvents().forEach { out += t to it }
            if (until(this)) break
            t += step
        }
        return out
    }

    private fun List<Pair<Long, RaidEvent>>.telegraphs() = mapNotNull { (t, e) -> (e as? RaidEvent.AbilityTelegraph)?.let { t to it.telegraph } }
    private fun List<Pair<Long, RaidEvent>>.landings() = mapNotNull { (t, e) -> (e as? RaidEvent.AbilityLanded)?.let { t to it } }
    private fun List<Pair<Long, RaidEvent>>.recoveries() = mapNotNull { (t, e) -> (e as? RaidEvent.MonsterRecovered)?.let { t to it } }

    private fun RaidRoom.adamView(now: Long) = view(now).monsters.single()
    private fun RaidRoom.me(id: String, now: Long) = view(now).players.first { it.id == id }

    /** Adam's next telegraph, ticking from [from]. */
    private fun RaidRoom.nextTelegraph(from: Long, to: Long = from + 60_000): Telegraph =
        assertNotNull(run(from, to, until = { r -> r.view(0).monsters.any { it.telegraph != null } }).telegraphs().lastOrNull()?.second, "a telegraph by $to")

    // ---- the run ----

    @Test
    fun dittoOfficeIsOneRoomWithAdamAloneInTheOfficeCubes() {
        for (n in 1..4) {
            val players = listOf("warrior", "mage", "cleric", "rogue").take(n).mapIndexed { i, c -> "p$i" to c }.toTypedArray()
            val r = officeRoom(*players)
            val v = r.view(0)
            assertEquals(1, r.roomCount, "party $n: one room")
            assertEquals(1, v.roomCount)
            assertEquals(RoomKind.BOSS, v.kind, "party $n: the one room is the boss room")
            assertEquals("office_cubes", v.wing)
            assertEquals(listOf(adam.wireId), v.monsters.map { it.wireId }, "party $n: Adam and nobody else")
            assertTrue(v.monsters.single().boss)
        }
    }

    @Test
    fun adamIsTheOfficeGroupsHiddenBoss() {
        assertEquals(362, adam.wireId)
        assertEquals(MonsterTier.BOSS, adam.tier)
        assertEquals("office", adam.group)
        assertEquals("adam_fish", office.boss)
        assertEquals("office_cubes", office.bossWing)
        assertTrue(office.rooms.isEmpty() && office.bossAlone)
        assertEquals(listOf(708, 709, 710, 711), listOf(chop, rock, salute, recovery).map { it.wireId })
        assertEquals(listOf("karate_chop", "always_rock", "vulcan_salute"), adam.abilities)
        assertEquals("executive_recovery", adam.recovery)
        assertTrue(b.wing("office_cubes").name.isNotEmpty())
    }

    @Test
    fun theLobbyShowsTheOfficeOnceRequested() {
        val r = RaidRoom(calm, 1)
        r.addPlayer("a", "warrior", 0)
        assertFalse(r.dittoOffice)
        assertEquals(b.difficulties.getValue(Difficulty.NORMAL).rooms.size + 1, r.roomCount)
        assertTrue(r.requestDittoOffice())
        assertTrue(r.dittoOffice)
        assertEquals(1, r.roomCount)
        assertEquals("office_cubes", r.wing)
        assertEquals(RaidRoom.DITTO_OFFICE, r.runLabel)
        assertTrue(r.clearDittoOffice(), "back to normal")
        assertFalse(r.dittoOffice)
        assertEquals("normal", r.runLabel)
    }

    @Test
    fun requestingOrClearingDuringARunDoesNothing() {
        val normal = RaidRoom(calm, 1).apply { addPlayer("a", "warrior", 0); startRoom(0) }
        assertFalse(normal.requestDittoOffice(), "a run is in progress")
        assertFalse(normal.dittoOffice)
        assertNotEquals(adam.wireId, normal.view(0).monsters.first().wireId)

        val r = officeRoom("a" to "warrior")
        assertFalse(r.clearDittoOffice(), "the Ditto Office run in progress stays one")
        assertTrue(r.dittoOffice)
        assertEquals(1, r.roomCount)
    }

    @Test
    fun theOfficeAppliesToOneRunOnly() {
        val r = officeRoom("a" to "warrior")
        r.end()
        assertTrue(r.dittoOffice, "the run's record still reads Ditto Office")
        r.reset(1_000)
        assertFalse(r.dittoOffice, "back in the lobby: normal themed runs again")
        r.startRoom(2_000)
        assertNotEquals(adam.wireId, r.view(2_000).monsters.first().wireId)
        assertEquals(b.difficulties.getValue(Difficulty.NORMAL).rooms.size + 1, r.roomCount)
    }

    @Test
    fun theOfficeCantBeAskedForOnTheResultsScreenAndClearsAfterADefeat() {
        // Lost: the only hero is knocked out and nobody can revive.
        val r = officeRoom("a" to "warrior")
        r.knockOutForTest("a", 100)
        r.run(100, 120_000, until = { it.lost })
        assertTrue(r.lost, "the raid is lost")
        assertTrue(r.dittoOffice, "the results still read Ditto Office")
        assertFalse(r.requestDittoOffice(), "the secret entry does nothing on the results screen")
        assertFalse(r.clearDittoOffice(), "back to normal does nothing on the results screen")
        r.reset(200_000)
        assertFalse(r.dittoOffice, "back in the lobby after a defeat: a normal run")
        assertEquals("normal", r.runLabel)
        // And it can be asked for again for the next run.
        assertTrue(r.requestDittoOffice())
        assertTrue(r.dittoOffice)
    }

    @Test
    fun aNormalRunsResultsCantTurnIntoTheOffice() {
        val r = RaidRoom(calm, 1).apply { addPlayer("a", "warrior", 0); startRoom(0); end() }
        assertFalse(r.requestDittoOffice(), "RAID OVER on the host: the secret entry waits for the lobby")
        assertEquals("normal", r.runLabel)
        r.reset(1_000)
        assertFalse(r.dittoOffice)
    }

    @Test
    fun aDittoOfficeRunIsRecordedWithItsOwnLabel() {
        val r = officeRoom("a" to "warrior", difficulty = Difficulty.HARD)
        r.end()
        val rec = assertNotNull(RunRecords.fromRoom(r, 5_000, "run-1", 0, 1, "HOST", "Table 4", null,
            listOf(RunSeat("a", "hero-a", "DEV", "Name", 1, false, null))))
        assertEquals(RaidRoom.DITTO_OFFICE, rec.difficulty)
        // A normal run is unchanged.
        val normal = RaidRoom(calm, 1).apply { difficulty = Difficulty.HARD; addPlayer("a", "warrior", 0); startRoom(0); end() }
        assertEquals("hard", RunRecords.fromRoom(normal, 5_000, "run-2", 0, 1, "HOST", "Table 4", null,
            listOf(RunSeat("a", "hero-a", "DEV", "Name", 1, false, null)))!!.difficulty)
    }

    @Test
    fun adamHasTheSameNumbersWhateverTheTablesDifficulty() {
        val hp = Difficulty.entries.map { d -> officeRoom("a" to "warrior", "m" to "mage", difficulty = d).adamView(0).maxHp }
        assertEquals(1, hp.toSet().size, "$hp")
        assertEquals(officeHp(2), hp.first())
        Difficulty.entries.forEach { d ->
            val r = officeRoom("a" to "warrior", difficulty = d)
            assertEquals(Abilities.damage(chop, office, false, 360), r.abilityDamage(chop.wireId, 360), "$d")
            assertEquals(office.reviveWindowMs, r.me("a", 0).reviveWindowMs, "$d: the office's revive window")
        }
    }

    @Test
    fun adamScalesWithTheParty() {
        val classes = listOf("warrior", "mage", "cleric", "rogue")
        val hp = (1..4).map { n -> officeRoom(*classes.take(n).mapIndexed { i, c -> "p$i" to c }.toTypedArray()).adamView(0).maxHp }
        assertEquals((1..4).map { officeHp(it) }, hp)
        assertTrue(hp.zipWithNext().all { (a, c) -> c > a }, "more heroes, more HP: $hp")
    }

    /** Adam's max HP for [n] heroes: party scaling × the office's hpPct × its per-party % (solo is eased). */
    private fun officeHp(n: Int) = Scaling.monsterHp(adam.hp, n, b.scaling) * (office.hpPct * (office.partyHpPct[n] ?: 100) / 100) / 100

    @Test
    fun soloIsABitEasierButStillAdamAlone() {
        val solo = assertNotNull(office.partyHpPct[1], "a solo % in specialRuns.ditto_office.partyHpPct")
        assertTrue(solo in 50 until 100, "eased, not trivial: $solo")
        val r = officeRoom("a" to "warrior")
        assertEquals(officeHp(1), r.adamView(0).maxHp)
        assertTrue(officeHp(1) < Scaling.monsterHp(adam.hp, 1, b.scaling) * office.hpPct / 100)
        // A pair whose second hero goes away is rescaled to the solo size, solo % included.
        val pair = officeRoom("a" to "warrior", "m" to "mage")
        pair.setAway("m", true, 100)
        assertEquals(officeHp(1), pair.adamView(100).maxHp)
        pair.setAway("m", false, 200)
        assertEquals(officeHp(2), pair.adamView(200).maxHp)
    }

    @Test
    fun partyPercentagesAreValidated() {
        val bad = b.copy(specialRuns = b.specialRuns.mapValues { (_, p) -> p.copy(partyHpPct = mapOf(1 to 0)) })
        assertFailsWith<IllegalArgumentException> { bad.validate() }
    }

    // ---- the moves ----

    @Test
    fun adamCyclesChopRockSaluteWhateverTheSeed() {
        for (seed in 1L..12L) {
            val r = officeRoom("a" to "warrior", "m" to "mage", balance = calm.sturdy(), seed = seed)
            val ids = r.run(0, 80_000).telegraphs().map { it.second.abilityWireId }.take(6)
            assertEquals(listOf(chop, rock, salute, chop, rock, salute).map { it.wireId }, ids, "seed $seed")
        }
    }

    @Test
    fun karateChopIsAHeavySingleTargetHitWithABlockableTell() {
        val r = officeRoom("a" to "warrior", "m" to "mage", balance = calm.sturdy())
        val t = r.nextTelegraph(0)
        assertEquals(chop.wireId, t.abilityWireId)
        assertEquals(AbilityKind.CHARGE, chop.kind)
        val target = assertNotNull(t.targetId, "the chop names one hero")
        assertTrue(t.landsAtMs - t.startMs >= b.raid.minWindupMs, "a readable tell")
        assertEquals(chop.windupMs, t.landsAtMs - t.startMs)
        // Uncountered: the full chop, heavier than anything Adam swings unwarned.
        val landed = r.run(t.startMs + 50, t.landsAtMs + 100).landings().single().second
        val hit = landed.hits.single()
        assertEquals(target, hit.targetId)
        assertEquals(Abilities.damage(chop, office, false, 100_000), hit.damage)
        assertTrue(hit.damage > Combat.attackDamage(adam, office, false), "heavy")

        // Blocked: Shield Wall raised during the tell stops it.
        val blocked = officeRoom("a" to "warrior", balance = calm.sturdy())
        val t2 = blocked.nextTelegraph(0)
        assertTrue(blocked.cast("a", wire("shield_wall"), t2.startMs + 100).ok)
        val hit2 = blocked.run(t2.startMs + 150, t2.landsAtMs + 100).landings().single().second.hits.single()
        assertTrue(hit2.blocked)
        assertEquals(0, hit2.damage)
    }

    @Test
    fun alwaysRockIsAThreeCountThenAHeavyFist() {
        val r = officeRoom("a" to "warrior", "m" to "mage", balance = calm.sturdy())
        val first = r.nextTelegraph(0)
        r.run(first.startMs + 50, first.landsAtMs + 50)
        val t = r.nextTelegraph(first.landsAtMs + 100)
        assertEquals(rock.wireId, t.abilityWireId, "Adam always picks rock")
        assertEquals(AbilityKind.CHARGE, rock.kind)
        assertEquals(3, rock.counts, "a three-count")
        assertEquals(0L, rock.windupMs % rock.counts, "the wind-up splits into three equal beats")
        assertEquals(rock.windupMs, t.landsAtMs - t.startMs)
        assertTrue(rock.windupMs > chop.windupMs, "the count takes longer than the chop's tell")
        assertTrue(rock.damage > chop.damage, "and hits harder")
        val hit = r.run(t.startMs + 50, t.landsAtMs + 100).landings().single().second.hits.single()
        assertEquals(t.targetId, hit.targetId)
        assertEquals(Abilities.damage(rock, office, false, 100_000), hit.damage)
    }

    @Test
    fun alwaysRocksThreeBeatsComeFromTheRules() {
        assertEquals(listOf(0L, 1_200L, 2_400L), AbilityCounts.beatStartsMs(rock, 3_600))
        // Phase two's quicker tell keeps three equal beats.
        val p2 = Abilities.windupMs(rock, office, b.raid.minWindupMs, adam.phaseTwoWindupPct)
        assertEquals(listOf(0L, p2 / 3, 2 * p2 / 3), AbilityCounts.beatStartsMs(rock, p2))
        // The count showing now, from what phones get (wind-up and ms left): 1, 2, 3.
        assertEquals(1, AbilityCounts.beatAt(rock, windupMs = 3_600, msLeft = 3_600))
        assertEquals(1, AbilityCounts.beatAt(rock, windupMs = 3_600, msLeft = 2_401))
        assertEquals(2, AbilityCounts.beatAt(rock, windupMs = 3_600, msLeft = 2_400))
        assertEquals(3, AbilityCounts.beatAt(rock, windupMs = 3_600, msLeft = 1))
        assertEquals(3, AbilityCounts.beatAt(rock, windupMs = 3_600, msLeft = 0))
        // Moves without a count have no beats.
        assertEquals(emptyList(), AbilityCounts.beatStartsMs(chop, 2_600))
        assertEquals(0, AbilityCounts.beatAt(chop, windupMs = 2_600, msLeft = 1_000))
    }

    @Test
    fun vulcanSaluteHitsTheWholePartyEachStoppedByTheirOwnDefence() {
        val r = officeRoom("a" to "warrior", "m" to "mage", "c" to "cleric", balance = calm.sturdy())
        var from = 0L
        var t: Telegraph
        do { t = r.nextTelegraph(from); from = t.landsAtMs + 50; if (t.abilityWireId != salute.wireId) r.run(t.startMs + 50, t.landsAtMs + 50) } while (t.abilityWireId != salute.wireId)
        assertEquals(AbilityKind.SLAM, salute.kind)
        assertNull(t.targetId, "party-wide")
        assertTrue(t.landsAtMs - t.startMs >= b.raid.minWindupMs, "a defend window")
        assertTrue(r.cast("a", wire("shield_wall"), t.startMs + 100).ok)
        val hits = r.run(t.startMs + 150, t.landsAtMs + 100).landings().single().second.hits
        assertEquals(setOf("a", "m", "c"), hits.map { it.targetId }.toSet())
        assertTrue(hits.first { it.targetId == "a" }.blocked)
        hits.filter { it.targetId != "a" }.forEach { assertEquals(Abilities.damage(salute, office, false, 100_000), it.damage) }
    }

    @Test
    fun noMoveOfAdamsKnocksOutAFullHpHero() {
        val smallest = b.classes.minOf { it.raidHp }
        for (a in listOf(chop, rock, salute)) for (enraged in listOf(false, true)) {
            assertTrue(Abilities.damage(a, office, enraged, smallest) < smallest, "${a.id} enraged=$enraged")
        }
        for (enraged in listOf(false, true)) assertTrue(Combat.attackDamage(adam, office, enraged) <= smallest * 80 / 100)
    }

    // ---- Executive Recovery ----

    @Test
    fun recoveryHealsAdamToSeventyFivePercentOfMaxOnce() {
        val r = officeRoom("a" to "warrior", "m" to "mage", "c" to "cleric", balance = calm.sturdy())
        val max = r.adamView(0).maxHp
        r.setMonsterHpForTest(0, max / 5)
        val t = r.nextTelegraph(50)
        assertEquals(recovery.wireId, t.abilityWireId, "below 25 %: Executive Recovery")
        assertEquals(AbilityKind.HEAL, recovery.kind)
        assertNull(t.targetId)
        assertEquals(25, recovery.belowPct)
        assertEquals(75, recovery.healToPct)
        assertTrue(t.landsAtMs - t.startMs >= b.raid.minWindupMs, "telegraphed")
        assertEquals(0, r.abilityDamage(recovery.wireId, 200), "it hurts nobody")
        val events = r.run(t.startMs + 50, t.landsAtMs + 100)
        val healed = events.recoveries().single().second
        // To 75 % of max, rounded down: not +75, not 75 % of what he had.
        assertEquals(max * 75 / 100, r.adamView(t.landsAtMs + 100).hp)
        assertEquals(max * 75 / 100, healed.hp)
        assertEquals(max * 75 / 100 - max / 5, healed.amount)
        assertTrue(events.any { it.second is RaidEvent.PhaseTwo })
        assertTrue(r.adamView(t.landsAtMs + 100).phaseTwo)
        // Below 25 % again: never a second recovery.
        r.setMonsterHpForTest(0, max / 5)
        val later = r.run(t.landsAtMs + 150, t.landsAtMs + 90_000)
        assertTrue(later.telegraphs().none { it.second.abilityWireId == recovery.wireId })
        assertTrue(later.recoveries().isEmpty())
        assertTrue(later.telegraphs().isNotEmpty(), "Adam keeps fighting")
    }

    @Test
    fun theRecoveryRoundsDown() {
        // A party size whose max HP isn't a multiple of 4: 75 % is rounded down.
        val classes = listOf("warrior", "mage", "cleric", "rogue")
        // Read actual HP so the party-size override and its rounding are included.
        val r = (1..4).asSequence().map { size ->
            officeRoom(*classes.take(size).mapIndexed { i, c -> "p$i" to c }.toTypedArray(), balance = calm.sturdy())
        }.first { it.adamView(0).maxHp % 4 != 0 }
        val max = r.adamView(0).maxHp
        r.setMonsterHpForTest(0, 1)
        val t = r.nextTelegraph(50)
        r.run(t.startMs + 50, t.landsAtMs + 100)
        assertEquals(max * 75 / 100, r.adamView(t.landsAtMs + 100).hp)
        assertTrue(r.adamView(t.landsAtMs + 100).hp * 100 < max * 75, "strictly under 75 %: rounded down")
    }

    @Test
    fun noRecoveryAtTwentyFivePercentOrAbove() {
        val r = officeRoom("a" to "warrior", "m" to "mage", balance = calm.sturdy())
        val max = r.adamView(0).maxHp
        r.setMonsterHpForTest(0, (max * 25 + 99) / 100) // at least 25 %
        val events = r.run(50, 30_000)
        assertTrue(events.telegraphs().none { it.second.abilityWireId == recovery.wireId })
    }

    @Test
    fun theRecoveryWaitsForAShortQuietGapAfterAMove() {
        // Readable: it never starts the moment the party has finished defending a move.
        assertTrue(recovery.quietBeforeMs in 1 until office.minQuietMs, "a short gap: ${recovery.quietBeforeMs}")
        val r = officeRoom("a" to "warrior", "m" to "mage", balance = calm.sturdy())
        val chopT = r.nextTelegraph(0)
        r.setMonsterHpForTest(0, 1)
        val events = r.run(chopT.startMs + 50, chopT.landsAtMs + recovery.quietBeforeMs + 1_000)
        val ts = events.telegraphs()
        val landedAt = events.landings().first().first
        assertEquals(chopT.landsAtMs, landedAt, "the chop lands first")
        val (startedAt, t) = ts.single()
        assertEquals(recovery.wireId, t.abilityWireId)
        assertTrue(startedAt >= landedAt + recovery.quietBeforeMs, "quiet first: landed $landedAt, started $startedAt")
        assertTrue(startedAt <= landedAt + recovery.quietBeforeMs + 50, "then at once, before the room's longer quiet gap")
    }

    @Test
    fun theRecoveryHasALongReadableWindup() {
        assertTrue(recovery.windupMs >= 4_000, "${recovery.windupMs}")
        val r = officeRoom("a" to "warrior", "m" to "mage", balance = calm.sturdy())
        r.setMonsterHpForTest(0, 1)
        val t = r.nextTelegraph(50)
        assertEquals(recovery.windupMs, t.landsAtMs - t.startMs)
    }

    @Test
    fun aFreezeDelaysTheRecoveryButNeverPreventsIt() {
        val r = officeRoom("a" to "warrior", "m" to "mage", balance = calm.sturdy())
        assertTrue(r.cast("m", wire("frost_lance"), 100, monsterIndex = 0).froze) // frozen 100..2100
        r.setMonsterHpForTest(0, 1)
        val events = r.run(150, 30_000)
        val (startedAt, t) = events.telegraphs().first()
        assertEquals(recovery.wireId, t.abilityWireId, "it starts while he is frozen")
        assertTrue(startedAt < 2_100, "started at $startedAt, inside the freeze")
        val landedAt = events.recoveries().single().first
        val frozenLeft = 2_100 - startedAt
        assertTrue(landedAt >= startedAt + recovery.windupMs + frozenLeft - 50, "the freeze pushed it back: $startedAt → $landedAt")
    }

    @Test
    fun aLethalHitNeverTriggersTheRecovery() {
        val r = officeRoom("a" to "warrior", "m" to "mage", balance = calm.sturdy())
        r.setMonsterHpForTest(0, 1)
        // The killing blow arrives before the tick that would notice he's under 25 %.
        assertTrue(r.cast("a", wire("cleave"), 20, monsterIndex = 0).killed)
        val events = r.run(50, 5_000)
        assertTrue(events.telegraphs().isEmpty())
        assertTrue(events.recoveries().isEmpty())
        assertTrue(r.won)
    }

    @Test
    fun lethalDamageWinsOverARecoveryLandingTheSameTick() {
        val r = officeRoom("a" to "warrior", "m" to "mage", balance = calm.sturdy())
        r.setMonsterHpForTest(0, 1)
        val t = r.nextTelegraph(50)
        assertEquals(recovery.wireId, t.abilityWireId)
        r.run(t.startMs + 50, t.landsAtMs - 50)
        // The kill and the landing share a host millisecond; the cast arrived first.
        assertTrue(r.cast("m", wire("firebolt"), t.landsAtMs, monsterIndex = 0).killed)
        r.tick(t.landsAtMs)
        val events = r.drainEvents()
        assertTrue(events.none { it is RaidEvent.MonsterRecovered })
        assertTrue(events.none { it is RaidEvent.AbilityLanded })
        assertEquals(0, r.adamView(t.landsAtMs).hp, "no resurrection")
        assertTrue(r.won)
    }

    @Test
    fun anInterruptCancelsTheRecoveryForGood() {
        val r = officeRoom("a" to "warrior", "m" to "mage", balance = calm.sturdy())
        val max = r.adamView(0).maxHp
        r.setMonsterHpForTest(0, max / 10)
        val t = r.nextTelegraph(50)
        assertEquals(recovery.wireId, t.abilityWireId)
        assertTrue(r.cast("m", interrupt, t.startMs + 500).ok)
        val events = r.drainEvents() + r.run(t.startMs + 550, t.startMs + 90_000).map { it.second }
        assertTrue(events.any { it is RaidEvent.AbilityInterrupted && it.abilityWireId == recovery.wireId })
        assertTrue(events.none { it is RaidEvent.MonsterRecovered })
        assertTrue(events.none { it is RaidEvent.AbilityTelegraph && it.telegraph.abilityWireId == recovery.wireId }, "consumed")
        assertEquals(max / 10, r.adamView(t.startMs + 90_000).hp)
        assertTrue(events.any { it is RaidEvent.PhaseTwo }, "an interrupted recovery still angers him")
    }

    @Test
    fun phaseTwoShortensTheGapsButKeepsEveryWarningReadable() {
        val r = officeRoom("a" to "warrior", "m" to "mage", "c" to "cleric", balance = calm.sturdy())
        val before = r.run(0, 60_000)
        val max = r.adamView(60_000).maxHp
        r.setMonsterHpForTest(0, max / 5)
        val after = r.run(60_050, 140_000)
        val recoveredAt = after.recoveries().single().first

        fun gaps(events: List<Pair<Long, RaidEvent>>): List<Long> {
            val ends = events.filter { it.second is RaidEvent.AbilityLanded || it.second is RaidEvent.AbilityInterrupted }.map { it.first }
            val starts = events.telegraphs().map { it.first }
            return ends.mapNotNull { e -> starts.firstOrNull { it > e }?.let { it - e } }
        }
        val phaseOne = gaps(before)
        val phaseTwo = gaps(after.filter { it.first >= recoveredAt })
        assertTrue(phaseOne.size >= 3 && phaseTwo.size >= 3, "$phaseOne / $phaseTwo")
        assertTrue(phaseTwo.max() < phaseOne.min(), "shorter gaps in phase two: $phaseOne → $phaseTwo")
        val windups = (before + after).telegraphs().map { it.second.landsAtMs - it.second.startMs }
        assertTrue(windups.all { it >= b.raid.minWindupMs }, "every warning ≥ ${b.raid.minWindupMs} ms: $windups")
        val p2 = after.telegraphs().filter { it.first > recoveredAt }.map { it.second }
        val p2Chop = p2.first { it.abilityWireId == chop.wireId }
        assertTrue(p2Chop.landsAtMs - p2Chop.startMs <= chop.windupMs, "phase two never slows a tell")
    }

    @Test
    fun windupsUnderTheReadableMinimumAreRejected() {
        val quick = Balance.default.copy(abilities = b.abilities.map { if (it.id == "karate_chop") it.copy(windupMs = b.raid.minWindupMs - 1) else it })
        assertFailsWith<IllegalArgumentException> { quick.validate() }
        val hurried = Balance.default.copy(monsters = b.monsters.map { if (it.id == "adam_fish") it.copy(phaseTwoWindupPct = 10) else it })
        // Phase two clamps at the minimum rather than failing: it's a % of each tell.
        hurried.validate()
        val r = officeRoom("a" to "warrior", balance = hurried.copy(monsters = hurried.monsters.map { if (it.id == "adam_fish") it.copy(damage = 0) else it }).sturdy())
        r.setMonsterHpForTest(0, 1)
        val events = r.run(50, 60_000)
        val p2 = events.telegraphs().map { it.second }.filter { it.abilityWireId != recovery.wireId }
        assertTrue(p2.isNotEmpty())
        assertTrue(p2.all { it.landsAtMs - it.startMs == b.raid.minWindupMs }, "${p2.map { it.landsAtMs - it.startMs }}")
    }

    // ---- hidden from normal runs ----

    @Test
    fun normalRunsNeverDrawAdam() {
        for ((d, p) in b.difficulties) {
            val pool = RunDraw.pool(b, p)
            assertTrue((pool.grunts + pool.elites).none { it.group == "office" }, "$d pool")
            assertTrue(p.group != adam.group && p.boss != adam.id, "$d")
        }
        val classes = listOf("warrior", "mage", "cleric", "rogue")
        for (d in Difficulty.entries) for (n in 1..4) for (seed in 1L..15L) {
            val r = RaidRoom(calm.copy(classes = calm.classes.map { it.copy(raidHp = 100_000) }), seed)
            r.difficulty = d
            classes.take(n).forEachIndexed { i, c -> r.addPlayer("p$i", c, 0) }
            var now = 0L
            r.startRoom(now)
            repeat(r.roomCount) {
                assertTrue(r.view(now).monsters.none { it.wireId == adam.wireId }, "$d party $n seed $seed room ${r.roomIndex}")
                r.clearRoomForTest(now)
                now += 1_000
                r.hostContinue(now)
                r.tick(now)
            }
        }
    }

    @Test
    fun aHiddenBossMustNotShareAGroupWithANormalRun() {
        // Adam and his run both moved into the dungeon group: only the hidden-group rule can catch it.
        val leaked = Balance.default.copy(
            monsters = b.monsters.map { if (it.id == "adam_fish") it.copy(group = "dungeon") else it },
            specialRuns = b.specialRuns.mapValues { (_, p) -> p.copy(group = "dungeon") },
        )
        val e = assertFailsWith<IllegalArgumentException> { leaked.validate() }
        assertTrue(e.message!!.contains("group dungeon is also a difficulty's"), e.message)
    }

    private fun assertNotEquals(a: Int, c: Int) = assertTrue(a != c, "$a == $c")
}
