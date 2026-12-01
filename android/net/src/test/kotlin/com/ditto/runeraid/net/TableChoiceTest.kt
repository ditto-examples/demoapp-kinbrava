package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Which table a phone joins for a code ([TableChoice]). A host's `tables` document stays `open` after the host
 * app stops, and every host device keeps its own document, so one code can name an offline host (another device
 * that once used the code, or the host a saved bot code points at). Connecting to it fails with
 * `Rejected(InvalidTarget)` for as long as the phone keeps trying.
 * - a host in presence beats a newer document whose host is not;
 * - among hosts in presence, the newest document;
 * - the host the phone already uses is kept while it is in presence, and also while nothing is (a host restart);
 * - no host in presence and none chosen yet: the newest document, as before.
 * Twin of RRFormat's `TableChoiceTests`.
 */
class TableChoiceTest {
    private val ipad = TableChoice.Candidate("pkIPAD", "2026-11-20T18:00:00Z")
    private val staleMac = TableChoice.Candidate("pkMAC", "2026-11-20T19:00:00Z") // newer, but the Mac host is gone

    @Test fun aReachableHostBeatsANewerTableWhoseHostIsGone() {
        assertEquals("pkIPAD", TableChoice.pick(listOf(staleMac, ipad), reachable = setOf("pkIPAD"), current = null))
    }

    @Test fun aPhoneStuckOnAGoneHostMovesToTheReachableOne() {
        assertEquals("pkIPAD", TableChoice.pick(listOf(staleMac, ipad), reachable = setOf("pkIPAD"), current = "pkMAC"))
    }

    @Test fun amongReachableHostsTheNewestTableWins() {
        val newer = TableChoice.Candidate("pkSIM", "2026-11-20T20:00:00Z")
        assertEquals("pkSIM", TableChoice.pick(listOf(ipad, newer), reachable = setOf("pkIPAD", "pkSIM"), current = null))
    }

    @Test fun theCurrentHostIsKeptWhileItIsReachable() {
        val newer = TableChoice.Candidate("pkSIM", "2026-11-20T20:00:00Z")
        assertEquals("pkIPAD", TableChoice.pick(listOf(ipad, newer), reachable = setOf("pkIPAD", "pkSIM"), current = "pkIPAD"))
    }

    @Test fun theCurrentHostIsKeptWhileNoHostIsReachable() {
        // The iPad restarting: out of presence for a few seconds. Don't jump to the newer table of a gone host.
        assertEquals("pkIPAD", TableChoice.pick(listOf(staleMac, ipad), reachable = emptySet(), current = "pkIPAD"))
    }

    @Test fun nothingReachableAndNothingChosenTakesTheNewest() {
        assertEquals("pkMAC", TableChoice.pick(listOf(ipad, staleMac), reachable = emptySet(), current = null))
    }

    @Test fun aCurrentHostWithNoDocumentLeftIsDropped() {
        assertEquals("pkIPAD", TableChoice.pick(listOf(ipad), reachable = emptySet(), current = "pkGONE"))
    }

    // ---- Fix round 3: rr_ctrl decides. Open: never switch. Closed: hold 10 s from the close, then presence alone ----
    // ---- doesn't keep the host. Never connected (joining): presence first, as before. ----
    private val now = 1_000_000L
    private val liveSim = TableChoice.Candidate("pkSIM", "2026-11-20T20:00:00Z") // a second live host on LABX, newer

    @Test fun ctrlOpenAndTheHostOutOfPresenceFor60sStays() {
        assertEquals("pkIPAD", TableChoice.pick(listOf(ipad, liveSim), reachable = setOf("pkSIM"), current = "pkIPAD",
            ctrlOpen = true, ctrlClosedAtMs = null, nowMs = now))
    }

    @Test fun ctrlClosed11sAgoAnotherHostReachableMoves() {
        assertEquals("pkSIM", TableChoice.pick(listOf(ipad, liveSim), reachable = setOf("pkSIM"), current = "pkIPAD",
            ctrlOpen = false, ctrlClosedAtMs = now - 11_000, nowMs = now))
    }

    @Test fun ctrlClosed5sAgoStays() {
        assertEquals("pkIPAD", TableChoice.pick(listOf(ipad, liveSim), reachable = setOf("pkSIM"), current = "pkIPAD",
            ctrlOpen = false, ctrlClosedAtMs = now - 5_000, nowMs = now))
    }

    @Test fun inPresenceButCtrlClosedAndFailingFor11sMoves() {
        // Ditto's presence lags a quit host by many seconds; presence alone must not keep it.
        assertEquals("pkSIM", TableChoice.pick(listOf(ipad, liveSim), reachable = setOf("pkIPAD", "pkSIM"), current = "pkIPAD",
            ctrlOpen = false, ctrlClosedAtMs = now - 11_000, nowMs = now))
    }

    @Test fun newCodeWithCtrlOpenStays() {
        // The host pressed NEW CODE: its document left this code, a stale one is still there.
        assertEquals("pkIPAD", TableChoice.pick(listOf(staleMac), reachable = emptySet(), current = "pkIPAD",
            ctrlOpen = true, nowMs = now))
    }

    @Test fun neverConnectedTwoCandidatesTheOneInPresenceWins() {
        assertEquals("pkIPAD", TableChoice.pick(listOf(staleMac, ipad), reachable = setOf("pkIPAD"), current = "pkMAC", nowMs = now))
    }

    @Test fun ctrlClosedLongAgoNoOtherHostReachableKeepsTheCurrentHost() {
        // The iPad restarting with nobody else on the code: stay and keep reconnecting.
        assertEquals("pkIPAD", TableChoice.pick(listOf(staleMac, ipad), reachable = emptySet(), current = "pkIPAD",
            ctrlOpen = false, ctrlClosedAtMs = now - 60_000, nowMs = now))
    }

    @Test fun documentsWithoutAHostAreIgnored() {
        assertNull(TableChoice.pick(listOf(TableChoice.Candidate("", "2026-11-20T21:00:00Z")), reachable = emptySet(), current = null))
        assertNull(TableChoice.pick(emptyList(), reachable = emptySet(), current = null))
    }

    /** fix5 M5: bot mode retries every 6 s, but backs off for a minute after a PvP tournament refusal (Swift twin's vectors). */
    /** fix5 M5, per host since fix6 (same vectors as the Swift twin). */
    @Test fun botModeBacksOffPerHostAfterATournamentRefusal() {
        val t = 1_000_000L
        assertEquals(true, TableChoice.botJoinDue(t, t - 6_000, emptySet(), emptyMap()))
        assertEquals(false, TableChoice.botJoinDue(t, t - 5_999, setOf("T"), emptyMap()))
        assertEquals(false, TableChoice.botJoinDue(t, t - 6_000, setOf("T"), mapOf("T" to t - 6_000)))
        assertEquals(false, TableChoice.botJoinDue(t, t - 59_999, setOf("T"), mapOf("T" to t - 59_999)))
        assertEquals(true, TableChoice.botJoinDue(t, t - 60_000, setOf("T"), mapOf("T" to t - 60_000)))
        assertEquals(true, TableChoice.botJoinDue(t, t - 6_000, setOf("T", "R"), mapOf("T" to t - 6_000)))
        assertEquals(false, TableChoice.botJoinDue(t, t - 6_000, setOf("T", "R"), mapOf("T" to t - 6_000, "R" to t - 1_000)))
        assertEquals(true, TableChoice.botJoinDue(t, t - 6_000, emptySet(), mapOf("T" to t - 6_000)))
        assertEquals(setOf("T"), TableChoice.tournamentHeld(mapOf("T" to t - 59_999, "R" to t - 60_000), t))
        // fix6b: a join code's stale document (its host gone from presence) doesn't keep the phone trying every 6 s
        val code = listOf(TableChoice.Candidate("T", "2"), TableChoice.Candidate("OLD", "1"))
        val hosts = TableChoice.codeBotHosts(code, setOf("T"), "T")
        assertEquals(setOf("T"), hosts)
        assertEquals(false, TableChoice.botJoinDue(t, t - 6_000, hosts, mapOf("T" to t - 6_000)))
        assertEquals(setOf("T", "OLD"), TableChoice.codeBotHosts(code, setOf("T", "OLD"), "T"))
        assertEquals(setOf("T"), TableChoice.codeBotHosts(emptyList(), emptySet(), "T"))
        assertEquals(60_000L, TableChoice.BOT_TOURNAMENT_RETRY_MS); assertEquals(6_000L, TableChoice.BOT_RETRY_MS)
    }
}
