import SwiftUI

// The booth display's bracket (phase 3): one column per round, a match box per match, the champion slot at the right.
// Every word comes from the shared `Ladder.host` through `TournamentHost.ladder` / `text`; nothing here decides a rule,
// and no player id is ever shown (a box shows the two names the rule wrote).

/// The whole ladder: `HostBracketView` draws the rounds side by side (each round's boxes centred on the two boxes that
/// feed them, so the tree reads left to right) and the `ChampionBox` after the last. It takes the width it is given
/// and grows downward (the caller scrolls), so 16 and 32 entrants stay readable.
struct HostBracketView: View {
    let ladder: TourneyHostLadder
    let text: TourneyHostText
    let scale: CGFloat
    /// Phase 6 (Decision 4): whether a match can be corrected now (the shared `Match.correctable`, through
    /// `TournamentHost.correctionSheet`); such a box is a button that opens the CHANGE RESULT sheet (`onCorrect`). nil: no
    /// box is tappable.
    var correctable: ((String) -> Bool)? = nil
    var onCorrect: ((String) -> Void)? = nil

    var body: some View {
        let s = scale
        VStack(alignment: .leading, spacing: 10 * s) {
            HStack(spacing: 8 * s) {
                if let art = UIArt.icon("tourney_ladder") {
                    Image(decorative: art, scale: 1).resizable().interpolation(.none).scaledToFit()
                        .frame(width: 28 * s, height: 28 * s)
                }
                Text(text.ladder).font(.px(size: 20 * s, .heavy)).foregroundStyle(Palette.text)
                    .accessibilityAddTraits(.isHeader)
            }
            HStack(alignment: .top, spacing: 8 * s) {
                ForEach(Array(ladder.rounds.enumerated()), id: \.offset) { r, round in
                    VStack(spacing: 8 * s) {
                        Text(round.title).font(.px(size: 13 * s, .bold)).foregroundStyle(Palette.muted)
                            .lineLimit(1).minimumScaleFactor(0.6)
                        // Each box sits in a cell twice as tall as the previous round's, so it is centred on the two
                        // boxes that feed it and the tree reads left to right.
                        VStack(spacing: 0) {
                            ForEach(round.matches) { match in
                                box(match, scale: s)
                                    .frame(height: Self.slot * s * CGFloat(1 << r))
                            }
                        }
                    }
                    .frame(maxWidth: .infinity)
                }
                VStack(spacing: 8 * s) {
                    Text(" ").font(.px(size: 13 * s, .bold))
                    // As tall as the final's cell, but never shorter than the box's own content (trophy, two lines,
                    // padding): a one-round bracket (1v1 of 2, 2v2 of 4) has a 64 pt cell, too short for it.
                    ChampionBox(name: ladder.championName, text: text, scale: s)
                        .frame(height: max(Self.championMin, Self.slot * CGFloat(1 << max(0, ladder.rounds.count - 1))
                                           * CGFloat(max(1, ladder.rounds.last?.matches.count ?? 1))) * s)
                }
                .frame(maxWidth: .infinity)
            }
        }
    }

    /// A match box; a correctable one is a button (a thin dashed outline shows it can be tapped). VoiceOver hears the box
    /// as drawn (Task 6, ruling e: the names with "won" after the winner, the UP / LIVE tag, a forfeit's line), then
    /// "CHANGE RESULT" as the hint on a correctable one.
    @ViewBuilder
    private func box(_ match: TourneyLadderMatch, scale s: CGFloat) -> some View {
        let spoken = match.spoken(won: text.won, against: text.against)
        if let onCorrect, correctable?(match.id) == true {
            Button { onCorrect(match.id) } label: {
                LadderMatchBox(match: match, scale: s)
                    .overlay {
                        RoundedRectangle(cornerRadius: 8 * s)
                            .strokeBorder(Palette.gold.opacity(0.7), style: StrokeStyle(lineWidth: 1.5, dash: [4 * s, 3 * s]))
                    }
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(spoken)
            .accessibilityHint(text.changeResult)
        } else {
            LadderMatchBox(match: match, scale: s)
                .accessibilityLabel(spoken)
        }
    }

    /// Height of one first-round cell, in points before scaling.
    private static let slot: CGFloat = 64
    /// The champion cell's least height, in points before scaling: `ChampionBox`'s content (44 pt trophy, the CHAMPION
    /// line, a name of up to two lines, 8 pt padding) with room to spare.
    private static let championMin: CGFloat = 140
}

/// One match: both names, the winner gold, the loser muted, the match to play now outlined in gold. A name that is not
/// known yet ("Winner of Vex / Mara", "To be decided") is drawn like any name of an unplayed match (plain text): the
/// rule's words already say it is not known, so no flag is needed.
struct LadderMatchBox: View {
    let match: TourneyLadderMatch
    let scale: CGFloat

    var body: some View {
        let s = scale
        VStack(alignment: .leading, spacing: 4 * s) {
            name(match.a, side: .a)
            Rectangle().fill(Palette.muted.opacity(0.35)).frame(height: 1)
            name(match.b, side: .b)
        }
        .padding(.horizontal, 8 * s).padding(.vertical, 6 * s)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 8 * s))
        .overlay {
            // Live: a thick gold outline; called or the next to call: gold; the tag says which.
            if match.live { RoundedRectangle(cornerRadius: 8 * s).stroke(Palette.gold, lineWidth: 4 * s) }
            else if match.next || match.tag != nil { RoundedRectangle(cornerRadius: 8 * s).stroke(Palette.gold, lineWidth: 2) }
        }
        .overlay(alignment: .topTrailing) {
            // The shared rule's tag: "UP" while called, "LIVE" while the fight is on.
            if let tag = match.tag {
                Text(tag).font(.px(size: 11 * s, .heavy)).foregroundStyle(Palette.background)
                    .padding(.horizontal, 6 * s).padding(.vertical, 2 * s)
                    .background(Palette.gold, in: Capsule())
                    .offset(x: -4 * s, y: -7 * s)
            }
        }
        .accessibilityElement(children: .combine)
    }

    private func name(_ text: String, side: TourneySide) -> some View {
        let color: Color = switch match.winner {
        case .none: Palette.text
        case .some(let w): w == side ? Palette.gold : Palette.muted
        }
        let weight: Font.Weight = match.winner == side ? .heavy : .bold
        return Text(text).font(.px(size: 14 * scale, weight)).foregroundStyle(color)
            .lineLimit(2).minimumScaleFactor(0.6)
    }
}

/// The champion slot at the right of the bracket: the trophy, "CHAMPION", the name or "To be decided".
struct ChampionBox: View {
    let name: String?
    let text: TourneyHostText
    let scale: CGFloat

    var body: some View {
        let s = scale
        VStack(spacing: 6 * s) {
            if let art = UIArt.icon("tourney_champion") {
                Image(decorative: art, scale: 1).resizable().interpolation(.none).scaledToFit()
                    .frame(width: 44 * s, height: 44 * s)
                    .saturation(name == nil ? 0 : 1)
            }
            Text(text.champion).font(.px(size: 13 * s, .bold)).foregroundStyle(Palette.muted)
                .lineLimit(1).minimumScaleFactor(0.6)
            Text(name ?? text.championTbd).font(.px(size: 16 * s, .heavy))
                .foregroundStyle(name == nil ? Palette.muted : Palette.gold)
                .multilineTextAlignment(.center).lineLimit(2).minimumScaleFactor(0.5)
        }
        .padding(8 * s)
        .frame(maxWidth: .infinity)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 8 * s))
        .overlay { RoundedRectangle(cornerRadius: 8 * s).stroke(name == nil ? Palette.muted.opacity(0.4) : Palette.gold, lineWidth: 2) }
        .frame(maxHeight: 150 * s)
        .accessibilityElement(children: .combine)
    }
}
