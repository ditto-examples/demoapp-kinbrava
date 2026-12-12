package com.ditto.runeraid.rules

internal expect class NativeArenaBot(cards: IntArray, maxPower: Int, staleAfter: Int) {
    fun held(card: Int): Int
    fun pick(views: IntArray, slot: Int, hand: IntArray, solo: Boolean): Int
    fun target(views: IntArray, slot: Int, card: Int): Int
    fun tap(card: Int): Int
}
