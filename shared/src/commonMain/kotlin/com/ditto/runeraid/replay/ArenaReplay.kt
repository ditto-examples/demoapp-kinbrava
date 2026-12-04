package com.ditto.runeraid.replay

import com.ditto.runeraid.rules.ArenaHero
import com.ditto.runeraid.rules.ArenaHeroView
import com.ditto.runeraid.rules.ArenaHitOutcome
import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.rules.ArenaRules
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CastStatus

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
    const val BALANCE_VERSION = 8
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
    const val FINISH_MS = 28_500L

    private fun cast(events: MutableList<ArenaReplayEvent>, atMs: Long, side: ArenaReplaySide, cardId: String) {
        events += ArenaReplayEvent.Aim(atMs - 250, side, cardId)
        events += ArenaReplayEvent.Cast(atMs, side, cardId)
    }

    fun validate(balance: Balance) {
        require(balance.version == BALANCE_VERSION) { "$ID needs balance $BALANCE_VERSION, not ${balance.version}" }
        require(balance.arena.matchMs >= FINISH_MS) { "The Arena match ends before the replay" }
        require(events.zipWithNext().all { (a, b) -> a.atMs <= b.atMs }) { "Replay events are not sorted" }
        require(events.lastOrNull()?.atMs == FINISH_MS) { "Unexpected replay finish" }
    }

    val events: List<ArenaReplayEvent> = buildList {
        cast(this, 500, ArenaReplaySide.LOCAL, "poison_dagger")
        cast(this, 1_000, ArenaReplaySide.OPPONENT, "firebolt")
        cast(this, 2_000, ArenaReplaySide.LOCAL, "shadowstep")
        cast(this, 2_500, ArenaReplaySide.OPPONENT, "frost_lance")
        cast(this, 3_000, ArenaReplaySide.LOCAL, "bandage")
        cast(this, 4_000, ArenaReplaySide.LOCAL, "exploit")
        cast(this, 4_500, ArenaReplaySide.OPPONENT, "firebolt")
        cast(this, 6_000, ArenaReplaySide.LOCAL, "poison_dagger")
        cast(this, 6_500, ArenaReplaySide.OPPONENT, "frost_lance")
        cast(this, 8_000, ArenaReplaySide.LOCAL, "backstab")
        cast(this, 8_500, ArenaReplaySide.OPPONENT, "firebolt")
        cast(this, 10_500, ArenaReplaySide.OPPONENT, "frost_lance")
        cast(this, 11_000, ArenaReplaySide.LOCAL, "exploit")
        cast(this, 12_500, ArenaReplaySide.OPPONENT, "firebolt")
        cast(this, 13_000, ArenaReplaySide.LOCAL, "poison_dagger")
        cast(this, 14_500, ArenaReplaySide.OPPONENT, "scorch")
        cast(this, 15_000, ArenaReplaySide.LOCAL, "backstab")
        cast(this, 16_500, ArenaReplaySide.OPPONENT, "firebolt")
        cast(this, 18_000, ArenaReplaySide.LOCAL, "exploit")
        cast(this, 18_500, ArenaReplaySide.OPPONENT, "frost_lance")
        cast(this, 20_000, ArenaReplaySide.LOCAL, "poison_dagger")
        cast(this, 20_500, ArenaReplaySide.OPPONENT, "firebolt")
        cast(this, 22_000, ArenaReplaySide.LOCAL, "backstab")
        cast(this, 22_500, ArenaReplaySide.OPPONENT, "scorch")
        cast(this, 24_500, ArenaReplaySide.OPPONENT, "firebolt")
        cast(this, 25_000, ArenaReplaySide.LOCAL, "exploit")
        cast(this, 26_500, ArenaReplaySide.OPPONENT, "frost_lance")
        cast(this, 27_000, ArenaReplaySide.LOCAL, "poison_dagger")
        cast(this, 28_500, ArenaReplaySide.OPPONENT, "firebolt")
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
class ArenaReplayEngine(
    private val balance: Balance,
    private val startMs: Long,
) {
    private val local = ArenaHero(balance, ArenaReplay.LOCAL_CLASS_ID, startMs)
    private val opponent = ArenaHero(balance, ArenaReplay.OPPONENT_CLASS_ID, startMs)
    private var nextEvent = 0
    private var advancedToMs = 0L
    private var finishedAtMs: Long? = null
    private var result: ArenaResult? = null

    init {
        ArenaReplay.validate(balance)
    }

    fun advanceTo(elapsedMs: Long): ArenaReplayFrame {
        require(elapsedMs >= advancedToMs) { "Replay time cannot go backwards" }
        advancedToMs = elapsedMs
        val applied = mutableListOf<ArenaReplayApplied>()
        if (result == null) {
            while (nextEvent < ArenaReplay.events.size && ArenaReplay.events[nextEvent].atMs <= elapsedMs && result == null) {
                val event = ArenaReplay.events[nextEvent++]
                tick(event.atMs)
                if (finishIfKnockedOut(event.atMs)) break
                val hit = when (event) {
                    is ArenaReplayEvent.Aim -> null
                    is ArenaReplayEvent.Cast -> cast(event)
                }
                applied += ArenaReplayApplied(event, hit)
                finishIfKnockedOut(event.atMs)
            }
            if (result == null) {
                tick(elapsedMs)
                finishIfKnockedOut(elapsedMs)
            }
        }
        val at = finishedAtMs ?: elapsedMs
        val mine = local.view(startMs + at)
        val theirs = opponent.view(startMs + at)
        return ArenaReplayFrame(
            elapsedMs = at,
            local = mine,
            opponent = theirs,
            localDamageDealt = local.damageDealt,
            localWeaknessHits = local.weaknessHits,
            opponentDamageDealt = opponent.damageDealt,
            opponentWeaknessHits = opponent.weaknessHits,
            result = result,
            applied = applied,
        )
    }

    private fun hero(side: ArenaReplaySide) = if (side == ArenaReplaySide.LOCAL) local else opponent

    private fun tick(elapsedMs: Long) {
        local.tick(startMs + elapsedMs)
        opponent.tick(startMs + elapsedMs)
    }

    private fun cast(event: ArenaReplayEvent.Cast): ArenaHitOutcome? {
        val caster = hero(event.side)
        val target = hero(if (event.side == ArenaReplaySide.LOCAL) ArenaReplaySide.OPPONENT else ArenaReplaySide.LOCAL)
        val card = balance.card(event.cardId)
        val now = startMs + event.atMs
        require(caster.prepareCast(card.wireId, now) == CastStatus.OK) {
            "${ArenaReplay.ID}: ${event.side} cannot cast ${event.cardId} at ${event.atMs} ms"
        }
        if (!caster.sendsToOpponent(card.wireId)) return null
        val hit = target.receiveHit(card.wireId, 1f, now)
        caster.recordHit(card.wireId, hit.damage, hit.weakness, hit.reflected, now)
        return hit
    }

    private fun finishIfKnockedOut(elapsedMs: Long): Boolean {
        if (!local.knockedOut && !opponent.knockedOut) return false
        val now = startMs + elapsedMs
        val mine = local.view(now)
        val theirs = opponent.view(now)
        result = ArenaRules.result(mine.hpPerMille, mine.knockedOut, theirs.hpPerMille, theirs.knockedOut)
        finishedAtMs = elapsedMs
        return true
    }
}
