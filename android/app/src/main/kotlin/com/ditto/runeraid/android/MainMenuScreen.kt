package com.ditto.runeraid.android

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ditto.runeraid.net.MainMenu
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/**
 * The player's Main screen, under the launch splash and after it: the Kinbrava Mesh wordmark, the emblem, the menu
 * ([MainMenu.Item], each button with its pixel art) and this device's code, in one centred column over
 * [MainMenuBackground]. A phone on its side ([short]) puts the brand on the left and the menu on the right. It scrolls
 * when it doesn't fit. Settings and the Presence Viewer open only from here. Swift twin: `MainMenuView`.
 */
@Composable
fun MainMenuScreen(short: Boolean, tight: Boolean, deviceCode: String, modifier: Modifier = Modifier, onPick: (MainMenu.Item) -> Unit) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        // Tablets and unfolded foldables get the slightly larger art, as the splash does.
        val large = minOf(maxWidth, maxHeight) >= 600.dp
        val height = maxHeight
        if (short) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Brand(large, emblem = minOf(150.dp, height * 0.45f))
                    Footer(deviceCode)
                }
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Buttons(onPick)
                }
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = height),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
                Brand(large, emblem = if (large) 210.dp else if (tight) 120.dp else 160.dp)
                Buttons(onPick)
                Footer(deviceCode)
            }
        }
    }
}

/** "Kinbrava Mesh" (the wordmark lettering) over the emblem. */
@Composable
private fun Brand(large: Boolean, emblem: Dp) {
    val wordmark = remember { Portraits.branding("wordmark-stacked") }
    val art = remember { Portraits.branding("emblem") }
    Column(Modifier.clearAndSetSemantics { contentDescription = "Kinbrava Mesh"; heading() }, horizontalAlignment = Alignment.CenterHorizontally) {
        if (wordmark != null) {
            Image(wordmark, null, Modifier.width(if (large) 230.dp else 190.dp), contentScale = ContentScale.FillWidth, filterQuality = FilterQuality.None)
        } else {
            Text("Kinbrava Mesh", color = GoldPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, fontSize = 30.sp)
        }
        if (art != null) {
            // The emblem PNG has ~11% transparent margin top and bottom; pull the neighbours in.
            Image(art, null, Modifier.width(emblem).layout { measurable, constraints ->
                val p = measurable.measure(constraints)
                val trim = (p.height * 0.07f).toInt()
                layout(p.width, p.height - 2 * trim) { p.place(0, -trim) }
            }, contentScale = ContentScale.FillWidth, filterQuality = FilterQuality.None)
        }
    }
}

@Composable
private fun Buttons(onPick: (MainMenu.Item) -> Unit) {
    Column(Modifier.widthIn(max = 340.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MainMenu.Item.entries.forEach { item -> MenuButton(item) { onPick(item) } }
    }
}

/** One Main screen button: its pixel art, then its title, in the pixel button frame, full width. */
@Composable
private fun MenuButton(item: MainMenu.Item, onClick: () -> Unit) {
    val art = remember(item) { Portraits.icon(item.icon) }
    Box(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) {
            contentDescription = item.title
            if (!item.opens) stateDescription = "Not available yet"
        },
    ) {
        FramePanelPublic("button_frame", Modifier.matchParentSize(), pixelDp = 0.4f)
        Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // The art's slot is kept when the image is missing, so the titles stay in one column.
            Box(Modifier.size(38.dp)) {
                if (art != null) Image(art, null, Modifier.fillMaxSize(), filterQuality = FilterQuality.None)
            }
            Text(item.title, color = GoldPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold, fontSize = 18.sp,
                maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun Footer(deviceCode: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Tells devices apart in the mesh graph until a hero joins a lobby.
        if (deviceCode.isNotEmpty()) {
            Text("DEVICE CODE · #$deviceCode", color = MutedPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                modifier = Modifier.semantics { contentDescription = "This device's code: ${deviceCode.toList().joinToString(" ")}" })
        }
        DittoCredit()
    }
}

/**
 * The Main screen's backdrop: the menu art (art/menu, `background_menu.png`) filling the window under a dark scrim so
 * the gold buttons and the brand read; the splash's navy glow when the art isn't installed. Opaque: a solid colour is
 * drawn first (guide 02: a gradient as the first drawing costs GPU time). Nothing here moves.
 */
@Composable
fun MainMenuBackground(modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    var image by remember { mutableStateOf(RoomBackgrounds.loaded(MENU_ART)) }
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) {
        // UNDISPATCHED: the hold counts this screen as a user in this same frame, as the fight's backdrop does.
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { RoomBackgrounds.hold(context, MENU_ART) { image = it } }
        onDispose { job.cancel() }
    }
    BoxWithConstraints(modifier.fillMaxSize().background(BackgroundPublic).clipToBounds().clearAndSetSemantics { }) {
        val art = image
        if (art != null) {
            Image(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.None)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                0f to Color.Black.copy(alpha = 0.5f), 0.5f to Color.Black.copy(alpha = 0.65f), 1f to Color.Black.copy(alpha = 0.8f))))
        } else {
            val w = constraints.maxWidth.toFloat()
            val h = constraints.maxHeight.toFloat()
            Box(Modifier.fillMaxSize().background(Brush.radialGradient(
                0f to Color(0xFF14213D), 0.55f to Color(0xFF070B14), 1f to Color.Black,
                center = Offset(w * 0.5f, h * 0.45f), radius = maxOf(w, h) * 0.75f)))
        }
    }
}

/** The menu backdrop's id among the installed backgrounds (`background_menu.png`). */
private const val MENU_ART = "menu"
