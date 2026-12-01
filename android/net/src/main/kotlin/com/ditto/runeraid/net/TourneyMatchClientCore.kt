package com.ditto.runeraid.net

import com.ditto.runeraid.net.TourneyMatchClient.Step
import com.ditto.runeraid.proto.Envelope
import com.ditto.runeraid.proto.TourneyAim
import com.ditto.runeraid.proto.TourneyCast
import com.ditto.runeraid.proto.TourneyCastResult
import com.ditto.runeraid.proto.TourneyCastStatus
import com.ditto.runeraid.proto.TourneyEnd
import com.ditto.runeraid.proto.TourneyHello
import com.ditto.runeraid.proto.TourneyHit
import com.ditto.runeraid.proto.TourneyMatch
import com.ditto.runeraid.proto.TourneyOutcome
import com.ditto.runeraid.proto.TourneyPhase
import com.ditto.runeraid.proto.TourneyReady
import com.ditto.runeraid.proto.TourneyRole
import com.ditto.runeraid.proto.TourneySeat
import com.ditto.runeraid.proto.TourneyState
import com.ditto.runeraid.proto.TourneyWelcome
import com.ditto.runeraid.rules.CastStatus
import com.ditto.runeraid.tournament.WatchHit
import okio.ByteString

/**
 * One hero as the host's `TourneyState` shows it; only my own carries [hand] and [powerMilli]. [weakness] is the
 * element's wire word ("fire"). Swift twin: RRFormat `TourneyHeroSnapshot`.
 */
data class TourneyHeroSnapshot(
    val hp: Int, val maxHp: Int, val powerMilli: Int, val hand: List<Int>, val weakness: String, val glowing: Boolean,
    val knockedOut: Boolean, val shielded: Boolean = false, val reflecting: Boolean = false, val poisoned: Boolean = false,
    val marked: Boolean = false,
)

/** Phase 6: a match result as the phone shows it: the winning slot and whether a staff FORFEIT decided it. Swift twin: RRFormat `TourneyResult`. */
data class TourneyResult(val winnerSlot: Int, val forfeit: Boolean = false)

/**
 * Phase 6 (Task 2 handoff, Decision 7): what the phone has shown of one match's result. [shown]: the result on screen
 * last; [superseded]: results the stream's FINISHED showed and a later FINISHED replaced (a natural end, then the staff
 * forfeit's FINISHED after its write landed). The document's result corrects the screen when it is neither: a booth
 * correction, or a forfeit whose FINISHED never came. A superseded result read from a document that lags is stale and
 * changes nothing. Swift twin: RRFormat `TourneyResultMemory`, the same rule.
 */
data class TourneyResultMemory(val shown: TourneyResult? = null, val superseded: List<TourneyResult> = emptyList()) {
    /** The document's result [doc] is news: not what is shown, nor a result the stream has since replaced. */
    fun corrects(doc: TourneyResult): Boolean = doc != shown && doc !in superseded

    /**
     * Fix round 1: the document read [doc]. When it agrees with what is shown, the replica has caught up (a Ditto register
     * doesn't go back), so no earlier result is stale any more: a later document naming one (the booth undoing a forfeit,
     * CHANGE RESULT back to the first winner) is a real change and shows.
     */
    fun afterDocument(doc: TourneyResult?): TourneyResultMemory =
        if (doc == null || doc != shown || superseded.isEmpty()) this else TourneyResultMemory(shown)

    /** A FINISHED showed [r]: the result shown before it, if another, is superseded. */
    internal fun streamed(r: TourneyResult): TourneyResultMemory {
        val s = shown
        return TourneyResultMemory(r, if (s != null && s != r && s !in superseded) superseded + s else superseded)
    }
}

/**
 * Phase 6, Decision 7: the ladder's line about my last match changed by the booth
 * ([com.ditto.runeraid.tournament.PhoneLadder.correctionLine]). The rule only sees a change in the look where it happens,
 * so the line is kept ([next]) through later looks that see none, until my next match is up or another tournament is
 * shown: said once, not again on every document change. Swift twin: RRFormat `TourneyCorrectionNotice`.
 */
data class TourneyCorrectionNotice(val tournamentId: String, val line: String) {
    companion object {
        /**
         * After one look: [line] the rule's line in this look (null: no change seen), [tournamentId] the tournament shown,
         * [up] my match in it is called or live.
         */
        fun next(current: TourneyCorrectionNotice?, line: String?, tournamentId: String?, up: Boolean): TourneyCorrectionNotice? {
            if (tournamentId == null) return null
            if (line != null) return TourneyCorrectionNotice(tournamentId, line)
            if (current == null || current.tournamentId != tournamentId || up) return null
            return current
        }
    }
}

/**
 * One line of feedback in the duel's Message card, as data (the shell names the card and the opponent). [seq] orders it
 * against the other feedback ([ArenaFeedback.newest]). Swift twin: RRFormat `TourneyClientFeedback`.
 */
data class TourneyClientFeedback(
    val seq: Long, val kind: Kind, val card: Int, val damage: Int = 0, val weakness: Boolean = false, val blocked: Boolean = false,
    val reflected: Boolean = false, val knockedOut: Boolean = false, val poison: Boolean = false,
) {
    sealed class Kind {
        /** The opponent's card hit me (or a poison tick, [poison]). */
        data object HitTaken : Kind()
        /** My card hit the opponent. */
        data object MyHit : Kind()
        /** A card I cast on myself (shield, heal, …). */
        data object SelfCast : Kind()
        /** The host refused my cast: the room's answer, null when the match was not live. */
        data class Refused(val status: CastStatus?) : Kind()
    }
}

/**
 * The phone's side of a host-run PvP Tournament match (phase 4, 1v1), with no Ditto: [TourneyMatchClient] wires it to a
 * PLAYER [StreamHub], the clock and the log. Kotlin twin of RRFormat `TourneyMatchClientCore` (Swift), same rules and
 * test vectors ([TourneyMatchClientCoreTest]). Not thread-safe: the shell calls it on the main thread only.
 *
 * - [start] says `TourneyHello` on both topics ([helloEnvelope] is the hub's hello for every new stream); a new match id
 *   says it again. A `TourneyWelcome { role: FIGHTER }` for this match → `TourneyReady` at once (no tap); every
 *   re-welcome says Ready again (the host ignores a repeat). `role: NONE` → no Ready, hello again every 2 s.
 * - `TourneyMatch` drives the step (CALLED ready, COUNTDOWN, LIVE, FINISHED won/lost by my slot, REPLAY). Time on the wire
 *   is relative (`ms_left`): it is counted down on this phone's clock from when it arrived. CALLED during a countdown or
 *   duel (a relaunched host) puts the phone back to Ready; a NONE welcome then, to Connecting.
 * - Only tournament messages for my match restart the 10 s host-silence clock ([isForMyMatch]).
 * - A cast is sent only while the last `TourneyMatch` phase is LIVE; its target is the other slot.
 * - "Me" is the seat whose `player_id` is my own player id bytes (bots carry UTF-8 `bot-…`), or the welcome's slot.
 * - A REPLAY outcome may carry no hp lists; nothing here reads them.
 *
 * Phase 5, watching (plan Decisions 2, 5, 6, 7; the host's side is RRFormat `TourneyMatchCore`'s spectator contract). One
 * hub, two modes: [watch] puts the client in watch mode (a `TourneyHello { watch: true }` on both topics, and as every new
 * stream's hello), [start] back in fighter mode (hello with `watch: false`; the host moves the peer to its seat).
 * - SPECTATOR welcome → [Step.Watching] (its match id, or "" between matches: the feed waits). NONE + `full` →
 *   [Step.WatchFull], hello again every [WATCH_RETRY_MS]; NONE → [Step.Connecting], hello again every [HELLO_RETRY_MS]
 *   (the feed goes, and a State still in flight doesn't bring it back). A FIGHTER welcome is logged and ignored.
 * - [feed] follows every `TourneyMatch` (any match id: the host sends the next match's CALLED to its spectators),
 *   `TourneyState` of the watched match (heroes, no hand or power) and `TourneyHit` (numbered, newest first), the shape of
 *   the host's booth feed. FINISHED shows `Finished(winnerSlot)` for [RESULT_MS], then `Waiting`; REPLAY then `Called`. A
 *   result shown is not shown again for the same match until that match is called, counts down or is live again.
 * - A countdown or live match with no message from the host for [HOST_SILENCE_MS] → [Step.Connecting], hello at once and
 *   every [HELLO_RETRY_MS]; the welcome (or the host's next State or Match, the stream having stayed open) brings it back.
 *   While no match is on, the host sends nothing, and nothing is dropped.
 * - Watching with no duel on and nothing from the host for [WATCH_IDLE_HELLO_MS]: hello again, the screen kept (Task 8
 *   fix round 1: a spectator the host dropped while the match was only called sat on an empty watch screen).
 * - Nothing is sent but hellos: [cast] and [aim] do nothing ([mySlot] stays null).
 *
 * Task 8 fix round 1, Bug 3: the `played` document can reach a fighter before the stream's FINISHED (or FINISHED never
 * comes, its streams down); [documentResult] then shows the document's result, so the winner sees "You won!" too.
 */
class TourneyMatchClientCore(
    private val send: (Envelope, Boolean) -> Unit,
    private val now: () -> Long,
    private val log: (String) -> Unit,
    private val protocolVersion: Int,
) {
    var step: Step = Step.Connecting; private set
    var tournamentId: String? = null; private set
    var matchId: String? = null; private set
    /** My seat, from the welcome or the match's seats. */
    var mySlot: Int? = null; private set
    var seats: List<TourneySeat> = emptyList(); private set
    /** `TourneyMatch.stage_id` ("" until the first one). */
    var stageId: String = ""; private set
    /** Every hero by slot, from the last `TourneyState`; my own carries my hand and power. */
    var heroes: Map<Int, TourneyHeroSnapshot> = emptyMap(); private set
    var lastHitTaken: TourneyClientFeedback? = null; private set
    var lastResult: TourneyClientFeedback? = null; private set
    /** The card the opponent is dragging at me now (0: none) and when the host last said so. */
    var incomingCard: Int = 0; private set
    var incomingAtMs: Long = 0; private set
    /** The countdown's end / the match's end on this phone's clock ([now]), from the last `ms_left`. */
    var countdownEndsAtMs: Long? = null; private set
    var liveEndsAtMs: Long? = null; private set
    var outcome: TourneyOutcome? = null; private set
    /** Phase 6: the results shown for this match (the last FINISHED, or the document's). */
    var results: TourneyResultMemory = TourneyResultMemory(); private set
    /** When FINISHED or REPLAY arrived. */
    private var resultAtMs: Long? = null
    /** FINISHED has been on screen [RESULT_MS]: the shell stops and the ladder shows. */
    var resultDone: Boolean = false; private set
    /** Phase 5: in watch mode ([watch]), until [start] or [stop]. */
    var isWatching: Boolean = false; private set
    /**
     * Phase 5: the watched match as the watch screen shows it (the host's booth feed's shape); null until the host says
     * which match (or while connecting / full).
     */
    var feed: TourneyWatchFeed? = null; private set

    /** `--ez autoPlay true`: the card to cast now (my hero, the opponent's glowing weakness or null), or null to wait. */
    var autoPick: ((TourneyHeroSnapshot, String?) -> Int?)? = null

    private var playerId: ByteString = ByteString.EMPTY
    private var heroId = ""
    private var codeHash: ByteString = ByteString.EMPTY
    private var botMode = false
    private var lastPhase = TourneyPhase.TOURNEY_PHASE_UNSPECIFIED
    private var fighter = false
    private var noneAtMs: Long? = null
    /** [link] has seen the host's `rr_ctrl` open since the last welcome or drop. */
    private var ctrlSeenOpen = false
    private var lastHelloMs = 0L
    /** When the host's last message arrived ([HOST_SILENCE_MS]). */
    private var lastHostMs = 0L
    // Casts from a relaunched phone must not repeat ids the host still remembers for this player.
    private var nextCastId: Long = maxOf(1L, now()) shl 8
    private val pending = LinkedHashMap<Long, Int>()
    private var nextSeq = 1L
    private var lastAutoMs: Long? = null
    private var lastAimMs: Long? = null
    /** Watch mode: the last welcome was SPECTATOR (a NONE since: the host's messages in flight are not shown). */
    private var spectatorWelcomed = false
    /** Watch mode: hello again this often while not watching ([HELLO_RETRY_MS] after NONE or silence, [WATCH_RETRY_MS] when full). */
    private var watchRetryEveryMs: Long? = null
    private var watchHitSeq = 0
    /**
     * Watch mode: the match whose FINISHED / REPLAY was shown for [RESULT_MS]; the same result again (a re-welcome before
     * NEXT MATCH) is not shown twice, until that match is called, counts down or is live again.
     */
    private var resultShownFor: String? = null
    /**
     * Watch mode (phase 6): the FINISHED result shown for [resultShownFor]; another one (the staff forfeit's FINISHED after a
     * natural end's) is shown again.
     */
    private var watchShownResult: TourneyResult? = null
    /**
     * Watch mode (final fix wave, I2): another match's CALLED that came while a result was on screen; it applies when the
     * result's [RESULT_MS] ends (a COUNTDOWN or LIVE of a match drops it: play has started).
     */
    private var heldCall: TourneyMatch? = null

    // ---- Start and stop ----

    /**
     * This phone's match is called or live (`ladder.up`). The same match again changes nothing; another match id (or
     * tournament) starts over and says hello on both topics.
     * From watch mode (my match was called while watching: Review Focus 1) it always starts over, keeping the hub, and says
     * hello with `watch: false`.
     */
    fun start(tournamentId: String, matchId: String, playerId: ByteString, heroId: String, codeHash: ByteString, botMode: Boolean) {
        this.playerId = playerId; this.heroId = heroId; this.codeHash = codeHash; this.botMode = botMode
        if (!isWatching && tournamentId == this.tournamentId && matchId == this.matchId) return
        if (isWatching) say("my match $matchId is called while watching: fighter")
        isWatching = false
        this.tournamentId = tournamentId
        this.matchId = matchId
        resetMatch()
        say("start $matchId in $tournamentId")
        sayHello()
    }

    /**
     * Phase 5, WATCH: watch [tournamentId]'s matches through its host (watch mode). Already watching that tournament:
     * nothing is said again.
     */
    fun watch(tournamentId: String, playerId: ByteString, heroId: String, codeHash: ByteString) {
        if (isWatching && tournamentId == this.tournamentId) return
        this.playerId = playerId; this.heroId = heroId; this.codeHash = codeHash; this.botMode = false
        this.tournamentId = tournamentId
        matchId = null
        resetMatch()
        isWatching = true
        say("watch $tournamentId")
        sayHello()
    }

    /** Everything goes (the shell closes its hub). */
    fun stop() {
        tournamentId = null
        matchId = null
        isWatching = false
        resetMatch()
    }

    private fun resetMatch() {
        step = Step.Connecting
        mySlot = null
        seats = emptyList()
        stageId = ""
        heroes = emptyMap()
        lastHitTaken = null
        lastResult = null
        incomingCard = 0
        countdownEndsAtMs = null
        liveEndsAtMs = null
        outcome = null
        results = TourneyResultMemory()
        resultAtMs = null
        resultDone = false
        lastHostMs = now()
        lastPhase = TourneyPhase.TOURNEY_PHASE_UNSPECIFIED
        fighter = false
        noneAtMs = null
        pending.clear()
        feed = null
        spectatorWelcomed = false
        watchRetryEveryMs = null
        watchHitSeq = 0
        resultShownFor = null
        watchShownResult = null
        heldCall = null
        ctrlSeenOpen = false
    }

    /** The hello for a new stream on either topic (the hub's `helloProvider`). */
    val helloEnvelope: Envelope get() = Envelope(
        tourney_hello = TourneyHello(
            player_id = playerId, tournament_id = tournamentId ?: "", protocol_version = protocolVersion,
            code_hash = codeHash, hero_id = heroId, bot_mode = botMode, watch = isWatching,
        ),
    )

    private fun sayHello() {
        lastHelloMs = now()
        val e = helloEnvelope
        send(e, false)
        send(e, true)
    }

    /**
     * The host's `rr_ctrl` stream as the hub's peer list shows it (a snapshot refreshed every 250 ms, so it can lag the
     * welcome). Only a link seen open that then closes counts: until a new welcome the screen says connecting (a live
     * duel keeps its screen). A "not open" read before the link was ever seen open (right after the welcome) changes
     * nothing.
     */
    fun link(ctrlOpen: Boolean) {
        if (ctrlOpen) {
            ctrlSeenOpen = true
        } else if (ctrlSeenOpen) {
            ctrlSeenOpen = false
            if (step == Step.Ready || step == Step.Watching) step = Step.Connecting
        }
    }

    // ---- Messages ----

    fun receive(envelope: Envelope, live: Boolean) {
        if (isWatching) {
            if (isForWatch(envelope, matchId)) lastHostMs = now()
            envelope.tourney_welcome?.let { watchWelcomed(it) }
            envelope.tourney_match?.let { watchMatched(it) }
            envelope.tourney_state?.let { watchStated(it) }
            envelope.tourney_hit?.let { watchHit(it) }
            return
        }
        if (isForMyMatch(envelope, matchId)) lastHostMs = now()
        envelope.tourney_welcome?.let { welcomed(it) }
        envelope.tourney_match?.let { matched(it) }
        envelope.tourney_state?.let { stated(it) }
        envelope.tourney_hit?.let { hit(it) }
        envelope.tourney_cast_result?.let { castResult(it) }
    }

    private fun welcomed(w: TourneyWelcome) {
        val id = matchId ?: return
        if (w.role != TourneyRole.TOURNEY_ROLE_FIGHTER || w.match_id != id) {
            if (noneAtMs == null) say("welcome: no seat yet in $id; hello again in 2 s")
            noneAtMs = now()
            fighter = false
            // Final fix wave (review #1): the host doesn't know this match now (it relaunched and hasn't adopted the
            // tournament yet): a duel on screen goes to Connecting at once, so the 2 s hello retry starts now.
            if (inDuel) {
                say("welcome: no seat during the duel in $id: connecting")
                leaveDuel()
                step = Step.Connecting
            }
            return
        }
        noneAtMs = null
        fighter = true
        ctrlSeenOpen = false // a new session: its link is judged afresh
        mySlot = w.slot
        sendReady()
        if (step == Step.Connecting) step = Step.Ready
        say("welcome: fighter in slot ${w.slot}")
    }

    /** A countdown or live duel is on screen. */
    private val inDuel: Boolean get() = step is Step.Countdown || step == Step.Live

    /** The duel's screen state goes (its clock, heroes, aim and unanswered casts). */
    private fun leaveDuel() {
        countdownEndsAtMs = null
        liveEndsAtMs = null
        heroes = emptyMap()
        incomingCard = 0
        pending.clear()
    }

    private fun sendReady() {
        send(Envelope(tourney_ready = TourneyReady(match_id = matchId ?: "")), false)
    }

    private fun matched(m: TourneyMatch) {
        val id = matchId ?: return
        if (m.match_id != id) return
        seats = m.seats
        m.seats.firstOrNull { it.player_id == playerId }?.let { mySlot = it.slot }
        if (m.stage_id.isNotEmpty()) stageId = m.stage_id
        val at = now()
        lastPhase = m.phase
        when (m.phase) {
            // The host sends CALLED only while no match is on (`TourneyMatchCore`: a hello or a Ready while idle), so
            // CALLED during a countdown or duel means the host relaunched and reset the match to `called` (final fix
            // wave, review #1), or staff pressed RESTART MATCH (phase 6, Decision 5: the seats stay ready on the host):
            // back to Ready (YOU'RE UP) with no tap. FINISHED is left to the gate ([TourneyMatchGate.shownAfter]).
            TourneyPhase.TOURNEY_PHASE_CALLED -> if (fighter && inDuel) {
                say("called again during the duel in $id (RESTART MATCH, or the host relaunched): ready")
                leaveDuel()
                step = Step.Ready
            } else if (fighter && (step == Step.Connecting || step == Step.Replay)) {
                step = Step.Ready
            }
            TourneyPhase.TOURNEY_PHASE_COUNTDOWN -> {
                if (step !is Step.Countdown) {
                    // A fresh duel (also after a REPLAY): the last one's screen state goes.
                    heroes = emptyMap(); lastHitTaken = null; lastResult = null; incomingCard = 0; outcome = null
                    resultAtMs = null; liveEndsAtMs = null; pending.clear()
                }
                countdownEndsAtMs = at + m.ms_left.toUInt().toLong()
                step = Step.Countdown(secondsUp(m.ms_left.toUInt().toLong()))
            }
            TourneyPhase.TOURNEY_PHASE_LIVE -> {
                liveEndsAtMs = at + m.ms_left.toUInt().toLong()
                countdownEndsAtMs = null
                if (step != Step.Live) say("live $id")
                step = Step.Live
            }
            TourneyPhase.TOURNEY_PHASE_FINISHED -> {
                // No outcome (never sent by the host today): "no result" — neither won nor lost is claimed, nothing is
                // shown, and the ladder comes back (the shell stops on [resultDone]). Swift twin: the same.
                val o = m.outcome ?: run {
                    if (!resultDone) say("finished $id: no result (no outcome)")
                    outcome = null
                    resultAtMs = null
                    resultDone = true
                    return
                }
                outcome = o
                // Phase 6 (Task 2 handoff): a second FINISHED (the staff forfeit's, after its write landed) replaces the
                // first even once that one has left the screen; the same result again keeps what is on screen.
                val r = TourneyResult(o.winner_slot, forfeit = o.end == TourneyEnd.TOURNEY_END_FORFEIT)
                val before = results.shown
                if (before == r && resultDone) return
                results = results.streamed(r)
                resultAtMs = at
                resultDone = false
                val won = mySlot?.let { it == r.winnerSlot } ?: false
                if (before == null) say("finished $id: ${words(won, r.forfeit)}")
                else if (before != r) say("finished $id corrected by a later FINISHED: ${words(won, r.forfeit)}")
                step = Step.Finished(won, r.forfeit)
            }
            TourneyPhase.TOURNEY_PHASE_REPLAY -> {
                outcome = m.outcome
                resultAtMs = at
                if (step != Step.Replay) say("replay $id")
                step = Step.Replay
                // Still ready: the host keeps it; saying so again is harmless.
                if (fighter) sendReady()
            }
            else -> Unit
        }
    }

    private fun stated(s: TourneyState) {
        val id = matchId ?: return
        if (s.match_id != id) return
        val at = now()
        // After a host-silence fallback on a stream that stayed open, the host's states resume but it sends TourneyMatch
        // LIVE only at the start or on a re-hello: my match's state brings the duel back (the silence clock restarted in
        // [receive]).
        if (step == Step.Connecting && fighter && lastPhase == TourneyPhase.TOURNEY_PHASE_LIVE) {
            say("the host is back in $id: live")
            step = Step.Live
        }
        if (lastPhase == TourneyPhase.TOURNEY_PHASE_LIVE) liveEndsAtMs = at + s.ms_left.toUInt().toLong()
        heroes = s.heroes.associate { h ->
            val mine = h.slot == mySlot
            h.slot to TourneyHeroSnapshot(
                hp = h.hp, maxHp = h.max_hp, powerMilli = if (mine) s.power_milli else 0, hand = if (mine) s.hand else emptyList(),
                weakness = h.weakness, glowing = h.glowing, knockedOut = h.knocked_out, shielded = h.shielded,
                reflecting = h.reflecting, poisoned = h.poisoned, marked = h.marked,
            )
        }
        val theirs = s.aims.firstOrNull { it.slot != mySlot }
        if (theirs != null) {
            incomingCard = theirs.card_id
            incomingAtMs = at
        } else if (incomingCard != 0) {
            incomingCard = 0
        }
    }

    private fun hit(h: TourneyHit) {
        val me = mySlot ?: return
        val caster = h.caster_slot
        val target = h.target_slot
        val kind = when {
            h.poison -> if (target == me) TourneyClientFeedback.Kind.HitTaken else return
            caster == me && target == me -> TourneyClientFeedback.Kind.SelfCast
            target == me -> TourneyClientFeedback.Kind.HitTaken
            caster == me -> TourneyClientFeedback.Kind.MyHit
            else -> return
        }
        val f = TourneyClientFeedback(takeSeq(), kind, h.card_id, h.damage, h.weakness, h.blocked, h.reflected, h.knocked_out, h.poison)
        if (kind == TourneyClientFeedback.Kind.HitTaken) lastHitTaken = f else lastResult = f
    }

    private fun castResult(r: TourneyCastResult) {
        val card = pending.remove(r.cast_id) ?: 0
        val status: CastStatus? = when (r.status) {
            TourneyCastStatus.TOURNEY_CAST_OK, TourneyCastStatus.TOURNEY_CAST_UNSPECIFIED -> return
            TourneyCastStatus.TOURNEY_CAST_NO_POWER -> CastStatus.NO_POWER
            TourneyCastStatus.TOURNEY_CAST_INVALID -> CastStatus.INVALID
            TourneyCastStatus.TOURNEY_CAST_NO_TARGET -> CastStatus.NO_TARGET
            TourneyCastStatus.TOURNEY_CAST_KNOCKED_DOWN -> CastStatus.KNOCKED_DOWN
            TourneyCastStatus.TOURNEY_CAST_NOT_LIVE -> null
        }
        lastResult = TourneyClientFeedback(takeSeq(), TourneyClientFeedback.Kind.Refused(status), card)
    }

    private fun takeSeq(): Long = nextSeq++

    /**
     * Task 8 Bug 3: the tournament document says my running match [matchId] was played and [winnerSlot] won ([forfeit]:
     * `how: "forfeit"`, phase 6), and no result is on screen yet (FINISHED is still in flight, or never comes): the result
     * shows from the document, for [RESULT_MS] like FINISHED's, then the ladder. A late FINISHED then keeps the same result
     * on screen.
     * Phase 6 (Decision 7): it is called on every document change, so a document whose result differs from the one shown
     * (a booth correction, or a forfeit whose FINISHED never came) shows again and is logged, even once the first result
     * has left the screen ([resultDone]), unless a later FINISHED already replaced that result (a lagging document,
     * [TourneyResultMemory.corrects]). Nothing changes for another match, with no seat (never welcomed), or while
     * watching. Swift twin: the same.
     */
    fun documentResult(matchId: String, winnerSlot: Int, forfeit: Boolean = false) {
        val me = mySlot
        if (isWatching || matchId != this.matchId || me == null) return
        val r = TourneyResult(winnerSlot, forfeit)
        results = results.afterDocument(r)
        if (!results.corrects(r)) return
        val won = me == winnerSlot
        say(if (results.shown == null) "finished $matchId from the document (no FINISHED from the host): ${words(won, forfeit)}"
            else "finished $matchId corrected from the document: ${words(won, forfeit)}")
        show(r, won)
    }

    /**
     * Phase 6: the result of my last match changed in the document after this client had stopped
     * ([TourneyMatchGate.correction]): the shell shows it again for [RESULT_MS], with no hub (nothing is sent), then the
     * ladder. It never says hello or sends anything: the match is over, and the shell opens no hub for it.
     */
    fun showCorrected(tournamentId: String, matchId: String, mySlot: Int, results: TourneyResultMemory, result: TourneyResult) {
        isWatching = false
        this.tournamentId = tournamentId
        this.matchId = matchId
        resetMatch()
        this.mySlot = mySlot
        this.results = results
        val won = mySlot == result.winnerSlot
        say("finished $matchId corrected from the document after its result was shown: ${words(won, result.forfeit)}")
        show(result, won)
    }

    private fun show(r: TourneyResult, won: Boolean) {
        results = results.copy(shown = r)
        leaveDuel()
        lastPhase = TourneyPhase.TOURNEY_PHASE_FINISHED
        resultAtMs = now()
        resultDone = false
        step = Step.Finished(won, r.forfeit)
    }

    // ---- Casting and aiming ----

    /** The other seat (1v1). */
    val opponentSlot: Int? get() {
        val me = mySlot ?: return null
        return seats.map { it.slot }.firstOrNull { it != me } ?: if (me == 0) 1 else 0
    }

    val me: TourneyHeroSnapshot? get() = mySlot?.let { heroes[it] }
    val opponent: TourneyHeroSnapshot? get() = opponentSlot?.let { heroes[it] }

    /** Sends the cast; false (nothing sent) unless the last `TourneyMatch` said LIVE. */
    fun cast(card: Int): Boolean {
        val target = opponentSlot
        if (isWatching || lastPhase != TourneyPhase.TOURNEY_PHASE_LIVE || step != Step.Live || target == null || card <= 0) return false
        val id = nextCastId++
        pending[id] = card
        if (pending.size > 64) pending.keys.minOrNull()?.let { pending.remove(it) }
        send(Envelope(tourney_cast = TourneyCast(cast_id = id, card_id = card, target_slot = target)), false)
        return true
    }

    /** A card dragged at the opponent; [progress] 0…1. At most every [AIM_EVERY_MS], live only. */
    fun aim(card: Int, progress: Float) {
        val target = opponentSlot
        if (isWatching || step != Step.Live || target == null) return
        val at = now()
        lastAimMs?.let { if (at - it < AIM_EVERY_MS) return }
        lastAimMs = at
        sendAim(card, target, progress)
    }

    fun endAim() {
        val target = opponentSlot
        if (isWatching || step != Step.Live || target == null) return
        lastAimMs = null
        sendAim(0, target, 0f)
    }

    private fun sendAim(card: Int, target: Int, progress: Float) {
        send(Envelope(tourney_aim = TourneyAim(card_id = maxOf(0, card), target_slot = target,
            progress = (progress.coerceIn(0f, 1f) * 1000).toInt())), true)
    }

    // ---- The clock ----

    /** The match clock on screen: whole seconds left, from the last `ms_left`. */
    val secondsLeft: Int get() {
        val end = liveEndsAtMs ?: return 0
        return (maxOf(0L, end - now()) / 1000).toInt()
    }

    /** About 10 times a second: the countdown's seconds, the result's time on screen, hello again after NONE, auto-play. */
    fun tick() {
        val at = now()
        if (isWatching) { watchTick(at); return }
        val s = step
        val end = countdownEndsAtMs
        if (s is Step.Countdown && end != null) {
            val left = secondsUp(maxOf(0L, end - at))
            if (left != s.secondsLeft && left > 0) step = Step.Countdown(left)
        }
        // The host vanished mid-duel (nothing for HOST_SILENCE_MS: a live duel gets TourneyState at 10 Hz, a countdown
        // a TourneyMatch every second): back to connecting, so the screen isn't held on a dead duel (back works again)
        // while the hub keeps retrying; the host's next Welcome or Match restores the step as usual.
        if (inDuel && at - lastHostMs >= HOST_SILENCE_MS) {
            say("no message from the host for ${HOST_SILENCE_MS / 1000} s in $matchId: connecting")
            step = Step.Connecting
            countdownEndsAtMs = null
        }
        val since = resultAtMs
        if (since != null && at - since >= RESULT_MS) {
            when (step) {
                is Step.Finished -> if (!resultDone) resultDone = true
                Step.Replay -> { step = if (fighter) Step.Ready else Step.Connecting; resultAtMs = null }
                else -> Unit
            }
        }
        if (step == Step.Connecting && noneAtMs != null && at - lastHelloMs >= HELLO_RETRY_MS) sayHello()
        val pick = autoPick
        val mine = me
        if (step == Step.Live && pick != null && (lastAutoMs?.let { at - it >= AUTO_CAST_MS } ?: true) && mine != null && !mine.knockedOut) {
            val glow = opponent?.let { if (it.glowing) it.weakness else null }
            pick(mine, glow)?.let { card ->
                lastAutoMs = at
                aim(card, 1f)
                cast(card)
                endAim()
            }
        }
    }

    /** FINISHED or REPLAY is on screen. */
    val showingResult: Boolean get() = when (step) {
        is Step.Finished -> !resultDone
        Step.Replay -> true
        else -> false
    }

    // ---- Watching (phase 5) ----

    private fun watchWelcomed(w: TourneyWelcome) {
        when (w.role) {
            TourneyRole.TOURNEY_ROLE_SPECTATOR -> {
                if (step != Step.Watching) say("welcome: watching ${w.match_id.ifEmpty { "(no match on)" }}")
                spectatorWelcomed = true
                watchRetryEveryMs = null
                ctrlSeenOpen = false // a new session: its link is judged afresh
                step = Step.Watching
                if (w.match_id.isEmpty()) {
                    // No match is on: the waiting line (a result on screen keeps its time).
                    if (!watchShowsResult) waitFeed("")
                } else if (w.match_id != feed?.matchId && !resultTimeLeft) {
                    // Its TourneyMatch follows and builds the feed (held while a result is on screen: [heldCall]).
                    feed = null
                    matchId = w.match_id
                }
            }
            TourneyRole.TOURNEY_ROLE_NONE -> {
                if (w.full) {
                    if (step != Step.WatchFull) say("welcome: watching is full; hello again in ${WATCH_RETRY_MS / 1000} s")
                    step = Step.WatchFull
                    watchRetryEveryMs = WATCH_RETRY_MS
                } else {
                    if (step != Step.Connecting) say("welcome: may not watch now; hello again in ${HELLO_RETRY_MS / 1000} s")
                    step = Step.Connecting
                    watchRetryEveryMs = HELLO_RETRY_MS
                }
                spectatorWelcomed = false
                feed = null
                countdownEndsAtMs = null
                liveEndsAtMs = null
                resultAtMs = null
                heldCall = null
            }
            TourneyRole.TOURNEY_ROLE_FIGHTER -> say("welcome: FIGHTER in ${w.match_id} while watching: ignored")
        }
    }

    /** The host is back after a silence (its stream stayed open): watching again. */
    private fun watchResumed() {
        if (step != Step.Connecting) return
        say("the host is back: watching")
        step = Step.Watching
        watchRetryEveryMs = null
    }

    private fun watchMatched(m: TourneyMatch) {
        if (!spectatorWelcomed) return
        watchResumed()
        val at = now()
        if (m.match_id != feed?.matchId) {
            // I2: NEXT MATCH while another match's result is on screen: the CALLED waits for the result's time; a
            // COUNTDOWN or LIVE doesn't (play has started).
            if (m.phase == TourneyPhase.TOURNEY_PHASE_CALLED && resultTimeLeft) {
                if (heldCall?.match_id != m.match_id) say("${m.match_id} is called: shown after the result")
                heldCall = m
                return
            }
            // Another match's message is applied (a COUNTDOWN or LIVE, or a CALLED once the result's time is over,
            // even before the tick releases the hold): it replaces any held call, which would come back stale later.
            heldCall = null
        }
        val current = feed
        var f = if (current != null && current.matchId == m.match_id) current else {
            // Another match: the last one's heroes, hits and clocks go.
            if (current != null) say("watching ${m.match_id}")
            countdownEndsAtMs = null
            liveEndsAtMs = null
            resultAtMs = null
            TourneyWatchFeed(m.match_id, TourneyWatchPhase.Called, 0, emptyMap(), emptyList())
        }
        matchId = m.match_id
        seats = m.seats
        if (m.stage_id.isNotEmpty()) stageId = m.stage_id
        val msLeft = m.ms_left.toUInt().toLong()
        when (m.phase) {
            TourneyPhase.TOURNEY_PHASE_CALLED -> {
                if (resultShownFor == m.match_id) resultShownFor = null // called again (a relaunched host): its next result shows
                f = f.copy(phase = TourneyWatchPhase.Called, msLeft = 0, forfeit = false)
                countdownEndsAtMs = null
                liveEndsAtMs = null
                resultAtMs = null
            }
            TourneyPhase.TOURNEY_PHASE_COUNTDOWN -> {
                if (resultShownFor == m.match_id) resultShownFor = null // played again: its next result shows
                // A fresh duel (also after a REPLAY).
                if (f.phase != TourneyWatchPhase.Countdown) f = f.copy(heroes = emptyMap(), hits = emptyList())
                f = f.copy(phase = TourneyWatchPhase.Countdown, msLeft = msLeft, forfeit = false)
                countdownEndsAtMs = at + msLeft
                liveEndsAtMs = null
                resultAtMs = null
            }
            TourneyPhase.TOURNEY_PHASE_LIVE -> {
                if (resultShownFor == m.match_id) resultShownFor = null // played again (a resumed match): its next result shows
                f = f.copy(phase = TourneyWatchPhase.Live, msLeft = msLeft, forfeit = false)
                liveEndsAtMs = at + msLeft
                countdownEndsAtMs = null
            }
            TourneyPhase.TOURNEY_PHASE_FINISHED -> {
                val r = m.outcome?.let { TourneyResult(it.winner_slot, forfeit = it.end == TourneyEnd.TOURNEY_END_FORFEIT) }
                // Already shown, unless it is another result (phase 6: the staff forfeit's FINISHED after a natural end's).
                if (resultShownFor == m.match_id) {
                    if (r == null || r == watchShownResult) return
                    say("${m.match_id}: the result changed: shown again")
                    resultShownFor = null
                }
                countdownEndsAtMs = null
                liveEndsAtMs = null
                if (r == null) {
                    // No result to show (never sent by the host today): the waiting line at once.
                    resultAtMs = null
                    feed = waiting(m.match_id)
                    return
                }
                val phase = TourneyWatchPhase.Finished(r.winnerSlot)
                if (f.phase != phase || f.forfeit != r.forfeit) resultAtMs = at
                f = f.copy(phase = phase, msLeft = 0, forfeit = r.forfeit)
                watchShownResult = r
            }
            TourneyPhase.TOURNEY_PHASE_REPLAY -> {
                if (resultShownFor == m.match_id) return // already shown
                countdownEndsAtMs = null
                liveEndsAtMs = null
                if (f.phase != TourneyWatchPhase.Replay) resultAtMs = at
                f = f.copy(phase = TourneyWatchPhase.Replay, msLeft = 0, forfeit = false)
            }
            else -> return
        }
        feed = f
    }

    private fun watchStated(s: TourneyState) {
        val f = feed
        if (!spectatorWelcomed || f == null || s.match_id != f.matchId) return
        watchResumed()
        val heroes = s.heroes.associate { h ->
            h.slot to TourneyHeroSnapshot(
                hp = h.hp, maxHp = h.max_hp, powerMilli = 0, hand = emptyList(), weakness = h.weakness, glowing = h.glowing,
                knockedOut = h.knocked_out, shielded = h.shielded, reflecting = h.reflecting, poisoned = h.poisoned, marked = h.marked,
            )
        }
        var next = f.copy(heroes = heroes)
        if (f.phase == TourneyWatchPhase.Live) {
            val msLeft = s.ms_left.toUInt().toLong()
            next = next.copy(msLeft = msLeft)
            liveEndsAtMs = now() + msLeft
        }
        feed = next
    }

    private fun watchHit(h: TourneyHit) {
        val f = feed
        if (!spectatorWelcomed || f == null) return
        watchHitSeq += 1
        val hit = TourneyWatchHit(watchHitSeq, WatchHit(
            caster = h.caster_slot, target = h.target_slot, card = h.card_id, damage = h.damage, weakness = h.weakness,
            blocked = h.blocked, reflected = h.reflected, knockedOut = h.knocked_out, poison = h.poison,
            selfCast = !h.poison && h.caster_slot == h.target_slot,
        ))
        feed = f.copy(hits = (listOf(hit) + f.hits).take(TourneyWatchFeed.MAX_HITS))
    }

    /** How long since the host's last message for the watched (or my) match ([TourneyWatchGate]). */
    val hostQuietMs: Long get() = now() - lastHostMs

    /** A FINISHED or REPLAY of the watched match is on screen. */
    private val watchShowsResult: Boolean get() = feed?.phase.let { it is TourneyWatchPhase.Finished || it == TourneyWatchPhase.Replay }

    /** A FINISHED or REPLAY is on screen and its [RESULT_MS] hasn't ended. */
    private val resultTimeLeft: Boolean get() {
        val since = resultAtMs ?: return false
        return watchShowsResult && now() - since < RESULT_MS
    }

    private fun waitFeed(matchId: String) {
        countdownEndsAtMs = null
        liveEndsAtMs = null
        resultAtMs = null
        feed = waiting(matchId)
    }

    /** Watch mode's clock: the result's time on screen, the host's silence, and hello again while not watching. */
    private fun watchTick(at: Long) {
        val since = resultAtMs
        val f = feed
        if (since != null && at - since >= RESULT_MS && f != null) {
            resultAtMs = null
            when (f.phase) {
                is TourneyWatchPhase.Finished -> { resultShownFor = f.matchId; waitFeed(f.matchId) }
                // The host keeps it called; START MATCH plays it again.
                TourneyWatchPhase.Replay -> { resultShownFor = f.matchId; feed = f.copy(phase = TourneyWatchPhase.Called) }
                else -> Unit
            }
            heldCall?.let { held ->
                heldCall = null
                watchMatched(held)
            }
        }
        val now = feed
        val duelOn = now?.phase == TourneyWatchPhase.Countdown || now?.phase == TourneyWatchPhase.Live
        if (step == Step.Watching && now != null && duelOn && at - lastHostMs >= HOST_SILENCE_MS) {
            say("no message from the host for ${HOST_SILENCE_MS / 1000} s while watching ${now.matchId}: connecting")
            step = Step.Connecting
            watchRetryEveryMs = HELLO_RETRY_MS
            sayHello()
        } else if (step == Step.Watching && !duelOn && at - lastHostMs >= WATCH_IDLE_HELLO_MS && at - lastHelloMs >= WATCH_IDLE_HELLO_MS) {
            // No duel on, so the host is quiet: a hello checks that it still lists this phone (it answers with the welcome).
            say("no message from the host for ${WATCH_IDLE_HELLO_MS / 1000} s while watching ${now?.matchId ?: ""} (no duel on): hello again")
            sayHello()
        }
        val every = watchRetryEveryMs
        if (step != Step.Watching && every != null && at - lastHelloMs >= every) sayHello()
    }

    private fun say(text: String) = log("tourney match (phone): $text")

    companion object {
        /** How long FINISHED / REPLAY stays on screen before the ladder (or, after a REPLAY, the ready line). */
        const val RESULT_MS = 4_000L
        /** After a NONE welcome, hello again this often. */
        const val HELLO_RETRY_MS = 2_000L
        /** `--ez autoPlay true`: one bot cast at most this often (the phones' Arena cadence). */
        const val AUTO_CAST_MS = 1_500L
        /** Aim updates go out at most this often while a card is dragged. */
        const val AIM_EVERY_MS = 100L
        /** Countdown or live with no message from the host this long: back to connecting (Task 7 fix round 2). */
        const val HOST_SILENCE_MS = 10_000L
        /** Phase 5: told watching is full, hello again this often (Decision 5). */
        const val WATCH_RETRY_MS = 15_000L
        /**
         * Task 8 fix round 1: watching with no duel on (a called match, between matches) and nothing from the host this
         * long: say hello again (watch: true), keeping the screen. The host is quiet then, so the silence rule can't tell a
         * spectator the host has dropped; the host answers a hello with its welcome and the match's phase.
         */
        const val WATCH_IDLE_HELLO_MS = 15_000L

        private fun waiting(matchId: String) = TourneyWatchFeed(matchId, TourneyWatchPhase.Waiting, 0, emptyMap(), emptyList())

        /**
         * The host's tournament messages restart the silence clock in watch mode: any match's `TourneyMatch` (the next
         * match's CALLED comes to spectators), the watched match's State, and the welcome and hits (sent to this phone only).
         */
        internal fun isForWatch(envelope: Envelope, matchId: String?): Boolean = when {
            envelope.tourney_welcome != null || envelope.tourney_hit != null || envelope.tourney_match != null -> true
            envelope.tourney_state != null -> envelope.tourney_state?.match_id == matchId
            else -> false
        }

        private fun secondsUp(ms: Long): Int = ((ms + 999) / 1000).toInt()

        private fun words(won: Boolean, forfeit: Boolean): String = (if (won) "won" else "lost") + (if (forfeit) " (forfeit)" else "")

        /**
         * The claim-code hash a hello carries (fighting or watching): none under auto-play (bots get no code), else the
         * phone's hash from hex (none while it is still being worked out). Swift twin: the same.
         */
        fun helloCodeHash(autoPlay: Boolean, hex: String): ByteString {
            if (autoPlay || hex.isEmpty() || hex.length % 2 != 0) return ByteString.EMPTY
            return runCatching { ByteString.of(*hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()) }.getOrDefault(ByteString.EMPTY)
        }

        /**
         * Only the host's tournament messages for my match restart the silence clock ([HOST_SILENCE_MS]), never the
         * Raid's `rr_ctrl` broadcasts (PhaseChange, RoomResults, SetTransports) that reach every peer of the table's hub
         * (final fix wave, review #4). A welcome, hit or cast result carries no match id but goes only to this phone.
         */
        internal fun isForMyMatch(envelope: Envelope, matchId: String?): Boolean = when {
            envelope.tourney_welcome != null || envelope.tourney_hit != null || envelope.tourney_cast_result != null -> true
            envelope.tourney_match != null -> envelope.tourney_match?.match_id == matchId
            envelope.tourney_state != null -> envelope.tourney_state?.match_id == matchId
            else -> false
        }
    }
}

/**
 * Whether the phone's match client starts, keeps or stops for this phone's called or live match ([TournamentClient]).
 * Pure, so the rules are tested: a result on screen keeps its ~4 s even when the document has moved on or my next match
 * is called (then the next one starts); a result already shown is not shown again while the document still names that
 * match (a slow or failing `played` write) — until the document calls it again after it was live ([shownAfter]); leaving
 * the tournament screen always stops. Swift twin: RRFormat `TourneyMatchGate` (with the same [shownAfter]).
 */
object TourneyMatchGate {
    data class Match(val tournamentId: String, val matchId: String)

    enum class Action {
        /** Nothing to do. */
        NONE,
        /** Start it (or tell the running client about it: the same match changes nothing). */
        START,
        /** Leave the running client as it is (its result is on screen). */
        KEEP,
        STOP,
    }

    /**
     * [target]: my running tournament's called or live match (null: none, or the screen doesn't show); [running]: the
     * match the client runs now; [shown]: the last match whose FINISHED result was shown to its end.
     */
    fun decide(screenActive: Boolean, target: Match?, running: Match?, showingResult: Boolean, shown: Match?): Action {
        if (!screenActive) return if (running == null) Action.NONE else Action.STOP
        if (target == null) {
            if (running == null) return Action.NONE
            return if (showingResult) Action.KEEP else Action.STOP
        }
        if (running != null && running != target && showingResult) return Action.KEEP
        if (running == null && target == shown) return Action.NONE
        return Action.START
    }

    /**
     * The last match whose result was shown to its end; [sawLive]: the document has named it `live` since. Phase 6:
     * [sawDone]: the document has named it `done` (since it ran here); [mySlot] and [results]: what was shown, so a later
     * change in the document is seen ([correction]).
     */
    data class Shown(
        val match: Match, val sawLive: Boolean = false, val sawDone: Boolean = false, val mySlot: Int? = null,
        val results: TourneyResultMemory = TourneyResultMemory(),
    )

    /**
     * [shown] after a look at the document ([target] my called or live match, [targetLive] whether it says `live`). The
     * same match read `live` is remembered as seen live; read `called` after that, it was called again (a host relaunched
     * after a failed `played` write sends a live match back to called), so the memory goes and the match starts again.
     * Another match, none, or `called` without a `live` since (its live write was slow when the result showed) keeps it.
     * Phase 6: [shownDone], the document names the shown match `done` now. Once it has, the match named called or live
     * again is being played again (PLAY AGAIN, or RESTART after it ended, then NEXT MATCH), so the memory goes.
     */
    fun shownAfter(shown: Shown?, target: Match?, targetLive: Boolean, shownDone: Boolean = false): Shown? = when {
        shown == null -> null
        shownDone -> if (shown.sawDone) shown else shown.copy(sawDone = true)
        target != shown.match -> shown
        shown.sawDone -> null
        targetLive -> if (shown.sawLive) shown else shown.copy(sawLive = true)
        shown.sawLive -> null
        else -> shown
    }

    /**
     * Phase 6 (Decision 7, Task 2 handoff): the document's result [document] of the shown match (null: not done) as the
     * shown result's correction, or null: no result was shown, the document agrees, or it is a result a later FINISHED
     * already replaced (the document lags). The tournament client then shows it again
     * ([TourneyMatchClientCore.showCorrected]).
     */
    fun correction(shown: Shown?, document: TourneyResult?): TourneyResult? {
        if (shown == null || shown.mySlot == null || shown.results.shown == null || document == null) return null
        return document.takeIf { shown.results.corrects(it) }
    }
}

/**
 * Whether watching goes on (phase 5). The tournament document can say `done` before the final's FINISHED arrives on the
 * stream, so watching is kept while the tournament runs, while a result shows, and while the feed counts down or is live
 * until the host has been quiet for [TourneyMatchClientCore.HOST_SILENCE_MS]; otherwise it ends. A `cancelled` tournament
 * ends it at once (final fix wave, M2). Swift twin: RRFormat
 * `TourneyWatchGate`, the same rule.
 */
object TourneyWatchGate {
    /**
     * [running]: the document says the tournament runs; [cancelled]: it says cancelled; [phase]: the feed's (null: none); [hostQuietMs]: since the host's
     * last message ([TourneyMatchClientCore.hostQuietMs]).
     */
    fun keep(running: Boolean, cancelled: Boolean, phase: TourneyWatchPhase?, hostQuietMs: Long): Boolean {
        if (running) return true
        if (cancelled) return false // CANCEL: the host drops its spectators without a word, so nothing more will come
        return when (phase) {
            is TourneyWatchPhase.Finished, TourneyWatchPhase.Replay -> true
            TourneyWatchPhase.Countdown, TourneyWatchPhase.Live -> hostQuietMs < TourneyMatchClientCore.HOST_SILENCE_MS
            TourneyWatchPhase.Waiting, TourneyWatchPhase.Called, null -> false
        }
    }
}
