package com.ditto.runeraid.rules

/**
 * Scores and other big numbers players see, written the same on every platform: a comma every three digits,
 * whatever the device's locale ("8,202", never "8202" or "8.202"). The Swift twin is RRNet's `NumberText`.
 */
object NumberText {
    fun grouped(n: Int): String = grouped(n.toLong())

    fun grouped(n: Long): String {
        // Digits of the magnitude; Long.MIN_VALUE has no positive twin, so take the digits from the string.
        val digits = n.toString().removePrefix("-")
        val out = StringBuilder(digits.length + digits.length / 3 + 1)
        if (n < 0) out.append('-')
        digits.forEachIndexed { i, c ->
            if (i > 0 && (digits.length - i) % 3 == 0) out.append(',')
            out.append(c)
        }
        return out.toString()
    }
}
