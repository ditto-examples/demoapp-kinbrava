package com.ditto.runeraid.net

/** What the diagnostics lines show. */
data class DittoStatus(
    val sdkVersion: String = "",
    val mode: String = "",
    val started: Boolean = false,
    val syncActive: Boolean = false,
    val dataStreamsEnabled: Boolean = false,
    val localPeerKey: String = "",
    val remotePeers: List<String> = emptyList(),
    val transportMode: TransportMode = TransportMode.ALL,
    /** What's on right now (the player's sheet, or the host's table-wide switch). */
    val transportSet: TransportSet = TransportSet.ALL,
    /** Radios Ditto started with on this device (the sheet greys out the rest). */
    val transportsAvailable: TransportSet = TransportSet.ALL,
    val error: String? = null,
    /** This install's random 4-character device code (shown as "#K7Q2"; in presence metadata `code`). */
    val deviceCode: String = "",
)

/** Ditto credentials; the app fills them from BuildConfig (ditto.properties, git-ignored). */
data class DittoSettings(
    val databaseId: String,
    val connectUrl: String,
    val developmentToken: String,
    val offlineLicense: String,
)

object DittoConstants {
    const val TAG = StreamConstants.TAG
    const val DEVICE_CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

    fun loadOrCreateDeviceCode(store: KeyValueStore): String =
        store.getString("deviceCode")?.takeIf { it.length == 4 } ?: run {
            val code = String(CharArray(4) { DEVICE_CODE_ALPHABET.random() })
            store.putString("deviceCode", code)
            code
        }
}
