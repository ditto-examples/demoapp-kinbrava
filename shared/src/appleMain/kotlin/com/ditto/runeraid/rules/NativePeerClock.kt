@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.ditto.runeraid.rules

import kotlinx.cinterop.*
import runeraid.native.*

internal actual object NativePeerClock {
    actual fun clock(merge: Int, previous: Long, counter: Int, remote: Long, rc: Int, now: Long): LongArray =
        LongArray(2).also { out -> out.usePinned { rr_clock_fields(merge,previous,counter,remote,rc,now,it.addressOf(0)) } }
    actual fun result(ms: Long, counter: Int, dead: Int, hp: Int, remote: Long, rc: Int, rd: Int, rh: Int, smaller: Int): Int =
        rr_result_fields(ms,counter,dead,hp,remote,rc,rd,rh,smaller)
    actual fun decide(agreed: Long, offset: Long, known: Int, now: Long, owner: Int, waited: Long, local: LongArray): Int =
        local.usePinned { rr_start_decide(agreed,offset,known,now,owner,waited,it.addressOf(0)) }
    actual fun start(state: LongArray, op: Int, now: Long, agreed: Long, offset: Long, known: Int): Int =
        state.usePinned { rr_start_fields(it.addressOf(0),op,now,agreed,offset,known) }
}
