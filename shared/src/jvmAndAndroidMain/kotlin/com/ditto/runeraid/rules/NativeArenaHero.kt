package com.ditto.runeraid.rules

import java.lang.ref.PhantomReference
import java.lang.ref.ReferenceQueue
import java.util.concurrent.ConcurrentHashMap

// Android versions before API 33 have no java.lang.ref.Cleaner.
internal object NativeHandles {
    private val queue = ReferenceQueue<Any>()
    private val handles = ConcurrentHashMap<PhantomReference<Any>, () -> Unit>()
    init {
        System.loadLibrary("rrrules")
        Thread({
            while (true) {
                val ref = queue.remove()
                handles.remove(ref)?.invoke()
                ref.clear()
            }
        }, "Arena rules cleanup").apply { isDaemon = true; start() }
    }
    fun own(owner: Any, release: () -> Unit) { handles[PhantomReference(owner, queue)] = release }
    fun load() = Unit
}
private object NativeHeroes {
    init { NativeHandles.load() }
    external fun create(config: LongArray, cards: LongArray, deck: IntArray, weaknesses: IntArray, start: Long): Long
    private external fun release(handle: Long)
    fun own(owner: NativeArenaHero, handle: Long) {
        require(handle != 0L) { "Invalid Arena hero configuration" }
        NativeHandles.own(owner) { release(handle) }
    }
}

internal actual class NativeArenaHero actual constructor(config: LongArray, cards: LongArray, deck: IntArray, weaknesses: IntArray, start: Long) {
    @JvmField val handle = NativeHeroes.create(config, cards, deck, weaknesses, start)
    init { NativeHeroes.own(this, handle) }
    actual external fun hp(): Int
    actual external fun damage(): Int
    actual external fun weaknessHits(): Int
    actual external fun attack(card: Int): Int
    actual external fun cast(card: Int, now: Long, payOnly: Int): Int
    actual external fun weakTo(card: Int, now: Long): Int
    actual external fun record(card: Int, damage: Int, weak: Int, reflected: Int, now: Long): Unit
    actual external fun voidKnockout(): Unit
    actual external fun voidBlow(damage: Int, weak: Int): Unit
    actual external fun knockout(now: Long): Unit
    actual external fun heal(pct: Int, now: Long): Int
    actual external fun shield(duration: Long, now: Long): Unit
    actual external fun gift(points: Int, now: Long): Int
    actual external fun revive(pct: Int, now: Long): Int
    actual external fun tick(now: Long): Int
    actual external fun snapshot(now: Long): IntArray
    actual external fun land(card: Int, multiplier: Float, now: Long, weak: Int): IntArray
    actual external fun hand(): IntArray
}
