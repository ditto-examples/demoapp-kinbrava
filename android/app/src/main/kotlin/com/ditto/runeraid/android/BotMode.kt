package com.ditto.runeraid.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ditto.runeraid.bot.BotGesture
import com.ditto.runeraid.bot.BotPlayer
import com.ditto.runeraid.bot.BotSkill
import com.ditto.runeraid.net.TableClient
import com.ditto.runeraid.rules.Balance

// Bot mode (docs/superpowers/specs/2026-11-18-demo-bots-design.md): the header badge (its settings are in
// System Configuration, SystemConfig.kt), and the "finger" that acts out each bot move on screen. Twin of RRNet's BotModeView.swift.

private val BotGold = Color(0xFFFFD75E)
private val BotText = Color(0xFFF2EAD8)
private val BotMuted = Color(0xFFB9AED0)
private val BotPanel = Color(0xFF21192E)
private val BotBackground = Color(0xFF14101C)
private val BotWarn = Color(0xFFFF7A45)

/** "BOT" in the header while bot mode is on; tap it to open System Configuration (change or stop the bot). */
@Composable
fun BotBadge(skill: BotSkill, compact: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.background(BotGold.copy(alpha = 0.18f), RoundedCornerShape(6.dp)).border(2.dp, BotGold, RoundedCornerShape(6.dp))
            .clickable(onClickLabel = "Bot mode settings", role = Role.Button, onClick = onClick)
            .padding(horizontal = if (compact) 5.dp else 8.dp, vertical = if (compact) 2.dp else 4.dp)
            .semantics { contentDescription = "Bot mode on, ${skill.name.lowercase()}. Tap to change or stop." },
    ) {
        Text("BOT", color = BotGold, fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, fontSize = if (compact) 10.sp else 14.sp)
    }
}

/**
 * Where the bot's finger is for [g] at [nowMs] (root px), from [from] (the card, potion, loot button
 * or catch bar) to [to] (the target), with the gesture's wobble. Null when the gesture is over.
 */
fun botFingerAt(g: BotGesture, nowMs: Long, from: Rect, to: Rect?, density: Float): Offset? {
    if (nowMs < g.startMs || nowMs > g.releaseMs + FADE_MS) return null
    val start = from.center
    val end = to?.center ?: start
    val t = when {
        nowMs <= g.pressMs -> 0f
        nowMs >= g.releaseMs -> 1f
        else -> (nowMs - g.pressMs).toFloat() / (g.releaseMs - g.pressMs).coerceAtLeast(1)
    }
    val eased = t * t * (3 - 2 * t)
    // Same size on both platforms: a share of the card's width plus a fixed 100 dp/pt, doubled.
    val wobble = BotPlayer.wobble(g.wobbleSeed, t) * (from.width + 100f * density) * 2f
    return Offset(start.x + (end.x - start.x) * eased + wobble, start.y + (end.y - start.y) * eased)
}

/** How far the dragged card has moved from its place in the hand (root px), or null when not dragging it. */
fun botCardDrag(g: BotGesture, nowMs: Long, card: Rect, to: Rect?, density: Float): Offset? {
    if (g.kind != BotGesture.Kind.CARD && g.kind != BotGesture.Kind.POTION) return null
    if (nowMs < g.pressMs || nowMs >= g.releaseMs) return null
    val p = botFingerAt(g, nowMs, card, to, density) ?: return null
    return p - card.center
}

/** Whether the bot's finger is on this gesture's card but hasn't dragged yet (the card lifts). */
fun botPressing(g: BotGesture, nowMs: Long): Boolean = nowMs in g.startMs until g.pressMs

const val FADE_MS = 260L

/**
 * The bot's finger (the fight and the room results): a soft touch dot that follows each gesture (press, drag, release,
 * fade), as a small box moved in its own layer
 * (`graphicsLayer { translationX/Y }`). [finger] (in the parent's px, null = hidden) is read only in that layer, and
 * [pressed] / [missed] through derived flags in its draw, so the finger moving every frame recomposes nothing and
 * redraws only this dot.
 */
@Composable
fun BotFingerDot(finger: () -> Offset?, pressed: () -> Boolean, missed: () -> Boolean, modifier: Modifier = Modifier) {
    // The latest lambdas (a caller may pass new ones), read through derived flags so a frame that changes neither
    // redraws nothing.
    val latestPressed = rememberUpdatedState(pressed)
    val latestMissed = rememberUpdatedState(missed)
    val isPressed = remember { derivedStateOf { latestPressed.value() } }
    val isMissed = remember { derivedStateOf { latestMissed.value() } }
    // The outer ring is 1.5 × the 22 dp dot: the box is exactly that wide.
    Box(modifier.size(66.dp)
        .graphicsLayer {
            val p = finger()
            if (p == null) {
                alpha = 0f
            } else {
                alpha = 1f
                translationX = p.x - size.width / 2f
                translationY = p.y - size.height / 2f
            }
        }
        .drawBehind {
            val r = 22.dp.toPx()
            drawCircle(Color.White.copy(alpha = if (isPressed.value) 0.22f else 0.12f), radius = r * 1.5f, center = center)
            drawCircle(Color.White.copy(alpha = 0.55f), radius = r, center = center)
            drawCircle(if (isMissed.value) BotWarn else BotGold, radius = r, center = center, style = Stroke(width = 2.dp.toPx()))
        })
}

/** The small "BOT" tag on a host bot's party and lobby cards. */
@Composable
fun BotTag() {
    Text("BOT", color = BotBackground, fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, fontSize = 8.sp, maxLines = 1,
        modifier = Modifier.background(BotGold.copy(alpha = 0.85f), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp, vertical = 1.dp))
}
