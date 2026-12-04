package com.ditto.runeraid.cocos

import com.ditto.runeraid.replay.ArenaReplay
import com.ditto.runeraid.replay.ArenaReplayApplied
import com.ditto.runeraid.replay.ArenaReplayEngine
import com.ditto.runeraid.replay.ArenaReplayEvent
import com.ditto.runeraid.replay.ArenaReplaySide
import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.NumberText

/** The small scheduling surface needed by the controller; the production implementation is Handler/Looper main. */
internal interface CocosReplayScheduler {
    fun postDelayed(delayMs: Long, runnable: Runnable)
    fun cancel(runnable: Runnable)
}

/**
 * Deterministic replay state, independent of Android and Cocos. All calls and scheduler callbacks are confined to
 * the main thread by CocosReplayBridge. The controller owns no Ditto, stream, record, claim, or session objects.
 */
internal class CocosReplayController(
    private val scheduler: CocosReplayScheduler,
    private val now: () -> Long,
    private val balance: Balance = Balance.default,
    initialViewport: CocosReplayViewport,
    initialSelected: Boolean = false,
    initialReducedEffects: Boolean = false,
    private val onSnapshot: (CocosReplaySnapshot) -> Unit,
) {
    private var viewport = initialViewport
    private var selected = initialSelected
    private var reducedEffects = initialReducedEffects
    private var state: CocosReplayState? = null
    private var engine: ArenaReplayEngine? = null
    private var pending: Runnable? = null
    private var countdownUntilMs = 0L
    private var liveSinceMs = 0L
    private var ticks = 0
    private var nextFeedbackSeq = 1L
    private var nextEventSeq = 1L
    private val eventBuffer = CocosEventBuffer()
    private var revision = 0L
    private var sessionActive = false
    private var running = false

    var latestSnapshot: CocosReplaySnapshot? = null
        private set

    val isSessionActive: Boolean get() = sessionActive
    val isRunning: Boolean get() = running

    /** Returns false for a repeated start; an explicit stop is required before starting another replay. */
    fun start(id: String): Boolean {
        require(id == ArenaReplay.ID) { "Unknown Cocos replay: $id" }
        if (sessionActive) return false
        ArenaReplay.validate(balance)
        cancelPending()
        engine = null
        sessionActive = true
        running = true
        ticks = 0
        nextFeedbackSeq = 1
        nextEventSeq = 1
        eventBuffer.clear()
        val startedAt = now()
        countdownUntilMs = startedAt + balance.arena.countdownMs
        // The shared engine supplies the initial HP/weakness/power values too; the countdown hides the hand as Compose does.
        val initial = ArenaReplayEngine(balance, countdownUntilMs).advanceTo(0)
        state = CocosReplayState(
            phase = CocosReplayPhase.COUNTDOWN,
            elapsedMs = 0,
            countdownSeconds = countdownSeconds(startedAt),
            local = initial.local.copy(hand = emptyList()),
            opponent = initial.opponent,
        )
        publish()
        scheduleCountdown()
        return true
    }

    /** Stops future logical updates and leaves the latest visible snapshot untouched. */
    fun stop() {
        running = false
        sessionActive = false
        cancelPending()
        engine = null
    }

    fun setViewport(value: CocosReplayViewport) {
        if (viewport == value) return
        viewport = value
        if (state != null) publish()
    }

    fun setSelected(value: Boolean) {
        if (selected == value) return
        selected = value
        if (state != null) publish()
    }

    fun setReducedEffects(value: Boolean) {
        if (reducedEffects == value) return
        reducedEffects = value
        if (state != null) publish()
    }

    /** Visible for deterministic tests; the bridge reaches this through the countdown's main-thread runnable. */
    internal fun beginLive(atMs: Long) {
        val current = state
        if (!running || current?.phase != CocosReplayPhase.COUNTDOWN) return
        cancelPending()
        val replay = ArenaReplayEngine(balance, atMs)
        engine = replay
        liveSinceMs = atMs
        ticks = 0
        nextFeedbackSeq = 1
        val frame = replay.advanceTo(0)
        state = CocosReplayState(
            phase = CocosReplayPhase.LIVE,
            elapsedMs = frame.elapsedMs,
            countdownSeconds = 0,
            local = frame.local,
            opponent = frame.opponent,
        )
        publish()
        scheduleTick()
    }

    /** One local update; opponent state publishes on two of three ticks, or immediately with applied events. */
    internal fun tickOnce(atMs: Long) {
        val replay = engine
        val current = state
        if (!running || replay == null || current?.phase != CocosReplayPhase.LIVE) return
        cancelPending()
        val frame = replay.advanceTo((atMs - liveSinceMs).coerceAtLeast(0))
        ticks++
        val publishOpponent = frame.applied.isNotEmpty() || ticks % 3 != 0
        var opponent = if (publishOpponent) frame.opponent else current.opponent
        var incomingCard = current.incomingCard
        var incomingAtMs = current.incomingAtMs
        var incomingVisible = current.incomingVisible
        var lastResult = current.lastResult
        var lastHitTaken = current.lastHitTaken
        for (change in frame.applied) {
            when (val event = change.event) {
                is ArenaReplayEvent.Aim -> if (event.side == ArenaReplaySide.OPPONENT) {
                    incomingCard = event.cardId
                    incomingAtMs = atMs
                    incomingVisible = true
                }
                is ArenaReplayEvent.Cast -> {
                    if (event.side == ArenaReplaySide.OPPONENT) {
                        incomingCard = null
                        incomingAtMs = 0
                        incomingVisible = false
                    }
                    recordCastEvents(
                        event,
                        change,
                        actorMaxHp = if (event.side == ArenaReplaySide.LOCAL) frame.local.maxHp else frame.opponent.maxHp,
                        atMs = atMs,
                    )
                    val feedback = feedback(change)
                    if (event.side == ArenaReplaySide.LOCAL) lastResult = feedback else lastHitTaken = feedback
                }
            }
        }
        if (incomingCard != null && atMs - incomingAtMs > INCOMING_VISIBLE_MS) incomingVisible = false
        val result = frame.result
        state = current.copy(
            phase = if (result == null) CocosReplayPhase.LIVE else CocosReplayPhase.FINISHED,
            elapsedMs = frame.elapsedMs,
            countdownSeconds = 0,
            local = frame.local,
            opponent = opponent,
            incomingCard = incomingCard,
            incomingAtMs = incomingAtMs,
            incomingVisible = incomingVisible,
            lastResult = lastResult,
            lastHitTaken = lastHitTaken,
            result = result,
            events = eventBuffer.snapshot(atMs),
        )
        if (result != null) {
            // The session remains active so a duplicate launch intent cannot restart the finished replay.
            running = false
            engine = null
        }
        publish()
        if (running) scheduleTick()
    }

    private fun countdownTick() {
        val current = state
        if (!running || current?.phase != CocosReplayPhase.COUNTDOWN) return
        val atMs = now()
        if (atMs >= countdownUntilMs) {
            beginLive(atMs)
            return
        }
        val seconds = countdownSeconds(atMs)
        if (seconds != current.countdownSeconds) {
            state = current.copy(countdownSeconds = seconds)
            publish()
        }
        scheduleCountdown()
    }

    private fun countdownSeconds(atMs: Long): Int {
        val remaining = (countdownUntilMs - atMs).coerceAtLeast(1)
        return ((remaining + 999) / 1000).toInt().coerceAtLeast(1)
    }

    private fun scheduleCountdown() {
        if (!running || state?.phase != CocosReplayPhase.COUNTDOWN) return
        val atMs = now()
        val remaining = (countdownUntilMs - atMs).coerceAtLeast(0)
        if (remaining == 0L) {
            schedule(0) { countdownTick() }
            return
        }
        val seconds = countdownSeconds(atMs)
        val nextBoundary = countdownUntilMs - (seconds - 1L) * 1000L
        schedule((nextBoundary - atMs).coerceIn(1, remaining)) { countdownTick() }
    }

    private fun scheduleTick() {
        if (running) schedule(TICK_MS) { tickOnce(now()) }
    }

    private fun schedule(delayMs: Long, action: () -> Unit) {
        cancelPending()
        val runnable = object : Runnable {
            override fun run() {
                if (pending === this) pending = null
                action()
            }
        }
        pending = runnable
        scheduler.postDelayed(delayMs, runnable)
    }

    private fun cancelPending() {
        pending?.let(scheduler::cancel)
        pending = null
    }

    private fun publish() {
        val current = state ?: return
        revision++
        val snapshot = CocosReplaySnapshotFactory.create(
            current,
            viewport,
            selected,
            revision,
            balance,
            reducedEffects = reducedEffects,
        )
        latestSnapshot = snapshot
        onSnapshot(snapshot)
    }

    private fun recordCastEvents(
        event: ArenaReplayEvent.Cast,
        change: ArenaReplayApplied,
        actorMaxHp: Int,
        atMs: Long,
    ) {
        val card = balance.card(event.cardId)
        val actor = if (event.side == ArenaReplaySide.LOCAL) CocosEventSide.LOCAL else CocosEventSide.OPPONENT
        val elem = card.element?.name?.lowercase()
        val hit = change.hit
        if (hit == null) {
            val healPct = card.selfHealPct + card.soloHealPct + card.partyHealPct
            when {
                card.blockMs > 0 || card.dodgeMs > 0 || card.guardMs > 0 || card.tauntMs > 0 -> eventBuffer.add(
                    atMs,
                    CocosPresentationEvent(
                        seq = nextEventSeq++,
                        kind = CocosEventKind.SHIELD,
                        actor = actor,
                        target = actor,
                        cardId = card.id,
                        cardName = card.name,
                        element = elem,
                        label = card.name.uppercase(),
                    ),
                )
                healPct > 0 -> {
                    val healed = maxOf(1, actorMaxHp * healPct / 100)
                    eventBuffer.add(
                        atMs,
                        CocosPresentationEvent(
                            seq = nextEventSeq++,
                            kind = CocosEventKind.HEAL,
                            actor = actor,
                            target = actor,
                            cardId = card.id,
                            cardName = card.name,
                            element = elem,
                            amount = healed,
                            label = "+${NumberText.grouped(healed)}",
                        ),
                    )
                }
                else -> eventBuffer.add(
                    atMs,
                    CocosPresentationEvent(
                        seq = nextEventSeq++,
                        kind = CocosEventKind.CAST,
                        actor = actor,
                        target = actor,
                        cardId = card.id,
                        cardName = card.name,
                        element = elem,
                        label = "${card.name}!",
                    ),
                )
            }
            return
        }
        val target = if (actor == CocosEventSide.LOCAL) CocosEventSide.OPPONENT else CocosEventSide.LOCAL
        eventBuffer.add(
            atMs,
            CocosPresentationEvent(
                seq = nextEventSeq++,
                kind = CocosEventKind.CAST,
                actor = actor,
                target = target,
                cardId = card.id,
                cardName = card.name,
                element = elem,
            ),
        )
        eventBuffer.add(
            atMs,
            CocosPresentationEvent(
                seq = nextEventSeq++,
                kind = if (hit.blocked) CocosEventKind.BLOCK else CocosEventKind.HIT,
                actor = actor,
                target = target,
                cardId = card.id,
                cardName = card.name,
                element = elem,
                amount = hit.damage,
                weakness = hit.weakness,
                siphon = card.siphon && hit.damage > 0,
                reflected = hit.reflected,
                knockedOut = hit.knockedOut,
                label = if (hit.blocked) "BLOCKED!" else null,
            ),
        )
        if (hit.knockedOut) {
            eventBuffer.add(
                atMs,
                CocosPresentationEvent(
                    seq = nextEventSeq++,
                    kind = CocosEventKind.KO,
                    actor = actor,
                    target = target,
                    cardId = card.id,
                    cardName = card.name,
                    element = elem,
                ),
            )
        }
    }

    private fun feedback(change: ArenaReplayApplied): CocosReplayFeedback {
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
            hit.blocked -> "Blocked ${ArenaReplay.OPPONENT_NAME}'s ${card.name}!"
            else -> "${ArenaReplay.OPPONENT_NAME} hit you with ${card.name}: ${NumberText.grouped(hit.damage)}" +
                (if (hit.weakness) " · WEAKNESS" else "") +
                (if (hit.reflected > 0) " · reflected ${hit.reflected}" else "")
        }
        return CocosReplayFeedback(
            text = text,
            good = if (event.side == ArenaReplaySide.LOCAL) hit?.blocked != true else hit?.blocked == true,
            combo = hit?.weakness == true,
            seq = nextFeedbackSeq++,
            hitTaken = event.side == ArenaReplaySide.OPPONENT,
        )
    }

    companion object {
        const val TICK_MS = 66L
        const val INCOMING_VISIBLE_MS = 500L
    }
}
