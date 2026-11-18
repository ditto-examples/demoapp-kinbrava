package com.ditto.runeraid.rules

/**
 * Player-typed hero names (docs/01-game-design.md, "Names"): shown on the host, teammates' phones
 * and Arena opponents, and sent to every peer in Ditto presence metadata, so keep them short and
 * clean. One rule set for every platform.
 */
object PlayerNames {
    const val MAX_LENGTH = 12

    /** Words a public booth screen must never show (a small starter list; extend as needed). */
    private val blocked = listOf("fuck", "shit", "cunt", "bitch", "nigg", "fag", "rape", "nazi", "whore", "slut", "dick", "cock", "pussy")

    /** Letters, digits, spaces, apostrophes and hyphens; collapsed spaces; at most [MAX_LENGTH] characters. */
    fun clean(raw: String): String {
        val kept = raw.filter { it.isLetterOrDigit() || it == ' ' || it == '\'' || it == '-' }
        val collapsed = kept.trimStart().replace(Regex(" {2,}"), " ")
        return collapsed.take(MAX_LENGTH)
    }

    /** Why a cleaned name can't be used, or null if it's fine. */
    fun problem(name: String): String? {
        val n = name.trim()
        if (n.isEmpty()) return "Give your hero a name"
        val squashed = n.lowercase().filter { it.isLetter() }
            .replace('0', 'o').replace('1', 'i').replace('3', 'e').replace('4', 'a').replace('5', 's')
        if (blocked.any { it in squashed }) return "Pick a different name"
        return null
    }
}
