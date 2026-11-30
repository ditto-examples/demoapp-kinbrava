package com.ditto.runeraid.net

// Pure screen clock math shared by UI layers: whole-seconds countdown, grid-stepped wake intervals, lobby dots.

/** Whole seconds shown for [msLeft] (rounded up, so it reads 1 until the time is out; 0 after). */
fun wholeSecondsLeft(msLeft: Long): Int = ((msLeft.coerceAtLeast(0) + 999) / 1000).toInt()

/**
 * Ms until [wholeSecondsLeft] changes, from [msLeft] now: it drops when [msLeft] reaches the next whole second below.
 * Null once the time is out (nothing left to change).
 */
fun msToNextWholeSecond(msLeft: Long): Long? = if (msLeft <= 0) null else (msLeft - 1) % 1000 + 1

/** Ms from [nowMs] to the next multiple of [stepMs] (1..[stepMs]). */
fun msToNextStep(nowMs: Long, stepMs: Long): Long = stepMs - Math.floorMod(nowMs, stepMs)

/** The lobby's "Waiting for the host to start" dots at [nowMs]: none to three, one more every 500 ms. */
fun waitingDots(nowMs: Long): String = ".".repeat(((nowMs / 500) % 4).toInt())
