package com.ditto.runeraid.net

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
val DashBluetoothDp: FloatArray = floatArrayOf(2f, 7f)
val DashLanDp: FloatArray = floatArrayOf(20f, 6f)
val DashP2pWifiDp: FloatArray = floatArrayOf(6f, 6f)
val DashWebSocketDp: FloatArray = floatArrayOf(12f, 5f, 2f, 5f)
val DashMulticastDp: FloatArray = floatArrayOf(2f, 3f)
val DashCloudDp: FloatArray = floatArrayOf(10f, 5f)

const val CONNECTION_COLOR_BLUETOOTH: Long = 0xFF3D8FE8
const val CONNECTION_COLOR_LAN: Long = 0xFF1FA858
const val CONNECTION_COLOR_P2P_WIFI: Long = 0xFFE04657
const val CONNECTION_COLOR_WEBSOCKET: Long = 0xFFF09518
const val CONNECTION_COLOR_MULTICAST: Long = 0xFFFFD60A
const val CLOUD_COLOR_ARGB: Long = 0xFF9445D6
const val CONNECTION_COLOR_FALLBACK: Long = 0xFF999999

data class DashKey(val type: LinkType, val isCloud: Boolean)

/** Stroke ARGB color for a transport; any cloud edge is purple whatever its nominal type. */
fun connectionColorArgb(type: LinkType, isCloud: Boolean): Long {
    if (isCloud) return CLOUD_COLOR_ARGB
    return when (type) {
        LinkType.BLUETOOTH -> CONNECTION_COLOR_BLUETOOTH
        LinkType.LAN -> CONNECTION_COLOR_LAN
        LinkType.P2P_WIFI -> CONNECTION_COLOR_P2P_WIFI
        LinkType.WEBSOCKET -> CONNECTION_COLOR_WEBSOCKET
        LinkType.MULTICAST -> CONNECTION_COLOR_MULTICAST
        LinkType.UNKNOWN -> CONNECTION_COLOR_FALLBACK
    }
}

fun dashIntervalsDp(type: LinkType, isCloud: Boolean): FloatArray = when {
    isCloud -> DashCloudDp
    type == LinkType.BLUETOOTH -> DashBluetoothDp
    type == LinkType.LAN -> DashLanDp
    type == LinkType.P2P_WIFI -> DashP2pWifiDp
    type == LinkType.WEBSOCKET -> DashWebSocketDp
    type == LinkType.MULTICAST -> DashMulticastDp
    else -> DashP2pWifiDp
}
