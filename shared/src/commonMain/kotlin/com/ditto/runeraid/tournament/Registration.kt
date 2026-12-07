package com.ditto.runeraid.tournament

import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.SeededRng

/** The registration as the host counts it. accepted: live entries in order of (registeredAtMs, playerId), at most 32. */
data class RegistrationView(
    val tournament: TourneyDoc,
    val accepted: List<TourneyEntryDoc>,
    val overLimit: List<TourneyEntryDoc>,     // live entries after the 32nd
    val teams: List<TourneyTeam>,             // 2v2: complete prebuilt teams, both members counted; 1v1: empty
    val toPair: List<TourneyEntryDoc>,        // 2v2: counted solos, half teams (partner on the waiting list too) and counted demoted, by playerId; 1v1: empty
    val demoted: List<String>,                // live playerIds on a code two others hold ahead of them, counted or on the waiting list (fix6): not a subset of accepted
)

/**
 * One row of the host's entrant list. teamLine: "" in 1v1; "Over the limit of 32" on an over-limit row, in 2v2 followed by
 * its team part ("Over the limit of 32 · Team: Aldo & Bree", fix6b). className: the class's name ("Hero" for an empty or
 * unknown class, never the id). teamId / teamName (booth tiles, plan 2026-12-04 Task 6): in 2v2 the counted team the row
 * plays in (its id, and "Aldo & Bree"), so the booth draws one tile per team; "" with no counted team (a solo, a code
 * still waiting for its partner, the waiting list) and in 1v1.
 */
data class HostRow(
    val playerId: String, val name: String, val classId: String, val portraitId: Int, val bot: Boolean,
    val teamLine: String, val overLimit: Boolean, val className: String,
    val teamId: String = "", val teamName: String = "",
)

/** Everything the host's registration screen and booth display show. countLine carries the fill ([Registration.fillLine]). */
data class HostBoard(
    val title: String, val countLine: String, val teamsLine: String?, val solosLine: String?,
    val steps: List<String>, val rows: List<HostRow>,
    /** START TOURNAMENT is enabled: the registration is open and the count is exactly a bracket size ([Ladder.canStart]). */
    val canStart: Boolean = false,
    /** Under START: the time estimate when [canStart], else [HostText.startLocked]; null with nobody registered. */
    val startLine: String? = null,
)

/** One card in a phone's tournament lobby. line: the fill line, or "Needs update" when not joinable. */
data class LobbyItem(
    val tournamentId: String, val format: TourneyFormat, val title: String, val place: String,
    val line: String, val joinable: Boolean, val mine: Boolean, val createdAtMs: Long,
    /** REGISTRATION (join it), RUNNING or DONE (the card opens the ladder; never joinable). */
    val stage: TourneyStatus = TourneyStatus.REGISTRATION,
)

enum class EntryState { NOT_REGISTERED, REGISTERED, FULL, REMOVED, NEEDS_UPDATE, CLOSED }
/**
 * PARTNER_ON_WAITING_LIST: this entry is counted and carries a code whose only other taker is over the limit of 32; the
 * code is not joinable (a third phone is told the team is full), and the two become a team as soon as a place opens.
 */
enum class TeamState { NONE, TEAM, WAITING_FOR_PARTNER, SOLO, DEMOTED, PARTNER_ON_WAITING_LIST }

/**
 * What a phone shows about its own entry. teamCode: the code to show (TEAM / WAITING_FOR_PARTNER), else "".
 * 2v2 only: canPickTeam — JOIN A TEAM (before registering, and while SOLO, WAITING_FOR_PARTNER or DEMOTED: a switch
 * rewrites the code; never in a TEAM); canCreateTeam — CREATE A TEAM, the same but not while WAITING_FOR_PARTNER (a new
 * code would replace the one already given out); canPlaySolo — PLAY SOLO, the same as canPickTeam but not while SOLO.
 */
data class PhoneStatus(
    val state: EntryState, val teamState: TeamState, val line: String, val teamLine: String?,
    val teamCode: String, val canRegister: Boolean, val canWithdraw: Boolean, val canLeaveTeam: Boolean,
    val canPickTeam: Boolean = false, val canPlaySolo: Boolean = false, val canCreateTeam: Boolean = false,
)

enum class JoinCheck { OK, BAD_CODE, NO_SUCH_TEAM, TEAM_FULL, OWN_TEAM }

/**
 * Where the host's saved registration stands at launch (RRNet `TournamentHost.LaunchState`, one case each): READY when
 * nothing is saved or it was resolved; otherwise the host shows [Registration.hostLaunchLine].
 */
enum class HostLaunchState { READY, WAITING_FOR_DOCUMENTS, CANCELLING_SAVED, HELD_RAID_TABLE_IN_USE, HELD_CANCEL_FAILED, HELD_NO_SYNC }

/** The fixed words of the host's tournament screens (staff-facing; buttons, dialogs, the booth display before OPEN). */
data class HostText(
    val modeRaid: String, val modeTournament: String,
    val format: String, val oneVOne: String, val twoVTwo: String,
    val open: String, val opening: String, val entrants: String, val bot: String,
    val remove: String, val removeMessage: String, val removeConfirm: String, val removeKeep: String,
    val cancel: String, val cancelTitle: String, val cancelMessage: String, val cancelConfirm: String, val cancelKeep: String,
    val cancelling: String, val cancelFailed: String,
    val idleTitle: String, val idleLine: String,
    /** Shown in place of the Raid JOIN CODE in PVP TOURNAMENT mode (the Raid table takes no new seats then). */
    val raidPaused: String,
    /** Under OPEN REGISTRATION after its write failed (nothing is open; OPEN can be pressed again). */
    val openFailed: String,
    /** Why OPEN REGISTRATION is greyed out while Ditto isn't running ([Registration.openLockLine]). */
    val openNoSync: String,
    /**
     * In place of the Raid JOIN CODE while the launch resolves the registration saved by the last launch (the seats are
     * paused then, and a phone is refused with `JOIN_REFUSAL_STARTING`, fix6).
     */
    val raidStarting: String,
    // START (phase 3).
    val start: String, val startTitle: String, val startMessage: String, val startConfirm: String, val startKeep: String,
    val starting: String, val startFailed: String, val startLocked: String,
    /** After START was pressed and the bracket was no longer full (the count changed under the host's finger). */
    val notFullAnyMore: String,
    val ladder: String, val champion: String, val championTbd: String,
    val cancelRunningMessage: String, val newTournament: String,
    // Matches (phase 4), filled in by [Match.host]: {a} / {b} / {name} are hero names, {n} seconds, {pa} / {pb} HP
    // percent, {m}:{ss} the match time left.
    val now: String, val seatReady: String, val seatWaiting: String, val seatBot: String,
    val nextMatch: String, val startMatch: String, val startingIn: String, val liveLine: String,
    val wins: String, val replayLine: String,
    /** The booth view's winner banner (phase 5): "{name} wins!". */
    val boothWins: String,
    // Phase 6, filled in by [Match.host], [Match.correctionSheet] and [Ladder.resumeCard]: {name} / {other} / {a} / {b}
    // are hero names, {m}:{ss} a clock rounded up, {format} "1V1" / "2V2", {n} players, {r} / {rounds} rounds.
    // Seats and FORFEIT (Decision 1).
    val seatNoShow: String, val seatWaited: String, val seatLost: String,
    val forfeitButton: String, val forfeitTitle: String, val forfeitMessage: String, val forfeitFinalMessage: String,
    val forfeitConfirm: String, val forfeitKeep: String,
    // RESTART MATCH (Decision 5).
    val restart: String, val restartTitle: String, val restartMessage: String, val restartConfirm: String,
    val restartKeep: String, val restartedLine: String,
    // Saving (Decision 3) and the forfeit result line.
    val saving: String, val stillSaving: String, val winsByForfeit: String,
    // CHANGE RESULT (Decision 4).
    val changeResult: String, val changeTitle: String, val changeWins: String, val changeAgain: String,
    val changeConfirmTitle: String, val changeConfirmWins: String, val changeConfirmAgain: String,
    val changeConfirm: String, val changeKeep: String,
    // The final's "{name} WINS" confirmation (final review M10, as [forfeitFinalMessage]).
    val changeConfirmFinalWins: String,
    // RESUME (Decision 6).
    val resumeTitle: String, val resumeLine: String, val resumeNext: String, val resumeInterrupted: String,
    val resume: String, val resuming: String,
    // 2v2 (phase 7, Decision 10), filled in by [Match.host] and [Match.correctionSheet]: {team} / {other} are team names
    // ("Vex & Mara"), so the verbs are plural. FORFEIT is per team.
    val forfeitTeamButton: String, val forfeitTeamTitle: String, val forfeitTeamMessage: String,
    val forfeitTeamFinalMessage: String, val teamWins: String, val teamWinsByForfeit: String,
    val changeTeamWins: String, val changeConfirmTeamWins: String, val changeConfirmTeamFinalWins: String,
    // The booth's ping graphs and pixel-art screens (protocol 13). [watchingStrip] has {n} / {cap}
    // ([Registration.watchingStripLine]); [championsLine] has {team} / {other}, hero names in 1v1
    // ([Ladder.championsLine]). [matchTitle] has {n}, the match's place in its round ([Ladder.matchNumber]): the live
    // stage's "ROUND 1 · MATCH 2". [bracketWin] tags the winning side of a played match on the booth's bracket.
    // [championTitle] heads the champion screen for one champion (1v1), [championsTitle] for a team (2v2).
    val pingNotLinked: String, val pingBluetooth: String, val pingBusy: String, val pingBot: String, val pingLegend: String,
    val watchingStrip: String, val waitingForPartner: String, val championsTitle: String, val championsLine: String,
    val matchTitle: String, val bracketWin: String, val championTitle: String,
)

/** The fixed words of a phone's tournament lobby (player-facing; RRNet `TourneyPhoneText`, android/app twin in Task 8). */
data class PhoneText(
    // registerTitle / withdrawTitle: "register" alone is renamed in the Objective-C header Swift reads.
    val heading: String, val empty: String, val registerTitle: String, val withdrawTitle: String,
    val noHero: String, val writeFailed: String,
    // 2v2 (Task 9): the team buttons, the code field's placeholder and spoken label, the line under a waiting code.
    val createTeamTitle: String, val joinTeamTitle: String, val playSoloTitle: String, val leaveTeamTitle: String,
    val codeLabel: String, val codeAccessibility: String, val giveCode: String,
    // Phase 3: the ladder screen's headings.
    val ladder: String, val yourPath: String, val allMatches: String, val upNext: String, val against: String,
    /** Spoken after the winner of a match ("Vex, won"), for VoiceOver / TalkBack. */
    val won: String,
    // Matches (phase 4): {name} / {a} / {b} are hero names, {n} seconds. [Ladder.phone] fills upCalled / upLive /
    // nowPlaying ([PhoneUp.line], [PhoneLadder.nowLine]); the match screen fills the rest.
    val youreUp: String, val upCalled: String, val upLive: String, val connecting: String, val readyWait: String,
    val startingIn: String, val youWon: String, val youLost: String, val replayed: String, val nowPlaying: String,
    // Watching (phase 5): {a} / {b} / {name} are hero names.
    val watch: String, val stopWatching: String, val watchFull: String, val watchWaiting: String,
    val watchingRow: String, val watchWins: String,
    /** A watched hit's card the phone's catalog doesn't know (final fix wave, M5). */
    val aCard: String,
    /** The header's Back label while watching, for VoiceOver / TalkBack (final fix wave, M5; the button says [stopWatching]). */
    val stopWatchingLabel: String,
    // Phase 6 (Decision 7): {name} / {a} / {b} are hero names. The forfeit result lines, the ladder's done-match line
    // for a forfeit ([LadderMatch.line]) and the line for my last match changed by the booth ([PhoneLadder.correctionLine]).
    val youWonForfeit: String, val youLostForfeit: String, val beatByForfeit: String,
    val resultChanged: String, val resultReplay: String,
    /** A 2v2 result line (phase 7): "{team} win" with the winning team's name ("Vex & Mara win"); my own team's is [youWon] / [youLost]. */
    val teamWins: String,
)

/** What a phone writes about its hero. */
data class EntryHero(
    val heroId: String, val name: String, val heroClass: String, val portraitId: Int,
    val peerKey: String, val deviceCode: String,
)

/**
 * Who is in a tournament, its 2v2 teams, the entry a phone writes, and every line of text the host and the phones show
 * about a registration. Pure and total: no function here throws (it is called from Swift through the
 * `TourneyHostRules` / `TourneyPhoneRules` adapters), and none calls a throwing phase 1 function.
 *
 * **Live entry:** same tournament, not withdrawn, not in the tournament's `removed`, and `rules` and `protocol` equal to
 * the tournament's (a tournament missing either matches nothing). The host counts the first [Bracket.MAX_PLAYERS] live
 * entries by `(registeredAtMs, playerId)`; the rest are over the limit. The count is always in players, in 2v2 too.
 *
 * **2v2 teams** are a code's creator (`teamCreator`, the entry that made it with CREATE A TEAM) and the other live entry
 * carrying the code that is **first in line** (`registeredAtMs`, then playerId: the order the host counts in;
 * [Teams.takeOrder]), and their members are named in that order on every screen, so both phones and the host show the same
 * "Team: Vex & Mara". The creator always keeps its team, whatever the clocks say. With [Registration.joinCheck] a third
 * phone can only carry a taken code through a race it couldn't see; the race is then settled by the place in line, so
 * (fix6) a counted taker always ranks ahead of one on the waiting list (a counted team is never broken by a waiting-list
 * entry), and because the place in line is the entry's own field, every device picks the same team wherever its 32 cut
 * falls (a phone missing some entries) and a team never changes when a place opens (fix5 M1/M2). The team counts
 * ([RegistrationView.teams]) once both are among the 32; until then the counted one reads PARTNER_ON_WAITING_LIST and the
 * one on the waiting list shows its team next to the FULL line. A third taker, counted or not, is
 * [RegistrationView.demoted] and clears its code. Phase 3 draws the bracket from [RegistrationView.teams] and pairs
 * [RegistrationView.toPair], not from [Teams.draw] over the 32 alone (which would split a code at the cut).
 *
 * **Times** are the phones' clocks, clamped by [nextEntry]: never below the tournament's `createdAt` (so the entry is
 * inside every subscription that holds the tournament) and never at or below a time the phone already sees (so a slow
 * clock can't jump ahead of an entry already on its screen).
 */
object Registration {
    /** A tournament older than this is never offered in the lobby (and is evicted). */
    const val MAX_AGE_MS = 24L * 60 * 60 * 1000

    /** Shown under a waiting team's code. */
    const val GIVE_CODE = "Give this code to your partner"

    fun view(t: TourneyDoc, entries: List<TourneyEntryDoc>): RegistrationView {
        val live = live(t, entries).sortedWith(compareBy({ it.registeredAtMs }, { it.playerId }))
        val accepted = live.take(Bracket.MAX_PLAYERS)
        val overLimit = live.drop(Bracket.MAX_PLAYERS)
        if (t.format != TourneyFormat.TWO_V_TWO) {
            return RegistrationView(t, accepted, overLimit, emptyList(), emptyList(), emptyList())
        }
        // A code's team is decided among every live taker, the waiting list too, by the creator and then the place in line
        // (fix6): the 32 cut only says whether the team is counted yet. The place in line is the counting order, so a
        // counted taker is always ahead of one on the waiting list, a team never changes when a place opens, and a phone
        // that misses a few entries (so the cut falls elsewhere) still picks the same team as the host.
        val split = splitTeams(live)
        val acceptedIds = accepted.map { it.playerId }.toSet()
        val teams = split.filter { team -> team.members.all { it in acceptedIds } }
        val inSplit = split.flatMap { it.members }.toSet()
        val inTeams = teams.flatMap { it.members }.toSet()
        val toPair = accepted.filter { it.playerId !in inTeams }.sortedBy { it.playerId }
        val byId = live.associateBy { it.playerId }
        val splitCodes = split.mapNotNull { team -> byId[team.members.first()]?.let { Teams.normalizeCode(it.teamCode) } }.toSet()
        // Counted and waiting-list entries alike (fix6): a third taker on the waiting list is told and clears its code, so
        // it never silently becomes a partner when a member leaves.
        val demoted = live.filter { it.playerId !in inSplit && Teams.normalizeCode(it.teamCode).let { c -> c.isNotEmpty() && c in splitCodes } }
            .map { it.playerId }.sorted()
        return RegistrationView(t, accepted, overLimit, teams, toPair, demoted)
    }

    /**
     * The count and how far it is from a full bracket, worded for the organiser (owner decision 2026-11-27). In players;
     * 2v2 brackets are named in teams. A negative count reads as 0, a count past 32 as 32 (the host counts 32 at most).
     */
    fun fillLine(registered: Int, format: TourneyFormat): String {
        val n = registered.coerceIn(0, Bracket.MAX_PLAYERS)
        if (n == 0) return "No one registered yet"
        val f = Bracket.fill(n, format)
        val head = "$n registered"
        if (f.full) {
            val ready = "$head · bracket of ${bracketName(f.nextSize, format)} ready"
            return if (f.atCapacity) "$ready · tournament full" else ready
        }
        val more = when (format) {
            TourneyFormat.ONE_V_ONE -> "${f.missing} more"
            TourneyFormat.TWO_V_TWO -> "${f.missing} more ${plural(f.missing, "player", "players")}"
        }
        return "$head · $more ${if (f.missing == 1) "fills" else "fill"} a bracket of ${bracketName(f.nextSize, format)}"
    }

    fun board(v: RegistrationView, balance: Balance): HostBoard {
        val t = v.tournament
        val two = t.format == TourneyFormat.TWO_V_TWO
        val teamsLine = if (!two || v.accepted.isEmpty()) null else listOfNotNull(
            v.teams.size.takeIf { it > 0 }?.let { "$it ${plural(it, "team", "teams")} ready" },
            v.toPair.size.takeIf { it > 0 }?.let { "$it solo ${plural(it, "player", "players")} (paired at the start)" },
        ).joinToString(" · ")
        val rows = v.accepted.map { en ->
            val team = if (two) teamOf(v, en.playerId) else null
            HostRow(en.playerId, heroName(en, balance), en.heroClass, en.portraitId, en.bot,
                if (two) hostTeamLine(v, en, balance) else "", overLimit = false, className = className(en.heroClass, balance),
                teamId = team?.id ?: "", teamName = team?.let { teamName(v, it, balance) } ?: "")
        } + v.overLimit.map { en ->
            HostRow(en.playerId, heroName(en, balance), en.heroClass, en.portraitId, en.bot,
                if (two) hostOverLimitLine(v, en, balance) else OVER_LIMIT, overLimit = true, className = className(en.heroClass, balance))
        }
        val fill = Bracket.fill(v.accepted.size, t.format)
        val trim = if (!fill.full && fill.smallerSize != null)
            ", or remove ${fill.over} to play a bracket of ${bracketName(fill.smallerSize, t.format)}" else ""
        val canStart = Ladder.canStart(v)
        return HostBoard(
            title = "${title(t.format)} · ${statusWord(t.status)}",
            countLine = fillLine(v.accepted.size, t.format) + trim,
            canStart = canStart,
            // Only a registration shows START or its locked line (a started host shows the ladder; Task 3 carry-over).
            startLine = if (v.accepted.isEmpty() || t.status != TourneyStatus.REGISTRATION) null
            else if (canStart) Ladder.estimate(v.accepted.size, t.format, balance) ?: hostText.startLocked
            else hostText.startLocked,
            teamsLine = teamsLine,
            solosLine = if (two) solosLine(v.toPair, balance) else null,
            steps = listOf(
                "Open Rune Raid on your phone",
                "Press TOURNAMENT",
                if (two) "Pick a hero, then CREATE A TEAM, JOIN A TEAM or PLAY SOLO" else "Pick a hero and press REGISTER",
            ),
            rows = rows,
        )
    }

    /**
     * Tournaments a phone may see, all created within [MAX_AGE_MS], newest first: REGISTRATION with the host in presence
     * or this phone live in it (a host that has gone leaves its document at `registration` forever; keeping one this
     * phone is in avoids flicker on a presence blip), RUNNING with the host in presence or this phone an entrant of the
     * frozen bracket, DONE only for an entrant. A started card is `mine` when this phone is an entrant, never joinable,
     * and its line is [Ladder.lobbyLine]. A REGISTRATION document is dropped when the same host has any newer document
     * unless this phone has a live entry in them. A registration that isn't joinable (another rules or protocol): "Needs update".
     */
    fun lobby(
        tournaments: List<TourneyDoc>, entries: List<TourneyEntryDoc>, myPlayerId: String,
        myRules: Int, myProtocol: Int, inPresence: Set<String>, nowMs: Long,
    ): List<LobbyItem> = tournaments
        .filter { it.createdAtMs >= nowMs - MAX_AGE_MS }
        .let { fresh ->
            // A host runs one tournament at a time: its REGISTRATION documents are kept only if they are its newest document of any status (cancelled, running, done count) (createdAt,
            // ties by the larger id), unless this phone is an entrant of an older one. A phone can still hold an earlier
            // tournament in its pre-cancel version. RUNNING / DONE documents are never dropped (they are my ladder).
            val newest = fresh.groupBy { it.hostPeerKey }
                .mapValues { (_, l) -> l.maxWith(compareBy<TourneyDoc> { it.createdAtMs }.thenBy { it.tournamentId }).tournamentId }
            val myOpen = entries.filter { it.playerId == myPlayerId && !it.withdrawn }.map { it.tournamentId }.toSet()
            fresh.filter { it.status != TourneyStatus.REGISTRATION || newest[it.hostPeerKey] == it.tournamentId || it.tournamentId in myOpen }
        }
        .mapNotNull { t ->
            when (t.status) {
                TourneyStatus.REGISTRATION -> {
                    val v = view(t, entries)
                    val mine = (v.accepted + v.overLimit).any { it.playerId == myPlayerId }
                    if (t.hostPeerKey !in inPresence && !mine) return@mapNotNull null
                    val joinable = joinable(t, myRules, myProtocol)
                    LobbyItem(
                        tournamentId = t.tournamentId, format = t.format, title = title(t.format), place = place(t),
                        line = if (joinable) fillLine(v.accepted.size, t.format) else "Needs update",
                        joinable = joinable, mine = mine, createdAtMs = t.createdAtMs,
                    )
                }
                TourneyStatus.RUNNING, TourneyStatus.DONE -> {
                    val mine = myPlayerId in t.entrants
                    if (t.status == TourneyStatus.DONE && !mine) return@mapNotNull null
                    if (t.status == TourneyStatus.RUNNING && t.hostPeerKey !in inPresence && !mine) return@mapNotNull null
                    LobbyItem(
                        tournamentId = t.tournamentId, format = t.format, title = title(t.format), place = place(t),
                        line = Ladder.lobbyLine(t) ?: "Started", joinable = false, mine = mine,
                        createdAtMs = t.createdAtMs, stage = t.status,
                    )
                }
                TourneyStatus.CANCELLED -> null
            }
        }
        .sortedWith(compareByDescending<LobbyItem> { it.createdAtMs }.thenBy { it.tournamentId })

    /**
     * This phone's own entry. The line carries no count: the lobby card's `line` shows the fill above it.
     *
     * [entries] is not read: everything comes from [v] (built from the same entries), and a phone's entry that is not
     * live (withdrawn, another version) reads as no entry. The parameter stays so the RRNet `TourneyPhoneRules`
     * signature (Task 5) and phase 3, which may show the phone's own withdrawn entry, need no change.
     *
     * An entry over the 32 limit is a waiting list: FULL, but it can withdraw, and it is REGISTERED as soon as a place
     * ahead of it opens (the count is recomputed from the entries every time). In 2v2 it keeps its team next to the FULL
     * line (fix6): its code and team line, LEAVE TEAM while it carries a code, and DEMOTED (the phone clears its code)
     * when two others hold its code.
     *
     * Once 32 are counted, only a registered player can still take a code (a phone with no entry reads "This tournament
     * is full."), so a waiting code's line says so ([FULL_WAITING]).
     */
    fun status(v: RegistrationView, entries: List<TourneyEntryDoc>, myPlayerId: String, myRules: Int, myProtocol: Int): PhoneStatus {
        val t = v.tournament
        when (t.status) {
            TourneyStatus.CANCELLED -> return closed(EntryState.CLOSED, "This tournament was cancelled.")
            TourneyStatus.RUNNING -> return closed(EntryState.CLOSED, "This tournament has started.")
            TourneyStatus.DONE -> return closed(EntryState.CLOSED, "This tournament is over.")
            TourneyStatus.REGISTRATION -> Unit
        }
        if (!joinable(t, myRules, myProtocol)) {
            // An entry written before this phone was updated is still counted by the host (it matches the tournament's
            // versions): it can be withdrawn, so its place is never stuck (fix5 N1). The withdrawal carries this
            // phone's versions, so it stops being live either way.
            val counted = (v.accepted + v.overLimit).any { it.playerId == myPlayerId }
            if (counted) return closed(EntryState.NEEDS_UPDATE, NEEDS_UPDATE_ENTERED).copy(canWithdraw = true)
            return closed(EntryState.NEEDS_UPDATE, "Update Rune Raid on this phone and the host to enter this tournament.")
        }
        if (myPlayerId in t.removed) return closed(EntryState.REMOVED, "The organiser removed your entry. Ask at the booth.")
        val two = t.format == TourneyFormat.TWO_V_TWO
        val me = v.accepted.firstOrNull { it.playerId == myPlayerId }
        if (me == null) {
            val place = v.overLimit.indexOfFirst { it.playerId == myPlayerId }
            if (place >= 0) {
                val inLine = if (v.overLimit.size == 1) "You're next in line if a place opens."
                else "You're number ${place + 1} in line if places open."
                val waiting = v.overLimit[place]
                val (teamState, teamLine) = if (two) teamStatus(v, waiting, counted = false) else TeamState.NONE to null
                val holdsCode = teamState == TeamState.TEAM || teamState == TeamState.WAITING_FOR_PARTNER
                return PhoneStatus(EntryState.FULL, teamState, "$FULL $inLine", teamLine,
                    if (holdsCode) Teams.normalizeCode(waiting.teamCode) else "",
                    canRegister = false, canWithdraw = true, canLeaveTeam = holdsCode)
            }
            if (v.accepted.size >= Bracket.MAX_PLAYERS) return closed(EntryState.FULL, FULL)
            val how = if (two) "Pick a hero, then make a team, join one or play solo." else "Pick a hero and press REGISTER."
            return PhoneStatus(EntryState.NOT_REGISTERED, TeamState.NONE, how, null, "",
                canRegister = true, canWithdraw = false, canLeaveTeam = false, canPickTeam = two, canPlaySolo = two, canCreateTeam = two)
        }
        val line = "You're in."
        if (!two) return PhoneStatus(EntryState.REGISTERED, TeamState.NONE, line, null, "",
            canRegister = false, canWithdraw = true, canLeaveTeam = false)
        val code = Teams.normalizeCode(me.teamCode)
        val (teamState, teamLine) = teamStatus(v, me, counted = true)
        val inTeam = teamState == TeamState.TEAM || teamState == TeamState.WAITING_FOR_PARTNER ||
            teamState == TeamState.PARTNER_ON_WAITING_LIST
        val waiting = teamState == TeamState.WAITING_FOR_PARTNER || teamState == TeamState.PARTNER_ON_WAITING_LIST
        val mayPick = teamState != TeamState.TEAM
        return PhoneStatus(EntryState.REGISTERED, teamState, line, teamLine, if (inTeam) code else "",
            canRegister = false, canWithdraw = true, canLeaveTeam = inTeam,
            canPickTeam = mayPick, canPlaySolo = mayPick && teamState != TeamState.SOLO,
            canCreateTeam = mayPick && !waiting)
    }

    /**
     * Before a phone writes a code it was given: BAD_CODE (not 4 letters A to Z), NO_SUCH_TEAM (4 letters, but one is
     * outside the code alphabet, so no team can have it: "KHAB"), OWN_TEAM (my live entry already carries it),
     * NO_SUCH_TEAM (no other live entry carries it), TEAM_FULL (two others carry it), else OK. Live entries over the 32
     * limit count as carrying their code (a waiting-list creator can still be joined), and [status] agrees: a counted
     * entry whose only partner is over the limit reads PARTNER_ON_WAITING_LIST, never "waiting for your partner", so the
     * code is offered to nobody else. A race the phone couldn't see ends DEMOTED, with the spec's line; the phone then
     * clears its code (the clients' `leaveFullTeams`), so retyping it reads TEAM_FULL like any other full team.
     */
    fun joinCheck(v: RegistrationView, typed: String, myPlayerId: String): JoinCheck {
        val code = Teams.normalizeCode(typed)
        if (code.isEmpty()) {
            val letters = typed.trim().uppercase()
            return if (letters.length == Teams.CODE_LENGTH && letters.all { it in 'A'..'Z' }) JoinCheck.NO_SUCH_TEAM else JoinCheck.BAD_CODE
        }
        val carrying = (v.accepted + v.overLimit).filter { Teams.normalizeCode(it.teamCode) == code }
        if (carrying.any { it.playerId == myPlayerId }) return JoinCheck.OWN_TEAM
        val others = carrying.count { it.playerId != myPlayerId }
        return when {
            others == 0 -> JoinCheck.NO_SUCH_TEAM
            others >= 2 -> JoinCheck.TEAM_FULL
            else -> JoinCheck.OK
        }
    }

    fun joinLine(c: JoinCheck): String? = when (c) {
        JoinCheck.BAD_CODE -> "A team code is 4 letters."
        JoinCheck.NO_SUCH_TEAM -> "No team with that code."
        JoinCheck.TEAM_FULL -> "That team is already full."
        JoinCheck.OK, JoinCheck.OWN_TEAM -> null
    }

    /**
     * A code no entry of this tournament carries now (any state). A withdrawal or LEAVE TEAM clears the entry's code, so
     * a code nobody carries any more can be issued again (18⁴ codes; one tournament has a few dozen entries at most).
     */
    fun newTeamCode(v: RegistrationView, entries: List<TourneyEntryDoc>, seed: Long): String =
        Teams.makeCode(SeededRng(seed), takenCodes(v, entries))

    /**
     * [count] codes for one batch (the host's test bots' prebuilt teams): each is a code no entry of this tournament
     * carries now, and they all differ. The first is [newTeamCode]'s for the same seed. [count] ≤ 0 gives none.
     */
    fun newTeamCodes(v: RegistrationView, entries: List<TourneyEntryDoc>, count: Int, seed: Long): List<String> {
        val taken = takenCodes(v, entries).toMutableSet()
        val rng = SeededRng(seed)
        return List(count.coerceAtLeast(0)) { Teams.makeCode(rng, taken).also { taken += it } }
    }

    private fun takenCodes(v: RegistrationView, entries: List<TourneyEntryDoc>): Set<String> =
        entries.filter { it.tournamentId == v.tournament.tournamentId }
            .map { Teams.normalizeCode(it.teamCode) }.filter { it.isNotEmpty() }.toSet()

    /**
     * The full entry a phone writes (one per device: REGISTER, a hero or team change, WITHDRAW all rewrite the same
     * document). `registeredAtMs` is kept from a previous entry that is not withdrawn, else now; `teamAtMs` is kept
     * when the normalised code is unchanged and the previous entry was not withdrawn, else now. A withdrawal clears the
     * code, so registering again never silently rejoins an old team. A previous entry for another tournament or
     * player counts as none. [teamCode] null keeps the previous live entry's code (a hero change), else "".
     *
     * [createsTeam]: CREATE A TEAM wrote this code, so the entry is its `teamCreator` (kept while the code is kept;
     * false with no code or another code).
     *
     * [view] (the tournament as this phone sees it; null = no clamp, tests only) clamps the phone's clock: a new
     * `registeredAtMs` is at least the tournament's `createdAt` and later than every other live entry's this phone sees;
     * a new `teamAtMs` is at least `createdAt` and later than every other live entry carrying the same code. A kept time
     * is raised to `createdAt` if it is below it. So a phone whose clock is behind never writes below any device's
     * subscription cutoff for a live tournament, and never jumps ahead of an entry already on its screen.
     */
    fun nextEntry(
        previous: TourneyEntryDoc?, tournamentId: String, playerId: String, hero: EntryHero, teamCode: String?,
        withdrawn: Boolean, rules: Int, protocol: Int, nowMs: Long,
        view: RegistrationView? = null, createsTeam: Boolean = false,
    ): TourneyEntryDoc {
        val prev = previous?.takeIf { it.tournamentId == tournamentId && it.playerId == playerId && !it.withdrawn }
        val code = if (withdrawn) "" else Teams.normalizeCode(teamCode ?: prev?.teamCode ?: "")
        val sameCode = prev != null && Teams.normalizeCode(prev.teamCode) == code
        val t = view?.tournament?.takeIf { it.tournamentId == tournamentId }
        val floor = t?.createdAtMs ?: Long.MIN_VALUE
        val others = if (t == null) emptyList() else (view.accepted + view.overLimit).filter { it.playerId != playerId }
        val registeredAt = prev?.registeredAtMs?.coerceAtLeast(floor)
            ?: maxOf(nowMs, floor, (others.maxOfOrNull { it.registeredAtMs } ?: Long.MIN_VALUE) + 1)
        val teamAt = if (sameCode) prev!!.teamAtMs.coerceAtLeast(floor) else maxOf(nowMs, floor,
            (others.filter { code.isNotEmpty() && Teams.normalizeCode(it.teamCode) == code }.maxOfOrNull { it.teamAtMs }
                ?: Long.MIN_VALUE) + 1)
        return TourneyEntryDoc(
            tournamentId = tournamentId, playerId = playerId,
            heroId = hero.heroId, name = hero.name, heroClass = hero.heroClass, portraitId = hero.portraitId,
            peerKey = hero.peerKey, deviceCode = hero.deviceCode,
            registeredAtMs = registeredAt,
            withdrawn = withdrawn, rules = rules, protocol = protocol,
            teamCode = code,
            teamAtMs = teamAt,
            bot = false,
            teamCreator = code.isNotEmpty() && (createsTeam || (sameCode && prev!!.teamCreator)),
        )
    }

    // ---- the phone's screen (player-facing) ----

    val phoneText = PhoneText(
        heading = "TOURNAMENTS",
        empty = "No tournament open right now. Ask at the booth.",
        registerTitle = "REGISTER", withdrawTitle = "WITHDRAW",
        noHero = NO_HERO_LINE,
        writeFailed = "Could not save your entry. Try again.",
        createTeamTitle = "CREATE A TEAM", joinTeamTitle = "JOIN A TEAM", playSoloTitle = "PLAY SOLO", leaveTeamTitle = "LEAVE TEAM",
        codeLabel = "TEAM CODE", codeAccessibility = "Team code", giveCode = GIVE_CODE,
        ladder = "LADDER", yourPath = "YOUR PATH", allMatches = "ALL MATCHES", upNext = "Up next", against = "against", won = "won",
        youreUp = "YOU'RE UP",
        upCalled = "Your match against {name} is next. Stay close to the booth.",
        upLive = "Your match against {name} is on.",
        connecting = "Connecting to the host…", readyWait = "Ready. The host starts the match.",
        startingIn = "Starting in {n}", youWon = "You won!", youLost = "You lost.",
        replayed = "A tie. The match will be replayed.", nowPlaying = "Now playing: {a} against {b}",
        watch = "WATCH", stopWatching = "STOP WATCHING", watchFull = "Watching is full. We'll keep trying.",
        watchWaiting = "No match is on. The next one starts soon.", watchingRow = "Watching: {a} against {b}",
        watchWins = "{name} wins!", aCard = "a card", stopWatchingLabel = "Stop watching",
        youWonForfeit = "You win: {name} forfeited.", youLostForfeit = "This match went to {name} by forfeit.",
        beatByForfeit = "{a} beat {b} by forfeit",
        resultChanged = "The booth changed your last result: {a} beat {b}.",
        resultReplay = "The booth will replay your last match.",
        teamWins = "{team} win",
    )

    /**
     * The team code field as the player types: upper-cased, letters A to Z only, at most [Teams.CODE_LENGTH] (as the
     * Raid CODE field), so "kh at" reads KHAT. Whether it is a code is [joinCheck]'s call ("A team code is 4 letters.", or "No team with that code." for 4 letters outside the code alphabet).
     */
    fun typedCode(raw: String): String = raw.uppercase().filter { it in 'A'..'Z' }.take(Teams.CODE_LENGTH)

    /**
     * The phone's status with its hero shelf taken into account: with no hero selected a phone that could register is
     * told to pick or make one and can't press REGISTER (nor CREATE A TEAM, JOIN A TEAM or PLAY SOLO). Every other state keeps its line (being in, the waiting list,
     * removed, closed and needs update don't depend on the shelf).
     */
    fun withHero(s: PhoneStatus, hasHero: Boolean): PhoneStatus =
        if (hasHero || s.state != EntryState.NOT_REGISTERED) s
        else s.copy(line = NO_HERO_LINE, canRegister = false, canPickTeam = false, canPlaySolo = false, canCreateTeam = false)

    // ---- the host's screen (staff-facing) ----

    val hostText = HostText(
        modeRaid = "RAID", modeTournament = "PVP TOURNAMENT",
        format = "FORMAT", oneVOne = "1V1", twoVTwo = "2V2",
        open = "OPEN REGISTRATION", opening = "Opening the registration…", entrants = "ENTRANTS", bot = "BOT",
        // The removal is keyed by player id (fix5 N5): CLEAR PLAYERS FROM DEVICE gives the phone a new id, so the words
        // promise only that this entry is out.
        remove = "REMOVE", removeMessage = "This entry can't come back into this tournament. This can't be undone.",
        removeConfirm = "Remove", removeKeep = "Keep",
        cancel = "CANCEL TOURNAMENT", cancelTitle = "Cancel this tournament?",
        cancelMessage = "Every phone sees it was cancelled. Entries are kept for 24 hours, then removed.",
        cancelConfirm = "Cancel tournament", cancelKeep = "Keep it open",
        cancelling = "Cancelling the tournament…",
        cancelFailed = "Could not cancel the tournament. Press CANCEL TOURNAMENT again.",
        idleTitle = "PVP TOURNAMENT", idleLine = "Pick 1V1 or 2V2, then OPEN REGISTRATION",
        raidPaused = "Raid is paused during the tournament",
        openFailed = "Could not open the registration. Press OPEN REGISTRATION again.",
        openNoSync = "Waiting for sync to start. Relaunch the host if this stays.",
        raidStarting = "Raid opens once the last registration is closed",
        start = "START TOURNAMENT", startTitle = "Start the tournament?",
        startMessage = "Registration closes and the bracket is drawn. Nobody can join, leave or change hero after this.",
        startConfirm = "Start", startKeep = "Not yet", starting = "Starting the tournament…",
        startFailed = "Could not start the tournament. Press START TOURNAMENT again.",
        startLocked = "Fill the bracket to start", notFullAnyMore = "The bracket is no longer full.",
        ladder = "LADDER", champion = "CHAMPION", championTbd = "To be decided",
        cancelRunningMessage = "Every phone sees it was cancelled. The bracket is kept for 24 hours, then removed.",
        newTournament = "NEW TOURNAMENT",
        now = "NOW: {a} against {b}",
        seatReady = "{name} · ready", seatWaiting = "{name} · not here yet", seatBot = "{name} · bot",
        nextMatch = "NEXT MATCH", startMatch = "START MATCH", startingIn = "Starting in {n}",
        liveLine = "{a} {pa}% · {b} {pb}% · {m}:{ss} left",
        wins = "{name} wins", replayLine = "A tie. The match will be replayed.",
        boothWins = "{name} wins!",
        seatNoShow = "{name}: not here yet · {m}:{ss}", seatWaited = "{name}: not here yet · {m}:{ss} waited",
        seatLost = "{name}: connection lost",
        forfeitButton = "FORFEIT {name}", forfeitTitle = "{name} forfeits?",
        forfeitMessage = "{other} goes through to the next round.", forfeitFinalMessage = "{other} wins the tournament.",
        forfeitConfirm = "FORFEIT", forfeitKeep = "KEEP WAITING",
        restart = "RESTART MATCH", restartTitle = "Restart this match?",
        restartMessage = "Both heroes start again at full health.",
        restartConfirm = "RESTART", restartKeep = "KEEP PLAYING",
        restartedLine = "This match starts again from the beginning.",
        saving = "Saving the result…", stillSaving = "Still saving. Keep the iPad on; the result is kept.",
        winsByForfeit = "{name} wins by forfeit",
        changeResult = "CHANGE RESULT", changeTitle = "Change {a} against {b}",
        changeWins = "{name} WINS", changeAgain = "PLAY AGAIN",
        changeConfirmTitle = "Change the result?",
        changeConfirmWins = "{name} goes through instead.", changeConfirmAgain = "The match is played again.",
        changeConfirm = "CHANGE", changeKeep = "KEEP RESULT",
        changeConfirmFinalWins = "{name} wins the tournament instead.",
        resumeTitle = "A TOURNAMENT IS RUNNING", resumeLine = "{format} · {n} players · round {r} of {rounds}",
        resumeNext = "Next: {a} against {b}", resumeInterrupted = "{a} against {b} was playing and will start again.",
        resume = "RESUME", resuming = "Resuming…",
        forfeitTeamButton = "FORFEIT {team}", forfeitTeamTitle = "{team} forfeit?",
        forfeitTeamMessage = "{other} go through to the next round.", forfeitTeamFinalMessage = "{other} win the tournament.",
        teamWins = "{team} win", teamWinsByForfeit = "{team} win by forfeit",
        changeTeamWins = "{team} WIN", changeConfirmTeamWins = "{team} go through instead.",
        changeConfirmTeamFinalWins = "{team} win the tournament instead.",
        pingNotLinked = "not linked", pingBluetooth = "Bluetooth only: no ping", pingBusy = "no ping (busy)", pingBot = "BOT",
        pingLegend = "Ping, round trip to this iPad, last 60 s",
        watchingStrip = "WATCHING ({n} of {cap})", waitingForPartner = "WAITING FOR A PARTNER",
        championsTitle = "CHAMPIONS", championsLine = "{team} beat {other} in the final",
        matchTitle = "MATCH {n}", bracketWin = "WIN", championTitle = "CHAMPION",
    )

    /** The booth strip's "WATCHING (2 of 4)": phones watching now and the watch cap. */
    fun watchingStripLine(n: Int, cap: Int): String =
        hostText.watchingStrip.replace("{n}", n.toString()).replace("{cap}", cap.toString())

    /** What the host shows while its saved registration is unresolved; null when READY. */
    fun hostLaunchLine(state: HostLaunchState): String? = when (state) {
        HostLaunchState.READY -> null
        HostLaunchState.WAITING_FOR_DOCUMENTS, HostLaunchState.CANCELLING_SAVED -> "Finishing the last registration…"
        HostLaunchState.HELD_RAID_TABLE_IN_USE -> "Waiting for the Raid table to empty to resume the open registration."
        // fix6 P5: the host keeps trying every few seconds, with the Raid seats paused until it is closed.
        HostLaunchState.HELD_CANCEL_FAILED, HostLaunchState.HELD_NO_SYNC ->
            "Could not close the last registration yet. Trying again; relaunch the host if this stays."
    }

    /**
     * Why the RAID | PVP TOURNAMENT switch is greyed out, or null when it isn't. Mirrors RRNet
     * `TournamentHost.canSwitchMode`: an unresolved saved registration first (its [hostLaunchLine]), then an open
     * registration, then (only when leaving RAID) a Raid table in use. Going back to RAID never needs the table idle.
     * [tournamentRunning] (phase 3: the host's tournament has started) is checked after the launch line and before an
     * open registration: CANCEL TOURNAMENT is the only way back to RAID until phase 6.
     */
    fun modeLockLine(
        registrationOpen: Boolean, raidTableInUse: Boolean, inRaid: Boolean, launch: HostLaunchState,
        tournamentRunning: Boolean = false,
    ): String? =
        hostLaunchLine(launch)
            ?: if (tournamentRunning) "Cancel the tournament first"
            else if (registrationOpen) "Cancel the registration first"
            else if (inRaid && raidTableInUse) RAID_IN_USE
            else null

    /**
     * Why OPEN REGISTRATION is greyed out by the Raid table, or null when it isn't: the same rule and line as leaving RAID
     * ([modeLockLine]), because a registration needs an idle Raid table however the host got to PVP TOURNAMENT (a phone
     * seated before the switch, or before a hand CANCEL). An unresolved saved registration is said by [hostLaunchLine].
     * [syncRunning] false (Ditto not started yet, or it failed to start): [HostText.openNoSync], so the button is never
     * greyed, or pressed, with nothing said (fix5 N4).
     */
    fun openLockLine(raidTableInUse: Boolean, syncRunning: Boolean = true): String? =
        if (raidTableInUse) RAID_IN_USE else if (!syncRunning) hostText.openNoSync else null

    /** The REMOVE question; a blank name reads "this player". */
    fun removeTitle(name: String): String = "Remove ${name.trim().ifEmpty { "this player" }} from the tournament?"

    // ---- helpers ----

    private const val OVER_LIMIT = "Over the limit of 32"
    private const val RAID_IN_USE = "Finish or leave the raid first"
    /** A DEMOTED entry's team line; the phone keeps it as its notice once it has cleared the code. */
    const val DEMOTED_LINE = "That team is already full. You're registered solo."
    private const val FULL = "This tournament is full."
    /**
     * After a waiting code once 32 are counted (fix6 Q2): a phone with no entry can't take it any more, and one on the
     * waiting list has no JOIN A TEAM (fix6b), so only a counted entry can.
     */
    const val FULL_WAITING = "The tournament is full: only a player already in the 32 can join you"
    private const val NEEDS_UPDATE_ENTERED =
        "This phone and the host run different versions of Rune Raid. Update both to play, or WITHDRAW to free your place."
    private const val NO_NAME = "Hero"
    private const val NO_HERO_LINE = "Pick or make a hero first."

    /**
     * Live entries of [t], one per player. A repeated document for one player (an observer passing a duplicate) picks
     * the same winner on every device, whatever the order: a live one over one that isn't, then the later
     * registeredAt, then the later teamAt, then the field values themselves.
     */
    private fun live(t: TourneyDoc, entries: List<TourneyEntryDoc>): List<TourneyEntryDoc> {
        if (t.rules == null || t.protocol == null) return emptyList()
        fun isLive(e: TourneyEntryDoc) = !e.withdrawn && e.playerId !in t.removed && e.rules == t.rules && e.protocol == t.protocol
        val winner = compareBy<TourneyEntryDoc>({ isLive(it) }, { it.registeredAtMs }, { it.teamAtMs },
            { it.heroId }, { it.name }, { it.heroClass }, { it.portraitId }, { it.teamCode }, { it.peerKey }, { it.deviceCode }, { it.bot },
            { it.teamCreator })
        return entries.filter { it.tournamentId == t.tournamentId }
            .groupBy { it.playerId }.values
            .mapNotNull { it.maxWithOrNull(winner) }
            .filter(::isLive)
    }

    /** The hero's name; a blank name falls back to the class's name, an empty or unknown class to "Hero". */
    internal fun heroName(e: TourneyEntryDoc, balance: Balance): String =
        e.name.takeIf { it.isNotBlank() } ?: className(e.heroClass, balance)

    internal fun className(id: String, balance: Balance): String =
        balance.classes.firstOrNull { it.id == id && id.isNotEmpty() }?.name?.takeIf { it.isNotBlank() } ?: NO_NAME

    private fun joinable(t: TourneyDoc, myRules: Int, myProtocol: Int) = t.rules == myRules && t.protocol == myProtocol

    private fun closed(state: EntryState, line: String) =
        PhoneStatus(state, TeamState.NONE, line, null, "", canRegister = false, canWithdraw = false, canLeaveTeam = false)

    private fun title(f: TourneyFormat) = "PVP TOURNAMENT · ${TourneyDocs.formatWire(f).uppercase()}"

    private fun statusWord(s: TourneyStatus) = when (s) {
        TourneyStatus.REGISTRATION -> "REGISTRATION OPEN"
        TourneyStatus.RUNNING -> "STARTED"
        TourneyStatus.DONE -> "OVER"
        TourneyStatus.CANCELLED -> "CANCELLED"
    }

    /** "Table 4 · DevCon", either part may be empty; the host's name when both are. */
    private fun place(t: TourneyDoc): String =
        listOf(t.tableLabel, t.eventName).filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { t.hostName }

    /** A bracket size in players, named in players (1v1) or teams (2v2). */
    private fun bracketName(players: Int, f: TourneyFormat) = when (f) {
        TourneyFormat.ONE_V_ONE -> "$players"
        TourneyFormat.TWO_V_TWO -> "${players / 2} teams"
    }

    private fun plural(n: Int, one: String, many: String) = if (n == 1) one else many

    private fun teamOf(v: RegistrationView, playerId: String): TourneyTeam? = v.teams.firstOrNull { playerId in it.members }

    /** The codes' teams among every live entry ([view]'s rule): creator first, then the place in line. */
    private fun splitTeams(live: List<TourneyEntryDoc>): List<TourneyTeam> = Teams.prebuilt(live.map(::takerOf)).first

    /** The team [playerId] holds among every live entry (counted or not), or null. */
    private fun splitTeamOf(v: RegistrationView, playerId: String): TourneyTeam? =
        splitTeams(v.accepted + v.overLimit).firstOrNull { playerId in it.members }

    /** The two hero names in the order they hold the code (the creator, then the place in line). */
    private fun teamName(v: RegistrationView, team: TourneyTeam, balance: Balance): String =
        (v.accepted + v.overLimit).filter { it.playerId in team.members }
            .sortedWith(compareBy(Teams.takeOrder, ::takerOf))
            .let { ordered -> TeamName.of(ordered.map { heroName(it, balance) }) }

    /** A taker's place for a code: the creator flag, then the place in line ((registeredAtMs, playerId), as counted). */
    private fun takerOf(e: TourneyEntryDoc) = TourneyEntry(e.playerId, e.heroClass, e.teamCode, e.registeredAtMs, e.teamCreator)

    /**
     * The team line of [me], a live 2v2 entry ([counted]: among the 32, else on the waiting list). A code two others
     * hold: DEMOTED. A counted team: TEAM. A team with one member on the waiting list: the counted one reads
     * PARTNER_ON_WAITING_LIST (the code is offered to nobody else), the one on the waiting list reads its TEAM (its FULL
     * line says it waits). A code alone: WAITING_FOR_PARTNER, said with [FULL_WAITING] once 32 are counted. No code:
     * SOLO when counted, no team line on the waiting list.
     */
    private fun teamStatus(v: RegistrationView, me: TourneyEntryDoc, counted: Boolean): Pair<TeamState, String?> {
        val code = Teams.normalizeCode(me.teamCode)
        val team = splitTeamOf(v, me.playerId)
        return when {
            me.playerId in v.demoted -> TeamState.DEMOTED to DEMOTED_LINE
            team != null && (team in v.teams || !counted) -> TeamState.TEAM to "Team: ${teamName(v, team, Balance.default)}"
            team != null -> TeamState.PARTNER_ON_WAITING_LIST to "Your partner is on the waiting list · code $code"
            code.isNotEmpty() -> TeamState.WAITING_FOR_PARTNER to
                if (v.accepted.size >= Bracket.MAX_PLAYERS) "Waiting for your partner · code $code · $FULL_WAITING"
                else "Waiting for your partner · code $code"
            counted -> TeamState.SOLO to "Solo: we'll pair you with another class if we can."
            else -> TeamState.NONE to null
        }
    }

    private fun hostTeamLine(v: RegistrationView, en: TourneyEntryDoc, balance: Balance): String {
        val team = teamOf(v, en.playerId)
        val code = Teams.normalizeCode(en.teamCode)
        return when {
            en.playerId in v.demoted -> "Solo (team was full)"
            team != null -> "Team: ${teamName(v, team, balance)}"
            splitTeamOf(v, en.playerId) != null -> "Partner on the waiting list · $code"
            code.isNotEmpty() -> "Waiting for a partner · $code"
            else -> "Solo"
        }
    }

    /** A waiting-list 2v2 row: the limit, then what its phone shows about its team (fix6b), so the host can answer. */
    private fun hostOverLimitLine(v: RegistrationView, en: TourneyEntryDoc, balance: Balance): String {
        val code = Teams.normalizeCode(en.teamCode)
        val team = splitTeamOf(v, en.playerId)
        val part = when {
            en.playerId in v.demoted -> "Solo (team was full)"
            team != null -> "Team: ${teamName(v, team, balance)}"
            code.isNotEmpty() -> "Waiting for a partner · $code"
            else -> null
        }
        return if (part == null) OVER_LIMIT else "$OVER_LIMIT · $part"
    }

    /** "Solos: 3 Warrior · 1 Mage · 2 Cleric" in balance order (an empty or unknown class counts as "Hero", last); null with none. */
    private fun solosLine(toPair: List<TourneyEntryDoc>, balance: Balance): String? {
        if (toPair.isEmpty()) return null
        val counts = toPair.groupingBy { it.heroClass }.eachCount()
        val known = balance.classes.filter { (counts[it.id] ?: 0) > 0 }.map { "${counts[it.id]} ${it.name}" }
        val knownIds = balance.classes.map { it.id }.toSet()
        val unknown = counts.filterKeys { it.isEmpty() || it !in knownIds }.values.sum()
        return "Solos: " + (known + listOfNotNull(unknown.takeIf { it > 0 }?.let { "$it $NO_NAME" })).joinToString(" · ")
    }
}
