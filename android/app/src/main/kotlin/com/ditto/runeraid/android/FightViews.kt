package com.ditto.runeraid.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ditto.runeraid.net.CardKind
import com.ditto.runeraid.net.RoomBackdrop
import com.ditto.runeraid.net.HoldHandoff
import com.ditto.runeraid.net.SharedDecodes
import com.ditto.runeraid.net.StreamHub
import com.ditto.runeraid.net.cardKindOf
import com.ditto.runeraid.net.frameArt
import com.ditto.runeraid.net.framePixelScale
import com.ditto.runeraid.net.tag
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.CardTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// The phone's fight screen pieces (player fight screen plan, Task 4): trading-card style cards, the framed Message card,
// the monster panel's room background and the charcoal screen background. Twins of RRNet's FightViews.swift; the You
// card, the monster panel and the layout live with the rest of the fight in MainActivity.kt.

// ---- Screen background ----

/** The fight screen's background: charcoal at the top fading to near-black (option A: #2a2a30 → #16161a at 45 % → #060607). */
val FightBackgroundBrush = Brush.verticalGradient(
    0f to Color(0xFF2A2A30),
    0.45f to Color(0xFF16161A),
    1f to Color(0xFF060607),
)

/**
 * The fight screens' background (Raid's fight and the Arena from waiting to the result): [FightBackgroundBrush] over a solid
 * fill, minus the regions an opaque panel covers ([FightBackgroundCover]). Two measured costs (Fold5 inner, Arena at Game
 * Mode standard, fix round 5), each pixel-identical:
 * - The solid is never seen (the gradient is opaque), but it lets the GPU start each frame with a clear: a window-sized opaque
 *   solid becomes the render pass's clear, while a gradient as the first drawing makes the GPU load the previous frame into
 *   every tile first (the theme's window background used to be that solid; round 2 removed it). GPU p50 2.48 -> 2.00 ms.
 * - The dithered gradient itself costs about 0.6 ms a frame over the window; under the Arena's art (opaque PNGs, every pixel
 *   painted again) it is skipped. The bands are cut on whole pixels inside the covered rectangle, so a panel's edge pixel
 *   still has the gradient under it.
 */
val FightBackground: Modifier = Modifier.drawWithCache {
    // Explicit ends: each band samples the one window-sized gradient (and its dither), not a gradient of its own.
    val brush = Brush.verticalGradient(*FightBackgroundStops, startY = 0f, endY = size.height)
    onDrawBehind {
        drawRect(FightBackgroundStops.last().second)
        val w = size.width
        val cuts = FightBackgroundCover.rects.values.map {
            Rect(kotlin.math.ceil(it.left), kotlin.math.ceil(it.top), kotlin.math.floor(it.right), kotlin.math.floor(it.bottom))
        }.filter { it.width > 0f && it.height > 0f }.sortedBy { it.top }
        fun band(l: Float, t: Float, r: Float, b: Float) {
            if (r > l && b > t) drawRect(brush, Offset(l, t), Size(r - l, b - t))
        }
        var y = 0f
        for (c in cuts) {
            // Rectangles side by side would overlap in y: paint the rest whole (correct, just no saving).
            if (c.top < y) break
            band(0f, y, w, c.top); band(0f, c.top, c.left, c.bottom); band(c.right, c.top, w, c.bottom)
            y = c.bottom
        }
        band(0f, y, w, size.height)
    }
}

/** [FightBackgroundBrush]'s stops, shared with [FightBackground]. */
private val FightBackgroundStops = arrayOf(0f to Color(0xFF2A2A30), 0.45f to Color(0xFF16161A), 1f to Color(0xFF060607))

/**
 * Window rectangles (root px) that a panel paints completely with opaque pixels, so [FightBackground] needn't paint under
 * them: the Arena's arena and party art ([ArenaStageBackdrop], [ArenaPartyArea]). Only for panels whose every pixel is
 * opaque (the arena PNGs have no transparent pixel; the missing-art gradient is opaque too).
 */
object FightBackgroundCover {
    internal val rects = androidx.compose.runtime.mutableStateMapOf<String, Rect>()

    /** This node's bounds, as [key], while it's laid out; [clear] it when the panel leaves. */
    fun Modifier.coversFightBackground(key: String): Modifier =
        this.then(Modifier.onGloballyPositioned { rects[key] = it.boundsInRoot() })

    fun clear(key: String) { rects.remove(key) }
}

// ---- Frames ----

/** The name banner's colour (and the dim stand-in's glow). Same as RRNet's `CardKind.banner`. */
val CardKind.banner: Color
    get() = when (this) {
        CardKind.Steel -> Color(0xFFCFD6DE)
        CardKind.Gold -> Color(0xFFFFD66B)
        CardKind.Fire -> Color(0xFFFF994A)
        CardKind.Ice -> Color(0xFF9EE3FF)
        CardKind.Poison -> Color(0xFF99E666)
        CardKind.Support -> Color(0xFFCCB8FF)
    }

/** A card's balance target name (monster, self, ally, allyOrSelf), as the pure fight helpers take it. */
val CardTarget.balanceName: String
    get() = when (this) {
        CardTarget.MONSTER -> "monster"
        CardTarget.CASTER -> "self"
        CardTarget.ALLY -> "ally"
        CardTarget.ALLY_OR_SELF -> "allyOrSelf"
    }

/** The kind's frame and the stand-in. */
object KindFrame {
    /**
     * The card frames are drawn at 0.4 dp per image pixel on a phone (RRNet's `KindFrame.pixelScale`): the border is about
     * an eighth of a 78 dp card, and the frame PNGs are lengthened to 195×300 px so a 92–140 dp card barely stretches
     * them. Wider cards (a tablet's, the unfolded Fold5's, up to 132 dp) draw them larger ([CardKind.framePixelScale]), so
     * the 9-slice isn't stretched ~1.7× across.
     */
    const val PIXEL_DP = com.ditto.runeraid.net.PHONE_FRAME_SCALE
    /** The stand-in (`hero_card_frame`, 42 px borders) keeps its smaller scale. */
    const val STAND_IN_DP = 0.26f

    /**
     * Space inside the frame for the picture, name and rules: each border's width (at [PIXEL_DP]) less the frame's inner
     * lip (3 dp), so text never sits on the ornaments; the stand-in keeps the padding it was tuned with.
     */
    fun contentInsets(kind: CardKind, scale: Float = PIXEL_DP): PaddingValues {
        val s = Portraits.panel(kind.frameArt)?.second ?: return PaddingValues(start = 8.dp, top = 10.dp, end = 8.dp, bottom = 11.dp)
        fun inset(px: Int) = (px * scale - 3f).coerceAtLeast(1f).dp
        return PaddingValues(start = inset(s.left), top = inset(s.top), end = inset(s.right), bottom = inset(s.bottom))
    }
}

/** A card's frame: `card_frame_<kind>` once installed, else the party frame. */
@Composable
fun KindFrameView(kind: CardKind, modifier: Modifier, colorFilter: ColorFilter? = null, scale: Float = KindFrame.PIXEL_DP,
                  /** The scale from the frame's own size (dp, [CardKind.framePixelScale]), worked out where it draws. */
                  scaleFor: ((widthDp: Float, heightDp: Float) -> Float)? = null) {
    if (Portraits.panel(kind.frameArt) != null) FramePanelPublic(kind.frameArt, modifier, scale, colorFilter, scaleFor)
    else FramePanelPublic("hero_card_frame", modifier, KindFrame.STAND_IN_DP, colorFilter)
}

/** The Message card's frame: `message_frame` (0.3 dp per pixel) with an inner line in the warning's colour, else a drawn border. */
@Composable
fun MessageFrame(accent: Color, modifier: Modifier) {
    if (Portraits.panel("message_frame") != null) {
        // A cached layer: the frame changes only with its accent.
        Box(modifier.then(OffscreenLayer)) {
            FramePanelPublic("message_frame", Modifier.matchParentSize(), 0.3f)
            Box(Modifier.matchParentSize().padding(5.dp).border(2.dp, accent.copy(alpha = 0.8f)))
        }
    } else {
        Box(modifier.background(Color(0xFF29190F)).border(5.dp, Color(0xFF593B17)).padding(1.dp).border(3.dp, accent))
    }
}

/**
 * The Message card's look, shared by Raid's `MessageCard` and the Arena's: the frame's drop shadow, [MessageFrame] in the
 * [accent], and the content inset inside the accent border and clear of the corner ornaments. Gestures and `onPlaced`
 * go on [modifier] (Raid's heal catch and the bot's finger). Twin of RRNet's `MessageCardShell`.
 */
@Composable
fun MessageCardShell(accent: Color, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    // The shadow's 3 dp lie outside [modifier], as they did around Raid's card (its gesture and onPlaced bounds).
    Box(Modifier.fillMaxWidth().padding(end = 3.dp, bottom = 3.dp).then(modifier)) {
        // The frame's drop shadow.
        Box(Modifier.matchParentSize().offset(3.dp, 3.dp).background(Color.Black.copy(alpha = 0.6f)))
        MessageFrame(accent, Modifier.matchParentSize())
        // Inside the frame's accent border (5 dp in, 2 dp wide) and clear of its corner ornaments.
        Column(Modifier.fillMaxWidth().padding(horizontal = MessageInsetH, vertical = MessageInsetV),
            verticalArrangement = Arrangement.spacedBy(2.dp), content = content)
    }
}

/** The Message card's content insets: 9 dp across (+ 4 dp per row except the warning: 13 dp, as RRNet) and FightMessageLayout.INSET down. */
val MessageInsetH = 9.dp
val MessageInsetV = com.ditto.runeraid.net.FightMessageLayout.INSET.dp

// ---- Cards ----

/** Greys a dimmed card's art (no offscreen layer: each image is drawn through it). */
private val DimFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.25f) })

/**
 * A card in your hand, as a trading card: the kind's pixel frame, the card's picture, the cost gem, the name banner, the
 * rules text and a tag (all text drawn live in Pixelify). Unaffordable cards dim; the card you touch lifts and glows.
 * The look only: gestures are the caller's ([CastableCard]). Twin of RRNet's `PlayingCard`; used by the Raid and Arena hands.
 */
@Composable
fun PlayingCardFace(
    card: CardDef,
    /** The rules line (shared CardText). */
    summary: String,
    affordable: Boolean,
    lifted: Boolean,
    /** A glowing weakness matches the card's element. */
    glowMatch: Boolean,
    /** Frozen monsters and a physical attack: shatter combo. */
    comboHint: Boolean,
    minHeight: Dp,
    maxHeight: Dp,
    modifier: Modifier = Modifier,
    /** The PvP Arena (1v1): a card for an ally or yourself is tagged SELF. */
    arena: Boolean = false,
    /**
     * The card is at rest (not picked, dragged or pressed): once its lift has settled it's drawn from a cached layer, so a
     * frame replays one image instead of the card's thirty-odd drawings.
     */
    cached: Boolean = false,
    /** The widest the card gets ([MAX_CARD_WIDTH] in Raid; the Arena's one-column hand uses its row's width). */
    maxWidth: Dp = MAX_CARD_WIDTH,
) {
    val kind = remember(card.wireId) { cardKindOf(card.element?.name?.lowercase()) }
    // The frame's pixel scale comes from the card's size (CardKind.framePixelScale), worked out where it's used: the frame
    // in its draw, the content's insets in its layout ([cardFrameInsets]). No measured size goes back to composition.
    // Decoded at app start (Portraits.preloadFightArt); if the hand comes first, decoded on IO and drawn when ready.
    val picture = rememberCardPicture(card.id, loadedNow = Portraits::cardIfLoaded) { withContext(Dispatchers.IO) { Portraits.card(it) } }
    val tagText = remember(card.wireId, arena) { CardKind.tag(card.element?.name?.lowercase(), card.target.balanceName, arena) }
    val accent = card.element?.let(::elementColorPublic) ?: kind.banner
    // The lifted card glows strongest; a weakness match or a shatter combo glows softly.
    val glow: Color? = if (lifted) GoldPublic else if (comboHint) IcePublic else if (glowMatch) accent else null
    // Reduced effects: the card jumps to the same lifted spot (no tween); full effects keep the 150 ms lift.
    val liftSpec: androidx.compose.animation.core.AnimationSpec<Float> =
        if (reducedEffects) androidx.compose.animation.core.snap() else tween(150)
    val liftState = animateFloatAsState(if (lifted) 1f else 0f, liftSpec, label = "lift")
    val lift by liftState
    // Settled (no lift left): flips once at the end of a settle, read only in the cache layer's block.
    val settled = remember { androidx.compose.runtime.derivedStateOf { liftState.value == 0f } }
    val filter = if (affordable) null else DimFilter
    Box(
        modifier
            .widthIn(max = maxWidth)
            .heightIn(min = minHeight, max = maxHeight)
            // Read in the draw/layer phase, so the lift animates without recomposing the card.
            .graphicsLayer {
                translationY = -14.dp.toPx() * lift
                val k = 1f + 0.06f * lift
                scaleX = k; scaleY = k
                transformOrigin = TransformOrigin(0.5f, 1f)
            }
            // At rest, the cached layer (a property, so starting a drag only switches it off): padded past the card so it
            // holds the gem, the tag and the glow that stick out. It has no alpha of its own: a dimmed card's alpha is
            // inside it, per drawing, so the texture holds exactly what the drawings made on screen.
            .layerBleed(CARD_LAYER_BLEED) { cached && settled.value }
            .graphicsLayer {
                alpha = if (affordable) 1f else 0.55f
                // Alpha per drawing, not an offscreen layer: a layer would clip the gem and the tag that stick out.
                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
            }
            // The three rings' colors and rectangles, worked out once per size and glow.
            .then(if (glow != null) Modifier.drawWithCache {
                val strong = lifted
                val spread = (if (strong) 7.dp else 4.dp).toPx()
                val rings = (3 downTo 1).map { i ->
                    val g = spread * i / 3f
                    GlowRing(glow.copy(alpha = (if (strong) 0.28f else 0.2f) * (4 - i) / 3f), Offset(-g, -g),
                        Size(size.width + 2 * g, size.height + 2 * g), CornerRadius(g + 4.dp.toPx()))
                }
                onDrawBehind { for (r in rings) drawRoundRect(r.color, r.topLeft, r.size, r.corner) }
            } else Modifier),
    ) {
        KindFrameView(kind, Modifier.matchParentSize(), filter, scaleFor = CardFrameScale)
        Column(Modifier.cardFrameInsets(kind).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            // The picture takes what the name and rules leave.
            Box(Modifier.fillMaxWidth().weight(1f).heightIn(min = 14.dp).clipToBounds()
                .border(1.5.dp, Color.Black).padding(1.5.dp).border(0.75.dp, Color(0xFFC7A161))) {
                val pic = picture
                if (pic != null) {
                    Image(pic, contentDescription = null, contentScale = ContentScale.Crop, filterQuality = FilterQuality.None,
                        colorFilter = filter, modifier = Modifier.fillMaxSize())
                } else {
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.55f), Color.Black.copy(alpha = 0.85f)))))
                }
            }
            Text(card.name, color = Color(0xFF1A0F21), fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold, maxLines = 1,
                textAlign = TextAlign.Center, softWrap = false,
                autoSize = CardNameAutoSize,
                style = TextStyle(lineHeight = 11.sp),
                modifier = Modifier.fillMaxWidth().background(if (affordable) kind.banner else kind.banner.desaturated())
                    .border(1.5.dp, Color.Black).padding(horizontal = 2.dp, vertical = 1.5.dp))
            val rulesLines = if (maxHeight < 110.dp) 2 else 3
            Box(Modifier.fillMaxWidth().heightIn(min = (rulesLines * 10 + 4).dp).background(Color(0xFFF2E3BF))
                .border(1.5.dp, Color.Black).padding(horizontal = 2.dp, vertical = 2.dp), contentAlignment = Alignment.Center) {
                Text(summary, color = Color(0xFF2B1A0F), fontFamily = PixelifyPublic, fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center, maxLines = rulesLines,
                    autoSize = if (rulesLines == 2) CardRules2AutoSize else CardRules3AutoSize,
                    style = TextStyle(lineHeight = 10.sp), modifier = Modifier.fillMaxWidth())
            }
        }
        CostGem(card.cost, Modifier.align(Alignment.TopStart).offset(x = (-5).dp, y = (-6).dp))
        Text(tagText, color = GoldPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold, fontSize = 7.sp, maxLines = 1,
            softWrap = false, style = TextStyle(lineHeight = 8.sp),
            modifier = Modifier.align(Alignment.BottomCenter).offset(y = 5.dp).background(Color.Black).border(1.dp, GoldPublic)
                .padding(horizontal = 4.dp, vertical = 1.dp).clearAndSetSemantics { })
    }
}

/** How far past a card its cached layer reaches: the cost gem (5 × 6 dp out), the tag (5 dp under), the resting glow (4 dp). */
private val CARD_LAYER_BLEED = 8.dp

/**
 * Lays the content out as before, inside a layer [bleed] larger on every side, which is an offscreen (cached) layer while
 * [offscreen] is true and a plain one otherwise. The layout doesn't change: the padding is taken back outside the layer.
 * [offscreen] is read in the layer's block only, so it never recomposes or relays out.
 */
fun Modifier.layerBleed(bleed: Dp, offscreen: () -> Boolean): Modifier = this
    .layout { measurable, c ->
        val b = bleed.roundToPx()
        val p = measurable.measure(c.offset(2 * b, 2 * b))
        layout(p.width - 2 * b, p.height - 2 * b) { p.place(-b, -b) }
    }
    .graphicsLayer {
        compositingStrategy = if (offscreen()) androidx.compose.ui.graphics.CompositingStrategy.Offscreen
            else androidx.compose.ui.graphics.CompositingStrategy.Auto
    }
    .padding(bleed)

// A card's name and rules: the same step-based sizes as before, remembered per text and size (CachedTextAutoSize), so a
// card coming into the hand after a cast is laid out once instead of once per step. One per style and line count.
private val CardNameAutoSize = CachedTextAutoSize(TextAutoSize.StepBased(minFontSize = 6.sp, maxFontSize = 10.sp, stepSize = 0.5.sp))
private val CardRules2AutoSize = CachedTextAutoSize(TextAutoSize.StepBased(minFontSize = 6.sp, maxFontSize = 9.sp, stepSize = 0.5.sp))
private val CardRules3AutoSize = CachedTextAutoSize(TextAutoSize.StepBased(minFontSize = 6.sp, maxFontSize = 9.sp, stepSize = 0.5.sp))

/** One ring of a card's glow. */
private class GlowRing(val color: Color, val topLeft: Offset, val size: Size, val corner: CornerRadius)

/** [CardKind.framePixelScale] for a card of this size (dp). */
private val CardFrameScale: (Float, Float) -> Float = { w, h -> CardKind.framePixelScale(w, h) }

/**
 * The card's content inside its frame's borders ([KindFrame.contentInsets]) at the frame scale of the card's size. The
 * card is as large as its content's constraints (the content fills the width, and the picture's weight the height), so
 * the scale comes from the constraints, in this layout pass: the same scale the frame draws at, from the first frame.
 */
private fun Modifier.cardFrameInsets(kind: CardKind): Modifier = layout { measurable, c ->
    val scale = CardKind.framePixelScale(c.maxWidth.toDp().value, c.maxHeight.toDp().value)
    val insets = KindFrame.contentInsets(kind, scale)
    val left = insets.calculateLeftPadding(layoutDirection).roundToPx()
    val right = insets.calculateRightPadding(layoutDirection).roundToPx()
    val top = insets.calculateTopPadding().roundToPx()
    val bottom = insets.calculateBottomPadding().roundToPx()
    val h = left + right
    val v = top + bottom
    val placeable = measurable.measure(c.offset(-h, -v))
    layout(c.constrainWidth(placeable.width + h), c.constrainHeight(placeable.height + v)) { placeable.placeRelative(left, top) }
}

/**
 * A card's picture for the card in a hand slot, keyed by [cardId]: a slot gets a new card after each cast, so the old
 * card's picture must never stay under the new name (it did once, on hardware, when only the loader was keyed:
 * `CardPictureTest`). [loadedNow]: the picture if it's already decoded; else [load] runs (off the main thread) and the
 * picture shows when it's ready.
 */
@Composable
internal fun <T : Any> rememberCardPicture(cardId: String, loadedNow: (String) -> T?, load: suspend (String) -> T?): T? {
    val state = remember(cardId) { mutableStateOf(loadedNow(cardId)) }
    LaunchedEffect(cardId) { if (state.value == null) state.value = load(cardId) }
    return state.value
}

/** Widest a card gets (a tablet or an unfolded Fold5): still a card, not a banner. RRNet's `PlayingCard.maxWidth`. */
val MAX_CARD_WIDTH = 132.dp

private fun Color.desaturated(): Color {
    val l = 0.3f * red + 0.59f * green + 0.11f * blue
    return Color(l + (red - l) * 0.25f, l + (green - l) * 0.25f, l + (blue - l) * 0.25f, alpha)
}

/** The cost in an eight-sided blue gem with a gold rim. */
@Composable
private fun CostGem(cost: Int, modifier: Modifier) {
    Box(modifier.size(25.dp).drawWithCache {
        fun octagon(inset: Float): Path {
            val w = size.width - 2 * inset; val h = size.height - 2 * inset
            val x = w * 0.3f; val y = h * 0.3f
            return Path().apply {
                moveTo(inset + x, inset); lineTo(inset + w - x, inset); lineTo(inset + w, inset + y); lineTo(inset + w, inset + h - y)
                lineTo(inset + w - x, inset + h); lineTo(inset + x, inset + h); lineTo(inset, inset + h - y); lineTo(inset, inset + y); close()
            }
        }
        val rim = octagon(0f)
        val black = octagon(size.width * 0.06f)
        val gem = octagon(size.width * 0.12f)
        val fill = Brush.linearGradient(listOf(Color(0xFF9ED1FF), Color(0xFF2E80D9), Color(0xFF123B7A)),
            start = Offset.Zero, end = Offset(size.width, size.height))
        onDrawBehind {
            drawPath(rim, Color(0xFFE8C46B))
            drawPath(black, Color.Black)
            drawPath(gem, fill)
        }
    }, contentAlignment = Alignment.Center) {
        Text("$cost", color = Color.White, fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, maxLines = 1, softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = 13.sp, stepSize = 0.5.sp),
            style = TextStyle(lineHeight = 13.sp, shadow = androidx.compose.ui.graphics.Shadow(Color.Black, Offset(2f, 2f), 0f)),
            textAlign = TextAlign.Center, modifier = Modifier.size(17.dp).clearAndSetSemantics { })
    }
}

// ---- Monster panel ----

/**
 * Room backgrounds (assets/backgrounds, 576×432): only the current room's is decoded, once, off the main thread, and
 * shared while the panel holds it; on a room change the old one is recycled 5 s after it's let go (SharedDecodes, unit
 * tested). The panel keeps holding the old one until the next has arrived (HoldHandoff), so it never draws a recycled one.
 */
object RoomBackgrounds {
    private const val RELEASE_AFTER_MS = 5_000L
    private val main = Handler(Looper.getMainLooper())
    private val shared = SharedDecodes<Bitmap>(
        recycle = { it.recycle() },
        schedule = { task -> main.postDelayed(task, RELEASE_AFTER_MS) },
    )

    /**
     * [wing]'s background if it's still decoded (another panel holds it, or it was let go under 5 s ago), else null.
     * Only for the first frame of a panel that [hold]s it in the same frame (RoomBackdropView), so it can't be recycled
     * in between.
     */
    fun loaded(wing: String): ImageBitmap? = if (wing.isEmpty()) null else shared.loaded(wing.hashCode())?.asImageBitmap()

    /** Holds [wing]'s background while the caller's coroutine lives; [onLoaded] gets it (null if it isn't installed). */
    suspend fun hold(context: android.content.Context, wing: String, onLoaded: (ImageBitmap?) -> Unit) {
        shared.hold(wing.hashCode(), decode = { withContext(Dispatchers.IO) { decode(context, wing) } }, onLoaded = { onLoaded(it?.asImageBitmap()) })
    }

    private fun decode(context: android.content.Context, wing: String): Bitmap? = try {
        val started = SystemClock.elapsedRealtime()
        fun load(config: Bitmap.Config) = context.assets.open(RoomBackdrop.assetPath(wing)).use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inPreferredConfig = config; inScaled = false })
        }
        // HARDWARE: uploaded to the GPU once, here, off the main thread.
        (load(Bitmap.Config.HARDWARE) ?: load(Bitmap.Config.ARGB_8888)?.also { it.prepareToDraw() })?.also {
            Log.i(StreamHub.TAG, "background $wing decoded in ${SystemClock.elapsedRealtime() - started} ms")
        }
    } catch (_: java.io.IOException) {
        null
    }
}

/**
 * The room's background behind the monsters: the same art the host draws the room in, by wing. The last known wing stays
 * until the next is decoded, so a room change swaps it without a blank panel. Twin of RRNet's `RoomBackdropView`.
 */
@Composable
fun RoomBackdropView(
    wing: String,
    modifier: Modifier,
    /** Where the art is anchored when cropped (the Arena's party area: the bottom centre). */
    alignment: Alignment = Alignment.Center,
    /** The art zoomed this much from its bottom centre, clipped (the Arena's party area: ArenaLayout.ZOOM). */
    zoom: Float = 1f,
    /** A black overlay at this alpha over the art (the Arena's party area: ArenaLayout.SHADE). */
    shade: Float = 0f,
    /**
     * Raid (true): the art and its shade in one cached layer. The Arena (false): the art drawn straight (its small bitmap,
     * scaled), the shade as a colour filter on it and no bottom gradient, so a frame samples one small texture per panel
     * instead of a full-size layer plus blended overlays: the Arena redraws the whole window ~18 times a second and this
     * was its extra GPU time (fix round 1).
     */
    cached: Boolean = true,
) {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    // A new room after the results: the background is often still decoded, so the panel starts with it, no gradient flash.
    var image by remember { mutableStateOf(RoomBackgrounds.loaded(wing)) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // The room on screen stays held until the next room's image has arrived (HoldHandoff, unit tested): a decode slower
    // than the 5 s release delay must not leave this panel drawing the previous room's recycled bitmap.
    val handoff = remember { HoldHandoff<BackdropHold> { it.job?.cancel() } }
    // The room's image is on its way: the platform hears the app is loading (GameModeMonitor.setLoading).
    var loading by remember { mutableStateOf(false) }
    MarkLoading(loading)
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { handoff.clear() } }
    androidx.compose.runtime.DisposableEffect(wing) {
        if (wing.isEmpty()) {
            image = null
            loading = false
            handoff.clear()
        } else {
            val hold = BackdropHold()
            handoff.start(hold)
            loading = true
            // UNDISPATCHED: the hold counts this panel as a user in this same frame (before any pending release can
            // recycle the bitmap the first frame shows); the decode, if one is needed, still runs on IO.
            hold.job = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                RoomBackgrounds.hold(context, wing) { image = it; loading = false; handoff.arrived(hold) }
            }
        }
        onDispose { }   // a wing change keeps the old hold until the new image arrives; leaving clears (above)
    }
    // A cached layer: the room's art and its shade change only with the room. A zoomed backdrop is clipped to its box.
    Box(modifier.then(if (zoom != 1f || !cached) Modifier.clipToBounds() else Modifier).then(if (cached) OffscreenLayer else Modifier)
        .clearAndSetSemantics { }) {
        val bg = image
        if (bg != null) {
            Image(bg, contentDescription = null, contentScale = ContentScale.Crop, alignment = alignment, filterQuality = FilterQuality.None,
                colorFilter = if (!cached && shade > 0f) remember(shade) {
                    ColorFilter.tint(Color.Black.copy(alpha = shade), androidx.compose.ui.graphics.BlendMode.SrcAtop)
                } else null,
                modifier = Modifier.matchParentSize().then(if (zoom == 1f) Modifier else Modifier.graphicsLayer {
                    // A static scale, drawn into the cached layer above (no motion).
                    scaleX = zoom; scaleY = zoom; transformOrigin = TransformOrigin(0.5f, 1f)
                }))
        } else {
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color(0xFF292433), Color(0xFF0F0D14)))))
        }
        if (!cached) {
            // The Arena: the shade is the image's colour filter (above); only the missing-art gradient needs an overlay.
            if (bg == null && shade > 0f) Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = shade)))
        } else if (shade > 0f) {
            // A cached panel with a shade: exactly the black overlay (no bottom gradient).
            Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = shade)))
        } else {
            // Darker at the bottom, where the monsters' names and HP sit.
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.55f))))
        }
    }
}

/** One room background hold of [RoomBackdropView] (its SharedDecodes hold runs in [job]). */
private class BackdropHold { var job: kotlinx.coroutines.Job? = null }

/** A dashed outline (the You card while a card or potion can go on it). */
fun Modifier.dashedOutline(color: Color, width: Dp = 2.dp, inset: Dp = (-3).dp): Modifier = drawWithCache {
    val stroke = Stroke(width.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx())))
    val i = inset.toPx()
    onDrawWithContent {
        drawContent()
        drawRect(color.copy(alpha = 0.35f), Offset(i - 2, i - 2), Size(size.width - 2 * i + 4, size.height - 2 * i + 4), style = Stroke(6.dp.toPx()))
        drawRect(color, Offset(i, i), Size(size.width - 2 * i, size.height - 2 * i), style = stroke)
    }
}

/** A soft glow for a monster standing in its room (weakness halo, pops), not a tinted box over the art. */
@Composable
fun SoftHalo(color: Color, modifier: Modifier) {
    Canvas(modifier) {
        drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), center = center, radius = size.minDimension / 2f),
            radius = size.minDimension / 2f)
    }
}
