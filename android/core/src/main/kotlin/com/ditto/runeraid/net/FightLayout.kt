package com.ditto.runeraid.net

/** Presentation helpers for the player fight screen. Pure and unit tested. Swift twin: `FightLayout.swift` in RRFormat (same vectors). */

/** A card's frame kind, from its `element` in balance.json. */
enum class CardKind {
    Steel, Fire, Ice, Gold, Poison, Support;

    /** Static helpers (FightScreen.kt): `CardKind.pictureArt`, `CardKind.tag`. */
    companion object
}

/** physical→steel, fire→fire, ice→ice, holy→gold, poison→poison; null or unknown→support. */
fun cardKindOf(element: String?): CardKind = when (element) {
    "physical" -> CardKind.Steel
    "fire" -> CardKind.Fire
    "ice" -> CardKind.Ice
    "holy" -> CardKind.Gold
    "poison", "nature" -> CardKind.Poison
    "shadow" -> CardKind.Support
    else -> CardKind.Support
}

/** The fight screen's sections, top to bottom. */
enum class FightSection {
    Header, Message, Monsters, Party, Cards, Belt, You;

    companion object {
        val portrait: List<FightSection> = listOf(Header, Message, Monsters, Party, Cards, Belt, You)
        val wideLeft: List<FightSection> = listOf(Monsters)
        val wideRight: List<FightSection> = listOf(Message, Party, Cards, Belt, You)
    }
}

/** A card can be dropped on the "you" strip when its target is `self` or `allyOrSelf`. */
fun canDropOnYou(target: String?): Boolean = target == "self" || target == "allyOrSelf"
