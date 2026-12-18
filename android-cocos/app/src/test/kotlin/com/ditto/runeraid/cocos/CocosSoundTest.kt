package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.*
import com.ditto.runeraid.net.MonsterView
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.sound.RaidMoment
import com.ditto.runeraid.sound.RaidSoundKind
import org.json.JSONObject
import kotlin.test.*

/** Game sound on the Cocos player (plan 3, Task 7): which music each page plays, and what reaches the native player. */
class CocosSoundTest {
    private class FakeSink(var ready: Boolean = true) : SoundSink {
        val calls = mutableListOf<String>()
        override fun settings(master: Int, music: Int, effects: Int, on: Boolean): Boolean {
            if (ready) calls += "settings $master $music $effects $on"
            return ready
        }
        override fun music(context: Int, wing: String?): Boolean {
            if (ready) calls += "music $context ${wing.orEmpty()}"
            return ready
        }
        override fun cue(id: String) { calls += "cue $id" }
        override fun otherAudio(playing: Boolean) { calls += "other $playing" }
        override fun log(on: Boolean) { calls += "log $on" }
    }

    private fun page(name: String) = JSONObject().put("page", name)

    @AfterTest fun reset() { CocosSound.resetForTest() }

    @Test fun musicChoiceFollowsThePage() {
        assertEquals(MusicChoice.MENU_TRACK, CocosMusic.choice(page("MENU"), null))
        assertEquals(MusicChoice(MusicChoice.RAID_WING, "crypt"),
            CocosMusic.choice(page("RAID_TABLE").put("phase", "fight").put("wing", "crypt"), null))
        // Room results keep the wing playing between rooms (Swift: inRoom while the run lasts); the run's end is the menu.
        assertEquals(MusicChoice(MusicChoice.RAID_WING, "crypt"),
            CocosMusic.choice(page("RAID_TABLE").put("phase", "results").put("wing", "crypt"), null))
        assertEquals(MusicChoice.MENU_TRACK, CocosMusic.choice(page("RAID_TABLE").put("phase", "end").put("wing", "crypt"), null))
        assertEquals(MusicChoice.MENU_TRACK, CocosMusic.choice(page("RAID_TABLE").put("phase", "lobby"), null))
        assertEquals(MusicChoice.MENU_TRACK, CocosMusic.choice(page("RAID"), null))
        assertEquals(MusicChoice(MusicChoice.ARENA, null), CocosMusic.choice(page("ARENA"), null))
        assertEquals(MusicChoice(MusicChoice.ARENA, null), CocosMusic.choice(JSONObject().put("id", "arena-x").put("phase", "LIVE"), null))
        assertEquals(MusicChoice(MusicChoice.TOURNEY_MATCH, null), CocosMusic.choice(JSONObject().put("tournament", true), null))
        assertEquals(MusicChoice(MusicChoice.TOURNEY_MATCH, null), CocosMusic.choice(JSONObject().put("id", "tournament"), null))
        assertEquals(MusicChoice(MusicChoice.TOURNEY_LOBBY, null), CocosMusic.choice(page("TOURNAMENT"), null))
        assertEquals(MusicChoice(MusicChoice.ARENA, null), CocosMusic.choice(page("SETTINGS"), page("ARENA")))
        assertEquals(MusicChoice.MENU_TRACK, CocosMusic.choice(page("SETTINGS"), null))
    }

    @Test fun contextNumbersMatchTheCHeader() {
        assertEquals(listOf(0, 1, 2, 3, 4, 5), listOf(MusicChoice.MENU, MusicChoice.RAID_WING, MusicChoice.ARENA,
            MusicChoice.TOURNEY_LOBBY, MusicChoice.TOURNEY_MATCH, MusicChoice.CHAMPION))
    }

    @Test fun repeatsAreNotSent() {
        val sink = FakeSink()
        CocosSound.sink = sink
        CocosSound.settings(SoundSettings())
        CocosSound.settings(SoundSettings())
        CocosSound.music(MusicChoice(MusicChoice.ARENA, null))
        CocosSound.music(MusicChoice(MusicChoice.ARENA, null))
        CocosSound.music(MusicChoice(MusicChoice.RAID_WING, "crypt"))
        assertEquals(listOf("settings 80 60 80 true", "music 2 ", "music 1 crypt"), sink.calls)
        assertTrue(CocosSound.stingAudible)
        CocosSound.settings(SoundSettings(on = false))
        assertFalse(CocosSound.stingAudible)
    }

    /** The app's runtime starts before the native library loads: what couldn't be delivered is sent again. */
    @Test fun undeliveredSettingsAndMusicAreSentAgain() {
        val sink = FakeSink(ready = false)
        CocosSound.sink = sink
        CocosSound.settings(SoundSettings(on = false))
        CocosSound.music(MusicChoice.MENU_TRACK)
        sink.ready = true
        CocosSound.settings(SoundSettings(on = false))
        CocosSound.music(MusicChoice.MENU_TRACK)
        assertEquals(listOf("settings 80 60 80 false", "music 0 "), sink.calls)
    }

    @Test fun raidSnapshotCarriesTheWing() {
        val hero = HeroView(0, "cleric", 1, 100, 100, 0, false, false, false)
        val slime = MonsterView(2, 301, 100, null, false, false, false)
        val s = TableUiState(phase = TablePhase.Connected(0), roomIndex = 0, roomWing = "crypt",
            raid = RaidView(listOf(slime), listOf(hero), emptyList(), 0, 100, emptyList(), 0, mySlot = 0))
        val json = JSONObject(CocosRaidScreen.build(s, null, Balance.default, null, 0L, reduced = false))
        assertEquals("fight", json.getString("phase"))
        assertEquals("crypt", json.getString("wing"))
        assertEquals(MusicChoice(MusicChoice.RAID_WING, "crypt"), CocosMusic.choice(json, null))
    }

    /** Plan 4: my hero's Raid moments ride every stage's snapshot as "sounds" (an empty array when there are none). */
    @Test fun raidSnapshotCarriesSounds() {
        val sounds = listOf(RaidSound(7, kind = 11, element = 0, weakness = false, atMs = 0L),
            RaidSound(8, kind = 1, element = 2, weakness = true, atMs = 0L))
        val results = RoomResultsBoard(0, "normal", "Crypt", 3, 0, 0, 0, 0, 0, 0, emptyList(), 0, 0, 0, false, 0L)
        val s = TableUiState(phase = TablePhase.Connected(0), roomIndex = 0, roomResults = results, sounds = sounds)
        val json = JSONObject(CocosRaidScreen.build(s, null, Balance.default, null, 0L, reduced = false))
        assertEquals("results", json.getString("phase"))
        val arr = json.getJSONArray("sounds")
        assertEquals(2, arr.length())
        val first = arr.getJSONObject(0)
        assertEquals(7, first.getInt("id")); assertEquals(11, first.getInt("kind"))
        assertEquals(0, first.getInt("element")); assertFalse(first.getBoolean("weakness"))
        val second = arr.getJSONObject(1)
        assertEquals(8, second.getInt("id")); assertEquals(1, second.getInt("kind"))
        assertEquals(2, second.getInt("element")); assertTrue(second.getBoolean("weakness"))
        for (stage in listOf(TableUiState(), TableUiState(phase = TablePhase.Connected(0), roomIndex = 0,
            raid = RaidView(emptyList(), listOf(HeroView(0, "cleric", 1, 100, 100, 0, false, false, false)), emptyList(), 0, 100,
                emptyList(), 0, mySlot = 0)), TableUiState(results = RaidResults(false, 1, 10)))) {
            val page = JSONObject(CocosRaidScreen.build(stage, null, Balance.default, null, 0L, reduced = false))
            assertEquals(0, page.getJSONArray("sounds").length(), "stage ${page.getString("phase")}")
        }
    }

    /** A sound older than 2 s (or stamped after now) is left out of the snapshot, as pops are by age. */
    @Test fun raidSnapshotDropsOldSounds() {
        val sounds = listOf(RaidSound(1, kind = 11, element = 0, weakness = false, atMs = 1_000L),
            RaidSound(2, kind = 9, element = 0, weakness = false, atMs = 3_000L),
            RaidSound(3, kind = 1, element = 2, weakness = false, atMs = 3_500L),
            RaidSound(4, kind = 6, element = 0, weakness = false, atMs = 3_600L))
        val s = TableUiState(sounds = sounds)
        val arr = JSONObject(CocosRaidScreen.build(s, null, Balance.default, null, 3_500L, reduced = false)).getJSONArray("sounds")
        assertEquals(listOf(2, 3), (0 until arr.length()).map { arr.getJSONObject(it).getInt("id") })
    }

    /**
     * Task 11: the Cocos page plays every id above its high-water mark, kept across stages, so ids must only grow for
     * the life of the process: through a room, the lobby's clear and the next room. Fed through TableClient's pure step.
     */
    @Test fun soundIdsOnlyGrowAcrossRooms() {
        val log = RaidSoundLog()
        var s = TableUiState()
        s = log.appendSounds(s, listOf(RaidMoment(RaidSoundKind.RUN_START), RaidMoment(RaidSoundKind.CAST_HIT, 2, true)), 1_000L)
        s = log.appendSounds(s, emptyList(), 1_100L)
        s = log.appendSounds(s, listOf(RaidMoment(RaidSoundKind.ROOM_CLEARED)), 1_200L)
        val room1 = s.sounds.map { it.id }
        assertEquals(listOf(1, 2, 3), room1)
        assertEquals(listOf(RaidSoundKind.RUN_START, RaidSoundKind.CAST_HIT, RaidSoundKind.ROOM_CLEARED), s.sounds.map { it.kind })
        assertTrue(s.sounds[1].weakness); assertEquals(2, s.sounds[1].element)
        // The lobby (or leave) empties the list; the counter keeps going.
        s = s.copy(sounds = emptyList())
        s = log.appendSounds(s, listOf(RaidMoment(RaidSoundKind.RUN_START)), 5_000L)
        // 2 s later the first of room 2 is pruned as the next arrives.
        s = log.appendSounds(s, listOf(RaidMoment(RaidSoundKind.HIT_ON_ME)), 7_100L)
        val room2 = s.sounds.map { it.id }
        assertEquals(listOf(5), room2)
        assertTrue(room2.all { id -> room1.all { it < id } })
        assertEquals(7_100L, s.sounds.single().atMs)
    }

    @Test fun soundSectionActions() {
        val rows = CocosSoundSection.rows(SoundSettings())
        val actions = rows.flatMap { r -> r.cells.map { it.action } }.filter { it.isNotEmpty() }
        assertEquals(listOf("sound/on", "sound/off", "sound/master/down", "sound/master/up", "sound/music/down",
            "sound/music/up", "sound/effects/down", "sound/effects/up"), actions)
        assertEquals(listOf("MASTER · 80%", "MUSIC · 60%", "EFFECTS · 80%"),
            rows.filter { it.style == "label" }.map { it.cells.single().text })
        assertEquals(SoundText.FOOTER, rows.last().cells.single().text)
        assertTrue(rows.first().cells.first().selected, "ON is picked")
        // A tap is the touched field and its value stepped from the settings shown (saved per field by the store).
        assertEquals(SoundChange.Slider(SoundSlider.MUSIC, 50), CocosSoundSection.apply("sound/music/down", SoundSettings()))
        assertEquals(SoundChange.Slider(SoundSlider.MUSIC, 20), CocosSoundSection.apply("sound/music/up", SoundSettings(music = 10)))
        assertEquals(SoundChange.On(false), CocosSoundSection.apply("sound/off", SoundSettings()))
        assertEquals(SoundChange.Slider(SoundSlider.MASTER, 100), CocosSoundSection.apply("sound/master/up", SoundSettings(master = 100)))
        assertNull(CocosSoundSection.apply("effects/FULL", SoundSettings()))
    }

    /** A tap on a monster or hero that casts the selected card clicks like a drag cast (the drop's click is C++'s). */
    @Test fun raidTapCastPlaysTheCastCue() {
        val card = Balance.default.card("firebolt")
        assertEquals("ui.card.cast", CocosRaidSound.after(RaidPlay.Cast(card, monster = 2), viaDrop = false))
        assertNull(CocosRaidSound.after(RaidPlay.Cast(card, monster = 2), viaDrop = true))
        assertNull(CocosRaidSound.after(RaidPlay.Potion(601, 0), viaDrop = false))
        assertNull(CocosRaidSound.after(null, viaDrop = false))
    }
}
