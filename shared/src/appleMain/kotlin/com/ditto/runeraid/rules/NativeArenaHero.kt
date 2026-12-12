@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package com.ditto.runeraid.rules

import kotlinx.cinterop.*
import kotlin.native.ref.createCleaner
import runeraid.native.*

internal actual class NativeArenaHero actual constructor(config: LongArray, cards: LongArray, deck: IntArray, weaknesses: IntArray, start: Long) {
    internal val hero = config.usePinned { c -> cards.usePinned { a -> deck.usePinned { d -> weaknesses.usePinned { w ->
        require(config.isNotEmpty() && cards.isNotEmpty() && deck.isNotEmpty() && weaknesses.isNotEmpty())
        requireNotNull(rr_arena_from_arrays(c.addressOf(0), config.size, a.addressOf(0), cards.size,
            d.addressOf(0), deck.size, w.addressOf(0), weaknesses.size, start))
    } } } }
    @Suppress("unused")
    private val cleanup = createCleaner(hero) { rr_arena_destroy(it) }

    actual fun hp(): Int = rr_arena_hp(hero)
    actual fun damage(): Int = rr_arena_damage(hero)
    actual fun weaknessHits(): Int = rr_arena_weakness_hits(hero)
    actual fun attack(card: Int): Int = rr_arena_attack(hero, card)
    actual fun cast(card: Int, now: Long, payOnly: Int): Int = rr_arena_cast(hero, card, now, payOnly).toInt()
    actual fun weakTo(card: Int, now: Long): Int = rr_arena_weak_to(hero, card, now)
    actual fun record(card: Int, damage: Int, weak: Int, reflected: Int, now: Long): Unit = rr_arena_record_damage(hero, card, damage, weak, reflected, now)
    actual fun voidKnockout(): Unit = rr_arena_void_knockout(hero)
    actual fun voidBlow(damage: Int, weak: Int): Unit = rr_arena_void_blow(hero, damage, weak)
    actual fun knockout(now: Long): Unit = rr_arena_knockout(hero, now)
    actual fun heal(pct: Int, now: Long): Int = rr_arena_heal(hero, pct, now)
    actual fun shield(duration: Long, now: Long): Unit = rr_arena_shield(hero, duration, now)
    actual fun gift(points: Int, now: Long): Int = rr_arena_gift(hero, points, now)
    actual fun revive(pct: Int, now: Long): Int = rr_arena_revive(hero, pct, now)
    actual fun tick(now: Long): Int = rr_arena_tick(hero, now)
    actual fun snapshot(now: Long): IntArray = IntArray(11).also { out ->
        out.usePinned { rr_arena_view_fields(hero, now, it.addressOf(0)) }
    }
    actual fun land(card: Int, multiplier: Float, now: Long, weak: Int): IntArray = IntArray(5).also { out ->
        out.usePinned { rr_arena_hit_fields(hero, card, multiplier, now, weak, it.addressOf(0)) }
    }
    actual fun hand(): IntArray {
        val out = IntArray(rr_arena_hand(hero, null, 0))
        if (out.isNotEmpty()) out.usePinned { rr_arena_hand(hero, it.addressOf(0), out.size) }
        return out
    }
}
