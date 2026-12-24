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
    external fun create(balance: ByteArray, classId: ByteArray, deck: ByteArray, start: Long): Long
    private external fun release(handle: Long)
    fun own(owner: NativeArenaHero, handle: Long) {
        require(handle != 0L) { "Invalid Arena hero configuration" }
        NativeHandles.own(owner) { release(handle) }
    }
}

internal class NativeArenaHero(balance: ByteArray, classId: ByteArray, deck: ByteArray, start: Long) {
    @JvmField val handle = NativeHeroes.create(balance, classId, deck, start)
    init { NativeHeroes.own(this, handle) }
    external fun seal(now: Long)
    external fun acceptsRegen(card: Int): Boolean
    external fun refusal(card: Int, now: Long): String?
    external fun effects(now: Long): String
    external fun hp(): Int
    external fun damage(): Int
    external fun weaknessHits(): Int
    external fun attack(card: Int): Int
    external fun cast(card: Int, now: Long, payOnly: Int): Int
    external fun weakTo(card: Int, now: Long): Int
    external fun record(card: Int, damage: Int, weak: Int, reflected: Int, now: Long): Unit
    external fun voidKnockout(): Unit
    external fun voidBlow(damage: Int, weak: Int): Unit
    external fun knockout(now: Long): Unit
    external fun heal(pct: Int, now: Long): Int
    external fun shield(duration: Long, now: Long): Unit
    external fun gift(points: Int, now: Long): Int
    external fun revive(pct: Int, now: Long): Int
    external fun tick(now: Long): Int
    external fun snapshot(now: Long): IntArray
    external fun land(card: Int, multiplier: Float, now: Long, weak: Int): IntArray
    external fun hand(): IntArray
}
