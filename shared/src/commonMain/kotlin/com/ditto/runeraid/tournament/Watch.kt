package com.ditto.runeraid.tournament

import com.ditto.runeraid.rules.ArenaRoomEnd

/**
 * One hit of a watched match as the host reports it (`TourneyHit`): slots 0 / 1 are the match's sides, [card] the card
 * index, [damage] the damage dealt. Flags decide which line [Watch.hitLine] writes.
 */
data class WatchHit(
    val caster: Int, val target: Int, val card: Int, val damage: Int,
    val weakness: Boolean, val blocked: Boolean, val reflected: Boolean, val knockedOut: Boolean,
    val poison: Boolean, val selfCast: Boolean,
)

/**
 * The hit-line templates: {caster}, {target}, {card}, {n} (damage); [weak] wraps a finished line as {line}.
 * [winsByForfeit] (phase 6): the result line of a forfeited match, {name} the winner.
 */
data class WatchText(
    val hit: String, val weak: String, val blocked: String, val reflected: String,
    val poison: String, val self: String, val knockout: String,
    val winsByForfeit: String,
)

/** Phase 5 watching text, shared by the spectator phone and the booth view (names are hero names, never slots). */
object Watch {
    val text = WatchText(
        hit = "{caster} hits {target} with {card}: {n}",
        weak = "{line} Weak spot!",
        blocked = "{target} blocks {caster}'s {card}",
        reflected = "{target} reflects {caster}'s {card}",
        poison = "Poison hurts {target}: {n}",
        self = "{caster} casts {card}",
        knockout = "{target} is knocked out!",
        winsByForfeit = "{name} wins by forfeit",
    )

    /**
     * The result line of a watched match (spectator phones and the booth, phase 6 Decision 7): "{name} wins by forfeit"
     * for [ArenaRoomEnd.FORFEIT], else [wins] (the screen's own line, `PhoneText.watchWins` / `HostText.boothWins`)
     * filled with [winnerName]. Null for a tie or with no winner: the screen shows its replay line.
     */
    fun resultLine(how: ArenaRoomEnd, winnerName: String?, wins: String, text: WatchText = Watch.text): String? {
        val name = winnerName ?: return null
        if (how == ArenaRoomEnd.REPLAY) return null
        return (if (how == ArenaRoomEnd.FORFEIT) text.winsByForfeit else wins).replace("{name}", name)
    }

    /** The neutral line for [hit]. Order: knockout, self-cast, poison, blocked, reflected, else hit (wrapped when a weak spot). */
    fun hitLine(hit: WatchHit, casterName: String, targetName: String, cardName: String, text: WatchText = Watch.text): String {
        fun fill(t: String) = t.replace("{caster}", casterName).replace("{target}", targetName)
            .replace("{card}", cardName).replace("{n}", hit.damage.toString())
        return when {
            hit.knockedOut -> fill(text.knockout)
            hit.selfCast -> fill(text.self)
            hit.poison -> fill(text.poison)
            hit.blocked -> fill(text.blocked)
            hit.reflected -> fill(text.reflected)
            else -> {
                val line = fill(text.hit)
                if (hit.weakness) text.weak.replace("{line}", line) else line
            }
        }
    }
}
