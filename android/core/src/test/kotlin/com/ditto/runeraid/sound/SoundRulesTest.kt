package com.ditto.runeraid.sound

import com.ditto.runeraid.proto.CastOutcome
import com.ditto.runeraid.proto.HeroLife
import com.ditto.runeraid.proto.Phase
import com.ditto.runeraid.proto.RaidOutcome
import com.ditto.runeraid.proto.RoomKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The shared sound rules (cpp/sfx, rrsfx/Rules.h) reached through JNI (`NativeSfx` in librrrules). Task 5's vectors
 * (cpp/sfx/tests/RulesTests.cpp, Swift SoundRulesTests / DeviceSettingsTests), through Kotlin.
 */
class SoundRulesTest {
    @Test
    fun playerRaidFightPlaysTheWing() {
        assertEquals(SoundRules.MUSIC_RAID_WING, SoundRules.musicForPlayer(SoundRules.SCREEN_RAID, raidFighting = true, tourneyMatch = false))
        assertEquals(SoundRules.MUSIC_MENU, SoundRules.musicForPlayer(SoundRules.SCREEN_RAID, raidFighting = false, tourneyMatch = false))
    }

    @Test
    fun playerRows() {
        assertEquals(SoundRules.MUSIC_MENU, SoundRules.musicForPlayer(SoundRules.SCREEN_MENU, false, false))
        assertEquals(SoundRules.MUSIC_MENU, SoundRules.musicForPlayer(SoundRules.SCREEN_MENU, true, true))
        assertEquals(SoundRules.MUSIC_ARENA, SoundRules.musicForPlayer(SoundRules.SCREEN_ARENA, false, false))
        assertEquals(SoundRules.MUSIC_TOURNEY_LOBBY, SoundRules.musicForPlayer(SoundRules.SCREEN_TOURNAMENT, false, false))
        assertEquals(SoundRules.MUSIC_TOURNEY_MATCH, SoundRules.musicForPlayer(SoundRules.SCREEN_TOURNAMENT, false, true))
        assertEquals(SoundRules.MUSIC_MENU, SoundRules.musicForPlayer(9, true, true))
        assertEquals(SoundRules.MUSIC_MENU, SoundRules.musicForPlayer(-1, true, true))
    }

    @Test
    fun hostRows() {
        assertEquals(SoundRules.MUSIC_MENU, SoundRules.musicForHost(false, SoundRules.BOOTH_LOBBY, false))
        assertEquals(SoundRules.MUSIC_RAID_WING, SoundRules.musicForHost(false, SoundRules.BOOTH_LOBBY, true))
        assertEquals(SoundRules.MUSIC_TOURNEY_LOBBY, SoundRules.musicForHost(true, SoundRules.BOOTH_LOBBY, false))
        assertEquals(SoundRules.MUSIC_TOURNEY_MATCH, SoundRules.musicForHost(true, SoundRules.BOOTH_MATCH, false))
        assertEquals(SoundRules.MUSIC_CHAMPION, SoundRules.musicForHost(true, SoundRules.BOOTH_CHAMPION, false))
        assertEquals(SoundRules.MUSIC_CHAMPION, SoundRules.musicForHost(true, SoundRules.BOOTH_CHAMPION, true))
        assertEquals(SoundRules.MUSIC_MENU, SoundRules.musicForHost(true, 9, false))
    }

    /** The context numbers are the C header's RRSFX_MUSIC_* (CocosSound's MusicChoice sends them to the Director). */
    @Test
    fun musicContextNumbersMatchTheCHeader() {
        assertEquals(listOf(0, 1, 2, 3, 4, 5), listOf(SoundRules.MUSIC_MENU, SoundRules.MUSIC_RAID_WING, SoundRules.MUSIC_ARENA,
            SoundRules.MUSIC_TOURNEY_LOBBY, SoundRules.MUSIC_TOURNEY_MATCH, SoundRules.MUSIC_CHAMPION))
    }

    @Test
    fun arenaStings() {
        assertEquals("sting.victory", SoundRules.arenaSting(SoundRules.ARENA_WIN))
        assertEquals("sting.defeat", SoundRules.arenaSting(SoundRules.ARENA_LOSE))
        assertNull(SoundRules.arenaSting(SoundRules.ARENA_DRAW))
        assertNull(SoundRules.arenaSting(9))
    }

    @Test
    fun tourneyStingOncePerMatchThroughTheHandle() {
        val h = NativeSfx.stingsNew()
        try {
            assertEquals("sting.victory", NativeSfx.stingsNext(h, "t1", "r1m0", true))
            assertNull(NativeSfx.stingsNext(h, "t1", "r1m0", false))
            assertEquals("sting.defeat", NativeSfx.stingsNext(h, "t1", "r1m1", false))
            // The key is tournament + "/" + match.
            assertEquals("sting.victory", NativeSfx.stingsNext(h, "a/b", "c", true))
            assertNull(NativeSfx.stingsNext(h, "a", "b/c", true))
        } finally {
            NativeSfx.stingsFree(h)
        }
        assertNull(NativeSfx.stingsNext(0L, "t", "m", true), "a zero handle plays nothing")
        NativeSfx.stingsFree(0L)
    }

    @Test
    fun soundDefaultsAreOn80_60_80() {
        assertContentEquals(intArrayOf(80, 60, 80, 10), NativeSfx.defaults())
        assertEquals(listOf(80, 60, 80, 10),
            listOf(SoundRules.DEFAULT_MASTER, SoundRules.DEFAULT_MUSIC, SoundRules.DEFAULT_EFFECTS, SoundRules.SLIDER_STEP))
    }

    @Test
    fun stepsAreTensClamped() {
        assertEquals(90, NativeSfx.sliderStep(80, 10))
        assertEquals(100, NativeSfx.sliderStep(90, 10))
        assertEquals(100, NativeSfx.sliderStep(100, 10))
        assertEquals(0, NativeSfx.sliderStep(0, -10))
        assertEquals(70, NativeSfx.sliderStep(80, -10))
        assertEquals(100, NativeSfx.sliderStep(50, 1000))
        assertEquals(0, NativeSfx.sliderStep(50, -1000))
        assertEquals(100, NativeSfx.sliderStep(2_000_000_000, 2_000_000_000))
    }

    @Test
    fun pctValidIs0To100() {
        assertTrue(NativeSfx.pctValid(0) && NativeSfx.pctValid(100) && NativeSfx.pctValid(60))
        assertFalse(NativeSfx.pctValid(-1))
        assertFalse(NativeSfx.pctValid(101))
    }

    @Test
    fun switchValues() {
        for (on in listOf("on", "ON", " on ")) assertEquals(1, NativeSfx.parseOn(on), on)
        for (off in listOf("off", "OFF", "Off")) assertEquals(0, NativeSfx.parseOn(off), off)
        for (bad in listOf("loud", "", "onn", "1")) assertEquals(-1, NativeSfx.parseOn(bad), bad)
        assertEquals(listOf(0, 100, 30, 30), listOf("0", "100", "30", " 30 ").map(NativeSfx::parsePct))
        for (bad in listOf("150", "-1", "abc", "", "5x", "99999999999999999999", "3 0")) assertEquals(-1, NativeSfx.parsePct(bad), bad)
    }

    @Test
    fun switchEdgeCases() {
        assertEquals(5, NativeSfx.parsePct("+5"))
        for (bad in listOf("+", "-", "+-5", "-5")) assertEquals(-1, NativeSfx.parsePct(bad), bad)
        assertEquals(0, NativeSfx.parsePct("-0"))
        assertEquals(0, NativeSfx.parsePct("-00"))
        assertEquals(1, NativeSfx.parseOn("on\n"))
        assertEquals(0, NativeSfx.parseOn("\r\n off \u000B\u000C"))
        assertEquals(1, NativeSfx.parseOn("\tOn\t"))
        assertEquals(30, NativeSfx.parsePct("30\n"))
        assertEquals(7, NativeSfx.parsePct("\r\n7\r\n"))
    }

    @Test
    fun stingAudibleNeedsOnMasterAndMusic() {
        assertTrue(NativeSfx.stingAudible(true, 80, 60))
        assertFalse(NativeSfx.stingAudible(false, 80, 60))
        assertFalse(NativeSfx.stingAudible(true, 0, 60))
        assertFalse(NativeSfx.stingAudible(true, 80, 0))
    }

    @Test
    fun soundTextWords() {
        assertEquals(listOf("SOUND", "ON", "OFF", "MASTER", "MUSIC", "EFFECTS",
            "Plays along with your own music and follows the device volume."), (0..6).map(NativeSfx::word))
        assertEquals("", NativeSfx.word(42))
        assertEquals("MUSIC · 60%", NativeSfx.row("MUSIC", 60))
        assertEquals("MASTER · 80%", NativeSfx.row("MASTER", 80))
    }

    @Test
    fun elementAndHostTypeNumbers() {
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 0, 0),
            listOf("none", "physical", "fire", "ice", "holy", "poison", "", "lava").map(NativeSfx::elementFrom))
        assertEquals(0, NativeSfx.hostType("RoomStarted"))
        assertEquals(16, NativeSfx.hostType("RaidLost"))
        assertEquals(-1, NativeSfx.hostType("Splash"))
        assertEquals(-1, NativeSfx.hostType(""))
    }

    /** The phone detector takes proto enum numbers: pinned against the Wire enums (Swift and C# pin the same list). */
    @Test
    fun protoNumbersMatchTheWireEnums() {
        assertContentEquals(intArrayOf(
            CastOutcome.CAST_OUTCOME_OK.value, CastOutcome.CAST_OUTCOME_NO_POWER.value,
            Phase.PHASE_LOBBY.value, Phase.PHASE_ROOM.value, Phase.PHASE_DOORS.value, Phase.PHASE_BOSS.value, Phase.PHASE_RESULTS.value,
            RoomKind.ROOM_KIND_BOSS.value,
            RaidOutcome.RAID_OUTCOME_DEFEAT.value, RaidOutcome.RAID_OUTCOME_ENDED.value, RaidOutcome.RAID_OUTCOME_VICTORY.value,
            HeroLife.HERO_LIFE_UP.value, HeroLife.HERO_LIFE_UNCONSCIOUS.value, HeroLife.HERO_LIFE_DEAD.value,
        ), NativeSfx.protoNumbers())
    }

    /** Task 10 drives the vectors; here only the shape: flat [kind, element, weakness] triples, and a zero handle is silent. */
    @Test
    fun phoneDetectorThroughJni() {
        val h = NativeSfx.phoneNew()
        assertTrue(h != 0L)
        try {
            // A run's first room → RUN_START (15); the first State only primes; then ENRAGE (12), KNOCKED_OUT (14), MONSTER_DEATH (9).
            assertContentEquals(intArrayOf(), NativeSfx.phasePhone(h, 1, 0, 0, 0)) // LOBBY: room 0 is a start seen
            assertContentEquals(intArrayOf(15, 0, 0), NativeSfx.phasePhone(h, 2, 0, 1, 0))
            assertContentEquals(intArrayOf(), NativeSfx.phoneState(h, false, 1, intArrayOf(100, 100), 1000L))
            assertContentEquals(intArrayOf(12, 0, 0, 14, 0, 0, 9, 0, 0), NativeSfx.phoneState(h, true, 2, intArrayOf(0, 100), 1100L))
            assertContentEquals(intArrayOf(11, 0, 0), NativeSfx.phoneResults(h, 0))
            // Messages always play: Targeted → TARGETED (6); a CastResult kill → CAST_KILL (5) with the card's element.
            assertContentEquals(intArrayOf(6, 0, 0), NativeSfx.phoneTargeted(h))
            assertContentEquals(intArrayOf(5, 2, 0), NativeSfx.phoneCast(h, 1, 2, false, 30, 1, 2000L))
            assertContentEquals(intArrayOf(1, 3, 1), NativeSfx.phoneCast(h, 1, 3, true, 30, 0, 2100L))
            assertContentEquals(intArrayOf(4, 0, 0), NativeSfx.phoneCast(h, 2, 0, false, 0, 0, 2200L))
            assertContentEquals(intArrayOf(7, 0, 0), NativeSfx.phoneHurt(h, 5, false))
            assertContentEquals(intArrayOf(3, 0, 0), NativeSfx.phoneHurt(h, 5, true))
            assertContentEquals(intArrayOf(2, 0, 0), NativeSfx.phoneHealed(h, true, 10))
            assertContentEquals(intArrayOf(13, 0, 0), NativeSfx.phoneItem(h, true))
            NativeSfx.phoneReset(h)
            assertContentEquals(intArrayOf(), NativeSfx.phoneState(h, true, 1, intArrayOf(), 4000L), "primes again after a reset")
        } finally {
            NativeSfx.phoneFree(h)
        }
        // A zero handle (freed or never made) is silent, never a crash.
        assertContentEquals(intArrayOf(), NativeSfx.phoneTargeted(0L))
        assertContentEquals(intArrayOf(), NativeSfx.phoneCast(0L, 1, 2, false, 30, 1, 0L))
        assertContentEquals(intArrayOf(), NativeSfx.phoneHurt(0L, 5, false))
        assertContentEquals(intArrayOf(), NativeSfx.phoneHealed(0L, true, 5))
        assertContentEquals(intArrayOf(), NativeSfx.phoneItem(0L, true))
        assertContentEquals(intArrayOf(), NativeSfx.phasePhone(0L, 2, 0, 4, 0))
        assertContentEquals(intArrayOf(), NativeSfx.phoneResults(0L, 0))
        assertContentEquals(intArrayOf(), NativeSfx.phoneState(0L, true, 1, intArrayOf(0, 0), 0L))
        NativeSfx.phoneReset(0L)
        NativeSfx.phoneFree(0L)
    }
}
