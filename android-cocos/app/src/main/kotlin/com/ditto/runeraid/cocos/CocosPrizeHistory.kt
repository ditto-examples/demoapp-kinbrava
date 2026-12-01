package com.ditto.runeraid.cocos

import android.content.SharedPreferences
import com.ditto.runeraid.net.ClaimCodeHistory
import com.ditto.runeraid.net.ClaimHashes
import com.ditto.runeraid.net.StatsModels
import com.ditto.runeraid.net.StatsRecords
import com.ditto.runeraid.stats.ClaimState
import com.ditto.runeraid.stats.LocalClaim
import com.ditto.runeraid.stats.LocalClaims
import io.nayuki.qrcodegen.QrCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject

internal object PrizeQr {
    private var lastQr: Pair<String, List<String>>? = null

    fun rows(code: String) = JSONArray(matrix(code))

    @Synchronized
    fun matrix(code: String): List<String> {
        lastQr?.takeIf { it.first == code }?.let { return it.second }
        val qr = QrCode.encodeText(code, QrCode.Ecc.MEDIUM)
        return (0 until qr.size).map { y ->
            buildString(qr.size) { for (x in 0 until qr.size) append(if (qr.getModule(x, y)) '1' else '0') }
        }.also { lastQr = code to it }
    }
}

@Serializable
data class CocosArenaPrize(
    val code: String? = null,
    val qr: List<String> = emptyList(),
    val ranked: Boolean = true,
    val claimed: String = "",
) {
    companion object {
        fun from(row: StatsModels.CodeRow): CocosArenaPrize {
            if (!row.showCode) return CocosArenaPrize()
            val marks = row.status.claim.claims
            val claimed = if (marks.isEmpty()) "" else {
                val title = if (marks.size > 1) "CLAIMED TWICE" else "CLAIMED"
                val hosts = marks.joinToString(", ") { "host #${it.hostCode} at ${StatsModels.whenText(it.claimedAtMs)}" }
                "$title · $hosts"
            }
            return CocosArenaPrize(row.claim.code, PrizeQr.matrix(row.claim.code), row.status.ranked, claimed)
        }
    }
}

internal fun watchPrizeHistory(prefs: SharedPreferences): Flow<List<LocalClaim>> = callbackFlow {
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == ClaimCodeHistory.KEY) trySend(Unit)
    }
    prefs.registerOnSharedPreferenceChangeListener(listener)
    trySend(Unit)
    awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
}.conflate().map { ClaimCodeHistory.entries(CocosPrefsStore(prefs)) }.flowOn(Dispatchers.IO)

internal fun myCodesPage(hero: String?, history: List<LocalClaim>?, records: StatsRecords,
                         expandedHash: String?): String {
    val rows = JSONArray()
    val entries = LocalClaims.forHero(history.orEmpty(), hero)
    for (row in StatsModels.myCodes(entries, ClaimHashes::get, records)) {
        val hit = row.status.hit
        val outcome = row.claim.outcome ?: hit?.run?.outcome?.wire ?: hit?.arena?.outcome?.name?.lowercase()
        val card = JSONObject().put("kind", if (row.arena) "ARENA" else "RAID")
            .put("when", StatsModels.whenText(row.playedAtMs))
            .put("outcome", outcome?.let(StatsModels::outcomeText).orEmpty())
            .put("summary", StatsModels.codeLine(row))
        if (row.showCode) {
            card.put("code", row.claim.code).put("action", "prize/${row.hash}")
            val claimed = when (row.status.claim.state) {
                ClaimState.CLAIMED -> "CLAIMED"
                ClaimState.CLAIMED_TWICE -> "CLAIMED TWICE"
                ClaimState.UNCLAIMED -> ""
            }
            card.put("claimed", claimed)
            if (!row.status.ranked) card.put("note", "Bots played: not on the leaderboard.")
            if (expandedHash == row.hash) card.put("qr", PrizeQr.rows(row.claim.code))
        } else {
            card.put("note", if (row.hash == null) "Checking…" else "No saved record holds this code yet, so it can't be claimed.")
        }
        rows.put(card)
    }
    return JSONObject().put("page", "CODES").put("loading", hero != null && history == null)
        .put("cards", rows).toString()
}
