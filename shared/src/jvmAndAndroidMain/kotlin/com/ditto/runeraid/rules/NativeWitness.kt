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
internal actual class NativeWitness actual constructor(private val shadow: NativeArenaHero) {
    @JvmField val handle = WitnessHandles.create(shadow)
    init { WitnessHandles.own(this, handle) }
    actual external fun verified(): Boolean
    actual external fun dispute(): String?
    actual external fun sent(id: Int, card: Int, multiplier: Float, now: Long): Unit
    actual external fun answered(id: Int, damage: Int, weak: Boolean, reflected: Int, now: Long): Unit
    actual external fun cast(seq: Int, at: Long, id: Int, card: Int, now: Long): Unit
    actual external fun took(seq: Int, at: Long, id: Int, damage: Int, weak: Boolean, ko: Boolean, blocked: Boolean, reflected: Int, now: Long): IntArray
    actual external fun record(seq: Int, at: Long, id: Int, now: Long): Unit
    actual external fun end(seq: Int, at: Long, dead: Boolean, ms: Long, counter: Int, hp: Int, now: Long, offset: Long, known: Boolean): LongArray
    actual external fun replayAt(at: Long): Long
}
