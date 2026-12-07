package com.ditto.runeraid.tournament

import com.ditto.runeraid.rules.ArenaRoomEnd

/**
 * One hit of a watched match as the host reports it (`TourneyHit`): slots 0 / 1 are the match's sides, [card] the card
 * index, [damage] the damage dealt. Flags decide which line [Watch.hitLine] writes.
 * Phase 7 (2v2): [aimed], set only when a partner's Guard Ally took the hit (`TourneyHit.aimed_slot`): the hero the caster
 * aimed at; [target] is then the guard, who lost the HP. Null for every other hit (and always in 1v1).
 */
data class WatchHit(
    val caster: Int, val target: Int, val card: Int, val damage: Int,
    val weakness: Boolean, val blocked: Boolean, val reflected: Boolean, val knockedOut: Boolean,
    val poison: Boolean, val selfCast: Boolean, val aimed: Int? = null,
)

/**
 * One partner card of a watched 2v2 match as the host reports it (`TourneyAssist`, the shared `ArenaRoomEvent.Assist`):
 * [caster] cast [card] (wire id) on its partner [target]. [healed]: HP gained; [power]: power points gained after the
 * cap; [revived] / [shielded] / [guarded]: what the card did. Flags decide which line [Watch.assistLine] writes.
 */
data class WatchAssist(
    val caster: Int, val target: Int, val card: Int, val healed: Int, val power: Int,
    val revived: Boolean, val shielded: Boolean, val guarded: Boolean,
)

/**
 * The hit-line templates: {caster}, {target}, {card}, {n} (damage); [weak] wraps a finished line as {line}.
 * [winsByForfeit] (phase 6): the result line of a forfeited match, {name} the winner.
 * Phase 7 (2v2): the partner-card lines ({caster}, {target}) and the team result lines ({team} a team name, "Vex & Mara").
 */
data class WatchText(
    val hit: String, val weak: String, val blocked: String, val reflected: String,
    val poison: String, val self: String, val knockout: String,
    val winsByForfeit: String,
    val heals: String, val shields: String, val guards: String, val givesPower: String, val revives: String,
    val teamWins: String, val teamWinsByForfeit: String,
    /** Phase 7: a hit a Guard Ally took, {target} the guard and {aimed} the hero it covered ([Watch.hitLine]). */
    val guardedHit: String,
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
        heals = "{caster} heals {target}",
        shields = "{caster} shields {target}",
        guards = "{caster} guards {target}",
        givesPower = "{caster} gives {target} power",
        revives = "{caster} revives {target}",
        teamWins = "{team} win",
        teamWinsByForfeit = "{team} win by forfeit",
        guardedHit = "{target} takes {caster}'s {card} for {aimed}: {n}",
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

    /**
     * The result line of a watched 2v2 match (phase 7): "{team} win", or "{team} win by forfeit" for
     * [ArenaRoomEnd.FORFEIT], with [teamName] the winning team's ([TeamName.of]). Null for a tie or with no winner.
     */
    fun teamResultLine(how: ArenaRoomEnd, teamName: String?, text: WatchText = Watch.text): String? {
        val name = teamName ?: return null
        if (how == ArenaRoomEnd.REPLAY) return null
        return (if (how == ArenaRoomEnd.FORFEIT) text.teamWinsByForfeit else text.teamWins).replace("{team}", name)
    }

    /**
     * The neutral line for a partner card [a] (phase 7). Order: revived, guarded, shielded, power gained, HP healed;
     * nothing gained (a heal at full HP, a gift onto a full bar) reads as the plain cast line, "{caster} casts {card}".
     */
    fun assistLine(a: WatchAssist, casterName: String, targetName: String, cardName: String, text: WatchText = Watch.text): String {
        val template = when {
            a.revived -> text.revives
            a.guarded -> text.guards
            a.shielded -> text.shields
            a.power > 0 -> text.givesPower
            a.healed > 0 -> text.heals
            else -> text.self
        }
        return template.replace("{caster}", casterName).replace("{target}", targetName).replace("{card}", cardName)
    }

    /**
     * The neutral line for [hit]. Order: knockout, self-cast, poison, blocked, reflected, else hit (wrapped when a weak spot).
     * Phase 7: a hit a Guard Ally took ([WatchHit.aimed] set, [aimedName] the covered hero's name) reads
     * [WatchText.guardedHit] in place of the plain hit line ("Mara takes Vex's Fireball for Tess: 12").
     */
    fun hitLine(
        hit: WatchHit, casterName: String, targetName: String, cardName: String, text: WatchText = Watch.text,
        aimedName: String? = null,
    ): String {
        fun fill(t: String) = t.replace("{caster}", casterName).replace("{target}", targetName)
            .replace("{card}", cardName).replace("{n}", hit.damage.toString()).replace("{aimed}", aimedName ?: "")
        return when {
            hit.knockedOut -> fill(text.knockout)
            hit.selfCast -> fill(text.self)
            hit.poison -> fill(text.poison)
            hit.blocked -> fill(text.blocked)
            hit.reflected -> fill(text.reflected)
            else -> {
                val line = fill(if (hit.aimed != null && aimedName != null) text.guardedHit else text.hit)
                if (hit.weakness) text.weak.replace("{line}", line) else line
            }
        }
    }
}
