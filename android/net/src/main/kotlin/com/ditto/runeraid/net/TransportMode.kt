package com.ditto.runeraid.net

import com.ditto.runeraid.proto.TransportMode as ProtoTransportMode

/**
 * Demo control: which Ditto transports this device keeps on. Same four modes as the Swift
 * TransportMode. On Android, peer-to-peer Wi-Fi is Wi-Fi Aware (it doesn't talk to Apple's AWDL).
 */
enum class TransportMode(val label: String, val detail: String) {
    ALL("All", "Every transport: Bluetooth, Wi-Fi network, Wi-Fi Aware."),
    WIFI("Wi-Fi", "Wi-Fi network (LAN) only. Needs an access point."),
    P2P_WIFI("P2P Wi-Fi", "Wi-Fi Aware only. It doesn't talk to Apple's AWDL, so this phone drops off an Apple host."),
    BLUETOOTH("Bluetooth", "Bluetooth LE only. No Wi-Fi at all; works with iPhone and iPad."),
    ;

    val proto: ProtoTransportMode
        get() = when (this) {
            ALL -> ProtoTransportMode.TRANSPORT_MODE_ALL
            WIFI -> ProtoTransportMode.TRANSPORT_MODE_WIFI
            P2P_WIFI -> ProtoTransportMode.TRANSPORT_MODE_P2P_WIFI
            BLUETOOTH -> ProtoTransportMode.TRANSPORT_MODE_BLUETOOTH
        }

    companion object {
        fun fromProto(mode: ProtoTransportMode): TransportMode? = when (mode) {
            ProtoTransportMode.TRANSPORT_MODE_ALL -> ALL
            ProtoTransportMode.TRANSPORT_MODE_WIFI -> WIFI
            ProtoTransportMode.TRANSPORT_MODE_P2P_WIFI -> P2P_WIFI
            ProtoTransportMode.TRANSPORT_MODE_BLUETOOTH -> BLUETOOTH
            else -> null
        }

        /** Test runs: ble | lan | p2p | all. */
        fun fromArg(arg: String?): TransportMode? = when (arg) {
            "ble" -> BLUETOOTH
            "lan" -> WIFI
            "p2p" -> P2P_WIFI
            "all" -> ALL
            else -> null
        }
    }
}

/**
 * Which of the three radios this device keeps on (the player's network sheet). Any combination;
 * the sheet keeps at least one on. A radio only turns on if Ditto started with it on here (Android
 * has no AWDL; peer-to-peer Wi-Fi is Wi-Fi Aware). Twin of the Swift TransportSet.
 */
data class TransportSet(val wifi: Boolean = true, val p2pWifi: Boolean = true, val bluetooth: Boolean = true) {
    val count: Int get() = listOf(wifi, p2pWifi, bluetooth).count { it }

    /** The single mode this set equals, if any. */
    val mode: TransportMode?
        get() = TransportMode.entries.firstOrNull { of(it) == this }

    val label: String
        get() = if (this == ALL) "All" else listOfNotNull(
            if (wifi) "Wi-Fi" else null, if (p2pWifi) "P2P Wi-Fi" else null, if (bluetooth) "Bluetooth" else null,
        ).joinToString(" + ").ifEmpty { "Off" }

    fun encode(): String = "${if (wifi) 1 else 0}${if (p2pWifi) 1 else 0}${if (bluetooth) 1 else 0}"

    companion object {
        val ALL = TransportSet()

        /** The host's table-wide modes (SetTransports) as a set. */
        fun of(mode: TransportMode) = TransportSet(
            wifi = mode == TransportMode.ALL || mode == TransportMode.WIFI,
            p2pWifi = mode == TransportMode.ALL || mode == TransportMode.P2P_WIFI,
            bluetooth = mode == TransportMode.ALL || mode == TransportMode.BLUETOOTH,
        )

        fun decode(s: String?): TransportSet =
            if (s == null || s.length != 3) ALL else TransportSet(s[0] == '1', s[1] == '1', s[2] == '1')
    }
}

/** Human names for Ditto presence connection types. */
fun describeLinks(transports: List<String>): String =
    if (transports.isEmpty()) "routed via another peer"
    else transports.joinToString(" + ") {
        when (it.lowercase()) {
            "accesspoint" -> "Wi-Fi"
            "p2pwifi" -> "P2P Wi-Fi"
            "bluetooth" -> "Bluetooth"
            "websocket" -> "Server"
            else -> it
        }
    }
