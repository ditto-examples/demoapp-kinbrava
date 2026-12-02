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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.unit.Dp
import com.ditto.runeraid.net.MonsterAnimation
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

/** Positions for floating numbers relative to the center of the visible Office field. */
internal data class OfficePopLanes(val x: Dp, val y: Dp, val width: Dp, val height: Dp, val rise: Dp) {
    companion object {
        fun inField(w: Float, h: Float, scale: Float, animation: MonsterAnimation?): OfficePopLanes {
            val side = (animation?.displayUnits ?: 220) * scale
            val crops = animation?.let { listOf(it.idle.crop) + it.clips.map { clip -> clip.crop } }
            val radius = if (animation == null || crops == null) side / 2 else
                crops.maxOf { maxOf(animation.canvas / 2f - it.x, it.x + it.w - animation.canvas / 2f) } * side / animation.canvas
            val head = h / 2 - 10 * scale - side / 2 + (crops?.minOf { it.y } ?: 0) * side / (animation?.canvas ?: 1)
            val gap = minOf(6f, h * .04f)
            val width = minOf(88f, w * .44f)
            val height = minOf(78f, h * .36f)
            val beside = w / 2 - radius - gap
            val above = head - gap
            val useSide = beside >= width || beside / width > above / height
            val laneW = (if (useSide) minOf(width, beside) else width).coerceAtLeast(1f)
            val laneH = (if (useSide) height else minOf(height, above)).coerceAtLeast(1f)
            val x = if (useSide) radius + gap + laneW / 2 else (laneW + gap) / 2
            val y = if (useSide) 0f else head - gap - laneH / 2 - h / 2
            val boxH = minOf(36f, laneH * .62f)
            return OfficePopLanes(x.dp, y.dp, ((laneW - 6) / 1.2f).coerceAtLeast(1f).dp,
                boxH.dp, minOf(40f, ((laneH - boxH * 1.2f - 6) / 1.2f).coerceAtLeast(0f)).dp)
        }
    }
}

/**
 * The pops for one party card or monster, laid over it: the card flashes in the pop's color and the
 * text (+21, -18, SHIELD, NO POWER) floats up and fades out. Twin of RRNet's `PopLayer`. Reduced effects ([LocalEffects]):
 * no rise, flash or halo; the text shows where a full-effects pop settles and fades out when it does today.
 */
@Composable
internal fun PopLayer(pops: List<TableClient.Pop>, modifier: Modifier = Modifier,
             /** A monster standing in its room: the flash is a soft glow, not a tinted box over the room's art. */
             soft: Boolean = false, lanes: OfficePopLanes? = null) {
    // The side column's text says the same for TalkBack.
    Box(modifier.clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        pops.forEachIndexed { index, p -> key(p.id) {
            val left = remember { index % 2 != 0 }
            PopView(p, soft, lanes, left)
        } }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.PopView(pop: TableClient.Pop, soft: Boolean, lanes: OfficePopLanes?, left: Boolean) {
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
            autoSize = if (lanes == null) null else TextAutoSize.StepBased(6.sp, 24.sp, 1.sp),
            style = TextStyle(
                fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, fontSize = 24.sp,
                shadow = Shadow(Color.Black, androidx.compose.ui.geometry.Offset(4f, 4f), 0f),
            ),
            modifier = (lanes?.let {
                Modifier.offset(x = if (left) -it.x else it.x, y = it.y + it.rise / 2)
                    .sizeIn(maxWidth = it.width, maxHeight = it.height)
            } ?: Modifier).graphicsLayer {
                val r = rise.value
                translationY = -(lanes?.rise ?: 40.dp).toPx() * r
                scaleX = 0.7f + 0.4f * r
                scaleY = 0.7f + 0.4f * r
                this.alpha = alpha.value
            },
        )
    }
}
