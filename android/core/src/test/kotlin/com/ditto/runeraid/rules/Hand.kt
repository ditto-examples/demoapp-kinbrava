package com.ditto.runeraid.rules

/**
 * A hand of cards over a fixed deck (docs/01-game-design.md, "Hand"): the first [size] cards
 * of [order] are held; a played card goes to the bottom and the next one slides in.
 */
data class Hand(val order: List<String>, val size: Int) {
    val held: List<String> get() = order.take(size)

    fun holds(cardId: String): Boolean = cardId in held

    fun play(cardId: String): Hand {
        return copy(order = rule("playCard", "order" arg order, "size" arg size, "cardId" arg cardId))
    }

    companion object {
        fun deal(deck: List<String>, size: Int): Hand = Hand(deck, size)
    }
}

internal fun RaidRoom.pctOf(max: Int, pct: Int): Int = rule("pctOf", "max" arg max, "pct" arg pct)
