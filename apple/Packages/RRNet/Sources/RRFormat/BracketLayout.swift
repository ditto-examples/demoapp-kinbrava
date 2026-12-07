import CoreGraphics
import Foundation

/// The booth bracket's geometry (plan 2026-12-04 Task 7; spec section 3, "The bracket"): a column per round, each match
/// a card centred between the two matches that feed it, and a standard right-angled line from each match's right middle
/// to the left middle of the match its winner plays next, turning halfway across the gap. Pure, so it is tested on the
/// Mac; `BoothBracketView` (RRNet) draws it.
///
/// The bracket's topology is the shared rule's (`Bracket.kt`): match `i` of a round feeds match `i / 2` of the next, side
/// A from an even `i`, side B from an odd one.
public struct BracketLayout: Equatable, Sendable {
    /// One match: its round (0 = round 1) and its place in that round.
    public struct Slot: Equatable, Sendable {
        public var round: Int
        public var match: Int
        public init(round: Int, match: Int) { self.round = round; self.match = match }
    }

    /// Per round, per match: the card's frame, the bracket's top left at (0, 0).
    public var frames: [[CGRect]]
    /// Each line a right-angled polyline of 4 points (match → turn → turn → next match), in the order of `feeders`.
    public var lines: [[CGPoint]]
    /// The match each line leaves from (its winner goes on along the line).
    public var feeders: [Slot]
    /// The whole bracket's size.
    public var size: CGSize

    public init(matchesPerRound: [Int], card: CGSize, columnGap: CGFloat, rowGap: CGFloat) {
        var frames: [[CGRect]] = []
        for (r, count) in matchesPerRound.enumerated() {
            let x = CGFloat(r) * (card.width + columnGap)
            var column: [CGRect] = []
            for i in 0..<max(0, count) {
                let midY: CGFloat
                if r > 0, frames[r - 1].indices.contains(2 * i + 1) {
                    midY = (frames[r - 1][2 * i].midY + frames[r - 1][2 * i + 1].midY) / 2
                } else if r > 0, frames[r - 1].indices.contains(2 * i) {
                    midY = frames[r - 1][2 * i].midY
                } else {
                    // Round 1 (or a malformed round with no feeders): stacked from the top.
                    midY = CGFloat(i) * (card.height + rowGap) + card.height / 2
                }
                column.append(CGRect(x: x, y: midY - card.height / 2, width: card.width, height: card.height))
            }
            frames.append(column)
        }

        var lines: [[CGPoint]] = []
        var feeders: [Slot] = []
        for r in 0..<max(0, frames.count - 1) {
            for (i, from) in frames[r].enumerated() {
                guard frames[r + 1].indices.contains(i / 2) else { continue }
                let to = frames[r + 1][i / 2]
                let turn = from.maxX + (to.minX - from.maxX) / 2
                lines.append([CGPoint(x: from.maxX, y: from.midY), CGPoint(x: turn, y: from.midY),
                              CGPoint(x: turn, y: to.midY), CGPoint(x: to.minX, y: to.midY)])
                feeders.append(Slot(round: r, match: i))
            }
        }

        let all = frames.flatMap { $0 }
        self.frames = frames
        self.lines = lines
        self.feeders = feeders
        self.size = CGSize(width: all.map(\.maxX).max() ?? 0, height: all.map(\.maxY).max() ?? 0)
    }

    /// The smallest a big bracket's cards get (plan Decision 7): 70 % of their size.
    public static let minScale: CGFloat = 0.7
    /// Up to this many entrants (teams in 2v2) the bracket fits the booth without scrolling.
    public static let fitEntrants = 16

    /// The cards' scale for a bracket of `entrants` (its round-1 slots: players in 1v1, teams in 2v2): 1.0 up to 16, then
    /// 0.3 smaller per doubling, never under `minScale` (32, the largest bracket, is at the floor); above 16 the bracket
    /// scrolls.
    public static func scale(for entrants: Int) -> CGFloat {
        guard entrants > fitEntrants else { return 1.0 }
        let doublings = log2(CGFloat(entrants) / CGFloat(fitEntrants))
        return max(minScale, 1.0 - 0.3 * doublings)
    }
}
