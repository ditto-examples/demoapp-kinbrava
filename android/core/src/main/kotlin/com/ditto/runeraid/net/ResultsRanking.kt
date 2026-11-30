package com.ditto.runeraid.net

/**
 * The room results table's stars and ranks, per column (damage, healing, saves). A star marks the top value
 * (ties share it; a column of zeros has none). A rank is 1 + the heroes above you ("#1 DAMAGE"; ties share
 * it); nothing done has no rank. Twin of RRFormat's `ResultsRanking`.
 */
object ResultsRanking {
    fun stars(values: List<Int>): List<Boolean> {
        val top = values.maxOrNull() ?: return emptyList()
        return values.map { top > 0 && it == top }
    }

    fun rank(values: List<Int>, index: Int): Int? {
        val v = values.getOrNull(index) ?: return null
        if (v <= 0) return null
        return 1 + values.count { it > v }
    }

    /**
     * This phone's rank line, only the real ranks ("#1 DAMAGE · #2 HEALING"); null when the hero did nothing in
     * any column (the row already shows the zeros).
     */
    fun rankLine(damage: List<Int>, healing: List<Int>, saves: List<Int>, index: Int): String? =
        listOf(damage to "DAMAGE", healing to "HEALING", saves to "SAVES")
            .mapNotNull { (values, name) -> rank(values, index)?.let { "#$it $name" } }
            .takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

/**
 * The "+N" on the power bar when a room starts after the results: what the bar's whole-point number gains,
 * from the power the host held during the results ([heldTenths], as the last State said) plus
 * `raid.betweenRoomPower`, capped at [maxPower]. Twin of RRFormat's `PowerRefill`.
 */
object PowerRefill {
    fun amount(heldTenths: Int, maxPower: Int, betweenRoomPower: Int): Int {
        val after = minOf(maxPower * 10, heldTenths + betweenRoomPower * 10)
        return (after / 10 - heldTenths / 10).coerceAtLeast(0)
    }
}
