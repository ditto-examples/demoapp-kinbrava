package com.ditto.runeraid.rules

internal actual object NativePeerClock {
    init { NativeHandles.load() }
    actual external fun clock(merge: Int, previous: Long, counter: Int, remote: Long, rc: Int, now: Long): LongArray
    actual external fun result(ms: Long, counter: Int, dead: Int, hp: Int, remote: Long, rc: Int, rd: Int, rh: Int, smaller: Int): Int
    actual external fun decide(agreed: Long, offset: Long, known: Int, now: Long, owner: Int, waited: Long, local: LongArray): Int
    actual external fun start(state: LongArray, op: Int, now: Long, agreed: Long, offset: Long, known: Int): Int
}
