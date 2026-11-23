package com.ditto.runeraid.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.ditto.runeraid.net.TableClient
import com.ditto.runeraid.rules.HeroLife
import com.ditto.runeraid.rules.NumberText
import kotlin.math.roundToInt

/**
 * A hero card's content under its life state: grey for unconscious, dead and disconnected heroes, and
 * semi-transparent for dead and disconnected ones (the name and portrait still show). Twin of the
 * content half of RRNet's `HeroLifeLook`.
 */
fun Modifier.heroLifeFilter(h: TableClient.HeroView): Modifier {
    val grey = h.life != HeroLife.UP || h.away
    if (!grey) return this
    return this then if (h.life == HeroLife.DEAD || h.away) FadedGreyLayer else GreyLayer
}

/** Saturation 0: the grey of a hero who is down, dead or away. */
private val GreyFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

// The content in one layer drawn through the grey (and faded) paint: the same picture as a saveLayer around the content,
// but the layer's own (a RenderNode compositing layer, kept while the card doesn't change) and made once, not per frame.
private val GreyLayer = Modifier.graphicsLayer { colorFilter = GreyFilter }
private val FadedGreyLayer = Modifier.graphicsLayer { colorFilter = GreyFilter; alpha = 0.45f }

/** The unconscious fill's gradient, top to bottom. */
private val UnconsciousFill = listOf(BloodPublic.copy(alpha = 0.7f), BloodPublic.copy(alpha = 0.45f))

/**
 * Over a hero card: unconscious (red filling from the top over the revive window, seconds left), dead
 * (a big skull), disconnected (a golden protection bubble, "DISCONNECTED", then "AWAY"). Twin of the
 * overlay half of RRNet's `HeroLifeLook`.
 */
@Composable
fun BoxScope.HeroLifeOverlay(h: TableClient.HeroView, compact: Boolean) {
    val shape = RoundedCornerShape(10.dp)
    when {
        h.life == HeroLife.UNCONSCIOUS -> {
            val left = if (h.reviveWindowMs > 0) (h.downMs.toFloat() / h.reviveWindowMs).coerceIn(0f, 1f) else 0f
            // The red fill from the top, drawn (no layout pass as it grows): the box `fillMaxHeight(1 - left)` was, in
            // whole pixels, its gradient over its own height, its corners the card's.
            Box(Modifier.matchParentSize().drawBehind {
                val fillH = (size.height * (1f - left)).roundToInt().toFloat()
                if (fillH <= 0f) return@drawBehind
                val r = minOf(10.dp.toPx(), size.width / 2f, fillH / 2f)
                drawRoundRect(Brush.verticalGradient(UnconsciousFill, startY = 0f, endY = fillH), size = Size(size.width, fillH),
                    cornerRadius = CornerRadius(r))
            })
            Pill("${(h.downMs + 999) / 1000}s", TextColorPublic, Color.Black.copy(alpha = 0.7f), compact, Modifier.align(Alignment.Center))
        }
        h.life == HeroLife.DEAD ->
            PixelSkull(Modifier.align(Alignment.Center).size(if (compact) 30.dp else 60.dp).graphicsLayer { alpha = 0.9f })
        h.away -> {
            if (h.shieldMs > 0) {
                Box(Modifier.matchParentSize().background(
                    Brush.radialGradient(listOf(GoldPublic.copy(alpha = 0.0f), GoldPublic.copy(alpha = 0.28f))), shape))
            }
            Pill(if (h.shieldMs > 0) "DISCONNECTED" else "AWAY", BackgroundPublic, GoldPublic, compact, Modifier.align(Alignment.Center))
        }
    }
}

@Composable
private fun Pill(text: String, fg: Color, bg: Color, compact: Boolean, modifier: Modifier) {
    Text(text, color = fg, fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold, fontSize = if (compact) 9.sp else 11.sp, maxLines = 1,
        modifier = modifier.background(bg, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
}

private val SkullRows = listOf(
    "................",
    "................",
    "....########....",
    "...##########...",
    "..############..",
    "..############..",
    "..##XXX##XXX##..",
    "..##XXX##XXX##..",
    "..##XXX##XXX##..",
    "...####XX####...",
    "...##########...",
    ".....#X##X#.....",
    ".....######.....",
    "................",
    "................",
    "................",
)

/** A 16 × 16 pixel skull (dead heroes). Twin of RRNet's `PixelSkull`. */
@Composable
fun PixelSkull(modifier: Modifier = Modifier) {
    // The same cells as before, as three paths built once per size (three draws instead of one per cell).
    Spacer(modifier.drawWithCache {
        val cell = minOf(size.width, size.height) / 16f
        val shadow = Path(); val bone = Path(); val holes = Path()
        // A one-cell drop shadow, then the skull.
        SkullRows.forEachIndexed { y, row ->
            row.forEachIndexed { x, ch ->
                if (ch == '#') shadow.addRect(Rect(Offset(x * cell + cell * 0.25f, y * cell + cell * 0.5f), Size(cell + 0.5f, cell + 0.5f)))
                // Each cell overlapped its right and lower neighbours by half a pixel and was drawn in reading order,
                // so the eyes (all inside the skull) cover exactly their cells and the bone everything else.
                if (ch != '.') bone.addRect(Rect(Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f)))
                if (ch == 'X') holes.addRect(Rect(Offset(x * cell, y * cell), Size(cell, cell)))
            }
        }
        onDrawBehind {
            drawPath(shadow, Color.Black)
            drawPath(bone, TextColorPublic)
            drawPath(holes, BackgroundPublic)
        }
    })
}

/**
 * One potion in the belt: tap to pick it (then tap a party card), or drag it onto a party card
 * ([onDrop] gets the release point in root pixels). Health Potion red, Surge Potion gold.
 */
@Composable
fun BeltPotion(name: String, itemWireId: Int, selected: Boolean, enabled: Boolean,
               onTap: () -> Unit, onDrop: (Offset) -> Unit, onUseOnSelf: () -> Unit,
               /** A phone on its side: the smaller slot beside the You card. */
               compact: Boolean = false,
               /** True while it's being dragged, false when let go: the party and the You card light up meanwhile. */
               onDragging: (Boolean) -> Unit = {}) {
    val color = if (itemWireId == 601) BloodPublic else GoldPublic
    var drag by remember { mutableStateOf(Offset.Zero) }
    // Where the slot is, read when a finger moves it (a plain field: layout passes write no state).
    val origin = remember { FrameSlot() }
    var last by remember { mutableStateOf(Offset.Zero) }
    // Read in composition only as "is it being dragged", so a moving potion doesn't recompose every drag event.
    val dragging by remember { androidx.compose.runtime.derivedStateOf { drag != Offset.Zero } }
    val currentDrop by rememberUpdatedState(onDrop)
    val currentDragging by rememberUpdatedState(onDragging)
    Box(
        Modifier
            .zIndex(if (dragging) 2f else 0f)
            .offset { IntOffset(drag.x.roundToInt(), drag.y.roundToInt()) }
            .size(if (compact) BELT_SLOT_COMPACT else BELT_SLOT)
            .then(if (selected) Modifier.border(3.dp, GoldPublic, RoundedCornerShape(6.dp)) else Modifier)
            .onPlaced { origin.coords = it }
            .then(if (!enabled) Modifier else Modifier.pointerInput(itemWireId) {
                try {
                    detectDragGestures(
                        onDragStart = { currentDragging(true) },
                        onDrag = { change, amount -> change.consume(); drag += amount; last = (origin.coords?.takeIf { it.isAttached }?.positionInRoot() ?: Offset.Zero) + change.position },
                        onDragEnd = { currentDrop(last); drag = Offset.Zero; currentDragging(false) },
                        onDragCancel = { drag = Offset.Zero; currentDragging(false) },
                    )
                } finally {
                    // A fold or rotation mid-drag cancels this without onDragEnd: the targets stop lighting.
                    currentDragging(false)
                }
            })
            .clickable(enabled = enabled, onClickLabel = "Pick it, then tap a party card", onClick = onTap)
            .semantics {
                contentDescription = name
                customActions = listOf(CustomAccessibilityAction("Use on yourself") { onUseOnSelf(); true })
            },
        contentAlignment = Alignment.Center,
    ) {
        // The pixel slot frame (as the loot buttons), the flask on it.
        FramePanelPublic("button_frame", Modifier.matchParentSize(), 0.3f)
        PixelFlask(color, Modifier.size(18.dp))
    }
}

/** A pixel flask: neck and body in the potion's [color] (Health red, Surge gold). The belt and the TREASURE row. */
@Composable
fun PixelFlask(color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val c = size.width / 6f
        drawRect(TextColorPublic, Offset(2 * c, 0f), Size(2 * c, c))
        drawRect(color, Offset(2 * c, c), Size(2 * c, 1.5f * c))
        drawRect(color, Offset(0.5f * c, 2.5f * c), Size(5 * c, 3.5f * c))
    }
}

/** One belt slot (the empty ones too). RRNet's `BeltPotion.size` / `compactSize`. */
val BELT_SLOT = androidx.compose.ui.unit.DpSize(40.dp, 36.dp)
val BELT_SLOT_COMPACT = androidx.compose.ui.unit.DpSize(32.dp, 32.dp)

/** Dead: keep watching the raid (no hand) or leave for the menu. Twin of RRNet's `DeadPanel`. */
@Composable
fun DeadPanel(onWatch: () -> Unit, onLeave: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(PanelPublic, RoundedCornerShape(12.dp)).border(2.dp, BloodPublic, RoundedCornerShape(12.dp)).padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PixelSkull(Modifier.size(40.dp))
            Text("YOU DIED", color = BloodPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, fontSize = 26.sp)
        }
        Text("Nobody saved you in time. Watch the rest of the raid, or leave.", color = TextColorPublic, fontFamily = PixelifyPublic,
            fontSize = 14.sp, textAlign = TextAlign.Center)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PixelButton("WATCH", compact = true, onClick = onWatch)
            PixelButton("LEAVE", compact = true, tint = BloodPublic, onClick = onLeave)
        }
    }
}

/** The raid is over: defeat (nobody left standing) or ended by the host. Twin of RRNet's `ResultsPanel`. */
@Composable
fun ResultsPanel(results: TableClient.RaidResults, modifier: Modifier, claim: com.ditto.runeraid.stats.LocalClaim? = null,
                 compact: Boolean = false,
                 /** A phone on its side: the outcome on the left, the prize code on the right, each scrolling. */
                 twoColumns: Boolean = false, onLeave: () -> Unit) {
    if (twoColumns && claim != null) {
        androidx.compose.foundation.layout.Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(androidx.compose.foundation.rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
                ResultsOutcome(results, compact = true, small = true)
                Text("Waiting for the host to start the next raid…", color = MutedPublic, fontFamily = PixelifyPublic, fontSize = 14.sp,
                    textAlign = TextAlign.Center)
                PixelButton("LEAVE", compact = true, onClick = onLeave)
            }
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(androidx.compose.foundation.rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally) {
                ClaimCodeCard(claim, compact = true)
            }
        }
        return
    }
    Column(modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(if (compact) 8.dp else 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 14.dp)) {
        ResultsOutcome(results, compact)
        claim?.let { ClaimCodeCard(it, compact) }
        Text("Waiting for the host to start the next raid…", color = MutedPublic, fontFamily = PixelifyPublic, fontSize = 14.sp)
        PixelButton("LEAVE", compact = true, onClick = onLeave)
    }
}

/** Crown or skull, the title, rooms cleared and the score. */
@Composable
private fun ResultsOutcome(results: TableClient.RaidResults, compact: Boolean,
                           /** A phone on its side: smaller, so LEAVE fits under it without scrolling. */
                           small: Boolean = false) {
        val line = if (small) 16.sp else 20.sp
        val icon = if (small) 36.dp else if (compact) 48.dp else 72.dp
        if (results.victory) PixelCrown(Modifier.size(icon))
        else if (results.defeat) PixelSkull(Modifier.size(icon))
        Text(results.title, color = if (results.defeat) BloodPublic else GoldPublic,
            fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, fontSize = if (small) 26.sp else if (compact) 30.sp else 40.sp)
        if (results.victory) {
            Text("The boss is defeated!", color = GoldPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold, fontSize = line)
        }
        Text("Rooms cleared: ${results.roomsCleared}" + (if (results.roomCount > 0) "/${results.roomCount}" else ""), color = TextColorPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold, fontSize = line)
        Text("Score: ${NumberText.grouped(results.score)}", color = GoldPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold, fontSize = line)
}

/** A 16 × 16 pixel crown (victory, the boss tag). Twin of RRNet's `PixelCrown`. */
private val CrownRows = listOf(
    "................",
    "................",
    "................",
    "..#....##....#..",
    "..##..####..##..",
    "..###.####.###..",
    "..############..",
    "..############..",
    "..##XX####XX##..",
    "..##XX####XX##..",
    "..############..",
    "..############..",
    "................",
    "................",
    "................",
    "................",
)

@Composable
fun PixelCrown(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val cell = minOf(size.width, size.height) / 16f
        // A one-cell drop shadow, then the crown (gold, blood-red gems).
        CrownRows.forEachIndexed { y, row ->
            row.forEachIndexed { x, ch ->
                if (ch != '.') drawRect(Color.Black, Offset(x * cell + cell * 0.25f, y * cell + cell * 0.25f), Size(cell + 0.5f, cell + 0.5f))
            }
        }
        CrownRows.forEachIndexed { y, row ->
            row.forEachIndexed { x, ch ->
                if (ch != '.') drawRect(if (ch == '#') GoldPublic else BloodPublic, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
            }
        }
    }
}
