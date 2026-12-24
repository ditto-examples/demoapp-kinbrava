package com.ditto.runeraid.rules

private object NativeRooms {
    init { NativeHandles.load() }
    external fun create(balance: ByteArray, classes: ByteArray, bots: Int, start: Long): Long
    external fun release(handle: Long)
    fun own(owner: NativeArenaRoom, handle: Long) {
        require(handle != 0L) { "Invalid Arena room configuration" }
        NativeHandles.own(owner) { release(handle) }
    }
}
internal class NativeArenaRoom(balance: ByteArray, classes: ByteArray, bots: Int, start: Long) {
    @JvmField val handle = NativeRooms.create(balance, classes, bots, start)
    init { NativeRooms.own(this, handle) }
    external fun cast(slot: Int, card: Int, target: Int, now: Long): Int
    external fun matchCast(slot: Int, card: Int, target: Int, now: Long): Int
    external fun forfeitSlot(slot: Int, now: Long)
    external fun tick(now: Long): Unit
    external fun forfeit(team: Int, now: Long): Unit
    external fun team(slot: Int): Int
    external fun partner(slot: Int): Int
    external fun teamShare(team: Int): Int
    external fun damage(slot: Int): Int
    external fun remaining(): Long
    external fun result(): LongArray
    external fun nextEvent(): LongArray?
    external fun acceptsRegen(slot: Int, card: Int): Boolean
    external fun effects(slot: Int, now: Long): String
    external fun view(slot: Int, now: Long): IntArray
    external fun hand(slot: Int): IntArray
}
