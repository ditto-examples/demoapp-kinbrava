package com.ditto.runeraid.android.presence

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure draw helpers, ported from Ditto Edge Studio (Android) `PresenceGraphRenderer.kt`.
 * Edges are unchanged; nodes add the hero-portrait look next to Edge Studio's pill.
 * Callers pass pooled [Path]/[PathEffect]s so drawBehind allocates nothing per frame.
 */

/** Minimum on-screen edge thickness (dp), so a zoomed-out connection never vanishes. */
internal const val MIN_EDGE_STROKE_DP = 1f

internal fun parallelEdgeOffsetPx(designOffsetPx: Float, zoom: Float): Float = designOffsetPx * zoom

internal fun edgeStrokeWidthPx(designWidthPx: Float, zoom: Float, minWidthPx: Float): Float = max(designWidthPx * zoom, minWidthPx)

/** A quadratic Bézier edge between two canvas points (see Edge Studio for the full rationale). */
@Suppress("LongParameterList")
internal fun DrawScope.drawPresenceEdge(
    fromPos: Offset,
    toPos: Offset,
    sceneCenter: Offset,
    color: Color,
    dashEffect: PathEffect,
    strokeWidthPx: Float,
    alpha: Float,
    isCloud: Boolean,
    arcOutward: Boolean,
    parallelOffsetPx: Float,
    cloudCircleSpacingPx: Float,
    zoom: Float,
    path: Path,
    pathMeasure: PathMeasure,
) {
    val dx = toPos.x - fromPos.x
    val dy = toPos.y - fromPos.y
    val distance = sqrt(dx * dx + dy * dy)
    val strokePx = edgeStrokeWidthPx(strokeWidthPx, zoom, MIN_EDGE_STROKE_DP.dp.toPx())
    val style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dashEffect)

    path.reset()
    if (distance < 0.1f) {
        path.moveTo(fromPos.x, fromPos.y)
        path.lineTo(fromPos.x, fromPos.y)
        drawPath(path = path, color = color, alpha = alpha, style = style)
        return
    }

    // Parallel-edge separation scales with the camera so both ends stay inside their nodes.
    val offsetPx = parallelEdgeOffsetPx(parallelOffsetPx, zoom)
    val (from, to) = if (offsetPx == 0f) {
        fromPos to toPos
    } else {
        val ox = -dy / distance * offsetPx
        val oy = dx / distance * offsetPx
        Offset(fromPos.x + ox, fromPos.y + oy) to Offset(toPos.x + ox, toPos.y + oy)
    }
    val midX = (from.x + to.x) * 0.5f
    val midY = (from.y + to.y) * 0.5f
    val arcAmount90Px = 90.dp.toPx() * zoom
    val arcAmount60Px = 60.dp.toPx() * zoom

    val control: Offset = if (arcOutward) {
        val rx = midX - sceneCenter.x
        val ry = midY - sceneCenter.y
        val midLen = sqrt(rx * rx + ry * ry)
        val curveAmount = minOf(distance * 0.25f, arcAmount90Px)
        if (midLen > 1f) {
            Offset(midX + (rx / midLen) * curveAmount, midY + (ry / midLen) * curveAmount)
        } else {
            val fallback = minOf(distance * 0.15f, arcAmount60Px)
            Offset(midX + (-dy / distance) * fallback, midY + (dx / distance) * fallback)
        }
    } else {
        val curveAmount = minOf(distance * 0.15f, arcAmount60Px)
        Offset(midX + (-dy / distance) * curveAmount, midY + (dx / distance) * curveAmount)
    }

    path.moveTo(from.x, from.y)
    path.quadraticTo(control.x, control.y, to.x, to.y)
    drawPath(path = path, color = color, alpha = alpha, style = style)

    if (isCloud) {
        val measure = pathMeasure.apply { setPath(path, false) }
        val length = measure.length
        val spacing = cloudCircleSpacingPx * zoom
        if (length > 0f && spacing > 0f) {
            val n = (length / spacing).toInt()
            for (i in 1 until n) {
                val pos = measure.getPosition(spacing * i)
                if (pos == Offset.Unspecified) continue
                drawCircle(color = color, radius = 3.dp.toPx() * zoom, center = pos, alpha = alpha * 0.8f)
            }
        }
    }
}

/**
 * A node's measured footprint at 1x zoom, in px. The node's position is the centre of its
 * pill / portrait frame; [above] and [below] give the hit box (a hero's name hangs below).
 */
internal data class NodeMeasurement(
    val width: Float,
    val above: Float,
    val below: Float,
    /** Pill height, or the hero portrait frame's side. */
    val bodyHeight: Float,
    val label: TextLayoutResult,
    /** "YOU" tag over the local hero. */
    val tag: TextLayoutResult? = null,
    val isHero: Boolean = false,
)

internal fun measureText(measurer: TextMeasurer, text: String, style: TextStyle): TextLayoutResult =
    measurer.measure(text = text, style = style, softWrap = false, maxLines = 1, constraints = Constraints())

/** Edge Studio pill: label + horizontal padding, fixed height. */
internal fun measurePill(measurer: TextMeasurer, label: String, style: TextStyle, horizontalPaddingPx: Float, heightPx: Float): NodeMeasurement {
    val layout = measureText(measurer, label, style)
    return NodeMeasurement(
        width = layout.size.width + horizontalPaddingPx,
        above = heightPx / 2f, below = heightPx / 2f, bodyHeight = heightPx, label = layout,
    )
}

/** Hero: square portrait frame, name plate below it, optional "YOU" tag above. */
@Suppress("LongParameterList")
internal fun measureHero(
    measurer: TextMeasurer, name: String, style: TextStyle, frameSidePx: Float, gapPx: Float, platePadPx: Float,
    tag: TextLayoutResult?,
): NodeMeasurement {
    val layout = measureText(measurer, name, style)
    val plateH = layout.size.height + platePadPx
    val width = max(frameSidePx, layout.size.width + platePadPx * 2f)
    val above = frameSidePx / 2f + (tag?.let { it.size.height * 0.6f } ?: 0f)
    return NodeMeasurement(
        width = width, above = above, below = frameSidePx / 2f + gapPx + plateH, bodyHeight = frameSidePx,
        label = layout, tag = tag, isHero = true,
    )
}

/** Draws [text] (measured at 1x) centred on [center], scaled by [textScale] about that centre. */
private fun DrawScope.drawScaledText(text: TextLayoutResult, center: Offset, textScale: Float, color: Color, alpha: Float) {
    val topLeft = Offset(center.x - text.size.width * 0.5f, center.y - text.size.height * 0.5f)
    withTransform({ scale(scaleX = textScale, scaleY = textScale, pivot = center) }) {
        drawText(textLayoutResult = text, color = color, topLeft = topLeft, alpha = alpha)
    }
}

/**
 * Edge Studio's peer pill (rounded rect + centred label). [zoom] × [scale] are applied to the
 * 1x measurement here, label included, so a zoomed-out name never spills out of its pill.
 */
@Suppress("LongParameterList")
internal fun DrawScope.drawPeerPill(
    center: Offset, m: NodeMeasurement, fillColor: Color, strokeColor: Color, strokeWidthPx: Float, textColor: Color,
    scale: Float, zoom: Float, alpha: Float,
) {
    val w = m.width * zoom * scale
    val h = m.bodyHeight * zoom * scale
    val topLeft = Offset(center.x - w * 0.5f, center.y - h * 0.5f)
    val corner = CornerRadius(h * 0.5f, h * 0.5f)
    drawRoundRect(color = fillColor, topLeft = topLeft, size = Size(w, h), cornerRadius = corner, alpha = alpha)
    drawRoundRect(color = strokeColor, topLeft = topLeft, size = Size(w, h), cornerRadius = corner, alpha = alpha * 0.9f, style = Stroke(width = strokeWidthPx * zoom * scale))
    drawScaledText(m.label, center, zoom * scale, textColor, alpha)
}

/**
 * A hero: portrait in a square pixel frame (gold, thicker, with a "YOU" tag for the local
 * player), name plate underneath.
 */
@Suppress("LongParameterList")
internal fun DrawScope.drawHeroNode(
    center: Offset, m: NodeMeasurement, portrait: ImageBitmap?, portraitTint: Color, frameColor: Color, frameWidthPx: Float,
    panelColor: Color, plateColor: Color, textColor: Color, tagFill: Color, tagText: Color,
    gapPx: Float, platePadPx: Float, scale: Float, zoom: Float, alpha: Float,
) {
    val k = zoom * scale
    val side = m.bodyHeight * k
    val half = side / 2f
    val tl = Offset(center.x - half, center.y - half)
    drawRect(color = panelColor, topLeft = tl, size = Size(side, side), alpha = alpha)
    val inset = frameWidthPx * k
    if (portrait != null) {
        val dstSide = (side - inset * 2f).roundToInt().coerceAtLeast(1)
        drawImage(
            image = portrait,
            srcOffset = IntOffset.Zero, srcSize = IntSize(portrait.width, portrait.height),
            dstOffset = IntOffset((tl.x + inset).roundToInt(), (tl.y + inset).roundToInt()), dstSize = IntSize(dstSide, dstSide),
            alpha = alpha, filterQuality = FilterQuality.Medium,
        )
    } else {
        drawRect(color = portraitTint, topLeft = Offset(tl.x + inset, tl.y + inset), size = Size(side - inset * 2, side - inset * 2), alpha = alpha)
    }
    drawRect(color = frameColor, topLeft = Offset(tl.x + inset / 2, tl.y + inset / 2), size = Size(side - inset, side - inset), alpha = alpha, style = Stroke(width = inset))

    // Name plate.
    val plateW = (m.label.size.width + platePadPx * 2f) * k
    val plateH = (m.label.size.height + platePadPx) * k
    val plateCenter = Offset(center.x, center.y + half + gapPx * k + plateH / 2f)
    drawRect(color = plateColor, topLeft = Offset(plateCenter.x - plateW / 2, plateCenter.y - plateH / 2), size = Size(plateW, plateH), alpha = alpha * 0.85f)
    drawScaledText(m.label, plateCenter, k, textColor, alpha)

    // "YOU" tag straddling the top edge of the frame.
    m.tag?.let { tag ->
        val tw = (tag.size.width + platePadPx * 2f) * k
        val th = tag.size.height * k
        val tc = Offset(center.x, center.y - half)
        drawRect(color = tagFill, topLeft = Offset(tc.x - tw / 2, tc.y - th / 2), size = Size(tw, th), alpha = alpha)
        drawScaledText(tag, tc, k, tagText, alpha)
    }
}
