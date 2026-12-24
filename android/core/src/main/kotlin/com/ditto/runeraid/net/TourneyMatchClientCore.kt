package com.ditto.runeraid.net

import com.ditto.runeraid.proto.Envelope
import com.ditto.runeraid.proto.TourneyAim
import com.ditto.runeraid.proto.TourneyAimLine
import com.ditto.runeraid.proto.TourneyAssist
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
import com.ditto.runeraid.rules.ArenaBot
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CastStatus
import com.ditto.runeraid.rules.PhoneHero
import com.ditto.runeraid.rules.TapAim
import com.ditto.runeraid.tournament.TourneyStatus
import com.ditto.runeraid.tournament.WatchAssist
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
    val effects: String = "",
    /** Phase 7: a partner's Guard Ally is up for this hero (`TourneyHeroState.guarded`). */
    val guarded: Boolean = false,
    /** Private hand information from the host. The UI keeps the complete hand. */
    val blockedCards: List<Int> = emptyList(),
) {
    fun forBot() = if (blockedCards.isEmpty()) this else copy(hand = hand.filterNot { it in blockedCards })
}

/**
 * Phase 6: a match result as the phone shows it: the winning team (side; in 1v1 also the winner's slot, phase 7) and
 * whether a staff FORFEIT decided it. Swift twin: RRFormat `TourneyResult`.
 */
data class TourneyResult(val winnerTeam: Int, val forfeit: Boolean = false)

/**
 * Phase 7 (Decision 9): where a card goes in a 2v2 match, the shared [TapAim]: an attack at an opponent; an `ally` card at
 * the partner (REVIVE: only a knocked-out one); a `self` card at me; an `allyOrSelf` card (ME_OR_PARTNER) at me when
 * tapped and at the partner when dragged there. Swift twin: RRFormat `TourneyCardAim`.
 */
typealias TourneyCardAim = TapAim

/**
 * Phase 7: the shared target rules the core needs in 2v2: a card's [TapAim], and `ArenaBot.target` over this phone's copy of
 * the heroes (null unless all four are known). Swift twin: RRFormat `TourneyTargets`.
 */
interface TourneyTargets {
    fun cardAim(card: Int): TourneyCardAim?
    fun botTarget(heroes: Map<Int, TourneyHeroSnapshot>, slot: Int, card: Int): Int?
}

/** [TourneyTargets] over the shared [ArenaBot] ([ArenaBot.tapAim], [ArenaBot.targetForPhone]) with [balance], the 2v2 numbers. */
class SharedTourneyTargets(balance: Balance) : TourneyTargets {
    private val bot = ArenaBot(balance)
    override fun cardAim(card: Int): TourneyCardAim? = bot.tapAim(card)
    override fun botTarget(heroes: Map<Int, TourneyHeroSnapshot>, slot: Int, card: Int): Int? = bot.targetForPhone(phoneHeroes(heroes), slot, card)

    companion object {
        /** Slots 0… in order while every one is known (the shared rule wants all four). */
        fun phoneHeroes(heroes: Map<Int, TourneyHeroSnapshot>): List<PhoneHero> = (0 until heroes.size).mapNotNull { heroes[it] }.map {
            PhoneHero(it.hp, it.maxHp, it.powerMilli, it.hand, it.weakness, it.glowing, it.knockedOut, it.shielded, it.guarded)
        }
    }
}

/** Phase 7: one hero's aim as `TourneyState.aims` shows it: the card dragged (0: none), at which slot, 0–1000. Swift twin: `TourneyHeroAim`. */
data class TourneyHeroAim(val card: Int, val target: Int, val progress: Int)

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
    /**
     * Phase 7: the hit's or assist's slots (null for a refusal), so the shell names every hero; [aimed] is set only when a
     * Guard Ally took the hit (`TourneyHit.aimed_slot`: the hero the caster aimed at; [target] is then the guard).
     */
    val caster: Int? = null, val target: Int? = null, val aimed: Int? = null,
) {
    sealed class Kind {
        /** The opponent's card hit me (or a poison tick, [poison]). */
        data object HitTaken : Kind()
        /** My card hit the opponent. */
        data object MyHit : Kind()
        /** A card I cast on myself (shield, heal, …). */
        data object SelfCast : Kind()
        /**
         * The host refused my cast: the room's answer, null when the match was not live. Phase 7: also a tap with no target
         * (NO_TARGET, nothing sent: Revive on a standing partner, every opponent down).
         */
        data class Refused(val status: CastStatus?) : Kind()
        /** Phase 7: my partner's Guard Ally took a hit aimed at me ([caster] hit the guard [target]; [aimed] is me). */
        data object Guarded : Kind()
        /** Phase 7: a partner card I cast or that landed on me (`TourneyAssist`). */
        data class Assist(val assist: WatchAssist) : Kind()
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
 * - SPECTATOR welcome → [TourneyMatchStep.Watching] (its match id, or "" between matches: the feed waits). NONE + `full` →
 *   [TourneyMatchStep.WatchFull], hello again every [WATCH_RETRY_MS]; NONE → [TourneyMatchStep.Connecting], hello again every [HELLO_RETRY_MS]
 *   (the feed goes, and a State still in flight doesn't bring it back). A FIGHTER welcome is logged and ignored.
 * - [feed] follows every `TourneyMatch` (any match id: the host sends the next match's CALLED to its spectators),
 *   `TourneyState` of the watched match (heroes, no hand or power) and `TourneyHit` (numbered, newest first), the shape of
 *   the host's booth feed. FINISHED shows `Finished(winnerTeam)` for [RESULT_MS], then `Waiting`; REPLAY then `Called`. A
 *   result shown is not shown again for the same match until that match is called, counts down or is live again.
 * - A countdown or live match with no message from the host for [HOST_SILENCE_MS] → [TourneyMatchStep.Connecting], hello at once and
 *   every [HELLO_RETRY_MS]; the welcome (or the host's next State or Match, the stream having stayed open) brings it back.
 *   While no match is on, the host sends nothing, and nothing is dropped.
 * - Watching with no duel on and nothing from the host for [WATCH_IDLE_HELLO_MS]: hello again, the screen kept (Task 8
 *   fix round 1: a spectator the host dropped while the match was only called sat on an empty watch screen).
 * - Nothing is sent but hellos: [cast] and [aim] do nothing ([mySlot] stays null).
 *
 * Task 8 fix round 1, Bug 3: the `played` document can reach a fighter before the stream's FINISHED (or FINISHED never
 * comes, its streams down); [documentResult] then shows the document's result, so the winner sees "You won!" too.
 *
 * Phase 7, 2v2 (plan Decisions 1, 2, 7, 9, 10). Four seats, slots 0–1 team 0 and 2–3 team 1 ([twoVTwo]: four seats, or a
 * welcome to slot 2 or 3 before they arrive). [myTeam], [partnerSlot] and [opponents] come from the welcome and seats.
 * - A win is by team: FINISHED reads `winner_team` in 2v2 and `winner_slot` in 1v1 ([winnerTeam]); the document's result
 *   (`Match.winnerTeam`) and [TourneyResult] carry the team. "You won!" is my team's win.
 * - [cast]: `target` null is a tap ([defaultTarget], Decision 9): an attack at the last opponent I cast at, else the shared
 *   bot rule's choice ([TourneyTargets.botTarget], `ArenaBot.target`), never a knocked-out one; an `ally` card at the
 *   partner (Revive only a knocked-out one); a self or allyOrSelf card at me. No target: nothing is sent and the feedback is
 *   "not now" (Refused(NO_TARGET)). [canTarget] is the drop-target rule. In 1v1 every card goes at the other slot, as before.
 * - Every hero's aim is kept ([aims]); [incomingCard] is an opponent's aim at me.
 * - `TourneyAssist` → [assistLines] (and my own feedback when I cast it or it landed on me); a hit a Guard Ally took carries
 *   `aimed`. Spectators get both in `feed.hits`.
 * - `--ez autoPlay true` in 2v2: [autoPickTeam] (the shared bot with the 2v2 numbers) casts at [TourneyTargets.botTarget].
 */
class TourneyMatchClientCore(
    private val send: (Envelope, Boolean) -> Unit,
    private val now: () -> Long,
    private val log: (String) -> Unit,
    private val protocolVersion: Int,
) {
    var step: TourneyMatchStep = TourneyMatchStep.Connecting; private set
    var tournamentId: String? = null; private set
    var matchId: String? = null; private set
    /** My seat, from the welcome or the match's seats. */
    var mySlot: Int? = null; private set
    var seats: List<TourneySeat> = emptyList(); private set
    /** `TourneyMatch.stage_id` ("" until the first one). */
    var stageId: String = ""; private set
    /** Every hero by slot, from the last `TourneyState`; my own carries my hand and power. */
    var heroes: Map<Int, TourneyHeroSnapshot> = emptyMap(); private set
    /** When the last `TourneyState` of my match arrived ([now]); null before the first one of a duel. Task 6b round 2. */
    var stateAtMs: Long? = null; private set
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
    /** The result on screen came from the document ([documentResult]) and no FINISHED has matched it yet. */
    private var resultFromDocument = false
    /** FINISHED has been on screen [RESULT_MS]: the shell stops and the ladder shows. */
    var resultDone: Boolean = false; private set
    /** Phase 5: in watch mode ([watch]), until [start] or [stop]. */
    var isWatching: Boolean = false; private set
    /**
     * Phase 5: the watched match as the watch screen shows it (the host's booth feed's shape); null until the host says
     * which match (or while connecting / full).
     */
    var feed: TourneyWatchFeed? = null; private set
    /** Booth ping (Task 2): in link mode ([link]), until [start], [watch] or [stop]. */
    var isLinking: Boolean = false; private set
    /** Booth ping: when a refused link may say hello again ([linkDue]); null unless [TourneyMatchStep.LinkRefused]. */
    var linkRetryAtMs: Long? = null; private set

    /** `--ez autoPlay true`: the card to cast now (my hero, the opponent's glowing weakness or null), or null to wait (1v1). */
    var autoPick: ((TourneyHeroSnapshot, String?) -> Int?)? = null
    /**
     * Phase 7, `--ez autoPlay true` in 2v2: the card to cast now from every hero (by slot) and my slot (the shared [ArenaBot]'s
     * room-view pick with the 2v2 numbers), or null to wait. Cast at [TourneyTargets.botTarget].
     */
    var autoPickTeam: ((Map<Int, TourneyHeroSnapshot>, Int) -> Int?)? = null
    /** Phase 7: the shared target rules for 2v2 taps and auto-play (null: a 2v2 tap has no target). */
    var targets: TourneyTargets? = null
    /** Phase 7: every hero's aim by slot, from the last `TourneyState`. */
    var aims: Map<Int, TourneyHeroAim> = emptyMap(); private set
    /** Phase 7: the match's partner cards (`TourneyAssist`), newest first, at most [TourneyWatchFeed.MAX_HITS]. */
    var assistLines: List<TourneyWatchHit> = emptyList(); private set
    /**
     * Every hit, poison tick and assist of the match (mine, my partner's, the opponents', and the ones I'm not part of), numbered
     * with the same seq as [lastHitTaken] / [lastResult] (the watch mode's own seq while watching), newest last, at most
     * [FX_HIT_CAP]. For the effects; cleared where [lastHitTaken] is. Swift twin: `fxHits`, `fxHitCap`.
     */
    val fxHits: List<TourneyWatchHit> get() = fxHitList.toList()
    private val fxHitList = ArrayList<TourneyWatchHit>()
    /** Phase 7: the team the welcome gave (2v2; 0 in 1v1). */
    private var welcomeTeam = 0
    /** Phase 7: the opponent my last cast went at (a tap's attack goes there while it stands). */
    private var lastOpponent: Int? = null
    /** The slot my running aim points at ([endAim] clears it there). */
    private var aimTarget: Int? = null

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
        if (isLinking) say("my match $matchId is called while linked: fighter")
        isWatching = false
        isLinking = false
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
        isLinking = false
        say("watch $tournamentId")
        sayHello()
    }

    /**
     * Booth ping (Task 2, plan Decision 3): link mode, the registered phone's quiet link to the host while its Tournament
     * screen shows and no match or watch runs ([TourneyLinkGate]). Says `TourneyHello { watch: false }` on both topics (and
     * as every new stream's hello). `LINKED` → [TourneyMatchStep.Linked], and nothing more is sent (the hub's own Ping/Pong
     * keeps the stream alive). Any NONE (full or not, answered or pushed while linked) → [TourneyMatchStep.LinkRefused]:
     * the shell closes its hub and calls [link] again once [linkDue] ([LINK_RETRY_MS]; a FIGHTER or SPECTATOR welcome is a
     * refusal too, retried after [HELLO_RETRY_MS]). Already linking this tournament (and not refused):
     * nothing is said again. Nothing is shown: the step's new cases never reach the phone's screens.
     */
    fun link(tournamentId: String, playerId: ByteString, heroId: String, nowMs: Long) {
        if (isLinking && tournamentId == this.tournamentId && step != TourneyMatchStep.LinkRefused) return
        this.playerId = playerId; this.heroId = heroId; this.codeHash = ByteString.EMPTY; this.botMode = false
        this.tournamentId = tournamentId
        matchId = null
        isWatching = false
        resetMatch()
        isLinking = true
        say("link $tournamentId")
        lastHelloMs = nowMs
        val e = helloEnvelope
        send(e, false)
        send(e, true)
    }

    /** Booth ping: a refused link's wait ([LINK_RETRY_MS], or [HELLO_RETRY_MS] after a FIGHTER / SPECTATOR welcome) is up (the shell reopens its hub and calls [link]). */
    fun linkDue(nowMs: Long): Boolean {
        val at = linkRetryAtMs ?: return false
        return isLinking && step == TourneyMatchStep.LinkRefused && nowMs >= at
    }

    /** Everything goes (the shell closes its hub). */
    fun stop() {
        tournamentId = null
        matchId = null
        isWatching = false
        isLinking = false
        resetMatch()
    }

    private fun resetMatch() {
        step = TourneyMatchStep.Connecting
        mySlot = null
        seats = emptyList()
        stageId = ""
        heroes = emptyMap()
        stateAtMs = null
        aims = emptyMap()
        assistLines = emptyList()
        fxHitList.clear()
        welcomeTeam = 0
        lastOpponent = null
        aimTarget = null
        lastHitTaken = null
        lastResult = null
        incomingCard = 0
        countdownEndsAtMs = null
        liveEndsAtMs = null
        outcome = null
        results = TourneyResultMemory()
        resultAtMs = null
        resultFromDocument = false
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
        linkRetryAtMs = null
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
            if (step == TourneyMatchStep.Ready || step == TourneyMatchStep.Watching || step == TourneyMatchStep.Linked) {
                step = TourneyMatchStep.Connecting
            }
        }
    }

    // ---- Messages ----

    fun receive(envelope: Envelope, live: Boolean) {
        if (isLinking) {
            // Link mode: only the welcome counts; the host sends a linked phone nothing else.
            envelope.tourney_welcome?.let { lastHostMs = now(); linkWelcomed(it) }
            return
        }
        if (isWatching) {
            if (isForWatch(envelope, matchId)) lastHostMs = now()
            envelope.tourney_welcome?.let { watchWelcomed(it) }
            envelope.tourney_match?.let { watchMatched(it) }
            envelope.tourney_state?.let { watchStated(it) }
            envelope.tourney_hit?.let { watchHit(it) }
            envelope.tourney_assist?.let { watchAssist(it) }
            return
        }
        if (isForMyMatch(envelope, matchId)) lastHostMs = now()
        envelope.tourney_welcome?.let { welcomed(it) }
        envelope.tourney_match?.let { matched(it) }
        envelope.tourney_state?.let { stated(it) }
        envelope.tourney_hit?.let { hit(it) }
        envelope.tourney_cast_result?.let { castResult(it) }
        envelope.tourney_assist?.let { assisted(it) }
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
                step = TourneyMatchStep.Connecting
            }
            return
        }
        noneAtMs = null
        fighter = true
        ctrlSeenOpen = false // a new session: its link is judged afresh
        mySlot = w.slot
        welcomeTeam = w.team
        sendReady()
        if (step == TourneyMatchStep.Connecting) step = TourneyMatchStep.Ready
        say("welcome: fighter in slot ${w.slot}")
    }

    /** A countdown or live duel is on screen. */
    private val inDuel: Boolean get() = step is TourneyMatchStep.Countdown || step == TourneyMatchStep.Live

    /** The duel's screen state goes (its clock, heroes, aim and unanswered casts). */
    private fun leaveDuel() {
        countdownEndsAtMs = null
        liveEndsAtMs = null
        heroes = emptyMap()
        stateAtMs = null
        aims = emptyMap()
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
                step = TourneyMatchStep.Ready
            } else if (fighter && (step == TourneyMatchStep.Connecting || step == TourneyMatchStep.Replay)) {
                step = TourneyMatchStep.Ready
            }
            TourneyPhase.TOURNEY_PHASE_COUNTDOWN -> {
                if (step !is TourneyMatchStep.Countdown) {
                    // A fresh duel (also after a REPLAY): the last one's screen state goes.
                    heroes = emptyMap(); stateAtMs = null; lastHitTaken = null; lastResult = null; incomingCard = 0; outcome = null
                    resultAtMs = null; liveEndsAtMs = null; pending.clear(); aims = emptyMap(); assistLines = emptyList(); fxHitList.clear(); lastOpponent = null
                    resultFromDocument = false
                }
                countdownEndsAtMs = at + m.ms_left.toUInt().toLong()
                step = TourneyMatchStep.Countdown(secondsUp(m.ms_left.toUInt().toLong()))
            }
            TourneyPhase.TOURNEY_PHASE_LIVE -> {
                liveEndsAtMs = at + m.ms_left.toUInt().toLong()
                countdownEndsAtMs = null
                if (step != TourneyMatchStep.Live) say("live $id")
                step = TourneyMatchStep.Live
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
                val r = TourneyResult(winnerTeam(o, twoVTwo), forfeit = o.end == TourneyEnd.TOURNEY_END_FORFEIT)
                val before = results.shown
                if (before == r && resultDone) return
                results = results.streamed(r)
                // Final review: the same result again (FINISHED after the document's result, or a repeat) keeps the
                // result's clock, so it leaves the screen RESULT_MS after it first showed (guide 03: "A late FINISHED
                // changes nothing on screen").
                if (before != r || resultAtMs == null) resultAtMs = at
                resultDone = false
                val won = myTeam?.let { it == r.winnerTeam } ?: false
                if (before == null) say("finished $id: ${words(won, r.forfeit)}")
                else if (before != r) say("finished $id corrected by a later FINISHED: ${words(won, r.forfeit)}")
                else if (resultFromDocument) say("finished $id: FINISHED arrived after the document")
                resultFromDocument = false
                step = TourneyMatchStep.Finished(won, r.forfeit)
            }
            TourneyPhase.TOURNEY_PHASE_REPLAY -> {
                outcome = m.outcome
                resultAtMs = at
                if (step != TourneyMatchStep.Replay) say("replay $id")
                step = TourneyMatchStep.Replay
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
        if (step == TourneyMatchStep.Connecting && fighter && lastPhase == TourneyPhase.TOURNEY_PHASE_LIVE) {
            say("the host is back in $id: live")
            step = TourneyMatchStep.Live
        }
        if (lastPhase == TourneyPhase.TOURNEY_PHASE_LIVE) liveEndsAtMs = at + s.ms_left.toUInt().toLong()
        heroes = s.heroes.associate { h ->
            val mine = h.slot == mySlot
            h.slot to TourneyHeroSnapshot(
                hp = h.hp, maxHp = h.max_hp, powerMilli = if (mine) s.power_milli else 0, hand = if (mine) s.hand else emptyList(),
                weakness = h.weakness, glowing = h.glowing, knockedOut = h.knocked_out, shielded = h.shielded,
                reflecting = h.reflecting, poisoned = h.poisoned, marked = h.marked, guarded = h.guarded, effects = h.effects,
                blockedCards = if (mine) s.blocked_cards else emptyList(),
            )
        }
        stateAtMs = at
        aims = aimsOf(s.aims)
        // 1v1: any aim not mine (as before); 2v2: an opponent's aim at me.
        val theirs = if (twoVTwo) s.aims.firstOrNull { mySlot != null && teamOf(it.slot) != myTeam && it.target_slot == mySlot }
            else s.aims.firstOrNull { it.slot != mySlot }
        if (theirs != null) {
            incomingCard = theirs.card_id
            incomingAtMs = at
        } else if (incomingCard != 0) {
            incomingCard = 0
        }
    }

    private fun hit(h: TourneyHit) {
        val caster = h.caster_slot
        val target = h.target_slot
        val aimed = h.aimed_slot
        val fxSeq = takeSeq()
        appendFx(TourneyWatchHit(fxSeq.toInt(), WatchHit(
            caster = caster, target = target, card = h.card_id, damage = h.damage, weakness = h.weakness, blocked = h.blocked,
            reflected = h.reflected, knockedOut = h.knocked_out, poison = h.poison, selfCast = !h.poison && caster == target,
            aimed = aimed,
        )))
        val me = mySlot ?: return
        val kind = when {
            h.poison -> if (target == me) TourneyClientFeedback.Kind.HitTaken else return
            caster == me && target == me -> TourneyClientFeedback.Kind.SelfCast
            target == me -> TourneyClientFeedback.Kind.HitTaken
            caster == me -> TourneyClientFeedback.Kind.MyHit
            aimed == me -> TourneyClientFeedback.Kind.Guarded // phase 7: my partner's Guard Ally took it for me
            else -> return
        }
        val f = TourneyClientFeedback(fxSeq, kind, h.card_id, h.damage, h.weakness, h.blocked, h.reflected, h.knocked_out, h.poison,
            caster = caster, target = target, aimed = aimed)
        if (kind == TourneyClientFeedback.Kind.HitTaken) lastHitTaken = f else lastResult = f
    }

    /** Phase 7: a partner card in my match. Every one is a line ([assistLines]); mine, or one onto me, is my feedback too. */
    private fun assisted(a: TourneyAssist) {
        val w = assistOf(a)
        val seq = takeSeq()
        appendFx(TourneyWatchHit.of(seq.toInt(), w))
        val me = mySlot ?: return
        assistLines = (listOf(TourneyWatchHit.of(seq.toInt(), w)) + assistLines).take(TourneyWatchFeed.MAX_HITS)
        if (w.caster != me && w.target != me) return
        lastResult = TourneyClientFeedback(seq, TourneyClientFeedback.Kind.Assist(w), w.card, caster = w.caster, target = w.target)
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

    private fun appendFx(h: TourneyWatchHit) {
        fxHitList.add(h)
        if (fxHitList.size > FX_HIT_CAP) fxHitList.subList(0, fxHitList.size - FX_HIT_CAP).clear()
    }

    private fun takeSeq(): Long = nextSeq++

    /**
     * Task 8 Bug 3: the tournament document says my running match [matchId] was played and [winnerTeam] won ([forfeit]:
     * `how: "forfeit"`, phase 6), and no result is on screen yet (FINISHED is still in flight, or never comes): the result
     * shows from the document, for [RESULT_MS] like FINISHED's, then the ladder. A late FINISHED then keeps the same result
     * on screen.
     * Phase 6 (Decision 7): it is called on every document change, so a document whose result differs from the one shown
     * (a booth correction, or a forfeit whose FINISHED never came) shows again and is logged, even once the first result
     * has left the screen ([resultDone]), unless a later FINISHED already replaced that result (a lagging document,
     * [TourneyResultMemory.corrects]). Nothing changes for another match, with no seat (never welcomed), or while
     * watching. Swift twin: the same.
     */
    fun documentResult(matchId: String, winnerTeam: Int, forfeit: Boolean = false) {
        val me = myTeam
        if (isWatching || matchId != this.matchId || me == null) return
        val r = TourneyResult(winnerTeam, forfeit)
        results = results.afterDocument(r)
        if (!results.corrects(r)) return
        val won = me == winnerTeam
        say(if (results.shown == null) "finished $matchId from the document (before FINISHED): ${words(won, forfeit)}"
            else "finished $matchId corrected from the document: ${words(won, forfeit)}")
        show(r, won)
        resultFromDocument = true
    }

    /**
     * Phase 6: the result of my last match changed in the document after this client had stopped
     * ([TourneyMatchGate.correction]): the shell shows it again for [RESULT_MS], with no hub (nothing is sent), then the
     * ladder. It never says hello or sends anything: the match is over, and the shell opens no hub for it.
     * Phase 7: [myTeam] is my team in that match (null: [mySlot], the 1v1 side).
     */
    fun showCorrected(tournamentId: String, matchId: String, mySlot: Int, results: TourneyResultMemory, result: TourneyResult,
                      myTeam: Int? = null) {
        isWatching = false
        this.tournamentId = tournamentId
        this.matchId = matchId
        resetMatch()
        this.mySlot = mySlot
        this.results = results
        val won = (myTeam ?: mySlot) == result.winnerTeam
        say("finished $matchId corrected from the document after its result was shown: ${words(won, result.forfeit)}")
        show(result, won)
    }

    private fun show(r: TourneyResult, won: Boolean) {
        results = results.copy(shown = r)
        leaveDuel()
        lastPhase = TourneyPhase.TOURNEY_PHASE_FINISHED
        resultAtMs = now()
        resultDone = false
        step = TourneyMatchStep.Finished(won, r.forfeit)
    }

    // ---- Casting and aiming ----

    /** The other seat (1v1). Phase 7, 2v2: the first opponent ([opponents]). */
    val opponentSlot: Int? get() {
        val me = mySlot ?: return null
        if (twoVTwo) return opponents.firstOrNull()
        return seats.map { it.slot }.firstOrNull { it != me } ?: if (me == 0) 1 else 0
    }

    val me: TourneyHeroSnapshot? get() = mySlot?.let { heroes[it] }

    /**
     * Task 6b round 2: my power now, for the gauge between the host's States: the last State's power plus the refill since
     * it arrived ([DuelPower], the room's [refillPerSecond] and [maxPower]), while I fight a live duel. Null otherwise
     * (watching, the countdown, the result, before the first State): the gauge then shows the State's number. The host's
     * next State corrects it; casts and affordability still go by the State's power.
     */
    fun myPowerMilliAt(nowMs: Long, refillPerSecond: Int, maxPower: Int): Int? {
        if (!fighter || step != TourneyMatchStep.Live) return null
        val mine = me ?: return null
        val at = stateAtMs ?: return null
        return DuelPower.milliAt(mine.powerMilli, at, nowMs, refillPerSecond, maxPower)
    }
    val opponent: TourneyHeroSnapshot? get() = opponentSlot?.let { heroes[it] }

    // ---- Teams (phase 7) ----

    /** A four-hero match: four seats, or (before they arrive) a welcome to slot 2 or 3. */
    val twoVTwo: Boolean get() = seats.size == 4 || (mySlot ?: 0) >= 2

    /**
     * A slot's team (Decision 1): the seat's `team` in 2v2 (slot / 2 before the seats arrive; my own from the welcome), the
     * slot itself in 1v1 (team = side = slot).
     */
    fun teamOf(slot: Int): Int {
        if (!twoVTwo) return slot
        seats.firstOrNull { it.slot == slot }?.let { return it.team }
        return if (slot == mySlot) welcomeTeam else slot / 2
    }

    /** My team (null while I have no seat, and while watching). */
    val myTeam: Int? get() = mySlot?.let(::teamOf)

    /** My partner's slot in 2v2 (the other slot of my team), null in 1v1. */
    val partnerSlot: Int? get() {
        if (!twoVTwo) return null
        val me = mySlot ?: return null
        val team = teamOf(me)
        return allSlots.firstOrNull { it != me && teamOf(it) == team }
    }

    /** The other team's slots in slot order (standing or not); in 1v1 the other slot. Empty while watching. */
    val opponents: List<Int> get() {
        val me = mySlot ?: return emptyList()
        if (!twoVTwo) return listOfNotNull(opponentSlot)
        val team = teamOf(me)
        return allSlots.filter { teamOf(it) != team }
    }

    private val allSlots: List<Int> get() = if (seats.size == 4) seats.map { it.slot }.sorted() else listOf(0, 1, 2, 3)

    /** A hero's last state says knocked out (unknown: standing). */
    private fun down(slot: Int): Boolean = heroes[slot]?.knockedOut == true

    /** Decision 9: where a tap sends [card] (see the class comment). 1v1: the other slot, for every card (as before). */
    fun defaultTarget(card: Int): Int? {
        val me = mySlot ?: return null
        if (!twoVTwo) return opponentSlot
        return when (targets?.cardAim(card)) {
            TapAim.OPPONENT -> {
                val standing = opponents.filter { !down(it) }
                lastOpponent?.takeIf { it in standing }
                    ?: targets?.botTarget(heroes, me, card)?.takeIf { it in standing }
                    ?: standing.firstOrNull()
            }
            TapAim.PARTNER -> partnerSlot?.takeIf { !down(it) }
            TapAim.REVIVE -> partnerSlot?.takeIf { down(it) }
            TapAim.ME, TapAim.ME_OR_PARTNER -> me
            null -> null
        }
    }

    /**
     * Decision 9's drop targets: an attack onto a standing opponent; an `ally` card onto a standing partner (Revive only a
     * knocked-out one); a self card onto me; an allyOrSelf card onto me or a standing partner. 1v1: the other slot only.
     */
    fun canTarget(card: Int, slot: Int): Boolean {
        val me = mySlot ?: return false
        if (!twoVTwo) return slot == opponentSlot
        val partner = partnerSlot
        return when (targets?.cardAim(card)) {
            TapAim.OPPONENT -> slot in opponents && !down(slot)
            TapAim.PARTNER -> slot == partner && !down(slot)
            TapAim.REVIVE -> slot == partner && down(slot)
            TapAim.ME -> slot == me
            TapAim.ME_OR_PARTNER -> slot == me || (slot == partner && !down(slot))
            null -> false
        }
    }

    /**
     * Sends the cast at [target] (null: a tap, [defaultTarget]); false (nothing sent) unless the last `TourneyMatch` said
     * LIVE, or with no target (then the feedback says "not now"). Task 6: in 2v2 a [target] that [canTarget] refuses (a drop
     * on the wrong hero) is refused the same way, nothing sent (Review Focus 1); 1v1 is unchanged.
     */
    fun cast(card: Int, target: Int? = null): Boolean {
        if (isWatching || lastPhase != TourneyPhase.TOURNEY_PHASE_LIVE || step != TourneyMatchStep.Live || mySlot == null || card <= 0) return false
        val to = (target?.takeIf { !twoVTwo || canTarget(card, it) } ?: if (target == null) defaultTarget(card) else null) ?: run {
            lastResult = TourneyClientFeedback(takeSeq(), TourneyClientFeedback.Kind.Refused(CastStatus.NO_TARGET), card)
            return false
        }
        if (twoVTwo && to in opponents) lastOpponent = to
        val id = nextCastId++
        pending[id] = card
        if (pending.size > 64) pending.keys.minOrNull()?.let { pending.remove(it) }
        send(Envelope(tourney_cast = TourneyCast(cast_id = id, card_id = card, target_slot = to)), false)
        return true
    }

    /** A card dragged at the opponent a tap would aim at ([defaultTarget]); [progress] 0…1. */
    fun aim(card: Int, progress: Float) = aim(card, null, progress)

    /** A card dragged at [target] (null: where a tap would send it); [progress] 0…1. At most every [AIM_EVERY_MS], live only. */
    fun aim(card: Int, target: Int?, progress: Float) {
        if (isWatching || step != TourneyMatchStep.Live) return
        val to = target ?: defaultTarget(card) ?: return
        val at = now()
        lastAimMs?.let { if (at - it < AIM_EVERY_MS) return }
        lastAimMs = at
        aimTarget = to
        sendAim(card, to, progress)
    }

    fun endAim() {
        val target = aimTarget ?: opponentSlot
        if (isWatching || step != TourneyMatchStep.Live || target == null) return
        lastAimMs = null
        aimTarget = null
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
        if (isLinking) return // quiet: a refused link is retried by the shell ([linkDue])
        if (isWatching) { watchTick(at); return }
        val s = step
        val end = countdownEndsAtMs
        if (s is TourneyMatchStep.Countdown && end != null) {
            val left = secondsUp(maxOf(0L, end - at))
            if (left != s.secondsLeft && left > 0) step = TourneyMatchStep.Countdown(left)
        }
        // The host vanished mid-duel (nothing for HOST_SILENCE_MS: a live duel gets TourneyState at 10 Hz, a countdown
        // a TourneyMatch every second): back to connecting, so the screen isn't held on a dead duel (back works again)
        // while the hub keeps retrying; the host's next Welcome or Match restores the step as usual.
        if (inDuel && at - lastHostMs >= HOST_SILENCE_MS) {
            say("no message from the host for ${HOST_SILENCE_MS / 1000} s in $matchId: connecting")
            step = TourneyMatchStep.Connecting
            countdownEndsAtMs = null
        }
        val since = resultAtMs
        if (since != null && at - since >= RESULT_MS) {
            when (step) {
                is TourneyMatchStep.Finished -> if (!resultDone) resultDone = true
                TourneyMatchStep.Replay -> { step = if (fighter) TourneyMatchStep.Ready else TourneyMatchStep.Connecting; resultAtMs = null }
                else -> Unit
            }
        }
        if (step == TourneyMatchStep.Connecting && noneAtMs != null && at - lastHelloMs >= HELLO_RETRY_MS) sayHello()
        val mine = me
        val due = step == TourneyMatchStep.Live && (lastAutoMs?.let { at - it >= AUTO_CAST_MS } ?: true) && mine != null && !mine.knockedOut
        val teamPick = autoPickTeam
        val slot = mySlot
        if (due && twoVTwo && teamPick != null && slot != null && mine != null) {
            // Phase 7: the shared bot's room-view pick, cast where its own rule aims.
            teamPick(heroes + (slot to mine.forBot()), slot)?.let { card ->
                val to = targets?.botTarget(heroes, slot, card) ?: defaultTarget(card) ?: return@let
                lastAutoMs = at
                aim(card, to, 1f)
                cast(card, to)
                endAim()
            }
        } else if (due && !twoVTwo && mine != null) {
            val pick = autoPick ?: return
            val glow = opponent?.let { if (it.glowing) it.weakness else null }
            pick(mine.forBot(), glow)?.let { card ->
                lastAutoMs = at
                aim(card, 1f)
                cast(card)
                endAim()
            }
        }
    }

    /** FINISHED or REPLAY is on screen. */
    val showingResult: Boolean get() = when (step) {
        is TourneyMatchStep.Finished -> !resultDone
        TourneyMatchStep.Replay -> true
        else -> false
    }

    // ---- Watching (phase 5) ----

    private fun watchWelcomed(w: TourneyWelcome) {
        when (w.role) {
            TourneyRole.TOURNEY_ROLE_SPECTATOR -> {
                if (step != TourneyMatchStep.Watching) say("welcome: watching ${w.match_id.ifEmpty { "(no match on)" }}")
                spectatorWelcomed = true
                watchRetryEveryMs = null
                ctrlSeenOpen = false // a new session: its link is judged afresh
                step = TourneyMatchStep.Watching
                if (w.match_id.isEmpty()) {
                    // No match is on: the waiting line (a result on screen keeps its time).
                    if (!watchShowsResult) waitFeed("")
                } else if (w.match_id != feed?.matchId && !resultTimeLeft) {
                    // Its TourneyMatch follows and builds the feed (held while a result is on screen: [heldCall]).
                    feed = null
                    aims = emptyMap()
                    matchId = w.match_id
                }
            }
            TourneyRole.TOURNEY_ROLE_NONE -> {
                if (w.full) {
                    if (step != TourneyMatchStep.WatchFull) say("welcome: watching is full; hello again in ${WATCH_RETRY_MS / 1000} s")
                    step = TourneyMatchStep.WatchFull
                    watchRetryEveryMs = WATCH_RETRY_MS
                } else {
                    if (step != TourneyMatchStep.Connecting) say("welcome: may not watch now; hello again in ${HELLO_RETRY_MS / 1000} s")
                    step = TourneyMatchStep.Connecting
                    watchRetryEveryMs = HELLO_RETRY_MS
                }
                spectatorWelcomed = false
                feed = null
                aims = emptyMap()
                countdownEndsAtMs = null
                liveEndsAtMs = null
                resultAtMs = null
                heldCall = null
            }
            TourneyRole.TOURNEY_ROLE_FIGHTER -> say("welcome: FIGHTER in ${w.match_id} while watching: ignored")
            TourneyRole.TOURNEY_ROLE_LINKED -> say("welcome: LINKED while watching: ignored") // link mode answers it ([linkWelcomed])
        }
    }

    /** The host is back after a silence (its stream stayed open): watching again. */
    private fun watchResumed() {
        if (step != TourneyMatchStep.Connecting) return
        say("the host is back: watching")
        step = TourneyMatchStep.Watching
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
            aims = emptyMap() // Task 6: no stale aim line on the new match's heroes
            fxHitList.clear()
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
                val r = m.outcome?.let { TourneyResult(winnerTeam(it, twoVTwo), forfeit = it.end == TourneyEnd.TOURNEY_END_FORFEIT) }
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
                val phase = TourneyWatchPhase.Finished(r.winnerTeam)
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
                guarded = h.guarded, effects = h.effects,
            )
        }
        aims = aimsOf(s.aims)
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
            selfCast = !h.poison && h.caster_slot == h.target_slot, aimed = h.aimed_slot,
        ))
        appendFx(hit)
        feed = f.copy(hits = (listOf(hit) + f.hits).take(TourneyWatchFeed.MAX_HITS))
    }

    /** Phase 7: a partner card of the watched match, among its hits. */
    private fun watchAssist(a: TourneyAssist) {
        val f = feed
        if (!spectatorWelcomed || f == null) return
        watchHitSeq += 1
        val w = TourneyWatchHit.of(watchHitSeq, assistOf(a))
        appendFx(w)
        feed = f.copy(hits = (listOf(w) + f.hits).take(TourneyWatchFeed.MAX_HITS))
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
        aims = emptyMap()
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
        if (step == TourneyMatchStep.Watching && now != null && duelOn && at - lastHostMs >= HOST_SILENCE_MS) {
            say("no message from the host for ${HOST_SILENCE_MS / 1000} s while watching ${now.matchId}: connecting")
            step = TourneyMatchStep.Connecting
            watchRetryEveryMs = HELLO_RETRY_MS
            sayHello()
        } else if (step == TourneyMatchStep.Watching && !duelOn && at - lastHostMs >= WATCH_IDLE_HELLO_MS && at - lastHelloMs >= WATCH_IDLE_HELLO_MS) {
            // No duel on, so the host is quiet: a hello checks that it still lists this phone (it answers with the welcome).
            say("no message from the host for ${WATCH_IDLE_HELLO_MS / 1000} s while watching ${now?.matchId ?: ""} (no duel on): hello again")
            sayHello()
        }
        val every = watchRetryEveryMs
        if (step != TourneyMatchStep.Watching && every != null && at - lastHelloMs >= every) sayHello()
    }

    // ---- Link mode (booth ping, Task 2) ----

    private fun linkWelcomed(w: TourneyWelcome) {
        when (w.role) {
            TourneyRole.TOURNEY_ROLE_LINKED -> {
                if (step != TourneyMatchStep.Linked) say("welcome: linked to ${tournamentId ?: "?"}")
                ctrlSeenOpen = false // a new session: its link is judged afresh
                linkRetryAtMs = null
                step = TourneyMatchStep.Linked
            }
            TourneyRole.TOURNEY_ROLE_NONE -> {
                // Refused (the idle cap, the host on Bluetooth only, or not an entrant), also unasked while linked.
                if (step == TourneyMatchStep.LinkRefused) return
                linkRetryAtMs = now() + LINK_RETRY_MS
                say("welcome: link refused${if (w.full) " (full)" else ""}; hello again in ${LINK_RETRY_MS / 1000} s")
                step = TourneyMatchStep.LinkRefused
            }
            else -> {
                // FIGHTER or SPECTATOR (final review M2): the host still seats me, e.g. my last match's `played` write
                // hasn't landed. A refusal with a short retry, so the link comes back once the host lists me as linked.
                if (step == TourneyMatchStep.LinkRefused) return
                linkRetryAtMs = now() + HELLO_RETRY_MS
                say("welcome: role ${w.role} while linking: hello again in ${HELLO_RETRY_MS / 1000} s")
                step = TourneyMatchStep.LinkRefused
            }
        }
    }

    private fun say(text: String) = log("tourney match (phone): $text")

    companion object {
        /** The hits [fxHits] keeps. */
        const val FX_HIT_CAP = 32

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
        /** Booth ping (Task 2): a refused link (NONE, full or not) says hello again this long after (the shell reopens the hub). */
        const val LINK_RETRY_MS = 30_000L

        private fun waiting(matchId: String) = TourneyWatchFeed(matchId, TourneyWatchPhase.Waiting, 0, emptyMap(), emptyList())

        /**
         * The host's tournament messages restart the silence clock in watch mode: any match's `TourneyMatch` (the next
         * match's CALLED comes to spectators), the watched match's State, and the welcome and hits (sent to this phone only).
         */
        internal fun isForWatch(envelope: Envelope, matchId: String?): Boolean = when {
            envelope.tourney_welcome != null || envelope.tourney_hit != null || envelope.tourney_match != null ||
                envelope.tourney_assist != null -> true
            envelope.tourney_state != null -> envelope.tourney_state?.match_id == matchId
            else -> false
        }

        private fun secondsUp(ms: Long): Int = ((ms + 999) / 1000).toInt()

        /** Phase 7: the winning team of an outcome: `winner_team` in 2v2, `winner_slot` in 1v1 (team = side = slot). Swift twin: the same. */
        fun winnerTeam(o: TourneyOutcome, twoVTwo: Boolean): Int = if (twoVTwo) o.winner_team else o.winner_slot

        internal fun assistOf(a: TourneyAssist) = WatchAssist(
            caster = a.caster_slot, target = a.target_slot, card = a.card_id, healed = a.healed, power = a.power,
            revived = a.revived, shielded = a.shielded, guarded = a.guarded,
        )

        internal fun aimsOf(lines: List<TourneyAimLine>): Map<Int, TourneyHeroAim> {
            val out = LinkedHashMap<Int, TourneyHeroAim>()
            for (a in lines) if (a.slot !in out) out[a.slot] = TourneyHeroAim(a.card_id, a.target_slot, a.progress)
            return out
        }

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
            envelope.tourney_welcome != null || envelope.tourney_hit != null || envelope.tourney_cast_result != null ||
                envelope.tourney_assist != null -> true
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
        /** Phase 7: my team in it (null: [mySlot], the 1v1 side), so a corrected 2v2 result is read by team. */
        val myTeam: Int? = null,
    ) {
        /** My team in the shown match (the 1v1 side is my slot). */
        val team: Int? get() = myTeam ?: mySlot
    }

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
 * Booth ping (Task 2, plan Decision 3): whether a registered phone keeps its quiet tournament link to the host
 * ([TourneyMatchClientCore.link]). Swift twin: RRFormat `TourneyLinkGate`, the same rule.
 * - START: the Tournament screen shows, this phone is an entrant (an accepted entry of the open registration, or in the
 *   frozen bracket), there is a tournament id, no match or watch runs, and it is not linked yet.
 * - STOP: linked (in link mode, refused or not) and any of those turned false. A running match or watch is never STOP: it
 *   takes the hub over ([TourneyMatchClientCore.start] / [TourneyMatchClientCore.watch] from link mode).
 * - otherwise NONE.
 *
 * The `linked` input means "in link mode, refused or not" ([TourneyMatchClientCore.isLinking]), so leaving the screen
 * while refused still stops. Link mode is never "running": the shells never show YOU'RE UP or the watch card for it.
 */
object TourneyLinkGate {
    enum class Action { NONE, START, STOP }

    fun decide(screenActive: Boolean, entrant: Boolean, tournamentId: String?, matchOrWatchRunning: Boolean, linked: Boolean): Action {
        if (matchOrWatchRunning) return Action.NONE
        val wanted = screenActive && entrant && tournamentId != null
        if (wanted) return if (linked) Action.NONE else Action.START
        return if (linked) Action.STOP else Action.NONE
    }

    /**
     * Task 4: the tournament the shell links to (the gate's `tournamentId`; null: not an entrant of any). One of the
     * lobby's tournaments this phone is in (`mine`: a live entry of an open registration, or in the frozen bracket of a
     * running one), the selected one first, else the first listed (newest); never a done or cancelled one. [items]: (id,
     * mine, stage) as [TourneyPick.mineRunning]'s.
     */
    fun target(items: List<Triple<String, Boolean, TourneyStatus>>, selected: String?): String? {
        val open = items.filter { it.second && (it.third == TourneyStatus.REGISTRATION || it.third == TourneyStatus.RUNNING) }.map { it.first }
        if (selected != null && selected in open) return selected
        return open.firstOrNull()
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
