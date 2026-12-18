package com.ditto.runeraid.cocos

import android.os.SystemClock
import com.ditto.runeraid.net.ArenaStage
import com.ditto.runeraid.net.CastFeedback
import com.ditto.runeraid.net.DuelFxInput
import com.ditto.runeraid.net.DuelSource
import com.ditto.runeraid.net.DuelUi
import com.ditto.runeraid.net.IncomingWarning
import com.ditto.runeraid.net.MainMenu
import com.ditto.runeraid.net.TournamentUiState
import com.ditto.runeraid.net.TourneyClientFeedback
import com.ditto.runeraid.net.TourneyMatchView
import com.ditto.runeraid.net.msToNextWholeSecond
import com.ditto.runeraid.net.wholeSecondsLeft
import com.ditto.runeraid.rules.ArenaHeroView
import com.ditto.runeraid.rules.ArenaRules
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CastStatus
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.tournament.Registration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// Task 5 (Decisions 2-5): the host-run tournament duel, 1v1 and watched, on the Arena's renderer (ArenaShellScene). The
// match client's DuelUi (android/core) becomes the renderer's CocosReplayState; every word and rule stays the client's,
// the shared text's (Registration.phoneText) and android/core's (wholeSecondsLeft, DuelPower through DuelSource). The
// phone-to-phone Arena keeps its own path (PocNetworkingLauncher), unchanged.

/** This phone's hero on the party card while fighting (Swift: `table.portraitID` / `classID`; the name is the seat's). */
internal data class CocosDuelLook(val classId: String, val portraitId: Int, val name: String? = null)

/**
 * One tournament duel on screen: [update] maps the source's [DuelUi] at a time to a [CocosReplayState] and publishes it
 * only when something visible changed (Decision 4: the shown clock second, the countdown second, HP, statuses, the hand
 * and what it may afford, the gauge's 0.1 step, the lines, INCOMING!). A host State that changes nothing visible, ten a
 * second, keeps the revision, so the scene isn't rebuilt (the Compose clock lesson). [revision] counts the publishes.
 */
internal class CocosDuelSession(
    private val source: DuelSource,
    private val look: () -> CocosDuelLook,
    private val autoPlay: () -> Boolean,
    /** STOP WATCHING (shared [Registration.phoneText]), under a watched duel. */
    private val stopWatching: String,
    private val publish: (CocosReplayState) -> Unit,
) {
    var revision = 0L
        private set
    private var last: CocosReplayState? = null
    /** The clock's last shown second while live (fold-in 2); null outside the live duel. */
    private var shownClock: Int? = null
    /**
     * Task 7 fold-in 1 (2v2): the opponent INCOMING! sits on. A live aim names it; once the aim ends the warning stays on
     * the last caster while [IncomingWarning.fresh] holds (as in 1v1), or on the primary opponent if no aim was seen.
     */
    private var incomingCaster: Int? = null

    /** Publishes when something visible changed; returns the ms until the next visible change by time alone, or null. */
    fun update(nowMs: Long): Long? {
        val ui = source.duel.value
        var state = CocosDuelAdapter.state(ui, nowMs, look(), source, autoPlay(), stopWatching)
        // Fold-in 2: host jitter on liveEndsAtMs near a second boundary (a State moving the end a few ms later) must not
        // make the shown second go back up while live; a real change (a new live clock) comes after a countdown.
        val clock = state.clockSeconds
        if (state.tournament && state.live && clock != null) {
            val shown = shownClock
            if (shown != null && clock > shown && clock - shown <= 1) state = state.copy(clockSeconds = shown)
            shownClock = state.clockSeconds
        } else shownClock = null
        val teams = state.teams
        if (teams != null && state.incomingVisible) {
            val caster = state.incomingSlot ?: incomingCaster ?: teams.opponents.firstOrNull()?.slot
            incomingCaster = caster
            state = state.copy(incomingSlot = caster)
        } else incomingCaster = null
        if (last?.let(::visible) != visible(state)) {
            last = state
            revision++
            publish(state)
        }
        return CocosDuelAdapter.nextChangeMs(ui, nowMs, source)
    }

    /**
     * What the screen shows of [state] without the gauge's exact power (fold-in 1): C++ refills the gauge between revisions
     * from [CocosReplayState.powerMilli] and the refill rate, so only a whole point is a visible change; any revision still
     * carries the exact power, and C++ re-anchors there.
     */
    private fun visible(state: CocosReplayState) = state.copy(powerMilli = state.powerMilli?.let { it / 1000 })
}

internal object CocosDuelAdapter {
    /** An aim badge's alpha steps (2v2): a dragged card's progress shows in quarters, so a moving aim rebuilds rarely. */
    private const val AIM_STEPS = 4
    private const val ID = CocosMusic.TOURNAMENT_ID

    /**
     * Watching before side A's look has arrived (fold-in 5): a neutral hero, never this phone's own (the same placeholder
     * as an opponent not known yet).
     */
    private val UNKNOWN_SIDE = CocosArenaSideConfig("?", "warrior", 1)

    /**
     * The renderer's state of [ui] at [nowMs]. Holds only what the screen shows (no raw times), so two states are equal
     * exactly when nothing visible changed (the session leaves out the gauge's exact power: C++ refills it). Affordability
     * goes by the State's power (whole points, as Swift); the gauge by [DuelSource.powerMilliAt] while I fight a live duel
     * ([DuelSource.refillsPowerLocally]). Every number is the match's ([DuelSource.balance]: the 2v2 numbers in 2v2).
     */
    fun state(ui: DuelUi, nowMs: Long, look: CocosDuelLook, source: DuelSource, autoPlay: Boolean, stopWatching: String): CocosReplayState {
        val balance = source.balance
        val stage = (ui.stage ?: ArenaStage.forSeed(0)).let { CocosArenaStage(it.id, it.name) }
        val until = ui.countdownUntilMs
        val phase = if (until != null) CocosReplayPhase.COUNTDOWN else CocosReplayPhase.LIVE
        val countdownS = if (until != null) maxOf(1, wholeSecondsLeft(until - nowMs)) else 0
        val watching = ui.spectating
        val mine = if (watching) ui.partyLook?.let { CocosArenaSideConfig(it.name, it.classId, it.portraitId) } ?: UNKNOWN_SIDE
            else CocosArenaSideConfig(look.name ?: source.playerNameState.value ?: "?", look.classId, look.portraitId)
        val statePower = ui.me?.powerMilli ?: 0
        val refill = if (ui.live && !watching && source.refillsPowerLocally) source.powerMilliAt(nowMs) else null
        val full = ArenaRules.arenaHp(balance, mine.classId)
        val me = (ui.me ?: ArenaHeroView(full, full, 0, emptyList(), Element.PHYSICAL, glowing = false, knockedOut = false))
            // Whole points: what the hand may afford (cost ≤ power) without a State's every tick showing as a change.
            .copy(powerMilli = statePower / 1000 * 1000, hand = if (watching) emptyList() else ui.me?.hand.orEmpty())
        val opp = ui.opponent
        val incomingWire = opp?.incomingCard?.takeIf { !watching && IncomingWarning.fresh(it, opp.incomingAtMs, nowMs) }
        val interactive = ui.live && !watching && !autoPlay
        // Task 6, 2v2: each aim's progress stepped (the badge's alpha), the drop targets while I can drag, and the opponent
        // whose aim at me shows INCOMING!.
        val teams = ui.teams?.let { t -> t.copy(aims = t.aims.map { it.copy(progress = stepped(it.progress)) }) }
        val targetCards = if (teams == null || !interactive) emptyMap() else teams.all.associate { h ->
            h.slot to me.hand.filter { source.canTarget(it, h.slot) }.mapNotNull { balance.cardByWireId(it)?.id }
        }
        val incomingSlot = teams?.let { t ->
            val mySlot = t.party.firstOrNull { it.isMe }?.slot
            val atMe = t.aims.filter { a -> a.target == mySlot && t.opponents.any { it.slot == a.caster } }
            (atMe.firstOrNull { it.card == incomingWire } ?: atMe.firstOrNull())?.caster
        }
        return CocosReplayState(
            phase = phase,
            elapsedMs = 0,
            countdownSeconds = countdownS,
            local = me,
            opponent = opp?.asHeroView() ?: ArenaHeroView(1, 1, 0, emptyList(), Element.PHYSICAL, glowing = false, knockedOut = false),
            incomingCard = incomingWire?.let { balance.cardByWireId(it)?.id },
            incomingVisible = incomingWire != null,
            lastResult = ui.lastResult?.takeIf { !watching }?.let { feedback(it, hitTaken = false) },
            lastHitTaken = ui.lastHitTaken?.takeIf { !watching }?.let { feedback(it, hitTaken = true) },
            id = ID,
            stage = stage,
            localSide = mine,
            opponentSide = opp?.let { CocosArenaSideConfig(it.name, it.classId, it.portraitId) } ?: CocosArenaSideConfig("?", "warrior", 1),
            header = MainMenu.Screen.TOURNAMENT.header.orEmpty(),
            interactive = interactive,
            tournament = true,
            live = ui.live,
            spectating = watching,
            countdownLine = if (until != null) ui.countdownLine?.replace("{n}", countdownS.toString()) else null,
            // "0:00" while the end isn't known yet (DuelUi.liveEndsAtMs null).
            clockSeconds = if (ui.live) wholeSecondsLeft((ui.liveEndsAtMs ?: nowMs) - nowMs) else null,
            // Fold-in 1: the exact power; C++ refills from it at [powerRefillPerSecond] until the next revision.
            powerMilli = if (watching) null else refill ?: statePower,
            watchLine = ui.watchLine.takeIf { watching },
            watchRow = ui.watchRow.takeIf { watching },
            footer = if (watching) CocosDuelButton(stopWatching, CocosTournamentScreen.STOP_WATCHING) else null,
            powerRefillPerSecond = if (refill != null) balance.power.refillPerSecond else null,
            teams = teams,
            targetCards = targetCards,
            incomingSlot = incomingSlot,
            // Task 7: TalkBack announces only the watched winner line (polite).
            announce = ui.watchLine.takeIf { watching && ui.watchWinner },
            // Task 7: the match's hits and partner cards for the effects, fighting and watching (read once: a copy), and
            // the 1v1 cards' wire slots (watching: side A's hero 0 and side B's 1; 2v2 takes them from [teams]).
            fxInputs = fxInputs(source, balance, watching, ui.mySlot ?: 0),
            localSlot = ui.mySlot ?: 0,
            opponentSlot = ui.opponentSlot ?: 1,
        )
    }

    /**
     * Ms until the screen changes by time alone: the countdown's or clock's next second, INCOMING! going stale, the gauge's
     * next whole point (C++ fills the gauge in between).
     */
    fun nextChangeMs(ui: DuelUi, nowMs: Long, source: DuelSource): Long? {
        val waits = mutableListOf<Long>()
        ui.countdownUntilMs?.let { msToNextWholeSecond(it - nowMs)?.let(waits::add) }
        if (ui.live) ui.liveEndsAtMs?.let { msToNextWholeSecond(it - nowMs)?.let(waits::add) }
        ui.opponent?.takeIf { !ui.spectating }?.let { o -> IncomingWarning.staleInMs(o.incomingCard, o.incomingAtMs, nowMs)?.let(waits::add) }
        if (ui.live && !ui.spectating && source.refillsPowerLocally) source.powerMilliAt(nowMs)?.let { milli ->
            val power = source.balance.power
            val rate = power.refillPerSecond // points a second = thousandths a millisecond
            if (rate > 0 && milli < power.max * 1000) {
                val next = (milli / 1000 + 1) * 1000
                waits += maxOf(1L, (next - milli + rate - 1L) / rate)
            }
        }
        return waits.minOrNull()?.coerceAtLeast(1)
    }

    /**
     * Task 7: the effects' inputs: the core's hits and partner cards, and (fix 1) my cast the host refused for want of power
     * as NO_POWER, fighting only, at its own seq (the core numbers both in one order). Newest last, at most [DuelFxInput.MAX].
     */
    private fun fxInputs(source: DuelSource, balance: Balance, watching: Boolean, mySlot: Int): List<DuelFxInput> {
        val hits = source.fxHits.map { DuelFxInput.of(it, balance) }
        val refusal = source.castFeedback?.takeIf {
            !watching && it.kind == TourneyClientFeedback.Kind.Refused(CastStatus.NO_POWER)
        } ?: return hits
        val card = balance.cardByWireId(refusal.card)
        val noPower = DuelFxInput(refusal.seq, DuelFxInput.Source.NO_POWER, mySlot, mySlot, cardId = refusal.card,
            label = card?.name.orEmpty(), element = DuelFxInput.elementOf(card))
        return (hits + noPower).sortedBy { it.seq }.takeLast(DuelFxInput.MAX)
    }

    private fun stepped(progress: Float): Float = Math.round(progress.coerceIn(0f, 1f) * AIM_STEPS).toFloat() / AIM_STEPS

    private fun feedback(f: CastFeedback, hitTaken: Boolean) = CocosReplayFeedback(f.text, f.good, f.combo, f.seq, hitTaken)
}

/**
 * The tournament duel's input: card ids from C++ to the source's wire ids, run on the main thread ([onMain]: the match client's core is not thread-safe, and C++ input arrives on the GL thread). A tap (or a
 * card flung onto no hero) goes where the core sends a tap ([DuelSource.cast]: 1v1 the opponent, 2v2 `defaultTarget`); a
 * drop on a hero goes to its slot ([castAt]; a slot the core refuses sends nothing and says "not now"). [leave] (System
 * Configuration's leave over the duel) stops watching; my own match can't be left from the phone (the booth decides).
 * Leaving returns to TOURNAMENT ([returnPage]).
 */
internal class CocosDuelDriver(
    private val source: DuelSource,
    private val onLeave: () -> Unit,
    private val onMain: (() -> Unit) -> Unit = CocosReplayBridge::onMain,
) : CocosArenaDriver {
    override val returnPage: String get() = TOURNAMENT_PAGE
    /**
     * The match's numbers as last read on the main thread (final review 3): the match client's balance follows its
     * main-thread 2v2 flag, and C++'s GL thread (a cast's card id, the snapshot under setSelected) reads only this copy.
     */
    @Volatile private var mainBalance: Balance = source.balance
    override val balance: Balance get() = mainBalance

    /** On the main thread (the duel's loop, before each update): the source's numbers now (a match found to be 2v2). */
    fun refreshBalance() { mainBalance = source.balance }
    override fun cast(cardId: String) { wire(cardId)?.let { w -> onMain { source.cast(w) } } }
    override fun castAt(cardId: String, slot: Int) { wire(cardId)?.let { w -> onMain { source.castAt(w, slot) } } }
    override fun aim(cardId: String, progress: Float) { wire(cardId)?.let { w -> onMain { source.aim(w, progress) } } }
    override fun aimAt(cardId: String, slot: Int?, progress: Float) { wire(cardId)?.let { w -> onMain { source.aimAt(w, slot, progress) } } }
    override fun endAim() = onMain { source.endAim() }
    override fun leave() = onLeave()
    private fun wire(cardId: String) = mainBalance.cards.firstOrNull { it.id == cardId }?.wireId
}

/** Where the live duel's frames go: [CocosReplayBridge] (tests: a fake). */
internal interface CocosLiveSink {
    fun startLive(driver: CocosArenaDriver)
    /**
     * [sourceNanos]: `System.nanoTime()` when the update reached Kotlin (Task 7's update latency); [fromUpdate]: it came
     * from a received update, not from the clock.
     */
    fun publishLiveState(state: CocosReplayState, sourceNanos: Long = System.nanoTime(), fromUpdate: Boolean = false)
    fun stopLive(driver: CocosArenaDriver)
}

internal object BridgeLiveSink : CocosLiveSink {
    override fun startLive(driver: CocosArenaDriver) = CocosReplayBridge.startLive(driver)
    override fun publishLiveState(state: CocosReplayState, sourceNanos: Long, fromUpdate: Boolean) =
        CocosReplayBridge.publishLiveState(state, sourceNanos, fromUpdate)
    override fun stopLive(driver: CocosArenaDriver) = CocosReplayBridge.stopLive(driver)
}

/** Back and leave while a live match is drawn (Decision 5). Pure, so the JVM tests reach it. */
internal object CocosLiveRoute {
    enum class Back { PAGES, LEAVE }

    /**
     * The system Back while [driver] (or an offline [replay]) is on screen: the page's own Back (`PlayerNavigation.back`,
     * the tournament's rules: blocked during my duel, stops watching) for a tournament duel and for the settings sheet over
     * a match ([overlay]); the Arena's match and the replay are left.
     */
    fun back(overlay: Boolean, driver: CocosArenaDriver?, replay: Boolean): Back = when {
        overlay -> Back.PAGES
        driver?.returnPage == TOURNAMENT_PAGE -> Back.PAGES
        driver != null || replay -> Back.LEAVE
        else -> Back.PAGES
    }

    /** The page a left match returns to: the tournament duel's TOURNAMENT, the Arena's ARENA. */
    fun afterLeave(driver: CocosArenaDriver?): String = driver?.returnPage ?: "ARENA"
}

/**
 * The tournament duel on the TOURNAMENT page (Swift `TournamentLobbyView` / `TourneyWatchScreen`): it shows from my
 * countdown to the end of my live duel ([TourneyMatchView.onDuelScreen]), and while watching from the watched countdown to
 * the end of its result ([TourneyMatchView.watchShowsDuel]). [sync] starts the live renderer and its [CocosDuelSession]
 * (woken by the source and by the next visible change in time) or stops it; the page then shows again (the ladder, or my
 * result card).
 */
internal class CocosTournamentDuel(
    private val tournament: CocosTournament,
    private val sink: CocosLiveSink = BridgeLiveSink,
    private val look: () -> CocosDuelLook,
    private val now: () -> Long = SystemClock::elapsedRealtime,
    /** The match client is main-thread only (its core), so the duel's loop runs there. */
    private val context: CoroutineContext = Dispatchers.Main.immediate,
    /** Task 7 (perf): the update-latency clock (`System.nanoTime()`, CLOCK_MONOTONIC like C++'s steady_clock). */
    private val nanos: () -> Long = System::nanoTime,
) {
    private var driver: CocosDuelDriver? = null
    private var job: Job? = null

    val running: Boolean get() = driver != null

    fun shows(page: String, state: TournamentUiState, match: TourneyMatchView): Boolean =
        page == TOURNAMENT_PAGE && (match.onDuelScreen || (CocosTournamentScreen.watching(state, match) && match.watchShowsDuel))

    /** Starts or stops the duel to match [show]; true when it just stopped (the page must be published again). */
    fun sync(show: Boolean, scope: CoroutineScope): Boolean {
        if (show == running) return false
        if (show) start(scope) else stop()
        return !show
    }

    fun stop() {
        job?.cancel()
        job = null
        driver?.let(sink::stopLive)
        driver = null
    }

    private fun start(scope: CoroutineScope) {
        val source = tournament.duel
        val d = CocosDuelDriver(source, onLeave = {
            // Leaving a watched duel stops watching (the Back rules); my own live match is the booth's to end.
            if (CocosTournamentScreen.watching(tournament.state.value, tournament.match.value)) CocosTournamentBack.press(tournament)
        })
        driver = d
        sink.startLive(d)
        // Task 7 (perf): when the oldest update not yet drawn reached Kotlin (the match client applied a host State on the
        // main thread); a revision the clock alone makes carries its publish time.
        var sourceNanos: Long? = null
        val session = CocosDuelSession(source, look, { tournament.autoPlay }, Registration.phoneText.stopWatching) { state ->
            val stamp = sourceNanos
            sink.publishLiveState(state, stamp ?: nanos(), fromUpdate = stamp != null)
        }
        job = scope.launch(context) {
            val wake = Channel<Unit>(Channel.CONFLATED)
            launch {
                merge(source.duel, source.playerNameState).collect {
                    if (sourceNanos == null) sourceNanos = nanos()
                    wake.trySend(Unit)
                }
            }
            while (isActive) {
                d.refreshBalance()
                val wait = session.update(now())
                sourceNanos = null
                if (wait == null) wake.receive() else withTimeoutOrNull(wait) { wake.receive() }
            }
        }
    }
}
