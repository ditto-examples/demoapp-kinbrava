import Testing
import RRFormat

/// Which table a phone joins for a code (`TableChoice`). A host's `tables` document stays `open` after the host
/// app stops, and every host device keeps its own document, so one code can name an offline host (another device
/// that once used the code, or the host a saved bot code points at). Connecting to it fails with
/// `Rejected(InvalidTarget)` for as long as the phone keeps trying.
/// - a host in presence beats a newer document whose host is not;
/// - among hosts in presence, the newest document;
/// - the host the phone already uses is kept while it is in presence, and also while nothing is (a host restart);
/// - no host in presence and none chosen yet: the newest document, as before.
/// Kotlin twin: `TableChoiceTest` in android/net.
struct TableChoiceTests {
    let ipad = TableChoice.Candidate(host: "pkIPAD", updatedAt: "2026-11-20T18:00:00Z")
    let staleMac = TableChoice.Candidate(host: "pkMAC", updatedAt: "2026-11-20T19:00:00Z") // newer, but the Mac host is gone
    let newer = TableChoice.Candidate(host: "pkSIM", updatedAt: "2026-11-20T20:00:00Z")

    @Test func aReachableHostBeatsANewerTableWhoseHostIsGone() {
        #expect(TableChoice.pick([staleMac, ipad], reachable: ["pkIPAD"], current: nil) == "pkIPAD")
    }

    @Test func aPhoneStuckOnAGoneHostMovesToTheReachableOne() {
        #expect(TableChoice.pick([staleMac, ipad], reachable: ["pkIPAD"], current: "pkMAC") == "pkIPAD")
    }

    @Test func amongReachableHostsTheNewestTableWins() {
        #expect(TableChoice.pick([ipad, newer], reachable: ["pkIPAD", "pkSIM"], current: nil) == "pkSIM")
    }

    @Test func theCurrentHostIsKeptWhileItIsReachable() {
        #expect(TableChoice.pick([ipad, newer], reachable: ["pkIPAD", "pkSIM"], current: "pkIPAD") == "pkIPAD")
    }

    @Test func theCurrentHostIsKeptWhileNoHostIsReachable() {
        // The iPad restarting: out of presence for a few seconds. Don't jump to the newer table of a gone host.
        #expect(TableChoice.pick([staleMac, ipad], reachable: [], current: "pkIPAD") == "pkIPAD")
    }

    @Test func nothingReachableAndNothingChosenTakesTheNewest() {
        #expect(TableChoice.pick([ipad, staleMac], reachable: [], current: nil) == "pkMAC")
    }

    @Test func aCurrentHostWithNoDocumentLeftIsDropped() {
        #expect(TableChoice.pick([ipad], reachable: [], current: "pkGONE") == "pkIPAD")
    }

    // Fix round 3: rr_ctrl decides. Open: never switch. Closed: hold 10 s from the close, then presence alone
    // doesn't keep the host. Never connected (joining): presence first, as before.
    let now: Int64 = 1_000_000

    @Test func ctrlOpenAndTheHostOutOfPresenceFor60sStays() {
        #expect(TableChoice.pick([ipad, newer], reachable: ["pkSIM"], current: "pkIPAD", ctrlOpen: true, ctrlClosedAtMs: nil, nowMs: now) == "pkIPAD")
    }

    @Test func ctrlClosed11sAgoAnotherHostReachableMoves() {
        #expect(TableChoice.pick([ipad, newer], reachable: ["pkSIM"], current: "pkIPAD", ctrlOpen: false, ctrlClosedAtMs: now - 11_000, nowMs: now) == "pkSIM")
    }

    @Test func ctrlClosed5sAgoStays() {
        #expect(TableChoice.pick([ipad, newer], reachable: ["pkSIM"], current: "pkIPAD", ctrlOpen: false, ctrlClosedAtMs: now - 5_000, nowMs: now) == "pkIPAD")
    }

    @Test func inPresenceButCtrlClosedAndFailingFor11sMoves() {
        // Ditto's presence lags a quit host by many seconds; presence alone must not keep it.
        #expect(TableChoice.pick([ipad, newer], reachable: ["pkIPAD", "pkSIM"], current: "pkIPAD", ctrlOpen: false, ctrlClosedAtMs: now - 11_000, nowMs: now) == "pkSIM")
    }

    @Test func newCodeWithCtrlOpenStays() {
        // The host pressed NEW CODE: its document left this code, a stale one is still there.
        #expect(TableChoice.pick([staleMac], reachable: [], current: "pkIPAD", ctrlOpen: true, nowMs: now) == "pkIPAD")
    }

    @Test func neverConnectedTwoCandidatesTheOneInPresenceWins() {
        #expect(TableChoice.pick([staleMac, ipad], reachable: ["pkIPAD"], current: "pkMAC", nowMs: now) == "pkIPAD")
    }

    @Test func ctrlClosedLongAgoNoOtherHostReachableKeepsTheCurrentHost() {
        // The iPad restarting with nobody else on the code: stay and keep reconnecting.
        #expect(TableChoice.pick([staleMac, ipad], reachable: [], current: "pkIPAD", ctrlOpen: false, ctrlClosedAtMs: now - 60_000, nowMs: now) == "pkIPAD")
    }

    @Test func documentsWithoutAHostAreIgnored() {
        #expect(TableChoice.pick([TableChoice.Candidate(host: "", updatedAt: "2026-11-20T21:00:00Z")], reachable: [], current: nil) == nil)
        #expect(TableChoice.pick([], reachable: [], current: nil) == nil)
    }
}
