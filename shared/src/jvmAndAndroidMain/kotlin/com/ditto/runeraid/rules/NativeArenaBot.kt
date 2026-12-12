package com.ditto.runeraid.rules

private object NativeBots {
    init { NativeHandles.load() }
    external fun create(cards: IntArray, maxPower: Int, staleAfter: Int): Long
    external fun release(handle: Long)
    fun own(owner: NativeArenaBot, handle: Long) {
        require(handle != 0L) { "Invalid Arena bot configuration" }
        NativeHandles.own(owner) { release(handle) }
    }
}
internal actual class NativeArenaBot actual constructor(cards: IntArray, maxPower: Int, staleAfter: Int) {
    @JvmField val handle = NativeBots.create(cards, maxPower, staleAfter)
    init { NativeBots.own(this, handle) }
    actual external fun held(card: Int): Int
    actual external fun pick(views: IntArray, slot: Int, hand: IntArray, solo: Boolean): Int
    actual external fun target(views: IntArray, slot: Int, card: Int): Int
    actual external fun tap(card: Int): Int
}
