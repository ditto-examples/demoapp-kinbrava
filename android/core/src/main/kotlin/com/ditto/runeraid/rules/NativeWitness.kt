package com.ditto.runeraid.rules

private object WitnessHandles {
    init { NativeHandles.load() }
    external fun create(hero: NativeArenaHero): Long
    external fun release(handle: Long)
    fun own(owner: NativeWitness, handle: Long) {
        require(handle != 0L)
        NativeHandles.own(owner) { release(handle) }
    }
}
internal class NativeWitness constructor(private val shadow: NativeArenaHero) {
    @JvmField val handle = WitnessHandles.create(shadow)
    init { WitnessHandles.own(this, handle) }
    external fun verified(): Boolean
    external fun dispute(): String?
    external fun sent(id: Int, card: Int, multiplier: Float, now: Long): Unit
    external fun answered(id: Int, damage: Int, weak: Boolean, reflected: Int, now: Long): Unit
    external fun cast(seq: Int, at: Long, id: Int, card: Int, now: Long): Unit
    external fun took(seq: Int, at: Long, id: Int, damage: Int, weak: Boolean, ko: Boolean, blocked: Boolean, reflected: Int, now: Long): IntArray
    external fun record(seq: Int, at: Long, id: Int, now: Long): Unit
    external fun end(seq: Int, at: Long, dead: Boolean, ms: Long, counter: Int, hp: Int, now: Long, offset: Long, known: Boolean): LongArray
    external fun replayAt(at: Long): Long
}
