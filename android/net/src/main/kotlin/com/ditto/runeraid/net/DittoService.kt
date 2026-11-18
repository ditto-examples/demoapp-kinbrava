@file:OptIn(com.ditto.kotlin.PreviewDataStreams::class)

package com.ditto.runeraid.net

import android.content.Context
import android.util.Log
import com.ditto.kotlin.Ditto
import com.ditto.kotlin.DittoAuthenticationProvider
import com.ditto.kotlin.DittoConfig
import com.ditto.kotlin.DittoFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** What the diagnostics lines show. */
data class DittoStatus(
    val sdkVersion: String = Ditto.VERSION,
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
)

/**
 * Owns the single Ditto instance at application scope (Ditto kotlin-sdk skill:
 * "One Ditto instance, owned at application scope").
 */
class DittoService(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: DittoSettings,
) {

    private val _status = MutableStateFlow(DittoStatus())
    val status: StateFlow<DittoStatus> = _status.asStateFlow()

    @Volatile
    var ditto: Ditto? = null
        private set

    /**
     * Test runs: connect straight to a host at [address] ("10.0.2.2:4040" = the Mac from an emulator,
     * which can't discover peers over mDNS). Kotlin skill transports.md: explicit peers go in the
     * TRANSPORTS_DISCOVERED_PEERS system setting (type 'force' = always connect). Local to this device.
     */
    fun connectTcp(address: String) {
        val ditto = ditto ?: return
        // Only IPv4:port or host:port with safe characters (the value is placed in a DQL literal).
        if (!Regex("^[A-Za-z0-9.-]{1,253}:[0-9]{1,5}$").matches(address)) { Log.w(TAG, "ignoring tcpConnect '$address'"); return }
        scope.launch {
            try {
                ditto.store.execute("ALTER SYSTEM SET TRANSPORTS_DISCOVERED_PEERS = [{'address': 'tcp://$address', 'type': 'force'}]")
                Log.i(TAG, "direct TCP peer: $address (test switch)")
            } catch (t: Throwable) {
                Log.w(TAG, "TCP peer setting failed", t)
            }
        }
    }

    @Volatile private var player: PlayerMetadata? = null

    /**
     * Tell the mesh who this player is: the selected hero's name, class and portrait go into Ditto
     * presence peer metadata (kotlin-sdk skill, presence.md "Local peer metadata"), so hosts and
     * opponents show "Freya" instead of the device name. Changes reach connected peers live (SF-012).
     */
    fun setPlayer(name: String, classId: String, portraitId: Int) {
        player = PlayerMetadata(name, classId, portraitId)
        ditto?.let { applyPlayerMetadata(it) }
    }

    private fun applyPlayerMetadata(ditto: Ditto) {
        val p = player ?: return
        try {
            ditto.presence.setPeerMetadata(mapOf("name" to p.name, "class" to p.classId, "portrait" to p.portraitId))
            Log.i(TAG, "presence metadata: ${p.name} (${p.classId}, portrait ${p.portraitId})")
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

    private fun open() {
        val databaseId = settings.databaseId
        require(databaseId.isNotBlank()) {
            "Missing Ditto database ID. Copy ditto.properties.example to ditto.properties at the repo root."
        }
        val connectUrl = settings.connectUrl
        val useServer = connectUrl.isNotBlank()

        val config = DittoConfig(
            databaseId = databaseId,
            connect = if (useServer) DittoConfig.Connect.Server(connectUrl) else DittoConfig.Connect.SmallPeersOnly(),
            persistenceDirectory = File(context.filesDir, "ditto").absolutePath,
            // Data Streams are off by default and this is read once, at open
            // (https://docs.ditto.live/sdk/latest/sync/data-streams).
            // SKILL-FINDING SF-003: the kotlin-sdk skill's 5.2.0 sample uses the deprecated
            // "network_enable_ngn"/"replication_over_ngn" names; the docs use this one.
            // ngn_sync_enabled is left at its default (false), as the docs say.
            systemParameters = mapOf("ngn_data_streams_enabled" to true),
        )
        val ditto = DittoFactory.create(config)
        this.ditto = ditto

        if (useServer) {
            // Property assignment of a suspend lambda, set before sync.start() (kotlin-sdk skill).
            val token = settings.developmentToken
            ditto.auth?.expirationHandler = { d, _ ->
                try {
                    d.auth?.login(token, DittoAuthenticationProvider.development())
                } catch (t: Throwable) {
                    Log.e(TAG, "Ditto login failed", t)
                }
            }
        } else {
            ditto.setOfflineOnlyLicenseToken(settings.offlineLicense)
        }

        ditto.transportConfig.peerToPeer.let {
            defaultBluetooth = it.bluetoothLe.enabled
            defaultLan = it.lan.enabled
            defaultWifiAware = it.wifiAware.enabled
        }
        _status.update { it.copy(transportsAvailable = TransportSet(defaultLan, defaultWifiAware, defaultBluetooth)) }
        // The player's saved network choice (the cog sheet).
        savedTransports().takeIf { it != TransportSet.ALL }?.let { setTransports(it) }

        // Start sync so presence can discover peers. No TCP listener is needed for Data Streams.
        // Hero name etc. in presence metadata before sync starts, so the first handshake carries it.
        applyPlayerMetadata(ditto)
        ditto.sync.start()

        // Touch the preview API so a missing opt-in or symbol fails the build, not Phase 3.
        val streamsEndpoint = ditto.dataStreams
        val localPeerKey = ditto.presence.graph.localPeer.peerKey

        Log.i(TAG, "Ditto ${Ditto.VERSION} started; peerKey=$localPeerKey; dataStreams=${streamsEndpoint.javaClass.simpleName}")

        _status.update {
            it.copy(
                mode = if (useServer) "Ditto Server + development token" else "Small peers only (offline license)",
                started = true,
                syncActive = ditto.sync.isActive,
                dataStreamsEnabled = true,
                localPeerKey = localPeerKey,
                error = null,
            )
        }

        scope.launch {
            ditto.presence.observe().collect { graph ->
                val peers = graph.remotePeers.map { peer -> "${peer.deviceName} · ${peer.peerKey.take(12)}…" }
                _status.update { it.copy(remotePeers = peers, syncActive = ditto.sync.isActive) }
            }
        }
    }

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
        val ditto = ditto ?: return
        ditto.updateTransportConfig { config ->
            config.peerToPeer {
                bluetoothLe { enabled = defaultBluetooth && set.bluetooth }
                lan { enabled = defaultLan && set.wifi }
                wifiAware { enabled = defaultWifiAware && set.p2pWifi }
            }
        }
        Log.i(TAG, "transports: ${set.label}")
        _status.update { it.copy(transportSet = set, transportMode = set.mode ?: TransportMode.ALL) }
    }

    private val prefs = context.getSharedPreferences("runeraid", Context.MODE_PRIVATE)

    /** The player's saved choice, applied at every launch. */
    fun savedTransports(): TransportSet = TransportSet.decode(prefs.getString("transports", null))

    fun saveTransports(set: TransportSet) { prefs.edit().putString("transports", set.encode()).apply() }

    /** Call after the user grants runtime permissions so transports pick them up without a restart. */
    fun refreshPermissions() {
        ditto?.refreshPermissions()
    }

    companion object {
        const val TAG = "RuneRaid"
    }
}

/** Ditto credentials; the app fills them from BuildConfig (ditto.properties, git-ignored). */
data class DittoSettings(
    val databaseId: String,
    val connectUrl: String,
    val developmentToken: String,
    val offlineLicense: String,
)
