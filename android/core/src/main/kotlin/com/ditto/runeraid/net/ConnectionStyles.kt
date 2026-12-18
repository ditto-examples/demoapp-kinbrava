package com.ditto.runeraid.net

/**
 * Per-transport line styling. Values match the Apple viewer (RRNet `MeshColors`), so every
 * Rune Raid device draws a link the same way. Lines are 2 wide with round caps; a 0 is a round
 * dot, and the caps eat 2 of every gap. Each type has its own shape so color is never the only cue:
 *
 *   LAN         -> []                  solid
 *   bluetooth   -> [0, 6]              dotted
 *   p2pWiFi     -> [10, 7]             dashed
 *   webSocket   -> [12, 6, 0, 6]       dash-dot
 *   multicast   -> [12, 6, 0, 5, 0, 6] dash-dot-dot
 *   cloud       -> [20, 8] + circles   long dash + glyphs
 *   other       -> [4, 6]              short dash
 */
val DashBluetoothDp: FloatArray = floatArrayOf(0f, 6f)
val DashLanDp: FloatArray = floatArrayOf()
val DashP2pWifiDp: FloatArray = floatArrayOf(10f, 7f)
val DashWebSocketDp: FloatArray = floatArrayOf(12f, 6f, 0f, 6f)
val DashMulticastDp: FloatArray = floatArrayOf(12f, 6f, 0f, 5f, 0f, 6f)
val DashCloudDp: FloatArray = floatArrayOf(20f, 8f)
val DashOtherDp: FloatArray = floatArrayOf(4f, 6f)

const val CONNECTION_COLOR_BLUETOOTH: Long = 0xFF0A85FF
const val CONNECTION_COLOR_LAN: Long = 0xFF33C759
const val CONNECTION_COLOR_P2P_WIFI: Long = 0xFFC71A38
const val CONNECTION_COLOR_WEBSOCKET: Long = 0xFFFF9400
const val CONNECTION_COLOR_MULTICAST: Long = 0xFFFFD60A
const val CLOUD_COLOR_ARGB: Long = 0xFFB052DE
const val CONNECTION_COLOR_FALLBACK: Long = 0xFF8F8F8F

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
    else -> DashOtherDp
}
