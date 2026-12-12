import RRFormat
import Testing

/// Which music each screen plays (the plan's Decisions table), the result stings, and the YOU'RE UP / tournament stings.
struct SoundRulesTests {
    @Test func playerRaidFightPlaysTheWing() {
        #expect(MusicRule.player(screen: .raid, raidFighting: true, wing: "crypt", tourneyMatch: false) == .raid("crypt"))
        #expect(MusicRule.player(screen: .raid, raidFighting: false, wing: "crypt", tourneyMatch: false) == .menu)
    }

    @Test func playerRows() {
        #expect(MusicRule.player(screen: .menu, raidFighting: false, wing: "", tourneyMatch: false) == .menu)
        #expect(MusicRule.player(screen: .arena, raidFighting: false, wing: "", tourneyMatch: false) == .arena)
        #expect(MusicRule.player(screen: .tournament, raidFighting: false, wing: "", tourneyMatch: false) == .tourneyLobby)
        #expect(MusicRule.player(screen: .tournament, raidFighting: false, wing: "", tourneyMatch: true) == .tourneyMatch)
    }

    @Test func hostRows() {
        #expect(MusicRule.host(tournamentMode: false, booth: .lobby, raidRunning: false, wing: nil) == .menu)
        #expect(MusicRule.host(tournamentMode: false, booth: .lobby, raidRunning: true, wing: "lava_forge") == .raid("lava_forge"))
        #expect(MusicRule.host(tournamentMode: true, booth: .lobby, raidRunning: false, wing: nil) == .tourneyLobby)
        #expect(MusicRule.host(tournamentMode: true, booth: .match, raidRunning: false, wing: nil) == .tourneyMatch)
        #expect(MusicRule.host(tournamentMode: true, booth: .champion, raidRunning: false, wing: nil) == .champion)
    }

    @Test func arenaStings() {
        #expect(ArenaSting.cue(.win) == "sting.victory")
        #expect(ArenaSting.cue(.lose) == "sting.defeat")
        #expect(ArenaSting.cue(.draw) == nil)
    }

    @Test func tourneyStingOncePerMatch() {
        var s = TourneyResultSting()
        #expect(s.next(tournamentID: "t1", matchID: "r1m0", won: true) == "sting.victory")
        #expect(s.next(tournamentID: "t1", matchID: "r1m0", won: false) == nil)
        #expect(s.next(tournamentID: "t1", matchID: "r1m1", won: false) == "sting.defeat")
    }

    /// Every bracket names its matches r1m0, r1m1…: a second tournament the same day still plays its stings.
    @Test func tourneyStingInTheNextTournament() {
        var s = TourneyResultSting()
        #expect(s.next(tournamentID: "t1", matchID: "r1m0", won: true) == "sting.victory")
        #expect(s.next(tournamentID: "t2", matchID: "r1m0", won: false) == "sting.defeat")
    }
}
