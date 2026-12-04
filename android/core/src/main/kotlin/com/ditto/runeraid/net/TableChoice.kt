package com.ditto.runeraid.net

/**
 * Which `tables` document a phone joins for a join code, kept free of Ditto so it can be unit tested
 * (Swift twin: RRFormat's `TableChoice`).
 *
 * A host's document stays `open` after the host app stops, and each host device keeps its own document, so a
 * code can name a host that is gone: another device that once used the code, or the table a saved bot code points
 * at. A connect to a peer that isn't in the mesh fails at once with `Rejected(InvalidTarget)` ("Failed to find
 * next hop … NoRoute" in Ditto's log), and keeps failing for as long as the phone tries (SF-019).
 *
 * The phone's `rr_ctrl` to its current host decides, not presence (Ditto drops a quit host from presence many seconds
 * late) and not the phase (`Connected` only clears on a switch or Leave):
 * - `rr_ctrl` open: keep the current host, never switch, even with no document for this code (NEW CODE).
 * - `rr_ctrl` closed: keep it for [HOLD_MS] from the close (a flap, a host restart), then a host in presence other
 *   than it wins (newest document). With no other host in presence it is kept, and the hub keeps reconnecting.
 * - Never connected (joining): a current host in presence is kept; else a host in presence, newest first; else
 *   the current host if it still has a document; else the newest.
 * The hub closes a silent host's streams after 3 s, so a seated phone moves about 13 s after its host quits.
 */
object TableChoice {
    /** One open `tables` document with the code being joined. [updatedAt] is the host's ISO 8601 string. */
    data class Candidate(val host: String, val updatedAt: String)

    /** How long the current host is kept after its `rr_ctrl` closed (longer than a Bluetooth flap or a quick restart). */
    const val HOLD_MS = 10_000L

    /** Bot mode tries to join again this often while it has no seat (a raid in progress, a full table). */
    const val BOT_RETRY_MS = 6_000L
    /**
     * A host that refused this phone with `JOIN_REFUSAL_TOURNAMENT` is left alone this long (fix5 M5, per host since
     * fix6): its Raid table stays published while it runs a PvP tournament, which lasts for many minutes, so a booth
     * phone left in bot mode must not open `rr_ctrl`, send Hello and be turned away every 6 s for all of it.
     */
    const val BOT_TOURNAMENT_RETRY_MS = 60_000L

    /**
     * The hosts bot mode leaves alone now: each refused this phone with `JOIN_REFUSAL_TOURNAMENT` ([refusedAtMs], per
     * host peer key) less than [BOT_TOURNAMENT_RETRY_MS] ago. "Nearest" skips them (fix6). Twin of RRFormat's.
     */
    fun tournamentHeld(refusedAtMs: Map<String, Long>, nowMs: Long): Set<String> =
        refusedAtMs.filterValues { nowMs - it < BOT_TOURNAMENT_RETRY_MS }.keys.toSet()

    /**
     * The tables a join-code bot can join, for [botJoinDue]'s `hosts` (fix6b): the code's documents whose host is in
     * presence ([reachable]), plus the host that just refused it. A stale document of a host that has gone is left out,
     * so it can't keep the phone trying every 6 s. Twin of RRFormat's `TableChoice.codeBotHosts`.
     */
    fun codeBotHosts(candidates: List<Candidate>, reachable: Set<String>, refusedBy: String?): Set<String> =
        candidates.map { it.host }.filter { it.isNotEmpty() && it in reachable }.toSet() + listOfNotNull(refusedBy)

    /**
     * Whether bot mode tries to join now: every [BOT_RETRY_MS] from [lastTryMs] (0 = no try yet), except while every
     * host it could join is held ([tournamentHeld]). [hosts]: the hosts of the open tables it saw last ("nearest": every
     * listed table; a join code: that code's tables); empty = none seen yet, so it tries. Twin of RRFormat's
     * `TableChoice.botJoinDue`.
     */
    fun botJoinDue(nowMs: Long, lastTryMs: Long, hosts: Set<String>, tournamentRefusedAtMs: Map<String, Long>): Boolean {
        if (hosts.isNotEmpty() && tournamentHeld(tournamentRefusedAtMs, nowMs).containsAll(hosts)) return false
        return nowMs - lastTryMs >= BOT_RETRY_MS
    }

    /**
     * The host to connect to, or null when no document names one. [reachable]: peer keys in presence.
     * [ctrlOpen]: this phone has an open `rr_ctrl` to [current] now. [ctrlClosedAtMs]: when its `rr_ctrl` to
     * [current] last closed (null: it never had one, i.e. still joining).
     */
    fun pick(
        candidates: List<Candidate>, reachable: Set<String>, current: String?,
        ctrlOpen: Boolean = false, ctrlClosedAtMs: Long? = null, nowMs: Long = 0,
    ): String? {
        val hosts = candidates.filter { it.host.isNotEmpty() }
        val newestIn = { list: List<Candidate> -> list.maxByOrNull { it.updatedAt }?.host }
        if (current != null) {
            if (ctrlOpen) return current
            if (ctrlClosedAtMs != null) {
                if (nowMs - ctrlClosedAtMs <= HOLD_MS) return current
                // Presence alone doesn't keep a host whose connects keep failing: another host in presence wins.
                return newestIn(hosts.filter { it.host in reachable && it.host != current }) ?: current
            }
            if (current in reachable) return current
        }
        newestIn(hosts.filter { it.host in reachable })?.let { return it }
        if (current != null && hosts.any { it.host == current }) return current
        return newestIn(hosts)
    }
}
