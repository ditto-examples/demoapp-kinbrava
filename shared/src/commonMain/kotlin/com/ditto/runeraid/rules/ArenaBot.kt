package com.ditto.runeraid.rules

/**
 * The Arena auto-play bot's card choice (`RR_AUTOPLAY` / `--ez autoPlay true` in a 1v1 match, and `ArenaSim`): one
 * policy for every caller. Kotlin `ArenaClient.autoPlayTick` and `ArenaSim` call it directly; Swift's `ArenaClient`
 * calls it through `ArenaRulesProvider.makeBot`. The clients keep the pacing (one cast per 1.5 s at most).
 *
 * In order, among the affordable cards in hand:
 * 1. below 50 % HP and not shielded: the first non-attack (defend);
 * 2. an attack of the opponent's glowing weakness;
 * 3. at [BIG_POWER]+ power, an attack that has sat in the hand for [staleAfter] of my own casts (the longest held;
 *    so a cheap jab such as Shield Bash or Radiant Mark is played instead of waiting forever behind bigger attacks);
 * 4. at [BIG_POWER]+ power, the biggest attack.
 *
 * One instance per hero per match: it remembers how long each card has been in the hand by watching the hand change
 * between picks (every cast replaces a card), so it needs no other hook.
 */
class ArenaBot(private val balance: Balance, val staleAfter: Int = STALE_AFTER_CASTS) {
    private var lastHand: List<Int>? = null
    /** Card wire id → how many of my casts it has stayed in the hand. */
    private var held: Map<Int, Int> = emptyMap()

    /** How many of my casts [cardWireId] has sat in the hand (0 for a card just drawn); for tests. */
    fun heldCasts(cardWireId: Int): Int = held[cardWireId] ?: 0

    /** The card to cast now (its wire id), or null to wait. [hand]: the hand's wire ids, in order. */
    fun pick(hand: List<Int>, powerMilli: Int, hpPerMille: Int, shielded: Boolean, opponentGlow: Element?): Int? {
        observe(hand)
        val power = powerMilli / 1000.0
        val cards = hand.mapNotNull { balance.cardByWireId(it) }.filter { it.cost <= power }
        val defend = if (hpPerMille < 500 && !shielded) cards.firstOrNull { !it.isAttack } else null
        val attacks = cards.filter { it.isAttack }
        val pick = defend
            ?: attacks.firstOrNull { it.element != null && it.element == opponentGlow }
            ?: (if (power >= BIG_POWER) attacks.filter { heldCasts(it.wireId) >= staleAfter }.maxByOrNull { heldCasts(it.wireId) } else null)
            ?: (if (power >= BIG_POWER) attacks.maxByOrNull { it.damage } else null)
        return pick?.wireId
    }

    /** Swift: the glow by its Kotlin name ("FIRE"), so the Swift side needn't build a Kotlin enum. */
    fun pickByGlowName(hand: List<Int>, powerMilli: Int, hpPerMille: Int, shielded: Boolean, opponentGlow: String?): Int? =
        pick(hand, powerMilli, hpPerMille, shielded, Element.entries.firstOrNull { it.name == opponentGlow })

    private fun observe(hand: List<Int>) {
        val last = lastHand
        if (last == hand) return
        // A cast replaced a card: every card still in the hand has sat through one more of my casts.
        held = hand.associateWith { if (last != null && it in last) (held[it] ?: 0) + 1 else 0 }
        lastHand = hand
    }

    companion object {
        /** Power from which the bot spends on attacks without a weakness to aim at. */
        const val BIG_POWER = 6.0
        /** Chosen with `./gradlew :shared:simulateArena` (docs/arena-sim.md, tuning notes). */
        const val STALE_AFTER_CASTS = 5
    }
}
