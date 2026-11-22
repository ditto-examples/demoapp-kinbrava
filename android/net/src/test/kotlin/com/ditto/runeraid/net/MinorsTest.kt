package com.ditto.runeraid.net

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The deferred fight-screen and Treasure minors (2026-11-22). Swift twins: `MinorsTests.swift` in RRFormat (same
 * vectors; the host-only `NameBook` has no Kotlin twin), plus Android's `squareAtBottom` layout.
 */
class HeroAcceptsTest {
    private fun accepts(target: String, isMe: Boolean = false, up: Boolean = true, unconscious: Boolean = false, revive: Boolean = false, healCatch: Boolean = false) =
        FightDrop.heroAccepts(target, isMe, up, unconscious, revive, healCatch)

    @Test fun aHealSavesAKnockedDownTeammate() {
        assertTrue(accepts("allyOrSelf", up = false, unconscious = true, healCatch = true))
        assertTrue(accepts("ally", up = false, unconscious = true, healCatch = true))
    }

    @Test fun otherSupportCardsNeedAStandingTeammate() {
        assertFalse(accepts("allyOrSelf", up = false, unconscious = true)) // Divine Shield
        assertFalse(accepts("ally", up = false, unconscious = true)) // Guard Ally
        assertTrue(accepts("ally"))
        assertTrue(accepts("allyOrSelf", healCatch = true))
    }

    @Test fun reviveOnlyOnAKnockedDownTeammate() {
        assertTrue(accepts("ally", up = false, unconscious = true, revive = true))
        assertFalse(accepts("ally", revive = true))
    }

    @Test fun nothingOnTheDead() {
        assertFalse(accepts("allyOrSelf", up = false, healCatch = true))
        assertFalse(accepts("ally", up = false, revive = true))
    }

    @Test fun youTakeSelfAndAllyOrSelfCards() {
        assertTrue(accepts("self", isMe = true))
        assertTrue(accepts("allyOrSelf", isMe = true, healCatch = true))
        assertFalse(accepts("ally", isMe = true))
        assertFalse(accepts("monster", isMe = true))
        assertFalse(accepts("self"))
        assertFalse(accepts("monster"))
    }
}

class ArenaTagTest {
    @Test fun arenaTagsAllyOrSelfAsSelf() {
        assertEquals("SELF", CardKind.tag(null, "allyOrSelf", arena = true)) // Heal
        assertEquals("SELF", CardKind.tag("holy", "allyOrSelf", arena = true)) // Divine Shield
        assertEquals("SELF", CardKind.tag(null, "self", arena = true))
        assertEquals("FIRE", CardKind.tag("fire", "monster", arena = true))
        assertEquals("ALLY · SELF", CardKind.tag(null, "allyOrSelf", arena = false))
    }
}

class CardFrameScaleTest {
    @Test fun phonesKeepThePhoneScale() {
        assertEquals(0.4f, CardKind.framePixelScale(78f, 120f))
        assertEquals(0.4f, CardKind.framePixelScale(90f, 140f))
        assertEquals(0.4f, CardKind.framePixelScale(90f, 92f))
    }

    @Test fun wideCardsGetALargerScale() {
        assertTrue(abs(CardKind.framePixelScale(117f, 140f) - 0.5f) < 1e-6f)
        val s = CardKind.framePixelScale(132f, 140f) // a tablet / the unfolded Fold5
        assertTrue(abs(s - 140f / 255f) < 1e-6f)
        assertTrue(132f / (195f * s) <= 1.25f)
        assertTrue(140f / (300f * s) >= 0.85f - 1e-6f)
    }

    @Test fun noCardWidthKeepsThePhoneScale() {
        assertEquals(0.4f, CardKind.framePixelScale(0f, 0f))
    }
}

class TreasureMineTest {
    @Test fun mineBySlot() {
        assertTrue(TreasureLabel.mine(claimed = true, takerSlot = 1, mySlot = 1))
        assertFalse(TreasureLabel.mine(claimed = true, takerSlot = 2, mySlot = 1))
        assertFalse(TreasureLabel.mine(claimed = false, takerSlot = 1, mySlot = 1))
        assertFalse(TreasureLabel.mine(claimed = true, takerSlot = null, mySlot = null))
        assertFalse(TreasureLabel.mine(claimed = true, takerSlot = 0, mySlot = null))
    }

    @Test fun aTeammateNamedYouIsNotYou() {
        val label = TreasureLabel.taker(true, 2, 1, "YOU", "Mage")
        assertEquals("YOU", label)
        assertFalse(TreasureLabel.mine(claimed = true, takerSlot = 2, mySlot = 1))
    }

    @Test fun noStateYetSaysNothingAboutThePotions() {
        assertEquals("…", TreasureLabel.emptyLine(stateArrived = false))
        assertEquals("ALL POTIONS TAKEN", TreasureLabel.emptyLine(stateArrived = true))
    }
}

class ClassTitleTest {
    @Test fun catalogNameFirst() {
        assertEquals("Mage", PlayerLabel.classTitle("mage", "Mage"))
        assertEquals("Shadow Rogue", PlayerLabel.classTitle("rogue", "Shadow Rogue"))
    }

    @Test fun elseTheIdCapitalised() {
        assertEquals("Mage", PlayerLabel.classTitle("mage", null))
        assertEquals("Mage", PlayerLabel.classTitle("mage", " "))
        assertEquals("", PlayerLabel.classTitle("", null))
    }
}

/** Android's monster canvas: the largest square that fits, standing at the bottom centre, for any constraints. */
class SquareAtBottomTest {
    @Test fun boundedBothWays() {
        assertEquals(SquareAtBottom(width = 300, height = 200, side = 200, x = 50, y = 0), SquareAtBottom.of(300, 200, fallback = 120))
        assertEquals(SquareAtBottom(width = 200, height = 300, side = 200, x = 0, y = 100), SquareAtBottom.of(200, 300, fallback = 120))
    }

    @Test fun unboundedHeightIsAsTallAsWide() {
        // Before: the layout took the width as its height but placed the square at maxHeight − side (off-screen).
        assertEquals(SquareAtBottom(width = 300, height = 300, side = 300, x = 0, y = 0), SquareAtBottom.of(300, null, fallback = 120))
    }

    @Test fun unboundedWidthIsAsWideAsTall() {
        assertEquals(SquareAtBottom(width = 200, height = 200, side = 200, x = 0, y = 0), SquareAtBottom.of(null, 200, fallback = 120))
    }

    @Test fun unboundedBothWaysUsesTheFallback() {
        assertEquals(SquareAtBottom(width = 120, height = 120, side = 120, x = 0, y = 0), SquareAtBottom.of(null, null, fallback = 120))
    }
}

class MessageCardLayoutTest {
    @Test fun twoLinesAboutSixtyDp() {
        assertEquals(62, FightMessageLayout.cardHeight)
        assertTrue(FightMessageLayout.cardHeight < 92)
    }

    @Test fun interruptIsAtLeast32TallAndFitsTheLineWithItsMargins() {
        assertTrue(FightMessageLayout.INTERRUPT_HEIGHT >= 32)
        assertTrue(FightMessageLayout.INTERRUPT_HEIGHT <= FightMessageLayout.FIRST_LINE + 2 * FightMessageLayout.INSET)
    }
}

class MonsterColumnsTest {
    private val two = listOf(MonsterColumns.Column(0, 10f, 180f), MonsterColumns.Column(2, 188f, 360f))

    @Test fun anywhereInTheColumnHitsIt() {
        assertEquals(0, MonsterColumns.hit(50f, 105f, two, 100f, 400f))
        assertEquals(2, MonsterColumns.hit(300f, 399f, two, 100f, 400f))
    }

    @Test fun aSmallGapGoesToTheNearerColumn() {
        assertEquals(0, MonsterColumns.hit(183f, 200f, two, 100f, 400f))
        assertEquals(2, MonsterColumns.hit(186f, 200f, two, 100f, 400f))
    }

    @Test fun outsideThePanelOrFarFromAnyColumnIsNothing() {
        assertEquals(null, MonsterColumns.hit(50f, 99f, two, 100f, 400f))
        assertEquals(null, MonsterColumns.hit(50f, 401f, two, 100f, 400f))
        assertEquals(null, MonsterColumns.hit(380f, 200f, two, 100f, 400f))
        assertEquals(null, MonsterColumns.hit(50f, 200f, emptyList(), 100f, 400f))
    }
}
