package com.ditto.runeraid.bot

import com.ditto.runeraid.rules.NativeHandles

internal object NativeRaidBots {
    init { NativeHandles.load() }
    external fun create(balance: ByteArray, skill: Int, classId: String, seed: Long, perfect: Boolean, player: Boolean): Long
    external fun wobble(seed: Int, progress: Float): Float
    external fun release(handle: Long)
    fun own(owner: NativeRaidBot, handle: Long) {
        require(handle != 0L) { "Invalid Raid bot configuration" }
        NativeHandles.own(owner) { release(handle) }
    }
}

internal class NativeRaidBot(balance: ByteArray, skill: Int, classId: String, seed: Long, perfect: Boolean, player: Boolean) {
    @JvmField val handle = NativeRaidBots.create(balance, skill, classId, seed, perfect, player)
    init { NativeRaidBots.own(this, handle) }
    external fun step(op: Int, now: Long, a: Long, b: Long, c: Long, fields: LongArray): LongArray
}
