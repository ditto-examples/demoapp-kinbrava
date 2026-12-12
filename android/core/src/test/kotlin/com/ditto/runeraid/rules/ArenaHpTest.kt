package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals

/** The opponent card's HP before their first ArenaState. Swift twin: `ArenaViewTests.countdownOpponentHp`. */
class ArenaHpTest {
    private val b = Balance.default

    @Test fun eachClassItsArenaHp() {
        for (c in b.classes) assertEquals(c.arenaHp, ArenaRules.arenaHp(b, c.id))
        assertEquals(420, ArenaRules.arenaHp(b, "warrior"))
    }

    @Test fun anUnknownClassCountsAsTheFirst() {
        assertEquals(b.classes.first().arenaHp, ArenaRules.arenaHp(b, "bard"))
        assertEquals(b.classes.first().arenaHp, ArenaRules.arenaHp(b, ""))
    }
}
