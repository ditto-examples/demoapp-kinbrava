import Testing
import RRFormat

/// The Main screen's buttons and which top screen shows. Kotlin twin: `MainMenuTest` (same vectors).
struct MainMenuTests {
    @Test func buttonsInOrder() {
        #expect(MainMenu.Item.allCases.map(\.title) == ["DEMO", "RAID W/HOST", "ARENA PVP", "LEADERBOARDS", "SETTINGS", "PRESENCE VIEWER"])
        #expect(MainMenu.Item.allCases.map(\.icon) == ["menu_demo", "mode_raid", "mode_arena", "menu_leaderboards", "cog", "presence"])
        #expect(MainMenu.Item.allCases.filter { !$0.opens } == [.demo])
    }

    @Test func headers() {
        #expect(MainMenu.Screen.menu.header == nil)
        #expect(MainMenu.Screen.raid.header == "RAID · WITH A HOST")
        #expect(MainMenu.Screen.arena.header == "ARENA PVP · NO HOST")
    }

    @Test func theChoiceShowsWhenNothingIsOn() {
        for chosen in [MainMenu.Screen.menu, .raid, .arena] {
            #expect(MainMenu.screen(chosen: chosen, atTable: false, inMatch: false) == chosen)
        }
    }

    @Test func playInProgressAlwaysShows() {
        #expect(MainMenu.screen(chosen: .menu, atTable: true, inMatch: false) == .raid)
        #expect(MainMenu.screen(chosen: .arena, atTable: true, inMatch: false) == .raid)
        #expect(MainMenu.screen(chosen: .menu, atTable: false, inMatch: true) == .arena)
        #expect(MainMenu.screen(chosen: .raid, atTable: false, inMatch: true) == .arena)
        #expect(MainMenu.screen(chosen: .raid, atTable: true, inMatch: true) == .arena) // a match first
    }

    @Test func backOnlyFromAnIdleLobby() {
        #expect(!MainMenu.canGoBack(screen: .menu, seated: false, inMatch: false))
        #expect(MainMenu.canGoBack(screen: .raid, seated: false, inMatch: false))
        #expect(!MainMenu.canGoBack(screen: .raid, seated: true, inMatch: false))
        #expect(MainMenu.canGoBack(screen: .arena, seated: false, inMatch: false))
        #expect(!MainMenu.canGoBack(screen: .arena, seated: false, inMatch: true))
    }
}
