package com.ditto.runeraid.android

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ditto.runeraid.net.ClaimCodeHistory
import com.ditto.runeraid.net.ClaimHashes
import com.ditto.runeraid.net.PrefsStore
import com.ditto.runeraid.net.StatsModels
import com.ditto.runeraid.net.StatsRecords
import com.ditto.runeraid.rules.NumberText
import com.ditto.runeraid.stats.ClaimState
import com.ditto.runeraid.stats.ClaimStatus
import com.ditto.runeraid.stats.LocalClaim
import com.ditto.runeraid.stats.LocalClaims
import com.ditto.runeraid.stats.PlayerRank
import com.ditto.runeraid.stats.RunLabel
import io.nayuki.qrcodegen.QrCode

// Event stats screens on the phone (spec project 2): the prize code card on the results, MY CODES and the
// LEADERBOARD. Twins of RRNet's StatsViews.swift.

/** Every stats record on this device (DittoService.stats), for the screens deep in the tree. */
val LocalStats = compositionLocalOf { StatsRecords() }

private val StatsPanel = Color(0xFF21192E)

/** A claim code as a QR code (io.nayuki qrcodegen), hard pixels on white with a quiet zone. */
@Composable
fun ClaimQr(code: String, size: Dp) {
    val qr = remember(code) { runCatching { QrCode.encodeText(code, QrCode.Ecc.MEDIUM) }.getOrNull() }
    Box(Modifier.size(size).background(Color.White, RoundedCornerShape(6.dp)).padding(size * 0.08f)
        .semantics { contentDescription = "QR code for prize code $code" }) {
        if (qr != null) Canvas(Modifier.fillMaxSize()) {
            val cell = this.size.minDimension / qr.size
            for (y in 0 until qr.size) for (x in 0 until qr.size) {
                if (qr.getModule(x, y)) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
            }
        }
    }
}

/** The hash of one of this phone's codes, worked out off the main thread (null until then). */
@Composable
private fun rememberHash(code: String): String? = produceState(ClaimHashes.get(code), code) { value = ClaimHashes.hash(code) }.value

private fun claimText(s: ClaimStatus): String = when (s.state) {
    ClaimState.UNCLAIMED -> "UNCLAIMED"
    ClaimState.CLAIMED -> s.firstClaim?.let { "CLAIMED by host #${it.hostCode} at ${StatsModels.whenText(it.claimedAtMs)}" } ?: "CLAIMED"
    else -> "CLAIMED TWICE: " + s.claims.joinToString("; ") { "host #${it.hostCode} at ${StatsModels.whenText(it.claimedAtMs)}" }
}

/**
 * The phone's prize code at the end of a run or Arena match: QR + text and "SAVE THIS CODE TO CLAIM A PRIZE", once a
 * synced record holds its hash. Until then it says so and shows no code (a code no record holds can't be claimed).
 * Bots never get one. Twin of RRNet's `ClaimCodeCard`.
 */
@Composable
fun ClaimCodeCard(claim: LocalClaim, compact: Boolean = false) {
    val stats = LocalStats.current
    val hash = rememberHash(claim.code)
    val row = remember(claim, hash, stats.version) { StatsModels.codeRow(claim, hash, stats) }
    Column(
        Modifier.widthIn(max = 420.dp).fillMaxWidth().background(StatsPanel, RoundedCornerShape(12.dp))
            .border(2.dp, GoldPublic.copy(alpha = if (row.showCode) 0.8f else 0.3f), RoundedCornerShape(12.dp)).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (row.showCode) {
            Text("SAVE THIS CODE TO CLAIM A PRIZE", color = GoldPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Black,
                fontSize = if (compact) 14.sp else 17.sp, textAlign = TextAlign.Center)
            ClaimQr(claim.code, if (compact) 132.dp else 176.dp)
            // Codes in a monospaced font: in Pixelify 2/8, 5/S and B/8 look alike.
            Text(claim.code, color = TextColorPublic, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontWeight = FontWeight.Bold,
                fontSize = if (compact) 20.sp else 26.sp, maxLines = 1,
                modifier = Modifier.semantics { contentDescription = "Prize code ${claim.code.toList().joinToString(" ")}" })
            Text("Take a screenshot. Whoever shows this code at a host claims the prize.",
                color = MutedPublic, fontFamily = PixelifyPublic, fontSize = 11.sp, textAlign = TextAlign.Center)
            if (!row.status.ranked) Text("Bots played, so this one isn't on the leaderboard.", color = WarnPublic, fontFamily = PixelifyPublic,
                fontWeight = FontWeight.Bold, fontSize = 11.sp, textAlign = TextAlign.Center)
            if (row.status.claim.state != ClaimState.UNCLAIMED) Text(claimText(row.status.claim), color = OkPublic, fontFamily = PixelifyPublic,
                fontWeight = FontWeight.Bold, fontSize = 12.sp, textAlign = TextAlign.Center)
        } else {
            Text("SAVING YOUR PRIZE CODE…", color = MutedPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, fontSize = 15.sp)
            Text(if (row.arena) "It shows here once this match's record is saved." else "It shows here once the host's record of this run reaches your phone.",
                color = MutedPublic, fontFamily = PixelifyPublic, fontSize = 11.sp, textAlign = TextAlign.Center)
        }
    }
}

/** A stats screen over the whole window: title, CLOSE (and the back gesture), content. */
@Composable
private fun StatsFrame(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize().background(BackgroundPublic).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = GoldPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, fontSize = 24.sp,
                    modifier = Modifier.weight(1f).semantics { heading() })
                PixelButton("CLOSE", compact = true, onClick = onClose)
            }
            content()
        }
    }
}

/** This phone's past prize codes, newest first (System Configuration → MY CODES). Twin of RRNet's `MyCodesView`. */
@Composable
fun MyCodesScreen(heroId: String?, onClose: () -> Unit) {
    val context = LocalContext.current
    val stats = LocalStats.current
    // Only the selected hero's codes (none with no hero): a shared booth phone must not show the previous player's.
    // Read off the main thread (the first getSharedPreferences loads the file from disk); null until it's read.
    val read by produceState<List<LocalClaim>?>(null, heroId) {
        // A new hero: clear the previous hero's list first, so it can't show while this one's is read.
        value = null
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            LocalClaims.forHero(ClaimCodeHistory.entries(PrefsStore(context.getSharedPreferences("runeraid", Context.MODE_PRIVATE))), heroId)
        }
    }
    val entries = read.orEmpty()
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    StatsFrame("MY CODES", onClose) {
        Text("Your hero's prize codes from past runs and Arena matches on this device. Show one to a host to claim a prize.",
            color = MutedPublic, fontFamily = PixelifyPublic, fontSize = 11.sp)
        if (read != null && entries.isEmpty()) Text("No codes yet. Finish a run or an Arena match to get one.", color = MutedPublic,
            fontFamily = PixelifyPublic, fontSize = 15.sp, modifier = Modifier.padding(vertical = 20.dp))
        entries.asReversed().forEach { claim ->
            val hash = rememberHash(claim.code)
            val row = remember(claim, hash, stats.version) { StatsModels.codeRow(claim, hash, stats) }
            Column(Modifier.fillMaxWidth().background(StatsPanel, RoundedCornerShape(10.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (row.arena) "ARENA" else "RAID", color = GoldPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, fontSize = 12.sp)
                    Text(StatsModels.whenText(row.playedAtMs), color = MutedPublic, fontFamily = PixelifyPublic, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    (claim.outcome ?: row.status.hit?.run?.outcome?.wire)?.let {
                        Text(StatsModels.outcomeText(it), color = TextColorPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
                Text(StatsModels.codeLine(row), color = TextColorPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 2)
                if (row.showCode) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(claim.code, color = GoldPublic, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                        if (row.status.claim.state != ClaimState.UNCLAIMED) Text(if (row.status.claim.state == ClaimState.CLAIMED_TWICE) "CLAIMED TWICE" else "CLAIMED",
                            color = OkPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, fontSize = 12.sp)
                        PixelButton(if (open == claim.code) "HIDE QR" else "QR", compact = true) { open = if (open == claim.code) null else claim.code }
                    }
                    if (open == claim.code) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { ClaimQr(claim.code, 200.dp) }
                    if (!row.status.ranked) Text("Bots played: not on the leaderboard.", color = WarnPublic, fontFamily = PixelifyPublic, fontSize = 11.sp)
                } else {
                    Text(if (hash == null) "Checking…" else "No saved record holds this code yet, so it can't be claimed.",
                        color = MutedPublic, fontFamily = PixelifyPublic, fontSize = 11.sp)
                }
            }
        }
    }
}

/**
 * The event leaderboard (read-only on the phone): top teams per difficulty, top damage, top healing and the Arena most
 * wins, for [event] or all time; live as records sync. Bot runs and matches never show. Twin of RRNet's `LeaderboardView`.
 */
@Composable
fun LeaderboardScreen(event: String?, onClose: () -> Unit) {
    val stats = LocalStats.current
    var allTime by rememberSaveable { mutableStateOf(false) }
    val boards = remember(stats.version, event, allTime) { StatsModels.boards(stats, event, allTime || event == null) }
    val top = 10
    StatsFrame("LEADERBOARD", onClose) {
        if (event != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterPick(!allTime, event.uppercase(), "this event", Modifier.weight(1f)) { allTime = false }
                FilterPick(allTime, "ALL TIME", "every record", Modifier.weight(1f)) { allTime = true }
            }
        } else {
            Text("ALL TIME · no event set (System Configuration → EVENT)", color = MutedPublic, fontFamily = PixelifyPublic,
                fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
        Text("Bot runs and matches are never ranked. Updates as records sync in.", color = MutedPublic, fontFamily = PixelifyPublic, fontSize = 11.sp)
        if (boards.teams.isEmpty() && boards.damage.isEmpty() && boards.healing.isEmpty() && boards.arena.isEmpty()) {
            Text("No ranked runs or matches yet.", color = MutedPublic, fontFamily = PixelifyPublic, fontSize = 15.sp, modifier = Modifier.padding(vertical = 20.dp))
        }
        boards.teams.forEach { b ->
            Board("TOP TEAMS · ${RunLabel.title(b.difficulty)}") {
                b.teams.take(top).forEach { t ->
                    BoardRow(t.rank, null, StatsModels.team(t.names), NumberText.grouped(t.score),
                        listOf(StatsModels.whenText(t.playedAtMs), t.tableLabel).filter { it.isNotEmpty() }.joinToString(" · "))
                }
            }
        }
        if (boards.damage.isNotEmpty()) Board("TOP DAMAGE") { boards.damage.take(top).forEach { PlayerBoardRow(it) } }
        if (boards.healing.isNotEmpty()) Board("TOP HEALING") { boards.healing.take(top).forEach { PlayerBoardRow(it) } }
        if (boards.arena.isNotEmpty()) Board("ARENA · MOST WINS") {
            boards.arena.take(top).forEach { a ->
                BoardRow(a.rank, a.portraitId, a.name, "${NumberText.grouped(a.wins)} W",
                    "${NumberText.grouped(a.matches)} ${if (a.matches == 1) "match" else "matches"} · ${a.winPercent}% wins · last ${StatsModels.whenText(a.lastPlayedAtMs)}")
            }
        }
    }
}

@Composable
private fun PlayerBoardRow(p: PlayerRank) = BoardRow(p.rank, p.portraitId, p.name, NumberText.grouped(p.value),
    listOf(StatsModels.whenText(p.playedAtMs), p.tableLabel, RunLabel.word(p.difficulty)).filter { it.isNotEmpty() }.joinToString(" · "))

@Composable
private fun Board(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(StatsPanel.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            .border(1.5.dp, GoldPublic.copy(alpha = 0.25f), RoundedCornerShape(12.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, color = GoldPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, fontSize = 18.sp, modifier = Modifier.semantics { heading() })
        content()
    }
}

@Composable
private fun BoardRow(rank: Int, portrait: Int?, title: String, value: String, detail: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("$rank", color = if (rank == 1) GoldPublic else MutedPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Black,
            fontSize = 18.sp, textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 26.dp))
        if (portrait != null) PortraitDotPublic(portrait, 30)
        Column(Modifier.weight(1f)) {
            Text(title, color = TextColorPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 2)
            Text(detail, color = MutedPublic, fontFamily = PixelifyPublic, fontSize = 11.sp, maxLines = 1)
        }
        Text(value, color = GoldPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, fontSize = 17.sp, maxLines = 1)
    }
}

@Composable
private fun FilterPick(selected: Boolean, title: String, hint: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.heightIn(min = 52.dp)
            .background(if (selected) GoldPublic else StatsPanel, RoundedCornerShape(10.dp))
            .border(2.dp, GoldPublic.copy(alpha = if (selected) 1f else 0.4f), RoundedCornerShape(10.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Text(title, color = if (selected) BackgroundPublic else TextColorPublic, fontFamily = PixelifyPublic, fontWeight = FontWeight.Black, fontSize = 13.sp, maxLines = 1)
        Text(hint, color = if (selected) BackgroundPublic else MutedPublic, fontSize = 9.sp, maxLines = 1)
    }
}
