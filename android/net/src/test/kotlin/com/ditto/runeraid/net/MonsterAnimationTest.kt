package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The animated monster description (installed by tools/art/install_art.py) and its player. Swift twin:
 * `MonsterAnimationTests` in apple/Packages/RRNet/Tests/RRFormatTests (same vectors).
 */
class MonsterAnimationTest {
    companion object {
        const val JSON = """{"monster": 362, "canvas": 256, "displayUnits": 220,
 "idle": {"sheet": "monster_362_idle.png", "columns": 3, "crop": [85, 5, 83, 247],
          "frames": [[0, 3250], [1, 83], [2, 84], [1, 83]]},
 "clips": [
  {"id": "karate_chop", "ability": 708, "sheet": "monster_362_karate_chop.png", "columns": 5, "frameCount": 25, "fps": 12,
   "crop": [78, 5, 104, 247], "mode": "warp", "start": 0, "hit": 6, "loopFrom": -1, "beats": []},
  {"id": "always_rock", "ability": 709, "sheet": "monster_362_always_rock.png", "columns": 5, "frameCount": 34, "fps": 12,
   "crop": [84, 3, 90, 249], "mode": "warp", "start": 0, "hit": 20, "loopFrom": -1, "beats": [0, 7, 12]},
  {"id": "executive_recovery", "ability": 711, "sheet": "monster_362_executive_recovery.png", "columns": 5, "frameCount": 25,
   "fps": 12, "crop": [59, 5, 140, 247], "mode": "loop", "start": 9, "hit": 17, "loopFrom": 10, "beats": [], "later": true}
 ], "unknownKey": 1}"""
        val anim = MonsterAnimation.parse(JSON)!!
        val chop = anim.clipFor(708)!!
        val rock = anim.clipFor(709)!!
        val heal = anim.clipFor(711)!!
    }

    @Test
    fun parsesTheDescription() {
        assertEquals(362, anim.monster)
        assertEquals(256, anim.canvas)
        assertEquals(220, anim.displayUnits)
        assertEquals("monster_362_idle.png", anim.idle.sheet)
        assertEquals(MonsterAnimation.Rect(85, 5, 83, 247), anim.idle.crop)
        assertEquals(3500, anim.idle.cycleMs)
        assertEquals(3, anim.clips.size)
        assertEquals("always_rock", rock.id)
        assertEquals(34, rock.frameCount)
        assertEquals(listOf(0, 7, 12), rock.beats)
        assertEquals(MonsterAnimation.Mode.LOOP, heal.mode)
        assertNull(anim.clipFor(0))
        assertNull(anim.clipFor(710)) // not in this sample: plays the idle
    }

    @Test
    fun aBrokenOrEmptyDescriptionIsNull() {
        assertNull(MonsterAnimation.parse("not json"))
        assertNull(MonsterAnimation.parse("{}"))
        assertNull(MonsterAnimation.parse("""{"monster": 1, "canvas": 256, "displayUnits": 220, "idle": {"sheet": "a", "columns": 1, "crop": [0,0,1,1], "frames": []}, "clips": []}"""))
    }

    @Test
    fun cellsAreLaidOutRowMajorFiveWide() {
        assertEquals(MonsterAnimation.Rect(0, 0, 104, 247), chop.cell(0))
        assertEquals(MonsterAnimation.Rect(104 * 4, 0, 104, 247), chop.cell(4))
        assertEquals(MonsterAnimation.Rect(104, 247 * 2, 104, 247), chop.cell(11))
        assertEquals(MonsterAnimation.Rect(83 * 2, 0, 83, 247), anim.idle.cell(2))
    }

    @Test
    fun idleBlinksOpenHalfClosedHalf() {
        val at = listOf(0L, 3249L, 3250L, 3332L, 3333L, 3416L, 3417L, 3499L, 3500L, 3500L * 7 + 3300L)
        assertEquals(listOf(0, 0, 1, 1, 2, 2, 1, 1, 0, 1), at.map { anim.idle.cellAt(it) })
    }

    @Test
    fun aWarpClipLandsItsHitFrameWhenTheWindupEnds() {
        assertEquals(0, chop.windupFrame(0, 2600, emptyList()))
        assertEquals(3, chop.windupFrame(1300, 2600, emptyList()))
        assertEquals(6, chop.windupFrame(2600, 2600, emptyList()))
        assertEquals(6, chop.windupFrame(9999, 2600, emptyList()))
        // Phase two's shorter wind-up still ends on the hit.
        assertEquals(6, chop.windupFrame(2500, 2500, emptyList()))
    }

    @Test
    fun alwaysRocksCountsStartOnTheirBeats() {
        val beats = listOf(0L, 1200L, 2400L) // AbilityCounts.beatStartsMs for 3.6 s
        assertEquals(listOf(0, 3, 7, 9, 12, 16, 20), listOf(0L, 600L, 1200L, 1800L, 2400L, 3000L, 3600L).map { rock.windupFrame(it, 3600, beats) })
        val phaseTwo = listOf(0L, 1020L, 2040L) // 3.06 s
        assertEquals(listOf(7, 12, 20), listOf(1020L, 2040L, 3060L).map { rock.windupFrame(it, 3060, phaseTwo) })
        // Beats that don't match the clip's: a straight stretch to the hit.
        assertEquals(10, rock.windupFrame(1800, 3600, listOf(0L, 1800L)))
    }

    @Test
    fun aLoopClipRepeatsItsLoopUntilItLands() {
        assertEquals(9, heal.windupFrame(0, 4500, emptyList()))
        assertEquals(17, heal.windupFrame(8 * 1000L / 12 + 1, 4500, emptyList()))
        assertEquals(10, heal.windupFrame(9 * 1000L / 12 + 1, 4500, emptyList()))
        assertEquals(13, heal.windupFrame(1000, 4500, emptyList())) // 9 + 12 = 21 -> 10 + (11 % 8)
    }

    @Test
    fun afterTheHitTheRestPlaysAtItsFrameRateThenEnds() {
        assertEquals(6, chop.releaseFrame(0))
        assertEquals(7, chop.releaseFrame(84))
        assertEquals(18, chop.releaseFrame(1000))
        assertEquals(24, chop.releaseFrame(1500))
        assertEquals(-1, chop.releaseFrame(1600))
        assertEquals(17, heal.releaseFrame(0))
        assertEquals(-1, heal.releaseFrame(700))
    }

    // The player: State observations in, one pose per frame out.

    private fun MonsterAnimator.pose(now: Long): Pair<Int, Int> = frameAt(now).let { MonsterAnimator.clipOf(it) to MonsterAnimator.cellOf(it) }

    @Test
    fun idleWithoutAnAbility() {
        val a = MonsterAnimator(anim)
        a.observe(ability = 0, msLeft = 0, windupMs = 0, frozen = false, beatStartsMs = emptyList(), atMs = 1000)
        assertEquals(-1 to 0, a.pose(1000))
        assertEquals(-1 to 2, a.pose(3350))
    }

    @Test
    fun aTelegraphPlaysItsClipAndTheLandingPlaysTheRestThenIdle() {
        val a = MonsterAnimator(anim)
        a.observe(708, msLeft = 2600, windupMs = 2600, frozen = false, beatStartsMs = emptyList(), atMs = 0)
        assertEquals(0 to 0, a.pose(0))
        assertEquals(0 to 3, a.pose(1300))
        assertEquals(0 to 6, a.pose(2700)) // due, no State yet: holds the hit
        // The State after the landing (ability 0) arrives 100 ms late: the rest runs from the landing time.
        a.observe(0, 0, 0, false, emptyList(), atMs = 2700)
        assertEquals(0 to 7, a.pose(2700))
        assertEquals(0 to 18, a.pose(3600))
        assertEquals(-1, a.pose(4200).first) // back to the idle
        assertEquals(-1, a.pose(4300).first)
    }

    @Test
    fun aPhoneJoiningMidWindupSeeksTheClip() {
        val a = MonsterAnimator(anim)
        a.observe(708, msLeft = 1300, windupMs = 2600, frozen = false, beatStartsMs = emptyList(), atMs = 50_000)
        assertEquals(0 to 3, a.pose(50_000))
    }

    @Test
    fun aFreezePausesTheClip() {
        val a = MonsterAnimator(anim)
        a.observe(708, 2600, 2600, false, emptyList(), atMs = 0)
        a.observe(708, 1300, 2600, frozen = true, beatStartsMs = emptyList(), atMs = 1300)
        assertEquals(0 to 3, a.pose(1300))
        assertEquals(0 to 3, a.pose(2900))
    }

    @Test
    fun anInterruptCutsBackToTheIdle() {
        val a = MonsterAnimator(anim)
        a.observe(709, 3600, 3600, false, listOf(0L, 1200L, 2400L), atMs = 0)
        assertEquals(1 to 7, a.pose(1200))
        a.observe(0, 0, 0, false, emptyList(), atMs = 1300) // 2.3 s early: interrupted
        assertEquals(-1, a.pose(1300).first)
    }

    @Test
    fun aNewTelegraphOfTheSameMoveRestartsTheClip() {
        val a = MonsterAnimator(anim)
        a.observe(708, 2600, 2600, false, emptyList(), atMs = 0)
        // The State with ability 0 was lost; 9 s later the next chop winds up.
        a.observe(708, 2600, 2600, false, emptyList(), atMs = 9000)
        assertEquals(0 to 0, a.pose(9000))
    }

    @Test
    fun anUnknownAbilityPlaysTheIdle() {
        val a = MonsterAnimator(anim)
        a.observe(706, 3000, 3000, false, emptyList(), atMs = 0)
        assertEquals(-1, a.pose(100).first)
    }

    @Test
    fun theRecoveryLoopsWhileItWindsUp() {
        val a = MonsterAnimator(anim)
        a.observe(711, 4500, 4500, false, emptyList(), atMs = 0)
        assertEquals(2 to 9, a.pose(0))
        val cell = a.pose(3000).second
        assertTrue(cell in 10..17)
        a.observe(0, 0, 0, false, emptyList(), atMs = 4550)
        assertEquals(2 to 17, a.pose(4550))
        assertEquals(-1, a.pose(5200).first)
    }

    @Test
    fun frameAtPacksTheClipAndCellIntoOneInt() {
        // frameAt returns a plain Int (clip and cell packed), so a frame needs no pose object.
        val a = MonsterAnimator(anim)
        a.observe(709, 3600, 3600, false, listOf(0L, 1200L, 2400L), atMs = 0)
        val f = a.frameAt(1200)
        assertEquals(1, MonsterAnimator.clipOf(f))
        assertEquals(7, MonsterAnimator.cellOf(f))
    }
    // msUntilNextChange: how long the pose loop may sleep. Checked against frameAt: the pose holds for every ms before it
    // and changes at it (Long.MAX_VALUE: it never changes until the next State).

    /** Asserts [MonsterAnimator.msUntilNextChange] at [now] against [MonsterAnimator.frameAt], scanning ms by ms. */
    private fun MonsterAnimator.checkNextChange(now: Long, expected: Long) {
        val d = msUntilNextChange(now)
        assertEquals(expected, d, "msUntilNextChange($now)")
        val f = frameAt(now)
        val horizon = if (d == Long.MAX_VALUE) 10_000L else d
        for (k in 1 until horizon) assertEquals(f, frameAt(now + k), "pose changed early at ${now + k} (expected at ${now + d})")
        if (d != Long.MAX_VALUE) assertTrue(frameAt(now + d) != f, "pose unchanged at ${now + d}")
    }

    @Test
    fun theIdleSleepsToItsNextCell() {
        // open 3250, half 83, closed 84, half 83 (3500 cycle)
        MonsterAnimator(anim).checkNextChange(0, 3250) // the whole "eyes open" cell
        MonsterAnimator(anim).checkNextChange(1000, 2250)
        MonsterAnimator(anim).checkNextChange(3249, 1)
        MonsterAnimator(anim).checkNextChange(3250, 83)
        MonsterAnimator(anim).checkNextChange(3333, 84)
        MonsterAnimator(anim).checkNextChange(3416, 1)
        MonsterAnimator(anim).checkNextChange(3417, 83)
        MonsterAnimator(anim).checkNextChange(3499, 1) // half -> open across the cycle's end
        MonsterAnimator(anim).checkNextChange(3500L * 9 + 10, 3240)
    }

    @Test
    fun aWarpWindupSleepsToItsNextFrame() {
        val a = MonsterAnimator(anim)
        a.observe(708, msLeft = 2600, windupMs = 2600, frozen = false, beatStartsMs = emptyList(), atMs = 1000)
        // 7 frames (0..6) over 2600 ms: frame k from ceil(k * 2600 / 6).
        a.checkNextChange(1000, 434)
        a.checkNextChange(1434, 433)
        a.checkNextChange(1000 + 2599, 1) // the hit lands at the end of the wind-up
        // Holding the hit until the next State.
        a.checkNextChange(1000 + 2600, Long.MAX_VALUE)
        a.checkNextChange(1000 + 9000, Long.MAX_VALUE)
    }

    @Test
    fun alwaysRocksBeatsAreChanges() {
        val a = MonsterAnimator(anim)
        a.observe(709, 3600, 3600, false, listOf(0L, 1200L, 2400L), atMs = 0)
        // 0..7 over the first beat (1200 ms): frame 1 at ceil(1200 / 7) = 172.
        a.checkNextChange(0, 172)
        a.checkNextChange(1100, 100) // frame 6 until the second beat starts on frame 7 at 1200
        a.checkNextChange(1200, 240) // 7..12 over 1200: next at 240
        a.checkNextChange(2399, 1) // the third count's beat
        a.checkNextChange(3599, 1)
        a.checkNextChange(3600, Long.MAX_VALUE)
    }

    @Test
    fun aLoopWindupSleepsAFrameAtItsRate() {
        val a = MonsterAnimator(anim)
        a.observe(711, 4500, 4500, false, emptyList(), atMs = 0)
        // 12 fps: frame n from ceil(n * 1000 / 12).
        a.checkNextChange(0, 84)
        a.checkNextChange(84, 83)
        a.checkNextChange(700, 50) // 750: the 9th step wraps 17 -> 10
        a.checkNextChange(4400, 17)
        a.checkNextChange(4417, 83) // the last step lands exactly as the wind-up ends
        a.checkNextChange(4500, Long.MAX_VALUE)
        // A wind-up that ends mid-frame holds that frame.
        val b = MonsterAnimator(anim)
        b.observe(711, 4450, 4450, false, emptyList(), atMs = 0)
        b.checkNextChange(4417, Long.MAX_VALUE)
    }

    @Test
    fun theReleaseSleepsFrameByFrameThenToTheIdle() {
        val a = MonsterAnimator(anim)
        a.observe(708, 2600, 2600, false, emptyList(), atMs = 0)
        a.observe(0, 0, 0, false, emptyList(), atMs = 2650) // landed at 2600
        a.checkNextChange(2650, 34) // frame 7 at 2600 + 84
        // 25 frames at 12 fps from the hit (6): over at 2600 + ceil(19 * 1000 / 12) = 4184, then the idle.
        a.checkNextChange(4100, 84)
        val b = MonsterAnimator(anim)
        b.observe(708, 2600, 2600, false, emptyList(), atMs = 0)
        b.observe(0, 0, 0, false, emptyList(), atMs = 2650)
        b.checkNextChange(4183, 1)
    }

    @Test
    fun aFrozenWindupNeverChanges() {
        val a = MonsterAnimator(anim)
        a.observe(708, 2600, 2600, false, emptyList(), atMs = 0)
        a.observe(708, 1300, 2600, frozen = true, beatStartsMs = emptyList(), atMs = 1300)
        a.checkNextChange(1300, Long.MAX_VALUE)
        a.checkNextChange(5000, Long.MAX_VALUE)
    }
    @Test
    fun aReleaseThatLandsAfterTheStateStillSleepsToItsFrames() {
        // The State without the ability came 200 ms before the predicted landing (within the slack): the hit holds until
        // the landing plus one frame.
        val a = MonsterAnimator(anim)
        a.observe(708, 2600, 2600, false, emptyList(), atMs = 0)
        a.observe(0, 0, 0, false, emptyList(), atMs = 2400)
        a.checkNextChange(2450, 234)
    }

    @Test
    fun idleCellsThatRepeatAreOneLongCell() {
        val json = """{"monster": 1, "canvas": 256, "displayUnits": 220,
 "idle": {"sheet": "i.png", "columns": 2, "crop": [0, 0, 10, 10], "frames": [[0, 100], [0, 200], [1, 50]]}, "clips": []}"""
        val a = MonsterAnimator(MonsterAnimation.parse(json)!!)
        a.checkNextChange(0, 300)
        a.checkNextChange(150, 150)
        a.checkNextChange(300, 50)
        a.checkNextChange(349, 1)
        val still = MonsterAnimator(MonsterAnimation.parse(json.replace("[1, 50]", "[0, 50]"))!!)
        still.checkNextChange(0, Long.MAX_VALUE)
    }
}
