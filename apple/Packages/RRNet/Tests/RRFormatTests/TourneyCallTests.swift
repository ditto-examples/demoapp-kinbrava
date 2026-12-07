import Testing
import RRFormat

/// The call alert (phase 5, Decision 9): the phone buzzes and sounds once when YOU'RE UP appears for a new match, never
/// twice for the same one (a REPLAY calls the same match again). Kotlin twin: `TourneyCallTest`, the same four vectors.
struct TourneyCallTests {
    @Test func alertsOnlyForANewMatch() {
        // Nothing is up: no alert.
        #expect(!Tourney.CallAlert.shouldAlert(lastAlerted: nil, upMatchID: nil))
        // The first call: alert.
        #expect(Tourney.CallAlert.shouldAlert(lastAlerted: nil, upMatchID: "r1m0"))
        // The same match again (a REPLAY, or the document read again): no alert.
        #expect(!Tourney.CallAlert.shouldAlert(lastAlerted: "r1m0", upMatchID: "r1m0"))
        // The next match: alert.
        #expect(Tourney.CallAlert.shouldAlert(lastAlerted: "r1m0", upMatchID: "r2m0"))
    }
}
