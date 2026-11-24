import Foundation

/// The Arena lobby's join rule. Kotlin twin: `ArenaRules.joinable` (shared/…/rules/Arena.kt), same vectors in
/// `ArenaTest.lobbyJoinsOnlyTheSameRulesVersion`.
public enum ArenaLobbyRules {
    /// An open match can be joined only when its `arenaMatches` document's `rules` (the creator's balance version,
    /// written by `ArenaClient.create`) equals mine. A different or missing `rules` (an older build) is shown greyed out
    /// as "needs update" and join refuses it, so two phones never duel with different card numbers. Raid is unaffected.
    public static func joinable(matchRules: Int?, myRules: Int) -> Bool {
        guard let matchRules else { return false }
        return matchRules == myRules
    }
}

/// The lobby's line when Ditto didn't start on this phone (CREATE is greyed out; matches can't be seen or made).
/// Kotlin twin: `ArenaOffline` (android/net ArenaStage.kt), same text.
public enum ArenaOffline {
    public static func line(dittoError: String?) -> String {
        "The Arena needs Ditto, which didn't start on this phone" + (dittoError.map { ": \($0)" } ?? ".")
    }
}
