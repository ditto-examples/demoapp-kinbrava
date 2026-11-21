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

/** What a monster's telegraphed attack does: [CHARGE] is dodged (Shadowstep) or shielded, [SLAM] is a room-wide hit. */
@Serializable
enum class AbilityKind {
    @SerialName("charge") CHARGE,
    @SerialName("slam") SLAM,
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
)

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
    /** Arena-only 7th card (self-heal); Clerics have none. */
    val arenaCard: String? = null,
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
    /** Heal in 1v1 Arena, where there's no teammate: heal yourself this %. */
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
)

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
    val wings: List<WingDef>,
    val monsters: List<MonsterDef>,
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

    /** The art a monster is drawn with: the placeholder's ([MonsterDef.art]) or its own. */
    fun artOf(def: MonsterDef): String = def.art ?: def.id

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
            c.arenaCard?.let { require(it in cardIds && card(it).arenaOnly) { "Class ${c.id} arenaCard $it must be an arenaOnly card" } }
        }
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
        }
        val wingIds = wings.map { it.id }.toSet()
        monsters.forEach {
            require(it.hp > 0 && it.group.isNotEmpty() && (it.wing == null || it.wing in wingIds)) { "Bad monster: $it" }
            require(weaknessesOf(it).isNotEmpty()) { "Monster ${it.id} has no weaknesses (its own or its home wing's)" }
        }
        val abilityIds = abilities.map { it.id }.toSet()
        abilities.forEach { require(it.damage >= 0) { "Bad ability: $it" } }
        monsters.forEach { m ->
            m.abilities.forEach { require(it in abilityIds) { "Monster ${m.id} names unknown ability $it" } }
            m.signature?.let { require(it in abilityIds && abilities.first { a -> a.id == it }.signature) { "Monster ${m.id} signature $it must be a signature ability" } }
            m.art?.let { require(monsters.any { o -> o.id == it }) { "Monster ${m.id} art names unknown monster $it" } }
        }
        val maxMonsters = scaling.brackets.maxOf { it.monstersMax }
        difficulties.forEach { (d, p) ->
            require(p.rooms.isNotEmpty()) { "Difficulty $d has no rooms" }
            p.rooms.forEach { require(it.wing in wingIds) { "Difficulty $d room names unknown wing ${it.wing}" } }
            p.bossWing?.let { require(it in wingIds) { "Difficulty $d boss room names unknown wing $it" } }
            // The boss room follows the listed rooms.
            require(p.rooms.none { it.kind == RoomKind.BOSS }) { "Difficulty $d: the boss room is implicit, not listed" }
            val boss = monsters.firstOrNull { it.id == p.boss }
            require(boss != null && boss.tier == MonsterTier.BOSS && boss.group == p.group) {
                "Difficulty $d: boss ${p.boss} must be a boss of group ${p.group}"
            }
            // The run never repeats a monster, so the group must hold enough for the largest party.
            val pool = RunDraw.pool(this, p)
            val elites = p.rooms.count { it.kind == RoomKind.ELITE }
            val grunts = p.rooms.sumOf { if (it.kind == RoomKind.ELITE) maxMonsters - 1 else maxMonsters } + (maxMonsters - 1)
            require(pool.elites.size >= elites) { "Difficulty $d: group ${p.group} has ${pool.elites.size} elites for $elites elite rooms" }
            require(pool.grunts.size >= grunts) { "Difficulty $d: group ${p.group} has ${pool.grunts.size} grunts, the largest party needs $grunts" }
            require(p.hpPct > 0 && p.damagePct > 0 && p.playerDamagePct > 0 && p.enrageDamagePct > 0 && p.enrageAttackPct > 0) { "Bad difficulty $d: $p" }
            require(p.abilityEveryMs > 0 && p.firstAbilityMs >= 0 && p.windupMs > 0 && p.minQuietMs >= 0 && p.roomClockMs > 0 && p.bossClockMs > 0) { "Bad difficulty $d: $p" }
        }
        return this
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
