package com.ditto.runeraid.net

/**
 * The words of the missing-permissions line a lobby shows while Bluetooth or nearby Wi-Fi isn't granted yet, and of its
 * grant button (Android only: iOS asks once at launch and has no such line). The retired Compose lobbies' words, kept in
 * one place for every Android page that shows the line.
 */
object PermissionText {
    /** The grant button's title. */
    const val GRANT = "Grant Bluetooth & nearby Wi-Fi"

    /** "Missing: BLUETOOTH_SCAN, NEARBY_WIFI_DEVICES" for the not-yet-granted [permissions] (full manifest names). */
    fun missingLine(permissions: List<String>): String =
        "Missing: " + permissions.joinToString { it.substringAfterLast('.') }
}
