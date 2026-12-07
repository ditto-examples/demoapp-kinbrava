package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EffectsCoreTest {
    @Test
    fun autoFollowsGameMode() {
        assertEquals(EffectsLevel.FULL, effectsLevel(GameModeKind.PERFORMANCE, EffectsChoice.AUTO))
        assertEquals(EffectsLevel.REDUCED, effectsLevel(GameModeKind.STANDARD, EffectsChoice.AUTO))
        assertEquals(EffectsLevel.REDUCED, effectsLevel(GameModeKind.BATTERY, EffectsChoice.AUTO))
        assertEquals(EffectsLevel.REDUCED, effectsLevel(GameModeKind.UNSUPPORTED, EffectsChoice.AUTO))
    }

    @Test
    fun aChoiceWinsOverEveryMode() {
        GameModeKind.entries.forEach { mode ->
            assertEquals(EffectsLevel.FULL, effectsLevel(mode, EffectsChoice.FULL), "FULL in $mode")
            assertEquals(EffectsLevel.REDUCED, effectsLevel(mode, EffectsChoice.REDUCED), "REDUCED in $mode")
            // "Remove animations" always reduces, as Reduce Motion does on Apple.
            for (choice in EffectsChoice.entries)
                assertEquals(EffectsLevel.REDUCED, effectsLevel(mode, choice, animationsOff = true), "animations off, $choice in $mode")
        }
    }

    @Test
    fun gameManagerModesMap() {
        assertEquals(GameModeKind.UNSUPPORTED, GameModeKind.fromGameManager(0))
        assertEquals(GameModeKind.STANDARD, GameModeKind.fromGameManager(1))
        assertEquals(GameModeKind.PERFORMANCE, GameModeKind.fromGameManager(2))
        assertEquals(GameModeKind.BATTERY, GameModeKind.fromGameManager(3))
        assertEquals(GameModeKind.STANDARD, GameModeKind.fromGameManager(4))
        assertEquals(GameModeKind.UNSUPPORTED, GameModeKind.fromGameManager(99))
    }

    @Test
    fun loadingIsCountedSoOverlappingLoadsEndOnce() {
        val calls = mutableListOf<Boolean>()
        val count = LoadingCount { calls += it }
        count.begin()
        count.begin()
        count.end()
        assertTrue(count.loading)
        count.end()
        assertFalse(count.loading)
        count.end()
        count.begin()
        assertEquals(listOf(true, false, true), calls)
    }
}
