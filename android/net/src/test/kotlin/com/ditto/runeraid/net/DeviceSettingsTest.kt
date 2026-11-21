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
    fun botModeIsRememberedUntilCleared() {
        val disk = MemoryStore()
        val bots = BotModeStore(disk)
        assertNull(bots.load())
        bots.save(TableClient.BotSettings(BotSkill.EXPERT, "cleric", null))
        assertEquals(TableClient.BotSettings(BotSkill.EXPERT, "cleric", null), BotModeStore(disk).load())
        bots.save(TableClient.BotSettings(BotSkill.GOOD, "mage", "FUPH"))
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
        BotModeStore(disk).save(TableClient.BotSettings(BotSkill.GOOD, "mage", "FUPH"))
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
}
