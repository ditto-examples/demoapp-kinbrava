package com.ditto.runeraid.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ditto.runeraid.net.ArenaLayout
import com.ditto.runeraid.net.ArenaStage
import com.ditto.runeraid.rules.NumberText
import com.ditto.runeraid.net.PlayerLabel

// The PvP Arena's look (design docs/superpowers/specs/2026-11-22-pvp-arena-look-design.md, Stage 1): the arena backdrop
// the opponent stands in, and the party area (the same art zoomed from below) with your card and its big power gauge.
// Presentation only. The duel's layout (ArenaDuel) and the opponent card live with the rest of the Arena in MainActivity.kt.
// Twins of RRNet's ArenaView / ArenaViews.swift.

/** The arenas' frame line (the mockup's brown border). */
private val ArenaEdge = Color(0xFF6B4A29)

/**
 * A party member's card in [ArenaPartyArea]. [power] is read only where the gauge draws (a duel's power changes ~10 times a
 * second). [chips] are its status words (SHIELD UP, POISONED, WEAK: FIRE …) and their colours. Me is last in the list.
 */
data class ArenaPartyMember(
    val name: String,
    val portraitId: Int,
    val classId: String,
    val hp: Int,
    val maxHp: Int,
    val power: () -> Double,
    val maxPower: Int,
    val isMe: Boolean,
    val chips: List<Pair<String, Color>> = emptyList(),
    /**
     * Phase 5: a watched tournament match's side A in the party card (big, as me), but not this phone's hero: no "(you)",
     * and no power gauge (no power is on the spectator's wire).
     */
    val watched: Boolean = false,
    /**
     * Phase 7 (2v2): the hero's slot (its card's place is reported for drops), the drop ring while a card is dragged, no
     * gauge when its power isn't on the wire (my partner), dimmed while knocked out, TalkBack's "Cast {card} on {name}"
     * actions, and who is aiming a card at it (the aim indicator). Swift twin: the same fields.
     */
    val slot: Int? = null,
    val ring: Color? = null,
    val showsPower: Boolean = true,
    val dimmed: Boolean = false,
    val actions: List<Pair<String, () -> Unit>> = emptyList(),
    val aimedBy: List<DuelAimBadge> = emptyList(),
)

/**
 * Phase 7 (2v2): a hero aiming a card at the hero whose card shows this: the caster's portrait ringed in the card's element
 * colour, fainter while the drag has just started. Swift twin: `DuelAimBadge`.
 */
data class DuelAimBadge(val caster: Int, val portraitId: Int, val color: Color, val progress: Float)

/**
 * The aim indicator (2v2): every hero aiming at this card, small portraits in a row. A small static composable over its
 * card (guide 06, "Adding an effect on Android": no clock, its alpha a layer property with ModulateAlpha); it changes only
 * when an aim does. Hidden from TalkBack (INCOMING! and the Message card say it). Swift twin: `DuelAimBadges`.
 */
@Composable
fun DuelAimBadges(badges: List<DuelAimBadge>, modifier: Modifier = Modifier) {
    if (badges.isEmpty()) return
    Row(modifier.clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        badges.forEach { b ->
            Box(Modifier.size(18.dp).graphicsLayer {
                alpha = 0.45f + 0.55f * b.progress.coerceIn(0f, 1f)
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }.border(3.dp, b.color, CircleShape)) { PortraitDotPublic(b.portraitId, 18) }
        }
    }
}

/**
 * The arena's backdrop (`background_arena_<id>.png`, drawn like a Raid room in its own cached layer; the dark gradient when
 * it's missing) with [content] over it.
 */
@Composable
fun ArenaStageBackdrop(stage: ArenaStage, modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    // Not one cached layer: measured worse (fix round 2, 7.0–7.5 % janky against 4.9–6.3 %), its re-draws on every opponent
    // change and the clock cost more than the composite saves. The opponent card has its own small layer.
    Box(modifier.clipToBounds().border(2.dp, ArenaEdge)) {
        RoomBackdropView(stage.wing, Modifier.matchParentSize(), cached = false)
        content()
    }
}

/**
 * Your party, under the hand: the arena's art zoomed [ArenaLayout.ZOOM]× from the bottom centre under a black
 * [ArenaLayout.SHADE] overlay (one cached layer, [RoomBackdropView]), and each member as a full-width card stacked at the
 * bottom, me last and the largest with a [ArenaLayout.GAUGE_DP] power gauge. 1v1 passes only me; 2v2's teammate drops in
 * above. With no members (the countdown) only the art shows.
 */
@Composable
fun ArenaPartyArea(stage: ArenaStage, members: List<ArenaPartyMember>, modifier: Modifier,
                   /** The match's balance (the client's): class names and power names. */
                   balance: com.ditto.runeraid.rules.Balance,
                   /** A wide one column ([com.ditto.runeraid.net.ArenaDuelLayout.large]): bigger cards and gauge. */
                   large: Boolean = false,
                   /** Phase 7: each member card with a slot reports its place (the duel's drops). */
                   onPlaced: ((Int, LayoutCoordinates) -> Unit)? = null,
                   /** Phase 7: a caption over the cards (the team's name), top left. */
                   caption: String? = null) {
    // The area's height from its last layout (not a BoxWithConstraints: a subcomposition per panel cost the duel's main
    // thread on every State; the height changes only with the window).
    var heightPx by remember { mutableIntStateOf(0) }
    Box(modifier.clipToBounds().border(2.dp, ArenaEdge).onSizeChanged { heightPx = it.height }) {
        RoomBackdropView(stage.wing, Modifier.matchParentSize(), alignment = Alignment.BottomCenter, zoom = ArenaLayout.ZOOM,
            shade = ArenaLayout.SHADE, cached = false)
        caption?.let {
            Text(it, color = GoldPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.TopStart).padding(horizontal = 10.dp, vertical = 4.dp))
        }
        if (members.isEmpty()) return@Box
        val maxHeight = with(LocalDensity.current) { heightPx.toDp() }
        val gap = 6.dp
        val pad = 6.dp
        // Each member's share of the height. Roomy (the power's name and numbers on their own line over the gauge) needs
        // about 57 + 50 dp per unit of font scale (padding, gauge and gaps; the three text lines grow with the text);
        // under that the power goes to one row (name, gauge, numbers), so the gauge keeps its full height.
        val share = (maxHeight - pad * 2 - gap * (members.size - 1)) / members.size
        val fontScale = LocalDensity.current.fontScale
        // (Large cards: about 71 + 54 dp; their text and gauge are bigger.)
        val roomy = share >= (if (large) 71f + 54f * fontScale else 57f + 50f * fontScale).dp
        // …and the status words their own line under the name (about 16 dp per unit of font scale more).
        val chipsLine = share >= (if (large) 74f + 72f * fontScale else 60f + 66f * fontScale).dp
        Column(Modifier.fillMaxSize().padding(pad), verticalArrangement = Arrangement.spacedBy(gap, Alignment.Bottom)) {
            members.forEach { m ->
                val slot = m.slot
                Box(if (slot != null && onPlaced != null) Modifier.onPlaced { onPlaced(slot, it) } else Modifier) {
                    ArenaMemberCard(m, roomy, chipsLine, balance, large)
                    m.ring?.let { Box(Modifier.matchParentSize().border(3.dp, it, RoundedCornerShape(10.dp))) }
                    DuelAimBadges(m.aimedBy, Modifier.align(Alignment.TopEnd).padding(6.dp))
                }
            }
        }
    }
}

/** One member's card: portrait, name (and "(you)"), class, HP, and the power gauge (you: [ArenaLayout.GAUGE_DP] tall). */
@Composable
private fun ArenaMemberCard(m: ArenaPartyMember, roomy: Boolean, chipsLine: Boolean, balance: com.ditto.runeraid.rules.Balance, large: Boolean) {
    val heroClass = remember(balance, m.classId) { balance.classes.firstOrNull { it.id == m.classId } }
    val classTitle = PlayerLabel.classTitle(m.classId, heroClass?.name)
    val name = PlayerLabel.name(m.name, classTitle)
    val hpText = "${NumberText.grouped(m.hp)} / ${NumberText.grouped(m.maxHp)} HP"
    val big = m.isMe
    val you = m.isMe && !m.watched
    Box(Modifier.fillMaxWidth().then(if (m.dimmed) Modifier.graphicsLayer { alpha = 0.55f; compositingStrategy = CompositingStrategy.ModulateAlpha } else Modifier).semantics {
        contentDescription = (if (you) "You, " else "") + "$name, $classTitle, $hpText"
        // Phase 7 (2v2): "Cast {card} on {name}", one per card I can cast on this hero now.
        if (m.actions.isNotEmpty()) customActions = m.actions.map { (label, run) -> CustomAccessibilityAction(label) { run(); true } }
    }) {
        // The frame in its own cached layer: one image a frame instead of nine (the gauge beside it changes every State).
        FramePanelPublic("you_card_frame", Modifier.matchParentSize().then(OffscreenLayer), 0.28f)
        Row(Modifier.fillMaxWidth().padding(horizontal = if (large) 18.dp else 14.dp, vertical = if (large) 10.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (large) 14.dp else 10.dp)) {
            PortraitDotPublic(m.portraitId, if (big && large) 72 else if (big && roomy) 52 else if (big) 40 else 34)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                // Name and class. Status words (SHIELD UP, WEAK: FIRE …) get their own line when there's room, else they take the
                // class's place and give way to the name.
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (you) "$name (you)" else name, color = if (m.isMe) GoldPublic else TextColorPublic, fontFamily = PixelifyPublic,
                        fontWeight = FontWeight.Bold, fontSize = if (big && large) 18.sp else if (big) 14.sp else 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (m.chips.isEmpty() || chipsLine) Text(classTitle, color = MutedPublic, fontFamily = PixelifyPublic, fontSize = if (large) 13.sp else 11.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    else Chips(m.chips, Modifier.weight(1f, fill = false))
                }
                if (m.chips.isNotEmpty() && chipsLine) Chips(m.chips, Modifier)
                // HP: the bar and its numbers.
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MemberHp(m.hp, m.maxHp, Modifier.weight(1f), if (large) 10.dp else 8.dp)
                    Text(hpText, color = TextColorPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold, fontSize = if (large) 13.sp else 11.sp, maxLines = 1)
                }
                // Roomy: the power's name and numbers over a full-width gauge; else one row (name, gauge, numbers).
                // The smooth fill at every effects level. Stepping it at reduced effects (whole pips, fix round 4) cut the
                // frames 4x but each lone frame then ran at the floor clocks: janky frames per minute went up, 92-110 smooth
                // against 190-194 stepped (fix round 5, Fold5 inner, Game Mode standard), so the ruling keeps it smooth.
                // `stepped = true` is the one-line way back.
                if (!m.watched && m.showsPower) PowerBarPublic(m.power, m.maxPower, heroClass?.powerName ?: "Power", powerColorPublic(m.classId), compact = !roomy,
                    pipHeight = if (big && large) com.ditto.runeraid.net.ArenaDuelLayout.GAUGE_LARGE_DP.dp
                        else if (big) ArenaLayout.GAUGE_DP.dp else (ArenaLayout.GAUGE_DP / 2).dp,
                    stepped = false)
            }
        }
    }
}

/** A member's status words in one line, in their colours (cut at the end when the line is short). */
@Composable
private fun Chips(chips: List<Pair<String, Color>>, modifier: Modifier) {
    val text = androidx.compose.ui.text.buildAnnotatedString {
        chips.forEachIndexed { i, (word, color) ->
            if (i > 0) append(" · ")
            withStyle(androidx.compose.ui.text.SpanStyle(color = color)) { append(word) }
        }
    }
    Text(text, fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        color = MutedPublic, modifier = modifier)
}

/** A party member's HP bar (green; its numbers beside it). */
@Composable
private fun MemberHp(hp: Int, maxHp: Int, modifier: Modifier, height: androidx.compose.ui.unit.Dp) {
    Box(modifier.height(height).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(3.dp))) {
        Box(Modifier.fillMaxWidth((hp.coerceAtLeast(0) / maxOf(1, maxHp).toFloat()).coerceIn(0f, 1f)).fillMaxHeight()
            .background(OkPublic, RoundedCornerShape(3.dp)))
    }
}

// ---- Previews (Android Studio / the android CLI): the party area with me alone (1v1) and with a teammate (2v2), at
// 360 × 800 and the Fold5 cover's size. Mock members only; 2v2 isn't played yet (spec: Stage 1).

private fun previewMembers(teammate: Boolean): List<ArenaPartyMember> = listOfNotNull(
    if (teammate) ArenaPartyMember("Borin", 9, "cleric", 165, 300, power = { 2.55 }, maxPower = 10, isMe = false) else null,
    ArenaPartyMember("Freya", 1, "warrior", 353, 420, power = { 4.6 }, maxPower = 10, isMe = true,
        chips = listOf("SHIELD UP" to GoldPublic, "WEAK: FIRE" to Color(0xFFFF613D))),
)

@Composable
private fun PartyPreview(teammate: Boolean) {
    val stage = ArenaStage.forOverride("lava_bridge") ?: ArenaStage.ALL.first()
    val split = ArenaLayout.split(heightDp = 700, partySize = if (teammate) 2 else 1, fontScale = 1f, tight = false)
    Box(Modifier.fillMaxSize().background(ArenaBackgroundColor), contentAlignment = Alignment.BottomCenter) {
        ArenaPartyArea(stage, previewMembers(teammate), Modifier.fillMaxWidth().height(split.party.dp).padding(horizontal = 16.dp),
            com.ditto.runeraid.rules.Balance.default)
    }
}

@Preview(name = "Party · 1v1 · 360×800", widthDp = 360, heightDp = 800)
@Composable
private fun ArenaPartyOnePreview() = PartyPreview(teammate = false)

@Preview(name = "Party · 2v2 · 360×800", widthDp = 360, heightDp = 800)
@Composable
private fun ArenaPartyTwoPreview() = PartyPreview(teammate = true)

@Preview(name = "Party · 1v1 · Fold5 cover", widthDp = 344, heightDp = 882, fontScale = 1.3f)
@Composable
private fun ArenaPartyOneCoverPreview() = PartyPreview(teammate = false)

@Preview(name = "Party · 2v2 · Fold5 cover", widthDp = 344, heightDp = 882, fontScale = 1.3f)
@Composable
private fun ArenaPartyTwoCoverPreview() = PartyPreview(teammate = true)
