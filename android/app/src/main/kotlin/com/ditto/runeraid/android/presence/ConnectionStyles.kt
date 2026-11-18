package com.ditto.runeraid.android.presence

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.ditto.runeraid.net.LinkType

/**
 * Per-transport line styling, ported from Ditto Edge Studio (Android) `ConnectionStyles.kt`.
 * The dash patterns are shape-distinct so color is never the only cue:
 *
 *   bluetooth   -> [2, 7]              tiny dots, wide gaps
 *   LAN         -> [20, 6]             long bars
 *   p2pWiFi     -> [6, 6]              equal dash + gap
 *   webSocket   -> [12, 5, 2, 5]       dash-dot
 *   multicast   -> [2, 3]              dotted
 *   cloud       -> [10, 5] + circles   short dash + glyphs
 *
 * The game is always dark, so only Edge Studio's dark-theme colors are kept.
 */
internal val DashBluetoothDp: FloatArray = floatArrayOf(2f, 7f)
internal val DashLanDp: FloatArray = floatArrayOf(20f, 6f)
internal val DashP2pWifiDp: FloatArray = floatArrayOf(6f, 6f)
internal val DashWebSocketDp: FloatArray = floatArrayOf(12f, 5f, 2f, 5f)
internal val DashMulticastDp: FloatArray = floatArrayOf(2f, 3f)
internal val DashCloudDp: FloatArray = floatArrayOf(10f, 5f)

private val Bluetooth = Color(0xFF3D8FE8)
private val Lan = Color(0xFF1FA858)
private val P2pWifi = Color(0xFFE04657)
private val WebSocket = Color(0xFFF09518)
private val Multicast = Color(0xFFFFD60A)
internal val CloudColor = Color(0xFF9445D6)
private val Fallback = Color(0xFF999999)

@Immutable
internal data class DashKey(val type: LinkType, val isCloud: Boolean)

/** Stroke color for a transport; any cloud edge is purple whatever its nominal type. */
internal fun connectionColor(type: LinkType, isCloud: Boolean): Color {
    if (isCloud) return CloudColor
    return when (type) {
        LinkType.BLUETOOTH -> Bluetooth
        LinkType.LAN -> Lan
        LinkType.P2P_WIFI -> P2pWifi
        LinkType.WEBSOCKET -> WebSocket
        LinkType.MULTICAST -> Multicast
        LinkType.UNKNOWN -> Fallback
    }
}

internal fun dashIntervalsDp(type: LinkType, isCloud: Boolean): FloatArray = when {
    isCloud -> DashCloudDp
    type == LinkType.BLUETOOTH -> DashBluetoothDp
    type == LinkType.LAN -> DashLanDp
    type == LinkType.P2P_WIFI -> DashP2pWifiDp
    type == LinkType.WEBSOCKET -> DashWebSocketDp
    type == LinkType.MULTICAST -> DashMulticastDp
    else -> DashP2pWifiDp
}

/** (type × isCloud) → PathEffect, built once per density so drawBehind allocates nothing. */
@Composable
internal fun rememberDashEffects(): Map<DashKey, PathEffect> {
    val density = LocalDensity.current
    return remember(density) {
        buildMap {
            for (type in LinkType.entries) for (isCloud in listOf(false, true)) {
                val intervals = dashIntervalsDp(type, isCloud)
                val px = FloatArray(intervals.size) { i -> with(density) { intervals[i].dp.toPx() } }
                put(DashKey(type, isCloud), PathEffect.dashPathEffect(px, 0f))
            }
        }
    }
}
