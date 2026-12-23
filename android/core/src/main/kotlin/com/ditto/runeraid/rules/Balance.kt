package com.ditto.runeraid.rules

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** Card and monster elements (docs/01-game-design.md, "Hand"). */
@Serializable
enum class Element {
    @SerialName("physical") PHYSICAL,
    @SerialName("fire") FIRE,
    @SerialName("ice") ICE,
    @SerialName("holy") HOLY,
    @SerialName("poison") POISON,
    @SerialName("nature") NATURE,
    @SerialName("shadow") SHADOW,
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
     * Ditto Office slows Adam against a full table with it; each difficulty can also set its own pace.
     */
    val partyAttackPct: Map<Int, Int> = emptyMap(),
    /** Per head count: the ability interval × this % on top of the bracket's `abilityEveryPct` (a missing size = 100). */
    val partyAbilityPct: Map<Int, Int> = emptyMap(),
) {
    /** The shared bracket for [players], with this profile's per-party pace applied (unchanged when it names no pace for that size). */
    fun bracket(scaling: ScalingBalance, players: Int): BracketBalance =
        rule("bracket", "scaling" arg scaling, "players" arg players, "profile" arg this)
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
    val practiceDamagePct: Int = 0,
    val setupMs: Int = 0,
    val wardMs: Int = 0,
    val regenTickMs: Int = 0,
    val quickWeight: Int = 0,
    val mediumWeight: Int = 0,
    val heavyWeight: Int = 0,
    val firstHeavyDraw: Int = 0,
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
        fun tally(votes: Collection<Difficulty?>): Difficulty = rule("tally", "votes" arg votes.toList())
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
        rule("bracket", "scaling" arg this, "players" arg players)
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
    val tip: String = "",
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
    val setup: String = "",
    val spend: String = "",
    val spendAlt: String = "",
    val party: Boolean = false,
    val primaryOnly: Boolean = false,
    val cleanse: Boolean = false,
    val soloCleanse: Boolean = false,
    val ward: Int = 0,
    val lowWard: Int = 0,
    val soloWard: Int = 0,
    val regenPct: Int = 0,
    val regenTicks: Int = 0,
    val soloTicks: Int = 0,
    val hpCostPct: Int = 0,
    val bonus: Int = 0,
    val bonusAlt: Int = 0,
    val hitBonus: Int = 0,
    val returnCap: Int = 0,
    val reflectMs: Int = 0,
    val soloReflectMs: Int = 0,
) {
    val isAttack: Boolean by lazy { GameRules.call("cardFacts", arrayOf("card" arg this)).jsonObject.getValue("isAttack").jsonPrimitive.boolean }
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
data class ArenaOverride(val matchMs: Long? = null, val countdownMs: Long? = null, val glowMs: Long? = null, val darkMs: Long? = null)

/** Tournament overrides of one class's PvP numbers: a null keeps today's Arena number. */
@Serializable
data class ClassOverride(val arenaHp: Int? = null)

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
)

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
    private val cardsByWire by lazy { cards.associateBy { it.wireId } }
    fun cardByWireId(wireId: Int): CardDef? = cardsByWire[wireId]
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
    private val tournamentView by lazy { if (tournament.isEmpty) this else rule<Balance>("tournamentBalance", "balance" to nativeValue) }
    private val doublesView by lazy { if (twoVTwo.isEmpty) forTournament() else rule<Balance>("twoVTwoBalance", "balance" to nativeValue) }
    internal val nativeValue: JsonElement by lazy { GameRules.codec.encodeToJsonElement(serializer(), this) }
    internal val nativeJsonBytes by lazy { nativeValue.toString().encodeToByteArray() }
    fun forTournament(): Balance = tournamentView
    fun forTwoVTwo(): Balance = doublesView
    fun validate(): Balance = apply { rule<Boolean>("validateBalance", "balance" to nativeValue) }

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
    fun summary(card: CardDef, heal: HealBalance): String = rule("cardSummary", "card" arg card, "heal" arg heal)
    fun duelSummary(card: CardDef, heal: HealBalance, solo: Boolean): String =
        rule("cardSummary", "card" arg card, "heal" arg heal, "duel" arg true, "solo" arg solo)
    fun healCatch(heal: HealBalance): String = rule("healCatch", "heal" arg heal)
    fun targetHint(card: CardDef): String = rule("targetHint", "card" arg card)
}
