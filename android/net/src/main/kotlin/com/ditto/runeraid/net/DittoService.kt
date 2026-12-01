@file:OptIn(com.ditto.kotlin.PreviewDataStreams::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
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
    /** This install's random 4-character device code (shown as "#K7Q2"; in presence metadata `code`). */
    val deviceCode: String = "",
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

    private val _status = MutableStateFlow(DittoStatus(deviceCode = deviceCode))
    val status: StateFlow<DittoStatus> = _status.asStateFlow()

    @Volatile
    var ditto: Ditto? = null
        private set

    /**
     * Test runs: connect straight to a host at [address] ("10.0.2.2:4040" = the Mac from an emulator, which can't
     * discover peers over mDNS), with any transports set (also `--es transports ble`, LAN off). Uses the transport
     * config's `connect.tcpServers` (read-modify-write, like [setTransports]), the twin of Swift's `RR_TCP_CONNECT`.
     * Local to this device, this launch.
     */
    // SKILL-FINDING SF-025: the kotlin-sdk skill sends explicit peers only through TRANSPORTS_DISCOVERED_PEERS, which (without a discovery_hint) did not connect with LAN off on 5.2.0 in our run; connect.tcpServers did.
    fun connectTcp(address: String) {
        val ditto = ditto ?: return
        // Only IPv4:port or host:port with safe characters.
        if (!Regex("^[A-Za-z0-9.-]{1,253}:[0-9]{1,5}$").matches(address)) { Log.w(TAG, "ignoring tcpConnect '$address'"); return }
        try {
            synchronized(transportLock) { ditto.updateTransportConfig { config -> config.connect { tcpServers.add(address) } } }
            Log.i(TAG, "direct TCP peer: $address (test switch, connect.tcpServers)")
        } catch (t: Throwable) {
            Log.w(TAG, "TCP peer setting failed", t)
        }
    }

    /**
     * One transport-config change at a time. Two `updateTransportConfig` calls from two threads (`--es transports ble`
     * and `--es tcpConnect` at launch) were seen on 5.2.0 to lose one change: the TCP-server write put LAN back on
     * 8 ms after `setTransports` had turned it off ("Stopping mDNS discovery", then "Starting mDNS discovery" from the
     * other thread), and the emulator then found peers over mDNS. Read-modify-write is only safe serialized.
     */
    private val transportLock = Any()

    @Volatile private var player: PlayerMetadata? = null
    @Volatile private var place: String = PlayerMetadata.Place.MENU

    /**
     * Tell the mesh who this player is: the selected hero's name, class and portrait go into Ditto
     * presence peer metadata (kotlin-sdk skill, presence.md "Local peer metadata"), so hosts and
     * opponents show "Freya" instead of the device name. Changes reach connected peers live (SF-012).
     */
    fun setPlayer(name: String, classId: String, portraitId: Int) {
        player = PlayerMetadata(name, classId, portraitId, deviceCode, place)
        ditto?.let { applyPlayerMetadata(it) }
    }

    /** No hero any more (CLEAR PLAYERS FROM DEVICE): presence metadata goes back to `{code, at}`. */
    fun clearPlayer() {
        player = null
        ditto?.let { applyPlayerMetadata(it) }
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
        ditto?.let { applyPlayerMetadata(it) }
    }

    /**
     * The full mesh for the presence graph screen (cold; collect it while the screen is on).
     * Empty until Ditto has started.
     */
    fun meshSnapshots(): kotlinx.coroutines.flow.Flow<MeshSnapshot> =
        status.map { it.started }.distinctUntilChanged().flatMapLatest { started ->
            val d = ditto
            if (started && d != null) MeshPresence(d, scope).snapshots() else emptyFlow()
        }

    private fun applyPlayerMetadata(ditto: Ditto) {
        // No hero yet: still publish the device code and place so the graph can label us.
        val map: Map<String, Any> = player?.toMap() ?: mapOf("code" to deviceCode, "at" to place)
        try {
            ditto.presence.setPeerMetadata(map)
            Log.i(TAG, "presence metadata: $map")
        } catch (t: Throwable) {
            Log.w(TAG, "presence metadata rejected", t)
        }
    }

    /**
     * The launch intent's network test switches (`--es transports`, `--es tcpConnect`; null = not given), applied in
     * [open] BEFORE `sync.start()`, as Swift applies `RR_TRANSPORTS` / `RR_TCP_CONNECT` inside `open`: a fresh install
     * told Bluetooth-only never runs LAN (mDNS) for a moment. A switch given later (a new intent) goes through
     * [setTransports] / [connectTcp] once Ditto has started.
     */
    data class LaunchNetwork(val transports: TransportSet? = null, val tcpAddress: String? = null)

    private val launchNetwork = kotlinx.coroutines.CompletableDeferred<LaunchNetwork>()

    /**
     * The activity's first `onCreate` hands over its launch switches (always, also with none). Returns true when they
     * arrived before Ditto opened and will be applied before sync starts; false when Ditto has already opened (or
     * another call came first), so the caller applies them itself once Ditto has started.
     */
    fun setLaunchNetwork(n: LaunchNetwork): Boolean = launchNetwork.complete(n)

    fun start() {
        scope.launch(Dispatchers.IO) {
            try {
                // Wait for the launch activity's switches; a process started without it opens with the saved choice.
                val launch = kotlinx.coroutines.withTimeoutOrNull(LAUNCH_WAIT_MS) { launchNetwork.await() }
                    ?: if (launchNetwork.complete(LaunchNetwork())) { // closed the gate: from now on the activity applies its own
                        Log.w(TAG, "no launch switches within $LAUNCH_WAIT_MS ms; opening with the saved network choice")
                        LaunchNetwork()
                    } else {
                        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
                        launchNetwork.getCompleted() // the activity's switches landed just as the wait timed out: use them
                    }
                open(launch)
            } catch (t: Throwable) {
                Log.e(TAG, "Ditto failed to start", t)
                _status.update { it.copy(error = "${t.javaClass.simpleName}: ${t.message}") }
            }
        }
    }

    private fun open(launch: LaunchNetwork) {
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
        // The launch switch (`--es transports`, this launch only), else the player's saved network choice (the cog
        // sheet); then a test TCP peer (`--es tcpConnect`). Both before sync starts (twin of DittoBootstrap.open).
        (launch.transports ?: savedTransports().takeIf { it != TransportSet.ALL })?.let { setTransports(it) }
        launch.tcpAddress?.let { connectTcp(it) }

        // Start sync so presence can discover peers. No TCP listener is needed for Data Streams.
        // Hero name etc. in presence metadata before sync starts, so the first handshake carries it.
        applyPlayerMetadata(ditto)
        ditto.sync.start()
        // Event stats records sync to every device (StatsSync).
        stats = StatsSync(ditto)
        // PvP Tournament documents too, so any device relays them (TournamentSync).
        tournaments = TournamentSync(ditto, scope)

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

    /** The event stats subscriptions (`runs`, `arenaResults`, `claims`), from start. */
    @Volatile var stats: StatsSync? = null
        private set

    /** The PvP Tournament subscriptions (`tournaments`, `tournamentEntries`), from start. */
    @Volatile var tournaments: TournamentSync? = null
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
        val ditto = ditto ?: return
        synchronized(transportLock) {
            ditto.updateTransportConfig { config ->
                config.peerToPeer {
                    bluetoothLe { enabled = defaultBluetooth && set.bluetooth }
                    lan { enabled = defaultLan && set.wifi }
                    wifiAware { enabled = defaultWifiAware && set.p2pWifi }
                }
            }
            _status.update { it.copy(transportSet = set, transportMode = set.mode ?: TransportMode.ALL) }
        }
        Log.i(TAG, "transports: ${set.label}")
    }

    /** The player's saved choice, applied at every launch. */
    fun savedTransports(): TransportSet = TransportSet.decode(prefs.getString("transports", null))

    fun saveTransports(set: TransportSet) { prefs.edit().putString("transports", set.encode()).apply() }

    /** Call after the user grants runtime permissions so transports pick them up without a restart. */
    fun refreshPermissions() {
        ditto?.refreshPermissions()
    }

    companion object {
        const val TAG = "RuneRaid"
        /** How long Ditto's start waits for the launch activity's network switches ([setLaunchNetwork]). */
        const val LAUNCH_WAIT_MS = 2_000L
        const val DEVICE_CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    }
}

/** Ditto credentials; the app fills them from BuildConfig (ditto.properties, git-ignored). */
data class DittoSettings(
    val databaseId: String,
    val connectUrl: String,
    val developmentToken: String,
    val offlineLicense: String,
)
