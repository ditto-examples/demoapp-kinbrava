@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package com.ditto.runeraid.rules

import kotlinx.cinterop.*
import kotlin.native.ref.createCleaner
import runeraid.native.*

internal actual class NativeWitness actual constructor(private val shadow: NativeArenaHero) {
    private val witness = requireNotNull(rr_witness_create(shadow.hero))
    @Suppress("unused")
    private val cleanup = createCleaner(witness) { rr_witness_destroy(it) }
    private fun Boolean.bit() = if (this) 1 else 0
    actual fun verified(): Boolean =
        rr_witness_verified(witness) != 0
    actual fun dispute(): String? =
        rr_witness_dispute(witness)?.toKString()
    actual fun sent(id: Int, card: Int, multiplier: Float, now: Long): Unit =
        rr_witness_sent(witness,id.toUInt(),card,multiplier,now)
    actual fun answered(id: Int, damage: Int, weak: Boolean, reflected: Int, now: Long): Unit =
        rr_witness_answered(witness,id.toUInt(),cValue { this.damage = damage; this.weak = weak.bit(); this.reflected = reflected },now)
    actual fun cast(seq: Int, at: Long, id: Int, card: Int, now: Long): Unit =
        rr_witness_cast(witness,seq.toUInt(),at,id.toUInt(),card,now)
    actual fun took(seq: Int, at: Long, id: Int, damage: Int, weak: Boolean, ko: Boolean, blocked: Boolean, reflected: Int, now: Long): IntArray =
        rr_witness_took(witness,seq.toUInt(),at,id.toUInt(),cValue {
            this.damage = damage; this.weak = weak.bit(); this.knocked_out = ko.bit(); this.blocked = blocked.bit(); this.reflected = reflected
        },now).useContents { intArrayOf(this.damage,this.weak,knocked_out,this.blocked,this.reflected) }
    actual fun record(seq: Int, at: Long, id: Int, now: Long): Unit =
        rr_witness_record(witness,seq.toUInt(),at,id.toUInt(),now)
    actual fun end(seq: Int, at: Long, dead: Boolean, ms: Long, counter: Int, hp: Int, now: Long, offset: Long, known: Boolean): LongArray =
        rr_witness_end(witness,seq.toUInt(),at,cValue {
            stamp.ms = ms; stamp.counter = counter; this.dead = dead.bit(); hp_per_mille = hp
        },now,offset,known.bit()).useContents { longArrayOf(stamp.ms,stamp.counter.toLong(),this.dead.toLong(),hp_per_mille.toLong()) }
    actual fun replayAt(at: Long): Long =
        rr_witness_replay_at(witness,at)
}
