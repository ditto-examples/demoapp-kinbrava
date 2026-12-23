package com.ditto.runeraid.replay

import com.ditto.runeraid.rules.ArenaHero
import com.ditto.runeraid.rules.ArenaHeroView
import com.ditto.runeraid.rules.ArenaHitOutcome
import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.rules.NativeArenaHero
import com.ditto.runeraid.rules.NativeHandles

/** The side that performs a replay event. LOCAL is the phone rendering the replay. */
enum class ArenaReplaySide { LOCAL, OPPONENT }

/** One input in the deterministic, network-free Arena replay. A cast also ends that side's aim. */
sealed interface ArenaReplayEvent {
    val atMs: Long
    val side: ArenaReplaySide

    data class Aim(
        override val atMs: Long,
        override val side: ArenaReplaySide,
        val cardId: String,
        val progress: Float = 1f,
    ) : ArenaReplayEvent

    data class Cast(
        override val atMs: Long,
        override val side: ArenaReplaySide,
        val cardId: String,
    ) : ArenaReplayEvent
}

/**
 * The fixed Stage 0 parity workload. Rules and event order are deterministic; wall-clock frame delivery is measured
 * separately and is not expected to be bit-identical under jank. No RNG, Ditto, protobuf, UI, or record writes.
 *
 * Rook (rogue) fights Vex (mage) on lava_bridge. Every attack is aimed 250 ms before it lands. The dense opening
 * includes weakness hits, incoming warnings, poison, Shadowstep blocking Frost Lance, Bandage, and Exploit.
 */
object ArenaReplay {
    const val ID = "rogue_mage_v1"
    const val BALANCE_VERSION = 14
    const val SEED = 3
    const val STAGE_ID = "lava_bridge"
    const val LOCAL_CLASS_ID = "rogue"
    const val OPPONENT_CLASS_ID = "mage"
    const val LOCAL_NAME = "Rook"
    const val OPPONENT_NAME = "Vex"
    const val LOCAL_PORTRAIT_ID = 2
    const val OPPONENT_PORTRAIT_ID = 3
    const val DENSE_START_MS = 250L
    const val DENSE_END_MS = 4_750L
    const val OPPONENT_HP = 300
    const val FINISH_MS = 28_500L

    internal val cardIds: Array<String> by lazy { ReplayNative.cardIds() }

    fun validate(balance: Balance) {
        require(ReplayNative.supported(balance.version, balance.arena.matchMs)) {
            "$ID needs balance $BALANCE_VERSION and a match lasting at least $FINISH_MS ms"
        }
    }

    val events: List<ArenaReplayEvent> by lazy {
        val fields = ReplayNative.schedule()
        (fields.indices step 4).map { i ->
            val at = fields[i].toLong()
            val side = if (fields[i + 1] == 0) ArenaReplaySide.LOCAL else ArenaReplaySide.OPPONENT
            val card = cardIds[fields[i + 3]]
            if (fields[i + 2] == 0) ArenaReplayEvent.Aim(at, side, card)
            else ArenaReplayEvent.Cast(at, side, card)
        }
    }
}

/** An event applied by [ArenaReplayEngine.advanceTo], with the target result for an attack cast. */
data class ArenaReplayApplied(
    val event: ArenaReplayEvent,
    val hit: ArenaHitOutcome? = null,
)

/** One immutable replay snapshot. After the KO, [elapsedMs] and both heroes remain frozen at the finishing event. */
data class ArenaReplayFrame(
    val elapsedMs: Long,
    val local: ArenaHeroView,
    val opponent: ArenaHeroView,
    val localDamageDealt: Int,
    val localWeaknessHits: Int,
    val opponentDamageDealt: Int,
    val opponentWeaknessHits: Int,
    val result: ArenaResult? = null,
    val applied: List<ArenaReplayApplied> = emptyList(),
)

/**
 * Executes [ArenaReplay.events] against two real [ArenaHero]s on one logical clock. At equal timestamps poison ticks
 * land before the event. Attack order matches the clients and ArenaSim: prepareCast → receiveHit → recordHit.
 */
class ArenaReplayEngine(balance: Balance, private val startMs: Long) {
    init { ArenaReplay.validate(balance) }

    // Keep the historical benchmark's HP, weakness rotations and draw order stable across balance passes.
    private val scenario = balance.copy(classes = balance.classes.map {
        when (it.id) {
            "rogue" -> it.copy(arenaHp = 250, arenaWeaknesses = listOf(Element.FIRE, Element.ICE))
            "mage" -> it.copy(arenaHp = ArenaReplay.OPPONENT_HP, arenaWeaknesses = listOf(Element.POISON, Element.ICE))
            else -> it
        }
    })
    private val local = ArenaHero(scenario, ArenaReplay.LOCAL_CLASS_ID, startMs, listOf("backstab", "poison_dagger", "exploit", "venom_cloud", "shadowstep", "bandage"))
    private val opponent = ArenaHero(scenario, ArenaReplay.OPPONENT_CLASS_ID, startMs, listOf("firebolt", "frost_lance", "scorch", "siphon", "mana_shield"))
    private val wireIds = ArenaReplay.cardIds.map { balance.card(it).wireId }.toIntArray()
    private val cursor = LongArray(4)

    fun advanceTo(elapsedMs: Long): ArenaReplayFrame {
        val changes = ReplayNative.advance(local.native, opponent.native, cursor, startMs, elapsedMs, wireIds)
        val applied = (changes.indices step 7).map { i ->
            val hit = if (changes[i + 1] == 0) null else ArenaHitOutcome(
                changes[i + 2], changes[i + 3] != 0, changes[i + 4] != 0, changes[i + 5] != 0, changes[i + 6],
            )
            ArenaReplayApplied(ArenaReplay.events[changes[i]], hit)
        }
        val result = when (cursor[1]) {
            0L -> null
            1L -> ArenaResult.WIN
            2L -> ArenaResult.LOSE
            3L -> ArenaResult.DRAW
            else -> error("Unknown replay result")
        }
        val at = if (result == null) elapsedMs else cursor[3]
        return ArenaReplayFrame(at, local.view(startMs + at), opponent.view(startMs + at),
            local.damageDealt, local.weaknessHits, opponent.damageDealt, opponent.weaknessHits, result, applied)
    }
}

private object ReplayNative {
    init { NativeHandles.load() }
    external fun cardIds(): Array<String>
    external fun schedule(): IntArray
    external fun supported(version: Int, matchMs: Long): Boolean
    external fun advance(local: NativeArenaHero, opponent: NativeArenaHero, state: LongArray, startMs: Long,
                         elapsedMs: Long, wireIds: IntArray): IntArray
}
