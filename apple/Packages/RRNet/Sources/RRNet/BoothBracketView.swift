import SwiftUI

// The booth's sports-style bracket (plan 2026-12-04 Task 7; spec section 3, "The bracket"; owner-approved mockup
// `bracket-v2.html`): a column per round under the shared round title, each match a framed card with both sides'
// portraits and names (both team members' portraits in 2v2), and right-angled lines from each match to the one its
// winner plays next, gold once that winner is known. The live match has a gold border and the shared LIVE tag (UP while
// called); a played match's winner is gold with WIN (shared `HostText.bracketWin`), the loser faded. Geometry from the
// pure `BracketLayout` (RRFormat); words from the shared `Ladder.host` (`TourneyHostLadder`); portraits by each side's
// player ids (`LadderMatch.sideA` / `sideB`) looked up in the frozen bracket's rows (`TourneyHostRow.id`). Up to 16
// entrants it fits the space it is given; above that the cards shrink to `BracketLayout.minScale` and the bracket scrolls
// (sideways and down, the round titles pinned on top), with the live (or called) match scrolled into view.

/// Each side's people, by the player ids the shared ladder gives (`TourneyLadderMatch.sideA` / `sideB`), looked up in
/// the frozen bracket's rows (`TourneyHostRow.id`). nil for a side not known yet ("Winner of …"), or when an id has no row
/// (then no portraits rather than wrong ones).
struct BracketPeople {
    let rows: [String: TourneyHostRow]

    init(rows: [TourneyHostRow]) {
        self.rows = Dictionary(rows.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
    }

    func members(_ ids: [String]) -> [TourneyHostRow]? {
        guard !ids.isEmpty else { return nil }
        let found = ids.compactMap { rows[$0] }
        return found.count == ids.count ? found : nil
    }

    /// The champions: the final's winning side; nil until the final has a winner.
    func champions(_ ladder: TourneyHostLadder) -> [TourneyHostRow]? {
        guard let final = ladder.rounds.last?.matches.last, let w = final.winner else { return nil }
        return members(w == .a ? final.sideA : final.sideB)
    }
}

/// The bracket itself: round titles, cards and lines, filling the space it is given (scrolling above 16 entrants). A
/// correctable match (`correctable`, shared `Match.correctable` through `TournamentHost.correctionSheet`) is a button
/// that opens the CHANGE RESULT sheet (`onCorrect`), outlined with a dashed gold line.
struct BoothBracketView: View {
    let ladder: TourneyHostLadder
    let rows: [TourneyHostRow]
    let text: TourneyHostText
    /// The booth's scale (`BoothStyle.scale`); the cards never grow past it.
    let scale: CGFloat
    var correctable: ((String) -> Bool)? = nil
    var onCorrect: ((String) -> Void)? = nil

    /// The card and gaps at scale 1 (the mockup's 220 × 72 card).
    static let card = CGSize(width: 220, height: 72)
    static let columnGap: CGFloat = 56
    static let rowGap: CGFloat = 18
    static let titleHeight: CGFloat = 24

    /// Inside another vertical scroll view (under a match result): the space to fit, and the bracket scrolls sideways
    /// only, as tall as it needs (the outer view scrolls down). nil: it fills the space it is given and scrolls both ways.
    var space: CGSize? = nil

    var body: some View {
        if let space {
            let fit = Fit(ladder: ladder, space: space, scale: scale)
            let height = fit.layout.size.height + Self.titleHeight * fit.f
            if fit.scrolls {
                ScrollViewReader { proxy in
                    ScrollView(.horizontal) { pinned(fit, bodyHeight: fit.layout.size.height) }
                        .scrollIndicators(.visible)
                        .onAppear { scrollToPlay(proxy) }
                        .onChange(of: playID) { scrollToPlay(proxy) }
                }
                .frame(height: height)
            } else {
                bracket(fit).frame(width: space.width, height: height, alignment: .top)
            }
        } else {
            GeometryReader { geo in
                let fit = Fit(ladder: ladder, space: geo.size, scale: scale)
                if fit.scrolls {
                    ScrollViewReader { proxy in
                        ScrollView(.horizontal) {
                            pinned(fit, bodyHeight: geo.size.height - Self.titleHeight * fit.f)
                        }
                        .scrollIndicators(.visible)
                        .onAppear { scrollToPlay(proxy) }
                        .onChange(of: playID) { scrollToPlay(proxy) }
                    }
                } else {
                    bracket(fit)
                        .frame(width: geo.size.width, height: geo.size.height, alignment: .top)
                }
            }
        }
    }

    /// A scrolling bracket: the round titles pinned on top (they move sideways with their columns), the cards and lines
    /// under them in a vertical scroll of `bodyHeight` when they are taller.
    private func pinned(_ fit: Fit, bodyHeight: CGFloat) -> some View {
        let l = fit.layout
        return VStack(alignment: .leading, spacing: 0) {
            titles(fit)
            if bodyHeight + 0.5 >= l.size.height {
                cards(fit)
            } else {
                ScrollView(.vertical) { cards(fit) }
                    .scrollIndicators(.visible)
                    .frame(width: l.size.width, height: max(1, bodyHeight))
            }
        }
    }

    /// The match being played or called (else the next to call): the one a big bracket keeps in view.
    private var playID: String? {
        let all = ladder.rounds.flatMap(\.matches)
        return (all.first { $0.live } ?? all.first { $0.tag != nil } ?? all.first { $0.next })?.id
    }

    private func scrollToPlay(_ proxy: ScrollViewProxy) {
        guard let id = playID else { return }
        withAnimation(.easeInOut(duration: 0.3)) { proxy.scrollTo(id, anchor: .center) }
    }

    /// How big the cards are and how far apart: the largest scale (up to the booth's) at which the whole bracket fits;
    /// above 16 entrants never under `BracketLayout.minScale` of the booth's scale, and then it scrolls. Spare room
    /// widens the cards (up to a quarter) and the gaps between rows, so a small bracket fills the screen.
    struct Fit {
        let f: CGFloat
        let layout: BracketLayout
        let scrolls: Bool

        init(ladder: TourneyHostLadder, space: CGSize, scale s: CGFloat) {
            let counts = ladder.rounds.map(\.matches.count)
            let rounds = CGFloat(max(1, counts.count)), first = CGFloat(max(1, counts.first ?? 1))
            let w = max(1, space.width), h = max(1, space.height - BoothBracketView.titleHeight * s)
            let c = BoothBracketView.card, cg = BoothBracketView.columnGap, rg = BoothBracketView.rowGap
            let fitW = w / (rounds * c.width + (rounds - 1) * cg)
            let fitH = h / (first * c.height + (first - 1) * rg)
            let entrants = 2 * Int(first)
            let floor = entrants > BracketLayout.fitEntrants ? s * BracketLayout.scale(for: entrants) : 0
            let f = max(floor, min(s, fitW, fitH))
            // Spare room: wider cards, then taller row gaps (at most 2.5 cards' height), always within the space.
            let titleH = BoothBracketView.titleHeight * f
            let colGap = cg * f
            let cardW = max(c.width * f, min(c.width * f * 1.25, (w - (rounds - 1) * colGap) / rounds))
            let cardH = c.height * f
            let spareH = h + BoothBracketView.titleHeight * s - titleH - first * cardH
            let rowGap = first > 1 ? max(rg * f, min(cardH * 2.5, spareH / (first - 1))) : rg * f
            self.f = f
            self.layout = BracketLayout(matchesPerRound: counts, card: CGSize(width: cardW, height: cardH),
                                        columnGap: colGap, rowGap: rowGap)
            self.scrolls = layout.size.width > w + 0.5 || layout.size.height + titleH > space.height + 0.5
        }
    }

    /// The whole bracket, the round titles above the cards (no scrolling).
    private func bracket(_ fit: Fit) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            titles(fit)
            cards(fit)
        }
    }

    /// The round titles, each over its column.
    private func titles(_ fit: Fit) -> some View {
        let f = fit.f
        let l = fit.layout
        let titleH = Self.titleHeight * f
        return FramesLayout(size: CGSize(width: l.size.width, height: titleH)) {
            ForEach(Array(ladder.rounds.enumerated()), id: \.offset) { r, round in
                Text(round.title).font(.px(size: 13 * f, .bold)).foregroundStyle(Palette.muted)
                    .lineLimit(1).minimumScaleFactor(0.6)
                    .onArtText()
                    .accessibilityAddTraits(.isHeader)
                    .layoutValue(key: FrameKey.self, value: CGRect(x: l.frames.indices.contains(r) ? l.frames[r].first?.minX ?? 0 : 0, y: 0,
                                                                  width: l.frames.indices.contains(r) ? l.frames[r].first?.width ?? 0 : 0,
                                                                  height: titleH))
            }
        }
    }

    /// The lines and the match cards, each card at its frame (so `scrollTo` finds it).
    private func cards(_ fit: Fit) -> some View {
        let f = fit.f
        let l = fit.layout
        let people = BracketPeople(rows: rows)
        return FramesLayout(size: l.size) {
            lines(l).frame(width: l.size.width, height: l.size.height)
                .layoutValue(key: FrameKey.self, value: CGRect(origin: .zero, size: l.size))
            ForEach(Array(ladder.rounds.enumerated()), id: \.offset) { r, round in
                ForEach(Array(round.matches.enumerated()), id: \.element.id) { i, match in
                    if l.frames.indices.contains(r), l.frames[r].indices.contains(i) {
                        card(match, a: people.members(match.sideA), b: people.members(match.sideB), scale: f)
                            .id(match.id)
                            .layoutValue(key: FrameKey.self, value: l.frames[r][i])
                    }
                }
            }
        }
    }

    /// The lines, each from a match to the next; gold once that match has a winner (its winner has gone through).
    private func lines(_ l: BracketLayout) -> some View {
        let played = l.feeders.map { slot in
            ladder.rounds.indices.contains(slot.round) && ladder.rounds[slot.round].matches.indices.contains(slot.match)
                && ladder.rounds[slot.round].matches[slot.match].winner != nil
        }
        let cardH = l.frames.first?.first?.height ?? Self.card.height
        let width = max(2, 3 * cardH / Self.card.height)
        return Canvas { ctx, _ in
            // Brown first, gold on top, so a gold line is never crossed by a brown one where two meet.
            // A dark edge under every line keeps it readable on the busy crowd.
            for (line, _) in zip(l.lines, played) {
                var path = Path()
                path.addLines(line)
                ctx.stroke(path, with: .color(.black.opacity(0.75)),
                           style: StrokeStyle(lineWidth: width * 2.2, lineCap: .square, lineJoin: .miter))
            }
            for pass in [false, true] {
                for (line, gold) in zip(l.lines, played) where gold == pass {
                    var path = Path()
                    path.addLines(line)
                    ctx.stroke(path, with: .color(gold ? Palette.gold : BoothStyle.frame),
                               style: StrokeStyle(lineWidth: width, lineCap: .square, lineJoin: .miter))
                }
            }
        }
        .accessibilityHidden(true)
    }

    /// A match card; a correctable one is a button. VoiceOver hears it as drawn ("Vex, won, against Mara, LIVE"), then
    /// CHANGE RESULT as the hint on a correctable one.
    @ViewBuilder
    private func card(_ match: TourneyLadderMatch, a: [TourneyHostRow]?, b: [TourneyHostRow]?, scale f: CGFloat) -> some View {
        let spoken = match.spoken(won: text.won, against: text.against)
        let drawn = BoothMatchCard(match: match, a: a, b: b, win: text.bracketWin, scale: f)
        if let onCorrect, correctable?(match.id) == true {
            Button { onCorrect(match.id) } label: {
                drawn.overlay {
                    RoundedRectangle(cornerRadius: 6 * f)
                        .strokeBorder(Palette.gold.opacity(0.8), style: StrokeStyle(lineWidth: 1.5, dash: [4 * f, 3 * f]))
                        .padding(-4 * f)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(spoken)
            .accessibilityHint(text.changeResult)
            .accessibilityAddTraits(.isButton)
        } else {
            drawn
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(spoken)
        }
    }
}

/// One match on the bracket (mockup `bracket-v2.html`): two rows, each the side's portraits (both members in 2v2) and
/// name; the winner's row gold with WIN, the loser's faded; a side not known yet is the shared placeholder ("Winner of
/// Vex / Mara") in muted text with no portrait. The live match has a gold border with a soft glow; the called match a
/// gold border; the next to call a thin gold one; a match with neither side known yet the quiet purple frame. The shared
/// tag (UP / LIVE) sits on the top edge.
struct BoothMatchCard: View {
    let match: TourneyLadderMatch
    let a: [TourneyHostRow]?
    let b: [TourneyHostRow]?
    let win: String
    let scale: CGFloat

    var body: some View {
        let f = scale
        let corner = 6 * f
        let border: Color = match.live || match.tag != nil ? Palette.gold
            : match.next ? Palette.gold.opacity(0.6)
            : (a == nil && b == nil ? BoothStyle.quietFrame : BoothStyle.frame)
        let width: CGFloat = (match.live || match.tag != nil ? 3 : 2) * f
        VStack(spacing: 0) {
            side(match.a, members: a, side: .a)
            Rectangle().fill(BoothStyle.chipEdge).frame(height: max(1, f))
            side(match.b, members: b, side: .b)
        }
        .background(BoothStyle.panel.opacity(0.93), in: RoundedRectangle(cornerRadius: corner))
        .overlay(RoundedRectangle(cornerRadius: corner).strokeBorder(border, lineWidth: width))
        .background {
            if match.live {
                RoundedRectangle(cornerRadius: corner + 2 * f).fill(Palette.gold.opacity(0.35)).padding(-3 * f)
                    .blur(radius: 4 * f)
            }
        }
        .compositingGroup()
        .shadow(color: .black.opacity(0.9), radius: 0, x: 0, y: 2 * f)
        .overlay(alignment: .topTrailing) {
            if let tag = match.tag {
                Text(tag).font(.px(size: 12 * f, .heavy)).foregroundStyle(Palette.background)
                    .padding(.horizontal, 6 * f).padding(.vertical, 2 * f)
                    .background(Palette.gold, in: RoundedRectangle(cornerRadius: 3 * f))
                    .offset(x: -6 * f, y: -9 * f)
            }
        }
    }

    private func side(_ name: String, members: [TourneyHostRow]?, side: TourneySide) -> some View {
        let f = scale
        let won = match.winner == side
        let lost = match.winner != nil && !won
        let color: Color = members == nil ? BoothStyle.placeholder : won ? Palette.gold : Palette.text
        return HStack(spacing: 6 * f) {
            if let members {
                HStack(spacing: 2 * f) {
                    ForEach(members) { m in
                        PortraitBadge(id: m.portraitID > 0 ? m.portraitID : 1, size: 26 * f)
                            .clipShape(RoundedRectangle(cornerRadius: 3 * f))
                    }
                }
            }
            // A placeholder ("Winner of Vex & Mara / Kai & Juno") may take two lines; a name one.
            Text(name).font(.px(size: (members == nil ? 12 : 15) * f, members == nil ? .regular : .bold))
                .foregroundStyle(color)
                .lineLimit(members == nil ? 2 : 1).minimumScaleFactor(0.6).truncationMode(.tail)
            Spacer(minLength: 2 * f)
            if won {
                Text(win).font(.px(size: 13 * f, .heavy)).foregroundStyle(Palette.gold).lineLimit(1).fixedSize()
            }
        }
        .padding(.horizontal, 7 * f)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .opacity(lost ? 0.45 : 1)
    }
}

extension BoothStyle {
    /// #7d7396, a side not known yet ("Winner of …").
    static let placeholder = Color(red: 0.490, green: 0.451, blue: 0.588)
}

/// Each subview's frame, set with `.layoutValue(key: FrameKey.self, …)`.
private struct FrameKey: LayoutValueKey {
    static let defaultValue = CGRect.zero
}

/// Places each subview at its own frame (`FrameKey`) in a fixed size, so every card keeps its true frame (a big bracket's
/// `ScrollViewReader.scrollTo` finds the live match by it).
private struct FramesLayout: Layout {
    let size: CGSize

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize { size }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for sub in subviews {
            let r = sub[FrameKey.self]
            sub.place(at: CGPoint(x: bounds.minX + r.minX, y: bounds.minY + r.minY), proposal: ProposedViewSize(r.size))
        }
    }
}
