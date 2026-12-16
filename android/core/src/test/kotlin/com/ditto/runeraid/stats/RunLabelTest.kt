package com.ditto.runeraid.stats

import com.ditto.runeraid.rules.RaidRoom
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * How a run record's difficulty reads on the boards and in lookups (Swift twin `Stats.RunLabel` in RRFormat, same
 * vectors in `StatsRecordsTests.swift`). Ditto Office runs carry their own label; every normal run reads as before.
 */
class RunLabelTest {
    @Test
    fun normalRunsReadAsBefore() {
        assertEquals(listOf("EASY", "NORMAL", "HARD"), listOf("easy", "normal", "hard").map(RunLabel::title))
        assertEquals(listOf("Easy", "Normal", "Hard"), listOf("easy", "normal", "hard").map(RunLabel::word))
    }

    @Test
    fun dittoOfficeRunsReadDittoOffice() {
        assertEquals("DITTO OFFICE", RunLabel.title(RaidRoom.DITTO_OFFICE))
        assertEquals("Ditto Office", RunLabel.word(RaidRoom.DITTO_OFFICE))
    }

    @Test
    fun oddStoredWordsStillRead() {
        assertEquals("", RunLabel.title(""))
        assertEquals("", RunLabel.word(""))
        assertEquals("SOME OTHER RUN", RunLabel.title("some_other_run"))
        assertEquals("Some Other Run", RunLabel.word("some_other_run"))
    }

    @Test
    fun theRoomHeaderNamesAHiddenRunInPlaceOfTheDifficulty() {
        assertEquals("DITTO OFFICE", RunLabel.header(RaidRoom.DITTO_OFFICE, "NORMAL"))
        assertEquals("DITTO OFFICE", RunLabel.header(RaidRoom.DITTO_OFFICE, null))
        assertEquals("HARD", RunLabel.header("", "HARD"))
        assertEquals(null, RunLabel.header("", null))
    }

    @Test
    fun aDittoOfficeBoardComesAfterTheDifficultiesAndLeavesThemUnchanged() {
        val a = F.row("a")
        val b = F.row("b", classId = "cleric")
        val normalOnly = listOf(
            F.run("r1", listOf(a, b), score = 1_200, endedAt = 10, difficulty = "hard"),
            F.run("r2", listOf(a, b), score = 900, endedAt = 20, difficulty = "easy"),
        )
        val withOffice = normalOnly + F.run("o1", listOf(a, b), score = 1_700, endedAt = 30, difficulty = RaidRoom.DITTO_OFFICE)
        val before = Leaderboard.topTeams(normalOnly, null)
        val after = Leaderboard.topTeams(withOffice, null)
        assertEquals(listOf("easy", "hard", RaidRoom.DITTO_OFFICE), after.map { it.difficulty })
        assertEquals(before, after.dropLast(1), "the normal boards don't change")
        assertEquals(listOf("EASY", "HARD", "DITTO OFFICE"), after.map { RunLabel.title(it.difficulty) })
    }
}
