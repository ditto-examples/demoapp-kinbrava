import RRFormat
import SpriteKit

/// The booth's 60 s ping graph in SpriteKit (plan 2026-12-04 Task 11; the SwiftUI `PingGraph`'s rules): the readings
/// (`PingTrack.bins`, oldest first) as a line on the graph's dark well, each stretch in its step's colour (`PingBand`
/// through `PingColor`), broken where no sample came (a gap); a lone reading is a dot. The dashed line marks
/// `PingBand.fairBelowMs` (150 ms); readings above `PingGraph.topMs` (200) draw at the top.
///
/// Built once (the well, the dashed line, one stroked and one dotted shape per step); `set(bins:)` rebuilds the three
/// paths only when the bins changed, which the booth asks once a second (today's 1 s tick), never per frame.
@MainActor
final class BoothPingGraphNode: SKNode {
    let width: CGFloat
    let height: CGFloat
    private let lineWidth: CGFloat
    private var lines: [PingBand: SKShapeNode] = [:]
    private var dots: [PingBand: SKShapeNode] = [:]
    private(set) var hasDashedLine = false
    /// What is drawn now (tests): the bins, the runs of readings (a gap between two), the steps stroked in order.
    private(set) var bins: [Int?] = []
    private(set) var runs = 0
    private(set) var strokedBands: [PingBand] = []

    static let bands: [PingBand] = [.good, .fair, .poor]
    /// The steps' colours (`PingColor`), made once.
    static let colors: [PingBand: SKColor] = [.good: SKColor(PingColor.of(PingBand.goodBelowMs - 1)),
                                              .fair: SKColor(PingColor.of(PingBand.fairBelowMs - 1)),
                                              .poor: SKColor(PingColor.of(PingBand.fairBelowMs))]

    /// `width` × `height` points, its origin the top-left corner (y down negative).
    init(width: CGFloat, height: CGFloat, lineWidth: CGFloat, dashed: Bool = true) {
        self.width = width
        self.height = height
        self.lineWidth = lineWidth
        super.init()
        addOrdered(DuelShape.rect(width, height, radius: 3, fill: SKColor(BoothStyle.graphBack)))
        addOrdered(DuelShape.rect(width, height, radius: 3, stroke: SKColor(BoothStyle.graphEdge), line: 1, inset: 0.5))
        if dashed {
            let y = self.y(PingBand.fairBelowMs)
            let p = CGMutablePath()
            p.move(to: CGPoint(x: 0, y: y))
            p.addLine(to: CGPoint(x: width, y: y))
            let dash = SKShapeNode(path: p.copy(dashingWithPhase: 0, lengths: [3, 3]))
            dash.strokeColor = Self.colors[.poor]!.withAlphaComponent(0.8)
            dash.lineWidth = 0.75
            addOrdered(dash)
            hasDashedLine = true
        }
        for band in Self.bands {
            let line = SKShapeNode()
            line.strokeColor = Self.colors[band]!
            line.fillColor = .clear
            line.lineWidth = lineWidth
            line.lineCap = .round
            line.lineJoin = .round
            line.isAntialiased = true
            addOrdered(line)
            lines[band] = line
            let dot = SKShapeNode()
            dot.fillColor = Self.colors[band]!
            dot.strokeColor = .clear
            dot.lineWidth = 0
            addOrdered(dot)
            dots[band] = dot
        }
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    /// The graph's y for `ms` (top-left terms).
    private func y(_ ms: Int) -> CGFloat {
        let pad = max(1.5, lineWidth)
        let h = height - 2 * pad
        return -(pad + (1 - CGFloat(min(max(ms, 0), PingGraph.topMs)) / CGFloat(PingGraph.topMs)) * h)
    }

    /// Draws `bins` (oldest first); nothing is rebuilt when they are the ones drawn.
    func set(bins new: [Int?]) {
        guard new != bins else { return }
        bins = new
        var strokes: [PingBand: CGMutablePath] = [:]
        var fills: [PingBand: CGMutablePath] = [:]
        var order: [PingBand] = []
        var runCount = 0
        let n = new.count
        if n > 1 {
            let dx = width / CGFloat(n - 1)
            for i in 0..<n {
                guard let v = new[i] else { continue }
                let start = i == 0 || new[i - 1] == nil
                if start { runCount += 1 }
                let p = CGPoint(x: CGFloat(i) * dx, y: y(v))
                if i + 1 < n, let w = new[i + 1] {
                    let band = PingBand.of(max(v, w))
                    let path = strokes[band] ?? CGMutablePath()
                    path.move(to: p)
                    path.addLine(to: CGPoint(x: CGFloat(i + 1) * dx, y: y(w)))
                    strokes[band] = path
                    if !order.contains(band) { order.append(band) }
                } else if start {
                    let band = PingBand.of(v)
                    let path = fills[band] ?? CGMutablePath()
                    let r = lineWidth
                    path.addEllipse(in: CGRect(x: p.x - r, y: p.y - r, width: 2 * r, height: 2 * r))
                    fills[band] = path
                }
            }
        }
        for band in Self.bands {
            lines[band]?.path = strokes[band]
            dots[band]?.path = fills[band]
        }
        runs = runCount
        strokedBands = order
    }
}
