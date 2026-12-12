package com.ditto.runeraid.rules

/** What a monster's weakness glow shows at one moment. */
@kotlinx.serialization.Serializable
data class WeaknessState(
    /** The element whose slot we're in (glowing or dark). */
    val element: Element,
    /** True during the glow part; a hit with [element] is then a weakness hit. */
    val glowing: Boolean,
    /** Host time when the glow next turns on or off. */
    val nextChangeAtMs: Long,
)

/**
 * Weakness windows: each element glows for glowMs, goes dark for darkMs, then the next
 * element starts. The cycle starts at [cycleStartMs] (spawn time, optionally offset).
 */
object Weakness {
    fun at(nowMs: Long, cycleStartMs: Long, weaknesses: List<Element>, balance: WeaknessBalance): WeaknessState =
        rule("weakness", "nowMs" arg nowMs, "cycleStartMs" arg cycleStartMs, "elements" arg weaknesses, "weakness" arg balance)

    /** True when [element] hits the glowing weakness. */
    fun isWeaknessHit(element: Element, nowMs: Long, cycleStartMs: Long, weaknesses: List<Element>, balance: WeaknessBalance): Boolean {
        val s = at(nowMs, cycleStartMs, weaknesses, balance)
        return s.glowing && s.element == element
    }
}
