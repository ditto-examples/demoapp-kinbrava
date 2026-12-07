package com.ditto.runeraid.tournament

/**
 * The 2v2 duel screen's own words (phase 7, Task 6), shared by both phones: [castOn] is the screen-reader action on each
 * hero's card, one per playable card ("Cast Heal on Mara"; {card} a card name, {name} a hero name); [guarded] the chip
 * of a hero whose partner's Guard Ally is up; [knockedOut] a knocked-out hero's chip in the party column (Android; iOS's
 * party chips already say it, `ArenaChip.statuses`). Swift reaches them through `TourneyPhoneText` (the player app's adapter).
 */
data class TeamDuelText(val castOn: String, val guarded: String, val knockedOut: String)

object TeamDuel {
    val text = TeamDuelText(
        castOn = "Cast {card} on {name}",
        guarded = "GUARDED",
        knockedOut = "KNOCKED OUT",
    )

    /** "Cast {card} on {name}" filled in. */
    fun castOn(cardName: String, heroName: String, text: TeamDuelText = TeamDuel.text): String =
        text.castOn.replace("{card}", cardName).replace("{name}", heroName)
}
