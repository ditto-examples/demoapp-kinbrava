package com.ditto.runeraid.sound

import com.ditto.runeraid.proto.CastResult
import com.ditto.runeraid.proto.Healed
import com.ditto.runeraid.proto.Hurt
import com.ditto.runeraid.proto.PhaseChange
import com.ditto.runeraid.proto.RoomResults
import com.ditto.runeraid.proto.State
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.rules.NativeHandles
import java.util.concurrent.atomic.AtomicLong

/** One Raid sound moment (`rrsfx_raid_cue`): [kind] is a [RaidSoundKind], [element] an `RRFX_ELEMENT_*` number. */
data class RaidMoment(val kind: Int, val element: Int = 0, val weakness: Boolean = false)

/** The Raid moment kinds, the C header's `RRSFX_RAID_*` (pinned in RaidSoundFeedTest). */
object RaidSoundKind {
    /** A bot's card drop (the screen's `ui.card.cast`); a person's drop plays it in Cocos itself. */
    const val OWN_CAST = 0
    const val CAST_HIT = 1
    const val CAST_HEAL = 2
    const val CAST_BLOCKED = 3
    const val CAST_NO_POWER = 4
    const val CAST_KILL = 5
    const val TARGETED = 6
    const val HIT_ON_ME = 7
    const val MONSTER_ABILITY = 8
    const val MONSTER_DEATH = 9
    const val BOSS_ENTER = 10
    const val ROOM_CLEARED = 11
    const val ENRAGE = 12
    const val LOOT_PICKUP = 13
    const val KNOCKED_OUT = 14
    const val RUN_START = 15
    const val RUN_WON = 16
    const val RUN_LOST = 17
}

/**
 * The phone's own hero's Raid moments: a thin face on the shared C++ detector (`rrsfx_raid_phone`, cpp/sfx) through
 * [NativeSfx]. Nothing here decides what makes a sound; this only translates the Wire messages. Owns one native
 * detector: [close] frees it (and a collected feed is freed by [NativeHandles]); a closed feed is silent. The caller
 * feeds CastResult and State in arrival order with one monotonic ms clock. Not thread-safe: use from one thread (or
 * lock). Swift twin: RRFormat `RaidSoundFeed` (RaidSound.swift).
 */
class RaidSoundFeed : AutoCloseable {
    /** The native handle, 0 once closed; shared with the cleanup so the detector is freed exactly once. */
    private val handle = AtomicLong(NativeSfx.phoneNew())

    init {
        val h = handle
        NativeHandles.own(this) { h.getAndSet(0L).let { if (it != 0L) NativeSfx.phoneFree(it) } }
    }

    override fun close() {
        val h = handle.getAndSet(0L)
        if (h != 0L) NativeSfx.phoneFree(h)
    }

    fun reset() = NativeSfx.phoneReset(handle.get())

    /** [cardElement] null (an interrupt or a potion): no moment, the screen played its own cue. */
    fun castResult(r: CastResult, cardElement: Int?, nowMs: Long): List<RaidMoment> {
        val element = cardElement ?: return emptyList()
        return moments(NativeSfx.phoneCast(handle.get(), r.outcome.value, element, r.weakness, r.damage, r.kills, nowMs))
    }

    /** Protected: dodged, blocked, or a guard took the hit and I'm not that guard (`guard_slot` is the slot + 1; 0 = none). */
    fun hurt(h: Hurt, mySlot: Int): List<RaidMoment> {
        val guardTookIt = h.guard_slot > 0 && h.guard_slot - 1 != mySlot
        return moments(NativeSfx.phoneHurt(handle.get(), h.damage, h.dodged || h.blocked || guardTookIt))
    }

    fun targeted(): List<RaidMoment> = moments(NativeSfx.phoneTargeted(handle.get()))

    /** Mine: I sent it or I got it. */
    fun healed(h: Healed, mySlot: Int): List<RaidMoment> =
        moments(NativeSfx.phoneHealed(handle.get(), h.from_slot == mySlot || h.to_slot == mySlot, h.amount))

    fun itemAwarded(mine: Boolean): List<RaidMoment> = moments(NativeSfx.phoneItem(handle.get(), mine))

    /** LOBBY resets the detector (the C side). */
    fun phase(p: PhaseChange): List<RaidMoment> =
        moments(NativeSfx.phasePhone(handle.get(), p.phase.value, p.room_index, p.room_kind.value, p.outcome.value))

    fun roomResults(r: RoomResults): List<RaidMoment> = moments(NativeSfx.phoneResults(handle.get(), r.room_index))

    /** My life comes from `heroes` (the entry whose slot is mine); 0 (unspecified) when absent, which is not a knock-out. */
    fun state(s: State, mySlot: Int, nowMs: Long): List<RaidMoment> {
        val life = s.heroes.firstOrNull { it.slot == mySlot }?.life?.value ?: 0
        // The C side clamps to RRSFX_MAX_MONSTERS too.
        val n = minOf(s.monsters.size, MAX_MONSTERS)
        val hp = IntArray(n) { s.monsters[it].hp_pct }
        return moments(NativeSfx.phoneState(handle.get(), s.enraged, life, hp, nowMs))
    }

    companion object {
        /** `RRSFX_RAID_MAX_CUES`: the most moments one message gives. */
        const val MAX_CUES = 8
        /** `RRSFX_MAX_MONSTERS`. */
        const val MAX_MONSTERS = 16

        /** A card's element as the detector takes it (`RRFX_ELEMENT_*`); no element (support cards) is 0. */
        fun element(e: Element?): Int = NativeSfx.elementFrom(e?.name?.lowercase() ?: "none")

        /** The JNI's flat `[kind, element, weakness]` triples; null (the JVM could not allocate) is no moment. */
        internal fun moments(triples: IntArray?): List<RaidMoment> {
            if (triples == null || triples.isEmpty()) return emptyList()
            return List(triples.size / 3) { i -> RaidMoment(triples[i * 3], triples[i * 3 + 1], triples[i * 3 + 2] != 0) }
        }
    }
}
