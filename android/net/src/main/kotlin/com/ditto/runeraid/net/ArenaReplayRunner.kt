package com.ditto.runeraid.net

import android.util.Log
import com.ditto.runeraid.replay.ArenaReplay
import com.ditto.runeraid.replay.ArenaReplayApplied
import com.ditto.runeraid.replay.ArenaReplayEngine
import com.ditto.runeraid.replay.ArenaReplayEvent
import com.ditto.runeraid.replay.ArenaReplaySide
import com.ditto.runeraid.rules.ArenaHeroView
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.NumberText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Android's launch-extra-gated Stage 0 replay adapter. It owns no Ditto instance, StreamHub, match document, result
 * record, or prize code. The existing Compose Arena reads the same private state flow as a real match; incidental
 * touches cannot cast because ArenaClient.cast returns when its real match hub is null.
 */
class ArenaReplayRunner(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<ArenaClient.UiState>,
    private val now: () -> Long,
    private val balance: Balance = Balance.default,
    private val log: (String) -> Unit = { Log.i(StreamHub.TAG, it) },
) {
    @Volatile var running = false
        private set
    private var job: Job? = null
    private var engine: ArenaReplayEngine? = null
    private var liveSinceMs = 0L
    private var ticks = 0
    private var nextFeedbackSeq = 1L

    /** Starts the normal three-second countdown. A second start replaces the first replay, never a real match. */
    @Synchronized
    fun start() {
        stop()
        ArenaReplay.validate(balance)
        running = true
        state.value = countdownState(now())
        job = scope.launch {
            delay(balance.arena.countdownMs)
            if (running) beginLive(now())
            while (running) {
                tickOnce(now())
                if (running) delay(TICK_MS)
            }
        }
    }

    private fun countdownState(atMs: Long): ArenaClient.UiState {
        val hp = balance.heroClass(ArenaReplay.OPPONENT_CLASS_ID).arenaHp
        return ArenaClient.UiState(
            phase = ArenaClient.Phase.Countdown(atMs + balance.arena.countdownMs),
            seed = ArenaReplay.SEED,
            opponent = ArenaClient.Opponent(
                playerId = "replay-vex", peerKey = "", name = ArenaReplay.OPPONENT_NAME,
                classId = ArenaReplay.OPPONENT_CLASS_ID, portraitId = ArenaReplay.OPPONENT_PORTRAIT_ID,
                hp = hp, maxHp = hp,
            ),
            localName = ArenaReplay.LOCAL_NAME,
            localClassId = ArenaReplay.LOCAL_CLASS_ID,
            localPortraitId = ArenaReplay.LOCAL_PORTRAIT_ID,
        )
    }

    @Synchronized
    internal fun beginLive(atMs: Long) {
        if (!running || state.value.phase !is ArenaClient.Phase.Countdown) return
        val replay = ArenaReplayEngine(balance, atMs)
        engine = replay
        liveSinceMs = atMs
        ticks = 0
        nextFeedbackSeq = 1
        val frame = replay.advanceTo(0)
        state.update { current ->
            if (!running || current.phase !is ArenaClient.Phase.Countdown) current
            else current.copy(
                phase = ArenaClient.Phase.Live,
                me = frame.local,
                opponent = current.opponent?.let { opponent(it, frame.opponent) },
                liveSinceMs = atMs,
            )
        }
        log("arena replay ${ArenaReplay.ID}: live (no streams or records)")
    }

    /** One approximately 15 Hz local update; opponent state follows the current client's two-of-three-ticks cadence. */
    @Synchronized
    internal fun tickOnce(atMs: Long) {
        val replay = engine ?: return
        if (!running || state.value.phase != ArenaClient.Phase.Live) return
        val frame = replay.advanceTo((atMs - liveSinceMs).coerceAtLeast(0))
        ticks++
        // Control events publish immediately; ordinary opponent snapshots use the real client's ~10 Hz cadence.
        val publishOpponent = frame.applied.isNotEmpty() || ticks % 3 != 0
        state.update { current ->
            if (!running || current.phase != ArenaClient.Phase.Live) return@update current
            var opponent = if (publishOpponent) current.opponent?.let { opponent(it, frame.opponent) } else current.opponent
            var lastResult = current.lastResult
            var lastHitTaken = current.lastHitTaken
            for (change in frame.applied) {
                when (val event = change.event) {
                    is ArenaReplayEvent.Aim -> if (event.side == ArenaReplaySide.OPPONENT) {
                        opponent = opponent?.copy(
                            incomingCard = balance.card(event.cardId).wireId,
                            incomingAtMs = atMs,
                        )
                    }
                    is ArenaReplayEvent.Cast -> {
                        if (event.side == ArenaReplaySide.OPPONENT) {
                            opponent = opponent?.copy(incomingCard = 0, incomingAtMs = 0)
                        }
                        val feedback = feedback(change, opponent?.name ?: ArenaReplay.OPPONENT_NAME)
                        if (event.side == ArenaReplaySide.LOCAL) lastResult = feedback else lastHitTaken = feedback
                    }
                }
            }
            current.copy(
                phase = frame.result?.let { ArenaClient.Phase.Finished(it) } ?: ArenaClient.Phase.Live,
                me = frame.local,
                opponent = opponent,
                lastResult = lastResult,
                lastHitTaken = lastHitTaken,
            )
        }
        val result = frame.result
        if (result != null) {
            running = false
            log("arena replay ${ArenaReplay.ID}: finished ${result.name.lowercase()} at ${frame.elapsedMs} ms; no record written")
        }
    }

    private fun opponent(previous: ArenaClient.Opponent, view: ArenaHeroView): ArenaClient.Opponent = previous.copy(
        hp = view.hp,
        maxHp = view.maxHp,
        glow = if (view.glowing) view.weakness else null,
        knockedOut = view.knockedOut,
        shielded = view.shielded,
    )

    private fun feedback(change: ArenaReplayApplied, opponentName: String): TableClient.CastFeedback {
        val event = change.event as ArenaReplayEvent.Cast
        val card = balance.card(event.cardId)
        val hit = change.hit
        val text = when {
            hit == null -> "${card.name}!"
            event.side == ArenaReplaySide.LOCAL && hit.blocked -> "${card.name}: blocked!"
            event.side == ArenaReplaySide.LOCAL -> "${card.name} ${NumberText.grouped(hit.damage)}" +
                (if (hit.weakness) " · WEAKNESS ×3" else "") +
                (if (hit.reflected > 0) " · ${hit.reflected} reflected back" else "") +
                (if (hit.knockedOut) " · KO!" else "")
            hit.blocked -> "Blocked $opponentName's ${card.name}!"
            else -> "$opponentName hit you with ${card.name}: ${NumberText.grouped(hit.damage)}" +
                (if (hit.weakness) " · WEAKNESS" else "") +
                (if (hit.reflected > 0) " · reflected ${hit.reflected}" else "")
        }
        return TableClient.CastFeedback(
            id = event.atMs.toInt(), text = text,
            good = if (event.side == ArenaReplaySide.LOCAL) hit?.blocked != true else hit?.blocked == true,
            combo = hit?.weakness == true,
            seq = nextFeedbackSeq++,
        )
    }

    /** Stops future updates (idempotent); ArenaClient.leave owns resetting the visible state. */
    @Synchronized
    fun stop() {
        running = false
        job?.cancel()
        job = null
        engine = null
    }

    companion object {
        const val TICK_MS = 66L
    }
}
