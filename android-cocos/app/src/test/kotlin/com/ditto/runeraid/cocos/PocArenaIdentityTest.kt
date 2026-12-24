package com.ditto.runeraid.cocos

import android.content.SharedPreferences
import com.ditto.runeraid.rules.Balance
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PocArenaIdentityTest {
    private val balance = Balance.default

    @Test
    fun sanitizesHeroNamesIncludingEmojiAndNormalizesClassPortraitAndEvent() {
        assertEquals("Aria 🧪", PocArenaIdentity.sanitizeHeroName("  Aria 🧪  "))
        assertEquals("Élodie", PocArenaIdentity.sanitizeHeroName("Élodie"))
        assertNull(PocArenaIdentity.sanitizeHeroName("   "))
        assertEquals("mage", PocArenaIdentity.normalizeClassId(" MAGE ", balance))
        assertNull(PocArenaIdentity.normalizeClassId("necromancer", balance))
        assertEquals(12, PocArenaIdentity.normalizePortraitId(12))
        assertNull(PocArenaIdentity.normalizePortraitId(0))
        assertEquals(28, PocArenaIdentity.normalizePortraitId(28))
        assertNull(PocArenaIdentity.normalizePortraitId(29))
        assertEquals("Table 4", PocArenaIdentity.normalizeEventName("  Table 4  "))
        assertNull(PocArenaIdentity.normalizeEventName("   "))
    }

    @Test
    fun overridesKeepImmutableIdsAndOnlyClearEventWhenExplicitlySet() {
        val base = PocArenaIdentity(
            playerId = "0123456789abcdef0123456789abcdef",
            heroId = "hero-1",
            deviceCode = "ABCD",
            heroName = "Aria",
            classId = "rogue",
            portraitId = 3,
            eventName = "Booth A",
            botMode = false,
        )

        val keptEvent = base.withOverrides(
            heroName = "Lyra 🧪",
            classId = "cleric",
            portraitId = 9,
            eventName = null,
            eventOverrideSet = false,
            botMode = true,
            balance = balance,
        )
        assertEquals(base.playerId, keptEvent.playerId)
        assertEquals(base.heroId, keptEvent.heroId)
        assertEquals(base.deviceCode, keptEvent.deviceCode)
        assertEquals("Lyra 🧪", keptEvent.heroName)
        assertEquals("cleric", keptEvent.classId)
        assertEquals(9, keptEvent.portraitId)
        assertEquals("Booth A", keptEvent.eventName)
        assertTrue(keptEvent.botMode)

        val clearedEvent = keptEvent.withOverrides(
            eventName = "",
            eventOverrideSet = true,
            botMode = false,
            balance = balance,
        )
        assertNull(clearedEvent.eventName)
        assertEquals(false, clearedEvent.botMode)
    }

    @Test
    fun loadAndSavePersistHeroEventAndBotStateWhilePreservingImmutableIds() {
        val prefs = fakePrefs()
        val initial = PocArenaIdentity.load(prefs, balance)
        assertEquals(32, initial.playerId.length)
        assertTrue(initial.heroId.isNotBlank())
        assertEquals(4, initial.deviceCode.length)
        assertEquals(PocArenaIdentity.DEFAULT_HERO_NAME, initial.heroName)

        val saved = PocArenaIdentity.save(
            prefs,
            initial.copy(
                playerId = "ffffffffffffffffffffffffffffffff",
                heroId = "tampered-hero",
                deviceCode = "ZZZZ",
                heroName = "Mira ✨",
                classId = "mage",
                portraitId = 7,
                eventName = "C++ Lab",
                botMode = true,
            ),
            balance,
        )

        assertEquals(initial.playerId, saved.playerId)
        assertEquals(initial.heroId, saved.heroId)
        assertEquals(initial.deviceCode, saved.deviceCode)
        assertNotEquals("tampered-hero", saved.heroId)

        val reloaded = PocArenaIdentity.load(prefs, balance)
        assertEquals(saved, reloaded)
        assertEquals("Mira ✨", reloaded.heroName)
        assertEquals("mage", reloaded.classId)
        assertEquals(7, reloaded.portraitId)
        assertEquals("C++ Lab", reloaded.eventName)
        assertTrue(reloaded.botMode)
    }

    private fun fakePrefs(): SharedPreferences {
        val store = HashMap<String, Any?>()

        fun editor(): SharedPreferences.Editor = Proxy.newProxyInstance(
            SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "putString" -> {
                    store[args[0] as String] = args[1]
                    proxy
                }
                "putInt" -> {
                    store[args[0] as String] = args[1]
                    proxy
                }
                "putBoolean" -> {
                    store[args[0] as String] = args[1]
                    proxy
                }
                "remove" -> {
                    store.remove(args[0] as String)
                    proxy
                }
                "clear" -> {
                    store.clear()
                    proxy
                }
                "commit" -> true
                "apply" -> Unit
                else -> error("Unsupported Editor method ${method.name}")
            }
        } as SharedPreferences.Editor

        return Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getString" -> (store[args[0] as String] as? String) ?: (args[1] as? String)
                "getInt" -> (store[args[0] as String] as? Int) ?: (args[1] as Int)
                "getBoolean" -> (store[args[0] as String] as? Boolean) ?: (args[1] as Boolean)
                "contains" -> store.containsKey(args[0] as String)
                "edit" -> editor()
                else -> error("Unsupported SharedPreferences method ${method.name}")
            }
        } as SharedPreferences
    }
}
