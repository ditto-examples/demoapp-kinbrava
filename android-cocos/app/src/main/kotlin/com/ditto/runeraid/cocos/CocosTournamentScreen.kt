package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.BackPlace
import com.ditto.runeraid.net.HeroCharacter
import com.ditto.runeraid.net.PermissionText
import com.ditto.runeraid.net.TeamCodeKey
import com.ditto.runeraid.net.TournamentUiState
import com.ditto.runeraid.net.TourneyMatchStep
import com.ditto.runeraid.net.TourneyMatchView
import com.ditto.runeraid.net.TourneyWatchPhase
import com.ditto.runeraid.tournament.EntryState
import com.ditto.runeraid.tournament.LadderMatch
import com.ditto.runeraid.tournament.LadderState
import com.ditto.runeraid.tournament.LobbyItem
import com.ditto.runeraid.tournament.PhoneLadder
import com.ditto.runeraid.tournament.PhoneStatus
import com.ditto.runeraid.tournament.Registration
import com.ditto.runeraid.tournament.Side
import com.ditto.runeraid.tournament.TeamState
import com.ditto.runeraid.tournament.TourneyFormat
import com.ditto.runeraid.tournament.TourneyStatus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The PvP Tournament page as the Cocos page draws it (twin of RRNet `TournamentLobbyView`, `TournamentLadderView`,
 * `TourneyMatchCard`, `TourneyWatchScreen` and the retired Compose `TournamentScreens.kt`): one stacked column of blocks,
 * in order, that C++ (`player::tournamentPage` in TournamentPage.cpp) draws and reports taps on. Every word is the shared
 * [Registration] / `Ladder` / `Watch` text (`phoneText`, and the clients' lines); every rule is the clients' or
 * [TeamCodeKey]'s. Pure, so the JVM tests read the JSON.
 *
 * `{"view":…, "duel":…, "back":{"shown","word","spoken"}, "blocks":[…]}`. `view`: `lobby` (registration or ladder), `watch`
 * (watching; `duel` true from the watched countdown to its result, which Task 5 draws as the read-only duel) or `duel`
 * (my countdown or live duel: no blocks, `CocosTournamentDuel` draws the duel over the page). `back` `{shown word spoken}`: the
 * header's standard back button (hidden during my duel, Decision 5; "‹ TOURNAMENT", spoken "Stop watching, back to the tournament", while watching). Each block is a `kind`:
 * - `shelf` `heroes` (the YOUR HEROES shelf, PlayerNavigation's hero JSON; hidden once a ladder exists or my match runs);
 * - `heading` / `empty` `text`;
 * - `card` `id title place line selected greyed enabled action` (`tourney/select/<id>`);
 * - `line` `text color style` (color `ok|text|warn|gold|muted`, style `callout|caption`), `announce` on the booth's
 *   correction: the status, team, notice and ladder lines;
 * - `code` `text spoken note`: a waiting team's code with "Give this code to your partner";
 * - `field` `text placeholder label enabled action`: the TEAM CODE field (`tourney/code` opens the dialog);
 * - `button` `text action icon tint enabled` (tint `gold|warn`; `icon` "" for none): the tourney_* buttons, WATCH and
 *   STOP WATCHING;
 * - `panel` `id outline title titleSize icon lines spoken`, `lines` `[{text color size bold}]`: the YOU'RE UP / result
 *   card (`tourney-match`, gold outline) and the watch card (`tourney-watch`);
 * - `champion` `text icon`; `section` `text icon` (YOUR PATH, ALL MATCHES); `round` `text` (a round's title);
 * - `match` `id round a b winner next upNext against line framed spoken` (winner `a|b|""`): one ladder row;
 * - `permissions` `text button action`: the missing-permissions line and its grant button, last.
 */
internal object CocosTournamentScreen {
    const val TEAM_CODE_FIELD = "teamCode"
    const val SELECT = "tourney/select/"
    const val REGISTER = "tourney/register"
    const val WITHDRAW = "tourney/withdraw"
    const val CREATE = "tourney/create"
    const val JOIN = "tourney/join"
    const val SOLO = "tourney/solo"
    const val LEAVE = "tourney/leave"
    const val CODE = "tourney/code"
    const val WATCH = "tourney/watch"
    const val STOP_WATCHING = "tourney/stopWatching"

    private val x = Registration.phoneText

    /** The hero shelf shows until the selected tournament has a ladder (the hero is frozen) and while no match of mine runs. */
    fun showsShelf(state: TournamentUiState, match: TourneyMatchView = TourneyMatchView()): Boolean =
        state.ladder == null && !match.running

    /**
     * A registration that needs an update is greyed (and still selectable, to read why: Swift `TournamentCard`); a started
     * or finished card opens its ladder and is never greyed.
     */
    fun greyed(item: LobbyItem): Boolean = item.stage == TourneyStatus.REGISTRATION && !item.joinable

    /** Watching (WATCH pressed, or the match client in watch mode): the watch card or the read-only duel. */
    fun watching(state: TournamentUiState, match: TourneyMatchView): Boolean = match.watching || state.watching

    /**
     * The page. [hasHero]: a hero is selected on the shelf; [typed]: the TEAM CODE field as typed; [heroes]: the shelf's
     * heroes; [missingPermissions]: the Bluetooth / nearby permissions not granted yet; [match]: my match
     * (`TourneyMatchClient.view`); [watchRow]: the watched match's "Watching: {a} against {b}" (`DuelUi.watchRow`).
     */
    fun page(state: TournamentUiState, hasHero: Boolean, typed: String, heroes: JsonArray = JsonArray(emptyList()),
             missingPermissions: List<String> = emptyList(), match: TourneyMatchView = TourneyMatchView(),
             watchRow: String? = null): JsonObject = buildJsonObject {
        val watching = watching(state, match)
        // Swift's order: my duel first, then watching, else the lobby.
        val view = when {
            match.onDuelScreen -> "duel"
            watching -> "watch"
            else -> "lobby"
        }
        put("view", view)
        put("duel", view == "duel" || (watching && match.watchShowsDuel))
        put("back", buildJsonObject {
            // Decision 5: no way back during my countdown or live duel; while watching the back button stops watching
            // and the Tournament page stays ("‹ TOURNAMENT", TalkBack "Stop watching, back to the tournament"); else "‹ MENU" (2026-12-17).
            put("shown", view != "duel")
            val place = if (watching) BackPlace.TOURNAMENT else BackPlace.MENU
            put("word", place.title)
            put("spoken", if (watching) CocosBack.watchingSpoken(x.stopWatchingLabel) else place.spoken)
        })
        put("blocks", buildJsonArray {
            val b = Blocks(this)
            when (view) {
                // Task 5: the duel itself draws over the page (CocosTournamentDuel); no card under it.
                "duel" -> Unit
                "watch" -> {
                    b.watchCard(match, state, watchRow)
                    b.button(x.stopWatching, STOP_WATCHING, "", "warn", true)
                }
                else -> {
                    // YOU'RE UP (connecting, ready) or my match's result, above the ladder.
                    if (match.running && state.online) b.matchCard(match, state)
                    if (showsShelf(state, match)) b.block("shelf") { put("heroes", heroes) }
                    // The words arrive once Ditto has started and the client is attached (as on iOS).
                    if (state.online) content(state, hasHero, typed, b)
                    if (missingPermissions.isNotEmpty()) b.block("permissions") {
                        put("text", PermissionText.missingLine(missingPermissions))
                        put("button", PermissionText.GRANT)
                        put("action", "permissions")
                    }
                }
            }
        })
    }

    /** The block writers over one `blocks` array. */
    private class Blocks(val array: JsonArrayBuilder) {
        fun block(kind: String, fill: JsonObjectBuilder.() -> Unit) {
            array.addJsonObject { put("kind", kind); fill() }
        }
        fun line(text: String, color: String, style: String = "callout", announce: Boolean = false) = block("line") {
            put("text", text); put("color", color); put("style", style)
            if (announce) put("announce", true)
        }
        fun button(text: String, action: String, icon: String, tint: String, enabled: Boolean) = block("button") {
            put("text", text); put("action", action); put("icon", if (icon.isEmpty()) "" else "icons/$icon.png")
            put("tint", tint); put("enabled", enabled)
        }

        /** One panel: an optional icon and title, then its lines; read aloud as one ([spoken], Swift `.combine`). */
        fun panel(id: String, outline: Boolean, title: String, titleSize: Int, icon: String, lines: List<PanelLine>) =
            block("panel") {
                put("id", id); put("outline", outline); put("title", title); put("titleSize", titleSize)
                put("icon", if (icon.isEmpty()) "" else "icons/$icon.png")
                put("lines", buildJsonArray {
                    for (l in lines) addJsonObject {
                        put("text", l.text); put("color", l.color); put("size", l.size); put("bold", l.bold)
                    }
                })
                put("spoken", (listOf(title) + lines.map { it.text }).filter(String::isNotEmpty).joinToString(", "))
            }

        /**
         * My match off the duel screen (Swift `TourneyMatchCard`): YOU'RE UP, the shared up line and where the connection
         * stands; after the duel the result line for about 4 s (the client keeps it running that long): won gold, lost
         * orange, a forfeit's sentence smaller; a tie's replay line.
         */
        fun matchCard(match: TourneyMatchView, state: TournamentUiState) {
            val lines = when (val step = match.step) {
                is TourneyMatchStep.Finished -> listOf(PanelLine(match.resultLine ?: if (step.won) x.youWon else x.youLost,
                    if (step.won) "gold" else "warn", if (step.forfeit) 22 else 26))
                TourneyMatchStep.Replay -> listOf(PanelLine(x.replayed, "text", 20))
                // Watching / WatchFull are the watch card's, never this card's.
                else -> null
            }
            if (lines != null) {
                panel("tourney-match", true, "", 26, "", lines)
                return
            }
            val ready = match.step == TourneyMatchStep.Ready
            panel("tourney-match", true, x.youreUp, 26, "tourney_1v1", listOfNotNull(
                state.up?.line?.let { PanelLine(it, "text", 16) },
                PanelLine(if (ready) x.readyWait else x.connecting, if (ready) "ok" else "muted", 16, bold = false),
            ))
        }

        /**
         * Watching off the duel (Swift `TourneyWatchScreen.card`): connecting, the full line (the client says hello again
         * every 15 s), the called match's "Watching: {a} against {b}" or the waiting line, then "Now playing".
         */
        fun watchCard(match: TourneyMatchView, state: TournamentUiState, watchRow: String?) {
            val (line, color) = when {
                match.step == TourneyMatchStep.WatchFull -> x.watchFull to "warn"
                match.step == TourneyMatchStep.Watching && match.watchPhase == TourneyWatchPhase.Called ->
                    (watchRow ?: x.watchWaiting) to "text"
                match.step == TourneyMatchStep.Watching -> x.watchWaiting to "text"
                else -> x.connecting to "muted"
            }
            panel("tourney-watch", false, x.watch, 16, "", listOfNotNull(
                PanelLine(line, color, 16),
                state.nowLine?.let { PanelLine(it, "text", 16, bold = false) },
            ))
        }
    }

    private data class PanelLine(val text: String, val color: String, val size: Int, val bold: Boolean = true)

    private fun content(state: TournamentUiState, hasHero: Boolean, typed: String, b: Blocks) {
        b.block("heading") { put("text", x.heading) }
        if (state.lobby.isEmpty()) b.block("empty") { put("text", x.empty) }
        for (item in state.lobby) b.block("card") {
            val greyed = greyed(item)
            put("id", item.tournamentId); put("title", item.title); put("place", item.place); put("line", item.line)
            put("selected", item.tournamentId == state.selectedId); put("greyed", greyed); put("enabled", true)
            put("action", SELECT + item.tournamentId)
        }
        state.ladder?.let { ladder(it, state.correction, b); return }
        // A started tournament whose bracket can't be read: the card's line is all there is to say.
        if (state.started) return
        val status = state.status
        val notice = state.notice
        if (status == null) {
            notice?.let { b.line(it, "warn", "caption") }
            return
        }
        val format = state.selected?.format
        b.line(status.line, statusColor(status.state), "callout")
        if (format == TourneyFormat.TWO_V_TWO) status.teamLine?.let { b.line(it, teamColor(status.teamState), "callout") }
        // The notice sits with the status and team lines, above the buttons (same order on iOS).
        notice?.let { b.line(it, "warn", "caption") }
        val writing = state.writing
        when (format) {
            TourneyFormat.ONE_V_ONE ->
                if (status.canWithdraw) b.button(x.withdrawTitle, WITHDRAW, "tourney_withdraw", "warn", !writing)
                else b.button(x.registerTitle, REGISTER, "tourney_register", "gold", status.canRegister && hasHero && !writing)
            TourneyFormat.TWO_V_TWO -> teamButtons(status, hasHero, writing, typed, b)
            null -> Unit
        }
    }

    /**
     * A started tournament's ladder (Swift `TournamentLadderView`): LADDER, the headline (gold while in or champion), the
     * booth's correction, "Now playing", WATCH, the partner, Next, the champion, YOUR PATH (framed rows, the one to play
     * now outlined) and ALL MATCHES (each round's title, then its rows). Every word is `Ladder.phone`'s.
     */
    private fun ladder(ladder: PhoneLadder, correction: String?, b: Blocks) {
        b.block("heading") { put("text", x.ladder) }
        b.line(ladder.line, if (ladder.state == LadderState.IN || ladder.state == LadderState.CHAMPION) "gold" else "text")
        correction?.let { b.line(it, "warn", announce = true) }
        ladder.nowLine?.let { b.line(it, "text") }
        // The existing button frame, no icon (as Swift: the WATCH art isn't approved).
        if (ladder.canWatch) b.button(x.watch, WATCH, "", "gold", true)
        ladder.partnerLine?.let { b.line(it, "text") }
        ladder.nextLine?.let { b.line(it, "text") }
        ladder.championLine?.let { b.block("champion") { put("text", it); put("icon", "icons/tourney_champion.png") } }
        if (ladder.path.isNotEmpty()) {
            b.block("section") { put("text", x.yourPath); put("icon", "") }
            for (m in ladder.path) matchRow(m, ladder.rounds.firstOrNull { r -> r.matches.any { it.id == m.id } }?.title, true, b)
        }
        b.block("section") { put("text", x.allMatches); put("icon", "icons/tourney_ladder.png") }
        for (round in ladder.rounds) {
            b.block("round") { put("text", round.title) }
            for (m in round.matches) matchRow(m, null, false, b)
        }
    }

    /** "ROUND 1 · Vex against Mara": the winner gold with a check, the loser muted; read aloud with the shared "won". */
    private fun matchRow(m: LadderMatch, round: String?, framed: Boolean, b: Blocks) = b.block("match") {
        put("id", m.id); put("round", round.orEmpty()); put("a", m.a); put("b", m.b)
        put("winner", when (m.winner) { Side.A -> "a"; Side.B -> "b"; null -> "" })
        put("next", m.next); put("upNext", x.upNext); put("against", x.against); put("line", m.line.orEmpty())
        put("framed", framed)
        val a = if (m.winner == Side.A) "${m.a}, ${x.won}" else m.a
        val c = if (m.winner == Side.B) "${m.b}, ${x.won}" else m.b
        put("spoken", listOfNotNull(round, if (m.next) x.upNext else null, "$a ${x.against} $c", m.line).joinToString(", "))
    }

    /**
     * 2v2: a waiting team's code, then the choices the shared rule allows. CREATE / JOIN / PLAY SOLO before registering
     * (greyed without a hero) and while solo, waiting or demoted, never in a team; CREATE greyed while waiting. LEAVE TEAM
     * in a team or waiting; WITHDRAW while registered.
     */
    private fun teamButtons(status: PhoneStatus, hasHero: Boolean, writing: Boolean, typed: String, b: Blocks) {
        if (status.teamState == TeamState.WAITING_FOR_PARTNER && status.teamCode.isNotEmpty()) b.block("code") {
            put("text", status.teamCode)
            put("spoken", status.teamCode.toList().joinToString(" "))
            put("note", x.giveCode)
        }
        if (status.canPickTeam || status.state == EntryState.NOT_REGISTERED) {
            val enabled = status.canPickTeam && hasHero && !writing
            b.button(x.createTeamTitle, CREATE, "tourney_team_create", "gold", status.canCreateTeam && hasHero && !writing)
            b.block("field") {
                put("text", typed); put("placeholder", x.codeLabel); put("label", x.codeAccessibility)
                put("enabled", enabled); put("action", CODE)
            }
            b.button(x.joinTeamTitle, JOIN, "tourney_team_join", "gold", TeamCodeKey.canJoin(status.canPickTeam, hasHero, writing, typed))
            b.button(x.playSoloTitle, SOLO, "tourney_solo", "gold", status.canPlaySolo && hasHero && !writing)
        }
        if (status.canLeaveTeam) b.button(x.leaveTeamTitle, LEAVE, "tourney_leave_team", "warn", !writing)
        if (status.canWithdraw) b.button(x.withdrawTitle, WITHDRAW, "tourney_withdraw", "warn", !writing)
    }

    /** In: green; not yet: plain; anything that keeps this phone out (full, removed, needs update, closed): orange. */
    private fun statusColor(s: EntryState) = when (s) {
        EntryState.REGISTERED -> "ok"
        EntryState.NOT_REGISTERED -> "text"
        EntryState.FULL, EntryState.REMOVED, EntryState.NEEDS_UPDATE, EntryState.CLOSED -> "warn"
    }

    /** In a team: green; demoted (the team was full): orange; waiting or solo: plain. */
    private fun teamColor(s: TeamState) = when (s) {
        TeamState.TEAM -> "ok"
        TeamState.DEMOTED -> "warn"
        TeamState.NONE, TeamState.WAITING_FOR_PARTNER, TeamState.PARTNER_ON_WAITING_LIST, TeamState.SOLO -> "text"
    }

    /** The modal text dialog a field opens (MainActivity.showTextInputDialog). */
    data class TextDialog(
        val field: String, val title: String, val initial: String, val hint: String, val maxLength: Int,
        val allCaps: Boolean,
        /** The uppercase visible-password keyboard (no suggestion strip), each key through [filterInput]. */
        val codeKeyboard: Boolean,
        /** Enter / Go fills the field, then presses this action (the button beside the field); OK only fills it. */
        val submitAction: String?,
    )

    /** The TEAM CODE field's dialog: the code keyboard, 4 letters, Enter presses JOIN A TEAM (Decision 1). */
    fun teamCodeDialog(typed: String) = TextDialog(TEAM_CODE_FIELD, x.codeAccessibility, typed, x.codeLabel,
        maxLength = 4, allCaps = true, codeKeyboard = true, submitAction = JOIN)

    /** Every key in a filtered dialog: the TEAM CODE field keeps the shared rule's letters ([Registration.typedCode]). */
    fun filterInput(field: String, raw: String): String =
        if (field == TEAM_CODE_FIELD) Registration.typedCode(raw) else raw
}

/**
 * The lobby's taps and the TEAM CODE field, against the [CocosTournament] seam. [changed] runs (main thread) when the
 * field changes after a write (it is cleared once an entry was written, as on iOS), so the page shows it.
 */
internal class CocosTournamentLobby(private val tournament: CocosTournament, private val changed: () -> Unit = {}) {
    /** The TEAM CODE field as typed (already through the shared filter). */
    var typed = ""
        private set

    private val clear: () -> Unit = {
        typed = ""
        changed()
    }

    /** The TEAM CODE dialog closed: OK or Enter fill the field; Cancel keeps what was there. */
    fun input(value: String, submitted: Boolean) {
        if (submitted) typed = Registration.typedCode(value)
    }

    /** A `tourney/…` tap; false for any other key. Each button's own guard; the client checks the rule again. */
    fun act(id: String, hero: HeroCharacter?): Boolean {
        if (!id.startsWith("tourney/")) return false
        val state = tournament.state.value
        val status = state.status
        when {
            // A greyed card (needs an update) is selectable too, to read why (Swift); the rule gates every action.
            id.startsWith(CocosTournamentScreen.SELECT) ->
                state.lobby.firstOrNull { it.tournamentId == id.removePrefix(CocosTournamentScreen.SELECT) }
                    ?.let { tournament.select(it.tournamentId) }
            // WATCH only while the ladder offers it; STOP WATCHING always (never blocked).
            id == CocosTournamentScreen.WATCH -> if (state.ladder?.canWatch == true) tournament.watch()
            id == CocosTournamentScreen.STOP_WATCHING -> CocosTournamentBack.stopWatching(tournament)
            id == CocosTournamentScreen.WITHDRAW -> tournament.withdraw()
            id == CocosTournamentScreen.LEAVE -> tournament.leaveTeam(clear)
            hero == null -> Unit
            id == CocosTournamentScreen.REGISTER -> tournament.register(hero)
            id == CocosTournamentScreen.CREATE -> tournament.createTeam(hero, clear)
            id == CocosTournamentScreen.SOLO -> tournament.playSolo(hero, clear)
            id == CocosTournamentScreen.JOIN ->
                // The button's guard (TeamCodeKey), so Enter in the dialog does what a tap on JOIN A TEAM does.
                if (TeamCodeKey.canJoin(status?.canPickTeam == true, true, state.writing, typed))
                    tournament.joinTeam(typed, hero, clear)
        }
        return true
    }
}
