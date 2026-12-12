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
 *
 * Host-run matches (1v1 and 2v2, `MatchRun`) use the room-view form, [pick] (view, slot) with [target] (plan phase 7,
 * Decision 7). In a 1v1 room it picks exactly what the 1v1 form above picks. In 2v2 it adds, in this order: Revive a
 * knocked-out partner first; defend with a card whose [target] is me; then a partner card whose [target] is the partner;
 * then the steps 2–4 above, with the glow of any standing opponent.
 */
/**
 * Where a card goes in a host-run 2v2 match (plan phase 7, Decision 9; [ArenaBot.tapAim]): an attack at an opponent; an
 * `ally` card at the partner ([REVIVE]: only a knocked-out one); a `self` card at me; an `allyOrSelf` card
 * ([ME_OR_PARTNER]) at me when tapped (a tapped Heal heals me, Decision 2) and at the partner when dragged there.
 */
enum class TapAim { OPPONENT, PARTNER, REVIVE, ME, ME_OR_PARTNER }

/**
 * One hero as a phone sees it in a host-run match (`TourneyState`): its own hand and power, nobody else's (0 / empty).
 * [weakness] is the element's wire word ("fire"). [ArenaBot.targetForPhone] / [ArenaBot.pickForPhone] read it, so Swift
 * needn't build Kotlin enums.
 */
data class PhoneHero(
    val hp: Int, val maxHp: Int, val powerMilli: Int, val hand: List<Int>, val weakness: String, val glowing: Boolean,
    val knockedOut: Boolean, val shielded: Boolean = false, val guarded: Boolean = false,
) {
    internal fun view() = ArenaHeroView(
        hp, maxHp, powerMilli, hand, Element.entries.firstOrNull { it.name.equals(weakness, ignoreCase = true) } ?: Element.PHYSICAL,
        glowing, knockedOut, shielded = shielded, guarded = guarded,
    )
}

class ArenaBot(private val balance: Balance, val staleAfter: Int = STALE_AFTER_CASTS) {
    private fun Boolean.bit() = if (this) 1 else 0
    private val native = NativeArenaBot(balance.cards.flatMap { c ->
        val aim = when {
            c.isAttack -> 0
            c.target == CardTarget.CASTER -> 1
            c.target == CardTarget.ALLY -> 2
            c.target == CardTarget.ALLY_OR_SELF -> 3
            else -> 4
        }
        val support = when {
            c.soloHealPct > 0 || c.healCatch -> 1
            c.guardMs > 0 -> 2
            c.blockMs > 0 -> 3
            c.powerGift > 0 -> 4
            else -> 0
        }
        listOf(c.wireId, c.cost, c.damage, c.element?.ordinal ?: -1, aim, c.revive.bit(), support)
    }.toIntArray(), balance.power.max, staleAfter)

    fun heldCasts(cardWireId: Int): Int = native.held(cardWireId)

    fun pick(hand: List<Int>, powerMilli: Int, hpPerMille: Int, shielded: Boolean, opponentGlow: Element?): Int? {
        val views = intArrayOf(hpPerMille, powerMilli, -1, 0, shielded.bit(), 0,
            1000, 0, opponentGlow?.ordinal ?: -1, 0, 0, 0)
        return native.pick(views, 0, hand.toIntArray(), true).takeIf { it >= 0 }
    }

    private fun fields(view: ArenaRoomView) = IntArray(view.heroes.size * 6).also { out ->
        view.heroes.forEachIndexed { i, h ->
            val j = i * 6
            out[j] = h.hpPerMille
            out[j + 1] = h.powerMilli
            out[j + 2] = if (h.glowing) h.weakness.ordinal else -1
            out[j + 3] = h.knockedOut.bit()
            out[j + 4] = h.shielded.bit()
            out[j + 5] = h.guarded.bit()
        }
    }

    fun pick(view: ArenaRoomView, slot: Int): Int? {
        val me = view.heroes.getOrNull(slot) ?: return null
        return native.pick(fields(view), slot, me.hand.toIntArray(), false).takeIf { it >= 0 }
    }

    fun target(view: ArenaRoomView, slot: Int, cardWireId: Int): Int? =
        native.target(fields(view), slot, cardWireId).takeIf { it >= 0 }

    fun tapAim(cardWireId: Int): TapAim? = TapAim.entries.getOrNull(native.tap(cardWireId))

    /**
     * [target] from a phone's copy of a four-hero match, [heroes] by slot (the others' hands empty, my partner's power
     * unknown = 0, so Mana Gift reads as wanted). Null unless all four heroes are known.
     */
    fun targetForPhone(heroes: List<PhoneHero>, slot: Int, cardWireId: Int): Int? =
        if (heroes.size != 4) null else target(ArenaRoomView(heroes.map { it.view() }, 0, null), slot, cardWireId)

    /** [pick] (the room-view form) from a phone's copy of a four-hero match, as [targetForPhone]; null unless all four are known. */
    fun pickForPhone(heroes: List<PhoneHero>, slot: Int): Int? =
        if (heroes.size != 4) null else pick(ArenaRoomView(heroes.map { it.view() }, 0, null), slot)

    /** Swift: the glow by its Kotlin name ("FIRE"), so the Swift side needn't build a Kotlin enum. */
    fun pickByGlowName(hand: List<Int>, powerMilli: Int, hpPerMille: Int, shielded: Boolean, opponentGlow: String?): Int? =
        pick(hand, powerMilli, hpPerMille, shielded, Element.entries.firstOrNull { it.name == opponentGlow })

    companion object {
        /** Power from which the bot spends on attacks without a weakness to aim at. */
        const val BIG_POWER = 6.0
        /** Chosen with `./gradlew :shared:simulateArena` (docs/arena-sim.md, tuning notes). */
        const val STALE_AFTER_CASTS = 5
    }
}
