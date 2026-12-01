package com.ditto.runeraid.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.ditto.runeraid.net.TeamCodeKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ditto.runeraid.net.HeroCharacter
import com.ditto.runeraid.net.TournamentClient
import com.ditto.runeraid.net.TourneyMatchClient
import com.ditto.runeraid.net.TourneyWatchPhase
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.ditto.runeraid.tournament.EntryState
import com.ditto.runeraid.tournament.LadderMatch
import com.ditto.runeraid.tournament.LadderState
import com.ditto.runeraid.tournament.PhoneLadder
import com.ditto.runeraid.tournament.Side
import com.ditto.runeraid.tournament.LobbyItem
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.ditto.runeraid.tournament.PhoneStatus
import com.ditto.runeraid.tournament.Registration
import com.ditto.runeraid.tournament.TeamState
import com.ditto.runeraid.tournament.TourneyFormat
import com.ditto.runeraid.tournament.TourneyStatus

/**
 * The phone's PvP Tournament lobby (phase 2: registration), one stacked column on every device and orientation in the
 * Arena lobby's style, on the flat Arena background (PlayerScreen): the hero shelf, the open tournaments as cards (tap to
 * select; one that needs an update is greyed), the selected tournament's status line, then 1v1 REGISTER or WITHDRAW, or
 * 2v2 the team line, a waiting team's code (monospaced, as claim codes) with "Give this code to your partner", CREATE A
 * TEAM, the TEAM CODE field with JOIN A TEAM, PLAY SOLO, LEAVE TEAM and WITHDRAW, as the shared rule allows. Every word
 * comes from the shared [Registration] (the fixed words in [Registration.phoneText], the rest through
 * [TournamentClient]); the fill line is on the card only. Twin of RRNet's `TournamentLobbyView.swift`.
 */
@Composable
fun TournamentScreen(client: TournamentClient, hero: HeroCharacter?, shelf: @Composable () -> Unit, modifier: Modifier = Modifier,
                     /** The missing Bluetooth / nearby-devices permissions line and its grant button (PlayerScreen's
                      *  `PermissionProblems`, as in the Raid lobby), last in the column; shows nothing once granted. */
                     permissions: @Composable () -> Unit = {}) {
    val state by client.state.collectAsStateWithLifecycle()
    val match by client.matchClient.view.collectAsStateWithLifecycle()
    // Scrolls when the screen is short (closed foldable, phone in landscape); imePadding keeps JOIN A TEAM reachable
    // above the keyboard while the TEAM CODE field is being typed into.
    Column(modifier.imePadding().verticalScroll(rememberScrollState()).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Phase 4: YOU'RE UP (connecting, ready) or the match's result, above the ladder.
        if (match.running && state.online) TourneyMatchCard(match.step, state.up?.line, match.resultLine)
        // A started tournament's ladder takes the shelf's place (the hero is frozen into the bracket).
        if (state.ladder == null && !match.running) shelf()
        // The words arrive once Ditto has started and the client is attached (as on iOS).
        if (state.online) TournamentLobby(state, client, hero)
        permissions()
    }
}

@Composable
private fun TournamentLobby(state: TournamentClient.UiState, client: TournamentClient, hero: HeroCharacter?) {
    val x = Registration.phoneText
    Text(x.heading, color = GoldPublic, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.semantics { heading() })
    if (state.lobby.isEmpty()) {
        Text(x.empty, color = MutedPublic, fontSize = 16.sp,
            modifier = Modifier.fillMaxWidth().background(PanelPublic, RoundedCornerShape(10.dp)).padding(12.dp))
    }
    state.lobby.forEach { item ->
        TournamentCard(item, selected = item.tournamentId == state.selectedId) { client.select(item.tournamentId) }
    }
    state.ladder?.let { LadderSection(it, state.correction, onWatch = client::watch) ; return }
    // Started, but its bracket can't be read whole: the card's line is all there is to say.
    if (state.started) return
    val status = state.status
    if (status == null) {
        state.notice?.let { Notice(it) }
        return
    }
    val format = state.selected?.format
    Text(status.line, color = statusColor(status.state), fontWeight = FontWeight.Bold, fontSize = 16.sp,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    if (format == TourneyFormat.TWO_V_TWO) {
        status.teamLine?.let {
            Text(it, color = teamColor(status.teamState), fontWeight = FontWeight.Bold, fontSize = 16.sp,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
    // The notice sits with the status and team lines, above the buttons: below them it fell off a phone's first
    // screen (Pixel 10, a demoted 2v2 phone saw only "Solo: …"). Same order on iOS.
    state.notice?.let { Notice(it) }
    when (format) {
        TourneyFormat.ONE_V_ONE -> Buttons(status, state.writing, hero, client)
        TourneyFormat.TWO_V_TWO -> TeamButtons(status, state.writing, hero, client)
        null -> Unit
    }
}

/** The rule's one-off line ("That team is already full. You're registered solo.", "No team with that code."). */
@Composable
private fun Notice(text: String) {
    Text(text, color = WarnPublic, fontWeight = FontWeight.Bold, fontSize = 13.sp)
}

/** In: green; not yet: plain; anything that keeps this phone out (full, removed, needs update, closed): orange. */
private fun statusColor(s: EntryState): Color = when (s) {
    EntryState.REGISTERED -> OkPublic
    EntryState.NOT_REGISTERED -> TextColorPublic
    EntryState.FULL, EntryState.REMOVED, EntryState.NEEDS_UPDATE, EntryState.CLOSED -> WarnPublic
}

/** 1v1: WITHDRAW while the entry can be withdrawn (registered or on the waiting list), else REGISTER (off unless the rule allows it). */
@Composable
private fun Buttons(status: PhoneStatus, writing: Boolean, hero: HeroCharacter?, client: TournamentClient) {
    val x = Registration.phoneText
    if (status.canWithdraw) {
        TourneyActionButton(x.withdrawTitle, icon = "tourney_withdraw", tint = WarnPublic, enabled = !writing) { client.withdraw() }
    } else {
        TourneyActionButton(x.registerTitle, icon = "tourney_register", tint = GoldPublic,
            enabled = status.canRegister && hero != null && !writing) { hero?.let(client::register) }
    }
}

/**
 * 2v2 (the team line and the notice are drawn above, by [TournamentLobby]): a waiting team's code with "Give this
 * code to your partner", then the choices the shared rule allows. CREATE / JOIN / PLAY SOLO show before registering (greyed without a
 * hero) and while solo, waiting or demoted; never in a team; CREATE is greyed while waiting. LEAVE TEAM in a team or waiting; WITHDRAW while registered.
 */
@OptIn(ExperimentalFoundationApi::class) // BringIntoViewRequester on older Compose
@Composable
private fun TeamButtons(status: PhoneStatus, writing: Boolean, hero: HeroCharacter?, client: TournamentClient) {
    val x = Registration.phoneText
    var typed by rememberSaveable { mutableStateOf("") }
    if (status.teamState == TeamState.WAITING_FOR_PARTNER && status.teamCode.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().background(PanelPublic, RoundedCornerShape(10.dp)).padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // Monospaced, as claim codes (guide 10): in Pixelify some letters look alike.
            Text(status.teamCode, color = GoldPublic, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 40.sp,
                letterSpacing = 6.sp, modifier = Modifier.semantics { contentDescription = status.teamCode.toList().joinToString(" ") })
            Text(x.giveCode, color = MutedPublic, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
    }
    if (status.canPickTeam || status.state == EntryState.NOT_REGISTERED) {
        val enabled = status.canPickTeam && hero != null && !writing
        val canJoin = TeamCodeKey.canJoin(status.canPickTeam, hero != null, writing, typed)
        val keyboard = LocalSoftwareKeyboardController.current
        val focusManager = LocalFocusManager.current
        // The field is cleared once an entry was written (create, join, solo, leave), as on iOS.
        fun join() { if (hero != null && typed.isNotEmpty()) client.joinTeam(typed, hero) { typed = "" } }
        // The keyboard's action key (Go, or Enter from a keyboard that sends a key instead): JOIN A TEAM when the button is
        // enabled (TeamCodeKey, the button's own guard), else it only closes the keyboard. Either way the keyboard goes,
        // so the line that answers ("Team: …", "No team with that code.") is on screen.
        fun actionKey() {
            if (TeamCodeKey.action(status.canPickTeam, hero != null, writing, typed) == TeamCodeKey.Action.JOIN) join()
            keyboard?.hide()
            focusManager.clearFocus()
        }
        // The field and JOIN A TEAM are brought into view together once the keyboard is up (a short phone, the Pixel 6a:
        // imePadding alone lifted only the field). Re-asked after the keyboard's height settles, read in a flow so the
        // inset animation doesn't recompose the lobby.
        val joinGroup = remember { BringIntoViewRequester() }
        var fieldFocused by remember { mutableStateOf(false) }
        val ime = WindowInsets.ime
        val density = LocalDensity.current
        LaunchedEffect(fieldFocused) {
            if (!fieldFocused) return@LaunchedEffect
            snapshotFlow { ime.getBottom(density) }.collectLatest { bottom ->
                if (bottom > 0) { delay(80); joinGroup.bringIntoView() }
            }
        }
        // CREATE is off while waiting with a code (canCreateTeam): a new code would replace the one given out.
        TourneyActionButton(x.createTeamTitle, icon = "tourney_team_create", tint = GoldPublic,
            enabled = status.canCreateTeam && hero != null && !writing) {
            hero?.let { client.createTeam(it) { typed = "" } }
        }
        Column(Modifier.fillMaxWidth().bringIntoViewRequester(joinGroup), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = typed,
            onValueChange = { typed = Registration.typedCode(it) },
            enabled = enabled,
            placeholder = { Text(x.codeLabel, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
            singleLine = true,
            textStyle = TextStyle(color = GoldPublic, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 28.sp,
                textAlign = TextAlign.Center, fontFeatureSettings = NO_LIGATURES),
            // PasswordVisible (TYPE_TEXT_VARIATION_VISIBLE_PASSWORD): the text stays visible and the keyboard shows no
            // suggestion strip (Compose sets no "no suggestions" flag for Ascii or autoCorrect = false; Gboard kept
            // offering "MA EH"-style splits of a code).
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false,
                keyboardType = KeyboardType.PasswordVisible, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onAny = { actionKey() }),
            colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = PanelPublic, unfocusedContainerColor = PanelPublic,
                disabledContainerColor = PanelPublic, focusedBorderColor = GoldPublic, unfocusedBorderColor = MutedPublic.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = x.codeAccessibility }
                .onFocusChanged { fieldFocused = it.isFocused }
                .onPreviewKeyEvent { e ->
                    if (e.key != Key.Enter && e.key != Key.NumPadEnter) return@onPreviewKeyEvent false
                    if (e.type == KeyEventType.KeyUp) actionKey()
                    true
                },
        )
        TourneyActionButton(x.joinTeamTitle, icon = "tourney_team_join", tint = GoldPublic, enabled = canJoin) { join(); keyboard?.hide() }
        }
        TourneyActionButton(x.playSoloTitle, icon = "tourney_solo", tint = GoldPublic,
            enabled = status.canPlaySolo && hero != null && !writing) { hero?.let { client.playSolo(it) { typed = "" } } }
    }
    if (status.canLeaveTeam) TourneyActionButton(x.leaveTeamTitle, icon = "tourney_leave_team", tint = WarnPublic, enabled = !writing) {
        client.leaveTeam { typed = "" }
    }
    if (status.canWithdraw) TourneyActionButton(x.withdrawTitle, icon = "tourney_withdraw", tint = WarnPublic, enabled = !writing) { client.withdraw() }
}

/** In a team: green; demoted (the team was full): orange; waiting or solo: plain. */
private fun teamColor(s: TeamState): Color = when (s) {
    TeamState.TEAM -> OkPublic
    TeamState.DEMOTED -> WarnPublic
    TeamState.NONE, TeamState.WAITING_FOR_PARTNER, TeamState.PARTNER_ON_WAITING_LIST, TeamState.SOLO -> TextColorPublic
}

/**
 * One open tournament: title, where it is ("Table 4 · DevCon", or the host's name), and the count with its fill line
 * ("5 registered · 3 more fill a bracket of 8", or "Needs update"). Gold outline when selected; greyed only when a
 * registration needs an update (it can still be selected, to read why). A started or finished card is never joinable but
 * is not greyed: it opens the ladder (Swift `TournamentCard`).
 */
@Composable
private fun TournamentCard(item: LobbyItem, selected: Boolean, onTap: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val greyed = item.stage == TourneyStatus.REGISTRATION && !item.joinable
    Column(
        Modifier.fillMaxWidth().alpha(if (greyed) 0.5f else 1f).background(PanelPublic, shape)
            .then(if (selected) Modifier.border(BorderStroke(2.dp, GoldPublic), shape) else Modifier)
            .clickable(role = Role.Button, onClick = onTap)
            .semantics(mergeDescendants = true) { this.selected = selected }
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(item.title, color = if (greyed) MutedPublic else GoldPublic, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        if (item.place.isNotEmpty()) Text(item.place, color = MutedPublic, fontSize = 12.sp)
        Text(item.line, color = if (greyed) MutedPublic else TextColorPublic, fontWeight = FontWeight.Bold, fontSize = 12.sp)
    }
}

private val Grey = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/**
 * A full-width lobby button: the pixel button frame, its pixel art icon when installed (no slot while it is missing, so
 * the title stays centred), the title in [tint]; dimmed when disabled. As [PixelButton], with art (Swift
 * `TourneyActionButton`).
 */
@Composable
private fun TourneyActionButton(title: String, icon: String?, tint: Color, enabled: Boolean, onClick: () -> Unit) {
    val art = remember(icon) { icon?.let { Portraits.icon(it) } }
    Box(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.55f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = title },
        contentAlignment = Alignment.Center,
    ) {
        FramePanelPublic("button_frame", Modifier.matchParentSize(), pixelDp = 0.45f)
        Row(
            Modifier.padding(horizontal = 30.dp, vertical = if (art != null) 14.dp else 20.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (art != null) {
                Image(art, null, filterQuality = FilterQuality.None, colorFilter = if (enabled) null else Grey,
                    modifier = Modifier.size(32.dp))
            }
            Text(title, color = if (enabled) tint else MutedPublic, fontWeight = FontWeight.Bold, fontSize = 19.sp, maxLines = 1)
        }
    }
}


/**
 * A started tournament's ladder (phase 3), in place of the hero shelf, status line and buttons: one stacked column. The
 * headline (gold while in or champion), the 2v2 partner, the next match, the champion, YOUR PATH (this phone's matches)
 * and ALL MATCHES (every round as text rows). Every word comes from the shared [Ladder.phone] and
 * [Registration.phoneText]; no ids are shown. Twin of RRNet's `TournamentLadderView.swift`.
 */
@Composable
private fun LadderSection(ladder: PhoneLadder,
                          /** Phase 6: the booth changed my last result ([TournamentClient.UiState.correction]); null: none. */
                          correction: String?,
                          /** Phase 5: WATCH (shown while the ladder offers it, [PhoneLadder.canWatch]). */ onWatch: () -> Unit) {
    val x = Registration.phoneText
    val rounds = ladder.rounds
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(x.ladder, color = GoldPublic, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.semantics { heading() })
        Text(ladder.line, color = if (ladder.state == LadderState.IN || ladder.state == LadderState.CHAMPION) GoldPublic else TextColorPublic,
            fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        // Phase 6: the booth changed my last result.
        correction?.let {
            Text(it, color = WarnPublic, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        // Phase 4: someone else's match is live ("Now playing: Vex against Mara").
        ladder.nowLine?.let { LadderLine(it) }
        // Phase 5: watch the match being played, read-only (the existing button frame; no icon until art is approved).
        if (ladder.canWatch) TourneyActionButton(x.watch, icon = null, tint = GoldPublic, enabled = true, onClick = onWatch)
        ladder.partnerLine?.let { LadderLine(it) }
        ladder.nextLine?.let { LadderLine(it) }
        ladder.championLine?.let { line ->
            val art = remember { Portraits.icon("tourney_champion") }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (art != null) Image(art, null, filterQuality = FilterQuality.None, modifier = Modifier.size(32.dp))
                Text(line, color = GoldPublic, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        }
        if (ladder.path.isNotEmpty()) {
            LadderHeading(x.yourPath, icon = null)
            ladder.path.forEach { m ->
                val round = rounds.firstOrNull { r -> r.matches.any { it.id == m.id } }?.title
                MatchRow(m, round, x.upNext, x.against, x.won, framed = true)
            }
        }
        LadderHeading(x.allMatches, icon = "tourney_ladder")
        rounds.forEach { round ->
            Text(round.title, color = MutedPublic, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
            round.matches.forEach { m -> MatchRow(m, null, x.upNext, x.against, x.won, framed = false) }
        }
    }
}

@Composable
private fun LadderLine(text: String) {
    Text(text, color = TextColorPublic, fontWeight = FontWeight.Bold, fontSize = 16.sp)
}

@Composable
private fun LadderHeading(text: String, icon: String?) {
    val art = remember(icon) { icon?.let { Portraits.icon(it) } }
    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (art != null) Image(art, null, filterQuality = FilterQuality.None, modifier = Modifier.size(28.dp))
        Text(text, color = GoldPublic, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.semantics { heading() })
    }
}

/**
 * "ROUND 1 · Vex against Mara": the winner gold with a drawn check, the loser muted; the match to play now carries the
 * "Up next" tag and a gold outline in YOUR PATH. A name that isn't known yet ("Winner of Vex / Mara") is plain. The word
 * between the names is the shared `against`; TalkBack reads the shared `won` after the winner (the check is a picture).
 */
@Composable
private fun MatchRow(m: LadderMatch, round: String?, upNext: String, against: String, won: String, framed: Boolean) {
    val shape = RoundedCornerShape(10.dp)
    val check = "check"
    val line = buildAnnotatedString {
        if (round != null) withStyle(SpanStyle(color = MutedPublic)) { append("$round · ") }
        fun name(s: String, side: Side) {
            val win = m.winner == side
            val lost = m.winner != null && !win
            withStyle(SpanStyle(color = if (win) GoldPublic else if (lost) MutedPublic else TextColorPublic, fontWeight = FontWeight.Bold)) { append(s) }
            if (win) { append(" "); appendInlineContent(check, won) }
        }
        name(m.a, Side.A)
        withStyle(SpanStyle(color = MutedPublic)) { append(" $against ") }
        name(m.b, Side.B)
    }
    val spoken = run {
        val a = if (m.winner == Side.A) "${m.a}, $won" else m.a
        val b = if (m.winner == Side.B) "${m.b}, $won" else m.b
        listOfNotNull(round, if (m.next) upNext else null, "$a $against $b", m.line).joinToString(", ")
    }
    val inline = mapOf(check to InlineTextContent(Placeholder(16.sp, 16.sp, PlaceholderVerticalAlign.TextCenter)) {
        Canvas(Modifier.size(16.dp)) {
            val w = size.width; val h = size.height
            val stroke = Stroke(width = h * 0.16f, cap = StrokeCap.Round)
            drawLine(GoldPublic, Offset(w * 0.12f, h * 0.55f), Offset(w * 0.4f, h * 0.82f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            drawLine(GoldPublic, Offset(w * 0.4f, h * 0.82f), Offset(w * 0.9f, h * 0.2f), strokeWidth = stroke.width, cap = StrokeCap.Round)
        }
    })
    Column(
        Modifier.fillMaxWidth()
            .then(if (framed) Modifier.background(PanelPublic, shape) else Modifier)
            .then(if (framed && m.next) Modifier.border(BorderStroke(2.dp, GoldPublic), shape) else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .then(if (framed) Modifier.padding(10.dp) else Modifier),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (m.next) Text(upNext, color = GoldPublic, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        Text(line, inlineContent = inline, fontSize = 16.sp)
        // Phase 6: "Mara beat Vex by forfeit" (shared [LadderMatch.line]).
        m.line?.let { Text(it, color = MutedPublic, fontWeight = FontWeight.Bold, fontSize = 12.sp) }
    }
}

/**
 * Phase 4: this phone's match off the duel screen, one card in the lobby's style: "YOU'RE UP", the shared up line ("Your
 * match against Mara is next. Stay close to the booth.") and where the connection stands ("Connecting to the host…",
 * "Ready. The host starts the match."); after the duel "You won!" / "You lost." (or the replay line) for about 4 s, then
 * the ladder alone. Phase 6: a staff forfeit reads "You win: {name} forfeited." / "This match went to {name} by forfeit."
 * ([TourneyMatchClient.View.resultLine]), also when the booth changed the result later. Every word is the shared [Registration.phoneText] / `Ladder.phone`. Twin of the Swift `TourneyMatchCard`
 * (TournamentLobbyView.swift).
 */
@Composable
private fun TourneyMatchCard(step: TourneyMatchClient.Step, upLine: String?,
                             /** Phase 6: the result's line ([TourneyMatchClient.View.resultLine]; a forfeit names the opponent). */
                             resultLine: String?) {
    val x = Registration.phoneText
    val shape = RoundedCornerShape(10.dp)
    Column(
        Modifier.fillMaxWidth().background(PanelPublic, shape).border(BorderStroke(2.dp, GoldPublic), shape)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (step) {
            // Phase 6: a forfeit names the opponent in a sentence, so it wraps at a smaller size (Decision 7).
            is TourneyMatchClient.Step.Finished ->
                Text(resultLine ?: if (step.won) x.youWon else x.youLost, color = if (step.won) GoldPublic else WarnPublic,
                    fontWeight = FontWeight.Bold, fontSize = if (step.forfeit) 22.sp else 26.sp)
            TourneyMatchClient.Step.Replay -> Text(x.replayed, color = TextColorPublic, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            else -> {
                val art = remember { Portraits.icon("tourney_1v1") }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (art != null) Image(art, null, filterQuality = FilterQuality.None, modifier = Modifier.size(32.dp))
                    Text(x.youreUp, color = GoldPublic, fontWeight = FontWeight.Bold, fontSize = 26.sp, modifier = Modifier.semantics { heading() })
                }
                upLine?.let { Text(it, color = TextColorPublic, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                val ready = step == TourneyMatchClient.Step.Ready
                Text(if (ready) x.readyWait else x.connecting, color = if (ready) OkPublic else MutedPublic, fontSize = 16.sp)
            }
        }
    }
}

/**
 * Phase 5: watching a match of the selected tournament, read-only (Decision 7), one stacked column. From the countdown to
 * the end of the result: the duel screen ([duel], the Arena's, [com.ditto.runeraid.net.DuelUi.spectating]) with STOP
 * WATCHING under it. Otherwise one card: the connecting line, the full line, the called match's "Watching: {a} against
 * {b}" or the waiting line, with the ladder's "Now playing" under it, then STOP WATCHING. Back stops watching too
 * (PlayerScreen). Every word is the shared [Registration.phoneText] / `Ladder.phone`. Twin of the Swift `TourneyWatchScreen`.
 */
@Composable
fun TourneyWatchScreen(client: TournamentClient, modifier: Modifier = Modifier, duel: @Composable (Modifier) -> Unit) {
    val x = Registration.phoneText
    val view by client.matchClient.view.collectAsStateWithLifecycle()
    if (view.watchShowsDuel) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            duel(Modifier.weight(1f))
            TourneyActionButton(x.stopWatching, icon = null, tint = WarnPublic, enabled = true, onClick = client::stopWatching)
        }
        return
    }
    val nowLine by remember(client) { client.state.map { it.nowLine }.distinctUntilChanged() }.collectAsStateWithLifecycle(client.state.value.nowLine)
    val row by remember(client) { client.matchClient.duel.map { it.watchRow }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(client.matchClient.duel.value.watchRow)
    val (line, color) = when {
        view.step == TourneyMatchClient.Step.WatchFull -> x.watchFull to WarnPublic
        view.step == TourneyMatchClient.Step.Watching && view.watchPhase == TourneyWatchPhase.Called -> (row ?: x.watchWaiting) to TextColorPublic
        view.step == TourneyMatchClient.Step.Watching -> x.watchWaiting to TextColorPublic
        else -> x.connecting to MutedPublic
    }
    Column(modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            Modifier.fillMaxWidth().background(PanelPublic, RoundedCornerShape(10.dp))
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(x.watch, color = GoldPublic, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.semantics { heading() })
            Text(line, color = color, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            nowLine?.let { Text(it, color = TextColorPublic, fontSize = 16.sp) }
        }
        TourneyActionButton(x.stopWatching, icon = null, tint = WarnPublic, enabled = true, onClick = client::stopWatching)
    }
}
