package com.ditto.runeraid.android

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ditto.runeraid.net.DittoStatus
import com.ditto.runeraid.net.TransportSet

private val Ok = Color(0xFF73D98C)
private val Warn = Color(0xFFFF7A45)
private val PanelColor = Color(0xFF21192E)

/**
 * An icon button's size: [drawn] in the layout (the fight header: 22 dp; elsewhere 40) but at least 44 dp to tap, an
 * invisible hit area centred on it that takes no layout room.
 */
private fun Modifier.hitArea(drawn: androidx.compose.ui.unit.Dp, hit: androidx.compose.ui.unit.Dp = 44.dp): Modifier =
    this.then(Modifier.layout { measurable, _ ->
        val d = drawn.roundToPx()
        val h = maxOf(hit.roundToPx(), d)
        val p = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(h, h))
        val box = if (d >= 40.dp.roundToPx()) h else d
        layout(box, box) { p.place((box - h) / 2, (box - h) / 2) }
    })

/** Pixel-art cog (PixelLab cog icon) that opens System Configuration. */
@Composable
fun CogButton(drawn: androidx.compose.ui.unit.Dp = 40.dp, onClick: () -> Unit) {
    val image = remember { Portraits.icon("cog") }
    Box(
        Modifier.hitArea(drawn).clickable(onClickLabel = "System configuration", role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "System configuration" },
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) Image(image, null, filterQuality = FilterQuality.None, modifier = Modifier.size(drawn))
        else Text("⚙", color = GoldPublic, fontSize = (drawn.value * 0.65f).sp)
    }
}

/** Pixel-art presence icon (art/icons/presence.png) that opens the full-screen presence graph. */
@Composable
fun PresenceButton(drawn: androidx.compose.ui.unit.Dp = 40.dp, onClick: () -> Unit) {
    val image = remember { Portraits.icon("presence") }
    Box(
        Modifier.hitArea(drawn).clickable(onClickLabel = "Presence graph", role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Presence graph" },
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) Image(image, null, filterQuality = FilterQuality.None, modifier = Modifier.size(drawn))
        else Text("◉", color = GoldPublic, fontSize = (drawn.value * 0.65f).sp)
    }
}

/**
 * The three radio toggles (Wi-Fi, P2P Wi-Fi / Wi-Fi Aware, Bluetooth; any mix, at least one on): System
 * Configuration's Network section. The screen applies [choice] when it closes.
 */
@Composable
fun TransportToggles(status: DittoStatus, choice: TransportSet, onChoice: (TransportSet) -> Unit) {
    var hint by remember { mutableStateOf<String?>(null) }
    val available = status.transportsAvailable
    fun flip(isOn: Boolean, canUse: Boolean, next: TransportSet) {
        if (!canUse) return
        if (isOn && choice.count == 1) { hint = "Keep at least one on, or this device can't reach anyone."; return }
        hint = null
        onChoice(next)
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RadioToggle("Wi-Fi", "Shared Wi-Fi network. Fastest when everyone is on the same access point.", "net_wifi", choice.wifi, available.wifi) {
            flip(choice.wifi, available.wifi, choice.copy(wifi = !choice.wifi))
        }
        RadioToggle("P2P Wi-Fi", "Only can communicate with devices on the same Platform (Apple or Android)", "net_p2p", choice.p2pWifi, available.p2pWifi) {
            flip(choice.p2pWifi, available.p2pWifi, choice.copy(p2pWifi = !choice.p2pWifi))
        }
        RadioToggle("Bluetooth", "Bluetooth LE. Slower, but works anywhere and between iPhone and Android.", "net_bluetooth", choice.bluetooth, available.bluetooth) {
            flip(choice.bluetooth, available.bluetooth, choice.copy(bluetooth = !choice.bluetooth))
        }
        hint?.let { Text(it, color = Warn, fontWeight = FontWeight.Bold, fontSize = 12.sp) }
    }
}

/** One radio as a pixel-art toggle: gold frame and bright icon when on, dark and dimmed when off. */
@Composable
private fun RadioToggle(name: String, detail: String, icon: String, isOn: Boolean, available: Boolean, onClick: () -> Unit) {
    val image = remember(icon) { Portraits.icon(icon) }
    Box(
        Modifier.fillMaxWidth().alpha(if (available) 1f else 0.4f)
            .clickable(role = Role.Switch, onClick = onClick)
            .semantics { contentDescription = "$name, ${if (isOn) "on" else "off"}" },
    ) {
        if (isOn) FramePanelPublic("hero_card_frame", Modifier.matchParentSize())
        else Box(Modifier.matchParentSize().background(PanelColor, RoundedCornerShape(10.dp)).border(1.5.dp, MutedPublic.copy(alpha = 0.35f), RoundedCornerShape(10.dp)))
        // Same size on and off (only the look changes), so nothing below moves when toggling.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 26.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (image != null) {
                Image(
                    image, null, filterQuality = FilterQuality.None, alpha = if (isOn) 1f else 0.45f,
                    colorFilter = if (isOn) null else ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }),
                    modifier = Modifier.size(48.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(name, color = if (isOn) GoldPublic else TextColorPublic, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(if (available) detail else "Not available on this device.", color = MutedPublic, fontSize = 11.sp)
            }
            Spacer(Modifier.width(4.dp))
            // Fixed width, so ON/OFF never changes how the text wraps (tile height stays put).
            Text(if (isOn) "ON" else "OFF", color = if (isOn) BackgroundPublic else MutedPublic, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.width(56.dp).background(if (isOn) Ok else Color.Black.copy(alpha = 0.4f), CircleShape).padding(vertical = 4.dp))
        }
    }
}

val TransportSetSaver = androidx.compose.runtime.saveable.Saver<TransportSet, BooleanArray>(
    save = { booleanArrayOf(it.wifi, it.p2pWifi, it.bluetooth) },
    restore = { TransportSet(wifi = it[0], p2pWifi = it[1], bluetooth = it[2]) },
)
