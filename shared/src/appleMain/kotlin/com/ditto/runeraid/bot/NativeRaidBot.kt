@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package com.ditto.runeraid.bot

import kotlinx.cinterop.*
import kotlin.native.ref.createCleaner
import runeraid.native.*

internal actual class NativeRaidBot actual constructor(balance: String, skill: Int, classId: String, seed: Long, perfect: Boolean, player: Boolean) {
    private val handle = requireNotNull(rr_raid_bot_create(balance, balance.encodeToByteArray().size, skill,
        classId, seed, if (perfect) 1 else 0, if (player) 1 else 0)) { "Invalid Raid bot configuration" }
    @Suppress("unused")
    private val cleanup = createCleaner(handle) { rr_raid_bot_destroy(it) }
    actual fun step(op: Int, now: Long, a: Long, b: Long, c: Long, fields: LongArray): LongArray = memScoped {
        val size = alloc<IntVar>()
        fields.usePinned {
            val result = rr_raid_bot_step(handle, op, now, a, b, c,
                if (fields.isEmpty()) null else it.addressOf(0), fields.size, size.ptr)
            require(size.value >= 0) { "Invalid Raid bot operation" }
            LongArray(size.value) { index -> result!![index] }
        }
    }
}
