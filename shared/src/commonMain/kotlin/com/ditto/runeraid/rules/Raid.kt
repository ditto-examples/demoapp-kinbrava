package com.ditto.runeraid.rules

/**
 * A hand of cards over a fixed deck (docs/01-game-design.md, "Hand"): the first [size] cards
 * of [order] are held; a played card goes to the bottom and the next one slides in.
 */
data class Hand(val order: List<String>, val size: Int) {
    val held: List<String> get() = order.take(size)

    fun holds(cardId: String): Boolean = cardId in held

    fun play(cardId: String): Hand {
        require(holds(cardId)) { "$cardId is not in hand" }
        return copy(order = order.filter { it != cardId } + cardId)
    }

    companion object {
        fun deal(deck: List<String>, size: Int): Hand = Hand(deck, size)
    }
}

enum class CastStatus { OK, NO_POWER, INVALID, NO_TARGET, KNOCKED_DOWN }

/** Heal catch quality (docs/01-game-design.md, "Catch moments"). */
enum class CatchQuality { PERFECT, CAUGHT, MISSED }

/** What the host tells the caster (CastResult) and shows on screen. */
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
sealed class RaidEvent {
    /** A monster hit (or tried to hit) a hero. [guardId] took the hit instead when set. */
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

    data class PoisonTick(val monsterIndex: Int, val damage: Int, val killed: Boolean) : RaidEvent()

    /** Steam Burst splash on every monster. */
    data class Splash(val byId: String, val damage: Int, val kills: Int) : RaidEvent()

    /** Ask [toId]'s phone to catch a heal from [fromId]. */
    data class CatchPrompt(val catchId: Int, val fromId: String, val toId: String, val windowMs: Long) : RaidEvent()

    data class Healed(val fromId: String, val toId: String, val amount: Int, val quality: CatchQuality?) : RaidEvent()

    /** Fell to 0 HP: unconscious, the revive window is running. */
    data class HeroDown(val id: String) : RaidEvent()

    /** Nobody saved them in time: dead for the rest of this raid. */
    data class HeroDied(val id: String) : RaidEvent()

    /** A belt potion was used by [byId] on [toId]. */
    data class ItemUsed(val byId: String, val toId: String, val itemWireId: Int) : RaidEvent()

    /** No connected hero is up any more: the raid is lost. */
    data class RaidLost(val roomIndex: Int, val score: Int) : RaidEvent()

    data class HeroUp(val id: String, val revivedBy: String?) : RaidEvent()

    data class LootDropped(val lootId: Int, val itemWireId: Int) : RaidEvent()

    data class LootClaimed(val lootId: Int, val itemWireId: Int, val playerId: String) : RaidEvent()

    data class RoomCleared(val roomIndex: Int, val clean: Boolean, val points: Int) : RaidEvent()

    /** The room clock ran out: the monsters hit harder and attack more often until the room is cleared. */
    data class Enraged(val roomIndex: Int) : RaidEvent()

    /** The boss room was cleared: the raid is won. [score] is final (boss bonus and full clear included). */
    data class RaidWon(val score: Int) : RaidEvent()

    /** A monster started winding up an ability (shown on the host; phones warn the target, or everyone for a slam). */
    data class AbilityTelegraph(val telegraph: Telegraph) : RaidEvent()

    /** The ability landed. [hits] has one entry per hero it reached (empty when a charge fizzled). */
    data class AbilityLanded(val monsterIndex: Int, val abilityWireId: Int, val hits: List<MonsterAttack>) : RaidEvent()

    /** [byId] spent their Interrupt and the ability never landed. */
    data class AbilityInterrupted(val monsterIndex: Int, val abilityWireId: Int, val byId: String) : RaidEvent()

    /**
     * A boss's recovery ([AbilityKind.HEAL], Adam's Executive Recovery) landed: it healed [amount] to [hp] (its
     * `healToPct` of max). Follows the ability's [AbilityLanded] (which has no hits).
     */
    data class MonsterRecovered(val monsterIndex: Int, val abilityWireId: Int, val amount: Int, val hp: Int) : RaidEvent()

    /** Monster [monsterIndex] entered phase two (its recovery landed or was interrupted): quicker gaps and tells. */
    data class PhaseTwo(val monsterIndex: Int) : RaidEvent()

    /**
     * Room [roomIndex]'s results opened (the room was cleared) or changed (someone continued, went away or
     * came back): send [RaidRoom.results] to every phone. After the boss room it comes before [RaidWon].
     */
    data class ResultsUpdated(val roomIndex: Int) : RaidEvent()
}

/**
 * One hero's numbers for the results screen. [damage]: HP taken off monsters (cards, splash, poison
 * ticks; never more than the monster had left). [healing]: HP actually restored (heals, Holy Nova,
 * Revive, potions; no overheal; a heal on yourself counts). [saves]: unconscious teammates brought back
 * up (Revive, a heal, a Health Potion; never yourself).
 */
data class RaidStats(val damage: Int = 0, val healing: Int = 0, val saves: Int = 0) {
    operator fun plus(o: RaidStats) = RaidStats(damage + o.damage, healing + o.healing, saves + o.saves)
}

/** One seated hero's row on the results screen: this room and the whole run so far. */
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
) {
    val alive: Boolean get() = hp > 0

    /** 0–100, rounded up while alive so a monster with 1 HP never shows 0%. */
    val hpPercent: Int get() = if (hp <= 0) 0 else maxOf(1, (hp * 100 + maxHp - 1) / maxHp)
}

/** Raid hero states (D&D style): up, unconscious at 0 HP while the revive window runs, then dead. */
enum class HeroLife { UP, UNCONSCIOUS, DEAD }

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
) {
    /** Can't act: unconscious or dead. */
    val down: Boolean get() = life != HeroLife.UP
    val hpPercent: Int get() = if (hp <= 0) 0 else maxOf(1, (hp * 100 + maxHp - 1) / maxHp)
}

data class LootView(val lootId: Int, val itemWireId: Int, val name: String, val claimedBy: String?)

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
class RaidRoom(private val balance: Balance, seed: Long) {
    init {
        require(Difficulty.entries.all { it in balance.difficulties }) { "RaidRoom needs a profile for every difficulty" }
    }

    private class Seat(val classId: String, var power: PowerBar, var hand: Hand, val maxHp: Int) {
        var hp: Int = maxHp
        /** Unconscious: dies at this host time (unless saved). While away, see [pausedLeftMs]. */
        var unconsciousUntilMs: Long = 0
        /** Unconscious and away: the revive window left when the phone went. */
        var pausedLeftMs: Long = 0
        var dead = false
        var away = false
        var awaySinceMs: Long = 0
        val belt = mutableListOf<Int>()
        var lastHitBy: Int = -1
        var vote: Difficulty? = null
        var blockUntilMs: Long = 0
        var dodgeUntilMs: Long = 0
        var guardBy: String? = null
        var guardUntilMs: Long = 0
        var tauntUntilMs: Long = 0
        /** Interrupts spent this run (see `raid.interruptsPerRun`). */
        var interruptsUsed = 0
        /** Results: this room's numbers (since the last clear) and the run's. */
        var roomStats = RaidStats()
        var runStats = RaidStats()
        val up: Boolean get() = hp > 0 && !dead
        val unconscious: Boolean get() = hp <= 0 && !dead
        /** Can't act (unconscious or dead). */
        @Suppress("UNUSED_PARAMETER")
        fun down(nowMs: Long) = !up
        /** In the fight: up and connected. Monsters pick these; the loss rule counts these. */
        val active: Boolean get() = up && !away
        /** Counted for room size: alive (up or unconscious) and connected. */
        val counted: Boolean get() = !dead && !away
        val life: HeroLife get() = when { dead -> HeroLife.DEAD; hp <= 0 -> HeroLife.UNCONSCIOUS; else -> HeroLife.UP }
    }

    private class PendingHeal(val catchId: Int, val fromId: String, val toId: String, var deadlineMs: Long)

    private class Loot(val lootId: Int, val def: LootDef, var claimedBy: String? = null)

    private val rng = SeededRng(seed)
    private val seats = LinkedHashMap<String, Seat>()
    private var monsters: List<MonsterState> = emptyList()
    private var clearedAtMs: Long? = null
    private val events = mutableListOf<RaidEvent>()
    private val pendingHeals = mutableListOf<PendingHeal>()
    private var loot: List<Loot> = emptyList()
    private var nextCatchId = 1
    private var nextLootId = 1
    private var roomKnockdowns = 0
    /** The room's HP share (Treasure rooms are weaker) and the head count it was scaled for. */
    private var roomHpPct = 100
    private var scaledFor = 1
    /** When this room started (its clock and the boss bonus count from here). */
    private var roomStartMs = 0L
    /** The wing the run is in (null before the first room: the difficulty's first room's wing). */
    private var currentWing: String? = null
    /** This run's monster decks (null before the run starts). */
    private var runDraw: RunDraw? = null
    /** One ability timer per monster, in [monsters] order. */
    private var abilityClocks: List<AbilityClock> = emptyList()
    /** The room's one telegraph winding up (null = none). */
    private var activeTelegraph: ActiveTelegraph? = null
    /** No telegraph starts before this: the last one ended (landed, fizzled or was cancelled) + the quiet gap. */
    private var quietUntilMs = 0L
    /** When the room's last telegraph ended (null: none yet this room); a recovery waits its `quietBeforeMs` after it. */
    private var lastTelegraphEndMs: Long? = null
    /** When the run's first room started (results' run time). */
    private var runStartMs = 0L
    /** Score and combos when the current room's count began (the last clear, or the run's start). */
    private var roomStartScore = 0
    private var roomStartCombos = 0
    /** The open results (null while a room is being fought, in the lobby, or after a loss or End raid). */
    private var results: OpenResults? = null

    /** The results as of the clear; readiness is live. */
    private class OpenResults(
        val roomIndex: Int, val kind: RoomKind, val wing: String, var points: Int, var score: Int,
        val roomMs: Long, val runMs: Long, val combos: Int, val runCombos: Int,
        val room: Map<String, RaidStats>, val run: Map<String, RaidStats>, val openedAtMs: Long, val lastRoom: Boolean,
    ) {
        val continued = mutableSetOf<String>()
        var hostContinued = false
    }

    /** The hidden run set for the next run, or this run's (a [Balance.specialRuns] id; null = the difficulty's run). */
    private var specialRun: String? = null

    /**
     * Ditto Office (the hidden one-room level, Adam Fish alone in the Office Cubes) is set: in the lobby for the next
     * run, then for that run until [reset] brings the table back to the lobby (so its record still reads Ditto Office).
     */
    val dittoOffice: Boolean get() = specialRun == DITTO_OFFICE

    /**
     * The host asks for Ditto Office as the next run (the secret search). Only in the lobby: false (and nothing
     * changes) once a run has started. The table's difficulty and votes are kept for the run after it.
     */
    fun requestDittoOffice(): Boolean {
        if (started || DITTO_OFFICE !in balance.specialRuns) return false
        specialRun = DITTO_OFFICE
        return true
    }

    /** "Back to normal" in the lobby: the next run is the difficulty's again. False (no change) during a run. */
    fun clearDittoOffice(): Boolean {
        if (started) return false
        specialRun = null
        return true
    }

    /**
     * The run's label for records and boards: [DITTO_OFFICE] for a Ditto Office run, else the difficulty's id
     * ("easy", "normal", "hard").
     */
    val runLabel: String get() = specialRun ?: difficulty.name.lowercase()

    companion object {
        /** The Ditto Office run's id ([Balance.specialRuns]) and record label. */
        const val DITTO_OFFICE = "ditto_office"
    }

    var roomIndex: Int = 0
        private set
    var kind: RoomKind = RoomKind.NORMAL
        private set
    /** The current room's wing; in the lobby, the first room's wing for the current difficulty. */
    val wing: String get() = currentWing ?: profile.rooms.firstOrNull()?.wing ?: profile.bossWing ?: ""
    var started: Boolean = false
        private set
    var score: Int = 0
        private set
    var combos: Int = 0
        private set
    var knockdowns: Int = 0
        private set
    /** No connected hero was left up; the room stops until [reset]. */
    var lost: Boolean = false
        private set
    /** The host ended the raid (End raid); the room stops until [reset]. */
    var ended: Boolean = false
        private set
    /** The boss room was cleared; the room stops until [reset]. */
    var won: Boolean = false
        private set
    /** The room clock ran out; the monsters stay enraged until the room is cleared. */
    var enraged: Boolean = false
        private set

    /** Over (lost, ended or won): no more casts, attacks, catches or loot. */
    private val over: Boolean get() = lost || ended || won

    /** The host ends the raid in progress: no more casts, attacks, catches or loot until [reset]. */
    fun end() {
        if (!started) return
        ended = true
        pendingHeals.clear()
        activeTelegraph = null
    }
    /** The players' majority vote (see [vote]), or the [lockDifficulty] pick; fixed once the raid has started. */
    var difficulty: Difficulty = Difficulty.NORMAL
        set(value) { if (!started) field = lockedDifficulty ?: value }

    /**
     * The host's fixed pick (System Configuration, or the `RR_DIFFICULTY` test switch); null = the players' vote.
     * While it's set, votes, a seat leaving the lobby and [reset] don't change the difficulty.
     */
    var lockedDifficulty: Difficulty? = null
        private set

    /** A host pick made during a run: it applies from the next run (at [reset]), never to the run in progress. */
    var pendingHostDifficulty: HostDifficulty? = null
        private set

    /** The host's choice: [pick] fixes the difficulty, null hands it back to the players' vote. */
    data class HostDifficulty(val pick: Difficulty?)

    /**
     * The host fixes the table's difficulty ([pick]) or hands it back to the players' vote (null). In the lobby
     * it applies at once; once the raid has started it waits for the next run ([pendingHostDifficulty]).
     */
    fun setHostDifficulty(pick: Difficulty?) {
        if (started) {
            pendingHostDifficulty = if (pick == lockedDifficulty) null else HostDifficulty(pick)
            return
        }
        pendingHostDifficulty = null
        lockedDifficulty = pick
        difficulty = pick ?: Difficulty.tally(seats.values.map { it.vote })
    }

    /** Test runs (`RR_DIFFICULTY`): the same as [setHostDifficulty] with a pick. */
    fun lockDifficulty(pick: Difficulty) = setHostDifficulty(pick)

    /** A player's difficulty vote in the lobby; the table's difficulty is the majority (ties: easier). */
    fun vote(id: String, difficulty: Difficulty) {
        val s = seats[id] ?: return
        if (started) return
        s.vote = difficulty
        this.difficulty = Difficulty.tally(seats.values.map { it.vote })
    }

    private val reviveWindowMs: Long get() = profile.reviveWindowMs.takeIf { it > 0 } ?: balance.raid.reviveWindowMs.getValue(difficulty)

    /**
     * This run's profile (rooms, multipliers, clocks), fixed once the raid has started: the hidden run's when one is
     * set ([dittoOffice]: fixed numbers whatever the table's difficulty), else the difficulty's.
     */
    private val profile: DifficultyProfile get() =
        specialRun?.let { balance.specialRuns[it] } ?: balance.difficulties.getValue(difficulty)

    /** Rooms in this run: the profile's rooms, then the boss room. */
    val roomCount: Int get() = profile.rooms.size + 1

    /**
     * What ability [abilityWireId] would do to a hero with [targetMaxHp] if it landed now, before counters
     * (this run's profile and enrage; a lethal signature is at least [targetMaxHp]). The host's `Targeted.damage`.
     * 0 for an unknown id.
     */
    fun abilityDamage(abilityWireId: Int, targetMaxHp: Int): Int {
        val ability = balance.ability(abilityWireId) ?: return 0
        return Abilities.damage(ability, profile, enraged, targetMaxHp)
    }

    private val roomClockMs: Long get() = if (kind == RoomKind.BOSS) profile.bossClockMs else profile.roomClockMs

    /** Heroes the room is sized for: alive and connected (at least 1). */
    private fun headCount(): Int = maxOf(1, seats.values.count { it.counted })

    val playerCount: Int get() = seats.size

    /**
     * Adds a player (or keeps an existing one's power, hand and HP). False for an unknown class, or
     * for a new player once the raid has started (the table is locked). A seated player who comes
     * back after the start keeps their original hero, whatever class they ask for.
     */
    fun addPlayer(id: String, classId: String, nowMs: Long): Boolean {
        val cls = balance.classes.firstOrNull { it.id == classId } ?: return false
        val existing = seats[id]
        if (existing != null && (started || existing.classId == classId)) return true
        if (started) return false
        seats[id] = Seat(classId, PowerBar.start(nowMs, balance.power), Hand.deal(cls.deck, balance.raid.handSize), cls.raidHp)
        return true
    }

    fun removePlayer(id: String) {
        if (!started) seats[id]?.let { gone -> difficulty = Difficulty.tally(seats.values.filter { it !== gone }.map { it.vote }) }
        seats.remove(id)
        seats.values.forEach { if (it.guardBy == id) it.guardBy = null }
    }

    /**
     * Spawns room [roomIndex] of this difficulty's run for the players seated now (rescaled every
     * room): the profile's rooms (wing + kind) in order, then the boss room (in the profile's boss wing,
     * else the last room's). The run's monsters come from [RunDraw], shuffled from [rng] when the run
     * starts: no monster twice per run. [roomKind] overrides the kind (tests; door votes later). The
     * difficulty is fixed from here on.
     */
    fun startRoom(nowMs: Long, roomKind: RoomKind? = null) {
        openForContinue()?.let { leaveResults(it, nowMs) }
        val rooms = profile.rooms
        val planned = rooms.getOrNull(roomIndex)
        currentWing = planned?.wing ?: profile.bossWing ?: rooms.last().wing
        kind = roomKind ?: planned?.kind ?: RoomKind.BOSS
        val players = headCount()
        val bracket = profile.bracket(balance.scaling, players)
        val count = bracket.monstersMin + rng.nextInt(bracket.monstersMax - bracket.monstersMin + 1)
        // The run's draw is made once, when the run starts (a reset starts a new one).
        val draw = (if (started) runDraw else null) ?: RunDraw.start(balance, profile, rng).also { runDraw = it }
        val defs = buildList {
            when (kind) {
                // The boss, plus the bracket's count minus one grunts.
                RoomKind.BOSS -> add(draw.boss)
                RoomKind.ELITE -> draw.nextElite()?.let { add(it) }
                else -> {}
            }
            // A boss alone (Ditto Office): no grunts beside it, whatever the party size.
            val alone = kind == RoomKind.BOSS && profile.bossAlone
            while (size < count && !alone) add(draw.nextGrunt() ?: break)
        }
        // Treasure rooms are weaker; every room scales with the difficulty.
        val hpPct = (if (kind == RoomKind.TREASURE) balance.treasure.hpPct else 100) * profile.hpPct / 100
        roomHpPct = hpPct
        val partyPct = partyHpPct(hpPct, players)
        scaledFor = players
        monsters = defs.map { def ->
            val weak = balance.weaknessesOf(def)
            val period = (balance.weakness.glowMs + balance.weakness.darkMs) * weak.size
            val offset = rng.nextLongInRange(0, period - 1)
            MonsterState.spawn(def, players, nowMs, balance, cycleOffsetMs = -offset, hpPct = partyPct)
                .copy(nextAttackAtMs = nowMs + Combat.nextAttackDelayMs(bracket, rng))
        }
        // Monsters with abilities wind one up after the first delay, then on their timer.
        abilityClocks = defs.map { def -> AbilityClock(if (Abilities.hasAbilities(def)) nowMs + profile.firstAbilityMs else 0L) }
        activeTelegraph = null
        quietUntilMs = 0L
        lastTelegraphEndMs = null
        // A Treasure room is an ordinary fight: its potions and heal come with its clear ([dropTreasure]).
        // Potions nobody took on the last results screen are gone.
        loot = emptyList()
        clearedAtMs = null
        results = null
        roomKnockdowns = 0
        roomStartMs = nowMs
        if (!started) {
            // The run starts: its clock and every count from zero.
            runStartMs = nowMs
            roomStartScore = score
            roomStartCombos = combos
            seats.values.forEach { it.roomStats = RaidStats(); it.runStats = RaidStats() }
        }
        enraged = false
        started = true
    }

    /**
     * Call regularly (~20 Hz). Lands poison, monster attacks, expired heal catches and
     * knockdown returns, and starts the next room once the results after a clear are done
     * (everyone continued, the timeout, or the host continued; see [results]).
     * True if a new room started.
     */
    fun tick(nowMs: Long): Boolean {
        if (over) return false
        // Unconscious heroes nobody saved in time die (the clock is paused while their phone is away).
        seats.forEach { (id, s) ->
            if (s.unconscious && !s.away && !betweenRooms && s.unconsciousUntilMs <= nowMs) {
                s.dead = true
                s.belt.clear()
                seats.values.forEach { if (it.guardBy == id) it.guardBy = null }
                events += RaidEvent.HeroDied(id)
            }
        }
        // Heals nobody caught in time count as a miss (the window stands still between rooms).
        if (!betweenRooms) pendingHeals.filter { it.deadlineMs <= nowMs }.forEach { resolveHeal(it, CatchQuality.MISSED, nowMs) }

        if (clearedAtMs == null && monsters.isNotEmpty()) {
            if (!enraged && nowMs >= roomStartMs + roomClockMs) enrage(nowMs)
            monsters = monsters.mapIndexed { i, m ->
                val (dealt, next) = Combat.tickPoison(m, nowMs, balance)
                if (dealt > 0) {
                    m.poison?.let { credit(it.by, damage = dealt) }
                    val killed = m.alive && !next.alive
                    events += RaidEvent.PoisonTick(i, dealt, killed)
                    if (killed) addPoints(killPoints(m, nowMs))
                }
                next
            }
            monsters = monsters.mapIndexed { i, m -> attackIfDue(i, m, nowMs) }
            runAbilities(nowMs)
            checkCleared(nowMs)
        }
        // The cleared room stays cleared: nobody can act during the results, so the party-loss check
        // waits for the next room's first tick (a hero who is still away loses there as before).
        if (won || (!betweenRooms && checkLost())) return false

        val open = results ?: return false
        if (!open.hostContinued && nowMs - open.openedAtMs < balance.raid.resultsTimeoutMs) {
            val needed = waitedFor()
            if (needed.isEmpty() || !open.continued.containsAll(needed)) return false
        }
        roomIndex++
        startRoom(nowMs)
        return true
    }

    /** Seated, connected players: the next room waits for each of them to continue (dead heroes too). */
    private fun waitedFor(): List<String> = seats.filter { !it.value.away }.keys.toList()

    /**
     * The results screen after the room just cleared, or after the boss room (the raid is won); null while
     * a room is being fought, before the raid, and after a loss or End raid.
     */
    fun results(nowMs: Long): ResultsView? {
        val open = results ?: return null
        if (lost || ended) return null
        val needed = waitedFor()
        return ResultsView(
            roomIndex = open.roomIndex, kind = open.kind, wing = open.wing, roomCount = roomCount,
            roomPoints = open.points, score = open.score, roomMs = open.roomMs, runMs = open.runMs,
            combos = open.combos, runCombos = open.runCombos,
            heroes = seats.map { (id, s) ->
                HeroResultView(id, s.classId, open.room[id] ?: RaidStats(), open.run[id] ?: RaidStats(), id in open.continued, s.away)
            },
            ready = needed.count { it in open.continued },
            needed = needed.size,
            msLeft = if (open.lastRoom) 0 else (open.openedAtMs + balance.raid.resultsTimeoutMs - nowMs).coerceAtLeast(0),
            lastRoom = open.lastRoom,
        )
    }

    /**
     * [id] tapped CONTINUE on room [roomIndex]'s results. False (and nothing changes) when no results are
     * open, they are another room's (a late Continue), [id] isn't seated, or already continued.
     */
    @Suppress("UNUSED_PARAMETER")
    fun continueRoom(id: String, roomIndex: Int, nowMs: Long): Boolean {
        val open = openForContinue() ?: return false
        if (roomIndex != open.roomIndex || id !in seats || !open.continued.add(id)) return false
        events += RaidEvent.ResultsUpdated(open.roomIndex)
        return true
    }

    /** The host tapped CONTINUE: the next room starts on the next [tick]. False when there is nothing to continue. */
    @Suppress("UNUSED_PARAMETER")
    fun hostContinue(nowMs: Long): Boolean {
        val open = openForContinue() ?: return false
        if (open.hostContinued) return false
        open.hostContinued = true
        return true
    }

    /** Results waiting for a CONTINUE (not the boss room's: the raid is won). */
    private fun openForContinue(): OpenResults? = results?.takeIf { !it.lastRoom && !over }

    /**
     * The time between rooms is neutral: while the results are up, power and revive windows stand still
     * (every other combat timer already does, the room being empty), so reading fast or slow changes nothing.
     */
    private val betweenRooms: Boolean get() = openForContinue() != null

    /** The time power and defenses are read at: held at the clear while the results are up. */
    private fun heldClock(nowMs: Long): Long = openForContinue()?.openedAtMs ?: nowMs

    /**
     * The results close and the next room starts: every hero gets `raid.betweenRoomPower` on top of the
     * power frozen at the clear, revive windows run again from where they stopped, and blocks, dodges,
     * guards, taunts and heal catches still up at the clear keep the time they had left. (Nothing new can
     * start meanwhile: every action but taking a Treasure potion is refused between rooms.)
     */
    private fun leaveResults(open: OpenResults, nowMs: Long) {
        val gap = (nowMs - open.openedAtMs).coerceAtLeast(0)
        val at = open.openedAtMs
        seats.values.forEach { s ->
            val milli = (s.power.milliAt(at) + balance.raid.betweenRoomPower * 1000).coerceAtMost(balance.power.max * 1000)
            s.power = PowerBar(milli, nowMs, balance.power)
            if (s.unconscious && !s.away) s.unconsciousUntilMs = nowMs + s.pausedLeftMs
            if (s.blockUntilMs > at) s.blockUntilMs += gap
            if (s.dodgeUntilMs > at) s.dodgeUntilMs += gap
            if (s.guardUntilMs > at) s.guardUntilMs += gap
            if (s.tauntUntilMs > at) s.tauntUntilMs += gap
        }
        // A heal catch in flight at the clear gets the time it had left.
        pendingHeals.forEach { if (it.deadlineMs > at) it.deadlineMs += gap }
    }

    /**
     * Plays [cardWireId]. [monsterIndex] picks the monster for single-target attacks (-1 = the
     * first living one). [targetPlayerId] picks the teammate for ally cards (null = yourself for
     * allyOrSelf cards).
     */
    fun cast(playerId: String, cardWireId: Int, nowMs: Long, monsterIndex: Int = -1, targetPlayerId: String? = null): CastOutcome {
        val seat = seats[playerId] ?: return CastOutcome(CastStatus.INVALID, cardWireId)
        if (over) return CastOutcome(CastStatus.INVALID, cardWireId)
        // Between rooms (the results are up) nothing can be played: no card, potion or Interrupt, nothing spent.
        if (betweenRooms) return CastOutcome(CastStatus.NO_TARGET, cardWireId)
        // Interrupt is a button, sent as a cast with its reserved wire id.
        if (cardWireId == balance.raid.interruptWireId) return interrupt(playerId, seat, nowMs)
        // A belt potion travels as a cast: its loot wire id (600s) in place of a card's (400s).
        balance.loot.firstOrNull { it.wireId == cardWireId }?.let { return useItem(playerId, seat, it, nowMs, targetPlayerId) }
        val card = balance.cardByWireId(cardWireId) ?: return CastOutcome(CastStatus.INVALID, cardWireId)
        if (!seat.hand.holds(card.id)) return CastOutcome(CastStatus.INVALID, cardWireId)
        if (seat.down(nowMs)) return CastOutcome(CastStatus.KNOCKED_DOWN, cardWireId)

        return if (card.isAttack) castAttack(playerId, seat, card, nowMs, monsterIndex)
        else castSupport(playerId, seat, card, nowMs, targetPlayerId)
    }

    private fun pay(seat: Seat, card: CardDef, nowMs: Long): Boolean {
        val paid = seat.power.spend(card.cost, heldClock(nowMs)) ?: return false
        seat.power = paid
        seat.hand = seat.hand.play(card.id)
        return true
    }

    private fun castAttack(playerId: String, seat: Seat, card: CardDef, nowMs: Long, monsterIndex: Int): CastOutcome {
        val wire = card.wireId
        if (clearedAtMs != null) return CastOutcome(CastStatus.NO_TARGET, wire)
        val aimed = when {
            card.targetsAll -> -1
            monsterIndex in monsters.indices && monsters[monsterIndex].alive -> monsterIndex
            else -> monsters.indexOfFirst { it.alive }
        }
        if (!card.targetsAll && aimed < 0) return CastOutcome(CastStatus.NO_TARGET, wire)
        if (card.targetsAll && monsters.none { it.alive }) return CastOutcome(CastStatus.NO_TARGET, wire)
        if (!pay(seat, card, nowMs)) return CastOutcome(CastStatus.NO_POWER, wire)

        val targets = if (card.targetsAll) monsters.indices.filter { monsters[it].alive } else listOf(aimed)
        var damage = 0
        var weakness = false
        var shattered = false
        var froze = false
        var kills = 0
        val combosHit = mutableListOf<Combo>()
        val next = monsters.toMutableList()
        for (i in targets) {
            val hpBefore = next[i].hp
            val r = Combat.resolveHit(next[i], Hit(playerId, card.id, nowMs), balance, profile.playerDamagePct)
            // Results count the HP taken, never the overkill.
            credit(playerId, damage = hpBefore - r.monster.hp)
            next[i] = r.monster
            damage += r.damage
            weakness = weakness || r.weaknessHit
            shattered = shattered || r.shattered
            froze = froze || r.froze
            if (r.weaknessHit) addPoints(balance.scoring.weaknessHit)
            if (r.killed) { kills++; addPoints(killPoints(r.monster, nowMs)) }
            combosHit += r.combos
        }
        monsters = next
        if (Combo.STEAM_BURST in combosHit) {
            val (splash, splashKills) = splashAll(balance.combo.steamBurstDamage, nowMs)
            credit(playerId, damage = splash)
            damage += splash
            kills += splashKills
            events += RaidEvent.Splash(playerId, splash, splashKills)
        }
        combosHit.forEach { _ -> combos++; addPoints(balance.scoring.combo) }
        if (card.partyHealPct > 0) {
            seats.forEach { (id, s) -> if (!s.dead) healSeat(id, s, card.partyHealPct, playerId, null) }
        }
        checkCleared(nowMs)
        return CastOutcome(
            status = CastStatus.OK,
            cardWireId = wire,
            damage = damage,
            weaknessHit = weakness,
            combo = combosHit.isNotEmpty(),
            combos = combosHit,
            shattered = shattered,
            froze = froze,
            killed = kills > 0,
            kills = kills,
            monsterIndex = aimed,
        )
    }

    private fun castSupport(playerId: String, seat: Seat, card: CardDef, nowMs: Long, targetPlayerId: String?): CastOutcome {
        val wire = card.wireId
        val targetId = when (card.target) {
            CardTarget.CASTER -> playerId
            CardTarget.ALLY -> targetPlayerId?.takeIf { it != playerId }
            CardTarget.ALLY_OR_SELF -> targetPlayerId ?: playerId
            CardTarget.MONSTER -> null
        }
        val target = targetId?.let { seats[it] } ?: return CastOutcome(CastStatus.NO_TARGET, wire)
        // Revive needs an unconscious teammate; a heal saves one too (any heal does, as in D&D); every
        // other support card needs a standing one. Nothing works on the dead.
        val healsDown = card.healCatch && target.unconscious
        if (target.dead || (card.revive != target.unconscious && !healsDown)) return CastOutcome(CastStatus.NO_TARGET, wire)
        if (!pay(seat, card, nowMs)) return CastOutcome(CastStatus.NO_POWER, wire)
        if (healsDown) {
            // An unconscious hero can't play the catch: the heal lands at once at the caught amount.
            healSeat(targetId, target, balance.heal.catchPct, playerId, CatchQuality.CAUGHT)
            return CastOutcome(CastStatus.OK, wire, targetPlayerId = targetId)
        }
        if (card.healCatch && targetId == playerId) {
            // Heal on yourself (allyOrSelf): you can't catch your own throw, so it lands at once for the solo
            // amount (soloHealPct, as in 1v1). Healing, never a save (healSeat).
            healSeat(targetId, target, card.soloHealPct, playerId, null)
            return CastOutcome(CastStatus.OK, wire, targetPlayerId = targetId)
        }

        var catchId = 0
        if (card.blockMs > 0) target.blockUntilMs = nowMs + card.blockMs
        if (card.dodgeMs > 0) target.dodgeUntilMs = nowMs + card.dodgeMs
        if (card.tauntMs > 0) target.tauntUntilMs = nowMs + card.tauntMs
        if (card.guardMs > 0) { target.guardBy = playerId; target.guardUntilMs = nowMs + card.guardMs }
        if (card.powerGift > 0) target.power = target.power.gain(card.powerGift, heldClock(nowMs))
        if (card.revive) {
            target.hp = pctOf(target.maxHp, balance.raid.reviveHpPct)
            target.unconsciousUntilMs = 0
            // Revive needs an unconscious teammate (ALLY): always a save; the HP it brings back is healing.
            credit(playerId, healing = target.hp, saves = if (targetId != playerId) 1 else 0)
            events += RaidEvent.HeroUp(targetId, playerId)
        }
        if (card.healCatch) {
            catchId = nextCatchId++
            pendingHeals += PendingHeal(catchId, playerId, targetId, nowMs + balance.heal.windowMs + balance.heal.graceMs)
            events += RaidEvent.CatchPrompt(catchId, playerId, targetId, balance.heal.windowMs)
        }
        return CastOutcome(CastStatus.OK, wire, targetPlayerId = targetId, catchId = catchId)
    }

    /**
     * The recipient's phone answered a heal catch. [accuracy] is 0..1 (1 = perfect). Returns the
     * HP healed, or null for an unknown or someone else's catch.
     */
    fun catchResult(playerId: String, catchId: Int, success: Boolean, accuracy: Float, nowMs: Long): Int? {
        val heal = pendingHeals.firstOrNull { it.catchId == catchId && it.toId == playerId } ?: return null
        val quality = when {
            !success -> CatchQuality.MISSED
            accuracy >= balance.heal.perfectAccuracy -> CatchQuality.PERFECT
            else -> CatchQuality.CAUGHT
        }
        return resolveHeal(heal, quality, nowMs)
    }

    private fun resolveHeal(heal: PendingHeal, quality: CatchQuality, nowMs: Long): Int {
        pendingHeals.remove(heal)
        val seat = seats[heal.toId] ?: return 0
        if (seat.dead) return 0
        val pct = when (quality) {
            CatchQuality.PERFECT -> balance.heal.perfectPct
            CatchQuality.CAUGHT -> balance.heal.catchPct
            CatchQuality.MISSED -> balance.heal.missPct
        }
        return healSeat(heal.toId, seat, pct, heal.fromId, quality)
    }

    /**
     * First tap wins (the host judges by arrival order): the potion goes into the tapper's belt. Potions are only
     * there on the results screen after a Treasure room's clear (the one thing that can be done between rooms).
     * True if [playerId] got it; false if someone was first, they can't act, or their belt is full.
     */
    @Suppress("UNUSED_PARAMETER")
    fun claimLoot(playerId: String, lootId: Int, nowMs: Long): Boolean {
        val seat = seats[playerId] ?: return false
        if (over) return false
        val item = loot.firstOrNull { it.lootId == lootId && it.claimedBy == null } ?: return false
        if (!seat.up || seat.belt.size >= balance.raid.beltSlots) return false
        item.claimedBy = playerId
        seat.belt += item.def.wireId
        val before = score
        addPoints(balance.scoring.loot)
        events += RaidEvent.LootClaimed(lootId, item.def.wireId, playerId)
        // Taken on the Treasure room's results: the points show there (its room points and score), not in the next room.
        results?.takeIf { !it.lastRoom }?.let { open ->
            val gained = score - before
            open.points += gained
            open.score += gained
            roomStartScore += gained
            events += RaidEvent.ResultsUpdated(open.roomIndex)
        }
        return true
    }

    /**
     * The host lost (or got back) [id]'s phone. Away heroes are protected, like a divine shield:
     * monsters ignore them, an unconscious one's revive clock pauses, and they don't count for room
     * size (the room rescales now, keeping each monster's HP share) or for the loss rule.
     */
    fun setAway(id: String, away: Boolean, nowMs: Long) {
        val s = seats[id] ?: return
        if (s.away == away) return
        s.away = away
        if (away) {
            s.awaySinceMs = nowMs
            // Between rooms the window is already paused (see [openResults]).
            if (s.unconscious && !betweenRooms) s.pausedLeftMs = (s.unconsciousUntilMs - nowMs).coerceAtLeast(1)
        } else if (s.unconscious && !betweenRooms) {
            s.unconsciousUntilMs = nowMs + s.pausedLeftMs
        }
        if (started && !lost) rescale()
        openForContinue()?.let { events += RaidEvent.ResultsUpdated(it.roomIndex) }
    }

    /**
     * Back to the lobby after a raid (lost, or ended by the host): everyone seated now is alive with
     * a fresh hand, power and an empty belt; rooms and score start over; the table opens again.
     */
    fun reset(nowMs: Long) {
        val keep = seats.map { (id, s) -> Triple(id, s.classId, s.vote) }
        seats.clear()
        started = false
        lost = false
        ended = false
        won = false
        enraged = false
        roomIndex = 0
        currentWing = null
        runDraw = null
        kind = RoomKind.NORMAL
        score = 0
        combos = 0
        knockdowns = 0
        monsters = emptyList()
        abilityClocks = emptyList()
        activeTelegraph = null
        loot = emptyList()
        clearedAtMs = null
        results = null
        pendingHeals.clear()
        events.clear()
        lastTelegraphEndMs = null
        // A hidden run is for one run only: back in the lobby the table plays its normal runs again.
        specialRun = null
        keep.forEach { (id, cls, vote) -> addPlayer(id, cls, nowMs); seats[id]?.vote = vote }
        // A host pick made during the run applies now, for the next one.
        pendingHostDifficulty?.let { setHostDifficulty(it.pick) }
    }

    /** Tests only: drops [id] to 0 HP as a monster hit would. */
    internal fun knockOutForTest(id: String, nowMs: Long) {
        val s = seats[id] ?: return
        s.hp = 0
        knockDown(id, s, nowMs)
    }

    /** Tests only: sets [id]'s HP (1 or more: still up). */
    internal fun setHeroHpForTest(id: String, hp: Int) {
        seats[id]?.let { it.hp = hp.coerceIn(1, it.maxHp) }
    }

    /** Tests only: sets monster [index]'s HP (0 = dead, scoring nothing). */
    internal fun setMonsterHpForTest(index: Int, hp: Int) {
        monsters = monsters.mapIndexed { i, m -> if (i == index) m.copy(hp = hp.coerceIn(0, m.maxHp)) else m }
    }

    /** Tests only: every monster drops dead (scoring nothing) and the room clears as a last kill would. */
    internal fun clearRoomForTest(nowMs: Long) {
        monsters = monsters.map { it.copy(hp = 0) }
        checkCleared(nowMs)
    }

    /**
     * Every seated hero's run totals so far (damage, healing, saves since the run started), in seat order. Unlike
     * [results] this is there after a loss or End raid too: the host's `runs` record is built from it at the end.
     */
    fun runStats(): Map<String, RaidStats> = seats.mapValues { it.value.runStats }

    /** Rooms cleared so far in this run (the room being fought doesn't count until it's cleared). */
    val roomsCleared: Int get() = roomIndex + if (clearedAtMs != null) 1 else 0

    /** Everything that happened since the last call, in order. */
    fun drainEvents(): List<RaidEvent> {
        val out = events.toList()
        events.clear()
        return out
    }

    fun view(nowMs: Long): RoomView {
        val telegraph = currentTelegraph(nowMs)
        val monsterViews = monsters.mapIndexed { i, m ->
            val def = balance.monster(m.defId)
            val w = Weakness.at(nowMs, m.weaknessCycleStartMs, balance.weaknessesOf(def), balance.weakness)
            MonsterView(i, def.wireId, def.name, def.tier, m.hp, m.maxHp, w.element, w.glowing && m.alive,
                m.isFrozen(nowMs) && m.alive, m.isPoisoned(nowMs) && m.alive, m.marked && m.alive,
                boss = def.tier == MonsterTier.BOSS, telegraph = telegraph?.takeIf { it.monsterIndex == i },
                phaseTwo = abilityClocks.getOrNull(i)?.phaseTwo == true)
        }
        val held = heldClock(nowMs)
        val players = seats.map { (id, s) ->
            PlayerView(
                id = id,
                classId = s.classId,
                powerMilli = s.power.milliAt(heldClock(nowMs)),
                hand = s.hand.held.map { balance.card(it).wireId },
                hp = s.hp,
                maxHp = s.maxHp,
                downMs = when {
                    !s.unconscious -> 0
                    s.away || betweenRooms -> s.pausedLeftMs
                    else -> (s.unconsciousUntilMs - nowMs).coerceAtLeast(1)
                },
                blocking = s.blockUntilMs > held,
                dodging = s.dodgeUntilMs > held,
                guardedBy = s.guardBy?.takeIf { s.guardUntilMs > held },
                taunting = s.tauntUntilMs > held,
                life = s.life,
                reviveWindowMs = reviveWindowMs,
                away = s.away,
                shieldMs = if (s.away) (balance.raid.awayShieldMs - (nowMs - s.awaySinceMs)).coerceAtLeast(0) else 0,
                belt = s.belt.toList(),
                lastHitBy = s.lastHitBy,
                vote = s.vote,
                interruptReady = s.interruptsUsed < balance.raid.interruptsPerRun,
            )
        }
        val lootViews = loot.map { LootView(it.lootId, it.def.wireId, it.def.name, it.claimedBy) }
        return RoomView(roomIndex, kind, wing, monsterViews, cleared = clearedAtMs != null, players = players,
            loot = lootViews, score = score, combos = combos, knockdowns = knockdowns, lost = lost, difficulty = difficulty,
            roomMsLeft = roomMsLeft(nowMs), enraged = enraged, won = won, roomCount = roomCount)
    }

    // ---- internals ----

    /** [pct] % of [max], at least 1 (heals: [healSeat]). Internal so tests compute the same amounts. */
    internal fun pctOf(max: Int, pct: Int) = maxOf(1, max * pct / 100)

    /** Heals [seat]; any heal brings an unconscious hero back up. The dead get nothing. */
    private fun healSeat(id: String, seat: Seat, pct: Int, fromId: String?, quality: CatchQuality?): Int {
        if (seat.dead) return 0
        val wasDown = seat.unconscious
        val before = maxOf(0, seat.hp)
        seat.hp = minOf(seat.maxHp, before + pctOf(seat.maxHp, pct))
        val amount = seat.hp - before
        // Results: HP actually restored (no overheal); a save is bringing a teammate up, never yourself.
        if (fromId != null) credit(fromId, healing = amount, saves = if (wasDown && fromId != id) 1 else 0)
        if (wasDown) {
            seat.unconsciousUntilMs = 0
            events += RaidEvent.HeroUp(id, fromId)
        }
        events += RaidEvent.Healed(fromId ?: id, id, amount, quality)
        return amount
    }

    /** A belt potion on [targetPlayerId] (null = yourself). Costs no power. */
    private fun useItem(playerId: String, seat: Seat, item: LootDef, nowMs: Long, targetPlayerId: String?): CastOutcome {
        val wire = item.wireId
        if (!seat.up) return CastOutcome(CastStatus.KNOCKED_DOWN, wire)
        if (wire !in seat.belt) return CastOutcome(CastStatus.INVALID, wire)
        val targetId = targetPlayerId ?: playerId
        val target = seats[targetId] ?: return CastOutcome(CastStatus.NO_TARGET, wire)
        // Health Potion saves the unconscious; Surge Potion only helps a hero who is up.
        if (target.dead || (item.healPct <= 0 && !target.up)) return CastOutcome(CastStatus.NO_TARGET, wire)
        seat.belt.remove(wire)
        if (item.healPct > 0) healSeat(targetId, target, item.healPct, playerId, null)
        if (item.refillPower) target.power = target.power.gain(balance.power.max, heldClock(nowMs))
        events += RaidEvent.ItemUsed(playerId, targetId, wire)
        return CastOutcome(CastStatus.OK, wire, targetPlayerId = targetId)
    }

    /** The room's HP % for [players] heroes: [roomPct] × the profile's `partyHpPct` for that size (100 when unset). */
    private fun partyHpPct(roomPct: Int, players: Int): Int = roomPct * (profile.partyHpPct[players] ?: 100) / 100

    /** Rescales the living monsters for the heroes counted now, keeping each one's HP share. */
    private fun rescale() {
        val players = headCount()
        if (players == scaledFor || monsters.isEmpty()) return
        monsters = monsters.map { m ->
            val max = maxOf(1, Scaling.monsterHp(balance.monster(m.defId).hp, players, balance.scaling) * partyHpPct(roomHpPct, players) / 100)
            val hp = if (m.hp <= 0) 0 else maxOf(1, ((m.hp.toLong() * max + m.maxHp - 1) / m.maxHp).toInt())
            m.copy(maxHp = max, hp = hp)
        }
        scaledFor = players
    }

    /** Lost when at least one hero is connected and none of the connected heroes is up. */
    private fun checkLost(): Boolean {
        if (!started || lost) return lost
        if (seats.values.none { !it.away } || seats.values.any { it.active }) return false
        lost = true
        pendingHeals.clear()
        activeTelegraph = null
        events += RaidEvent.RaidLost(roomIndex, score)
        return true
    }

    /** Kill points; the boss scores its time bonus: 1,000 − 10 per whole second since its room started (floor 200). */
    private fun killPoints(m: MonsterState, nowMs: Long): Int = when (balance.monster(m.defId).tier) {
        MonsterTier.GRUNT -> balance.scoring.monsterKill
        MonsterTier.ELITE -> balance.scoring.eliteKill
        MonsterTier.BOSS -> {
            val s = balance.scoring
            val seconds = ((nowMs - roomStartMs).coerceAtLeast(0) / 1000).toInt()
            maxOf(s.bossKillFloor, s.bossKill - s.bossKillPerSecond * seconds)
        }
    }

    /** The room clock: ms left before the monsters enrage; frozen at the clear; 0 in the lobby. */
    private fun roomMsLeft(nowMs: Long): Long {
        if (!started) return 0
        val at = clearedAtMs ?: nowMs
        return (roomStartMs + roomClockMs - at).coerceAtLeast(0)
    }

    /** The clock ran out: every pending attack comes sooner, and later ones are rolled shorter. */
    private fun enrage(nowMs: Long) {
        enraged = true
        val pct = profile.enrageAttackPct
        monsters = monsters.map { m ->
            if (!m.alive || m.nextAttackAtMs <= nowMs) m else m.copy(nextAttackAtMs = nowMs + (m.nextAttackAtMs - nowMs) * pct / 100)
        }
        events += RaidEvent.Enraged(roomIndex)
    }

    /** Monster damage: × the difficulty's damage %, and × the enrage % once the clock has run out. */
    private fun monsterDamage(def: MonsterDef): Int = Combat.attackDamage(def, profile, enraged)

    /** Attack delay rolled from the bracket, shortened while enraged. */
    private fun attackDelayMs(bracket: BracketBalance): Long {
        val d = Combat.nextAttackDelayMs(bracket, rng)
        return if (enraged) d * profile.enrageAttackPct / 100 else d
    }

    private fun addPoints(points: Int) {
        score += if (kind == RoomKind.ELITE) points * balance.scoring.eliteRoomPct / 100 else points
    }

    private fun splashAll(amount: Int, nowMs: Long): Pair<Int, Int> {
        var dealt = 0
        var kills = 0
        monsters = monsters.map { m ->
            if (!m.alive) m else {
                val hp = (m.hp - amount).coerceAtLeast(0)
                dealt += m.hp - hp
                if (hp == 0) { kills++; addPoints(killPoints(m, nowMs)) }
                m.copy(hp = hp)
            }
        }
        return dealt to kills
    }

    private fun checkCleared(nowMs: Long) {
        if (clearedAtMs != null || monsters.isEmpty() || monsters.any { it.alive }) return
        clearedAtMs = nowMs
        activeTelegraph = null
        // The boss room ends the raid: a heal still in flight lands as a miss. Otherwise it waits out the results.
        if (kind == RoomKind.BOSS) pendingHeals.toList().forEach { resolveHeal(it, CatchQuality.MISSED, nowMs) }
        val clean = roomKnockdowns == 0
        val before = score
        if (clean) addPoints(balance.scoring.cleanRoom)
        events += RaidEvent.RoomCleared(roomIndex, clean, score - before)
        val boss = kind == RoomKind.BOSS
        if (kind == RoomKind.TREASURE) dropTreasure()
        // Victory. Full clear: nobody died (knockdowns are fine).
        if (boss && seats.values.none { it.dead }) score += balance.scoring.fullClear
        openResults(nowMs, lastRoom = boss)
        if (boss) {
            won = true
            pendingHeals.clear()
            events += RaidEvent.RaidWon(score)
        }
    }

    /**
     * A Treasure room's clear: every living hero is healed `treasure.partyHealPct` (nobody's healing or save; an
     * unconscious hero comes back up) and `treasure.lootMin..lootMax` potions drop, to be taken on the results screen
     * ([claimLoot]) until the next room starts.
     */
    private fun dropTreasure() {
        seats.forEach { (id, s) -> if (!s.dead) healSeat(id, s, balance.treasure.partyHealPct, null, null) }
        val drops = balance.treasure.lootMin + rng.nextInt(balance.treasure.lootMax - balance.treasure.lootMin + 1)
        if (balance.loot.isEmpty()) return
        loot = List(drops) { Loot(nextLootId++, balance.loot[rng.nextInt(balance.loot.size)]) }
        loot.forEach { events += RaidEvent.LootDropped(it.lootId, it.def.wireId) }
    }

    /**
     * The room was cleared: the results freeze this room's numbers, and the next room's count starts now
     * (heals and saves while the screen is up belong to the next room; a Treasure potion's points stay with this one,
     * [claimLoot]).
     */
    private fun openResults(nowMs: Long, lastRoom: Boolean) {
        results = OpenResults(
            roomIndex = roomIndex, kind = kind, wing = wing, points = score - roomStartScore, score = score,
            roomMs = nowMs - roomStartMs, runMs = nowMs - runStartMs, combos = combos - roomStartCombos, runCombos = combos,
            room = seats.mapValues { it.value.roomStats }, run = seats.mapValues { it.value.runStats },
            openedAtMs = nowMs, lastRoom = lastRoom,
        )
        roomStartScore = score
        roomStartCombos = combos
        seats.values.forEach { it.roomStats = RaidStats() }
        // Revive windows stand still while the results are up (as going away does); [leaveResults] restarts them.
        if (!lastRoom) seats.values.forEach { s ->
            if (s.unconscious && !s.away) s.pausedLeftMs = (s.unconsciousUntilMs - nowMs).coerceAtLeast(1)
        }
        events += RaidEvent.ResultsUpdated(roomIndex)
    }

    /** Adds to [id]'s room and run numbers (ignored for someone no longer seated). */
    private fun credit(id: String, damage: Int = 0, healing: Int = 0, saves: Int = 0) {
        val s = seats[id] ?: return
        if (damage == 0 && healing == 0 && saves == 0) return
        val add = RaidStats(damage, healing, saves)
        s.roomStats = s.roomStats + add
        s.runStats = s.runStats + add
    }

    private fun attackIfDue(index: Int, m: MonsterState, nowMs: Long): MonsterState {
        if (!m.alive || m.nextAttackAtMs == 0L || m.nextAttackAtMs > nowMs) return m
        val bracket = profile.bracket(balance.scaling, headCount())
        // Frozen monsters wait until the freeze ends.
        if (m.isFrozen(nowMs)) return m.copy(nextAttackAtMs = m.frozenUntilMs)
        // Unconscious, dead and disconnected heroes are never targeted.
        val standing = seats.filter { it.value.active }
        val next = m.copy(nextAttackAtMs = nowMs + attackDelayMs(bracket))
        if (standing.isEmpty()) return next
        // While a charge winds up at a hero (an active taunter, or the named hero), ordinary attacks go for
        // someone else, so the counter raised for the charge is there when it lands. Alone, that hero is hit
        // as usual (and the block, dodge, guard or taunt is used up as the cards say).
        val charging = chargeTargetId(nowMs)
        val pool = standing.filterKeys { it != charging }.ifEmpty { standing }
        val taunter = pool.entries.firstOrNull { it.value.tauntUntilMs > nowMs }
        val (targetId, target) = taunter?.toPair() ?: pool.entries.elementAt(rng.nextInt(pool.size)).toPair()
        val def = balance.monster(m.defId)
        if (taunter != null) target.tauntUntilMs = 0 // a taunt draws one attack

        events += strike(index, targetId, target, monsterDamage(def), guardable = true, nowMs = nowMs)
        return next.copy(lastAttack = Setup(targetId, nowMs))
    }

    /**
     * One hit of [base] damage from monster [index] on [targetId]: a dodge or block absorbs it (and is
     * used up); otherwise, when [guardable], an active guard takes [EffectsBalance.guardDamagePct] of it.
     * 0 HP knocks the hero down.
     */
    private fun strike(index: Int, targetId: String, target: Seat, base: Int, guardable: Boolean, nowMs: Long): RaidEvent.MonsterAttack {
        if (target.dodgeUntilMs > nowMs) {
            target.dodgeUntilMs = 0
            return RaidEvent.MonsterAttack(index, targetId, 0, blocked = false, dodged = true, guardId = null, knockedDown = false)
        }
        if (target.blockUntilMs > nowMs) {
            target.blockUntilMs = 0
            return RaidEvent.MonsterAttack(index, targetId, 0, blocked = true, dodged = false, guardId = null, knockedDown = false)
        }
        val guardId = if (!guardable) null else target.guardBy?.takeIf { target.guardUntilMs > nowMs && seats[it]?.active == true }
        val hurtId = guardId ?: targetId
        val hurt = seats.getValue(hurtId)
        val damage = if (guardId != null) maxOf(1, base * balance.effects.guardDamagePct / 100) else base
        if (guardId != null) { target.guardBy = null; target.guardUntilMs = 0 }
        hurt.hp = (hurt.hp - damage).coerceAtLeast(0)
        hurt.lastHitBy = index
        val downed = hurt.hp == 0
        if (downed) knockDown(hurtId, hurt, nowMs)
        return RaidEvent.MonsterAttack(index, targetId, damage, blocked = false, dodged = false, guardId = guardId, knockedDown = downed)
    }

    /**
     * The hero the room's charge will hit if it lands now (an active taunter, else the named hero), or null
     * when no charge is winding up.
     */
    private fun chargeTargetId(nowMs: Long): String? {
        val t = currentTelegraph(nowMs) ?: return null
        if (balance.ability(t.abilityWireId)?.kind != AbilityKind.CHARGE) return null
        return seats.entries.firstOrNull { it.value.active && it.value.tauntUntilMs > nowMs }?.key ?: t.targetId
    }

    /**
     * The room's telegraph as of [nowMs], its landing pushed back by any freeze since the last tick;
     * null when there is none, or its monster died, the room was cleared or the raid is over.
     */
    private fun currentTelegraph(nowMs: Long): Telegraph? {
        val a = activeTelegraph ?: return null
        val m = monsters.getOrNull(a.telegraph.monsterIndex)
        if (over || clearedAtMs != null || m == null || !m.alive) return null
        val pause = Abilities.frozenWithin(m, a.countedToMs, nowMs)
        return if (pause == 0L) a.telegraph else a.telegraph.copy(landsAtMs = a.telegraph.landsAtMs + pause)
    }

    /**
     * Abilities, once per tick: the active telegraph's wind-up (paused while its monster is frozen) and
     * landing, then, if none is active and the room's quiet gap is over, the first monster whose timer is
     * due starts one.
     */
    private fun runAbilities(nowMs: Long) {
        activeTelegraph?.let { a ->
            val t = currentTelegraph(nowMs)
            if (t == null) { activeTelegraph = null; telegraphOver(a.telegraph.monsterIndex, nowMs); return@let }
            a.telegraph = t
            a.countedToMs = nowMs
            if (nowMs >= t.landsAtMs && !monsters[t.monsterIndex].isFrozen(nowMs)) {
                activeTelegraph = null
                land(t, nowMs)
                telegraphOver(t.monsterIndex, nowMs)
            }
        }
        if (activeTelegraph != null) return
        // A boss under its recovery's threshold starts it after a short beat (its own `quietBeforeMs`, not the room's
        // longer quiet gap or its timer), once per fight. It never starts for a dead boss: a lethal hit, poison tick or
        // splash landed before this (same tick: lethal wins).
        for (i in monsters.indices) if (startRecoveryIfDue(i, nowMs)) return
        if (nowMs < quietUntilMs) return
        // At most one telegraph per room: a monster that comes due meanwhile waits its turn.
        for (i in monsters.indices) {
            val m = monsters[i]
            val clock = abilityClocks.getOrNull(i) ?: continue
            if (!m.alive || clock.nextAtMs == 0L || clock.nextAtMs > nowMs) continue
            if (m.isFrozen(nowMs)) { clock.nextAtMs = m.frozenUntilMs; continue }
            if (startTelegraph(i, m, clock, nowMs)) return
        }
    }

    /**
     * A telegraph is over (landed, fizzled, interrupted, or its monster died): that monster's next one
     * is its interval from now, and the room stays quiet for at least the difficulty's `minQuietMs`.
     */
    private fun telegraphOver(index: Int, nowMs: Long) {
        val clock = abilityClocks.getOrNull(index)
        // Phase two: the gap to the next ability and the room's quiet are the monster's phaseTwoGapPct of phase one's.
        val pct = if (clock?.phaseTwo == true) monsters.getOrNull(index)?.let { balance.monster(it.defId).phaseTwoGapPct } ?: 100 else 100
        clock?.let { if (it.nextAtMs != 0L) it.nextAtMs = nowMs + Abilities.intervalMs(profile, profile.bracket(balance.scaling, headCount())) * pct / 100 }
        quietUntilMs = nowMs + profile.minQuietMs * pct / 100
        lastTelegraphEndMs = nowMs
    }

    /** The wind-up of [ability] for monster [index] now: its own or the profile's, quicker in phase two, never unreadable. */
    private fun windupFor(index: Int, ability: AbilityDef): Long {
        val phaseTwo = abilityClocks.getOrNull(index)?.phaseTwo == true
        val pct = if (phaseTwo) balance.monster(monsters[index].defId).phaseTwoWindupPct else 100
        return Abilities.windupMs(ability, profile, balance.raid.minWindupMs, pct)
    }

    /**
     * Monster [index]'s recovery, if due: it has one, hasn't used it, is alive and under the ability's `belowPct`, its
     * `quietBeforeMs` has passed since the room's last telegraph ended, and someone is in the fight. A frozen boss
     * starts it too (the freeze pauses the wind-up: it delays the heal, never prevents it). It is spent as it starts
     * (an Interrupt or the boss's death cancels it for good).
     */
    private fun startRecoveryIfDue(index: Int, nowMs: Long): Boolean {
        val m = monsters[index]
        val clock = abilityClocks.getOrNull(index) ?: return false
        val id = balance.monster(m.defId).recovery ?: return false
        if (clock.recoveryUsed || seats.values.none { it.active }) return false
        val ability = Abilities.byId(balance, id)
        if (!Abilities.belowRecovery(ability, m.hp, m.maxHp)) return false
        lastTelegraphEndMs?.let { if (nowMs < it + ability.quietBeforeMs) return false }
        clock.recoveryUsed = true
        val t = Telegraph(index, ability.wireId, null, nowMs, nowMs + windupFor(index, ability))
        activeTelegraph = ActiveTelegraph(t, nowMs)
        events += RaidEvent.AbilityTelegraph(t)
        return true
    }

    /** The recovery resolved (landed or interrupted): the monster enters phase two. */
    private fun enterPhaseTwo(index: Int) {
        val clock = abilityClocks.getOrNull(index) ?: return
        if (clock.phaseTwo) return
        clock.phaseTwo = true
        events += RaidEvent.PhaseTwo(index)
    }

    /** Monster [index] starts winding up its next ability. False when nobody is in the fight to aim at. */
    private fun startTelegraph(index: Int, m: MonsterState, clock: AbilityClock, nowMs: Long): Boolean {
        // Retried after an interval if nobody is up; once it starts, [telegraphOver] times the next one.
        clock.nextAtMs = nowMs + Abilities.intervalMs(profile, profile.bracket(balance.scaling, headCount()))
        val standing = seats.filter { it.value.active }.keys.toList()
        if (standing.isEmpty()) return false
        val ability = Abilities.pick(balance.monster(m.defId), clock.uses, balance, rng) ?: run { clock.nextAtMs = 0; return false }
        clock.uses++
        // A charge is aimed at one hero now (the telegraph names them); a slam hits everyone.
        val targetId = if (ability.kind == AbilityKind.CHARGE) standing[rng.nextInt(standing.size)] else null
        val t = Telegraph(index, ability.wireId, targetId, nowMs, nowMs + windupFor(index, ability))
        activeTelegraph = ActiveTelegraph(t, nowMs)
        events += RaidEvent.AbilityTelegraph(t)
        return true
    }

    /**
     * The wind-up is over. CHARGE: an active taunter takes it instead; if the named hero is no longer
     * in the fight (down, away, gone) it fizzles; block/dodge absorb it; a guard takes it at half.
     * SLAM: every hero in the fight, each with their own block or dodge.
     */
    private fun land(t: Telegraph, nowMs: Long) {
        val ability = balance.ability(t.abilityWireId) ?: return
        fun base(s: Seat) = Abilities.damage(ability, profile, enraged, s.maxHp)
        val hits = when (ability.kind) {
            AbilityKind.CHARGE -> {
                val named = t.targetId?.let { seats[it] }
                if (named == null || !named.active) emptyList()
                else {
                    val taunter = seats.entries.firstOrNull { it.value.active && it.value.tauntUntilMs > nowMs }
                    if (taunter != null) taunter.value.tauntUntilMs = 0 // a taunt draws one hit
                    val (id, seat) = taunter?.toPair() ?: (t.targetId to named)
                    monsters = monsters.mapIndexed { i, m -> if (i == t.monsterIndex) m.copy(lastAttack = Setup(id, nowMs)) else m }
                    listOf(strike(t.monsterIndex, id, seat, base(seat), guardable = true, nowMs = nowMs))
                }
            }
            AbilityKind.SLAM -> seats.entries.filter { it.value.active }.toList()
                .map { (id, s) -> strike(t.monsterIndex, id, s, base(s), guardable = false, nowMs = nowMs) }
            AbilityKind.HEAL -> emptyList()
        }
        events += RaidEvent.AbilityLanded(t.monsterIndex, t.abilityWireId, hits)
        if (ability.kind == AbilityKind.HEAL) recover(t.monsterIndex, ability)
    }

    /**
     * A recovery lands on its (living) monster: HP to the ability's `healToPct` of max ([Abilities.recoveredHp]),
     * then phase two. A dead monster's telegraph never reaches here ([currentTelegraph] drops it).
     */
    private fun recover(index: Int, ability: AbilityDef) {
        val m = monsters[index]
        if (!m.alive) return
        val hp = Abilities.recoveredHp(ability, m.hp, m.maxHp)
        monsters = monsters.mapIndexed { i, x -> if (i == index) x.copy(hp = hp) else x }
        events += RaidEvent.MonsterRecovered(index, ability.wireId, hp - m.hp, hp)
        enterPhaseTwo(index)
    }

    /** Interrupt: cancels the room's telegraph (whichever monster), once per hero per run. */
    private fun interrupt(playerId: String, seat: Seat, nowMs: Long): CastOutcome {
        val wire = balance.raid.interruptWireId
        if (seat.interruptsUsed >= balance.raid.interruptsPerRun) return CastOutcome(CastStatus.INVALID, wire)
        if (seat.down(nowMs)) return CastOutcome(CastStatus.KNOCKED_DOWN, wire)
        val t = currentTelegraph(nowMs) ?: return CastOutcome(CastStatus.NO_TARGET, wire)
        activeTelegraph = null
        seat.interruptsUsed++
        events += RaidEvent.AbilityInterrupted(t.monsterIndex, t.abilityWireId, playerId)
        // An interrupted recovery is spent all the same, and the boss turns to phase two.
        if (balance.ability(t.abilityWireId)?.kind == AbilityKind.HEAL) enterPhaseTwo(t.monsterIndex)
        telegraphOver(t.monsterIndex, nowMs)
        return CastOutcome(CastStatus.OK, wire, monsterIndex = t.monsterIndex)
    }

    /** 0 HP: unconscious, and the revive window for this difficulty starts. */
    private fun knockDown(id: String, seat: Seat, nowMs: Long) {
        seat.unconsciousUntilMs = nowMs + reviveWindowMs
        seat.blockUntilMs = 0; seat.dodgeUntilMs = 0; seat.tauntUntilMs = 0
        seat.guardBy = null
        knockdowns++
        roomKnockdowns++
        pendingHeals.filter { it.toId == id }.forEach { pendingHeals.remove(it) }
        events += RaidEvent.HeroDown(id)
    }
}
