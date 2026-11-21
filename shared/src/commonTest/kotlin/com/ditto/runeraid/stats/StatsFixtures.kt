package com.ditto.runeraid.stats

import com.ditto.runeraid.rules.ArenaResult

/** Small builders for the stats tests. */
internal object F {
    fun row(
        heroId: String,
        name: String = heroId.uppercase(),
        device: String = "D-$heroId",
        classId: String = "warrior",
        damage: Int = 0,
        healing: Int = 0,
        saves: Int = 0,
        bot: Boolean = false,
        codeHash: String? = if (bot) null else "hash-$heroId",
    ) = RunPlayerRow(heroId, device, name, classId, 1, bot, damage, healing, saves, codeHash)

    fun run(
        id: String,
        players: List<RunPlayerRow>,
        score: Int = 1_000,
        outcome: RunOutcome = RunOutcome.WON,
        difficulty: String = "normal",
        endedAt: Long = 1_000,
        event: String? = null,
        host: String = "HOST",
        table: String = "Table 1",
    ) = RunRecord.create(id, endedAt - 100, endedAt, host, table, event, difficulty, outcome, score, 4, players)

    fun side(heroId: String, name: String = heroId.uppercase(), device: String = "D-$heroId", classId: String = "mage") =
        ArenaSide(heroId, device, name, classId, 2)

    fun arena(
        match: String,
        me: ArenaSide,
        opponent: ArenaSide,
        outcome: ArenaResult,
        at: Long = 1_000,
        event: String? = null,
        bots: Boolean = false,
    ) = ArenaRecord(match, at, event, me, opponent, outcome, 100, 300, bots, "hash-${me.heroId}-$match")

    /** Both phones' records of one match: [winner] beat [loser] (or a draw). */
    fun both(match: String, winner: ArenaSide, loser: ArenaSide, at: Long = 1_000, draw: Boolean = false, event: String? = null) = listOf(
        arena(match, winner, loser, if (draw) ArenaResult.DRAW else ArenaResult.WIN, at, event),
        arena(match, loser, winner, if (draw) ArenaResult.DRAW else ArenaResult.LOSE, at, event),
    )
}
