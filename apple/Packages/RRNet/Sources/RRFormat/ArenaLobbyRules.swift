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

    /// Protocol rule (from protocol 9, the agreed start): two phones duel only on the same stream protocol
    /// (`StreamHub.protocolVersion`). `theirs` is the `protocol` in their `arenaMatches` players entry, or their
    /// `ArenaHello.protocol_version`; nil = no `protocol` in the entry (a build from before 9, which never sends or
    /// understands `ArenaStart`). The lobby greys such a match out as "needs update"; a duel that meets one stops in
    /// "connecting" with `updateBothPhones`. Kotlin twin: `ArenaRules.sameProtocol`.
    public static func sameProtocol(theirs: Int?, mine: Int) -> Bool {
        guard let theirs else { return false }
        return theirs == mine
    }

    /// What a phone shows when its opponent's build speaks another protocol. Kotlin twin: `ArenaRules.UPDATE_BOTH_PHONES`.
    public static let updateBothPhones = "Update Rune Raid on both phones to play"
}

/// The lobby's line when Ditto didn't start on this phone (CREATE is greyed out; matches can't be seen or made).
/// Kotlin twin: `ArenaOffline` (android/net ArenaStage.kt), same text.
public enum ArenaOffline {
    public static func line(dittoError: String?) -> String {
        "The Arena needs Ditto, which didn't start on this phone" + (dittoError.map { ": \($0)" } ?? ".")
    }
}
