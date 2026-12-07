import Testing
import RRFormat

/// fix5 M6: the Raid table's seat decision for a Hello, including the paused-seat (PVP TOURNAMENT) refusal.
struct HelloSeatTests {
    @Test func aNewPhoneIsRefusedWithTournamentWhileSeatsArePaused() {
        #expect(HelloSeat.decide(started: false, seatsPaused: true, hasSeat: false, freeSeat: true) == .refuse(.tournament))
        // even at a full table: the pause is said, not "full"
        #expect(HelloSeat.decide(started: false, seatsPaused: true, hasSeat: false, freeSeat: false) == .refuse(.tournament))
    }

    @Test func aSeatedPhoneKeepsItsSeatWhateverTheMode() {
        #expect(HelloSeat.decide(started: false, seatsPaused: true, hasSeat: true, freeSeat: false) == .seat)
        #expect(HelloSeat.decide(started: true, seatsPaused: false, hasSeat: true, freeSeat: false) == .seat)
        #expect(HelloSeat.decide(started: true, seatsPaused: true, hasSeat: true, freeSeat: true) == .seat)
    }

    /// fix6 P4B: the launch's pause (a saved registration still resolving) refuses with its own reason, so the phone says
    /// the seats open in a moment and bot mode doesn't back off as for a tournament.
    @Test func theLaunchPauseRefusesWithStarting() {
        #expect(HelloSeat.decide(started: false, seatsPaused: true, launching: true, hasSeat: false, freeSeat: true) == .refuse(.starting))
        #expect(HelloSeat.decide(started: false, seatsPaused: true, launching: true, hasSeat: true, freeSeat: true) == .seat)
        #expect(HelloSeat.decide(started: true, seatsPaused: true, launching: true, hasSeat: false, freeSeat: true) == .refuse(.raidInProgress))
    }

    @Test func theOtherRefusalsInOrder() {
        #expect(HelloSeat.decide(started: true, seatsPaused: true, hasSeat: false, freeSeat: true) == .refuse(.raidInProgress))
        #expect(HelloSeat.decide(started: false, seatsPaused: false, hasSeat: false, freeSeat: false) == .refuse(.tableFull))
        #expect(HelloSeat.decide(started: false, seatsPaused: false, hasSeat: false, freeSeat: true) == .seat)
    }
}
