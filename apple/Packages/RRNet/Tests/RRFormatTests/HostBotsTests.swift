import Testing
import RRFormat

/// A Raid host bot takes a seat, so PVP TOURNAMENT mode's seat pause refuses it as it refuses a phone. Hardware run 3:
/// a bot added from System Configuration in tournament mode left the host saying "Finish or leave the raid first" with
/// no raid on screen.
struct HostBotsTests {
    @Test func aLobbyWithAFreeSeatTakesABot() {
        #expect(HostBots.add(started: false, finished: false, seated: 0, hasEngine: true, seatsPaused: false) == .allowed)
        #expect(HostBots.add(started: false, finished: false, seated: 3, hasEngine: true, seatsPaused: false) == .allowed)
    }

    @Test func tournamentModeRefusesBots() {
        #expect(HostBots.add(started: false, finished: false, seated: 0, hasEngine: true, seatsPaused: true) == .tournament)
        // Said first: the other reasons wait until the host is back in RAID.
        #expect(HostBots.add(started: true, finished: false, seated: 4, hasEngine: true, seatsPaused: true) == .tournament)
        #expect(!HostBots.tournamentLine.isEmpty)
    }

    /// fix6: during the launch's pause the bot is refused with the launch's line, not the tournament's.
    @Test func theLaunchPauseRefusesBotsWithItsOwnLine() {
        #expect(HostBots.add(started: false, finished: false, seated: 0, hasEngine: true, seatsPaused: true, launching: true) == .starting)
        #expect(!HostBots.startingLine.isEmpty && HostBots.startingLine != HostBots.tournamentLine)
    }

    @Test func theRaidAndTheSeatsStillLimitBots() {
        #expect(HostBots.add(started: true, finished: false, seated: 1, hasEngine: true, seatsPaused: false) == .notInLobby)
        #expect(HostBots.add(started: false, finished: true, seated: 1, hasEngine: true, seatsPaused: false) == .notInLobby)
        #expect(HostBots.add(started: false, finished: false, seated: 4, hasEngine: true, seatsPaused: false) == .tableFull)
        #expect(HostBots.add(started: false, finished: false, seated: 0, hasEngine: false, seatsPaused: false) == .noEngine)
    }
}
