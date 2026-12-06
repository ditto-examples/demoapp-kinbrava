import Observation
import RRFormat
import SpriteKit
import SwiftUI

/// The booth's live tournament match as one SpriteKit scene (plan 2026-12-04 Task 11; it replaces the SwiftUI body of
/// `HostDuelView`, which still hands it the same values): top to bottom, the arena stage strip (its name and round, both
/// sides' names, the banner), the two sides side by side with a card per fighter (team names over them in 2v2), the last
/// three hit lines, and the watcher strip. Same words, colours and sizes as the SwiftUI booth; the shared module's hit
/// effects (`FxEngine`, fed by the host's own `TourneyMatchCore.fxHits`) fly between the cards' portraits.
///
/// - **Nodes** are built in `layout(size:)` (again when the seats, the stage, the scale or the round line change);
///   `fullRefresh` (when SwiftUI hands new values or Observation sees `fxHits` change) and the 1 s ping tick only set
///   what changed; the frame (`fxTick`) allocates nothing once warm.
/// - **Names:** `"stage"`, `"banner"`, `"fighter.<slot>"`, `"ping.<slot>"` (not for a bot), `"hitlog.<0…2>"`, `"watchers"`.
/// - The iPad hosting the booth also hosts the match: the scene draws at 30 fps while no effect moves, 60 while one does.
@MainActor
final class BoothDuelScene: SKScene {
    /// What `HostDuelView` hands the scene (its own parameters, with the ping reader split into a track and a clock).
    struct Input {
        var feed: TourneyWatchFeed
        var seats: [TourneyMatchSeat]
        var stage: ArenaStage
        var catalog: RaidCatalog?
        var line: (TourneyWatchHit) -> String
        var text: TourneyHostText
        var teamName: (Int) -> String
        var scale: CGFloat
        var height: CGFloat?
        var width: CGFloat?
        var roundTitle: String?
        var track: (String) -> PingTrack?
        var nowMs: () -> Int64
        var watchers: () -> [TourneyHostRow]
        var watchCap: Int
        var fxHits: () -> [TourneyWatchHit]
        /// Room on each side inside the view (the board's own padding, which `HostDuelView` widens the view into): the
        /// content is laid out that far in, so a pop on an edge card's portrait is never cut at the view's edge.
        var gutter: CGFloat = 0
    }

    /// What, when it changes, builds the scene again (compared on every full refresh, so no string is built for it).
    private struct Structure: Equatable {
        var seats: [TourneyMatchSeat]
        var stageID: String
        var scale: CGFloat
        var height: CGFloat?
        var width: CGFloat?
        var roundTitle: String?
        var gutter: CGFloat
        var size: CGSize
    }

    /// What the banner shows: the phase and, while counting down or live, the whole second.
    private struct BannerKey: Equatable {
        var phase: TourneyWatchPhase
        var secs: Int
        var forfeit: Bool
    }

    var input: Input { didSet { dirty.set() } }

    /// The hit lines shown (newest first).
    static let hitLines = 3
    static let chipFill = SKColor(red: 0.08, green: 0.05, blue: 0.12, alpha: 1)

    let content = SKNode()
    let fxOverlay = SKNode()
    lazy var effects = BoothDuelFx(layer: fxOverlay)
    var accessibility: DuelAccessibility?
    let dirty = DuelScene.DirtyFlag()
    private(set) var laidOutSize: CGSize = .zero

    // Built nodes.
    private var stageTitle: ArtLabel?
    private var sidesChip: (label: ArtLabel, back: SKShapeNode)?
    private var bannerLabel: ArtLabel?
    private var bannerBack: SKShapeNode?
    private var bannerCenter: CGPoint = .zero
    private var bannerMaxWidth: CGFloat = 0
    private var bannerRect: CGRect = .null
    private(set) var fighters: [BoothFighterNode] = []
    private var teamHeaders: [(team: Int, label: PixelLabel)] = []
    private var hitLabels: [PixelLabel] = []
    private var hitCard: CGRect = .zero
    private var watchLayer = SKNode()
    private var watchLabel: ArtLabel?
    private var watchChips: [BoothWatcherChipNode] = []
    private var watchTop: CGFloat = 0
    private var stageRect: CGRect = .zero

    // What the last refresh showed.
    private var builtKey: Structure?
    private var bannerKey: BannerKey?
    private(set) var bannerText: String?
    private var hitSeqs: [Int] = []
    private var lastPingTick: TimeInterval = -1

    init(input: Input) {
        self.input = input
        super.init(size: CGSize(width: 1, height: 1))
        scaleMode = .resizeFill
        anchorPoint = CGPoint(x: 0, y: 1) // (0, 0) is the top-left corner; y runs negative downwards
        backgroundColor = .clear
        addChild(content)
        fxOverlay.zPosition = 60
        addChild(fxOverlay)
        _ = effects // the pool is built once, here
        effects.onLevelChange = { [weak self] in self?.dirty.set() }
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    // MARK: Sizes

    private var s: CGFloat { input.scale }

    /// The stage strip: about a third of the height, never taller than 42 % of the width (220 at scale 1 with no height).
    static func stageHeight(_ input: Input) -> CGFloat {
        let tall = input.height.map { $0 * 0.34 } ?? 220 * input.scale
        return input.width.map { min(tall, $0 * 0.42) } ?? tall
    }

    private static func hitsHeight(_ s: CGFloat) -> CGFloat {
        2 * 8 * s + DuelType.lineHeight(13 * s, .bold) + 2 * DuelType.lineHeight(12 * s) + 2 * 3 * s
    }

    private static func sidesHeight(_ seats: [TourneyMatchSeat], _ s: CGFloat) -> CGFloat {
        let two = seats.count == 4
        let cs = two ? s : s * 1.25
        let gap = CGFloat(TourneyBoothLayout.withinTeamGap) * s
        return TourneyBoothLayout.pairs(seats).map { g in
            (two ? DuelType.lineHeight(12 * s, .heavy) + gap : 0)
                + g.seats.map { BoothFighterNode.height(scale: cs, bot: $0.bot) }.reduce(0, +) + gap * CGFloat(max(0, g.seats.count - 1))
        }.max() ?? 0
    }

    /// The height the booth needs when it is given none (`HostDuelView` with `height` nil): stage, sides, hits, strip.
    static func naturalHeight(_ input: Input) -> CGFloat {
        let s = input.scale
        return stageHeight(input) + 10 * s + sidesHeight(input.seats, s) + 10 * s + hitsHeight(s) + 10 * s
            + max(22 * s, BoothWatcherChipNode.height(scale: s) + 5 * s)
    }

    // MARK: Layout

    override func didMove(to view: SKView) {
        super.didMove(to: view)
        if accessibility?.view !== view { accessibility = DuelAccessibility(view: view) }
        dirty.set()
    }

    override func didChangeSize(_ oldSize: CGSize) {
        super.didChangeSize(oldSize)
        guard size.width > 1, size.height > 1, size != laidOutSize else { return }
        layout(size: size)
    }

    private func structureKey() -> Structure {
        let i = input
        return Structure(seats: i.seats, stageID: i.stage.id, scale: i.scale, height: i.height, width: i.width, roundTitle: i.roundTitle,
                         gutter: i.gutter, size: laidOutSize)
    }

    /// The view's pixels per point (the stage art's texture is drawn at it).
    private var pixelsPerPoint: CGFloat {
        #if canImport(UIKit)
        return view?.contentScaleFactor ?? 2
        #else
        return view?.window?.backingScaleFactor ?? 2
        #endif
    }

    /// The content's width: the view's less the gutter on both sides.
    var contentWidth: CGFloat { max(0, laidOutSize.width - 2 * input.gutter) }

    func layout(size: CGSize) {
        laidOutSize = size
        rebuild()
    }

    private func rebuild() {
        content.removeAllChildren()
        fighters = []; teamHeaders = []; hitLabels = []; watchChips = []
        stageTitle = nil; sidesChip = nil; bannerLabel = nil; bannerBack = nil; watchLabel = nil
        bannerKey = nil; bannerText = nil; bannerRect = .null; hitSeqs = []
        builtKey = structureKey()
        let size = laidOutSize
        guard size.width > 0, size.height > 0 else { return }
        let s = self.s
        let w = contentWidth
        let g = CGPoint(x: input.gutter, y: 0)
        if content.position != g { content.position = g }
        if fxOverlay.position != g { fxOverlay.position = g } // the anchors are in the content's points
        let stageH = Self.stageHeight(input)
        buildStage(width: w, height: stageH)
        var y = stageH + 10 * s
        y = buildSides(top: y, width: w) + 10 * s
        buildHits(top: y, width: w)
        y += Self.hitsHeight(s) + 10 * s
        watchTop = y
        watchLayer = SKNode()
        watchLayer.name = "watchers"
        watchLayer.position = CGPoint(x: 0, y: -y)
        content.addOrdered(watchLayer)
        let label = ArtLabel(.bold, 11 * s, DuelColors.muted)
        label.position = CGPoint(x: 0, y: -(5 * s + DuelType.lineHeight(11 * s, .bold) / 2))
        watchLayer.addOrdered(label)
        watchLabel = label
        effects.engine.units(textScale: Float(s))
        effects.anchorsChanged = true
        lastPingTick = -1
        fullRefresh()
    }

    /// The arena's art in the brown frame: its name and the round top left, the two sides top right, the banner centred.
    private func buildStage(width w: CGFloat, height h: CGFloat) {
        let s = self.s
        let stage = SKNode()
        stage.name = "stage"
        content.addOrdered(stage)
        stageRect = CGRect(x: 0, y: -h, width: w, height: h)
        let corner = 6 * s
        let shadow = DuelShape.rect(w, h, radius: corner, fill: SKColor.black.withAlphaComponent(0.9))
        shadow.position = CGPoint(x: 0, y: -2 * s)
        stage.addOrdered(shadow)
        // The art aspect-filled and cut round once into a texture (no crop node, which would render offscreen every frame).
        if let t = DuelTextures.roundedBackdrop(wing: input.stage.wing, size: CGSize(width: w, height: h), corner: corner,
                                                pixelsPerPoint: pixelsPerPoint) {
            let art = SKSpriteNode(texture: t, size: CGSize(width: w, height: h))
            art.anchorPoint = CGPoint(x: 0, y: 1)
            stage.addOrdered(art)
        } else {
            stage.addOrdered(DuelShape.rect(w, h, radius: corner, fill: SKColor(red: 0.11, green: 0.10, blue: 0.14, alpha: 1)))
        }
        stage.addOrdered(DuelShape.rect(w, h, radius: corner, stroke: SKColor(BoothStyle.frame), line: 3 * s, inset: 1.5 * s))

        // "ROMAN COLOSSEUM · ROUND 1" top left.
        let titleSize = 13 * s
        let title = ArtLabel(.bold, titleSize, DuelColors.text)
        title.fit([input.stage.name.uppercased(), input.roundTitle].compactMap { $0 }.joined(separator: DuelText.separator),
                  size: titleSize, maxWidth: max(0, w - 28 * s), minScale: 0.6, weight: .bold)
        title.position = CGPoint(x: 14 * s, y: -(11 * s + DuelType.lineHeight(titleSize, .bold) / 2))
        title.zPosition = 2
        stage.addOrdered(title)
        stageTitle = title

        // "VEX & MARA against SKYLER & BRIN" top right, on a dark chip.
        let names = TourneyBoothLayout.pairs(input.seats).map { g in
            input.seats.count == 4 ? input.teamName(g.team) : g.seats.first.map(name) ?? ""
        }
        let chipSize = 10 * s
        let chip = ArtLabel(.bold, chipSize, DuelColors.text, .right)
        let chipText = names.map { $0.uppercased() }.joined(separator: " \(input.text.against) ")
        chip.fit(chipText, size: chipSize, maxWidth: max(0, w - 24 * s - 14 * s), minScale: 0.7, weight: .bold)
        let textW = DuelType.width(chip.text ?? "", chip.main.fontSize, .bold)
        let lh = DuelType.lineHeight(chipSize, .bold)
        let chipW = textW + 14 * s, chipH = lh + 6 * s
        let back = DuelShape.rect(chipW, chipH, radius: 4 * s, fill: Self.chipFill.withAlphaComponent(0.7))
        back.position = CGPoint(x: w - 12 * s - chipW, y: -9 * s)
        back.zPosition = 2
        stage.addOrdered(back)
        chip.position = CGPoint(x: w - 12 * s - 7 * s, y: -(9 * s + chipH / 2))
        chip.zPosition = 3
        stage.addOrdered(chip)
        sidesChip = (chip, back)

        // The banner, centred under the 18 pt top padding.
        let bannerBack = SKShapeNode()
        bannerBack.fillColor = Self.chipFill.withAlphaComponent(0.6)
        bannerBack.strokeColor = .clear
        bannerBack.zPosition = 4
        bannerBack.isHidden = true
        stage.addOrdered(bannerBack)
        let banner = ArtLabel(.heavy, 28 * s, DuelColors.gold, .center, name: "banner")
        banner.zPosition = 5
        stage.addOrdered(banner)
        bannerCenter = CGPoint(x: w / 2, y: -(18 * s + (h - 18 * s) / 2))
        bannerMaxWidth = max(0, w - 32 * s - 28 * s)
        banner.position = bannerCenter
        self.bannerBack = bannerBack
        bannerLabel = banner
    }

    /// The two sides side by side; returns the bottom of the taller.
    private func buildSides(top: CGFloat, width w: CGFloat) -> CGFloat {
        let s = self.s
        let seats = input.seats
        let groups = TourneyBoothLayout.pairs(seats)
        let two = seats.count == 4
        let cs = two ? s : s * 1.25
        let between = CGFloat(TourneyBoothLayout.betweenTeamsGap) * s
        let within = CGFloat(TourneyBoothLayout.withinTeamGap) * s
        let n = CGFloat(max(1, groups.count))
        let groupW = (w - between * (n - 1)) / n
        var bottom = top
        for (gi, group) in groups.enumerated() {
            let x = CGFloat(gi) * (groupW + between)
            var y = top
            if two {
                let size = 12 * s
                let header = DuelType.label(.heavy, size, DuelColors.gold.withAlphaComponent(0.85))
                header.text = BoothType.truncated(input.teamName(group.team), size, .heavy, maxWidth: groupW)
                header.position = CGPoint(x: x, y: -(y + DuelType.lineHeight(size, .heavy) / 2))
                content.addOrdered(header)
                teamHeaders.append((group.team, header))
                y += DuelType.lineHeight(size, .heavy) + within
            }
            for (i, seat) in group.seats.enumerated() {
                if i > 0 { y += within }
                let card = BoothFighterNode(seat: seat, name: name(seat), className: className(seat), width: groupW, scale: cs)
                card.name = "fighter.\(seat.slot)"
                card.basePosition = CGPoint(x: x, y: -y)
                card.position = card.basePosition
                content.addOrdered(card)
                fighters.append(card)
                y += card.height
            }
            bottom = max(bottom, y)
        }
        return bottom
    }

    /// The last 3 hits, newest first and brightest, on the quiet card; always 3 rows tall.
    private func buildHits(top: CGFloat, width w: CGFloat) {
        let s = self.s
        let h = Self.hitsHeight(s)
        let card = BoothPanelNode(size: CGSize(width: w, height: h), style: .quiet, scale: s)
        card.position = CGPoint(x: 0, y: -top)
        card.name = "hitlogCard"
        content.addOrdered(card)
        hitCard = CGRect(x: 0, y: -top - h, width: w, height: h)
        var y = top + 8 * s
        for i in 0..<Self.hitLines {
            let size: CGFloat = (i == 0 ? 13 : 12) * s
            let weight: Font.Weight = i == 0 ? .bold : .regular
            let l = DuelType.label(weight, size, i == 0 ? DuelColors.text : DuelColors.muted)
            l.name = "hitlog.\(i)"
            let lh = DuelType.lineHeight(size, weight)
            l.position = CGPoint(x: 8 * s, y: -(y + lh / 2))
            l.zPosition = 1
            content.addOrdered(l)
            hitLabels.append(l)
            y += lh + 3 * s
        }
    }

    // MARK: Refresh

    override func update(_ currentTime: TimeInterval) {
        let dt = effects.lastUpdate.map { currentTime - $0 } ?? 0
        effects.lastUpdate = currentTime
        refresh(dt: max(0, dt))
    }

    /// Every frame: the full refresh when something it reads changed (`dirty`: SwiftUI's new values, Observation on
    /// `fxHits`), the ping tick once a second, then the effects. A frame with no change builds no string.
    func refresh(dt: TimeInterval = 0) {
        guard laidOutSize.width > 0 else { return }
        if dirty.take() {
            if let gen = dirty.beginObserving() {
                withObservationTracking { fullRefresh() } onChange: { [dirty] in dirty.changed(gen) }
            } else {
                fullRefresh()
            }
        }
        let now = Date.timeIntervalSinceReferenceDate
        if lastPingTick < 0 || now - lastPingTick >= 1 {
            lastPingTick = now
            pingTick()
        }
        fxTick(dt)
    }

    private func fullRefresh() {
        guard laidOutSize.width > 0 else { return }
        if builtKey != structureKey() {
            rebuild()
            return
        }
        let feed = input.feed
        var spokenChanged = false
        for card in fighters {
            let hero = feed.heroes[card.seat.slot], res = result(card.seat.team)
            if card.hero != hero || card.result != res { spokenChanged = true }
            card.set(hero: hero)
            card.set(result: res)
        }
        for (team, label) in teamHeaders {
            let c = result(team) == .won ? DuelColors.gold : DuelColors.gold.withAlphaComponent(0.85)
            if label.fontColor != c { label.fontColor = c }
        }
        let banner = bannerKey, hits = hitSeqs
        refreshBanner(feed)
        refreshHits(feed)
        fxRefresh()
        // VoiceOver's items are built only when something they say changed (the feed comes about 20 times a second).
        if spokenChanged || banner != bannerKey || hits != hitSeqs || accessibility?.elements.isEmpty == true {
            accessibility?.apply(accessibilityItems(), scene: self)
        }
    }

    /// The countdown, the clock, the winner or the replay line; its words are built only when they change.
    private func refreshBanner(_ feed: TourneyWatchFeed) {
        guard let label = bannerLabel, let back = bannerBack else { return }
        let secs = Int((max(0, feed.msLeft) + 999) / 1000)
        let ticking = feed.phase == .countdown || feed.phase == .live
        let key = BannerKey(phase: feed.phase, secs: ticking ? secs : 0, forfeit: feed.forfeit)
        guard key != bannerKey else { return }
        bannerKey = key
        let x = input.text
        let s = self.s
        var line: String?, size: CGFloat = 28 * s, color = DuelColors.gold
        switch feed.phase {
        case .countdown:
            line = x.startingIn.replacingOccurrences(of: "{n}", with: "\(max(1, secs))")
        case .live:
            line = DuelText.clock(secs); size = 40 * s; color = DuelColors.text
        case .finished(let winner):
            if input.seats.count == 4 {
                line = (feed.forfeit ? x.teamWinsByForfeit : x.teamWins).replacingOccurrences(of: "{team}", with: input.teamName(winner))
                size = 26 * s
            } else {
                let seat = input.seats.first { $0.team == winner }
                line = (feed.forfeit ? x.winsByForfeit : x.boothWins).replacingOccurrences(of: "{name}", with: seat.map(name) ?? "")
            }
        case .replay:
            line = x.replayLine; size = 18 * s; color = DuelColors.text
        case .called, .waiting:
            line = nil
        }
        bannerText = line
        guard let line else {
            label.isHidden = true
            back.isHidden = true
            return
        }
        label.isHidden = false
        label.main.fontColor = color
        label.fit(line, size: size, maxWidth: bannerMaxWidth, minScale: 0.5, weight: .heavy)
        let w = DuelType.width(line, label.main.fontSize, .heavy) + 28 * s
        let h = DuelType.lineHeight(label.main.fontSize, .heavy) + 8 * s
        let rect = CGRect(x: bannerCenter.x - w / 2, y: bannerCenter.y - h / 2, width: w, height: h)
        if rect != bannerRect {
            bannerRect = rect
            back.path = CGPath(roundedRect: rect, cornerWidth: 6 * s, cornerHeight: 6 * s, transform: nil)
        }
        back.isHidden = false
    }

    /// The hit lines, built only when the newest three changed.
    private func refreshHits(_ feed: TourneyWatchFeed) {
        let shown = Array(feed.hits.prefix(Self.hitLines))
        let seqs = shown.map(\.seq)
        guard seqs != hitSeqs else { return }
        hitSeqs = seqs
        let s = self.s
        for (i, l) in hitLabels.enumerated() {
            let text = i < shown.count ? input.line(shown[i]) : ""
            DuelType.fit(l, text, size: (i == 0 ? 13 : 12) * s, maxWidth: contentWidth - 16 * s, minScale: 0.6,
                         weight: i == 0 ? .bold : .regular)
        }
    }

    /// Once a second (today's 1 s tick): the ping readings and graphs, and who is watching.
    func pingTick() {
        var spoken = false
        let now = input.nowMs()
        let x = input.text
        for card in fighters {
            let track = card.seat.bot ? nil : input.track(card.seat.playerId)
            let (reading, color) = PingReading.of(bot: card.seat.bot, latest: track?.latest(nowMs: now), state: nil, text: x)
            if card.set(reading: reading, color: BoothColorCache.of(color)) { spoken = true }
            card.graph?.set(bins: track?.bins(nowMs: now) ?? PingGraph.empty)
        }
        if refreshWatchers(now: now) { spoken = true }
        // VoiceOver's items only when a reading or a watcher changed.
        if spoken { accessibility?.apply(accessibilityItems(), scene: self) }
    }

    /// Returns whether anything the watchers say changed.
    @discardableResult
    private func refreshWatchers(now: Int64) -> Bool {
        guard let label = watchLabel else { return false }
        var changed = false
        let s = self.s
        let rows = input.watchers()
        let line = input.text.watchingStrip.replacingOccurrences(of: "{n}", with: "\(rows.count)")
            .replacingOccurrences(of: "{cap}", with: "\(input.watchCap)")
        if label.text != line { label.text = line; changed = true }
        if rows != watchChips.map(\.row) {
            changed = true
            for c in watchChips { c.removeFromParent() }
            watchChips = rows.map { BoothWatcherChipNode(row: $0, scale: s) }
            for c in watchChips { watchLayer.addOrdered(c) }
        }
        for c in watchChips {
            let track = input.track(c.row.id)
            let (reading, color) = PingReading.of(bot: false, latest: track?.latest(nowMs: now), state: nil, text: input.text)
            if c.set(reading: reading, color: BoothColorCache.of(color)) { changed = true }
            c.graph.set(bins: track?.bins(nowMs: now) ?? PingGraph.empty)
        }
        // The chips after the line, wrapping onto the next row when they don't fit (`FlowRow`).
        let x0 = DuelType.width(line, 11 * s, .bold) + 8 * s
        let width = contentWidth
        var x = x0, y: CGFloat = 0
        let rowH = BoothWatcherChipNode.height(scale: s)
        for c in watchChips {
            if x > x0, x + c.width > width { x = x0; y += rowH + 6 * s }
            let p = CGPoint(x: x, y: -y)
            if c.position != p { c.position = p }
            x += c.width + 6 * s
        }
        return changed
    }

    // MARK: Names

    func className(_ seat: TourneyMatchSeat) -> String {
        PlayerLabel.classTitle(classID: seat.heroClass, catalogName: input.catalog?.heroClass(seat.heroClass)?.name)
    }

    func name(_ seat: TourneyMatchSeat) -> String { PlayerLabel.name(name: seat.name, classTitle: className(seat)) }

    /// A seat's card by its team: gold for the winning side, dimmed for the other.
    private func result(_ team: Int) -> BoothFighterNode.Result {
        guard case .finished(let winner) = input.feed.phase else { return .none }
        return winner == team ? .won : .lost
    }

    // MARK: VoiceOver

    /// A fighter card as one element, at its unshaken place in scene points (the content sits `gutter` in).
    private func fighterItem(_ card: BoothFighterNode) -> DuelAXItem {
        let o = content.position
        return DuelAXItem(id: "fighter.\(card.seat.slot)", label: card.spoken,
                          frame: CGRect(x: o.x + card.basePosition.x, y: o.y + card.basePosition.y - card.height, width: card.width,
                                        height: card.height))
    }

    /// The booth's elements, top to bottom, with stable ids: the stage's words, the banner (updates frequently), each
    /// fighter card as one element (SwiftUI's combined label), the team names, the hit lines and the watchers.
    func accessibilityItems() -> [DuelAXItem] {
        var items: [DuelAXItem] = []
        func frame(_ node: SKNode) -> CGRect {
            let f = node.calculateAccumulatedFrame()
            guard let parent = node.parent, parent !== self else { return f }
            let a = parent.convert(CGPoint(x: f.minX, y: f.minY), to: self), b = parent.convert(CGPoint(x: f.maxX, y: f.maxY), to: self)
            return CGRect(x: min(a.x, b.x), y: min(a.y, b.y), width: abs(b.x - a.x), height: abs(b.y - a.y))
        }
        if let title = stageTitle, let text = title.text, !text.isEmpty {
            items.append(DuelAXItem(id: "stage.title", label: text, frame: frame(title)))
        }
        if let chip = sidesChip, let text = chip.label.text, !text.isEmpty {
            items.append(DuelAXItem(id: "stage.sides", label: text, frame: frame(chip.back)))
        }
        if let banner = bannerLabel, let text = bannerText, !banner.isHidden {
            items.append(DuelAXItem(id: "banner", label: text, frame: frame(bannerBack ?? banner), traits: .updatesFrequently))
        }
        for (team, label) in teamHeaders {
            if let text = label.text, !text.isEmpty {
                items.append(DuelAXItem(id: "team.\(team)", label: text, frame: frame(label), traits: .header))
            }
            for card in fighters where card.seat.team == team { items.append(fighterItem(card)) }
        }
        if teamHeaders.isEmpty {
            for card in fighters { items.append(fighterItem(card)) }
        }
        for (i, l) in hitLabels.enumerated() {
            guard let text = l.text, !text.isEmpty else { continue }
            items.append(DuelAXItem(id: "hitlog.\(i)", label: text, frame: frame(l)))
        }
        if let label = watchLabel, let text = label.text, !text.isEmpty {
            items.append(DuelAXItem(id: "watchers", label: text, frame: frame(label)))
        }
        for c in watchChips {
            items.append(DuelAXItem(id: "watcher.\(c.row.id)", label: c.spoken, frame: frame(c)))
        }
        return items
    }
}

/// SpriteKit colours for the few SwiftUI colours the ping readings use, made once each.
@MainActor
enum BoothColorCache {
    private static var cache: [Color: SKColor] = [:]
    static func of(_ c: Color) -> SKColor {
        if let k = cache[c] { return k }
        let k = SKColor(c)
        cache[c] = k
        return k
    }
}
