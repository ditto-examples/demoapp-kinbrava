package com.ditto.runeraid.rules

internal expect class NativeRaidRoom(balance: String, seed: Long) {
    fun command(request: String): String
}
