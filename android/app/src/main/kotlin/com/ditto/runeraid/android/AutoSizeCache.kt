package com.ditto.runeraid.android

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit

/**
 * [delegate]'s font size, remembered per text, constraints and density. A step-based auto size lays the text out once per
 * step until it fits (about 1 ms per text at the phone's floor clock); a card's name and rules never change, so a card
 * that comes back into the hand (or a fold back to a size seen before) gets its size from here and is laid out once.
 * Exact: the same inputs always give the same size. One instance per text style and line count (the key doesn't hold
 * them), as a top-level value so its identity (equals) never changes. At most [maxEntries], least recently used dropped.
 * Main thread only (measure).
 */
class CachedTextAutoSize(private val delegate: TextAutoSize, private val maxEntries: Int = 256) : TextAutoSize {
    private data class Key(val text: AnnotatedString, val constraints: Constraints, val density: Float, val fontScale: Float)

    private val sizes = object : LinkedHashMap<Key, TextUnit>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, TextUnit>?): Boolean = size > maxEntries
    }

    /** How many sizes came from [delegate] (for tests). */
    var searches = 0
        private set

    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit =
        sizeFor(text, constraints, density, fontScale) { with(delegate) { getFontSize(constraints, text) } }

    /** The size for these inputs: remembered, or [search]ed once and remembered (the cache itself, unit tested). */
    internal fun sizeFor(text: AnnotatedString, constraints: Constraints, density: Float, fontScale: Float, search: () -> TextUnit): TextUnit {
        val key = Key(text, constraints, density, fontScale)
        sizes[key]?.let { return it }
        searches++
        val size = search()
        sizes[key] = size
        return size
    }

    // Identity: each instance is one top-level value, so a text node never sees it change.
    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = System.identityHashCode(this)
}
