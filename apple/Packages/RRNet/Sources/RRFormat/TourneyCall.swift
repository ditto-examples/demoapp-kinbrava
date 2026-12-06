import Foundation

extension Tourney {
    /// The call alert (phase 5, Decision 9): when YOU'RE UP appears for a match, the phone vibrates once and plays the
    /// system notification sound (`TournamentClient`), never twice for the same match: a REPLAY calls the same match
    /// again and is not alerted. The key is the caller's (the tournament and match ids together, so a new tournament's
    /// "r1m0" alerts again). Kotlin twin: android/core `TourneyCallAlert` (Task 6).
    public enum CallAlert {
        /// True only for a non-nil `upMatchID` different from `lastAlerted`.
        public static func shouldAlert(lastAlerted: String?, upMatchID: String?) -> Bool {
            guard let upMatchID else { return false }
            return upMatchID != lastAlerted
        }
    }
}
