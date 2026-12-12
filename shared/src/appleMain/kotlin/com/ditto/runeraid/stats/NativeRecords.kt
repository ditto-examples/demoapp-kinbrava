@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.ditto.runeraid.stats

import kotlinx.cinterop.*
import runeraid.native.*

internal actual object NativeRecords {
    actual fun query(request: ByteArray): ByteArray {
        val reply = requireNotNull(rr_records_query(request.decodeToString(), request.size))
        return try { reply.toKString().encodeToByteArray() } finally { rr_records_free(reply) }
    }
}
