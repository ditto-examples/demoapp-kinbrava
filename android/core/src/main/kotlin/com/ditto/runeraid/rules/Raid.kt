package com.ditto.runeraid.rules

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.*

@Serializable
enum class CastStatus { OK, NO_POWER, INVALID, NO_TARGET, KNOCKED_DOWN }

/** Heal catch quality (docs/01-game-design.md, "Catch moments"). */
@Serializable
enum class CatchQuality { PERFECT, CAUGHT, MISSED }

/** What the host tells the caster (CastResult) and shows on screen. */
@Serializable
data class CastOutcome(
    val status: CastStatus,
    val cardWireId: Int,
    /** Total damage over every monster hit (Steam Burst splash included). */
    val damage: Int = 0,
    val weaknessHit: Boolean = false,
    val combo: Boolean = false,
    /** Every combo this cast completed, on any monster. */
    val combos: List<Combo> = emptyList(),
    val shattered: Boolean = false,
    val froze: Boolean = false,
    val killed: Boolean = false,
    /** Monsters killed by this cast. */
    val kills: Int = 0,
    /** Index of the monster aimed at (-1 when the card isn't aimed at one monster). */
    val monsterIndex: Int = -1,
    /** The hero a support card landed on (null for attacks). */
    val targetPlayerId: String? = null,
    /** Heal: the catch the recipient's phone must answer. */
    val catchId: Int = 0,
) {
    val ok: Boolean get() = status == CastStatus.OK
}

/** Things that happen on the host, for the screen and for messages to phones. */
@Serializable
sealed class RaidEvent {
    /** A monster hit (or tried to hit) a hero. [guardId] took the hit instead when set. */
    @Serializable
    @SerialName("MonsterAttack")
    data class MonsterAttack(
        val monsterIndex: Int,
        val targetId: String,
        val damage: Int,
        val blocked: Boolean,
        val dodged: Boolean,
        val guardId: String?,
        /** The hero who actually lost HP (target, or guard) was knocked down. */
        val knockedDown: Boolean,
    ) : RaidEvent()

    @Serializable
    @SerialName("PoisonTick")
    data class PoisonTick(val monsterIndex: Int, val damage: Int, val killed: Boolean) : RaidEvent()

    /** Steam Burst splash on every monster. */
    @Serializable
    @SerialName("Splash")
    data class Splash(val byId: String, val damage: Int, val kills: Int) : RaidEvent()

    /** Ask [toId]'s phone to catch a heal from [fromId]. */
    @Serializable
    @SerialName("CatchPrompt")
    data class CatchPrompt(val catchId: Int, val fromId: String, val toId: String, val windowMs: Long) : RaidEvent()

    @Serializable
    @SerialName("Healed")
    data class Healed(val fromId: String, val toId: String, val amount: Int, val quality: CatchQuality?) : RaidEvent()

    /** Fell to 0 HP: unconscious, the revive window is running. */
    @Serializable
    @SerialName("HeroDown")
    data class HeroDown(val id: String) : RaidEvent()

    /** Nobody saved them in time: dead for the rest of this raid. */
    @Serializable
    @SerialName("HeroDied")
    data class HeroDied(val id: String) : RaidEvent()

    /** A belt potion was used by [byId] on [toId]. */
    @Serializable
    @SerialName("ItemUsed")
    data class ItemUsed(val byId: String, val toId: String, val itemWireId: Int) : RaidEvent()

    /** No connected hero is up any more: the raid is lost. */
    @Serializable
    @SerialName("RaidLost")
    data class RaidLost(val roomIndex: Int, val score: Int) : RaidEvent()

    @Serializable
    @SerialName("HeroUp")
    data class HeroUp(val id: String, val revivedBy: String?) : RaidEvent()

    @Serializable
    @SerialName("LootDropped")
    data class LootDropped(val lootId: Int, val itemWireId: Int) : RaidEvent()

    @Serializable
    @SerialName("LootClaimed")
    data class LootClaimed(val lootId: Int, val itemWireId: Int, val playerId: String) : RaidEvent()

    @Serializable
    @SerialName("RoomCleared")
    data class RoomCleared(val roomIndex: Int, val clean: Boolean, val points: Int) : RaidEvent()

    /** The room clock ran out: the monsters hit harder and attack more often until the room is cleared. */
    @Serializable
    @SerialName("Enraged")
    data class Enraged(val roomIndex: Int) : RaidEvent()

    /** The boss room was cleared: the raid is won. [score] is final (boss bonus and full clear included). */
    @Serializable
    @SerialName("RaidWon")
    data class RaidWon(val score: Int) : RaidEvent()

    /** A monster started winding up an ability (shown on the host; phones warn the target, or everyone for a slam). */
    @Serializable
    @SerialName("AbilityTelegraph")
    data class AbilityTelegraph(val telegraph: Telegraph) : RaidEvent()

    /** The ability landed. [hits] has one entry per hero it reached (empty when a charge fizzled). */
    @Serializable
    @SerialName("AbilityLanded")
    data class AbilityLanded(val monsterIndex: Int, val abilityWireId: Int, val hits: List<MonsterAttack>) : RaidEvent()

    /** [byId] spent their Interrupt and the ability never landed. */
    @Serializable
    @SerialName("AbilityInterrupted")
    data class AbilityInterrupted(val monsterIndex: Int, val abilityWireId: Int, val byId: String) : RaidEvent()

    /**
     * A boss's recovery ([AbilityKind.HEAL], Adam's Executive Recovery) landed: it healed [amount] to [hp] (its
     * `healToPct` of max). Follows the ability's [AbilityLanded] (which has no hits).
     */
    @Serializable
    @SerialName("MonsterRecovered")
    data class MonsterRecovered(val monsterIndex: Int, val abilityWireId: Int, val amount: Int, val hp: Int) : RaidEvent()

    /** Monster [monsterIndex] entered phase two (its recovery landed or was interrupted): quicker gaps and tells. */
    @Serializable
    @SerialName("PhaseTwo")
    data class PhaseTwo(val monsterIndex: Int) : RaidEvent()

    /**
     * Room [roomIndex]'s results opened (the room was cleared) or changed (someone continued, went away or
     * came back): send [RaidRoom.results] to every phone. After the boss room it comes before [RaidWon].
     */
    @Serializable
    @SerialName("ResultsUpdated")
    data class ResultsUpdated(val roomIndex: Int) : RaidEvent()

    /**
     * Room [roomIndex] began ([kind] `normal | elite | treasure | boss`, in [wing]); [runStart] when it began the run.
     * Emitted for the sounds only.
     */
    @Serializable
    @SerialName("RoomStarted")
    data class RoomStarted(val roomIndex: Int, val kind: String, val wing: String, val runStart: Boolean) : RaidEvent()

    /** Monster [monsterIndex] died to [byId]'s card, splash, poison or reflection ([cause] `card | splash | poison | reflect`). */
    @Serializable
    @SerialName("MonsterDied")
    data class MonsterDied(val monsterIndex: Int, val byId: String, val cause: String) : RaidEvent()

    /**
     * [byId]'s card [cardWireId] was cast and accepted. After the cast's [MonsterDied], [Splash] and
     * [Healed] events. [attack] targets a monster ([kills] it killed, [weaknessHit]); a support card is [heal] when
     * it restores HP or revives. [element] is the card's element or `none`.
     */
    @Serializable
    @SerialName("CastLanded")
    data class CastLanded(
        val byId: String,
        val cardWireId: Int,
        val element: String,
        val attack: Boolean,
        val weaknessHit: Boolean,
        val kills: Int,
        val heal: Boolean,
    ) : RaidEvent()
}

/**
 * One hero's numbers for the results screen. [damage]: HP taken off monsters (cards, splash, poison
 * ticks; never more than the monster had left). [healing]: HP actually restored (heals, Holy Nova,
 * Revive, potions; no overheal; a heal on yourself counts). [saves]: unconscious teammates brought back
 * up (Revive, a heal, a Health Potion; never yourself).
 */
@Serializable
data class RaidStats(val damage: Int = 0, val healing: Int = 0, val saves: Int = 0) {
    operator fun plus(o: RaidStats) = RaidStats(damage + o.damage, healing + o.healing, saves + o.saves)
}

/** One seated hero's row on the results screen: this room and the whole run so far. */
@Serializable
data class HeroResultView(
    val id: String,
    val classId: String,
    val room: RaidStats,
    val run: RaidStats,
    /** Tapped CONTINUE for these results. */
    val continued: Boolean,
    /** The phone is gone: not waited for. */
    val away: Boolean,
)

/**
 * The results screen after a cleared room (docs/superpowers/specs/2026-11-20-room-results-design.md).
 * Everything is as of the clear: stats earned while the screen is up count for the next room. The one exception is a
 * Treasure room's potions: each one taken here adds its points (`scoring.loot`) to [roomPoints] and [score] at once.
 * The next room starts when every seated, connected player has continued ([ready] == [needed] > 0), the
 * timeout runs out ([msLeft] 0), or the host continues. [lastRoom]: the boss room; the raid is won and
 * there is nothing to continue ([msLeft] 0).
 */
@Serializable
data class ResultsView(
    val roomIndex: Int,
    val kind: RoomKind,
    val wing: String,
    val roomCount: Int,
    /** Points scored in this room (the boss room's include the boss bonus and the full clear). */
    val roomPoints: Int,
    val score: Int,
    /** Room start to the last kill. */
    val roomMs: Long,
    /** Run start to this room's last kill. */
    val runMs: Long,
    /** Combos completed in this room / in the run. */
    val combos: Int,
    val runCombos: Int,
    /** Every seated hero, in seat order. */
    val heroes: List<HeroResultView>,
    /** Seated, connected players who have continued / who are waited for. */
    val ready: Int,
    val needed: Int,
    val msLeft: Long,
    val lastRoom: Boolean,
)

@Serializable
data class MonsterView(
    val index: Int,
    val wireId: Int,
    val name: String,
    val tier: MonsterTier,
    val hp: Int,
    val maxHp: Int,
    /** The element whose slot we're in, and whether it's glowing now. */
    val weakness: Element,
    val glowing: Boolean,
    val frozen: Boolean,
    val poisoned: Boolean,
    val marked: Boolean,
    /** The run's boss (killing it wins the raid). */
    val boss: Boolean = false,
    /** The ability this monster is winding up (at most one monster in a room has one). */
    val telegraph: Telegraph? = null,
    /** Its recovery has resolved (landed or was interrupted): phase two, quicker gaps and tells. */
    val phaseTwo: Boolean = false,
    val setups: String = "",
) {
    val alive: Boolean get() = hp > 0

    /** 0–100, rounded up while alive so a monster with 1 HP never shows 0%. */
    val hpPercent: Int get() = rule("hpPercent", "hp" arg hp, "maxHp" arg maxHp)
}

/** Raid hero states (D&D style): up, unconscious at 0 HP while the revive window runs, then dead. */
@Serializable
enum class HeroLife { UP, UNCONSCIOUS, DEAD }

@Serializable
data class PlayerView(
    val id: String,
    val classId: String,
    /** Power in thousandths of a point. */
    val powerMilli: Int,
    /** Wire ids of the cards held, in order. */
    val hand: List<Int>,
    val hp: Int,
    val maxHp: Int,
    /** Unconscious: milliseconds left in the revive window (paused while away). 0 otherwise. */
    val downMs: Long,
    val blocking: Boolean,
    val dodging: Boolean,
    /** Id of the teammate guarding this hero, if any. */
    val guardedBy: String?,
    val taunting: Boolean,
    val life: HeroLife = HeroLife.UP,
    /** The full revive window for this raid's difficulty (for the red sweep). */
    val reviveWindowMs: Long = 0,
    /** The phone is gone: protected (no hits, clock paused, not counted). */
    val away: Boolean = false,
    /** While away: milliseconds left in the protection bubble (0 = the card reads AWAY). */
    val shieldMs: Long = 0,
    /** Belt potions (loot wire ids). */
    val belt: List<Int> = emptyList(),
    /** Index of the monster that hit this hero last (-1 = none yet). */
    val lastHitBy: Int = -1,
    /** This player's difficulty vote in the lobby (null = none yet). */
    val vote: Difficulty? = null,
    /** This hero's Interrupt for the run is still unused. */
    val interruptReady: Boolean = false,
    val regenTicks: Int = 0,
) {
    /** Can't act: unconscious or dead. */
    val down: Boolean get() = life != HeroLife.UP
    val hpPercent: Int get() = rule("hpPercent", "hp" arg hp, "maxHp" arg maxHp)
}

@Serializable
data class LootView(val lootId: Int, val itemWireId: Int, val name: String, val claimedBy: String?)

@Serializable
data class RoomView(
    val roomIndex: Int,
    val kind: RoomKind,
    val wing: String,
    val monsters: List<MonsterView>,
    val cleared: Boolean,
    val players: List<PlayerView>,
    val loot: List<LootView>,
    val score: Int,
    val combos: Int,
    val knockdowns: Int,
    /** No connected hero was left up: the raid is over. */
    val lost: Boolean = false,
    val difficulty: Difficulty = Difficulty.NORMAL,
    /** The room clock: milliseconds until the monsters enrage (0 once they have; stops when the room is cleared). */
    val roomMsLeft: Long = 0,
    val enraged: Boolean = false,
    /** The boss room was cleared: the raid is won. */
    val won: Boolean = false,
    /** Rooms in this run, the boss room included. */
    val roomCount: Int = 0,
) {
    /** The first living monster (what a card with no target index hits). */
    val monster: MonsterView? get() = monsters.firstOrNull { it.alive } ?: monsters.firstOrNull()
}

/**
 * One Raid table on the host: heroes (power, hand, HP, defenses), the room's monsters, casting,
 * monster attacks, knockdowns, heal catches, loot and score. The host calls [cast] for every Cast
 * in arrival order, [tick] about 20 times a second, [drainEvents] after both, and [view] for
 * each State it sends. Phones never run this. Time is host milliseconds.
 */
class RaidRoom(balance: Balance, seed: Long) {
    @Serializable
    data class HostDifficulty(val pick: Difficulty?)

    companion object {
        const val DITTO_OFFICE = "ditto_office"
        private val codec = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
    }

    private val room = NativeRaidRoom(
        if (balance === Balance.default) EMBEDDED_BALANCE_JSON else codec.encodeToString(Balance.serializer(), balance), seed
    )
    private var properties: JsonObject? = null

    private fun call(op: String, vararg args: Pair<String, Any?>): JsonElement {
        val request = buildJsonObject {
            put("op", op)
            args.forEach { (name, value) ->
                when (value) {
                    null -> put(name, JsonNull)
                    is JsonElement -> put(name, value)
                    is String -> put(name, value)
                    is Number -> put(name, value)
                    is Boolean -> put(name, value)
                    else -> error("Unsupported Raid argument $name")
                }
            }
        }
        properties = null
        val reply = codec.parseToJsonElement(room.command(request.toString())).jsonObject
        reply["error"]?.let { throw IllegalArgumentException(it.jsonPrimitive.content) }
        return reply.getValue("value")
    }

    private inline fun <reified T> property(name: String): T {
        val snapshot = properties ?: call("properties").jsonObject.also { properties = it }
        return codec.decodeFromJsonElement(snapshot.getValue(name))
    }

    val dittoOffice: Boolean get() = property("dittoOffice")
    val runLabel: String get() = property("runLabel")
    val roomIndex: Int get() = property("roomIndex")
    val kind: RoomKind get() = property("kind")
    val wing: String get() = property("wing")
    val started: Boolean get() = property("started")
    val score: Int get() = property("score")
    val combos: Int get() = property("combos")
    val knockdowns: Int get() = property("knockdowns")
    val lost: Boolean get() = property("lost")
    val ended: Boolean get() = property("ended")
    val won: Boolean get() = property("won")
    val enraged: Boolean get() = property("enraged")
    var difficulty: Difficulty
        get() = property("difficulty")
        set(value) { call("setDifficulty", "difficulty" to value.name.lowercase()) }
    val lockedDifficulty: Difficulty? get() = property("lockedDifficulty")
    val pendingHostDifficulty: HostDifficulty? get() = property("pendingHostDifficulty")
    val roomCount: Int get() = property("roomCount")
    val playerCount: Int get() = property("playerCount")
    val roomsCleared: Int get() = property("roomsCleared")

    fun requestDittoOffice(): Boolean = call("requestDittoOffice").jsonPrimitive.boolean
    fun clearDittoOffice(): Boolean = call("clearDittoOffice").jsonPrimitive.boolean
    fun end() { call("end") }
    fun setHostDifficulty(pick: Difficulty?) { call("setHostDifficulty", "pick" to pick?.name?.lowercase()) }
    fun lockDifficulty(pick: Difficulty) = setHostDifficulty(pick)
    fun vote(id: String, difficulty: Difficulty) { call("vote", "id" to id, "difficulty" to difficulty.name.lowercase()) }
    fun abilityDamage(abilityWireId: Int, targetMaxHp: Int): Int =
        call("abilityDamage", "abilityWireId" to abilityWireId, "targetMaxHp" to targetMaxHp).jsonPrimitive.int
    fun addPlayer(id: String, classId: String, nowMs: Long): Boolean =
        call("addPlayer", "id" to id, "classId" to classId, "nowMs" to nowMs).jsonPrimitive.boolean
    fun removePlayer(id: String) { call("removePlayer", "id" to id) }
    fun startRoom(nowMs: Long, roomKind: RoomKind? = null) { call("startRoom", "nowMs" to nowMs, "roomKind" to roomKind?.name?.lowercase()) }
    fun tick(nowMs: Long): Boolean = call("tick", "nowMs" to nowMs).jsonPrimitive.boolean
    fun results(nowMs: Long): ResultsView? = codec.decodeFromJsonElement(call("results", "nowMs" to nowMs))
    fun continueRoom(id: String, roomIndex: Int, nowMs: Long): Boolean =
        call("continueRoom", "id" to id, "roomIndex" to roomIndex, "nowMs" to nowMs).jsonPrimitive.boolean
    fun hostContinue(nowMs: Long): Boolean = call("hostContinue", "nowMs" to nowMs).jsonPrimitive.boolean
    fun cast(playerId: String, cardWireId: Int, nowMs: Long, monsterIndex: Int = -1, targetPlayerId: String? = null): CastOutcome =
        codec.decodeFromJsonElement(call("cast", "playerId" to playerId, "cardWireId" to cardWireId, "nowMs" to nowMs,
            "monsterIndex" to monsterIndex, "targetPlayerId" to targetPlayerId))
    fun catchResult(playerId: String, catchId: Int, success: Boolean, accuracy: Float, nowMs: Long): Int? =
        call("catchResult", "playerId" to playerId, "catchId" to catchId, "success" to success, "accuracy" to accuracy.takeIf { it.isFinite() }, "nowMs" to nowMs).jsonPrimitive.intOrNull
    fun claimLoot(playerId: String, lootId: Int, nowMs: Long): Boolean =
        call("claimLoot", "playerId" to playerId, "lootId" to lootId, "nowMs" to nowMs).jsonPrimitive.boolean
    fun setAway(id: String, away: Boolean, nowMs: Long) { call("setAway", "id" to id, "away" to away, "nowMs" to nowMs) }
    fun reset(nowMs: Long) { call("reset", "nowMs" to nowMs) }
    internal fun knockOutForTest(id: String, nowMs: Long) { call("knockOutForTest", "id" to id, "nowMs" to nowMs) }
    internal fun setHeroHpForTest(id: String, hp: Int) { call("setHeroHpForTest", "id" to id, "hp" to hp) }
    internal fun setMonsterHpForTest(index: Int, hp: Int) { call("setMonsterHpForTest", "index" to index, "hp" to hp) }
    internal fun clearRoomForTest(nowMs: Long) { call("clearRoomForTest", "nowMs" to nowMs) }
    internal fun record(vararg fields: Pair<String, Any?>): JsonElement = call("runRecord", *fields)
    fun runStats(): Map<String, RaidStats> = codec.decodeFromJsonElement(call("runStats"))
    fun drainEvents(): List<RaidEvent> = codec.decodeFromJsonElement(call("drainEvents"))
    fun view(nowMs: Long): RoomView = codec.decodeFromJsonElement(call("view", "nowMs" to nowMs))
}
