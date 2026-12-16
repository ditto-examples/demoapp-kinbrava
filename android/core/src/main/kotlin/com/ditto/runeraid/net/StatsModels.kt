package com.ditto.runeraid.net

import com.ditto.runeraid.rules.NumberText
import com.ditto.runeraid.stats.CodeStatus
import com.ditto.runeraid.stats.Leaderboard
import com.ditto.runeraid.stats.LeaderboardView
import com.ditto.runeraid.stats.LocalClaim
import com.ditto.runeraid.stats.PhoneCodes
import com.ditto.runeraid.stats.RecordKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The event stats screens' glue on the phone (the rules are `PhoneCodes` / `Leaderboard`, over the shared C++ rules): which of
 * this phone's codes to show, MY CODES rows, the leaderboard filter, and the words and times. Twin of RRNet's
 * StatsModel.swift / StatsViews.swift.
 */
object StatsModels {
    /** One of this phone's codes and where it stands. [hash] null: still being worked out. */
    data class CodeRow(val claim: LocalClaim, val hash: String?, val status: CodeStatus) {
        /** A code is shown (text and QR) only once a synced record holds its hash: otherwise it can't be claimed. */
        val showCode: Boolean get() = status.registered
        val arena: Boolean get() = claim.kind == RecordKind.ARENA.wire
        val playedAtMs: Long get() = status.hit?.playedAtMs ?: claim.atMs
    }

    fun codeRow(claim: LocalClaim, hash: String?, data: StatsRecords): CodeRow =
        CodeRow(claim, hash, PhoneCodes.status(claim.recordId, hash, data.runs, data.arena, data.claims))

    /** MY CODES: newest first (the history is saved oldest first). */
    fun myCodes(entries: List<LocalClaim>, hashOf: (String) -> String?, data: StatsRecords): List<CodeRow> =
        entries.asReversed().map { codeRow(it, hashOf(it.code), data) }

    /** "Mira · Normal · score 1,234 · Table 4" / "Mira vs Bran · 120 damage". */
    fun codeLine(row: CodeRow): String {
        val c = row.claim
        val parts = mutableListOf(c.characterName.ifEmpty { "?" })
        if (row.arena) {
            (c.opponentName ?: row.status.hit?.arena?.opponent?.characterName)?.takeIf { it.isNotEmpty() }?.let { parts[0] += " vs $it" }
            c.damage?.let { parts += "${NumberText.grouped(it)} damage" }
        } else {
            row.status.hit?.run?.difficulty?.takeIf { it.isNotEmpty() }?.let { parts += it.replaceFirstChar { ch -> ch.uppercase() } }
            (c.score ?: row.status.hit?.run?.score)?.let { parts += "score ${NumberText.grouped(it)}" }
            c.tableLabel?.takeIf { it.isNotEmpty() }?.let { parts += it }
        }
        return parts.joinToString(" · ")
    }

    /** The boards for the event filter: [event] null/blank or [allTime] = all time. */
    fun boards(data: StatsRecords, event: String?, allTime: Boolean): LeaderboardView =
        Leaderboard.build(data.runs, data.arena, if (allTime) null else event)

    /** "Nov 20 14:05" in the device's time zone (the Swift twin uses the same pattern). */
    fun whenText(ms: Long): String = SimpleDateFormat("MMM d HH:mm", Locale.US).format(Date(ms))

    fun outcomeText(o: String): String = when (o) {
        "won" -> "VICTORY"
        "lost" -> "DEFEAT"
        "ended" -> "ENDED"
        "win" -> "WIN"
        "lose" -> "LOSS"
        "draw" -> "DRAW"
        else -> o.uppercase()
    }

    fun team(names: List<String>): String = names.joinToString(" · ")
}
