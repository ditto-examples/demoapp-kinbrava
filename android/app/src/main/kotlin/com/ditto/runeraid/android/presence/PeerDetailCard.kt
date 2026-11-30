package com.ditto.runeraid.android.presence

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ditto.runeraid.android.PixelButton
import com.ditto.runeraid.android.PortraitDotPublic
import com.ditto.runeraid.net.NodeLook
import com.ditto.runeraid.net.PeerNode
import com.ditto.runeraid.net.PeerPlatform
import com.ditto.runeraid.net.PlayerMetadata
import com.ditto.runeraid.net.codeLabel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Fixed card width; a screen-space overlay, never a graph node (see Edge Studio's rationale). */
internal val PEER_DETAIL_CARD_WIDTH = 284.dp

/**
 * Detail card for one peer (Ditto Edge Studio `PeerDetailCard`, pixel-styled). Every row is
 * always present; a missing value says why rather than disappearing. Tap the card to close it.
 */
@Composable
internal fun PeerDetailCard(node: PeerNode, maxHeightPx: Float, className: (String) -> String?, onFocusPeer: (() -> Unit)?, modifier: Modifier = Modifier) {
    val detail = node.detail
    val maxHeight = with(LocalDensity.current) { maxHeightPx.coerceAtLeast(0f).toDp() }
    val scrollState = remember(node.peerId) { ScrollState(0) }
    Box(modifier.width(PEER_DETAIL_CARD_WIDTH).heightIn(max = maxHeight).pixelPanel(border = Gold.copy(alpha = 0.8f), fill = Panel)) {
        Column(Modifier.verticalScroll(scrollState).padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val portrait = (node.look as? NodeLook.Hero)?.portraitId
                if (portrait != null) PortraitDotPublic(portrait, 40)
                Column(Modifier.weight(1f)) {
                    Text(
                        node.displayName, style = pixel(18.sp, FontWeight.Bold, Gold), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { contentDescription = "Details for ${node.displayName}" },
                    )
                    Text(subtitle(node, className), style = pixel(11.sp, color = Muted), maxLines = 1)
                }
            }
            if (detail == null) {
                Spacer(Modifier.height(6.dp))
                Text("Synthetic node — no peer record", style = pixel(12.sp, color = Muted))
                return@Column
            }

            Spacer(Modifier.height(10.dp))
            DetailRow("Device code", codeLabel(detail.deviceCode), missing = "not published")
            DetailRow("Device", detail.deviceName, missing = "not reported")
            if (detail.isHost) {
                DetailRow("Table", detail.table, missing = "none yet")
            } else {
                DetailRow("Hero", detail.heroName, missing = "none chosen")
                DetailRow("Class", detail.classId?.let { className(it) ?: it }, missing = "—")
            }
            Divider()
            DetailRow("Peer key", detail.peerKey.ifBlank { null }, missing = "not reported", lines = 3)
            DetailRow("OS", detail.os.takeIf { it != PeerPlatform.UNKNOWN }?.label, missing = "not yet known")
            DetailRow("Ditto SDK", detail.dittoSdkVersion, missing = "not yet known")
            DetailRow("Cloud link", detail.isConnectedToDittoServer?.let { if (it) "Connected" else "None" })
            DetailRow("Compatible", detail.isCompatible?.let { if (it) "Yes" else "No" }, missing = if (node.isLocal) "—" else "not yet known")
            Divider()
            DetailRow("Peer metadata", keyCount(detail.peerMetadataKeyCount))
            DetailRow("Identity metadata", keyCount(detail.identityServiceMetadataKeyCount))
            Divider()
            // system:data_sync_info has rows only for peers this device syncs with directly,
            // and none for itself; say so instead of showing a blank that reads as a bug.
            when {
                node.isLocal -> {
                    Text("This device", style = pixel(12.sp, color = Ink))
                    Text("Sync progress is tracked per remote peer, not for the local device.", style = pixel(11.sp, color = Muted))
                }
                detail.isDirectlyConnected -> {
                    DetailRow("Sync session", detail.syncSessionStatus, missing = "no row yet")
                    DetailRow("Synced to commit", detail.syncedUpToLocalCommitId?.toString(), missing = "nothing yet")
                    DetailRow("Last update", formatLastUpdate(detail.lastUpdateReceivedMs), missing = "never")
                }
                else -> {
                    Text("No sync session — not directly connected", style = pixel(12.sp, color = Ink))
                    Text("Commit progress is only tracked for peers this device syncs with directly.", style = pixel(11.sp, color = Muted))
                }
            }
            if (onFocusPeer != null) {
                Spacer(Modifier.height(10.dp))
                PixelButton("FOCUS THIS PEER", Modifier.fillMaxWidth(), compact = true, onClick = onFocusPeer)
            }
        }
    }
}

private fun subtitle(node: PeerNode, className: (String) -> String?): String {
    val d = node.detail ?: return "Ditto Server link"
    val where = when {
        d.isHost -> "Raid host"
        d.place == PlayerMetadata.Place.LOBBY -> "In a Raid lobby"
        d.place == PlayerMetadata.Place.RAID -> "In a Raid room"
        d.place == PlayerMetadata.Place.ARENA -> "In the Arena"
        d.place == PlayerMetadata.Place.MENU -> "On the menu"
        else -> "No game info"
    }
    val cls = d.classId?.takeIf { !d.isHost }?.let { className(it) ?: it }
    return listOfNotNull(if (node.isLocal) "You" else null, cls, where).joinToString(" · ")
}

@Composable
private fun Divider() {
    Spacer(Modifier.height(8.dp))
    Box(Modifier.fillMaxWidth().height(2.dp).background(Muted.copy(alpha = 0.25f)))
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun DetailRow(label: String, value: String?, missing: String = "—", lines: Int = 1) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Text(label, style = pixel(11.sp, color = Muted), modifier = Modifier.width(104.dp))
        Text(
            value ?: missing, style = pixel(12.sp, if (value != null) FontWeight.SemiBold else FontWeight.Normal, if (value != null) Ink else Muted),
            maxLines = lines, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
    }
}

/** Metadata is shown as a key count, never the raw document (up to 4 KB). */
private fun keyCount(n: Int): String? = when {
    n <= 0 -> null
    n == 1 -> "1 key"
    else -> "$n keys"
}

private fun formatLastUpdate(ms: Long?): String? {
    if (ms == null || ms <= 0L) return null
    val diff = System.currentTimeMillis() - ms
    return when {
        diff < 0L -> SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(ms))
        diff < 60_000L -> "Just now"
        diff < 3_600_000L -> "${diff / 60_000} min ago"
        diff < 86_400_000L -> "${diff / 3_600_000} hr ago"
        else -> SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(ms))
    }
}
