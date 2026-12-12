@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.ditto.runeraid.tournament

import kotlinx.cinterop.*
import runeraid.native.*

internal actual object NativeTournaments {
    actual fun query(request: ByteArray): ByteArray {
        val reply = requireNotNull(rr_tournament_query(request.decodeToString(), request.size))
        return try { reply.toKString().encodeToByteArray() } finally { rr_tournament_free(reply) }
    }
}
