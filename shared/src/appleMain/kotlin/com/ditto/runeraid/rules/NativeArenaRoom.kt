@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package com.ditto.runeraid.rules

import kotlinx.cinterop.*
import cnames.structs.rr_arena_hero
import kotlin.native.ref.createCleaner
import runeraid.native.*

internal actual class NativeArenaRoom actual constructor(heroes: Array<NativeArenaHero>, config: LongArray, cards: LongArray, bots: Int, start: Long) {
    private val room = memScoped {
        val array = allocArray<CPointerVar<rr_arena_hero>>(heroes.size)
        heroes.forEachIndexed { i, h -> array[i] = h.hero }
        config.usePinned { c -> cards.usePinned { a ->
            requireNotNull(rr_room_from_arrays(array, heroes.size, c.addressOf(0), a.addressOf(0), cards.size, bots.toUInt(), start))
        } }
    }
    @Suppress("unused")
    private val cleanup = createCleaner(room) { rr_room_destroy(it) }
    actual fun cast(slot: Int, card: Int, target: Int, now: Long): Int = rr_room_direct_cast(room, slot, card, target, now)
    actual fun tick(now: Long): Unit = rr_room_tick(room, now)
    actual fun forfeit(team: Int, now: Long): Unit = rr_room_forfeit(room, team, now)
    actual fun teamShare(team: Int): Int = rr_room_team_share(room, team)
    actual fun damage(slot: Int): Int = rr_room_damage(room, slot)
    actual fun remaining(): Long = rr_room_remaining(room)
    actual fun result(): LongArray = LongArray(4).also { out ->
        out.usePinned { rr_room_result_fields(room, it.addressOf(0)) }
    }
    actual fun nextEvent(): LongArray? {
        val out = LongArray(16)
        return if (out.usePinned { rr_room_event_fields(room, it.addressOf(0)) } == 0) null else out
    }
    actual fun view(slot: Int, now: Long): IntArray = IntArray(10).also { out ->
        out.usePinned { rr_room_view_fields(room, slot, now, it.addressOf(0)) }
    }
    actual fun hand(slot: Int): IntArray {
        val out = IntArray(rr_room_hand(room, slot, null, 0))
        if (out.isNotEmpty()) out.usePinned { rr_room_hand(room, slot, it.addressOf(0), out.size) }
        return out
    }
}
