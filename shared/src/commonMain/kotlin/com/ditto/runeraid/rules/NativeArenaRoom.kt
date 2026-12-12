package com.ditto.runeraid.rules

internal expect class NativeArenaRoom(heroes: Array<NativeArenaHero>, config: LongArray, cards: LongArray, bots: Int, start: Long) {
    fun cast(slot: Int, card: Int, target: Int, now: Long): Int
    fun tick(now: Long): Unit
    fun forfeit(team: Int, now: Long): Unit
    fun teamShare(team: Int): Int
    fun damage(slot: Int): Int
    fun remaining(): Long
    fun result(): LongArray
    fun nextEvent(): LongArray?
    fun view(slot: Int, now: Long): IntArray
    fun hand(slot: Int): IntArray
}
