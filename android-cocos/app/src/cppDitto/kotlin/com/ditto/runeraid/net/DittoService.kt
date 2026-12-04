@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.ditto.runeraid.net

import android.content.Context
import android.util.Log
import com.ditto.runeraid.cocos.NativeDitto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Lightweight handle for the single open C++ Ditto instance (mirrors Ditto in kotlinDitto). */
class NativeDittoHandle internal constructor(
    val localPeerKey: String,
    val localDeviceName: String,
    val sdkVersion: String,
)

internal fun mapToJsonObject(map: Map<String, Any?>): JSONObject {
    val obj = JSONObject()
    for ((k, v) in map) {
        obj.put(k, toJsonValue(v))
    }
    return obj
}

private fun toJsonValue(value: Any?): Any = when (value) {
    null -> JSONObject.NULL
    is JSONObject, is JSONArray, is Boolean, is Int, is Long, is Double, is Float, is String -> value
    is Number -> value.toDouble()
    is Map<*, *> -> JSONObject().apply {
        for ((k, v) in value) {
            if (k != null) put(k.toString(), toJsonValue(v))
        }
    }
    is Iterable<*> -> JSONArray().apply {
        for (item in value) put(toJsonValue(item))
    }
    is Array<*> -> JSONArray().apply {
        for (item in value) put(toJsonValue(item))
    }
    else -> JSONObject.wrap(value) ?: value.toString()
}

/**
 * Owns the single C++ Ditto instance at application scope (Ditto kotlin-sdk skill:
 * "One Ditto instance, owned at application scope").
 */
class DittoService(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: DittoSettings,
) {

    private val prefs = context.getSharedPreferences("runeraid", Context.MODE_PRIVATE)

    /**
     * Generated once per install from [DEVICE_CODE_ALPHABET] (no 0/O, 1/I/L) and kept in
     * SharedPreferences "runeraid" / "deviceCode". Tells players apart in the presence graph.
     */
    val deviceCode: String by lazy {
        prefs.getString("deviceCode", null)?.takeIf { it.length == 4 } ?: run {
            val code = String(CharArray(4) { DEVICE_CODE_ALPHABET.random() })
            prefs.edit().putString("deviceCode", code).apply()
            code
        }
    }

    private val _status = MutableStateFlow(
        DittoStatus(
            sdkVersion = runCatching { NativeDitto.version() }.getOrDefault(""),
            deviceCode = deviceCode,
        ),
    )
    val status: StateFlow<DittoStatus> = _status.asStateFlow()

    @Volatile
    var ditto: NativeDittoHandle? = null
        private set

    private var presenceListener: NativeDitto.PresenceListener? = null

    /**
     * Test runs: connect straight to a host at [address] ("10.0.2.2:4040" = the Mac from an emulator,
     * which can't discover peers over mDNS). Kotlin skill transports.md: explicit peers go in the
     * TRANSPORTS_DISCOVERED_PEERS system setting (type 'force' = always connect). Local to this device.
     */
    fun connectTcp(address: String) {
        if (ditto == null) return
        // Only IPv4:port or host:port with safe characters (the value is placed in a DQL literal).
        if (!Regex("^[A-Za-z0-9.-]{1,253}:[0-9]{1,5}$").matches(address)) {
            Log.w(TAG, "ignoring tcpConnect '$address'")
            return
        }
        scope.launch(Dispatchers.IO) {
            try {
                NativeDitto.connectTcp(address)
                Log.i(TAG, "direct TCP peer: $address (test switch)")
            } catch (t: Throwable) {
                Log.w(TAG, "TCP peer setting failed", t)
            }
        }
    }

    @Volatile private var player: PlayerMetadata? = null
    @Volatile private var place: String = PlayerMetadata.Place.MENU

    /**
     * Tell the mesh who this player is: the selected hero's name, class and portrait go into Ditto
     * presence peer metadata, so hosts and opponents show "Freya" instead of the device name.
     */
    fun setPlayer(name: String, classId: String, portraitId: Int) {
        player = PlayerMetadata(name, classId, portraitId, deviceCode, place)
        if (ditto != null) applyPlayerMetadata()
    }

    /** No hero any more (CLEAR PLAYERS FROM DEVICE): presence metadata goes back to `{code, at}`. */
    fun clearPlayer() {
        player = null
        if (ditto != null) applyPlayerMetadata()
    }

    /**
     * Where this player is ([PlayerMetadata.Place]): drives how the presence graph draws us on
     * every device. Re-publishes the peer metadata only when the place actually changes.
     */
    fun setPlace(newPlace: String) {
        require(newPlace in PlayerMetadata.Place.all) { "unknown place '$newPlace'" }
        if (newPlace == place) return
        place = newPlace
        player = player?.copy(at = newPlace)
        if (ditto != null) applyPlayerMetadata()
    }

    /**
     * The full mesh for the presence graph screen (cold; collect it while the screen is on).
     * Empty until Ditto has started.
     */
    fun meshSnapshots(): Flow<MeshSnapshot> =
        status.map { it.started }.distinctUntilChanged().flatMapLatest { started ->
            val d = ditto
            if (started && d != null) MeshPresence(d, scope).snapshots() else emptyFlow()
        }

    private fun currentMetadataJson(): String =
        player?.let { PlayerMetadata.toJsonString(it) }
            ?: JSONObject().put("code", deviceCode).put("at", place).toString()

    private fun applyPlayerMetadata() {
        val json = currentMetadataJson()
        try {
            NativeDitto.setPeerMetadata(json)
            Log.i(TAG, "presence metadata: $json")
        } catch (t: Throwable) {
            Log.w(TAG, "presence metadata rejected", t)
        }
    }

    fun start() {
        scope.launch(Dispatchers.IO) {
            try {
                open()
            } catch (t: Throwable) {
                Log.e(TAG, "Ditto failed to start", t)
                _status.update { it.copy(error = "${t.javaClass.simpleName}: ${t.message}") }
            }
        }
    }

    private suspend fun open() {
        val databaseId = settings.databaseId
        require(databaseId.isNotBlank()) {
            "Missing Ditto database ID. Copy ditto.properties.example to ditto.properties at the repo root."
        }
        val connectUrl = settings.connectUrl
        val useServer = connectUrl.isNotBlank()
        val persistenceDir = File(context.filesDir, "ditto").absolutePath
        val initialMetadata = currentMetadataJson()

        // Data Streams are off by default and ngn_data_streams_enabled is read once at open.
        // Hero name etc. go in peer metadata before sync starts, so the first handshake carries it.
        withContext(Dispatchers.Main) {
            NativeDitto.open(
                persistenceDir,
                databaseId,
                settings.offlineLicense,
                connectUrl,
                settings.developmentToken,
                "",
                false,
                true,
                true,
                true,
                true,
                true,
                initialMetadata,
                context.applicationContext,
            )
        }

        val defaults = runCatching { JSONObject(NativeDitto.defaultTransportsJson()) }.getOrNull()
        defaultLan = defaults?.optBoolean("lan", true) ?: true
        defaultBluetooth = defaults?.optBoolean("bluetoothLe", true) ?: true
        defaultWifiAware = defaults?.optBoolean("wifiAware", true) ?: true
        _status.update {
            it.copy(transportsAvailable = TransportSet(defaultLan, defaultWifiAware, defaultBluetooth))
        }

        val sdkVersion = NativeDitto.version()
        val localPeerKey = NativeDitto.localPeerKey()
        val localDeviceName = NativeDitto.localDeviceName()
        val handle = NativeDittoHandle(localPeerKey, localDeviceName, sdkVersion)
        this.ditto = handle

        // The player's saved network choice (the cog sheet).
        savedTransports().takeIf { it != TransportSet.ALL }?.let { setTransports(it) }

        // Event stats records sync to every device (StatsSync).
        stats = StatsSync(handle)

        Log.i(TAG, "Ditto $sdkVersion (C++) started; peerKey=$localPeerKey; dataStreams=true")

        _status.update {
            it.copy(
                sdkVersion = sdkVersion,
                mode = if (useServer) "Ditto Server + development token" else "Small peers only (offline license)",
                started = true,
                syncActive = NativeDitto.isSyncActive(),
                dataStreamsEnabled = true,
                localPeerKey = localPeerKey,
                error = null,
            )
        }

        val listener = NativeDitto.PresenceListener { json ->
            scope.launch(Dispatchers.Default) {
                updateRemotePeersFromGraph(json)
            }
        }
        presenceListener = listener
        NativeDitto.addPresenceListener(listener)
        updateRemotePeersFromGraph(NativeDitto.presenceGraphJson())
    }

    private fun updateRemotePeersFromGraph(json: String) {
        val parsed = runCatching { PresenceGraphJson.parse(json) }.getOrNull() ?: return
        val peers = parsed.remotePeers.map { peer -> "${peer.deviceName ?: "?"} · ${peer.peerKey.take(12)}…" }
        _status.update { it.copy(remotePeers = peers, syncActive = NativeDitto.isSyncActive()) }
    }

    /** The event stats subscriptions (`runs`, `arenaResults`, `claims`), from start. */
    @Volatile var stats: StatsSync? = null
        private set

    // The transports Ditto started with, so ALL restores the platform defaults.
    private var defaultBluetooth = true
    private var defaultLan = true
    private var defaultWifiAware = true

    /**
     * Demo control: keep only the transports for [mode]. Read-modify-write the live config
     * (ditto-mesh-networking skill); takes effect at once, no sync restart.
     */
    fun setTransports(mode: TransportMode) = setTransports(TransportSet.of(mode))

    /**
     * Keep exactly these radios on. Read-modify-write via updateTransportConfig (ditto-mesh-networking
     * skill: a fresh config turns every radio off); unchanged transports keep their connections.
     */
    fun setTransports(set: TransportSet) {
        if (ditto == null) return
        NativeDitto.setTransports(
            defaultLan && set.wifi,
            defaultBluetooth && set.bluetooth,
            defaultWifiAware && set.p2pWifi,
            "",
            false,
        )
        Log.i(TAG, "transports: ${set.label}")
        _status.update { it.copy(transportSet = set, transportMode = set.mode ?: TransportMode.ALL) }
    }

    /** The player's saved choice, applied at every launch. */
    fun savedTransports(): TransportSet = TransportSet.decode(prefs.getString("transports", null))

    fun saveTransports(set: TransportSet) { prefs.edit().putString("transports", set.encode()).apply() }

    /** Call after the user grants runtime permissions so transports pick them up without a restart. */
    fun refreshPermissions() {
        if (ditto != null) NativeDitto.refreshPermissions()
    }

    companion object {
        const val TAG = "RuneRaid"
        const val DEVICE_CODE_ALPHABET = DittoConstants.DEVICE_CODE_ALPHABET
    }
}
