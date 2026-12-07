package com.ditto.runeraid.stats

/**
 * Where one of this phone's own claim codes stands, from the synced records (the phone's results screen and MY CODES).
 * [registered]: a synced record holds the code's hash (the host's run record has the row, or this phone's Arena record
 * was written), so the code can be claimed; a phone shows a code only then. [hit] is that record. [ranked]: the record
 * has no bots, so it can reach a leaderboard. [claim]: whether a host has marked it claimed.
 */
data class CodeStatus(val registered: Boolean, val hit: LookupHit?, val claim: ClaimStatus, val ranked: Boolean)

object PhoneCodes {
    /**
     * [codeHash] null (still being worked out) or found in no record: not registered. [recordId] is the run or match
     * id the phone saved with the code (empty from an older host: any record with the hash counts).
     */
    fun status(recordId: String, codeHash: String?, runs: List<RunRecord>, arena: List<ArenaRecord>, claims: List<ClaimRecord>): CodeStatus {
        val hit = codeHash?.takeIf { it.isNotEmpty() }?.let { h ->
            RecordLookup.byCodeHash(h, runs, arena).firstOrNull { recordId.isEmpty() || it.recordId == recordId }
        }
        val ranked = when {
            hit == null -> false
            hit.run != null -> !hit.run.hasBots && hit.run.players.none { it.isBot }
            else -> hit.arena?.let { !arenaMatchHasBots(arena, it.matchId) } == true
        }
        val claim = if (hit == null) ClaimStatus(ClaimState.UNCLAIMED, emptyList()) else Claims.status(codeHash!!, claims)
        return CodeStatus(hit != null, hit, claim, ranked)
    }
}
