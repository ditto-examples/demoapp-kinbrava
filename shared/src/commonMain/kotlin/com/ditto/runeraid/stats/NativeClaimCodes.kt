package com.ditto.runeraid.stats

internal expect object NativeClaimCodes {
    fun alphabet(): String
    fun salt(): String
    fun rounds(): Int
    fun check(text: String): Int
    fun body(text: String): String?
    fun draw(bytes: ByteArray): String?
}
