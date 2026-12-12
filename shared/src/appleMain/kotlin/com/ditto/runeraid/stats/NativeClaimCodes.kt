@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.ditto.runeraid.stats

import kotlinx.cinterop.*
import runeraid.native.*

internal actual object NativeClaimCodes {
    actual fun alphabet(): String = rr_claim_alphabet()!!.toKString()
    actual fun salt(): String = rr_claim_salt()!!.toKString()
    actual fun rounds(): Int = rr_claim_rounds()
    actual fun check(text: String): Int = rr_claim_check(text, text.encodeToByteArray().size)
    actual fun body(text: String): String? = memScoped {
        val out = allocArray<ByteVar>(12)
        if (rr_claim_body(text, text.encodeToByteArray().size, out) != 0) out.toKString() else null
    }
    actual fun draw(bytes: ByteArray): String? = memScoped {
        val out = allocArray<ByteVar>(17)
        bytes.usePinned { p ->
            if (bytes.isNotEmpty() && rr_claim_draw(p.addressOf(0).reinterpret(), bytes.size, out) != 0) out.toKString() else null
        }
    }
}
