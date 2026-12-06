import SwiftUI

// The tournament booth's pixel-art pieces (plan 2026-12-04 Task 6; spec section 3, "The screens"): the backdrops, the
// framed cards, the 60 s ping graph and the rows, chips and tiles built on it. The registration screen (layout B,
// `BoothRegistrationView`) and the live match (`HostDuelView`) use them; the bracket and champion screens (Task 7) will
// too. Presentation only: every word comes from the shared `HostText` (`TourneyHostText`) or the board, the ping steps
// from `PingBand` (RRFormat) through `PingColor`, the samples from `BoothPing`.

/// The booth's look: the approved mockups' brown frame and purple panels; gold, text and muted are `Palette`'s.
enum BoothStyle {
    /// #8a5a2b, the tile frame.
    static let frame = Color(red: 0.541, green: 0.353, blue: 0.169)
    /// #2b1d12, the line just inside the frame.
    static let frameInner = Color(red: 0.169, green: 0.114, blue: 0.071)
    /// #4d4466, a bots-only tile's and the hit log's frame.
    static let quietFrame = Color(red: 0.302, green: 0.267, blue: 0.400)
    /// rgba(30,20,40) and rgba(40,28,56), the panels.
    static let panel = Color(red: 0.118, green: 0.078, blue: 0.157)
    static let panelTop = Color(red: 0.157, green: 0.110, blue: 0.220)
    /// #120d1c / #2e2540, the graph's well.
    static let graphBack = Color(red: 0.071, green: 0.051, blue: 0.110)
    static let graphEdge = Color(red: 0.180, green: 0.145, blue: 0.251)
    /// #1a1328 / #3a2f52, a watcher chip.
    static let chipBack = Color(red: 0.102, green: 0.075, blue: 0.157)
    static let chipEdge = Color(red: 0.227, green: 0.184, blue: 0.322)

    /// The booth's scale: 1 for a 700 × 620 point view, never under 0.8 or over 1.8 (as `HostTournamentBoardView`).
    static func scale(_ size: CGSize) -> CGFloat {
        min(1.8, max(0.8, min(size.width / 700, size.height / 620)))
    }

    /// "28 ms": a round trip in Foundation's unit words (no literal of ours).
    static func ms(_ value: Int) -> String {
        Measurement(value: Double(value), unit: UnitDuration.milliseconds)
            .formatted(.measurement(width: .abbreviated, usage: .asProvided))
    }
}

/// A booth backdrop (`booth_<art>.png`: `hall`, `bracket`, `champion`), filling the view with hard pixels, under the
/// mockup's dark wash (lighter at the top) so the cards and text read on it. The plain background while the art is missing.
struct BoothBackdrop: View {
    let art: String

    var body: some View {
        Palette.background
            .overlay {
                if let cg = BackgroundArt.cgImage(booth: art) {
                    Image(decorative: cg, scale: 1).resizable().interpolation(.none).scaledToFill()
                }
            }
            .overlay {
                LinearGradient(colors: [Color(red: 0.06, green: 0.04, blue: 0.10).opacity(0.3),
                                        Color(red: 0.06, green: 0.04, blue: 0.10).opacity(0.85)],
                               startPoint: .top, endPoint: .bottom)
            }
            .clipped()
            .ignoresSafeArea()
            .accessibilityHidden(true)
    }
}

/// The booth's card. `.framed`: the game's `message_frame` (art/ui) over a purple panel, for the big cards (the join
/// steps, a fighter, the hit log, the staff panel). `.tile`: the mockup's thin brown frame, for the small tiles;
/// `.quiet` the same in muted purple (a bots-only tile). `highlight` rings it (gold for a winner).
struct BoothCard<Content: View>: View {
    enum Style { case framed, tile, quiet }

    var style: Style
    var highlight: Color?
    var scale: CGFloat
    var padding: CGFloat?
    let content: Content

    init(style: Style = .framed, highlight: Color? = nil, scale: CGFloat = 1, padding: CGFloat? = nil,
         @ViewBuilder content: () -> Content) {
        self.style = style; self.highlight = highlight; self.scale = scale; self.padding = padding
        self.content = content()
    }

    var body: some View {
        let s = scale
        let corner = (style == .framed ? 6 : 5) * s
        let inset = padding ?? (style == .framed ? 13 : 7) * s
        content
            .padding(.horizontal, inset * (style == .framed ? 1.15 : 1))
            .padding(.vertical, inset)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background {
                switch style {
                case .framed:
                    ZStack {
                        LinearGradient(colors: [BoothStyle.panelTop.opacity(0.95), BoothStyle.panel.opacity(0.95)],
                                       startPoint: .top, endPoint: .bottom)
                            .clipShape(RoundedRectangle(cornerRadius: corner))
                        FramePanel("message_frame", pixelScale: 0.2 * s)
                    }
                case .tile, .quiet:
                    RoundedRectangle(cornerRadius: corner).fill(BoothStyle.panel.opacity(0.9))
                        .overlay(RoundedRectangle(cornerRadius: corner).inset(by: 2 * s)
                            .strokeBorder(BoothStyle.frameInner, lineWidth: 1.5 * s))
                        .overlay(RoundedRectangle(cornerRadius: corner)
                            .strokeBorder(style == .tile ? BoothStyle.frame : BoothStyle.quietFrame, lineWidth: 2 * s))
                }
            }
            .overlay {
                if let highlight { RoundedRectangle(cornerRadius: corner).strokeBorder(highlight, lineWidth: 3 * s) }
            }
            .compositingGroup()
            .shadow(color: .black.opacity(0.9), radius: 0, x: 0, y: 2 * s)
    }
}

/// The 60 s ping graph (`PingTrack.bins`, oldest first): a line through the one-second readings, each stretch in its
/// step's colour (`PingColor`), broken where no sample came (a gap); a lone reading is a dot. The dashed line marks
/// `PingBand.fairBelowMs` (150 ms); readings above `topMs` draw at the top.
struct PingGraph: View {
    let bins: [Int?]
    var dashed = true
    var lineWidth: CGFloat = 1.5

    /// The graph's top: the 150 ms line sits a quarter of the way down, as in the mockup.
    static let topMs = 200

    var body: some View {
        Canvas { ctx, size in
            let pad = max(1.5, lineWidth)
            let h = size.height - 2 * pad
            let y = { (ms: Int) -> CGFloat in pad + (1 - CGFloat(min(max(ms, 0), Self.topMs)) / CGFloat(Self.topMs)) * h }
            if dashed {
                var line = Path()
                line.move(to: CGPoint(x: 0, y: y(PingBand.fairBelowMs)))
                line.addLine(to: CGPoint(x: size.width, y: y(PingBand.fairBelowMs)))
                ctx.stroke(line, with: .color(PingColor.of(PingBand.fairBelowMs).opacity(0.8)),
                           style: StrokeStyle(lineWidth: 0.75, dash: [3, 3]))
            }
            let n = bins.count
            guard n > 1 else { return }
            let dx = size.width / CGFloat(n - 1)
            for i in 0..<n {
                guard let v = bins[i] else { continue }
                let p = CGPoint(x: CGFloat(i) * dx, y: y(v))
                if i + 1 < n, let w = bins[i + 1] {
                    var seg = Path()
                    seg.move(to: p)
                    seg.addLine(to: CGPoint(x: CGFloat(i + 1) * dx, y: y(w)))
                    ctx.stroke(seg, with: .color(PingColor.of(max(v, w))),
                               style: StrokeStyle(lineWidth: lineWidth, lineCap: .round, lineJoin: .round))
                } else if i == 0 || bins[i - 1] == nil {
                    let r = lineWidth
                    ctx.fill(Path(ellipseIn: CGRect(x: p.x - r, y: p.y - r, width: 2 * r, height: 2 * r)),
                             with: .color(PingColor.of(v)))
                }
            }
        }
        .background(BoothStyle.graphBack, in: RoundedRectangle(cornerRadius: 3))
        .overlay(RoundedRectangle(cornerRadius: 3).strokeBorder(BoothStyle.graphEdge, lineWidth: 1))
        .accessibilityHidden(true)
    }

    /// 60 empty bins: a graph with no readings (a phone never linked).
    static let empty = [Int?](repeating: nil, count: PingTrack.windowSeconds)
}

/// What a ping row says on its right: the last round trip in its step's colour; "BOT" for a test bot (no graph); with no
/// fresh reading, the link's word (`pingBluetooth`, `pingBusy`, `pingNotLinked`), or nothing while linked and waiting
/// for the first sample.
enum PingReading {
    static func of(bot: Bool, latest: Int?, state: TourneyMatchCore.LinkState?, text: TourneyHostText) -> (String, Color) {
        if bot { return (text.pingBot, Palette.muted) }
        if let latest { return (BoothStyle.ms(latest), PingColor.of(latest)) }
        switch state {
        case .bluetooth: return (text.pingBluetooth, Palette.muted)
        case .busy: return (text.pingBusy, Palette.muted)
        case .linked: return ("", Palette.muted)
        case .notLinked, nil: return (text.pingNotLinked, Palette.muted)
        }
    }
}

/// One person with their ping: portrait, hero name and class, the reading on the right and the 60 s graph under them
/// (none for a bot). `state` nil: a fighter or watcher (always pinged), so only the reading counts.
struct PingRow: View {
    let name: String
    let className: String
    let portrait: Int
    let state: TourneyMatchCore.LinkState?
    let track: PingTrack?
    var bot = false
    let nowMs: Int64
    let text: TourneyHostText
    var scale: CGFloat = 1

    var body: some View {
        let s = scale
        let (reading, color) = PingReading.of(bot: bot, latest: track?.latest(nowMs: nowMs), state: state, text: text)
        HStack(alignment: .center, spacing: 7 * s) {
            PortraitBadge(id: portrait > 0 ? portrait : 1, size: 30 * s)
            VStack(alignment: .leading, spacing: 3 * s) {
                HStack(alignment: .firstTextBaseline, spacing: 4 * s) {
                    (Text(name).font(.px(size: 12 * s, .bold)).foregroundColor(Palette.text)
                     + Text(verbatim: " · \(className)").font(.px(size: 11 * s)).foregroundColor(Palette.muted))
                        .lineLimit(1).truncationMode(.tail)
                    Spacer(minLength: 4 * s)
                    Text(reading).font(.px(size: 11 * s, .bold)).foregroundStyle(color)
                        .lineLimit(1).minimumScaleFactor(0.7).layoutPriority(1)
                }
                if !bot {
                    PingGraph(bins: track?.bins(nowMs: nowMs) ?? PingGraph.empty, lineWidth: 1.2 * s)
                        .frame(height: 15 * s)
                }
            }
        }
        .accessibilityElement(children: .combine)
    }
}

/// A watcher on the live match's strip: portrait, name, ping and a small graph.
struct WatcherChip: View {
    let name: String
    let portrait: Int
    let track: PingTrack?
    let nowMs: Int64
    let text: TourneyHostText
    var scale: CGFloat = 1

    var body: some View {
        let s = scale
        let (reading, color) = PingReading.of(bot: false, latest: track?.latest(nowMs: nowMs), state: nil, text: text)
        HStack(spacing: 5 * s) {
            PortraitBadge(id: portrait > 0 ? portrait : 1, size: 18 * s)
            Text(name).font(.px(size: 11 * s, .bold)).foregroundStyle(Palette.text).lineLimit(1)
            Text(reading).font(.px(size: 10 * s, .bold)).foregroundStyle(color).lineLimit(1)
            PingGraph(bins: track?.bins(nowMs: nowMs) ?? PingGraph.empty, dashed: false, lineWidth: 1 * s)
                .frame(width: 44 * s, height: 13 * s)
        }
        .padding(.horizontal, 6 * s).padding(.vertical, 3 * s)
        .background(BoothStyle.chipBack, in: RoundedRectangle(cornerRadius: 4 * s))
        .overlay(RoundedRectangle(cornerRadius: 4 * s).strokeBorder(BoothStyle.chipEdge, lineWidth: 1))
        .fixedSize()
        .accessibilityElement(children: .combine)
    }
}

/// One tile of the registration grid (layout B): in 2v2 a team (its name over both people) or one person still without a
/// counted team (`waitingForPartner`); in 1v1 one person and no header. A tile of bots only has the muted frame, a tile on
/// the waiting list (over the limit) is faded.
struct BoothTeamTile: View {
    let header: String?
    let rows: [TourneyHostRow]
    let ping: BoothPing?
    let nowMs: Int64
    let text: TourneyHostText
    var scale: CGFloat = 1

    var body: some View {
        let s = scale
        let bots = !rows.isEmpty && rows.allSatisfy(\.bot)
        BoothCard(style: bots ? .quiet : .tile, scale: s) {
            VStack(alignment: .leading, spacing: 6 * s) {
                if let header {
                    Text(header.uppercased()).font(.px(size: 11 * s, .bold)).foregroundStyle(Palette.gold)
                        .lineLimit(1).minimumScaleFactor(0.7)
                        .accessibilityAddTraits(.isHeader)
                }
                ForEach(rows) { row in
                    PingRow(name: row.name, className: row.className, portrait: row.portraitID,
                            state: row.bot ? nil : ping?.state(player: row.id), track: row.bot ? nil : ping?.track(player: row.id),
                            bot: row.bot, nowMs: nowMs, text: text, scale: s)
                }
            }
        }
        .opacity(rows.contains(where: \.overLimit) ? 0.6 : 1)
    }
}

/// How the registration rows become tiles: in 2v2 the members of one counted team (`teamID`) share a tile headed by the
/// team's name, in the board's order (the first member's place); everyone else has a tile of their own headed
/// `waitingForPartner`. In 1v1 each person is a tile with no header.
enum BoothTiles {
    struct Tile: Identifiable, Equatable {
        let id: String
        let header: String?
        let rows: [TourneyHostRow]
    }

    static func of(_ rows: [TourneyHostRow], twoVTwo: Bool, waitingForPartner: String) -> [Tile] {
        guard twoVTwo else { return rows.map { Tile(id: $0.id, header: nil, rows: [$0]) } }
        var tiles: [Tile] = []
        var placed: [String: Int] = [:]
        for row in rows {
            if row.teamID.isEmpty {
                tiles.append(Tile(id: row.id, header: waitingForPartner, rows: [row]))
            } else if let i = placed[row.teamID] {
                tiles[i] = Tile(id: tiles[i].id, header: tiles[i].header, rows: tiles[i].rows + [row])
            } else {
                placed[row.teamID] = tiles.count
                tiles.append(Tile(id: "team:" + row.teamID, header: row.teamName, rows: [row]))
            }
        }
        return tiles
    }
}

/// The booth's registration screen, layout B (owner): the title along the top; on the left (about 27 % wide) a framed
/// card with the numbered join steps and the count; on the right a two-column grid of tiles (`BoothTiles`) with a ping
/// row per person; the ping legend along the bottom; all over the `booth_hall` backdrop. The tiles redraw their graphs
/// once a second.
struct BoothRegistrationView: View {
    let board: TourneyHostBoard
    let text: TourneyHostText
    let ping: BoothPing?

    var body: some View {
        GeometryReader { geo in
            let s = BoothStyle.scale(geo.size)
            let padH = 26 * s, gap = 16 * s
            let side = max(150 * s, (geo.size.width - 2 * padH - gap) * 0.27)
            VStack(alignment: .leading, spacing: 14 * s) {
                Text(board.title).font(.px(size: 22 * s, .heavy)).foregroundStyle(Palette.gold)
                    .onArtText()
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                HStack(alignment: .top, spacing: gap) {
                    steps(s).frame(width: side)
                    tiles(s)
                }
                .frame(maxHeight: .infinity, alignment: .top)
                legend(s)
            }
            .padding(.horizontal, padH).padding(.vertical, 22 * s)
            .frame(width: geo.size.width, height: geo.size.height, alignment: .topLeading)
        }
        .background { BoothBackdrop(art: "hall") }
    }

    private func steps(_ s: CGFloat) -> some View {
        BoothCard(scale: s, padding: 16 * s) {
            VStack(alignment: .leading, spacing: 14 * s) {
                ForEach(Array(board.steps.enumerated()), id: \.offset) { i, step in
                    HStack(alignment: .top, spacing: 8 * s) {
                        Text(verbatim: "\(i + 1)").font(.px(size: 13 * s, .heavy)).foregroundStyle(Palette.background)
                            .frame(width: 22 * s, height: 22 * s)
                            .background(Palette.gold, in: Circle())
                        Text(step).font(.px(size: 14 * s, .bold)).foregroundStyle(Palette.text)
                            .fixedSize(horizontal: false, vertical: true)
                            .padding(.top, 2 * s)
                    }
                    .accessibilityElement(children: .combine) // "1, Open Rune Raid on your phone"
                }
                Text(board.countLine).font(.px(size: 14 * s, .heavy)).foregroundStyle(Palette.gold)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 4 * s)
                if let teams = board.teamsLine, !teams.isEmpty {
                    Text(teams).font(.px(size: 12 * s, .bold)).foregroundStyle(Palette.text)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
    }

    private func tiles(_ s: CGFloat) -> some View {
        let list = BoothTiles.of(board.rows, twoVTwo: board.teamsLine != nil, waitingForPartner: text.waitingForPartner)
        return ScrollView {
            // The graphs move once a second (BoothPing's tracks are not observed per sample).
            TimelineView(.periodic(from: .now, by: 1)) { _ in
                let now = ping?.nowMs ?? 0
                LazyVGrid(columns: [GridItem(.flexible(), spacing: 10 * s, alignment: .top),
                                    GridItem(.flexible(), spacing: 10 * s, alignment: .top)],
                          alignment: .leading, spacing: 10 * s) {
                    ForEach(list) { tile in
                        BoothTeamTile(header: tile.header, rows: tile.rows, ping: ping, nowMs: now, text: text, scale: s)
                    }
                }
                .padding(.bottom, 4 * s)
            }
        }
        .scrollBounceBehavior(.basedOnSize)
        .scrollIndicators(.hidden)
    }

    /// `pingLegend`, then the three steps as coloured squares with their bounds and the dashed line at 150 ms (numbers
    /// and symbols only: the words are the shared legend's).
    private func legend(_ s: CGFloat) -> some View {
        let size = 11 * s
        let good = PingBand.goodBelowMs, fair = PingBand.fairBelowMs
        return HStack(spacing: 12 * s) {
            Text(text.pingLegend).foregroundStyle(Palette.muted)
            swatch(PingColor.of(good - 1), "< \(BoothStyle.ms(good))", s)
            swatch(PingColor.of(fair - 1), "< \(BoothStyle.ms(fair))", s)
            swatch(PingColor.of(fair), "≥ \(BoothStyle.ms(fair))", s)
            HStack(spacing: 4 * s) {
                Path { p in p.move(to: CGPoint(x: 0, y: 4 * s)); p.addLine(to: CGPoint(x: 16 * s, y: 4 * s)) }
                    .stroke(PingColor.of(fair), style: StrokeStyle(lineWidth: 1, dash: [3, 3]))
                    .frame(width: 16 * s, height: 8 * s)
                Text(BoothStyle.ms(fair)).foregroundStyle(Palette.muted)
            }
        }
        .font(.px(size: size, .bold))
        .lineLimit(1).minimumScaleFactor(0.6)
        .onArtText()
    }

    private func swatch(_ color: Color, _ label: String, _ s: CGFloat) -> some View {
        HStack(spacing: 4 * s) {
            Rectangle().fill(color).frame(width: 8 * s, height: 8 * s)
            Text(verbatim: label).foregroundStyle(color)
        }
    }
}
