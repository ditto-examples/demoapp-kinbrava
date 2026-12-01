package com.ditto.runeraid.net

/**
 * The phone's PvP Tournament test switch, `--es tourney register|create|solo|join:CODE` (this launch only, never saved;
 * AGENTS.md): what the phone does on the Tournament screen at launch. The join code is upper-cased and trimmed here;
 * whether it is a valid code is the shared rule's call (`Registration.joinCheck`), so a typo reaches the same line a
 * person would see. Twin of RRFormat `TourneySwitch.phone` (same vectors, `TournamentSwitchTest`).
 */
object TournamentSwitch {
    sealed class Phone {
        data object Register : Phone()
        data object Create : Phone()
        data object Solo : Phone()
        data class Join(val code: String) : Phone()
    }

    /** null for anything else, and for `join:` with no code. */
    fun phone(value: String?): Phone? = when (value) {
        null -> null
        "register" -> Phone.Register
        "create" -> Phone.Create
        "solo" -> Phone.Solo
        else -> if (!value.startsWith("join:")) null
        else value.removePrefix("join:").trim(::isSwiftWhitespace).uppercase().takeIf { it.isNotEmpty() }?.let { Phone.Join(it) }
    }

    /** Swift's `CharacterSet.whitespaces`: tab and every Unicode space separator (Zs: space, NBSP, em space…), not newlines. */
    private fun isSwiftWhitespace(c: Char): Boolean = c == '\t' || Character.getType(c) == Character.SPACE_SEPARATOR.toInt()
}
