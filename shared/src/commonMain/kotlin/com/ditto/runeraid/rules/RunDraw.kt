package com.ditto.runeraid.rules

/**
 * A run's monsters (docs/superpowers/specs/2026-11-19-themed-runs-design.md): at the start of a run the
 * difficulty's group is shuffled from the room's seeded RNG into a grunt deck and an elite deck, and every
 * room takes the next ones, so no monster comes twice in a run. Monsters drawn with the boss's art are left
 * out, so the boss never looks like a monster already fought. Same seed, same run.
 */
internal class RunDraw private constructor(
    val boss: MonsterDef,
    private val pool: Pool,
    private val rng: SeededRng,
) {
    /** The monsters a run may draw: its group's grunts and elites, minus any that share the boss's art. */
    class Pool(val grunts: List<MonsterDef>, val elites: List<MonsterDef>)

    private var grunts = ArrayDeque(shuffled(pool.grunts))
    private var elites = ArrayDeque(shuffled(pool.elites))

    fun nextGrunt(): MonsterDef? = take(pool.grunts, { grunts }, { grunts = it })
    fun nextElite(): MonsterDef? = take(pool.elites, { elites }, { elites = it })

    /**
     * The next of a deck. Validation sizes every group for the largest party, so a deck never runs dry with
     * shipped data; if one did (a test balance), it is reshuffled rather than leaving the room short.
     */
    private fun take(all: List<MonsterDef>, deck: () -> ArrayDeque<MonsterDef>, set: (ArrayDeque<MonsterDef>) -> Unit): MonsterDef? {
        if (all.isEmpty()) return null
        if (deck().isEmpty()) set(ArrayDeque(shuffled(all)))
        return deck().removeFirst()
    }

    private fun shuffled(list: List<MonsterDef>): List<MonsterDef> {
        val out = list.toMutableList()
        for (i in out.lastIndex downTo 1) {
            val j = rng.nextInt(i + 1)
            val t = out[i]; out[i] = out[j]; out[j] = t
        }
        return out
    }

    companion object {
        fun pool(balance: Balance, profile: DifficultyProfile): Pool {
            val boss = balance.monster(profile.boss)
            val bossArt = balance.artOf(boss)
            val group = balance.monsters.filter { it.group == profile.group && it.id != boss.id && balance.artOf(it) != bossArt }
            return Pool(group.filter { it.tier == MonsterTier.GRUNT }, group.filter { it.tier == MonsterTier.ELITE })
        }

        /** Shuffles the run's decks now (the run's start), from [rng]. */
        fun start(balance: Balance, profile: DifficultyProfile, rng: SeededRng): RunDraw =
            RunDraw(balance.monster(profile.boss), pool(balance, profile), rng)
    }
}
