package com.ditto.runeraid.stats

enum class ClaimState { UNCLAIMED, CLAIMED, CLAIMED_TWICE }

/**
 * A code's claim state. [claims]: one per claiming host (its earliest mark), earliest first;
 * [CLAIMED_TWICE] when more than one host marked it (offline hosts that synced later).
 */
data class ClaimStatus(val state: ClaimState, val claims: List<ClaimRecord>) {
    val firstClaim: ClaimRecord? get() = claims.firstOrNull()
}

object Claims {
    fun status(codeHash: String, claims: List<ClaimRecord>): ClaimStatus {
        return RecordRules.status(codeHash, claims)
    }
}

/**
 * One record found by a lookup: a run row ([run] + [row]) or an Arena record ([arena]).
 * [recordId] is the run id or match id (what a [ClaimRecord] stores); [playedAtMs] the run's end or the match time.
 */
data class LookupHit(
    val kind: RecordKind,
    val recordId: String,
    val playedAtMs: Long,
    val codeHash: String?,
    val run: RunRecord?,
    val row: RunPlayerRow?,
    val arena: ArenaRecord?,
)

/** Host-side lookups for prize claims. Bot rows, and the Arena record of a phone in bot mode, are never returned. Newest first. */
object RecordLookup {
    /** Every record holding [codeHash] (normally one; hash a typed code with [ClaimCode.digestOf] first). */
    fun byCodeHash(codeHash: String, runs: List<RunRecord>, arena: List<ArenaRecord>): List<LookupHit> {
        return RecordRules.lookup(runs, arena, "code", codeHash, 0, Long.MAX_VALUE)
    }

    fun byName(query: String, fromMs: Long, toMs: Long, runs: List<RunRecord>, arena: List<ArenaRecord>): List<LookupHit> =
        RecordRules.lookup(runs, arena, "name", query.trim(), fromMs, toMs)
}
