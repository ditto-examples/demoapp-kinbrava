package com.ditto.runeraid.net

import com.ditto.runeraid.bot.BotSkill
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * System Configuration: settings survive relaunch, launch switches win for one launch without being saved,
 * and CLEAR PLAYERS FROM DEVICE removes only the players. Twin of RRFormat's `DeviceSettingsTests`.
 */
class DeviceSettingsTest {
    @Test fun oldRosterSurvivesAddingAllFourNewClassesAndRelaunch() {
        val disk = MemoryStore()
        disk.putString("characters", """[{"id":"v8","name":"Mira","classId":"cleric","portraitId":24}]""")
        disk.putString("selectedCharacter", "v8")
        disk.putString("claimCodes", "preserved")
        val roster = CharacterRoster(disk)
        val original = HeroCharacter("v8", "Mira", "cleric", 24)
        assertEquals(original, roster.state.value.selected)
        val added = listOf("druid", "warlock", "ranger", "monk").mapIndexed { i, id ->
            HeroCharacter("new-$i", "Player$i", id, 25 + i).also(roster::save)
        }
        val loaded = CharacterRoster(disk)
        assertEquals(listOf(original) + added, loaded.state.value.characters)
        assertEquals(added.last(), loaded.state.value.selected)
        loaded.select(original.id)
        assertEquals(original, CharacterRoster(disk).state.value.selected)
        assertEquals("preserved", disk.getString("claimCodes"))
    }

    private class MemoryStore : KeyValueStore {
        val map = mutableMapOf<String, String?>()
        override fun getString(key: String) = map[key]
        override fun putString(key: String, value: String?) { map[key] = value }
        override fun remove(keys: Collection<String>) { keys.forEach { map.remove(it) } }
    }

    @Test
    fun settingsSurviveRelaunch() {
        val disk = MemoryStore()
        val first = PhoneSettingsStore(disk)
        assertEquals(PhoneSettings(), first.effective.value, "off by default")
        first.update { it.copy(event = EventSettings(enabled = true, name = "DevCon")) }
        assertEquals("DevCon", PhoneSettingsStore(disk).effective.value.event.eventName)
    }

    @Test
    fun theEventSwitchWinsWithoutBeingSaved() {
        val disk = MemoryStore()
        PhoneSettingsStore(disk).update { it.copy(event = EventSettings(enabled = false, name = "Saved")) }
        val switched = PhoneSettingsStore(disk, launchEvent = "  Expo ")
        assertEquals("Expo", switched.effective.value.event.eventName, "the switch wins for this launch")
        assertNull(switched.saved.event.eventName, "and isn't saved")
        assertNull(PhoneSettingsStore(disk).effective.value.event.eventName, "next launch: the saved setting")
        assertEquals("Saved", PhoneSettingsStore(disk).effective.value.event.name)
    }

    @Test
    fun theEffectsChoiceIsSavedAndAutoByDefault() {
        val disk = MemoryStore()
        assertEquals(EffectsChoice.AUTO, PhoneSettingsStore(disk).effective.value.effects, "Auto (follows Game Mode) by default")
        PhoneSettingsStore(disk).update { it.copy(effects = EffectsChoice.REDUCED) }
        assertEquals(EffectsChoice.REDUCED, PhoneSettingsStore(disk).effective.value.effects)
        disk.putString(PhoneSettingsStore.EFFECTS, "SPARKLY")
        assertEquals(EffectsChoice.AUTO, PhoneSettingsStore(disk).effective.value.effects, "an unknown value reads as Auto")
    }

    @Test
    fun theEffectsSwitchWinsWithoutBeingSaved() {
        val disk = MemoryStore()
        PhoneSettingsStore(disk).update { it.copy(effects = EffectsChoice.FULL) }
        val switched = PhoneSettingsStore(disk)
        switched.launchOverride { it.copy(effects = EffectsChoice.REDUCED) }
        assertEquals(EffectsChoice.REDUCED, switched.effective.value.effects, "the switch wins for this launch")
        assertEquals(EffectsChoice.FULL, switched.saved.effects, "and isn't saved")
        // An event switch on the same launch keeps the effects switch (one store, both overrides).
        switched.launchOverride { it.copy(event = it.event.copy(enabled = true, name = "Expo")) }
        assertEquals(EffectsChoice.REDUCED, switched.effective.value.effects)
        assertEquals("Expo", switched.effective.value.event.eventName)
        assertEquals(EffectsChoice.FULL, PhoneSettingsStore(disk).effective.value.effects, "next launch: the saved choice")
        assertEquals(EffectsChoice.AUTO, EffectsChoice.fromArg("auto"))
        assertEquals(EffectsChoice.FULL, EffectsChoice.fromArg("FULL"))
        assertEquals(EffectsChoice.REDUCED, EffectsChoice.fromArg("reduced"))
        assertNull(EffectsChoice.fromArg("max"))
        assertNull(EffectsChoice.fromArg(null))
    }

    @Test
    fun aTapEqualToTheLaunchSwitchIsStillSaved() {
        // Saved Auto, launched with `--es effects full`, the player taps FULL: it must be saved for the next launch.
        val disk = MemoryStore()
        val store = PhoneSettingsStore(disk)
        store.launchOverride { it.copy(effects = EffectsChoice.FULL) }
        store.setEffects(EffectsChoice.FULL)
        assertEquals(EffectsChoice.FULL, store.saved.effects)
        assertEquals(EffectsChoice.FULL, PhoneSettingsStore(disk).effective.value.effects, "next launch: the tapped choice")
    }

    @Test
    fun aTapOnTheSavedChoiceEndsTheLaunchSwitch() {
        // Saved Auto, launched with `--es effects reduced`, the player taps AUTO: Auto applies now.
        val disk = MemoryStore()
        val store = PhoneSettingsStore(disk)
        store.launchOverride { it.copy(effects = EffectsChoice.REDUCED) }
        store.setEffects(EffectsChoice.AUTO)
        assertEquals(EffectsChoice.AUTO, store.effective.value.effects)
        assertEquals(EffectsChoice.AUTO, store.saved.effects)
    }

    @Test
    fun aTapOnTheCurrentChoiceWritesNothing() {
        val writes = mutableListOf<String>()
        val disk = object : KeyValueStore {
            val map = mutableMapOf<String, String?>()
            override fun getString(key: String) = map[key]
            override fun putString(key: String, value: String?) { writes += key; map[key] = value }
            override fun remove(keys: Collection<String>) { keys.forEach { map.remove(it) } }
        }
        PhoneSettingsStore(disk).setEffects(EffectsChoice.AUTO)
        assertEquals(emptyList(), writes)
    }

    @Test
    fun botModeIsRememberedUntilCleared() {
        val disk = MemoryStore()
        val bots = BotModeStore(disk)
        assertNull(bots.load())
        bots.save(BotSettings(BotSkill.EXPERT, "cleric", null))
        assertEquals(BotSettings(BotSkill.EXPERT, "cleric", null), BotModeStore(disk).load())
        bots.save(BotSettings(BotSkill.GOOD, "mage", "FUPH"))
        assertEquals("FUPH", BotModeStore(disk).load()?.joinCode)
        bots.clear()
        assertNull(BotModeStore(disk).load())
    }

    @Test
    fun eventLabels() {
        val e = EventSettings(enabled = false, name = "DevCon", tableLabel = "Table 4")
        assertNull(e.eventName)
        assertEquals("Table 4", e.copy(enabled = true).table)
        assertNull(e.copy(enabled = true, name = "  ").eventName)
        assertEquals(EventSettings.MAX_LENGTH, e.copy(enabled = true, name = "x".repeat(40)).eventName?.length)
        assertEquals("Table 4 · DevCon", TableEventLabel.text("Table 4", "DevCon"))
        assertEquals("DevCon", TableEventLabel.text(null, "DevCon"))
        assertNull(TableEventLabel.text(" ", null))
    }

    @Test
    fun clearPlayersKeepsNetworkAndEventSettings() {
        val disk = MemoryStore()
        disk.putString("characters", "[{}]")
        disk.putString("selectedCharacter", "hero-1")
        BotModeStore(disk).save(BotSettings(BotSkill.GOOD, "mage", "FUPH"))
        disk.putString(ClaimCodeHistory.KEY, "RR-7KQ4-2M")
        disk.putString("transports", "101")
        disk.putString("deviceCode", "ABCD")
        disk.putString("playerId", "0a0b")
        disk.putString("lastJoinCode", "FUPH")
        PhoneSettingsStore(disk).update { it.copy(event = EventSettings(enabled = true, name = "DevCon")) }
        assertEquals(listOf("RR-7KQ4-2M"), ClaimCodeHistory.codes(disk))

        PlayerReset.clearSaved(disk)

        PlayerReset.playerKeys.forEach { assertFalse(it in disk.map, "$it is gone") }
        assertNull(BotModeStore(disk).load(), "bot mode off")
        assertTrue(ClaimCodeHistory.codes(disk).isEmpty())
        assertEquals("101", disk.getString("transports"), "network settings stay")
        assertEquals("ABCD", disk.getString("deviceCode"))
        // A fresh player id, so the next person can't sit back down in the last person's seat (the host keys seats by it).
        val newId = disk.getString(PlayerReset.PLAYER_ID_KEY)
        assertTrue(newId != null && newId != "0a0b" && newId.length == 32)
        assertNull(disk.getString("lastJoinCode"), "no remembered table to rejoin")
        assertEquals("DevCon", PhoneSettingsStore(disk).effective.value.event.eventName, "event settings stay")
    }

    /** GRAPHICS words: the same as Swift's `EffectsChoice.hint` / `footer` (RRFormat `graphicsWordsMatchAndroid`). */
    @Test
    fun graphicsWordsMatchApple() {
        assertEquals(listOf("fits the device", "every effect", "fewer effects"), EffectsChoice.entries.map { it.hint })
        assertEquals("Reduced effects keep every number and warning visible.", EffectsChoice.FOOTER)
        assertEquals(listOf("AUTO", "FULL", "REDUCED"), EffectsChoice.entries.map { it.name })
    }

    // ── SOUND (game sound plan 3, Task 3). Swift twin: the same vectors in DeviceSettingsTests. ──

    @Test
    fun soundDefaultsAreOn80_60_80() {
        val s = SoundSettings()
        assertTrue(s.on)
        assertEquals(listOf(80, 60, 80), listOf(s.master, s.music, s.effects))
        assertEquals(s, PhoneSettings().sound)
        assertEquals(s, PhoneSettingsStore(MemoryStore()).effective.value.sound)
    }

    @Test
    fun stepsAreTensClamped() {
        var s = SoundSettings()
        s = s.stepped(SoundSlider.MASTER, 10)
        assertEquals(90, s.master)
        s = s.stepped(SoundSlider.MASTER, 10)
        assertEquals(100, s.master)
        s = s.stepped(SoundSlider.MASTER, 10)
        assertEquals(100, s.master)
        assertEquals(0, SoundSettings(music = 0).stepped(SoundSlider.MUSIC, -10).music)
        assertEquals(70, SoundSettings().stepped(SoundSlider.EFFECTS, -10).effects)
    }

    @Test
    fun switchesWinWithoutBeingSaved() {
        val lines = mutableListOf<String>()
        val switched = SoundSettings().withSwitches(sound = "OFF", music = 0, sfx = 30) { lines += it }
        assertFalse(switched.on)
        assertEquals(listOf(80, 0, 30), listOf(switched.master, switched.music, switched.effects))
        assertTrue(lines.isEmpty())
        val disk = MemoryStore()
        val store = PhoneSettingsStore(disk)
        store.launchOverride { it.copy(sound = it.sound.withSwitches("OFF", 0, 30) {}) }
        assertEquals(switched, store.effective.value.sound)
        assertEquals(SoundSettings(), store.saved.sound, "and isn't saved")
        assertEquals(SoundSettings(), PhoneSettingsStore(disk).effective.value.sound)
    }

    @Test
    fun badSwitchesAreLoggedAndIgnored() {
        val lines = mutableListOf<String>()
        val s = SoundSettings().withSwitches(sound = "loud", music = 150, sfx = -5) { lines += it }
        assertEquals(SoundSettings(), s)
        assertEquals(3, lines.size)
        assertTrue("sound switch ignored: --ei music 150" in lines)
        assertTrue("sound switch ignored: --ei sfx -5" in lines)
        assertTrue("sound switch ignored: --es sound loud" in lines)
    }

    @Test
    fun oldSettingsLoadSoundDefaults() {
        val old = MemoryStore()
        old.putString(PhoneSettingsStore.EFFECTS, "FULL")
        assertEquals(SoundSettings(), PhoneSettingsStore(old).effective.value.sound)
        assertEquals(EffectsChoice.FULL, PhoneSettingsStore(old).effective.value.effects)
        val corrupt = MemoryStore()
        corrupt.putString(PhoneSettingsStore.SOUND_MASTER, "abc")
        corrupt.putString(PhoneSettingsStore.SOUND_MUSIC, "40")
        corrupt.putString(PhoneSettingsStore.SOUND_EFFECTS, "900")
        corrupt.putString(PhoneSettingsStore.SOUND_ON, "maybe")
        assertEquals(SoundSettings(music = 40), PhoneSettingsStore(corrupt).effective.value.sound)
    }

    /** Stings follow Master × Music: YOU'RE UP falls back to the ringtone unless the sting will be heard. */
    @Test
    fun stingAudibleNeedsSoundMasterAndMusic() {
        assertTrue(SoundSettings().stingAudible)
        assertFalse(SoundSettings(on = false).stingAudible)
        assertFalse(SoundSettings(master = 0).stingAudible)
        assertFalse(SoundSettings(music = 0).stingAudible)
        assertTrue(SoundSettings(effects = 0).stingAudible)
    }

    @Test
    fun soundTextWords() {
        assertEquals("SOUND", SoundText.SECTION)
        assertEquals("ON", SoundText.ON)
        assertEquals("OFF", SoundText.OFF)
        assertEquals("MASTER", SoundText.MASTER)
        assertEquals("MUSIC", SoundText.MUSIC)
        assertEquals("EFFECTS", SoundText.EFFECTS)
        assertEquals("Plays along with your own music and follows the device volume.", SoundText.FOOTER)
        assertEquals("MUSIC · 60%", SoundText.row("MUSIC", 60))
    }

    @Test
    fun setSoundIsSavedLikeSetEffects() {
        val disk = MemoryStore()
        val store = PhoneSettingsStore(disk)
        store.setSound(SoundChange.Slider(SoundSlider.MUSIC, 50))
        assertEquals(50, PhoneSettingsStore(disk).effective.value.sound.music)
        val switched = PhoneSettingsStore(disk)
        switched.launchOverride { it.copy(sound = it.sound.copy(on = false)) }
        switched.setSound(SoundChange.On(true))
        assertTrue(switched.effective.value.sound.on, "a tap equal to the saved value still applies over a launch switch")
        assertEquals("1", disk.getString(PhoneSettingsStore.SOUND_ON))
    }

    // A SOUND press over launch switches, per field (Task 14b, ruling R15; as MonoGame `ChangeSound`): the touched field
    // steps from the value shown (effective) and goes to both; every other field keeps its saved value on disk and its
    // switched value this launch. Swift twin: the same vectors in DeviceSettingsTests.

    private fun switchedStore(disk: MemoryStore, sound: String? = null, music: Int? = null): PhoneSettingsStore {
        val store = PhoneSettingsStore(disk)
        store.launchOverride { it.copy(sound = it.sound.withSwitches(sound, music, null) {}) }
        return store
    }

    @Test
    fun masterPressNeverSavesTheMusicSwitch() {
        val disk = MemoryStore()
        val store = switchedStore(disk, music = 10)
        assertEquals(listOf(60, 10), listOf(store.saved.sound.music, store.effective.value.sound.music))
        store.setSound(store.effective.value.sound.steppedChange(SoundSlider.MASTER, -10))
        assertEquals(listOf(70, 60), listOf(store.saved.sound.master, store.saved.sound.music))
        assertEquals(listOf(70, 10), listOf(store.effective.value.sound.master, store.effective.value.sound.music))
        assertEquals(60, PhoneSettingsStore(disk).effective.value.sound.music, "relaunched without the switch: the saved music")
    }

    @Test
    fun musicPressStepsFromTheSwitchedValue() {
        val store = switchedStore(MemoryStore(), music = 10)
        store.setSound(store.effective.value.sound.steppedChange(SoundSlider.MUSIC, 10))
        assertEquals(listOf(20, 20), listOf(store.effective.value.sound.music, store.saved.sound.music))
    }

    @Test
    fun musicPressNeverSavesTheSoundOffSwitch() {
        val store = switchedStore(MemoryStore(), sound = "off")
        store.setSound(store.effective.value.sound.steppedChange(SoundSlider.MUSIC, 10))
        assertTrue(store.saved.sound.on)
        assertFalse(store.effective.value.sound.on)
        assertEquals(listOf(70, 70), listOf(store.saved.sound.music, store.effective.value.sound.music))
    }

    @Test
    fun soundOnPressOverTheOffSwitch() {
        val store = switchedStore(MemoryStore(), sound = "off")
        store.setSound(SoundChange.On(true))
        assertTrue(store.effective.value.sound.on)
        assertTrue(store.saved.sound.on)
    }
}
