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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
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
fun KindFrameView(kind: CardKind, modifier: Modifier, colorFilter: ColorFilter? = null, scale: Float = KindFrame.PIXEL_DP) {
    if (Portraits.panel(kind.frameArt) != null) FramePanelPublic(kind.frameArt, modifier, scale, colorFilter)
    else FramePanelPublic("hero_card_frame", modifier, KindFrame.STAND_IN_DP, colorFilter)
}

/** The Message card's frame: `message_frame` (0.3 dp per pixel) with an inner line in the warning's colour, else a drawn border. */
@Composable
fun MessageFrame(accent: Color, modifier: Modifier) {
    if (Portraits.panel("message_frame") != null) {
        Box(modifier) {
            FramePanelPublic("message_frame", Modifier.matchParentSize(), 0.3f)
            Box(Modifier.matchParentSize().padding(5.dp).border(2.dp, accent.copy(alpha = 0.8f)))
        }
    } else {
        Box(modifier.background(Color(0xFF29190F)).border(5.dp, Color(0xFF593B17)).padding(1.dp).border(3.dp, accent))
    }
}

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
) {
    val kind = remember(card.wireId) { cardKindOf(card.element?.name?.lowercase()) }
    // The card's size as laid out (dp), for the frame's pixel scale (CardKind.framePixelScale; 0.4 until measured).
    val density = androidx.compose.ui.platform.LocalDensity.current
    var sizeDp by remember { mutableStateOf(Size.Zero) }
    val frameScale = CardKind.framePixelScale(sizeDp.width, sizeDp.height)
    val insets = remember(kind, frameScale) { KindFrame.contentInsets(kind, frameScale) }
    // Decoded at app start (Portraits.preloadFightArt); if the hand comes first, decoded on IO and drawn when ready.
    val picture = rememberCardPicture(card.id, loadedNow = Portraits::cardIfLoaded) { withContext(Dispatchers.IO) { Portraits.card(it) } }
    val tagText = remember(card.wireId, arena) { CardKind.tag(card.element?.name?.lowercase(), card.target.balanceName, arena) }
    val accent = card.element?.let(::elementColorPublic) ?: kind.banner
    // The lifted card glows strongest; a weakness match or a shatter combo glows softly.
    val glow: Color? = if (lifted) GoldPublic else if (comboHint) IcePublic else if (glowMatch) accent else null
    val lift by animateFloatAsState(if (lifted) 1f else 0f, tween(150), label = "lift")
    val filter = if (affordable) null else DimFilter
    Box(
        modifier
            .widthIn(max = MAX_CARD_WIDTH)
            .heightIn(min = minHeight, max = maxHeight)
            .onSizeChanged { with(density) { sizeDp = Size(it.width.toDp().value, it.height.toDp().value) } }
            // Read in the draw/layer phase, so the lift animates without recomposing the card.
            .graphicsLayer {
                translationY = -14.dp.toPx() * lift
                val k = 1f + 0.06f * lift
                scaleX = k; scaleY = k
                transformOrigin = TransformOrigin(0.5f, 1f)
                alpha = if (affordable) 1f else 0.55f
                // Alpha per drawing, not an offscreen layer: a layer would clip the gem and the tag that stick out.
                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
            }
            .then(if (glow != null) Modifier.drawBehind {
                val strong = lifted
                val spread = (if (strong) 7.dp else 4.dp).toPx()
                for (i in 3 downTo 1) {
                    val g = spread * i / 3f
                    drawRoundRect(glow.copy(alpha = (if (strong) 0.28f else 0.2f) * (4 - i) / 3f), Offset(-g, -g),
                        Size(size.width + 2 * g, size.height + 2 * g), CornerRadius(g + 4.dp.toPx()))
                }
            } else Modifier),
    ) {
        KindFrameView(kind, Modifier.matchParentSize(), filter, frameScale)
        Column(Modifier.fillMaxWidth().padding(insets), verticalArrangement = Arrangement.spacedBy(3.dp)) {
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
                autoSize = TextAutoSize.StepBased(minFontSize = 6.sp, maxFontSize = 10.sp, stepSize = 0.5.sp),
                style = TextStyle(lineHeight = 11.sp),
                modifier = Modifier.fillMaxWidth().background(if (affordable) kind.banner else kind.banner.desaturated())
                    .border(1.5.dp, Color.Black).padding(horizontal = 2.dp, vertical = 1.5.dp))
            val rulesLines = if (maxHeight < 110.dp) 2 else 3
            Box(Modifier.fillMaxWidth().heightIn(min = (rulesLines * 10 + 4).dp).background(Color(0xFFF2E3BF))
                .border(1.5.dp, Color.Black).padding(horizontal = 2.dp, vertical = 2.dp), contentAlignment = Alignment.Center) {
                Text(summary, color = Color(0xFF2B1A0F), fontFamily = PixelifyPublic, fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center, maxLines = rulesLines,
                    autoSize = TextAutoSize.StepBased(minFontSize = 6.sp, maxFontSize = 9.sp, stepSize = 0.5.sp),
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
fun RoomBackdropView(wing: String, modifier: Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    // A new room after the results: the background is often still decoded, so the panel starts with it, no gradient flash.
    var image by remember { mutableStateOf(RoomBackgrounds.loaded(wing)) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // The room on screen stays held until the next room's image has arrived (HoldHandoff, unit tested): a decode slower
    // than the 5 s release delay must not leave this panel drawing the previous room's recycled bitmap.
    val handoff = remember { HoldHandoff<BackdropHold> { it.job?.cancel() } }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { handoff.clear() } }
    androidx.compose.runtime.DisposableEffect(wing) {
        if (wing.isEmpty()) {
            image = null
            handoff.clear()
        } else {
            val hold = BackdropHold()
            handoff.start(hold)
            // UNDISPATCHED: the hold counts this panel as a user in this same frame (before any pending release can
            // recycle the bitmap the first frame shows); the decode, if one is needed, still runs on IO.
            hold.job = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                RoomBackgrounds.hold(context, wing) { image = it; handoff.arrived(hold) }
            }
        }
        onDispose { }   // a wing change keeps the old hold until the new image arrives; leaving clears (above)
    }
    Box(modifier.clearAndSetSemantics { }) {
        val bg = image
        if (bg != null) {
            Image(bg, contentDescription = null, contentScale = ContentScale.Crop, filterQuality = FilterQuality.None,
                modifier = Modifier.matchParentSize())
        } else {
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color(0xFF292433), Color(0xFF0F0D14)))))
        }
        // Darker at the bottom, where the monsters' names and HP sit.
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.55f))))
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
