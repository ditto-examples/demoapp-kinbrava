package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Ditto Office's per-party pace (2026-11-21, Task 3b fix round 3): `partyAttackPct` / `partyAbilityPct` in a run
 * profile, keyed by head count like `partyHpPct`, stretch Adam's ordinary-attack interval and ability interval for
 * that party size. Only Ditto Office sets them; a profile without them paces exactly like the shared bracket.
 */
class OfficePaceTest {
    private val b = Balance.default
    private val classes = listOf("warrior", "mage", "cleric", "rogue")

    /** Heroes that never fall, so the attack trace runs the whole window. */
    private fun Balance.sturdy() = copy(classes = classes.map { it.copy(raidHp = 100_000) })

    private fun Balance.withOfficePace(attack: Map<Int, Int>, ability: Map<Int, Int> = emptyMap()) =
        copy(specialRuns = specialRuns.mapValues { (_, p) -> p.copy(partyAttackPct = attack, partyAbilityPct = ability) })

    private fun room(balance: Balance, players: Int, office: Boolean, difficulty: Difficulty = Difficulty.NORMAL): RaidRoom =
        RaidRoom(balance, 7).apply {
            this.difficulty = difficulty
            classes.take(players).forEachIndexed { i, c -> addPlayer("p$i", c, 0) }
            if (office) assertTrue(requestDittoOffice())
            startRoom(0)
        }

    /** Times of every ordinary attack in the first [toMs] (before any clock runs out). */
    private fun RaidRoom.attackTimes(toMs: Long = 60_000): List<Pair<Long, Int>> {
        val out = mutableListOf<Pair<Long, Int>>()
        var t = 0L
        while (t <= toMs) {
            tick(t)
            drainEvents().filterIsInstance<RaidEvent.MonsterAttack>().forEach { out += t to it.monsterIndex }
            t += 50
        }
        return out
    }

    @Test
    fun theProfileBracketStretchesOnlyTheSizesItNames() {
        val base = b.scaling.bracket(4)
        val office = b.specialRuns.getValue(RaidRoom.DITTO_OFFICE).copy(partyAttackPct = mapOf(4 to 200), partyAbilityPct = mapOf(4 to 150))
        val paced = office.bracket(b.scaling, 4)
        assertEquals(base.attackEveryMinMs * 2, paced.attackEveryMinMs)
        assertEquals(base.attackEveryMaxMs * 2, paced.attackEveryMaxMs)
        assertEquals(base.abilityEveryPct * 150 / 100, paced.abilityEveryPct)
        assertEquals(b.scaling.bracket(3), office.bracket(b.scaling, 3)) // a size it doesn't name: the shared bracket
    }

    @Test
    fun everyDifficultyAppliesItsOwnPaceToTheSharedBracket() {
        Difficulty.entries.forEach { d ->
            val p = b.difficulties.getValue(d)
            (1..4).forEach { n ->
                val base = b.scaling.bracket(n)
                val pct = p.partyAttackPct[n] ?: 100
                val paced = p.bracket(b.scaling, n)
                assertEquals(base.attackEveryMinMs * pct / 100, paced.attackEveryMinMs)
                assertEquals(base.attackEveryMaxMs * pct / 100, paced.attackEveryMaxMs)
                assertEquals(base.abilityEveryPct * (p.partyAbilityPct[n] ?: 100) / 100, paced.abilityEveryPct)
            }
        }
    }

    @Test
    fun theOfficePaceSlowsAdamForAPartyOfFour() {
        val bal = b.sturdy().withOfficePace(attack = mapOf(4 to 200))
        val base = b.scaling.bracket(4)
        val gaps = room(bal, 4, office = true).attackTimes().zipWithNext { a, c -> c.first - a.first }
        assertTrue(gaps.size >= 3, "attacks: $gaps")
        assertTrue(gaps.all { it in base.attackEveryMinMs * 2..(base.attackEveryMaxMs * 2 + 50) }, "paced gaps: $gaps")
        // Without the pace he swings at the shared bracket's rate.
        val unpaced = room(b.sturdy().withOfficePace(attack = emptyMap()), 4, office = true).attackTimes().zipWithNext { a, c -> c.first - a.first }
        assertTrue(unpaced.all { it in base.attackEveryMinMs..(base.attackEveryMaxMs + 50) }, "unpaced gaps: $unpaced")
        // A trio isn't named: unchanged by the party-of-4 pace.
        assertEquals(room(b.sturdy().withOfficePace(attack = emptyMap()), 3, office = true).attackTimes(),
            room(bal, 3, office = true).attackTimes())
    }

    @Test
    fun aNormalRunOfFourIsIdenticalWithOrWithoutTheOfficePace() {
        val paced = b.sturdy().withOfficePace(attack = mapOf(1 to 300, 2 to 300, 3 to 300, 4 to 300), ability = mapOf(4 to 300))
        val plain = b.sturdy().withOfficePace(attack = emptyMap())
        Difficulty.entries.forEach { d ->
            val before = room(plain, 4, office = false, difficulty = d).attackTimes()
            val after = room(paced, 4, office = false, difficulty = d).attackTimes()
            assertTrue(before.size >= 5, "$d attacks: $before")
            assertEquals(before, after, "$d: a normal run's attack times don't depend on the office pace")
        }
        // And the shipped balance's normal runs match a balance with the office pace stripped.
        assertEquals(room(plain, 4, office = false).attackTimes(), room(b.sturdy(), 4, office = false).attackTimes())
        // The pace does change Ditto Office itself.
        assertNotEquals(room(plain, 4, office = true).attackTimes(), room(paced, 4, office = true).attackTimes())
    }

    @Test
    fun validateRejectsAPaceOfZero() {
        assertFailsWith<IllegalArgumentException> { b.withOfficePace(attack = mapOf(4 to 0)).validate() }
        assertFailsWith<IllegalArgumentException> { b.withOfficePace(attack = emptyMap(), ability = mapOf(0 to 120)).validate() }
    }
}
