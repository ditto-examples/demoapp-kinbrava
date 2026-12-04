import SwiftUI

// The host's booth view of a PvP Tournament match (phase 5, plan Decision 8): the booth's main display shows the match
// big while it counts down, plays, and shows its result until NEXT MATCH (the final's until NEW TOURNAMENT). SwiftUI, no
// SpriteKit, no animated hits. Presentation only: the match comes from `TourneyMatchCore.feed` (through
// `TournamentHost.booth`), every word from the shared Kotlin (`HostText.startingIn` / `boothWins` / `winsByForfeit` / `replayLine`, the
// hit lines from `Watch.hitLine` through `TournamentHost.watchLine`), heroes named by hero name. The art and look are the
// Arena's (`ArenaArtView`, portraits, `Palette`, the `.px` fonts, the Arena's status words).

/// The match the booth view shows: the engine's feed, every seat (side A first: slot 0 in 1v1, slots 0–1 in 2v2) and the
/// arena from the match's seed.
public struct TourneyBooth: Equatable {
    public var feed: TourneyWatchFeed
    public var seats: [TourneyMatchSeat]
    public var stage: ArenaStage

    public init(feed: TourneyWatchFeed, seats: [TourneyMatchSeat], stage: ArenaStage) {
        self.feed = feed; self.seats = seats; self.stage = stage
    }
}

/// The arena's art across the top with its name and the banner (the countdown's "Starting in {n}", the clock while live,
/// "{name} wins!" or the replay line once over), the heroes, and the last 3 hit lines. Each hero panel: portrait, name,
/// class, HP bar and numbers, status words; the winner's panel in a gold border.
/// - 1v1: the two heroes side by side (stacked on a narrow window).
/// - 2v2 (phase 7, Decision 9; fix round 1): each team is its own framed group (`TourneyBoothLayout.pairs`) with the team
///   name ("Vex & Mara", shared `TeamName.of` through `teamName`) over its two compact panels; the shared "against"
///   (`PhoneText.against`, upper-cased) stands between the groups, whose gap is clearly larger than the one inside a
///   group. Wide: team A, AGAINST, team B in a row; narrow: the same order stacked. The banner names the winning team
///   ("Vex & Mara win", shared `HostText.teamWins`); partner cards are lines among the hits (`Watch.assistLine`).
struct HostDuelView: View {
    let feed: TourneyWatchFeed
    let seats: [TourneyMatchSeat]
    let stage: ArenaStage
    let catalog: RaidCatalog?
    /// One hit as its neutral line (shared `Watch.hitLine`, hero names).
    let line: (TourneyWatchHit) -> String
    let text: TourneyHostText
    /// Phase 7: a side's name, "Vex & Mara" (shared `TeamName.of`, hero names).
    var teamName: (Int) -> String = { _ in "" }
    /// The booth's scale (`HostTournamentBoardView`): 1 for a 700-point column.
    var scale: CGFloat = 1

    /// Below this width (points) the heroes stack: an iPad in portrait with the sidebar open, a narrow Mac window.
    static let sideBySideMinWidth: CGFloat = 560
    /// The hit lines shown (newest first).
    static let hitLines = 3

    @State private var width: CGFloat = 0

    var body: some View {
        let s = scale
        let wide = width == 0 || width >= Self.sideBySideMinWidth
        let layout = wide ? AnyLayout(HStackLayout(alignment: .top, spacing: 16 * s)) : AnyLayout(VStackLayout(spacing: 12 * s))
        VStack(alignment: .leading, spacing: 18 * s) {
            stageStrip(s, height: (seats.count == 4 ? 210 : 280) * s)
            if seats.count == 4 {
                // 2v2: two framed pairs with AGAINST between them (a row when wide, stacked when narrow).
                let between = TourneyBoothLayout.betweenTeamsGap * s
                let pairs = wide ? AnyLayout(HStackLayout(alignment: .center, spacing: between))
                                 : AnyLayout(VStackLayout(alignment: .center, spacing: between))
                let groups = TourneyBoothLayout.pairs(seats)
                if groups.count == 2 {
                    pairs {
                        teamGroup(groups[0], s)
                        versus(s)
                        teamGroup(groups[1], s)
                    }
                }
            } else {
                layout {
                    ForEach(seats, id: \.slot) { panel($0, s, compact: false) }
                }
            }
            hits(s)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
    }

    private func panel(_ seat: TourneyMatchSeat, _ s: CGFloat, compact: Bool) -> some View {
        BoothHeroPanel(seat: seat, hero: feed.heroes[seat.slot], name: name(seat), className: className(seat),
                       result: result(seat.team), scale: compact ? s * 0.8 : s)
    }

    /// One team: its name over its two panels, on a light frame (gold once it has won).
    private func teamGroup(_ group: TourneyBoothLayout.Group, _ s: CGFloat) -> some View {
        let won = result(group.team) == .won
        return VStack(alignment: .leading, spacing: TourneyBoothLayout.withinTeamGap * s) {
            Text(teamName(group.team)).font(.px(size: 20 * s, .heavy)).foregroundStyle(won ? Palette.gold : Palette.text)
                .lineLimit(2).minimumScaleFactor(0.85)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
            ForEach(group.seats, id: \.slot) { panel($0, s, compact: true) }
        }
        .padding(12 * s)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.white.opacity(0.05), in: RoundedRectangle(cornerRadius: 16))
        .layoutPriority(1) // the groups take the width; AGAINST keeps only its own
        .overlay(RoundedRectangle(cornerRadius: 16).strokeBorder(won ? Palette.gold : arenaEdge.opacity(0.7), lineWidth: 2))
    }

    /// The shared "against" between the two teams.
    private func versus(_ s: CGFloat) -> some View {
        Text(text.against.uppercased()).font(.px(size: 20 * s, .heavy)).foregroundStyle(Palette.gold)
            .lineLimit(1).fixedSize()
    }

    // MARK: The arena and the banner

    /// 2v2 gives the art a shorter strip, so the two framed pairs and the hit lines still fit the booth's display.
    private func stageStrip(_ s: CGFloat, height: CGFloat) -> some View {
        ArenaArtView(wing: stage.wing)
            .frame(height: height)
            .overlay(alignment: .topLeading) {
                Text(stage.name.uppercased()).font(.px(size: 18 * s, .bold)).foregroundStyle(Palette.text).lineLimit(1)
                    .onArtText()
                    .padding(.horizontal, 14 * s).padding(.vertical, 10 * s)
            }
            .overlay { banner(s).padding(.horizontal, 16 * s).padding(.top, 24 * s) }
            .clipShape(RoundedRectangle(cornerRadius: 12))
            .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(arenaEdge, lineWidth: 3))
    }

    /// The countdown, the clock, the winner or the replay line, large on the art.
    @ViewBuilder
    private func banner(_ s: CGFloat) -> some View {
        let secs = Int((max(0, feed.msLeft) + 999) / 1000)
        switch feed.phase {
        case .countdown:
            bannerText(text.startingIn.replacingOccurrences(of: "{n}", with: "\(max(1, secs))"), size: 46 * s, color: Palette.gold)
        case .live:
            bannerText(String(format: "%d:%02d", secs / 60, secs % 60), size: 58 * s, color: Palette.text)
                .monospacedDigit()
        case .finished(let winner):
            // Phase 6: a staff FORFEIT reads "{name} wins by forfeit" (also for a match only called: the engine shows its
            // result until NEXT MATCH). Phase 7: a 2v2 team "{team} win" / "{team} win by forfeit".
            if seats.count == 4 {
                let words = feed.forfeit ? text.teamWinsByForfeit : text.teamWins
                bannerText(words.replacingOccurrences(of: "{team}", with: teamName(winner)), size: 42 * s, color: Palette.gold)
            } else {
                let seat = seats.first { $0.team == winner }
                let words = feed.forfeit ? text.winsByForfeit : text.boothWins
                bannerText(words.replacingOccurrences(of: "{name}", with: seat.map(name) ?? ""), size: 46 * s, color: Palette.gold)
            }
        case .replay:
            bannerText(text.replayLine, size: 30 * s, color: Palette.text)
        case .called, .waiting:
            EmptyView()
        }
    }

    private func bannerText(_ line: String, size: CGFloat, color: Color) -> some View {
        Text(line).font(.px(size: size, .heavy)).foregroundStyle(color)
            .multilineTextAlignment(.center).lineLimit(2).minimumScaleFactor(0.5)
            .onArtText()
            .padding(.horizontal, 18 * scale).padding(.vertical, 8 * scale)
            .background(Color.black.opacity(0.45), in: RoundedRectangle(cornerRadius: 10))
            .accessibilityAddTraits(.updatesFrequently) // it ticks every second while live: not a header VoiceOver re-reads
    }

    // MARK: Hits

    /// The last 3 hits, newest first and brightest; always 3 rows tall, so the screen doesn't jump as they come in.
    private func hits(_ s: CGFloat) -> some View {
        let shown = Array(feed.hits.prefix(Self.hitLines))
        return VStack(alignment: .leading, spacing: 8 * s) {
            ForEach(0..<Self.hitLines, id: \.self) { i in
                let hit = shown.indices.contains(i) ? shown[i] : nil
                Text(hit.map(line) ?? " ")
                    .font(.px(size: (i == 0 ? 22 : 19) * s, i == 0 ? .bold : .regular))
                    .foregroundStyle(i == 0 ? Palette.text : Palette.muted)
                    .lineLimit(1).minimumScaleFactor(0.6)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityHidden(hit == nil)
            }
        }
        .padding(14 * s)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 12))
    }

    // MARK: Names

    private func className(_ seat: TourneyMatchSeat) -> String {
        PlayerLabel.classTitle(classID: seat.heroClass, catalogName: catalog?.heroClass(seat.heroClass)?.name)
    }

    private func name(_ seat: TourneyMatchSeat) -> String { PlayerLabel.name(name: seat.name, classTitle: className(seat)) }

    /// A seat's panel by its team: gold for the winning side, dimmed for the other.
    private func result(_ team: Int) -> BoothHeroPanel.Result {
        guard case .finished(let winner) = feed.phase else { return .none }
        return winner == team ? .won : .lost
    }
}

/// One hero on the booth: portrait (ringed in their glowing weakness), name, class, HP bar and numbers, status words.
/// Before play begins (the countdown, no hero yet) the bar is full and has no numbers.
private struct BoothHeroPanel: View {
    enum Result { case none, won, lost }

    let seat: TourneyMatchSeat
    let hero: TourneyHeroSnapshot?
    let name: String
    let className: String
    let result: Result
    let scale: CGFloat

    var body: some View {
        let s = scale
        let glow = hero.flatMap { $0.glowing ? RaidElement(rawValue: $0.weakness) : nil }
        let portrait = 84 * s
        // Portrait beside the name and class; HP and status words across the panel's full width under them.
        VStack(alignment: .leading, spacing: 10 * s) {
            HStack(spacing: 14 * s) {
                ZStack {
                    if let glow { Circle().strokeBorder(glow.color, lineWidth: 5 * s) }
                    PortraitBadge(id: seat.portraitId > 0 ? seat.portraitId : 1, size: portrait)
                }
                .frame(width: portrait + 14 * s, height: portrait + 14 * s)
                .saturation(hero?.knockedOut == true ? 0 : 1)
                VStack(alignment: .leading, spacing: 4 * s) {
                    Text(name).font(.px(size: 30 * s, .heavy)).foregroundStyle(result == .won ? Palette.gold : Palette.text)
                        .lineLimit(2).minimumScaleFactor(0.6)
                        .fixedSize(horizontal: false, vertical: true)
                    Text(className).font(.px(size: 19 * s)).foregroundStyle(Palette.muted).lineLimit(1)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            BoothHPBar(hp: hero?.hp, maxHp: hero?.maxHp, height: 20 * s)
            Text(hpText).font(.px(size: 20 * s, .bold)).foregroundStyle(Palette.text).lineLimit(1)
                .opacity(hero == nil ? 0 : 1)
            chips(s)
        }
        .padding(18 * s)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 14))
        .overlay(RoundedRectangle(cornerRadius: 14)
            .strokeBorder(result == .won ? Palette.gold : arenaEdge, lineWidth: result == .won ? 5 * s : 2))
        .opacity(result == .lost ? 0.75 : 1)
        .accessibilityElement(children: .combine)
    }

    private var hpText: String {
        guard let h = hero else { return " " }
        return "\(NumberText.grouped(h.hp)) / \(NumberText.grouped(h.maxHp)) HP"
    }

    /// The Arena's status words (`ArenaChip.statuses`), KNOCKED OUT first; one line held even when there are none, so the
    /// two panels stay the same height.
    private func chips(_ s: CGFloat) -> some View {
        let list = hero.map {
            ArenaChip.statuses(weakness: RaidElement(rawValue: $0.weakness) ?? .physical, glowing: $0.glowing, shielded: $0.shielded,
                               reflecting: $0.reflecting, poisoned: $0.poisoned, marked: $0.marked, knockedOut: $0.knockedOut)
        } ?? []
        var line = AttributedString()
        for (i, chip) in list.enumerated() {
            if i > 0 { line += AttributedString(" · ") }
            var word = AttributedString(chip.text)
            word.foregroundColor = chip.color
            line += word
        }
        if list.isEmpty { line = AttributedString(" ") }
        return Text(line).font(.px(size: 18 * s, .bold)).foregroundStyle(Palette.muted)
            .lineLimit(2).minimumScaleFactor(0.7)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// The booth's HP bar: green, orange under 30 %; full while there is no hero yet.
private struct BoothHPBar: View {
    let hp: Int?
    let maxHp: Int?
    let height: CGFloat

    var body: some View {
        let share = hp.flatMap { hp in maxHp.map { Double(max(0, min(hp, $0))) / Double(max(1, $0)) } } ?? 1
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                RoundedRectangle(cornerRadius: 4).fill(Color.black.opacity(0.55))
                RoundedRectangle(cornerRadius: 4).fill(share < 0.3 ? Palette.warn : Palette.ok)
                    .frame(width: geo.size.width * share)
            }
        }
        .frame(height: height)
        .animation(.easeOut(duration: 0.2), value: share)
        .accessibilityHidden(true)
    }
}
