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
        return (defend ?: attackPick(cards, power, setOfNotNull(opponentGlow)))?.wireId
    }

    /**
     * The card [slot] casts now in a host-run room, from its own [view] (its hand and power; the others' state), or null
     * to wait. Cast it at [target]. In 1v1 the same choice as the hand form above.
     */
    fun pick(view: ArenaRoomView, slot: Int): Int? {
        val me = view.heroes.getOrNull(slot) ?: return null
        observe(me.hand)
        val power = me.powerMilli / 1000.0
        val cards = me.hand.mapNotNull { balance.cardByWireId(it) }.filter { it.cost <= power }
        val partner = partnerOf(view, slot)
        val revive = if (partner != null) cards.firstOrNull { it.revive && target(view, slot, it.wireId) == partner } else null
        val defend = if (me.hpPerMille < 500 && !me.shielded) cards.firstOrNull { !it.isAttack && target(view, slot, it.wireId) == slot } else null
        val support = if (partner != null) cards.firstOrNull { !it.isAttack && target(view, slot, it.wireId) == partner } else null
        val glows = opponents(view, slot).filter { view.heroes[it].glowing }.map { view.heroes[it].weakness }.toSet()
        return (revive ?: defend ?: support ?: attackPick(cards, power, glows))?.wireId
    }

    /**
     * Who [slot] casts [cardWireId] at (plan phase 7, Decision 7), or null when the card has no good target now:
     * - an attack: the standing opponent whose glowing weakness the card's element hits, else the standing opponent with
     *   the lowest HP share (ties: the lower slot); never a knocked-out one;
     * - Revive: the partner when knocked out;
     * - with a standing partner: Heal when the partner is under half HP and lower than me; Divine Shield or Guard Ally
     *   when an opponent would aim at the partner (the partner's weakness glows, or its HP share is below mine: what this
     *   rule's attacks aim at; the room shows no aim) and it isn't already shielded or guarded; Mana Gift when the
     *   partner's power is under half;
     * - otherwise me for a card with a self form (`self`, `allyOrSelf`), else null.
     */
    fun target(view: ArenaRoomView, slot: Int, cardWireId: Int): Int? {
        val card = balance.cardByWireId(cardWireId) ?: return null
        val me = view.heroes.getOrNull(slot) ?: return null
        if (card.isAttack) {
            val standing = opponents(view, slot)
            val weak = standing.filter { view.heroes[it].glowing && card.element != null && view.heroes[it].weakness == card.element }
            return weak.ifEmpty { standing }.minWithOrNull(compareBy({ view.heroes[it].hpPerMille }, { it }))
        }
        val selfForm = if (card.target == CardTarget.CASTER || card.target == CardTarget.ALLY_OR_SELF) slot else null
        val partner = partnerOf(view, slot) ?: return if (card.target == CardTarget.ALLY) null else selfForm
        val mate = view.heroes[partner]
        if (card.revive) return partner.takeIf { mate.knockedOut }
        if (mate.knockedOut || card.target == CardTarget.CASTER) return selfForm
        val aimedAt = mate.glowing || mate.hpPerMille < me.hpPerMille
        val forPartner = when {
            card.soloHealPct > 0 || card.healCatch -> mate.hpPerMille < 500 && mate.hpPerMille < me.hpPerMille
            card.guardMs > 0 -> aimedAt && !mate.guarded
            card.blockMs > 0 -> aimedAt && !mate.shielded
            card.powerGift > 0 -> mate.powerMilli < balance.power.max * 500
            else -> false
        }
        return if (forPartner) partner else selfForm
    }

    /** Where a tap sends [cardWireId] in a host-run 2v2 match ([TapAim]); null for a card this balance doesn't know. */
    fun tapAim(cardWireId: Int): TapAim? {
        val card = balance.cardByWireId(cardWireId) ?: return null
        return when {
            card.isAttack -> TapAim.OPPONENT
            card.revive -> TapAim.REVIVE
            card.target == CardTarget.ALLY -> TapAim.PARTNER
            card.target == CardTarget.ALLY_OR_SELF -> TapAim.ME_OR_PARTNER
            else -> TapAim.ME
        }
    }

    /**
     * [target] from a phone's copy of a four-hero match, [heroes] by slot (the others' hands empty, my partner's power
     * unknown = 0, so Mana Gift reads as wanted). Null unless all four heroes are known.
     */
    fun targetForPhone(heroes: List<PhoneHero>, slot: Int, cardWireId: Int): Int? =
        if (heroes.size != 4) null else target(ArenaRoomView(heroes.map { it.view() }, 0, null), slot, cardWireId)

    /** [pick] (the room-view form) from a phone's copy of a four-hero match, as [targetForPhone]; null unless all four are known. */
    fun pickForPhone(heroes: List<PhoneHero>, slot: Int): Int? =
        if (heroes.size != 4) null else pick(ArenaRoomView(heroes.map { it.view() }, 0, null), slot)

    /** Steps 2–4 of the policy: the glow, a stale attack, the biggest. */
    private fun attackPick(cards: List<CardDef>, power: Double, glows: Set<Element>): CardDef? {
        val attacks = cards.filter { it.isAttack }
        return attacks.firstOrNull { it.element != null && it.element in glows }
            ?: (if (power >= BIG_POWER) attacks.filter { heldCasts(it.wireId) >= staleAfter }.maxByOrNull { heldCasts(it.wireId) } else null)
            ?: (if (power >= BIG_POWER) attacks.maxByOrNull { it.damage } else null)
    }

    /** The other slot of my team in a four-hero view (slots 0–1, 2–3); null in 1v1. */
    private fun partnerOf(view: ArenaRoomView, slot: Int): Int? = if (view.heroes.size == 4 && slot in 0..3) slot xor 1 else null

    /** The standing heroes of the other team, in slot order. */
    private fun opponents(view: ArenaRoomView, slot: Int): List<Int> {
        val half = view.heroes.size / 2
        val myTeam = if (slot < half) 0 else 1
        return view.heroes.indices.filter { (if (it < half) 0 else 1) != myTeam && !view.heroes[it].knockedOut }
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
