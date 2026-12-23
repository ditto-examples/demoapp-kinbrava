package com.ditto.runeraid.net

import android.os.SystemClock
import android.util.Log
import com.ditto.kotlin.Ditto
import com.ditto.runeraid.proto.Envelope
import com.ditto.runeraid.rules.ArenaBot
import com.ditto.runeraid.rules.ArenaHeroView
import com.ditto.runeraid.rules.ArenaRoomEnd
import com.ditto.runeraid.rules.ArenaRules
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.CastStatus
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.rules.NumberText
import com.ditto.runeraid.tournament.MatchSeat
import com.ditto.runeraid.tournament.Registration
import com.ditto.runeraid.tournament.TeamName
import com.ditto.runeraid.tournament.Watch
import com.ditto.runeraid.tournament.WatchHit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okio.ByteString.Companion.toByteString
import java.io.File

/**
 * The phone's side of a host-run PvP Tournament match (phase 4, 1v1): a thin shell over the pure
 * [TourneyMatchClientCore] (unit tested), which decides every message and step. This class adds the PLAYER [StreamHub]
 * to the host, a 100 ms ticker, the bot for `--ez autoPlay true`, and the duel screen's model ([DuelSource]), so the
 * Arena's duel screen draws the match. Twin of RRNet `TourneyMatchClient` (Swift).
 *
 * - The hub exists only while [TournamentClient] has this phone's match called or live (`ladder.up`, on the tournament
 *   screen) and is closed by [stop]. A player hub only connects (it never binds a topic), so it can't collide with another
 *   hub's binding; the Raid's [TableClient] hub is disconnected whenever the tournament screen shows (the screen is the
 *   Raid's while at a table), and an Arena match keeps the Arena screen ([MainMenu.screen]): one stream per (host, topic)
 *   from this process (SF-016).
 * - Every new stream says `TourneyHello` first (`helloProvider`), so a dropped stream that reconnects says hello again
 *   with the same player id and the host gives the same slot back.
 * - Without Ditto (it failed to start) the screen stays on the connecting line and the hub is tried again every 2 s.
 *
 * Threads: every public call, the message collector and the ticker run on the main thread (as [TournamentClient]); only
 * the hub's hello is read off it ([hello], volatile).
 *
 * Phase 5, watching (Decisions 2, 6, 7): [watch] runs the same hub in the core's watch mode ([watching]), and the duel
 * screen draws the watched match read-only ([DuelUi.spectating]): side A (slot 0) in the party card, side B as the
 * opponent, names and portraits from this phone's copy of the tournament document ([seatLookup]), matched by slot. [start]
 * (my match is called) switches the running hub to fighter mode with a new hello; [stop] (STOP WATCHING, Back) closes it,
 * and the host frees the spectator place once its peer snapshot drops the stream (up to `snapshotGraceMs`, 3 s, after a
 * welcome). Swift twin: the same in RRNet `TourneyMatchClient`.
 *
 * Phase 7, 2v2 (Task 5; Task 6 the duel screen: [DuelUi.teams], [canTarget], [castAt], [aimAt]): the core's team rules ([SharedTourneyTargets] with the 2v2
 * numbers), the 2v2 numbers for card costs and full HP ([balance] while the match is 2v2: `Balance.forTwoVTwo()`, as the
 * host's room) and auto-play (the shared [ArenaBot] with those numbers); a tap casts at the core's `defaultTarget`; assist
 * and guarded-hit lines and the team result come from the shared [Watch] text and [TeamName].
 *
 * Booth ping (plan 2026-12-04 Task 4): [link] runs the same hub in the core's quiet link mode ([linking]) while
 * [TournamentClient]'s [TourneyLinkGate] says so, so the iPad booth can draw this phone's ping. Link mode is never [running]
 * or [watching], and [view] stays the idle one: nothing on screen changes. After a refusal (`LinkRefused`) the hub closes,
 * and once `linkDue` (30 s) the ticker says hello again on a new hub. [start] and [watch] take the hub over from link mode;
 * [stop] ends it too. The core's clock and [link]'s `nowMs` are the same (`SystemClock.elapsedRealtime`). Swift twin: the
 * same in RRNet `TourneyMatchClient`.
 */
class TourneyMatchClient(
    private val scope: CoroutineScope,
    private val rttLogDir: File,
    private val fileBalance: Balance = Balance.default,
) : DuelSource {
    /** Phase 7: the 2v2 numbers ([Balance.forTwoVTwo], as `ArenaRoom` applies them with four heroes). */
    private val twoVTwoBalance: Balance by lazy { fileBalance.forTwoVTwo() }

    /** Card names and costs: the 2v2 numbers while the match is 2v2 (Divine Shield costs 4 there), else the file's. */
    override val balance: Balance get() = if (twoVTwo) twoVTwoBalance else fileBalance

    /** Phase 7: the match on screen is 2v2 (four seats in the document or on the wire, or my welcome's slot). */
    private val twoVTwo: Boolean get() = core.twoVTwo || seatInfo?.seats?.size == 4

    /** Where this phone's match stands ([TourneyMatchStep], android/core). */
    typealias Step = TourneyMatchStep
    /** What the tournament screen shows of the match ([TourneyMatchView], android/core). */
    typealias View = TourneyMatchView

    private val _view = MutableStateFlow(View())
    val view: StateFlow<View> = _view.asStateFlow()

    /** The match this phone is in (called, live or finished), or null, and its tournament. */
    val matchId: String? get() = core.matchId
    val tournamentId: String? get() = core.tournamentId
    private val _duel = MutableStateFlow(DuelUi())
    override val duel: StateFlow<DuelUi> = _duel.asStateFlow()
    private val _name = MutableStateFlow<String?>(null)
    override val playerNameState: StateFlow<String?> = _name.asStateFlow()

    /** The claim code hash for `TourneyHello.code_hash` (hex, logged only by the host), read on every [start]. */
    var codeHash: () -> String = { "" }
    /** `--ez autoPlay true` with `--es tourney …` (this launch): the fighter casts with the shared [ArenaBot], at most every 1.5 s. */
    @Volatile var autoPlay = false
    /** The duel's "Starting in {n}" (shared [Registration.phoneText]). */
    private val startingIn = Registration.phoneText.startingIn
    /**
     * The result has been on screen long enough (the match it showed, phase 6: with what was shown, so a later change in
     * the document is seen): the ladder shows again.
     */
    var onDone: ((TourneyMatchGate.Shown) -> Unit)? = null
    /** Phase 5: the watched match's seats from the document, by tournament and match id ([TournamentClient]). */
    var seatLookup: ((tournamentId: String, matchId: String) -> TourneyPhoneMatch?)? = null
    /** Phase 5: the watched feed's phase or the step changed (the tournament client checks whether the tournament is over). */
    var onWatchChange: (() -> Unit)? = null
    /** The fixed words (the watched row, "{name} wins!", the replay line). */
    private val text = Registration.phoneText

    val core = TourneyMatchClientCore(
        send = { e, live -> sendNow(e, live) }, now = { SystemClock.elapsedRealtime() },
        log = { Log.i(StreamHub.TAG, it) }, protocolVersion = StreamHub.PROTOCOL_VERSION,
    ).also { it.targets = SharedTourneyTargets(twoVTwoBalance) }

    var running = false; private set
    /** Phase 5: watching a tournament's matches ([watch]), until [start] or [stop]. */
    var watching = false; private set
    /** Booth ping: in link mode ([link]), refused or not, until [stopLink], [stop], [start] or [watch]. Never [running]. */
    var linking = false; private set
    /** The tournament the link is for (null when not linking). */
    var linkTournamentId: String? = null; private set
    /** The link's player and hero (a retry after a refusal says the same hello). */
    private var linkWho: Pair<ByteArray, String>? = null
    var hub: StreamHub? = null; private set
    var hostPeerKey: String? = null; private set
    /** The match's seats with names and portraits (from the document). */
    var seatInfo: TourneyPhoneMatch? = null
        set(value) { if (field != value) { field = value; publish() } }

    private var ditto: Ditto? = null
    /** The hub's hello, read on its connect loops (off the main thread). */
    @Volatile private var hello: Envelope = Envelope()
    private var consumer: Job? = null
    private var ticker: Job? = null
    private var bot: ArenaBot? = null
    /** Phase 7: the 2v2 auto-play bot for this match (the 2v2 numbers). */
    private var teamBot: ArenaBot? = null
    private var lastHubTryMs = 0L
    /** The match id [seatInfo] was looked up for while watching. */
    private var seatInfoFor: String? = null
    private var lastWatchPhase: TourneyWatchPhase? = null
    private var lastWatchStep: Step? = null

    private fun now() = SystemClock.elapsedRealtime()

    fun attach(ditto: Ditto) { this.ditto = ditto }

    // ---- Start and stop ----

    /**
     * This phone's match is called or live. The same match again changes nothing; a new match id says hello again; a new
     * host peer key (a relaunched host) reconnects. [playerId]: this install's player id bytes.
     */
    fun start(tournamentId: String, matchId: String, hostPeerKey: String, playerId: ByteArray, heroId: String) {
        val wasWatching = watching
        if (wasWatching) Log.i(StreamHub.TAG, "tourney match (phone): YOU'RE UP in $matchId while watching: fighter on the same hub")
        else if (!running) Log.i(StreamHub.TAG, "tourney match (phone): YOU'RE UP in $matchId: connecting to the host")
        watching = false
        endLinkMode()
        seatInfoFor = null
        lastWatchPhase = null
        lastWatchStep = null
        running = true
        if (wasWatching || matchId != core.matchId || tournamentId != core.tournamentId) {
            bot = if (autoPlay) ArenaBot(fileBalance) else null
            teamBot = if (autoPlay) ArenaBot(twoVTwoBalance) else null
        }
        core.autoPick = if (!autoPlay) null else { me, glow ->
            val hp = if (me.maxHp > 0) me.hp * 1000 / me.maxHp else 0
            bot?.pick(me.hand, me.powerMilli, hp, me.shielded, elementOf(glow))
        }
        // Phase 7: in 2v2 the shared bot's room-view pick with the 2v2 numbers (never the raw file).
        core.autoPickTeam = if (!autoPlay) null else { heroes, slot -> teamBot?.pickForPhone(SharedTourneyTargets.phoneHeroes(heroes), slot) }
        // Bots get no code (as Hello). The hash is "" while it is still being worked out; the next start has it.
        val hash = TourneyMatchClientCore.helloCodeHash(autoPlay, codeHash())
        core.start(tournamentId, matchId, playerId.toByteString(), heroId, hash, botMode = autoPlay)
        hello = core.helloEnvelope
        connect(hostPeerKey)
        publish()
    }

    /**
     * Phase 5, WATCH: watch [tournamentId]'s matches through its host, read-only. Called again for the same tournament it
     * changes nothing (a new host peer key reconnects). Ignored while this phone's own match runs.
     */
    fun watch(tournamentId: String, hostPeerKey: String, playerId: ByteArray, heroId: String) {
        if (running) return
        if (!watching || tournamentId != core.tournamentId) {
            Log.i(StreamHub.TAG, "tourney match (phone): WATCH $tournamentId: connecting to the host as a spectator")
            seatInfo = null
            seatInfoFor = null
            lastWatchPhase = null
            lastWatchStep = null
        }
        watching = true
        endLinkMode()
        // Bots get no code, watching too (M5; Swift does the same).
        val hash = TourneyMatchClientCore.helloCodeHash(autoPlay, codeHash())
        core.watch(tournamentId, playerId.toByteString(), heroId, hash)
        hello = core.helloEnvelope
        connect(hostPeerKey)
        publish()
    }

    /**
     * Booth ping: the quiet link to [tournamentId]'s host ([TourneyLinkGate] START; or again for another tournament or
     * host). Ignored while a match or watch runs. Nothing on screen changes.
     */
    fun link(tournamentId: String, hostPeerKey: String, playerId: ByteArray, heroId: String) {
        if (running || watching) return
        if (!linking || tournamentId != linkTournamentId) {
            Log.i(StreamHub.TAG, "tourney match (phone): link $tournamentId: connecting to the host for the booth's ping")
        }
        linking = true
        linkTournamentId = tournamentId
        linkWho = playerId to heroId
        core.link(tournamentId, playerId.toByteString(), heroId, now())
        hello = core.helloEnvelope
        connect(hostPeerKey)
    }

    /**
     * Booth ping: the link ends ([TourneyLinkGate] STOP: the screen went, the tournament ended or this phone is no entrant
     * any more). The hub closes; the host drops the link once its peer snapshot no longer lists the stream.
     */
    fun stopLink() {
        if (!linking) return
        Log.i(StreamHub.TAG, "tourney match (phone): link ${linkTournamentId ?: ""} ended")
        endLinkMode()
        core.stop()
        closeHub()
        publish()
    }

    private fun endLinkMode() {
        linking = false
        linkTournamentId = null
        linkWho = null
    }

    /** The hub and its consumer and ticker go. */
    private fun closeHub() {
        ticker?.cancel(); ticker = null
        consumer?.cancel(); consumer = null
        hub?.close(); hub = null
        hostPeerKey = null
    }

    /** The hub to the host (a new peer key reconnects) and the ticker. */
    private fun connect(hostPeerKey: String) {
        if (hostPeerKey != this.hostPeerKey) {
            this.hostPeerKey = hostPeerKey
            hub?.connect(hostPeerKey)
        }
        ensureHub()
        if (ticker == null) {
            ticker = scope.launch(Dispatchers.Main) {
                while (isActive) {
                    delay(100)
                    tick()
                }
            }
        }
    }

    /**
     * Phase 6 (Decision 7): the result of my last match changed in the document after this client stopped
     * ([TourneyMatchGate.correction]): it shows again on the match card for `RESULT_MS`, from the document, with no hub
     * (nothing is sent), then the ladder. [shown] is what was shown before; [seats] names the opponent.
     */
    fun showCorrected(shown: TourneyMatchGate.Shown, result: TourneyResult, seats: TourneyPhoneMatch?) {
        val mySlot = shown.mySlot ?: return
        if (running || watching) return
        stopLink() // the link's hub goes: the corrected result shows with none
        // Never a hub: hostPeerKey stays null, so the ticker's ensureHub has no host to open one to.
        hostPeerKey = null
        running = true
        seatInfo = seats
        core.showCorrected(shown.match.tournamentId, shown.match.matchId, mySlot, shown.results, result, myTeam = shown.myTeam)
        if (ticker == null) {
            ticker = scope.launch(Dispatchers.Main) {
                while (isActive) {
                    delay(100)
                    tick()
                }
            }
        }
        publish()
    }

    /**
     * The match is over and shown, the tournament was cancelled or is done, the tournament screen went away, or STOP
     * WATCHING / Back (the hub closes; the host frees the spectator place once its peer snapshot drops the stream, up to
     * `snapshotGraceMs` (3 s) after a fresh welcome).
     */
    fun stop() {
        if (!running && !watching) { stopLink(); return }
        Log.i(StreamHub.TAG, if (watching) "tourney match (phone): stopped watching ${core.tournamentId ?: ""}"
            else "tourney match (phone): stopped ${core.matchId ?: ""}")
        running = false
        watching = false
        endLinkMode()
        seatInfoFor = null
        lastWatchPhase = null
        lastWatchStep = null
        core.stop()
        closeHub()
        bot = null
        teamBot = null
        seatInfo = null
        publish()
    }

    /** FINISHED or REPLAY is on screen ([TournamentClient] keeps the match client while the ladder no longer says up). */
    val showingResult: Boolean get() = core.showingResult

    /** The match this client runs now ([TourneyMatchGate]). */
    val runningMatch: TourneyMatchGate.Match? get() {
        if (!running) return null
        val t = core.tournamentId ?: return null
        val m = core.matchId ?: return null
        return TourneyMatchGate.Match(t, m)
    }

    private fun ensureHub() {
        // A refused link waits for `linkDue` with no hub (the tick says hello again then).
        if (hub != null || !(running || watching || (linking && core.step != TourneyMatchStep.LinkRefused))) return
        val host = hostPeerKey ?: return
        lastHubTryMs = now()
        val ditto = ditto ?: run {
            Log.e(StreamHub.TAG, "tourney match (phone): Ditto isn't running; still connecting (tried again in 2 s)")
            return
        }
        val hub = StreamHub(ditto, HubRole.PLAYER, rttLogDir, scope)
        hub.helloProvider = { hello }
        this.hub = hub
        consumer = scope.launch(Dispatchers.Main) { hub.messages.collect { handle(it) } }
        hub.connect(host)
    }

    private fun handle(message: HubMessage) {
        if (message.peerKey != hostPeerKey) return
        core.receive(message.envelope, live = message.topic == StreamTopic.LIVE)
        publish()
    }

    private fun sendNow(envelope: Envelope, live: Boolean) {
        val hub = hub ?: return
        val host = hostPeerKey ?: return
        hub.send(envelope, host, if (live) StreamTopic.LIVE else StreamTopic.CTRL)
    }

    private fun tick() {
        if (!running && !watching && !linking) return
        if (linking) { linkTick(); return }
        if (hub == null && now() - lastHubTryMs >= 2_000) ensureHub()
        val hub = hub
        val host = hostPeerKey
        if (hub != null && host != null) {
            core.link(ctrlOpen = hub.state.value.peers.firstOrNull { it.peerKey == host }?.openTopics?.contains(StreamTopic.CTRL) == true)
        }
        core.tick()
        if (watching) {
            refreshWatchedSeats()
            publish()
            // A phase or step change (the host's silence drops the step) lets the tournament client decide again.
            val phase = core.feed?.phase
            if (phase != lastWatchPhase || core.step != lastWatchStep) {
                lastWatchPhase = phase
                lastWatchStep = core.step
                onWatchChange?.invoke()
            }
            return
        }
        if (core.resultDone) {
            val shown = runningMatch?.let { TourneyMatchGate.Shown(it, mySlot = core.mySlot, results = core.results, myTeam = core.myTeam) }
            stop()
            shown?.let { onDone?.invoke(it) }
            return
        }
        publish()
    }

    /**
     * Booth ping, link mode: refused (NONE, full or not) → the hub closes; 30 s later (`linkDue`) the same hello again on a
     * new hub. Otherwise the hub is kept open (tried again every 2 s without Ditto) and quiet. Swift twin: `linkTick`.
     */
    private fun linkTick() {
        val now = now()
        if (core.step == TourneyMatchStep.LinkRefused) {
            if (hub != null) {
                Log.i(StreamHub.TAG, "tourney match (phone): link ${linkTournamentId ?: ""} refused by the host; trying again in 30 s")
                consumer?.cancel(); consumer = null
                hub?.close(); hub = null
            }
            val tid = linkTournamentId ?: return
            val who = linkWho ?: return
            if (!core.linkDue(now)) return
            core.link(tid, who.first.toByteString(), who.second, now)
            hello = core.helloEnvelope
            ensureHub()
            return
        }
        if (hub == null && now - lastHubTryMs >= 2_000) ensureHub()
        val hub = hub
        val host = hostPeerKey
        if (hub != null && host != null) {
            core.link(ctrlOpen = hub.state.value.peers.firstOrNull { it.peerKey == host }?.openTopics?.contains(StreamTopic.CTRL) == true)
        }
    }

    /**
     * The watched match's names and portraits come from the document; looked up again while missing (the document can lag
     * the host's CALLED).
     */
    private fun refreshWatchedSeats() {
        val tid = core.tournamentId ?: return
        val mid = core.feed?.matchId?.takeIf { it.isNotEmpty() } ?: return
        if (mid == seatInfoFor && seatInfo != null) return
        val found = seatLookup?.invoke(tid, mid)
        if (found != seatInfo) seatInfo = found
        seatInfoFor = if (found == null) null else mid
    }

    // ---- DuelSource ----

    /** Watching: side A (slot 0) is the party card, side B (slot 1) the opponent. */
    private val mySeat: MatchSeat? get() = (if (watching) 0 else core.mySlot)?.let(::seat)
    private val theirSeat: MatchSeat? get() = (if (watching) 1 else core.opponentSlot)?.let(::seat)
    private fun seat(slot: Int): MatchSeat? = seatInfo?.seats?.firstOrNull { it.slot == slot }

    /** The screen's state from the core: published after every message, tick and cast (equal values are dropped). */
    private fun publish() {
        val step = core.step
        // Link mode is never on screen: the idle view (Task 4 ruling 1).
        _view.value = if (linking) View() else View(running, step, watching, if (watching) core.feed?.phase else null, resultLine())
        _name.value = mySeat?.name
        if (watching) { _duel.value = watchedDuel(); return }
        _duel.value = DuelUi(
            live = step == TourneyMatchStep.Live,
            countdownUntilMs = if (step is TourneyMatchStep.Countdown) core.countdownEndsAtMs else null,
            countdownLine = startingIn,
            me = meView(),
            opponent = opponentView(),
            lastHitTaken = core.lastHitTaken?.let(::feedback),
            lastResult = core.lastResult?.let(::feedback),
            liveEndsAtMs = core.liveEndsAtMs,
            stage = ArenaStage.forOverride(core.stageId) ?: ArenaStage.forSeed(0),
            teams = teams(),
            mySlot = core.mySlot,
            opponentSlot = core.opponentSlot,
            fxRevision = fxRevision(),
        )
    }

    /** Final review M3: the newest hit's seq ([DuelUi.fxRevision]): a hit alone is a new value of [duel]. */
    private fun fxRevision(): Long = core.fxHits.lastOrNull()?.seq?.toLong() ?: 0L

    /** Task 7: the core's hits and partner cards for the effects (fighting and watching). */
    override val fxHits: List<TourneyWatchHit> get() = core.fxHits

    /** Task 7 fix 1: the core's last feedback on my cast (a NO_POWER refusal is the effects' NO POWER). */
    override val castFeedback: TourneyClientFeedback? get() = core.lastResult

    // ---- Phase 7: the 2v2 duel (Task 6) ----

    /**
     * The four heroes, the team names and every aim, while the match on screen is 2v2 (null in 1v1). Fighting: the other team
     * on top (slot order), then my partner and me. Watching: side B on top, side A below (slot order). Swift twin: `teams`.
     */
    private fun teams(): DuelTeams? {
        if (!twoVTwo) return null
        val party: List<Int>
        val opponents: List<Int>
        if (watching) {
            party = teamSlots(0)
            opponents = teamSlots(1)
        } else {
            val me = core.mySlot ?: return null
            party = listOfNotNull(core.partnerSlot) + me
            opponents = core.opponents
        }
        val heroes = if (watching) core.feed?.heroes ?: emptyMap() else core.heroes
        val aims = core.aims.filter { it.value.card != 0 }.toSortedMap()
            .map { (slot, a) -> DuelAim(slot, a.target, a.card, a.progress / 1000f) }
        return DuelTeams(opponents.map { duelHero(it, heroes[it]) }, party.map { duelHero(it, heroes[it]) },
            teamLabel(opponents), teamLabel(party), aims)
    }

    /** A team's slots in slot order (by the seats' team; slot / 2 before they arrive). */
    private fun teamSlots(team: Int): List<Int> = (0 until 4).filter { core.teamOf(it) == team }

    /** A team's name from its slots ("Vex & Mara", shared [TeamName.of]). */
    private fun teamLabel(slots: List<Int>): String = TeamName.of(slots.sorted().map(::watchedName))

    /** A hero of the 2v2 match by slot; before the first state, full HP (the 2v2 numbers). */
    private fun duelHero(slot: Int, h: TourneyHeroSnapshot?): DuelHero {
        val cls = seat(slot)?.heroClass ?: core.seats.firstOrNull { it.slot == slot }?.hero_class ?: ""
        val full = if (h == null) fullHp(cls.ifEmpty { "warrior" }) else 0
        val portrait = seat(slot)?.let { s -> seatInfo?.portraits?.get(s.playerId) ?: s.portraitId.toIntOrNull()?.takeIf { it > 0 } ?: 1 } ?: 1
        val isMe = !watching && slot == core.mySlot
        return DuelHero(slot, watchedName(slot), cls, portrait, h?.hp ?: full, maxOf(1, h?.maxHp ?: full),
            isMe, elementOf(h?.weakness) ?: Element.PHYSICAL, h?.glowing ?: false,
            h?.knockedOut ?: false, h?.shielded ?: false, h?.reflecting ?: false, h?.poisoned ?: false, h?.marked ?: false,
            h?.guarded ?: false, isMe, h?.effects.orEmpty())
    }

    override fun canTarget(cardWireId: Int, slot: Int): Boolean = !watching && core.canTarget(cardWireId, slot)

    /** Task 6b round 2: my gauge fills between the host's States (the room's numbers: 2v2's in a 2v2 match). */
    override val refillsPowerLocally: Boolean get() = true

    override fun powerMilliAt(nowMs: Long): Int? {
        if (watching) return null
        val power = (if (twoVTwo) twoVTwoBalance else tournamentBalance).power
        return core.myPowerMilliAt(nowMs, power.refillPerSecond, power.max)
    }

    /** A drop on the hero in [slot] (a slot [canTarget] refuses: nothing sent, "not now"). */
    override fun castAt(cardWireId: Int, slot: Int) { core.cast(cardWireId, slot); publish() }

    /** The aim follows the hero under the finger when the card may land there; elsewhere it points where a tap would go. */
    override fun aimAt(cardWireId: Int, slot: Int?, progress: Float) =
        core.aim(cardWireId, slot?.takeIf { canTarget(cardWireId, it) }, progress)

    /**
     * A class's HP before the first state arrives (the countdown), with the numbers the host's match plays
     * ([Balance.forTournament], as `ArenaRoom` applies them; the same as the Arena's while the overrides are empty; phase 7:
     * [Balance.forTwoVTwo] in a 2v2 match).
     */
    private fun fullHp(classId: String) = ArenaRules.arenaHp(if (twoVTwo) twoVTwoBalance else tournamentBalance, classId)
    private val tournamentBalance: Balance by lazy { fileBalance.forTournament() }

    /** The watched match, read-only (Decision 7): side A in the party card, side B as the opponent, no hand or feedback. */
    private fun watchedDuel(): DuelUi {
        val phase = core.feed?.phase
        val a = seat(0)
        return DuelUi(
            live = phase == TourneyWatchPhase.Live,
            countdownUntilMs = if (phase == TourneyWatchPhase.Countdown) core.countdownEndsAtMs else null,
            countdownLine = startingIn,
            me = if (a == null) null else heroView(core.feed?.heroes?.get(0), a.heroClass),
            opponent = opponentView(),
            liveEndsAtMs = core.liveEndsAtMs,
            stage = ArenaStage.forOverride(core.stageId) ?: ArenaStage.forSeed(0),
            spectating = true,
            watchLine = watchLine(),
            watchWinner = phase is TourneyWatchPhase.Finished,
            // Phase 7: in 2v2 the team names, "Watching: Vex & Mara against Tess & Gorin", so who is on which team is plain.
            watchRow = core.feed?.matchId?.takeIf { it.isNotEmpty() }?.let {
                val (a, b) = if (twoVTwo) teamLabel(teamSlots(0)) to teamLabel(teamSlots(1)) else watchedName(0) to watchedName(1)
                text.watchingRow.replace("{a}", a).replace("{b}", b)
            },
            partyLook = a?.let { DuelPartyLook(it.name, seatInfo?.portraits?.get(it.playerId) ?: it.portraitId.toIntOrNull()?.takeIf { p -> p > 0 } ?: 1, it.heroClass) },
            teams = teams(),
            // Side A's hero is the party card, side B's the opponent.
            mySlot = 0,
            opponentSlot = 1,
            fxRevision = fxRevision(),
        )
    }

    /** Phase 7: a team's name ("Vex & Mara", shared [TeamName.of]), its heroes in slot order. */
    private fun teamLabel(team: Int): String =
        TeamName.of((seatInfo?.seats ?: emptyList()).filter { it.team == team }.sortedBy { it.slot }.map { watchedName(it.slot) })

    /** A watched hero by slot: its frozen hero name, else its class's name ([PlayerLabel.name], never a slot). */
    private fun watchedName(slot: Int): String {
        val cls = seat(slot)?.heroClass ?: core.seats.firstOrNull { it.slot == slot }?.hero_class ?: ""
        return PlayerLabel.name(seat(slot)?.name, PlayerLabel.classTitle(cls, balance.classes.firstOrNull { it.id == cls }?.name))
    }

    /** My match's result line ([View.resultLine]): the forfeit forms name the opponent by hero name. */
    private fun resultLine(): String? {
        val step = core.step as? TourneyMatchStep.Finished ?: return null
        if (watching) return null
        if (!step.forfeit) return if (step.won) text.youWon else text.youLost
        val seat = theirSeat
        // Phase 7: the other team's name in 2v2.
        val name = if (twoVTwo) teamLabel(1 - (core.myTeam ?: 0))
            else PlayerLabel.name(seat?.name, PlayerLabel.classTitle(seat?.heroClass ?: "", balance.classes.firstOrNull { it.id == seat?.heroClass }?.name))
        return (if (step.won) text.youWonForfeit else text.youLostForfeit).replace("{name}", name)
    }

    /**
     * The newest neutral hit line (shared [Watch.hitLine]), then "{name} wins!" (phase 6: "{name} wins by forfeit",
     * shared [Watch.resultLine]) or the replay line.
     */
    private fun watchLine(): String? {
        val feed = core.feed ?: return null
        return when (val phase = feed.phase) {
            // Phase 7: a 2v2 result names the team, "{team} win" (shared [Watch.teamResultLine]).
            is TourneyWatchPhase.Finished -> if (twoVTwo) {
                Watch.teamResultLine(if (feed.forfeit) ArenaRoomEnd.FORFEIT else ArenaRoomEnd.KNOCKOUT, teamLabel(phase.winnerTeam))
            } else {
                Watch.resultLine(if (feed.forfeit) ArenaRoomEnd.FORFEIT else ArenaRoomEnd.KNOCKOUT, watchedName(phase.winnerTeam), text.watchWins)
            }
            TourneyWatchPhase.Replay -> text.replayed
            else -> feed.hits.firstOrNull()?.let { h -> sharedLine(h, watchedName(h.hit.caster), watchedName(h.hit.target), h.hit.aimed?.let(::watchedName)) }
        }
    }

    /** One hit's or partner card's line from the shared [Watch] text (phase 7: a guarded hit names the covered hero). */
    private fun sharedLine(h: TourneyWatchHit, caster: String, target: String, aimed: String?): String {
        val card = balance.cardByWireId(h.hit.card)?.name ?: text.aCard
        h.assist?.let { return Watch.assistLine(it, caster, target, card) }
        return Watch.hitLine(h.hit, caster, target, card, aimedName = aimed)
    }

    private fun meView(): ArenaHeroView? {
        if (core.mySlot == null) return null
        return heroView(core.me, mySeat?.heroClass ?: "warrior")
    }

    /** A hero's view from its last state, or full HP before the first state (the countdown). */
    private fun heroView(h: TourneyHeroSnapshot?, classId: String): ArenaHeroView {
        if (h == null) {
            val hp = fullHp(classId)
            return ArenaHeroView(hp, hp, 0, emptyList(), Element.PHYSICAL, glowing = false, knockedOut = false)
        }
        return ArenaHeroView(h.hp, h.maxHp, h.powerMilli, h.hand, elementOf(h.weakness) ?: Element.PHYSICAL, h.glowing, h.knockedOut,
            h.shielded, h.reflecting, h.poisoned, h.marked, effects = h.effects)
    }

    private fun opponentView(): ArenaClient.Opponent? {
        val seat = theirSeat ?: return null
        val h = if (watching) core.feed?.heroes?.get(1) else core.opponent
        val full = if (h == null) fullHp(seat.heroClass) else 0
        return ArenaClient.Opponent(
            playerId = seat.playerId, peerKey = "", name = seat.name, classId = seat.heroClass,
            portraitId = seatInfo?.portraits?.get(seat.playerId) ?: 1, hp = h?.hp ?: full, maxHp = maxOf(1, h?.maxHp ?: full),
            glow = h?.let { if (it.glowing) elementOf(it.weakness) else null }, knockedOut = h?.knockedOut ?: false,
            shielded = h?.shielded ?: false, effects = h?.effects.orEmpty(), incomingCard = if (watching) 0 else core.incomingCard,
            incomingAtMs = if (watching || core.incomingCard == 0) 0 else core.incomingAtMs,
        )
    }

    /**
     * The Message card's line, worded as the Arena's ([ArenaClient.handle] / [ArenaClient.cast]) and word for word as Swift's.
     * Phase 7: a partner card, and a hit a Guard Ally took, read the shared lines ([Watch.assistLine], [Watch.hitLine] with
     * the aimed hero).
     */
    private fun feedback(f: TourneyClientFeedback): TableClient.CastFeedback {
        val card = balance.cardByWireId(f.card)?.name ?: "a card"
        val them = (if (twoVTwo) f.caster?.let(::watchedName) else null) ?: theirSeat?.name ?: "Your opponent"
        val caster = f.caster
        val target = f.target
        if (caster != null && target != null) {
            val kind = f.kind
            if (kind is TourneyClientFeedback.Kind.Assist) {
                val line = sharedLine(TourneyWatchHit.of(f.seq.toInt(), kind.assist), watchedName(caster), watchedName(target), null)
                return TableClient.CastFeedback(f.seq.toInt(), line, true, false, seq = f.seq)
            }
            val aimed = f.aimed
            if (aimed != null) {
                val hit = WatchHit(caster, target, f.card, f.damage, f.weakness, f.blocked, f.reflected, f.knockedOut, f.poison, false, aimed)
                val line = sharedLine(TourneyWatchHit(f.seq.toInt(), hit), watchedName(caster), watchedName(target), watchedName(aimed))
                // A guarded hit I took (I'm the guard) is bad unless blocked, as the plain hit-taken line (Task 5 review).
                val good = if (kind == TourneyClientFeedback.Kind.HitTaken) f.blocked else kind != TourneyClientFeedback.Kind.MyHit
                return TableClient.CastFeedback(f.seq.toInt(), line, good, f.weakness, seq = f.seq)
            }
        }
        var good = true
        val text = when (val kind = f.kind) {
            TourneyClientFeedback.Kind.HitTaken -> if (f.poison) {
                good = false
                "Poison: ${NumberText.grouped(f.damage)}"
            } else {
                good = f.blocked
                if (f.blocked) "Blocked $them's $card!"
                else "$them hit you with $card: ${NumberText.grouped(f.damage)}" + (if (f.weakness) " · WEAKNESS" else "") +
                    (if (f.reflected) " · reflected" else "")
            }
            TourneyClientFeedback.Kind.MyHit -> {
                good = !f.blocked
                if (f.blocked) "$card: blocked!"
                else "$card ${NumberText.grouped(f.damage)}" + (if (f.weakness) " · WEAKNESS ×3" else "") +
                    (if (f.reflected) " · reflected back" else "") + (if (f.knockedOut) " · KO!" else "")
            }
            TourneyClientFeedback.Kind.SelfCast -> "$card!"
            is TourneyClientFeedback.Kind.Refused -> {
                good = false
                if (kind.status == CastStatus.NO_POWER) "$card: not enough power" else "$card: not now"
            }
            // Only without the slots or the shared line (handled above).
            TourneyClientFeedback.Kind.Guarded, is TourneyClientFeedback.Kind.Assist -> "$card!"
        }
        return TableClient.CastFeedback(f.seq.toInt(), text, good, f.weakness, seq = f.seq)
    }

    override fun incomingWarning(): CardDef? {
        if (watching || !IncomingWarning.fresh(core.incomingCard, core.incomingAtMs, now())) return null
        return balance.cardByWireId(core.incomingCard)
    }

    /** A tap: at the core's `defaultTarget` (Decision 9; 1v1: the opponent). */
    override fun cast(cardWireId: Int) { core.cast(cardWireId); publish() }
    override fun aim(cardWireId: Int, progress: Float) = core.aim(cardWireId, progress)
    override fun endAim() = core.endAim()

    private companion object {
        /** An element's wire word ("fire") → the element; null for "" or a word this build doesn't know. */
        fun elementOf(word: String?): Element? = word?.let { w -> Element.entries.firstOrNull { it.name.equals(w, ignoreCase = true) } }
    }
}
