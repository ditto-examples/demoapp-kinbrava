package com.ditto.runeraid.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ditto.kotlin.transports.DittoSyncPermissions

/** Phase 0 diagnostics screen: is Ditto up, what is our peer key, who can we see? */
class MainActivity : ComponentActivity() {

    private val service: DittoService get() = (application as RuneRaidApp).dittoService

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            service.refreshPermissions()
            missing = DittoSyncPermissions(this).missingPermissions().toList()
        }

    private var missing by mutableStateOf(emptyList<String>())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        missing = DittoSyncPermissions(this).missingPermissions().toList()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val status by service.status.collectAsStateWithLifecycle()
                DiagnosticsScreen(
                    status = status,
                    missingPermissions = missing,
                    onRequestPermissions = { permissionLauncher.launch(missing.toTypedArray()) },
                )
            }
        }
    }
}

@Composable
private fun DiagnosticsScreen(
    status: DittoStatus,
    missingPermissions: List<String>,
    onRequestPermissions: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF14101C))
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("RUNE RAID · PHASE 0", color = Color(0xFFFFD75E), style = MaterialTheme.typography.titleLarge)
        Line("Ditto SDK", status.sdkVersion)
        Line("Mode", status.mode.ifEmpty { "starting…" })
        Line("Sync active", status.syncActive.toString())
        Line("Data Streams", if (status.dataStreamsEnabled) "enabled (ngn_data_streams_enabled)" else "off")
        Line("Local peer key", status.localPeerKey.ifEmpty { "—" })
        Line("Remote peers (${status.remotePeers.size})", status.remotePeers.joinToString("\n").ifEmpty { "none yet" })
        Line("Shared rules", status.rules)
        status.error?.let { Line("Error", it, Color(0xFFFF7A45)) }
        if (missingPermissions.isNotEmpty()) {
            Line("Missing permissions", missingPermissions.joinToString("\n") { it.substringAfterLast('.') }, Color(0xFFFF9A3D))
            Button(onClick = onRequestPermissions) { Text("Grant Bluetooth & nearby Wi-Fi") }
        }
    }
}

@Composable
private fun Line(label: String, value: String, valueColor: Color = Color(0xFFF2EAD8)) {
    Column {
        Text(label.uppercase(), color = Color(0xFFB9AED0), style = MaterialTheme.typography.labelMedium)
        Text(value, color = valueColor, fontFamily = FontFamily.Monospace)
    }
}
