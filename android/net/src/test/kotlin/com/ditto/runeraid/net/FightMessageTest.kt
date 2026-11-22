package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertEquals

/** Fight message card rows and the player label fallback. Swift twin: `FightMessageTests` in RRFormat (same vectors). */
class FightMessageTest {
    private val w = FightMessageRow.WARNING
    private val h = FightMessageRow.HEAL_CATCH
    private val o = FightMessageRow.OTHER

    @Test
    fun allEightCombinations() {
        assertEquals(emptyList(), fightMessageRows(false, false, false))
        assertEquals(listOf(o), fightMessageRows(false, false, true))
        assertEquals(listOf(h), fightMessageRows(false, true, false))
        assertEquals(listOf(h, o), fightMessageRows(false, true, true))
        assertEquals(listOf(w), fightMessageRows(true, false, false))
        assertEquals(listOf(w, o), fightMessageRows(true, false, true))
        assertEquals(listOf(w, h), fightMessageRows(true, true, false))
        assertEquals(listOf(w, h), fightMessageRows(true, true, true))
    }

    @Test
    fun playerLabelFallsBack() {
        assertEquals("Mira", PlayerLabel.name("Mira", "Cleric"))
        assertEquals("Mira", PlayerLabel.name("  Mira ", "Cleric"))
        assertEquals("Cleric", PlayerLabel.name("", "Cleric"))
        assertEquals("Warrior", PlayerLabel.name(null, "Warrior"))
        assertEquals("Hero", PlayerLabel.name("  ", null))
        assertEquals("Hero", PlayerLabel.name(null, null))
        assertEquals("Hero", PlayerLabel.name(null, "  "))
    }

    @Test
    fun healLineNeverShowsZero() {
        assertEquals(null, HealLine.text(0, onYou = true, targetName = "Mira", quality = HealLine.Quality.NONE))
        assertEquals(null, HealLine.text(0, onYou = false, targetName = "Mira", quality = HealLine.Quality.PERFECT))
        assertEquals("Healed +36", HealLine.text(36, onYou = true, targetName = "Mira", quality = HealLine.Quality.NONE))
        assertEquals("Healed +1,200 · PERFECT", HealLine.text(1_200, onYou = true, targetName = "Mira", quality = HealLine.Quality.PERFECT))
        assertEquals("Your heal on Mira: +21 · missed", HealLine.text(21, onYou = false, targetName = "Mira", quality = HealLine.Quality.MISSED))
        assertEquals("Your heal on Gran: +21", HealLine.text(21, onYou = false, targetName = "Gran", quality = HealLine.Quality.CAUGHT))
    }

    @Test
    fun healCatchGrading() {
        val p = TableClient.PendingCatch(catchId = 1, fromSlot = 0, windowMs = 1_000, receivedAtMs = 10_000)
        assertEquals(0.6f, HealCatchGrade.progress(p, 10_600), 1e-6f)
        // Same vectors as the Swift twin.
        fun check(progress: Float, success: Boolean, accuracy: Float) {
            val (s, a) = HealCatchGrade.answer(progress)
            assertEquals(success, s, "success at $progress")
            assertEquals(accuracy, a, 1e-5f, "accuracy at $progress")
        }
        check(0.6f, true, 1f)
        check(0.35f, true, 0.5f)
        check(0.1f, true, 0f)
        check(1f, false, 0f)
        check(1.2f, false, 0f)
    }
    @Test
    fun healCatchSweetSpotIsPinned() {
        assertEquals(0.6f, HealCatchGrade.SWEET)
    }

    /** Same vectors as the Swift twin (`treasureTakerLabel`). */
    @Test
    fun treasureTakerLabel() {
        assertEquals(null, TreasureLabel.taker(claimed = false, takerSlot = null, mySlot = 1, takerName = null, takerClass = null))
        assertEquals(null, TreasureLabel.taker(claimed = false, takerSlot = 2, mySlot = 1, takerName = "Mira", takerClass = "Cleric"))
        assertEquals("YOU", TreasureLabel.taker(claimed = true, takerSlot = 1, mySlot = 1, takerName = "Gran", takerClass = "Warrior"))
        assertEquals("Mira", TreasureLabel.taker(claimed = true, takerSlot = 2, mySlot = 1, takerName = "Mira", takerClass = "Cleric"))
        assertEquals("Cleric", TreasureLabel.taker(claimed = true, takerSlot = 2, mySlot = 1, takerName = " ", takerClass = "Cleric"))
        assertEquals("Mira", TreasureLabel.taker(claimed = true, takerSlot = 0, mySlot = null, takerName = "Mira", takerClass = null))
        assertEquals("TAKEN", TreasureLabel.taker(claimed = true, takerSlot = null, mySlot = 1, takerName = null, takerClass = null))
    }

    @Test
    fun treasureHeaderShowsTheBelt() {
        assertEquals("BELT 0/2 · TAP ONE · +50", TreasureLabel.header(beltCount = 0, beltSlots = 2))
        assertEquals("BELT 2/4 · TAP ONE · +50", TreasureLabel.header(beltCount = 2, beltSlots = 4))
        assertEquals("BELT 4/4 · FULL", TreasureLabel.header(beltCount = 4, beltSlots = 4))
        assertEquals("BELT 4/4 · FULL", TreasureLabel.header(beltCount = 5, beltSlots = 4))
        assertEquals(false, TreasureLabel.full(beltCount = 3, beltSlots = 4))
        assertEquals(true, TreasureLabel.full(beltCount = 4, beltSlots = 4))
    }
    /** Matches iOS (a tap, or a drag that ends ≥ 30 up): a sideways or downward drag doesn't catch. Slop 8, swipe 30. */
    @Test
    fun healCatchGestureIsATapOrASwipeUp() {
        fun c(maxMove: Float, dy: Float) = HealCatchGesture.catches(maxMovePx = maxMove, dyPx = dy, slopPx = 8f, swipePx = 30f)
        assertEquals(true, c(0f, 0f))       // a tap
        assertEquals(true, c(5f, -2f))      // a tap with a little jitter
        assertEquals(true, c(40f, -40f))    // a swipe up
        assertEquals(true, c(70f, -31f))    // up and sideways: up wins, as iOS's translation.height < -30
        assertEquals(false, c(60f, 0f))     // sideways
        assertEquals(false, c(40f, 40f))    // down
        assertEquals(false, c(25f, -25f))   // a short drag up (not a tap, not 30 up)
        assertEquals(false, c(50f, -30f))   // exactly 30 isn't past it
    }
}
