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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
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

// Shared with CharacterScreens.kt.
val GoldPublic get() = Gold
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Debug: adb shell am start -n com.ditto.runeraid/com.ditto.runeraid.android.MainActivity \
        //   --es joinCode ABCD --es classId mage --ez autoPlay true --ez autoAim true --es transports ble|lan|p2p
        intent.getStringExtra("classId")?.let { app.tableClient.setClass(it) }
        // Debug: --es hero Name creates/selects a hero with that name (class from --es classId).
        intent.getStringExtra("hero")?.let { app.roster.announce(it, intent.getStringExtra("classId") ?: "warrior", Portraits.ids.random()) }
        intent.getStringExtra("joinCode")?.let { app.tableClient.setCode(it); app.tableClient.join() }
        if (intent.getBooleanExtra("autoAim", false)) app.tableClient.autoAim = true
        if (intent.getBooleanExtra("autoPlay", false)) { app.tableClient.autoPlay = true; app.arenaClient.autoPlay = true }
        // Debug: --es arena create|join starts an Arena match (join = the first open one).
        intent.getStringExtra("arena")?.let { modeArena = true; app.arenaClient.autoStart(it) }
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
        missing = DittoSyncPermissions(this).missingPermissions().toList()
        setContent {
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
                // Where this player is, for presence metadata `at` (drives how the mesh draws us).
                val inRoom = table.raid?.monsters?.isNotEmpty() == true || table.roomIndex != null
                val place = when {
                    arena.phase != ArenaClient.Phase.Lobby -> PlayerMetadata.Place.ARENA
                    table.phase is TableClient.Phase.Connected && inRoom -> PlayerMetadata.Place.RAID
                    table.phase is TableClient.Phase.Connected -> PlayerMetadata.Place.LOBBY
                    else -> PlayerMetadata.Place.MENU
                }
                LaunchedEffect(place) { app.dittoService.setPlace(place) }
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
                }
            }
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
) {
    val raidHost = hubState?.peers?.firstOrNull { it.peerKey == table.hostPeerKey }
    val connected = raidHost?.openTopics?.contains(StreamTopic.CTRL) == true
    val arenaPeer = arenaHub?.peers?.firstOrNull { it.peerKey == arena.opponent?.peerKey }
    val host = if (arenaMode) arenaPeer else raidHost
    var showNetwork by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Background).safeDrawingPadding()) {
        val screenW = constraints.maxWidth.toFloat()
        val screenH = constraints.maxHeight.toFloat()
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("RUNE RAID", color = Gold, style = MaterialTheme.typography.titleLarge)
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
                CogButton { showNetwork = true }
            }
            if (arena.phase == ArenaClient.Phase.Lobby && !(connected && !arenaMode)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ModeTile(!arenaMode, "RAID", "with a host", "mode_raid", Modifier.weight(1f)) { onMode(false) }
                    ModeTile(arenaMode, "ARENA", "1v1 · no host", "mode_arena", Modifier.weight(1f)) { onMode(true) }
                }
            }
            if (arenaMode) {
                ArenaScreen(arena, arenaClient, table, Modifier.weight(1f), shelf, hasHero)
            } else if (connected && (table.raid?.monsters?.isNotEmpty() == true || table.roomIndex != null)) {
                Battle(table, client, screenW, screenH, Modifier.weight(1f))
            } else if (connected && table.phase is TableClient.Phase.Connected) {
                LobbyScreen(table, host, Modifier.weight(1f), onLeave = client::leave)
            } else {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
    if (showNetwork) {
        // Network sheet (slides up; drag down or Close). Close saves and updates the Ditto transport config.
        androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = { showNetwork = false },
            // Opens full height (no half-open state).
            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Background,
        ) {
            NetworkSheetContent(status, table.transportsSetByHost, peerCard = { host?.let { HostCard(it, if (arenaMode) "Opponent" else "Host") } }) { set ->
                client.setLocalTransports(set)
                showNetwork = false
            }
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

@Composable
private fun Battle(table: TableClient.UiState, client: TableClient, screenW: Float, screenH: Float, modifier: Modifier) {
    val raid = table.raid
    var selected by remember { mutableStateOf<Int?>(null) }
    var reviveHint by remember { mutableStateOf(false) }
    // Re-read predicted power ~10× a second so the bar refills smoothly between States.
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { delay(50); now = SystemClock.elapsedRealtime() } }
    val power = client.predictedPower(now)
    val isWarrior = table.classId == "warrior"
    val selectedCard = selected?.let { client.balance.cardByWireId(it) }
    val me = table.me
    val down = me?.down == true

    /** A card dragged up: attacks go to the monster under the finger; teammate cards need a pick unless there's one teammate. */
    fun release(card: CardDef, x: Float) {
        val living = raid?.monsters?.filter { it.alive }.orEmpty()
        when {
            card.isAttack -> {
                val index = if (living.isEmpty() || card.targetsAll) null
                else living[(x * living.size).toInt().coerceIn(0, living.size - 1)].index
                client.cast(card, monster = index)
            }
            card.target == CardTarget.ALLY -> {
                val mates = table.teammates.filter { if (card.revive) it.down else !it.down }
                if (mates.size == 1) client.cast(card, heroSlot = mates[0].slot) else selected = card.wireId
            }
            else -> client.cast(card)
        }
    }

    Box(modifier) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row {
                val kind = if (table.roomKind == "normal") "" else " · ${table.roomKind.uppercase()}"
                Text("ROOM ${(table.roomIndex ?: 0) + 1}$kind", color = if (table.roomKind == "elite") Warn else Muted,
                    fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text("SCORE ${raid?.score ?: 0}", color = Gold, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val monsters = raid?.monsters.orEmpty()
                monsters.forEach { m ->
                    MonsterTile(m, client.balance.monsters.firstOrNull { it.wireId == m.wireId }?.name ?: "—", isWarrior,
                        armed = selectedCard?.isAttack == true && !selectedCard.targetsAll && m.alive,
                        large = monsters.size == 1, modifier = Modifier.weight(1f)) {
                        val card = selectedCard
                        if (card != null && card.isAttack && m.alive) { client.cast(card, monster = m.index); selected = null }
                    }
                }
            }
            if (raid?.cleared == true) Text("ROOM CLEARED", color = Ok, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            PartyStrip(raid?.heroes.orEmpty(), table.mySlot, armed = selectedCard != null && !selectedCard.isAttack && selectedCard.target != CardTarget.CASTER) { slot ->
                val card = selectedCard ?: return@PartyStrip
                if (!card.isAttack) { client.cast(card, heroSlot = if (slot == table.mySlot) null else slot); selected = null }
            }
            raid?.loot?.forEach { loot ->
                Button(onClick = { client.claimLoot(loot.lootId) }, modifier = Modifier.fillMaxWidth()) {
                    Text("GRAB ${loot.name.uppercase()}", fontWeight = FontWeight.Black)
                }
            }
            table.lastResult?.let {
                Text(it.text, color = if (it.combo) Ice else if (it.good) Gold else Warn, fontWeight = FontWeight.Bold, fontSize = if (it.combo) 20.sp else 15.sp)
            }
            table.lastHurt?.let { Text(it.text, color = if (it.protected) Gold else Warn, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
            me?.let { HeroHp(it) }
            PowerBar(power, client.balance.power.max, client.balance.heroClass(table.classId).powerName, powerColor(table.classId))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    selectedCard?.let { "${it.name}: tap ${CardText.targetHint(it)}" }
                        ?: if (reviveHint) "Revive: nobody is knocked down right now" else "Drag a card up to cast · or tap a card, then its target",
                    color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f),
                )
                val card = selectedCard
                if (card != null && (card.target == CardTarget.CASTER || card.target == CardTarget.ALLY_OR_SELF)) {
                    Text("Cast on me", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp,
                        modifier = Modifier.clickable { client.cast(card); selected = null }.padding(6.dp))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.then(if (down) Modifier.semantics { contentDescription = "Knocked down" } else Modifier)) {
                raid?.hand?.forEach { id ->
                    val card = client.balance.cardByWireId(id) ?: return@forEach
                    CastableCard(
                        card = card,
                        affordable = !down && card.cost <= power + 0.001,
                        lifted = selected == id,
                        glowMatch = card.element != null && raid.monsters.any { it.alive && it.glow == card.element },
                        comboHint = raid.frozen && card.isAttack && card.element == Element.PHYSICAL,
                        onTap = {
                            if (!down) {
                                if (card.revive && table.teammates.none { it.down }) { reviveHint = true; selected = null }
                                else { reviveHint = false; selected = if (selected == id) null else id }
                            }
                        },
                        onCast = { x -> if (!down) release(card, x / screenW) },
                        onAim = { x, y -> client.aim(x / screenW, y / screenH, card.wireId) },
                        onAimEnd = client::endAim,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        table.pendingCatch?.let { pending -> CatchOverlay(pending, now, client) }
    }
}

/** A monster tile: art (with a glow in the weakness color), name, HP, weakness and status. Tap to aim the selected card. */
@Composable
private fun MonsterTile(m: TableClient.MonsterView, name: String, isWarrior: Boolean, armed: Boolean, large: Boolean, modifier: Modifier, onTap: () -> Unit) {
    val glow = m.glow
    val art = remember(m.wireId) { Portraits.monster(m.wireId) }
    Column(
        modifier = modifier
            .background(Panel, RoundedCornerShape(10.dp))
            .border(if (armed) 3.dp else 1.5.dp, if (armed) Gold else (glow?.color() ?: Muted).copy(alpha = 0.6f), RoundedCornerShape(10.dp))
            .clickable(onClickLabel = "Cast the selected card at it", onClick = onTap)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val alpha = if (m.alive) 1f else 0.3f
        Box(Modifier.fillMaxWidth().height(if (large) 170.dp else 104.dp), contentAlignment = Alignment.Center) {
            if (glow != null && m.alive) {
                Box(Modifier.size(if (large) 130.dp else 80.dp).background(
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
        Text(name.uppercase(), color = TextColor.copy(alpha = if (m.alive) 1f else 0.5f), fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1)
        val hp by animateFloatAsState(m.hpPercent / 100f, label = "hp")
        Box(Modifier.fillMaxWidth().height(6.dp).background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(50))) {
            Box(Modifier.fillMaxWidth(hp).fillMaxHeight().background(Color(0xFFD94040), RoundedCornerShape(50)))
        }
        when {
            !m.alive -> Text("DEFEATED", color = Muted, fontWeight = FontWeight.Bold, fontSize = 10.sp)
            glow != null -> Text("WEAK: ${glow.label().uppercase()}", color = glow.color(), fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 1)
            else -> Text("no weakness showing", color = Muted, fontSize = 10.sp, maxLines = 1)
        }
        val tags = listOfNotNull(
            if (m.frozen) (if (isWarrior) "FROZEN · SHATTER IT" else "FROZEN") else null,
            if (m.poisoned) "POISON · FIRE = FLARE" else null,
            if (m.marked) "MARKED +50%" else null,
        )
        if (m.alive && tags.isNotEmpty()) {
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
private fun PartyStrip(heroes: List<TableClient.HeroView>, mySlot: Int?, armed: Boolean, onTap: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        heroes.forEach { h -> HeroCard(h, h.slot == mySlot, armed, Modifier.weight(1f)) { onTap(h.slot) } }
    }
}

@Composable
private fun HeroCard(h: TableClient.HeroView, isMe: Boolean, armed: Boolean, modifier: Modifier, onTap: () -> Unit) {
    Box(
        modifier
            .border(3.dp, if (armed) Gold else Color.Transparent, RoundedCornerShape(10.dp))
            .clickable(onClickLabel = "Play the selected card on them", onClick = onTap)
            .semantics { contentDescription = "${if (isMe) "You" else "Player ${h.slot + 1}"}, ${h.classId}, " + if (h.down) "knocked down" else "${h.hp} of ${h.maxHp} HP" },
    ) {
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
            Text(if (isMe) "YOU" else "P${h.slot + 1}", color = SlotColors[h.slot % 4], fontWeight = FontWeight.Bold, fontSize = 11.sp)
            Text(h.classId.replaceFirstChar { it.uppercase() }, color = Muted, fontSize = 9.sp)
            Box(Modifier.fillMaxWidth().height(5.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50))) {
                Box(Modifier.fillMaxWidth(h.hpFraction.coerceIn(0f, 1f)).fillMaxHeight().background(if (h.hpFraction < 0.3f) Warn else Ok, RoundedCornerShape(50)))
            }
            Text(if (h.down) "DOWN ${(h.downMs + 999) / 1000}s" else "${h.hp}/${h.maxHp}", color = if (h.down) Warn else TextColor,
                fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 9.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.height(12.dp)) {
                if (h.guarded) Text("⛨", color = Action, fontSize = 9.sp)
                if (h.taunting) Text("!", color = Warn, fontWeight = FontWeight.Black, fontSize = 9.sp)
            }
        }
    }
}

@Composable
private fun HeroHp(me: TableClient.HeroView) {
    Column(Modifier.semantics { contentDescription = if (me.down) "Knocked down" else "HP ${me.hp} of ${me.maxHp}" }, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row {
            Text(if (me.down) "KNOCKED DOWN · BACK IN ${(me.downMs + 999) / 1000} S" else "HP", color = if (me.down) Warn else Muted,
                fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text("${me.hp} / ${me.maxHp}", color = Ok, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
        val hp by animateFloatAsState(me.hpFraction.coerceIn(0f, 1f), label = "myhp")
        Box(Modifier.fillMaxWidth().height(10.dp).background(Color.Black.copy(alpha = 0.5f))) {
            Box(Modifier.fillMaxWidth(hp).fillMaxHeight().background(if (me.hpFraction < 0.3f) Warn else Ok))
        }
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
        Text("TAP OR SWIPE UP · MISS 15% · CATCH 30% · PERFECT 45%", color = Muted, fontWeight = FontWeight.Bold, fontSize = 11.sp)
    }
}

@Composable
private fun PowerBar(value: Double, max: Int, name: String, color: Color) {
    Column(Modifier.semantics { contentDescription = "$name ${value.toInt()} of $max" }, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row {
            Text(name.uppercase(), color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text("${value.toInt()} / $max", color = color, fontFamily = Pixelify, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(max) { i ->
                val fill = (value - i).coerceIn(0.0, 1.0).toFloat()
                Box(Modifier.weight(1f).height(12.dp).background(Color.Black.copy(alpha = 0.5f))) {
                    Box(Modifier.fillMaxWidth(fill).fillMaxHeight().background(color))
                }
            }
        }
    }
}

/** A card: drag it up past the line (or flick) to cast; tap to select, then tap the monster. */
@Composable
private fun CastableCard(
    card: CardDef,
    affordable: Boolean,
    lifted: Boolean,
    glowMatch: Boolean,
    comboHint: Boolean,
    onTap: () -> Unit,
    /** Called with the finger's x in root pixels (center of the card for accessibility). */
    onCast: (Float) -> Unit,
    onAim: (Float, Float) -> Unit,
    onAimEnd: () -> Unit,
    modifier: Modifier,
) {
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
            .offset { IntOffset(drag.x.roundToInt(), (drag.y + if (lifted) -36f else 0f).roundToInt()) }
            .heightIn(min = 120.dp, max = 140.dp)
            .background(Panel, RoundedCornerShape(10.dp))
            .border(if (lifted || comboHint || glowMatch) 3.dp else 1.dp, borderColor, RoundedCornerShape(10.dp))
            .onGloballyPositioned { origin = it.positionInRoot() }
            .pointerInput(card.wireId) {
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
                        onAim(lastPointer.x, lastPointer.y)
                    },
                    onDragEnd = {
                        // Drag up past the line, or flick up.
                        if (drag.y < -castThresholdPx || velocityY < -1500f) onCast(lastPointer.x)
                        drag = Offset.Zero
                        onAimEnd()
                    },
                    onDragCancel = { drag = Offset.Zero; onAimEnd() },
                )
            }
            .clickable(onClick = onTap)
            .semantics {
                contentDescription = "${card.name}, costs ${card.cost}, ${CardText.summary(card)}" +
                    if (affordable) "" else ", not enough power"
                customActions = listOf(CustomAccessibilityAction("Cast") { onCast(origin.x); true })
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
        Text(CardText.summary(card), color = (if (card.isAttack) Muted else accent).copy(alpha = alpha), fontSize = 10.sp, maxLines = 3)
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
private fun ArenaScreen(arena: ArenaClient.UiState, client: ArenaClient, table: TableClient.UiState, modifier: Modifier,
                        shelf: @Composable () -> Unit, hasHero: Boolean) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { delay(100); now = SystemClock.elapsedRealtime() } }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (val phase = arena.phase) {
            ArenaClient.Phase.Lobby -> ArenaLobby(arena, client, shelf, hasHero)
            is ArenaClient.Phase.Waiting -> WaitingCard("Match ${phase.matchId}", "Waiting for an opponent to join…", client::leave)
            is ArenaClient.Phase.Connecting -> WaitingCard("Opponent: ${arena.opponent?.name ?: "…"}", "Connecting peer to peer… (no host)", client::leave)
            is ArenaClient.Phase.Countdown -> {
                OpponentCard(arena, client, armed = false, onTap = {})
                Text("${maxOf(1, ((phase.untilMs - now + 999) / 1000).toInt())}", color = Gold, fontSize = 96.sp,
                    fontWeight = FontWeight.Black, fontFamily = Pixelify, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            ArenaClient.Phase.Live -> ArenaDuel(arena, client, table)
            is ArenaClient.Phase.Finished -> {
                Column(Modifier.fillMaxWidth().padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val r = phase.result
                    Text(when (r) { com.ditto.runeraid.rules.ArenaResult.WIN -> "VICTORY"; com.ditto.runeraid.rules.ArenaResult.LOSE -> "DEFEAT"; else -> "DRAW" },
                        color = when (r) { com.ditto.runeraid.rules.ArenaResult.WIN -> Gold; com.ditto.runeraid.rules.ArenaResult.LOSE -> Warn; else -> TextColor },
                        fontSize = 48.sp, fontWeight = FontWeight.Black, fontFamily = Pixelify)
                    val me = arena.me; val o = arena.opponent
                    if (me != null && o != null) Text("You ${me.hp}/${me.maxHp} HP · ${o.name} ${o.hp}/${o.maxHp} HP", color = TextColor)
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
private fun OpponentCard(arena: ArenaClient.UiState, client: ArenaClient, armed: Boolean, onTap: () -> Unit) {
    val o = arena.opponent
    val incoming = client.incomingWarning()
    Column(
        Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(12.dp))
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
    Column(Modifier.semantics { contentDescription = "$hp of $maxHp HP" }) {
        Box(Modifier.fillMaxWidth().height(10.dp).background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(3.dp))) {
            Box(Modifier.fillMaxWidth(hp.coerceAtLeast(0) / maxOf(1, maxHp).toFloat()).fillMaxHeight().background(color, RoundedCornerShape(3.dp)))
        }
        Text("$hp / $maxHp HP", color = Muted, fontSize = 10.sp, fontFamily = Pixelify, modifier = Modifier.align(Alignment.End))
    }
}

@Composable
private fun ArenaDuel(arena: ArenaClient.UiState, client: ArenaClient, table: TableClient.UiState) {
    var selected by remember { mutableStateOf<Int?>(null) }
    OpponentCard(arena, client, armed = selected != null) {
        selected?.let { id -> client.balance.cardByWireId(id)?.let(client::cast) }
        selected = null
    }
    arena.lastHitTaken?.let { Text(it.text, color = Warn, fontWeight = FontWeight.Bold) }
    arena.lastResult?.let { Text(it.text, color = if (it.good) Gold else Warn, fontWeight = FontWeight.Bold, fontSize = if (it.combo) 18.sp else 15.sp) }
    val me = arena.me ?: return
    val isWarrior = table.classId == "warrior"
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
    Text(if (selected == null) "Drag a card up at your opponent · or tap a card, then them" else "Now tap your opponent", color = Muted, fontSize = 12.sp)
    val power = me.powerMilli / 1000.0
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        me.hand.forEach { id ->
            val card = client.balance.cardByWireId(id) ?: return@forEach
            CastableCard(
                card = card, affordable = card.cost <= power + 0.001, lifted = selected == id,
                glowMatch = card.element != null && arena.opponent?.glow == card.element, comboHint = false,
                onTap = { selected = if (selected == id) null else id },
                onCast = { client.cast(card) },
                onAim = { _, y -> client.aim(card.wireId, 1f) },
                onAimEnd = client::endAim,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

// ---------------- Lobby (joined, waiting for the host to start) ----------------

/**
 * After joining, before the host starts the room: everyone at the table, your live connection to
 * the host, and a way out. Your hero is locked in (no shelf here). Twin of RRNet's LobbyView.
 */
@Composable
private fun LobbyScreen(table: TableClient.UiState, host: HubPeer?, modifier: Modifier, onLeave: () -> Unit) {
    val heroes = table.raid?.heroes.orEmpty().sortedBy { it.slot }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { delay(500); now = SystemClock.elapsedRealtime() } }
    Column(modifier.then(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Text("LOBBY · TABLE ${table.code}", color = Gold, fontWeight = FontWeight.Bold, fontSize = 22.sp)
            Text("Waiting for the host to start" + ".".repeat(((now / 500) % 4).toInt()), color = Muted, fontSize = 15.sp)
        }
        Text("ADVENTURERS · ${heroes.size}", color = Muted, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        // Always one row (a table seats up to 4); a full table uses compact cards.
        val compact = heroes.size >= 4
        Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
            heroes.forEach { h -> LobbyHeroCard(h, h.slot == table.mySlot, Modifier.weight(1f), compact) }
            repeat(maxOf(0, 3 - heroes.size)) { Spacer(Modifier.weight(1f)) }
        }
        Text("YOUR CONNECTION TO THE HOST", color = Muted, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        ConnectionPanel(host)
    }
}

@Composable
private fun LobbyHeroCard(h: TableClient.HeroView, isMe: Boolean, modifier: Modifier, compact: Boolean) {
    Box(modifier.semantics { contentDescription = (if (isMe) "You, " else "") + "${h.name}, ${h.classId}" }) {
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
