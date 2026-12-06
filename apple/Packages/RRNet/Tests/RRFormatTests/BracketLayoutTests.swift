import CoreGraphics
import Testing
import RRFormat

/// The booth bracket's geometry (plan 2026-12-04 Task 7): a column per round, each match centred on its two feeders, a
/// right-angled line from each match to the one its winner plays next, and the scale for big brackets (Decision 7).
struct BracketLayoutTests {
    private let card = CGSize(width: 200, height: 70)

    private func layout(_ rounds: [Int]) -> BracketLayout {
        BracketLayout(matchesPerRound: rounds, card: card, columnGap: 60, rowGap: 20)
    }

    @Test func eightPlayersHaveThreeColumnsAndSixLines() {
        let l = layout([4, 2, 1])
        #expect(l.frames.count == 3)
        #expect(l.frames.map(\.count) == [4, 2, 1])
        #expect(l.lines.count == 6)
        #expect(l.size == CGSize(width: 3 * 200 + 2 * 60, height: 4 * 70 + 3 * 20))
    }

    @Test func aNextMatchSitsMidwayBetweenItsFeeders() {
        let l = layout([4, 2, 1])
        for r in 1..<l.frames.count {
            for (i, f) in l.frames[r].enumerated() {
                let a = l.frames[r - 1][2 * i], b = l.frames[r - 1][2 * i + 1]
                #expect(f.midY == (a.midY + b.midY) / 2)
                #expect(f.minX == a.maxX + 60)
            }
        }
        #expect(l.frames[2][0].midY == l.size.height / 2)
    }

    @Test func everyLineIsRightAngled() {
        let l = layout([8, 4, 2, 1])
        #expect(l.lines.count == 14)
        for line in l.lines {
            #expect(line.count == 4)
            for k in 0..<(line.count - 1) {
                let p = line[k], q = line[k + 1]
                #expect(p.x == q.x || p.y == q.y)
            }
        }
    }

    @Test func eachLineJoinsAMatchToTheOneItsWinnerPlaysNext() {
        let l = layout([4, 2, 1])
        #expect(l.feeders.count == l.lines.count)
        for (line, from) in zip(l.lines, l.feeders) {
            let f = l.frames[from.round][from.match]
            let to = l.frames[from.round + 1][from.match / 2]
            #expect(line.first == CGPoint(x: f.maxX, y: f.midY))
            #expect(line.last == CGPoint(x: to.minX, y: to.midY))
            // The turn is halfway across the gap.
            #expect(line[1].x == f.maxX + 30)
            #expect(line[2].x == f.maxX + 30)
        }
    }

    @Test func oneMatchHasNoLines() {
        let l = layout([1])
        #expect(l.lines.isEmpty)
        #expect(l.size == card)
    }

    @Test func scaleIsOneUpTo16AndNeverBelowTheFloor() {
        #expect(BracketLayout.scale(for: 2) == 1.0)
        #expect(BracketLayout.scale(for: 8) == 1.0)
        #expect(BracketLayout.scale(for: 16) == 1.0)
        #expect(BracketLayout.scale(for: 32) >= 0.7)
        #expect(BracketLayout.scale(for: 32) < 1.0)
        #expect(BracketLayout.scale(for: 1000) == BracketLayout.minScale)
        #expect(BracketLayout.minScale == 0.7)
    }
}
