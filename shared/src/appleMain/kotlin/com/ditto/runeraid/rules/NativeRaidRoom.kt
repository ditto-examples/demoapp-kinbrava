@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)
package com.ditto.runeraid.rules

import kotlinx.cinterop.toKString
import kotlin.native.ref.createCleaner
import runeraid.native.*

internal actual class NativeRaidRoom actual constructor(balance: String, seed: Long) {
    private val room = requireNotNull(rr_raid_create(balance, balance.encodeToByteArray().size, seed)) { "Invalid Raid balance" }
    @Suppress("unused")
    private val cleanup = createCleaner(room) { rr_raid_destroy(it) }

    actual fun command(request: String): String {
        val response = checkNotNull(rr_raid_command(room, request, request.encodeToByteArray().size))
        return try { response.toKString() } finally { rr_raid_free(response) }
    }
}
