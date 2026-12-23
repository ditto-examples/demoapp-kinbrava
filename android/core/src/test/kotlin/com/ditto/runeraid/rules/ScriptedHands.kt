package com.ditto.runeraid.rules

/** Combat scenarios queue specific cards by name, so deal them in catalog order.
 * Production draws are exercised by DeckExpansionTest and the bot simulations. */
internal val scriptedHands by lazy {
    // The original combat transcripts also rely on these starting hit points.
    val hp = mapOf("warrior" to 420, "mage" to 300, "cleric" to 300, "rogue" to 250)
    val b = Balance.default
    b.copy(effects = b.effects.copy(quickWeight = 0), classes = b.classes.map {
        if (it.id !in setOf("warrior", "mage", "cleric", "rogue")) it else it.copy(
            arenaHp = hp.getValue(it.id),
            deck = it.deck.take(6),
            arenaDeck = it.arenaDeck.take(if (it.id == "mage") 5 else 6),
            arena2v2Deck = it.arena2v2Deck.take(when (it.id) { "mage" -> 5; "cleric" -> 7; else -> 6 })
        )
    })
}
