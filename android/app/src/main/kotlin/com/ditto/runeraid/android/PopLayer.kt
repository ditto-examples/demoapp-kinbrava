package com.ditto.runeraid.android

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ditto.runeraid.net.TableClient
import kotlinx.coroutines.launch

/**
 * The pops for one party card or monster, laid over it: the card flashes in the pop's color and the
 * text (+21, -18, SHIELD, NO POWER) floats up and fades out. Twin of RRNet's `PopLayer`. Reduced effects ([LocalEffects]):
 * no rise, flash or halo; the text shows where a full-effects pop settles and fades out when it does today.
 */
@Composable
fun PopLayer(pops: List<TableClient.Pop>, modifier: Modifier = Modifier,
             /** A monster standing in its room: the flash is a soft glow, not a tinted box over the room's art. */
             soft: Boolean = false) {
    // The side column's text says the same for TalkBack.
    Box(modifier.clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        pops.forEach { p -> key(p.id) { PopView(p, soft) } }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.PopView(pop: TableClient.Pop, soft: Boolean) {
    val color = when (pop.kind) {
        TableClient.PopKind.HEAL -> OkPublic
        // A monster's hit on a hero: that monster's own color, so you can tell which one hit you.
        TableClient.PopKind.DAMAGE -> pop.source?.let(::monsterColor) ?: WarnPublic
        TableClient.PopKind.INFO, TableClient.PopKind.FLASH -> GoldPublic
    }
    // A card rebuilt (fold, rotation) while a pop is still in the list doesn't replay it.
    val fresh = remember { SystemClock.elapsedRealtime() - pop.atMs < 1000 }
    // Read once: a pop already playing keeps the effects it started with.
    val reduced = reducedEffects
    val plain = remember { reduced }
    val flash = remember { Animatable(if (fresh && !plain) 0.45f else 0f) }
    val rise = remember { Animatable(if (fresh && !plain) 0f else 1f) }
    val alpha = remember { Animatable(if (fresh) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!fresh) return@LaunchedEffect
        if (!plain) {
            launch { flash.animateTo(0f, tween(500, easing = LinearEasing)) }
            launch { rise.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow)) }
        }
        launch { alpha.animateTo(0f, tween(400, delayMillis = 800, easing = FastOutSlowInEasing)) }
    }
    // Reduced effects: no flash or halo. The text stands where a full-effects pop settles.
    if (!plain) {
        // One drawing each: the alpha goes on it (ModulateAlpha), with no offscreen layer per frame of the flash.
        if (soft) SoftHalo(color, Modifier.matchParentSize().graphicsLayer {
            this.alpha = flash.value * 1.6f; compositingStrategy = CompositingStrategy.ModulateAlpha
        })
        else Box(Modifier.matchParentSize().graphicsLayer {
            this.alpha = flash.value; compositingStrategy = CompositingStrategy.ModulateAlpha
        }.background(color, RoundedCornerShape(10.dp)))
    }
    if (pop.text.isNotEmpty()) {
        Text(
            pop.text,
            color = color,
            maxLines = 1,
            style = TextStyle(
                fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, fontSize = 24.sp, fontFeatureSettings = NO_LIGATURES,
                shadow = Shadow(Color.Black, androidx.compose.ui.geometry.Offset(4f, 4f), 0f),
            ),
            modifier = Modifier.graphicsLayer {
                val r = rise.value
                translationY = -40.dp.toPx() * r
                scaleX = 0.7f + 0.4f * r
                scaleY = 0.7f + 0.4f * r
                this.alpha = alpha.value
            },
        )
    }
}
