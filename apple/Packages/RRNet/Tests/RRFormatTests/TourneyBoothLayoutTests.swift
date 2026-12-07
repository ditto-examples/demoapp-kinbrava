import RRFormat
import Testing

// The booth's 2v2 grouping (fix round 1): each team is one group in slot order, side A first, whatever order the seats
// come in; the gap between the two groups is clearly larger than the gap inside one.
struct TourneyBoothLayoutTests {
    private func seat(_ slot: Int, _ team: Int) -> TourneyMatchSeat {
        TourneyMatchSeat(slot: slot, playerId: "p\(slot)", name: "N\(slot)", heroClass: "warrior", bot: false, team: team)
    }

    @Test func pairsAreTeamsInSlotOrderSideAFirst() {
        let groups = TourneyBoothLayout.pairs([seat(3, 1), seat(0, 0), seat(2, 1), seat(1, 0)])
        #expect(groups.map(\.team) == [0, 1])
        #expect(groups.map { $0.seats.map(\.slot) } == [[0, 1], [2, 3]])
    }

    @Test func oneVOneIsTwoGroupsOfOne() {
        let groups = TourneyBoothLayout.pairs([seat(1, 1), seat(0, 0)])
        #expect(groups.map { $0.seats.map(\.slot) } == [[0], [1]])
    }

    @Test func aMissingSideIsLeftOut() {
        #expect(TourneyBoothLayout.pairs([seat(0, 0), seat(1, 0)]).map(\.team) == [0])
        #expect(TourneyBoothLayout.pairs([]).isEmpty)
    }

    @Test func theGapBetweenTeamsIsClearlyLargerThanInsideOne() {
        #expect(TourneyBoothLayout.betweenTeamsGap >= 2 * TourneyBoothLayout.withinTeamGap)
    }
}
