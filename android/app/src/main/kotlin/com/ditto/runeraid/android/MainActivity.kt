package com.ditto.runeraid.android

import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex import androidx.compose.ui.graphics.graphicsLayer
import com.ditto.runeraid.rules.HeroLife
import com.ditto.runeraid.rules.Difficulty
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.constrain
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ditto.kotlin.transports.DittoSyncPermissions
import com.ditto.runeraid.net.ArenaClient
import com.ditto.runeraid.net.DittoStatus
import com.ditto.runeraid.net.HubPeer
import com.ditto.runeraid.net.HubState
import com.ditto.runeraid.net.MainMenu
import com.ditto.runeraid.net.StreamHub
import com.ditto.runeraid.net.PlayerMetadata
import com.ditto.runeraid.android.presence.PresenceScreen
import com.ditto.runeraid.net.StreamTopic
import com.ditto.runeraid.net.TableClient
import com.ditto.runeraid.net.CardKind
import com.ditto.runeraid.net.FightArm
import com.ditto.runeraid.net.FightDrop
import com.ditto.runeraid.net.FightHint
import com.ditto.runeraid.net.FightSection
import com.ditto.runeraid.net.canDropOnYou
import com.ditto.runeraid.net.compactParty
import com.ditto.runeraid.net.shown
import com.ditto.runeraid.net.TransportMode
import com.ditto.runeraid.net.describeLinks
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.CardTarget
import com.ditto.runeraid.rules.CardText
import com.ditto.runeraid.rules.NumberText
import com.ditto.runeraid.rules.Element
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val Background = Color(0xFF14101C)
private val Panel = Color(0xFF21192E)
private val Gold = Color(0xFFFFD75E)
private val TextColor = Color(0xFFF2EAD8)
private val Muted = Color(0xFFB9AED0)
private val Warn = Color(0xFFFF7A45)
private val Ok = Color(0xFF73D98C)
private val Ice = Color(0xFF73C7FF)
private val Action = Color(0xFFFF8C33)
private val SlotColors = listOf(Color(0xFFFF6B5C), Color(0xFF5CADFF), Color(0xFF73E07A), Color(0xFFFFCC4D))
/** Death: the unconscious sweep and the dead hero's outline (also the monsters' HP bars). */
private val Blood = Color(0xFFD94040)
/**
 * One color per monster position in a room (its card outline, and the damage numbers it deals), so you
 * can tell which monster hit you. Kept apart from the slot and element colors. Same as RRNet `Palette.monsters`.
 */
private val MonsterColors = listOf(Color(0xFFB07CFF), Color(0xFF36D6C3), Color(0xFFFF5FA2), Color(0xFFFFB13B))
fun monsterColor(index: Int): Color = MonsterColors[((index % MonsterColors.size) + MonsterColors.size) % MonsterColors.size]
val BloodPublic get() = Blood
val PanelPublic get() = Panel

/** Pixelify Sans (SIL OFL 1.1, art/fonts): the game's only typeface, to match the pixel art. */
internal val Pixelify = FontFamily(
    androidx.compose.ui.text.font.Font(R.font.pixelify_sans_regular, FontWeight.Normal),
    androidx.compose.ui.text.font.Font(R.font.pixelify_sans_medium, FontWeight.Medium),
    androidx.compose.ui.text.font.Font(R.font.pixelify_sans_semi_bold, FontWeight.SemiBold),
    androidx.compose.ui.text.font.Font(R.font.pixelify_sans_bold, FontWeight.Bold),
    androidx.compose.ui.text.font.Font(R.font.pixelify_sans_bold, FontWeight.Black),
)

/**
 * Pixelify Sans draws "fi", "fl", "ff" as ligatures that read as an "A" ("3 more All a bracket"); Android shapes with
 * `liga` on by default at zero letter spacing. Off in every theme style (a `Text` with its own `TextStyle` doesn't
 * get it). Twin of RRNet `PixelFont.ligaturesOffTracking`.
 */
internal const val NO_LIGATURES = "liga 0"

/** Material typography with every style in Pixelify Sans, ligatures off ([NO_LIGATURES]). */
private val PixelTypography = androidx.compose.material3.Typography().let { base ->
    androidx.compose.material3.Typography(
        displayLarge = base.displayLarge.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, fontFeatureSettings = NO_LIGATURES), displayMedium = base.displayMedium.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, fontFeatureSettings = NO_LIGATURES),
        displaySmall = base.displaySmall.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, fontFeatureSettings = NO_LIGATURES), headlineLarge = base.headlineLarge.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, fontFeatureSettings = NO_LIGATURES),
        headlineMedium = base.headlineMedium.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, fontFeatureSettings = NO_LIGATURES), headlineSmall = base.headlineSmall.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, fontFeatureSettings = NO_LIGATURES),
        titleLarge = base.titleLarge.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, fontFeatureSettings = NO_LIGATURES), titleMedium = base.titleMedium.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, fontFeatureSettings = NO_LIGATURES),
        titleSmall = base.titleSmall.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, fontFeatureSettings = NO_LIGATURES), bodyLarge = base.bodyLarge.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, fontFeatureSettings = NO_LIGATURES),
        bodyMedium = base.bodyMedium.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, fontFeatureSettings = NO_LIGATURES), bodySmall = base.bodySmall.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, fontFeatureSettings = NO_LIGATURES),
        labelLarge = base.labelLarge.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, fontFeatureSettings = NO_LIGATURES), labelMedium = base.labelMedium.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, fontFeatureSettings = NO_LIGATURES),
        labelSmall = base.labelSmall.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, fontFeatureSettings = NO_LIGATURES),
    )
}

// Shared with CharacterScreens.kt and PopLayer.kt.
val GoldPublic get() = Gold
val OkPublic get() = Ok
val WarnPublic get() = Warn
val MutedPublic get() = Muted
val TextColorPublic get() = TextColor
val BackgroundPublic get() = Background
val PixelifyPublic get() = Pixelify
@Composable fun FramePanelPublic(id: String, modifier: Modifier, pixelDp: Float = 0.5f,
                                  colorFilter: androidx.compose.ui.graphics.ColorFilter? = null,
                                  pixelDpFor: ((widthDp: Float, heightDp: Float) -> Float)? = null) = FramePanel(id, modifier, pixelDp, colorFilter, pixelDpFor)
val IcePublic get() = Ice
fun elementColorPublic(e: Element): Color = e.color()
@Composable fun PortraitDotPublic(id: Int, sizeDp: Int) = PortraitDot(id, sizeDp)
/** The fight's power bar (ArenaViews.kt's party cards): [value] is read only where it draws. */
@Composable fun PowerBarPublic(value: () -> Double, max: Int, name: String, color: Color, compact: Boolean = false,
                               pipHeight: androidx.compose.ui.unit.Dp = 12.dp, stepped: Boolean = false) =
    PowerBar(value, max, name, color, compact, pipHeight = pipHeight, stepped = stepped)
fun powerColorPublic(classId: String): Color = powerColor(classId)

private fun Element.color(): Color = when (this) {
    Element.PHYSICAL -> Color(0xFFCCC7BD)
    Element.FIRE -> Color(0xFFFF613D)
    Element.ICE -> Ice
    Element.HOLY -> Gold
    Element.POISON -> Color(0xFF73E066)
}

/** Every element has a word as well as a color (color is never the only cue). */
private fun Element.label(): String = name.lowercase().replaceFirstChar { it.uppercase() }

/** Power bar color per class (docs/01-game-design.md, "Power bars"). */
private fun powerColor(classId: String): Color = when (classId) {
    "mage" -> Ice
    "cleric" -> Gold
    else -> Action
}

private val PortraitColors = listOf(Color(0xFFF28C40), Color(0xFF66A6F2), Color(0xFFF2CC4D), Color(0xFFB373F2))
private fun portraitColor(id: Int) = PortraitColors[Math.floorMod(id - 1, PortraitColors.size)]

/** Phase 4 player screen: join (code, class, portrait), then cast cards at the monster. */
class MainActivity : ComponentActivity() {

    private val app: RuneRaidApp get() = application as RuneRaidApp

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            app.dittoService.refreshPermissions()
            missing = DittoSyncPermissions(this).missingPermissions().toList()
        }

    private var missing by mutableStateOf(emptyList<String>())
    /**
     * The top screen the player chose: every launch starts on the Main screen ([MainMenu]), never a saved choice. What
     * shows is [MainMenu.screen]: play in progress (a launch switch, bot mode) wins over the choice.
     */
    private var chosen by mutableStateOf(MainMenu.Screen.MENU)

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("screen", chosen.name)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Folding, unfolding and rotating recreate the activity; the clients live in RuneRaidApp, so
        // only this screen's own choice needs restoring, and the launch extras must not run again
        // (they would re-join the table or start another Arena match).
        if (savedInstanceState != null) {
            chosen = MainMenu.Screen.entries.firstOrNull { it.name == savedInstanceState.getString("screen") } ?: MainMenu.Screen.MENU
        } else applyLaunchExtras()
        // Recreated (fold, rotate) or a launch with no extras: Ditto mustn't wait for switches that never come.
        app.dittoService.setLaunchNetwork(com.ditto.runeraid.net.DittoService.LaunchNetwork())
        missing = DittoSyncPermissions(this).missingPermissions().toList()
        setContent {
            Box(Modifier.fillMaxSize()) {
                Content()
                // Kinbrava Mesh / Powered by Ditto over the first screen of a cold launch (`--ez splash false` skips it).
                var splash by remember { mutableStateOf(!app.splashShown) }
                if (splash) LaunchSplash(onDone = { splash = false })
                LaunchedEffect(Unit) { app.splashShown = true }
            }
        }
        // The Compose root paints every pixel (Background, FightBackground or ArenaBackgroundColor under the safe-area padding), so the
        // theme's window background was a hidden full-window fill on every frame (Debug GPU overdraw: one level under
        // everything). Every frame repaints the whole window (guide 02), so it was paid ~18 times a second in a duel.
        window.setBackgroundDrawable(null)
    }

    override fun onResume() {
        super.onResume()
        // The Game Mode docs: read it every time the app resumes (Game Booster or `cmd game mode` while in the background).
        app.gameMode.refresh()
        // A permission granted (or revoked) in Settings while we were away: the lobbies' "Missing: …" line follows it.
        missing = DittoSyncPermissions(this).missingPermissions().toList()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Game Booster (Samsung) and Game Dashboard (Pixel) are in-game overlays: changing the mode there may only take
        // and give back window focus, never pausing the activity. refresh() is a no-op when the mode didn't change.
        if (hasFocus) app.gameMode.refresh()
    }

    /**
     * `adb shell am start … --es joinCode …` on an app that is already running doesn't create the activity again:
     * Android hands the intent here ("intent has been delivered to currently running top-most instance"). Without
     * this the launch switches were dropped and the phone kept its saved bot mode's table, which pointed at a host
     * that was gone (`Rejected(InvalidTarget)` for good).
     */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (intent.extras?.isEmpty != false) return
        setIntent(intent)
        android.util.Log.i("RuneRaid", "launch switches from a new intent: ${intent.extras?.keySet()?.sorted()}")
        applyLaunchExtras()
    }

    private fun applyLaunchExtras() {
        // Debug: adb shell am start -n com.ditto.runeraid/com.ditto.runeraid.android.MainActivity \
        //   --es joinCode ABCD --es classId mage --ez autoPlay true --ez autoAim true --es transports ble|lan|p2p
        intent.getStringExtra("classId")?.let { app.tableClient.setClass(it) }
        // Debug: --es hero Name creates/selects a hero with that name (class from --es classId).
        intent.getStringExtra("hero")?.let { app.roster.announce(it, intent.getStringExtra("classId"), Portraits.ids.random()) }
        intent.getStringExtra("joinCode")?.let { code ->
            // Already at (or joining) this table (a repeated `am start`): leave it alone; join() would start the lookup over.
            val s = app.tableClient.state.value
            if (code.uppercase() == s.code && s.phase != TableClient.Phase.Idle) return@let
            app.tableClient.setCode(code); app.tableClient.join()
        }
        if (intent.getBooleanExtra("autoAim", false)) app.tableClient.autoAim = true
        // Debug: --ez autoPlay true turns bot mode on (Good; class from --es classId, table from --es joinCode),
        // for this launch only: the bot mode saved in System Configuration is left as it was.
        // The tournament match's auto-cast is this launch's only: a later intent without `--ez autoPlay true --es tourney`
        // turns it off (it is read again on the next match start).
        app.tournamentClient.matchClient.autoPlay = intent.getBooleanExtra("autoPlay", false) && intent.getStringExtra("tourney") != null
        if (intent.getBooleanExtra("autoPlay", false)) {
            app.arenaClient.autoPlay = true
            // With --es tourney it is the tournament match's auto-cast instead (TourneyMatchClient: the shared ArenaBot at
            // most every 1.5 s while live), never Raid bot mode (twin of RR_AUTOPLAY=1 with RR_TOURNEY on Apple).
            val tourney = intent.getStringExtra("tourney") != null
            if (intent.getStringExtra("arena") == null && !tourney) {
                startBot(com.ditto.runeraid.bot.BotSkill.GOOD, intent.getStringExtra("classId") ?: app.tableClient.state.value.classId,
                    intent.getStringExtra("joinCode"), remember = false)
            }
        }
        // Debug: --ez config true opens System Configuration at launch (screenshots).
        openConfigAtLaunch = intent.getBooleanExtra("config", false)
        // Debug: --ez splash false skips the launch splash (test runs, screenshots).
        if (!intent.getBooleanExtra("splash", true)) app.splashShown = true
        statsAtLaunch = intent.getStringExtra("stats")
        // Debug: --es event Name turns event mode on for this launch (not saved).
        intent.getStringExtra("event")?.let { app.tableClient.launchEvent(it) }
        // Debug: --es effects auto|full|reduced picks the effects for this launch (not saved; Auto follows Game Mode).
        com.ditto.runeraid.net.EffectsChoice.fromArg(intent.getStringExtra("effects"))?.let { app.tableClient.launchEffects(it) }
        // Debug: --es arena create|join starts an Arena match (join = the first open one).
        intent.getStringExtra("arena")?.let { chosen = MainMenu.Screen.ARENA; app.arenaClient.autoStart(it) }
        // Debug: --es arenaStage lava_bridge forces the Arena's arena (backdrop and name) for this launch, never saved; an
        // unknown id is ignored (the match seed picks).
        intent.getStringExtra("arenaStage")?.let { app.arenaClient.stageOverride = it }
        // Debug: --es arenaSudden 20 knocks my Arena hero out 20 s into the match; --es arenaDelay 1000 delays every Arena
        // rr_ctrl message to this phone by 1 s. For this launch, never saved (seeing a double knockout on real devices).
        intent.getStringExtra("arenaSudden")?.toIntOrNull()?.let { app.arenaClient.testSuddenS = it }
        intent.getStringExtra("arenaDelay")?.toLongOrNull()?.let { app.arenaClient.testDelayMs = it }
        // Debug: --es arenaMock 2v2 opens the Arena duel at once with look-only mock state (two opponents, a teammate; no
        // networking), for this launch only, never saved (ArenaMock).
        intent.getStringExtra("arenaMock")?.let { if (it == "2v2") { chosen = MainMenu.Screen.ARENA; app.arenaClient.startMock(it) } }
        // Debug: --es dropLive 20:close|abandon|dup|orphan drops only rr_live once, 20 s after it connects (StreamHub.setTestDrop).
        intent.getStringExtra("dropLive")?.let { com.ditto.runeraid.net.StreamHub.setTestDrop(it) }
        // Debug: --es tourney register|create|solo|join:CODE opens the Tournament screen and acts there (TournamentSwitch;
        // register = the selected hero into the newest joinable 1v1 tournament once one appears). This launch only.
        intent.getStringExtra("tourney")?.let { value ->
            if (com.ditto.runeraid.net.TournamentSwitch.phone(value) != null) chosen = MainMenu.Screen.TOURNAMENT
            app.tournamentClient.applyLaunchSwitch(value, app.roster.state.value.selected)
        }
        // Debug: --ez tourneyWatch true presses WATCH whenever the ladder offers it (phase 5, Decision 11; twin of
        // RR_TOURNEY_WATCH=1), so a lab phone nobody taps can watch. This launch only: an intent without it turns it off.
        app.tournamentClient.autoWatch = intent.getBooleanExtra("tourneyWatch", false)
        // Debug: --es transports ble|lan|p2p, then --es tcpConnect 10.0.2.2:4040 (connects straight to a host started
        // with RR_TCP_LISTEN=4040), in that order in one coroutine: the radios are set before the TCP server is added.
        val transportMode = TransportMode.fromArg(intent.getStringExtra("transports"))
        val tcpAddress = intent.getStringExtra("tcpConnect")
        // First launch: handed to DittoService before Ditto opens, so they apply before sync starts (no LAN moment on a
        // fresh install told Bluetooth-only). Later (a new intent, or Ditto already open): applied once it has started.
        val beforeStart = app.dittoService.setLaunchNetwork(
            com.ditto.runeraid.net.DittoService.LaunchNetwork(transportMode?.let { com.ditto.runeraid.net.TransportSet.of(it) }, tcpAddress))
        if (!beforeStart && (transportMode != null || tcpAddress != null)) {
            app.appScope.launch {
                app.dittoService.status.first { it.started }
                transportMode?.let { app.dittoService.setTransports(it) }
                tcpAddress?.let { app.dittoService.connectTcp(it) }
            }
        }
    }

    /** Bot mode on: hero "Bot <Class>" (made once, with a random portrait), then the client's bot. */
    private fun startBot(skill: com.ditto.runeraid.bot.BotSkill, classId: String, joinCode: String?, remember: Boolean = true) {
        // Mid-raid the seat keeps its hero (and class): the bot just takes over.
        if (app.tableClient.state.value.inRaid) { app.tableClient.startBot(skill, classId, joinCode, remember); return }
        val name = "Bot ${app.tableClient.balance.heroClass(classId).name}"
        val existing = app.roster.state.value.characters.firstOrNull { it.name == name }
        if (existing != null) app.roster.select(existing.id)
        else app.roster.save(com.ditto.runeraid.net.HeroCharacter(name = name, classId = classId, portraitId = Portraits.ids.random()))
        app.tableClient.startBot(skill, classId, joinCode, remember)
    }

    /**
     * CLEAR PLAYERS FROM DEVICE: bot mode off, out of the table or Arena match (the host frees the seat), every
     * hero gone ([com.ditto.runeraid.net.CharacterRoster.removeAll]), and straight to hero creation ([openBook]).
     * Network and event settings stay.
     */
    private fun clearPlayers(openBook: () -> Unit) {
        app.tableClient.stopBot()
        if (app.tableClient.state.value.phase != TableClient.Phase.Idle) app.tableClient.leave()
        if (app.arenaClient.state.value.phase != ArenaClient.Phase.Lobby) app.arenaClient.leave()
        app.roster.removeAll()
        app.tableClient.resetPlayer() // a fresh player id and no remembered code: the old seat can't be reclaimed
        chosen = MainMenu.Screen.MENU
        android.util.Log.i("RuneRaid", "players cleared from this device")
        openBook()
    }

    @Composable
    private fun Content() {
            MaterialTheme(colorScheme = darkColorScheme(), typography = PixelTypography) {
                val status by app.dittoService.status.collectAsStateWithLifecycle()
                // The table's UiState as a reader: nothing at the root reads it in composition (each screen selects what
                // it shows), so a State doesn't recompose the app.
                val tableState = app.tableClient.state.collectAsStateWithLifecycle()
                // The Arena's UiState as a reader too: in a duel it changes ~15 times a second (power), and only the
                // Arena screen's panels read it.
                val arenaState = app.arenaClient.state.collectAsStateWithLifecycle()
                // The hubs themselves, not their state: their pings and links are collected only where they're shown
                // (PingText, rememberConnected). The table's hub appears once Ditto starts; an Arena match makes its own.
                val tableHub by androidx.compose.runtime.produceState(app.tableClient.hub) {
                    while (value == null) { delay(200); value = app.tableClient.hub }
                }
                // The match's hub as a flow: made just after Connecting, so the ping and the opponent card fill in.
                val arenaHub by app.arenaClient.hubState.collectAsStateWithLifecycle()
                val heroes by app.roster.state.collectAsStateWithLifecycle()
                // Full effects only in Game Mode performance (or when forced); a change on resume reaches a running fight.
                val gameMode by app.gameMode.mode.collectAsStateWithLifecycle()
                val phoneSettings by app.tableClient.settings.effective.collectAsStateWithLifecycle()
                val effects = effectsLevel(gameMode, phoneSettings.effects)
                LaunchedEffect(effects) { android.util.Log.i("RuneRaid", "effects: $effects (game mode $gameMode, choice ${phoneSettings.effects})") }
                // The spellbook: null = closed, "" = new hero, else the id of the hero being edited.
                var book by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
                var showPresence by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
                // Event stats: MY CODES / LEADERBOARD (System Configuration). Debug `--es stats codes|leaderboard` opens one at launch.
                var showStats by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(statsAtLaunch) }
                val statsFlow = remember(status.started) { app.dittoService.stats?.data }
                val stats = statsFlow?.collectAsStateWithLifecycle()?.value ?: com.ditto.runeraid.net.StatsRecords()
                // Where this player is, for presence metadata `at` (drives how the mesh draws us). Derived: changes only
                // when the place does.
                val place by remember(tableState, arenaState) {
                    androidx.compose.runtime.derivedStateOf {
                        val table = tableState.value
                        val inRoom = table.raid?.monsters?.isNotEmpty() == true || table.roomIndex != null
                        when {
                            arenaState.value.phase != ArenaClient.Phase.Lobby -> PlayerMetadata.Place.ARENA
                            table.phase is TableClient.Phase.Connected && inRoom -> PlayerMetadata.Place.RAID
                            table.phase is TableClient.Phase.Connected -> PlayerMetadata.Place.LOBBY
                            else -> PlayerMetadata.Place.MENU
                        }
                    }
                }
                // The top screen on show: the player's choice, unless play is in progress (MainMenu.screen). That then
                // becomes the choice, so LEAVE comes back to that mode's lobby, not the Main screen.
                val atTable by remember(tableState) { androidx.compose.runtime.derivedStateOf { tableState.value.phase != TableClient.Phase.Idle } }
                val inMatch by remember(arenaState) { androidx.compose.runtime.derivedStateOf { arenaState.value.phase != ArenaClient.Phase.Lobby } }
                val screen = MainMenu.screen(chosen, atTable, inMatch)
                // Phase 4: my tournament match counts down or is live: no way back (MainMenu.canGoBack), it would stop it.
                val tourneyMatch = app.tournamentClient.matchClient
                val tourneyDuel by remember(tourneyMatch) { tourneyMatch.view.map { it.onDuelScreen }.distinctUntilChanged() }
                    .collectAsStateWithLifecycle(tourneyMatch.view.value.onDuelScreen)
                LaunchedEffect(screen) { chosen = screen }
                val resultsUp by remember(tableState) { androidx.compose.runtime.derivedStateOf { tableState.value.results != null } }
                // The Tournament lobby reports `lobby` (call: no new presence value, which older builds would not know).
                val presencePlace = if (screen == MainMenu.Screen.TOURNAMENT) PlayerMetadata.Place.LOBBY else place
                LaunchedEffect(presencePlace) { app.dittoService.setPlace(presencePlace) }
                // A fight (or its room results) on a window too short to play sideways (the Fold5's cover screen) is held
                // in portrait; everywhere else, and on any other window, the phone turns freely. Goes by the window's
                // shorter side, which turning doesn't change, so the lock can't flip with the rotation it causes; folding,
                // unfolding and leaving the room re-decide it (ScreenFit.lockPortrait).
                val smallestWidthDp = androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp
                val holdPortrait = com.ditto.runeraid.net.ScreenFit.lockPortrait(
                    inRoom = place == PlayerMetadata.Place.RAID && !resultsUp, smallestWidthDp = smallestWidthDp)
                LaunchedEffect(holdPortrait) {
                    val want = if (holdPortrait) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
                    else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    if (requestedOrientation != want) {
                        requestedOrientation = want
                        android.util.Log.i("RuneRaid", "orientation: " + if (holdPortrait) "portrait held (a fight on a $smallestWidthDp dp window)" else "free")
                    }
                }
                // At a table (lobby, raid, Arena) the screen stays on: you may watch for a while without
                // touching it (waiting for the host, watching after you fall). Menus sleep as usual.
                val view = androidx.compose.ui.platform.LocalView.current
                DisposableEffect(presencePlace) {
                    view.keepScreenOn = presencePlace != PlayerMetadata.Place.MENU
                    onDispose { view.keepScreenOn = false }
                }
                androidx.compose.runtime.CompositionLocalProvider(LocalStats provides stats, LocalEffects provides effects, LocalGameMode provides gameMode) {
                Box(Modifier.fillMaxSize()) {
                PlayerScreen(
                    shelf = {
                        HeroShelf(heroes, app.roster, app.tableClient.balance, onCreate = { book = "" }, onEdit = { book = it.id })
                    },
                    hasHero = heroes.selected != null,
                    screen = screen,
                    canGoBack = MainMenu.canGoBack(screen, seated = tableState.value.phase is TableClient.Phase.Connected, inMatch = inMatch,
                        inTourneyDuel = tourneyDuel),
                    // Back while still looking for the table or connecting gives that up.
                    onScreen = { if (it == MainMenu.Screen.MENU && atTable) app.tableClient.leave(); chosen = it },
                    arenaState = arenaState,
                    arenaHub = arenaHub,
                    arenaClient = app.arenaClient,
                    tournamentClient = app.tournamentClient,
                    hero = heroes.selected,
                    status = status,
                    tableState = tableState,
                    tableHub = tableHub,
                    client = app.tableClient,
                    missingPermissions = missing,
                    onRequestPermissions = { permissionLauncher.launch(missing.toTypedArray()) },
                    onOpenPresence = { showPresence = true },
                    onStartBot = { skill, cls, code -> startBot(skill, cls, code) },
                    onClearPlayers = { clearPlayers { book = "" } },
                    onOpenStats = { showStats = it },
                )
                book?.let { id ->
                    SpellbookScreen(app.roster, app.tableClient.balance, heroes.characters.firstOrNull { it.id == id },
                        canDelete = heroes.characters.size > 1, onClose = { book = null })
                }
                if (showPresence) {
                    PresenceScreen(
                        app.dittoService,
                        className = { id -> runCatching { app.tableClient.balance.heroClass(id).name }.getOrNull() },
                        onClose = { showPresence = false },
                    )
                }
                when (showStats) {
                    "codes" -> MyCodesScreen(heroes.selected?.id) { showStats = null }
                    "leaderboard" -> LeaderboardScreen(app.tableClient.eventName) { showStats = null }
                }
                }
                }
            }
    }
}

/** Debug `--ez config true`: System Configuration opens at launch (screenshots). */
private var openConfigAtLaunch = false
/** Debug `--es stats codes|leaderboard`: MY CODES or the LEADERBOARD opens at launch (screenshots). */
private var statsAtLaunch: String? = null

/**
 * How the player screens arrange themselves for the space they get. It goes by the window's size,
 * never the device, so it follows a foldable as it opens and closes and a phone as it rotates.
 * Twin of RRNet's `PlayerLayout` (PlayerView.swift).
 */
private data class PlayerLayout(
    /** Two columns: the battlefield on the left, your HP, power and hand on the right. */
    val wide: Boolean,
    /** Not much height for this arrangement: compact party cards and shorter hand cards. */
    val tight: Boolean,
) {
    /**
     * Wide but short: a phone on its side, a cover screen in landscape. The title row moves into a column, screens
     * split into two columns that each scroll, and the fight's side column puts you first.
     */
    val short get() = wide && tight
    val cardMinHeight get() = if (tight) 92.dp else 120.dp
    /** A phone on its side gets the shortest cards: the monster art above the hand needs every dp. */
    val cardMaxHeight get() = if (short) 100.dp else if (tight) 116.dp else 140.dp
    /** The right-hand column in the wide layout: you and the party. */
    fun sideWidth(width: androidx.compose.ui.unit.Dp) = minOf(380.dp, width * 0.34f)

    companion object {
        fun of(width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp): PlayerLayout {
            val wide = width >= 600.dp && width >= height * 0.85f
            return PlayerLayout(wide, height < if (wide) 520.dp else 720.dp)
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class) // ModalBottomSheet
@Composable
private fun PlayerScreen(
    shelf: @Composable () -> Unit,
    hasHero: Boolean,
    /** The top screen on show: the Main screen, Raid or the Arena. */
    screen: MainMenu.Screen,
    /** An idle lobby: the header's back arrow and the system Back go to the Main screen. */
    canGoBack: Boolean,
    onScreen: (MainMenu.Screen) -> Unit,
    /** The Arena's UiState as a reader: only the Arena screen's panels read it. */
    arenaState: androidx.compose.runtime.State<ArenaClient.UiState>,
    arenaHub: StreamHub?,
    arenaClient: ArenaClient,
    tournamentClient: com.ditto.runeraid.net.TournamentClient,
    /** The selected hero on the shelf (REGISTER enters it). */
    hero: com.ditto.runeraid.net.HeroCharacter?,
    status: DittoStatus,
    /** The table's UiState as a reader: only the screen that shows a value reads it. */
    tableState: androidx.compose.runtime.State<TableClient.UiState>,
    tableHub: StreamHub?,
    client: TableClient,
    missingPermissions: List<String>,
    onRequestPermissions: () -> Unit,
    onOpenPresence: () -> Unit,
    onStartBot: (com.ditto.runeraid.bot.BotSkill, String, String?) -> Unit,
    onClearPlayers: () -> Unit,
    onOpenStats: (String) -> Unit,
) {
    val arenaMode = screen == MainMenu.Screen.ARENA
    // The PvP Tournament lobby (TournamentScreens.kt), on the Arena's flat background.
    val tournamentMode = screen == MainMenu.Screen.TOURNAMENT
    // Phase 4: this phone's tournament match connects only while the tournament screen shows (leaving it stops the match).
    LaunchedEffect(tournamentMode) { tournamentClient.setScreenActive(tournamentMode) }
    val atMenu = screen == MainMenu.Screen.MENU
    // Phase 5: watching a tournament match (WATCH), until STOP WATCHING or Back. Its own flow, so the tournament's other
    // state changes recompose nothing here.
    val tourneyWatching by remember(tournamentClient) { tournamentClient.state.map { it.watching }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(tournamentClient.state.value.watching)
    // Back (the gesture and the header's arrow): while watching it stops watching and shows the ladder (Decision 7, never
    // blocked); otherwise the Main screen.
    val back = { if (tournamentMode && tourneyWatching) tournamentClient.stopWatching() else onScreen(MainMenu.Screen.MENU) }
    androidx.activity.compose.BackHandler(enabled = canGoBack) { back() }
    // Which screen: derived from the State, so a State that doesn't change the screen recomposes nothing here.
    val route by remember(tableState) { androidx.compose.runtime.derivedStateOf { TableRoute.of(tableState.value) } }
    // Connected to the host: its own distinct flow (not the whole hub state, which changes with every ping).
    val connected by rememberConnected(tableHub, route.hostKey)
    // The host (or the Arena opponent) for the screens that show its card or ping (lobby, join, System Configuration):
    // read only there, never in a fight.
    val raidHost = rememberPeer(tableHub, route.hostKey)
    val arenaRoute by remember(arenaState) { androidx.compose.runtime.derivedStateOf { ArenaRoute.of(arenaState.value) } }
    val arenaPeer = rememberPeer(arenaHub, arenaRoute.opponentKey)
    val hostState = if (arenaMode) arenaPeer else raidHost
    val pingHub = if (arenaMode) arenaHub else tableHub
    val pingKey = if (arenaMode) arenaRoute.opponentKey else route.hostKey
    val bot = remember(tableState) { androidx.compose.runtime.derivedStateOf { tableState.value.bot } }
    // System Configuration: SETTINGS on the Main screen; also 5 taps on the brand within 3 s (test runs) and the BOT badge.
    var showConfig by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(openConfigAtLaunch) }
    var titleTaps by remember { mutableStateOf(emptyList<Long>()) }
    // Safe areas without the keyboard: only the join screen's scroll column makes room for it (imePadding), so the
    // keyboard neither resizes the layout (a short window flipping layouts mid-typing) nor is padded twice.
    // A Raid fight sits on the charcoal gradient (FightBackground); the Arena, every phase from its lobby to the result, on
    // one flat colour (ArenaBackgroundColor: user, 2026-11-23, the gradient cost the duel GPU time); every other screen on
    // the plain background.
    val fightScreen = !arenaMode && connected && !route.results && !route.roomResults && route.inRoom
    // The Main screen's backdrop runs edge to edge, under the safe areas.
    if (atMenu) MainMenuBackground()
    BoxWithConstraints(Modifier.fillMaxSize().then(if (atMenu) Modifier else if (arenaMode || tournamentMode) Modifier.background(ArenaBackgroundColor) else if (fightScreen) FightBackground else Modifier.background(Background))
        .windowInsetsPadding(WindowInsets.safeDrawing.exclude(WindowInsets.ime))) {
        val screenW = constraints.maxWidth.toFloat()
        val screenH = constraints.maxHeight.toFloat()
        val layout = PlayerLayout.of(maxWidth, maxHeight)
        val width = maxWidth
        val inRoomNow = connected && route.inRoom
        val fighting = !arenaMode && !(connected && route.results) && inRoomNow && !route.roomResults
        val joining = !atMenu && !arenaMode && !tournamentMode && !(connected && route.results) && !inRoomNow && !(connected && route.atTable)
        // A phone on its side (or a cover screen in landscape): the title row moves into a column (the join screen's
        // left column, the fight's side column) so the content gets the full height.
        val titleInColumn = layout.short && joining

        // A lobby's header: the way back to the Main screen (an idle lobby only), the brand (5 taps: System
        // Configuration, the test shortcut) and the mode ("RAID · WITH A HOST"), then the BOT badge, the ping and LEAVE.
        // Settings and the Presence Viewer are on the Main screen only.
        @Composable
        fun TitleRow() {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (canGoBack) BackArrow(if (tournamentMode && tourneyWatching) StopWatchingLabel else "Back to the main screen") { back() }
                GameBrand(modifier = Modifier.pointerInput(Unit) {
                        detectTapGestures {
                            val now = SystemClock.elapsedRealtime()
                            titleTaps = (titleTaps + now).filter { now - it <= 3_000 }
                            if (titleTaps.size >= 5) { titleTaps = emptyList(); showConfig = true }
                        }
                    })
                screen.header?.let {
                    // Shrinks to fit two lines (Task 8 Bug 4: on the Fold5 cover the Back arrow left room for "PVP" /
                    // "TOURNAMENT ·" only, and "WITH A HOST" was cut).
                    Text(it, color = Gold, fontFamily = Pixelify, fontWeight = FontWeight.Bold, maxLines = 2, autoSize = HeaderAutoSize,
                        modifier = Modifier.weight(1f, fill = false).semantics { heading() })
                }
                bot.value?.let { BotBadge(it.skill) { showConfig = true } }
                Spacer(Modifier.weight(0.01f))
                // Arena duel, or a Raid room in progress; the lobby's connection panel already shows the ping.
                val inRoom = connected && route.inRoom
                if (arenaMode || inRoom) PingText(pingHub, pingKey, 12.sp, oneLine = false)
                // In the lobby: the way out sits next to the cog, always on screen.
                if (!arenaMode && connected && !inRoom && route.atTable) {
                    PixelButton("LEAVE", compact = true, tint = Color(0xFFFF7366), onClick = client::leave)
                }
            }
        }

        // The missing Bluetooth / nearby-devices permissions and the button that asks for them; gone once granted. Every
        // lobby shows it (Raid, Arena, Tournament): whichever mode a fresh install opens first is where it is asked.
        @Composable
        fun PermissionProblems() {
            if (missingPermissions.isNotEmpty()) {
                Text("Missing: " + missingPermissions.joinToString { it.substringAfterLast('.') }, color = Warn)
                Button(onClick = onRequestPermissions) { Text("Grant Bluetooth & nearby Wi-Fi") }
            }
        }

        @Composable
        fun JoinProblems() {
            ReadTable(tableState) { table -> (table.error ?: status.error)?.let { Text(it, color = Warn) } }
            PermissionProblems()
        }

        if (atMenu) {
            MainMenuScreen(layout.short, layout.tight, status.deviceCode,
                Modifier.padding(horizontal = 16.dp, vertical = if (layout.short) 8.dp else 16.dp)) { item ->
                when (item) {
                    MainMenu.Item.DEMO -> {}   // shown, does nothing yet
                    MainMenu.Item.RAID -> onScreen(MainMenu.Screen.RAID)
                    MainMenu.Item.ARENA -> onScreen(MainMenu.Screen.ARENA)
                    MainMenu.Item.TOURNAMENT -> onScreen(MainMenu.Screen.TOURNAMENT)
                    MainMenu.Item.LEADERBOARDS -> onOpenStats("leaderboard")
                    MainMenu.Item.SETTINGS -> showConfig = true
                    MainMenu.Item.PRESENCE -> onOpenPresence()
                }
            }
        } else Column(
            // Less padding top and bottom on a short window: every dp goes to the content.
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = if (layout.short) 8.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // The fight has its own one-line header (room, clock, score, ping, BOT), so the monsters get the height; the
            // lobby header stays on every other screen.
            if (!titleInColumn && !fighting) TitleRow()
            val fill = Modifier.weight(1f)
            if (arenaMode) {
                ArenaScreen(arenaState, arenaClient, tableState, layout, width, fill, shelf, hasHero, dittoError = status.error,
                    permissions = { PermissionProblems() })
            } else if (tournamentMode) {
                // Phase 4: my match's countdown and duel on the Arena's duel screen (one column); otherwise the lobby, with
                // YOU'RE UP or the result above the ladder.
                // Starts from the current value: a rotation or fold mid-duel recreates the activity, and starting at false
                // would compose the lobby for a frame and drop the duel's selected card.
                val onDuel by remember(tournamentClient) { tournamentClient.matchClient.view.map { it.onDuelScreen }.distinctUntilChanged() }
                    .collectAsStateWithLifecycle(tournamentClient.matchClient.view.value.onDuelScreen)
                // Phase 5: watching shows the watch screen (the duel read-only from the countdown to the result, else its
                // card) with STOP WATCHING, in place of the lobby.
                val matchWatching by remember(tournamentClient) { tournamentClient.matchClient.view.map { it.watching }.distinctUntilChanged() }
                    .collectAsStateWithLifecycle(tournamentClient.matchClient.view.value.watching)
                if (onDuel) TournamentDuel(tournamentClient.matchClient, tableState, layout, width, fill)
                else if (tourneyWatching || matchWatching) TourneyWatchScreen(tournamentClient, fill) { m ->
                    TournamentDuel(tournamentClient.matchClient, tableState, layout, width, m)
                }
                else TournamentScreen(tournamentClient, hero, shelf, fill, permissions = { PermissionProblems() })
            } else if (connected && route.results) {
                // The run's end: VICTORY (the boss room's results) or the results panel, chosen from a derived value.
                val end by remember(tableState) { androidx.compose.runtime.derivedStateOf { RunEnd.of(tableState.value) } }
                end?.let { (results, victory, runClaim) ->
                    if (victory) {
                        // VICTORY: the boss room's results with the whole run's totals.
                        RoomResultsScreen(tableState, client, layout, fill) {
                            runClaim?.let { ClaimCodeCard(it, layout.tight) }
                            Text("Waiting for the host to start the next raid…", color = Muted, fontSize = 14.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            PixelButton("LEAVE", compact = true, onClick = client::leave)
                        }
                    } else {
                        ResultsPanel(results, fill, claim = runClaim, compact = layout.tight,
                            twoColumns = layout.short, onLeave = client::leave)
                    }
                }
            } else if (inRoomNow && route.roomResults) {
                RoomResultsScreen(tableState, client, layout, fill) {}
            } else if (inRoomNow) {
                Battle(tableState, client, screenH, layout, width, fill,
                    headerIcons = {
                        // The fight's one-line header (RoomHeader): the ping and the BOT badge. Settings and the Presence
                        // Viewer are on the Main screen only. Both read their own values (PingText, the derived bot).
                        PingText(tableHub, route.hostKey, 10.sp)
                        bot.value?.let { BotBadge(it.skill, compact = true) { showConfig = true } }
                    },
                    // The brand isn't shown in a fight: 5 taps on the room label open System Configuration (test runs).
                    onRoomLabelTap = {
                        val now = SystemClock.elapsedRealtime()
                        titleTaps = (titleTaps + now).filter { now - it <= 3_000 }
                        if (titleTaps.size >= 5) { titleTaps = emptyList(); showConfig = true }
                    })
            } else if (connected && route.atTable) {
                ReadTable(tableState) { table ->
                    LobbyScreen(table, hostState.value, layout.wide, fill, client.balance, onVote = client::voteDifficulty, onLeave = client::leave)
                }
            } else if (layout.short) {
                // A phone on its side: two columns that each scroll. The header and the host card on the left (the keyboard
                // shrinks only this one, and the CODE field scrolls into view), your heroes on the right.
                Row(fill, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.weight(1f).fillMaxHeight().imePadding().verticalScroll(androidx.compose.foundation.rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        TitleRow()
                        ReadTable(tableState) { table -> JoinCode(status, table, client, connected, hostState.value, hasHero) }
                    }
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(androidx.compose.foundation.rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        shelf()
                        if (connected) Text("Waiting for the host to start the room…", color = Muted)
                        JoinProblems()
                    }
                }
            } else {
                // The host card and the heroes scroll together; the keyboard shrinks the scroll (imePadding) and the CODE
                // field scrolls into view.
                Column(fill.imePadding().verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ReadTable(tableState) { table -> JoinCode(status, table, client, connected, hostState.value, hasHero) }
                    shelf()
                    if (connected) Text("Waiting for the host to start the room…", color = Muted)
                    JoinProblems()
                }
            }
        }
    }
    if (showConfig) {
        // System Configuration (slides up; drag down or CLOSE). CLOSE saves the radios and the event.
        androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = { showConfig = false },
            // Opens full height (no half-open state).
            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Background,
        ) {
            // Only the fields it shows ([ConfigInputs]): the sheet may be open over a fight.
            val config by remember(tableState) { androidx.compose.runtime.derivedStateOf { ConfigInputs.of(tableState.value) } }
            SystemConfigContent(
                status, config, client, client.balance,
                peerCard = { hostState.value?.let { HostCard(it, if (arenaMode) "Opponent" else "Host") } },
                onStartBot = onStartBot,
                onClearPlayers = { showConfig = false; onClearPlayers() },
                onOpenPresence = { showConfig = false; onOpenPresence() },
                onOpenCodes = { showConfig = false; onOpenStats("codes") },
                onOpenLeaderboard = { showConfig = false; onOpenStats("leaderboard") },
                onClose = { showConfig = false },
            )
        }
    }
}

/** Which player screen the State asks for (the rest of the State is read by the screen shown). */
private data class TableRoute(
    /** A room is on (monsters in the State, or the room index known). */
    val inRoom: Boolean,
    val results: Boolean,
    val roomResults: Boolean,
    /** Seated at a table (the lobby, when no room is on). */
    val atTable: Boolean,
    val hostKey: String?,
) {
    companion object {
        fun of(t: TableClient.UiState) = TableRoute(
            inRoom = t.raid?.monsters?.isNotEmpty() == true || t.roomIndex != null,
            results = t.results != null, roomResults = t.roomResults != null,
            atTable = t.phase is TableClient.Phase.Connected, hostKey = t.hostPeerKey,
        )
    }
}

/** The run's end, for the results route: the results, whether it's VICTORY (the boss room's board is up) and the prize code. */
private data class RunEnd(val results: TableClient.RaidResults, val victory: Boolean, val runClaim: com.ditto.runeraid.stats.LocalClaim?) {
    companion object {
        fun of(t: TableClient.UiState): RunEnd? {
            val results = t.results ?: return null
            return RunEnd(results, results.victory && t.roomResults?.lastRoom == true, t.runClaim)
        }
    }
}

/** What the screen around the Arena reads of its State: in the lobby, and the opponent's peer key (ping, card). */
private data class ArenaRoute(val lobby: Boolean, val opponentKey: String?) {
    companion object {
        fun of(a: ArenaClient.UiState) = ArenaRoute(a.phase == ArenaClient.Phase.Lobby, a.opponent?.peerKey)
    }
}

/**
 * Reads the State for [content] in its own scope: a State recomposes only this, not the screen around it. For the
 * screens that take the whole UiState (lobby, join, results, Arena, System Configuration).
 */
@Composable
private fun ReadTable(state: androidx.compose.runtime.State<TableClient.UiState>, content: @Composable (TableClient.UiState) -> Unit) {
    content(state.value)
}

/** Whether the host's control stream is open: a distinct flow of the hub state (a ping doesn't change it). */
@Composable
private fun rememberConnected(hub: StreamHub?, hostKey: String?): androidx.compose.runtime.State<Boolean> {
    fun of(s: HubState) = s.peers.firstOrNull { it.peerKey == hostKey }?.openTopics?.contains(StreamTopic.CTRL) == true
    val flow = remember(hub, hostKey) { hub?.state?.map(::of)?.distinctUntilChanged() ?: kotlinx.coroutines.flow.flowOf(false) }
    return flow.collectAsStateWithLifecycle(initialValue = remember(hub, hostKey) { hub?.state?.value?.let(::of) ?: false })
}

/** The peer [peerKey] as the hub sees it (its card, its ping), for the screens that show it. */
@Composable
private fun rememberPeer(hub: StreamHub?, peerKey: String?): androidx.compose.runtime.State<HubPeer?> {
    fun of(s: HubState) = s.peers.firstOrNull { it.peerKey == peerKey }
    val flow = remember(hub, peerKey) { hub?.state?.map(::of)?.distinctUntilChanged() ?: kotlinx.coroutines.flow.flowOf(null) }
    return flow.collectAsStateWithLifecycle(initialValue = remember(hub, peerKey) { hub?.state?.value?.let(::of) })
}

/** "12 ms": the round trip to [peerKey], a leaf collecting only that number (it changes about once a second). */
@Composable
private fun PingText(hub: StreamHub?, peerKey: String?, fontSize: androidx.compose.ui.unit.TextUnit, oneLine: Boolean = true) {
    fun of(s: HubState) = s.peers.firstOrNull { it.peerKey == peerKey }?.rttMs
    val flow = remember(hub, peerKey) { hub?.state?.map(::of)?.distinctUntilChanged() ?: kotlinx.coroutines.flow.flowOf(null) }
    val rtt by flow.collectAsStateWithLifecycle(initialValue = remember(hub, peerKey) { hub?.state?.value?.let(::of) })
    rtt?.let {
        if (oneLine) Text("$it ms", color = Muted, fontFamily = Pixelify, fontSize = fontSize, maxLines = 1, softWrap = false)
        else Text("$it ms", color = Muted, fontFamily = Pixelify, fontSize = fontSize)
    }
}

/**
 * The host card: the CODE field (the 4 letters on the host's screen) and JOIN, and the status line. The heroes go under
 * it (or beside it on a phone on its side). This device's code is on the Main screen.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun JoinCode(status: DittoStatus, table: TableClient.UiState, client: TableClient, connected: Boolean, host: HubPeer?,
                     hasHero: Boolean) {
    // Typing the code: keep the field in view as the keyboard comes up (each step of its animation shrinks the scroll).
    val requester = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    val imeBottom = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current)
    LaunchedEffect(focused, imeBottom) { if (focused && imeBottom > 0) requester.bringIntoView() }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(requester).background(Panel, RoundedCornerShape(10.dp))
        .border(1.5.dp, Muted.copy(alpha = 0.35f), RoundedCornerShape(10.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text("HOST", color = Muted, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 12.sp)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = table.code,
            onValueChange = client::setCode,
            placeholder = { Text("CODE") },
            singleLine = true,
            textStyle = MaterialTheme.typography.headlineMedium.copy(color = Gold, fontFamily = Pixelify, fontWeight = FontWeight.Black),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { client.join() }),
            modifier = Modifier.weight(1f).onFocusChanged { focused = it.isFocused },
        )
        PixelButton("JOIN", enabled = table.code.length == 4 && status.started && hasHero, compact = true, onClick = client::join)
    }
    Text(phaseText(status, table, host, connected), color = if (connected) Ok else TextColor, fontFamily = Pixelify)
    }
}

/** "Stop watching" (shared [com.ditto.runeraid.tournament.PhoneText.stopWatchingLabel]), the header arrow's label while watching. */
private val StopWatchingLabel = com.ditto.runeraid.tournament.Registration.phoneText.stopWatchingLabel

/** The lobby header's way back to the Main screen (while watching a tournament match: stop watching): a gold chevron, 40 dp to tap. */
@Composable
private fun BackArrow(label: String = "Back to the main screen", onClick: () -> Unit) {
    Box(Modifier.size(40.dp).clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.size(12.dp, 20.dp)) {
            val path = androidx.compose.ui.graphics.Path().apply { moveTo(size.width, 0f); lineTo(0f, size.height / 2f); lineTo(size.width, size.height) }
            drawPath(path, Gold, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round,
                join = androidx.compose.ui.graphics.StrokeJoin.Round))
        }
    }
}

@Composable
private fun ClassPortraitPicker(table: TableClient.UiState, client: TableClient) {
    Text("CLASS", color = Muted, style = MaterialTheme.typography.labelMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        client.balance.classes.forEach { cls ->
            Choice(selected = table.classId == cls.id, color = powerColor(cls.id), onClick = { client.setClass(cls.id) }, modifier = Modifier.weight(1f)) {
                Text(cls.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                Text(cls.role, fontSize = 11.sp)
            }
        }
    }
    Text("PORTRAIT · ${Portraits.name(table.portraitId)}", color = Muted, style = MaterialTheme.typography.labelMedium)
    val listState = androidx.compose.foundation.lazy.rememberLazyListState(
        initialFirstVisibleItemIndex = (Portraits.ids.indexOf(table.portraitId) - 2).coerceAtLeast(0),
    )
    androidx.compose.foundation.lazy.LazyRow(state = listState, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // Keyed by portrait id (unique Ints); one content type, so scrolled-off items' slots are reused.
        items(Portraits.ids.size, key = { Portraits.ids[it] }, contentType = { "portrait" }) { i ->
            val id = Portraits.ids[i]
            val selected = table.portraitId == id
            Box(
                Modifier
                    .border(4.dp, if (selected) Gold else Color.Transparent, CircleShape)
                    .padding(3.dp)
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { client.setPortrait(id) })
                    .semantics { contentDescription = "${Portraits.name(id)} portrait" },
            ) { PortraitDot(id, 64) }
        }
    }
}

@Composable
private fun Choice(selected: Boolean, color: Color, onClick: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    Column(
        modifier = modifier
            .heightIn(min = 64.dp)
            .background(if (selected) color else Panel, RoundedCornerShape(10.dp))
            .border(2.dp, color.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides if (selected) Background else TextColor,
        ) { content() }
    }
}

/**
 * The fight, as a game screen (`FightSection`): one column on a phone in portrait (and a closed foldable's cover), top to
 * bottom Header · Message · Monsters · Party · Cards · Belt · You, so drags to the monsters, a teammate or yourself stay
 * short. When wide, two columns: the monsters in their room on the left; Message, Party, Cards, Belt and You on the right.
 * The party shows only the others; solo has no party row. Twin of RRNet's `PlayerView.battle`.
 *
 * [state] is a reader, not a value: nothing here reads it in composition. Each panel selects its own inputs from it
 * (`derivedStateOf`), so a State recomposes only the panels whose inputs changed, never the fight around them.
 */
@Composable
private fun Battle(state: androidx.compose.runtime.State<TableClient.UiState>, client: TableClient, screenH: Float, layout: PlayerLayout,
                   width: androidx.compose.ui.unit.Dp, modifier: Modifier,
                   /** The fight header's ping, BOT badge, mesh graph and cog (RoomHeader). */
                   headerIcons: @Composable () -> Unit = {},
                   /** A tap on the room label (5 in 3 s: System Configuration). */
                   onRoomLabelTap: () -> Unit = {}) {
    // Text grows with the system font scale up to 1.3 here (RRNet caps Dynamic Type for the fight), so the hand, belt and
    // You card stay on screen on the smallest windows; menus keep the full range.
    val outer = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(outer.density, outer.fontScale.coerceAtMost(FIGHT_FONT_SCALE_MAX)),
        // The fight's one clock (FightClock.kt): read only where it's drawn.
        LocalFightClock provides rememberFightClock(),
    ) {
        BattleContent(state, client, screenH, layout, width, modifier, headerIcons, onRoomLabelTap)
    }
}

/** The largest font scale the fight screen uses (Review: the Fold5 cover at 1.3 keeps everything on screen). */
private const val FIGHT_FONT_SCALE_MAX = 1.3f

/**
 * The largest font scale the Message card uses: it is always two rows tall, so at 1.3 it took the monster panel's height
 * (Adam at about a third of his size) and cut the warning title on the Fold5 cover. RRNet's `messageTextCap`.
 */
private const val MESSAGE_FONT_SCALE_MAX = 1.15f

/**
 * Everything the fight's panels share, made once per fight screen and never replaced: the State reader, the picks and
 * drag flags ([FightInputs]), where things are ([FightFrames], plain fields), the actions the callbacks run
 * ([FightActions], reading the latest State at event time) and the clocks.
 */
private class Fight(
    val client: TableClient,
    val state: androidx.compose.runtime.State<TableClient.UiState>,
    val clock: androidx.compose.runtime.State<Long>,
    selected: androidx.compose.runtime.MutableState<Int?>,
    selectedBelt: androidx.compose.runtime.MutableState<Int?>,
    /** Dead: the player chose to keep watching (no "You died" panel). */
    val watching: androidx.compose.runtime.MutableState<Boolean>,
    density: Float,
) {
    val inputs = FightInputs(state, selected, selectedBelt) { client.balance.cardByWireId(it) }
    val frames = FightFrames()
    val actions = FightActions(inputs, frames, object : FightSink {
        override fun cast(card: CardDef, monster: Int?, heroSlot: Int?) = client.cast(card, monster = monster, heroSlot = heroSlot)
        override fun useItem(itemWireId: Int, heroSlot: Int?) = client.useItem(itemWireId, heroSlot)
    }, density)
    val balance get() = client.balance

    /**
     * Predicted power at the fight clock: the bar refills smoothly between States (the clock's 50 ms step). It reads the
     * State too, so it recomputes when a State arrives (a card spent); `predictedPower` reads the client's StateFlow.
     */
    val power: () -> Double = { state.value; client.predictedPower(clock.value) }

    /** The pending heal catch answered now (a tap or swipe up on the Message card); nothing pending, nothing happens. */
    fun catchNow() {
        val pending = state.value.pendingCatch ?: return
        val (success, accuracy) = com.ditto.runeraid.net.HealCatchGrade.answer(com.ditto.runeraid.net.HealCatchGrade.progress(pending, SystemClock.elapsedRealtime()))
        client.answerCatch(success, accuracy)
    }

    /** The hero a charge is winding up on (their card, or the You card, gets a TARGET! tag). */
    fun chargeTarget(raid: TableClient.RaidView?): Int? =
        raid?.telegraph?.takeIf { balance.ability(it.ability)?.kind == com.ditto.runeraid.rules.AbilityKind.CHARGE }?.abilityTarget

    // ---- Bot mode: the finger acts out the bot's moves. Its frame clock runs inside the finger overlay ([BotFinger]);
    // the cards and the INTERRUPT button read it only in layout, draw or derived flags, so nothing recomposes per frame.

    /** Written every frame by [BotFinger] while a bot gesture is playing. */
    val botClock = androidx.compose.runtime.mutableLongStateOf(SystemClock.elapsedRealtime())

    fun botGesture(now: Long): com.ditto.runeraid.bot.BotGesture? {
        val t = state.value
        if (!t.botActive) return null
        return t.botGestures.lastOrNull { now in it.startMs..(it.releaseMs + FADE_MS) }
    }

    /** A tap stays on its button (an Interrupt names the monster, but the finger doesn't go there). */
    fun gestureTarget(g: com.ditto.runeraid.bot.BotGesture): androidx.compose.ui.geometry.Rect? =
        if (g.kind == com.ditto.runeraid.bot.BotGesture.Kind.INTERRUPT) null
        else g.targetMonster?.let { frames.monsters[it] } ?: g.targetHero?.let { frames.heroes[it] }

    fun gestureSource(g: com.ditto.runeraid.bot.BotGesture): androidx.compose.ui.geometry.Rect? = when (g.kind) {
        com.ditto.runeraid.bot.BotGesture.Kind.CARD -> frames.cards[g.wireId]
        com.ditto.runeraid.bot.BotGesture.Kind.POTION -> frames.belt[g.wireId]
        com.ditto.runeraid.bot.BotGesture.Kind.CATCH -> frames.catch.rect()
        com.ditto.runeraid.bot.BotGesture.Kind.INTERRUPT -> frames.interrupt.rect()
        // The results screen's CONTINUE and potions are drawn by RoomResultsScreen (its own finger), not here.
        com.ditto.runeraid.bot.BotGesture.Kind.CONTINUE_ROOM, com.ditto.runeraid.bot.BotGesture.Kind.LOOT -> null
    }

    /** The bot's finger in the fight box's px (null: no gesture playing). Read in the finger dot's layer. */
    fun botFinger(): Offset? {
        val now = botClock.longValue
        val g = botGesture(now) ?: return null
        val from = gestureSource(g) ?: return null
        val origin = frames.battle.rect()?.topLeft ?: Offset.Zero
        return botFingerAt(g, now, from, gestureTarget(g), actions.density)?.minus(origin)
    }

    /** How far the bot is dragging hand card [id] (root px), or null. Read in the card's `offset { }`. */
    fun botCardDrag(id: Int): Offset? {
        val now = botClock.longValue
        val g = botGesture(now)?.takeIf { it.kind == com.ditto.runeraid.bot.BotGesture.Kind.CARD && it.wireId == id } ?: return null
        val card = frames.cards[id] ?: return null
        return botCardDrag(g, now, card, gestureTarget(g), actions.density)
    }

    /** The bot's finger is on hand card [id] but hasn't dragged yet (the card lifts). */
    fun botPressing(id: Int): Boolean {
        val now = botClock.longValue
        val g = botGesture(now)?.takeIf { it.kind == com.ditto.runeraid.bot.BotGesture.Kind.CARD && it.wireId == id } ?: return false
        return botPressing(g, now)
    }
}

@Composable
private fun BattleContent(state: androidx.compose.runtime.State<TableClient.UiState>, client: TableClient, screenH: Float, layout: PlayerLayout,
                          width: androidx.compose.ui.unit.Dp, modifier: Modifier, headerIcons: @Composable () -> Unit,
                          onRoomLabelTap: () -> Unit) {
    // The picks survive a fold or rotation (R3-L1); everything else of the fight is in [Fight].
    val selected = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Int?>(null) }
    val selectedBelt = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Int?>(null) }
    val watching = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    // The fight clock (FightClock.kt): never read here, only where it's drawn.
    val clock = fightClock()
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val fight = remember(client, state) { Fight(client, state, clock, selected, selectedBelt, watching, density) }
    androidx.compose.runtime.SideEffect { fight.actions.density = density }
    // Alive again (a new raid): the next death asks again.
    LaunchedEffect(fight) {
        androidx.compose.runtime.snapshotFlow { state.value.me?.life }.collect { if (it != HeroLife.DEAD) watching.value = false }
    }
    // Reduced effects: the bar fills in whole points, checked 4 times a second (the cards' affordability still uses power).
    val reduced = reducedEffects
    val barPower: () -> Double = remember(fight, reduced) {
        if (reduced) {
            // Derived: the pips' layers update only when the whole points (checked every 250 ms) change.
            val whole = androidx.compose.runtime.derivedStateOf {
                state.value; val now = clock.value; kotlin.math.floor(client.predictedPower(now - now % 250))
            }
            val read: () -> Double = { whole.value }
            read
        } else fight.power
    }
    val heightDp = screenH / density
    // The only State-driven value this body reads: how many teammates (the party row comes and goes with it).
    val mateCount by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.teammates.size } }

    @Composable
    fun androidx.compose.foundation.layout.ColumnScope.Section(s: FightSection) =
        FightSectionView(s, fight, layout, heightDp, screenH, barPower, headerIcons, onRoomLabelTap)

    Box(modifier.onPlaced { fight.frames.battle.coords = it }) {
        if (layout.wide) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RoomHeader(fight, headerIcons, onRoomLabelTap)
                    FightSection.shown(FightSection.wideLeft, mateCount).forEach { Section(it) }
                }
                // The fight's right-hand column: wider than the results' side column, since it holds the hand of four cards
                // (a phone on its side also fits the belt and you side by side under the hand). zIndex: a card dragged to the
                // monsters passes over them, not under.
                val side = minOf(460.dp, maxOf(layout.sideWidth(width), width * (if (layout.short) 0.5f else 0.46f)))
                Column(Modifier.width(side).fillMaxHeight().zIndex(1f), verticalArrangement = Arrangement.spacedBy(if (layout.short) 6.dp else 8.dp)) {
                    FightSection.shown(FightSection.wideRight, mateCount).forEach { s ->
                        // The hand, belt and you sit at the bottom of the column, under the message and the party.
                        if (s == FightSection.Cards) Spacer(Modifier.weight(1f))
                        if (layout.short && s == FightSection.Belt) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Belt(fight, compact = true)
                                Box(Modifier.weight(1f)) { You(fight, layout, barPower) }
                            }
                        } else if (!(layout.short && s == FightSection.You)) Section(s)
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FightSection.shown(FightSection.portrait, mateCount).forEach { Section(it) }
            }
        }
        // Bot mode: the finger acting out the bot's current move.
        BotFinger(fight, Modifier.zIndex(5f))
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.FightSectionView(
    s: FightSection, fight: Fight, layout: PlayerLayout, heightDp: Float, screenH: Float, barPower: () -> Double,
    headerIcons: @Composable () -> Unit, onRoomLabelTap: () -> Unit,
) {
    when (s) {
        FightSection.Header -> RoomHeader(fight, headerIcons, onRoomLabelTap)
        // The Message card's rows stop growing at MESSAGE_FONT_SCALE_MAX (the rest of the fight at
        // FIGHT_FONT_SCALE_MAX): it is always two rows tall, so at the largest sizes it took the monster panel's
        // height (RRNet's `messageTextCap`).
        FightSection.Message -> {
            val outer = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(outer.density, outer.fontScale.coerceAtMost(MESSAGE_FONT_SCALE_MAX)),
            ) { MessageCard(fight) }
        }
        FightSection.Monsters -> MonsterPanel(fight, layout, heightDp, Modifier.weight(1f))
        FightSection.Party -> Party(fight, layout, heightDp)
        FightSection.Cards -> Hand(fight, layout, screenH)
        FightSection.Belt -> Belt(fight, compact = layout.short)
        FightSection.You -> You(fight, layout, barPower)
    }
}

/** The room clock's kind in the header: none, the countdown, or ENRAGED!. */
private enum class RoomClockKind { None, Countdown, Enraged }

private data class HeaderInputs(val title: String, val boss: Boolean, val elite: Boolean, val score: Int, val clock: RoomClockKind)

// The fight's one-line header (2026-11-22): "ROOM 2/3 · ELITE · NORMAL" (the boss room: "BOSS · ROOM 3/3 · NORMAL";
// Ditto Office: "BOSS · ROOM 1/1 · DITTO OFFICE"), the room clock (or ENRAGED!) and the score, then the ping, BOT,
// the mesh graph and the cog. The room label shrinks first; 5 taps on it open System Configuration.
@Composable
private fun RoomHeader(fight: Fight, headerIcons: @Composable () -> Unit, onRoomLabelTap: () -> Unit) {
    val h by remember(fight) {
        androidx.compose.runtime.derivedStateOf {
            val t = fight.state.value
            val room = "ROOM ${(t.roomIndex ?: 0) + 1}" + (if (t.roomCount > 0) "/${t.roomCount}" else "")
            val boss = t.roomKind == "boss"
            val difficulty = com.ditto.runeraid.stats.RunLabel.header(t.specialRun, t.difficulty?.name)?.let { " · $it" } ?: ""
            val title = (if (boss) "BOSS · $room" else room + (if (t.roomKind == "normal") "" else " · ${t.roomKind.uppercase()}")) + difficulty
            val r = t.raid
            val clock = when {
                r == null -> RoomClockKind.None
                r.enraged && !r.cleared -> RoomClockKind.Enraged
                r.monsters.isNotEmpty() && r.roomMsLeft > 0 -> RoomClockKind.Countdown
                else -> RoomClockKind.None
            }
            HeaderInputs(title, boss, t.roomKind == "elite", r?.score ?: 0, clock)
        }
    }
    val latestTap = androidx.compose.runtime.rememberUpdatedState(onRoomLabelTap)
    // A cached layer: the header changes about once a second (the clock), so most frames replay one image.
    Row(OffscreenLayer, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(h.title, color = if (h.boss) Gold else if (h.elite) Warn else Muted,
            fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            autoSize = RoomLabelAutoSize,
            modifier = Modifier.weight(1f).pointerInput(Unit) { detectTapGestures { latestTap.value() } })
        RoomClock(fight, h.clock)
        Text("SCORE ${NumberText.grouped(h.score)}", color = Gold, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 12.sp,
            maxLines = 1, softWrap = false)
        headerIcons()
    }
}

private val RoomLabelAutoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(7.sp, 12.sp, 0.5.sp)
/** A lobby header's mode ("PVP TOURNAMENT · WITH A HOST"): 14 sp, down to 9 sp to fit two lines next to the Back arrow. */
private val HeaderAutoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 14.sp, stepSize = 0.5.sp)
/** The Message card's lines: 9–15 sp. */
private val MessageAutoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 15.sp, stepSize = 0.5.sp)

/** One Message card line (bold Pixelify, shrinking to fit). */
@Composable
private fun MessageLine(text: String, color: Color, bold: Boolean = true, lines: Int = 2) {
    Text(text, color = color, fontFamily = Pixelify, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, maxLines = lines,
        autoSize = MessageAutoSize, lineHeight = 17.sp, modifier = Modifier.fillMaxWidth())
}

/** What the Message card's frame needs: its rows (most urgent first), the accent and the pending heal catch. */
private data class MessageShell(val rows: List<com.ditto.runeraid.net.FightMessageRow>, val accent: Color, val pending: TableClient.PendingCatch?)

/**
 * The Message card: every fight message, in a framed card between the header and the monsters. Up to two rows, most
 * urgent first ([com.ditto.runeraid.net.fightMessageRows]): the room's warning (with its countdown, counters and the
 * INTERRUPT button), a heal catch ("HEAL FROM MIRA" and its timing bar), then the latest other message (ROOM CLEARED,
 * dead or down, why a drop did nothing, what to do with the pick, your last cast or the last hit on you). With nothing to
 * say it teaches how to play. One row keeps one height; a second row adds one line (the monster panel gives up the
 * height). While a heal catch is up the whole card is the tap / swipe-up target (the INTERRUPT button keeps its own
 * taps). Twin of RRNet's `messageCard`. The frame, the warning and the other line each select their own inputs.
 */
@Composable
private fun MessageCard(fight: Fight) {
    val shell by remember(fight) {
        androidx.compose.runtime.derivedStateOf {
            val t = fight.state.value
            val i = fight.inputs
            val raid = t.raid
            val m = raid?.telegraph
            val ability = m?.let { fight.balance.ability(it.ability) }
            val warning = m != null && ability != null
            val pending = t.pendingCatch
            val hasOther = raid?.cleared == true || t.me?.down == true || i.dropReason.value != null || i.selectedCard != null ||
                i.selectedBelt.value != null || i.reviveHint.value || t.lastHurt != null || t.lastResult != null
            val rows = com.ditto.runeraid.net.fightMessageRows(warning, pending != null, hasOther)
            val accent = if (m != null && ability != null) {
                if (m.frozen) Ice else if (ability.kind == com.ditto.runeraid.rules.AbilityKind.HEAL) Ok else if (ability.signature) Gold else Warn
            } else if (pending != null) Ok else Color(0xFFE0A13B)
            MessageShell(rows, accent, pending)
        }
    }
    val rows = shell.rows
    val pending = shell.pending
    // Grows with the text (capped for the fight at FIGHT_FONT_SCALE_MAX), so two lines never clip.
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
    // Exactly two text lines (the user, 2026-11-22; FightMessageLayout): a one-line warning, heal catch or message each.
    val firstRow = com.ditto.runeraid.net.FightMessageLayout.FIRST_LINE.dp * scale
    val secondRow = com.ditto.runeraid.net.FightMessageLayout.SECOND_LINE.dp * scale
    // The frame, its shadow and the insets: MessageCardShell (shared with the Arena).
    MessageCardShell(shell.accent, Modifier
        // The bot's finger catches the heal on the card.
        .onPlaced { fight.frames.catch.coords = it }
        // A heal catch: tap or swipe up anywhere on the card (HealCatchGrade: same timing, grading and accuracy). A tap the
        // INTERRUPT button took (consumed) isn't a catch.
        .then(if (pending == null) Modifier else Modifier.healCatchGesture(pending.catchId) { fight.catchNow() })) {
        if (rows.isEmpty()) {
            // Nothing to say: the idle hint may use both lines.
            Box(Modifier.fillMaxWidth().height(firstRow + 2.dp + secondRow).padding(horizontal = 4.dp), contentAlignment = Alignment.CenterStart) {
                MessageLine(FightHint.IDLE, Muted, bold = false)
            }
        }
        rows.forEachIndexed { i, row ->
            val first = i == 0
            Box(Modifier.fillMaxWidth().height(if (first) firstRow else secondRow)
                .padding(horizontal = if (row == com.ditto.runeraid.net.FightMessageRow.WARNING) 0.dp else 4.dp),
                contentAlignment = Alignment.CenterStart) {
                when (row) {
                    com.ditto.runeraid.net.FightMessageRow.WARNING -> TelegraphRow(fight)
                    com.ditto.runeraid.net.FightMessageRow.HEAL_CATCH -> pending?.let {
                        val client = fight.client
                        HealCatchRow(it, from = client.playerName(it.fromSlot), hint = CardText.healCatch(client.balance.heal),
                            onMiss = { client.answerCatch(false, 0f) },
                            onCatchAtSweetSpot = {
                                val (success, accuracy) = com.ditto.runeraid.net.HealCatchGrade.answer(com.ditto.runeraid.net.HealCatchGrade.SWEET)
                                client.answerCatch(success, accuracy)
                            })
                    }
                    com.ditto.runeraid.net.FightMessageRow.OTHER -> OtherMessage(fight, oneLine = true)
                }
            }
        }
        // Always two rows tall (the user: "hard set at 2 lines"): an empty second row keeps the card, and the
        // monster panel under it, from growing and shrinking as warnings and heal catches come and go.
        if (rows.size in 1..1) Spacer(Modifier.fillMaxWidth().height(secondRow))
    }
}

/** What the Message card's warning row shows (the monster without its countdown, which the banner reads at the clock). */
private data class TelegraphInputs(
    val m: TableClient.MonsterView, val name: String, val slam: Boolean, val heal: Boolean, val signature: Boolean,
    val counters: String, val onMe: Boolean, val targetLabel: String, val damage: Int?, val interruptReady: Boolean, val canAct: Boolean,
)

// The room's telegraph in the Message card: the compact warning when it's on you (a slam: everyone), a line when it's
// on a teammate; both carry the INTERRUPT button while your Interrupt is unused.
@Composable
private fun TelegraphRow(fight: Fight) {
    val inputs by remember(fight) {
        androidx.compose.runtime.derivedStateOf {
            val t = fight.state.value
            val r = t.raid ?: return@derivedStateOf null
            val m = r.telegraph ?: return@derivedStateOf null
            val ability = fight.balance.ability(m.ability) ?: return@derivedStateOf null
            val slam = ability.kind == com.ditto.runeraid.rules.AbilityKind.SLAM
            val heal = ability.kind == com.ditto.runeraid.rules.AbilityKind.HEAL
            // A slam hits everyone; a charge warns in full only on the phone it's aimed at. A heal (the monster healing
            // itself) concerns everyone: every phone gets the full warning, with no hit.
            val mySlot = t.mySlot
            val onMe = slam || heal || (m.abilityTarget != null && m.abilityTarget == mySlot)
            val target = m.abilityTarget?.let { slot -> r.heroes.firstOrNull { it.slot == slot } }
            val alert = t.lastTargeted?.takeIf { it.monsterIndex == m.index }
            TelegraphInputs(
                // The countdown changes every State: the banner reads it at the clock instead ([TelegraphBanner]'s msLeft).
                m = m.copy(abilityMs = 0), name = ability.name, slam = slam, heal = heal, signature = ability.signature,
                counters = com.ditto.runeraid.rules.AbilityText.counters(ability), onMe = onMe,
                targetLabel = target?.let { heroLabel(it, mySlot) } ?: "A HERO",
                damage = if (onMe) alert?.damage else null,
                // Off while a tap is in flight (InterruptGate): a double tap sends one Cast.
                interruptReady = r.interruptReady && !t.interruptPending, canAct = t.me?.down == false,
            )
        }
    }
    val i = inputs ?: return
    val index = i.m.index
    // Read at the clock and at event time, so they never change (no recomposition for them).
    val msLeft: () -> Int = remember(fight, index) {
        {
            val r = fight.state.value.raid
            val live = r?.monsters?.firstOrNull { it.index == index }
            if (r != null && live != null) r.abilityMsLeft(live, fight.clock.value) else 0
        }
    }
    val pressed: () -> Boolean = remember(fight) { { fight.botGesture(fight.botClock.longValue)?.kind == com.ditto.runeraid.bot.BotGesture.Kind.INTERRUPT } }
    val onInterrupt: () -> Unit = remember(fight, index) { { fight.client.interrupt(index) } }
    val onButtonPlaced: (androidx.compose.ui.layout.LayoutCoordinates?) -> Unit = remember(fight) { { fight.frames.interrupt.coords = it } }
    TelegraphBanner(i.m, msLeft, i.name, i.slam, i.signature, i.counters, i.onMe,
        targetLabel = i.targetLabel, damage = i.damage, interruptReady = i.interruptReady, canAct = i.canAct, clock = fight.clock,
        pressed = pressed, onInterrupt = onInterrupt, onButtonPlaced = onButtonPlaced,
        compact = true, heal = i.heal, bare = true, oneLine = true)
}

/** What the Message card's "other" row shows. */
private data class OtherInputs(
    val cleared: Boolean, val life: HeroLife?, val downSecs: Int, val dropReason: String?, val beltName: String?,
    val card: CardDef?, val reviveHint: Boolean, val lastResult: TableClient.CastFeedback?, val lastHurt: TableClient.HurtFeedback?,
)

// The latest other message; `oneLine` as a second row (feedback: only whichever came last, FeedbackLine).
@Composable
private fun OtherMessage(fight: Fight, oneLine: Boolean) {
    val o by remember(fight) {
        androidx.compose.runtime.derivedStateOf {
            val t = fight.state.value
            val i = fight.inputs
            val me = t.me
            val beltItem = i.selectedBelt.value?.let { t.raid?.belt?.getOrNull(it) }
            OtherInputs(
                cleared = t.raid?.cleared == true, life = me?.life,
                downSecs = if (me?.life == HeroLife.UNCONSCIOUS) (me.downMs + 999) / 1000 else 0,
                dropReason = i.dropReason.value,
                beltName = beltItem?.let { item -> fight.balance.loot.firstOrNull { it.wireId == item }?.name ?: "Potion" },
                card = i.selectedCard, reviveHint = i.reviveHint.value, lastResult = t.lastResult, lastHurt = t.lastHurt,
            )
        }
    }
    val lines = if (oneLine) 1 else 2
    val selectedCard = o.card
    when {
        o.cleared -> MessageLine("ROOM CLEARED", Ok, lines = 1)
        o.life == HeroLife.DEAD -> MessageLine("YOU DIED · YOUR PARTY FIGHTS ON", Blood, lines = lines)
        o.life == HeroLife.UNCONSCIOUS -> MessageLine("YOU'RE DOWN · ${o.downSecs} S FOR A TEAMMATE TO SAVE YOU", Blood, lines = lines)
        o.dropReason != null && selectedCard == null && o.beltName == null -> MessageLine(o.dropReason!!, Warn, lines = lines)
        o.beltName != null -> MessageLine("${o.beltName}: tap a party card or YOU", Gold, lines = lines)
        selectedCard != null -> MessageLine("${selectedCard.name}: tap ${CardText.targetHint(selectedCard)}", Gold, lines = lines)
        o.reviveHint -> MessageLine("Revive: nobody is knocked down right now", Gold, lines = lines)
        o.lastResult != null || o.lastHurt != null -> Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            val latest = if (oneLine) com.ditto.runeraid.net.FeedbackLine.latest(o.lastHurt, o.lastResult) else null
            val result = o.lastResult?.takeIf { !oneLine || latest is com.ditto.runeraid.net.FeedbackLine.Line.Cast }
            val hurt = o.lastHurt?.takeIf { !oneLine || latest is com.ditto.runeraid.net.FeedbackLine.Line.Hurt }
            result?.let {
                Text(it.text, color = if (it.combo) Ice else if (it.good) Gold else Warn, fontFamily = Pixelify, fontWeight = FontWeight.Bold,
                    maxLines = 1, autoSize = if (it.combo && !oneLine) ComboAutoSize else MessageAutoSize)
            }
            hurt?.let {
                Text(it.text, color = if (it.protected) Gold else Warn, fontFamily = Pixelify, fontWeight = FontWeight.Bold,
                    maxLines = 1, autoSize = MessageAutoSize)
            }
        }
        else -> MessageLine(FightHint.IDLE, Muted, bold = false, lines = lines)
    }
}

/** A combo cast's line on a two-line card: up to 19 sp. */
private val ComboAutoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(9.sp, 19.sp, 0.5.sp)

// The monsters standing in their room: the room's background art (the host's, by wing), the monsters larger at the
// bottom (their feet on the floor) with their names, HP and status on a dark strip above them, as on the host. It
// takes the spare height (it gives up height first on small screens).
@Composable
private fun MonsterPanel(fight: Fight, layout: PlayerLayout, heightDp: Float, modifier: Modifier) {
    val wing by remember(fight) { androidx.compose.runtime.derivedStateOf { fight.state.value.roomWing } }
    Box(modifier.fillMaxWidth().clipToBounds()
        .border(3.dp, Color(0xFF6B4A29)).border(1.dp, Color.Black)
        .onPlaced { fight.frames.monsterPanel.coords = it }
        // A tap anywhere in a monster's column of the panel (above its art too) aims the picked attack at it.
        .pointerInput(fight) { detectTapGestures { local -> fight.actions.tapPanel(local) } }) {
        RoomBackdropView(wing, Modifier.matchParentSize())
        Column(Modifier.fillMaxSize().padding(start = 6.dp, end = 6.dp, top = 8.dp),
            verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.CenterHorizontally) {
            Monsters(fight, layout, heightDp)
        }
    }
}

/** One monster tile's inputs (the monster without its countdown, which only the art and the text line read live). */
private data class MonsterTileInputs(val m: TableClient.MonsterView, val name: String, val armed: Boolean, val artWireId: Int,
                                     val telegraph: TileTelegraph?)

private data class MonstersInputs(val tiles: List<MonsterTileInputs>, val isWarrior: Boolean)

// The monsters, larger, at the bottom of their room. Art at most max(240, 30 % of the height) for a lone monster or
// the boss in one column, as big as fits (never taller than wide) in the wide layout's left column.
@Composable
private fun Monsters(fight: Fight, layout: PlayerLayout, heightDp: Float) {
    val inputs by remember(fight) {
        androidx.compose.runtime.derivedStateOf {
            val t = fight.state.value
            val balance = fight.balance
            val card = fight.inputs.selectedCard
            val armedAttack = card?.isAttack == true && !card.targetsAll
            val tiles = t.raid?.monsters.orEmpty().map { m ->
                val def = balance.monsters.firstOrNull { it.wireId == m.wireId }
                val ability = if (m.telegraphing) balance.ability(m.ability) else null
                val telegraph = ability?.let { a ->
                    val target = if (a.kind == com.ditto.runeraid.rules.AbilityKind.HEAL) "HEALS"
                    else if (a.kind == com.ditto.runeraid.rules.AbilityKind.SLAM || m.abilityTarget == null) "ALL"
                    else if (m.abilityTarget == t.mySlot) "YOU" else fight.client.playerName(m.abilityTarget ?: 0).uppercase()
                    TileTelegraph(a.name.uppercase(), a.signature, target)
                }
                MonsterTileInputs(
                    // The countdown changes every State; the art and the tile's text line read it live.
                    m = m.copy(abilityMs = 0), name = def?.name ?: "—", armed = armedAttack && m.alive,
                    // Own art (monster_<wireId>), or a boss's borrowed art (balance `art`).
                    artWireId = def?.art?.let { balance.monster(it).wireId } ?: m.wireId,
                    telegraph = telegraph,
                )
            }
            MonstersInputs(tiles, t.classId == "warrior")
        }
    }
    val tiles = inputs.tiles
    val bossRow = !layout.wide && tiles.size > 1 && tiles.any { it.m.boss }
    val big = maxOf(240f, heightDp * 0.3f).dp
    fun artMax(m: TableClient.MonsterView) = when {
        layout.wide -> androidx.compose.ui.unit.Dp.Infinity
        // Beside the boss: sized from the boss's art in the layout pass ([MonsterTile]'s besideBoss).
        bossRow && !m.boss -> big
        tiles.size == 1 || m.boss -> big
        else -> big * 0.65f
    }
    // Every monster stands on the same floor: the row's tiles are bottom-aligned.
    Row(
        Modifier.onPlaced { fight.frames.monsterRow.coords = it },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        tiles.forEach { tile ->
            val m = tile.m
            val index = m.index
            androidx.compose.runtime.key(index) {
            Box(Modifier.weight(if (m.boss && tiles.size > 1) BOSS_WEIGHT else 1f).onPlaced { fight.frames.monsters.place(index, it) }) {
                // Read live (the art's clip clock and the countdown), so they never change.
                val live: () -> TableClient.MonsterView? = remember(fight, index) { { fight.state.value.raid?.monsters?.firstOrNull { it.index == index } } }
                val receivedAt: () -> Long = remember(fight) { { fight.state.value.raid?.receivedAtMs ?: 0L } }
                val msLeft: () -> Int = remember(fight, index) {
                    { val r = fight.state.value.raid; val l = r?.monsters?.firstOrNull { it.index == index }; if (r != null && l != null) r.abilityMsLeft(l, fight.clock.value) else 0 }
                }
                val beats: (Int, Long) -> List<Long> = remember(fight) {
                    { ability, windup -> fight.balance.ability(ability)?.let { com.ditto.runeraid.rules.AbilityCounts.beatStartsMs(it, windup) } ?: emptyList() }
                }
                val onTap: () -> Unit = remember(fight, index) { { fight.actions.tapMonster(index) } }
                MonsterTile(m, tile.name, inputs.isWarrior,
                    armed = tile.armed,
                    // Narrow tiles (two or three to a row on a phone): two status rows, so "FROZEN · SHATTER IT" and
                    // the like aren't cut. Set by the room's layout, never by what shows: one art size per room.
                    statusRows = if (tiles.size > 1 && !layout.wide) 2 else 1,
                    artMax = artMax(m),
                    besideBoss = bossRow && !m.boss,
                    onBackdrop = true,
                    artWireId = tile.artWireId,
                    telegraph = tile.telegraph,
                    telegraphMsLeft = msLeft,
                    live = live,
                    receivedAtMs = receivedAt,
                    // Always Rock's three-count for the animated monster (shared AbilityCounts).
                    beatStartsMs = beats,
                    modifier = Modifier.fillMaxWidth(), onTap = onTap)
                FightPops(fight, TableClient.PopTarget.Monster(index), Modifier.matchParentSize(), soft = true)
            }
            }
        }
    }
    // ROOM CLEARED is in the Message card.
}

/** One card's or monster's pops, selected from the State (a new pop or one expiring recomposes only this). */
@Composable
private fun FightPops(fight: Fight, target: TableClient.PopTarget, modifier: Modifier, soft: Boolean = false) {
    val pops by remember(fight, target) { androidx.compose.runtime.derivedStateOf { fight.state.value.pops.filter { it.target == target } } }
    PopLayer(pops, modifier, soft = soft)
}

private data class PartyInputs(val mates: List<TableClient.HeroView>, val mySlot: Int?, val target: Int?, val armed: Boolean)

// The other players (you have the You card): one row, or two to a row in the wide layout's side column. Tap one to
// play the picked card or potion on them.
@Composable
private fun Party(fight: Fight, layout: PlayerLayout, heightDp: Float) {
    val p by remember(fight) {
        androidx.compose.runtime.derivedStateOf {
            val t = fight.state.value
            val i = fight.inputs
            val armCard = i.selectedCard ?: i.draggingCard.value?.let { i.card(it) }
            PartyInputs(t.teammates, t.mySlot, fight.chargeTarget(t.raid),
                FightArm.party(potionHeld = i.selectedBelt.value != null || i.draggingBelt.value != null, cardTarget = armCard?.target?.balanceName))
        }
    }
    // One column: the larger frames on normal portrait phones, compact on short windows (FightSection.compactParty;
    // potions never lie on the floor during a fight now: they come with a Treasure room's results); the side column:
    // larger only for one or two others.
    val compact = if (layout.wide) layout.tight || p.mates.size > 2
        else FightSection.compactParty(heightDp, layout.tight, lootOnFloor = false)
    val onPlaced: (Int, androidx.compose.ui.layout.LayoutCoordinates) -> Unit = remember(fight) { { slot, c -> fight.frames.heroes.place(slot, c) } }
    val onTap: (Int) -> Unit = remember(fight) { { slot -> fight.actions.tapHero(slot) } }
    val pops: @Composable (Int, Modifier) -> Unit = remember(fight) { { slot, modifier -> FightPops(fight, TableClient.PopTarget.Hero(slot), modifier) } }
    PartyStrip(p.mates, p.mySlot, compact = compact, slim = layout.short,
        columns = if (layout.wide && !layout.short) 2 else null,
        pops = pops,
        targetSlot = p.target,
        armed = p.armed,
        onPlaced = onPlaced, onTap = onTap)
}

private data class BeltInputs(val dead: Boolean, val belt: List<Int>, val down: Boolean, val selected: Int?)

// Your belt: potions you grabbed, to use on anyone (tap one, then a party card or YOU, or drag it there).
@Composable
private fun Belt(fight: Fight, compact: Boolean) {
    val b by remember(fight) {
        androidx.compose.runtime.derivedStateOf {
            val t = fight.state.value
            BeltInputs(t.me?.life == HeroLife.DEAD, t.raid?.belt.orEmpty(), t.me?.down == true, fight.inputs.selectedBelt.value)
        }
    }
    if (b.dead) return
    val belt = b.belt
    val down = b.down
    val slot = if (compact) BELT_SLOT_COMPACT else BELT_SLOT
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.zIndex(1f).graphicsLayer { alpha = if (down) 0.4f else 1f }) {
        // A phone on its side: smaller slots and no label, beside the You card.
        if (!compact) Text("BELT", color = Muted, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        repeat(fight.balance.raid.beltSlots) { i ->
            if (i < belt.size) {
                val item = belt[i]
                Box(Modifier.onPlaced { fight.frames.belt.place(item, it) }) {
                    val onTap: () -> Unit = remember(fight, i) { { fight.actions.tapBelt(i) } }
                    // A party card or the You card.
                    val onDrop: (Offset) -> Unit = remember(fight, item) { { p -> fight.actions.dropBelt(item, p) } }
                    val onUseOnSelf: () -> Unit = remember(fight, item) { { fight.client.useItem(item, null) } }
                    val onDragging: (Boolean) -> Unit = remember(fight, i) {
                        { on -> val d = fight.inputs.draggingBelt; d.value = if (on) i else if (d.value == i) null else d.value }
                    }
                    BeltPotion(
                        name = fight.balance.loot.firstOrNull { it.wireId == item }?.name ?: "Potion",
                        itemWireId = item, selected = b.selected == i, enabled = !down,
                        onTap = onTap, onDrop = onDrop, onUseOnSelf = onUseOnSelf,
                        compact = compact,
                        onDragging = onDragging,
                    )
                }
            } else {
                FramePanel("button_frame", Modifier.size(slot).semantics { contentDescription = "Empty belt slot" }, 0.3f, alpha = 0.4f)
            }
        }
    }
}

private data class YouInputs(val hero: TableClient.HeroView, val armed: Boolean, val targeted: Boolean, val classId: String,
                             val refill: Pair<Int, Long>?)

// You: your HP and power in a small pixel-art card, the drop target for cards that go on yourself and for potions.
@Composable
private fun You(fight: Fight, layout: PlayerLayout, barPower: () -> Double) {
    val y by remember(fight) {
        androidx.compose.runtime.derivedStateOf {
            val t = fight.state.value
            val hero = t.me ?: return@derivedStateOf null
            val i = fight.inputs
            val armCard = i.selectedCard ?: i.draggingCard.value?.let { i.card(it) }
            YouInputs(hero,
                armed = FightArm.you(potionHeld = i.selectedBelt.value != null || i.draggingBelt.value != null, cardTarget = armCard?.target?.balanceName),
                targeted = fight.chargeTarget(t.raid) == hero.slot && !hero.down,
                classId = t.classId, refill = t.powerRefill)
        }
    }
    val you = y ?: return
    val hero = you.hero
    val compact = layout.tight
    val state = when (hero.life) {
        HeroLife.UP -> "${NumberText.grouped(hero.hp)} of ${NumberText.grouped(hero.maxHp)} HP"
        HeroLife.DEAD -> "dead"
        HeroLife.UNCONSCIOUS -> "knocked down"
    }
    val slot = hero.slot
    Box(
        Modifier.fillMaxWidth()
            // The You card is your drop target: dragged cards and potions find it like a party card (heroUnder).
            .onPlaced { fight.frames.heroes.place(slot, it) }
            .then(if (you.armed) Modifier.dashedOutline(Ok) else Modifier)
            .clickable(onClickLabel = "Play the picked card or potion on yourself") { fight.actions.tapHero(slot) }
            .semantics { contentDescription = "You, $state" },
    ) {
        Box(Modifier.heroLifeFilter(hero)) {
            FramePanel("you_card_frame", Modifier.matchParentSize(), 0.28f)
            Row(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = if (layout.short) 7.dp else if (compact) 9.dp else 11.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(contentAlignment = Alignment.BottomEnd) {
                    PortraitDot(hero.portraitId, if (compact) 30 else 38)
                    if (hero.shielded) Text("◆", color = Element.HOLY.color(), fontSize = 9.sp)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("YOU" + (if (hero.name.isEmpty()) "" else " · " + hero.name.uppercase()), color = SlotColors[hero.slot % 4],
                            fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (hero.bot) BotTag()
                        Spacer(Modifier.weight(1f))
                        if (hero.shielded) YouChip("SHIELD", Element.HOLY.color())
                        if (hero.guarded) YouChip("GUARDED", Action)
                        if (hero.taunting) YouChip("TAUNT", Warn)
                    }
                    HeroHp(hero, compact = true)
                    // "+6" for a moment when a room starts after the results (balance `raid.betweenRoomPower`).
                    // Shown for 2.5 s: a derived flag, so only the "+6" recomposes when it comes and goes.
                    val refill = you.refill
                    val clock = fight.clock
                    val refillShown = remember(refill) { androidx.compose.runtime.derivedStateOf { refill != null && clock.value - refill.second < 2_500 } }
                    PowerBar(barPower, fight.balance.power.max, fight.balance.heroClass(you.classId).powerName, powerColor(you.classId),
                        compact = true, refill = { refill?.first?.takeIf { refillShown.value } })
                }
            }
        }
        HeroLifeOverlay(hero, compact = true)
        if (you.targeted) TargetTag(Modifier.align(Alignment.TopCenter))
        FightPops(fight, TableClient.PopTarget.Hero(slot), Modifier.matchParentSize())
    }
}

private data class HandCardInputs(val id: Int, val card: CardDef, val glowMatch: Boolean, val comboHint: Boolean)

private data class HandInputs(val dead: Boolean, val cards: List<HandCardInputs>, val down: Boolean, val selected: Int?)

// Your hand, a straight row of 4 trading cards (the heal catch is in the Message card). Dead: "You died" (watch or leave) instead.
@Composable
private fun Hand(fight: Fight, layout: PlayerLayout, screenH: Float) {
    val h by remember(fight) {
        androidx.compose.runtime.derivedStateOf {
            val t = fight.state.value
            val raid = t.raid
            val cards = raid?.hand.orEmpty().mapNotNull { id ->
                fight.balance.cardByWireId(id)?.let { card ->
                    HandCardInputs(id, card,
                        glowMatch = card.element != null && raid!!.monsters.any { it.alive && it.glow == card.element },
                        comboHint = raid!!.frozen && card.isAttack && card.element == Element.PHYSICAL)
                }
            }
            HandInputs(t.me?.life == HeroLife.DEAD, cards, t.me?.down == true, fight.inputs.selected.value)
        }
    }
    if (h.dead) {
        if (!fight.watching.value) DeadPanel(onWatch = { fight.watching.value = true }, onLeave = fight.client::leave)
        return
    }
    val hand = h.cards
    val down = h.down
    // Which cards you can pay for, from the predicted power: changes only when one flips (not on every clock step).
    val costs = hand.map { it.card.cost }
    val power = fight.power
    val affordable by remember(costs) { androidx.compose.runtime.derivedStateOf { val p = power(); costs.map { it <= p + 0.001 } } }
    Box(Modifier.fillMaxWidth()) {
        // Room for the gem above the cards and the tag under them (less on a phone on its side).
        val pad = if (layout.short) 4.dp else 6.dp
        // Knocked down: dimmed. The layer comes before the padding, so it holds the gems and tags that stick out.
        Row(Modifier.fillMaxWidth().graphicsLayer { alpha = if (down) 0.4f else 1f }
            .padding(top = pad, bottom = pad, start = 4.dp, end = 4.dp)
            .then(if (down) Modifier.semantics { contentDescription = "Knocked down" } else Modifier),
            // Cards keep a card's shape on wide windows (MAX_CARD_WIDTH): the row is centred.
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            // Keyed by the card (and which copy of it), so a cast that takes one card out moves the others' nodes with them:
            // only the new card is composed and measured, not every slot's autosized name and rules again (the slowest
            // play frames, measured: a cast re-measured all eight autosized texts, about 1 ms each at the floor clock).
            // Copies are numbered left to right: when the first of two copies is cast, the second becomes copy 1 and takes
            // over the first one's nodes (its lift and picture state), which is harmless (both are the same card at rest).
            val seen = HashMap<Int, Int>()
            hand.forEachIndexed { i, c ->
                val copy = seen.merge(c.id, 1, Int::plus)!!
                androidx.compose.runtime.key(c.id, copy) {
                val id = c.id
                val card = c.card
                // Created once per card (and screen height): they read the latest State and picks when they run.
                val onTap: () -> Unit = remember(fight, card) { { fight.actions.tapCard(card) } }
                val dropTarget: (Offset) -> Boolean = remember(fight, card) { { p -> fight.actions.dropTarget(card, p) } }
                val onCast: (Offset, Boolean) -> Unit = remember(fight, card) { { p, up -> fight.actions.drop(card, p, up) } }
                val onAim: (Float, Float) -> Unit = remember(fight, card, screenH) {
                    { x, y ->
                        fight.inputs.draggingCard.value = card.wireId
                        fight.inputs.dropReason.value = null
                        fight.client.aim(fight.actions.rowFraction(x), y / screenH, card.wireId)
                    }
                }
                val onAimEnd: () -> Unit = remember(fight) { { fight.inputs.draggingCard.value = null; fight.client.endAim() } }
                val onPlaced: (androidx.compose.ui.layout.LayoutCoordinates) -> Unit = remember(fight, id) { { fight.frames.cards.place(id, it) } }
                val botDrag: () -> Offset? = remember(fight, id) { { fight.botCardDrag(id) } }
                val botLift: () -> Boolean = remember(fight, id) { { fight.botPressing(id) } }
                CastableCard(
                    card = card,
                    summary = remember(card) { CardText.summary(card, fight.balance.heal) },
                    affordable = affordable.getOrElse(i) { false },
                    lifted = h.selected == id,
                    botLift = botLift,
                    botDrag = botDrag,
                    onPlaced = onPlaced,
                    glowMatch = c.glowMatch,
                    comboHint = c.comboHint,
                    minHeight = layout.cardMinHeight, maxHeight = layout.cardMaxHeight,
                    onTap = onTap,
                    dropTarget = dropTarget,
                    onCast = onCast,
                    onAim = onAim,
                    onAimEnd = onAimEnd,
                    modifier = Modifier.weight(1f, fill = false),
                )
                }
            }
        }
    }
}

/** Bot mode: the finger acting out the bot's current move. Its frame clock runs here, only while a gesture plays. */
@Composable
private fun BotFinger(fight: Fight, modifier: Modifier) {
    val active by remember(fight) { androidx.compose.runtime.derivedStateOf { fight.state.value.botActive } }
    if (!active) return
    LaunchedEffect(fight) {
        androidx.compose.runtime.snapshotFlow { fight.state.value.botGestures }.collectLatest { gestures ->
            // Every frame until the last gesture has faded; then the clock rests until the bot moves again.
            while (true) {
                androidx.compose.runtime.withFrameMillis { }
                val now = SystemClock.elapsedRealtime()
                fight.botClock.longValue = now
                if (gestures.none { now <= it.releaseMs + FADE_MS }) break
            }
        }
    }
    BotFingerDot(
        finger = { fight.botFinger() },
        pressed = { val now = fight.botClock.longValue; fight.botGesture(now)?.let { now in it.startMs..it.releaseMs } ?: false },
        missed = { val now = fight.botClock.longValue; fight.botGesture(now)?.let { !it.hit && now >= it.releaseMs } ?: false },
        modifier = modifier,
    )
}

/** A status chip on the You card (SHIELD, GUARDED, TAUNT). */
@Composable
private fun YouChip(text: String, color: Color) {
    Text(text, color = Background, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 8.sp, maxLines = 1, softWrap = false,
        modifier = Modifier.background(color, RoundedCornerShape(3.dp)).padding(horizontal = 4.dp, vertical = 1.dp))
}

/** One results row's seat, from the latest State: portrait, bot, and its hero name (else its class; never "P<n>"). */
private data class ResultsSeat(val portraitId: Int, val bot: Boolean, val name: String)

/** The TREASURE row's inputs (after a Treasure room). */
private data class ResultsTreasure(val potions: List<TreasurePotion>, val stateArrived: Boolean, val full: Boolean,
                                   val header: String, val disabled: Boolean)

/**
 * What the room results screen shows of the State, selected in one derived value: a State that changes none of it (the
 * host's States keep coming between rooms) recomposes nothing. The seconds left and the catch bar have their own clocks.
 */
private data class ResultsInputs(
    val board: com.ditto.runeraid.net.RoomResultsBoard,
    /** One per board row, in the board's order. */
    val seats: List<ResultsSeat>,
    val mySlot: Int?,
    val treasure: ResultsTreasure?,
    val canContinue: Boolean,
    val continueWaiting: Boolean,
) {
    companion object {
        fun of(t: TableClient.UiState, client: TableClient): ResultsInputs? {
            val board = t.roomResults ?: return null
            val raid = t.raid
            val heroes = raid?.heroes.orEmpty()
            fun nameOf(slot: Int): String {
                val hero = heroes.firstOrNull { it.slot == slot }
                return com.ditto.runeraid.net.PlayerLabel.name(hero?.name, hero?.let { client.className(it.classId) })
            }
            val seats = board.rows.map { row ->
                val seat = heroes.firstOrNull { it.slot == row.slot }
                ResultsSeat(seat?.portraitId ?: 1, seat?.bot == true, nameOf(row.slot))
            }
            val treasure = if (board.kind == "treasure" && !board.lastRoom) {
                val slots = client.balance.raid.beltSlots
                val beltCount = raid?.belt.orEmpty().size
                ResultsTreasure(
                    // Taken potions stay, labelled "YOU" or with the taker's name, so your claim shows.
                    potions = raid?.treasure.orEmpty().map { l ->
                        val taker = l.takenBySlot?.let { s -> heroes.firstOrNull { it.slot == s } }
                        TreasurePotion(l, com.ditto.runeraid.net.TreasureLabel.taker(l.claimed, l.takenBySlot, t.mySlot, taker?.name,
                            taker?.let { client.className(it.classId) }),
                            mine = com.ditto.runeraid.net.TreasureLabel.mine(l.claimed, l.takenBySlot, t.mySlot))
                    },
                    // A phone that rejoins during the results gets them before the first State: no potions yet.
                    stateArrived = raid != null,
                    full = com.ditto.runeraid.net.TreasureLabel.full(beltCount, slots),
                    header = com.ditto.runeraid.net.TreasureLabel.header(beltCount, slots),
                    // Knocked down or dead (or no seat yet): dimmed; the host would refuse the claim.
                    disabled = t.me?.down != false,
                )
            } else null
            return ResultsInputs(board, seats, t.mySlot, treasure, t.canContinue, t.continueWaiting)
        }
    }
}

/** A heal in flight on the results screen, and its healer's name (uppercased). */
private data class ResultsCatch(val pending: TableClient.PendingCatch, val from: String)

/** Where the results screen's pieces are, for the bot's finger (plain fields set in `onPlaced`, no snapshot state). */
private class ResultsFrames {
    /** The screen's own box: the finger is drawn in it. */
    val box = FrameSlot()
    val continueButton = FrameSlot()
    val catch = FrameSlot()
    /** The TREASURE row's potions, by loot id. */
    val loot = FrameMap()
}

/**
 * The room results between rooms (and VICTORY after the boss): the table with your row highlighted, your rank per
 * column, "n/4 ready", the seconds left and CONTINUE (dead heroes too). Cards, potions, loot and Interrupt are gone
 * until the next room; a heal catch already on its way can still be caught over the table. Twin of RRNet's
 * `RoomResultsPanel` (RoomResultsView.swift).
 *
 * It reads the State through [state] ([ResultsInputs], one derived selection); the seconds left ([ReadyLine]), the
 * catch bar ([CatchOverlay]) and the bot's finger ([ResultsBotFinger]) each run their own clock, so the screen doesn't
 * recompose for the time.
 */
@Composable
private fun RoomResultsScreen(state: androidx.compose.runtime.State<TableClient.UiState>, client: TableClient,
                              layout: PlayerLayout, modifier: Modifier, footer: @Composable () -> Unit) {
    val inputs by remember(state, client) { androidx.compose.runtime.derivedStateOf { ResultsInputs.of(state.value, client) } }
    val catch by remember(state, client) {
        androidx.compose.runtime.derivedStateOf {
            val t = state.value
            t.pendingCatch?.let { p ->
                val hero = t.raid?.heroes?.firstOrNull { it.slot == p.fromSlot }
                ResultsCatch(p, com.ditto.runeraid.net.PlayerLabel.name(hero?.name, hero?.let { client.className(it.classId) }).uppercase())
            }
        }
    }
    val frames = remember { ResultsFrames() }
    val shown = inputs ?: return
    val board = shown.board
    // Between rooms: the platform hears the app is loading the next room (GameModeMonitor.setLoading). Not on VICTORY:
    // no room follows the boss, and the screen can stay up until the player leaves.
    MarkLoading(!board.lastRoom)
    val compact = layout.tight
    val stars = remember(board) {
        val damage = board.rows.map { board.stats(it).damage }
        val healing = board.rows.map { board.stats(it).healing }
        val saves = board.rows.map { board.stats(it).saves }
        ResultsStars(damage, healing, saves)
    }
    // Narrow number columns so hero names stay readable on a 360 dp phone.
    val statW = if (compact) 50.dp else 56.dp
    val readyW = if (compact) 22.dp else 26.dp
    // A card in mid-drag when the room ended: it's gone with the hand; stop aiming.
    LaunchedEffect(board.roomIndex) { client.endAim() }

    @Composable
    fun Stat(value: Int, star: Boolean, w: androidx.compose.ui.unit.Dp) {
        Row(Modifier.width(w), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (star) Text("★", color = Gold, fontSize = if (compact) 10.sp else 11.sp)
            Text(NumberText.grouped(value), color = if (star) Gold else TextColor, fontFamily = Pixelify, fontWeight = FontWeight.Bold,
                fontSize = if (compact) 12.sp else 14.sp, maxLines = 1, softWrap = false)
        }
    }

    val panel = Modifier.background(Panel.copy(alpha = 0.94f), RoundedCornerShape(12.dp))
        .border(2.dp, Gold.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
        .padding(if (compact) 10.dp else 16.dp)

    // The title, the points and the table.
    @Composable
    fun Board() {
                if (board.lastRoom) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PixelCrown(Modifier.size(if (compact) 30.dp else 44.dp))
                        Text("VICTORY", color = Gold, fontFamily = Pixelify, fontWeight = FontWeight.Black, fontSize = if (compact) 28.sp else 40.sp)
                    }
                }
                Text(board.title.uppercase(), color = if (board.lastRoom) TextColor else Gold, fontFamily = Pixelify, fontWeight = FontWeight.Bold,
                    fontSize = if (compact) 14.sp else 16.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(
                    if (board.lastRoom) "+${NumberText.grouped(board.roomPoints)} BOSS ROOM · FINAL SCORE ${NumberText.grouped(board.score)}"
                    else "+${NumberText.grouped(board.roomPoints)} POINTS · SCORE ${NumberText.grouped(board.score)}",
                    color = TextColor, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = if (compact) 13.sp else 15.sp, maxLines = 1,
                )
                if (board.lastRoom) Text("WHOLE RUN", color = Muted, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                // The table: one row per hero; ★ on the top of each column; your row outlined in your slot color.
                Column(verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 5.dp)) {
                    Row(Modifier.padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val head = @Composable { t: String, w: androidx.compose.ui.unit.Dp? ->
                            Text(t, color = Muted, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = if (compact) 10.sp else 12.sp, maxLines = 1,
                                textAlign = if (w == null) androidx.compose.ui.text.style.TextAlign.Start else androidx.compose.ui.text.style.TextAlign.End,
                                modifier = if (w == null) Modifier.weight(1f) else Modifier.width(w))
                        }
                        head("HERO", null); head("DAMAGE", statW); head("HEALING", statW); head("SAVES", statW * 0.8f)
                        if (!board.lastRoom) Spacer(Modifier.width(readyW))
                    }
                    board.rows.forEachIndexed { i, row ->
                        val seat = shown.seats[i]
                        val mine = row.slot == shown.mySlot
                        val color = SlotColors[row.slot % SlotColors.size]
                        val st = board.stats(row)
                        Row(
                            Modifier.fillMaxWidth()
                                .background(if (mine) color.copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.18f), RoundedCornerShape(6.dp))
                                .then(if (mine) Modifier.border(1.5.dp, color, RoundedCornerShape(6.dp)) else Modifier)
                                .padding(horizontal = 6.dp, vertical = if (compact) 2.dp else 4.dp)
                                .semantics(mergeDescendants = true) {
                                    contentDescription = "${if (mine) "You, " else ""}${seat.name}${if (seat.bot) ", bot" else ""}: ${st.damage} damage, ${st.healing} healing, ${st.saves} saves"
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PortraitDot(seat.portraitId, if (compact) 22 else 26)
                                Text(seat.name, color = color, fontFamily = Pixelify,
                                    fontWeight = FontWeight.Bold, fontSize = if (compact) 13.sp else 15.sp, maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            }
                            Stat(st.damage, stars.damageStars[i], statW)
                            Stat(st.healing, stars.healingStars[i], statW)
                            Stat(st.saves, stars.savesStars[i], statW * 0.8f)
                            if (!board.lastRoom) {
                                Box(Modifier.width(readyW), contentAlignment = Alignment.CenterEnd) {
                                    when {
                                        row.away -> Text("AWAY", color = Muted, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 9.sp)
                                        row.continued -> Text("✓", color = Ok, fontWeight = FontWeight.Black, fontSize = if (compact) 13.sp else 16.sp)
                                        else -> Text("…", color = Muted, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }
                }
    }

    // The treasure (after a Treasure room), the clock and combos, your ranks, who's ready, CONTINUE, and the footer
    // (VICTORY: the prize code and LEAVE).
    @Composable
    fun Rest() {
                shown.treasure?.let { tr ->
                    TreasureRow(
                        potions = tr.potions,
                        stateArrived = tr.stateArrived,
                        full = tr.full,
                        header = tr.header,
                        disabled = tr.disabled,
                        compact = compact,
                        onClaim = { client.claimLoot(it) },
                        onPlaced = { id, coords -> frames.loot.place(id, coords) },
                    )
                }
                Text("${if (board.lastRoom) "RUN TIME" else "ROOM TIME"} ${roomClockText(if (board.lastRoom) board.runMs else board.roomMs)} · " +
                    "COMBOS ${NumberText.grouped(if (board.lastRoom) board.runCombos else board.combos)}",
                    color = Muted, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = if (compact) 12.sp else 14.sp, maxLines = 1)
                // Your rank per column: "#1 DAMAGE · #2 HEALING".
                val me = board.rows.indexOfFirst { it.slot == shown.mySlot }
                // Only real ranks; nothing done, no line. (No BOT tag on phone rows: the name gets the room.)
                val rankLine = if (me >= 0) com.ditto.runeraid.net.ResultsRanking.rankLine(stars.damage, stars.healing, stars.saves, me) else null
                if (rankLine != null) {
                    Text(rankLine,
                        color = Gold, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = if (compact) 13.sp else 15.sp, maxLines = 1)
                }
                if (!board.lastRoom) {
                    ReadyLine(board, compact)
                    val waiting = shown.continueWaiting
                    PixelButton(if (waiting) "WAITING FOR OTHERS… ${board.ready}/${board.needed}" else "CONTINUE",
                        modifier = Modifier.onPlaced { frames.continueButton.coords = it },
                        enabled = shown.canContinue, compact = compact,
                        forwardIcon = !waiting) { client.continueRoom() }
                }
                footer()
    }

    Box(modifier.fillMaxWidth().onPlaced { frames.box.coords = it }) {
        if (layout.short) {
            // A phone on its side: the table on the left, CONTINUE (or the prize code) on the right, each scrolling,
            // instead of one panel in a strip under the title row.
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1.5f).verticalScroll(androidx.compose.foundation.rememberScrollState()).then(panel),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) { Board() }
                Column(Modifier.weight(1f).verticalScroll(androidx.compose.foundation.rememberScrollState()).then(panel),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) { Rest() }
            }
        } else {
            Column(
                Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier.widthIn(max = 640.dp).fillMaxWidth().then(panel),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp),
                ) {
                    Board()
                    Rest()
                }
            }
        }
        catch?.let { c ->
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(if (compact) 120.dp else 160.dp)
                .onPlaced { frames.catch.coords = it }) {
                CatchOverlay(c.pending, client, from = c.from, compact = compact)
            }
        }
        ResultsBotFinger(state, frames, Modifier.zIndex(5f))
    }
}

/** Each column's numbers and its ★ (the top of the column), worked out once per board. */
private class ResultsStars(val damage: List<Int>, val healing: List<Int>, val saves: List<Int>) {
    val damageStars = com.ditto.runeraid.net.ResultsRanking.stars(damage)
    val healingStars = com.ditto.runeraid.net.ResultsRanking.stars(healing)
    val savesStars = com.ditto.runeraid.net.ResultsRanking.stars(saves)
}

/** "2/4 READY · 12 s": a leaf whose seconds wake on whole-second boundaries ([rememberWholeSecondsLeft]). */
@Composable
private fun ReadyLine(board: com.ditto.runeraid.net.RoomResultsBoard, compact: Boolean) {
    val secs by rememberWholeSecondsLeft(board.receivedAtMs + board.msLeft)
    Text("${board.ready}/${board.needed} READY · $secs s", color = TextColor, fontFamily = Pixelify, fontWeight = FontWeight.Bold,
        fontSize = if (compact) 13.sp else 16.sp)
}

/**
 * Bot mode on the results screen: the finger taps CONTINUE (a gesture of kind CONTINUE_ROOM), catches a heal in flight
 * and takes a potion. As the fight's [BotFinger]: its frame clock runs only while a gesture plays, and the dot moves in
 * its own layer ([BotFingerDot]), so nothing recomposes per frame.
 */
@Composable
private fun ResultsBotFinger(state: androidx.compose.runtime.State<TableClient.UiState>, frames: ResultsFrames, modifier: Modifier) {
    val active by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.botActive } }
    if (!active) return
    val clock = remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(state) {
        androidx.compose.runtime.snapshotFlow { state.value.botGestures }.collectLatest { gestures ->
            // Every frame until the last gesture has faded; then the clock rests until the bot moves again.
            while (true) {
                androidx.compose.runtime.withFrameMillis { }
                val now = SystemClock.elapsedRealtime()
                clock.longValue = now
                if (gestures.none { now <= it.releaseMs + FADE_MS }) break
            }
        }
    }
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    fun gesture(now: Long): com.ditto.runeraid.bot.BotGesture? {
        val t = state.value
        if (!t.botActive) return null
        return t.botGestures.lastOrNull { now in it.startMs..(it.releaseMs + FADE_MS) }
    }
    BotFingerDot(
        finger = {
            val now = clock.longValue
            gesture(now)?.let { g ->
                val from = when (g.kind) {
                    com.ditto.runeraid.bot.BotGesture.Kind.CONTINUE_ROOM -> frames.continueButton.rect()
                    com.ditto.runeraid.bot.BotGesture.Kind.CATCH -> frames.catch.rect()
                    com.ditto.runeraid.bot.BotGesture.Kind.LOOT -> frames.loot[g.wireId]
                    else -> null
                }
                from?.let { botFingerAt(g, now, it, null, density) }?.minus(frames.box.rect()?.topLeft ?: Offset.Zero)
            }
        },
        pressed = { val now = clock.longValue; gesture(now)?.let { now in it.startMs..it.releaseMs } ?: false },
        missed = { val now = clock.longValue; gesture(now)?.let { !it.hit && now >= it.releaseMs } ?: false },
        modifier = modifier,
    )
}

/**
 * The largest square that fits, at the bottom centre (a monster's canvas standing on the room's floor). An unbounded
 * side takes the other's size ([com.ditto.runeraid.net.SquareAtBottom], unit tested); neither bounded: the boss art's.
 */
private fun Modifier.squareAtBottom(): Modifier = layout { measurable, c ->
    val fit = com.ditto.runeraid.net.SquareAtBottom.of(if (c.hasBoundedWidth) c.maxWidth else null,
        if (c.hasBoundedHeight) c.maxHeight else null, fallback = BOSS_ART.roundToPx())
    val placeable = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(fit.side, fit.side))
    layout(fit.width, fit.height) { placeable.place(fit.x, fit.y) }
}

/**
 * The art of a monster beside the boss (a boss room in one column): [BESIDE_BOSS] of the boss's art height, worked out in
 * the layout pass. Every tile in the row gets the same height and the same text block above its art, so the boss's art
 * is what this art's own space allows, capped at [bossMax] (and at least 44 dp): `heightIn(min = 44.dp, max = bossMax)`
 * on the boss. No measured height is written back to composition (the old `onSizeChanged` → state → recomposition).
 */
private fun Modifier.besideBossArt(bossMax: androidx.compose.ui.unit.Dp): Modifier = layout { measurable, c ->
    val minPx = 44.dp.roundToPx()
    val target = if (c.hasBoundedHeight) {
        val boss = c.constrain(androidx.compose.ui.unit.Constraints(0, c.maxWidth, minPx, bossMax.roundToPx())).maxHeight
        (boss.toDp() * BESIDE_BOSS).roundToPx()
    } else (BOSS_ART * BESIDE_BOSS).roundToPx()
    val placeable = measurable.measure(c.constrain(androidx.compose.ui.unit.Constraints(c.minWidth, c.maxWidth, minOf(minPx, target), target)))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** A monster tile: art (with a glow in the weakness color), name, HP, weakness and status. Tap to aim the selected card. */
@Composable
private fun MonsterTile(m: TableClient.MonsterView, name: String, isWarrior: Boolean, armed: Boolean,
                        /** Rows for the status tags (FROZEN, POISON, MARKED and their hints): 2 on narrow tiles. Fixed per room. */
                        statusRows: Int = 1,
                        /** Tallest the art may grow; it shrinks (to 44 dp) when the screen is short. */
                        artMax: androidx.compose.ui.unit.Dp,
                        /** The sprite to draw: its own, or for a boss still borrowing art (balance `art`) that elite's. */
                        artWireId: Int = m.wireId,
                        /** The ability it's winding up, if any. */
                        telegraph: TileTelegraph? = null,
                        /** Its countdown (ms), read at the fight clock only by the tile's text line (never on the backdrop). */
                        telegraphMsLeft: () -> Int = { 0 },
                        /**
                         * Beside the boss in a boss room (one column): the art is sized from the boss's art in the layout
                         * pass ([besideBossArt]), [artMax] being the boss's cap.
                         */
                        besideBoss: Boolean = false,
                        /** Standing in the room's background art (the monster panel): no tile panel, the text on a dark strip. */
                        onBackdrop: Boolean = false,
                        /** [m] as the latest State has it (its countdown included), read only in an animated monster's loop. */
                        live: () -> TableClient.MonsterView? = { null },
                        /** When the latest State arrived (elapsedRealtime): an animated monster's clip clock. Read in its loop only. */
                        receivedAtMs: () -> Long = { 0L },
                        /** Shared `AbilityCounts.beatStartsMs` for an ability wire id and wind-up. */
                        beatStartsMs: (Int, Long) -> List<Long> = { _, _ -> emptyList() },
                        modifier: Modifier, onTap: () -> Unit) {
    val glow = m.glow
    val art = remember(artWireId) { Portraits.monster(artWireId) }
    // An animated monster (Adam Fish): its clips instead of the static sprite (MonsterAnimationArt.kt).
    val animation = remember(artWireId) { MonsterAnimations.description(artWireId) }
    val winding = telegraph != null && m.alive
    Column(
        modifier = modifier
            .then(if (onBackdrop) Modifier else Modifier.background(Panel, RoundedCornerShape(10.dp)))
            // Each monster's own color (by position), matching the damage numbers it deals; orange while it winds up. In
            // the room: an outline only while armed (a picked attack) or winding up.
            .then(if (onBackdrop && !armed && !winding) Modifier
                else Modifier.border(if (armed || winding) 3.dp else 2.dp, if (armed) Gold else if (winding) Warn else monsterColor(m.index), RoundedCornerShape(10.dp)))
            .clickable(onClickLabel = "Cast the selected card at it", onClick = onTap)
            // In the room: no bottom padding, so the monster's feet stand on the panel's bottom edge (the room's floor).
            .then(if (onBackdrop) Modifier.padding(start = 3.dp, end = 3.dp, top = 3.dp) else Modifier.padding(8.dp)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = if (onBackdrop) Arrangement.spacedBy(2.dp, Alignment.Bottom) else Arrangement.spacedBy(4.dp),
    ) {
        // In the room (the monster panel), as the host's RaidScene: the name, BOSS tag, HP bar and status above the
        // monster, its feet on the panel's bottom edge.
        if (onBackdrop) BackdropText(m, name, isWarrior, statusRows)
        val alpha = if (m.alive) 1f else 0.3f
        // Unbounded (wide layout): no taller than wide, so several monsters stay short tiles.
        val square = artMax == androidx.compose.ui.unit.Dp.Infinity
        Box(Modifier.fillMaxWidth().weight(1f, fill = false)
            .then(if (besideBoss) Modifier.besideBossArt(artMax) else Modifier.heightIn(min = 44.dp, max = artMax))
            // At most square, never more than the height there is: `aspectRatio` falls back to ignoring the constraints
            // (a short landscape row got a full-width square that overflowed the tile, the warning and the hand).
            .then(if (square) Modifier.layout { measurable, c ->
                val side = minOf(c.maxWidth, if (c.hasBoundedHeight) c.maxHeight else c.maxWidth).coerceIn(c.minHeight, c.maxHeight)
                val placeable = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(c.maxWidth, side))
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            } else Modifier)
            .clipToBounds(), contentAlignment = if (onBackdrop) Alignment.BottomCenter else Alignment.Center) {
            if (glow != null && m.alive) {
                // In the room: a soft halo behind the monster (RRNet's), not a tinted box over the room's art.
                if (onBackdrop) SoftHalo(glow.color().copy(alpha = 0.45f), Modifier.matchParentSize())
                else Box(Modifier.fillMaxHeight(0.77f).aspectRatio(1f).background(
                    androidx.compose.ui.graphics.Brush.radialGradient(listOf(glow.color().copy(alpha = 0.55f), Color.Transparent)), CircleShape))
            }
            val frost = remember(m.frozen && m.alive) {
                if (m.frozen && m.alive) androidx.compose.ui.graphics.ColorFilter.tint(Ice.copy(alpha = 0.35f), androidx.compose.ui.graphics.BlendMode.SrcAtop) else null
            }
            if (animation != null) {
                // In the room its square canvas stands on the floor (the animation itself is unchanged).
                AnimatedMonsterArt(m, live, receivedAtMs, animation, artWireId, fallback = art, alpha = alpha, colorFilter = frost,
                    beatStartsMs = beatStartsMs, modifier = if (onBackdrop) Modifier.squareAtBottom() else Modifier.fillMaxSize())
            } else if (art != null) {
                androidx.compose.foundation.Image(
                    bitmap = art, contentDescription = null, filterQuality = androidx.compose.ui.graphics.FilterQuality.None,
                    colorFilter = frost,
                    alignment = if (onBackdrop) Alignment.BottomCenter else Alignment.Center,
                    alpha = alpha, modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.fillMaxSize().padding(14.dp).background(Color.Gray.copy(alpha = 0.4f), RoundedCornerShape(8.dp)))
            }
        }
        // The text under the art: fixed rows, each always there (blank when empty), so the art keeps one size whatever
        // shows (a warning, the weakness glowing or fading, a status). The room's warning lives in the Message card.
        if (onBackdrop) return@Column
        Column(Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // Beside the name, not on the art: the tag never covers the sprite and stays when the art shrinks.
            Row(Modifier.height(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (m.boss) BossTag()
                Text(name.uppercase(), color = (if (m.boss) Gold else TextColor).copy(alpha = if (m.alive) 1f else 0.5f), fontWeight = FontWeight.Bold,
                    fontSize = 11.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            Box(Modifier.height(TEXT_ROW), contentAlignment = Alignment.Center) {
                if (telegraph != null && m.alive) TileTelegraphLine(telegraph, m.frozen, telegraphMsLeft)
            }
            val hp = animateFloatAsState(m.hpPercent / 100f, hpBarSpec(), label = "hp")
            // The pill: the track clips to its shape and a square-ended fill is scaled in its layer (no recomposition
            // while it tweens; R3-M5).
            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.5f))) {
                Box(Modifier.fillMaxSize().scaledFill { hp.value }.background(Color(0xFFD94040)))
            }
            Box(Modifier.height(TEXT_ROW), contentAlignment = Alignment.Center) {
                when {
                    !m.alive -> Text("DEFEATED", color = Muted, fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 1)
                    glow != null -> Text("WEAK: ${glow.label().uppercase()}", color = glow.color(), fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 1)
                    !m.boss -> Text("no weakness showing", color = Muted, fontSize = 10.sp, maxLines = 1)
                }
            }
            val tags = listOfNotNull(
                if (m.frozen) (if (isWarrior) "FROZEN · SHATTER IT" else "FROZEN") else null,
                if (m.poisoned) "POISON · FIRE = FLARE" else null,
                if (m.marked) "MARKED +50%" else null,
            )
            Box(Modifier.height(TEXT_ROW * statusRows), contentAlignment = Alignment.Center) {
                if (m.alive && tags.isNotEmpty()) {
                    Text(tags.joinToString(" · "), color = if (m.frozen) Ice else if (m.marked) Gold else Element.POISON.color(),
                        fontWeight = FontWeight.Bold, fontSize = 10.sp, lineHeight = 12.sp, maxLines = statusRows,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/**
 * In the room's art, above the monster (as the host draws it): a slim text block, so the monsters stand larger. The name
 * (and BOSS tag), the HP bar edged in the monster's own colour (as its damage numbers), then the weakness and status
 * together on [statusRows] lines. No wind-up line: the warning lives in the Message card. Fixed rows, so the art keeps
 * one size whatever shows. Twin of RRNet's `MonsterTile.backdropText`.
 */
@Composable
private fun BackdropText(m: TableClient.MonsterView, name: String, isWarrior: Boolean, statusRows: Int) {
    val glow = m.glow
    val tags = listOfNotNull(
        if (m.alive) glow?.let { "WEAK: ${it.label().uppercase()}" } else null,
        if (m.frozen) (if (isWarrior) "FROZEN · SHATTER IT" else "FROZEN") else null,
        if (m.poisoned) "POISON · FIRE = FLARE" else null,
        if (m.marked) "MARKED +50%" else null,
    )
    val status = if (!m.alive) "DEFEATED" else tags.joinToString(" · ")
    val statusColor = when {
        !m.alive -> Muted
        m.frozen -> Ice
        m.marked -> Element.HOLY.color()
        m.poisoned -> Element.POISON.color()
        else -> glow?.color() ?: Muted
    }
    val shadow = androidx.compose.material3.LocalTextStyle.current.copy(fontFamily = Pixelify,
        shadow = androidx.compose.ui.graphics.Shadow(Color.Black, Offset(2f, 2f), 0f))
    Column(
        Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.4f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(Modifier.height(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (m.boss) BossTag()
            Text(name.uppercase(), color = if (!m.alive) Muted else if (m.boss) Gold else TextColor, fontWeight = FontWeight.Bold,
                fontSize = 11.sp, maxLines = 1, style = shadow, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        val hp = animateFloatAsState(m.hpPercent / 100f, hpBarSpec(), label = "hp")
        Box(Modifier.fillMaxWidth().height(6.dp).background(Color.Black.copy(alpha = 0.7f)).border(1.dp, monsterColor(m.index))) {
            // The fill inside the 1 dp inset, scaled in its layer: today's width (hp × the bar, less the inset on both
            // sides), so a near-empty bar still draws nothing.
            Box(Modifier.fillMaxSize().padding(1.dp).graphicsLayer {
                // Whole pixels, as before: the fill box rounded hp × the bar, less the 1 dp padding on both sides.
                val inset = 2 * 1.dp.roundToPx()
                val w = size.width
                scaleX = if (w > 0f) ((kotlin.math.round(hp.value * (w + inset)) - inset) / w).coerceIn(0f, 1f) else 0f
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
            }.background(Color(0xFFD94040)))
        }
        Box(Modifier.height(13.dp * statusRows), contentAlignment = Alignment.Center) {
            if (status.isNotEmpty()) {
                Text(status, color = statusColor, fontWeight = FontWeight.Bold, fontSize = 10.sp, lineHeight = 12.sp, maxLines = statusRows,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = shadow,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
    }
}

/** A text row of the monster tile's fixed text block. */
private val TEXT_ROW = 15.dp

/**
 * A PixelLab frame stretched to fill [modifier]'s size; corners and borders keep their pixels (9-slice).
 * [pixelDp] = dp per image pixel.
 */
@Composable
private fun FramePanel(id: String, modifier: Modifier, pixelDp: Float = 0.5f,
                       /** Drawn through this (a dimmed card's grey), without an offscreen layer. */
                       colorFilter: androidx.compose.ui.graphics.ColorFilter? = null,
                       /** The scale from the panel's own size (dp), worked out where it draws; null = [pixelDp]. */
                       pixelDpFor: ((widthDp: Float, heightDp: Float) -> Float)? = null,
                       /** Each slice drawn at this alpha (the nine don't overlap): the same look as a layer's alpha, no layer. */
                       alpha: Float = 1f) {
    val panel = remember(id) { Portraits.panel(id) }
    if (panel == null) {
        Box(modifier.background(Panel, RoundedCornerShape(8.dp)))
        return
    }
    val (image, s) = panel
    // The nine slices' rectangles, worked out once per size; each frame only replays the nine image draws.
    Spacer(modifier.drawWithCache {
        val px = (pixelDpFor?.invoke(size.width / density, size.height / density) ?: pixelDp) * density
        val w = image.width; val h = image.height
        val srcX = intArrayOf(0, s.left, w - s.right, w)
        val srcY = intArrayOf(0, s.top, h - s.bottom, h)
        val dstX = floatArrayOf(0f, s.left * px, size.width - s.right * px, size.width)
        val dstY = floatArrayOf(0f, s.top * px, size.height - s.bottom * px, size.height)
        val slices = ArrayList<FrameSlice>(9)
        for (row in 0..2) for (col in 0..2) {
            val sw = srcX[col + 1] - srcX[col]; val sh = srcY[row + 1] - srcY[row]
            // Each edge rounded once, so neighbouring slices meet exactly (no pixel drawn twice: a seam at alpha < 1).
            val dw = dstX[col + 1].roundToInt() - dstX[col].roundToInt(); val dh = dstY[row + 1].roundToInt() - dstY[row].roundToInt()
            if (sw <= 0 || sh <= 0 || dw <= 0 || dh <= 0) continue
            slices += FrameSlice(IntOffset(srcX[col], srcY[row]), androidx.compose.ui.unit.IntSize(sw, sh),
                IntOffset(dstX[col].roundToInt(), dstY[row].roundToInt()), androidx.compose.ui.unit.IntSize(dw, dh))
        }
        onDrawBehind {
            for (i in slices.indices) {
                val c = slices[i]
                drawImage(image, srcOffset = c.srcOffset, srcSize = c.srcSize, dstOffset = c.dstOffset, dstSize = c.dstSize,
                    alpha = alpha, filterQuality = androidx.compose.ui.graphics.FilterQuality.None, colorFilter = colorFilter)
            }
        }
    })
}

/**
 * An offscreen layer: the subtree is drawn once into its own texture and each frame replays that one image until something
 * in it changes. For busy chrome that is still between States (party cards, the Message frame, the header, the room's
 * backdrop); never on a full-screen layer and never with alpha (a faded subtree must keep its look).
 */
val OffscreenLayer: Modifier = Modifier.graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }

/** One of a [FramePanel]'s nine slices: where it comes from in the image and where it goes. */
private class FrameSlice(val srcOffset: IntOffset, val srcSize: androidx.compose.ui.unit.IntSize,
                         val dstOffset: IntOffset, val dstSize: androidx.compose.ui.unit.IntSize)

/** Teammates (and you) as small character sheets in the PixelLab frame. Tap one to play the selected support card on them. */
@Composable
private fun PartyStrip(heroes: List<TableClient.HeroView>, mySlot: Int?, compact: Boolean = false,
                       /** A phone on its side: compact cards with less padding, so the hand, belt and You card fit. */
                       slim: Boolean = false,
                       /** Cards per row (the wide layout's side column uses 2); null keeps everyone on one row. */
                       columns: Int? = null,
                       /** Each card's pops, laid over it (by slot). */
                       pops: @Composable (Int, Modifier) -> Unit = { _, _ -> },
                       /** The hero a charge is winding up on: their card gets a TARGET! tag. */
                       targetSlot: Int? = null,
                       armed: Boolean,
                       /** Each card's place (by slot), for dropping support cards on it: read only when a finger needs it. */
                       onPlaced: (Int, androidx.compose.ui.layout.LayoutCoordinates) -> Unit = { _, _ -> },
                       onTap: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        heroes.chunked(columns ?: heroes.size.coerceAtLeast(1)).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { h ->
                    Box(Modifier.weight(1f).onPlaced { onPlaced(h.slot, it) }) {
                        HeroCard(h, h.slot == mySlot, armed, compact, Modifier.fillMaxWidth(), slim) { onTap(h.slot) }
                        if (h.slot == targetSlot && !h.down) TargetTag(Modifier.align(Alignment.TopCenter))
                        pops(h.slot, Modifier.matchParentSize())
                    }
                }
                // Keep a short last row's cards the same width as the others.
                if (columns != null) repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** [compact]: short screens get a one-line card (small portrait, name, HP) in a thin frame. */
@Composable
private fun HeroCard(h: TableClient.HeroView, isMe: Boolean, armed: Boolean, compact: Boolean, modifier: Modifier, slim: Boolean = false, onTap: () -> Unit) {
    val state = when (h.life) {
        HeroLife.DEAD -> "dead"
        HeroLife.UNCONSCIOUS -> "unconscious, ${(h.downMs + 999) / 1000} seconds to save"
        HeroLife.UP -> "${NumberText.grouped(h.hp)} of ${NumberText.grouped(h.maxHp)} HP"
    } + if (h.away) ", disconnected, protected" else ""
    val outline = when {
        armed -> Gold
        h.life == HeroLife.DEAD -> Blood
        h.away -> Gold.copy(alpha = 0.85f)
        else -> Color.Transparent
    }
    Box(
        modifier
            .border(3.dp, outline, RoundedCornerShape(10.dp))
            .clickable(onClickLabel = "Play the selected card on them", onClick = onTap)
            .semantics { contentDescription = "${if (isMe) "You" else heroName(h)}, ${h.classId}, $state" },
    ) {
        // A cached layer (busy, and still between States): a frame replays one image, not the card's drawings. A hero who
        // is down, dead or away is already drawn through the grey layer (heroLifeFilter).
        Box(Modifier.heroLifeFilter(h).then(if (h.life == HeroLife.UP && !h.away) OffscreenLayer else Modifier)) {
        if (compact) {
            FramePanel("hero_card_frame", Modifier.matchParentSize(), pixelDp = 0.28f)
            // About 60 dp tall (RRNet's compactBody): a small portrait beside the slot, tags and HP, the HP bar under.
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = if (slim) 8.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(if (slim) 2.dp else 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(contentAlignment = Alignment.BottomEnd) {
                        PortraitDot(h.portraitId, 26)
                        if (h.shielded) Text("◆", color = Gold, fontSize = 8.sp)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            // The hero's name (never "P<n>"): it shrinks before it's cut on narrow frames (Fold cover, large text).
                            Text(if (isMe) "YOU" else heroName(h), color = SlotColors[h.slot % 4], fontWeight = FontWeight.Bold,
                                maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(6.sp, 10.sp, 0.5.sp),
                                modifier = Modifier.weight(1f, fill = false))
                            if (h.bot) BotTag()
                            if (h.guarded) Text("⛨", color = Action, fontSize = 9.sp)
                            if (h.taunting) Text("!", color = Warn, fontWeight = FontWeight.Black, fontSize = 9.sp)
                        }
                        Text(heroHpText(h), color = if (h.down) Warn else TextColor,
                            fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 9.sp, maxLines = 1, softWrap = false)
                    }
                }
                HeroHpBar(h)
            }
        } else {
        FramePanel("hero_card_frame", Modifier.matchParentSize(), pixelDp = 0.38f)
        Column(
            // Clear of the frame's border (42 / 51 / 47 image px at 0.38 dp per pixel). Kept short so the monster panel
            // above keeps its art: guard and taunt sit beside the name (RRNet's fullBody).
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 19.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Box(contentAlignment = Alignment.BottomEnd) {
                PortraitDot(h.portraitId, 42)
                if (h.shielded) Text("◆", color = Gold, fontSize = 11.sp, modifier = Modifier.background(Background.copy(alpha = 0.85f), CircleShape).padding(2.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (isMe) "YOU" else heroName(h), color = SlotColors[h.slot % 4], fontWeight = FontWeight.Bold, maxLines = 1,
                    softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(6.sp, 11.sp, 0.5.sp),
                    modifier = Modifier.weight(1f, fill = false))
                if (h.bot) BotTag()
                if (h.guarded) Text("⛨", color = Action, fontSize = 9.sp)
                if (h.taunting) Text("!", color = Warn, fontWeight = FontWeight.Black, fontSize = 9.sp)
            }
            Text(TableClient.className(com.ditto.runeraid.rules.Balance.default, h.classId), color = Muted, fontSize = 9.sp, maxLines = 1)
            HeroHpBar(h)
            Text(heroHpText(h), color = if (h.down) Warn else TextColor, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 9.sp, maxLines = 1)
        }
        }
        }
        HeroLifeOverlay(h, compact)
    }
}

/** "213/360", "DYING 12s", "DEAD". */
private fun heroHpText(h: TableClient.HeroView): String = when (h.life) {
    HeroLife.DEAD -> "DEAD"
    HeroLife.UNCONSCIOUS -> "DYING ${(h.downMs + 999) / 1000}s"
    else -> "${NumberText.grouped(h.hp)}/${NumberText.grouped(h.maxHp)}"
}

@Composable
private fun HeroHpBar(h: TableClient.HeroView) {
    Box(Modifier.fillMaxWidth().height(5.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50))) {
        Box(Modifier.fillMaxWidth(h.hpFraction.coerceIn(0f, 1f)).fillMaxHeight().background(if (h.hpFraction < 0.3f) Warn else Ok, RoundedCornerShape(50)))
    }
}

@Composable
private fun HeroHp(me: TableClient.HeroView, compact: Boolean = false) {
    val hp = animateFloatAsState(me.hpFraction.coerceIn(0f, 1f), hpBarSpec(), label = "myhp")
    val label = when (me.life) {
        HeroLife.DEAD -> "DEAD"
        HeroLife.UNCONSCIOUS -> if (compact) "DOWN · ${(me.downMs + 999) / 1000} S" else "UNCONSCIOUS · ${(me.downMs + 999) / 1000} S TO BE SAVED"
        else -> "HP"
    }
    val numbers = "${NumberText.grouped(me.hp)} / ${NumberText.grouped(me.maxHp)}"
    val a11y = Modifier.semantics { contentDescription = if (me.down) "Knocked down" else "HP ${NumberText.grouped(me.hp)} of ${NumberText.grouped(me.maxHp)}" }
    @Composable
    fun Bar(modifier: Modifier) {
        Box(modifier.height(10.dp).background(Color.Black.copy(alpha = 0.5f))) {
            // Scaled in its layer while it tweens; the colour follows the real HP, not the tween.
            Box(Modifier.fillMaxSize().scaledFill { hp.value }.background(if (me.hpFraction < 0.3f) Warn else Ok))
        }
    }
    if (compact) {
        // One row (label, bar, numbers) for the squeezed layout on short screens.
        Row(a11y, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, color = if (me.down) Warn else Muted, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
            Bar(Modifier.weight(1f))
            Text(numbers, color = Ok, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
        }
        return
    }
    Column(a11y, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row {
            Text(label, color = if (me.down) Warn else Muted, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(numbers, color = Ok, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
        Bar(Modifier.fillMaxWidth())
    }
}

/**
 * The heal catch in the Message card: "HEAL FROM MIRA" and the timing bar on one line ([tall], as the card's only or first
 * row: the hint under it). The card itself takes the tap or swipe up ([HealCatchGrade]); a window that runs out answers a
 * miss. The marker moves in the draw phase only (a frame clock read in the bar's draw), so the catch never recomposes
 * the fight screen per frame. Twin of RRNet's `HealCatchRow`.
 */
@Composable
private fun HealCatchRow(pending: TableClient.PendingCatch, from: String, hint: String,
                         onMiss: () -> Unit, onCatchAtSweetSpot: () -> Unit) {
    val miss by androidx.compose.runtime.rememberUpdatedState(onMiss)
    // The window ran out: a miss (the host lands the 30 % heal).
    LaunchedEffect(pending.catchId) {
        delay((pending.windowMs - (SystemClock.elapsedRealtime() - pending.receivedAtMs)).coerceAtLeast(0))
        miss()
    }
    val frameMs = remember(pending.catchId) { androidx.compose.runtime.mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(pending.catchId) { while (true) androidx.compose.runtime.withFrameMillis { frameMs.longValue = SystemClock.elapsedRealtime() } }
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            // The timing hint left the card (two lines, 2026-11-22); TalkBack still reads it.
            contentDescription = "Heal incoming from $from. Tap the message card to catch it. $hint"
            this.role = Role.Button
            this.onClick(label = "Catch the heal") { onCatchAtSweetSpot(); true }
        },
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("✦", color = Element.HOLY.color(), fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
            Text("HEAL FROM ${from.uppercase()}", color = Ok, fontFamily = Pixelify, fontWeight = FontWeight.Bold, maxLines = 1,
                autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(9.sp, 15.sp, 0.5.sp),
                modifier = Modifier.weight(1f, fill = false))
            HealCatchBar({ com.ditto.runeraid.net.HealCatchGrade.progress(pending, frameMs.longValue) },
                Modifier.weight(1f).widthIn(min = 70.dp).height(10.dp))
        }
    }
}

/** The catch's timing bar: the gold sweet spot (0.5–0.7) and the white marker, drawn from [progress] at draw time. */
@Composable
private fun HealCatchBar(progress: () -> Float, modifier: Modifier) {
    Canvas(modifier) {
        val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
        drawRoundRect(Color.Black.copy(alpha = 0.6f), cornerRadius = r)
        val sweet = com.ditto.runeraid.net.HealCatchGrade.SWEET
        drawRoundRect(Gold.copy(alpha = 0.7f), topLeft = Offset(size.width * (sweet - 0.1f), 0f),
            size = androidx.compose.ui.geometry.Size(size.width * 0.2f, size.height), cornerRadius = r)
        val x = size.width * progress().coerceIn(0f, 1f)
        drawRect(Color.White, topLeft = Offset(minOf(x, size.width - 4.dp.toPx()), 0f), size = androidx.compose.ui.geometry.Size(4.dp.toPx(), size.height))
    }
}

/**
 * The TREASURE row on a Treasure room's results: the potions its clear dropped (balance `treasure.lootMin…lootMax`), each
 * with its taker label ([com.ditto.runeraid.net.TreasureLabel.taker]; null = on the floor). Tap one to put it in your belt
 * (+50; first tap wins); a taken one stays, greyed, reading "YOU" (green) or the taker's name. FULL when your belt is
 * full; dimmed while you're down; [header] shows the belt ("BELT 2/4 · TAP ONE · +50"). Untaken potions are gone when
 * the next room starts. Twin of RRNet's `TreasureRow` (RoomResultsView.swift).
 */
@Composable
private fun TreasureRow(potions: List<TreasurePotion>, full: Boolean, header: String, disabled: Boolean, compact: Boolean,
                        onClaim: (Int) -> Unit,
                        /** Each untaken potion's node, by loot id (the bot's finger reads its bounds when it plays). */
                        onPlaced: (Int, androidx.compose.ui.layout.LayoutCoordinates) -> Unit, stateArrived: Boolean = true) {
    Column(
        Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.18f), RoundedCornerShape(6.dp))
            .border(1.dp, Gold.copy(alpha = 0.45f), RoundedCornerShape(6.dp)).padding(if (compact) 6.dp else 8.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("TREASURE", color = Gold, fontFamily = Pixelify, fontWeight = FontWeight.Black, fontSize = if (compact) 13.sp else 15.sp, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Text(header, color = if (full) Warn else Muted, fontFamily = Pixelify,
                fontWeight = FontWeight.Bold, maxLines = 1,
                autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(7.sp, if (compact) 10.sp else 12.sp, 0.5.sp))
        }
        if (potions.isEmpty()) {
            Text(com.ditto.runeraid.net.TreasureLabel.emptyLine(stateArrived), color = Muted, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = if (compact) 12.sp else 14.sp)
        } else {
            // An adaptive grid: as many columns of at least 72 dp (66 compact) as fit.
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val gap = 6.dp
                val min = if (compact) 66.dp else 72.dp
                val columns = maxOf(1, ((maxWidth + gap) / (min + gap)).toInt())
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    potions.chunked(columns).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            row.forEach { (p, taker, mine) ->
                                val name = p.name
                                val short = name.removeSuffix(" Potion").uppercase()
                                if (taker != null) {
                                    TakenPotion(name, taker, mine, compact, Modifier.weight(1f))
                                    return@forEach
                                }
                                Box(
                                    Modifier.weight(1f)
                                        .onPlaced { onPlaced(p.lootId, it) }
                                        // Knocked down: dimmed like the hand and the belt.
                                        .graphicsLayer { alpha = if (disabled) 0.4f else 1f }
                                        .clickable(enabled = !full && !disabled, role = Role.Button,
                                            onClickLabel = if (full) "$name, belt full" else "Take $name") { onClaim(p.lootId) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    FramePanel("button_frame", Modifier.matchParentSize(), 0.3f)
                                    Row(Modifier.padding(horizontal = 6.dp, vertical = if (compact) 8.dp else 10.dp),
                                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        PixelFlask(if (full) Muted else if (p.itemId == 601) Blood else Gold, Modifier.size(13.dp))
                                        Text(if (full) "FULL" else short, color = if (full) Muted else Gold, fontFamily = Pixelify,
                                            fontWeight = FontWeight.Bold, maxLines = 1,
                                            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(7.sp, 12.sp, 0.5.sp))
                                    }
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

/** One potion on the TREASURE row: its taker's label (null = on the floor) and whether this phone took it (by seat). */
private data class TreasurePotion(val loot: TableClient.LootView, val taker: String?, val mine: Boolean)

/** A taken potion in the TREASURE row: greyed, with "YOU" (green: your claim landed, by seat) or the taker's name. */
@Composable
private fun TakenPotion(name: String, taker: String, mine: Boolean, compact: Boolean, modifier: Modifier) {
    Box(
        modifier.graphicsLayer { alpha = if (mine) 0.9f else 0.55f }
            .semantics(mergeDescendants = true) { contentDescription = if (mine) "$name, in your belt" else "$name, taken by $taker" },
        contentAlignment = Alignment.Center,
    ) {
        FramePanel("button_frame", Modifier.matchParentSize(), 0.3f, alpha = 0.45f)
        Row(Modifier.padding(horizontal = 6.dp, vertical = if (compact) 8.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PixelFlask(Muted, Modifier.size(13.dp))
            Text(taker.uppercase(), color = if (mine) Ok else Muted, fontFamily = Pixelify, fontWeight = FontWeight.Bold, maxLines = 1,
                autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(7.sp, 12.sp, 0.5.sp))
        }
    }
}

/**
 * The heal catch's gesture (the Message card and the results strip): a tap, or a drag that ends more than 30 dp up
 * ([com.ditto.runeraid.net.HealCatchGesture], as iOS). A sideways or downward drag does nothing. A release a child (the
 * INTERRUPT button) consumed isn't a catch. Every gesture's up is consumed so nothing under it sees a click.
 */
private fun Modifier.healCatchGesture(key: Any, onCatch: () -> Unit): Modifier = pointerInput(key) {
    val swipe = 30.dp.toPx()
    val slop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var maxMove = 0f
        while (true) {
            val event = awaitPointerEvent()
            val c = event.changes.firstOrNull { it.id == down.id } ?: break
            maxMove = maxOf(maxMove, (c.position - down.position).getDistance())
            if (!c.pressed) {
                if (!c.isConsumed) {
                    c.consume()
                    if (com.ditto.runeraid.net.HealCatchGesture.catches(maxMove, c.position.y - down.position.y, slop, swipe)) onCatch()
                }
                break
            }
        }
    }
}

/**
 * "Heal incoming" on the results screen (no Message card there): a strip at the bottom with the timing bar. Tap (or
 * swipe up) while the marker is in the gold zone ([HealCatchGrade]). Twin of RRNet's `CatchOverlay`.
 */
@Composable
private fun CatchOverlay(pending: TableClient.PendingCatch, client: TableClient,
                         /** The healer's name, uppercased (`TableClient.playerName`). */
                         from: String,
                         /** A short screen: no sparkle, less padding. */
                         compact: Boolean = false) {
    val sweet = com.ditto.runeraid.net.HealCatchGrade.SWEET
    // The marker's clock: today's 100 ms step, read only in the bar's draw, so the strip never recomposes for it.
    val clock = remember(pending.catchId) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(pending.catchId) { while (true) { delay(100); clock.longValue = SystemClock.elapsedRealtime() } }
    // The window ran out: a miss (the host lands the 30 % heal).
    LaunchedEffect(pending.catchId) {
        delay((pending.windowMs - (SystemClock.elapsedRealtime() - pending.receivedAtMs)).coerceAtLeast(0))
        client.answerCatch(false, 0f)
    }
    /** Grades at the moment of the release, from the clock: the gesture is keyed by the catch, so a `progress` read here
     *  would be the one its first composition captured (a stale, early grade). */
    fun resolve() {
        val (success, accuracy) = com.ditto.runeraid.net.HealCatchGrade.answer(
            com.ditto.runeraid.net.HealCatchGrade.progress(pending, SystemClock.elapsedRealtime()))
        client.answerCatch(success, accuracy)
    }
    Column(
        Modifier.fillMaxSize().background(Background.copy(alpha = 0.94f), RoundedCornerShape(14.dp))
            // TalkBack: catches at the sweet spot, as the Message card's row and iOS's strip do.
            .semantics(mergeDescendants = true) {
                role = Role.Button
                onClick("Catch the heal") {
                    val (s, a) = com.ditto.runeraid.net.HealCatchGrade.answer(sweet); client.answerCatch(s, a); true
                }
            }
            // A tap or a swipe up (HealCatchGesture), graded at release.
            .healCatchGesture(pending.catchId) { resolve() }
            .padding(if (compact) 10.dp else 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp, Alignment.CenterVertically),
    ) {
        Text("HEAL INCOMING FROM $from", color = Ok, fontWeight = FontWeight.Black, fontSize = if (compact) 15.sp else 17.sp, maxLines = 1)
        if (!compact) Text("✦", color = Gold, fontSize = 32.sp, lineHeight = 34.sp)
        // The bar: the gold sweet spot (0.5–0.7) and the white marker, drawn where the old boxes were laid out (whole px).
        Spacer(Modifier.fillMaxWidth().height(14.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50)).drawBehind {
            val w = size.width
            val h = size.height
            val zoneW = (w * 0.2f).roundToInt().toFloat()
            drawRoundRect(Gold.copy(alpha = 0.7f), topLeft = Offset((w * (sweet - 0.1f)).roundToInt().toFloat(), 0f),
                size = androidx.compose.ui.geometry.Size(zoneW, h), cornerRadius = androidx.compose.ui.geometry.CornerRadius(minOf(zoneW, h) / 2))
            val progress = com.ditto.runeraid.net.HealCatchGrade.progress(pending, clock.longValue).coerceIn(0f, 1f)
            drawRect(Color.White, topLeft = Offset((w * progress).roundToInt().toFloat(), 0f),
                size = androidx.compose.ui.geometry.Size(4.dp.roundToPx().toFloat(), h))
        })
        Text(CardText.healCatch(client.balance.heal), color = Muted, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun PowerBar(value: () -> Double, max: Int, name: String, color: Color, compact: Boolean = false, refill: () -> Int? = { null },
                     /** The pips' height: 12 dp in a fight; the Arena's party card uses ArenaLayout.GAUGE_DP. */
                     pipHeight: androidx.compose.ui.unit.Dp = 12.dp,
                     /**
                      * Whole pips only (the Arena at reduced effects): a pip fills when the power crosses the next whole
                      * point, with no partial fill, and nothing reads [value] but the whole-number derived state, so the
                      * regen draws no frame between points. False (Raid, and the Arena at full effects): the smooth fill.
                      */
                     stepped: Boolean = false) {
    // [value] is read only in the pips' layers (draw) and behind the whole-number derived state (the "n / max" text), so
    // the bar refilling between States recomposes nothing but that text, once a point.
    val latest = androidx.compose.runtime.rememberUpdatedState(value)
    // floor(power): power is never negative, so toInt() is the floor.
    val whole by remember { androidx.compose.runtime.derivedStateOf { latest.value().toInt() } }
    /** The power a new room just added after the results ("+6"). */
    @Composable
    fun Refill() {
        refill()?.let { Text("+$it", color = Ok, fontFamily = Pixelify, fontWeight = FontWeight.Black, fontSize = 12.sp, maxLines = 1) }
    }
    @Composable
    fun Pips(modifier: Modifier) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(max) { i ->
                Box(Modifier.weight(1f).height(pipHeight).background(Color.Black.copy(alpha = 0.5f))) {
                    // Stepped: full or empty from the whole number (recomposed once a point, with the numbers).
                    if (stepped) { if (whole > i) Box(Modifier.fillMaxSize().background(color)) }
                    // A fixed-size fill scaled in its layer: the refill only updates layer properties.
                    else Box(Modifier.fillMaxSize().scaledFill { (latest.value() - i).coerceIn(0.0, 1.0).toFloat() }.background(color))
                }
            }
        }
    }
    @Composable
    fun Numbers(modifier: Modifier = Modifier) {
        Text("$whole / $max", color = color, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, modifier = modifier)
    }
    val a11y = Modifier.semantics { contentDescription = "$name $whole of $max" }
    if (compact) {
        // One row (name, pips, numbers) for the squeezed layout on short screens.
        Row(a11y, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name.uppercase(), color = Muted, fontSize = 12.sp, maxLines = 1)
            Pips(Modifier.weight(1f))
            Refill()
            Numbers()
        }
        return
    }
    Column(a11y, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row {
            Text(name.uppercase(), color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Refill()
            Spacer(Modifier.width(6.dp))
            Text("$whole / $max", color = color, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
        Pips(Modifier.fillMaxWidth())
    }
}

/** A card: drag it up past the line (or flick) to cast; tap to select, then tap the monster. */
@Composable
private fun CastableCard(
    card: CardDef,
    /** The card face's line (shared CardText, heal numbers from balance.heal). */
    summary: String,
    affordable: Boolean,
    lifted: Boolean,
    glowMatch: Boolean,
    comboHint: Boolean,
    onTap: () -> Unit,
    /**
     * Called when a drag ends on a [dropTarget] or went up past the line / was flicked up, with the finger's position in
     * root pixels (Offset.Unspecified from the accessibility action) and whether it went up (`FightDrop`'s draggedUp).
     */
    onCast: (Offset, Boolean) -> Unit,
    onAim: (Float, Float) -> Unit,
    onAimEnd: () -> Unit,
    modifier: Modifier,
    /** Shorter on short screens (PlayerLayout.tight) so the whole hand stays on screen. */
    minHeight: androidx.compose.ui.unit.Dp = 120.dp,
    maxHeight: androidx.compose.ui.unit.Dp = 140.dp,
    /** True when a release at this root position lands on a target (a monster, the opponent): it casts. */
    dropTarget: (Offset) -> Boolean = { false },
    /** Bot mode: how far the bot's finger is dragging this card (root px), null = not. Read only in layout (`offset { }`). */
    botDrag: () -> Offset? = { null },
    /** Bot mode: the bot's finger is on this card (it lifts). Read through a derived flag: it recomposes when it flips. */
    botLift: () -> Boolean = { false },
    /** The card's place, for the bot's finger: read only when the finger needs it. */
    onPlaced: (androidx.compose.ui.layout.LayoutCoordinates) -> Unit = {},
    /** The PvP Arena (1v1): a card for an ally or yourself is tagged SELF. */
    arena: Boolean = false,
    /** The widest the card gets (PlayingCardFace); the Arena's one-column hand passes its share of the row. */
    maxWidth: androidx.compose.ui.unit.Dp = MAX_CARD_WIDTH,
) {
    // The drag gesture below lives as long as the card's slot, so it reads the latest callbacks
    // (the monsters alive now, not when the card was first drawn).
    val currentDropTarget by androidx.compose.runtime.rememberUpdatedState(dropTarget)
    val currentOnCast by androidx.compose.runtime.rememberUpdatedState(onCast)
    val currentOnAim by androidx.compose.runtime.rememberUpdatedState(onAim)
    val currentOnAimEnd by androidx.compose.runtime.rememberUpdatedState(onAimEnd)
    var drag by remember { mutableStateOf(Offset.Zero) }
    // Where the card is, read when a finger moves it (a plain field: layout passes write no state).
    val origin = remember { FrameSlot() }
    var lastPointer by remember { mutableStateOf(Offset.Zero) }
    var lastTime by remember { mutableLongStateOf(0L) }
    var velocityY by remember { mutableStateOf(0f) }
    val castThresholdPx = with(androidx.compose.ui.platform.LocalDensity.current) { 90.dp.toPx() }
    // Read in composition only as "is it being dragged", so a moving card doesn't recompose every frame.
    val dragging by remember { androidx.compose.runtime.derivedStateOf { drag != Offset.Zero } }
    // Bot mode: the finger's drag is read in layout; only "is it dragging / pressing" reaches composition, at most twice a gesture.
    val currentBotDrag = androidx.compose.runtime.rememberUpdatedState(botDrag)
    val currentBotLift = androidx.compose.runtime.rememberUpdatedState(botLift)
    val botDragging by remember { androidx.compose.runtime.derivedStateOf { currentBotDrag.value() != null } }
    val botLifted by remember { androidx.compose.runtime.derivedStateOf { currentBotLift.value() } }
    Box(
        modifier = modifier
            .zIndex(if (dragging || botDragging) 1f else 0f) // the dragged card passes over its neighbours
            .onPlaced(onPlaced)
            .offset { val d = currentBotDrag.value() ?: drag; IntOffset(d.x.roundToInt(), d.y.roundToInt()) }
            .onPlaced { origin.coords = it }
            .pointerInput(card.wireId) {
                var aiming = false
                try {
                detectDragGestures(
                    onDragStart = { lastTime = SystemClock.elapsedRealtime(); velocityY = 0f },
                    onDrag = { change, amount ->
                        change.consume()
                        drag += amount
                        val now = SystemClock.elapsedRealtime()
                        val dt = (now - lastTime).coerceAtLeast(1)
                        velocityY = amount.y / dt * 1000f // px/s
                        lastTime = now
                        lastPointer = (origin.coords?.takeIf { it.isAttached }?.positionInRoot() ?: Offset.Zero) + change.position
                        aiming = true
                        currentOnAim(lastPointer.x, lastPointer.y)
                    },
                    onDragEnd = {
                        // Dropped on a target, or dragged up past the line / flicked up: onCast decides what that does
                        // (it gets whether the card went up, FightDrop's `draggedUp`).
                        val onTarget = currentDropTarget(lastPointer)
                        val flung = drag.y < -castThresholdPx || velocityY < -1500f
                        if (onTarget || flung) currentOnCast(lastPointer, flung)
                        drag = Offset.Zero
                        aiming = false
                        currentOnAimEnd()
                    },
                    onDragCancel = { drag = Offset.Zero; aiming = false; currentOnAimEnd() },
                )
                } finally {
                    // A fold or rotation mid-drag cancels this coroutine without onDragEnd/onDragCancel:
                    // stop the aim stream so the host / opponent doesn't see a stuck aim.
                    if (aiming) currentOnAimEnd()
                }
            }
            .clickable(onClick = onTap)
            .semantics {
                contentDescription = "${card.name}, costs ${card.cost}, ${summary}" +
                    if (affordable) "" else ", not enough power"
                customActions = listOf(CustomAccessibilityAction("Cast") { onCast(Offset.Unspecified, true); true })
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        // The trading card (FightViews.kt): it lifts while picked or dragged.
        // At rest (not picked, pressed or dragged): drawn from its cached layer.
        PlayingCardFace(card, summary, affordable, lifted = lifted || botLifted || dragging, glowMatch = glowMatch, comboHint = comboHint,
            minHeight = minHeight, maxHeight = maxHeight, modifier = Modifier.fillMaxWidth(), arena = arena,
            cached = !(lifted || botLifted || dragging || botDragging), maxWidth = maxWidth)
    }
}

private fun phaseText(status: DittoStatus, table: TableClient.UiState, host: HubPeer?, connected: Boolean): String =
    when (val phase = table.phase) {
        TableClient.Phase.Idle -> if (status.started) "Enter the code on the host screen." else "Starting Ditto…"
        is TableClient.Phase.LookingUp -> "Looking for table ${phase.code}…"
        is TableClient.Phase.Connecting -> if (connected) "Connected, waiting for Welcome…" else "Found the host, connecting…"
        is TableClient.Phase.Connected ->
            if (!connected || host == null) "Reconnecting…"
            else "Connected · ${host.rttMs?.let { "$it ms" } ?: "—"} · ${describeLinks(host.transports)}"
    }

/** Four big buttons: All / Wi-Fi / P2P Wi-Fi / Bluetooth, plus what the selected one means. */
@Composable
private fun TransportPicker(title: String, current: TransportMode, onSelect: (TransportMode) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = Muted, style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TransportMode.entries.forEach { mode ->
                val selected = mode == current
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .background(if (selected) Gold else Panel, RoundedCornerShape(8.dp))
                        .border(1.dp, Gold.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(mode) })
                        .padding(4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(mode.label, color = if (selected) Background else TextColor, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
        Text(current.detail, color = Muted, fontSize = 11.sp)
    }
}

/** The host link: big RTT, link names, live graph of the last 60 pings, message rates. */
@Composable
private fun HostCard(peer: HubPeer, role: String = "Host") {
    Column(
        modifier = Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(8.dp)).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(9.dp).background(if (StreamTopic.CTRL in peer.openTopics) Ok else Warn, CircleShape))
            Text("$role · ${peer.deviceName}", color = TextColor, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1)
            Text(peer.rttMs?.toString() ?: "—", color = Gold, fontFamily = Pixelify, fontWeight = FontWeight.Black, fontSize = 28.sp)
            Text("ms", color = Muted, fontSize = 12.sp)
        }
        Text(describeLinks(peer.transports), color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        RttSparkline(peer.rttHistory, Modifier.fillMaxWidth().height(44.dp))
        Text(
            "median ${peer.rttMedianMs ?: "—"} ms · control ${peer.receivedPerSec[StreamTopic.CTRL] ?: 0}/s · live ${peer.receivedPerSec[StreamTopic.LIVE] ?: 0}/s",
            color = Muted, fontFamily = Pixelify, fontSize = 10.sp,
        )
    }
}

/** Last 60 round trips, auto-scaled with a floor of 100 ms; dashed line at 100 ms. */
@Composable
private fun RttSparkline(values: List<Int>, modifier: Modifier) {
    Canvas(modifier.semantics { contentDescription = "Round trip graph, last ${values.size} seconds" }) {
        val top = maxOf(100, values.maxOrNull() ?: 100).toFloat()
        val guideY = size.height * (1 - 100f / top)
        drawLine(Muted.copy(alpha = 0.35f), Offset(0f, guideY), Offset(size.width, guideY), strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        if (values.size < 2) return@Canvas
        val step = size.width / 59f
        val offset = (60 - values.size) * step
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = offset + i * step
            val y = size.height * (1 - v / top)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, Gold, style = Stroke(width = 2.dp.toPx()))
    }
}

@Composable
private fun EventLog(events: List<String>) {
    Column {
        events.takeLast(6).forEach { Text(it, color = Muted, fontFamily = Pixelify, fontSize = 10.sp, maxLines = 2) }
    }
}

// ---------------- Arena (Phase 5; the look: PvP Arena Stage 1) ----------------

/** The Message card's default accent (Raid's, with nothing urgent to say). */
private val MessageAmber = Color(0xFFE0A13B)

/**
 * The Arena screen. It reads the Arena's UiState through a reader ([state]): the phase picks the screen, and each panel
 * selects what it shows (a duel's ~15 States a second, mostly power, recompose only what changed). The clocks are
 * leaves: the countdown ([ArenaCountdownMessage]) and the match clock ([ArenaMatchClock]) wake on whole seconds.
 * The arena ([ArenaStage]) comes from the match document's seed, or the `--es arenaStage` switch for this launch.
 */
@Composable
private fun ArenaScreen(state: androidx.compose.runtime.State<ArenaClient.UiState>, client: ArenaClient,
                        tableState: androidx.compose.runtime.State<TableClient.UiState>, layout: PlayerLayout,
                        width: androidx.compose.ui.unit.Dp, modifier: Modifier, shelf: @Composable () -> Unit, hasHero: Boolean,
                        /** Why Ditto didn't start (DittoService status), for the lobby's line when the Arena is offline. */
                        dittoError: String? = null,
                        /** The lobby's missing-permissions line and grant button (PlayerScreen's `PermissionProblems`). */
                        permissions: @Composable () -> Unit = {}) {
    val phase by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.phase } }
    val error by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.error } }
    val seed by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.seed } }
    // Both phones read the same seed, so they show the same arena; the switch wins for this launch (never saved).
    val stage = remember(seed) { com.ditto.runeraid.net.ArenaStage.pick(seed, client.stageOverride) }
    // The lobby scrolls when the screen is short (cover screen, phone in landscape).
    val lobbyScroll = androidx.compose.foundation.rememberScrollState()
    Column(modifier.then(if (phase == ArenaClient.Phase.Lobby) Modifier.verticalScroll(lobbyScroll) else Modifier),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (val p = phase) {
            ArenaClient.Phase.Lobby -> { ArenaLobby(state, client, stage, shelf, hasHero, dittoError); permissions() }
            is ArenaClient.Phase.Waiting -> ArenaWaiting(
                com.ditto.runeraid.net.ArenaMessage.lines(com.ditto.runeraid.net.ArenaMessagePhase.WAITING, stage, 0, null, null,
                    matchId = p.matchId), client::leave)
            is ArenaClient.Phase.Connecting -> {
                val name by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.opponent?.name } }
                ArenaWaiting(com.ditto.runeraid.net.ArenaMessage.lines(com.ditto.runeraid.net.ArenaMessagePhase.CONNECTING, stage, 0,
                    name, null), client::leave)
            }
            // One call site for both, so the arena and the opponent stay put when the countdown goes live.
            is ArenaClient.Phase.Countdown, ArenaClient.Phase.Live -> {
                // Text grows with the font scale up to the fight's cap, as in Raid (the Fold5 cover at 1.3 keeps the hand).
                val outer = androidx.compose.ui.platform.LocalDensity.current
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(outer.density, outer.fontScale.coerceAtMost(FIGHT_FONT_SCALE_MAX)),
                ) {
                    // The duel screen's view of the Arena's state, derived here (no hop: the look is unchanged).
                    val duel = remember(state, client) { androidx.compose.runtime.derivedStateOf { client.duelOf(state.value) } }
                    ArenaDuel(duel, client, tableState, layout, width, stage, Modifier.weight(1f))
                }
            }
            is ArenaClient.Phase.Finished -> ArenaFinished(state, p.result, client, layout, stage)
        }
        error?.let { Text(it, color = Warn, fontSize = 12.sp) }
    }
}

/**
 * The Arena's Message card: Raid's frame ([MessageCardShell]) with up to two lines ([com.ditto.runeraid.net.ArenaMessage]),
 * always two rows tall like Raid's; the first line in [firstColor], the second muted. Its text stops growing at
 * [MESSAGE_FONT_SCALE_MAX], as Raid's.
 */
@Composable
private fun ArenaMessageCard(lines: List<String>, accent: Color = MessageAmber, firstColor: Color = TextColor) {
    val outer = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(outer.density, outer.fontScale.coerceAtMost(MESSAGE_FONT_SCALE_MAX)),
    ) {
        val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
        val rows = listOf(com.ditto.runeraid.net.FightMessageLayout.FIRST_LINE.dp * scale, com.ditto.runeraid.net.FightMessageLayout.SECOND_LINE.dp * scale)
        MessageCardShell(accent) {
            rows.forEachIndexed { i, h ->
                Box(Modifier.fillMaxWidth().height(h).padding(horizontal = 4.dp), contentAlignment = Alignment.CenterStart) {
                    lines.getOrNull(i)?.let { MessageLine(it, if (i == 0) firstColor else Muted, bold = i == 0, lines = 1) }
                }
            }
        }
    }
}

/** WAITING / CONNECTING: the Message card and Cancel (marks the match document cancelled). */
@Composable
private fun ArenaWaiting(lines: List<String>, onCancel: () -> Unit) {
    ArenaMessageCard(lines, firstColor = Gold)
    Button(onClick = onCancel) { Text("Cancel") }
}

/**
 * COUNTDOWN in the Message card: "Lava Bridge — 3", whole seconds (at least 1), recomposed once a second. A tournament
 * match ([line] "Starting in {n}", the shared PhoneText): "Lava Bridge" / "Starting in 3" (Swift `ArenaDuelView.message`).
 */
@Composable
private fun ArenaCountdownMessage(stage: com.ditto.runeraid.net.ArenaStage, untilMs: Long, line: String? = null) {
    val secs by rememberWholeSecondsLeft(untilMs)
    val lines = line?.let { listOf(stage.name, it.replace("{n}", maxOf(1, secs).toString())) }
        ?: com.ditto.runeraid.net.ArenaMessage.lines(com.ditto.runeraid.net.ArenaMessagePhase.COUNTDOWN, stage, secs, null, null)
    ArenaMessageCard(lines, accent = Gold, firstColor = Gold)
}

/**
 * Phase 4: this phone's tournament match on the Arena's duel screen ([ArenaDuel], one column, text capped as the
 * Arena's), from [com.ditto.runeraid.net.TourneyMatchClient]. Twin of the Swift `TournamentLobbyView` showing
 * `ArenaDuelView(arena: matchClient)`.
 */
@Composable
private fun TournamentDuel(source: com.ditto.runeraid.net.TourneyMatchClient, tableState: androidx.compose.runtime.State<TableClient.UiState>,
                           layout: PlayerLayout, width: androidx.compose.ui.unit.Dp, modifier: Modifier) {
    val duel = source.duel.collectAsStateWithLifecycle()
    val stageState = remember(duel) { androidx.compose.runtime.derivedStateOf { duel.value.stage ?: com.ditto.runeraid.net.ArenaStage.forSeed(0) } }
    val stage by stageState
    val outer = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(outer.density, outer.fontScale.coerceAtMost(FIGHT_FONT_SCALE_MAX)),
    ) { ArenaDuel(duel, source, tableState, layout, width, stage, modifier) }
}

/**
 * LIVE in the Message card: the newer of the last hit on you and your last cast (today's two feedback lines, now one; by
 * `seq`, [com.ditto.runeraid.net.ArenaFeedback]), then how to cast. A derived selection: a power tick recomposes nothing here.
 */
@Composable
private fun ArenaLiveMessage(state: androidx.compose.runtime.State<com.ditto.runeraid.net.DuelUi>, stage: com.ditto.runeraid.net.ArenaStage, selected: Boolean) {
    // Phase 7: in 2v2 "Drag a card onto Vex & Mara" (the other team's name).
    val name by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.teams?.opponentTeam ?: state.value.opponent?.name } }
    val newest by remember(state) {
        androidx.compose.runtime.derivedStateOf {
            val hit = state.value.lastHitTaken
            com.ditto.runeraid.net.ArenaFeedback.newest(hit, state.value.lastResult)?.let { f ->
                f.text to (if (f === hit) Warn else if (f.good) Gold else Warn)
            }
        }
    }
    val line = newest
    ArenaMessageCard(com.ditto.runeraid.net.ArenaMessage.lines(com.ditto.runeraid.net.ArenaMessagePhase.LIVE, stage, 0, name, line?.first,
        selected = selected), firstColor = line?.second ?: Muted)
}

/**
 * Phase 5, watching: the Message card shows the newest neutral hit line (shared `Watch.hitLine`), "{name} wins!" or the
 * replay line, never how to cast; the stage's name until the first hit. Swift twin: `ArenaDuelView.message` (spectating).
 */
@Composable
private fun ArenaWatchMessage(state: androidx.compose.runtime.State<com.ditto.runeraid.net.DuelUi>, stage: com.ditto.runeraid.net.ArenaStage) {
    val line by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.watchLine to state.value.live } }
    val winner by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.watchWinner } }
    val shown = line.first ?: stage.name
    // TalkBack hears only the winner line (a polite live region), not every hit (final fix wave, M4); the card reads as
    // its one line either way.
    Box(Modifier.clearAndSetSemantics {
        contentDescription = shown
        if (winner) liveRegion = LiveRegionMode.Polite
    }) {
        ArenaMessageCard(listOf(shown), firstColor = if (line.second) TextColor else Gold)
    }
}

/**
 * The duel's "1:23" (to [com.ditto.runeraid.net.DuelUi.liveEndsAtMs]), recomposed once a second; drawn on the arena art, so it has a shadow.
 * The end is read only inside the seconds producer: a tournament match works it out again from every host State, a few
 * ms apart each time, and reading it here recomposed the clock and restarted its effect ten times a second (Task 6b).
 */
@Composable
private fun ArenaMatchClock(state: androidx.compose.runtime.State<com.ditto.runeraid.net.DuelUi>) {
    val s = rememberMatchClockSeconds(state)
        ?: return Text("0:00", color = Gold, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 18.sp, style = OnArtText)
    Text("%d:%02d".format(s / 60, s % 60), color = Gold, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 18.sp, style = OnArtText)
}

/**
 * Text drawn straight on the arena art: a hard dark drop shadow (no blur, pixel style) keeps it readable on any backdrop. A
 * blurred shadow is re-rasterised on every frame the window redraws.
 */
private val OnArtText = androidx.compose.ui.text.TextStyle(fontFeatureSettings = NO_LIGATURES,
    shadow = androidx.compose.ui.graphics.Shadow(Color.Black, Offset(0f, 3f), 0f))

@Composable
private fun ArenaFinished(state: androidx.compose.runtime.State<ArenaClient.UiState>, r: com.ditto.runeraid.rules.ArenaResult,
                          client: ArenaClient, layout: PlayerLayout, stage: com.ditto.runeraid.net.ArenaStage) {
    val arena = state.value
    val me = arena.me; val o = arena.opponent
    val detail = if (me != null && o != null) "You ${NumberText.grouped(me.hp)}/${NumberText.grouped(me.maxHp)} HP · ${o.name} ${NumberText.grouped(o.hp)}/${NumberText.grouped(o.maxHp)} HP" else null
    val (phase, color) = when (r) {
        com.ditto.runeraid.rules.ArenaResult.WIN -> com.ditto.runeraid.net.ArenaMessagePhase.WON to Gold
        com.ditto.runeraid.rules.ArenaResult.LOSE -> com.ditto.runeraid.net.ArenaMessagePhase.LOST to Warn
        else -> com.ditto.runeraid.net.ArenaMessagePhase.DRAW to TextColor
    }
    Column(Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(top = if (layout.tight) 4.dp else 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ArenaMessageCard(com.ditto.runeraid.net.ArenaMessage.lines(phase, stage, 0, o?.name, null, detail = detail),
            accent = if (color == TextColor) MessageAmber else color, firstColor = color)
        arena.claim?.let { ClaimCodeCard(it, layout.tight) }
        Button(onClick = client::leave) { Text("Back to the lobby") }
    }
}

@Composable
private fun ArenaLobby(state: androidx.compose.runtime.State<ArenaClient.UiState>, client: ArenaClient, stage: com.ditto.runeraid.net.ArenaStage,
                       shelf: @Composable () -> Unit, hasHero: Boolean, dittoError: String?) {
    val openMatches by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.openMatches } }
    val online by client.online.collectAsState()
    val dittoFailed by client.dittoFailedState.collectAsState()
    shelf()
    PixelButton("CREATE A 1V1 MATCH", Modifier.fillMaxWidth(), enabled = hasHero && online, onClick = client::create)
    // 2v2 isn't built yet: the button is shown and does nothing.
    PixelButton("CREATE A 2V2 MATCH", Modifier.fillMaxWidth().semantics { stateDescription = "Not available yet" }, onClick = {})
    // Ditto didn't start (the app never attached the Arena): CREATE would do nothing, so say why. Swift twin: ArenaView.lobby.
    // Always a reason once Ditto's start failed: its error text, or the generic line when there is none.
    if (!online && (dittoFailed || dittoError != null)) Text(com.ditto.runeraid.net.ArenaOffline.line(dittoError), color = Warn, fontSize = 12.sp)
    // "OPEN MATCHES NEARBY", and "None yet…" while there is none, in the Message card.
    ArenaMessageCard(com.ditto.runeraid.net.ArenaMessage.lines(com.ditto.runeraid.net.ArenaMessagePhase.LOBBY, stage, 0, null, null,
        openCount = openMatches.size), firstColor = Gold)
    openMatches.forEach { m ->
        // A match with a different rules (balance) version is greyed out and can't be joined (ArenaRules.joinable).
        Row(
            Modifier.fillMaxWidth().alpha(if (m.joinable) 1f else 0.5f).background(Panel, RoundedCornerShape(10.dp))
                .clickable(enabled = m.joinable, onClickLabel = "Join") { client.join(m) }.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PortraitDot(m.creatorPortrait, 36)
            Column(Modifier.weight(1f)) {
                Text(m.creatorName, color = TextColor, fontWeight = FontWeight.Bold)
                Text("${m.creatorClass.replaceFirstChar { it.uppercase() }} · match ${m.matchId}", color = Muted, fontSize = 12.sp)
            }
            if (m.joinable) Text("Join", color = Gold, fontWeight = FontWeight.Bold)
            else Text("needs update", color = Muted, fontWeight = FontWeight.Bold)
        }
    }
}

/** A round portrait; falls back to a colored initial if the image isn't installed. */
@Composable
private fun PortraitDot(id: Int, sizeDp: Int) {
    val image = remember(id) { Portraits.image(id) }
    Box(
        Modifier.size(sizeDp.dp).clip(CircleShape).background(portraitColor(id), CircleShape)
            .border(maxOf(1, sizeDp / 30).dp, portraitColor(id).copy(alpha = 0.8f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            androidx.compose.foundation.Image(
                bitmap = image, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                // Large sizes keep hard pixels; small chips are smoothed so faces stay readable.
                filterQuality = if (sizeDp >= 120) androidx.compose.ui.graphics.FilterQuality.None else androidx.compose.ui.graphics.FilterQuality.Medium,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(Portraits.name(id).take(1), color = Background, fontWeight = FontWeight.Black, fontSize = (sizeDp / 2).sp)
        }
    }
}

/** What the opponent card shows: the opponent without their aim (incomingCard / incomingAtMs change with every aim message). */
private data class OpponentLook(val name: String, val classId: String, val portraitId: Int, val hp: Int, val maxHp: Int,
                                val glow: Element?, val knockedOut: Boolean, val shielded: Boolean,
                                /** Phase 7 (2v2): one more status word after the class ("GUARDED", shared text); null in 1v1. */
                                val tag: String? = null)

/**
 * The opponent, standing in the arena: portrait (ringed in their glowing weakness), name, class, SHIELDED and their
 * weakness in a card, their HP **below** the card, and an INCOMING! badge across its top edge while their aimed card is fresh
 * ([ArenaClient.incomingWarning]: 500 ms after their last aim). It selects only what it shows, so an aim message
 * recomposes nothing but the INCOMING! producer's key. [compact]: a short backdrop (a smaller portrait and padding). The
 * card keeps one height for the whole match ([OpponentCardFace]).
 */
@Composable
private fun OpponentCard(state: androidx.compose.runtime.State<com.ditto.runeraid.net.DuelUi>, client: com.ditto.runeraid.net.DuelSource, armed: Boolean,
                         compact: Boolean, modifier: Modifier = Modifier,
                         /** A wide one column (ArenaDuelLayout.large): a bigger portrait and text. */
                         large: Boolean = false,
                         /** Which opponent: 0 is [com.ditto.runeraid.net.DuelUi.opponent] (a real 1v1's only one), then `otherOpponents`. */
                         index: Int = 0,
                         /** False while watching (phase 5): a read-only card, no tap and no button role. */
                         tappable: Boolean = true, onTap: () -> Unit) {
    val o by remember(state, index) {
        androidx.compose.runtime.derivedStateOf {
            val a = state.value
            (if (index == 0) a.opponent else a.otherOpponents.getOrNull(index - 1))
                ?.let { OpponentLook(it.name, it.classId, it.portraitId, it.hp, it.maxHp, it.glow, it.knockedOut, it.shielded) }
        }
    }
    val incomingCard by remember(state, index) { androidx.compose.runtime.derivedStateOf { if (index == 0) state.value.opponent?.incomingCard ?: 0 else 0 } }
    // INCOMING! from the opponent's aim: re-read when the aimed card changes; while they keep aiming (each aim moves
    // incomingAtMs, read here at event time, not in composition) it re-arms until the warning goes stale.
    val incoming by androidx.compose.runtime.produceState(if (index == 0) client.incomingWarning() else null, incomingCard) {
        if (index != 0) return@produceState
        value = client.incomingWarning()
        while (value != null) {
            val at = state.value.opponent?.incomingAtMs ?: break
            delay((at + 501 - SystemClock.elapsedRealtime()).coerceAtLeast(1))
            value = client.incomingWarning()
        }
    }
    val ring = if (armed) Gold else incoming?.let { it.element?.color() ?: Gold }
    OpponentCardFace(o, incoming, ring, compact, large,
        if (tappable) modifier.clickable(onClickLabel = "Cast the selected card", onClick = onTap) else modifier)
}

/**
 * Phase 7 (2v2): an opponent of a 2v2 match as a drop target: INCOMING! while it aims at me, the drop [ring] while a card is
 * dragged, dimmed while knocked out, "GUARDED" while its partner guards it, the aim indicator ([badges]: who aims at it),
 * and TalkBack's "Cast {card} on {name}" [actions]. Swift twin: `ArenaDuelView.teamOpponentCard`.
 */
@Composable
private fun TeamOpponentCard(state: androidx.compose.runtime.State<com.ditto.runeraid.net.DuelUi>, client: com.ditto.runeraid.net.DuelSource,
                             o: com.ditto.runeraid.net.DuelHero, t: com.ditto.runeraid.net.DuelTeams, ring: Color?,
                             badges: List<DuelAimBadge>, actions: List<Pair<String, () -> Unit>>, compact: Boolean, large: Boolean,
                             modifier: Modifier) {
    val look = OpponentLook(o.name, o.classId, o.portraitId, o.hp, o.maxHp, if (o.glowing) o.weakness else null, o.knockedOut, o.shielded,
        tag = if (o.guarded) com.ditto.runeraid.tournament.TeamDuel.text.guarded else null)
    val me = t.party.firstOrNull { it.isMe }?.slot
    val aimsAtMe = me != null && t.aims.any { it.caster == o.slot && it.target == me }
    // Selected (fix round 1): reading the State here would recompose this card at the State's rate.
    val incomingCard by remember(state, aimsAtMe) {
        androidx.compose.runtime.derivedStateOf { if (aimsAtMe) state.value.opponent?.incomingCard ?: 0 else 0 }
    }
    // INCOMING! as the 1v1 card's: re-read when the aimed card changes, re-armed until the warning goes stale.
    val incoming by androidx.compose.runtime.produceState(if (aimsAtMe) client.incomingWarning() else null, incomingCard, aimsAtMe) {
        if (!aimsAtMe) { value = null; return@produceState }
        value = client.incomingWarning()
        while (value != null) {
            val at = state.value.opponent?.incomingAtMs ?: break
            delay((at + 501 - SystemClock.elapsedRealtime()).coerceAtLeast(1))
            value = client.incomingWarning()
        }
    }
    Box(modifier.then(if (o.knockedOut) Modifier.graphicsLayer { alpha = 0.55f; compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha } else Modifier)
        .semantics(mergeDescendants = true) {
            if (actions.isNotEmpty()) customActions = actions.map { (label, run) -> CustomAccessibilityAction(label) { run(); true } }
        }) {
        OpponentCardFace(look, incoming, ring ?: incoming?.let { it.element?.color() ?: Gold }, compact, large)
        DuelAimBadges(badges, Modifier.align(Alignment.TopEnd).padding(top = IncomingBadgeReserve + 4.dp, end = 6.dp))
    }
}

/**
 * One of the opponent card's status lines (class · SHIELDED, WEAK: … ×3): one line that shrinks to fit a narrow card (a 2v2
 * opponent on a 390 dp phone) instead of cutting the word off. Its height is always the full-size line's (an invisible
 * line holds it), so a shrunk line never changes the card's height. Swift twin: `OpponentCardFace.statusLine`.
 */
@Composable
private fun OpponentStatusLine(text: String, color: Color, large: Boolean, bold: Boolean = false) {
    val size = if (large) 15.sp else 12.sp
    val weight = if (bold) FontWeight.Bold else null
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        Text("Ag", fontSize = size, fontWeight = weight, maxLines = 1, color = Color.Transparent,
            modifier = Modifier.clearAndSetSemantics { })
        Text(text, color = color, fontSize = size, fontWeight = weight, maxLines = 1,
            autoSize = if (large) OpponentLineLargeAutoSize else OpponentLineAutoSize)
    }
}

// WordSafeAutoSize, not StepBased: with maxLines = 1 StepBased took the full size and dropped the wrapped words
// ("Warrior ·", "no weakness" on the Fold5 cover, 2026-11-23).
private val OpponentLineAutoSize = CachedTextAutoSize(WordSafeAutoSize(min = 5.sp, max = 12.sp, step = 0.5.sp))
private val OpponentLineLargeAutoSize = CachedTextAutoSize(WordSafeAutoSize(min = 7.5.sp, max = 15.sp, step = 0.5.sp))

/** Room kept above the opponent card for the INCOMING! badge's upper half (the badge straddles the card's top edge). */
private val IncomingBadgeReserve = 10.dp

/**
 * The opponent card itself, without state: one constant height for the whole match (user, 2026-11-22: "the enemy card
 * is growing and shrinking - it should be static in height"). Nothing here changes the layout when the opponent aims or
 * their status changes: INCOMING! is a badge drawn over the card's top edge (placed, not measured into the column), the
 * portrait's weakness ring sits in a box that is always the ring's size, every status line is always one line, and the
 * ring's border is drawn only (a border never moves the content). [OpponentCardHeightPreview] shows the four states.
 */
@Composable
private fun OpponentCardFace(opponent: OpponentLook?, incoming: CardDef?, ring: Color?, compact: Boolean, large: Boolean,
                             modifier: Modifier = Modifier) {
    // A small cached layer: the card changes only with the opponent's HP, weakness, aim or your pick (a few times a second
    // at most), so the window's redraws replay one image instead of its dozen drawings (fix round 1).
    Column(modifier.then(OffscreenLayer).padding(top = IncomingBadgeReserve),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 5.dp)) {
        Box(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().background(Panel.copy(alpha = 0.88f), RoundedCornerShape(12.dp))
                    .border(if (ring != null) 3.dp else 1.dp, ring ?: Muted.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                    .padding(if (compact) 8.dp else if (large) 16.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
            ) {
                val portrait = if (compact) 40 else if (large) 96 else 64
                // Always the ring's size, so the ring appearing never grows the row.
                Box(Modifier.size((portrait + 12).dp), contentAlignment = Alignment.Center) {
                    opponent?.glow?.let { Box(Modifier.matchParentSize().border(5.dp, it.color(), CircleShape)) }
                    PortraitDot(opponent?.portraitId ?: 1, portrait)
                }
                Column(Modifier.weight(1f)) {
                    Text(opponent?.name ?: "Opponent", color = TextColor, fontWeight = FontWeight.Bold, fontSize = if (compact) 14.sp else if (large) 22.sp else 16.sp, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    OpponentStatusLine((opponent?.classId ?: "").replaceFirstChar { it.uppercase() } + (if (opponent?.shielded == true) " · SHIELDED" else "") +
                        (opponent?.tag?.let { " · $it" } ?: ""),
                        if (opponent?.shielded == true || opponent?.tag != null) Gold else Muted, large)
                    val glow = opponent?.glow
                    if (glow != null) OpponentStatusLine("WEAK: ${glow.label().uppercase()} ×3", glow.color(), large, bold = true)
                    else OpponentStatusLine(if (opponent?.knockedOut == true) "KNOCKED OUT" else "no weakness showing", Muted, large)
                }
            }
            // INCOMING! across the card's top edge: centred, half above the edge (in the reserve), never measured into
            // the column, so it appears and goes without moving anything.
            incoming?.let { card ->
                val density = androidx.compose.ui.platform.LocalDensity.current
                val reserve = with(density) { IncomingBadgeReserve.roundToPx() }
                // The badge doesn't grow with the font scale, so it always fits in the reserve plus the card's top padding
                // and stays clear of the name line (it overlapped the name in a compact card at font 1.3, review round 4):
                // at most 13 + 2 dp tall compact (5 dp into the card, padding 8) and 15 + 2 dp otherwise (padding ≥ 12).
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 1f),
                ) {
                    Text("INCOMING! ${card.name}" + (card.element?.let { " (${it.label()})" } ?: ""), color = Background, fontWeight = FontWeight.Black,
                        fontSize = if (compact) 11.sp else 13.sp, lineHeight = if (compact) 13.sp else 15.sp,
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.TopCenter)
                            .layout { measurable, constraints ->
                                val p = measurable.measure(constraints)
                                // Reported as zero height (the Box keeps the card's size); its top at the reserve's top.
                                layout(p.width, 0) { p.place(0, -reserve) }
                            }
                            .background(card.element?.color() ?: Gold, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 1.dp))
                }
            }
        }
        // Their HP, below the card (the design: health under the cards), on a dark strip so it reads on any art.
        Box(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp)) {
            HpBar(opponent?.hp ?: 0, opponent?.maxHp ?: 1, Color(0xFFD94040))
        }
    }
}

/**
 * The opponent card's four states side by side (idle, INCOMING!, armed, knocked out with a weakness ring): every one must
 * be the same height (fix round 4). Rendered with `android preview render`.
 */
@androidx.compose.ui.tooling.preview.Preview(name = "Opponent card · constant height", widthDp = 1280, heightDp = 260)
@Composable
private fun OpponentCardHeightPreview() {
    val look = OpponentLook("Mira", "mage", 3, 180, 300, glow = null, knockedOut = false, shielded = false)
    val bolt = com.ditto.runeraid.rules.Balance.default.cards.first { it.element != null }
    Row(Modifier.fillMaxSize().background(Color.Black).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top) {
        OpponentCardFace(look, null, null, compact = false, large = false, modifier = Modifier.weight(1f))
        OpponentCardFace(look, bolt, bolt.element?.color() ?: Gold, compact = false, large = false, modifier = Modifier.weight(1f))
        OpponentCardFace(look.copy(shielded = true), null, Gold, compact = false, large = false, modifier = Modifier.weight(1f))
        OpponentCardFace(look.copy(hp = 0, knockedOut = true, glow = Element.POISON), null, null, compact = false, large = false, modifier = Modifier.weight(1f))
    }
}

/**
 * INCOMING! on a compact card (the Fold5 cover's short backdrop) at the fight's largest font scale, next to the same card
 * idle: the badge must stay clear of the name line (review round 4) and the card keep its height.
 */
@androidx.compose.ui.tooling.preview.Preview(name = "Opponent card · compact INCOMING! · font 1.3", widthDp = 700, heightDp = 160, fontScale = 1.3f)
@Composable
private fun OpponentCardCompactIncomingPreview() {
    val look = OpponentLook("Mirabella", "mage", 3, 180, 300, glow = Element.POISON, knockedOut = false, shielded = true)
    val bolt = com.ditto.runeraid.rules.Balance.default.cards.first { it.element != null }
    Row(Modifier.fillMaxSize().background(Color.Black).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top) {
        OpponentCardFace(look, bolt, bolt.element?.color() ?: Gold, compact = true, large = false, modifier = Modifier.weight(1f))
        OpponentCardFace(look, null, null, compact = true, large = false, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun HpBar(hp: Int, maxHp: Int, color: Color) {
    Column(Modifier.semantics { contentDescription = "${NumberText.grouped(hp)} of ${NumberText.grouped(maxHp)} HP" }) {
        Box(Modifier.fillMaxWidth().height(10.dp).background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(3.dp))) {
            Box(Modifier.fillMaxWidth(hp.coerceAtLeast(0) / maxOf(1, maxHp).toFloat()).fillMaxHeight().background(color, RoundedCornerShape(3.dp)))
        }
        Text("${NumberText.grouped(hp)} / ${NumberText.grouped(maxHp)} HP", color = TextColor, fontSize = 10.sp, fontFamily = Pixelify, modifier = Modifier.align(Alignment.End))
    }
}

/** One card in the duel's hand: what it shows besides the card itself. */
private data class ArenaCardInputs(val id: Int, val card: CardDef, val affordable: Boolean, val glowMatch: Boolean)

/** Your side of the duel without the power (that changes every tick; the gauge reads it in its draw) or the hand. */
private data class ArenaMeLook(val hp: Int, val maxHp: Int, val chips: List<Pair<String, Color>>)

/**
 * The duel (and its countdown), the design's order top to bottom (PvP Arena Stage 1, option B): the Message card, the
 * arena backdrop with the opponent in it, the action bar (0 dp in Stage 1), your hand, and your party with the big power
 * gauge, heights from [com.ditto.runeraid.net.ArenaLayout.split]. Wide (unfolded foldable, landscape): the same column on
 * the left and the party area as the right column. Twin of `ArenaView.duel` in RRNet. Each panel selects its own inputs
 * from [state]; the gauge reads the power only where it draws.
 */
@Composable
private fun ArenaDuel(state: androidx.compose.runtime.State<com.ditto.runeraid.net.DuelUi>, client: com.ditto.runeraid.net.DuelSource,
                      tableState: androidx.compose.runtime.State<TableClient.UiState>, layout: PlayerLayout,
                      width: androidx.compose.ui.unit.Dp, stage: com.ditto.runeraid.net.ArenaStage, modifier: Modifier) {
    var selected by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Int?>(null) }
    // The opponent card on screen (its coordinates from onPlaced, read as root px when a card is dropped).
    val opponentFrame = remember { FrameSlot() }
    val countdownUntil by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.countdownUntilMs } }
    val countdownLine by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.countdownLine } }
    val live by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.live } }
    // How many opponents and party cards (1 and 1 in a real 1v1; the 2v2 mock and a 2v2 match have 2 and 2).
    val opponents by remember(state) { androidx.compose.runtime.derivedStateOf { 1 + state.value.otherOpponents.size } }
    val partySize by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.teams?.party?.size ?: (1 + state.value.teammates.size) } }
    // Phase 5: a watched tournament match is read-only (no hand, drag, tap or aim; DuelUi.spectating). Always false in the Arena.
    val spectating by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.spectating } }
    // Phase 7 (Task 6): a 2v2 tournament match (fighting or watching); null in 1v1, whose screen is unchanged.
    val teams by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.teams } }
    // Phase 7: every hero card's place by slot (drops), the hero under the dragged card, and the card being dragged.
    val heroFrames = remember { FrameMap() }
    var hovered by remember { mutableStateOf<Int?>(null) }
    var draggingCard by remember { mutableStateOf<Int?>(null) }
    // Fix round 1: the hand and whether casts count, selected once (not the power, which changes with every State), so the
    // TalkBack actions below are built without reading the State in composition.
    val hand by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.me?.hand.orEmpty() } }

    /** The hero whose card is under [p] (root px), 2v2 only. */
    fun heroAt(p: Offset): Int? {
        if (!p.isSpecified) return null
        val t = state.value.teams ?: return null
        return t.all.map { it.slot }.firstOrNull { heroFrames[it]?.contains(p) == true }
    }

    /**
     * While a card is dragged (2v2): every hero it may land on in gold, the one under the finger brighter, or in the warning
     * colour when it may not land there (a drop there says "not now").
     */
    fun dropRing(slot: Int): Color? {
        val id = draggingCard ?: return null
        val ok = client.canTarget(id, slot)
        return if (hovered == slot) (if (ok) Gold else Warn) else if (ok) Gold.copy(alpha = 0.55f) else null
    }

    /**
     * TalkBack's "Cast {card} on {name}" on a hero's card: one per card in my hand that may be cast there. Built from the hand
     * and the targets only (fix round 1: no State read in composition, so the power ticking recomposes nothing); a card I
     * can't pay for yet answers "not enough power", as a tap does.
     */
    fun castActions(hero: com.ditto.runeraid.net.DuelHero): List<Pair<String, () -> Unit>> {
        if (spectating || !live) return emptyList()
        return hand.mapNotNull { id ->
            val card = client.balance.cardByWireId(id) ?: return@mapNotNull null
            if (!client.canTarget(id, hero.slot)) null
            else com.ditto.runeraid.tournament.TeamDuel.castOn(card.name, hero.name) to { client.castAt(id, hero.slot) }
        }
    }

    /** Every aim at the hero in [slot]: the caster's portrait in the card's element colour (the aim indicator). */
    fun aimsAt(slot: Int, t: com.ditto.runeraid.net.DuelTeams): List<DuelAimBadge> = t.aims.filter { it.target == slot }.mapNotNull { aim ->
        val caster = t.hero(aim.caster) ?: return@mapNotNull null
        DuelAimBadge(aim.caster, caster.portraitId, client.balance.cardByWireId(aim.card)?.element?.color() ?: Gold, aim.progress)
    }

    @Composable
    fun Message() {
        val until = countdownUntil
        // A tournament match: "Lava Bridge" / "Starting in 3" (countdownLine); the Arena: "Lava Bridge — 3".
        if (until != null) ArenaCountdownMessage(stage, until, countdownLine)
        // Watching: the newest neutral hit line, the winner, or the replay line (never how to cast). Swift `ArenaDuelView`.
        else if (spectating) ArenaWatchMessage(state, stage)
        else ArenaLiveMessage(state, stage, selected != null)
    }

    // The arena: its name and the match clock along the top, the opponent standing at the bottom. [compact]: a short
    // backdrop (from the split), a smaller opponent card.
    @Composable
    fun Backdrop(modifier: Modifier, compact: Boolean, large: Boolean, columnWidth: Int) {
        ArenaStageBackdrop(stage, modifier) {
            Box(Modifier.fillMaxSize()) {
                Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(stage.name.uppercase(), color = TextColor, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                        maxLines = 1, style = OnArtText, modifier = Modifier.weight(1f))
                    if (live) ArenaMatchClock(state)
                }
                val castSelected = {
                    selected?.let(client::cast)
                    selected = null
                }
                val t = teams
                if (t != null) {
                    // Phase 7: the other team side by side, its name over them; each card a drop target.
                    val narrow = columnWidth < 560
                    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = if (compact) 6.dp else 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(t.opponentTeam, color = TextColor, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1,
                            style = OnArtText, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.Bottom) {
                            t.opponents.forEach { o ->
                                TeamOpponentCard(state, client, o, t, ring = dropRing(o.slot), badges = aimsAt(o.slot, t),
                                    actions = castActions(o), compact = compact || narrow, large = large && !narrow,
                                    modifier = Modifier.weight(1f, fill = false).widthIn(max = if (large) 420.dp else 360.dp)
                                        .onPlaced { heroFrames.place(o.slot, it) })
                            }
                        }
                    }
                } else if (opponents <= 1) {
                    OpponentCard(state, client, armed = selected != null, compact = compact, large = large, tappable = !spectating,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = if (compact) 6.dp else 12.dp)
                            .widthIn(max = if (large) 520.dp else 360.dp).onPlaced { opponentFrame.coords = it }, onTap = castSelected)
                } else {
                    // More than one opponent (the 2v2 mock): side by side, each with its HP below; a narrow column uses
                    // the compact card so both fit. Every card keeps its one height.
                    val narrow = columnWidth < 560
                    Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = if (compact) 6.dp else 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.Bottom) {
                        repeat(opponents) { i ->
                            OpponentCard(state, client, armed = selected != null, compact = compact || narrow, large = large && !narrow, index = i,
                                modifier = Modifier.weight(1f, fill = false).widthIn(max = if (large) 420.dp else 360.dp)
                                    .then(if (i == 0) Modifier.onPlaced { opponentFrame.coords = it } else Modifier), onTap = castSelected)
                        }
                    }
                }
            }
        }
    }

    // Your party: 1v1 is you alone (2v2 would add the teammate above, ArenaPartyArea).
    @Composable
    fun Party(modifier: Modifier, large: Boolean) {
        val me by remember(state) {
            androidx.compose.runtime.derivedStateOf {
                state.value.me?.let { m ->
                    ArenaMeLook(m.hp, m.maxHp, listOfNotNull(
                        if (m.glowing) "WEAK: ${m.weakness.label().uppercase()}" to m.weakness.color() else null,
                        if (m.shielded) "SHIELD UP" to Gold else null, if (m.reflecting) "TAUNT: reflecting" to Gold else null,
                        if (m.poisoned) "POISONED" to Warn else null, if (m.marked) "MARKED" to Warn else null))
                }
            }
        }
        val hero by remember(tableState) { androidx.compose.runtime.derivedStateOf { tableState.value.portraitId to tableState.value.classId } }
        // Task 6b round 2: a host-run match refills my gauge between its States (DuelSource.powerMilliAt, the host's next
        // State corrects it), on the fight clock (one frame-aligned write every 50 ms) read only where the pips draw, so the
        // fill is smooth as the Arena's and Raid's, and the frames stay under the GPU's idle timer. Smooth at every effects
        // level, as the Arena's gauge (its ruling: stepping it made lone cold frames). The Arena's own hero already updates
        // ~15 times a second, so it runs no clock.
        val clock = if (live && !spectating && client.refillsPowerLocally) rememberFightClock() else null
        val power = remember(state, clock) {
            {
                val shown = state.value.me?.powerMilli ?: 0
                (clock?.let { client.powerMilliAt(it.value) } ?: shown) / 1000.0
            }
        }
        // The hero's name follows a rename mid-match (CharacterRoster → ArenaClient.playerNameState; a tournament: the seat's).
        val name = client.playerNameState.collectAsState().value.orEmpty()
        // Teammates (2v2; only the mock today) above you, each power read where its gauge draws.
        val team by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.teammates.map { it.copy(powerMilli = 0) } } }
        // Watching: side A's hero, not this phone's (no "(you)", no power gauge).
        val look by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.partyLook } }
        val t = teams
        if (t != null) {
            // Phase 7: the party column of a 2v2 match, partner then me (watching: side A, no "(you)" and no gauge). My
            // partner's power isn't on the wire: no gauge on its card.
            val members = t.party.map { h ->
                ArenaPartyMember(h.name, h.portraitId, h.classId, h.hp, h.maxHp,
                    power, client.balance.power.max, isMe = h.isMe,
                    chips = listOfNotNull(
                        if (h.knockedOut) com.ditto.runeraid.tournament.TeamDuel.text.knockedOut to Warn else null,
                        if (h.glowing) "WEAK: ${h.weakness.label().uppercase()}" to h.weakness.color() else null,
                        if (h.shielded) "SHIELD UP" to Gold else null, if (h.reflecting) "TAUNT: reflecting" to Gold else null,
                        if (h.poisoned) "POISONED" to Warn else null, if (h.marked) "MARKED" to Warn else null,
                        if (h.guarded) com.ditto.runeraid.tournament.TeamDuel.text.guarded to Gold else null),
                    watched = spectating, slot = h.slot, ring = dropRing(h.slot), showsPower = h.hasPower,
                    dimmed = h.knockedOut, actions = castActions(h), aimedBy = aimsAt(h.slot, t))
            }
            ArenaPartyArea(stage, members, modifier, client.balance, large, onPlaced = { slot, c -> heroFrames.place(slot, c) },
                caption = t.partyTeam)
            return
        }
        val members = me?.let { m ->
            val (portraitId, classId) = hero
            val watched = look
            team.mapIndexed { i, t ->
                ArenaPartyMember(t.name, t.portraitId, t.classId, t.hp, t.maxHp,
                    { (state.value.teammates.getOrNull(i)?.powerMilli ?: 0) / 1000.0 }, client.balance.power.max, isMe = false)
            } + ArenaPartyMember(watched?.name ?: name, watched?.portraitId ?: portraitId, watched?.classId ?: classId, m.hp, m.maxHp, power,
                client.balance.power.max, isMe = true, chips = m.chips, watched = watched != null)
        } ?: emptyList()
        ArenaPartyArea(stage, members, modifier, client.balance, large)
    }

    // The hand, a row of 4 (the hint is in the Message card). Before the duel (the countdown) the row is empty.
    @Composable
    fun Hand(modifier: Modifier, cardMaxWidth: androidx.compose.ui.unit.Dp, cardMaxHeight: androidx.compose.ui.unit.Dp,
             /**
              * A tablet's full-width column: hold each card to [cardMaxWidth] (the card face fills its slot, so without
              * this a wide row would stretch the cards). Off at or under MAX_COLUMN_DP, where the cards keep today's width.
              */
             capWidth: Boolean = false) {
        // The hand, and per card only whether it's affordable and glowing: a power tick that crosses no card's cost
        // recomposes nothing here.
        val cards by remember(state) {
            androidx.compose.runtime.derivedStateOf {
                val a = state.value
                val me = a.me ?: return@derivedStateOf null
                val power = me.powerMilli / 1000.0
                me.hand.mapNotNull { id -> client.balance.cardByWireId(id)?.let { card ->
                    ArenaCardInputs(id, card, affordable = card.cost <= power + 0.001,
                        glowMatch = card.element != null && a.opponent?.glow == card.element)
                } }
            }
        }
        // Watching: the row says who is watched ("Watching: Vex against Mara"), and there is no hand.
        if (spectating) {
            val row by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.watchRow.orEmpty() } }
            Box(modifier.fillMaxWidth().padding(horizontal = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, contentAlignment = Alignment.Center) {
                Text(row, color = TextColor, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 2,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            return
        }
        // The same trading cards as the Raid (PlayingCardFace), centred when they hit their widest; 6 + 6 dp around the
        // row (ArenaLayout.HAND_DP counts them).
        Row(modifier.fillMaxWidth().zIndex(1f).padding(top = 6.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            cards?.forEach { (id, card, affordable, glowMatch) ->
                CastableCard(
                    card = card, summary = CardText.summary(card, client.balance.heal),
                    affordable = affordable, lifted = selected == id,
                    glowMatch = glowMatch, comboHint = false,
                    minHeight = minOf(layout.cardMinHeight, cardMaxHeight), maxHeight = cardMaxHeight,
                    // Phase 7, 2v2: a tap casts where `defaultTarget` says (Decision 9); 1v1 picks the card.
                    onTap = { if (state.value.teams != null) client.cast(card.wireId) else selected = if (selected == id) null else id },
                    arena = true, maxWidth = cardMaxWidth,
                    dropTarget = { p -> if (state.value.teams != null) heroAt(p) != null else opponentFrame.rect()?.contains(p) == true },
                    onCast = { p, flung ->
                        if (state.value.teams == null) client.cast(card.wireId)
                        else {
                            // 2v2: dropped on a hero, cast there (one it may not land on says "not now"); flung up onto no
                            // hero (or TalkBack's Cast), where a tap would go.
                            val slot = heroAt(p)
                            if (slot != null) client.castAt(card.wireId, slot) else if (flung) client.cast(card.wireId)
                        }
                    },
                    onAim = { x, y ->
                        if (state.value.teams == null) client.aim(card.wireId, 1f)
                        else {
                            // 2v2: the aim follows the hero under the finger.
                            val over = heroAt(Offset(x, y))
                            if (hovered != over) hovered = over
                            if (draggingCard != card.wireId) draggingCard = card.wireId
                            client.aimAt(card.wireId, over, if (over != null) 1f else 0.5f)
                        }
                    },
                    onAimEnd = { hovered = null; draggingCard = null; client.endAim() },
                    modifier = Modifier.weight(1f, fill = false).then(if (capWidth) Modifier.widthIn(max = cardMaxWidth) else Modifier),
                )
            }
        }
    }

    // The duel's size from its last layout (not a BoxWithConstraints: a subcomposition per panel; the size changes only
    // with the window), then the sizes from ArenaDuelLayout (unit tested). Arena is always one column (user, 2026-11-22),
    // centred at most MAX_COLUMN_DP wide; a wide column grows the cards, a short one (landscape) shrinks the arena first.
    var sizePx by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    // The Message card's text stops at MESSAGE_FONT_SCALE_MAX (ArenaMessageCard), so its height does too.
    val messageScale = density.fontScale.coerceAtMost(MESSAGE_FONT_SCALE_MAX)
    val gap = com.ditto.runeraid.net.ArenaDuelLayout.GAP_DP.dp
    // A tablet (smallest width ≥ TABLET_SW_DP, both orientations) fills the width; phones and the Fold5 keep the centred cap.
    val tablet = androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp >= com.ditto.runeraid.net.ArenaDuelLayout.TABLET_SW_DP
    val duel = remember(sizePx, density, layout.tight, partySize, tablet) {
        if (sizePx == androidx.compose.ui.unit.IntSize.Zero) null
        else with(density) {
            com.ditto.runeraid.net.ArenaDuelLayout.of(sizePx.width.toDp().value.toInt(), sizePx.height.toDp().value.toInt(),
                messageScale, density.fontScale, layout.tight, partySize, fillWidth = tablet)
        }
    }
    Box(modifier.fillMaxWidth().onSizeChanged { sizePx = it }, contentAlignment = Alignment.TopCenter) {
        val d = duel ?: return@Box
        val split = d.split
        val compact = split.backdrop < 210
        val bigOpponent = d.large && split.backdrop >= 240
        // The hand, the party and the Message card at their sizes; the arena takes the rest (weight).
        Column(Modifier.width(d.columnWidth.dp).fillMaxHeight()) {
            Message()
            Spacer(Modifier.height(gap))
            Backdrop(Modifier.fillMaxWidth().weight(1f), compact = compact, large = bigOpponent, columnWidth = d.columnWidth)
            Spacer(Modifier.height(gap))
            Spacer(Modifier.height(split.actions.dp)) // the action bar (Stage 2)
            Hand(Modifier.height(split.hand.dp), d.cardMaxWidth.dp, d.cardMaxHeight.dp,
                capWidth = d.columnWidth > com.ditto.runeraid.net.ArenaDuelLayout.MAX_COLUMN_DP)
            Spacer(Modifier.height(gap))
            Party(Modifier.fillMaxWidth().height(split.party.dp), large = d.large)
        }
    }
}

// ---------------- Lobby (joined, waiting for the host to start) ----------------

/**
 * After joining, before the host starts the room: everyone at the table, your live connection to
 * the host, and a way out. Your hero is locked in (no shelf here). Twin of RRNet's LobbyView.
 */
/** Ditto Office's words in the lobby (twin of the Swift `DittoOfficeText`). */
private object DittoOfficeText {
    const val TITLE = "DITTO OFFICE"
    /** The lobby line (user, 2026-11-20). */
    const val LOBBY_LINE = "It takes a team to beat the CEO."
}

/** "Ditto Office" in a joined phone's lobby: the host picked the hidden level for the next run. Twin of the Swift `DittoOfficeLobbyBanner`. */
@Composable
private fun DittoOfficeLobbyBanner() {
    Column(
        Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(10.dp)).border(2.dp, Gold, RoundedCornerShape(10.dp)).padding(12.dp)
            .semantics(mergeDescendants = true) { contentDescription = "Ditto Office. ${DittoOfficeText.LOBBY_LINE}" },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(DittoOfficeText.TITLE, color = Gold, fontFamily = Pixelify, fontWeight = FontWeight.Black, fontSize = 24.sp)
        Text(DittoOfficeText.LOBBY_LINE, color = TextColor, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text("The host opened the hidden level: Adam Fish, one room.", color = Muted, fontFamily = Pixelify, fontSize = 12.sp)
    }
}

@Composable
private fun LobbyScreen(table: TableClient.UiState, host: HubPeer?, wide: Boolean, modifier: Modifier,
                        balance: com.ditto.runeraid.rules.Balance, onVote: (Difficulty) -> Unit, onLeave: () -> Unit) {
    val heroes = table.raid?.heroes.orEmpty().sortedBy { it.slot }
    Column(modifier.then(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Text("LOBBY · TABLE ${table.code}", color = Gold, fontWeight = FontWeight.Bold, fontSize = 22.sp)
            // Event mode on the host: "Table 4 · DevCon".
            table.tableEventText?.let { Text(it, color = TextColor, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
            WaitingForHost()
        }
        // The host picked the hidden level for the next run (PhaseChange.special_run).
        val dittoOffice = table.specialRun == com.ditto.runeraid.rules.RaidRoom.DITTO_OFFICE
        if (dittoOffice) DittoOfficeLobbyBanner()
        @Composable
        fun Adventurers() {
            Text("ADVENTURERS · ${heroes.size}", color = Muted, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            // Always one row (a table seats up to 4); a full table uses compact cards.
            val compact = heroes.size >= 4
            Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
                heroes.forEach { h -> LobbyHeroCard(h, h.slot == table.mySlot, Modifier.weight(1f), compact) }
                repeat(maxOf(0, 3 - heroes.size)) { Spacer(Modifier.weight(1f)) }
            }
        }
        // Pick a difficulty; the table goes with the majority (a tie goes to the easier).
        @Composable
        fun DifficultyVote() {
            val mine = heroes.firstOrNull { it.slot == table.mySlot }?.vote
            val fixed = table.difficultySetByHost
            Text(if (fixed) "DIFFICULTY · SET BY HOST" else "DIFFICULTY · VOTE", color = Muted, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Difficulty.entries.forEach { d ->
                    val votes = heroes.count { it.vote == d }
                    val picked = mine == d
                    val secs = (balance.raid.reviveWindowMs[d] ?: 0) / 1000
                    Column(
                        Modifier.weight(1f)
                            .alpha(if (fixed && table.difficulty != d) 0.4f else 1f)
                            .background(if (picked) Gold else Panel, RoundedCornerShape(8.dp))
                            .border(1.5.dp, Gold.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                            .clickable(enabled = !fixed, onClickLabel = "Vote ${d.name.lowercase()}") { onVote(d) }
                            .padding(vertical = 8.dp)
                            .semantics { contentDescription = "${d.name}, $secs seconds to revive, $votes votes" + if (picked) ", your vote" else "" },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(d.name, color = if (picked) Background else Gold, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text("$secs s to revive", color = if (picked) Background else Muted, fontSize = 10.sp)
                        Text("$votes vote${if (votes == 1) "" else "s"}", color = if (picked) Background else TextColor, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                    }
                }
            }
            Text(if (dittoOffice) "Ditto Office has its own numbers; the difficulty counts from the run after."
                 else if (fixed) "The host set this raid to ${table.difficulty?.name ?: "NORMAL"}; votes don't count."
                 else "The raid will be ${table.difficulty?.name ?: "NORMAL"}. Most votes wins; a tie goes to the easier.", color = TextColor, fontSize = 12.sp)
        }
        @Composable
        fun Connection() {
            Text("YOUR CONNECTION TO THE HOST", color = Muted, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            ConnectionPanel(host)
        }
        // Wide screens (unfolded foldable, landscape): the adventurers and the connection side by side.
        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { Adventurers(); DifficultyVote() }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { Connection() }
            }
        } else {
            Adventurers()
            DifficultyVote()
            Connection()
        }
    }
}

/**
 * "Waiting for the host to start" and its dots (one more every 500 ms, none to three): a leaf with its own clock, so the
 * lobby doesn't recompose for them. Reduced effects: the dots stand still ("...").
 */
@Composable
private fun WaitingForHost() {
    val still = reducedEffects
    val now by rememberSteppedNow(500, running = !still)
    Text("Waiting for the host to start" + if (still) "..." else waitingDots(now), color = Muted, fontSize = 15.sp)
}

@Composable
private fun LobbyHeroCard(h: TableClient.HeroView, isMe: Boolean, modifier: Modifier, compact: Boolean) {
    Box(modifier.semantics { contentDescription = (if (isMe) "You, " else "") + "${h.name}, ${h.classId}, " + (h.vote?.let { "votes ${it.name.lowercase()}" } ?: "no vote yet") }) {
        // Four at the table: thinner frame, smaller portrait, class as an emblem only.
        FramePanel("hero_card_frame", Modifier.matchParentSize(), pixelDp = if (compact) 0.28f else 0.5f)
        Column(
            Modifier.fillMaxWidth().padding(
                start = if (compact) 12.dp else 22.dp, end = if (compact) 12.dp else 22.dp,
                top = if (compact) 14.dp else 22.dp, bottom = if (compact) 14.dp else 24.dp,
            ),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 4.dp),
        ) {
            PortraitDot(h.portraitId, if (compact) 44 else 56)
            Text(h.name.ifEmpty { "Adventurer" }, color = if (isMe) Gold else TextColor, fontWeight = FontWeight.Bold,
                fontSize = if (compact) 12.sp else 14.sp, maxLines = 1, softWrap = false)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                ClassEmblem(h.classId, if (compact) 18 else 16)
                if (!compact) Text(h.classId.replaceFirstChar { it.uppercase() }, color = Muted, fontSize = 11.sp)
            }
            // Bots don't vote; the people at the table decide.
            if (h.bot) BotTag()
            else Text(h.vote?.name ?: "NO VOTE", color = if (h.vote == null) Muted else Gold, fontWeight = FontWeight.Bold,
                fontSize = if (compact) 9.sp else 10.sp, maxLines = 1)
        }
        if (isMe) {
            Text("YOU", color = Background, fontWeight = FontWeight.Bold, fontSize = 10.sp,
                modifier = Modifier.align(Alignment.TopCenter).background(Gold, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp))
        }
    }
}

/** Live connection to the host: big ping, link type, the host-style ping line graph, and stats. */
@Composable
private fun ConnectionPanel(peer: HubPeer?) {
    val ms = peer?.rttMs
    val pingColor = when { ms == null -> Muted; ms < 60 -> Ok; ms < 150 -> Gold; else -> Warn }
    val history = peer?.rttHistory.orEmpty()
    val jitter = history.takeLast(20).let { h -> if (h.size > 2) h.zipWithNext { a, b -> kotlin.math.abs(a - b) }.sum() / (h.size - 1) else null }
    Box(Modifier.fillMaxWidth()) {
        FramePanel("hero_card_frame", Modifier.matchParentSize())
        Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(ms?.toString() ?: "—", color = pingColor, fontWeight = FontWeight.Bold, fontSize = 40.sp)
                Text(" ms", color = Muted, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(bottom = 6.dp))
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Text(peer?.let { describeLinks(it.transports) } ?: "connecting…", color = Gold, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    val up = peer?.openTopics?.contains(StreamTopic.CTRL) == true
                    Text(if (up) "connected" else "reconnecting…", color = if (up) Ok else Warn, fontSize = 11.sp)
                }
            }
            // Same graph as the host's player cards.
            RttSparkline(history, Modifier.fillMaxWidth().height(110.dp).background(Color.Black.copy(alpha = 0.35f)))
            Text("Ping to the host, last 60 seconds · dashed line = 100 ms", color = Muted, fontSize = 10.sp)
            Row {
                listOf(
                    "MEDIAN" to (peer?.rttMedianMs?.let { "$it ms" } ?: "—"),
                    "WORST" to (history.maxOrNull()?.let { "$it ms" } ?: "—"),
                    "JITTER" to (jitter?.let { "$it ms" } ?: "—"),
                    "MSG/S" to (peer?.let { "${(it.receivedPerSec[StreamTopic.CTRL] ?: 0) + (it.receivedPerSec[StreamTopic.LIVE] ?: 0)}" } ?: "—"),
                ).forEach { (label, value) ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(value, color = TextColor, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(label, color = Muted, fontSize = 9.sp)
                    }
                }
            }
        }
    }
}

// ---- Telegraphs, the room clock, the boss (challenge engine slice 1). Twins of RRNet's in PlayerView.swift. ----

/** The boss tile's width against a normal tile's (RRNet's `MonsterTile.bossWeight`). */
private const val BOSS_WEIGHT = 1.4f
/** A boss room on a phone: the others' art as a share of the boss's (and a first guess at the boss's, before it's measured). Twins of RRNet's `MonsterTile.besideBoss`, `bossArt`. */
private val BOSS_ART = 124.dp
private const val BESIDE_BOSS = 0.7f

/**
 * A monster tile's telegraph: the ability and who it's aimed at ("YOU", a teammate's name or "ALL"). No countdown: it
 * stays the same object for the whole wind-up, so the backdrop tiles (which show only that it winds up) don't
 * recompose with the clock; the tile's text line reads the countdown itself ([TileTelegraphLine]).
 */
private data class TileTelegraph(val name: String, val signature: Boolean, val target: String)

/** The tile's "SLAM 2.4s · YOU" line: recomposes when the tenths change, nothing else does. */
@Composable
private fun TileTelegraphLine(telegraph: TileTelegraph, frozen: Boolean, msLeft: () -> Int) {
    val latest = androidx.compose.runtime.rememberUpdatedState(msLeft)
    val tenths by remember { androidx.compose.runtime.derivedStateOf { countdownTenths(latest.value()) } }
    Text("${telegraph.name} ${tenthsText(tenths)} · ${telegraph.target}",
        color = if (frozen) Ice else if (telegraph.signature) Gold else Warn, fontFamily = Pixelify,
        fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 1)
}

/** A bar's fill scaled to [fraction] (0…1) from its left edge in its own layer: the tween never recomposes or relayouts. */
private fun Modifier.scaledFill(fraction: () -> Float): Modifier = graphicsLayer {
    // Snapped to whole pixels, as `fillMaxWidth(fraction)` rounded the width: no half-covered pixel at the fill's end.
    val w = size.width
    scaleX = if (w > 0f) kotlin.math.round(fraction().coerceIn(0f, 1f) * w) / w else 0f
    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
}

/** "MIRA" (a teammate's hero name, else their class) or "YOU", for warnings and the tile line; never a slot number. */
private fun heroLabel(h: TableClient.HeroView, mySlot: Int?): String =
    if (h.slot == mySlot) "YOU" else heroName(h).uppercase()

/** A hero's name, else their class ([PlayerLabel], the one class-name fallback [TableClient.className]); never "P<n>". */
private fun heroName(h: TableClient.HeroView): String =
    com.ditto.runeraid.net.PlayerLabel.name(h.name, TableClient.className(com.ditto.runeraid.rules.Balance.default, h.classId))

/** The room clock in the room header, orange in the last 10 s; "ENRAGED!" (pulsing, blood red) once it ran out. */
@Composable
private fun RoomClock(fight: Fight, kind: RoomClockKind) {
    val clock = fight.clock
    if (kind == RoomClockKind.Enraged) {
        // The 333 ms pulse read in the layer (draw), not in composition. Reduced effects: steady.
        val reduced = reducedEffects
        val pulse = remember { androidx.compose.runtime.derivedStateOf { (clock.value / 333) % 2 } }
        Text("ENRAGED!", color = Blood, fontFamily = Pixelify, fontWeight = FontWeight.Black, fontSize = 12.sp,
            maxLines = 1, modifier = Modifier
                .graphicsLayer {
                    alpha = if (reduced || pulse.value == 0L) 1f else 0.55f
                    // Text only: the alpha on each glyph, as today's colour alpha, with no offscreen buffer.
                    compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                }
                .semantics { contentDescription = "The monsters are enraged" })
    } else if (kind == RoomClockKind.Countdown) {
        // The text's seconds (rounded up) and the spoken whole seconds, derived from the latest State and the clock:
        // recomposes when either changes, at the same clock step today's text changed on (a State alone doesn't).
        val secs by remember(fight) {
            androidx.compose.runtime.derivedStateOf {
                val ms = fight.state.value.raid?.roomMsLeftAt(clock.value) ?: 0
                roomClockSeconds(ms).toLong() shl 32 or (ms / 1000).toLong()
            }
        }
        val shown = (secs ushr 32).toInt()
        val spoken = (secs and 0xFFFFFFFFL).toInt()
        // ms ≤ 10 000 exactly when the rounded-up seconds are ≤ 10.
        Text(roomClockSecondsText(shown), color = if (shown <= 10) Warn else Muted, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 12.sp,
            maxLines = 1, modifier = Modifier.semantics { contentDescription = "$spoken seconds before the monsters enrage" })
    }
}

/**
 * The room's telegraph. On you (or a slam): a full-width warning with the ability, the countdown and
 * its sweep, the counters it accepts and the hit it would deal. On a teammate: one line. Both carry
 * the INTERRUPT button while your Interrupt is unused ("INTERRUPT USED" after).
 */
@Composable
private fun TelegraphBanner(m: TableClient.MonsterView,
                            /** Ms until it lands, read at the clock (the live State's countdown; [m]'s own isn't used). */
                            msLeft: () -> Int,
                            name: String, slam: Boolean, signature: Boolean,
                            counters: String, onMe: Boolean, targetLabel: String, damage: Int?, interruptReady: Boolean, canAct: Boolean,
                            clock: androidx.compose.runtime.State<Long>,
                            /** Bot mode: the finger is pressing INTERRUPT (read in the button's layer, through a derived flag). */
                            pressed: () -> Boolean, onInterrupt: () -> Unit,
                            /** The INTERRUPT button's place for the bot's finger (null: gone). */
                            onButtonPlaced: (androidx.compose.ui.layout.LayoutCoordinates?) -> Unit,
                            compact: Boolean = false,
                            /** The monster heals itself (Executive Recovery): no one is hit, everyone can stop it. */
                            heal: Boolean = false,
                            /** Inside the Message card: no panel or outline of its own (the card's frame is the chrome); the last second still flashes. */
                            bare: Boolean = false,
                            /**
                             * The Message card's warning (2026-11-22): one line — ⚠ title, the counters and hit if they fit,
                             * countdown and a compact INTERRUPT (32 dp tall) — with the sweep as a thin underline.
                             */
                            oneLine: Boolean = false) {
    // The clock is read only where it's drawn (FightClock.kt): the sweep and the last-second flash in draw, the countdown
    // in its own leaf (tenths), the spoken seconds here (once a second). The banner itself doesn't recompose with it.
    val monsterNow = androidx.compose.runtime.rememberUpdatedState(m)
    val msLeftNow = androidx.compose.runtime.rememberUpdatedState(msLeft)
    @Suppress("NAME_SHADOWING")
    val msLeft: () -> Int = remember { { msLeftNow.value() } }
    val pressedNow = androidx.compose.runtime.rememberUpdatedState(pressed)
    val isPressed = remember { androidx.compose.runtime.derivedStateOf { pressedNow.value() } }
    val reduced = reducedEffects
    // The last second flashes (83 ms); reduced effects: steady. Derived, so the draw re-records only when it toggles.
    val flash = remember(msLeft, reduced) { androidx.compose.runtime.derivedStateOf { msLeft() < 1000 && (reduced || flashOn(clock.value)) } }
    // The sweep: the share of the wind-up left.
    val fraction: () -> Float = remember(msLeft) {
        { val w = monsterNow.value.abilityWindupMs; if (w > 0) (msLeft().toFloat() / w).coerceIn(0f, 1f) else 0f }
    }
    val spokenSecs by remember(msLeft) { androidx.compose.runtime.derivedStateOf { msLeft() / 1000 } }
    val color = if (m.frozen) Ice else if (heal) Ok else if (signature) Gold else Warn
    /** A warning's own panel and outline (its fill the flash colour in the last second), or inside the Message card only the flash. */
    fun Modifier.chrome(stroke: Color, width: androidx.compose.ui.unit.Dp, radius: androidx.compose.ui.unit.Dp): Modifier {
        val flashFill = color.copy(alpha = 0.28f)
        val shape = RoundedCornerShape(radius)
        return if (bare) drawBehind { if (flash.value) drawRect(flashFill) }
        else drawBehind {
            val outline = shape.createOutline(size, layoutDirection, this)
            drawOutline(outline, if (flash.value) flashFill else Panel)
        }.border(width, stroke, shape)
    }
    /** The sweep as a pill-shaped bar [height] tall: the track, and the fill drawn at the clock. */
    @Composable
    fun Sweep(height: androidx.compose.ui.unit.Dp) {
        Box(Modifier.fillMaxWidth().height(height).background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(50)).drawBehind {
            val w = size.width * fraction()
            // RoundedCornerShape(50) clamps to half the shorter side.
            if (w > 0f) drawRoundRect(color, size = androidx.compose.ui.geometry.Size(w, size.height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(minOf(w, size.height) / 2))
        })
    }
    @Composable
    fun Countdown(fontSize: androidx.compose.ui.unit.TextUnit, fontWeight: FontWeight) {
        TelegraphCountdown(m.frozen, msLeft, fontSize, fontWeight)
    }
    @Composable
    fun InterruptButton() {
        if (!interruptReady) {
            Text("INTERRUPT\nUSED", color = Muted, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 11.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.semantics { contentDescription = "Interrupt used" })
        } else if (canAct) {
            PixelButton("INTERRUPT", compact = true, tint = Warn, onClick = onInterrupt,
                modifier = Modifier.graphicsLayer { val k = if (isPressed.value) 0.92f else 1f; scaleX = k; scaleY = k }
                    .onPlaced { onButtonPlaced(it) })
            // Gone: the bot finger mustn't aim at a stale place.
            DisposableEffect(Unit) { onDispose { onButtonPlaced(null) } }
        }
    }
    if (oneLine) {
        val title = if (!onMe) "${name.uppercase()} ON $targetLabel"
            else if (heal) "${name.uppercase()} · IT HEALS" else if (slam) "${name.uppercase()} · EVERYONE" else "${name.uppercase()} ON YOU"
        val details = if (onMe) counters + (damage?.takeIf { it > 0 }?.let { " · -${NumberText.grouped(it)} HP" } ?: "") else ""
        val flashFill = color.copy(alpha = 0.28f)
        Row(
            Modifier.fillMaxWidth().fillMaxHeight()
                .drawBehind { if (flash.value) drawRect(flashFill) }
                .drawWithContent { drawContent(); drawRect(color, Offset(0f, size.height - 1.dp.toPx()), androidx.compose.ui.geometry.Size(size.width * fraction(), 2.dp.toPx())) }
                .semantics(mergeDescendants = true) { contentDescription = "Warning: $title, $spokenSecs seconds. Counters: $counters" },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            WarnTriangle(color, 12)
            // The title shrinks to fit (down to 6 sp: "ALWAYS ROCK ON YOU" on the Fold5 cover at the largest font scale); the
            // counters and the hit follow it only when both fit at full size, otherwise they're dropped.
            TelegraphTitleLine(title, details, color, Modifier.weight(1f))
            Countdown(15.sp, FontWeight.Black)
            if (!interruptReady) {
                Text("USED", color = Muted, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 1,
                    modifier = Modifier.semantics { contentDescription = "Interrupt used" })
            } else if (canAct) {
                // Compact but a comfortable tap: 32 dp tall, reaching into the line's margins (it doesn't make the line taller).
                val tall = com.ditto.runeraid.net.FightMessageLayout.INTERRUPT_HEIGHT.dp
                Box(
                    Modifier.layout { measurable, c ->
                        val p = measurable.measure(c.copy(minHeight = tall.roundToPx(), maxHeight = tall.roundToPx()))
                        val h = minOf(p.height, if (c.hasBoundedHeight) c.maxHeight else p.height)
                        layout(p.width, h) { p.place(0, (h - p.height) / 2) }
                    }
                        .graphicsLayer { val k = if (isPressed.value) 0.92f else 1f; scaleX = k; scaleY = k }
                        .onPlaced { onButtonPlaced(it) }
                        .clickable(role = Role.Button, onClickLabel = "Interrupt", onClick = onInterrupt),
                    contentAlignment = Alignment.Center,
                ) {
                    FramePanel("button_frame", Modifier.matchParentSize(), 0.25f)
                    Text("INTERRUPT", color = Warn, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1,
                        softWrap = false, modifier = Modifier.padding(horizontal = 10.dp))
                }
                DisposableEffect(Unit) { onDispose { onButtonPlaced(null) } }
            }
        }
    } else if (onMe && compact) {
        // Short screens (PlayerLayout.tight, one column): two short rows with the INTERRUPT button beside both, so the
        // banner is no taller than the button. Twin of the Swift TelegraphBanner's compactFull.
        val title = if (heal) "${name.uppercase()} · IT HEALS" else if (slam) "${name.uppercase()} · EVERYONE" else "${name.uppercase()} ON YOU"
        // A heal names only the move on its one line, so a narrow phone doesn't cut "IT HEALS"; it leads the counters row.
        val shortTitle = if (heal) name.uppercase() else title
        val shortCounters = if (heal) "IT HEALS · $counters" else counters
        Row(
            Modifier.fillMaxWidth().chrome(color, 2.5.dp, 10.dp)
                .padding(horizontal = 8.dp, vertical = if (bare) 0.dp else 5.dp)
                .semantics(mergeDescendants = true) { contentDescription = "Warning: $title, $spokenSecs seconds. Counters: $counters" },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WarnTriangle(color, 14)
                    // In the Message card the title shrinks to fit (RRNet's minimumScaleFactor) rather than lose its end.
                    // Down to 6 sp so a long move ("ALWAYS ROCK ON YOU") fits the Fold5 cover at the largest font scale.
                    Text(shortTitle, color = color, fontFamily = Pixelify, fontWeight = FontWeight.Black, maxLines = 1, softWrap = false,
                        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(6.sp, 15.sp, 0.5.sp),
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Countdown(16.sp, FontWeight.Black)
                }
                Sweep(4.dp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // One line in the Message card (its height is fixed), shrinking to fit; two elsewhere.
                    Text(shortCounters, color = Gold, fontFamily = Pixelify, fontWeight = FontWeight.Bold, maxLines = if (bare) 1 else 2,
                        softWrap = !bare, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(7.sp, 10.sp, 0.5.sp),
                        lineHeight = 12.sp, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (damage != null && damage > 0) {
                        Text("-${NumberText.grouped(damage)} HP", color = Muted, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 1)
                    }
                }
            }
            InterruptButton()
        }
    } else if (onMe) {
        val title = if (heal) "${name.uppercase()} · IT HEALS" else if (slam) "${name.uppercase()} · EVERYONE" else "${name.uppercase()} ON YOU"
        // The title row spans the banner; the sweep, counters and the hit sit beside the INTERRUPT button.
        Column(
            Modifier.fillMaxWidth().chrome(color, 3.dp, 12.dp).padding(10.dp)
                .semantics(mergeDescendants = true) { contentDescription = "Warning: $title, $spokenSecs seconds. Counters: $counters" },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WarnTriangle(color, 18)
                // Wraps rather than drop "YOU" ("GLACIAL CRUSH ON YOU").
                Text(title, color = color, fontFamily = Pixelify, fontWeight = FontWeight.Black, fontSize = 19.sp, maxLines = 2,
                    lineHeight = 21.sp, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Countdown(20.sp, FontWeight.Black)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Sweep(6.dp)
                    Text(counters, color = Gold, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 2)
                    if (damage != null && damage > 0) {
                        Text("Uncountered: -${NumberText.grouped(damage)} HP", color = Muted, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                }
                InterruptButton()
            }
        }
    } else {
        Row(
            Modifier.fillMaxWidth().then(if (bare) Modifier else Modifier.background(Panel, RoundedCornerShape(10.dp))
                .border(1.5.dp, color.copy(alpha = 0.6f), RoundedCornerShape(10.dp)))
                .padding(horizontal = if (bare) 6.dp else 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            WarnTriangle(color, 12)
            // Up to two lines, so a long one ("GLACIAL CRUSH ON BOT ROGUE") fits beside the button.
            Text("${name.uppercase()} ON $targetLabel", color = color, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Countdown(15.sp, FontWeight.Bold)
            InterruptButton()
        }
    }
}

/** The Message card's warning title at 15 sp, as the fit check measures it (no LocalTextStyle merged; as before). */
private val TelegraphTitleStyle = androidx.compose.ui.text.TextStyle(fontFamily = Pixelify, fontWeight = FontWeight.Black, fontSize = 15.sp, fontFeatureSettings = NO_LIGATURES)
/** The counters and hit after the title on the Message card's warning line. */
private val TelegraphDetailStyle = androidx.compose.ui.text.TextStyle(fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 9.sp, fontFeatureSettings = NO_LIGATURES)

/**
 * The warning line's title (shrinking to fit, 6–15 sp) and, after it, the counters and hit ([details]) only when the
 * title at full size, a 6 dp gap and the details all fit. One `Layout` (no subcomposition, no TextMeasurer): the fit
 * check reads the intrinsic widths of an unplaced 15 sp probe of the title and of the details.
 */
@Composable
private fun TelegraphTitleLine(title: String, details: String, color: Color, modifier: Modifier) {
    androidx.compose.ui.layout.Layout(modifier = modifier, content = {
        // Never placed: the title's width at full size, for the fit check.
        androidx.compose.foundation.text.BasicText(title, style = TelegraphTitleStyle, softWrap = false, maxLines = 1)
        Text(title, color = color, fontFamily = Pixelify, fontWeight = FontWeight.Black, maxLines = 1, softWrap = false,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(6.sp, 15.sp, 0.5.sp))
        if (details.isNotEmpty()) Text(details, color = Gold, style = TelegraphDetailStyle, maxLines = 1, softWrap = false)
    }) { measurables, c ->
        val gap = 6.dp.roundToPx()
        val loose = c.copy(minWidth = 0, minHeight = 0)
        val detailsM = measurables.getOrNull(2)
        val fits = detailsM != null && c.hasBoundedWidth &&
            measurables[0].maxIntrinsicWidth(androidx.compose.ui.unit.Constraints.Infinity) + gap +
            detailsM.maxIntrinsicWidth(androidx.compose.ui.unit.Constraints.Infinity) <= c.maxWidth
        // The title gets the whole width either way (it comes first in the row); the details what's left after it.
        val titleP = measurables[1].measure(loose)
        val detailsP = if (fits) detailsM!!.measure(loose.copy(maxWidth = (c.maxWidth - titleP.width - gap).coerceAtLeast(0))) else null
        val contentW = titleP.width + (detailsP?.let { gap + it.width } ?: 0)
        val w = if (c.hasBoundedWidth) maxOf(c.minWidth, minOf(c.maxWidth, maxOf(contentW, c.minWidth))) else contentW
        val h = maxOf(titleP.height, detailsP?.height ?: 0).coerceIn(c.minHeight, c.maxHeight)
        layout(w, h) {
            titleP.place(0, (h - titleP.height) / 2)
            detailsP?.place(titleP.width + gap, (h - detailsP.height) / 2)
        }
    }
}

/**
 * A warning's countdown ("2.4s", or "FROZEN"): its own leaf, recomposing only when the tenths change. Its width follows
 * the digits as before (Pixelify's "1" is narrower than the others, so a fixed "9.9s" width would move the line).
 */
@Composable
private fun TelegraphCountdown(frozen: Boolean, msLeft: () -> Int, fontSize: androidx.compose.ui.unit.TextUnit, fontWeight: FontWeight) {
    val latest = androidx.compose.runtime.rememberUpdatedState(msLeft)
    val tenths by remember { androidx.compose.runtime.derivedStateOf { countdownTenths(latest.value()) } }
    Text(if (frozen) "FROZEN" else tenthsText(tenths), color = TextColor, fontFamily = Pixelify, fontWeight = fontWeight,
        fontSize = fontSize, maxLines = 1, softWrap = false)
}

/** A filled warning triangle with a "!" (the SF Symbol exclamationmark.triangle.fill on iOS). */
@Composable
private fun WarnTriangle(color: Color, sizeDp: Int) {
    // The triangle's path is built once per size (it was rebuilt on every draw of the warning).
    Box(Modifier.size(sizeDp.dp).drawWithCache {
        val path = Path().apply { moveTo(size.width / 2, 0f); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
        onDrawBehind { drawPath(path, color) }
    }, contentAlignment = Alignment.BottomCenter) {
        Text("!", color = Background, fontWeight = FontWeight.Black, fontSize = (sizeDp * 0.6f).sp, lineHeight = (sizeDp * 0.6f).sp)
    }
}

/** The gold "BOSS" tag (with a crown) on the boss's tile. */
@Composable
private fun BossTag(modifier: Modifier = Modifier) {
    Row(
        modifier.background(Background.copy(alpha = 0.85f), RoundedCornerShape(4.dp)).border(1.5.dp, Gold, RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        PixelCrown(Modifier.size(14.dp))
        Text("BOSS", color = Gold, fontFamily = Pixelify, fontWeight = FontWeight.Black, fontSize = 10.sp, maxLines = 1, softWrap = false)
    }
}

/** "TARGET!" on the party card of the hero a charge is winding up on, so a teammate can Guard, Taunt or shield them. */
@Composable
private fun TargetTag(modifier: Modifier = Modifier) {
    // Today's blink: appears on Warn, then flips every 333 ms on its own loop. The flag is read only when the tag's own
    // layer draws, so a flip re-records that layer and recomposes nothing. Reduced effects: steady Warn, no loop.
    val on = remember { mutableStateOf(true) }
    val reduced = reducedEffects
    LaunchedEffect(reduced) {
        if (reduced) { on.value = true; return@LaunchedEffect }
        while (true) { delay(333); on.value = !on.value }
    }
    Text("TARGET!", color = Background, fontFamily = Pixelify, fontWeight = FontWeight.Black, fontSize = 10.sp, maxLines = 1,
        modifier = modifier.offset(y = (-6).dp).graphicsLayer()
            .drawBehind {
                drawRoundRect(if (on.value) Warn else Gold,
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(minOf(4.dp.toPx(), size.minDimension / 2)))
            }
            .padding(horizontal = 6.dp, vertical = 2.dp).semantics { contentDescription = "Targeted" })
}
