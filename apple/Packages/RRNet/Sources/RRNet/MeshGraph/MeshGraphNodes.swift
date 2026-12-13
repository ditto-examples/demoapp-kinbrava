import SpriteKit
import SwiftUI

// Nodes and lines for the mesh graph (Edge Studio PeerNode, ConnectionLine, FloatingSquaresLayer).

enum MeshColors {
    static func sk(_ c: Color) -> SKColor { SKColor(c) }

    /// Line color per transport: Edge Studio's colors (rainbow of transports), unchanged so the
    /// legend means the same thing as in Edge Studio.
    static func line(_ type: MeshLinkType) -> Color {
        switch type {
        case .bluetooth: return Color(red: 0.04, green: 0.52, blue: 1.0)
        case .lan: return Color(red: 0.20, green: 0.78, blue: 0.35)
        case .p2pWiFi: return Color(red: 0.78, green: 0.10, blue: 0.22)
        case .webSocket: return Color(red: 1.0, green: 0.58, blue: 0.0)
        case .multicast: return Color(red: 1.0, green: 0.84, blue: 0.04)
        case .cloud: return Color(red: 0.69, green: 0.32, blue: 0.87)
        case .other: return Color(white: 0.56)
        }
    }

    /// Dash pattern per transport, drawn with round caps 2 wide. Accessibility: every type has its
    /// own shape, so the graph reads without color: solid, dotted, dashed, dash-dot, dash-dot-dot,
    /// long dash (+ circles for the cloud) and short dash. A 0 is a round dot; round caps eat 2 of
    /// every gap. The Cocos player draws the same (android/core `ConnectionStyles.kt`).
    static func dash(_ type: MeshLinkType) -> [CGFloat] {
        switch type {
        case .lan: return []
        case .bluetooth: return [0, 6]
        case .p2pWiFi: return [10, 7]
        case .webSocket: return [12, 6, 0, 6]
        case .multicast: return [12, 6, 0, 5, 0, 6]
        case .cloud: return [20, 8]
        case .other: return [4, 6]
        }
    }

    static func label(_ type: MeshLinkType) -> String {
        switch type {
        case .bluetooth: return "Bluetooth"
        case .lan: return "LAN"
        case .p2pWiFi: return "P2P Wi-Fi"
        case .webSocket: return "WebSocket"
        case .multicast: return "Multicast"
        case .cloud: return "Cloud"
        case .other: return "Other"
        }
    }
}

// MARK: - Peer node

/// A peer: the hero (portrait in a frame, name underneath) once they're in a lobby or game,
/// else an Edge Studio pill with the device code. Hosts and the cloud are gold/purple pills.
final class MeshNode: SKNode {
    enum Style: Equatable {
        case hero(name: String, portraitID: Int)
        case pill(text: String, fill: SKColor)
    }

    let peerKey: String
    let isLocal: Bool
    private(set) var displayName: String
    private(set) var style: Style
    private var body = SKNode()
    private var size = CGSize(width: 60, height: 24)

    static let portraitSize: CGFloat = 56
    private static let pillHeight: CGFloat = 26

    init(peerKey: String, isLocal: Bool, displayName: String, style: Style) {
        self.peerKey = peerKey
        self.isLocal = isLocal
        self.displayName = displayName
        self.style = style
        super.init()
        name = "MeshNode_\(peerKey)"
        addChild(body)
        build()
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }

    /// Rebuild only when the look actually changed (a hero picked, renamed, or joined a lobby).
    func update(displayName: String, style: Style) {
        self.displayName = displayName
        guard style != self.style else { return }
        self.style = style
        build()
    }

    /// Width and height for layout footprints and hit-fitting.
    func getSpriteSize() -> CGSize { size }

    func setHighlighted(_ on: Bool) {
        let a = SKAction.scale(to: on ? 1.1 : 1.0, duration: 0.15)
        a.timingMode = .easeOut
        run(a, withKey: "highlightScale")
    }

    private func label(_ text: String, size: CGFloat, color: SKColor) -> SKLabelNode {
        let l = PixelLabel(text: text)
        l.fontName = PixelFont.name(.bold)
        l.fontSize = size
        l.fontColor = color
        l.verticalAlignmentMode = .center
        l.horizontalAlignmentMode = .center
        return l
    }

    private func build() {
        body.removeAllChildren()
        let gold = SKColor(Palette.gold)
        switch style {
        case .hero(let name, let portraitID):
            let s = Self.portraitSize
            let frame = SKShapeNode(rect: CGRect(x: -s / 2 - 3, y: -s / 2 - 3, width: s + 6, height: s + 6), cornerRadius: 4)
            frame.fillColor = SKColor(Palette.panel)
            frame.strokeColor = isLocal ? gold : SKColor(Portraits.color(portraitID))
            frame.lineWidth = isLocal ? 3 : 2
            body.addChild(frame)
            if let cg = Portraits.cgImage(portraitID) {
                let texture = SKTexture(cgImage: cg)
                texture.filteringMode = .nearest
                let sprite = SKSpriteNode(texture: texture, size: CGSize(width: s, height: s))
                body.addChild(sprite)
            } else {
                body.addChild(label(String(name.prefix(1)), size: 26, color: gold))
            }
            let nameLabel = label(name, size: 13, color: isLocal ? gold : SKColor(Palette.text))
            nameLabel.position = CGPoint(x: 0, y: -s / 2 - 14)
            // Dark plate behind the name so lines passing under it don't hurt legibility.
            let plate = SKShapeNode(rect: CGRect(x: -nameLabel.frame.width / 2 - 4, y: -9, width: nameLabel.frame.width + 8, height: 18),
                                    cornerRadius: 3)
            plate.fillColor = SKColor(Palette.background).withAlphaComponent(0.85)
            plate.strokeColor = .clear
            plate.position = nameLabel.position
            body.addChild(plate)
            body.addChild(nameLabel)
            if isLocal {
                let you = label("YOU", size: 9, color: SKColor(Palette.background))
                let tag = SKShapeNode(rect: CGRect(x: -15, y: -7, width: 30, height: 14), cornerRadius: 3)
                tag.fillColor = gold
                tag.strokeColor = .clear
                tag.position = CGPoint(x: 0, y: s / 2 + 7)
                you.position = tag.position
                body.addChild(tag)
                body.addChild(you)
            }
            size = CGSize(width: max(s + 6, nameLabel.frame.width + 8), height: s + 34)
        case .pill(let text, let fill):
            let l = label(text, size: 12, color: .white)
            let width = l.frame.width + 24
            let h = Self.pillHeight
            let pill = SKShapeNode(rect: CGRect(x: -width / 2, y: -h / 2, width: width, height: h), cornerRadius: h / 2)
            pill.fillColor = fill
            pill.strokeColor = isLocal ? gold : fill.withAlphaComponent(0.8)
            pill.lineWidth = isLocal ? 2.5 : 2
            body.addChild(pill)
            if fill == gold { l.fontColor = SKColor(Palette.background) }
            body.addChild(l)
            size = CGSize(width: width, height: h)
        }
    }
}

// MARK: - Connection line

/// One presence connection drawn as a dashed quadratic curve (Edge Studio `ConnectionLine`).
final class MeshLine: SKNode {
    let fromPeerKey: String
    let toPeerKey: String
    let type: MeshLinkType
    private let shape = SKShapeNode()
    private let color: SKColor
    private let offset: CGFloat
    /// Peer-to-peer chords bow outward (away from the centre) instead of cutting through the cluster.
    private let arcOutward: Bool
    private var cloudDots: [SKShapeNode] = []

    init(from: String, to: String, type: MeshLinkType, fromPos: CGPoint, toPos: CGPoint, offset: CGFloat, arcOutward: Bool) {
        fromPeerKey = from
        toPeerKey = to
        self.type = type
        self.offset = offset
        self.arcOutward = arcOutward
        color = SKColor(MeshColors.line(type))
        super.init()
        name = "MeshLine_\(from)_\(to)_\(type.rawValue)"
        shape.strokeColor = color
        shape.lineWidth = 2
        shape.lineCap = .round
        shape.lineJoin = .round
        addChild(shape)
        if type == .cloud { makeCloudDots(from: fromPos, to: toPos) }
        updatePath(fromPos: fromPos, toPos: toPos)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }

    func updatePath(fromPos: CGPoint, toPos: CGPoint) {
        shape.path = curvedPath(from: fromPos, to: toPos)
        for (i, dot) in cloudDots.enumerated() {
            dot.position = sample(from: fromPos, to: toPos, t: CGFloat(i + 1) / CGFloat(cloudDots.count + 1))
        }
    }

    func setHighlighted(_ on: Bool) {
        shape.lineWidth = on ? 3 : 2
        if on {
            shape.run(.repeatForever(.sequence([.fadeAlpha(to: 1, duration: 0.2), .fadeAlpha(to: 0.8, duration: 0.2)])), withKey: "glow")
        } else {
            shape.removeAction(forKey: "glow")
            shape.alpha = 1
        }
    }

    private func controlPoint(from a: CGPoint, to b: CGPoint) -> (CGPoint, CGPoint, CGPoint)? {
        let dx = b.x - a.x, dy = b.y - a.y
        let distance = sqrt(dx * dx + dy * dy)
        guard distance >= 0.1 else { return nil }
        var from = a, to = b
        if offset != 0 {
            let ox = -dy / distance * offset, oy = dx / distance * offset
            from = CGPoint(x: a.x + ox, y: a.y + oy)
            to = CGPoint(x: b.x + ox, y: b.y + oy)
        }
        let mid = CGPoint(x: (from.x + to.x) / 2, y: (from.y + to.y) / 2)
        let midLen = sqrt(mid.x * mid.x + mid.y * mid.y)
        if arcOutward, midLen > 1 {
            let bow = min(distance * 0.25, 90)
            return (from, CGPoint(x: mid.x + mid.x / midLen * bow, y: mid.y + mid.y / midLen * bow), to)
        }
        let bow = min(distance * 0.15, 60)
        return (from, CGPoint(x: mid.x - dy / distance * bow, y: mid.y + dx / distance * bow), to)
    }

    private func curvedPath(from a: CGPoint, to b: CGPoint) -> CGPath {
        let path = CGMutablePath()
        guard let (from, control, to) = controlPoint(from: a, to: b) else {
            path.move(to: a); path.addLine(to: a)
            return path
        }
        path.move(to: from)
        path.addQuadCurve(to: to, control: control)
        let dash = MeshColors.dash(type)
        return dash.isEmpty ? path : path.copy(dashingWithPhase: 0, lengths: dash)
    }

    private func sample(from a: CGPoint, to b: CGPoint, t: CGFloat) -> CGPoint {
        guard let (p0, p1, p2) = controlPoint(from: a, to: b) else { return a }
        let u = 1 - t
        return CGPoint(x: u * u * p0.x + 2 * u * t * p1.x + t * t * p2.x, y: u * u * p0.y + 2 * u * t * p1.y + t * t * p2.y)
    }

    private func makeCloudDots(from: CGPoint, to: CGPoint) {
        let count = max(0, Int(hypot(to.x - from.x, to.y - from.y) / 40) - 1)
        for _ in 0..<max(count, 3) {
            let dot = SKShapeNode(circleOfRadius: 3)
            dot.fillColor = color
            dot.strokeColor = .clear
            dot.alpha = 0.8
            addChild(dot)
            cloudDots.append(dot)
        }
    }
}

// MARK: - Background

/// Drifting, pulsing and spinning motes behind the graph (Edge Studio `FloatingSquaresLayer`),
/// in the game's purple and gold. Pauses when disabled or after 3 s idle.
@MainActor
final class MeshBackgroundLayer {
    private var motes: [SKNode] = []
    private let range: CGFloat = 700

    var isEnabled = true { didSet { if isEnabled != oldValue { applyPause() } } }
    var isFrozen = false { didSet { if isFrozen != oldValue { applyPause() } } }

    func setup(in scene: SKScene, count: Int = 160) {
        let colors: [SKColor] = [
            SKColor(Palette.muted).withAlphaComponent(0.25), SKColor(Palette.muted).withAlphaComponent(0.4),
            SKColor(red: 0.45, green: 0.35, blue: 0.65, alpha: 0.4), SKColor(red: 0.35, green: 0.28, blue: 0.55, alpha: 0.45),
            SKColor(Palette.gold).withAlphaComponent(0.3), SKColor(Palette.gold).withAlphaComponent(0.18),
        ]
        for _ in 0..<count {
            // A 4×4 pixel square (pixel-art "star"), not Edge Studio's diamond.
            let size = CGFloat([3, 4, 4, 5].randomElement()!)
            let mote = SKSpriteNode(color: colors.randomElement()!, size: CGSize(width: size, height: size))
            mote.position = CGPoint(x: .random(in: -range...range), y: .random(in: -range...range))
            mote.zPosition = -100
            switch Int.random(in: 0..<100) {
            case 0..<80: drift(mote)
            case 80..<90:
                let d = TimeInterval.random(in: 3...5) / 2
                mote.run(.repeatForever(.sequence([.group([.scale(to: 1.4, duration: d), .fadeAlpha(to: 0.5, duration: d)]),
                                                   .group([.scale(to: 1.0, duration: d), .fadeAlpha(to: 1.0, duration: d)])])))
            default:
                mote.run(.repeatForever(.rotate(byAngle: .pi * 2, duration: .random(in: 20...30))))
            }
            scene.addChild(mote)
            motes.append(mote)
        }
    }

    private func drift(_ mote: SKNode) {
        var p = CGPoint(x: mote.position.x + .random(in: -50...50), y: mote.position.y + .random(in: -40...40))
        if p.x < -range { p.x += range * 2 }
        if p.x > range { p.x -= range * 2 }
        if p.y < -range { p.y += range * 2 }
        if p.y > range { p.y -= range * 2 }
        let move = SKAction.move(to: p, duration: .random(in: 8...12))
        move.timingMode = .easeInEaseOut
        mote.run(.sequence([move, .run { [weak self, weak mote] in
            guard let self, let mote else { return }
            MainActor.assumeIsolated { self.drift(mote) }
        }]))
    }

    private func applyPause() {
        for m in motes {
            m.isHidden = !isEnabled
            m.isPaused = !isEnabled || isFrozen
        }
    }
}
