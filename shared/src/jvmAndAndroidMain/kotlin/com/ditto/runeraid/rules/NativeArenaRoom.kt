package com.ditto.runeraid.rules

private object NativeRooms {
    init { NativeHandles.load() }
    external fun create(heroes: Array<NativeArenaHero>, config: LongArray, cards: LongArray, bots: Int, start: Long): Long
    external fun release(handle: Long)
    fun own(owner: NativeArenaRoom, handle: Long) {
        require(handle != 0L) { "Invalid Arena room configuration" }
        NativeHandles.own(owner) { release(handle) }
    }
}
internal actual class NativeArenaRoom actual constructor(heroes: Array<NativeArenaHero>, config: LongArray, cards: LongArray, bots: Int, start: Long) {
    @JvmField val handle = NativeRooms.create(heroes, config, cards, bots, start)
    init { NativeRooms.own(this, handle) }
    actual external fun cast(slot: Int, card: Int, target: Int, now: Long): Int
    actual external fun tick(now: Long): Unit
    actual external fun forfeit(team: Int, now: Long): Unit
    actual external fun teamShare(team: Int): Int
    actual external fun damage(slot: Int): Int
    actual external fun remaining(): Long
    actual external fun result(): LongArray
    actual external fun nextEvent(): LongArray?
    actual external fun view(slot: Int, now: Long): IntArray
    actual external fun hand(slot: Int): IntArray
}
