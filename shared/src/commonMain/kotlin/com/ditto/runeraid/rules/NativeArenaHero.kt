package com.ditto.runeraid.rules

internal expect class NativeArenaHero(config: LongArray, cards: LongArray, deck: IntArray, weaknesses: IntArray, start: Long) {
    fun hp(): Int
    fun damage(): Int
    fun weaknessHits(): Int
    fun attack(card: Int): Int
    fun cast(card: Int, now: Long, payOnly: Int): Int
    fun weakTo(card: Int, now: Long): Int
    fun record(card: Int, damage: Int, weak: Int, reflected: Int, now: Long): Unit
    fun voidKnockout(): Unit
    fun voidBlow(damage: Int, weak: Int): Unit
    fun knockout(now: Long): Unit
    fun heal(pct: Int, now: Long): Int
    fun shield(duration: Long, now: Long): Unit
    fun gift(points: Int, now: Long): Int
    fun revive(pct: Int, now: Long): Int
    fun tick(now: Long): Int
    fun snapshot(now: Long): IntArray
    fun land(card: Int, multiplier: Float, now: Long, weak: Int): IntArray
    fun hand(): IntArray
}
