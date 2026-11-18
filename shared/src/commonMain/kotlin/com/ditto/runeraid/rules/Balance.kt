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

/** Raid room kinds; doors pick them later (Run structure), `raid.roomCycle` until then. */
@Serializable
enum class RoomKind {
    @SerialName("normal") NORMAL,
    @SerialName("elite") ELITE,
    @SerialName("treasure") TREASURE,
}

/** Power bar: 0..max, starts at [start], refills [refillPerSecond] per second. */
@Serializable
data class PowerBalance(val max: Int, val start: Int, val refillPerSecond: Int)

/** Each weakness element glows for [glowMs], then goes dark for [darkMs]; a hit while glowing is ×[multiplier]. */
@Serializable
data class WeaknessBalance(val glowMs: Long, val darkMs: Long, val multiplier: Int)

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

/** Raid flow. */
@Serializable
data class RaidBalance(
    val handSize: Int,
    val nextRoomDelayMs: Long,
    val knockdownMs: Long,
    /** A knocked-down hero gets back up with this share of max HP. */
    val returnHpPct: Int,
    val reviveHpPct: Int,
    val startWing: String,
    /** Room kinds in order, repeating, until door votes pick them. */
    val roomCycle: List<RoomKind>,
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
    val bossTelegraphEveryMs: Long,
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

@Serializable
data class WingDef(val id: String, val name: String, val weaknesses: List<Element>)

@Serializable
data class MonsterDef(
    val id: String,
    /** Number used for this monster in stream messages (MonsterState.id). Never reuse. */
    val wireId: Int,
    val name: String,
    val wing: String,
    val tier: MonsterTier,
    val hp: Int,
    val damage: Int,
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
    val classes: List<HeroClassDef>,
    val cards: List<CardDef>,
    val loot: List<LootDef> = emptyList(),
    val wings: List<WingDef>,
    val monsters: List<MonsterDef>,
) {
    fun card(id: String): CardDef = cards.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Unknown card: $id")
    fun monster(id: String): MonsterDef = monsters.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Unknown monster: $id")
    fun wing(id: String): WingDef = wings.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Unknown wing: $id")
    fun lootItem(id: String): LootDef = loot.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Unknown loot: $id")
    fun cardByWireId(wireId: Int): CardDef? = cards.firstOrNull { it.wireId == wireId }
    fun heroClass(id: String): HeroClassDef = classes.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Unknown class: $id")

    /** A monster's weakness cycle comes from its wing. */
    fun weaknessesOf(monsterId: String): List<Element> = wing(monster(monsterId).wing).weaknesses

    /** Throws if ids are duplicated, a reference is missing, or a number is out of range. */
    fun validate(): Balance {
        fun dupes(ids: List<String>) = ids.groupBy { it }.filter { it.value.size > 1 }.keys
        require(dupes(cards.map { it.id }).isEmpty()) { "Duplicate card ids: ${dupes(cards.map { it.id })}" }
        require(dupes(monsters.map { it.id }).isEmpty()) { "Duplicate monster ids: ${dupes(monsters.map { it.id })}" }
        require(dupes(classes.map { it.id }).isEmpty()) { "Duplicate class ids: ${dupes(classes.map { it.id })}" }
        require(dupes(wings.map { it.id }).isEmpty()) { "Duplicate wing ids: ${dupes(wings.map { it.id })}" }
        val wireIds = cards.map { it.wireId } + monsters.map { it.wireId } + loot.map { it.wireId }
        require(dupes(wireIds.map { it.toString() }).isEmpty()) { "Duplicate wire ids: ${dupes(wireIds.map { it.toString() })}" }
        require(wireIds.all { it > 0 }) { "Wire ids must be positive (0 means none)" }
        require(raid.handSize > 0 && raid.nextRoomDelayMs >= 0 && raid.knockdownMs >= 0) { "Bad raid settings: $raid" }
        require(raid.returnHpPct in 1..100 && raid.reviveHpPct in 1..100 && raid.roomCycle.isNotEmpty()) { "Bad raid settings: $raid" }
        require(arena.matchMs > 0 && arena.countdownMs >= 0 && arena.glowMs > 0 && arena.darkMs >= 0) { "Bad arena settings: $arena" }
        require(treasure.lootMin in 0..treasure.lootMax && treasure.hpPct in 1..100) { "Bad treasure settings: $treasure" }
        require(effects.poisonTickMs > 0) { "Bad effects: $effects" }
        require(heal.windowMs > 0 && heal.perfectAccuracy in 0.0..1.0) { "Bad heal settings: $heal" }
        require(scaling.brackets.isNotEmpty()) { "No scaling brackets" }
        scaling.brackets.forEach {
            require(it.monstersMin in 1..it.monstersMax && it.attackEveryMinMs in 1..it.attackEveryMaxMs) { "Bad bracket: $it" }
        }
        val cardIds = cards.map { it.id }.toSet()
        classes.forEach { c ->
            require(c.arenaWeaknesses.isNotEmpty()) { "Class ${c.id} has no arena weaknesses" }
            c.deck.forEach { require(it in cardIds) { "Class ${c.id} deck names unknown card $it" } }
            c.deck.forEach { require(!card(it).arenaOnly) { "Class ${c.id} Raid deck holds Arena-only card $it" } }
            c.arenaCard?.let { require(it in cardIds && card(it).arenaOnly) { "Class ${c.id} arenaCard $it must be an arenaOnly card" } }
        }
        require(power.max > 0 && power.start in 0..power.max && power.refillPerSecond >= 0) { "Bad power settings: $power" }
        require(weakness.glowMs > 0 && weakness.darkMs >= 0 && weakness.multiplier >= 1) { "Bad weakness settings: $weakness" }
        require(combo.windowMs >= 0 && combo.shatterMultiplier >= 1) { "Bad combo settings: $combo" }
        cards.forEach {
            require(it.cost in 0..power.max && it.damage >= 0 && it.freezeMs >= 0 && it.poisonPerTick >= 0) { "Bad card: $it" }
            require(it.poisonPerTick == 0 || it.poisonMs > 0) { "Card ${it.id} poisons with no duration" }
        }
        val wingIds = wings.map { it.id }.toSet()
        require(raid.startWing in wingIds) { "Unknown start wing ${raid.startWing}" }
        wings.forEach { require(it.weaknesses.isNotEmpty()) { "Wing ${it.id} has no weaknesses" } }
        monsters.forEach {
            require(it.hp > 0 && it.wing in wingIds) { "Bad monster: $it" }
        }
        wings.forEach { w -> require(monsters.any { it.wing == w.id && it.tier == MonsterTier.GRUNT }) { "Wing ${w.id} has no grunts" } }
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

/** One short line per card for card faces, identical on every platform. */
object CardText {
    fun summary(card: CardDef): String {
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
        if (card.healCatch) parts += "heal 15–45%"
        if (card.selfHealPct > 0) parts += "heal ${card.selfHealPct}%"
        if (card.siphon) parts += "heal that much"
        if (card.powerGift > 0) parts += "+${card.powerGift} power"
        if (card.revive) parts += "revive"
        return parts.joinToString(" · ")
    }

    /** Who to aim at, for the hint under the hand. */
    fun targetHint(card: CardDef): String = when (card.target) {
        CardTarget.MONSTER -> if (card.targetsAll) "all monsters" else "a monster"
        CardTarget.ALLY -> "a teammate"
        CardTarget.CASTER -> "yourself"
        CardTarget.ALLY_OR_SELF -> "a teammate or yourself"
    }
}
