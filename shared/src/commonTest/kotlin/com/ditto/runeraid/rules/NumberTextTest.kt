package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals

/** Scores and other big numbers read the same on every platform: commas every three digits, whatever the locale. */
class NumberTextTest {
    @Test
    fun smallNumbersAreUnchanged() {
        assertEquals("0", NumberText.grouped(0))
        assertEquals("7", NumberText.grouped(7))
        assertEquals("999", NumberText.grouped(999))
    }

    @Test
    fun thousandsAreSeparatedWithCommas() {
        assertEquals("1,000", NumberText.grouped(1_000))
        assertEquals("8,202", NumberText.grouped(8_202))
        assertEquals("12,345", NumberText.grouped(12_345))
        assertEquals("100,000", NumberText.grouped(100_000))
        assertEquals("1,234,567", NumberText.grouped(1_234_567))
        assertEquals("2,147,483,647", NumberText.grouped(Int.MAX_VALUE))
    }

    @Test
    fun negativeNumbersKeepTheirSign() {
        assertEquals("-5", NumberText.grouped(-5))
        assertEquals("-1,500", NumberText.grouped(-1_500))
        assertEquals("-2,147,483,648", NumberText.grouped(Int.MIN_VALUE))
    }

    @Test
    fun longsToo() {
        assertEquals("9,223,372,036,854,775,807", NumberText.grouped(Long.MAX_VALUE))
        assertEquals("-9,223,372,036,854,775,808", NumberText.grouped(Long.MIN_VALUE))
    }
}
