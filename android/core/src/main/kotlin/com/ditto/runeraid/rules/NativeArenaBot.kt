package com.ditto.runeraid.rules

private object NativeBots {
    init { NativeHandles.load() }
    external fun create(balance: ByteArray, staleAfter: Int): Long
    external fun release(handle: Long)
    fun own(owner: NativeArenaBot, handle: Long) {
        require(handle != 0L) { "Invalid Arena bot configuration" }
        NativeHandles.own(owner) { release(handle) }
    }
}
internal class NativeArenaBot(balance: ByteArray, staleAfter: Int) {
    @JvmField val handle = NativeBots.create(balance, staleAfter)
    init { NativeBots.own(this, handle) }
    external fun held(card: Int): Int
    external fun pick(views: IntArray, slot: Int, hand: IntArray, solo: Boolean): Int
    external fun target(views: IntArray, slot: Int, card: Int): Int
    external fun tap(card: Int): Int
}
