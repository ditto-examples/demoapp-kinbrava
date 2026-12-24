package com.ditto.runeraid.bot

import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.BotSkillDef
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.rules.HeroLife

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
    val setups: String = "",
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
    val regenTicks: Int = 0,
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
    private val native = NativeRaidBot(balance.nativeJsonBytes, skill.ordinal, classId, seed, noMistakes, false)

    var ignoreRecovery = false
        set(value) {
            native.call(BotOp.IGNORE_RECOVERY, a = value.word())
            field = value
        }

    var lastWasCounter = false
        private set

    fun newRaid() { native.call(BotOp.RESET_BRAIN) }
    fun decide(view: BotView): BotMove = requireNotNull(move(BotOp.DECIDE, view))
    fun counter(view: BotView): BotMove? = move(BotOp.COUNTER, view)
    fun resultsMove(view: BotView): BotMove = requireNotNull(move(BotOp.RESULTS_MOVE, view))
    fun wantsLoot(view: BotView): Boolean = native.call(BotOp.WANTS_LOOT, view.nowMs, fields = view.fields())[0] != 0L

    private fun move(op: BotOp, view: BotView): BotMove? {
        val data = native.call(op, view.nowMs, fields = view.fields())
        lastWasCounter = data[6] != 0L
        return when (data[0].toInt()) {
            -1 -> null
            0 -> BotMove.Wait
            1 -> BotMove.CastCard(data[1].toInt(), data[2].slotOrNull(), data[3].slotOrNull())
            2 -> BotMove.UseItem(data[1].toInt(), data[3].slotOrNull())
            3 -> BotMove.Grab(data[1].toInt())
            4 -> BotMove.Catch(data[4] != 0L, Float.fromBits(data[5].toInt()))
            5 -> BotMove.Interrupt(data[2].toInt())
            else -> error("Unknown Raid bot move")
        }
    }

    fun reactionMs(): Long = native.call(BotOp.REACTION)[0]
    fun readMs(): Long = native.call(BotOp.READ)[0]
    fun dragMs(): Long = native.call(BotOp.DRAG)[0]
    fun nextInt(bound: Int): Int = native.call(BotOp.RANDOM, a = bound.toLong())[0].toInt()
}
