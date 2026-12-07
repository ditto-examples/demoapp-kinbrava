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
        val perHost = claims.filter { it.codeHash == codeHash }
            .groupBy { it.hostCode }
            .map { (_, list) -> list.minWith(compareBy<ClaimRecord> { it.claimedAtMs }.thenBy { it.recordId }) }
            .sortedWith(compareBy<ClaimRecord> { it.claimedAtMs }.thenBy { it.hostCode })
        val state = when (perHost.size) {
            0 -> ClaimState.UNCLAIMED
            1 -> ClaimState.CLAIMED
            else -> ClaimState.CLAIMED_TWICE
        }
        return ClaimStatus(state, perHost)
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
        if (codeHash.isEmpty()) return emptyList()
        return hits(runs, arena).filter { it.codeHash == codeHash }
    }

    /**
     * Human rows and Arena records (the writer's side) in [fromMs]..[toMs] (inclusive) whose recorded name or
     * the hero's latest name contains [query], ignoring case. A blank query lists everything in the window.
     */
    fun byName(query: String, fromMs: Long, toMs: Long, runs: List<RunRecord>, arena: List<ArenaRecord>): List<LookupHit> {
        val q = query.trim()
        val names = Leaderboard.latestNames(runs, arena)
        fun matches(heroId: String, recorded: String) =
            q.isEmpty() || recorded.contains(q, ignoreCase = true) || names[heroId]?.contains(q, ignoreCase = true) == true
        return hits(runs, arena).filter { h ->
            h.playedAtMs in fromMs..toMs && (h.row?.let { matches(it.heroId, it.characterName) }
                ?: h.arena!!.me.let { matches(it.heroId, it.characterName) })
        }
    }

    private fun hits(runs: List<RunRecord>, arena: List<ArenaRecord>): List<LookupHit> {
        val runHits = runs.distinctBy { it.hostCode to it.runId }.flatMap { r ->
            r.players.filter { !it.isBot }.map { p -> LookupHit(RecordKind.RUN, r.runId, r.endedAtMs, p.codeHash, r, p, null) }
        }
        val arenaHits = arena.filter { !it.isBotSide }.distinctBy { Triple(it.matchId, it.me.heroId, it.me.deviceCode) }
            .map { LookupHit(RecordKind.ARENA, it.matchId, it.playedAtMs, it.codeHash, null, null, it) }
        // Stable sort: equal times keep run-then-Arena, seat order.
        return (runHits + arenaHits).sortedByDescending { it.playedAtMs }
    }
}
