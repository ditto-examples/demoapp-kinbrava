@file:OptIn(com.ditto.kotlin.PreviewDataStreams::class)

package com.ditto.runeraid.android

import android.content.Context
import android.util.Log
import com.ditto.kotlin.Ditto
import com.ditto.kotlin.DittoAuthenticationProvider
import com.ditto.kotlin.DittoConfig
import com.ditto.kotlin.DittoFactory
import com.ditto.runeraid.rules.RuneRaidRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** What the Phase 0 diagnostics screen shows. */
data class DittoStatus(
    val sdkVersion: String = Ditto.VERSION,
    val rules: String = RuneRaidRules.banner(),
    val mode: String = "",
    val started: Boolean = false,
    val syncActive: Boolean = false,
    val dataStreamsEnabled: Boolean = false,
    val localPeerKey: String = "",
    val remotePeers: List<String> = emptyList(),
    val error: String? = null,
)

/**
 * Owns the single Ditto instance at application scope (Ditto kotlin-sdk skill:
 * "One Ditto instance, owned at application scope").
 */
class DittoService(private val context: Context, private val scope: CoroutineScope) {

    private val _status = MutableStateFlow(DittoStatus())
    val status: StateFlow<DittoStatus> = _status.asStateFlow()

    @Volatile
    var ditto: Ditto? = null
        private set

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
        val databaseId = BuildConfig.DITTO_DATABASE_ID
        require(databaseId.isNotBlank()) {
            "Missing Ditto database ID. Copy ditto.properties.example to ditto.properties at the repo root."
        }
        val connectUrl = BuildConfig.DITTO_CONNECT_URL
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
            val token = BuildConfig.DITTO_DEVELOPMENT_TOKEN
            ditto.auth?.expirationHandler = { d, _ ->
                try {
                    d.auth?.login(token, DittoAuthenticationProvider.development())
                } catch (t: Throwable) {
                    Log.e(TAG, "Ditto login failed", t)
                }
            }
        } else {
            ditto.setOfflineOnlyLicenseToken(BuildConfig.DITTO_OFFLINE_LICENSE)
        }

        // Start sync so presence can discover peers. No TCP listener is needed for Data Streams.
        ditto.sync.start()

        // Touch the preview API so a missing opt-in or symbol fails the build, not Phase 3.
        val streamsEndpoint = ditto.dataStreams
        val localPeerKey = ditto.presence.graph.localPeer.peerKey

        Log.i(TAG, "Ditto ${Ditto.VERSION} started; peerKey=$localPeerKey; dataStreams=${streamsEndpoint.javaClass.simpleName}")
        Log.i(TAG, RuneRaidRules.banner())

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

    /** Call after the user grants runtime permissions so transports pick them up without a restart. */
    fun refreshPermissions() {
        ditto?.refreshPermissions()
    }

    companion object {
        const val TAG = "RuneRaid"
    }
}
