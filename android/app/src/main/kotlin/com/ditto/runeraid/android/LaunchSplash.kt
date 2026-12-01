package com.ditto.runeraid.android

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val GlowCenter = Color(0xFF14213D)
private val GlowMid = Color(0xFF070B14)
private val PoweredBy = Color(0xFFC9CED6)
private val Hint = Color(0xFF555C68)

/**
 * The branded splash over the first screen of each cold launch: the Kinbrava Mesh wordmark, the emblem,
 * "Powered by" and the Ditto logo, centred on a navy-to-black glow. It fades in, holds ~2 s and fades out;
 * a tap skips it. Twin of Apple's `LaunchSplash.swift` (same sizes and colours). `--ez splash false` skips it.
 * The Android 12+ system splash is plain black (no icon, values-v31/themes.xml) so there's only one splash.
 * Only alpha animates (a graphics-layer property), so the screen under it doesn't recompose.
 */
@Composable
fun LaunchSplash(onDone: () -> Unit) {
    // The backdrop is opaque from the first frame (it follows the black system splash, so the two read as one);
    // only the art fades in. Leaving fades the whole splash out over the menu.
    val art = remember { Animatable(0f) }
    val whole = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val dismiss: () -> Unit = {
        scope.launch { whole.animateTo(0f, tween(400)); onDone() }
    }
    LaunchedEffect(Unit) {
        art.animateTo(1f, tween(400))
        delay(2000)
        dismiss()
    }
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .graphicsLayer { alpha = whole.value }
            .clickable(remember { MutableInteractionSource() }, indication = null) { dismiss() },
    ) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val large = minOf(maxWidth, maxHeight) >= 600.dp
        val wordmark = if (large) 230.dp else 190.dp
        val emblem = if (large) 250.dp else 230.dp
        val ditto = if (large) 120.dp else 100.dp
        val gap = if (large) 22.dp else 26.dp
        Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    0f to GlowCenter, 0.55f to GlowMid, 1f to Color.Black,
                    center = Offset(w * 0.5f, h * 0.45f), radius = maxOf(w, h) * 0.75f,
                ),
            ),
        )
        Column(
            Modifier.align(Alignment.Center).graphicsLayer { alpha = art.value }.clearAndSetSemantics {
                contentDescription = "Kinbrava Mesh, powered by Ditto"
                onClick("Skip the intro") { dismiss(); true }
            },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Art("wordmark-stacked", wordmark, pixel = true)
            // The emblem PNG has ~11% transparent margin top and bottom; pull the neighbours in.
            Art("emblem", emblem, pixel = true, trim = gap * 0.6f)
            Text("Powered by", Modifier.padding(top = gap),
                style = TextStyle(fontFamily = Pixelify, fontWeight = FontWeight.Medium,
                    fontSize = if (large) 17.sp else 15.sp, letterSpacing = 0.5.sp, color = PoweredBy, fontFeatureSettings = NO_LIGATURES))
            Art("ditto-white", ditto, pixel = false, modifier = Modifier.padding(top = gap * 0.35f))
        }
        Text("tap to skip", Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 14.dp)
            .graphicsLayer { alpha = art.value }.clearAndSetSemantics {}, style = TextStyle(fontSize = 11.sp, color = Hint, fontFeatureSettings = NO_LIGATURES))
    }
}

@Composable
private fun Art(id: String, width: Dp, pixel: Boolean, trim: Dp = 0.dp, modifier: Modifier = Modifier) {
    val image = remember(id) { Portraits.branding(id) } ?: return
    Image(
        image, null,
        modifier.width(width).layout { measurable, constraints ->
            val p = measurable.measure(constraints)
            val t = trim.roundToPx()
            layout(p.width, p.height - 2 * t) { p.place(0, -t) }
        },
        contentScale = ContentScale.FillWidth,
        filterQuality = if (pixel) FilterQuality.None else FilterQuality.Medium,
    )
}
