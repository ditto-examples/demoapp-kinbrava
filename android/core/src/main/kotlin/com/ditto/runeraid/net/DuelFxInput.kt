package com.ditto.runeraid.net

import com.ditto.runeraid.rules.ArenaHitOutcome
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CardDef

/**
 * One raw input for the duel's hit effects, named by hero slot: the shared C++ module `cpp/fx` (`rrfx::Input`) maps it to
 * the effects (Decision 3: one input type for every source), so no effect word or number is typed here. In the Arena (1v1,
 * no slots on the wire) my slot is 0 and the opponent's 1; in a tournament match the slots are the wire's. [label] is the
 * card's catalog name, [element] its element's lowercase name ("" for none). [aimed]: the tournament's `aimed_slot`, -1
 * when absent. [reflected]: the Arena's number, in the tournament 1 = yes. Newest last, at most [MAX], numbered by [seq].
 * Swift twin: RRFormat `DuelFxInput` (Task 8, the same field names).
 */
data class DuelFxInput(
    val seq: Long,
    val source: Source,
    val caster: Int,
    val target: Int,
    val aimed: Int = -1,
    val cardId: Int = 0,
    val label: String = "",
    val element: String = "",
    val amount: Int = 0,
    val weakness: Boolean = false,
    val blocked: Boolean = false,
    val knockedOut: Boolean = false,
    val poison: Boolean = false,
    val siphon: Boolean = false,
    val reflected: Int = 0,
    val selfEffect: SelfEffect = SelfEffect.CAST,
    val healed: Int = 0,
    val power: Int = 0,
    val revived: Boolean = false,
    val shielded: Boolean = false,
    val guarded: Boolean = false,
) {
    /** KNOCK_OUT: a knockout no hit reported (the Arena's state edge past [ArenaKoLatch]), the K.O. alone. */
    enum class Source { ARENA_CAST, ARENA_HIT, SELF_CAST, NO_POWER, TOURNEY_HIT, TOURNEY_ASSIST, KNOCK_OUT }

    /** What a card cast on its caster does, from the card's stats ([selfCast]). */
    enum class SelfEffect { CAST, HEAL, SHIELD }

    companion object {
        /** The inputs a duel keeps (newest last). */
        const val MAX = 32

        /**
         * A tournament hit or partner card as the match client core keeps it (`fxHits`, in fight and watch mode). A card
         * the caster cast on itself is a [Source.SELF_CAST] (its name pops, as the module's tournament self cast does).
         */
        fun of(hit: TourneyWatchHit, cardName: (Int) -> String?, cardElement: (Int) -> String?): DuelFxInput {
            val h = hit.hit
            val label = cardName(h.card).orEmpty()
            val element = cardElement(h.card).orEmpty()
            val a = hit.assist
            if (a != null) return DuelFxInput(
                seq = hit.seq.toLong(), source = Source.TOURNEY_ASSIST, caster = a.caster, target = a.target, cardId = a.card,
                label = label, element = element, healed = a.healed, power = a.power, revived = a.revived,
                shielded = a.shielded, guarded = a.guarded,
            )
            return DuelFxInput(
                seq = hit.seq.toLong(),
                source = if (h.selfCast && !h.poison) Source.SELF_CAST else Source.TOURNEY_HIT,
                caster = h.caster, target = h.target,
                // The module's contract: never aimed == target for an unguarded hit.
                aimed = h.aimed?.takeIf { it >= 0 && it != h.target } ?: -1,
                cardId = h.card, label = label, element = element, amount = h.damage, weakness = h.weakness,
                blocked = h.blocked, knockedOut = h.knockedOut, poison = h.poison, reflected = if (h.reflected) 1 else 0,
            )
        }

        /** [of] with the match's card catalog. */
        fun of(hit: TourneyWatchHit, balance: Balance): DuelFxInput =
            of(hit, { balance.cardByWireId(it)?.name }, { elementOf(balance.cardByWireId(it)) })

        /** A card's element as the module names it: lowercase, "" for none. */
        fun elementOf(card: CardDef?): String = card?.element?.name?.lowercase().orEmpty()

        /**
         * A card [caster] cast on itself, with what it does from its stats (the replay controller's pick): a block, dodge,
         * guard or taunt is a SHIELD; a heal is a HEAL of its percentage of [maxHp] (at least 1); anything else a CAST.
         */
        fun selfCast(seq: Long, caster: Int, card: CardDef, maxHp: Int): DuelFxInput {
            val healPct = card.selfHealPct + card.soloHealPct + card.partyHealPct
            val effect = when {
                card.blockMs > 0 || card.dodgeMs > 0 || card.guardMs > 0 || card.tauntMs > 0 -> SelfEffect.SHIELD
                healPct > 0 -> SelfEffect.HEAL
                else -> SelfEffect.CAST
            }
            return DuelFxInput(
                seq, Source.SELF_CAST, caster, caster, cardId = card.wireId, label = card.name, element = elementOf(card),
                amount = if (effect == SelfEffect.HEAL) selfHealAmount(card, maxHp) else 0, selfEffect = effect,
            )
        }

        /** A self heal's HP: the card's percentage of [maxHp], at least 1. */
        fun selfHealAmount(card: CardDef, maxHp: Int): Int =
            maxOf(1, maxHp * (card.selfHealPct + card.soloHealPct + card.partyHealPct) / 100)

        /** [list] with [inputs] appended, keeping the newest [MAX]. */
        fun append(list: List<DuelFxInput>, inputs: List<DuelFxInput>): List<DuelFxInput> =
            (list + inputs).let { if (it.size > MAX) it.takeLast(MAX) else it }
    }
}

/**
 * The Arena's effect inputs (Task 7): `ArenaClient` appends them to its `UiState.fxInputs` at my cast, at an incoming cast,
 * at the report of my hit, at my self card and the opponent's (their ArenaNote), at NO_POWER and at a knockout no input
 * reported ([ArenaKoLatch.edge]). My slot is 0, the opponent's 1. Numbers every input in order; thread-safe.
 * Swift twin: RRFormat `ArenaFx`.
 */
class ArenaFx {
    private val nextSeq = java.util.concurrent.atomic.AtomicLong(1)

    private fun seq() = nextSeq.getAndIncrement()

    /** My card cast at the opponent: the bolt leaves now. */
    fun myCast(list: List<DuelFxInput>, card: CardDef): List<DuelFxInput> = DuelFxInput.append(list, listOf(
        DuelFxInput(seq(), DuelFxInput.Source.ARENA_CAST, ME, OPPONENT, cardId = card.wireId, label = card.name,
            element = DuelFxInput.elementOf(card)),
    ))

    /** What my cast did, as the opponent's phone reports it ([card] null: a cast this phone no longer knows). */
    fun myHit(list: List<DuelFxInput>, card: CardDef?, hit: ArenaHitOutcome): List<DuelFxInput> =
        DuelFxInput.append(list, listOf(hitInput(ME, OPPONENT, card, hit)))

    /** The opponent's card at me, and what it did here, at once. */
    fun theirCast(list: List<DuelFxInput>, card: CardDef?, hit: ArenaHitOutcome): List<DuelFxInput> =
        DuelFxInput.append(list, listOf(
            DuelFxInput(seq(), DuelFxInput.Source.ARENA_CAST, OPPONENT, ME, cardId = card?.wireId ?: 0,
                label = card?.name.orEmpty(), element = DuelFxInput.elementOf(card)),
            hitInput(OPPONENT, ME, card, hit),
        ))

    /** A card I cast on myself ([DuelFxInput.selfCast]). */
    fun selfCast(list: List<DuelFxInput>, card: CardDef, maxHp: Int): List<DuelFxInput> =
        DuelFxInput.append(list, listOf(DuelFxInput.selfCast(seq(), ME, card, maxHp)))

    /** A card the opponent cast on themselves (their ArenaNote), on their [maxHp]. */
    fun theirSelfCast(list: List<DuelFxInput>, card: CardDef, maxHp: Int): List<DuelFxInput> =
        DuelFxInput.append(list, listOf(DuelFxInput.selfCast(seq(), OPPONENT, card, maxHp)))

    /** [slot] knocked out with no input that said so: the K.O. alone, from the other hero. */
    fun knockOut(list: List<DuelFxInput>, slot: Int): List<DuelFxInput> = DuelFxInput.append(list, listOf(
        DuelFxInput(seq(), DuelFxInput.Source.KNOCK_OUT, if (slot == ME) OPPONENT else ME, slot),
    ))

    /** A card I couldn't afford. */
    fun noPower(list: List<DuelFxInput>, card: CardDef): List<DuelFxInput> = DuelFxInput.append(list, listOf(
        DuelFxInput(seq(), DuelFxInput.Source.NO_POWER, ME, ME, cardId = card.wireId, label = card.name,
            element = DuelFxInput.elementOf(card)),
    ))

    private fun hitInput(caster: Int, target: Int, card: CardDef?, hit: ArenaHitOutcome) = DuelFxInput(
        seq(), DuelFxInput.Source.ARENA_HIT, caster, target, cardId = card?.wireId ?: 0, label = card?.name.orEmpty(),
        element = DuelFxInput.elementOf(card), amount = hit.damage, weakness = hit.weakness, blocked = hit.blocked,
        knockedOut = hit.knockedOut, siphon = card?.siphon == true && hit.damage > 0, reflected = hit.reflected,
    )

    companion object {
        /** The Arena's slots (decision: no slots on its wire). */
        const val ME = 0
        const val OPPONENT = 1
    }
}

/**
 * Task 7 fix 1: the Arena's knockouts drawn once. A knockout an [ArenaFx] hit reported (the module draws its K.O.) latches
 * that slot until [reset] (a new match), so the hero's state turning knocked out later (a later update) draws no second
 * K.O. A knockout no input reported (my own reflected blow) still draws, from the state's edge ([edge]). Thread-safe.
 * Swift twin: RRFormat `ArenaKoLatch` (the same rules and test vectors).
 */
class ArenaKoLatch {
    private val reported = java.util.Collections.synchronizedSet(HashSet<Int>())

    fun reset() = reported.clear()

    /** Notes the knockouts [inputs] report (each hit's target). Passing the same inputs again changes nothing. */
    fun note(inputs: List<DuelFxInput>) {
        for (i in inputs) if (i.knockedOut && i.source == DuelFxInput.Source.ARENA_HIT) reported += i.target
    }

    /** The state's knockout edge for [slot] draws a K.O. only when no input reported that knockout. */
    fun edgeDraws(slot: Int): Boolean = slot !in reported

    /**
     * [slot]'s knockout state went from [was] to [now]: on the edge (not, then knocked out) that no input reported, [list]
     * with one [ArenaFx.knockOut] appended; else null (nothing to add).
     */
    fun edge(list: List<DuelFxInput>, fx: ArenaFx, slot: Int, was: Boolean, now: Boolean): List<DuelFxInput>? =
        if (now && !was && edgeDraws(slot)) fx.knockOut(list, slot) else null
}

/**
 * Final review I1: one change of the Arena's state ([old] to [new]) with the knockouts no input reported added as KNOCK_OUT
 * inputs ([ArenaKoLatch.edge]): `ArenaClient` runs every state change through it (Swift twin: `ArenaClient`'s `me` and
 * `opponent` observers). The inputs [new] adds are noted first, so a knockout reported in the same change draws once.
 */
fun ArenaKoLatch.withKnockOuts(old: ArenaUiState, new: ArenaUiState, fx: ArenaFx): ArenaUiState {
    if (new.fxInputs !== old.fxInputs) note(new.fxInputs)
    var list = new.fxInputs
    edge(list, fx, ArenaFx.ME, old.me?.knockedOut == true, new.me?.knockedOut == true)?.let { list = it }
    edge(list, fx, ArenaFx.OPPONENT, old.opponent?.knockedOut == true, new.opponent?.knockedOut == true)?.let { list = it }
    return if (list === new.fxInputs) new else new.copy(fxInputs = list)
}
