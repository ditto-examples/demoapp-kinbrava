package com.ditto.runeraid.stats

import com.ditto.runeraid.rules.NativeHandles

internal actual object NativeClaimCodes {
    init { NativeHandles.load() }
    actual external fun alphabet(): String
    actual external fun salt(): String
    actual external fun rounds(): Int
    actual external fun check(text: String): Int
    actual external fun body(text: String): String?
    actual external fun draw(bytes: ByteArray): String?
}
