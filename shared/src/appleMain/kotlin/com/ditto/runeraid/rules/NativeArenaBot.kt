@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package com.ditto.runeraid.rules

import kotlinx.cinterop.*
import kotlin.native.ref.createCleaner
import runeraid.native.*

internal actual class NativeArenaBot actual constructor(cards: IntArray, maxPower: Int, staleAfter: Int) {
    private val bot = cards.usePinned { requireNotNull(rr_bot_create(it.addressOf(0), cards.size, maxPower, staleAfter)) }
    @Suppress("unused")
    private val cleanup = createCleaner(bot) { rr_bot_destroy(it) }
    actual fun held(card: Int): Int = rr_bot_held(bot, card)
    actual fun tap(card: Int): Int = rr_bot_tap(bot, card)
    actual fun pick(views: IntArray, slot: Int, hand: IntArray, solo: Boolean): Int = views.usePinned { v ->
        hand.usePinned { h -> rr_bot_pick(bot, if (views.isEmpty()) null else v.addressOf(0), views.size / 6, slot,
            if (hand.isEmpty()) null else h.addressOf(0), hand.size, if (solo) 1 else 0) }
    }
    actual fun target(views: IntArray, slot: Int, card: Int): Int = views.usePinned {
        rr_bot_target(bot, if (views.isEmpty()) null else it.addressOf(0), views.size / 6, slot, card)
    }
}
