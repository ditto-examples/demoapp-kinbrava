package com.ditto.runeraid.android

import com.ditto.runeraid.net.EffectsChoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The effects level (docs/superpowers/specs/2026-11-22-android-fight-performance-design.md, "Decided 1"): full effects only
 * in Game Mode PERFORMANCE; every other mode gets reduced effects; the saved choice (or the launch switch) wins over Auto.
 */
class EffectsTest {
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
        }
    }

    @Test
    fun gameManagerModesMap() {
        // GameManager.GAME_MODE_*: UNSUPPORTED 0, STANDARD 1, PERFORMANCE 2, BATTERY 3, CUSTOM 4 (API 34).
        assertEquals(GameModeKind.UNSUPPORTED, GameModeKind.fromGameManager(0))
        assertEquals(GameModeKind.STANDARD, GameModeKind.fromGameManager(1))
        assertEquals(GameModeKind.PERFORMANCE, GameModeKind.fromGameManager(2))
        assertEquals(GameModeKind.BATTERY, GameModeKind.fromGameManager(3))
        assertEquals(GameModeKind.STANDARD, GameModeKind.fromGameManager(4), "custom: the platform's own config, not ours")
        assertEquals(GameModeKind.UNSUPPORTED, GameModeKind.fromGameManager(99))
    }

    @Test
    fun loadingIsCountedSoOverlappingLoadsEndOnce() {
        val calls = mutableListOf<Boolean>()
        val count = LoadingCount { calls += it }
        count.begin() // the sheets
        count.begin() // the backdrop
        count.end()
        assertTrue(count.loading)
        count.end()
        assertFalse(count.loading)
        count.end() // an extra end never goes below zero
        count.begin()
        assertEquals(listOf(true, false, true), calls, "only the edges reach the platform")
    }
}
