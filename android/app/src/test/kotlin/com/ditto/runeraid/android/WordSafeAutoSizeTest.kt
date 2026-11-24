package com.ditto.runeraid.android

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The card rules line's word check (Fold5 cover at 1.3: "15 dmg · shatter / s", 2026-11-23). */
class WordSafeAutoSizeTest {
    private val text = "15 dmg · shatters"

    @Test fun aBreakInsideAWordIsCaught() {
        // "15 dmg · shatter" | "s"
        assertTrue(WordSafeAutoSize.breaksAWord(text, listOf(16, 17)))
        // "15 dmg · sh" | "atters"
        assertTrue(WordSafeAutoSize.breaksAWord(text, listOf(11, 17)))
    }

    @Test fun breaksBetweenWordsAreFine() {
        // "15 dmg · " | "shatters" (a line end after the space)
        assertFalse(WordSafeAutoSize.breaksAWord(text, listOf(9, 17)))
        // "15 dmg" | " · shatters"
        assertFalse(WordSafeAutoSize.breaksAWord(text, listOf(6, 17)))
        // one line
        assertFalse(WordSafeAutoSize.breaksAWord(text, listOf(17)))
        // "8 dmg · +4/s " | "poison"
        assertFalse(WordSafeAutoSize.breaksAWord("8 dmg · +4/s poison", listOf(13, 19)))
    }

    @Test fun aBreakAfterASlashIsInsideTheWord() {
        // "8 dmg · +4/" | "s poison" (iOS showed "+4/ s" before its fix)
        assertTrue(WordSafeAutoSize.breaksAWord("8 dmg · +4/s poison", listOf(11, 19)))
    }
}
