package com.ditto.runeraid.stats

import com.ditto.runeraid.rules.NativeHandles

internal object NativeClaimCodes {
    init { NativeHandles.load() }
    external fun alphabet(): String
    external fun salt(): String
    external fun rounds(): Int
    external fun check(text: String): Int
    external fun body(text: String): String?
    external fun display(body: String): String?
    external fun digest(text: String): String?
    external fun hashBytes(bytes: ByteArray, rounds: Int): String
    external fun draw(bytes: ByteArray): String?
}
