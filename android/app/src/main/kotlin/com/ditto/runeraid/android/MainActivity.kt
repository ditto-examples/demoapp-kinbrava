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
import androidx.compose.foundation.layout.safeDrawingPadding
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ditto.kotlin.transports.DittoSyncPermissions
import com.ditto.runeraid.net.ArenaClient
import com.ditto.runeraid.net.DittoStatus
import com.ditto.runeraid.net.HubPeer
import com.ditto.runeraid.net.HubState
import com.ditto.runeraid.net.PlayerMetadata
import com.ditto.runeraid.android.presence.PresenceScreen
import com.ditto.runeraid.net.StreamTopic
import com.ditto.runeraid.net.TableClient
import com.ditto.runeraid.net.TransportMode
import com.ditto.runeraid.net.describeLinks
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.CardTarget
import com.ditto.runeraid.rules.CardText
import com.ditto.runeraid.rules.NumberText
import com.ditto.runeraid.rules.Element
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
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
private val Pixelify = FontFamily(
    androidx.compose.ui.text.font.Font(R.font.pixelify_sans_regular, FontWeight.Normal),
    androidx.compose.ui.text.font.Font(R.font.pixelify_sans_medium, FontWeight.Medium),
    androidx.compose.ui.text.font.Font(R.font.pixelify_sans_semi_bold, FontWeight.SemiBold),
    androidx.compose.ui.text.font.Font(R.font.pixelify_sans_bold, FontWeight.Bold),
    androidx.compose.ui.text.font.Font(R.font.pixelify_sans_bold, FontWeight.Black),
)

/** Material typography with every style in Pixelify Sans. */
private val PixelTypography = androidx.compose.material3.Typography().let { base ->
    androidx.compose.material3.Typography(
        displayLarge = base.displayLarge.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified), displayMedium = base.displayMedium.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified),
        displaySmall = base.displaySmall.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified), headlineLarge = base.headlineLarge.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified),
        headlineMedium = base.headlineMedium.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified), headlineSmall = base.headlineSmall.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified),
        titleLarge = base.titleLarge.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified), titleMedium = base.titleMedium.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified),
        titleSmall = base.titleSmall.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified), bodyLarge = base.bodyLarge.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified),
        bodyMedium = base.bodyMedium.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified), bodySmall = base.bodySmall.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified),
        labelLarge = base.labelLarge.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified), labelMedium = base.labelMedium.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified),
        labelSmall = base.labelSmall.copy(fontFamily = Pixelify, letterSpacing = 0.sp, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified),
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
@Composable fun FramePanelPublic(id: String, modifier: Modifier, pixelDp: Float = 0.5f) = FramePanel(id, modifier, pixelDp)
@Composable fun PortraitDotPublic(id: Int, sizeDp: Int) = PortraitDot(id, sizeDp)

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
    private var modeArena by mutableStateOf(false)

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("modeArena", modeArena)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Folding, unfolding and rotating recreate the activity; the clients live in RuneRaidApp, so
        // only this screen's own choice needs restoring, and the launch extras must not run again
        // (they would re-join the table or start another Arena match).
        if (savedInstanceState != null) modeArena = savedInstanceState.getBoolean("modeArena")
        else applyLaunchExtras()
        missing = DittoSyncPermissions(this).missingPermissions().toList()
        setContent { Content() }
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
        intent.getStringExtra("hero")?.let { app.roster.announce(it, intent.getStringExtra("classId") ?: "warrior", Portraits.ids.random()) }
        intent.getStringExtra("joinCode")?.let { code ->
            // Already at (or joining) this table (a repeated `am start`): leave it alone; join() would start the lookup over.
            val s = app.tableClient.state.value
            if (code.uppercase() == s.code && s.phase != TableClient.Phase.Idle) return@let
            app.tableClient.setCode(code); app.tableClient.join()
        }
        if (intent.getBooleanExtra("autoAim", false)) app.tableClient.autoAim = true
        // Debug: --ez autoPlay true turns bot mode on (Good; class from --es classId, table from --es joinCode),
        // for this launch only: the bot mode saved in System Configuration is left as it was.
        if (intent.getBooleanExtra("autoPlay", false)) {
            app.arenaClient.autoPlay = true
            if (intent.getStringExtra("arena") == null) {
                startBot(com.ditto.runeraid.bot.BotSkill.GOOD, intent.getStringExtra("classId") ?: app.tableClient.state.value.classId,
                    intent.getStringExtra("joinCode"), remember = false)
            }
        }
        // Debug: --ez config true opens System Configuration at launch (screenshots).
        openConfigAtLaunch = intent.getBooleanExtra("config", false)
        statsAtLaunch = intent.getStringExtra("stats")
        // Debug: --es event Name turns event mode on for this launch (not saved).
        intent.getStringExtra("event")?.let { app.tableClient.launchEvent(it) }
        // Debug: --es arena create|join starts an Arena match (join = the first open one).
        intent.getStringExtra("arena")?.let { modeArena = true; app.arenaClient.autoStart(it) }
        // Debug: --es dropLive 20:close|abandon|dup|orphan drops only rr_live once, 20 s after it connects (StreamHub.setTestDrop).
        intent.getStringExtra("dropLive")?.let { com.ditto.runeraid.net.StreamHub.setTestDrop(it) }
        // Debug: --es tcpConnect 10.0.2.2:4040 connects straight to a Mac host started with RR_TCP_LISTEN=4040.
        intent.getStringExtra("tcpConnect")?.let { address ->
            app.appScope.launch {
                app.dittoService.status.first { it.started }
                app.dittoService.connectTcp(address)
            }
        }
        TransportMode.fromArg(intent.getStringExtra("transports"))?.let { mode ->
            app.appScope.launch {
                app.dittoService.status.first { it.started }
                app.dittoService.setTransports(mode)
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
        modeArena = false
        android.util.Log.i("RuneRaid", "players cleared from this device")
        openBook()
    }

    @Composable
    private fun Content() {
            MaterialTheme(colorScheme = darkColorScheme(), typography = PixelTypography) {
                val status by app.dittoService.status.collectAsStateWithLifecycle()
                val table by app.tableClient.state.collectAsStateWithLifecycle()
                val hubState = app.tableClient.hub?.state?.collectAsStateWithLifecycle()?.value
                val arena by app.arenaClient.state.collectAsStateWithLifecycle()
                val arenaHub = app.arenaClient.hub?.state?.collectAsStateWithLifecycle()?.value
                val heroes by app.roster.state.collectAsStateWithLifecycle()
                // The spellbook: null = closed, "" = new hero, else the id of the hero being edited.
                var book by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
                var showPresence by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
                // Event stats: MY CODES / LEADERBOARD (System Configuration). Debug `--es stats codes|leaderboard` opens one at launch.
                var showStats by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(statsAtLaunch) }
                val statsFlow = remember(status.started) { app.dittoService.stats?.data }
                val stats = statsFlow?.collectAsStateWithLifecycle()?.value ?: com.ditto.runeraid.net.StatsRecords()
                // Where this player is, for presence metadata `at` (drives how the mesh draws us).
                val inRoom = table.raid?.monsters?.isNotEmpty() == true || table.roomIndex != null
                val place = when {
                    arena.phase != ArenaClient.Phase.Lobby -> PlayerMetadata.Place.ARENA
                    table.phase is TableClient.Phase.Connected && inRoom -> PlayerMetadata.Place.RAID
                    table.phase is TableClient.Phase.Connected -> PlayerMetadata.Place.LOBBY
                    else -> PlayerMetadata.Place.MENU
                }
                LaunchedEffect(place) { app.dittoService.setPlace(place) }
                // At a table (lobby, raid, Arena) the screen stays on: you may watch for a while without
                // touching it (waiting for the host, watching after you fall). Menus sleep as usual.
                val view = androidx.compose.ui.platform.LocalView.current
                DisposableEffect(place) {
                    view.keepScreenOn = place != PlayerMetadata.Place.MENU
                    onDispose { view.keepScreenOn = false }
                }
                androidx.compose.runtime.CompositionLocalProvider(LocalStats provides stats) {
                Box(Modifier.fillMaxSize()) {
                PlayerScreen(
                    shelf = {
                        HeroShelf(heroes, app.roster, app.tableClient.balance, onCreate = { book = "" }, onEdit = { book = it.id })
                    },
                    hasHero = heroes.selected != null,
                    arenaMode = modeArena,
                    onMode = { modeArena = it },
                    arena = arena,
                    arenaHub = arenaHub,
                    arenaClient = app.arenaClient,
                    status = status,
                    table = table,
                    hubState = hubState,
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
    val cardMinHeight get() = if (tight) 92.dp else 120.dp
    val cardMaxHeight get() = if (tight) 116.dp else 140.dp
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
    arenaMode: Boolean,
    onMode: (Boolean) -> Unit,
    arena: ArenaClient.UiState,
    arenaHub: HubState?,
    arenaClient: ArenaClient,
    status: DittoStatus,
    table: TableClient.UiState,
    hubState: HubState?,
    client: TableClient,
    missingPermissions: List<String>,
    onRequestPermissions: () -> Unit,
    onOpenPresence: () -> Unit,
    onStartBot: (com.ditto.runeraid.bot.BotSkill, String, String?) -> Unit,
    onClearPlayers: () -> Unit,
    onOpenStats: (String) -> Unit,
) {
    val raidHost = hubState?.peers?.firstOrNull { it.peerKey == table.hostPeerKey }
    val connected = raidHost?.openTopics?.contains(StreamTopic.CTRL) == true
    val arenaPeer = arenaHub?.peers?.firstOrNull { it.peerKey == arena.opponent?.peerKey }
    val host = if (arenaMode) arenaPeer else raidHost
    // System Configuration: the cog; also 5 taps on the title within 3 s (the old BOT MODE shortcut) and the BOT badge.
    var showConfig by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(openConfigAtLaunch) }
    var titleTaps by remember { mutableStateOf(emptyList<Long>()) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Background).safeDrawingPadding()) {
        val screenW = constraints.maxWidth.toFloat()
        val screenH = constraints.maxHeight.toFloat()
        val layout = PlayerLayout.of(maxWidth, maxHeight)
        val width = maxWidth
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("RUNE RAID", color = Gold, style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.pointerInput(Unit) {
                        detectTapGestures {
                            val now = SystemClock.elapsedRealtime()
                            titleTaps = (titleTaps + now).filter { now - it <= 3_000 }
                            if (titleTaps.size >= 5) { titleTaps = emptyList(); showConfig = true }
                        }
                    })
                table.bot?.let { BotBadge(it.skill) { showConfig = true } }
                val phase = table.phase
                Spacer(Modifier.weight(1f))
                // Arena duel, or a Raid room in progress; the lobby's connection panel already shows the ping.
                val inRoom = connected && (table.raid?.monsters?.isNotEmpty() == true || table.roomIndex != null)
                if (arenaMode || inRoom) host?.rttMs?.let { Text("$it ms", color = Muted, fontFamily = Pixelify, fontSize = 12.sp) }
                // In the lobby: the way out sits next to the cog, always on screen.
                if (!arenaMode && connected && !inRoom && table.phase is TableClient.Phase.Connected) {
                    PixelButton("LEAVE", compact = true, tint = Color(0xFFFF7366), onClick = client::leave)
                }
                PresenceButton(onOpenPresence)
                CogButton { showConfig = true }
            }
            if (arena.phase == ArenaClient.Phase.Lobby && !(connected && !arenaMode)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ModeTile(!arenaMode, "RAID", "with a host", "mode_raid", Modifier.weight(1f)) { onMode(false) }
                    ModeTile(arenaMode, "ARENA", "1v1 · no host", "mode_arena", Modifier.weight(1f)) { onMode(true) }
                }
            }
            if (arenaMode) {
                ArenaScreen(arena, arenaClient, table, layout, width, Modifier.weight(1f), shelf, hasHero)
            } else if (connected && table.results != null) {
                val board = table.roomResults
                if (table.results!!.victory && board != null && board.lastRoom) {
                    // VICTORY: the boss room's results with the whole run's totals.
                    RoomResultsScreen(board, table, client, layout, Modifier.weight(1f)) {
                        table.runClaim?.let { ClaimCodeCard(it, layout.tight) }
                        Text("Waiting for the host to start the next raid…", color = Muted, fontSize = 14.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        PixelButton("LEAVE", compact = true, onClick = client::leave)
                    }
                } else {
                    ResultsPanel(table.results!!, Modifier.weight(1f), claim = table.runClaim, compact = layout.tight, onLeave = client::leave)
                }
            } else if (connected && table.roomResults != null && (table.raid?.monsters?.isNotEmpty() == true || table.roomIndex != null)) {
                RoomResultsScreen(table.roomResults!!, table, client, layout, Modifier.weight(1f)) {}
            } else if (connected && (table.raid?.monsters?.isNotEmpty() == true || table.roomIndex != null)) {
                Battle(table, client, screenH, layout, width, Modifier.weight(1f))
            } else if (connected && table.phase is TableClient.Phase.Connected) {
                LobbyScreen(table, host, layout.wide, Modifier.weight(1f), client.balance, onVote = client::voteDifficulty, onLeave = client::leave)
            } else {
                // Scrolls when the screen is short (cover screen, phone in landscape).
                Column(Modifier.weight(1f).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    JoinPanel(status, table, client, connected, host, shelf, hasHero)
                    (table.error ?: status.error)?.let { Text(it, color = Warn) }
                    if (missingPermissions.isNotEmpty()) {
                        Text("Missing: " + missingPermissions.joinToString { it.substringAfterLast('.') }, color = Warn)
                        Button(onClick = onRequestPermissions) { Text("Grant Bluetooth & nearby Wi-Fi") }
                    }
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
            SystemConfigContent(
                status, table, client, client.balance,
                peerCard = { host?.let { HostCard(it, if (arenaMode) "Opponent" else "Host") } },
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

@Composable
private fun JoinPanel(status: DittoStatus, table: TableClient.UiState, client: TableClient, connected: Boolean, host: HubPeer?,
                      shelf: @Composable () -> Unit, hasHero: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = table.code,
            onValueChange = client::setCode,
            placeholder = { Text("CODE") },
            singleLine = true,
            textStyle = MaterialTheme.typography.headlineMedium.copy(color = Gold, fontFamily = Pixelify, fontWeight = FontWeight.Black),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { client.join() }),
            modifier = Modifier.weight(1f),
        )
        PixelButton("JOIN", enabled = table.code.length == 4 && status.started && hasHero, compact = true, onClick = client::join)
    }
    Text(phaseText(status, table, host, connected), color = if (connected) Ok else TextColor, fontFamily = Pixelify)
    if (status.deviceCode.isNotEmpty()) {
        Text("THIS DEVICE · #${status.deviceCode}", color = Muted, fontFamily = Pixelify, fontSize = 11.sp,
            modifier = Modifier.semantics { contentDescription = "This device's code: ${status.deviceCode.toList().joinToString(" ")}" })
    }
    shelf()
    if (connected) Text("Waiting for the host to start the room…", color = Muted)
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
        items(Portraits.ids.size) { i ->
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

/** Raid / Arena tile: pixel-art icon; the selected one gets the gold hero-card frame, the other stays readable on dark stone. */
@Composable
private fun ModeTile(selected: Boolean, title: String, subtitle: String, icon: String, modifier: Modifier, onClick: () -> Unit) {
    val image = remember(icon) { Portraits.icon(icon) }
    Box(
        modifier
            .heightIn(min = 92.dp)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = "$title, $subtitle" },
    ) {
        if (selected) FramePanel("hero_card_frame", Modifier.matchParentSize())
        else Box(Modifier.matchParentSize().padding(6.dp).background(Panel, RoundedCornerShape(10.dp)).border(1.5.dp, Muted.copy(alpha = 0.35f), RoundedCornerShape(10.dp)))
        Row(
            // Inside the frame's border on the selected tile (≈21 dp at 0.5 dp per image pixel).
            Modifier.fillMaxWidth().padding(start = if (selected) 20.dp else 14.dp, end = if (selected) 20.dp else 10.dp, top = if (selected) 20.dp else 12.dp, bottom = if (selected) 20.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (image != null) {
                androidx.compose.foundation.Image(
                    bitmap = image, contentDescription = null, filterQuality = androidx.compose.ui.graphics.FilterQuality.None,
                    alpha = if (selected) 1f else 0.75f,
                    colorFilter = if (selected) null else androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(0.35f) }),
                    modifier = Modifier.size(40.dp),
                )
            }
            Column {
                Text(title, color = if (selected) Gold else TextColor, fontFamily = Pixelify, fontWeight = FontWeight.Black,
                    fontSize = 18.sp, maxLines = 1, softWrap = false)
                Text(subtitle, color = if (selected) TextColor else Muted, fontWeight = FontWeight.SemiBold, fontSize = 10.sp, maxLines = 1, softWrap = false)
            }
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
 * One column on a phone in portrait (and on a cover screen). When [layout] is wide, two columns: the
 * battlefield on the left, your side (feedback, HP, power, hand) on the right. Twin of
 * `PlayerView.battle` in RRNet.
 */
@Composable
private fun Battle(table: TableClient.UiState, client: TableClient, screenH: Float, layout: PlayerLayout,
                   width: androidx.compose.ui.unit.Dp, modifier: Modifier) {
    val raid = table.raid
    var selected by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Int?>(null) }
    var reviveHint by remember { mutableStateOf(false) }
    // A belt potion picked (by slot): the next party card tapped gets it.
    var selectedBelt by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Int?>(null) }
    // Dead: the player chose to keep watching (no "You died" panel).
    var watching by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    // Alive again (a new raid): the next death asks again.
    LaunchedEffect(table.me?.life) { if (table.me?.life != HeroLife.DEAD) watching = false }
    // Re-read predicted power ~10× a second so the bar refills smoothly between States.
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { delay(50); now = SystemClock.elapsedRealtime() } }
    val power = client.predictedPower(now)
    val isWarrior = table.classId == "warrior"
    val selectedCard = selected?.let { client.balance.cardByWireId(it) }
    // Short screens (a closed foldable) in one column, in rooms where warnings come: one feedback line and no idle
    // hint, for the whole room (so the hand doesn't jump with each telegraph); the monster art gets the height.
    val squeeze = layout.tight && !layout.wide && (table.roomKind == "elite" || table.roomKind == "boss")
    val me = table.me
    val down = me?.down == true
    // Where each monster tile and the monster row are (root pixels): a card dropped on a monster hits it.
    val monsterFrames = remember { androidx.compose.runtime.mutableStateMapOf<Int, androidx.compose.ui.geometry.Rect>() }
    var monsterRow by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    // A boss room: the boss's art height as measured (px); the other monsters' art is sized from it.
    var bossArtPx by remember { mutableStateOf(0) }
    // Where each party card is (root pixels, by slot): a support card dropped on one is played on them.
    val heroFrames = remember { androidx.compose.runtime.mutableStateMapOf<Int, androidx.compose.ui.geometry.Rect>() }
    // Bot mode: where the hand cards, belt potions, loot buttons and the catch bar are (root px), so the
    // bot's finger can act its moves out on them; and a frame clock for a smooth finger.
    val cardFrames = remember { androidx.compose.runtime.mutableStateMapOf<Int, androidx.compose.ui.geometry.Rect>() }
    val beltFrames = remember { androidx.compose.runtime.mutableStateMapOf<Int, androidx.compose.ui.geometry.Rect>() }
    val lootFrames = remember { androidx.compose.runtime.mutableStateMapOf<Int, androidx.compose.ui.geometry.Rect>() }
    var catchFrame by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var interruptFrame by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var battleOrigin by remember { mutableStateOf(Offset.Zero) }
    var frameNow by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    LaunchedEffect(table.botActive) {
        while (table.botActive) { androidx.compose.runtime.withFrameMillis { }; frameNow = SystemClock.elapsedRealtime() }
    }
    val gesture = if (table.botActive) table.botGestures.lastOrNull { frameNow in it.startMs..(it.releaseMs + FADE_MS) } else null
    // A tap stays on its button (an Interrupt names the monster, but the finger doesn't go there).
    fun gestureTarget(g: com.ditto.runeraid.bot.BotGesture): androidx.compose.ui.geometry.Rect? =
        if (g.kind == com.ditto.runeraid.bot.BotGesture.Kind.INTERRUPT) null
        else g.targetMonster?.let { monsterFrames[it] } ?: g.targetHero?.let { heroFrames[it] }
    fun gestureSource(g: com.ditto.runeraid.bot.BotGesture): androidx.compose.ui.geometry.Rect? = when (g.kind) {
        com.ditto.runeraid.bot.BotGesture.Kind.CARD -> cardFrames[g.wireId]
        com.ditto.runeraid.bot.BotGesture.Kind.POTION -> beltFrames[g.wireId]
        com.ditto.runeraid.bot.BotGesture.Kind.LOOT -> lootFrames[g.wireId]
        com.ditto.runeraid.bot.BotGesture.Kind.CATCH -> catchFrame
        com.ditto.runeraid.bot.BotGesture.Kind.INTERRUPT -> interruptFrame
        // The results screen's CONTINUE is drawn by RoomResultsScreen (its own finger), not here.
        com.ditto.runeraid.bot.BotGesture.Kind.CONTINUE_ROOM -> null
    }

    fun heroUnder(p: Offset): TableClient.HeroView? =
        raid?.heroes?.firstOrNull { heroFrames[it.slot]?.contains(p) == true }

    /** Whether a support card can be played on [h] (the same rule as picking them with a tap). */
    fun accepts(card: CardDef, h: TableClient.HeroView): Boolean {
        val isMe = h.slot == table.mySlot
        return when (card.target) {
            CardTarget.MONSTER -> false
            CardTarget.CASTER -> isMe
            CardTarget.ALLY -> !isMe && (if (card.revive) h.down else !h.down)
            CardTarget.ALLY_OR_SELF -> !h.down
        }
    }

    fun monsterUnder(p: Offset): Int? =
        raid?.monsters?.firstOrNull { it.alive && monsterFrames[it.index]?.contains(p) == true }?.index

    /** [x] (root px) as a share of the monster row, 0…1; clamped to the row in the wide layout. */
    fun rowFraction(x: Float): Float =
        if (monsterRow.width > 0f) ((x - monsterRow.left) / monsterRow.width).coerceIn(0f, 1f) else 0.5f

    /**
     * A card released at [p] (root px; unspecified for the accessibility action): attacks go to the
     * monster dropped on, else the one under the finger's place across the row; teammate cards need a
     * pick unless there's one teammate.
     */
    fun release(card: CardDef, p: Offset) {
        val living = raid?.monsters?.filter { it.alive }.orEmpty()
        when {
            card.isAttack -> {
                val x = if (p.isSpecified) rowFraction(p.x) else 0.5f
                val index = if (living.isEmpty() || card.targetsAll) null
                else (if (p.isSpecified) monsterUnder(p) else null) ?: living[(x * living.size).toInt().coerceIn(0, living.size - 1)].index
                client.cast(card, monster = index)
            }
            card.target == CardTarget.ALLY -> {
                val mates = table.teammates.filter { if (card.revive) it.down else !it.down }
                if (mates.size == 1) client.cast(card, heroSlot = mates[0].slot) else selected = card.wireId
            }
            else -> client.cast(card)
        }
    }

    // "ROOM 2/3 · ELITE · NORMAL" (the boss room: "BOSS · ROOM 3/3 · NORMAL"), the room clock (or ENRAGED!) and the score.
    @Composable
    fun RoomHeader() {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val room = "ROOM ${(table.roomIndex ?: 0) + 1}" + (if (table.roomCount > 0) "/${table.roomCount}" else "")
            val boss = table.roomKind == "boss"
            val difficulty = table.difficulty?.let { " · ${it.name}" } ?: ""
            val title = (if (boss) "BOSS · $room" else room + (if (table.roomKind == "normal") "" else " · ${table.roomKind.uppercase()}")) + difficulty
            Text(title, color = if (boss) Gold else if (table.roomKind == "elite") Warn else Muted,
                fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f))
            raid?.let { RoomClock(it, now) }
            Text("SCORE ${NumberText.grouped(raid?.score ?: 0)}", color = Gold, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
        }
    }

    // The room's telegraph: a full-width warning when it's on you (a slam: everyone), a thin line when
    // it's on a teammate; both carry the INTERRUPT button while your Interrupt is unused.
    @Composable
    fun Telegraph() {
        val r = raid ?: return
        val m = r.telegraph ?: return
        val ability = client.balance.ability(m.ability) ?: return
        val slam = ability.kind == com.ditto.runeraid.rules.AbilityKind.SLAM
        // A slam hits everyone; a charge warns in full only on the phone it's aimed at.
        val onMe = slam || (m.abilityTarget != null && m.abilityTarget == table.mySlot)
        val target = m.abilityTarget?.let { slot -> r.heroes.firstOrNull { it.slot == slot } }
        val alert = table.lastTargeted?.takeIf { it.monsterIndex == m.index }
        TelegraphBanner(m, r, ability.name, slam, ability.signature, com.ditto.runeraid.rules.AbilityText.counters(ability), onMe,
            targetLabel = target?.let { heroLabel(it, table.mySlot) } ?: "A HERO",
            damage = if (onMe) alert?.damage else null,
            // Off while a tap is in flight (InterruptGate): a double tap sends one Cast.
            interruptReady = r.interruptReady && !table.interruptPending, canAct = me?.down == false, now = now,
            pressed = gesture?.kind == com.ditto.runeraid.bot.BotGesture.Kind.INTERRUPT,
            onInterrupt = { client.interrupt(m.index) },
            onButtonFrame = { interruptFrame = it },
            // Short screens (a closed foldable's cover screen): the compact warning, so the monster art keeps its height.
            compact = layout.tight && !layout.wide)
    }

    // The monster row; its art takes the spare height (all of it in the wide layout).
    @Composable
    fun androidx.compose.foundation.layout.ColumnScope.Monsters() {
        val monsters = raid?.monsters.orEmpty()
        // The boss's tile is wider (and its art taller): drawn larger, as the host does.
        // In a boss room on a phone (one column), the others' art is capped at [BESIDE_BOSS] of the boss's
        // measured art, so the boss is drawn larger in every state, warnings included, whatever height is left.
        val bossRow = !layout.wide && monsters.size > 1 && monsters.any { it.boss }
        val density = androidx.compose.ui.platform.LocalDensity.current
        fun artMax(m: TableClient.MonsterView) = when {
            layout.wide -> androidx.compose.ui.unit.Dp.Infinity
            bossRow && !m.boss -> if (bossArtPx > 0) with(density) { bossArtPx.toDp() } * BESIDE_BOSS else BOSS_ART * BESIDE_BOSS
            monsters.size == 1 || m.boss -> 170.dp
            else -> 104.dp
        }
        Row(
            Modifier.weight(1f, fill = false).onGloballyPositioned { monsterRow = it.boundsInRootCompat() },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            monsters.forEach { m ->
                Box(Modifier.weight(if (m.boss && monsters.size > 1) BOSS_WEIGHT else 1f).onGloballyPositioned { monsterFrames[m.index] = it.boundsInRootCompat() }) {
                    val def = client.balance.monsters.firstOrNull { it.wireId == m.wireId }
                    val ability = if (m.telegraphing) client.balance.ability(m.ability) else null
                    val telegraph = ability?.let { a ->
                        val target = if (a.kind == com.ditto.runeraid.rules.AbilityKind.SLAM || m.abilityTarget == null) "ALL"
                        else if (m.abilityTarget == table.mySlot) "YOU" else "P${(m.abilityTarget ?: 0) + 1}"
                        TileTelegraph(a.name.uppercase(), a.signature, target, raid?.abilityMsLeft(m, now) ?: 0)
                    }
                    MonsterTile(m, def?.name ?: "—", isWarrior,
                        armed = selectedCard?.isAttack == true && !selectedCard.targetsAll && m.alive,
                        artMax = artMax(m),
                        onArtHeight = if (bossRow && m.boss) { px -> bossArtPx = px } else null,
                        // Own art (monster_<wireId>: castle and jungle monsters, Count Vharos, Gorrax, the Iron Tyrant), or a boss's borrowed art (balance `art`).
                        artWireId = def?.art?.let { client.balance.monster(it).wireId } ?: m.wireId,
                        telegraph = telegraph,
                        // Every tile keeps the telegraph line's height, so the one winding up (often the boss) keeps its art size.
                        reserveTelegraphLine = raid?.telegraph != null,
                        modifier = Modifier.fillMaxWidth()) {
                        val card = selectedCard
                        if (card != null && card.isAttack && m.alive) { client.cast(card, monster = m.index); selected = null }
                    }
                    PopLayer(table.pops.filter { it.target == TableClient.PopTarget.Monster(m.index) }, Modifier.matchParentSize())
                }
            }
        }
        if (raid?.cleared == true) Text("ROOM CLEARED", color = Ok, fontWeight = FontWeight.Bold, fontSize = 12.sp)
    }

    // The party (one row; two to a row in the wide layout's side column) and any loot.
    @Composable
    fun PartyAndLoot() {
        // Compact cards for the whole room where warnings come (elite and boss rooms) or potions lie on the floor, so
        // the monsters (and the boss) keep their art and the party doesn't jump with every telegraph.
        val compactParty = layout.tight || table.roomKind == "elite" || table.roomKind == "boss" || raid?.loot?.isNotEmpty() == true
        PartyStrip(raid?.heroes.orEmpty(), table.mySlot, compact = compactParty, columns = if (layout.wide) 2 else null,
            pops = table.pops,
            targetSlot = raid?.telegraph?.takeIf { client.balance.ability(it.ability)?.kind == com.ditto.runeraid.rules.AbilityKind.CHARGE }?.abilityTarget,
            armed = selectedBelt != null || (selectedCard != null && !selectedCard.isAttack && selectedCard.target != CardTarget.CASTER),
            onFrame = { slot, r -> heroFrames[slot] = r }) { slot ->
            val b = selectedBelt
            val belt = raid?.belt.orEmpty()
            if (b != null && b < belt.size) { client.useItem(belt[b], slot); selectedBelt = null; return@PartyStrip }
            val card = selectedCard ?: return@PartyStrip
            if (!card.isAttack) { client.cast(card, heroSlot = if (slot == table.mySlot) null else slot); selected = null }
        }
        val full = raid?.belt.orEmpty().size >= client.balance.raid.beltSlots
        // Two to a row; a Treasure room's floor (more than 4 potions) as short chips, 4 to a row, so the
        // potions don't take the monsters' art height on a phone.
        val loot = raid?.loot.orEmpty()
        val chips = !layout.wide && loot.size > 4
        val perRow = if (chips) 4 else 2
        loot.chunked(perRow).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(if (chips) 6.dp else 8.dp)) {
                row.forEach { item ->
                    Button(onClick = { client.claimLoot(item.lootId) }, enabled = !full && !down,
                        contentPadding = if (chips) androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp) else androidx.compose.material3.ButtonDefaults.ContentPadding,
                        modifier = Modifier.weight(1f).then(if (chips) Modifier.height(36.dp) else Modifier)
                            .onGloballyPositioned { lootFrames[item.lootId] = it.boundsInRootCompat() }) {
                        val label = if (chips) item.name.removeSuffix(" Potion").uppercase() else "GRAB ${item.name.uppercase()}"
                        Text(if (full) (if (chips) "FULL" else "BELT FULL") else label, fontWeight = FontWeight.Black, maxLines = 1,
                            fontSize = if (chips) 11.sp else androidx.compose.ui.unit.TextUnit.Unspecified,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }

    // Your belt: potions you grabbed, to use on anyone (tap one, then a party card, or drag it there).
    @Composable
    fun Belt() {
        val belt = raid?.belt.orEmpty()
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.zIndex(1f).graphicsLayer { alpha = if (down) 0.4f else 1f }) {
            Text("BELT", color = Muted, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            repeat(client.balance.raid.beltSlots) { i ->
                if (i < belt.size) {
                    val item = belt[i]
                    Box(Modifier.onGloballyPositioned { beltFrames[item] = it.boundsInRootCompat() }) {
                    BeltPotion(
                        name = client.balance.loot.firstOrNull { it.wireId == item }?.name ?: "Potion",
                        itemWireId = item, selected = selectedBelt == i, enabled = !down,
                        onTap = { selectedBelt = if (selectedBelt == i) null else i; selected = null },
                        onDrop = { p -> heroUnder(p)?.let { client.useItem(item, it.slot) } },
                        onUseOnSelf = { client.useItem(item, null) },
                    )
                    }
                } else {
                    Box(Modifier.size(width = 40.dp, height = 34.dp).border(1.5.dp, Muted.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                        .semantics { contentDescription = "Empty belt slot" })
                }
            }
        }
    }

    // The last cast and hit, HP and power.
    @Composable
    fun Vitals() {
        val hurt = table.lastHurt
        if (squeeze) {
            // One feedback line: whichever came last, the hit on you or your cast result (FeedbackLine).
            when (val line = com.ditto.runeraid.net.FeedbackLine.latest(hurt, table.lastResult)) {
                is com.ditto.runeraid.net.FeedbackLine.Line.Hurt -> Text(line.feedback.text, color = if (line.feedback.protected) Gold else Warn,
                    fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                is com.ditto.runeraid.net.FeedbackLine.Line.Cast -> Text(line.feedback.text,
                    color = if (line.feedback.combo) Ice else if (line.feedback.good) Gold else Warn,
                    fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                null -> {}
            }
        } else {
            table.lastResult?.let {
                Text(it.text, color = if (it.combo) Ice else if (it.good) Gold else Warn, fontWeight = FontWeight.Bold, fontSize = if (it.combo) 20.sp else 15.sp)
            }
            hurt?.let { Text(it.text, color = if (it.protected) Gold else Warn, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
        }
        me?.let { HeroHp(it, compact = squeeze) }
        if (me?.life == HeroLife.UNCONSCIOUS) {
            Text("You're down. ${(me.downMs + 999) / 1000} s for a teammate to save you.", color = Blood, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
        // "+6" for a moment when a room starts after the results (balance `raid.betweenRoomPower`).
        val refill = table.powerRefill?.takeIf { now - it.second < 2_500 }?.first
        PowerBar(power, client.balance.power.max, client.balance.heroClass(table.classId).powerName, powerColor(table.classId), compact = squeeze, refill = refill)
        if (me?.life != HeroLife.DEAD) Belt()
    }

    // The hint and the hand, a row of 4.
    @Composable
    fun Hand() {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (me?.life == HeroLife.DEAD) {
                if (!watching) DeadPanel(onWatch = { watching = true }, onLeave = client::leave)
                return@Row
            }
            val beltItem = selectedBelt?.let { raid?.belt?.getOrNull(it) }
            // Squeezed: no idle hint (it comes back while a card or potion is picked).
            if (squeeze && beltItem == null && selectedCard == null && !reviveHint) return@Row
            Text(
                beltItem?.let { item -> "${client.balance.loot.firstOrNull { it.wireId == item }?.name ?: "Potion"}: tap a party card" }
                    ?: selectedCard?.let { "${it.name}: tap ${CardText.targetHint(it)}" }
                    ?: if (reviveHint) "Revive: nobody is knocked down right now"
                    else "Drag a card up to cast · or tap a card, then its target",
                color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f),
            )
            val card = selectedCard
            if (card != null && (card.target == CardTarget.CASTER || card.target == CardTarget.ALLY_OR_SELF)) {
                Text("Cast on me", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp,
                    modifier = Modifier.clickable { client.cast(card); selected = null }.padding(6.dp))
            }
        }
        if (me?.life == HeroLife.DEAD) return
        val hand = raid?.hand.orEmpty().mapNotNull { id -> client.balance.cardByWireId(id)?.let { id to it } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = if (down) Modifier.semantics { contentDescription = "Knocked down" } else Modifier) {
            hand.forEach { (id, card) ->
                val botG = gesture?.takeIf { it.kind == com.ditto.runeraid.bot.BotGesture.Kind.CARD && it.wireId == id }
                val botDrag = botG?.let { g -> cardFrames[id]?.let { botCardDrag(g, frameNow, it, gestureTarget(g), density) } }
                CastableCard(
                    card = card,
                    summary = CardText.summary(card, client.balance.heal),
                    affordable = !down && card.cost <= power + 0.001,
                    lifted = selected == id || (botG != null && botPressing(botG, frameNow)),
                    botDrag = botDrag,
                    onFrame = { cardFrames[id] = it },
                    glowMatch = card.element != null && raid!!.monsters.any { it.alive && it.glow == card.element },
                    comboHint = raid!!.frozen && card.isAttack && card.element == Element.PHYSICAL,
                    minHeight = layout.cardMinHeight, maxHeight = layout.cardMaxHeight,
                    onTap = {
                        if (!down) {
                            if (card.revive && table.teammates.none { it.down }) { reviveHint = true; selected = null }
                            else { reviveHint = false; selected = if (selected == id) null else id }
                        }
                    },
                    dropTarget = { p -> if (card.isAttack) monsterUnder(p) != null else heroUnder(p) != null },
                    onCast = { p, _ ->
                        // A support card dropped on a party card is played on them (if it can be);
                        // anything else (a monster, a drag up or flick) goes through release().
                        val hero = if (!card.isAttack && p.isSpecified) heroUnder(p) else null
                        when {
                            down -> {}
                            hero == null -> release(card, p)
                            accepts(card, hero) -> { client.cast(card, heroSlot = if (hero.slot == table.mySlot) null else hero.slot); selected = null }
                        }
                    },
                    onAim = { x, y -> client.aim(rowFraction(x), y / screenH, card.wireId) },
                    onAimEnd = client::endAim,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    // One column on a phone in portrait (and on a cover screen). Wide: the monsters with your hand
    // right under them on the left (drag up to cast, as on a phone), you and the party on the right.
    Box(modifier.onGloballyPositioned { battleOrigin = it.positionInRoot() }) {
        if (layout.wide) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                // zIndex: a card dragged to the party passes over the right column, not under it.
                Column(Modifier.weight(1f).fillMaxHeight().zIndex(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // The monsters take what they need of the space above the hand (art at most
                    // square); the rest stays background, and the hand sits at the bottom.
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        RoomHeader()
                        Telegraph()
                        Monsters()
                    }
                    Hand()
                }
                Column(Modifier.width(layout.sideWidth(width)).fillMaxHeight().verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Vitals()
                    PartyAndLoot()
                }
            }
        } else {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RoomHeader()
                Telegraph()
                Monsters()
                PartyAndLoot()
                Vitals()
                Hand()
            }
        }
        table.pendingCatch?.let { pending ->
            Box(Modifier.fillMaxSize().onGloballyPositioned { catchFrame = it.boundsInRootCompat() }) { CatchOverlay(pending, now, client) }
        }
        // Bot mode: the finger acting out the bot's current move.
        gesture?.let { g ->
            val from = gestureSource(g)
            val finger = from?.let { botFingerAt(g, frameNow, it, gestureTarget(g), density) }?.minus(battleOrigin)
            val pressed = frameNow in g.startMs..g.releaseMs
            BotFingerLayer(finger, pressed, missed = !g.hit && frameNow >= g.releaseMs, modifier = Modifier.zIndex(5f))
        }
    }
}

/**
 * The room results between rooms (and VICTORY after the boss): the table with your row highlighted, your rank per
 * column, "n/4 ready", the seconds left and CONTINUE (dead heroes too). Cards, potions, loot and Interrupt are gone
 * until the next room; a heal catch already on its way can still be caught over the table. Twin of RRNet's
 * `RoomResultsPanel` (RoomResultsView.swift).
 */
@Composable
private fun RoomResultsScreen(board: com.ditto.runeraid.net.RoomResultsBoard, table: TableClient.UiState, client: TableClient,
                              layout: PlayerLayout, modifier: Modifier, footer: @Composable () -> Unit) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { delay(100); now = SystemClock.elapsedRealtime() } }
    val compact = layout.tight
    val heroes = table.raid?.heroes.orEmpty()
    val damage = board.rows.map { board.stats(it).damage }
    val healing = board.rows.map { board.stats(it).healing }
    val saves = board.rows.map { board.stats(it).saves }
    val dStars = com.ditto.runeraid.net.ResultsRanking.stars(damage)
    val hStars = com.ditto.runeraid.net.ResultsRanking.stars(healing)
    val sStars = com.ditto.runeraid.net.ResultsRanking.stars(saves)
    // Narrow number columns so hero names stay readable on a 360 dp phone.
    val statW = if (compact) 50.dp else 56.dp
    val readyW = if (compact) 22.dp else 26.dp
    // Bot mode: the finger taps CONTINUE (a gesture of kind CONTINUE_ROOM) and catches a heal in flight.
    var continueFrame by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var catchFrame by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var frameNow by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    LaunchedEffect(table.botActive) {
        while (table.botActive) { androidx.compose.runtime.withFrameMillis { }; frameNow = SystemClock.elapsedRealtime() }
    }
    val gesture = if (table.botActive) table.botGestures.lastOrNull { frameNow in it.startMs..(it.releaseMs + FADE_MS) } else null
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

    Box(modifier.fillMaxWidth().onGloballyPositioned { origin = it.positionInRoot() }) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth()
                    .background(Panel.copy(alpha = 0.94f), RoundedCornerShape(12.dp))
                    .border(2.dp, Gold.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                    .padding(if (compact) 10.dp else 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp),
            ) {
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
                        val seat = heroes.firstOrNull { it.slot == row.slot }
                        val mine = row.slot == table.mySlot
                        val color = SlotColors[row.slot % SlotColors.size]
                        val st = board.stats(row)
                        Row(
                            Modifier.fillMaxWidth()
                                .background(if (mine) color.copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.18f), RoundedCornerShape(6.dp))
                                .then(if (mine) Modifier.border(1.5.dp, color, RoundedCornerShape(6.dp)) else Modifier)
                                .padding(horizontal = 6.dp, vertical = if (compact) 2.dp else 4.dp)
                                .semantics(mergeDescendants = true) {
                                    contentDescription = "${if (mine) "You, " else ""}${seat?.name ?: "P${row.slot + 1}"}${if (seat?.bot == true) ", bot" else ""}: ${st.damage} damage, ${st.healing} healing, ${st.saves} saves"
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PortraitDot(seat?.portraitId ?: 1, if (compact) 22 else 26)
                                Text(seat?.name?.takeIf { it.isNotEmpty() } ?: "P${row.slot + 1}", color = color, fontFamily = Pixelify,
                                    fontWeight = FontWeight.Bold, fontSize = if (compact) 13.sp else 15.sp, maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            }
                            Stat(st.damage, dStars[i], statW)
                            Stat(st.healing, hStars[i], statW)
                            Stat(st.saves, sStars[i], statW * 0.8f)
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
                Text("${if (board.lastRoom) "RUN TIME" else "ROOM TIME"} ${roomClockText(if (board.lastRoom) board.runMs else board.roomMs)} · " +
                    "COMBOS ${NumberText.grouped(if (board.lastRoom) board.runCombos else board.combos)}",
                    color = Muted, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = if (compact) 12.sp else 14.sp, maxLines = 1)
                // Your rank per column: "#1 DAMAGE · #2 HEALING".
                val me = board.rows.indexOfFirst { it.slot == table.mySlot }
                // Only real ranks; nothing done, no line. (No BOT tag on phone rows: the name gets the room.)
                val rankLine = if (me >= 0) com.ditto.runeraid.net.ResultsRanking.rankLine(damage, healing, saves, me) else null
                if (rankLine != null) {
                    Text(rankLine,
                        color = Gold, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = if (compact) 13.sp else 15.sp, maxLines = 1)
                }
                if (!board.lastRoom) {
                    val secs = board.secondsLeft(now)
                    Text("${board.ready}/${board.needed} READY · $secs s", color = TextColor, fontFamily = Pixelify, fontWeight = FontWeight.Bold,
                        fontSize = if (compact) 13.sp else 16.sp)
                    val waiting = table.continueWaiting
                    PixelButton(if (waiting) "WAITING FOR OTHERS… ${board.ready}/${board.needed}" else "CONTINUE",
                        modifier = Modifier.onGloballyPositioned { continueFrame = it.boundsInRootCompat() },
                        enabled = table.canContinue, compact = compact,
                        forwardIcon = !waiting) { client.continueRoom() }
                }
                footer()
            }
        }
        table.pendingCatch?.let { pending ->
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(if (compact) 120.dp else 160.dp)
                .onGloballyPositioned { catchFrame = it.boundsInRootCompat() }) {
                CatchOverlay(pending, now, client)
            }
        }
        gesture?.let { g ->
            val from = when (g.kind) {
                com.ditto.runeraid.bot.BotGesture.Kind.CONTINUE_ROOM -> continueFrame
                com.ditto.runeraid.bot.BotGesture.Kind.CATCH -> catchFrame
                else -> null
            }
            val finger = from?.let { botFingerAt(g, frameNow, it, null, density) }?.minus(origin)
            BotFingerLayer(finger, pressed = frameNow in g.startMs..g.releaseMs, missed = !g.hit && frameNow >= g.releaseMs, modifier = Modifier.zIndex(5f))
        }
    }
}

/** Bounds in root pixels (a Rect the drop test can use). */
private fun androidx.compose.ui.layout.LayoutCoordinates.boundsInRootCompat(): androidx.compose.ui.geometry.Rect {
    val p = positionInRoot()
    return androidx.compose.ui.geometry.Rect(p.x, p.y, p.x + size.width, p.y + size.height)
}

/** A monster tile: art (with a glow in the weakness color), name, HP, weakness and status. Tap to aim the selected card. */
@Composable
private fun MonsterTile(m: TableClient.MonsterView, name: String, isWarrior: Boolean, armed: Boolean,
                        /** Tallest the art may grow; it shrinks (to 44 dp) when the screen is short. */
                        artMax: androidx.compose.ui.unit.Dp,
                        /** The sprite to draw: its own, or for a boss still borrowing art (balance `art`) that elite's. */
                        artWireId: Int = m.wireId,
                        /** The ability it's winding up, if any. */
                        telegraph: TileTelegraph? = null,
                        /** Another monster is winding up: keep an empty line where the telegraph would be. */
                        reserveTelegraphLine: Boolean = false,
                        /** The art's measured height (px), for the boss in a boss room (the others are sized from it). */
                        onArtHeight: ((Int) -> Unit)? = null,
                        modifier: Modifier, onTap: () -> Unit) {
    val glow = m.glow
    val art = remember(artWireId) { Portraits.monster(artWireId) }
    val winding = telegraph != null && m.alive
    Column(
        modifier = modifier
            .background(Panel, RoundedCornerShape(10.dp))
            // Each monster's own color (by position), matching the damage numbers it deals; orange while it winds up.
            .border(if (armed || winding) 3.dp else 2.dp, if (armed) Gold else if (winding) Warn else monsterColor(m.index), RoundedCornerShape(10.dp))
            .clickable(onClickLabel = "Cast the selected card at it", onClick = onTap)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val alpha = if (m.alive) 1f else 0.3f
        // Unbounded (wide layout): no taller than wide, so several monsters stay short tiles.
        val square = artMax == androidx.compose.ui.unit.Dp.Infinity
        Box(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 44.dp, max = artMax)
            .then(if (onArtHeight != null) Modifier.onSizeChanged { onArtHeight(it.height) } else Modifier)
            .then(if (square) Modifier.aspectRatio(1f) else Modifier), contentAlignment = Alignment.Center) {
            if (glow != null && m.alive) {
                Box(Modifier.fillMaxHeight(0.77f).aspectRatio(1f).background(
                    androidx.compose.ui.graphics.Brush.radialGradient(listOf(glow.color().copy(alpha = 0.55f), Color.Transparent)), CircleShape))
            }
            if (art != null) {
                androidx.compose.foundation.Image(
                    bitmap = art, contentDescription = null, filterQuality = androidx.compose.ui.graphics.FilterQuality.None,
                    colorFilter = if (m.frozen && m.alive) androidx.compose.ui.graphics.ColorFilter.tint(Ice.copy(alpha = 0.35f), androidx.compose.ui.graphics.BlendMode.SrcAtop) else null,
                    alpha = alpha, modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.fillMaxSize().padding(14.dp).background(Color.Gray.copy(alpha = 0.4f), RoundedCornerShape(8.dp)))
            }
        }
        // Beside the name, not on the art: the tag never covers the sprite and stays when the art shrinks.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (m.boss) BossTag()
            Text(name.uppercase(), color = (if (m.boss) Gold else TextColor).copy(alpha = if (m.alive) 1f else 0.5f), fontWeight = FontWeight.Bold,
                fontSize = 11.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        if (!(telegraph != null && m.alive) && reserveTelegraphLine) {
            Text(" ", fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 1)
        }
        if (telegraph != null && m.alive) {
            Text("${telegraph.name} ${telegraphSeconds(telegraph.msLeft)} · ${telegraph.target}",
                color = if (m.frozen) Ice else if (telegraph.signature) Gold else Warn, fontFamily = Pixelify,
                fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 1)
        }
        val hp by animateFloatAsState(m.hpPercent / 100f, label = "hp")
        Box(Modifier.fillMaxWidth().height(6.dp).background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(50))) {
            Box(Modifier.fillMaxWidth(hp).fillMaxHeight().background(Color(0xFFD94040), RoundedCornerShape(50)))
        }
        when {
            !m.alive -> Text("DEFEATED", color = Muted, fontWeight = FontWeight.Bold, fontSize = 10.sp)
            glow != null -> Text("WEAK: ${glow.label().uppercase()}", color = glow.color(), fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 1)
            // The boss skips this line: its art gets the height.
            !m.boss -> Text("no weakness showing", color = Muted, fontSize = 10.sp, maxLines = 1)
        }
        val tags = listOfNotNull(
            if (m.frozen) (if (isWarrior) "FROZEN · SHATTER IT" else "FROZEN") else null,
            if (m.poisoned) "POISON · FIRE = FLARE" else null,
            if (m.marked) "MARKED +50%" else null,
        )
        // The boss drops its combo hint while a warning is up: its art gets the height.
        if (m.alive && tags.isNotEmpty() && !(m.boss && reserveTelegraphLine)) {
            Text(tags.joinToString(" · "), color = if (m.frozen) Ice else if (m.marked) Gold else Element.POISON.color(),
                fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

/**
 * A PixelLab frame stretched to fill [modifier]'s size; corners and borders keep their pixels (9-slice).
 * [pixelDp] = dp per image pixel.
 */
@Composable
private fun FramePanel(id: String, modifier: Modifier, pixelDp: Float = 0.5f) {
    val panel = remember(id) { Portraits.panel(id) }
    if (panel == null) {
        Box(modifier.background(Panel, RoundedCornerShape(8.dp)))
        return
    }
    val (image, s) = panel
    Canvas(modifier) {
        val px = pixelDp * density
        val w = image.width; val h = image.height
        val srcX = intArrayOf(0, s.left, w - s.right, w)
        val srcY = intArrayOf(0, s.top, h - s.bottom, h)
        val dstX = floatArrayOf(0f, s.left * px, size.width - s.right * px, size.width)
        val dstY = floatArrayOf(0f, s.top * px, size.height - s.bottom * px, size.height)
        for (row in 0..2) for (col in 0..2) {
            val sw = srcX[col + 1] - srcX[col]; val sh = srcY[row + 1] - srcY[row]
            val dw = (dstX[col + 1] - dstX[col]).roundToInt(); val dh = (dstY[row + 1] - dstY[row]).roundToInt()
            if (sw <= 0 || sh <= 0 || dw <= 0 || dh <= 0) continue
            drawImage(
                image,
                srcOffset = IntOffset(srcX[col], srcY[row]), srcSize = androidx.compose.ui.unit.IntSize(sw, sh),
                dstOffset = IntOffset(dstX[col].roundToInt(), dstY[row].roundToInt()), dstSize = androidx.compose.ui.unit.IntSize(dw, dh),
                filterQuality = androidx.compose.ui.graphics.FilterQuality.None,
            )
        }
    }
}

/** Teammates (and you) as small character sheets in the PixelLab frame. Tap one to play the selected support card on them. */
@Composable
private fun PartyStrip(heroes: List<TableClient.HeroView>, mySlot: Int?, compact: Boolean = false,
                       /** Cards per row (the wide layout's side column uses 2); null keeps everyone on one row. */
                       columns: Int? = null,
                       /** Recent pops; each card shows its own. */
                       pops: List<TableClient.Pop> = emptyList(),
                       /** The hero a charge is winding up on: their card gets a TARGET! tag. */
                       targetSlot: Int? = null,
                       armed: Boolean,
                       /** Each card's bounds (root pixels, by slot), for dropping support cards on it. */
                       onFrame: (Int, androidx.compose.ui.geometry.Rect) -> Unit = { _, _ -> },
                       onTap: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        heroes.chunked(columns ?: heroes.size.coerceAtLeast(1)).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { h ->
                    Box(Modifier.weight(1f).onGloballyPositioned { onFrame(h.slot, it.boundsInRootCompat()) }) {
                        HeroCard(h, h.slot == mySlot, armed, compact, Modifier.fillMaxWidth()) { onTap(h.slot) }
                        if (h.slot == targetSlot && !h.down) TargetTag(Modifier.align(Alignment.TopCenter))
                        PopLayer(pops.filter { it.target == TableClient.PopTarget.Hero(h.slot) }, Modifier.matchParentSize())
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
private fun HeroCard(h: TableClient.HeroView, isMe: Boolean, armed: Boolean, compact: Boolean, modifier: Modifier, onTap: () -> Unit) {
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
            .semantics { contentDescription = "${if (isMe) "You" else "Player ${h.slot + 1}"}, ${h.classId}, $state" },
    ) {
        Box(Modifier.heroLifeFilter(h)) {
        if (compact) {
            FramePanel("hero_card_frame", Modifier.matchParentSize(), pixelDp = 0.2f)
            // Four to a row on a phone: a small portrait beside the slot and tags, then the HP on its own
            // full-width line ("213/360", "DYING 12s"), so nothing clips.
            Column(Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Box(contentAlignment = Alignment.BottomEnd) {
                        PortraitDot(h.portraitId, 20)
                        if (h.shielded) Text("◆", color = Gold, fontSize = 7.sp)
                    }
                    Text(if (isMe) "YOU" else "P${h.slot + 1}", color = SlotColors[h.slot % 4], fontWeight = FontWeight.Bold, fontSize = 10.sp,
                        maxLines = 1, softWrap = false)
                    if (h.bot) BotTag()
                    if (h.guarded) Text("⛨", color = Action, fontSize = 9.sp)
                    if (h.taunting) Text("!", color = Warn, fontWeight = FontWeight.Black, fontSize = 9.sp)
                }
                Text(when (h.life) { HeroLife.DEAD -> "DEAD"; HeroLife.UNCONSCIOUS -> "DYING ${(h.downMs + 999) / 1000}s"; else -> "${NumberText.grouped(h.hp)}/${NumberText.grouped(h.maxHp)}" }, color = if (h.down) Warn else TextColor,
                    fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 1, softWrap = false,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth())
                Box(Modifier.fillMaxWidth().height(5.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50))) {
                    Box(Modifier.fillMaxWidth(h.hpFraction.coerceIn(0f, 1f)).fillMaxHeight().background(if (h.hpFraction < 0.3f) Warn else Ok, RoundedCornerShape(50)))
                }
            }
        } else {
        FramePanel("hero_card_frame", Modifier.matchParentSize())
        Column(
            // Clear of the frame's border (42 / 51 / 47 image px at 0.5 dp per pixel).
            Modifier.fillMaxWidth().padding(start = 26.dp, end = 26.dp, top = 22.dp, bottom = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Box(contentAlignment = Alignment.BottomEnd) {
                PortraitDot(h.portraitId, 46)
                if (h.shielded) Text("◆", color = Gold, fontSize = 11.sp, modifier = Modifier.background(Background.copy(alpha = 0.85f), CircleShape).padding(2.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (isMe) "YOU" else "P${h.slot + 1}", color = SlotColors[h.slot % 4], fontWeight = FontWeight.Bold, fontSize = 11.sp)
                if (h.bot) BotTag()
            }
            Text(h.classId.replaceFirstChar { it.uppercase() }, color = Muted, fontSize = 9.sp)
            Box(Modifier.fillMaxWidth().height(5.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50))) {
                Box(Modifier.fillMaxWidth(h.hpFraction.coerceIn(0f, 1f)).fillMaxHeight().background(if (h.hpFraction < 0.3f) Warn else Ok, RoundedCornerShape(50)))
            }
            Text(when (h.life) { HeroLife.DEAD -> "DEAD"; HeroLife.UNCONSCIOUS -> "DYING ${(h.downMs + 999) / 1000}s"; else -> "${NumberText.grouped(h.hp)}/${NumberText.grouped(h.maxHp)}" }, color = if (h.down) Warn else TextColor,
                fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 9.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.height(12.dp)) {
                if (h.guarded) Text("⛨", color = Action, fontSize = 9.sp)
                if (h.taunting) Text("!", color = Warn, fontWeight = FontWeight.Black, fontSize = 9.sp)
            }
        }
        }
        }
        HeroLifeOverlay(h, compact)
    }
}

@Composable
private fun HeroHp(me: TableClient.HeroView, compact: Boolean = false) {
    val hp by animateFloatAsState(me.hpFraction.coerceIn(0f, 1f), label = "myhp")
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
            Box(Modifier.fillMaxWidth(hp).fillMaxHeight().background(if (me.hpFraction < 0.3f) Warn else Ok))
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

/** "Heal incoming": a timing bar with a sweet spot. Tap (or swipe up) while the marker is in the gold zone. */
@Composable
private fun CatchOverlay(pending: TableClient.PendingCatch, now: Long, client: TableClient) {
    val sweet = 0.6f
    val progress = (now - pending.receivedAtMs).toFloat() / maxOf(1, pending.windowMs)
    LaunchedEffect(progress >= 1f) { if (progress >= 1f) client.answerCatch(false, 0f) }
    fun resolve() {
        if (progress >= 1f) client.answerCatch(false, 0f)
        else client.answerCatch(true, (1f - kotlin.math.abs(progress - sweet) / 0.5f).coerceIn(0f, 1f))
    }
    Column(
        Modifier.fillMaxSize().background(Background.copy(alpha = 0.94f), RoundedCornerShape(14.dp))
            .clickable(onClickLabel = "Catch the heal") { resolve() }
            .pointerInput(pending.catchId) { detectDragGestures(onDragEnd = { resolve() }) { change, _ -> change.consume() } }
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text("HEAL INCOMING FROM P${pending.fromSlot + 1}", color = Ok, fontWeight = FontWeight.Black, fontSize = 18.sp)
        Text("✦", color = Gold, fontSize = 48.sp)
        BoxWithConstraints(Modifier.fillMaxWidth().height(14.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50))) {
            val w = maxWidth
            Box(Modifier.offset(x = w * (sweet - 0.1f)).size(w * 0.2f, 14.dp).background(Gold.copy(alpha = 0.7f), RoundedCornerShape(50)))
            Box(Modifier.offset(x = w * progress.coerceIn(0f, 1f)).size(4.dp, 14.dp).background(Color.White))
        }
        Text(CardText.healCatch(client.balance.heal), color = Muted, fontWeight = FontWeight.Bold, fontSize = 11.sp)
    }
}

@Composable
private fun PowerBar(value: Double, max: Int, name: String, color: Color, compact: Boolean = false, refill: Int? = null) {
    /** The power a new room just added after the results ("+6"). */
    @Composable
    fun Refill() {
        refill?.let { Text("+$it", color = Ok, fontFamily = Pixelify, fontWeight = FontWeight.Black, fontSize = 12.sp, maxLines = 1) }
    }
    @Composable
    fun Pips(modifier: Modifier) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(max) { i ->
                val fill = (value - i).coerceIn(0.0, 1.0).toFloat()
                Box(Modifier.weight(1f).height(12.dp).background(Color.Black.copy(alpha = 0.5f))) {
                    Box(Modifier.fillMaxWidth(fill).fillMaxHeight().background(color))
                }
            }
        }
    }
    val a11y = Modifier.semantics { contentDescription = "$name ${value.toInt()} of $max" }
    if (compact) {
        // One row (name, pips, numbers) for the squeezed layout on short screens.
        Row(a11y, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name.uppercase(), color = Muted, fontSize = 12.sp, maxLines = 1)
            Pips(Modifier.weight(1f))
            Refill()
            Text("${value.toInt()} / $max", color = color, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
        }
        return
    }
    Column(a11y, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row {
            Text(name.uppercase(), color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Refill()
            Spacer(Modifier.width(6.dp))
            Text("${value.toInt()} / $max", color = color, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 12.sp)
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
     * Called with the finger's position in root pixels (Offset.Unspecified from the accessibility
     * action) and whether it was released on a [dropTarget].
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
    /** Bot mode: the bot's finger is dragging this card this far (root px); null = not. */
    botDrag: Offset? = null,
    /** The card's bounds in root px, for the bot's finger. */
    onFrame: (androidx.compose.ui.geometry.Rect) -> Unit = {},
) {
    // The drag gesture below lives as long as the card's slot, so it reads the latest callbacks
    // (the monsters alive now, not when the card was first drawn).
    val currentDropTarget by androidx.compose.runtime.rememberUpdatedState(dropTarget)
    val currentOnCast by androidx.compose.runtime.rememberUpdatedState(onCast)
    val currentOnAim by androidx.compose.runtime.rememberUpdatedState(onAim)
    val currentOnAimEnd by androidx.compose.runtime.rememberUpdatedState(onAimEnd)
    var drag by remember { mutableStateOf(Offset.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var lastPointer by remember { mutableStateOf(Offset.Zero) }
    var lastTime by remember { mutableLongStateOf(0L) }
    var velocityY by remember { mutableStateOf(0f) }
    val castThresholdPx = with(androidx.compose.ui.platform.LocalDensity.current) { 90.dp.toPx() }
    val borderColor = when {
        lifted -> Gold
        comboHint -> Ice
        glowMatch -> card.element?.color() ?: Gold
        else -> Muted.copy(alpha = 0.4f)
    }
    val accent = card.element?.color() ?: Gold
    Column(
        modifier = modifier
            .zIndex(if (drag != Offset.Zero || botDrag != null) 1f else 0f) // the dragged card passes over its neighbours
            .onGloballyPositioned { onFrame(it.boundsInRootCompat()) }
            .offset { val d = botDrag ?: drag; IntOffset(d.x.roundToInt(), (d.y + if (lifted && botDrag == null) -36f else 0f).roundToInt()) }
            .heightIn(min = minHeight, max = maxHeight)
            .background(Panel, RoundedCornerShape(10.dp))
            .border(if (lifted || comboHint || glowMatch) 3.dp else 1.dp, borderColor, RoundedCornerShape(10.dp))
            .onGloballyPositioned { origin = it.positionInRoot() }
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
                        lastPointer = origin + change.position
                        aiming = true
                        currentOnAim(lastPointer.x, lastPointer.y)
                    },
                    onDragEnd = {
                        // Dropped on a target, or dragged up past the line / flicked up (onCast decides
                        // whether that's enough on its own).
                        val onTarget = currentDropTarget(lastPointer)
                        val flung = drag.y < -castThresholdPx || velocityY < -1500f
                        if (onTarget || flung) currentOnCast(lastPointer, onTarget)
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
            }
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val alpha = if (affordable) 1f else 0.45f
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(24.dp).background(Gold.copy(alpha = alpha), CircleShape), contentAlignment = Alignment.Center) {
                Text("${card.cost}", color = Background, fontWeight = FontWeight.Black, fontSize = 13.sp)
            }
            Spacer(Modifier.weight(1f))
            Text(card.element?.label()?.take(4) ?: if (card.isAttack) "Any" else "Aid", color = accent.copy(alpha = alpha), fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
        Text(card.name, color = TextColor.copy(alpha = alpha), fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 2)
        Spacer(Modifier.weight(1f))
        Text(summary, color = (if (card.isAttack) Muted else accent).copy(alpha = alpha), fontSize = 10.sp, maxLines = 3)
    }
}

private fun phaseText(status: DittoStatus, table: TableClient.UiState, host: HubPeer?, connected: Boolean): String =
    when (val phase = table.phase) {
        TableClient.Phase.Idle -> if (status.started) "Enter the code on the host screen." else "Starting Ditto…"
        is TableClient.Phase.LookingUp -> "Looking for table ${phase.code}…"
        is TableClient.Phase.Connecting -> if (connected) "Connected, waiting for Welcome…" else "Found the host, connecting…"
        is TableClient.Phase.Connected ->
            if (!connected || host == null) "Reconnecting…"
            else "Player ${phase.slot + 1} · ${host.rttMs?.let { "$it ms" } ?: "—"} · ${describeLinks(host.transports)}"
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

// ---------------- Arena (Phase 5) ----------------

@Composable
private fun ArenaScreen(arena: ArenaClient.UiState, client: ArenaClient, table: TableClient.UiState, layout: PlayerLayout,
                        width: androidx.compose.ui.unit.Dp, modifier: Modifier, shelf: @Composable () -> Unit, hasHero: Boolean) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { delay(100); now = SystemClock.elapsedRealtime() } }
    // The lobby scrolls when the screen is short (cover screen, phone in landscape).
    val lobbyScroll = androidx.compose.foundation.rememberScrollState()
    Column(modifier.then(if (arena.phase == ArenaClient.Phase.Lobby) Modifier.verticalScroll(lobbyScroll) else Modifier),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (val phase = arena.phase) {
            ArenaClient.Phase.Lobby -> ArenaLobby(arena, client, shelf, hasHero)
            is ArenaClient.Phase.Waiting -> WaitingCard("Match ${phase.matchId}", "Waiting for an opponent to join…", client::leave)
            is ArenaClient.Phase.Connecting -> WaitingCard("Opponent: ${arena.opponent?.name ?: "…"}", "Connecting peer to peer… (no host)", client::leave)
            is ArenaClient.Phase.Countdown -> {
                OpponentCard(arena, client, armed = false, onTap = {})
                Text("${maxOf(1, ((phase.untilMs - now + 999) / 1000).toInt())}", color = Gold, fontSize = 96.sp,
                    fontWeight = FontWeight.Black, fontFamily = Pixelify, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            ArenaClient.Phase.Live -> ArenaDuel(arena, client, table, layout, width, Modifier.weight(1f))
            is ArenaClient.Phase.Finished -> {
                Column(Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(top = if (layout.tight) 12.dp else 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val r = phase.result
                    Text(when (r) { com.ditto.runeraid.rules.ArenaResult.WIN -> "VICTORY"; com.ditto.runeraid.rules.ArenaResult.LOSE -> "DEFEAT"; else -> "DRAW" },
                        color = when (r) { com.ditto.runeraid.rules.ArenaResult.WIN -> Gold; com.ditto.runeraid.rules.ArenaResult.LOSE -> Warn; else -> TextColor },
                        fontSize = 48.sp, fontWeight = FontWeight.Black, fontFamily = Pixelify)
                    val me = arena.me; val o = arena.opponent
                    if (me != null && o != null) Text("You ${NumberText.grouped(me.hp)}/${NumberText.grouped(me.maxHp)} HP · ${o.name} ${NumberText.grouped(o.hp)}/${NumberText.grouped(o.maxHp)} HP", color = TextColor)
                    arena.claim?.let { ClaimCodeCard(it, layout.tight) }
                    Button(onClick = client::leave) { Text("Back to the lobby") }
                }
            }
        }
        arena.error?.let { Text(it, color = Warn, fontSize = 12.sp) }
    }
}

@Composable
private fun ArenaLobby(arena: ArenaClient.UiState, client: ArenaClient, shelf: @Composable () -> Unit, hasHero: Boolean) {
    val tableClient = (androidx.compose.ui.platform.LocalContext.current.applicationContext as RuneRaidApp).tableClient
    shelf()
    PixelButton("CREATE A 1V1 MATCH", Modifier.fillMaxWidth(), enabled = hasHero, onClick = client::create)
    Text("OPEN MATCHES NEARBY", color = Muted, style = MaterialTheme.typography.labelMedium)
    if (arena.openMatches.isEmpty()) Text("None yet. Create one, or wait for someone nearby to.", color = Muted)
    arena.openMatches.forEach { m ->
        Row(
            Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(10.dp)).clickable(onClickLabel = "Join") { client.join(m) }.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PortraitDot(m.creatorPortrait, 36)
            Column(Modifier.weight(1f)) {
                Text(m.creatorName, color = TextColor, fontWeight = FontWeight.Bold)
                Text("${m.creatorClass.replaceFirstChar { it.uppercase() }} · match ${m.matchId}", color = Muted, fontSize = 12.sp)
            }
            Text("Join", color = Gold, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun WaitingCard(title: String, detail: String, onCancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(12.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, color = Gold, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        Text(detail, color = TextColor)
        Button(onClick = onCancel) { Text("Cancel") }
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

@Composable
private fun OpponentCard(arena: ArenaClient.UiState, client: ArenaClient, armed: Boolean, modifier: Modifier = Modifier, onTap: () -> Unit) {
    val o = arena.opponent
    val incoming = client.incomingWarning()
    Column(
        modifier.fillMaxWidth().background(Panel, RoundedCornerShape(12.dp))
            .border(if (armed || incoming != null) 3.dp else 1.dp, if (armed) Gold else incoming?.let { it.element?.color() ?: Gold } ?: Muted.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .clickable(onClickLabel = "Cast the selected card", onClick = onTap).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(contentAlignment = Alignment.Center) {
                o?.glow?.let { Box(Modifier.size(66.dp).border(5.dp, it.color(), CircleShape)) }
                PortraitDot(o?.portraitId ?: 1, 54)
            }
            Column(Modifier.weight(1f)) {
                Text(o?.name ?: "Opponent", color = TextColor, fontWeight = FontWeight.Bold, maxLines = 1)
                Text((o?.classId ?: "").replaceFirstChar { it.uppercase() } + if (o?.shielded == true) " · SHIELDED" else "",
                    color = if (o?.shielded == true) Gold else Muted, fontSize = 12.sp)
                val glow = o?.glow
                if (glow != null) Text("WEAK: ${glow.label().uppercase()} ×3", color = glow.color(), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                else Text(if (o?.knockedOut == true) "KNOCKED OUT" else "no weakness showing", color = Muted, fontSize = 12.sp)
            }
            if (arena.phase == ArenaClient.Phase.Live) {
                val s = client.secondsLeft()
                Text("%d:%02d".format(s / 60, s % 60), color = TextColor, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            }
        }
        HpBar(o?.hp ?: 0, o?.maxHp ?: 1, Color(0xFFD94040))
        if (incoming != null) {
            Text("INCOMING! ${incoming.name}" + (incoming.element?.let { " (${it.label()})" } ?: ""), color = Background, fontWeight = FontWeight.Black,
                modifier = Modifier.background(incoming.element?.color() ?: Gold, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp))
        }
    }
}

@Composable
private fun HpBar(hp: Int, maxHp: Int, color: Color) {
    Column(Modifier.semantics { contentDescription = "${NumberText.grouped(hp)} of ${NumberText.grouped(maxHp)} HP" }) {
        Box(Modifier.fillMaxWidth().height(10.dp).background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(3.dp))) {
            Box(Modifier.fillMaxWidth(hp.coerceAtLeast(0) / maxOf(1, maxHp).toFloat()).fillMaxHeight().background(color, RoundedCornerShape(3.dp)))
        }
        Text("${NumberText.grouped(hp)} / ${NumberText.grouped(maxHp)} HP", color = Muted, fontSize = 10.sp, fontFamily = Pixelify, modifier = Modifier.align(Alignment.End))
    }
}

/**
 * The duel. One column on a phone; when [layout] is wide, the opponent and the feedback on the left
 * and your side (panel, hint, a 2 × 2 hand) on the right. Twin of `ArenaView.duel` in RRNet.
 */
@Composable
private fun ArenaDuel(arena: ArenaClient.UiState, client: ArenaClient, table: TableClient.UiState, layout: PlayerLayout,
                      width: androidx.compose.ui.unit.Dp, modifier: Modifier) {
    var selected by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Int?>(null) }
    // The opponent card on screen (root px): a card dropped on it is cast.
    var opponentFrame by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }

    @Composable
    fun Target() {
        OpponentCard(arena, client, armed = selected != null,
            modifier = Modifier.onGloballyPositioned { opponentFrame = it.boundsInRootCompat() }) {
            selected?.let { id -> client.balance.cardByWireId(id)?.let(client::cast) }
            selected = null
        }
    }

    @Composable
    fun Feedback() {
        arena.lastHitTaken?.let { Text(it.text, color = Warn, fontWeight = FontWeight.Bold) }
        arena.lastResult?.let { Text(it.text, color = if (it.good) Gold else Warn, fontWeight = FontWeight.Bold, fontSize = if (it.combo) 18.sp else 15.sp) }
    }

    @Composable
    fun MyPanel() {
        val me = arena.me ?: return
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PortraitDot(table.portraitId, 28)
            Text("YOU · ${table.classId.replaceFirstChar { it.uppercase() }}", color = TextColor, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
            if (me.glowing) Text("you're weak to ${me.weakness.label()} now", color = me.weakness.color(), fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
        HpBar(me.hp, me.maxHp, Ok)
        val tags = listOfNotNull(if (me.shielded) "SHIELD UP" else null, if (me.reflecting) "TAUNT: reflecting" else null,
            if (me.poisoned) "POISONED" else null, if (me.marked) "MARKED" else null)
        if (tags.isNotEmpty()) Text(tags.joinToString(" · "), color = if (me.poisoned || me.marked) Warn else Gold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
        PowerBar(me.powerMilli / 1000.0, client.balance.power.max, client.balance.heroClass(table.classId).powerName, powerColor(table.classId))
    }

    // The hint and the hand, a row of 4.
    @Composable
    fun Hand() {
        val me = arena.me ?: return
        Text(if (selected != null) "Now tap your opponent" else "Drag a card up at your opponent · or tap a card, then them",
            color = Muted, fontSize = 12.sp)
        val power = me.powerMilli / 1000.0
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            me.hand.mapNotNull { id -> client.balance.cardByWireId(id)?.let { id to it } }.forEach { (id, card) ->
                CastableCard(
                    card = card, summary = CardText.summary(card, client.balance.heal),
                    affordable = card.cost <= power + 0.001, lifted = selected == id,
                    glowMatch = card.element != null && arena.opponent?.glow == card.element, comboHint = false,
                    minHeight = layout.cardMinHeight, maxHeight = layout.cardMaxHeight,
                    onTap = { selected = if (selected == id) null else id },
                    dropTarget = { p -> opponentFrame.contains(p) },
                    onCast = { _, _ -> client.cast(card) },
                    onAim = { _, _ -> client.aim(card.wireId, 1f) },
                    onAimEnd = client::endAim,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    // One column on a phone. Wide: the opponent with your hand under it on the left (drag up at
    // them, as on a phone), you (panel, last hit and cast) on the right.
    if (layout.wide) {
        Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight().zIndex(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Target()
                Spacer(Modifier.weight(1f))
                Hand()
            }
            Column(Modifier.width(layout.sideWidth(width)).fillMaxHeight().verticalScroll(androidx.compose.foundation.rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MyPanel()
                Feedback()
            }
        }
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Target()
            Feedback()
            MyPanel()
            Hand()
        }
    }
}

// ---------------- Lobby (joined, waiting for the host to start) ----------------

/**
 * After joining, before the host starts the room: everyone at the table, your live connection to
 * the host, and a way out. Your hero is locked in (no shelf here). Twin of RRNet's LobbyView.
 */
@Composable
private fun LobbyScreen(table: TableClient.UiState, host: HubPeer?, wide: Boolean, modifier: Modifier,
                        balance: com.ditto.runeraid.rules.Balance, onVote: (Difficulty) -> Unit, onLeave: () -> Unit) {
    val heroes = table.raid?.heroes.orEmpty().sortedBy { it.slot }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { delay(500); now = SystemClock.elapsedRealtime() } }
    Column(modifier.then(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Text("LOBBY · TABLE ${table.code}", color = Gold, fontWeight = FontWeight.Bold, fontSize = 22.sp)
            // Event mode on the host: "Table 4 · DevCon".
            table.tableEventText?.let { Text(it, color = TextColor, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
            Text("Waiting for the host to start" + ".".repeat(((now / 500) % 4).toInt()), color = Muted, fontSize = 15.sp)
        }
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
            Text(if (fixed) "The host set this raid to ${table.difficulty?.name ?: "NORMAL"}; votes don't count."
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

/** A monster tile's telegraph line: the ability, its countdown, and who it's aimed at ("YOU", "P2" or "ALL"). */
private data class TileTelegraph(val name: String, val signature: Boolean, val target: String, val msLeft: Int)

/** "2.4s". */
private fun telegraphSeconds(ms: Int): String = String.format(java.util.Locale.US, "%.1fs", ms.coerceAtLeast(0) / 1000.0)

/** "1:05" (rounded up, so it reads 0:01 until the clock runs out). */
private fun roomClockText(ms: Int): String {
    val s = (ms.coerceAtLeast(0) + 999) / 1000
    return "${s / 60}:" + "%02d".format(s % 60)
}

/** "P2 MIRA" (a teammate) for warnings. */
private fun heroLabel(h: TableClient.HeroView, mySlot: Int?): String =
    if (h.slot == mySlot) "YOU" else "P${h.slot + 1}" + if (h.name.isEmpty()) "" else " " + h.name.uppercase()

/** The room clock in the room header, orange in the last 10 s; "ENRAGED!" (pulsing, blood red) once it ran out. */
@Composable
private fun RoomClock(raid: TableClient.RaidView, now: Long) {
    if (raid.enraged && !raid.cleared) {
        val on = (now / 333) % 2 == 0L
        Text("ENRAGED!", color = Blood.copy(alpha = if (on) 1f else 0.55f), fontFamily = Pixelify, fontWeight = FontWeight.Black, fontSize = 12.sp,
            maxLines = 1, modifier = Modifier.semantics { contentDescription = "The monsters are enraged" })
    } else if (raid.monsters.isNotEmpty() && raid.roomMsLeft > 0) {
        val ms = raid.roomMsLeftAt(now)
        Text(roomClockText(ms), color = if (ms <= 10_000) Warn else Muted, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 12.sp,
            maxLines = 1, modifier = Modifier.semantics { contentDescription = "${ms / 1000} seconds before the monsters enrage" })
    }
}

/**
 * The room's telegraph. On you (or a slam): a full-width warning with the ability, the countdown and
 * its sweep, the counters it accepts and the hit it would deal. On a teammate: one line. Both carry
 * the INTERRUPT button while your Interrupt is unused ("INTERRUPT USED" after).
 */
@Composable
private fun TelegraphBanner(m: TableClient.MonsterView, raid: TableClient.RaidView, name: String, slam: Boolean, signature: Boolean,
                            counters: String, onMe: Boolean, targetLabel: String, damage: Int?, interruptReady: Boolean, canAct: Boolean,
                            now: Long, pressed: Boolean, onInterrupt: () -> Unit, onButtonFrame: (androidx.compose.ui.geometry.Rect?) -> Unit,
                            compact: Boolean = false) {
    val ms = raid.abilityMsLeft(m, now)
    val color = if (m.frozen) Ice else if (signature) Gold else Warn
    val countdown = if (m.frozen) "FROZEN" else telegraphSeconds(ms)
    @Composable
    fun InterruptButton() {
        if (!interruptReady) {
            Text("INTERRUPT\nUSED", color = Muted, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 11.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.semantics { contentDescription = "Interrupt used" })
        } else if (canAct) {
            PixelButton("INTERRUPT", compact = true, tint = Warn, onClick = onInterrupt,
                modifier = Modifier.graphicsLayer { val k = if (pressed) 0.92f else 1f; scaleX = k; scaleY = k }
                    .onGloballyPositioned { onButtonFrame(it.boundsInRootCompat()) })
            // Gone: the bot finger mustn't aim at a stale place.
            DisposableEffect(Unit) { onDispose { onButtonFrame(null) } }
        }
    }
    if (onMe && compact) {
        // Short screens (PlayerLayout.tight, one column): two short rows with the INTERRUPT button beside both, so the
        // banner is no taller than the button. Twin of the Swift TelegraphBanner's compactFull.
        val title = if (slam) "${name.uppercase()} · EVERYONE" else "${name.uppercase()} ON YOU"
        val flash = ms < 1000 && (now / 83) % 2 == 0L
        val fraction = if (m.abilityWindupMs > 0) (ms.toFloat() / m.abilityWindupMs).coerceIn(0f, 1f) else 0f
        Row(
            Modifier.fillMaxWidth().background(if (flash) color.copy(alpha = 0.28f) else Panel, RoundedCornerShape(10.dp))
                .border(2.5.dp, color, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 5.dp)
                .semantics(mergeDescendants = true) { contentDescription = "Warning: $title, ${ms / 1000} seconds. Counters: $counters" },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WarnTriangle(color, 14)
                    Text(title, color = color, fontFamily = Pixelify, fontWeight = FontWeight.Black, fontSize = 15.sp, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(countdown, color = TextColor, fontFamily = Pixelify, fontWeight = FontWeight.Black, fontSize = 16.sp, maxLines = 1)
                }
                Box(Modifier.fillMaxWidth().height(4.dp).background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(50))) {
                    Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(color, RoundedCornerShape(50)))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(counters, color = Gold, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 2,
                        lineHeight = 12.sp, modifier = Modifier.weight(1f))
                    if (damage != null && damage > 0) {
                        Text("-${NumberText.grouped(damage)} HP", color = Muted, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 1)
                    }
                }
            }
            InterruptButton()
        }
    } else if (onMe) {
        val title = if (slam) "${name.uppercase()} · EVERYONE" else "${name.uppercase()} ON YOU"
        // The last second flashes.
        val flash = ms < 1000 && (now / 83) % 2 == 0L
        val fraction = if (m.abilityWindupMs > 0) (ms.toFloat() / m.abilityWindupMs).coerceIn(0f, 1f) else 0f
        // The title row spans the banner; the sweep, counters and the hit sit beside the INTERRUPT button.
        Column(
            Modifier.fillMaxWidth().background(if (flash) color.copy(alpha = 0.28f) else Panel, RoundedCornerShape(12.dp))
                .border(3.dp, color, RoundedCornerShape(12.dp)).padding(10.dp)
                .semantics(mergeDescendants = true) { contentDescription = "Warning: $title, ${ms / 1000} seconds. Counters: $counters" },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WarnTriangle(color, 18)
                // Wraps rather than drop "YOU" ("GLACIAL CRUSH ON YOU").
                Text(title, color = color, fontFamily = Pixelify, fontWeight = FontWeight.Black, fontSize = 19.sp, maxLines = 2,
                    lineHeight = 21.sp, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(countdown, color = TextColor, fontFamily = Pixelify, fontWeight = FontWeight.Black, fontSize = 20.sp, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.fillMaxWidth().height(6.dp).background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(50))) {
                        Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(color, RoundedCornerShape(50)))
                    }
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
            Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(10.dp))
                .border(1.5.dp, color.copy(alpha = 0.6f), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            WarnTriangle(color, 12)
            // Up to two lines, so a long name ("GLACIAL CRUSH ON P2 BOT ROGUE") fits beside the button.
            Text("${name.uppercase()} ON $targetLabel", color = color, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(countdown, color = TextColor, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
            InterruptButton()
        }
    }
}

/** A filled warning triangle with a "!" (the SF Symbol exclamationmark.triangle.fill on iOS). */
@Composable
private fun WarnTriangle(color: Color, sizeDp: Int) {
    Box(Modifier.size(sizeDp.dp), contentAlignment = Alignment.BottomCenter) {
        Canvas(Modifier.fillMaxSize()) {
            val path = Path().apply { moveTo(size.width / 2, 0f); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
            drawPath(path, color)
        }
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
    var on by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { while (true) { delay(333); on = !on } }
    Text("TARGET!", color = Background, fontFamily = Pixelify, fontWeight = FontWeight.Black, fontSize = 10.sp, maxLines = 1,
        modifier = modifier.offset(y = (-6).dp).background(if (on) Warn else Gold, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp).semantics { contentDescription = "Targeted" })
}
