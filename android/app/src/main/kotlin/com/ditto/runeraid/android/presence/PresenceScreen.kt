package com.ditto.runeraid.android.presence

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ditto.runeraid.android.PixelButton
import com.ditto.runeraid.net.DittoService
import com.ditto.runeraid.net.MeshSnapshot
import com.ditto.runeraid.net.PresenceGraphModel
import com.ditto.runeraid.net.PresencePeerSearch
import com.ditto.runeraid.net.toGraphModel

/**
 * Full-screen presence graph (opened from the presence icon next to the cog). Hosts the graph
 * the way Ditto Edge Studio's `PresenceContentSection` hosts its viewer: the search box rides
 * in the header so the canvas keeps its height, and its results card floats over the graph.
 */
@Composable
fun PresenceScreen(dittoService: DittoService, className: (String) -> String?, onClose: () -> Unit) {
    // Lifecycle-aware collection (kotlin-sdk skill presence.md: stop observing in the background).
    val snapshots = remember(dittoService) { dittoService.meshSnapshots() }
    val snapshot: MeshSnapshot? by snapshots.collectAsStateWithLifecycle(initialValue = null)
    val model by remember { derivedStateOf { snapshot?.toGraphModel() ?: PresenceGraphModel(emptyList(), emptyList(), null) } }

    var focusedPeerId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingFocusPeerId by remember { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var controlsVisible by rememberSaveable { mutableStateOf(true) }

    val candidates by remember { derivedStateOf { PresencePeerSearch.candidates(model) } }
    val matches by remember { derivedStateOf { PresencePeerSearch.matches(candidates, query) } }
    val matchIds by remember { derivedStateOf { PresencePeerSearch.matchIds(candidates, query) } }
    val searchActive = PresencePeerSearch.isActive(query)
    // The query is kept after a pick (the graph stays dimmed to the matches), but the results
    // card folds away so it doesn't cover the focus banner and detail card; typing reopens it.
    var resultsFolded by remember { mutableStateOf(false) }
    val pick: (String) -> Unit = { pendingFocusPeerId = it; resultsFolded = true }

    // Back unwinds: detail card, then focus (both inside the graph), then the query, then the screen.
    BackHandler(enabled = !searchActive) { onClose() }
    BackHandler(enabled = searchActive) { query = "" }

    Column(Modifier.fillMaxSize().background(Bg).safeDrawingPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("PRESENCE", style = pixel(22.sp, FontWeight.Bold, Gold))
                val remote = (snapshot?.peers?.size ?: 0)
                Text(
                    if (snapshot == null) "Looking at the mesh…" else "$remote ${if (remote == 1) "peer" else "peers"} in the mesh · #${dittoService.deviceCode}",
                    style = pixel(12.sp, color = Muted),
                )
            }
            PixelButton("CLOSE", compact = true, onClick = onClose)
        }
        PresencePeerSearchBar(
            query = query,
            onQueryChange = { query = it; resultsFolded = false },
            onSubmit = { matches.firstOrNull { !it.isLocal }?.let { pick(it.key) } },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            PresenceGraphView(
                graphModel = model,
                focusedPeerId = focusedPeerId,
                onFocusedPeerChange = { focusedPeerId = it },
                className = className,
                controlsVisible = controlsVisible,
                onToggleControlsVisible = { controlsVisible = !controlsVisible },
                searchMatchIds = matchIds,
                pendingFocusPeerId = pendingFocusPeerId,
                onPendingFocusConsumed = { pendingFocusPeerId = null },
                modifier = Modifier.fillMaxSize(),
            )
            if (searchActive && !resultsFolded) {
                PresencePeerSearchResults(
                    query = query, matches = matches, onPick = pick,
                    modifier = Modifier.align(Alignment.TopEnd).padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
    }
}
