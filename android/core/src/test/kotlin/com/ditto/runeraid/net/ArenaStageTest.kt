package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The 16 arenas, the Arena's Message card lines and the screen split. Swift twin: `ArenaStageTests` in RRFormat (same vectors). */
class ArenaStageTest {
    @Test fun sixteenStagesInSpecOrder() {
        assertEquals(16, ArenaStage.ALL.size)
        assertEquals("colosseum", ArenaStage.ALL.first().id); assertEquals("pirate_deck", ArenaStage.ALL.last().id)
        assertEquals("Lava Bridge", ArenaStage.ALL[3].name); assertEquals("arena_lava_bridge", ArenaStage.ALL[3].wing)
    }
    @Test fun seedPicksModSixteen() {
        assertEquals("colosseum", ArenaStage.forSeed(0).id); assertEquals("lava_bridge", ArenaStage.forSeed(19).id)
        assertEquals("pirate_deck", ArenaStage.forSeed(-1).id); assertEquals(ArenaStage.forSeed(777_777), ArenaStage.forSeed(777_777))
    }
    @Test fun overrideWinsUnlessUnknown() {
        assertEquals("spider_nest", ArenaStage.pick(0, "spider_nest").id)
        assertEquals("colosseum", ArenaStage.pick(0, "nope").id); assertNull(ArenaStage.forOverride(null))
    }
    @Test fun countdownLineNamesTheArena() {
        assertEquals("Lava Bridge — 3", ArenaMessage.lines(ArenaMessagePhase.COUNTDOWN, ArenaStage.ALL[3], 3, "Mira", null).first())
    }
    @Test fun liveLineUsesHeroNameNeverSlot() {
        val l = ArenaMessage.lines(ArenaMessagePhase.LIVE, ArenaStage.ALL[0], 0, "Mira", null)
        assertEquals("Drag a card onto Mira", l.first()); assertTrue(l.none { Regex("\\bP\\d\\b").containsMatchIn(it) })
    }
    @Test fun splitSumsAndKeepsGauge() {
        for (h in listOf(600, 700, 880)) for (p in 1..2) for (f in listOf(1f, 1.3f)) for (t in listOf(false, true)) {
            val s = ArenaLayout.split(h, p, f, t)
            assertEquals(h, s.message + s.backdrop + s.actions + s.hand + s.party); assertEquals(0, s.actions)
            assertTrue(s.party >= p * ArenaLayout.GAUGE_DP + 60, "party too small at $h/$p/$f")
        }
    }
    /** Exact numbers, the same in the Swift twin: room to spare, the cover screen at 1.3, and a squeeze. */
    @Test fun splitVectors() {
        assertEquals(ArenaSplit(81, 271, 0, 128, 120), ArenaLayout.split(600, 1, 1.3f, tight = true))
        assertEquals(ArenaSplit(62, 426, 0, 152, 240), ArenaLayout.split(880, 2, 1f, tight = false))
        assertEquals(ArenaSplit(81, 15, 0, 128, 176), ArenaLayout.split(400, 2, 1.3f, tight = true))
        // The hand follows PlayerLayout.tight, not the height: the same 700 both ways.
        assertEquals(ArenaSplit(62, 366, 0, 152, 120), ArenaLayout.split(700, 1, 1f, tight = false))
        assertEquals(ArenaSplit(62, 390, 0, 128, 120), ArenaLayout.split(700, 1, 1f, tight = true))
    }
    private val stage = ArenaStage.ALL[0]
    @Test fun lobbyNoneYetOnlyWithNoOpenMatch() {
        assertEquals(listOf("OPEN MATCHES NEARBY", "None yet. Create one, or wait for someone nearby to."),
            ArenaMessage.lines(ArenaMessagePhase.LOBBY, stage, 0, null, null, openCount = 0))
        assertEquals(listOf("OPEN MATCHES NEARBY"), ArenaMessage.lines(ArenaMessagePhase.LOBBY, stage, 0, null, null, openCount = 2))
    }
    @Test fun waitingNamesTheMatch() {
        assertEquals(listOf("Match K7QX", "Waiting for an opponent to join…"),
            ArenaMessage.lines(ArenaMessagePhase.WAITING, stage, 0, null, null, matchId = "K7QX"))
        assertEquals(listOf("Waiting for an opponent to join…"), ArenaMessage.lines(ArenaMessagePhase.WAITING, stage, 0, null, null))
    }
    @Test fun resultCarriesDetail() {
        assertEquals(listOf("VICTORY", "You 120/200 HP · Mira 0/180 HP"),
            ArenaMessage.lines(ArenaMessagePhase.WON, stage, 0, "Mira", null, detail = "You 120/200 HP · Mira 0/180 HP"))
        assertEquals(listOf("DEFEAT"), ArenaMessage.lines(ArenaMessagePhase.LOST, stage, 0, "Mira", null))
        assertEquals(listOf("DRAW", "x"), ArenaMessage.lines(ArenaMessagePhase.DRAW, stage, 0, "Mira", null, detail = "x"))
    }
    @Test fun liveSelectedAsksForTheTap() {
        assertEquals(listOf("Now tap your opponent"), ArenaMessage.lines(ArenaMessagePhase.LIVE, stage, 0, "Mira", null, selected = true))
        assertEquals(listOf("Fireball hit Mira", "Now tap your opponent"),
            ArenaMessage.lines(ArenaMessagePhase.LIVE, stage, 0, "Mira", "Fireball hit Mira", selected = true))
    }
    @Test fun missingNameFallsBack() {
        assertEquals(listOf("Drag a card onto your opponent"), ArenaMessage.lines(ArenaMessagePhase.LIVE, stage, 0, null, null))
        assertEquals(listOf("Drag a card onto your opponent"), ArenaMessage.lines(ArenaMessagePhase.LIVE, stage, 0, "  ", null))
        assertEquals("Opponent: …", ArenaMessage.lines(ArenaMessagePhase.CONNECTING, stage, 0, null, null).first())
    }

    /** The lobby's line without Ditto. Swift twin: `ArenaOfflineTests` (same vectors). */
    @Test fun offlineLine() {
        assertEquals("The Arena needs Ditto, which didn't start on this phone.", ArenaOffline.line(null))
        assertEquals("The Arena needs Ditto, which didn't start on this phone: no license", ArenaOffline.line("no license"))
    }
}
