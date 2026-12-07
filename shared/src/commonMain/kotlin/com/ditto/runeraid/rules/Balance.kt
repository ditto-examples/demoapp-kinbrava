package com.ditto.runeraid.rules

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Card and monster elements (docs/01-game-design.md, "Hand"). */
@Serializable
enum class Element {
    @SerialName("physical") PHYSICAL,
    @SerialName("fire") FIRE,
    @SerialName("ice") ICE,
    @SerialName("holy") HOLY,
    @SerialName("poison") POISON,
}

@Serializable
enum class MonsterTier {
    @SerialName("grunt") GRUNT,
    @SerialName("elite") ELITE,
    @SerialName("boss") BOSS,
}

/** Who a card is played on. */
@Serializable
enum class CardTarget {
    /** A monster (Raid) or the opponent (Arena). */
    @SerialName("monster") MONSTER,
    /** A teammate, never yourself. */
    @SerialName("ally") ALLY,
    /** Yourself. Not named SELF: Kotlin/Native would export it as `self` and shadow NSObject's `-self` (endless recursion on Apple). */
    @SerialName("self") CASTER,
    /** A teammate, or yourself when no teammate is picked. */
    @SerialName("allyOrSelf") ALLY_OR_SELF,
}

/** Raid room kinds; a run's rooms come from its [DifficultyProfile], then the boss room. */
@Serializable
enum class RoomKind {
    @SerialName("normal") NORMAL,
    @SerialName("elite") ELITE,
    @SerialName("treasure") TREASURE,
    @SerialName("boss") BOSS,
}

/**
 * What a monster's telegraphed ability does: [CHARGE] is dodged (Shadowstep) or shielded, [SLAM] is a room-wide hit,
 * [HEAL] heals the monster itself (a boss's recovery: hurts nobody; Interrupt cancels it; a freeze delays its wind-up
 * but never stops it from starting).
 */
@Serializable
enum class AbilityKind {
    @SerialName("charge") CHARGE,
    @SerialName("slam") SLAM,
    @SerialName("heal") HEAL,
}

/** A telegraphed monster attack. Signature abilities belong to one boss. */
@Serializable
data class AbilityDef(
    val id: String,
    /** Number used for this ability in stream messages (700s). Never reuse. */
    val wireId: Int,
    val name: String,
    val kind: AbilityKind,
    val damage: Int,
    val signature: Boolean = false,
    /** Its own wind-up (0 = the run profile's `windupMs`); never under `raid.minWindupMs`. */
    val windupMs: Long = 0,
    /** Beats the wind-up is counted in (Always Rock's three-count; 0 = no count). The wind-up divides evenly into them. */
    val counts: Int = 0,
    /** HEAL: starts once the monster is alive and under this % of its max HP (once per fight). */
    val belowPct: Int = 0,
    /** HEAL: sets the monster's HP to this % of its max (rounded down, at least 1; never lowers it). */
    val healToPct: Int = 0,
    /** HEAL: starts no sooner than this after the room's last telegraph ended (a readable beat after a move). */
    val quietBeforeMs: Long = 0,
)

/**
 * One room of a run: its wing (the background it is drawn in) and what kind it is (never BOSS; the boss
 * room follows the listed rooms, in [DifficultyProfile.bossWing] or else the last room's wing).
 */
@Serializable
data class RunRoom(val wing: String, val kind: RoomKind)

/** Everything a difficulty changes: the run's rooms and monsters, monster stats, ability timing, clocks and enrage. */
@Serializable
data class DifficultyProfile(
    val rooms: List<RunRoom>,
    /** The monster group the run's rooms draw from (each monster at most once per run). */
    val group: String,
    /** Id of the run's boss (a monster of [group] with tier boss). */
    val boss: String,
    /** The boss room's wing (background); null = the last listed room's wing. */
    val bossWing: String? = null,
    val hpPct: Int,
    val damagePct: Int,
    val playerDamagePct: Int,
    /** A monster's next ability comes this long (× the bracket's `abilityEveryPct`) after its last one ended. */
    val abilityEveryMs: Long,
    val firstAbilityMs: Long,
    val windupMs: Long,
    /** At least this long with no telegraph after one ends (lands, fizzles or is interrupted), whatever the timers say. */
    val minQuietMs: Long,
    val roomClockMs: Long,
    val bossClockMs: Long,
    /** Past the clock: monster damage ×this %, attack interval ×[enrageAttackPct] %. */
    val enrageDamagePct: Int,
    val enrageAttackPct: Int,
    /** Signature abilities can kill outright (Hard only). */
    val lethalSignature: Boolean,
    /** The boss room holds the boss alone (no grunts beside it, whatever the party size). */
    val bossAlone: Boolean = false,
    /** How long an unconscious hero waits for a save (0 = `raid.reviveWindowMs` for the table's difficulty). */
    val reviveWindowMs: Long = 0,
    /** Per head count: monster HP × this % on top of [hpPct] (a missing size = 100). Ditto Office eases solo with it. */
    val partyHpPct: Map<Int, Int> = emptyMap(),
    /**
     * Per head count: the monsters' ordinary-attack interval × this % (a missing size = 100, the shared bracket's pace).
     * Ditto Office slows Adam against a full table with it; the normal difficulties leave it empty.
     */
    val partyAttackPct: Map<Int, Int> = emptyMap(),
    /** Per head count: the ability interval × this % on top of the bracket's `abilityEveryPct` (a missing size = 100). */
    val partyAbilityPct: Map<Int, Int> = emptyMap(),
) {
    /** The shared bracket for [players], with this profile's per-party pace applied (unchanged when it names no pace for that size). */
    fun bracket(scaling: ScalingBalance, players: Int): BracketBalance {
        val shared = scaling.bracket(players)
        val attack = partyAttackPct[players] ?: 100
        val ability = partyAbilityPct[players] ?: 100
        if (attack == 100 && ability == 100) return shared
        return shared.copy(
            attackEveryMinMs = shared.attackEveryMinMs * attack / 100,
            attackEveryMaxMs = shared.attackEveryMaxMs * attack / 100,
            abilityEveryPct = shared.abilityEveryPct * ability / 100,
        )
    }
}

/** Power bar: 0..max, starts at [start], refills [refillPerSecond] per second. */
@Serializable
data class PowerBalance(val max: Int, val start: Int, val refillPerSecond: Int)

/** Each weakness element glows for [glowMs], then goes dark for [darkMs]; a hit while glowing is ×[multiplier]. */
@Serializable
data class WeaknessBalance(val glowMs: Long, val darkMs: Long, val multiplier: Int, val resistPct: Int)

/** Cross-player combos must land within [windowMs] of the hit that set them up. */
@Serializable
data class ComboBalance(
    val windowMs: Long,
    val shatterMultiplier: Int,
    /** Steam Burst (ice, then fire): bonus damage to every monster. */
    val steamBurstDamage: Int,
    /** Judgment (a hit on another player's Radiant Mark): the mark's bonus becomes this. */
    val judgmentPct: Int,
)

@Serializable
data class EffectsBalance(
    /** Guard Ally: the guard takes this share of the hit. */
    val guardDamagePct: Int,
    /** Arena Taunt: share of the next hit sent back to the attacker. */
    val reflectPct: Int,
    /** Backstab doubles when the monster attacked someone else this recently. */
    val backstabWindowMs: Long,
    val poisonTickMs: Long,
)

/** Heal is caught on the recipient's phone: perfect / caught / missed. */
@Serializable
data class HealBalance(
    val windowMs: Long,
    /** Extra time the host waits for CatchResult before counting a miss. */
    val graceMs: Long,
    val perfectAccuracy: Double,
    val perfectPct: Int,
    val catchPct: Int,
    val missPct: Int,
)

/** The players' pick in the lobby (by vote); sets the revive window (`raid.reviveWindowMs`). Easiest first. */
@Serializable
enum class Difficulty {
    @SerialName("easy") EASY,
    @SerialName("normal") NORMAL,
    @SerialName("hard") HARD;

    companion object {
        /** Majority wins; a tie goes to the easier one; nobody voted = Normal. */
        fun tally(votes: Collection<Difficulty?>): Difficulty {
            val counts = votes.filterNotNull().groupingBy { it }.eachCount()
            val most = counts.values.maxOrNull() ?: return NORMAL
            return entries.first { counts[it] == most }
        }
    }
}

/** Raid flow. */
@Serializable
data class RaidBalance(
    val handSize: Int,
    /**
     * Room results: the longest the results screen after a cleared room stays up. The next room starts
     * sooner when every seated, connected player has continued, or when the host continues.
     */
    val resultsTimeoutMs: Long,
    /**
     * Power every hero gains between rooms (capped at the max). Power is frozen while the results are up,
     * so how long the table reads never changes how strong it starts the next room.
     */
    val betweenRoomPower: Int,
    /** Revive (the cleric's card) brings an unconscious hero back with this share of max HP. */
    val reviveHpPct: Int,
    /** How long an unconscious hero waits for a save before dying, per difficulty. */
    val reviveWindowMs: Map<Difficulty, Long>,
    /** Potions a hero's belt holds. */
    val beltSlots: Int,
    /** How long a disconnected hero's protection bubble shows before the card reads AWAY. */
    val awayShieldMs: Long,
    /** Interrupt is a button, not a card; its wire id must not collide with any card, monster, loot or ability. */
    val interruptWireId: Int,
    val interruptsPerRun: Int,
    /** The shortest a telegraph's warning may be (readable on a phone): every wind-up, phase two included, is at least this. */
    val minWindupMs: Long = 0,
)

@Serializable
data class TreasureBalance(val hpPct: Int, val partyHealPct: Int, val lootMin: Int, val lootMax: Int)

/** Arena: match length, the pre-match countdown, and each hero's weakness glow (on/off). */
@Serializable
data class ArenaBalance(val matchMs: Long, val countdownMs: Long, val glowMs: Long, val darkMs: Long)

/** Per party size: monsters per room and how often they attack. */
@Serializable
data class BracketBalance(
    val players: Int,
    val monstersMin: Int,
    val monstersMax: Int,
    val attackEveryMinMs: Long,
    val attackEveryMaxMs: Long,
    /** Ability interval for this party size, as a % of the difficulty's `abilityEveryMs` (bigger parties get more often). */
    val abilityEveryPct: Int,
)

/** Monster HP × (hpBase + hpPerPlayer × players). */
@Serializable
data class ScalingBalance(val hpBase: Double, val hpPerPlayer: Double, val brackets: List<BracketBalance> = emptyList()) {
    /** The bracket for [players], clamped to the ones defined. */
    fun bracket(players: Int): BracketBalance =
        brackets.lastOrNull { it.players <= players } ?: brackets.first()
}

@Serializable
data class ScoringBalance(
    val monsterKill: Int,
    val eliteKill: Int,
    val weaknessHit: Int,
    val combo: Int,
    val cleanRoom: Int,
    val loot: Int,
    /** Points scored in an elite room are multiplied by this percentage. */
    val eliteRoomPct: Int,
    val bossKill: Int,
    val bossKillPerSecond: Int,
    val bossKillFloor: Int,
    val fullClear: Int,
)

/** One bot skill level (docs/superpowers/specs/2026-11-18-demo-bots-design.md, "Skill levels"). */
@Serializable
data class BotSkillDef(
    /** Each decision waits a random reaction time in this range after the state that prompted it. */
    val reactionMinMs: Long,
    val reactionMaxMs: Long,
    /** Chance (%) of passing over a good move (a weakness window, a combo, a save, a heal). */
    val mistakePct: Int,
    /** Finishes combos teammates set up (Shatter, Toxic Flare, Steam Burst, Judgment). */
    val combos: Boolean,
    /** Saves unconscious teammates (Revive, a heal, a Health Potion). */
    val saves: Boolean,
    /** Cleric: power kept back for a Heal or Revive. */
    val reservePower: Int,
    /** Heal catches: chance (%) of a catch at all, and the accuracy range of one. */
    val catchSuccessPct: Int,
    val catchAccuracyMin: Double,
    val catchAccuracyMax: Double,
    val grabsLoot: Boolean,
    /** Room results: the bot taps CONTINUE after a random reading time in this range. */
    val readMinMs: Long,
    val readMaxMs: Long,
)

@Serializable
data class BotSkillsBalance(val masher: BotSkillDef, val casual: BotSkillDef, val good: BotSkillDef, val expert: BotSkillDef)

/** Demo bots: the shared bot brain's timing and judgment. */
@Serializable
data class BotsBalance(
    /** A card or potion is "dragged" (Aim sent) for this long before it's cast. */
    val dragMinMs: Long,
    val dragMaxMs: Long,
    val aimEveryMs: Long,
    /** With a cast in flight, no new move until its CastResult or this long. */
    val inFlightTimeoutMs: Long,
    /** Heal a teammate under this share of max HP. */
    val healBelowPct: Int,
    /** Shield or dodge when your own HP is under this share. */
    val lowHpPct: Int,
    /** Host bots' hero names ("Bot Mira"). */
    val names: List<String>,
    val skills: BotSkillsBalance,
)

@Serializable
data class HeroClassDef(
    val id: String,
    val name: String,
    val role: String = "",
    val raidHp: Int,
    val arenaHp: Int,
    val powerName: String,
    /** Arena: the elements this hero's portrait glows with, in order. */
    val arenaWeaknesses: List<Element>,
    val deck: List<String>,
    /** The 1v1 Arena deck, complete (docs/01-game-design.md, Arena mode). */
    val arenaDeck: List<String>,
    /**
     * The 2v2 deck (host-run four-hero matches, [ArenaRoom]): the 1v1 deck with partner cards swapped in, the same
     * attacks; it may hold `ally` cards. Empty = the 1v1 deck (minimal test balances).
     */
    val arena2v2Deck: List<String> = emptyList(),
)

@Serializable
data class CardDef(
    val id: String,
    /** Number used for this card in stream messages (Cast.card_id, State.hand). Never reuse. */
    val wireId: Int,
    val name: String,
    val cost: Int,
    /** Null for cards with no element (support cards, Exploit). */
    val element: Element? = null,
    val damage: Int = 0,
    val target: CardTarget = CardTarget.MONSTER,
    /** Freezes the target for this long (0 = no freeze). */
    val freezeMs: Long = 0,
    /** Shatters a frozen target even without a cross-player combo (Shatter Strike). */
    val shatters: Boolean = false,
    /** Hits every monster in the room. */
    val targetsAll: Boolean = false,
    /** Blocks the next hit on the target within this long (Shield Wall, Divine Shield). */
    val blockMs: Long = 0,
    /** Dodges the next hit within this long (Shadowstep). */
    val dodgeMs: Long = 0,
    /** Guard Ally: take the teammate's next hit within this long, at guardDamagePct. */
    val guardMs: Long = 0,
    /** Raid: monsters attack you next within this long. Arena: reflect the next hit. */
    val tauntMs: Long = 0,
    /** Poison: damage per tick for poisonMs. */
    val poisonPerTick: Int = 0,
    val poisonMs: Long = 0,
    /** Radiant Mark: the next hit on the target does +this %. */
    val markPct: Int = 0,
    /** Heal every living hero on your side by this % of their max HP. */
    val partyHealPct: Int = 0,
    /** Heal: the teammate catches it (heal.perfectPct / catchPct / missPct). */
    val healCatch: Boolean = false,
    /**
     * Heal on yourself, where nobody can catch it: heal yourself this % at once (1v1 Arena, and an `allyOrSelf`
     * caught heal cast on yourself in the Raid).
     */
    val soloHealPct: Int = 0,
    /** Arena self-heals. */
    val selfHealPct: Int = 0,
    /** Heal yourself by the damage dealt (Siphon). */
    val siphon: Boolean = false,
    /** Give a teammate this much power (Mana Gift). */
    val powerGift: Int = 0,
    /** Get a knocked-down teammate back up (Revive). */
    val revive: Boolean = false,
    /** ×2 if the target recently attacked someone else (Backstab). */
    val backstab: Boolean = false,
    /** Always counts as a weakness hit (Exploit). */
    val alwaysWeakness: Boolean = false,
    /** Only in the Arena deck. */
    val arenaOnly: Boolean = false,
) {
    val isAttack: Boolean get() = target == CardTarget.MONSTER
}

@Serializable
data class LootDef(
    val id: String,
    val wireId: Int,
    val name: String,
    val healPct: Int = 0,
    val refillPower: Boolean = false,
)

/**
 * A wing is a room background. [weaknesses] are the weakness cycle of the monsters whose home wing it is
 * (the dungeon's); a wing that is only a background (the castle's rooms) has none.
 */
@Serializable
data class WingDef(val id: String, val name: String, val weaknesses: List<Element> = emptyList())

@Serializable
data class MonsterDef(
    val id: String,
    /** Number used for this monster in stream messages (MonsterState.id). Never reuse. */
    val wireId: Int,
    val name: String,
    /** The group it belongs to; a difficulty's run draws only from its group. */
    val group: String,
    /** Home wing: the monster's weaknesses come from it unless it lists its own [weaknesses]. */
    val wing: String? = null,
    /** Its own weakness cycle (overrides the home wing's). */
    val weaknesses: List<Element> = emptyList(),
    val tier: MonsterTier,
    val hp: Int,
    val damage: Int,
    /** Ids of the abilities this monster uses (elites and bosses). */
    val abilities: List<String> = emptyList(),
    /** A boss's own signature ability id. */
    val signature: String? = null,
    /** Id of the monster whose art this placeholder uses. */
    val art: String? = null,
    /** Uses [abilities] in the listed order, round and round (no roll, no signature alternation). */
    val cycleAbilities: Boolean = false,
    /** A HEAL ability this boss uses once per fight when it drops under the ability's `belowPct`; it then enters phase two. */
    val recovery: String? = null,
    /** Phase two: the time between its abilities and the room's quiet gap, as a % of phase one's. */
    val phaseTwoGapPct: Int = 100,
    /** Phase two: each wind-up as a % of phase one's, never under `raid.minWindupMs`. */
    val phaseTwoWindupPct: Int = 100,
)

/** Tournament overrides of [ArenaBalance]: a null keeps today's Arena number. */
@Serializable
data class ArenaOverride(val matchMs: Long? = null, val countdownMs: Long? = null, val glowMs: Long? = null, val darkMs: Long? = null) {
    fun applyTo(a: ArenaBalance) = ArenaBalance(matchMs ?: a.matchMs, countdownMs ?: a.countdownMs, glowMs ?: a.glowMs, darkMs ?: a.darkMs)
}

/** Tournament overrides of one class's PvP numbers: a null keeps today's Arena number. */
@Serializable
data class ClassOverride(val arenaHp: Int? = null) {
    fun applyTo(c: HeroClassDef) = c.copy(arenaHp = arenaHp ?: c.arenaHp)
}

/** Tournament overrides of one card's numbers (same meaning as on [CardDef]): a null keeps today's number. */
@Serializable
data class CardOverride(
    val cost: Int? = null,
    val damage: Int? = null,
    val blockMs: Long? = null,
    val dodgeMs: Long? = null,
    val tauntMs: Long? = null,
    val poisonPerTick: Int? = null,
    val poisonMs: Long? = null,
    val markPct: Int? = null,
    val partyHealPct: Int? = null,
    val soloHealPct: Int? = null,
    val selfHealPct: Int? = null,
) {
    fun applyTo(c: CardDef) = c.copy(
        cost = cost ?: c.cost, damage = damage ?: c.damage, blockMs = blockMs ?: c.blockMs, dodgeMs = dodgeMs ?: c.dodgeMs,
        tauntMs = tauntMs ?: c.tauntMs, poisonPerTick = poisonPerTick ?: c.poisonPerTick, poisonMs = poisonMs ?: c.poisonMs,
        markPct = markPct ?: c.markPct, partyHealPct = partyHealPct ?: c.partyHealPct, soloHealPct = soloHealPct ?: c.soloHealPct,
        selfHealPct = selfHealPct ?: c.selfHealPct,
    )
}

/**
 * balance.json `tournament` (user decision 2026-11-26): the PvP numbers host-run tournament matches ([ArenaRoom]) play
 * with, as overrides of today's Arena numbers, by class id and card id. An empty section (or none) = today's Arena.
 * Only [Balance.forTournament] reads it; the phones' Arena ([ArenaHero] with the plain Balance) and the Raid never do.
 */
@Serializable
data class TournamentBalance(
    val arena: ArenaOverride = ArenaOverride(),
    val classes: Map<String, ClassOverride> = emptyMap(),
    val cards: Map<String, CardOverride> = emptyMap(),
) {
    /** Nothing written: no arena field, no class, no card entry (an entry with no numbers still counts, and is id-checked). */
    val isEmpty: Boolean get() = this == TournamentBalance()
}

/**
 * balance.json `twoVTwo` (phase 7): overrides of the PvP numbers that only four-hero host-run matches play with, the
 * same shape as `tournament`, applied on top of it by [Balance.forTwoVTwo]; plus [arenaReviveHpPct], the HP share
 * (of max) a Revive brings a knocked-out partner back with. The 1v1 Arena, 1v1 tournament matches and the Raid never
 * read it.
 */
@Serializable
data class TwoVTwoBalance(
    val arena: ArenaOverride = ArenaOverride(),
    val classes: Map<String, ClassOverride> = emptyMap(),
    val cards: Map<String, CardOverride> = emptyMap(),
    /** 0 = not set (a minimal test balance); the file sets it, and `validate()` needs 1..100 when a 2v2 deck holds a Revive. */
    val arenaReviveHpPct: Int = 0,
) {
    /** No overrides written ([arenaReviveHpPct] is not an override: it has no 1v1 counterpart). */
    val isEmpty: Boolean get() = arena == ArenaOverride() && classes.isEmpty() && cards.isEmpty()
}

/**
 * Every game number. The only source is `balance/balance.json`; the build embeds it, so
 * [Balance.default] needs no file access on any platform.
 */
@Serializable
data class Balance(
    val version: Int,
    val power: PowerBalance,
    val weakness: WeaknessBalance,
    val combo: ComboBalance,
    val effects: EffectsBalance,
    val heal: HealBalance,
    val raid: RaidBalance,
    val treasure: TreasureBalance,
    val arena: ArenaBalance,
    val scaling: ScalingBalance,
    val scoring: ScoringBalance,
    /** Demo bots (optional so minimal test balances can leave it out). */
    val bots: BotsBalance? = null,
    val classes: List<HeroClassDef>,
    val cards: List<CardDef>,
    val loot: List<LootDef> = emptyList(),
    val abilities: List<AbilityDef> = emptyList(),
    /** Per difficulty: the run's rooms and the numbers (optional so minimal test balances can leave it out). */
    val difficulties: Map<Difficulty, DifficultyProfile> = emptyMap(),
    /**
     * Hidden runs the host turns on for the next run only (`ditto_office`), by id: their own rooms, boss and fixed
     * numbers, whatever the table's difficulty. Their bosses' groups are never a difficulty's, so normal runs never draw them.
     */
    val specialRuns: Map<String, DifficultyProfile> = emptyMap(),
    val wings: List<WingDef>,
    val monsters: List<MonsterDef>,
    /** Host-run tournament overrides of the PvP numbers ([forTournament]); empty = today's Arena. */
    val tournament: TournamentBalance = TournamentBalance(),
    /** Four-hero host-run overrides ([forTwoVTwo]); applied only by [ArenaRoom] with 4 heroes. */
    val twoVTwo: TwoVTwoBalance = TwoVTwoBalance(),
) {
    fun card(id: String): CardDef = cards.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Unknown card: $id")
    fun monster(id: String): MonsterDef = monsters.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Unknown monster: $id")
    fun wing(id: String): WingDef = wings.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Unknown wing: $id")
    fun lootItem(id: String): LootDef = loot.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Unknown loot: $id")
    fun ability(wireId: Int): AbilityDef? = abilities.firstOrNull { it.wireId == wireId }
    fun cardByWireId(wireId: Int): CardDef? = cards.firstOrNull { it.wireId == wireId }
    fun heroClass(id: String): HeroClassDef = classes.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Unknown class: $id")

    /** A monster's weakness cycle: its own, or its home wing's. */
    fun weaknessesOf(monsterId: String): List<Element> = weaknessesOf(monster(monsterId))

    fun weaknessesOf(def: MonsterDef): List<Element> = def.weaknesses.ifEmpty { def.wing?.let { wing(it).weaknesses } ?: emptyList() }

    /** The hidden run whose boss has [monsterWireId] (bots read the run from the boss they see), or null. */
    fun specialRunForBoss(monsterWireId: Int): DifficultyProfile? {
        val m = monsters.firstOrNull { it.wireId == monsterWireId } ?: return null
        return specialRuns.values.firstOrNull { it.boss == m.id }
    }

    /** The art a monster is drawn with: the placeholder's ([MonsterDef.art]) or its own. */
    fun artOf(def: MonsterDef): String = def.art ?: def.id

    /**
     * The numbers a host-run tournament match plays with: this Balance with the [tournament] overrides applied, and the
     * section cleared (so applying it again changes nothing). [ArenaRoom] calls it itself. Everything not named keeps
     * today's value; the Raid numbers are untouched.
     */
    fun forTournament(): Balance {
        if (tournament.isEmpty) return this
        val t = tournament
        return copy(
            arena = t.arena.applyTo(arena),
            classes = classes.map { c -> t.classes[c.id]?.applyTo(c) ?: c },
            cards = cards.map { c -> t.cards[c.id]?.applyTo(c) ?: c },
            tournament = TournamentBalance(),
        )
    }

    /**
     * The numbers a four-hero host-run match plays with: [forTournament], then the [twoVTwo] overrides on top, with the
     * overrides cleared ([TwoVTwoBalance.arenaReviveHpPct] kept), so applying it again changes nothing. [ArenaRoom]
     * calls it itself when it has 4 heroes.
     */
    fun forTwoVTwo(): Balance {
        val base = forTournament()
        val t = twoVTwo
        if (t.isEmpty) return base
        return base.copy(
            arena = t.arena.applyTo(base.arena),
            classes = base.classes.map { c -> t.classes[c.id]?.applyTo(c) ?: c },
            cards = base.cards.map { c -> t.cards[c.id]?.applyTo(c) ?: c },
            twoVTwo = TwoVTwoBalance(arenaReviveHpPct = t.arenaReviveHpPct),
        )
    }

    /** Throws if ids are duplicated, a reference is missing, or a number is out of range. */
    fun validate(): Balance {
        fun dupes(ids: List<String>) = ids.groupBy { it }.filter { it.value.size > 1 }.keys
        require(dupes(cards.map { it.id }).isEmpty()) { "Duplicate card ids: ${dupes(cards.map { it.id })}" }
        require(dupes(monsters.map { it.id }).isEmpty()) { "Duplicate monster ids: ${dupes(monsters.map { it.id })}" }
        require(dupes(classes.map { it.id }).isEmpty()) { "Duplicate class ids: ${dupes(classes.map { it.id })}" }
        require(dupes(wings.map { it.id }).isEmpty()) { "Duplicate wing ids: ${dupes(wings.map { it.id })}" }
        require(dupes(abilities.map { it.id }).isEmpty()) { "Duplicate ability ids: ${dupes(abilities.map { it.id })}" }
        val wireIds = cards.map { it.wireId } + monsters.map { it.wireId } + loot.map { it.wireId } +
            abilities.map { it.wireId } + raid.interruptWireId
        require(dupes(wireIds.map { it.toString() }).isEmpty()) { "Duplicate wire ids: ${dupes(wireIds.map { it.toString() })}" }
        require(wireIds.all { it > 0 }) { "Wire ids must be positive (0 means none)" }
        require(raid.handSize > 0 && raid.resultsTimeoutMs > 0 && raid.betweenRoomPower >= 0 && raid.beltSlots >= 0 && raid.awayShieldMs >= 0) { "Bad raid settings: $raid" }
        require(raid.interruptsPerRun >= 0) { "Bad raid settings: $raid" }
        require(weakness.resistPct in 0..100) { "Bad weakness settings: $weakness" }
        require(raid.reviveHpPct in 1..100) { "Bad raid settings: $raid" }
        require(Difficulty.entries.all { (raid.reviveWindowMs[it] ?: 0) > 0 }) { "Every difficulty needs a revive window: $raid" }
        require(arena.matchMs > 0 && arena.countdownMs >= 0 && arena.glowMs > 0 && arena.darkMs >= 0) { "Bad arena settings: $arena" }
        require(treasure.lootMin in 0..treasure.lootMax && treasure.hpPct in 1..100) { "Bad treasure settings: $treasure" }
        require(effects.poisonTickMs > 0) { "Bad effects: $effects" }
        require(heal.windowMs > 0 && heal.perfectAccuracy in 0.0..1.0) { "Bad heal settings: $heal" }
        require(scaling.brackets.isNotEmpty()) { "No scaling brackets" }
        scaling.brackets.forEach {
            require(it.monstersMin in 1..it.monstersMax && it.attackEveryMinMs in 1..it.attackEveryMaxMs && it.abilityEveryPct > 0) { "Bad bracket: $it" }
        }
        val cardIds = cards.map { it.id }.toSet()
        classes.forEach { c ->
            require(c.arenaWeaknesses.isNotEmpty()) { "Class ${c.id} has no arena weaknesses" }
            c.deck.forEach { require(it in cardIds) { "Class ${c.id} deck names unknown card $it" } }
            c.deck.forEach { require(!card(it).arenaOnly) { "Class ${c.id} Raid deck holds Arena-only card $it" } }
            c.arenaDeck.forEach { require(it in cardIds) { "Class ${c.id} arenaDeck names unknown card $it" } }
            c.arenaDeck.forEach {
                require(it in c.deck || card(it).arenaOnly) { "Class ${c.id} arenaDeck card $it is neither in its Raid deck nor arenaOnly" }
                require(card(it).target != CardTarget.ALLY || card(it).soloHealPct > 0) { "Class ${c.id} arenaDeck card $it targets an ally with no soloHealPct" }
            }
            require(c.arenaDeck.size > raid.handSize) { "Class ${c.id} arenaDeck has ${c.arenaDeck.size} cards, needs more than the hand size ${raid.handSize}" }
            if (c.arena2v2Deck.isNotEmpty()) {
                // The 2v2 deck: known cards of this class (Raid deck or arenaOnly); ally cards are allowed (a partner is there).
                c.arena2v2Deck.forEach { require(it in cardIds) { "Class ${c.id} arena2v2Deck names unknown card $it" } }
                c.arena2v2Deck.forEach { require(it in c.deck || card(it).arenaOnly) { "Class ${c.id} arena2v2Deck card $it is neither in its Raid deck nor arenaOnly" } }
                require(c.arena2v2Deck.size > raid.handSize) { "Class ${c.id} arena2v2Deck has ${c.arena2v2Deck.size} cards, needs more than the hand size ${raid.handSize}" }
                val attacks = c.arenaDeck.count { card(it).isAttack }
                require(c.arena2v2Deck.count { card(it).isAttack } == attacks) { "Class ${c.id} arena2v2Deck needs the same $attacks attacks as its arenaDeck" }
            }
        }
        val arenaAttacks = classes.associate { it.id to it.arenaDeck.count { id -> card(id).isAttack } }
        require(arenaAttacks.values.toSet().size <= 1) { "Every class needs the same number of attacks in its arenaDeck: $arenaAttacks" }
        if (classes.any { c -> c.arena2v2Deck.any { card(it).revive } }) {
            require(twoVTwo.arenaReviveHpPct in 1..100) { "twoVTwo.arenaReviveHpPct must be 1..100 when a 2v2 deck holds a Revive: ${twoVTwo.arenaReviveHpPct}" }
        }
        require(twoVTwo.arenaReviveHpPct in 0..100) { "twoVTwo.arenaReviveHpPct must be 0..100: ${twoVTwo.arenaReviveHpPct}" }
        bots?.let { bt ->
            require(bt.dragMinMs in 1..bt.dragMaxMs && bt.aimEveryMs > 0 && bt.inFlightTimeoutMs > 0 && bt.names.isNotEmpty()) { "Bad bots: $bt" }
            listOf(bt.skills.masher, bt.skills.casual, bt.skills.good, bt.skills.expert).forEach {
                require(it.reactionMinMs in 0..it.reactionMaxMs && it.mistakePct in 0..100 && it.catchSuccessPct in 0..100 &&
                    it.catchAccuracyMin in 0.0..it.catchAccuracyMax && it.catchAccuracyMax <= 1.0 && it.reservePower >= 0 &&
                    it.readMinMs in 0..it.readMaxMs) { "Bad bot skill: $it" }
            }
        }
        require(power.max > 0 && power.start in 0..power.max && power.refillPerSecond >= 0) { "Bad power settings: $power" }
        require(weakness.glowMs > 0 && weakness.darkMs >= 0 && weakness.multiplier >= 1) { "Bad weakness settings: $weakness" }
        require(combo.windowMs >= 0 && combo.shatterMultiplier >= 1) { "Bad combo settings: $combo" }
        cards.forEach {
            require(it.cost in 0..power.max && it.damage >= 0 && it.freezeMs >= 0 && it.poisonPerTick >= 0) { "Bad card: $it" }
            require(it.poisonPerTick == 0 || it.poisonMs > 0) { "Card ${it.id} poisons with no duration" }
            // A caught heal you may cast on yourself lands at once for soloHealPct (you can't catch your own throw).
            require(!it.healCatch || it.target != CardTarget.ALLY_OR_SELF || it.soloHealPct > 0) { "Card ${it.id} heals you with no soloHealPct" }
        }
        val wingIds = wings.map { it.id }.toSet()
        monsters.forEach {
            require(it.hp > 0 && it.group.isNotEmpty() && (it.wing == null || it.wing in wingIds)) { "Bad monster: $it" }
            require(weaknessesOf(it).isNotEmpty()) { "Monster ${it.id} has no weaknesses (its own or its home wing's)" }
        }
        val abilityIds = abilities.map { it.id }.toSet()
        abilities.forEach {
            require(it.damage >= 0 && it.counts >= 0) { "Bad ability: $it" }
            require(it.windupMs == 0L || it.windupMs >= raid.minWindupMs) { "Ability ${it.id} winds up under raid.minWindupMs (${raid.minWindupMs}): $it" }
            require(it.counts == 0 || (it.windupMs > 0 && it.windupMs % it.counts == 0L)) { "Ability ${it.id}: its wind-up must split into its ${it.counts} counts" }
            if (it.kind == AbilityKind.HEAL) {
                require(it.belowPct in 1..99 && it.healToPct in (it.belowPct + 1)..100 && !it.signature && it.quietBeforeMs >= 0) { "Bad heal ability: $it" }
            } else {
                require(it.belowPct == 0 && it.healToPct == 0 && it.quietBeforeMs == 0L) { "Only a heal ability has belowPct / healToPct / quietBeforeMs: $it" }
            }
        }
        monsters.forEach { m ->
            m.abilities.forEach { require(it in abilityIds) { "Monster ${m.id} names unknown ability $it" } }
            m.abilities.forEach { require(abilities.first { a -> a.id == it }.kind != AbilityKind.HEAL) { "Monster ${m.id}: heal $it is a recovery, not a pool ability" } }
            m.signature?.let { require(it in abilityIds && abilities.first { a -> a.id == it }.signature) { "Monster ${m.id} signature $it must be a signature ability" } }
            m.recovery?.let { require(it in abilityIds && abilities.first { a -> a.id == it }.kind == AbilityKind.HEAL) { "Monster ${m.id} recovery $it must be a heal ability" } }
            m.art?.let { require(monsters.any { o -> o.id == it }) { "Monster ${m.id} art names unknown monster $it" } }
            require(m.phaseTwoGapPct in 1..100 && m.phaseTwoWindupPct in 1..100) { "Monster ${m.id}: phase two can only be quicker: $m" }
            require(!m.cycleAbilities || m.abilities.isNotEmpty()) { "Monster ${m.id} cycles no abilities" }
        }
        val maxMonsters = scaling.brackets.maxOf { it.monstersMax }
        fun checkRun(name: String, p: DifficultyProfile, hidden: Boolean) {
            require(p.rooms.isNotEmpty() || (hidden && p.bossWing != null)) { "$name has no rooms" }
            p.rooms.forEach { require(it.wing in wingIds) { "$name room names unknown wing ${it.wing}" } }
            p.bossWing?.let { require(it in wingIds) { "$name boss room names unknown wing $it" } }
            // The boss room follows the listed rooms.
            require(p.rooms.none { it.kind == RoomKind.BOSS }) { "$name: the boss room is implicit, not listed" }
            val boss = monsters.firstOrNull { it.id == p.boss }
            require(boss != null && boss.tier == MonsterTier.BOSS && boss.group == p.group) {
                "$name: boss ${p.boss} must be a boss of group ${p.group}"
            }
            // The run never repeats a monster, so the group must hold enough for the largest party.
            val pool = RunDraw.pool(this, p)
            val elites = p.rooms.count { it.kind == RoomKind.ELITE }
            val grunts = p.rooms.sumOf { if (it.kind == RoomKind.ELITE) maxMonsters - 1 else maxMonsters } + if (p.bossAlone) 0 else maxMonsters - 1
            require(pool.elites.size >= elites) { "$name: group ${p.group} has ${pool.elites.size} elites for $elites elite rooms" }
            require(pool.grunts.size >= grunts) { "$name: group ${p.group} has ${pool.grunts.size} grunts, the largest party needs $grunts" }
            require(p.hpPct > 0 && p.damagePct > 0 && p.playerDamagePct > 0 && p.enrageDamagePct > 0 && p.enrageAttackPct > 0 && p.reviveWindowMs >= 0) { "Bad $name: $p" }
            require(p.abilityEveryMs > 0 && p.firstAbilityMs >= 0 && p.windupMs > 0 && p.minQuietMs >= 0 && p.roomClockMs > 0 && p.bossClockMs > 0) { "Bad $name: $p" }
            require(p.windupMs >= raid.minWindupMs) { "$name winds up under raid.minWindupMs (${raid.minWindupMs})" }
            require(p.partyHpPct.all { (n, pct) -> n >= 1 && pct > 0 }) { "Bad $name partyHpPct: ${p.partyHpPct}" }
            require(p.partyAttackPct.all { (n, pct) -> n >= 1 && pct > 0 }) { "Bad $name partyAttackPct: ${p.partyAttackPct}" }
            require(p.partyAbilityPct.all { (n, pct) -> n >= 1 && pct > 0 }) { "Bad $name partyAbilityPct: ${p.partyAbilityPct}" }
        }
        difficulties.forEach { (d, p) -> checkRun("Difficulty $d", p, hidden = false) }
        val normalGroups = difficulties.values.map { it.group }.toSet()
        specialRuns.forEach { (id, p) ->
            checkRun("Special run $id", p, hidden = true)
            // Hidden: nothing of its group can turn up in a normal run.
            require(p.group !in normalGroups) { "Special run $id: group ${p.group} is also a difficulty's" }
        }
        validateTournament()      // last: a broken base file is reported as itself, not blamed on the tournament section
        validateTwoVTwo()
        return this
    }

    /** The `tournament` section: known ids only, and the overridden Balance passes every check above (decks, costs, ranges). */
    private fun validateTournament() {
        val t = tournament
        if (t.isEmpty) return
        val classIds = classes.map { it.id }.toSet()
        val cardIds = cards.map { it.id }.toSet()
        val arenaCards = classes.flatMap { it.arenaDeck }.toSet()
        t.classes.keys.forEach { require(it in classIds) { "tournament.classes names unknown class $it" } }
        t.cards.keys.forEach {
            require(it in cardIds) { "tournament.cards names unknown card $it" }
            require(it in arenaCards) { "tournament.cards card $it is in no class's arenaDeck" }
        }
        t.classes.forEach { (id, o) -> require(o.arenaHp == null || o.arenaHp > 0) { "tournament.classes $id: arenaHp must be positive" } }
        t.cards.forEach { (id, o) ->
            val longs = listOfNotNull(o.blockMs, o.dodgeMs, o.tauntMs, o.poisonMs)
            val ints = listOfNotNull(o.damage, o.poisonPerTick, o.markPct, o.partyHealPct, o.soloHealPct, o.selfHealPct)
            require(longs.all { it >= 0 } && ints.all { it >= 0 }) { "tournament.cards $id: numbers must not be negative: $o" }
        }
        try {
            forTournament().validate()
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("tournament overrides break a balance rule: ${e.message}", e)
        }
    }

    /** The `twoVTwo` section: known ids only (cards in some class's 2v2 deck), and the overridden Balance passes every check. */
    private fun validateTwoVTwo() {
        val t = twoVTwo
        if (t.isEmpty) return
        val classIds = classes.map { it.id }.toSet()
        val twoVTwoCards = classes.flatMap { it.arena2v2Deck.ifEmpty { it.arenaDeck } }.toSet()
        t.classes.keys.forEach { require(it in classIds) { "twoVTwo.classes names unknown class $it" } }
        t.cards.keys.forEach { require(it in twoVTwoCards) { "twoVTwo.cards card $it is in no class's arena2v2Deck" } }
        t.classes.forEach { (id, o) -> require(o.arenaHp == null || o.arenaHp > 0) { "twoVTwo.classes $id: arenaHp must be positive" } }
        t.cards.forEach { (id, o) ->
            val longs = listOfNotNull(o.blockMs, o.dodgeMs, o.tauntMs, o.poisonMs)
            val ints = listOfNotNull(o.damage, o.poisonPerTick, o.markPct, o.partyHealPct, o.soloHealPct, o.selfHealPct)
            require(longs.all { it >= 0 } && ints.all { it >= 0 }) { "twoVTwo.cards $id: numbers must not be negative: $o" }
        }
        try {
            forTwoVTwo().validate()
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("twoVTwo overrides break a balance rule: ${e.message}", e)
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = false }

        /** Parses and validates balance JSON. */
        fun parse(text: String): Balance = json.decodeFromString(serializer(), text).validate()

        /** The balance built into this binary from `balance/balance.json`. */
        val default: Balance by lazy { parse(EMBEDDED_BALANCE_JSON) }
    }
}

/** One short line per card for card faces, identical on every platform. Heal numbers come from [heal] (balance `heal`). */
object CardText {
    fun summary(card: CardDef, heal: HealBalance): String {
        val parts = mutableListOf<String>()
        if (card.damage > 0) parts += if (card.targetsAll) "${card.damage} to all" else "${card.damage} dmg"
        if (card.freezeMs > 0) parts += "freezes ${card.freezeMs / 1000.0}s".replace(".0s", "s")
        if (card.shatters) parts += "shatters"
        if (card.poisonPerTick > 0) parts += "+${card.poisonPerTick}/s poison"
        if (card.markPct > 0) parts += "next hit +${card.markPct}%"
        if (card.backstab) parts += "×2 from behind"
        if (card.alwaysWeakness) parts += "always weak"
        if (card.partyHealPct > 0) parts += "heals party ${card.partyHealPct}%"
        if (card.blockMs > 0) parts += if (card.target == CardTarget.CASTER) "block next hit" else "shield: blocks next hit"
        if (card.dodgeMs > 0) parts += "dodge next hit"
        if (card.guardMs > 0) parts += "take their hit at half"
        if (card.tauntMs > 0) parts += "draw the next attack"
        if (card.healCatch) parts += "heal ${heal.missPct}–${heal.perfectPct}%"
        if (card.selfHealPct > 0) parts += "heal ${card.selfHealPct}%"
        if (card.siphon) parts += "heal that much"
        if (card.powerGift > 0) parts += "+${card.powerGift} power"
        if (card.revive) parts += "revive"
        return parts.joinToString(" · ")
    }

    /** The heal-catch overlay's hint: what a miss, a catch and a perfect catch heal. */
    fun healCatch(heal: HealBalance): String =
        "TAP OR SWIPE UP · MISS ${heal.missPct}% · CATCH ${heal.catchPct}% · PERFECT ${heal.perfectPct}%"

    /** Who to aim at, for the hint under the hand. */
    fun targetHint(card: CardDef): String = when (card.target) {
        CardTarget.MONSTER -> if (card.targetsAll) "all monsters" else "a monster"
        CardTarget.ALLY -> "a teammate"
        CardTarget.CASTER -> "yourself"
        CardTarget.ALLY_OR_SELF -> "a teammate or yourself"
    }
}
