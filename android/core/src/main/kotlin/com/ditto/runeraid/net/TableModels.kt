package com.ditto.runeraid.net

import com.ditto.runeraid.bot.BotGesture
import com.ditto.runeraid.bot.BotSkill
import com.ditto.runeraid.proto.Combo
import com.ditto.runeraid.proto.Difficulty as ProtoDifficulty
import com.ditto.runeraid.proto.Element as ProtoElement
import com.ditto.runeraid.proto.HeroClass
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.Difficulty
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.rules.HeroLife
import com.ditto.runeraid.sound.RaidMoment
import com.ditto.runeraid.stats.LocalClaim

sealed interface TablePhase {
    data object Idle : TablePhase
    data class LookingUp(val code: String) : TablePhase
    data class Connecting(val host: String) : TablePhase
    data class Connected(val slot: Int) : TablePhase
}

data class TableUiState(
    val code: String = "",
    val phase: TablePhase = TablePhase.Idle,
    val hostPeerKey: String? = null,
    val error: String? = null,
    /** True while the transports were set by the host (not by this phone's own picker). */
    val transportsSetByHost: Boolean = false,
    val classId: String = "warrior",
    val portraitId: Int = 1,
    val raid: RaidView? = null,
    val lastResult: CastFeedback? = null,
    val roomIndex: Int? = null,
    val roomKind: String = "normal",
    /**
     * The room's wing (balance id, PhaseChange.wing): the monster panel shows that room's background, the same art the
     * host draws. Keeps the last known wing ([RoomBackdrop]); "" before the first. A late joiner gets it from the phase
     * the host sends on join.
     */
    val roomWing: String = "",
    val pendingCatch: PendingCatch? = null,
    val lastHurt: HurtFeedback? = null,
    /** Recent pops (the last 2 s); each party card and monster shows its own. */
    val pops: List<Pop> = emptyList(),
    /** The raid's difficulty (from the host's PhaseChange). */
    val difficulty: Difficulty? = null,
    /** The host fixed the difficulty (System Configuration): votes don't count (PhaseChange.difficulty_set_by_host). */
    val difficultySetByHost: Boolean = false,
    /** A hidden run chosen for the next run or this one ("ditto_office"; PhaseChange.special_run), "" for a normal run. */
    val specialRun: String = "",
    /** The table's event name and label, from the host's `tables` document (empty when the host has no event). */
    val hostEvent: TableEvent = TableEvent(),
    /** Rooms in the run, the boss room included (PhaseChange.room_count; 0 = unknown). */
    val roomCount: Int = 0,
    /** The last telegraph the host warned this phone about (Targeted). */
    val lastTargeted: TargetedAlert? = null,
    /** An Interrupt was sent and the host hasn't settled it yet: the button stays off ([InterruptGate]). */
    val interruptPending: Boolean = false,
    /** Set when the raid is over (lost, or ended by the host) until the host goes back to the lobby. */
    val results: RaidResults? = null,
    /** Bot mode: this phone plays by itself (the shared BotPlayer); null = off. */
    val bot: BotSettings? = null,
    /** The bot's recent moves as finger gestures, for the touch dot and the card lift. */
    val botGestures: List<BotGesture> = emptyList(),
    /** The room results the host sent (RoomResults), until the next room starts; after the boss, into VICTORY. */
    val roomResults: RoomResultsBoard? = null,
    /** Between rooms (results up, not the boss room's): cards, belt potions and Interrupt are off; a Treasure room's loot is claimable then. */
    val betweenRooms: Boolean = false,
    /** The CONTINUE button is live ([ContinueGate]). */
    val canContinue: Boolean = false,
    /** This phone continued: "Waiting for others…". */
    val continueWaiting: Boolean = false,
    /** The power the next room started with (balance `raid.betweenRoomPower`, up to the max) and when, for "+6". */
    val powerRefill: Pair<Int, Long>? = null,
    /**
     * This phone's prize code for the run that just ended (its row kept on this phone), until the lobby; null for a
     * run played as a bot or one this phone didn't see start. The results screen shows it once a record holds it.
     */
    val runClaim: LocalClaim? = null,
    /**
     * My hero's recent Raid sound moments (game sound plan 4; the last 2 s, [RaidSound.prune]), oldest first. Each id is
     * new and larger than the last, so the Cocos page plays each once. Cleared in the lobby and on leaving.
     */
    val sounds: List<RaidSound> = emptyList(),
) {
    val botActive: Boolean get() = bot != null
    /** "Table 4 · DevCon" for the lobby (null when the host shares neither). */
    val tableEventText: String? get() = TableEventLabel.text(hostEvent.tableLabel, hostEvent.eventName)
    /** Seated in a raid in progress (a room has started; the results aren't up). */
    val inRaid: Boolean get() = mySlot != null && results == null && (roomIndex != null || raid?.monsters?.isNotEmpty() == true)
    val mySlot: Int? get() = (phase as? TablePhase.Connected)?.slot
    /** Your hero: the raid view's own (computed once per view) unless the seat changed since that State. */
    val me: HeroView? get() = raid?.let { r -> if (r.mySlot == mySlot) r.me else r.heroes.firstOrNull { it.slot == mySlot } }
    /** The other heroes: the raid view's list (one instance per view, reused while unchanged) unless the seat changed. */
    val teammates: List<HeroView> get() = raid?.let { r -> if (r.mySlot == mySlot) r.teammates else r.heroes.filter { it.slot != mySlot } }.orEmpty()
}

/**
 * A number or word shown on one party card or monster for a moment, so you can see a cast land:
 * a heal (+21), a hit (-18), a support card's name, a failed cast, or just a flash. Twin of RRNet's `Pop`.
 */
data class Pop(
    val id: Int, val target: PopTarget, val text: String, val kind: PopKind, val atMs: Long,
    /** Damage on a hero: the monster that dealt it (its outline color), null otherwise. */
    val source: Int? = null,
)

/**
 * One Raid sound moment for the Cocos page: [kind] `RRSFX_RAID_*` (`RaidSoundKind`), [element] `RRFX_ELEMENT_*`, [atMs]
 * when it was heard (elapsedRealtime). [id] grows by one per moment.
 */
data class RaidSound(val id: Int, val kind: Int, val element: Int, val weakness: Boolean, val atMs: Long) {
    companion object {
        /** Kept as long as pops ([RaidStateMerger.POP_LIFETIME_MS]). */
        fun prune(sounds: List<RaidSound>, nowMs: Long): List<RaidSound> =
            if (sounds.all { nowMs - it.atMs <= RaidStateMerger.POP_LIFETIME_MS }) sounds
            else sounds.filter { nowMs - it.atMs <= RaidStateMerger.POP_LIFETIME_MS }
    }
}

/**
 * The ids of [TableUiState.sounds]: they only grow for the life of the process (never reset at the lobby or on leaving), so
 * the Cocos page can play every id above its high-water mark exactly once. Not locked: `TableClient` calls it under its
 * own lock, so ids and the list change together.
 */
class RaidSoundLog {
    private var nextId = 1

    /** [state] with the 2 s-old sounds pruned and [moments] appended at [nowMs] with fresh ids, oldest first. */
    fun appendSounds(state: TableUiState, moments: List<RaidMoment>, nowMs: Long): TableUiState {
        if (moments.isEmpty()) return state
        val sounds = moments.map { RaidSound(nextId++, it.kind, it.element, it.weakness, nowMs) }
        return state.copy(sounds = RaidSound.prune(state.sounds, nowMs) + sounds)
    }
}

/**
 * How a raid ended. [victory]: the boss fell. [defeat]: no connected hero was left up. Neither: the
 * host ended it. [roomCount]: rooms in the run, the boss room included (0 = unknown).
 */
data class RaidResults(val defeat: Boolean, val roomsCleared: Int, val score: Int, val victory: Boolean = false, val roomCount: Int = 0) {
    /** VICTORY, DEFEAT or RAID OVER. */
    val title: String get() = if (victory) "VICTORY" else if (defeat) "DEFEAT" else "RAID OVER"
}

/**
 * A telegraph on this phone, from the host's Targeted (it buzzes; the countdown comes from the State). [damage]: the hit
 * uncountered. [ability]: the telegraph it belongs to, bound from the next State (0 = not seen yet).
 */
data class TargetedAlert(val id: Int, val monsterIndex: Int, val damage: Int, val ability: Int = 0)

sealed interface PopTarget {
    data class Hero(val slot: Int) : PopTarget
    data class Monster(val index: Int) : PopTarget
}

enum class PopKind { HEAL, DAMAGE, INFO, FLASH }

data class MonsterView(
    val index: Int,
    val wireId: Int,
    val hpPercent: Int,
    /** Glowing weakness, null while dark. */
    val glow: Element?,
    val frozen: Boolean,
    val poisoned: Boolean,
    val marked: Boolean,
    /** The telegraphed ability it's winding up (wire id; 0 = none). */
    val ability: Int = 0,
    /** Ms until it lands when the State arrived (the rules' countdown: freeze pauses included). */
    val abilityMs: Int = 0,
    /** The whole wind-up (the sweep's full length). */
    val abilityWindupMs: Int = 0,
    /** The hero a charge is aimed at (slot); null = every hero (a slam). */
    val abilityTarget: Int? = null,
    /** The run's boss. */
    val boss: Boolean = false,
    val setups: String = "",
) {
    val alive: Boolean get() = hpPercent > 0
    /** Winding up an ability right now. */
    val telegraphing: Boolean get() = ability != 0 && alive
}

data class HeroView(
    val slot: Int,
    val classId: String,
    val portraitId: Int,
    val hp: Int,
    val maxHp: Int,
    val downMs: Int,
    val shielded: Boolean,
    val guarded: Boolean,
    val taunting: Boolean,
    /** Hero name (from the player's presence metadata, via the host); empty if not known yet. */
    val name: String = "",
    val life: HeroLife = HeroLife.UP,
    /** The full revive window (for the red sweep); [downMs] is what's left. */
    val reviveWindowMs: Int = 0,
    /** The phone is gone: protection bubble (no hits, clock paused). */
    val away: Boolean = false,
    /** While away: ms left in the bubble (0 = the card reads AWAY). */
    val shieldMs: Int = 0,
    /** The monster that hit this hero last (null = none yet), for the damage number's color. */
    val hitBy: Int? = null,
    /** This player's difficulty vote in the lobby (null = none yet). */
    val vote: Difficulty? = null,
    /** A host bot (no phone): shown with a BOT tag. */
    val bot: Boolean = false,
    val regenTicks: Int = 0,
    val ward: Int = 0,
) {
    /** Can't act: unconscious or dead. */
    val down: Boolean get() = life != HeroLife.UP
    val hpFraction: Float get() = if (maxHp == 0) 0f else hp.toFloat() / maxHp
}

/** A potion in the State's loot. [claimed] / [takenBySlot]: who took it (null while on the floor, or the taker's seat is gone). */
data class LootView(val lootId: Int, val itemId: Int, val name: String, val claimed: Boolean = false, val takenBySlot: Int? = null)

/** What the phone shows of the room, from the host's State (10 Hz, rr_live). */
data class RaidView(
    val monsters: List<MonsterView>,
    val heroes: List<HeroView>,
    /** The potions nobody took yet (what a claim, or a bot, can still take). */
    val loot: List<LootView>,
    val score: Int,
    val powerTenths: Int,
    val hand: List<Int>,
    val receivedAtMs: Long,
    /** Your belt potions (loot wire ids). */
    val belt: List<Int> = emptyList(),
    /** The room clock when the State arrived (ms before the monsters enrage). */
    val roomMsLeft: Int = 0,
    /** The room clock ran out: the monsters hit harder and faster until the room is cleared. */
    val enraged: Boolean = false,
    /** Your Interrupt for the run is unused. */
    val interruptReady: Boolean = false,
    /** Every potion on a Treasure room's results, taken ones included (the TREASURE row labels each with its taker). */
    val treasure: List<LootView> = emptyList(),
    /** The seat [me] and [teammates] were worked out for (the phone's slot when the State arrived). */
    val mySlot: Int? = null,
    /**
     * Every hero but yours. Derived from [heroes] and [mySlot]: leave it to the default (or to [RaidStateMerger], which
     * reuses the previous list while it is unchanged); a `copy` that changes [heroes] or [mySlot] must not pass it.
     */
    val teammates: List<HeroView> = heroes.filter { it.slot != mySlot },
) {
    /** Your hero (one of [heroes], so it is reused whenever that hero is). */
    val me: HeroView? = heroes.firstOrNull { it.slot == mySlot }

    /** The monster winding up an ability (the room has at most one telegraph at a time). */
    val telegraph: MonsterView? get() = monsters.firstOrNull { it.telegraphing }

    /** Ms until [m]'s ability lands at [nowMs]: the State's countdown, run on locally (not while it's frozen). */
    fun abilityMsLeft(m: MonsterView, nowMs: Long): Int {
        val elapsed = if (m.frozen) 0L else (nowMs - receivedAtMs).coerceAtLeast(0)
        return (m.abilityMs - elapsed).coerceAtLeast(0).toInt()
    }

    /** The room clock at [nowMs] (stopped once the room is cleared or the monsters enrage). */
    fun roomMsLeftAt(nowMs: Long): Int =
        if (cleared || enraged) roomMsLeft else (roomMsLeft - (nowMs - receivedAtMs).coerceAtLeast(0)).coerceAtLeast(0).toInt()

    /** The first living monster (what a card with no target hits). */
    val monster: MonsterView? get() = monsters.firstOrNull { it.alive } ?: monsters.firstOrNull()
    val frozen: Boolean get() = monster?.frozen ?: false
    val cleared: Boolean get() = monsters.isNotEmpty() && monsters.none { it.alive }
}

/** A heal to catch on this phone: tap or swipe up inside the window. */
data class PendingCatch(val catchId: Int, val fromSlot: Int, val windowMs: Int, val receivedAtMs: Long)

/** [seq]: the client's feedback order, shared with [CastFeedback] (see [FeedbackLine]). */
data class HurtFeedback(val id: Int, val text: String, val protected: Boolean, val knockedDown: Boolean, val seq: Long = 0)

data class CastFeedback(val id: Int, val text: String, val good: Boolean, val combo: Boolean, val seq: Long = 0)

/** Bot mode settings (remembered until turned off). [joinCode] null = the nearest table. */
data class BotSettings(val skill: BotSkill, val classId: String, val joinCode: String?)

object TableProtocol {
    const val EVENT_ID = "dev"
    const val REVERT_AFTER_MS = 8_000L
    const val BOT_TICK_MS = 33L
    const val BOT_RETRY_MS = 6_000L

    /** A class's player-facing name: the one fallback for player labels ([PlayerLabel.classTitle]). */
    fun className(balance: Balance, classId: String): String =
        PlayerLabel.classTitle(classId, balance.classes.firstOrNull { it.id == classId }?.name)

    fun elementOf(e: ProtoElement): Element? = when (e) {
        ProtoElement.ELEMENT_PHYSICAL -> Element.PHYSICAL
        ProtoElement.ELEMENT_FIRE -> Element.FIRE
        ProtoElement.ELEMENT_ICE -> Element.ICE
        ProtoElement.ELEMENT_HOLY -> Element.HOLY
        ProtoElement.ELEMENT_POISON -> Element.POISON
        ProtoElement.ELEMENT_NATURE -> Element.NATURE
        ProtoElement.ELEMENT_SHADOW -> Element.SHADOW
        else -> null
    }

    fun heroClassOf(classId: String): HeroClass = when (classId) {
        "mage" -> HeroClass.HERO_CLASS_MAGE
        "cleric" -> HeroClass.HERO_CLASS_CLERIC
        "rogue" -> HeroClass.HERO_CLASS_ROGUE
        "druid" -> HeroClass.HERO_CLASS_DRUID
        "warlock" -> HeroClass.HERO_CLASS_WARLOCK
        "ranger" -> HeroClass.HERO_CLASS_RANGER
        "monk" -> HeroClass.HERO_CLASS_MONK
        else -> HeroClass.HERO_CLASS_WARRIOR
    }

    fun classIdOf(c: HeroClass): String = when (c) {
        HeroClass.HERO_CLASS_MAGE -> "mage"
        HeroClass.HERO_CLASS_CLERIC -> "cleric"
        HeroClass.HERO_CLASS_ROGUE -> "rogue"
        HeroClass.HERO_CLASS_DRUID -> "druid"
        HeroClass.HERO_CLASS_WARLOCK -> "warlock"
        HeroClass.HERO_CLASS_RANGER -> "ranger"
        HeroClass.HERO_CLASS_MONK -> "monk"
        else -> "warrior"
    }

    fun comboTitle(c: Combo): String? = when (c) {
        Combo.COMBO_SHATTER -> "SHATTER!"
        Combo.COMBO_STEAM_BURST -> "STEAM BURST!"
        Combo.COMBO_TOXIC_FLARE -> "TOXIC FLARE!"
        Combo.COMBO_JUDGMENT -> "JUDGMENT!"
        else -> null
    }

    fun difficultyOf(d: ProtoDifficulty): Difficulty? = when (d) {
        ProtoDifficulty.DIFFICULTY_EASY -> Difficulty.EASY
        ProtoDifficulty.DIFFICULTY_NORMAL -> Difficulty.NORMAL
        ProtoDifficulty.DIFFICULTY_HARD -> Difficulty.HARD
        else -> null
    }
}
