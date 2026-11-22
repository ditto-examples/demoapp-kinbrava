package com.ditto.runeraid.bot

import com.ditto.runeraid.rules.AbilityKind
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.BotSkillDef
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.CardTarget
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.rules.HeroLife
import com.ditto.runeraid.rules.SeededRng

/**
 * Bot skill levels (docs/superpowers/specs/2026-11-18-demo-bots-design.md). Numbers live in
 * `balance.json` under `bots.skills`. MASHER is the simulator's baseline: the first affordable
 * card at the first monster, nothing else.
 */
enum class BotSkill { MASHER, CASUAL, GOOD, EXPERT;

    fun def(balance: Balance): BotSkillDef {
        val s = requireNotNull(balance.bots) { "balance.json has no bots block" }.skills
        return when (this) { MASHER -> s.masher; CASUAL -> s.casual; GOOD -> s.good; EXPERT -> s.expert }
    }
}

/** A monster as the bot sees it (from State). [glow] is the element glowing now, null when dark. */
data class BotMonster(
    val index: Int,
    val alive: Boolean,
    val hpPct: Int,
    val glow: Element?,
    val frozen: Boolean,
    val poisoned: Boolean,
    val marked: Boolean,
    /** The telegraphed ability this monster is winding up (null = none). */
    val abilityWireId: Int? = null,
    /** Milliseconds until it lands (as of [BotView.nowMs]). */
    val abilityMsLeft: Long = 0,
    /** The hero slot a charge is aimed at; -1 = everyone (a slam); null when nothing winds up. */
    val abilityTarget: Int? = null,
    val boss: Boolean = false,
    /** What the ability would deal one hero uncountered (difficulty and enrage applied; 0 = unknown). */
    val abilityDamage: Int = 0,
    /** The monster's wire id (State's `MonsterState.id`; 0 = unknown). */
    val wireId: Int = 0,
)

/** A seated hero as the bot sees it (from State.heroes). */
data class BotHero(
    val slot: Int,
    val hp: Int,
    val maxHp: Int,
    val life: HeroLife,
    val away: Boolean,
    /** Block or dodge already up. */
    val shielded: Boolean = false,
    /** Taunting: draws the next charge. */
    val taunting: Boolean = false,
    /** A teammate's Guard Ally is on this hero (charges only; slams aren't guardable). */
    val guarded: Boolean = false,
) {
    /** Some defence is up (block, dodge or guard). */
    val covered: Boolean get() = shielded || guarded
    val hpPct: Int get() = if (maxHp <= 0) 0 else hp * 100 / maxHp
}

/** Everything the brain decides from: the bot's picture of the room right now. */
data class BotView(
    val nowMs: Long,
    val mySlot: Int,
    val monsters: List<BotMonster>,
    val heroes: List<BotHero>,
    /** Card wire ids held, in order. */
    val hand: List<Int>,
    val powerMilli: Int,
    /** Belt potions (loot wire ids). */
    val belt: List<Int>,
    /** Unclaimed loot ids on the floor. */
    val loot: List<Int>,
    /** A heal catch waiting for this bot's answer. */
    val catchId: Int?,
    val catchDeadlineMs: Long,
    /** This hero's Interrupt for the run is unused. */
    val interruptReady: Boolean = false,
    /** Signature abilities kill outright on this difficulty (Hard). */
    val lethalSignatures: Boolean = false,
)

/** One decision. [CastCard.monster] / [CastCard.heroSlot]: the target (both null = the card's default). */
sealed interface BotMove {
    data class CastCard(val cardWireId: Int, val monster: Int?, val heroSlot: Int?) : BotMove
    /** A belt potion on [heroSlot] (null = yourself). */
    data class UseItem(val itemWireId: Int, val heroSlot: Int?) : BotMove
    data class Grab(val lootId: Int) : BotMove
    data class Catch(val success: Boolean, val accuracy: Float) : BotMove
    /** Spend the run's Interrupt on [monster]'s telegraph (sent as a Cast with `raid.interruptWireId`). */
    data class Interrupt(val monster: Int) : BotMove
    data object Wait : BotMove
}

/**
 * The shared bot brain: one decision at a time from a [BotView], by the spec's priorities:
 * answer a catch; counter a telegraph (see [counter]); save an unconscious teammate; heal someone low; land a weakness hit; finish a
 * combo; shield or dodge when low; otherwise the best-value attack. Potions are taken on a Treasure room's results
 * ([resultsMove]), never in a fight. Mistakes: with the skill's chance a good move (save, heal, weakness, combo) is passed over
 * and the next priority is tried. [noMistakes] turns mistakes off (tests).
 */
class BotBrain(
    private val balance: Balance,
    val skill: BotSkill,
    val classId: String,
    seed: Long,
    private val noMistakes: Boolean = false,
) {
    private val rng = SeededRng(seed)
    private val def = skill.def(balance)
    private val bots = requireNotNull(balance.bots)
    private val classHasSaves = balance.heroClass(classId).deck.any { balance.card(it).let { c -> c.revive || c.healCatch } }

    /** Per monster: the telegraph (ability wire id) seen, and whether this brain let it through (a mistake). */
    private val telegraphs = mutableMapOf<Int, Pair<Int, Boolean>>()
    /** A hit on me nobody could counter: drink a Health Potion once it has landed. */
    private var potionAfter = false
    /** A slam was winding up: heal the party (Holy Nova) once it has landed. */
    private var slamSeen = false
    /** Per teammate slot: when this brain last put Guard Ally on them outside a telegraph. */
    private val guardedAtMs = mutableMapOf<Int, Long>()
    /**
     * Simulator only (a human-like table): this recovery went unnoticed, so it gets no Interrupt or freeze. The
     * simulator sets it per recovery for the whole table.
     */
    var ignoreRecovery = false
    /** Monster wire ids whose once-per-fight recovery this brain has seen come up (its Interrupt is free again). */
    private val recoveriesSeen = mutableSetOf<Int>()

    /** A new raid (or the old one is over): per-raid memory starts over. A brain lives for a whole app session. */
    fun newRaid() {
        recoveriesSeen.clear()
    }

    /** The last [decide] or [counter] answered a telegraph (the player lets it cut in on a move being made). */
    var lastWasCounter = false
        private set

    fun decide(view: BotView): BotMove {
        lastWasCounter = false
        val me = view.heroes.firstOrNull { it.slot == view.mySlot } ?: return BotMove.Wait
        if (me.life != HeroLife.UP) return BotMove.Wait
        val cards = view.hand.mapNotNull { balance.cardByWireId(it) }
        val living = view.monsters.filter { it.alive }
        if (skill == BotSkill.MASHER) return mash(view, cards, living)

        // 1. Answer a heal catch.
        if (view.catchId != null && view.nowMs < view.catchDeadlineMs) {
            val success = rng.nextInt(100) < def.catchSuccessPct
            val acc = def.catchAccuracyMin + rng.nextDouble() * (def.catchAccuracyMax - def.catchAccuracyMin)
            return BotMove.Catch(success, if (success) acc.toFloat() else 0f)
        }
        counter(view)?.let { return it }
        val mates = view.heroes.filter { it.slot != view.mySlot && !it.away && it.life != HeroLife.DEAD }
        fun affordable(c: CardDef) = view.powerMilli >= c.cost * 1000
        fun card(pred: (CardDef) -> Boolean) = cards.firstOrNull { pred(it) && affordable(it) }
        val potion = balance.loot.firstOrNull { it.healPct > 0 && it.wireId in view.belt }

        // 2. Save an unconscious teammate.
        if (def.saves) {
            mates.filter { it.life == HeroLife.UNCONSCIOUS }.minByOrNull { it.slot }?.let { down ->
                if (!mistake()) {
                    card { it.revive }?.let { return BotMove.CastCard(it.wireId, null, down.slot) }
                    card { it.healCatch }?.let { return BotMove.CastCard(it.wireId, null, down.slot) }
                    potion?.let { return BotMove.UseItem(it.wireId, down.slot) }
                }
            }
        }
        // 3. Heal (or shield) someone low. Low yourself, with no teammate lower: a Heal that may go on you (allyOrSelf).
        val lowMate = mates.filter { it.life == HeroLife.UP && it.hpPct < bots.healBelowPct }.minByOrNull { it.hpPct }
        if (me.hpPct < bots.healBelowPct && (lowMate == null || me.hpPct <= lowMate.hpPct)) {
            card { it.healCatch && it.target in SELF_TARGETS }?.let { if (!mistake()) return BotMove.CastCard(it.wireId, null, null) }
        }
        lowMate?.let { low ->
            if (!mistake()) {
                card { it.healCatch }?.let { return BotMove.CastCard(it.wireId, null, low.slot) }
                if (!low.covered) {
                    card { it.blockMs > 0 && it.target in ALLY_TARGETS }?.let { return BotMove.CastCard(it.wireId, null, low.slot) }
                    // Guard a low teammate at most once per GUARD_REPEAT_MS (not over and over while they stay low).
                    val last = guardedAtMs[low.slot]
                    if (last == null || view.nowMs - last >= GUARD_REPEAT_MS) {
                        card { it.guardMs > 0 }?.let { guardedAtMs[low.slot] = view.nowMs; return BotMove.CastCard(it.wireId, null, low.slot) }
                    }
                }
            }
        }

        // Power a Cleric keeps back for a save (attacks only), while there's a teammate to save.
        val reserve = if (classHasSaves && mates.isNotEmpty()) def.reservePower * 1000 else 0
        fun attackable(c: CardDef) = c.isAttack && c.damage > 0 && affordable(c) && view.powerMilli - c.cost * 1000 >= reserve

        // After a slam: Holy Nova heals the whole party (when someone is hurt).
        if (slamSeen && view.monsters.none { it.abilityWireId != null }) {
            slamSeen = false
            if (living.isNotEmpty() && view.heroes.any { it.life == HeroLife.UP && !it.away && it.hp < it.maxHp }) {
                card { it.isAttack && it.partyHealPct > 0 }?.let { return BotMove.CastCard(it.wireId, null, null) }
            }
        }
        // 4. Land a weakness hit while the glow lasts.
        if (living.isNotEmpty()) {
            val weak = living.flatMap { m -> cards.filter { c -> attackable(c) && !c.targetsAll && (c.alwaysWeakness || (m.glow != null && c.element == m.glow)) }.map { m to it } }
                .maxByOrNull { (_, c) -> c.damage }
            if (weak != null && !mistake()) return BotMove.CastCard(weak.second.wireId, weak.first.index, null)
        }
        // 5. Finish a combo a teammate set up.
        if (def.combos && living.isNotEmpty()) {
            val combo = living.firstNotNullOfOrNull { m ->
                val c = when {
                    m.frozen -> cards.firstOrNull { attackable(it) && it.element == Element.PHYSICAL } // Shatter
                        ?: cards.firstOrNull { attackable(it) && it.element == Element.FIRE } // Steam Burst
                    m.poisoned -> cards.firstOrNull { attackable(it) && it.element == Element.FIRE } // Toxic Flare
                    m.marked -> cards.filter { attackable(it) && !it.targetsAll }.maxByOrNull { it.damage } // Judgment
                    else -> null
                }
                c?.let { m to it }
            }
            if (combo != null && !mistake()) return BotMove.CastCard(combo.second.wireId, if (combo.second.targetsAll) null else combo.first.index, null)
        }
        // 6. Shield or dodge when low.
        if (me.hpPct < bots.lowHpPct && !me.covered) {
            card { (it.blockMs > 0 || it.dodgeMs > 0) && it.target in SELF_TARGETS }?.let { return BotMove.CastCard(it.wireId, null, null) }
            potion?.let { return BotMove.UseItem(it.wireId, null) }
        }
        // 7. Otherwise the best-value attack (all-target cards count every living monster).
        if (living.isNotEmpty()) {
            val best = cards.filter { attackable(it) }.maxWithOrNull(compareBy<CardDef> { it.damage * (if (it.targetsAll) living.size else 1) }.thenBy { -it.cost })
            if (best != null) {
                val target = if (best.targetsAll) null else living.minByOrNull { it.hpPct }!!.index
                return BotMove.CastCard(best.wireId, target, null)
            }
            // Out of power: a Surge Potion refills it.
            balance.loot.firstOrNull { it.refillPower && it.wireId in view.belt }?.takeIf { view.powerMilli < 2000 }
                ?.let { return BotMove.UseItem(it.wireId, null) }
        }
        // Potions are never on the floor during a fight: they come with a Treasure room's results ([resultsMove]).
        return BotMove.Wait
    }

    /**
     * On the results screen (between rooms) the only move is taking a Treasure potion: a bot level with `grabsLoot`
     * takes the first one left while its belt has room.
     */
    fun resultsMove(view: BotView): BotMove = if (wantsLoot(view)) BotMove.Grab(view.loot.first()) else BotMove.Wait

    /** This bot would still take a potion: its level grabs loot, it is up, one is on the floor, and the belt has room. */
    fun wantsLoot(view: BotView): Boolean =
        def.grabsLoot && view.loot.isNotEmpty() && view.belt.size < balance.raid.beltSlots &&
            view.heroes.firstOrNull { it.slot == view.mySlot }?.life == HeroLife.UP

    /**
     * The answer to a telegraph, or null. A charge on me: my own block or dodge, else Interrupt if it
     * is a signature or would knock me out ([BotMonster.abilityDamage] ≥ my HP, or a lethal signature), else freeze the monster, else a Health Potion once it lands. A
     * charge on a teammate: Guard Ally, Divine Shield or Taunt (Interrupt only if it would knock them out), else
     * freeze. A slam: my own block or dodge, else Interrupt a signature, else freeze. A counter is only
     * planned when it can land in time (this skill's slowest reaction and drag, plus a margin);
     * Casual needs at least a second. The mistake chance is rolled once per telegraph. MASHER never
     * counters.
     */
    fun counter(view: BotView): BotMove? {
        lastWasCounter = false
        if (skill == BotSkill.MASHER) return null
        val me = view.heroes.firstOrNull { it.slot == view.mySlot }?.takeIf { it.life == HeroLife.UP } ?: return null
        telegraphs.keys.retainAll(view.monsters.filter { it.alive && it.abilityWireId != null }.map { it.index }.toSet())
        telegraphs.entries.removeAll { (i, t) -> view.monsters[i].abilityWireId != t.first }
        val m = view.monsters.firstOrNull { it.alive && it.abilityWireId != null && !it.frozen }
        val ability = m?.abilityWireId?.let { balance.ability(it) }
        val potion = balance.loot.firstOrNull { it.healPct > 0 && it.wireId in view.belt }
        if (m == null || ability == null) {
            // The hit landed (or the telegraph is gone): drink the potion promised for it.
            if (potionAfter && view.monsters.none { it.abilityWireId != null }) {
                potionAfter = false
                if (potion != null && me.hp < me.maxHp) return counted(BotMove.UseItem(potion.wireId, null))
            }
            return null
        }
        val wire = ability.wireId
        if (ability.kind == AbilityKind.HEAL) recoveriesSeen += m.wireId
        val seen = telegraphs[m.index]
        val ignoring = seen?.second ?: mistake().also { telegraphs[m.index] = wire to it }
        if (ignoring) return null
        if (skill == BotSkill.CASUAL && m.abilityMsLeft < CASUAL_MIN_LEFT_MS) return null

        val held = view.hand.mapNotNull { balance.cardByWireId(it) }
        val cards = held.filter { view.powerMilli >= it.cost * 1000 }
        val dragMs = def.reactionMaxMs + BotPlayer.PRESS_MS + bots.dragMaxMs + COUNTER_MARGIN_MS
        /** A counter card held but not yet affordable that the power refill pays for in time to drag it. */
        fun affordableInTime(c: CardDef): Boolean {
            val missing = c.cost * 1000L - view.powerMilli
            if (missing <= 0) return false
            val refill = balance.power.refillPerSecond
            if (refill <= 0 || skill == BotSkill.CASUAL) return false // Casual doesn't plan its power ahead
            return m.abilityMsLeft - missing / refill >= dragMs
        }
        val tapMs = def.reactionMaxMs + BotPlayer.TAP_MS + COUNTER_MARGIN_MS
        val canDrag = m.abilityMsLeft >= dragMs
        val canTap = m.abilityMsLeft >= tapMs
        val freezeIt = if (canDrag) cards.firstOrNull { it.isAttack && it.freezeMs > 0 }
            ?.let { BotMove.CastCard(it.wireId, if (it.targetsAll) null else m.index, null) } else null
        // A boss healing itself (Executive Recovery): Interrupt it, else freeze it (the wind-up stands still) and keep
        // hitting. It hurts nobody, so never a shield.
        if (ability.kind == AbilityKind.HEAL) {
            if (ignoreRecovery) return null
            val move = (if (view.interruptReady && canTap) BotMove.Interrupt(m.index) else null) ?: freezeIt
            return move?.let(::counted)
        }
        val slam = ability.kind == AbilityKind.SLAM || m.abilityTarget == -1
        if (slam) slamSeen = true
        /** The hit would knock [hero] out: a signature on a lethal difficulty, or at least as much damage as they have HP. */
        fun lethalFor(hero: BotHero) = (ability.signature && view.lethalSignatures) || (m.abilityDamage > 0 && m.abilityDamage >= hero.hp)
        // A taunter takes the charge, whoever it names.
        val onMe = slam || m.abilityTarget == view.mySlot || (me.taunting && ability.kind == AbilityKind.CHARGE)
        val interrupt = if (view.interruptReady && canTap) BotMove.Interrupt(m.index) else null
        val freeze = freezeIt
        // Against a boss with a recovery still to come, the Interrupt is kept for it: spent on another move only to
        // save this bot itself from a knockout.
        val keepForRecovery = m.wireId !in recoveriesSeen && balance.monsters.firstOrNull { it.wireId == m.wireId }?.recovery != null

        val move: BotMove? = if (onMe) {
            // Already blocking or dodging (a guard covers a charge, not a slam): covered.
            if (me.shielded || (!slam && me.guarded)) return null
            val guard = if (canDrag) cards.firstOrNull { (it.blockMs > 0 || it.dodgeMs > 0) && it.target in SELF_TARGETS }
                ?.let { BotMove.CastCard(it.wireId, null, null) } else null
            guard
                ?: interrupt?.takeIf { if (keepForRecovery) lethalFor(me) else ability.signature || lethalFor(me) }
                ?: freeze
                // Save power: my block or dodge comes affordable in time.
                ?: BotMove.Wait.takeIf { held.any { (it.blockMs > 0 || it.dodgeMs > 0) && it.target in SELF_TARGETS && affordableInTime(it) } }
                ?: run { if (potion != null && !slam) potionAfter = true; null }
        } else {
            val mate = view.heroes.firstOrNull { it.slot == m.abilityTarget && it.life == HeroLife.UP && !it.away }
            if (mate == null || mate.covered || view.heroes.any { it.taunting && it.life == HeroLife.UP }) null
            else {
                // Guard Ally sends the guard their share of the teammate's hit; a taunter takes the hit as it lands
                // on them (a lethal signature: at least the taunter's own max HP). Not when that knocks me out.
                val guardShare = m.abilityDamage * balance.effects.guardDamagePct / 100
                val guardOk = m.abilityDamage <= 0 || guardShare < me.hp
                val tauntHit = if (ability.signature && view.lethalSignatures) maxOf(m.abilityDamage, me.maxHp) else m.abilityDamage
                val tauntOk = tauntHit <= 0 || tauntHit < me.hp
                val help = if (!canDrag) null else
                    cards.firstOrNull { it.guardMs > 0 && guardOk }?.let { BotMove.CastCard(it.wireId, null, mate.slot) }
                        ?: cards.firstOrNull { it.blockMs > 0 && it.target in ALLY_TARGETS }?.let { BotMove.CastCard(it.wireId, null, mate.slot) }
                        ?: cards.firstOrNull { it.tauntMs > 0 && tauntOk }?.let { BotMove.CastCard(it.wireId, null, null) }
                help ?: interrupt?.takeIf { !keepForRecovery && lethalFor(mate) } ?: freeze
                    // Save power: Guard Ally, an ally shield or Taunt comes affordable in time.
                    ?: BotMove.Wait.takeIf { held.any { ((it.guardMs > 0 && guardOk) || (it.tauntMs > 0 && tauntOk) || (it.blockMs > 0 && it.target in ALLY_TARGETS)) && affordableInTime(it) } }
            }
        }
        return move?.let(::counted)
    }

    private fun counted(move: BotMove): BotMove { lastWasCounter = true; return move }

    /** The button-masher: the first affordable attack in hand at the first living monster. */
    private fun mash(view: BotView, cards: List<CardDef>, living: List<BotMonster>): BotMove {
        val first = living.firstOrNull() ?: return BotMove.Wait
        val c = cards.firstOrNull { it.isAttack && view.powerMilli >= it.cost * 1000 } ?: return BotMove.Wait
        return BotMove.CastCard(c.wireId, if (c.targetsAll) null else first.index, null)
    }

    private fun mistake(): Boolean = !noMistakes && rng.nextInt(100) < def.mistakePct

    /** A random reaction time for this skill. */
    fun reactionMs(): Long = rng.nextLongInRange(def.reactionMinMs, def.reactionMaxMs)

    /** Room results: how long the bot reads the results before tapping CONTINUE. */
    fun readMs(): Long = rng.nextLongInRange(def.readMinMs, def.readMaxMs)

    /** A random drag time before a cast. */
    fun dragMs(): Long = rng.nextLongInRange(bots.dragMinMs, bots.dragMaxMs)

    fun nextInt(bound: Int): Int = rng.nextInt(bound)

    private companion object {
        val ALLY_TARGETS = setOf(CardTarget.ALLY, CardTarget.ALLY_OR_SELF)
        val SELF_TARGETS = setOf(CardTarget.CASTER, CardTarget.ALLY_OR_SELF)
        /** Room for the network and a stale State when timing a counter. */
        const val COUNTER_MARGIN_MS = 200L
        /** Casual bots only counter with at least this long left. */
        const val CASUAL_MIN_LEFT_MS = 1000L
        /** Guard Ally on a low (not targeted) teammate at most this often. */
        const val GUARD_REPEAT_MS = 12_000L
    }
}
