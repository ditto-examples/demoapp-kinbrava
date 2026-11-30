package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The card rules line's word check (Fold5 cover at 1.3: "15 dmg · shatter / s", 2026-11-23). */
class WordSafeBreakTest {
    private val text = "15 dmg · shatters"

    @Test
    fun aBreakInsideAWordIsCaught() {
        assertTrue(WordSafeBreak.breaksAWord(text, listOf(16, 17)))
        assertTrue(WordSafeBreak.breaksAWord(text, listOf(11, 17)))
    }

    @Test
    fun breaksBetweenWordsAreFine() {
        assertFalse(WordSafeBreak.breaksAWord(text, listOf(9, 17)))
        assertFalse(WordSafeBreak.breaksAWord(text, listOf(6, 17)))
        assertFalse(WordSafeBreak.breaksAWord(text, listOf(17)))
        assertFalse(WordSafeBreak.breaksAWord("8 dmg · +4/s poison", listOf(13, 19)))
    }

    @Test
    fun aBreakAfterASlashIsInsideTheWord() {
        assertTrue(WordSafeBreak.breaksAWord("8 dmg · +4/s poison", listOf(11, 19)))
    }
}
