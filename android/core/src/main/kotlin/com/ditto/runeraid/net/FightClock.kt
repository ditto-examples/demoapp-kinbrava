package com.ditto.runeraid.net

/** The step between the fight clock's ticks (ms). */
const val FIGHT_CLOCK_STEP_MS = 50L

/** The last second's 83 ms flash on [now]. */
fun flashOn(now: Long): Boolean = (now / 83) % 2 == 0L

/**
 * A countdown in tenths, rounded half up as `String.format("%.1f")` rounds [ms] / 1000: 2450 -> 25 ("2.5s"). The
 * countdown text changes exactly when this does.
 */
fun countdownTenths(ms: Int): Int = (ms.coerceAtLeast(0) + 50) / 100

/** "2.4s" from [countdownTenths], formatted by hand (no `String.format` 10 times a second). */
fun tenthsText(tenths: Int): String = "${tenths / 10}.${tenths % 10}s"

/** "2.4s" for [ms] left; the same text as `String.format(Locale.US, "%.1fs", ms / 1000.0)`. */
fun telegraphSeconds(ms: Int): String = tenthsText(countdownTenths(ms))

/** The room clock's whole seconds for [ms] left (rounded up, so it reads 0:01 until the clock runs out). */
fun roomClockSeconds(ms: Int): Int = (ms.coerceAtLeast(0) + 999) / 1000

/** "1:05" for [secs] ([roomClockSeconds]), formatted by hand. */
fun roomClockSecondsText(secs: Int): String {
    val s = secs % 60
    return "${secs / 60}:" + (if (s < 10) "0$s" else "$s")
}

/** "1:05" (rounded up, so it reads 0:01 until the clock runs out). */
fun roomClockText(ms: Int): String = roomClockSecondsText(roomClockSeconds(ms))
