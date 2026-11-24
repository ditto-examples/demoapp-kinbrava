package com.ditto.runeraid.android

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * CachedTextAutoSize: the step search runs once per text, constraints and density; the same inputs get the searched size
 * back. (The layout scope is sealed, so the cache is driven through `sizeFor` with a counted stand-in for the search.)
 */
class AutoSizeCacheTest {
    private var searches = 0

    /** A stand-in for the step search: the size depends on the text and the width. */
    private fun search(text: String, width: Int, density: Float, fontScale: Float): TextUnit {
        searches++
        return (width / (text.length + 1) / density / fontScale).sp
    }

    private fun CachedTextAutoSize.size(text: String, width: Int, density: Float = 2.625f, fontScale: Float = 1f): TextUnit =
        sizeFor(AnnotatedString(text), Constraints(maxWidth = width, maxHeight = 40), density, fontScale) {
            search(text, width, density, fontScale)
        }

    private fun cache(max: Int = 256) = CachedTextAutoSize(TextAutoSize.StepBased(6.sp, 10.sp, 0.5.sp), max)

    @Test
    fun aCardSeenBeforeIsNotSearchedAgain() {
        val c = cache()
        val smite = c.size("Smite", 300)
        val heal = c.size("Heal", 300)
        assertEquals(2, searches)
        // A cast, and the same cards come back: the same sizes, no search.
        assertEquals(smite, c.size("Smite", 300))
        assertEquals(heal, c.size("Heal", 300))
        assertEquals(2, searches)
        assertEquals(2, c.searches)
    }

    @Test
    fun anotherSizeDensityOrFontScaleIsSearchedAgain() {
        val c = cache()
        c.size("Smite", 300)
        // A fold (another width), another density, larger text: each its own entry, with the search's own answer.
        assertEquals(search("Smite", 200, 2.625f, 1f), c.size("Smite", 200))
        assertEquals(search("Smite", 300, 3f, 1f), c.size("Smite", 300, density = 3f))
        assertEquals(search("Smite", 300, 2.625f, 1.3f), c.size("Smite", 300, fontScale = 1.3f))
        assertEquals(4, c.searches)
    }

    @Test
    fun theLeastRecentlyUsedGoesFirst() {
        val c = cache(max = 2)
        c.size("a", 100)
        c.size("b", 100)
        c.size("a", 100) // used again: "b" is now the oldest
        c.size("c", 100) // drops "b"
        assertEquals(3, c.searches)
        c.size("a", 100)
        assertEquals(3, c.searches)
        c.size("b", 100)
        assertEquals(4, c.searches)
    }

    @Test
    fun itsIdentityIsItsEquality() {
        val a = cache()
        assertEquals(a, a)
        kotlin.test.assertNotEquals<TextAutoSize>(a, cache())
    }
}
