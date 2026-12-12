package com.ditto.runeraid.bot

import com.ditto.runeraid.rules.NativeHandles

private object NativeRaidBots {
    init { NativeHandles.load() }
    external fun create(balance: ByteArray, skill: Int, classId: String, seed: Long, perfect: Boolean, player: Boolean): Long
    external fun release(handle: Long)
    fun own(owner: NativeRaidBot, handle: Long) {
        require(handle != 0L) { "Invalid Raid bot configuration" }
        NativeHandles.own(owner) { release(handle) }
    }
}

internal actual class NativeRaidBot actual constructor(balance: String, skill: Int, classId: String, seed: Long, perfect: Boolean, player: Boolean) {
    @JvmField val handle = NativeRaidBots.create(balance.encodeToByteArray(), skill, classId, seed, perfect, player)
    init { NativeRaidBots.own(this, handle) }
    actual external fun step(op: Int, now: Long, a: Long, b: Long, c: Long, fields: LongArray): LongArray
}
