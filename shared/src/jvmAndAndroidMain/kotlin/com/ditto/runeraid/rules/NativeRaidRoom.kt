package com.ditto.runeraid.rules

private object RaidRooms {
    init { NativeHandles.load() }
    external fun create(balance: ByteArray, seed: Long): Long
    external fun release(handle: Long)
    fun own(owner: NativeRaidRoom, handle: Long) {
        require(handle != 0L) { "Invalid Raid balance" }
        NativeHandles.own(owner) { release(handle) }
    }
}
internal actual class NativeRaidRoom actual constructor(balance: String, seed: Long) {
    @JvmField val handle = RaidRooms.create(balance.encodeToByteArray(), seed)
    init { RaidRooms.own(this, handle) }
    private external fun send(request: ByteArray): ByteArray
    actual fun command(request: String): String = send(request.encodeToByteArray()).decodeToString()
}
