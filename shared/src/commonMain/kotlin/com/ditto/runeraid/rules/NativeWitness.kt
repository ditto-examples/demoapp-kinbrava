package com.ditto.runeraid.rules

internal expect class NativeWitness(shadow: NativeArenaHero) {
    fun verified(): Boolean
    fun dispute(): String?
    fun sent(id: Int, card: Int, multiplier: Float, now: Long): Unit
    fun answered(id: Int, damage: Int, weak: Boolean, reflected: Int, now: Long): Unit
    fun cast(seq: Int, at: Long, id: Int, card: Int, now: Long): Unit
    fun took(seq: Int, at: Long, id: Int, damage: Int, weak: Boolean, ko: Boolean, blocked: Boolean, reflected: Int, now: Long): IntArray
    fun record(seq: Int, at: Long, id: Int, now: Long): Unit
    fun end(seq: Int, at: Long, dead: Boolean, ms: Long, counter: Int, hp: Int, now: Long, offset: Long, known: Boolean): LongArray
    fun replayAt(at: Long): Long
}
