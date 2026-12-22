import Testing
import RRFormat

/// The standard back button's words (2026-12-17): "‹ MENU" and "Back to the menu"; never CLOSE.
struct BackPlaceTests {
    @Test func wordsAndLabels() {
        #expect(BackPlace.menu.title == "MENU")
        #expect(BackPlace.tutorial.title == "TUTORIAL")
        #expect(BackPlace.tutorial.spoken == "Back to the tutorial")
        #expect(BackPlace.menu.spoken == "Back to the menu")
        #expect(BackPlace.raid.spoken == "Back to the raid")
        #expect(BackPlace.tournament.title == "TOURNAMENT")
        #expect(BackPlace.lobby.spoken == "Back to the lobby")
        #expect(BackPlace.allCases.allSatisfy { $0.title != "CLOSE" && $0.spoken.hasPrefix("Back to the ") })
    }

    @Test func theHostNamesWhereItReturns() {
        #expect(BackPlace.host(menu: true, tournament: true) == .menu)
        #expect(BackPlace.host(menu: false, tournament: false) == .raid)
        #expect(BackPlace.host(menu: false, tournament: true) == .tournament)
    }

    @Test func thePhoneNamesWhereItReturns() {
        #expect(BackPlace.phone(menu: true, inRoom: false) == .menu)
        #expect(BackPlace.phone(menu: false, inRoom: false) == .lobby)
        #expect(BackPlace.phone(menu: false, inRoom: true) == .game)
    }

}
