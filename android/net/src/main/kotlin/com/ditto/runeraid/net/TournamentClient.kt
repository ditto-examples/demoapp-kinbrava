package com.ditto.runeraid.net

import android.util.Log
import com.ditto.kotlin.Ditto
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.tournament.EntryHero
import com.ditto.runeraid.tournament.EntryState
import com.ditto.runeraid.tournament.JoinCheck
import com.ditto.runeraid.tournament.LobbyItem
import com.ditto.runeraid.tournament.PhoneStatus
import com.ditto.runeraid.tournament.Registration
import com.ditto.runeraid.tournament.TourneyDocs
import com.ditto.runeraid.tournament.TourneyEntryDoc
import com.ditto.runeraid.tournament.TeamState
import com.ditto.runeraid.tournament.TourneyFormat
import com.ditto.runeraid.tournament.TourneyStatus
import com.ditto.runeraid.tournament.Ladder
import com.ditto.runeraid.tournament.PhoneLadder
import com.ditto.runeraid.tournament.Match
import com.ditto.runeraid.tournament.MatchEnd
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * The phone's side of the PvP Tournament registration (phase 2): the lobby of open tournaments, the selected one's
 * status, and this phone's one entry per tournament (1v1 REGISTER; 2v2 CREATE A TEAM, JOIN A TEAM, PLAY SOLO, LEAVE TEAM;
 * a hero change, WITHDRAW, CLEAR PLAYERS FROM DEVICE).
 * Every rule and line of text comes from the shared [Registration] (called directly, with [Balance.default]'s version
 * and [StreamHub.PROTOCOL_VERSION]); the entry is written with [TournamentSync.write]. Twin of RRNet's
 * `TournamentClient.swift`: the two behave the same, change both together.
 *
 * - [state]'s lobby and status are recomputed on every [TournamentSync.data] change and every presence change (the host
 *   must be in presence for a tournament to be listed, unless this phone is in it).
 * - One entry per device and tournament, `_id {tournamentId, playerId}`: REGISTER, a hero change and WITHDRAW all
 *   rewrite the same document ([Registration.nextEntry] keeps the place in line on a hero change). A withdrawal is
 *   `withdrawn: true`, never a DELETE.
 * - One hero per device: every live entry follows the selected hero ([followHero]), keeping its team code.
 * - 2v2: the team code is the entry's `teamCode`. CREATE writes a fresh code ([Registration.newTeamCode]), JOIN the typed
 *   one once [Registration.joinCheck] allows it (nothing is written otherwise; the notice says why), PLAY SOLO and LEAVE
 *   TEAM write "". Every one of them registers too, or rewrites the entry in place (the place in line is kept). CREATE
 *   marks the entry as the code's `teamCreator`, so it always keeps that team.
 * - A DEMOTED entry (its code was taken by two others first) clears its own code at once ([leaveFullTeams]): it is the
 *   entry's only writer, so it never silently becomes someone's partner later; the demoted line stays as the notice.
 * - Every entry's times are clamped by the shared rule against the documents this phone sees ([Registration.nextEntry]'s
 *   view).
 * - This phone's writes not read back yet ([PendingEntries]) are the base for the next write; REGISTER and WITHDRAW wait
 *   while one is in flight; a write settles on read-back, is dropped on failure, and after 5 s with a warning.
 *
 * Threads: every field is read and written on the main thread only (public calls hop there with
 * `Dispatchers.Main.immediate`; the data and presence flows are collected there; the Ditto write runs on IO and its
 * result hops back), the twin of the Swift class's `@MainActor`.
 */
class TournamentClient(
    private val scope: CoroutineScope,
    private val table: TableClient,
    /**
     * Phase 4: this phone's match ([TourneyMatchClient]). It runs while MY running tournament's `ladder.up` is set and the
     * tournament screen shows, whichever card is selected (a called match takes the screen), and until its result has
     * been shown ([updateMatch]); the screen draws it while its `view.running`.
     */
    val matchClient: TourneyMatchClient,
) {
    /** What the Tournament screen shows ([TournamentUiState], android/core, so the Cocos pages can read it). */
    typealias UiState = TournamentUiState

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val myRules = Balance.default.version
    private val myProtocol = StreamHub.PROTOCOL_VERSION
    private val text = Registration.phoneText

    // ---- main thread only ----
    private var ditto: Ditto? = null
    private var records = TourneyRecords()
    private var attached = false
    /** This install's player id as hex (`Hello.player_id`, [TableClient.playerIdHex]). */
    private var playerId = ""
    /** Peer keys in Ditto's presence graph. */
    private var inPresence: Set<String> = emptySet()
    /** The selected hero (the app passes every selection), written into every entry. */
    private var hero: HeroCharacter? = null
    private var lobby: List<LobbyItem> = emptyList()
    /** The player's pick (tap on a card), or a selected tournament that left the lobby closed ([TourneyPick.kept]). */
    private var picked: String? = null
    /** [picked] when it is a closed tournament no longer listed, kept so its line shows ([TourneyPick.kept], D1). */
    private var keptClosed: Set<String> = emptySet()
    private var status: PhoneStatus? = null
    private var ladder: PhoneLadder? = null
    private var notice: String? = null
    /** The tournament selected when [notice] was said ([say]); it shows only while that one is selected and listed. */
    private var noticeFor: String? = null
    private val pending = PendingEntries()
    /** Entry writes per tournament, one after another (fix5 N3: a retried write never lands over a later one). */
    private val writes = WriteChain()
    private var launchJob: Job? = null
    /** The tournament screen is showing ([setScreenActive]): the match client connects only then. */
    private var screenActive = false
    /**
     * The app is in the foreground ([setAppVisible]). Only the idle link reads it: a backgrounded phone drops its link, so
     * the booth reads "not linked" (spec: "Off that screen, or locked"). The match and watch gates stay on [screenActive].
     */
    private var appVisible = true
    /** The last match whose result was shown to its end ([TourneyMatchGate.shownAfter]). */
    private var shown: TourneyMatchGate.Shown? = null
    /** Phase 5: the tournament this phone watches (WATCH), null when not watching ([UiState.watching]). */
    private var watchingId: String? = null
    /** The last match the call alert sounded for ("<tournament> <match>"; Decision 9: never twice for one match). */
    private var lastAlerted: String? = null
    /** Phase 6: the booth's change to my last match ([UiState.correction]). */
    private var correction: TourneyCorrectionNotice? = null
    /** The documents of the last look (the correction line compares two looks). */
    private var lastRecords: TourneyRecords? = null
    /**
     * Phase 6: the last running match of mine the document named `done` ([TourneyMatchGate.Shown.sawDone]: a match called
     * again after that is played again).
     */
    private var doneSeen: TourneyMatchGate.Match? = null

    /**
     * `--ez tourneyWatch true` (test runs, this launch): press WATCH whenever it shows (Decision 11). Set by the app from the
     * launch intent; twin of `RR_TOURNEY_WATCH=1`.
     */
    @Volatile var autoWatch = false
    /**
     * Phase 5, the call alert (Decision 9): YOU'RE UP for a new match. The app vibrates once and plays the notification
     * sound (it holds the Context); called on the main thread.
     */
    var onCallAlert: (() -> Unit)? = null

    /** The tournament the lobby shows: the player's pick while it is listed, else the newest one this phone is in, else the newest ([TourneyPick.selected]). */
    private val selectedId: String? get() =
        TourneyPick.selected(picked, lobby.map { it.tournamentId }, lobby.filter { it.mine }.map { it.tournamentId }.toSet(),
            done = lobby.filter { it.stage == TourneyStatus.DONE }.map { it.tournamentId }.toSet(), closed = keptClosed,
            running = TourneyPick.mineRunning(lobby.map { Triple(it.tournamentId, it.mine, it.stage) }))
    private val selected: LobbyItem? get() = lobby.firstOrNull { it.tournamentId == selectedId }
    /** The selected tournament has started or is over: no manual registration tap writes into it. */
    private val started: Boolean get() = selected?.let { it.stage != TourneyStatus.REGISTRATION } ?: false
    private fun stageOf(id: String): TourneyStatus? = records.tournaments.firstOrNull { it.tournamentId == id }?.status

    /** Sets the notice for the tournament selected now. */
    private fun say(line: String?) {
        notice = line
        noticeFor = selectedId
    }

    private fun onMain(block: () -> Unit) { scope.launch(Dispatchers.Main.immediate) { block() } }

    /**
     * Once Ditto has started, or failed to (both null: the screen still shows its heading and the empty line, and a
     * write says it could not be saved; as Swift's `attach`, which runs either way). Watches the tournament documents
     * and presence from now on.
     */
    fun attach(ditto: Ditto?, sync: TournamentSync?) = onMain {
        if (attached) return@onMain
        attached = true
        this.ditto = ditto
        playerId = table.playerIdHex
        ditto?.let(matchClient::attach)
        matchClient.onDone = { s -> shown = s; updateMatch(); publish() }
        matchClient.onWatchChange = { updateMatch(); publish() }
        matchClient.seatLookup = { tid, mid -> records.tournaments.firstOrNull { it.tournamentId == tid }?.let { phoneMatch(it, mid) } }
        if (ditto != null) {
            inPresence = ditto.presence.graph.remotePeers.map { it.peerKey }.toSet()
            logPresence()
            scope.launch(Dispatchers.Main) {
                // Collected on Main: the transform-free collect runs in this context (kotlin-sdk presence.md, observe()).
                ditto.presence.observe().collect { graph -> presenceChanged(graph.remotePeers.map { it.peerKey }.toSet()) }
            }
        }
        if (sync != null) scope.launch(Dispatchers.Main) { sync.data.collect { records = it; recompute() } }
        recompute()
    }

    // ---- actions ----

    /** PlayerScreen: the tournament screen came or went. Leaving it stops the match client (its hub closes). */
    fun setScreenActive(active: Boolean) = onMain {
        if (active == screenActive) return@onMain
        screenActive = active
        updateMatch()
        publish()
    }

    /**
     * The app went to the background or came back (Cocos: `MainActivity.onPause` / `onResume`). Only the booth ping's idle
     * link follows it ([updateLink]); a running match or watch is left alone.
     */
    fun setAppVisible(visible: Boolean) = onMain {
        if (visible == appVisible) return@onMain
        appVisible = visible
        updateLink()
        publish()
    }

    /** WATCH (phase 5): watch the selected tournament's matches, read-only, while the ladder offers it ([PhoneLadder.canWatch]). */
    fun watch() = onMain {
        val id = selectedId ?: return@onMain
        if (ladder?.canWatch != true || matchClient.running) return@onMain
        Log.i(StreamHub.TAG, "tourney: WATCH $id")
        watchingId = id
        updateMatch()
        publish()
    }

    /**
     * STOP WATCHING or Back (phase 5): the ladder shows again; the hub closes, and the host frees the place once its
     * peer snapshot no longer lists the stream (within about 300 ms, or up to `snapshotGraceMs` (3 s) after a fresh welcome).
     */
    fun stopWatching() = onMain {
        stopWatchingNow()
        // Fix round 1: the link gate runs again at once (the booth's link comes back without waiting for a document).
        updateMatch()
        publish()
    }

    private fun stopWatchingNow() {
        if (watchingId == null) return
        Log.i(StreamHub.TAG, "tourney: stopped watching $watchingId")
        watchingId = null
        if (matchClient.watching) matchClient.stop()
    }

    /** A tap on a card. */
    fun select(tournamentId: String) = onMain {
        if (tournamentId == picked) return@onMain
        picked = tournamentId
        keptClosed = emptySet()
        notice = null
        recompute()
    }

    /** REGISTER the hero into the selected tournament (1v1; 2v2 registers through its team buttons). */
    fun register(hero: HeroCharacter) = onMain {
        this.hero = hero
        notice = null
        recompute()
        val id = selectedId ?: return@onMain
        if (started || pending.inFlight(id) || selected?.format != TourneyFormat.ONE_V_ONE || status?.canRegister != true) return@onMain
        write(id, entryHero(hero), teamCode = "", withdrawn = false, label = "registered")
    }

    /**
     * The selected 2v2 tournament, when a team button may write into it now: listed, nothing in flight, and the shared
     * rule allows the choice ([allowed] reads the status).
     */
    private fun teamTarget(allowed: (PhoneStatus) -> Boolean): String? {
        val id = selectedId ?: return null
        val s = status ?: return null
        if (started || pending.inFlight(id) || selected?.format != TourneyFormat.TWO_V_TWO || !allowed(s)) return null
        return id
    }

    /**
     * CREATE A TEAM (2v2): registers the hero (or rewrites the entry) with a code no entry of the tournament carries now;
     * the lobby then shows it with [Registration.GIVE_CODE]. [onWritten] runs (main thread) once the entry was handed to
     * Ditto (the lobby clears its TEAM CODE field), as the Swift twin's `true`.
     */
    fun createTeam(hero: HeroCharacter, onWritten: () -> Unit = {}) = onMain {
        this.hero = hero
        notice = null
        recompute()
        val id = teamTarget { it.canCreateTeam } ?: return@onMain
        val t = records.tournaments.firstOrNull { it.tournamentId == id } ?: return@onMain
        val code = Registration.newTeamCode(Registration.view(t, records.entries), records.entries, Random.nextLong())
        if (write(id, entryHero(hero), teamCode = code, withdrawn = false, label = "team $code created", createsTeam = true)) onWritten()
    }

    /**
     * JOIN A TEAM (2v2) with a typed code: checked against the entries this phone can see ([Registration.joinCheck]). OK
     * registers with the code; this phone's own code does nothing; anything else writes nothing and the notice says why
     * ("No team with that code.", "That team is already full.", "A team code is 4 letters."). [onWritten] as [createTeam].
     */
    fun joinTeam(code: String, hero: HeroCharacter, onWritten: () -> Unit = {}) = onMain {
        if (joinNow(code, hero) == JoinCheck.OK) onWritten()
    }

    /** [joinTeam] on the main thread; null when no check ran. OK means the entry was written too. */
    private fun joinNow(typed: String, hero: HeroCharacter): JoinCheck? {
        this.hero = hero
        notice = null
        recompute()
        val id = teamTarget { it.canPickTeam } ?: return null
        val t = records.tournaments.firstOrNull { it.tournamentId == id } ?: return null
        val code = Registration.typedCode(typed)
        val check = Registration.joinCheck(Registration.view(t, records.entries), code, playerId)
        when (check) {
            JoinCheck.OK -> if (!write(id, entryHero(hero), teamCode = code, withdrawn = false, label = "joined team $code")) return null
            JoinCheck.OWN_TEAM -> Unit
            JoinCheck.BAD_CODE, JoinCheck.NO_SUCH_TEAM, JoinCheck.TEAM_FULL -> { say(Registration.joinLine(check)); publish() }
        }
        return check
    }

    /**
     * PLAY SOLO (2v2): registers the hero (or rewrites the entry) with no team code; the host pairs solos at the start.
     * [onWritten] as [createTeam].
     */
    fun playSolo(hero: HeroCharacter, onWritten: () -> Unit = {}) = onMain {
        this.hero = hero
        notice = null
        recompute()
        val id = teamTarget { it.canPlaySolo } ?: return@onMain
        if (write(id, entryHero(hero), teamCode = "", withdrawn = false, label = "solo")) onWritten()
    }

    /**
     * LEAVE TEAM (2v2): back to solo, still registered with the same place in line (spec "Leaving"); the partner, if any,
     * waits for a partner again. [onWritten] as [createTeam].
     */
    fun leaveTeam(onWritten: () -> Unit = {}) = onMain {
        notice = null
        val id = teamTarget { it.canLeaveTeam }
        val who = id?.let { hero?.let(::entryHero) ?: carriedHero(it) }
        if (id == null || who == null) { publish(); return@onMain }
        if (write(id, who, teamCode = "", withdrawn = false, label = "left the team")) onWritten()
    }

    /** WITHDRAW from the selected tournament: one tap, no question (REGISTER undoes it, with a new place in line). */
    fun withdraw() = onMain {
        notice = null
        val id = selectedId
        if (id == null || started || pending.inFlight(id) || status?.canWithdraw != true) { publish(); return@onMain }
        withdrawEntry(id, "withdrawn")
    }

    /**
     * The selected hero changed (picked, edited or deleted on the shelf, or set at launch; null when none is left). The
     * lobby's next look rewrites every live entry with it ([followHero]).
     */
    fun heroChanged(hero: HeroCharacter?) = onMain {
        if (hero == this.hero) return@onMain
        this.hero = hero
        recompute() // "Pick or make a hero first." comes or goes; live entries follow the hero
    }

    /**
     * CLEAR PLAYERS FROM DEVICE, called before the new player id is used anywhere: every live entry of the old id is
     * withdrawn (not orphaned), then the phone uses [newPlayerId]. A withdrawal that fails is logged as an orphaned live
     * entry (tournament and old player id).
     */
    fun clearPlayer(newPlayerId: String) = onMain {
        val old = playerId
        for (id in liveEntryIds()) withdrawEntry(id, "withdrawn (players cleared)", clearing = old)
        hero = null
        picked = null
        keptClosed = emptySet()
        notice = null
        launchJob?.cancel()
        launchJob = null
        playerId = newPlayerId
        watchingId = null
        matchClient.stop() // the old id's match is not this player's
        shown = null
        doneSeen = null
        correction = null
        pending.clear() // the old id's writes are no base for the new id's
        recompute()
    }

    /**
     * `--es tourney register|create|solo|join:CODE` (test runs, this launch only, never saved; [TournamentSwitch.phone]).
     * `register`: as soon as a joinable 1v1 tournament appears, select the newest and register the selected hero into it
     * (polls every 0.5 s, as `--es arena join`). `create`, `solo`, `join:CODE`: the same with a joinable 2v2 tournament
     * and that button. `join:CODE` waits up to 10 s for the team to appear ("No team with that code." until then), so a
     * partner launched with its creator finds the code; any other refusal shows its line and stops.
     */
    fun applyLaunchSwitch(value: String?, hero: HeroCharacter?) = onMain {
        if (launchJob != null || value == null) return@onMain
        if (hero != null) this.hero = hero
        when (TournamentSwitch.phone(value)) {
            TournamentSwitch.Phone.Register -> {
                Log.i(StreamHub.TAG, "tourney: --es tourney register: registering into the newest joinable tournament once one appears")
                launchJob = scope.launch(Dispatchers.Main) {
                    while (isActive) {
                        if (tryLaunchRegister()) { launchJob = null; return@launch }
                        delay(500)
                    }
                }
            }
            TournamentSwitch.Phone.Create, TournamentSwitch.Phone.Solo, is TournamentSwitch.Phone.Join -> {
                val action = TournamentSwitch.phone(value) ?: return@onMain
                Log.i(StreamHub.TAG, "tourney: --es tourney $value: acting in the newest joinable 2v2 tournament once one appears")
                launchJob = scope.launch(Dispatchers.Main) {
                    var noTeamYet = 0
                    while (isActive) {
                        when (tryLaunchTeam(action)) {
                            LaunchStep.DONE -> { launchJob = null; return@launch }
                            LaunchStep.NO_TEAM_YET -> if (++noTeamYet >= JOIN_TRIES) {
                                Log.e(StreamHub.TAG, "tourney: --es tourney $value: no team with that code after 10 s; stopped")
                                launchJob = null
                                return@launch
                            }
                            LaunchStep.NOT_YET -> Unit
                        }
                        delay(500)
                    }
                }
            }
            null -> Log.e(StreamHub.TAG, "tourney: --es tourney $value is not register, create, solo or join:CODE on a phone; ignored")
        }
    }

    private enum class LaunchStep { DONE, NOT_YET, NO_TEAM_YET }

    /** One look for `--es tourney create|solo|join:CODE`. */
    private fun tryLaunchTeam(action: TournamentSwitch.Phone): LaunchStep {
        val target = TourneyPick.launchTarget(lobby.map { it.tournamentId to (it.joinable && it.stage == TourneyStatus.REGISTRATION && it.format == TourneyFormat.TWO_V_TWO) })
            ?: return LaunchStep.NOT_YET
        if (selectedId != target) { picked = target; notice = null; recompute() }
        val hero = hero ?: return LaunchStep.NOT_YET
        val s = status ?: return LaunchStep.NOT_YET
        if (pending.inFlight(target)) return LaunchStep.NOT_YET
        val otherwise = if (s.canWithdraw) LaunchStep.DONE else LaunchStep.NOT_YET
        when (action) {
            TournamentSwitch.Phone.Create -> {
                if (s.teamState in setOf(TeamState.WAITING_FOR_PARTNER, TeamState.PARTNER_ON_WAITING_LIST, TeamState.TEAM)) return LaunchStep.DONE
                if (!s.canCreateTeam) return otherwise
                Log.i(StreamHub.TAG, "tourney: --es tourney create: creating a team with ${hero.name} in $target")
                createTeam(hero)
            }
            TournamentSwitch.Phone.Solo -> {
                if (s.teamState == TeamState.SOLO) return LaunchStep.DONE
                if (!s.canPlaySolo) return otherwise
                Log.i(StreamHub.TAG, "tourney: --es tourney solo: ${hero.name} plays solo in $target")
                playSolo(hero)
            }
            is TournamentSwitch.Phone.Join -> {
                if (s.teamState == TeamState.TEAM) return LaunchStep.DONE
                if (!s.canPickTeam) return otherwise
                Log.i(StreamHub.TAG, "tourney: --es tourney join:${action.code}: ${hero.name} joins in $target")
                if (joinNow(action.code, hero) == JoinCheck.NO_SUCH_TEAM) return LaunchStep.NO_TEAM_YET
            }
            TournamentSwitch.Phone.Register -> Unit
        }
        return LaunchStep.DONE
    }

    /** One look for `--es tourney register`: true when done (registered, or already in). */
    private fun tryLaunchRegister(): Boolean {
        // 1v1 only: a 2v2 tournament is entered through its team buttons (create, solo, join:CODE).
        val target = TourneyPick.launchTarget(lobby.map { it.tournamentId to (it.joinable && it.stage == TourneyStatus.REGISTRATION && it.format == TourneyFormat.ONE_V_ONE) })
            ?: return false
        if (selectedId != target) { picked = target; notice = null; recompute() }
        if (status?.canWithdraw == true) return true
        val hero = hero ?: return false
        if (status?.canRegister != true) return false
        if (pending.inFlight(target)) return false
        Log.i(StreamHub.TAG, "tourney: --es tourney register: registering ${hero.name} into $target")
        write(target, entryHero(hero), teamCode = "", withdrawn = false, label = "registered")
        return true
    }

    // ---- writes ----

    /** This phone's entry in [id] as the next write should build on it: a write not read back yet, else the observer's. */
    private fun base(id: String): TourneyEntryDoc? = pending.previous(id, myEntry(id))

    private fun myEntry(id: String): TourneyEntryDoc? =
        records.entries.firstOrNull { it.tournamentId == id && it.playerId == playerId }

    /** The hero this phone's entry in [id] carries (the shelf may be empty after CLEAR PLAYERS or a delete). */
    private fun carriedHero(id: String): EntryHero? =
        base(id)?.let { EntryHero(it.heroId, it.name, it.heroClass, it.portraitId, it.peerKey, it.deviceCode) }

    private fun withdrawEntry(id: String, label: String, clearing: String? = null) {
        // The withdrawal keeps the hero it carried.
        val who = carriedHero(id) ?: hero?.let(::entryHero) ?: return
        write(id, who, teamCode = "", withdrawn = true, label = label, clearing = clearing)
    }

    /** True when the write was handed to Ditto (its result comes later: a failure sets the notice). [teamCode] null keeps the entry's code (a hero change); a withdrawal always clears it (both [Registration.nextEntry]). */
    private fun write(
        tournamentId: String, who: EntryHero, teamCode: String?, withdrawn: Boolean, label: String, clearing: String? = null,
        createsTeam: Boolean = false,
    ): Boolean {
        val d = ditto
        if (d == null) {
            say(text.writeFailed)
            Log.e(StreamHub.TAG, "tourney: can't write the entry for $tournamentId: Ditto isn't running")
            clearing?.let { logOrphan(tournamentId, it) }
            publish()
            return false
        }
        val view = records.tournaments.firstOrNull { it.tournamentId == tournamentId }?.let { Registration.view(it, records.entries) }
        val entry = Registration.nextEntry(base(tournamentId), tournamentId, playerId, who, teamCode = teamCode, withdrawn = withdrawn,
            rules = myRules, protocol = myProtocol, nowMs = System.currentTimeMillis(), view = view, createsTeam = createsTeam)
        pending.wrote(entry)
        publish()
        // After every earlier write for this tournament, so CLEAR PLAYERS' withdrawal can't be overtaken by a retry.
        writes.run(scope, tournamentId, Dispatchers.IO) {
            val ok = TournamentSync.write(d, TourneyDocs.ENTRIES, TourneyDocs.entryWriteDocument(entry), "entry $tournamentId $label")
            withContext(Dispatchers.Main) { written(entry, ok, clearing) }
        }
        return true
    }

    private fun written(entry: TourneyEntryDoc, ok: Boolean, clearing: String?) {
        if (!ok) {
            if (clearing == null) pending.dropped(entry) // after CLEAR PLAYERS the pending set is the new id's
            say(text.writeFailed)
            clearing?.let { logOrphan(entry.tournamentId, it) }
            // No recompute here (as Swift): followHero would write again at once, every few seconds while Ditto fails.
            // The next data or presence change retries.
            publish()
            return
        }
        if (clearing != null) return
        // Written; it normally comes back at once. If it doesn't, stop blocking the buttons after a while.
        scope.launch(Dispatchers.Main) {
            delay(SETTLE_MS)
            if (pending.previous(entry.tournamentId, null) != entry) return@launch
            Log.w(StreamHub.TAG, "tourney: entry ${entry.tournamentId} not read back after 5 s; buttons free again")
            pending.dropped(entry)
            recompute()
        }
    }

    private fun logOrphan(tournamentId: String, oldPlayerId: String) {
        Log.e(StreamHub.TAG, "tourney: CLEAR PLAYERS could not withdraw player $oldPlayerId from $tournamentId: its entry stays " +
            "live (orphaned); REMOVE it on the host")
    }

    private fun entryHero(h: HeroCharacter) = EntryHero(
        heroId = h.id, name = h.name, heroClass = h.classId, portraitId = h.portraitId,
        peerKey = ditto?.presence?.graph?.localPeer?.peerKey ?: "", deviceCode = table.deviceCode,
    )

    /**
     * The tournaments where this phone has a live entry it may still change (registered or on the waiting list),
     * counting a write not read back yet ([PendingEntries.isLive]); only listed (open) ones. Every automatic write goes
     * through [TourneyPick.writable]: a started tournament's entry is never written again (the host froze the bracket;
     * the frozen entrants are the truth).
     */
    private fun liveEntryIds(): List<String> {
        val listed = lobby.map { it.tournamentId }.toSet()
        val ids = (lobby.filter { it.mine }.map { it.tournamentId } + pending.ids).toSortedSet()
        return TourneyPick.writable(ids.toList(), ::stageOf).filter { id ->
            id in listed && pending.isLive(id, readBackLive = statusOf(id, hasHero = true)?.canWithdraw == true)
        }
    }

    // ---- recompute ----

    private fun presenceChanged(keys: Set<String>) {
        if (keys == inPresence) return
        inPresence = keys
        logPresence()
        recompute()
    }

    /** The peers the lobby counts as present (also the isolation check of test runs). */
    private fun logPresence() {
        Log.i(StreamHub.TAG, "tourney: ${inPresence.size} peer(s) in presence: ${inPresence.sorted().joinToString(", ") { it.take(14) }}")
    }

    /** This phone's status in [id] by the shared rule, with the shelf taken into account; null without its document. */
    private fun statusOf(id: String, hasHero: Boolean): PhoneStatus? {
        val t = records.tournaments.firstOrNull { it.tournamentId == id } ?: return null
        val v = Registration.view(t, records.entries)
        return Registration.withHero(Registration.status(v, records.entries, playerId, myRules, myProtocol), hasHero)
    }

    private fun recompute() {
        if (!attached) { publish(); return }
        for (id in pending.ids) pending.readBack(id, myEntry(id))
        val before = selectedId
        val wasListed = lobby.map { it.tournamentId }
        val items = Registration.lobby(records.tournaments, records.entries, playerId, myRules, myProtocol, inPresence,
            System.currentTimeMillis())
        lobby = items
        val listed = items.map { it.tournamentId }
        // The selected tournament closed in this look (cancelled, started, over): it stays selected, whatever else is
        // listed, so its line ("This tournament was cancelled.") shows in place of a card, until a tournament the lobby
        // didn't list before appears or the player taps a card ([TourneyPick.kept], D1). One whose host has gone just
        // leaves.
        val gone = TourneyPick.left(before, wasListed, listed)
        val closedLine = { id: String -> statusOf(id, hasHero = true)?.takeIf { it.state == EntryState.CLOSED }?.line }
        val closed = listOfNotNull(gone, picked).filter { it !in listed && closedLine(it) != null }.toSet()
        // D1 M2: an entrant of a running tournament goes back to it from another host's closed registration.
        val mineRunning = TourneyPick.mineRunning(items.map { Triple(it.tournamentId, it.mine, it.stage) })
        picked = TourneyPick.kept(picked, gone, closed, wasListed, listed, mineRunning)
        keptClosed = setOfNotNull(picked?.takeIf { it in closed })
        // Closed in the same look as a new tournament appeared: said once under the newest, now selected (as phase 2).
        if (gone != null && gone in closed && picked != gone) say(closedLine(gone))
        // A notice said under another tournament, or under one that has closed, goes (a demoted phone's full-team line
        // must not follow it into the next tournament).
        notice = TourneyPick.notice(notice, noticeFor, selectedId, listed)
        var now = selectedId?.let { statusOf(it, hasHero = hero != null) }
        // Only a listed tournament can be entered; one that isn't keeps nothing but its closed line.
        val id = selectedId
        if (id != null && id !in listed && now?.state != EntryState.CLOSED) now = null
        status = now
        ladder = selectedId?.let { sid ->
            if (items.any { it.tournamentId == sid && it.stage != TourneyStatus.REGISTRATION }) {
                records.tournaments.firstOrNull { it.tournamentId == sid }?.let { Ladder.phone(it, playerId) }
            } else null
        }
        updateCorrection()
        leaveFullTeams()
        followHero()
        updateMatch()
        publish()
    }

    /**
     * Phase 6: the booth's change to my last match in the selected tournament, between the last look and this one; the line
     * is said once (logged) and kept through later looks ([TourneyCorrectionNotice.next]). Swift twin:
     * `TournamentClient.updateCorrection`.
     */
    private fun updateCorrection() {
        val before = lastRecords
        lastRecords = records
        val id = if (ladder == null) null else selectedId
        val line = id?.let { sid ->
            val now = records.tournaments.firstOrNull { it.tournamentId == sid }?.let(Ladder::bracketOf)
            val was = before?.takeIf { it !== records }?.tournaments?.firstOrNull { it.tournamentId == sid }?.let(Ladder::bracketOf)
            if (now == null || was == null) null else PhoneLadder.correctionLine(was, now, playerId, text)
        }
        if (line != null) Log.i(StreamHub.TAG, "tourney: $id: $line")
        correction = TourneyCorrectionNotice.next(correction, line, id, up = ladder?.up != null)
    }

    /**
     * Starts, keeps or stops the match client from MY running tournament's `ladder.up` (not the selected card's), by the
     * pure [TourneyMatchGate]. FINISHED / REPLAY stays on screen for its 4 s after the document has moved on
     * ([TourneyMatchClient.showingResult]); then the client stops itself and calls back here ([TourneyMatchClient.onDone]).
     * A result shown to its end is not shown again while the document still names that match, unless the document calls
     * it again after it was live ([TourneyMatchGate.shownAfter]: a relaunched host re-calls it). Swift twin:
     * `TournamentClient.updateMatch`.
     */
    private fun updateMatch() {
        updateMatchAndWatch()
        updateLink()
    }

    /**
     * Booth ping (plan 2026-12-04 Task 4): the quiet link to the host of my open or running tournament
     * ([TourneyLinkGate.target]) while the Tournament screen shows and no match or watch runs ([TourneyLinkGate.decide];
     * `linked` is link mode, refused or not). A link to another tournament or host starts again. The retry after a refusal
     * is the match client's own (`linkDue`, its 100 ms ticker). Swift twin: `TournamentClient.updateLink`.
     */
    private fun updateLink() {
        if (!attached) return
        val target = TourneyLinkGate.target(lobby.map { Triple(it.tournamentId, it.mine, it.stage) }, selectedId)
        val host = target?.let { id -> records.tournaments.firstOrNull { it.tournamentId == id }?.hostPeerKey?.takeIf { it.isNotEmpty() } }
        val tid = if (host == null) null else target
        val m = matchClient
        // The link needs the screen and the app in the foreground (final review I1); a match or watch needs only the screen.
        when (TourneyLinkGate.decide(screenActive && appVisible, entrant = tid != null, tournamentId = tid,
                matchOrWatchRunning = m.running || m.watching, linked = m.linking)) {
            TourneyLinkGate.Action.STOP -> m.stopLink()
            TourneyLinkGate.Action.START -> m.link(tid!!, host!!, playerIdBytes(), hero?.id ?: "")
            TourneyLinkGate.Action.NONE ->
                // Still wanted, but for another tournament or a relaunched host: link again.
                if (m.linking && tid != null && host != null &&
                    (tid != m.linkTournamentId || (m.hostPeerKey != null && host != m.hostPeerKey))) {
                    m.link(tid, host, playerIdBytes(), hero?.id ?: "")
                }
        }
    }

    private fun updateMatchAndWatch() {
        if (!attached) return
        val mine = TourneyPick.mineRunning(lobby.map { Triple(it.tournamentId, it.mine, it.stage) })
        val target = if (!screenActive) null else lobby.asSequence().filter { it.tournamentId in mine }.mapNotNull { item ->
            val t = records.tournaments.firstOrNull { it.tournamentId == item.tournamentId } ?: return@mapNotNull null
            val up = Ladder.phone(t, playerId)?.up ?: return@mapNotNull null
            val m = phoneMatch(t, up.matchId) ?: return@mapNotNull null
            Triple(item.tournamentId, up, m)
        }.firstOrNull()
        val targetMatch = target?.let { TourneyMatchGate.Match(it.first, it.second.matchId) }
        // Phase 5, the call alert: YOU'RE UP for a new match buzzes and sounds once (not again on a REPLAY).
        val upKey = target?.let { "${it.first} ${it.second.matchId}" }
        if (TourneyCallAlert.shouldAlert(lastAlerted, upKey)) {
            lastAlerted = upKey
            Log.i(StreamHub.TAG, "tourney: call alert for $upKey" + if (matchClient.watching) " (was watching)" else "")
            onCallAlert?.invoke()
        }
        // Task 8 Bug 3: my running match is played in the document but its FINISHED hasn't come (the document can sync
        // first, or the streams were down): the document's result shows, so the gate keeps it on screen for its 4 s.
        // Phase 6: on every document change, so a changed winner or a forfeit (`how`) shows too (`documentResult`).
        matchClient.runningMatch?.let { running ->
            val result = docMatch(running)?.result ?: return@let
            doneSeen = running
            if (running != targetMatch) matchClient.core.documentResult(running.matchId, result.winnerTeam, result.forfeit)
        }
        // A shown match called again after it was live (a relaunched host), or after the document said it was done (phase
        // 6: PLAY AGAIN, RESTART after it ended), is forgotten, so it starts again.
        val seenDone = shown?.let { if (it.match == doneSeen && !it.sawDone) it.copy(sawDone = true) else it }
        val shownDoc = seenDone?.let { docMatch(it.match) }
        // Fix round 1: the document agreeing with what was shown clears the stale results ([TourneyResultMemory.afterDocument]).
        val caughtUp = seenDone?.let { it.copy(results = it.results.afterDocument(shownDoc?.result)) }
        shown = TourneyMatchGate.shownAfter(caughtUp, targetMatch, target?.second?.live ?: false, shownDone = shownDoc?.result != null)
        // Phase 6 (Task 2 handoff): the document changed the result of my last match after it was shown (a booth
        // correction, a forfeit whose FINISHED came too late): logged, and shown again while nothing else runs.
        shown?.let { s ->
            val fix = TourneyMatchGate.correction(s, shownDoc?.result) ?: return@let
            Log.i(StreamHub.TAG, "tourney: the result of ${s.match.matchId} changed in the document: " +
                (if (s.team == fix.winnerTeam) "won" else "lost") + if (fix.forfeit) " (forfeit)" else "")
            val seen = s.copy(results = s.results.copy(shown = fix))
            shown = seen
            if (screenActive && !matchClient.running && !matchClient.watching) {
                matchClient.showCorrected(seen, fix, shownDoc)
                shown = null
            }
        }
        when (TourneyMatchGate.decide(screenActive, targetMatch, matchClient.runningMatch, matchClient.showingResult, shown?.match)) {
            TourneyMatchGate.Action.KEEP -> return
            TourneyMatchGate.Action.NONE -> { updateWatch(); return }
            TourneyMatchGate.Action.STOP -> { matchClient.stop(); updateWatch(); return }
            TourneyMatchGate.Action.START -> Unit
        }
        val (id, up, match) = target ?: return
        // My match is called while watching: fighter on the same hub; afterwards the ladder (Decision 2).
        if (watchingId != null) {
            Log.i(StreamHub.TAG, "tourney: my match ${up.matchId} is called: watching ends")
            watchingId = null
        }
        // A called match takes the screen: its tournament becomes the selected card.
        if (!matchClient.running && selectedId != id) {
            picked = id
            keptClosed = emptySet()
            notice = null
            recomputeLadderOnly()
        }
        matchClient.seatInfo = match
        matchClient.start(id, up.matchId, match.hostPeerKey, playerIdBytes(), hero?.id ?: "")
    }

    /**
     * Phase 5: runs, keeps or stops the match client's watch mode, while no match of mine runs. `--ez tourneyWatch true`
     * presses WATCH whenever the ladder offers it. Watching ends with the tournament (after the final's result is shown,
     * [TourneyWatchGate]) and when the screen goes. Swift twin: `TournamentClient.updateWatch`.
     */
    private fun updateWatch() {
        if (matchClient.running) return
        val sel = selectedId
        if (autoWatch && watchingId == null && screenActive && ladder?.canWatch == true && sel != null) {
            Log.i(StreamHub.TAG, "tourney: --ez tourneyWatch true: WATCH $sel")
            watchingId = sel
        }
        val id = watchingId ?: run {
            if (matchClient.watching) matchClient.stop()
            return
        }
        if (!screenActive) { stopWatchingNow(); return }
        // The `done` document can arrive before the final's FINISHED: keep watching until it shows (or the host is quiet).
        val watched = matchClient.watching
        val stage = stageOf(id)
        if (!TourneyWatchGate.keep(running = stage == TourneyStatus.RUNNING, cancelled = stage == TourneyStatus.CANCELLED,
                phase = if (watched) matchClient.core.feed?.phase else null,
                hostQuietMs = if (watched) matchClient.core.hostQuietMs else 0)) {
            Log.i(StreamHub.TAG, "tourney: $id is not running any more: watching ends")
            stopWatchingNow()
            return
        }
        val host = records.tournaments.firstOrNull { it.tournamentId == id }?.hostPeerKey?.takeIf { it.isNotEmpty() } ?: return
        matchClient.watch(id, host, playerIdBytes(), hero?.id ?: "")
    }

    /** The selected card changed under a called match: its status and ladder follow (no writes). */
    private fun recomputeLadderOnly() {
        status = selectedId?.let { statusOf(it, hasHero = hero != null) }
        ladder = selectedId?.let { sid ->
            if (lobby.any { it.tournamentId == sid && it.stage != TourneyStatus.REGISTRATION }) {
                records.tournaments.firstOrNull { it.tournamentId == sid }?.let { Ladder.phone(it, playerId) }
            } else null
        }
    }

    /** A called or live match of [t] as the match client needs it: its seats with portraits and the host's peer key now. */
    private fun phoneMatch(t: com.ditto.runeraid.tournament.TourneyDoc, matchId: String): TourneyPhoneMatch? {
        val b = Ladder.bracketOf(t) ?: return null
        val seats = Match.seats(b, matchId) ?: return null
        val portraits = seats.mapNotNull { s -> b.entrants[s.playerId]?.let { s.playerId to it.portraitId } }.toMap()
        val winner = Match.winnerTeam(b, matchId)
        // Phase 6: the document's `how` of a done match (a staff FORFEIT shows the forfeit line).
        val forfeit = winner != null && b.matches.firstOrNull { it.id == matchId }?.how == MatchEnd.FORFEIT
        return TourneyPhoneMatch(t.hostPeerKey, seats, portraits, winner, forfeit)
    }

    /** [m] in this phone's copy of its tournament document. */
    private fun docMatch(m: TourneyMatchGate.Match): TourneyPhoneMatch? =
        records.tournaments.firstOrNull { it.tournamentId == m.tournamentId }?.let { phoneMatch(it, m.matchId) }

    /** This install's player id as bytes (`TourneyHello.player_id`). */
    private fun playerIdBytes(): ByteArray = playerId.chunked(2).mapNotNull { it.toIntOrNull(16)?.toByte() }.toByteArray()

    /**
     * A DEMOTED entry (two others took its code first) rewrites itself with no code at once, keeping its place in line and
     * following the selected hero, so it stays solo when a member of that team later leaves; the demoted line (from the
     * shared rule) stays as the notice of the selected tournament. One with a write in flight waits for it.
     */
    private fun leaveFullTeams() {
        val demoted = { id: String -> statusOf(id, hasHero = true)?.teamState == TeamState.DEMOTED }
        for (id in TourneyPick.codesToClear(liveEntryIds(), pending::inFlight, demoted)) {
            val who = hero?.let(::entryHero) ?: carriedHero(id) ?: continue
            if (id == selectedId) say(Registration.DEMOTED_LINE)
            write(id, who, teamCode = "", withdrawn = false, label = "team was full: code cleared, solo")
        }
    }

    /**
     * One hero per device: every live entry of this phone names the selected hero (call: the shelf is on the lobby, so
     * the selected hero is the entered hero). An entry that names another is rewritten at once, keeping its place in
     * line; one with a write in flight waits for it; with no hero selected the entries stay as they are. Runs on every
     * look, so a hero changed on the shelf, at launch (`--es hero`) or while the documents were loading is caught.
     */
    private fun followHero() {
        val hero = hero ?: return
        for (id in liveEntryIds()) {
            if (pending.inFlight(id)) continue
            // An entry from before this phone was updated (NEEDS_UPDATE, fix5 N1) is only withdrawn: a rewrite would carry
            // this build's versions and silently drop it from the host's count.
            if (statusOf(id, hasHero = true)?.state == EntryState.NEEDS_UPDATE) continue
            if (base(id)?.carries(hero.id, hero.name, hero.classId, hero.portraitId) == true) continue
            write(id, entryHero(hero), teamCode = null, withdrawn = false, label = "hero ${hero.name}")
        }
    }

    private fun publish() {
        val sel = selectedId
        _state.value = UiState(lobby, sel, status, notice, online = attached, writing = sel?.let(pending::inFlight) ?: false, ladder = ladder,
            watching = watchingId != null, correction = correction?.line)
    }

    private companion object {
        /** How long a successful write may take to come back through the observer before it stops blocking the buttons. */
        const val SETTLE_MS = 5_000L
        /** `join:CODE` looks this many times (every 0.5 s) for the team before giving up. */
        const val JOIN_TRIES = 20
    }
}
