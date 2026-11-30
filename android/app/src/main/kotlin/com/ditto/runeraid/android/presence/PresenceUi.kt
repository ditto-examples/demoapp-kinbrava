package com.ditto.runeraid.android.presence

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ditto.runeraid.android.BackgroundPublic
import com.ditto.runeraid.android.GoldPublic
import com.ditto.runeraid.android.MutedPublic
import com.ditto.runeraid.android.PixelifyPublic
import com.ditto.runeraid.android.TextColorPublic
import com.ditto.runeraid.net.PeerSearchMatch
import com.ditto.runeraid.net.PresencePeerSearch

/** The app palette (MainActivity.kt), for the presence screen. */
internal val Bg get() = BackgroundPublic
internal val Gold get() = GoldPublic
internal val Ink get() = TextColorPublic
internal val Muted get() = MutedPublic
internal val Panel = Color(0xFF21192E)
internal val PanelHigh = Color(0xFF2E2440)
internal val Ok = Color(0xFF73D98C)
internal val Warn = Color(0xFFFF7A45)
internal val RemoteGreen = Color(0xFF1FA858)

/** Pixelify Sans text style (the game's only typeface). */
internal fun pixel(size: TextUnit, weight: FontWeight = FontWeight.Normal, color: Color = Ink) =
    TextStyle(fontFamily = PixelifyPublic, fontSize = size, fontWeight = weight, color = color, letterSpacing = 0.sp)

/** Square-cornered pixel panel: dark stone fill, 2 dp border. */
internal fun Modifier.pixelPanel(border: Color = Muted.copy(alpha = 0.45f), fill: Color = Panel): Modifier =
    this.background(fill, RectangleShape).border(2.dp, border, RectangleShape)

/** A small pixel-styled button for the graph controls (the big PixelButton is too large here). */
@Composable
internal fun PixelChip(text: String, description: String, modifier: Modifier = Modifier, color: Color = Gold, onClick: () -> Unit) {
    Box(
        modifier
            .pixelPanel(border = color.copy(alpha = 0.7f), fill = PanelHigh)
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick)
            .semantics { contentDescription = description }
            .heightIn(min = 36.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = pixel(14.sp, FontWeight.Bold, color), maxLines = 1)
    }
}

/**
 * The peer-search box (Edge Studio `PresencePeerSearchBar`). Search/Enter jumps to the first
 * focusable hit. The results card is drawn separately as an overlay, so typing never reflows
 * the graph.
 */
@Composable
internal fun PresencePeerSearchBar(query: String, onQueryChange: (String) -> Unit, onSubmit: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = pixel(15.sp, color = Ink),
        placeholder = { Text("Search hero, #code, device…", style = pixel(14.sp, color = Muted), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon = if (query.isEmpty()) null else {
            { Text("X", style = pixel(16.sp, FontWeight.Bold, Gold), modifier = Modifier.clickable(role = Role.Button, onClickLabel = "Clear peer search") { onQueryChange("") }.padding(12.dp)) }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
        shape = RectangleShape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Gold, unfocusedBorderColor = Muted.copy(alpha = 0.5f), cursorColor = Gold,
            focusedContainerColor = Panel, unfocusedContainerColor = Panel,
        ),
        modifier = modifier
            // A hardware Enter submits too (the IME Search key goes through keyboardActions).
            .onPreviewKeyEvent { e ->
                if (e.key == Key.Enter && e.type == KeyEventType.KeyUp) { onSubmit(); true } else e.key == Key.Enter
            }
            .semantics { contentDescription = "Search peers in the mesh" },
    )
}

/** The results card under the search box. Empty [matches] = "no peers match" (graph fully dimmed). */
@Composable
internal fun PresencePeerSearchResults(query: String, matches: List<PeerSearchMatch>, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.widthIn(max = 360.dp).pixelPanel(border = Gold.copy(alpha = 0.6f))) {
        if (matches.isEmpty()) {
            Text("No peers match \"${query.trim()}\"", style = pixel(13.sp, color = Muted), modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
        } else {
            LazyColumn(modifier = Modifier.heightIn(max = 260.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                items(matches, key = { it.key }) { m -> SearchRow(m, onPick) }
            }
        }
    }
}

@Composable
private fun SearchRow(match: PeerSearchMatch, onPick: (String) -> Unit) {
    val clickable = if (match.isLocal) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "Focus ${match.name}") { onPick(match.key) }
    Row(
        Modifier.fillMaxWidth().then(clickable).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(match.name, style = pixel(15.sp, FontWeight.Bold, if (match.isLocal) Muted else Gold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = if (match.isLocal) "This device — can't be focused" else match.subtitle
            if (sub.isNotEmpty()) Text(sub, style = pixel(11.sp, color = Muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(PresencePeerSearch.truncatedKey(match.key), style = pixel(10.sp, color = Muted), maxLines = 1)
    }
}
