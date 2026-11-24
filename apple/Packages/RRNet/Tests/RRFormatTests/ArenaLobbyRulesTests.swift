import Testing
import RRFormat

/// The Arena lobby's join rule. Kotlin twin: `ArenaTest.lobbyJoinsOnlyTheSameRulesVersion` (same vectors).
struct ArenaLobbyRulesTests {
    @Test func sameVersionIsJoinable() {
        #expect(ArenaLobbyRules.joinable(matchRules: 5, myRules: 5))
    }

    @Test func differentOrMissingVersionIsNot() {
        #expect(!ArenaLobbyRules.joinable(matchRules: 4, myRules: 5))   // an older build's match
        #expect(!ArenaLobbyRules.joinable(matchRules: 6, myRules: 5))   // a newer build's match
        #expect(!ArenaLobbyRules.joinable(matchRules: nil, myRules: 5)) // no `rules` field: a build from before the field
    }
}

/// The lobby's line without Ditto. Kotlin twin: `ArenaStageTest.offlineLine` (same vectors).
struct ArenaOfflineTests {
    @Test func saysWhy() {
        #expect(ArenaOffline.line(dittoError: nil) == "The Arena needs Ditto, which didn't start on this phone.")
        #expect(ArenaOffline.line(dittoError: "no license") == "The Arena needs Ditto, which didn't start on this phone: no license")
    }
}
