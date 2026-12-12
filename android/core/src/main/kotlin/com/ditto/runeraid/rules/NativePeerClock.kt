package com.ditto.runeraid.rules

internal object NativePeerClock {
    init { NativeHandles.load() }
    external fun stamp(mode: Int, ms: Long, counter: Int, now: Long, window: Long): LongArray
    external fun compare(ms: Long, counter: Int, otherMs: Long, otherCounter: Int): Int
    external fun offset(state: LongArray, add: Boolean, now: Long, rtt: Int, responder: Long): Long
    external fun endStatus(mine: Boolean, theirs: Boolean, since: Long, now: Long): Int
    external fun clock(merge: Int, previous: Long, counter: Int, remote: Long, rc: Int, now: Long): LongArray
    external fun result(ms: Long, counter: Int, dead: Int, hp: Int, remote: Long, rc: Int, rd: Int, rh: Int, smaller: Int): Int
    external fun decide(agreed: Long, offset: Long, known: Int, now: Long, owner: Int, waited: Long, local: LongArray): Int
    external fun start(state: LongArray, op: Int, now: Long, agreed: Long, offset: Long, known: Int): Int
}
