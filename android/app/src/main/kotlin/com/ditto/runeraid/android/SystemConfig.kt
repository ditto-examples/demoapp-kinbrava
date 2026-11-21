package com.ditto.runeraid.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ditto.runeraid.bot.BotSkill
import com.ditto.runeraid.net.DittoStatus
import com.ditto.runeraid.net.EventSettings
import com.ditto.runeraid.net.TableClient
import com.ditto.runeraid.rules.Balance

// System Configuration (docs/superpowers/specs/2026-11-20-settings-events-stats-design.md, project 1): what the
// cog opens on the phone. Twin of RRNet's PlayerConfigSheet (SystemConfigView.swift).

private val CfgPanel = Color(0xFF21192E)

/**
 * The phone's System Configuration: Network, Player (human or bot), Event, CLEAR PLAYERS FROM DEVICE and the
 * extras. It replaces the old network sheet and the hidden BOT MODE sheet (5 taps on the title still open it).
 * Radios and the event name apply on CLOSE; bot mode and clearing apply at once.
 */
@Composable
fun SystemConfigContent(
    status: DittoStatus,
    table: TableClient.UiState,
    client: TableClient,
    balance: Balance,
    peerCard: @Composable () -> Unit,
    onStartBot: (BotSkill, String, String?) -> Unit,
    onClearPlayers: () -> Unit,
    onOpenPresence: () -> Unit,
    onOpenCodes: () -> Unit,
    onOpenLeaderboard: () -> Unit,
    onClose: () -> Unit,
) {
    // Saveable, so a fold or rotation with the screen open keeps the pending choices.
    val opened = rememberSaveable(stateSaver = TransportSetSaver) { mutableStateOf(status.transportSet) }.value
    var choice by rememberSaveable(stateSaver = TransportSetSaver) { mutableStateOf(status.transportSet) }
    val savedEvent = client.settings.effective.value.event
    var eventOn by rememberSaveable { mutableStateOf(savedEvent.enabled) }
    var eventName by rememberSaveable { mutableStateOf(savedEvent.name) }
    val bot = table.bot
    var botOn by rememberSaveable { mutableStateOf(bot != null) }
    var skill by rememberSaveable { mutableStateOf(bot?.skill ?: BotSkill.GOOD) }
    var classId by rememberSaveable { mutableStateOf(bot?.classId ?: "mage") }
    var nearest by rememberSaveable { mutableStateOf(bot?.joinCode == null) }
    var code by rememberSaveable { mutableStateOf(bot?.joinCode ?: table.code) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }

    var applied by androidx.compose.runtime.remember { mutableStateOf(false) }
    /** CLOSE, or the sheet dragged away: the radios (if changed) and the event are saved and applied, once. */
    fun apply() {
        if (applied) return
        applied = true
        if (choice != opened) client.setLocalTransports(choice) // saves and updates the Ditto transport config
        client.setEvent(EventSettings(enabled = eventOn, name = eventName))
    }
    fun close() {
        apply()
        onClose()
    }
    val applyNow by androidx.compose.runtime.rememberUpdatedState { apply() }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { applyNow() } }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("SYSTEM CONFIGURATION", color = GoldPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, fontSize = 20.sp,
                maxLines = 1, modifier = Modifier.weight(1f))
            Text("Ditto ${status.sdkVersion}", color = MutedPublic, fontSize = 11.sp)
        }
        Section("NETWORK") {
            Text("Choose which radios this device uses to find other players. Turn some off to see how each one performs.", color = MutedPublic, fontSize = 13.sp)
            if (table.transportsSetByHost) {
                Text("The host switched the whole table to ${status.transportSet.label}. Your choice applies when you close this.",
                    color = WarnPublic, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            TransportToggles(status, choice) { choice = it }
            peerCard()
        }
        Section("PLAYER") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CfgPick(!botOn, "HUMAN", "a person plays", Modifier.weight(1f)) {
                    botOn = false
                    if (table.bot != null) client.stopBot()
                }
                CfgPick(botOn, "BOT", "plays by itself", Modifier.weight(1f)) { botOn = true }
            }
            table.bot?.let { b ->
                Text("BOT ON · ${b.skill.name} ${balance.heroClass(b.classId).name.uppercase()}", color = GoldPublic,
                    fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            if (botOn) {
                Text("This phone joins a table and plays by itself, for demos with one person. It's a real Ditto peer.", color = MutedPublic, fontSize = 11.sp)
                CfgLabel("SKILL")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(BotSkill.CASUAL to "slow, misses", BotSkill.GOOD to "combos, saves", BotSkill.EXPERT to "fast, sharp").forEach { (s, hint) ->
                        CfgPick(skill == s, s.name, hint, Modifier.weight(1f)) { skill = s }
                    }
                }
                CfgLabel("CLASS")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    balance.classes.forEach { cls -> CfgPick(classId == cls.id, cls.name.uppercase(), cls.role, Modifier.weight(1f)) { classId = cls.id } }
                }
                CfgLabel("JOIN")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CfgPick(nearest, "NEAREST", "table in its lobby", Modifier.weight(1f)) { nearest = true }
                    CfgPick(!nearest, "CODE", "type it below", Modifier.weight(1f)) { nearest = false }
                }
                if (!nearest) {
                    OutlinedTextField(
                        value = code, onValueChange = { v -> code = v.uppercase().filter { it in 'A'..'Z' }.take(4) },
                        placeholder = { Text("CODE") }, singleLine = true,
                        textStyle = TextStyle(color = GoldPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, fontSize = 22.sp),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text("Its hero is \"Bot ${balance.heroClass(classId).name}\". The phone keeps its screen on and stays a bot until you pick HUMAN.",
                    color = MutedPublic, fontSize = 11.sp)
                PixelButton(if (table.bot == null) "START BOT" else "RESTART BOT", Modifier.fillMaxWidth(), enabled = nearest || code.length == 4) {
                    onStartBot(skill, classId, if (nearest) null else code)
                    close()
                }
            }
        }
        Section("EVENT") {
            Text("Optional. The event name goes on your Arena matches. At a table, the host's event is used.", color = MutedPublic, fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CfgPick(!eventOn, "OFF", "no event", Modifier.weight(1f)) { eventOn = false }
                CfgPick(eventOn, "ON", "name the event", Modifier.weight(1f)) { eventOn = true }
            }
            if (eventOn) {
                CfgLabel("EVENT NAME")
                OutlinedTextField(
                    value = eventName, onValueChange = { eventName = it.take(EventSettings.MAX_LENGTH) },
                    placeholder = { Text("DevCon 2026") }, singleLine = true,
                    textStyle = TextStyle(color = GoldPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold, fontSize = 18.sp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            table.tableEventText?.let { Text("At this table: $it", color = OkPublic, fontWeight = FontWeight.Bold, fontSize = 12.sp) }
        }
        Section("PRIZES") {
            Text("Your prize codes from past runs and Arena matches, and the event leaderboard.", color = MutedPublic, fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PixelButton("MY CODES", Modifier.weight(1f), compact = true, onClick = onOpenCodes)
                PixelButton("LEADERBOARD", Modifier.weight(1f), compact = true, onClick = onOpenLeaderboard)
            }
        }
        Section("CLEAR PLAYERS") {
            Text("For shared booth devices: removes every hero on this phone, the selected hero and its saved prize codes, leaves the table or Arena match and turns bot mode off. Network and event settings stay.",
                color = MutedPublic, fontSize = 11.sp)
            PixelButton("CLEAR PLAYERS FROM DEVICE", Modifier.fillMaxWidth(), compact = true, tint = WarnPublic) { confirmClear = true }
        }
        Section("EXTRAS") {
            Text("THIS DEVICE · #${status.deviceCode} · ${status.mode.uppercase()}", color = MutedPublic, fontFamily = PixelifyPublic,
                fontWeight = FontWeight.Bold, fontSize = 12.sp)
            PixelButton("MESH GRAPH", Modifier.fillMaxWidth(), compact = true, onClick = onOpenPresence)
        }
        PixelButton("CLOSE", Modifier.fillMaxWidth().padding(top = 4.dp)) { close() }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = BackgroundPublic,
            title = { Text("Clear every player from this device?", color = GoldPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold) },
            text = { Text("Every hero on this device is removed and the next person starts fresh. Saved run records aren't touched.", color = TextColorPublic, fontFamily = PixelifyPublic) },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; onClearPlayers() }) {
                    Text("CLEAR PLAYERS", color = WarnPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("CANCEL", color = GoldPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold) }
            },
        )
    }
}

/** A section heading ("NETWORK", "PLAYER", …) over its content. */
@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(CfgPanel.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            .border(1.5.dp, GoldPublic.copy(alpha = 0.25f), RoundedCornerShape(12.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, color = GoldPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, fontSize = 20.sp,
            modifier = Modifier.semantics { heading() })
        content()
    }
}

@Composable
private fun CfgLabel(text: String) = Text(text, color = MutedPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold, fontSize = 12.sp)

/** One choice in a row of picks: gold when selected. */
@Composable
private fun CfgPick(selected: Boolean, title: String, hint: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.heightIn(min = 56.dp)
            .background(if (selected) GoldPublic else CfgPanel, RoundedCornerShape(10.dp))
            .border(2.dp, GoldPublic.copy(alpha = if (selected) 1f else 0.4f), RoundedCornerShape(10.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Text(title, color = if (selected) BackgroundPublic else TextColorPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, fontSize = 13.sp, maxLines = 1)
        Text(hint, color = if (selected) BackgroundPublic else MutedPublic, fontSize = 9.sp, maxLines = 1)
    }
}
