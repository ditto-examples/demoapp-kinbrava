import Testing
import RRFormat

/// The Main screen's buttons and which top screen shows. Kotlin twin: `MainMenuTest` (same vectors).
struct MainMenuTests {
    @Test func buttonsInOrder() {
        #expect(MainMenu.Item.allCases.map(\.title) == ["TUTORIAL", "RAID W/HOST", "ARENA PVP", "TOURNAMENT", "LEADERBOARDS", "SETTINGS", "PRESENCE VIEWER"])
        #expect(MainMenu.Item.allCases.map(\.icon) == ["menu_demo", "mode_raid", "mode_arena", "menu_tournament", "menu_leaderboards", "cog", "presence"])
        #expect(MainMenu.Item.allCases.filter { !$0.opens }.isEmpty)
    }

    @Test func headers() {
        #expect(MainMenu.Screen.menu.header == nil)
        #expect(MainMenu.Screen.raid.header == "RAID · WITH A HOST")
        #expect(MainMenu.Screen.arena.header == "ARENA PVP · NO HOST")
        #expect(MainMenu.Screen.tournament.header == "PVP TOURNAMENT · WITH A HOST")
    }

    @Test func theChoiceShowsWhenNothingIsOn() {
        for chosen in [MainMenu.Screen.menu, .raid, .arena, .tournament] {
            #expect(MainMenu.screen(chosen: chosen, atTable: false, inMatch: false) == chosen)
        }
    }

    @Test func playInProgressAlwaysShows() {
        #expect(MainMenu.screen(chosen: .menu, atTable: true, inMatch: false) == .raid)
        #expect(MainMenu.screen(chosen: .arena, atTable: true, inMatch: false) == .raid)
        #expect(MainMenu.screen(chosen: .menu, atTable: false, inMatch: true) == .arena)
        #expect(MainMenu.screen(chosen: .raid, atTable: false, inMatch: true) == .arena)
        #expect(MainMenu.screen(chosen: .raid, atTable: true, inMatch: true) == .arena) // a match first
        #expect(MainMenu.screen(chosen: .tournament, atTable: true, inMatch: false) == .raid)
        #expect(MainMenu.screen(chosen: .tournament, atTable: false, inMatch: true) == .arena)
    }

    @Test func backOnlyFromAnIdleLobby() {
        #expect(!MainMenu.canGoBack(screen: .menu, seated: false, inMatch: false))
        #expect(MainMenu.canGoBack(screen: .raid, seated: false, inMatch: false))
        #expect(!MainMenu.canGoBack(screen: .raid, seated: true, inMatch: false))
        #expect(MainMenu.canGoBack(screen: .arena, seated: false, inMatch: false))
        #expect(!MainMenu.canGoBack(screen: .arena, seated: false, inMatch: true))
        // A registration is a document: leaving the lobby keeps it.
        #expect(MainMenu.canGoBack(screen: .tournament, seated: false, inMatch: false))
        #expect(MainMenu.Item.tournament.icon == "menu_tournament")
        #expect(MainMenu.Item.tournament.opens)
    }

    /// Phase 4: no way back while my tournament match counts down or is live (a back gesture would stop the match);
    /// while it is only called or ready, and after the result, back works. Kotlin twin, same vectors.
    @Test func noBackDuringMyTournamentDuel() {
        #expect(!MainMenu.canGoBack(screen: .tournament, seated: false, inMatch: false, inTourneyDuel: true))
        #expect(MainMenu.canGoBack(screen: .tournament, seated: false, inMatch: false, inTourneyDuel: false))
        // Only the tournament screen reads it.
        #expect(MainMenu.canGoBack(screen: .arena, seated: false, inMatch: false, inTourneyDuel: true))
        #expect(MainMenu.canGoBack(screen: .raid, seated: false, inMatch: false, inTourneyDuel: true))
    }
}
