package com.ditto.runeraid.net

import com.ditto.runeraid.stats.ArenaRecord
import com.ditto.runeraid.stats.ClaimCode
import com.ditto.runeraid.stats.ClaimRecord
import com.ditto.runeraid.stats.RunRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Every event stats record on this device, read from the synced documents; [version] goes up on
 * every change. The screens rank and look up with the shared rules (Leaderboard, RecordLookup, PhoneCodes).
 * Twin of RRNet's `StatsData` (which keeps JSON for the Swift adapters).
 */
data class StatsRecords(
    val runs: List<RunRecord> = emptyList(),
    val arena: List<ArenaRecord> = emptyList(),
    val claims: List<ClaimRecord> = emptyList(),
    val version: Int = 0,
)

/**
 * Claim-code hashes already worked out in this process (code → hash), so a results screen or MY CODES doesn't hash
 * the same code twice (50,000 SHA-256 rounds, ~150 ms on a phone). Twin of RRFormat's `ClaimHashes`.
 */
object ClaimHashes {
    private val hashes = ConcurrentHashMap<String, String>()
    fun get(code: String): String? = hashes[code]
    fun put(code: String, hash: String) { hashes[code] = hash }
    /** The hash of [code], worked out on Dispatchers.Default on first use; null for an invalid code. */
    suspend fun hash(code: String): String? = get(code) ?: withContext(Dispatchers.Default) {
        ClaimCode.digestOf(code)?.also { put(code, it) }
    }
}
